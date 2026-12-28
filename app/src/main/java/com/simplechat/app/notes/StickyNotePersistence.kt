package com.simplechat.app.notes

import android.content.Context
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** 磁盘密文、已发布状态和回收站清理共用一把锁。 */
internal class StickyNotePersistence(
    private val file: File,
    private val encryptBytes: (ByteArray) -> ByteArray?,
    private val decryptBytes: (ByteArray) -> ByteArray?,
    private val clock: () -> Long,
    private val appContext: Context?,
) {
    private val mutex = Mutex()
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    @Volatile
    private var cachedCiphertext: ByteArray? = null

    private val _state = MutableStateFlow(StickyNoteState())
    val flow: StateFlow<StickyNoteState> = _state.asStateFlow()

    /** 读取最新状态并自动清理已过期回收站条目；磁盘密文损坏或无法解密时 fail-closed 抛 [AppTextException]。 */
    suspend fun read(): StickyNoteState = withContext(Dispatchers.IO) {
        mutex.withLock { readLocked() }
    }

    /** 清理超过 14 天或超出 100 条上限的回收站便签，返回本次清理条数。 */
    suspend fun pruneExpiredRecycleBin(): Int = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = loadRawLocked()
            val pruned = StickyNoteRules.pruneRecycleBin(current.notes, clock())
            val removed = current.notes.size - pruned.size
            if (removed > 0) {
                currentCoroutineContext().ensureActive()
                withContext(NonCancellable) {
                    writeLocked(current, current.copy(notes = pruned))
                }
            }
            removed
        }
    }

    suspend fun <T> mutate(transform: suspend (StickyNoteState) -> Pair<StickyNoteState, T>): T =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val state = readLocked()
                val (next, result) = transform(state)
                currentCoroutineContext().ensureActive()
                if (next != state) {
                    withContext(NonCancellable) {
                        writeLocked(state, next)
                    }
                }
                result
            }
        }

    private fun loadRawLocked(): StickyNoteState {
        if (!file.isFile) {
            cachedCiphertext = null
            val empty = StickyNoteState()
            _state.value = empty
            return empty
        }
        val diskBytes = try {
            file.readBytes()
        } catch (_: Exception) {
            throw AppTextException(R.string.err_file_read)
        }
        cachedCiphertext?.let { cached ->
            if (diskBytes.contentEquals(cached)) return _state.value
            cachedCiphertext = null
        }
        val plainBytes = decryptBytes(diskBytes)
            ?: throw AppTextException(R.string.err_file_read)
        val decoded = try {
            json.decodeFromString(StickyNoteState.serializer(), plainBytes.toString(Charsets.UTF_8))
        } catch (_: Exception) {
            throw AppTextException(R.string.err_file_read)
        }
        val normalizedNotes = decoded.notes.map { note ->
            val normColor = StickyNoteRules.normalizeColorIndex(note.colorIndex)
            if (normColor == note.colorIndex) note else note.copy(colorIndex = normColor)
        }
        val normalizedState = if (normalizedNotes == decoded.notes) {
            decoded
        } else {
            decoded.copy(notes = normalizedNotes)
        }
        cachedCiphertext = diskBytes
        _state.value = normalizedState
        return normalizedState
    }

    private fun readLocked(): StickyNoteState {
        val current = loadRawLocked()
        val prunedNotes = StickyNoteRules.pruneRecycleBin(current.notes, clock())
        if (prunedNotes != current.notes) {
            val next = current.copy(notes = prunedNotes)
            writeLocked(current, next)
            return next
        }
        return current
    }

    private fun writeLocked(previous: StickyNoteState, next: StickyNoteState) {
        val prunedNotes = StickyNoteRules.pruneRecycleBin(next.notes, clock()).map { note ->
            val normColor = StickyNoteRules.normalizeColorIndex(note.colorIndex)
            if (normColor == note.colorIndex) note else note.copy(colorIndex = normColor)
        }
        val persisted = if (prunedNotes == next.notes) next else next.copy(notes = prunedNotes)
        val plainBytes = json.encodeToString(StickyNoteState.serializer(), persisted).toByteArray(Charsets.UTF_8)
        val encrypted = encryptBytes(plainBytes)
            ?: throw AppTextException(R.string.error_write_failed)
        val parent = file.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw AppTextException(R.string.error_write_failed)
        }
        val stagingName = "${file.name}.${UUID.randomUUID().toString().replace("-", "")}.tmp"
        val staging = if (parent != null) File(parent, stagingName) else File(stagingName)
        try {
            staging.writeBytes(encrypted)
            moveAtomically(staging, file)
        } catch (error: Exception) {
            staging.delete()
            if (error is AppTextException) throw error
            throw AppTextException(R.string.error_write_failed)
        }
        cachedCiphertext = encrypted
        _state.value = persisted
        val context = appContext ?: return
        val nextById = persisted.notes.associateBy { it.id }
        for (old in previous.notes) {
            if (old.dueAt == null && old.snoozedUntil == null) continue
            val current = nextById[old.id]
            val invalidated = !persisted.remindersEnabled ||
                current == null ||
                current.status != StickyNoteStatus.ACTIVE ||
                current.updatedAt != old.updatedAt ||
                current.dueAt != old.dueAt ||
                current.snoozedUntil != old.snoozedUntil
            val replacedDelivery = current != null &&
                old.remindedAt != null &&
                current.remindedAt != old.remindedAt
            if (invalidated || replacedDelivery) {
                runCatching { StickyNoteReminderScheduler.dismissAllForNote(context, old.id) }
                StickyNoteReminderEvents.dismissForNote(old.id)
            }
        }
        runCatching { StickyNoteReminderScheduler.syncAsync(context) }
    }

    private fun moveAtomically(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Exception) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
