package com.simplechat.app.system

/**
 * 聊天流式回复的阶段，用来驱动 Android 16 实时更新（超级岛）的分段进度与短状态文案。
 * 纯数据模型，不依赖 Android Framework，便于 JVM 单测。
 */
enum class ChatStreamPhase(val progress: Int) {
    PREPARING(14),
    THINKING(26),
    SEARCHING(52),
    HISTORY_LOOKUP(56),
    MCP_TOOL(60),
    IMAGE_TOOL(68),
    RESPONDING(84),
}

enum class ImageGenStage(val progress: Int) {
    COMPOSING(25),
    COLORING(58),
    REFINING(85),
}

data class ActiveChatTask(
    val conversationId: String,
    val title: String,
    val phase: ChatStreamPhase,
    val startedAtMs: Long,
    val updatedAtMs: Long = startedAtMs,
    val detail: String = "",
    val searchSourceCount: Int = 0,
    val peakProgress: Int = phase.progress,
)

data class ActiveImageTask(
    val id: String,
    val conversationId: String,
    val prompt: String,
    val startedAtMs: Long,
    val resultMessageId: String? = null,
)

enum class LiveTaskKind { CHAT, IMAGE }

/** 与 App 内过程动画同源的实时状态标志，纯枚举便于 JVM 单测校验映射。 */
enum class LiveStageBadge {
    COFFEE,
    SCRIBBLE,
    SEARCH,
    HISTORY,
    QUILL,
    PALETTE,
    VOICE_BARS,
    MIC_OFF,
    CALL,
    CHAT_DONE,
    STICKY_NOTE,
}

/**
 * 合并全部进行中的聊天流式与生图任务后的通知快照。
 * 同一时间系统只保留一条实时进度通知，避免多任务并发时通知栏与超级岛互相打架。
 */
data class LiveTaskSummary(
    val kind: LiveTaskKind,
    val conversationId: String,
    val taskCount: Int,
    val progress: Int,
    val startedAtMs: Long,
    val chatPhase: ChatStreamPhase? = null,
    val imageStage: ImageGenStage? = null,
    val title: String = "",
    val detail: String = "",
    val searchSourceCount: Int = 0,
    val elapsedSeconds: Int = 0,
    val promoted: Boolean = true,
    val taskId: String = conversationId,
)

enum class CallLivePhase {
    CONNECTING,
    LISTENING,
    SPEAKING,
    CONNECTED,
    MUTED,
}

data class VoiceCallLiveSnapshot(
    val assistantName: String,
    val phase: CallLivePhase,
    val connectedAtEpochMs: Long,
    val caption: String = "",
    val speakerphoneOn: Boolean = true,
) {
    val showChronometer: Boolean
        get() = connectedAtEpochMs > 0L && phase != CallLivePhase.CONNECTING
}

object LiveUpdatePlanner {

    /** ProgressStyle 的三段结构总长 100：准备/思考(30) + 检索/上色(35) + 生成/细化(35)。 */
    val SEGMENT_LENGTHS = listOf(30, 35, 35)

    /** 与 App 内 `CrayonImageTiles.kt` 保持一致：0-5s 构图中、6-14s 上色中、15s+ 细化中。 */
    fun imageStageForElapsed(elapsedSeconds: Int): ImageGenStage = when {
        elapsedSeconds < 6 -> ImageGenStage.COMPOSING
        elapsedSeconds < 15 -> ImageGenStage.COLORING
        else -> ImageGenStage.REFINING
    }

    fun badgeForTask(summary: LiveTaskSummary): LiveStageBadge = when (summary.kind) {
        LiveTaskKind.IMAGE -> LiveStageBadge.PALETTE
        LiveTaskKind.CHAT -> when (summary.chatPhase) {
            ChatStreamPhase.PREPARING, null -> LiveStageBadge.COFFEE
            ChatStreamPhase.THINKING -> LiveStageBadge.SCRIBBLE
            ChatStreamPhase.SEARCHING -> LiveStageBadge.SEARCH
            ChatStreamPhase.HISTORY_LOOKUP, ChatStreamPhase.MCP_TOOL -> LiveStageBadge.HISTORY
            ChatStreamPhase.IMAGE_TOOL -> LiveStageBadge.PALETTE
            ChatStreamPhase.RESPONDING -> LiveStageBadge.QUILL
        }
    }

    fun badgeForVoiceCall(phase: CallLivePhase): LiveStageBadge = when (phase) {
        CallLivePhase.LISTENING, CallLivePhase.SPEAKING -> LiveStageBadge.VOICE_BARS
        CallLivePhase.MUTED -> LiveStageBadge.MIC_OFF
        CallLivePhase.CONNECTING, CallLivePhase.CONNECTED -> LiveStageBadge.CALL
    }

    fun badgeForCompleted(kind: LiveTaskKind): LiveStageBadge = when (kind) {
        LiveTaskKind.CHAT -> LiveStageBadge.CHAT_DONE
        LiveTaskKind.IMAGE -> LiveStageBadge.PALETTE
    }

    fun badgeForStickyNoteReminder(): LiveStageBadge = LiveStageBadge.STICKY_NOTE

    /**
     * 从当前活跃的聊天和生图任务中挑出主展示项：
     * - 优先展示最新推进中的聊天回复；
     * - 若没有聊天流式任务，则展示最新的图像生成任务。
     */
    fun summarize(
        chatTasks: Collection<ActiveChatTask>,
        imageTasks: Collection<ActiveImageTask>,
        nowMs: Long,
    ): LiveTaskSummary? {
        val total = chatTasks.size + imageTasks.size
        if (total == 0) return null

        val primaryChat = chatTasks.maxByOrNull { it.updatedAtMs }
        if (primaryChat != null) {
            val elapsed = ((nowMs - primaryChat.startedAtMs) / 1000L).toInt().coerceAtLeast(0)
            return LiveTaskSummary(
                kind = LiveTaskKind.CHAT,
                conversationId = primaryChat.conversationId,
                taskCount = total,
                progress = maxOf(primaryChat.phase.progress, primaryChat.peakProgress),
                startedAtMs = primaryChat.startedAtMs,
                chatPhase = primaryChat.phase,
                title = primaryChat.title.trim(),
                detail = primaryChat.detail.trim(),
                searchSourceCount = primaryChat.searchSourceCount,
                elapsedSeconds = elapsed,
            )
        }

        val primaryImage = imageTasks.maxByOrNull { it.startedAtMs } ?: return null
        val elapsed = ((nowMs - primaryImage.startedAtMs) / 1000L).toInt().coerceAtLeast(0)
        val stage = imageStageForElapsed(elapsed)
        return LiveTaskSummary(
            kind = LiveTaskKind.IMAGE,
            conversationId = primaryImage.conversationId,
            taskId = primaryImage.id,
            taskCount = total,
            progress = stage.progress,
            startedAtMs = primaryImage.startedAtMs,
            imageStage = stage,
            title = primaryImage.prompt.trim().take(36),
            elapsedSeconds = elapsed,
        )
    }

    /** Android 16 状态栏 / 超级岛短文本要求简洁，避免被截断。 */
    fun sanitizeChipText(raw: String, maxChars: Int = 10): String {
        val singleLine = raw.trim().replace(Regex("\\s+"), " ")
        return if (singleLine.length <= maxChars) singleLine else singleLine.take(maxChars)
    }
}
