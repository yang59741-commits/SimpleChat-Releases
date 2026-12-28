package com.simplechat.app.memory

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.net.MemoryMutation
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * 调用方持有活跃区锁，跨层迁移先写目的端，成功后才清理来源。
 * 活跃区的持久化、缓存与通知始终经由 MemoryStore 的同一个写入入口。
 */
internal class MemoryWarehouseTransfers(
    private val nowMs: () -> Long,
    private val writeLocked: (MemoryState, MemoryState) -> Unit,
) {
    suspend fun archiveStaleGoalsLocked(
        state: MemoryState,
        warehouseStore: MemoryWarehouseStore?,
        reviewed: List<MemoryEntry>,
    ): Int {
        val now = nowMs()
        val (planned, removedCount) = MemoryStaleness.removeReviewed(state, reviewed, now)
        if (removedCount == 0) return 0
        val remainingIds = planned.entries.mapTo(HashSet()) { it.id }
        val removedGoals = state.entries.filterNot { it.id in remainingIds }
        val next = if (warehouseStore != null) {
            warehouseStore.enqueue(
                removedGoals.map { goal ->
                    WarehouseEntry(
                        entry = goal,
                        archivedAt = now,
                        archivedAtTurn = state.globalTurnCounter,
                        reason = WarehouseReason.STALE_GOAL_ARCHIVED,
                    )
                },
            )
            planned.copy(archivedGoals = emptyList())
        } else {
            planned
        }
        writeLocked(state, MemoryRules.invalidateChangedReceipts(state, next))
        return removedCount
    }

    suspend fun archiveLocked(
        state: MemoryState,
        ws: MemoryWarehouseStore,
        id: String,
        reason: String,
    ): Boolean {
        val target = state.entries.firstOrNull { it.id == id } ?: return false
        if (MemoryReminderTime.isPendingReminder(target)) {
            throw AppTextException(R.string.memory_warehouse_pending_reminder)
        }
        val now = nowMs()
        ws.enqueue(
            listOf(
                WarehouseEntry(
                    entry = target,
                    archivedAt = now,
                    archivedAtTurn = state.globalTurnCounter,
                    reason = reason,
                ),
            ),
        )
        val remaining = state.entries.filterNot { it.id == id }
        val history = MemoryRules.pushUndoHistory(
            state = state,
            kind = MemoryUndoSnapshot.KIND_ARCHIVE,
            summary = MemoryRules.undoSummaryForEntries(listOf(target)),
            entriesAfter = remaining,
            nowMs = now,
        )
        val next = state.copy(
            entries = remaining,
            consolidationUndoHistory = history,
            lastError = "",
        )
        writeLocked(state, MemoryRules.invalidateChangedReceipts(state, next))
        return true
    }

    suspend fun promoteLocked(
        state: MemoryState,
        warehouseStore: MemoryWarehouseStore?,
        entryId: String,
        recordMutation: Boolean,
        onCommitted: ((MemoryMutation) -> Unit)?,
    ): PromoteResult {
        val now = nowMs()
        val alreadyActive = state.entries.firstOrNull { it.id == entryId }
        if (alreadyActive != null) {
            val touched = alreadyActive.copy(
                referenceCount = alreadyActive.referenceCount + 1,
                lastReferencedTurn = state.globalTurnCounter,
                lastReferencedAt = now,
                decayScore = maxOf(
                    MemoryTiering.effectiveScore(alreadyActive, state.globalTurnCounter) +
                        MemoryTiering.WEIGHT_TOOL_RECALL_OR_UPDATE,
                    MemoryTiering.PROMOTED_MIN_DECAY_SCORE,
                ),
            )
            val next = state.copy(
                entries = state.entries.map { if (it.id == entryId) touched else it },
            )
            writeLocked(state, next)
            warehouseStore?.let { ws -> runCatching { ws.pruneActiveDuplicates(setOf(entryId)) } }
            return PromoteResult("already_active", entry = touched)
        }
        val ws = warehouseStore ?: return PromoteResult("not_found")
        val warehouse = ws.read()
        val found = warehouse.entries.firstOrNull { it.entry.id == entryId }
            ?: warehouse.pending.firstOrNull { it.entry.id == entryId }
            ?: return PromoteResult("not_found")
        if (!found.canRestoreAt(now)) return PromoteResult("expired")
        val rawEntry = found.entry.let { if (it.category == "daily") it.copy(category = "") else it }
        val sameContent = state.entries.firstOrNull { MemoryRules.entryKey(it) == MemoryRules.entryKey(rawEntry) }
        if (sameContent != null) {
            return PromoteResult("duplicate", entry = sameContent)
        }
        val victim = if (MemoryRules.atCapacity(state.entries, rawEntry.isAdventureMemory)) {
            MemoryTiering.selectEvictionVictim(state.entries, state.globalTurnCounter, adventure = rawEntry.isAdventureMemory)
                ?: return PromoteResult("full")
        } else {
            null
        }
        val promoted = MemoryTiering.promoteEntry(rawEntry, state.globalTurnCounter, now)
        currentCoroutineContext().ensureActive()
        var committedMutation: MemoryMutation? = null
        withContext(NonCancellable) {
            // Step 1: stage capacity eviction victim into warehouse while keeping rawEntry in warehouse.
            if (victim != null) {
                ws.enqueue(
                    listOf(
                        WarehouseEntry(
                            entry = victim,
                            archivedAt = now,
                            archivedAtTurn = state.globalTurnCounter,
                            reason = WarehouseReason.CAPACITY_EVICTED,
                        ),
                    ),
                )
            }
            // Step 2: commit updated Active list to SharedPreferences.
            val nextEntries = (if (victim != null) state.entries.filterNot { it.id == victim.id } else state.entries) + promoted
            val nextUndo = state.undoOperations.toMutableMap()
            if (victim != null) nextUndo.remove(victim.id)
            if (recordMutation) {
                val operationId = UUID.randomUUID().toString()
                committedMutation = MemoryMutation(
                    action = "restored",
                    memoryId = promoted.id,
                    topic = promoted.topic,
                    content = promoted.content,
                    category = promoted.category,
                    sourceConversationId = promoted.sourceConversationId,
                    sourceMessageId = promoted.sourceMessageId,
                    pinned = promoted.pinned,
                    operationId = operationId,
                    remindAt = promoted.remindAt,
                    evidence = promoted.evidence,
                )
                nextUndo.remove(promoted.id)
                nextUndo[promoted.id] = operationId
            }
            val nextState = state.copy(
                entries = nextEntries,
                undoOperations = nextUndo,
                lastError = "",
            )
            writeLocked(state, nextState)
            // Step 3: clean up the staged copy only after the active write succeeds.
            ws.pruneActiveDuplicates(nextEntries.mapTo(HashSet()) { it.id })
            committedMutation?.let { onCommitted?.invoke(it) }
        }
        return PromoteResult(
            status = "promoted",
            entry = promoted,
            evictedEntry = victim,
            mutation = committedMutation,
        )
    }

    suspend fun recordTurnUsageLocked(
        state: MemoryState,
        ws: MemoryWarehouseStore?,
        conversationId: String,
        userText: String,
        citedMemoryIds: Set<String>,
        recalledOrUpdatedIds: Set<String>,
        semanticScores: Map<String, Float>,
        nowMs: Long,
    ): TurnUsageResult {
        if (!state.enabled || (conversationId.isNotBlank() && conversationId in state.pausedConversationIds)) {
            return TurnUsageResult(turnCounter = state.globalTurnCounter)
        }
        val nextTurn = state.globalTurnCounter + 1L
        val hits = MemoryTiering.collectTurnHits(
            activeEntries = state.entries,
            citedMemoryIds = citedMemoryIds,
            recalledOrUpdatedIds = recalledOrUpdatedIds,
            userText = userText,
            semanticScores = semanticScores,
        )
        val touchedEntries = MemoryTiering.applyTurnHits(state.entries, hits, nextTurn, nowMs)
        val migrated = if (ws != null && state.writeMode != MemoryWriteMode.READ_ONLY) {
            MemoryTiering.selectStaleMigrations(touchedEntries, nextTurn, nowMs)
        } else {
            emptyList()
        }
        if (migrated.isNotEmpty() && ws != null) {
            ws.enqueue(migrated.map { entry ->
                WarehouseEntry(
                    entry = entry,
                    archivedAt = nowMs,
                    archivedAtTurn = nextTurn,
                    reason = WarehouseReason.STALE_UNREFERENCED,
                )
            })
        }
        val migratedIds = migrated.mapTo(HashSet()) { it.id }
        val remainingEntries = if (migratedIds.isEmpty()) {
            touchedEntries
        } else {
            touchedEntries.filterNot { it.id in migratedIds }
        }
        val nextState = MemoryRules.invalidateChangedReceipts(
            state,
            state.copy(
                entries = remainingEntries,
                globalTurnCounter = nextTurn,
            ),
        )
        writeLocked(state, nextState)
        val shouldCompress = ws != null && state.writeMode != MemoryWriteMode.READ_ONLY &&
            MemoryTiering.canAutoCompress(ws.read(), nowMs)
        return TurnUsageResult(
            turnCounter = nextTurn,
            touchedCount = hits.size,
            migratedEntries = migrated,
            shouldTriggerCompression = shouldCompress,
        )
    }

    /** 升级后一次性将遗留的 `MemoryState.archivedGoals` 迁入公共记忆仓库（目的端先行，零丢失）。 */
    suspend fun migrateLegacyArchivedGoalsLocked(state: MemoryState, warehouseStore: MemoryWarehouseStore?): MemoryState {
        val ws = warehouseStore ?: return state
        if (state.archivedGoals.isEmpty()) return state
        val warehouseState = runCatching { ws.read() }.getOrNull() ?: return state
        val activeIds = state.entries.mapTo(HashSet(state.entries.size)) { it.id }
        val existingWarehouseIds = buildSet {
            warehouseState.entries.forEach { add(it.entry.id) }
            warehouseState.pending.forEach { add(it.entry.id) }
        }
        val now = nowMs()
        val toMigrate = state.archivedGoals
            .distinctBy { it.id }
            .filter { it.id !in activeIds && it.id !in existingWarehouseIds }
            .map { goal ->
                WarehouseEntry(
                    entry = goal,
                    archivedAt = now,
                    archivedAtTurn = state.globalTurnCounter,
                    reason = WarehouseReason.STALE_GOAL_ARCHIVED,
                )
            }
        if (toMigrate.isNotEmpty()) {
            val migratedOk = runCatching { ws.enqueue(toMigrate) }.isSuccess
            if (!migratedOk) return state
        }
        val next = state.copy(archivedGoals = emptyList())
        writeLocked(state, next)
        return next
    }
}
