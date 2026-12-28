package com.simplechat.app.memory

import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
data class MemoryUndoSnapshot(
    val id: String = UUID.randomUUID().toString(),
    val createdAt: Long = System.currentTimeMillis(),
    val kind: String = KIND_CONSOLIDATION,
    val summary: String = "",
    val entriesBefore: List<MemoryEntry>,
    val activeCountBefore: Int = entriesBefore.size,
    val activeCountAfter: Int = 0,
    /** 只记录本次改变的条目，null 表示从活跃区移走。未涉及的条目由当前库决定。 */
    val changesAfter: Map<String, MemoryEntry?> = emptyMap(),
) {
    companion object {
        const val KIND_CONSOLIDATION = "consolidation"
        const val KIND_DELETE = "delete"
        const val KIND_ARCHIVE = "archive"
    }
}

/**
 * 面向界面与撤回流程的统一近 3 次操作历史视图：
 * 优先返回新版 [MemoryState.consolidationUndoHistory]；若为空但仍存在升级前遗留的
 * [MemoryState.consolidationUndoEntries]，则即时折算为一条 `id = "legacy"` 的撤回记录。
 */
val MemoryState.effectiveUndoHistory: List<MemoryUndoSnapshot>
    get() = when {
        consolidationUndoHistory.isNotEmpty() -> consolidationUndoHistory.take(MemoryRules.MAX_UNDO_HISTORY)
        consolidationUndoEntries != null -> listOf(
            MemoryUndoSnapshot(
                id = "legacy",
                createdAt = 0L,
                kind = MemoryUndoSnapshot.KIND_CONSOLIDATION,
                entriesBefore = consolidationUndoEntries,
                activeCountBefore = consolidationUndoEntries.size,
                activeCountAfter = entries.size,
                changesAfter = memoryChangesAfter(consolidationUndoEntries, entries),
            ),
        )
        else -> emptyList()
    }

internal fun memoryChangesAfter(before: List<MemoryEntry>, after: List<MemoryEntry>): Map<String, MemoryEntry?> {
    val byId = after.associateBy { it.id }
    return before.filter { it.contentIdentity() != byId[it.id]?.contentIdentity() }
        .associate { it.id to byId[it.id] }
}

/** 手动归档的历史也跟随简记更新，撤回时不会找出提炼前的正文或来源摘录。 */
internal fun MemoryState.replaceArchivedOriginals(briefs: List<WarehouseEntry>): MemoryState {
    if (consolidationUndoHistory.isEmpty()) return this
    val replacements = briefs.associate { it.entry.id to it.entry }
    return copy(consolidationUndoHistory = consolidationUndoHistory.map { step ->
        step.copy(
            entriesBefore = step.entriesBefore.map { replacements[it.id] ?: it },
            summary = if (step.kind == MemoryUndoSnapshot.KIND_ARCHIVE &&
                step.changesAfter.keys.any { it in replacements }
            ) "" else step.summary,
        )
    })
}

/** 活跃区近期历史也可能留有本次被压缩的简记，删除相关副本并保留其余操作。 */
internal fun MemoryState.dropCompressedHistory(ids: Set<String>): MemoryState {
    if (ids.isEmpty()) return this
    val retained = consolidationUndoHistory.mapNotNull { step ->
        val changes = step.changesAfter - ids
        if (changes.isEmpty() && step.changesAfter.isNotEmpty()) return@mapNotNull null
        step.copy(
            entriesBefore = step.entriesBefore.filterNot { it.id in ids },
            changesAfter = changes,
            summary = if (changes.size != step.changesAfter.size) "" else step.summary,
        )
    }
    return copy(
        consolidationUndoEntries = consolidationUndoEntries?.filterNot { it.id in ids },
        consolidationUndoHistory = retained,
    )
}

/** 过期、删除或已压缩的条目不再提供归档撤回。 */
internal fun MemoryState.availableUndoHistory(
    warehouse: MemoryWarehouseState,
    nowMs: Long,
): List<MemoryUndoSnapshot> {
    val history = effectiveUndoHistory
    if (history.none { it.kind == MemoryUndoSnapshot.KIND_ARCHIVE }) return history
    val available = (warehouse.entries + warehouse.pending).associateBy { it.entry.id }
    return history.filter { step ->
        step.kind != MemoryUndoSnapshot.KIND_ARCHIVE || step.changesAfter.keys.all { id ->
            val item = available[id]
            item != null && item.archivedAt == step.createdAt && item.canRestoreAt(nowMs) &&
                item.entry.contentIdentity() == step.entriesBefore.find { it.id == id }?.archiveIdentity()
        }
    }
}

private fun MemoryEntry.archiveIdentity(): MemoryEntry =
    (if (isAdventureMemory) asAdventureMemory(archived = true) else this).contentIdentity()

/** 从最近一步倒推到目标步骤。先在内存中检查所有冲突，避免只撤回一半。 */
internal fun MemoryState.planHistoryUndo(
    snapshotId: String,
    warehouse: MemoryWarehouseState,
    nowMs: Long = System.currentTimeMillis(),
    expectedStepIds: List<String>? = null,
): Pair<MemoryState, MemoryWarehouseState>? {
    val history = availableUndoHistory(warehouse, nowMs)
    val index = history.indexOfFirst { it.id == snapshotId }
    if (index < 0) return null
    val steps = history.take(index + 1)
    // 点选节点后若历史发生变化，不能顺带撤销用户没看到的操作。
    if (expectedStepIds != null && steps.map { it.id } != expectedStepIds) return null
    val target = history[index].entriesBefore
    val targetIds = target.mapTo(HashSet()) { it.id }
    val active = entries.associateByTo(linkedMapOf()) { it.id }
    val cold = (warehouse.entries + warehouse.pending).associate { it.entry.id to it.entry }
    val unarchive = mutableSetOf<String>()
    val restored = mutableSetOf<String>()
    for (step in steps) {
        if (step.changesAfter.isEmpty()) return null
        for (before in step.entriesBefore) {
            val id = before.id
            if (id !in targetIds || id !in step.changesAfter) continue
            val current = active[id]
            if (current?.contentIdentity() != step.changesAfter[id]?.contentIdentity()) return null
            if (step.kind == MemoryUndoSnapshot.KIND_ARCHIVE) {
                // 仓库中被编辑或删除过的记录不能再用旧版本覆盖或复活。
                if (cold[id]?.contentIdentity() != before.archiveIdentity()) return null
                unarchive += id
            } else if (id in cold && id !in unarchive && current == null) {
                return null
            }
            active[id] = if (current == null) {
                if (before.category == "daily") before.copy(category = "") else before
            } else before.copy(
                remindedAt = if (current.remindAt == before.remindAt) current.remindedAt ?: before.remindedAt else before.remindedAt,
                referenceCount = current.referenceCount,
                lastReferencedTurn = current.lastReferencedTurn,
                lastReferencedAt = current.lastReferencedAt,
                decayScore = current.decayScore,
                promotedAtTurn = current.promotedAtTurn,
                promotedAt = current.promotedAt,
            )
            restored += id
        }
    }
    if (MemoryRules.exceedsCapacity(active.values)) return null
    val occupied = (active.values.filterNot { it.id in restored } + cold.values.filterNot { it.id in unarchive })
        .mapTo(HashSet(), MemoryRules::entryKey)
    if (restored.any { !occupied.add(MemoryRules.entryKey(active.getValue(it))) }) return null
    val ordered = target.mapNotNull { active[it.id] } + entries.filterNot { it.id in targetIds }
    val next = copy(
        entries = ordered,
        consolidationUndoEntries = null,
        consolidationUndoHistory = history.drop(index + 1),
        lastError = "",
    )
    return MemoryRules.invalidateChangedReceipts(this, next) to
        MemoryWarehouseStore.deduplicateAgainstActive(warehouse, unarchive)
}
