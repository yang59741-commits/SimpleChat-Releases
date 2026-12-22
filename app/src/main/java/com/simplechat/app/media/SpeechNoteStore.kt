package com.simplechat.app.media

import android.content.Context
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal const val MaxSpeechNotes = 3
private const val NoteLifetimeMs = 60 * 60 * 1000L

@Serializable
internal data class SpeechCursor(val block: Int = 0, val part: Int = 0, val offsetMs: Int = 0)

@Serializable
internal data class SpeechNote(
    val conversationId: String,
    val messageId: String,
    val cursor: SpeechCursor,
    val pausedAt: Long,
    val expiresAt: Long,
)

/** 只保存三个断点。消息正文和音频仍由原有的消息库与朗读缓存管理。 */
internal class SpeechNoteStore(
    read: () -> String?,
    private val write: (String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val state = MutableStateFlow<List<SpeechNote>>(emptyList())
    val notes: StateFlow<List<SpeechNote>> get() = state

    init {
        read()?.let { encoded ->
            try {
                state.value = Json.decodeFromString<List<SpeechNote>>(encoded)
                prune()
            } catch (_: SerializationException) {
                write("[]")
            }
        }
    }

    private fun valid(now: Long, local: ZoneId): List<SpeechNote> {
        val today = Instant.ofEpochMilli(now).atZone(local).toLocalDate()
        return state.value.filter {
            it.messageId.isNotBlank() && it.conversationId.isNotBlank() &&
                it.cursor.block >= 0 && it.cursor.part >= 0 && it.cursor.offsetMs >= 0 &&
                now >= it.pausedAt && now - it.pausedAt < NoteLifetimeMs && now < it.expiresAt &&
                Instant.ofEpochMilli(it.pausedAt).atZone(local).toLocalDate() == today
        }.distinctBy { it.messageId }.take(MaxSpeechNotes)
    }

    private fun replace(next: List<SpeechNote>) {
        if (state.value == next) return
        write(Json.encodeToString(next))
        state.value = next
    }

    @Synchronized
    fun save(conversationId: String, messageId: String, cursor: SpeechCursor, createdAt: Long = clock()) {
        val now = clock()
        val local = zone()
        val midnight = Instant.ofEpochMilli(now).atZone(local).toLocalDate()
            .plusDays(1).atStartOfDay(local).toInstant().toEpochMilli()
        val deadline = minOf(now + NoteLifetimeMs, midnight, createdAt + SPEECH_MAX_AGE_MS)
        if (deadline <= now) return remove(messageId)
        val note = SpeechNote(conversationId, messageId, cursor, now, deadline)
        replace((listOf(note) + valid(now, local).filterNot { it.messageId == messageId }).take(MaxSpeechNotes))
    }

    @Synchronized
    fun retainRecent(conversationId: String, messageIds: Set<String>) {
        replace(valid(clock(), zone()).filter { it.conversationId != conversationId || it.messageId in messageIds })
    }

    @Synchronized
    fun remove(messageId: String) = replace(state.value.filterNot { it.messageId == messageId })

    // 续播就绪前可能再次点了停止，保留后一次中断的位置。
    @Synchronized
    fun consume(note: SpeechNote) = replace(state.value.filterNot { it == note })

    @Synchronized
    fun removeMessages(ids: Set<String>) = replace(state.value.filterNot { it.messageId in ids })

    @Synchronized
    fun clear() = replace(emptyList())

    @Synchronized
    fun prune() = replace(valid(clock(), zone()))

    // 界面不用轮询。进程退出期间到期的记录会在下次初始化时先清除再展示。
    suspend fun watchExpiry() {
        notes.collectLatest { saved ->
            val next = saved.minOfOrNull { it.expiresAt } ?: return@collectLatest
            delay((next - clock()).coerceAtLeast(0L))
            prune()
        }
    }

    companion object {
        fun create(context: Context): SpeechNoteStore {
            val prefs = context.getSharedPreferences("speech_resume_notes", Context.MODE_PRIVATE)
            return SpeechNoteStore(
                read = { prefs.getString("notes", null) },
                write = { json -> prefs.edit().putString("notes", json).apply() },
            )
        }
    }
}
