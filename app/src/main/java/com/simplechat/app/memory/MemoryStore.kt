package com.simplechat.app.memory

import android.content.Context
import android.content.SharedPreferences
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.data.SecretBox
import com.simplechat.app.net.MemoryMutation
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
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
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object MemoryWriteMode {
    const val HYBRID = "hybrid"
    const val AUTO = "auto"
    const val READ_ONLY = "read_only"

    val ALL = setOf(HYBRID, AUTO, READ_ONLY)
}

object MemoryOrigin {
    const val MODEL_CHAT = "model_chat"
    const val MODEL_SUGGEST = "model_suggest"
    const val VOICE = "voice"
    const val MANUAL = "manual"
}

@Serializable
data class MemoryEntry(
    val id: String = UUID.randomUUID().toString(),
    val content: String,
    val updatedAt: Long = System.currentTimeMillis(),
    val sourceConversationId: String = "",
    val topic: String = "",
    val category: String = "",
    val sourceMessageId: String = "",
    val evidence: String = "",
    val pinned: Boolean = false,
    /** 可选的时间轻提醒时刻（epochMillis）；null = 不设主动轻触达。 */
    val remindAt: Long? = null,
    /** 上一次已触达通知的时刻；当 `remindedAt >= remindAt` 时视为该次提醒已完成。 */
    val remindedAt: Long? = null,
    val createdAt: Long = 0L,
    val origin: String = "",
    /** Cumulative count of turns where this entry was genuinely referenced/recalled. */
    val referenceCount: Int = 0,
    /** Global non-incognito turn counter when last referenced, created, or promoted. */
    val lastReferencedTurn: Long = 0L,
    /** Epoch millis when last referenced (0L for legacy entries until first touch). */
    val lastReferencedAt: Long = 0L,
    /** Exponentially decayed activity score at lastReferencedTurn. */
    val decayScore: Double = 0.0,
    /** Global turn counter when last promoted from Public Warehouse (0L = never promoted). */
    val promotedAtTurn: Long = 0L,
    /** Epoch millis when last promoted from Public Warehouse. */
    val promotedAt: Long = 0L,
    /** 新增时的对话轮次。旧数据为 null，第 0 轮创建的条目也有完整保护期。 */
    val createdAtTurn: Long? = null,
)

/**
 * 剥离后台提醒投递状态与使用统计（引用次数、衰减分、晋升冷却），
 * 确保后台活跃度记账不会破坏乐观锁并发检测、撤回凭证或整理预览。
 */
internal fun MemoryEntry.contentIdentity(): MemoryEntry = copy(
    remindedAt = null,
    referenceCount = 0,
    lastReferencedTurn = 0L,
    lastReferencedAt = 0L,
    decayScore = 0.0,
    promotedAtTurn = 0L,
    promotedAt = 0L,
)

@Serializable
data class MemoryState(
    val enabled: Boolean = true,
    val entries: List<MemoryEntry> = emptyList(),
    val lastError: String = "",
    /** Current undoable tool write per ID, including deletes whose entry no longer exists. */
    val undoOperations: Map<String, String> = emptyMap(),
    val writeMode: String = MemoryWriteMode.HYBRID,
    val remindersEnabled: Boolean = true,
    val backgroundReminderCloud: Boolean = false,
    val pausedConversationIds: Set<String> = emptySet(),
    val consolidationUndoEntries: List<MemoryEntry>? = null,
    val consolidationUndoHistory: List<MemoryUndoSnapshot> = emptyList(),
    val autoExtractSuggestions: Boolean = true,
    val chatSuggestionQueue: Map<String, List<VoiceMemoryExtractor.Candidate>> = emptyMap(),
    val voiceSuggestionQueue: Map<String, List<VoiceMemoryExtractor.Candidate>> = emptyMap(),
    /** Legacy field retained ONLY for one-time auto-migration into Public Warehouse on upgrade. */
    val archivedGoals: List<MemoryEntry> = emptyList(),
    /** Monotonic counter incremented once per completed non-incognito, non-roleplay turn when memory is enabled. */
    val globalTurnCounter: Long = 0L,
)

data class MemoryBatchSaveResult(
    val savedCount: Int,
    val firstError: String? = null,
    val processedCandidates: List<VoiceMemoryExtractor.Candidate> = emptyList(),
)

internal fun MemoryState.allowsToolWrite(conversationId: String, sessionMode: String): Boolean =
    enabled && conversationId !in pausedConversationIds && sessionMode != MemoryWriteMode.READ_ONLY &&
        (writeMode.takeIf { it in MemoryWriteMode.ALL } ?: MemoryWriteMode.HYBRID) == sessionMode

internal data class MemorySaveResult(
    val status: String,
    val entry: MemoryEntry? = null,
    val mutation: MemoryMutation? = null,
    val evictedEntry: MemoryEntry? = null,
)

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
        mutex.withLock { block(migrateLegacyArchivedGoalsLocked(readLocked())) }
    }

    /** 读取去重后的公共记忆仓库视图（崩溃残留时 Active 优先）。 */
    suspend fun readWarehouse(): MemoryWarehouseState = withContext(Dispatchers.IO) {
        val ws = warehouseStore ?: return@withContext MemoryWarehouseState()
        mutex.withLock {
            val state = migrateLegacyArchivedGoalsLocked(readLocked())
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
            val state = migrateLegacyArchivedGoalsLocked(readLocked())
            val latest = state.effectiveUndoHistory.firstOrNull() ?: return@withLock false
            applyUndoHistorySnapshotLocked(state, latest.id)
        }
    }

    /**
     * 按历史快照 ID 回退活跃记忆状态（最多保留近 3 次撤回操作）：
     * 保留已投递提醒的 `remindedAt`，弹出 `0..idx` 记录并保留更早记录，同时清理公共仓库中的同 ID 副本。
     */
    suspend fun undoHistorySnapshot(snapshotId: String): Boolean = withContext(Dispatchers.IO) {
        if (snapshotId.isBlank()) return@withContext false
        mutex.withLock {
            val state = migrateLegacyArchivedGoalsLocked(readLocked())
            applyUndoHistorySnapshotLocked(state, snapshotId)
        }
    }

    private suspend fun applyUndoHistorySnapshotLocked(state: MemoryState, snapshotId: String): Boolean {
        fun commit(warehouse: MemoryWarehouseState): Pair<MemoryWarehouseState, Boolean> {
            val (next, remaining) = state.planHistoryUndo(snapshotId, warehouse) ?: return warehouse to false
            // 两层锁内核对仓库版本，先落活跃区，再清理实际撤回的归档。
            writeLocked(state, next)
            return remaining to true
        }
        return warehouseStore?.restore(::commit) ?: commit(MemoryWarehouseState()).second
    }

    suspend fun upsert(entry: MemoryEntry, original: MemoryEntry? = null) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = migrateLegacyArchivedGoalsLocked(readLocked())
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
                warehouseStore.upsertEntries(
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
            val initialState = migrateLegacyArchivedGoalsLocked(readLocked())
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
                    warehouseStore.upsertEntries(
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
            val state = migrateLegacyArchivedGoalsLocked(readLocked())
            val id = mutation.memoryId
            val now = nowMs()
            if (mutation.action == "restored") {
                if (!mutation.canUndo || state.undoOperations[id] != mutation.operationId) return@withLock false
                val current = state.entries.firstOrNull { it.id == id } ?: return@withLock false
                if (warehouseStore != null) {
                    warehouseStore.upsertEntries(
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
                warehouseStore.upsertEntries(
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
    internal suspend fun deleteStaleGoals(reviewed: List<MemoryEntry>): Int = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = migrateLegacyArchivedGoalsLocked(readLocked())
            val now = nowMs()
            val (planned, removedCount) = MemoryStaleness.removeReviewed(state, reviewed, now)
            if (removedCount == 0) return@withLock 0
            val remainingIds = planned.entries.mapTo(HashSet()) { it.id }
            val removedGoals = state.entries.filterNot { it.id in remainingIds }
            val next = if (warehouseStore != null) {
                warehouseStore.upsertEntries(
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
            removedCount
        }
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
            val state = migrateLegacyArchivedGoalsLocked(readLocked())
            val target = state.entries.firstOrNull { it.id == id } ?: return@withLock false
            if (MemoryReminderTime.isPendingReminder(target)) {
                throw AppTextException(R.string.memory_warehouse_pending_reminder)
            }
            val now = nowMs()
            ws.upsertEntries(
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
            true
        }
    }

    /** 从公共记忆仓库或可逆遗忘压缩簇将原始记忆恢复并提升回活跃层（3 步崩溃安全提交）。 */
    suspend fun promoteFromWarehouse(entryId: String): PromoteResult =
        promoteFromWarehouseInternal(
            entryId = entryId,
            toolCheck = null,
            recordMutation = false,
            onCommitted = null,
        )

    internal suspend fun restoreFromWarehouseTool(
        entryId: String,
        conversationId: String,
        sessionMode: String,
        onCommitted: ((MemoryMutation) -> Unit)? = null,
    ): PromoteResult = promoteFromWarehouseInternal(
        entryId = entryId,
        toolCheck = { state -> state.allowsToolWrite(conversationId, sessionMode) },
        recordMutation = true,
        onCommitted = onCommitted,
    )

    private suspend fun promoteFromWarehouseInternal(
        entryId: String,
        toolCheck: ((MemoryState) -> Boolean)?,
        recordMutation: Boolean,
        onCommitted: ((MemoryMutation) -> Unit)?,
    ): PromoteResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = migrateLegacyArchivedGoalsLocked(readLocked())
            if (toolCheck != null && !toolCheck(state)) {
                return@withLock PromoteResult("disabled")
            }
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
                return@withLock PromoteResult("already_active", entry = touched)
            }
            val ws = warehouseStore ?: return@withLock PromoteResult("not_found")
            val found = ws.findEntryOrSnapshot(entryId) ?: return@withLock PromoteResult("not_found")
            val (rawEntry, fromClusterId) = found
            val sameContent = state.entries.firstOrNull { MemoryRules.key(it.content) == MemoryRules.key(rawEntry.content) }
            if (sameContent != null) {
                return@withLock PromoteResult("duplicate", entry = sameContent)
            }
            val victim = if (state.entries.size >= MemoryRules.MAX_ENTRIES) {
                MemoryTiering.selectEvictionVictim(state.entries, state.globalTurnCounter)
                    ?: return@withLock PromoteResult("full")
            } else {
                null
            }
            val promoted = MemoryTiering.promoteEntry(rawEntry, state.globalTurnCounter, now)
            currentCoroutineContext().ensureActive()
            var committedMutation: MemoryMutation? = null
            withContext(NonCancellable) {
                // Step 1: stage capacity eviction victim into warehouse while keeping rawEntry in warehouse.
                if (victim != null) {
                    ws.upsertEntries(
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
                // Step 3: remove promoted entry from warehouse (and unwrap 1-left cluster / clean any active duplicates).
                val activeIds = nextEntries.mapTo(HashSet(nextEntries.size)) { it.id }
                ws.removeEntryOrSnapshot(promoted.id, activeIds = activeIds)
                if (fromClusterId != null) {
                    runCatching { ws.incrementClusterRecall(listOf(fromClusterId)) }
                }
                committedMutation?.let { onCommitted?.invoke(it) }
            }
            PromoteResult(
                status = "promoted",
                entry = promoted,
                evictedEntry = victim,
                mutation = committedMutation,
                fromClusterId = fromClusterId,
            )
        }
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
    ): TurnUsageResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = migrateLegacyArchivedGoalsLocked(readLocked())
            if (!state.enabled || (conversationId.isNotBlank() && conversationId in state.pausedConversationIds)) {
                return@withLock TurnUsageResult(turnCounter = state.globalTurnCounter)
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
            val ws = warehouseStore
            val staleToMigrate = if (ws != null) {
                MemoryTiering.selectStaleMigrations(touchedEntries, nextTurn, nowMs)
            } else {
                emptyList()
            }
            var migrated = emptyList<MemoryEntry>()
            if (staleToMigrate.isNotEmpty() && ws != null) {
                try {
                    ws.upsertEntries(
                        staleToMigrate.map { entry ->
                            WarehouseEntry(
                                entry = entry,
                                archivedAt = nowMs,
                                archivedAtTurn = nextTurn,
                                reason = WarehouseReason.STALE_UNREFERENCED,
                            )
                        },
                    )
                    migrated = staleToMigrate
                } catch (failure: AppTextException) {
                    // 仓库满时保留活跃条目，仍允许本轮触发压缩以腾出空间。
                    if (failure.text.resId != R.string.memory_warehouse_full) throw failure
                }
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
            TurnUsageResult(
                turnCounter = nextTurn,
                touchedCount = hits.size,
                migratedEntries = migrated,
                shouldTriggerCompression = shouldCompress,
            )
        }
    }

    /** 跨层安全撤销仓库压缩：自动排除已晋升回活跃层的条目。 */
    suspend fun undoWarehouseCompression(): Boolean = withContext(Dispatchers.IO) {
        val ws = warehouseStore ?: return@withContext false
        mutex.withLock {
            val state = migrateLegacyArchivedGoalsLocked(readLocked())
            val activeIds = state.entries.mapTo(HashSet(state.entries.size)) { it.id }
            ws.undoCompression(activeIds)
        }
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
            val state = migrateLegacyArchivedGoalsLocked(readLocked())
            if (!state.allowsToolWrite(request.conversationId, sessionMode) ||
                (request.remindAt != null && !state.remindersEnabled)) return@withLock MemorySaveResult("disabled")
            val now = nowMs()
            val (next, result) = MemoryRules.saveFromTool(state, request, snapshot, now)
            currentCoroutineContext().ensureActive()
            if (next != state) {
                withContext(NonCancellable) {
                    if (result.evictedEntry != null && warehouseStore != null) {
                        warehouseStore.upsertEntries(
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
            val state = migrateLegacyArchivedGoalsLocked(readLocked())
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
            val state = migrateLegacyArchivedGoalsLocked(readLocked())
            val (next, result) = plan(state)
            if (next != state) writeLocked(state, MemoryRules.invalidateChangedReceipts(state, next))
            result
        }
    }

    /** 升级后一次性将遗留的 `MemoryState.archivedGoals` 迁入公共记忆仓库（目的端先行，零丢失）。 */
    private suspend fun migrateLegacyArchivedGoalsLocked(state: MemoryState): MemoryState {
        val ws = warehouseStore ?: return state
        if (state.archivedGoals.isEmpty()) return state
        val warehouseState = runCatching { ws.read() }.getOrNull() ?: return state
        val activeIds = state.entries.mapTo(HashSet(state.entries.size)) { it.id }
        val existingWarehouseIds = buildSet {
            warehouseState.entries.forEach { add(it.entry.id) }
            warehouseState.clusters.forEach { cluster -> cluster.rawSnapshots.forEach { add(it.id) } }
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
            val migratedOk = runCatching { ws.upsertEntries(toMigrate) }.isSuccess
            if (!migratedOk) return state
        }
        val next = state.copy(archivedGoals = emptyList())
        writeLocked(state, next)
        return next
    }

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

internal data class MemoryWrite(
    val content: String,
    val topic: String,
    val category: String,
    val evidence: String,
    val conversationId: String,
    val messageId: String,
    val memoryId: String? = null,
    val remindAt: Long? = null,
    val clearReminder: Boolean = false,
    val origin: String = MemoryOrigin.MODEL_CHAT,
)

internal object MemoryRules {
    const val MAX_ENTRIES = 160
    const val MAX_UNDO_HISTORY = 3
    const val MAX_LENGTH = 500
    const val MAX_TOPIC_LENGTH = 80
    private val stickerNoise = Regex("""\[\[sticker:[^\]\r\n]+]]|[（(]\s*发送了「[^」\r\n]*」表情\s*[）)]""")
    private val trailingSentencePunctuation = Regex("""[。.!！?？]+$""")
    private val confirmation = Regex(
        """(?:是的?|对的?|好(?:的?[啊呀哒呢]?|的)|行[吧呀啊]?|嗯+|没错|确认|可以|没问题)(?:[ ,]*(?:(?:请|帮我)?(?:记住|记一下|记下来)吧?|谢谢你?|感谢))?""" +
            """|(?:请|帮我)?(?:记住|记一下|记下来)吧?""" +
            """|(?:yes|yep|yeah|sure|ok(?:ay)?|correct|go ahead|got it)(?:[ ,]*(?:please|thanks|thank you|remember(?: that)?|go ahead))?""" +
            """|please remember(?: that)?""",
    )
    private val denySaveRegex = Regex(
        "(?i)(?:不要|不用|不需要|无需|请勿|切勿|别)(?:帮我)?(?:记(?:住|下来|一下|录|进记忆|入记忆)?(?![错混漏丢恨仇挂])|记录)|" +
            "(?:不要|不用|不需要|无需|请勿|别)(?:帮我)?(?:保?存|写|放|录)[^。！？.!?\\n]{0,16}记忆|" +
            "\\b(?:don['’]?t|do\\s+not|never)\\s+(?:remember|memorize|record)(?:\\s+(?:this|that|it))?\\b|" +
            "\\b(?:don['’]?t|do\\s+not|never)\\s+(?:save|store|write|add|put|keep)\\b[^.!?\\n]{0,32}\\bmemor(?:y|ies)\\b|" +
            "\\b(?:don['’]?t|do\\s+not)\\s+save\\s+(?:this|that|it)\\b",
    )
    private val explicitDeleteRegex = Regex(
        "(?i)(?:忘掉|忘记|删掉[^。！？.!?\\n]{0,12}记忆|删除[^。！？.!?\\n]{0,12}记忆|清除[^。！？.!?\\n]{0,12}记忆|抹掉[^。！？.!?\\n]{0,12}记忆|去掉[^。！？.!?\\n]{0,12}记忆|把[^。！？.!?\\n]{0,16}记忆(?:删|清|去|忘))|" +
            "\\b(?:forget|(?:delete|remove|clear|erase)\\s+(?:this\\s+|that\\s+|the\\s+|my\\s+)?memor(?:y|ies))\\b",
    )
    private val denyDeleteRegex = Regex(
        """(?:别|不要|请勿|不用|不必)(?:帮我)?(?:忘|删|清除|抹掉|去掉)|\b(?:don't|do not|never)\s+(?:forget|delete|remove|clear|erase)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val explicitWriteOrRemindRegex = Regex(
        "(?i)(?:记住|记一下|记下来|帮我记|记到记忆|记进记忆|记入记忆|存进记忆|存入记忆|存到记忆|写进记忆|写入记忆|保存到记忆|保存进记忆|加入记忆|更新记忆|修改记忆|改一下记忆|别忘了|不要忘了|" +
            "提醒我|设(?:一个|置|定)?[^。！？.!?\\n]{0,10}提醒|定时提醒|取消[^。！？.!?\\n]{0,8}提醒|关闭[^。！？.!?\\n]{0,8}提醒|删掉?[^。！？.!?\\n]{0,8}提醒|改(?:一下|个|成)?[^。！？.!?\\n]{0,10}提醒|换(?:个|成)?[^。！？.!?\\n]{0,10}提醒|把提醒(?:改|换|取消|删))|" +
            "(?<!do\\syou\\s)(?<!did\\syou\\s)\\b(?:remember|memorize|keep\\s+in\\s+mind|note\\s+that|save\\s+(?:this\\s+|that\\s+|it\\s+)?(?:to\\s+|in\\s+)?memor(?:y|ies)|update\\s+(?:my\\s+)?memor(?:y|ies)|remind\\s+me|set\\s+(?:a\\s+)?reminder|(?:cancel|change|reschedule|clear|remove)\\s+(?:the\\s+|my\\s+|that\\s+)?reminder)\\b",
    )
    val CATEGORIES = setOf("preference", "profile", "goal", "agreement")
    private val whitespace = Regex("[\\s\\p{Z}]+")

    fun key(value: String): String {
        val collapsed = Normalizer.normalize(value, Normalizer.Form.NFKC)
            .trim()
            .replace(whitespace, " ")
        val withoutTrailingPunct = collapsed.replace(trailingSentencePunctuation, "").trimEnd().ifEmpty { collapsed }
        return withoutTrailingPunct.uppercase(Locale.ROOT).lowercase(Locale.ROOT)
    }

    fun clean(value: String): String {
        val result = value.trim().replace(whitespace, " ")
        if (result.isBlank() || result.length > MAX_LENGTH) throw AppTextException(R.string.err_memory_entry_length)
        return result
    }

    fun cleanTopic(value: String): String = value.trim().replace(whitespace, " ").take(MAX_TOPIC_LENGTH)

    internal fun stripStickerNoise(value: String): String = value.replace(stickerNoise, " ")

    private val punctuationPadding = Regex("\\s*([,.:;!?\"'])\\s*")

    /** NFKC + 去贴纸噪声 + 空白折叠 + 常见中英标点与标点邻接空格归一，避免全半角或换行差异导致合法证据被误拒。 */
    internal fun normalizeForEvidence(value: String): String = Normalizer.normalize(stripStickerNoise(value), Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT)
        .replace('，', ',')
        .replace('。', '.')
        .replace('：', ':')
        .replace('；', ';')
        .replace('！', '!')
        .replace('？', '?')
        .replace('“', '"')
        .replace('”', '"')
        .replace('‘', '\'')
        .replace('’', '\'')
        .replace('、', ',')
        .replace(whitespace, " ")
        .replace(punctuationPadding, "$1")
        .trim()

    internal fun isConfirmation(userText: String): Boolean {
        val reply = normalizeForEvidence(userText).trimEnd('.', '!', ' ')
        return reply.isNotEmpty() && confirmation.matches(reply)
    }

    fun deniesMemorySave(userText: String): Boolean {
        val cleaned = Normalizer.normalize(stripStickerNoise(userText), Normalizer.Form.NFKC).trim()
        return cleaned.isNotEmpty() && denySaveRegex.containsMatchIn(cleaned)
    }

    private val quotedIntentText = Regex("""“[^”]*”|「[^」]*」|『[^』]*』|"[^"]*"|‘[^’]*’|(?<!\w)'[^'\n]*'(?!\w)|\x60[^\x60]*\x60""")
    private val intentSentences = Regex("""[.!?;\n]+""")
    private val reportedSpeech = Regex("""(?:他|她|老师|同事|朋友|对方|妈妈|爸爸|有人|你刚才|我刚才)(?:曾经|之前|刚刚)?(?:说|写|问|告诉)|(?:上|里|中)(?:写着|说)|\b(?:said|says|told|asked|wrote|reads)\b""")
    private val directivePrefix = Regex(
        """^(?:(?:明天|后天|今天|下周[一二三四五六日天]?|每天|以后)(?:(?:早上|中午|下午|晚上)?[零一二两三四五六七八九十\d:点时分半]+)?)?(?:(?:请你?|麻烦你?|帮我|替我|我(?:希望|想请|想让|需要)你|你(?:能不能|可以|能)|能不能|能否|可以)(?:帮我|替我)?\s*)?(?:(?:把|将)[^,]{1,32}?)?$|^(?:(?:please|could you|can you|would you|i(?:'d like| want) you to)\s+){0,2}$""",
    )
    private val saveAction = """(?:记住|记下(?:来)?|记一下|(?:保?存|写|记|加)(?:入|进|到)(?:你的|我的)?(?:长期)?记忆|保存(?:这个|这条)?(?:偏好|记忆))"""
    private val asksToSave = Regex(
        """^(?:(?:你?(?:要不要|是否(?:需要|希望)?|需要|想让|希望|要))我(?:帮你|替你)?|要不要(?:帮你|替你)|我(?:帮你|替你|(?:可以|能|来)(?:帮你|替你)?))(?:(?:把|将)[^,]{1,32}?)?$saveAction[^,]*(?:,?(?:可以吗|好吗|好不好))?$|""" +
            """^(?:shall i|should i|may i|can i|would you like me to|do you want me to)\s+(?:remember\b|memorize\b|(?:save|store)\b.*\b(?:memory|preference|future chats)\b).*""",
    )
    private val offersToSave = Regex(
        """^(?:如果你愿意,)?我可以(?:帮你|替你)(?:(?:把|将)[^,]{1,32}?)?$saveAction[^,]*$|""" +
            """^if you(?:'d like| want),i can (?:remember\b|memorize\b|(?:save|store)\b.*\b(?:memory|preference|future chats)\b).*""",
    )

    private fun intentText(text: String): String = normalizeForEvidence(quotedIntentText.replace(text, " "))

    private fun hasDirectedCommand(text: String, actionPattern: Regex): Boolean =
        intentText(text).split(intentSentences).any { sentence ->
            !reportedSpeech.containsMatchIn(sentence) && sentence.split(',').any { raw ->
                val clause = raw.trim()
                actionPattern.findAll(clause).any { action ->
                    directivePrefix.matches(clause.substring(0, action.range.first))
                }
            }
        }

    private fun offeredToSave(text: String): Boolean {
        // Keep the question mark attached to its own clause. A different follow-up question is not consent.
        val normalized = intentText(text)
        val last = normalized.trimEnd('?', '.', '!').substringAfterLast('.').substringAfterLast('!')
            .substringAfterLast(';').substringAfterLast('?').trim()
        if (reportedSpeech.containsMatchIn(last)) return false
        if (offersToSave.matches(last)) return true
        return asksToSave.matches(last) && (normalized.endsWith('?') || last.endsWith("吗") ||
            last.endsWith("么") || last.startsWith("要不要") || last.startsWith("是否") ||
            last.startsWith("shall i ") || last.startsWith("should i ") || last.startsWith("would you like me to "))
    }

    fun isExplicitMemoryIntent(userText: String, previousUserText: String? = null, previousAssistantText: String? = null): Boolean {
        val cleaned = Normalizer.normalize(stripStickerNoise(userText), Normalizer.Form.NFKC).trim()
        if (cleaned.isEmpty()) return false
        if (deniesMemorySave(userText)) return false
        if (hasDirectedCommand(cleaned, explicitWriteOrRemindRegex)) return true
        if (!previousUserText.isNullOrBlank() && isConfirmation(userText) && !deniesMemorySave(previousUserText)) {
            return hasDirectedCommand(previousUserText, explicitWriteOrRemindRegex) ||
                (!previousAssistantText.isNullOrBlank() && offeredToSave(previousAssistantText))
        }
        return false
    }

    fun isExplicitDeleteIntent(userText: String, previousUserText: String?): Boolean {
        val source = if (isConfirmation(userText) && !previousUserText.isNullOrBlank()) previousUserText else userText
        val text = normalizeForEvidence(source)
        return !denyDeleteRegex.containsMatchIn(text) && hasDirectedCommand(source, explicitDeleteRegex)
    }

    internal fun isEvidenceGrounded(evidence: String, userText: String, previousUserText: String? = null): Boolean {
        if (evidence.isBlank()) return false
        val normEvidence = normalizeForEvidence(evidence)
        if (normEvidence.isEmpty() || normEvidence.none { it.isLetterOrDigit() }) return false
        val strippedUser = stripStickerNoise(userText)
        val normUser = normalizeForEvidence(userText)
        val matchesCurrent = strippedUser.contains(evidence) || normUser.contains(normEvidence)
        if (matchesCurrent && (normEvidence.length >= 4 || normEvidence == normUser)) return true
        // Only allow referencing the immediately preceding user turn when the current turn is a short confirmation.
        if (!previousUserText.isNullOrBlank() && isConfirmation(userText)) {
            val strippedPrev = stripStickerNoise(previousUserText)
            val normPrev = normalizeForEvidence(previousUserText)
            val matchesPrev = strippedPrev.contains(evidence) || normPrev.contains(normEvidence)
            if (matchesPrev && (normEvidence.length >= 4 || normEvidence == normPrev)) return true
        }
        return false
    }

    fun requestRejection(
        userText: String,
        content: String,
        evidence: String,
        category: String,
        previousUserText: String? = null,
    ): String? {
        if (deniesMemorySave(userText)) return "用户明确表示不要保存该记忆。"
        if (!previousUserText.isNullOrBlank() && isConfirmation(userText) && deniesMemorySave(previousUserText)) {
            return "用户明确表示不要保存该记忆。"
        }
        if (category !in CATEGORIES) return "仅支持长期偏好、个人资料、长期目标或约定。"
        if (content.isBlank() || content.trim().replace(whitespace, " ").length > MAX_LENGTH) return "记忆内容必须为 1–500 字。"
        if (!isEvidenceGrounded(evidence, userText, previousUserText)) return "证据必须是本轮用户消息中的原文（至少 4 字或整句匹配）。"
        if (evidence.length > 2000) return "请引用不超过 2000 字的直接依据。"
        if (containsCredential(content) || containsCredential(evidence)) return "不能保存密码、密钥或认证信息。"
        return null
    }

    fun deleteRejection(userText: String, evidence: String, previousUserText: String? = null): String? {
        if (denyDeleteRegex.containsMatchIn(normalizeForEvidence(userText)) ||
            (isConfirmation(userText) && previousUserText != null && denyDeleteRegex.containsMatchIn(normalizeForEvidence(previousUserText)))) {
            return "用户明确要求保留记忆，未删除。"
        }
        if (!isEvidenceGrounded(evidence, userText, previousUserText)) return "证据必须是用户明确要求删除或更正的原话。"
        if (evidence.length > 2000) return "请引用不超过 2000 字的直接依据。"
        if (containsCredential(evidence)) return "不能保存密码、密钥或认证信息。"
        return null
    }

    fun containsCredential(text: String): Boolean = credential.containsMatchIn(text)

    private val credential = Regex(
        "(?i)(?:(?<![A-Za-z0-9_])(?:sk|tvly|ghp|github_pat)[-_][A-Za-z0-9_-]{8,}|" +
            "(?<![A-Za-z0-9_])(?-i:AIza[0-9A-Za-z_-]{20,}|AKIA[0-9A-Z]{16}|eyJ[A-Za-z0-9_-]{10,}\\.eyJ[A-Za-z0-9_-]{10,})|" +
            "(?<![A-Za-z0-9_])xox[baprs]-[0-9A-Za-z-]{10,}|" +
            "(?<![A-Za-z0-9_])hf_[0-9A-Za-z]{16,}|" +
            "(?<![A-Za-z0-9_])glpat-[0-9A-Za-z_-]{12,}|" +
            "(?<![A-Za-z0-9_])Bearer\\s+[A-Za-z0-9._-]{12,}|" +
            "-----BEGIN [A-Z ]*PRIVATE KEY-----|" +
            "(?:password|passwd|api[_ -]?key|access[_ -]?token|密码|口令|密钥|令牌)\\s*(?:是|为|[:：=])\\s*\\S+|" +
            "(?:密码|口令|密钥)\\s+\\S{6,}|" +
            "(?:密码|口令|密钥)[A-Za-z0-9_!@#\u0024%^&*+=.-]{6,})",
    )

    fun confirmSuggestion(
        state: MemoryState,
        item: VoiceMemoryExtractor.Candidate,
        origin: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Pair<MemoryState, MemorySaveResult> {
        if (!state.enabled || item.sourceConversationId in state.pausedConversationIds ||
            state.writeMode == MemoryWriteMode.READ_ONLY ||
            (origin == MemoryOrigin.MODEL_SUGGEST && state.writeMode != MemoryWriteMode.HYBRID) ||
            (item.remindAt != null && !state.remindersEnabled)) return state to MemorySaveResult("disabled")
        val previous = item.existingId?.let { id -> state.entries.firstOrNull { it.id == id } }
        if (previous != null && previous.content == item.content && previous.topic == item.topic &&
            previous.category == item.category && (!item.clearReminder || previous.remindAt == null) &&
            (item.remindAt == null || item.remindAt == previous.remindAt)) {
            return state to MemorySaveResult("existing", previous)
        }
        if (item.existingId != null && (previous == null ||
                (item.previousEntry != null && item.previousEntry.contentIdentity() != previous.contentIdentity()) ||
                (item.previousContent.isNotEmpty() && item.previousContent != previous.content))) {
            return state to MemorySaveResult("conflict")
        }
        val write = MemoryWrite(
            item.content, item.topic, item.category, item.evidence.ifBlank { previous?.evidence.orEmpty() },
            item.sourceConversationId.ifBlank { previous?.sourceConversationId.orEmpty() },
            item.sourceMessageId.ifBlank { previous?.sourceMessageId.orEmpty() },
            memoryId = item.existingId, remindAt = item.remindAt, clearReminder = item.clearReminder,
            origin = origin.ifBlank { item.origin }.ifBlank { MemoryOrigin.MODEL_SUGGEST },
        )
        val (next, result) = saveFromTool(state, write, state.entries, nowMs)
        if (result.status == "existing" && item.existingId != null && result.entry?.id != item.existingId) {
            return state to MemorySaveResult("conflict")
        }
        // Confirmed suggestions have no inline undo pill; keep receipts only for untouched entries.
        val keptReceipts = result.evictedEntry?.let { state.undoOperations - it.id } ?: state.undoOperations
        return next.copy(undoOperations = keptReceipts) to result
    }

    fun saveFromTool(
        state: MemoryState,
        request: MemoryWrite,
        snapshot: List<MemoryEntry>,
        nowMs: Long = System.currentTimeMillis(),
    ): Pair<MemoryState, MemorySaveResult> {
        fun unchanged(status: String, entry: MemoryEntry? = null) = state to MemorySaveResult(status, entry)
        if (!state.enabled) return unchanged("disabled")
        val content = clean(request.content)
        val topic = request.topic.trim().replace(whitespace, " ")
        if (topic.isBlank() || topic.length > MAX_TOPIC_LENGTH) return unchanged("invalid_topic")
        val previous = request.memoryId?.let { id -> snapshot.firstOrNull { it.id == id } }
        val livePrevious = previous?.let { prev -> state.entries.firstOrNull { it.id == prev.id } }
        if (request.memoryId != null) {
            if (previous == null) return unchanged("not_found")
            if (livePrevious == null || livePrevious.contentIdentity() != previous.contentIdentity()) {
                return unchanged("conflict")
            }
        } else if (state.entries.map { it.contentIdentity() } != snapshot.map { it.contentIdentity() }) {
            // A new topic was chosen against the full list. Re-read if that list changed.
            return unchanged("conflict")
        }
        val nextRemindAt = if (request.clearReminder) null else request.remindAt ?: livePrevious?.remindAt
        val nextRemindedAt = when {
            request.clearReminder -> null
            request.remindAt != null && request.remindAt != livePrevious?.remindAt -> null
            else -> livePrevious?.remindedAt
        }
        val sameContent = state.entries.firstOrNull { key(it.content) == key(content) }
        if (sameContent != null) {
            if (livePrevious == null || sameContent.id != livePrevious.id) {
                val wantsReminderChange = (request.clearReminder && sameContent.remindAt != null) ||
                    (request.remindAt != null && request.remindAt != sameContent.remindAt)
                return if (wantsReminderChange) unchanged("update_required", sameContent)
                else unchanged("existing", sameContent)
            }
            val reminderChanged = nextRemindAt != livePrevious.remindAt
            val topicChanged = topic != livePrevious.topic
            val categoryChanged = request.category != livePrevious.category
            if (!reminderChanged && !topicChanged && !categoryChanged) {
                return unchanged("existing", sameContent)
            }
        }
        val sameTopic = state.entries.firstOrNull {
            it.id != request.memoryId && it.topic.isNotBlank() && key(it.topic) == key(topic)
        }
        if (sameTopic != null) {
            val keepingOwnTopic = livePrevious != null && livePrevious.topic.isNotBlank() && key(livePrevious.topic) == key(topic)
            if (!keepingOwnTopic) return unchanged("update_required", sameTopic)
        }
        val victim = if (livePrevious == null && state.entries.size >= MAX_ENTRIES) {
            MemoryTiering.selectEvictionVictim(state.entries, state.globalTurnCounter) ?: return unchanged("full")
        } else {
            null
        }
        val entry = if (livePrevious != null) {
            livePrevious.copy(
                content = content,
                topic = topic,
                category = request.category,
                evidence = request.evidence,
                sourceConversationId = request.conversationId,
                sourceMessageId = request.messageId,
                updatedAt = nowMs,
                remindAt = nextRemindAt,
                remindedAt = nextRemindedAt,
                createdAt = livePrevious.createdAt.takeIf { it > 0L } ?: nowMs,
                origin = request.origin.ifBlank {
                    livePrevious.origin.ifBlank { MemoryOrigin.MODEL_CHAT }
                },
            )
        } else {
            MemoryTiering.initializeNewEntry(
                MemoryEntry(
                    content = content,
                    topic = topic,
                    category = request.category,
                    evidence = request.evidence,
                    sourceConversationId = request.conversationId,
                    sourceMessageId = request.messageId,
                    updatedAt = nowMs,
                    remindAt = nextRemindAt,
                    remindedAt = nextRemindedAt,
                    createdAt = nowMs,
                    origin = request.origin.ifBlank { MemoryOrigin.MODEL_CHAT },
                ),
                currentTurn = state.globalTurnCounter,
                nowMs = nowMs,
            )
        }
        val entries = if (livePrevious == null) {
            (if (victim != null) state.entries.filterNot { it.id == victim.id } else state.entries) + entry
        } else {
            state.entries.map { if (it.id == entry.id) entry else it }
        }
        return recordMutation(
            state = state,
            entries = entries,
            action = if (livePrevious == null) "saved" else "updated",
            entry = entry,
            before = livePrevious,
            evictedEntry = victim,
        )
    }

    fun deleteFromTool(state: MemoryState, memoryId: String, snapshot: List<MemoryEntry>): Pair<MemoryState, MemorySaveResult> {
        fun unchanged(status: String, entry: MemoryEntry? = null) = state to MemorySaveResult(status, entry)
        if (!state.enabled) return unchanged("disabled")
        val previous = snapshot.firstOrNull { it.id == memoryId } ?: return unchanged("not_found")
        val livePrevious = state.entries.firstOrNull { it.id == previous.id }
        if (livePrevious == null || livePrevious.contentIdentity() != previous.contentIdentity()) return unchanged("conflict")
        if (livePrevious.pinned) return unchanged("pinned_protected", livePrevious)
        val entries = state.entries.filterNot { it.id == memoryId }
        return recordMutation(state, entries, "deleted", livePrevious, livePrevious)
    }

    private fun recordMutation(
        state: MemoryState,
        entries: List<MemoryEntry>,
        action: String,
        entry: MemoryEntry,
        before: MemoryEntry?,
        evictedEntry: MemoryEntry? = null,
    ): Pair<MemoryState, MemorySaveResult> {
        val operationId = UUID.randomUUID().toString()
        val mutation = MemoryMutation(
            action = action,
            memoryId = entry.id,
            topic = entry.topic,
            content = entry.content,
            category = entry.category,
            previousContent = before?.content.orEmpty(),
            previousTopic = before?.topic.orEmpty(),
            previousCategory = before?.category.orEmpty(),
            sourceConversationId = entry.sourceConversationId,
            sourceMessageId = entry.sourceMessageId,
            pinned = entry.pinned,
            operationId = operationId,
            previousEntry = before,
            remindAt = entry.remindAt,
            previousRemindAt = before?.remindAt,
            evidence = entry.evidence,
        )
        val undoOperations = state.undoOperations.toMutableMap()
        if (evictedEntry != null) undoOperations.remove(evictedEntry.id)
        // Keep insertion order by the latest operation, including when a live entry becomes a deletion.
        undoOperations.remove(entry.id)
        undoOperations[entry.id] = operationId
        if (action == "deleted" && undoOperations.size > MAX_ENTRIES) {
            val liveIds = entries.mapTo(HashSet()) { it.id }
            val deletedIds = undoOperations.keys.filterNot(liveIds::contains)
            deletedIds.dropLast(MAX_ENTRIES).forEach(undoOperations::remove)
        }
        val next = state.copy(entries = entries, lastError = "", undoOperations = undoOperations)
        return next to MemorySaveResult(action, entry, mutation, evictedEntry)
    }

    fun invalidateChangedReceipts(before: MemoryState, after: MemoryState): MemoryState {
        if (after.undoOperations.isEmpty() || before.entries == after.entries) return after
        val old = before.entries.associateBy({ it.id }) { it.contentIdentity() }
        val current = after.entries.associateBy({ it.id }) { it.contentIdentity() }
        return after.copy(undoOperations = after.undoOperations.filterKeys { old[it] == current[it] })
    }

    fun undoSummaryForEntries(entries: List<MemoryEntry>): String {
        if (entries.isEmpty()) return ""
        fun snippet(entry: MemoryEntry): String =
            entry.topic.trim().ifEmpty { entry.content.trim() }.replace(whitespace, " ").take(32)
        return if (entries.size == 1) {
            snippet(entries.single())
        } else {
            "${snippet(entries.first())} 等 ${entries.size} 条".take(60)
        }
    }

    fun pushUndoHistory(
        state: MemoryState,
        kind: String,
        summary: String,
        entriesAfter: List<MemoryEntry>,
        nowMs: Long = System.currentTimeMillis(),
    ): List<MemoryUndoSnapshot> {
        val snapshot = MemoryUndoSnapshot(
            createdAt = nowMs,
            kind = kind,
            summary = summary,
            entriesBefore = state.entries,
            activeCountBefore = state.entries.size,
            activeCountAfter = entriesAfter.size,
            changesAfter = memoryChangesAfter(state.entries, entriesAfter),
        )
        return (listOf(snapshot) + state.effectiveUndoHistory).take(MAX_UNDO_HISTORY)
    }

    fun invalidateConsolidationUndo(before: MemoryState, after: MemoryState): MemoryState =
        if (before.consolidationUndoEntries != null && before.consolidationUndoEntries == after.consolidationUndoEntries &&
            before.entries.map { it.contentIdentity() } != after.entries.map { it.contentIdentity() }) {
            after.copy(consolidationUndoEntries = null)
        } else {
            after
        }

    fun undoMutation(state: MemoryState, mutation: MemoryMutation): MemoryState? =
        undoMutationWithEviction(state, mutation).first

    internal fun undoMutationWithEviction(
        state: MemoryState,
        mutation: MemoryMutation,
    ): Pair<MemoryState?, MemoryEntry?> {
        val id = mutation.memoryId
        if (!mutation.canUndo || state.undoOperations[id] != mutation.operationId) return null to null
        val old = mutation.previousEntry
        if (old != null && state.entries.any { it.id != id && key(it.content) == key(old.content) }) return null to null
        val current = state.entries.firstOrNull { it.id == id }
        var evicted: MemoryEntry? = null
        val entries = when (mutation.action) {
            "saved", "restored" -> if (current != null) state.entries.filterNot { it.id == id } else return null to null
            "updated" -> if (current != null && old != null) state.entries.map {
                if (it.id != id) it else if (old.remindAt == current.remindAt) old.copy(remindedAt = current.remindedAt) else old
            } else return null to null
            "deleted" -> {
                if (current != null || old == null) return null to null
                if (state.entries.size >= MAX_ENTRIES) {
                    val victim = MemoryTiering.selectEvictionVictim(state.entries, state.globalTurnCounter)
                        ?: return null to null
                    evicted = victim
                    state.entries.filterNot { it.id == victim.id } + old
                } else {
                    state.entries + old
                }
            }
            else -> return null to null
        }
        val evictedVictim = evicted
        val nextUndo = if (evictedVictim != null) {
            state.undoOperations - id - evictedVictim.id
        } else {
            state.undoOperations - id
        }
        return state.copy(entries = entries, undoOperations = nextUndo, lastError = "") to evictedVictim
    }
}

/** Stable persisted codes; resource IDs and translated text are resolved only for display. */
internal object MemoryErrors {
    const val CONTEXT_FAILED = "memory.context_failed"
    const val LEARN_FAILED = "memory.learn_failed"

    fun resource(code: String): Int = when (code) {
        CONTEXT_FAILED, "长期记忆暂时无法读取，普通聊天不受影响。" -> R.string.err_memory_context_failed
        LEARN_FAILED, "长期记忆学习失败，请检查服务配置；已有记忆未删除。" -> R.string.err_memory_learn_failed
        else -> R.string.err_memory_learn_failed
    }
}
