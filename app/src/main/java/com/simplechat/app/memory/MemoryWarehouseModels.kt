package com.simplechat.app.memory

import com.simplechat.app.net.MemoryMutation
import java.util.UUID
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

object WarehouseReason {
    const val STALE_UNREFERENCED = "stale_unreferenced"
    const val CAPACITY_EVICTED = "capacity_evicted"
    const val STALE_GOAL_ARCHIVED = "stale_goal_archived"
    const val MANUAL_ARCHIVED = "manual_archived"
}

@Serializable
data class WarehouseEntry(
    val entry: MemoryEntry,
    val archivedAt: Long,
    val archivedAtTurn: Long = 0L,
    val reason: String = WarehouseReason.STALE_UNREFERENCED,
    val keywords: List<String> = emptyList(),
) {
    val restoreUntilMs: Long get() = archivedAt + 7L * 24 * 60 * 60 * 1000
    fun canRestoreAt(nowMs: Long): Boolean = nowMs >= archivedAt && nowMs < restoreUntilMs
}

/** 压缩完成后仅保留可搜索的摘要，没有原文或撤销副本。 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class CompressedCluster(
    val id: String = UUID.randomUUID().toString(),
    val topic: String,
    val category: String,
    val summary: String,
    val keywords: List<String> = emptyList(),
    val compressedAt: Long,
    val compressedAtTurn: Long = 0L,
    val recallCount: Int = 0,
    // 只读取旧版压缩组的原文。升级和导入时拆成独立条目，新摘要不再写入快照。
    @EncodeDefault(EncodeDefault.Mode.NEVER) val rawSnapshots: List<MemoryEntry> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val snapshotReasons: Map<String, String> = emptyMap(),
)

internal fun CompressedCluster.legacyEntries(): List<WarehouseEntry> = rawSnapshots.map { entry ->
    WarehouseEntry(
        entry = entry,
        archivedAt = compressedAt,
        archivedAtTurn = compressedAtTurn,
        reason = snapshotReasons[entry.id] ?: WarehouseReason.STALE_UNREFERENCED,
    )
}

@Serializable
data class MemoryWarehouseState(
    val schemaVersion: Int = 2,
    val entries: List<WarehouseEntry> = emptyList(),
    val clusters: List<CompressedCluster> = emptyList(),
    val lastCompressionFailedAt: Long = 0L,
    val lastEmptyCompressionAt: Long = 0L,
    /** 仅用于交接给提炼任务，不参与检索、分类和摘要压缩。 */
    val pending: List<WarehouseEntry> = emptyList(),
    val compressionPending: Boolean = false,
    val lastDistillationFailedAt: Long = 0L,
    val lastBatchEndId: String? = null,
) {
    val textLength: Int get() = entries.sumOf { it.entry.content.length } + clusters.sumOf { it.summary.length }
    internal val compressibleLength: Int get() =
        entries.sumOf { if (it.entry.isAdventureMemory) 0 else it.entry.content.length } + clusters.sumOf { it.summary.length }
}

val MemoryWarehouseState.totalEntryCount: Int
    get() = entries.size + pending.size + clusters.size

data class PromoteResult(
    /** "promoted", "already_active", "expired", "not_found", "duplicate", "full", "disabled", or "unavailable". */
    val status: String,
    val entry: MemoryEntry? = null,
    val evictedEntry: MemoryEntry? = null,
    val mutation: MemoryMutation? = null,
) {
    val succeeded: Boolean get() = status == "promoted" || status == "already_active"
}

data class CompressionResult(
    /** "compressed", "empty", "insufficient", "skipped_backoff", "busy", "disabled", "no_credentials", or "failed". */
    val status: String,
    val clustersCreated: Int = 0,
    val entriesCompressed: Int = 0,
    val errorMessage: String? = null,
) {
    val succeeded: Boolean get() = status == "compressed" || status == "empty"
}

data class TurnUsageResult(
    val turnCounter: Long = 0L,
    val touchedCount: Int = 0,
    val migratedEntries: List<MemoryEntry> = emptyList(),
    val shouldTriggerCompression: Boolean = false,
)
