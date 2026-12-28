package com.simplechat.app.memory

import android.content.Context
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.LocaleHelper

/** 由 MemoryStore 持有活跃区写锁后调用，归档与活跃区写入共用同一快照。 */
internal class MemoryEntryWriter(
    private val warehouseStore: MemoryWarehouseStore?,
    private val nowMs: () -> Long,
    private val appContext: Context?,
    private val writeLocked: (MemoryState, MemoryState) -> Unit,
) {
    suspend fun upsertLocked(
        state: MemoryState,
        input: MemoryEntry,
        original: MemoryEntry?,
        adventure: Boolean,
    ): Boolean {
        val current = state.entries.firstOrNull { it.id == input.id }
        val entry = input.forMemoryEdit(current, archived = false)
        if (adventure) {
            val id = entry.sourceConversationId
            if (!state.enabled || state.writeMode == MemoryWriteMode.READ_ONLY || id in state.pausedConversationIds) {
                return false
            }
            fun matches(memory: MemoryEntry) = memory.sourceConversationId == id && memory.isAdventureMemory
            if (state.entries.any(::matches)) return true
            val warehouse = warehouseStore?.read()
            if (warehouse != null && (warehouse.pending.any { matches(it.entry) } || warehouse.entries.any { matches(it.entry) })) {
                return true
            }
        }
        val content = MemoryRules.clean(entry.content)
        val topic = MemoryRules.cleanTopic(entry.topic)
        val category = entry.category.takeIf { it in MemoryRules.CATEGORIES }.orEmpty()
        if (entry.id.isBlank()) throw AppTextException(R.string.err_memory_id_empty)
        val key = MemoryRules.entryKey(entry)
        val duplicate = state.entries.firstOrNull { it.id != entry.id && MemoryRules.entryKey(it) == key }
        if (duplicate != null) {
            if (adventure) return false
            throw AppTextException(R.string.err_memory_duplicate)
        }
        val now = nowMs()
        val victim = if (current == null && MemoryRules.atCapacity(state.entries, entry.isAdventureMemory)) {
            val candidate = MemoryTiering.selectEvictionVictim(state.entries, state.globalTurnCounter, adventure = entry.isAdventureMemory)
            if (adventure && (candidate == null || warehouseStore == null)) return false
            candidate ?: throw AppTextException(R.string.err_memory_full)
        } else {
            null
        }
        val preserveReminder = original != null && current != null && entry.remindAt == original.remindAt
        val createdAt = current?.createdAt?.takeIf { it > 0L }
            ?: entry.createdAt.takeIf { it > 0L }
            ?: now
        val origin = entry.origin.ifBlank {
            current?.origin?.ifBlank { MemoryOrigin.MANUAL } ?: MemoryOrigin.MANUAL
        }
        val next = entry.copy(
            content = content,
            topic = topic,
            category = category,
            updatedAt = now,
            remindAt = if (preserveReminder) current.remindAt else entry.remindAt,
            remindedAt = if (preserveReminder) current.remindedAt else entry.remindedAt,
            createdAt = createdAt,
            origin = origin,
            referenceCount = current?.referenceCount ?: entry.referenceCount,
            lastReferencedTurn = current?.lastReferencedTurn ?: state.globalTurnCounter,
            lastReferencedAt = current?.lastReferencedAt ?: now,
            decayScore = current?.decayScore ?: MemoryTiering.INITIAL_DECAY_SCORE,
            promotedAtTurn = current?.promotedAtTurn ?: entry.promotedAtTurn,
            promotedAt = current?.promotedAt ?: entry.promotedAt,
            createdAtTurn = if (current == null) state.globalTurnCounter else current.createdAtTurn,
        )
        if (victim != null && warehouseStore != null) {
            warehouseStore.enqueue(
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
        val nextEntries = if (current != null) {
            state.entries.map { if (it.id == entry.id) next else it }
        } else {
            (if (victim != null) state.entries.filterNot { it.id == victim.id } else state.entries) + next
        }
        val nextState = state.copy(entries = nextEntries, lastError = "")
        if (nextState != state) {
            writeLocked(state, MemoryRules.invalidateChangedReceipts(state, nextState))
        }
        return true
    }

    suspend fun saveSuggestionsLocked(
        initialState: MemoryState,
        candidates: List<VoiceMemoryExtractor.Candidate>,
        origin: String,
    ): MemoryBatchSaveResult {
        var state = initialState
        var savedCount = 0
        var firstError: String? = null
        val processed = mutableListOf<VoiceMemoryExtractor.Candidate>()
        val evicted = mutableListOf<MemoryEntry>()
        val now = nowMs()
        for (item in candidates) {
            val (next, result) = try {
                MemoryRules.confirmSuggestion(state, item, origin, now)
            } catch (error: AppTextException) {
                if (firstError == null) firstError = resolveError(error)
                continue
            }
            if (next != state) {
                state = next
                savedCount++
                processed += item
                result.evictedEntry?.let(evicted::add)
            } else if (result.status == "existing") {
                processed += item
            } else if (firstError == null) {
                val error = when (result.status) {
                    "update_required" -> R.string.err_memory_duplicate
                    "full" -> R.string.err_memory_full
                    "conflict", "not_found" -> R.string.memory_consolidate_conflict
                    else -> R.string.memory_op_failed
                }
                firstError = resolveError(AppTextException(error))
            }
        }
        if (state != initialState) {
            if (evicted.isNotEmpty() && warehouseStore != null) {
                warehouseStore.enqueue(
                    evicted.map { entry ->
                        WarehouseEntry(
                            entry = entry,
                            archivedAt = now,
                            archivedAtTurn = state.globalTurnCounter,
                            reason = WarehouseReason.CAPACITY_EVICTED,
                        )
                    },
                )
            }
            writeLocked(initialState, MemoryRules.invalidateChangedReceipts(initialState, state))
        }
        return MemoryBatchSaveResult(savedCount, firstError, processed)
    }

    private fun resolveError(error: AppTextException): String = appContext?.let { context ->
        runCatching {
            val localized = LocaleHelper.localizedContext(context)
            val args = error.text.args.toTypedArray()
            if (args.isEmpty()) localized.getString(error.text.resId)
            else localized.getString(error.text.resId, *args)
        }.getOrNull()
    } ?: error.message ?: "Memory error"
}
