package com.simplechat.app.memory

import android.content.Context
import android.content.SharedPreferences
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.data.SecretBox
import com.simplechat.app.net.MemoryMutation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class MemoryStore internal constructor(
    private val prefs: SharedPreferences,
    private val encrypt: (String) -> String?,
    private val decrypt: (String) -> String,
    private val appContext: Context? = null,
    internal val warehouseStore: MemoryWarehouseStore? = null,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    constructor(context: Context, warehouseStore: MemoryWarehouseStore? = null) : this(
        prefs = context.applicationContext.getSharedPreferences("simplechat_memory", Context.MODE_PRIVATE),
        encrypt = SecretBox::encrypt,
        decrypt = SecretBox::decrypt,
        appContext = context.applicationContext,
        warehouseStore = warehouseStore,
    )

    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val transfers = MemoryWarehouseTransfers(nowMs, ::writeLocked)

    // 初始界面无需等待读写锁，只读已确认密文对应的快照。
    @Volatile
    private var cachedState: Pair<String, MemoryState>? = null

    val flow: Flow<MemoryState> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == STATE_KEY) trySend(Unit) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(Unit)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.map { read() }

    fun cachedStateOrNull(): MemoryState? =
        cachedState?.takeIf { (encrypted, _) -> prefs.getString(STATE_KEY, null) == encrypted }?.second

    suspend fun read(): MemoryState = withLockedState { it }

    /** 跨层操作始终先锁活跃区再锁仓库。只用于本地读写，网络请求放在锁外。 */
    internal suspend fun <T> withLockedState(block: suspend (MemoryState) -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock { block(readActiveLocked()) }
    }

    /** 读取去重后的公共记忆仓库视图（崩溃残留时 Active 优先）。 */
    suspend fun readWarehouse(): MemoryWarehouseState = withContext(Dispatchers.IO) {
        val ws = warehouseStore ?: return@withContext MemoryWarehouseState()
        mutex.withLock {
            val state = readActiveLocked()
            val activeIds = state.entries.mapTo(HashSet(state.entries.size)) { it.id }
            ws.readDeduplicated(activeIds)
        }
    }

    suspend fun setEnabled(enabled: Boolean) = update {
        if (enabled) it.copy(enabled = true) else it.copy(enabled = false, chatSuggestionQueue = emptyMap(), voiceSuggestionQueue = emptyMap())
    }

    suspend fun setAutoExtractSuggestions(enabled: Boolean) = update { it.copy(autoExtractSuggestions = enabled) }

    internal suspend fun updateSuggestionQueue(id: String, voice: Boolean,
        transform: (List<VoiceMemoryExtractor.Candidate>) -> List<VoiceMemoryExtractor.Candidate>) = update { state ->
        val queue = if (voice) state.voiceSuggestionQueue else state.chatSuggestionQueue
        val next = if (state.enabled && id !in state.pausedConversationIds &&
            (state.writeMode == MemoryWriteMode.HYBRID || voice && state.writeMode == MemoryWriteMode.AUTO))
            transform(queue[id].orEmpty()) else emptyList()
        val result = if (next.isEmpty()) queue - id else queue + (id to next)
        if (voice) state.copy(voiceSuggestionQueue = result) else state.copy(chatSuggestionQueue = result)
    }

    suspend fun setWriteMode(mode: String) {
        if (mode !in MemoryWriteMode.ALL) return
        update { state ->
            state.copy(writeMode = mode,
                chatSuggestionQueue = if (mode == MemoryWriteMode.HYBRID) state.chatSuggestionQueue else emptyMap(),
                voiceSuggestionQueue = if (mode == MemoryWriteMode.READ_ONLY) emptyMap() else state.voiceSuggestionQueue)
        }
    }

    suspend fun setRemindersEnabled(enabled: Boolean) = update {
        if (it.remindersEnabled == enabled) it else it.copy(remindersEnabled = enabled)
    }

    suspend fun setBackgroundReminderCloud(enabled: Boolean) = update {
        if (it.backgroundReminderCloud == enabled) it else it.copy(backgroundReminderCloud = enabled)
    }

    suspend fun setConversationPaused(conversationId: String, paused: Boolean) {
        val id = conversationId.trim()
        if (id.isEmpty()) return
        update { state ->
            val next = if (paused) state.pausedConversationIds + id else state.pausedConversationIds - id
            if (paused) state.copy(pausedConversationIds = next, chatSuggestionQueue = state.chatSuggestionQueue - id,
                voiceSuggestionQueue = state.voiceSuggestionQueue - id) else state.copy(pausedConversationIds = next)
        }
    }

    suspend fun removePausedConversations(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val toRemove = ids.toSet()
        update { state ->
            val next = state.pausedConversationIds - toRemove
            state.copy(pausedConversationIds = next, chatSuggestionQueue = state.chatSuggestionQueue - toRemove,
                voiceSuggestionQueue = state.voiceSuggestionQueue - toRemove)
        }
    }

    suspend fun clearPausedConversations() = update { state ->
        state.copy(pausedConversationIds = emptySet(), chatSuggestionQueue = emptyMap(), voiceSuggestionQueue = emptyMap())
    }

    suspend fun undoConsolidation(): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readActiveLocked()
            val latest = state.effectiveUndoHistory.firstOrNull() ?: return@withLock false
            applyUndoHistorySnapshotLocked(state, latest.id)
        }
    }

    /**
     * 按历史快照 ID 回退活跃记忆状态（最多保留近 3 次撤回操作）：
     * 保留已投递提醒的 `remindedAt`，弹出 `0..idx` 记录并保留更早记录，同时清理公共仓库中的同 ID 副本。
     */
    suspend fun undoHistorySnapshot(snapshotId: String, expectedStepIds: List<String>? = null): Boolean = withContext(Dispatchers.IO) {
        if (snapshotId.isBlank()) return@withContext false
        mutex.withLock {
            val state = readActiveLocked()
            applyUndoHistorySnapshotLocked(state, snapshotId, expectedStepIds)
        }
    }

    private suspend fun applyUndoHistorySnapshotLocked(
        state: MemoryState,
        snapshotId: String,
        expectedStepIds: List<String>? = null,
    ): Boolean {
        fun commit(warehouse: MemoryWarehouseState): Pair<MemoryWarehouseState, Boolean> {
            val (next, remaining) = state.planHistoryUndo(snapshotId, warehouse, nowMs(), expectedStepIds)
                ?: return warehouse to false
            // 两层锁内核对仓库版本，先落活跃区，再清理实际撤回的归档。
            writeLocked(state, next)
            return remaining to true
        }
        return warehouseStore?.restore(::commit) ?: commit(MemoryWarehouseState()).second
    }

    suspend fun upsert(entry: MemoryEntry, original: MemoryEntry? = null) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readActiveLocked()
            val content = MemoryRules.clean(entry.content)
            val topic = MemoryRules.cleanTopic(entry.topic)
            val category = entry.category.takeIf { it in MemoryRules.CATEGORIES }.orEmpty()
            if (entry.id.isBlank()) throw AppTextException(R.string.err_memory_id_empty)
            val duplicate = state.entries.firstOrNull { it.id != entry.id && MemoryRules.key(it.content) == MemoryRules.key(content) }
            if (duplicate != null) throw AppTextException(R.string.err_memory_duplicate)
            val current = state.entries.firstOrNull { it.id == entry.id }
            val now = nowMs()
            val victim = if (current == null && state.entries.size >= MemoryRules.MAX_ENTRIES) {
                MemoryTiering.selectEvictionVictim(state.entries, state.globalTurnCounter)
                    ?: throw AppTextException(R.string.err_memory_full)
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
        }
    }

    internal suspend fun saveSuggestions(
        candidates: List<VoiceMemoryExtractor.Candidate>,
        origin: String,
    ): MemoryBatchSaveResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val initialState = readActiveLocked()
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
            MemoryBatchSaveResult(savedCount, firstError, processed)
        }
    }

    suspend fun setPinned(id: String, pinned: Boolean) = update { state ->
        state.copy(entries = state.entries.map { if (it.id == id) it.copy(pinned = pinned) else it })
    }

    internal suspend fun applyReminderAction(id: String, expectedAt: Long, snooze: Boolean) = update { state ->
        if (!state.enabled || !state.remindersEnabled) return@update state
        state.copy(entries = state.entries.map { entry ->
            if (entry.id == id) MemoryReminderTime.applyAction(entry, expectedAt, snooze, System.currentTimeMillis()) else entry
        })
    }

    internal suspend fun applyConsolidation(plan: MemoryConsolidation.Plan): Boolean = restore { state ->
        val applied = plan.applyTo(state) ?: return@restore state to false
        val topics = plan.changes.map { it.topic.trim() }.filter { it.isNotEmpty() }.distinct()
        val summary = when {
            topics.isEmpty() -> ""
            topics.size <= 2 -> topics.joinToString("、").take(60)
            else -> "${topics.take(2).joinToString("、")} 等 ${plan.changes.size} 项".take(60)
        }
        val history = MemoryRules.pushUndoHistory(
            state = state,
            kind = MemoryUndoSnapshot.KIND_CONSOLIDATION,
            summary = summary,
            entriesAfter = applied.entries,
            nowMs = nowMs(),
        )
        applied.copy(
            consolidationUndoEntries = null,
            consolidationUndoHistory = history,
        ) to true
    }

    internal suspend fun undoMutation(mutation: MemoryMutation): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readActiveLocked()
            val id = mutation.memoryId
            val now = nowMs()
            if (mutation.action == "restored") {
                if (!mutation.canUndo || state.undoOperations[id] != mutation.operationId) return@withLock false
                val current = state.entries.firstOrNull { it.id == id } ?: return@withLock false
                if (warehouseStore != null) {
                    warehouseStore.enqueue(
                        listOf(
                            WarehouseEntry(
                                entry = current,
                                archivedAt = now,
                                archivedAtTurn = state.globalTurnCounter,
                                reason = WarehouseReason.MANUAL_ARCHIVED,
                            ),
                        ),
                    )
                }
                val next = state.copy(
                    entries = state.entries.filterNot { it.id == id },
                    undoOperations = state.undoOperations - id,
                    lastError = "",
                )
                writeLocked(state, MemoryRules.invalidateChangedReceipts(state, next))
                return@withLock true
            }
            val (next, evicted) = MemoryRules.undoMutationWithEviction(state, mutation)
            if (next == null) return@withLock false
            if (evicted != null && warehouseStore != null) {
                warehouseStore.enqueue(
                    listOf(
                        WarehouseEntry(
                            entry = evicted,
                            archivedAt = now,
                            archivedAtTurn = state.globalTurnCounter,
                            reason = WarehouseReason.CAPACITY_EVICTED,
                        ),
                    ),
                )
            }
            writeLocked(state, MemoryRules.invalidateChangedReceipts(state, next))
            true
        }
    }

    suspend fun delete(id: String) = update { state ->
        val removed = state.entries.firstOrNull { it.id == id } ?: return@update state
        val remaining = state.entries.filterNot { it.id == id }
        val history = MemoryRules.pushUndoHistory(
            state = state,
            kind = MemoryUndoSnapshot.KIND_DELETE,
            summary = MemoryRules.undoSummaryForEntries(listOf(removed)),
            entriesAfter = remaining,
            nowMs = nowMs(),
        )
        state.copy(entries = remaining, consolidationUndoHistory = history)
    }

    internal suspend fun deleteSelected(ids: Set<String>) = update { state ->
        if (ids.isEmpty()) return@update state
        val removed = state.entries.filter { it.id in ids }
        if (removed.isEmpty()) return@update state
        val remaining = state.entries.filterNot { it.id in ids }
        val history = MemoryRules.pushUndoHistory(
            state = state,
            kind = MemoryUndoSnapshot.KIND_DELETE,
            summary = MemoryRules.undoSummaryForEntries(removed),
            entriesAfter = remaining,
            nowMs = nowMs(),
        )
        state.copy(entries = remaining, consolidationUndoHistory = history)
    }

    internal suspend fun setCategory(ids: Set<String>, category: String) = update { state ->
        require(category in MemoryRules.CATEGORIES)
        val now = System.currentTimeMillis()
        state.copy(entries = state.entries.map { entry ->
            if (entry.id in ids && entry.category != category) entry.copy(category = category, updatedAt = now) else entry
        })
    }

    internal suspend fun deleteStaleGoals(reviewed: List<MemoryEntry>): Int = withLockedState { state ->
        transfers.archiveStaleGoalsLocked(state, warehouseStore, reviewed)
    }

    internal suspend fun keepStaleGoal(reviewed: MemoryEntry): Boolean = restore { state ->
        MemoryStaleness.keepReviewed(state, reviewed, nowMs())
    }

    /** 手动将活跃记忆迁入公共记忆仓库（目的端先行，零丢失）。 */
    suspend fun demoteToWarehouse(
        id: String,
        reason: String = WarehouseReason.MANUAL_ARCHIVED,
    ): Boolean = withContext(Dispatchers.IO) {
        val ws = warehouseStore ?: return@withContext false
        mutex.withLock {
            transfers.archiveLocked(readActiveLocked(), ws, id, reason)
        }
    }

    /** 仅在七天内将尚未压缩的简记或待提炼项移回活跃层（3 步崩溃安全提交）。 */
    suspend fun promoteFromWarehouse(entryId: String): PromoteResult = withLockedState { state ->
        transfers.promoteLocked(state, warehouseStore, entryId, recordMutation = false, onCommitted = null)
    }

    internal suspend fun restoreFromWarehouseTool(
        entryId: String,
        conversationId: String,
        sessionMode: String,
        onCommitted: ((MemoryMutation) -> Unit)? = null,
    ): PromoteResult = withLockedState { state ->
        if (!state.allowsToolWrite(conversationId, sessionMode)) return@withLockedState PromoteResult("disabled")
        transfers.promoteLocked(state, warehouseStore, entryId, recordMutation = true, onCommitted = onCommitted)
    }

    /**
     * 回合后使用度记账与主动冷迁（仅非隐身、非角色扮演的已完成回合调用）：
     * - 递增 `globalTurnCounter`；
     * - 按三类真实使用信号更新命中条目的衰减分与引用次数（被动注入绝不计入）；
     * - 将满足 N=20 轮 + 7 天护栏 + 非保护条件的冷记忆迁入公共记忆仓库（单轮最多 8 条）。
     */
    suspend fun recordTurnUsage(
        conversationId: String,
        userText: String,
        citedMemoryIds: Set<String> = emptySet(),
        recalledOrUpdatedIds: Set<String> = emptySet(),
        semanticScores: Map<String, Float> = emptyMap(),
        nowMs: Long = this.nowMs(),
    ): TurnUsageResult = withLockedState { state ->
        transfers.recordTurnUsageLocked(
            state, warehouseStore, conversationId, userText, citedMemoryIds, recalledOrUpdatedIds, semanticScores, nowMs,
        )
    }

    suspend fun clear(includeWarehouse: Boolean = true) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readLocked()
            val cleared = state.copy(
                entries = emptyList(),
                archivedGoals = emptyList(),
                chatSuggestionQueue = emptyMap(),
                voiceSuggestionQueue = emptyMap(),
                undoOperations = emptyMap(),
                consolidationUndoEntries = null,
                consolidationUndoHistory = emptyList(),
                lastError = "",
            )
            if (cleared != state) {
                writeLocked(state, MemoryRules.invalidateChangedReceipts(state, cleared))
            }
            if (includeWarehouse) {
                warehouseStore?.clear()
            }
        }
    }

    suspend fun recordError(message: String) = update { it.copy(lastError = message) }

    internal suspend fun saveFromTool(
        request: MemoryWrite,
        snapshot: List<MemoryEntry>,
        sessionMode: String,
        onCommitted: ((MemoryMutation) -> Unit)? = null,
    ): MemorySaveResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readActiveLocked()
            if (!state.allowsToolWrite(request.conversationId, sessionMode) ||
                (request.remindAt != null && !state.remindersEnabled)) return@withLock MemorySaveResult("disabled")
            val now = nowMs()
            val (next, result) = MemoryRules.saveFromTool(state, request, snapshot, now)
            currentCoroutineContext().ensureActive()
            if (next != state) {
                withContext(NonCancellable) {
                    if (result.evictedEntry != null && warehouseStore != null) {
                        warehouseStore.enqueue(
                            listOf(
                                WarehouseEntry(
                                    entry = result.evictedEntry,
                                    archivedAt = now,
                                    archivedAtTurn = state.globalTurnCounter,
                                    reason = WarehouseReason.CAPACITY_EVICTED,
                                ),
                            ),
                        )
                    }
                    writeLocked(state, next)
                    result.mutation?.let { onCommitted?.invoke(it) }
                }
            }
            result
        }
    }

    internal suspend fun deleteFromTool(
        memoryId: String,
        snapshot: List<MemoryEntry>,
        conversationId: String,
        sessionMode: String,
        onCommitted: ((MemoryMutation) -> Unit)? = null,
    ): MemorySaveResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readActiveLocked()
            if (!state.allowsToolWrite(conversationId, sessionMode)) return@withLock MemorySaveResult("disabled")
            val (next, result) = MemoryRules.deleteFromTool(state, memoryId, snapshot)
            currentCoroutineContext().ensureActive()
            if (next != state) {
                withContext(NonCancellable) {
                    writeLocked(state, next)
                    result.mutation?.let { onCommitted?.invoke(it) }
                }
            }
            result
        }
    }

    private suspend fun update(transform: (MemoryState) -> MemoryState) =
        restore { state -> transform(state) to Unit }

    /**
     * 备份恢复：在同一把锁里读本机、算合并结果、写回去（见 `PersonalArchive.mergeMemory`）。
     * 本机读不出来时抛 [AppTextException] —— 绝不能拿空状态去覆盖一份只是暂时解不开的记忆。
     */
    internal suspend fun <T> restore(plan: suspend (MemoryState) -> Pair<MemoryState, T>): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readActiveLocked()
            val (next, result) = plan(state)
            if (next != state) writeLocked(state, MemoryRules.invalidateChangedReceipts(state, next))
            result
        }
    }

    private suspend fun readActiveLocked(): MemoryState =
        transfers.migrateLegacyArchivedGoalsLocked(readLocked(), warehouseStore)

    private fun resolveError(error: AppTextException): String = appContext?.let { context ->
        runCatching {
            val localized = LocaleHelper.localizedContext(context)
            val args = error.text.args.toTypedArray()
            if (args.isEmpty()) localized.getString(error.text.resId)
            else localized.getString(error.text.resId, *args)
        }.getOrNull()
    } ?: error.message ?: "Memory error"

    private fun writeLocked(previous: MemoryState, state: MemoryState) {
        val persisted = MemoryRules.invalidateConsolidationUndo(previous, state)
        val encrypted = encrypt(json.encodeToString(persisted)) ?: throw AppTextException(R.string.err_memory_encrypt_failed)
        if (!prefs.edit().putString(STATE_KEY, encrypted).commit()) throw AppTextException(R.string.err_memory_save_failed)
        cachedState = encrypted to persisted
        val context = appContext ?: return
        for (old in previous.entries) {
            val time = old.remindAt ?: continue
            if (MemoryReminderTime.isPendingReminder(old)) continue
            val current = state.entries.firstOrNull { it.id == old.id }
            if (!state.enabled || !state.remindersEnabled || current == null || current.remindAt != time || current.remindedAt != old.remindedAt) {
                MemoryReminderScheduler.dismissNotification(context, old.id, time)
            }
        }
        runCatching { MemoryReminderScheduler.syncAsync(context) }
    }

    private fun readLocked(): MemoryState {
        val encrypted = prefs.getString(STATE_KEY, null)
        cachedState?.let { (cachedCiphertext, state) ->
            if (encrypted == cachedCiphertext) return state
            cachedState = null
        }
        if (encrypted == null) return MemoryState()
        val plain = decrypt(encrypted)
        if (plain.isEmpty()) throw AppTextException(R.string.err_memory_decrypt_failed)
        val state = try { json.decodeFromString<MemoryState>(plain) }
        catch (_: Exception) { throw AppTextException(R.string.err_memory_read_failed) }
        cachedState = encrypted to state
        return state
    }

    companion object {
        private const val STATE_KEY = "state"
        private val mutex = Mutex()
    }
}
