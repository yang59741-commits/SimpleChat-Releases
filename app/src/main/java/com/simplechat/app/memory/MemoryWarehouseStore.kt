package com.simplechat.app.memory

import android.content.Context
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.SecretBox
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 公共记忆仓库与待提炼队列的 Keystore 加密文件存储（`filesDir/memory/warehouse.enc`）。
 *
 * - 使用 [SecretBox.encryptBytes] / [SecretBox.decryptBytes] 直接落二进制 AES-256-GCM 密文，避免 Base64 体积膨胀与解密 LRU 抖动；
 * - 写入走同目录临时文件 + 原子替换；
 * - 读取严格 fail-closed：密文损坏或密钥暂不可用时抛 [AppTextException]，绝不静默清空覆盖磁盘；
 * - 跨层锁序：始终先持 `MemoryStore.mutex` 再操作 `MemoryWarehouseStore`（本类绝不反向持有 `MemoryStore` 锁）。
 */
class MemoryWarehouseStore internal constructor(
    private val file: File,
    private val encrypt: (ByteArray) -> ByteArray?,
    private val decrypt: (ByteArray) -> ByteArray?,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    constructor(context: Context) : this(
        file = File(File(context.applicationContext.filesDir, DIR_NAME), FILE_NAME),
        encrypt = SecretBox::encryptBytes,
        decrypt = SecretBox::decryptBytes,
    )

    private val mutex = Mutex()
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    @Volatile
    private var cachedState: Pair<ByteArray, MemoryWarehouseState>? = null

    private val changes = MutableStateFlow(0L)

    val flow: Flow<MemoryWarehouseState> = changes.map { read() }

    fun cachedStateOrNull(): MemoryWarehouseState? {
        val cached = cachedState ?: return null
        return if (file.isFile) cached.second else null
    }

    suspend fun read(): MemoryWarehouseState = withContext(Dispatchers.IO) {
        mutex.withLock { readLocked() }
    }

    /** 崩溃恢复时忽略 ID 已在活跃层存在的仓库简记和待提炼项。 */
    suspend fun readDeduplicated(activeIds: Set<String>): MemoryWarehouseState = withContext(Dispatchers.IO) {
        val state = mutex.withLock { readLocked() }
        deduplicateAgainstActive(state, activeIds)
    }

    /** 事务式读改写入口（供备份恢复合并等调用；本机不可读时 fail-closed 抛 [AppTextException]）。 */
    suspend fun <T> restore(plan: (MemoryWarehouseState) -> Pair<MemoryWarehouseState, T>): T =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val state = readLocked()
                val (next, result) = plan(state)
                if (next != state) writeLocked(next)
                result
            }
        }

    /** 先安全暂存，活跃区提交成功后才允许异步提炼。 */
    internal suspend fun enqueue(incoming: List<WarehouseEntry>) = restore { state ->
        val unique = incoming.associateBy { it.entry.id }
        val base = withoutIds(state, unique.keys)
        base.copy(pending = base.pending + unique.values) to Unit
    }

    internal suspend fun commitBriefs(batch: List<WarehouseEntry>, briefs: List<WarehouseEntry>): Boolean =
        restore { state ->
            val current = state.pending.associateBy { it.entry.id }
            if (batch.any { current[it.entry.id] != it }) return@restore state to false
            val attempted = batch.mapTo(HashSet()) { it.entry.id }
            val completed = briefs.mapTo(HashSet()) { it.entry.id }
            state.copy(
                entries = state.entries + briefs,
                // 只重排未能提炼的行，以免它们挡住后面的整批记忆。
                pending = state.pending.filterNot { it.entry.id in attempted } + batch.filterNot { it.entry.id in completed },
                lastDistillationFailedAt = 0,
            ) to true
        }

    suspend fun pruneActiveDuplicates(activeIds: Set<String>): Boolean = withContext(Dispatchers.IO) {
        if (activeIds.isEmpty()) return@withContext false
        mutex.withLock {
            val state = readLocked()
            val next = withoutIds(state, activeIds)
            if (next != state) {
                writeLocked(next)
                true
            } else {
                false
            }
        }
    }

    suspend fun deleteEntry(entryId: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readLocked()
            val next = withoutIds(state, setOf(entryId))
            if (next == state) return@withLock false
            writeLocked(next)
            true
        }
    }

    suspend fun updateEntry(entry: MemoryEntry): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readLocked()
            val index = state.entries.indexOfFirst { it.entry.id == entry.id }
            if (index < 0) return@withLock false
            val current = state.entries[index]
            val edit = entry.forMemoryEdit(current.entry, archived = true)
            val content = MemoryRules.clean(edit.content)
            val topic = MemoryRules.cleanTopic(edit.topic)
            val category = edit.category.takeIf { it in MemoryRules.CATEGORIES || it == "daily" }.orEmpty()
            val key = MemoryRules.entryKey(edit)
            if (state.entries.any { it.entry.id != entry.id && MemoryRules.entryKey(it.entry) == key }) {
                throw AppTextException(R.string.err_memory_duplicate)
            }
            val now = nowMs()
            val updated = current.copy(
                keywords = if (content == current.entry.content && topic == current.entry.topic) current.keywords else emptyList(),
                entry = edit.copy(
                    content = content,
                    topic = topic,
                    category = category,
                    updatedAt = now,
                    createdAt = current.entry.createdAt.takeIf { it > 0L } ?: entry.createdAt.takeIf { it > 0L } ?: now,
                    origin = edit.origin.ifBlank { current.entry.origin.ifBlank { MemoryOrigin.MANUAL } },
                    referenceCount = current.entry.referenceCount,
                    lastReferencedTurn = current.entry.lastReferencedTurn,
                    lastReferencedAt = current.entry.lastReferencedAt,
                    decayScore = current.entry.decayScore,
                    promotedAtTurn = current.entry.promotedAtTurn,
                    promotedAt = current.entry.promotedAt,
                ),
            )
            val nextEntries = state.entries.toMutableList().apply { this[index] = updated }
            writeLocked(state.copy(entries = nextEntries))
            true
        }
    }

    suspend fun deleteCluster(clusterId: String): Boolean = restore { state ->
        val retained = state.clusters.filterNot { it.id == clusterId }
        state.copy(clusters = retained) to (retained.size != state.clusters.size)
    }

    suspend fun editClusterSummary(clusterId: String, topic: String, summary: String): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val state = readLocked()
                val index = state.clusters.indexOfFirst { it.id == clusterId }
                if (index < 0) return@withLock false
                val cleanedSummary = summary.trim().replace(Regex("[\\s\\p{Z}]+"), " ")
                if (cleanedSummary.isBlank() || cleanedSummary.length > MemoryWarehouseCompression.MAX_SUMMARY_LENGTH ||
                    MemoryRules.containsCredential(cleanedSummary)
                ) {
                    throw AppTextException(R.string.err_memory_entry_length)
                }
                val cleanedTopic = MemoryRules.cleanTopic(topic)
                if (cleanedTopic.isBlank() || MemoryRules.containsCredential(cleanedTopic)) {
                    throw AppTextException(R.string.err_memory_entry_length)
                }
                val nextClusters = state.clusters.toMutableList()
                nextClusters[index] = nextClusters[index].copy(topic = cleanedTopic, summary = cleanedSummary, keywords = emptyList())
                writeLocked(state.copy(clusters = nextClusters))
                true
            }
        }

    /** 模型调用在锁外进行。提交时重新核对原条目，过期的结果不能覆盖用户修改。 */
    internal suspend fun applyCompressionPlan(
        plan: MemoryWarehouseCompression.Plan,
        nowMs: Long = this.nowMs(),
    ): Boolean = restore { state ->
        if (plan.isEmpty) return@restore state.copy(
            lastEmptyCompressionAt = nowMs, lastBatchEndId = plan.lastBatchEndId,
        ) to true
        val sources = MemoryWarehouseCompression.sources(state).associateBy { it.id }
        if (plan.replaced.any { sources[it.id] != it }) return@restore state to false
        val removed = plan.replaced.mapTo(HashSet()) { it.id }
        state.copy(
            entries = state.entries.filterNot { it.entry.id in removed },
            clusters = state.clusters.filterNot { "summary:" + it.id in removed } + plan.clusters,
            lastCompressionFailedAt = 0L,
            lastEmptyCompressionAt = 0L,
            lastBatchEndId = plan.lastBatchEndId,
        ) to true
    }

    internal suspend fun recordCompressionFailure(nowMs: Long = this.nowMs()) =
        restore { it.copy(lastCompressionFailedAt = nowMs) to Unit }

    suspend fun clear() {
        withContext(Dispatchers.IO) {
            mutex.withLock { writeLocked(MemoryWarehouseState()) }
        }
    }

    private fun readLocked(): MemoryWarehouseState {
        if (!file.exists()) {
            cachedState = null
            return MemoryWarehouseState()
        }
        if (!file.isFile) {
            cachedState = null
            throw AppTextException(R.string.err_memory_read_failed)
        }
        val cipherBytes = try {
            file.readBytes()
        } catch (_: Exception) {
            cachedState = null
            throw AppTextException(R.string.err_memory_read_failed)
        }
        val digest = sha256(cipherBytes)
        cachedState?.let { (cachedDigest, state) ->
            if (cachedDigest.contentEquals(digest)) return state
        }
        cachedState = null
        val plainBytes = decrypt(cipherBytes) ?: throw AppTextException(R.string.err_memory_decrypt_failed)
        val state = try {
            json.decodeFromString<MemoryWarehouseState>(plainBytes.toString(Charsets.UTF_8))
        } catch (_: Exception) {
            throw AppTextException(R.string.err_memory_read_failed)
        }
        if (state.schemaVersion !in 1..2) throw AppTextException(R.string.err_memory_read_failed)
        // 旧版可能省略默认版本号。保留已归档原文，避免升级时只剩摘要，或将旧快照重新发送给模型。
        if (state.schemaVersion == 1 || state.clusters.any { it.rawSnapshots.isNotEmpty() }) {
            val pending = state.pending + state.entries
            val occupied = pending.mapTo(HashSet()) { it.entry.id }
            val originals = state.clusters.flatMap { it.legacyEntries() }.filter { occupied.add(it.entry.id) }
            return writeLocked(state.copy(
                schemaVersion = 2,
                pending = pending,
                entries = originals,
                clusters = state.clusters.map { it.copy(rawSnapshots = emptyList(), snapshotReasons = emptyMap()) },
            ))
        }
        val normalized = state.copy(entries = state.entries.map { item ->
            val entry = item.entry
            if (entry.isAdventureMemory && (entry.category != "daily" || !entry.content.startsWith(ADVENTURE_MEMORY_TAG))) {
                item.copy(entry = entry.asAdventureMemory(archived = true))
            } else item
        }).keepAdventureBriefs()
        cachedState = digest to normalized
        return normalized
    }

    private fun writeLocked(input: MemoryWarehouseState): MemoryWarehouseState {
        val next = input.keepAdventureBriefs()
        val compress = next.compressibleLength > (if (next.compressionPending) MemoryTiering.WAREHOUSE_COMPRESS_TARGET_CHARS
            else MemoryTiering.WAREHOUSE_COMPRESS_THRESHOLD_CHARS)
        val state = if (compress == next.compressionPending) next else next.copy(compressionPending = compress)
        val plainBytes = json.encodeToString(state).toByteArray(Charsets.UTF_8)
        val cipherBytes = encrypt(plainBytes) ?: throw AppTextException(R.string.err_memory_encrypt_failed)
        val parent = file.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw AppTextException(R.string.err_memory_save_failed)
        }
        val staging = File(parent ?: File("."), "${file.name}.${UUID.randomUUID().toString().replace("-", "")}.tmp")
        try {
            staging.writeBytes(cipherBytes)
            moveAtomically(staging, file)
        } catch (error: AppTextException) {
            staging.delete()
            throw error
        } catch (_: Exception) {
            staging.delete()
            throw AppTextException(R.string.err_memory_save_failed)
        }
        cachedState = sha256(cipherBytes) to state
        changes.value += 1L
        return state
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

    companion object {
        private const val DIR_NAME = "memory"
        private const val FILE_NAME = "warehouse.enc"

        internal fun deduplicateAgainstActive(
            state: MemoryWarehouseState,
            activeIds: Set<String>,
        ): MemoryWarehouseState = withoutIds(state, activeIds)

        private fun withoutIds(state: MemoryWarehouseState, removeIds: Set<String>): MemoryWarehouseState {
            if (removeIds.isEmpty()) return state
            return state.copy(
                entries = state.entries.filterNot { it.entry.id in removeIds },
                pending = state.pending.filterNot { it.entry.id in removeIds },
            )
        }

        private fun sha256(bytes: ByteArray): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(bytes)
    }
}
