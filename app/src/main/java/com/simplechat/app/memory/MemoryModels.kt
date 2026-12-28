package com.simplechat.app.memory

import com.simplechat.app.R
import com.simplechat.app.net.MemoryMutation
import java.util.UUID
import kotlinx.serialization.Serializable

object MemoryWriteMode {
    const val HYBRID = "hybrid"
    const val AUTO = "auto"
    const val READ_ONLY = "read_only"

    val ALL = setOf(HYBRID, AUTO, READ_ONLY)
}

object MemoryOrigin {
    const val ADVENTURE = "adventure"
    const val MODEL_CHAT = "model_chat"
    const val MODEL_SUGGEST = "model_suggest"
    const val VOICE = "voice"
    const val MANUAL = "manual"
}

/** 标记随正文进入普通上下文、语音和记忆检索，不能只给界面贴标签。 */
internal const val ADVENTURE_MEMORY_TAG = "【奇遇·共同虚构故事，非现实经历】"
internal val MemoryEntry.isAdventureMemory: Boolean
    get() = origin == MemoryOrigin.ADVENTURE || content.trimStart().startsWith(ADVENTURE_MEMORY_TAG)

/** 旧版仅有正文前缀。手动编辑、备份恢复和移入仓库时保留身份，分类仍沿用日常。 */
internal fun MemoryEntry.asAdventureMemory(archived: Boolean): MemoryEntry = copy(
    origin = MemoryOrigin.ADVENTURE,
    category = if (archived) "daily" else "",
    content = ADVENTURE_MEMORY_TAG + content.trim().removePrefix(ADVENTURE_MEMORY_TAG).trim(),
)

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
