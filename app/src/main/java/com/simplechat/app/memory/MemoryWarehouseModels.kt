package com.simplechat.app.memory

import com.simplechat.app.net.MemoryMutation
import java.util.UUID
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
)

@Serializable
data class CompressedCluster(
    val id: String = UUID.randomUUID().toString(),
    val topic: String,
    val category: String,
    /** Coarse summary synthesized from homogeneous rawSnapshots (1..500 chars). */
    val summary: String,
    /** Extracted search keywords / synonyms (<= 12 items, <= 30 chars each) for deep lexical recall. */
    val keywords: List<String> = emptyList(),
    val compressedAt: Long,
    val compressedAtTurn: Long = 0L,
    /** Lossless original MemoryEntry snapshots preserved underneath for Reversible Forgetting. */
    val rawSnapshots: List<MemoryEntry>,
    /** Original WarehouseReason per rawSnapshot.id for faithful undo/unwrap. */
    val snapshotReasons: Map<String, String> = emptyMap(),
    val recallCount: Int = 0,
)

/** 成员变化后旧的主题、摘要和关键词都可能含有已移除的事实，只从剩余快照生成预览。 */
internal fun CompressedCluster.withRemainingSnapshots(remaining: List<MemoryEntry>): CompressedCluster {
    val first = remaining.first()
    val share = (MemoryWarehouseCompression.MAX_SUMMARY_LENGTH - remaining.size + 1) / remaining.size
    val ids = remaining.mapTo(HashSet()) { it.id }
    return copy(
        topic = MemoryRules.cleanTopic(first.topic).ifBlank { first.content.take(16) },
        category = first.category.takeIf { category -> remaining.all { it.category == category } }.orEmpty(),
        summary = remaining.joinToString("\n") { it.content.take(share) },
        keywords = emptyList(),
        rawSnapshots = remaining,
        snapshotReasons = snapshotReasons.filterKeys { it in ids },
    )
}

@Serializable
data class WarehouseCompressionUndo(
    val createdAt: Long,
    val replacedEntries: List<WarehouseEntry>,
    val createdClusterIds: List<String>,
)

@Serializable
data class MemoryWarehouseState(
    val schemaVersion: Int = 1,
    val entries: List<WarehouseEntry> = emptyList(),
    val clusters: List<CompressedCluster> = emptyList(),
    val compressionUndo: WarehouseCompressionUndo? = null,
    val lastCompressionFailedAt: Long = 0L,
    val lastEmptyCompressionAt: Long = 0L,
)

val MemoryWarehouseState.totalEntryCount: Int
    get() = entries.size + clusters.sumOf { it.rawSnapshots.size }

data class PromoteResult(
    /** "promoted", "already_active", "not_found", "duplicate", "full", "disabled", or "unavailable". */
    val status: String,
    val entry: MemoryEntry? = null,
    val evictedEntry: MemoryEntry? = null,
    val mutation: MemoryMutation? = null,
    val fromClusterId: String? = null,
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
