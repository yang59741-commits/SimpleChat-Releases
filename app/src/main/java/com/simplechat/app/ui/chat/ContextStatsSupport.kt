package com.simplechat.app.ui.chat

import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.net.StreamEvent
import com.simplechat.app.net.TokenizerFamily

/**
 * 单轮对话的 `TokenCalibration` 采样状态机（纯 Kotlin，无 Android 依赖）。
 *
 * 解决流式协议中导致校准系数误偏的三类问题：
 * 1. **Anthropic 分帧上报**：`message_start` 可能缺少 `cache_read_input_tokens`，延后到
 *    `message_delta` 补齐；因此不在 `StreamEvent.Usage` 立即校准，而是等首轮 HTTP 请求结束时
 *    消费已合并完整的 [StreamEvent.RequestCacheUsage]。
 * 2. **多轮工具续传污染**：工具调用会发起第 2+ 次 HTTP 请求（输入已包含工具结果），与发送时的
 *    `estimatedAtSend` 不再对应；首轮完成或进入工具活动后即锁定，忽略后续轮次用量。
 * 3. **空重试误锁死与旧 mock 兜底**：首帧尚未收到任何流内容即断连重发时会发出空的
 *    `RequestCacheUsage(promptTokens = null)`，不锁定首轮；仅当整条流正常结束、未收到任何
 *    有效 `RequestCacheUsage` 且未发生工具续传时，回退使用首轮记录的首个正数 `Usage.promptTokens`。
 */
internal class TurnCalibrationSampler(private val enabled: Boolean) {

    private var sawStreamContent = false
    private var sawToolActivity = false
    private var firstRequestCompleted = false
    private var sawRequestCacheUsage = false
    private var stashedRequestPromptTokens: Int? = null
    private var consumed = false
    private var fallbackPromptTokens: Int? = null

    /** 记录流式内容或停止信号已到达，用于区分空重试与真正完成的首轮请求。 */
    fun onStreamContent() {
        if (!enabled) return
        sawStreamContent = true
    }

    /** 标记本轮已进入工具调用，阻止后续工具续传轮（第 2+ 次 HTTP 请求）参与首轮校准。 */
    fun onToolActivity() {
        if (!enabled) return
        sawToolActivity = true
    }

    /**
     * 仅在首轮尚未结束且未进入工具活动时记录首个正数 `promptTokens` 作为兜底，
     * 绝不在此处立即触发校准。
     */
    fun onUsage(event: StreamEvent.Usage) {
        if (!enabled || consumed || firstRequestCompleted || sawToolActivity) return
        if (fallbackPromptTokens == null && event.promptTokens > 0) {
            fallbackPromptTokens = event.promptTokens
        }
    }

    /**
     * 在 HTTP 请求结束时暂存合并后的完整 [StreamEvent.RequestCacheUsage]（不立即触发校准，
     * 等整条流确认正常结束后由 [consumePromptTokensOnFinish] 统一收口，防止残流/断连在
     * `StreamEvent.Error` 到达前提前污染校准系数）。
     *
     * - 首个非空重试请求且含正数 `promptTokens`（且尚未进入工具活动）：暂存该值并锁定首轮；
     * - 首轮明确缺失 `promptTokens`（已收到流内容或工具活动，非空重试）：锁定首轮，避免后续轮误校准；
     * - 空重试（尚未收到任何流内容或工具活动且 `promptTokens` 为空）：忽略且不锁定。
     */
    fun onRequestCacheUsage(event: StreamEvent.RequestCacheUsage) {
        if (!enabled) return
        val prompt = event.promptTokens?.takeIf { it > 0 }
        if (prompt == null && !sawStreamContent && !sawToolActivity) {
            return
        }
        sawRequestCacheUsage = true
        if (consumed || firstRequestCompleted) return
        firstRequestCompleted = true
        if (!sawToolActivity && prompt != null) {
            stashedRequestPromptTokens = prompt
        }
    }

    /**
     * 整条回复流收尾时统一提取本轮可用于校准的 `promptTokens`（至多消费一次）。
     *
     * - `succeeded == false`（流报错、断连、残缺工具调用或用户中断）：直接丢弃，绝不校准；
     * - 正常结束且收到过首轮 `RequestCacheUsage`：返回首轮暂存的完整 `promptTokens`；
     * - 正常结束、从未收到非空重试的 `RequestCacheUsage` 且未发生工具续传：回退使用首轮
     *   `onUsage` 记录的首个正数 `promptTokens`（兼容不发 `RequestCacheUsage` 的旧 mock 流）。
     */
    fun consumePromptTokensOnFinish(succeeded: Boolean = true): Int? {
        if (!enabled || consumed || !succeeded) {
            consumed = true
            return null
        }
        consumed = true
        return when {
            sawRequestCacheUsage -> stashedRequestPromptTokens
            sawToolActivity -> null
            else -> fallbackPromptTokens
        }
    }
}

/**
 * 输入框草稿相对当前 `outgoingMessages` 的净 token 增量（未校准）。
 *
 * 编辑历史消息时允许为负值（例如把长消息改短或移除附件），调用方叠加到基线时再 `coerceAtLeast(0)`。
 */
internal data class DraftTokenOverlay(
    val textDeltaRaw: Int,
    val attachmentDeltaRaw: Int,
)

/**
 * 计算输入框草稿与待发附件的净 token 增量，避免编辑已有消息时被历史 + 草稿双重计入。
 *
 * - 普通输入或被编辑消息不在 [outgoingMessages] 中：直接返回草稿文本与附件的原始 token；
 * - 正在编辑 [outgoingMessages] 中的消息：扣除该消息已计入历史基线的文本 token 与纯文本附件 token；
 *   仅当该消息是 [outgoingMessages] 末尾的 `USER` 消息时，才同步扣除其直传图片 token（与
 *   `estimateOutgoingAttachmentsRaw` 的口径一致，避免非末尾消息图片被误扣）。
 */
internal fun computeDraftOverlay(
    draftTextCounts: TokenEstimate.CharacterCounts,
    draftAttachmentTextCounts: TokenEstimate.CharacterCounts,
    draftAttachmentImageCount: Int,
    editingMessage: UiMessage?,
    outgoingMessages: List<UiMessage>,
    family: TokenizerFamily,
    originalUserImages: Boolean = false,
): DraftTokenOverlay {
    val draftTextRaw = draftTextCounts.estimate(family)
    val draftAttachmentRaw = draftAttachmentImageCount.coerceAtLeast(0) * ImageTokenUpperBound +
        draftAttachmentTextCounts.estimate(family)

    val existing = editingMessage?.let { target ->
        outgoingMessages.firstOrNull { it.id == target.id }
    } ?: return DraftTokenOverlay(
        textDeltaRaw = draftTextRaw,
        attachmentDeltaRaw = draftAttachmentRaw,
    )

    val existingTextRaw = existing.contentTokenCounts.estimate(family)
    val isTrailingUser = outgoingMessages.lastOrNull()
        ?.takeIf { it.role == MessageRole.USER }
        ?.id == existing.id
    val existingAttachmentRaw = when {
        !isTrailingUser -> existing.historyAttachmentTokensFor(family)
        originalUserImages -> existing.originalInputTokensFor(family)
        else -> existing.attachmentTokensFor(family)
    }

    return DraftTokenOverlay(
        textDeltaRaw = draftTextRaw - existingTextRaw,
        attachmentDeltaRaw = draftAttachmentRaw - existingAttachmentRaw,
    )
}
