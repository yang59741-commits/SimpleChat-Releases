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
 * 公共记忆仓库与可逆遗忘压缩层的 Keystore 加密文件存储（`filesDir/memory/warehouse.enc`）。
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

    /** 崩溃恢复「Active 优先」读视图：忽略任何 ID 已在活跃层存在的仓库条目或压缩快照。 */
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

    /** 批量写入/更新冷记忆条目（目的端先行）；自动去除压缩簇里的同 ID 旧副本并维护 400 条上限。 */
    suspend fun upsertEntries(incoming: List<WarehouseEntry>): MemoryWarehouseState =
        withContext(Dispatchers.IO) {
            if (incoming.isEmpty()) return@withContext mutex.withLock { readLocked() }
            mutex.withLock {
                val state = readLocked()
                val uniqueIncoming = incoming.associateBy { it.entry.id }
                val base = withoutIds(state, uniqueIncoming.keys, reservedSlots = uniqueIncoming.size)
                val next = base.copy(entries = base.entries + uniqueIncoming.values)
                if (next != state) writeLocked(next)
                next
            }
        }

    /** 查找目标 ID 位于未压缩条目（返回 `entry to null`）还是某个压缩簇原始快照（返回 `entry to clusterId`）。 */
    suspend fun findEntryOrSnapshot(entryId: String): Pair<MemoryEntry, String?>? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val state = readLocked()
                state.entries.firstOrNull { it.entry.id == entryId }?.let { return@withLock it.entry to null }
                for (cluster in state.clusters) {
                    cluster.rawSnapshots.firstOrNull { it.id == entryId }?.let { return@withLock it to cluster.id }
                }
                null
            }
        }

    /**
     * 移除已恢复回活跃层的条目或原始快照，同时顺带清理任何与 [activeIds] 重复的崩溃残留。
     * 剩下单条快照时优先拆回未压缩列表，满仓时保留单条组。
     */
    internal suspend fun removeEntryOrSnapshot(
        entryId: String,
        activeIds: Set<String> = emptySet(),
    ): MemoryEntry? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readLocked()
            val found = state.entries.firstOrNull { it.entry.id == entryId }?.entry
                ?: state.clusters.firstNotNullOfOrNull { c -> c.rawSnapshots.firstOrNull { it.id == entryId } }
            val removeIds = activeIds + entryId
            val next = withoutIds(state, removeIds)
            if (next != state) writeLocked(next)
            found
        }
    }

    /** 清理崩溃残留：移除所有已存在于活跃层的仓库条目与快照。 */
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
            val nextEntries = state.entries.filterNot { it.entry.id == entryId }
            if (nextEntries.size == state.entries.size) return@withLock false
            val nextUndo = state.compressionUndo?.let { undo ->
                undo.copy(replacedEntries = undo.replacedEntries.filterNot { it.entry.id == entryId })
            }
            writeLocked(state.copy(entries = nextEntries, compressionUndo = nextUndo))
            true
        }
    }

    suspend fun updateEntry(entry: MemoryEntry): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readLocked()
            val index = state.entries.indexOfFirst { it.entry.id == entry.id }
            if (index < 0) return@withLock false
            val content = MemoryRules.clean(entry.content)
            val topic = MemoryRules.cleanTopic(entry.topic)
            val category = entry.category.takeIf { it in MemoryRules.CATEGORIES }.orEmpty()
            val key = MemoryRules.key(content)
            if (state.entries.any { it.entry.id != entry.id && MemoryRules.key(it.entry.content) == key }) {
                throw AppTextException(R.string.err_memory_duplicate)
            }
            val now = nowMs()
            val current = state.entries[index]
            val updated = current.copy(
                entry = entry.copy(
                    content = content,
                    topic = topic,
                    category = category,
                    updatedAt = now,
                    createdAt = current.entry.createdAt.takeIf { it > 0L } ?: entry.createdAt.takeIf { it > 0L } ?: now,
                    origin = entry.origin.ifBlank { current.entry.origin.ifBlank { MemoryOrigin.MANUAL } },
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

    /** 非破坏性拆回：把压缩簇下全部原始快照恢复为未压缩仓库条目并移除该簇。 */
    suspend fun unwrapCluster(clusterId: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readLocked()
            val cluster = state.clusters.firstOrNull { it.id == clusterId } ?: return@withLock false
            val existingIds = state.entries.mapTo(HashSet()) { it.entry.id }
            val restored = cluster.rawSnapshots
                .filterNot { it.id in existingIds }
                .map { snapshot ->
                    WarehouseEntry(
                        entry = snapshot,
                        archivedAt = cluster.compressedAt,
                        archivedAtTurn = cluster.compressedAtTurn,
                        reason = cluster.snapshotReasons[snapshot.id] ?: WarehouseReason.STALE_UNREFERENCED,
                    )
                }
            val nextEntries = state.entries + restored
            val nextClusters = state.clusters.filterNot { it.id == clusterId }
            val nextUndo = state.compressionUndo?.takeUnless { clusterId in it.createdClusterIds }
            writeLocked(state.copy(entries = nextEntries, clusters = nextClusters, compressionUndo = nextUndo))
            true
        }
    }

    /** 彻底删除指定压缩簇及其底层原始快照。 */
    suspend fun deleteCluster(clusterId: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readLocked()
            val nextClusters = state.clusters.filterNot { it.id == clusterId }
            if (nextClusters.size == state.clusters.size) return@withLock false
            val nextUndo = state.compressionUndo?.takeUnless { clusterId in it.createdClusterIds }
            writeLocked(state.copy(clusters = nextClusters, compressionUndo = nextUndo))
            true
        }
    }

    /** 删除单条原始快照，同时清除包含其内容的检索信息和撤销副本。 */
    suspend fun deleteRawSnapshot(clusterId: String, entryId: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readLocked()
            val cluster = state.clusters.firstOrNull { it.id == clusterId } ?: return@withLock false
            if (cluster.rawSnapshots.none { it.id == entryId }) return@withLock false
            writeLocked(withoutIds(state, setOf(entryId)))
            true
        }
    }

    /** 修改压缩簇的主题与粗粒度摘要，不改动其底层无损 [CompressedCluster.rawSnapshots]。 */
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
                nextClusters[index] = nextClusters[index].copy(topic = cleanedTopic, summary = cleanedSummary)
                writeLocked(state.copy(clusters = nextClusters))
                true
            }
        }

    /** 单步撤销上一次仓库压缩：自动过滤已晋升回活跃层或已存在的条目，移除新生成的压缩簇。 */
    suspend fun undoCompression(activeIds: Set<String> = emptySet()): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readLocked()
            val undo = state.compressionUndo ?: return@withLock false
            val createdIds = undo.createdClusterIds.toSet()
            val remainingClusters = state.clusters.filterNot { it.id in createdIds }
            val occupiedIds = buildSet {
                addAll(activeIds)
                state.entries.forEach { add(it.entry.id) }
                remainingClusters.forEach { cluster -> cluster.rawSnapshots.forEach { add(it.id) } }
            }
            // 旧版撤销记录可能还包含后来已被删除的成员，不能将其重新写回。
            val liveIds = state.clusters.filter { it.id in createdIds }
                .flatMapTo(HashSet()) { cluster -> cluster.rawSnapshots.map { it.id } }
            val restored = undo.replacedEntries.filter { it.entry.id in liveIds && it.entry.id !in occupiedIds }
            val nextEntries = state.entries + restored
            writeLocked(
                state.copy(
                    entries = nextEntries,
                    clusters = remainingClusters,
                    compressionUndo = null,
                ),
            )
            true
        }
    }

    internal suspend fun applyCompressionPlan(
        plan: MemoryWarehouseCompression.Plan,
        nowMs: Long = this.nowMs(),
    ): Boolean = withContext(Dispatchers.IO) {
        if (plan.isEmpty) return@withContext false
        mutex.withLock {
            val state = readLocked()
            val currentById = state.entries.associateBy { it.entry.id }
            // 模型请求期间可能修改了同 ID 的正文，提交前在写锁内比对整个候选条目。
            if (plan.replacedEntries.any { currentById[it.entry.id] != it }) return@withLock false
            val replacedSet = plan.replacedEntries.mapTo(HashSet()) { it.entry.id }
            val remainingEntries = state.entries.filterNot { it.entry.id in replacedSet }
            val nextClusters = state.clusters + plan.clusters
            val undo = WarehouseCompressionUndo(
                createdAt = nowMs,
                replacedEntries = plan.replacedEntries,
                createdClusterIds = plan.clusters.map { it.id },
            )
            writeLocked(
                state.copy(
                    entries = remainingEntries,
                    clusters = nextClusters,
                    compressionUndo = undo,
                    lastCompressionFailedAt = 0L,
                    lastEmptyCompressionAt = 0L,
                ),
            )
            true
        }
    }

    internal suspend fun recordCompressionFailure(nowMs: Long = this.nowMs()) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readLocked()
            writeLocked(state.copy(lastCompressionFailedAt = nowMs))
        }
    }

    internal suspend fun recordEmptyCompression(nowMs: Long) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readLocked()
            writeLocked(state.copy(lastEmptyCompressionAt = nowMs))
        }
    }

    internal suspend fun incrementClusterRecall(clusterIds: Collection<String>) = withContext(Dispatchers.IO) {
        if (clusterIds.isEmpty()) return@withContext
        val targets = clusterIds.toSet()
        mutex.withLock {
            val state = readLocked()
            if (state.clusters.none { it.id in targets }) return@withLock
            val nextClusters = state.clusters.map { cluster ->
                if (cluster.id in targets) cluster.copy(recallCount = cluster.recallCount + 1) else cluster
            }
            writeLocked(state.copy(clusters = nextClusters))
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        mutex.withLock {
            writeLocked(MemoryWarehouseState())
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
        cachedState = digest to state
        return state
    }

    private fun writeLocked(state: MemoryWarehouseState) {
        // 拆回、撤销、迁入和压缩都不能靠静默淘汰其他记忆来腾出位置。
        if (state.entries.size > MemoryTiering.MAX_WAREHOUSE_ENTRIES ||
            state.clusters.size > MemoryTiering.MAX_COMPRESSED_CLUSTERS
        ) {
            throw AppTextException(R.string.memory_warehouse_full)
        }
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

        private fun withoutIds(
            state: MemoryWarehouseState,
            removeIds: Set<String>,
            reservedSlots: Int = 0,
        ): MemoryWarehouseState {
            if (removeIds.isEmpty()) return state
            val entries = state.entries.filterNotTo(mutableListOf()) { it.entry.id in removeIds }
            val existing = entries.mapTo(HashSet()) { it.entry.id }
            val clusters = state.clusters.mapNotNull { cluster ->
                val kept = cluster.rawSnapshots.filterNot { it.id in removeIds }
                when {
                    kept.size == cluster.rawSnapshots.size -> cluster
                    kept.isEmpty() -> null
                    kept.size == 1 && kept.single().id in existing -> null
                    kept.size == 1 && entries.size + reservedSlots < MemoryTiering.MAX_WAREHOUSE_ENTRIES -> {
                        val survivor = kept.single()
                        entries += WarehouseEntry(
                            entry = survivor,
                            archivedAt = cluster.compressedAt,
                            archivedAtTurn = cluster.compressedAtTurn,
                            reason = cluster.snapshotReasons[survivor.id] ?: WarehouseReason.STALE_UNREFERENCED,
                        )
                        existing += survivor.id
                        null
                    }
                    // 仓库已满时保留单条组，仍允许用户删除或晋升其余成员。
                    else -> cluster.withRemainingSnapshots(kept)
                }
            }
            val undo = state.compressionUndo?.let { last ->
                val created = clusters.filter { it.id in last.createdClusterIds }
                if (created.isEmpty()) return@let null
                val ids = created.flatMapTo(HashSet()) { cluster -> cluster.rawSnapshots.map { it.id } }
                last.copy(
                    replacedEntries = last.replacedEntries.filter { it.entry.id in ids },
                    createdClusterIds = created.map { it.id },
                )
            }
            return state.copy(entries = entries, clusters = clusters, compressionUndo = undo)
        }

        private fun sha256(bytes: ByteArray): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(bytes)
    }
}
