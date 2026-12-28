package com.simplechat.app.chat

import androidx.compose.runtime.Immutable
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.media.directVisionAttachments
import com.simplechat.app.media.originalImageAttachments

/** 官方 Vision 指南给出的单图 token 上限。 */
const val ImageTokenUpperBound = 1024

/** 消息树与流式回复共用的消息快照。持久字段由 data 映射，实时状态只在内存中更新。 */
@Immutable
data class ChatMessage(
    val id: String,
    val role: MessageRole,
    val content: String,
    /** 附件（图片 / 纯文本文件）。见 [com.simplechat.app.data.Attachment]。 */
    val attachments: List<com.simplechat.app.data.Attachment> = emptyList(),
    val reasoning: String? = null,
    val reasoningSeconds: Long? = null,
    /**
     * 思维链是否已经写完（正文已经开始）。
     *
     * 只在流式期间有意义，**不落库** —— 流式中的消息不会被重新读回来
     * （进程被杀时 `resolveDanglingStreams` 会把它们改成中断态）。
     */
    val reasoningDone: Boolean = false,
    val status: MessageStatus = MessageStatus.DONE,
    /** 失败原因，仅 [MessageStatus.ERROR] 时非空。 */
    val errorMessage: String? = null,
    /**
     * 这条由哪个模型产生（`ModelInfo.id`）。
     *
     * 只有 AI 回复有值；用户消息与 v3 以前的老数据为 null ——
     * 那时没记，界面上就**不显示**，而不是拿当前模型猜一个。
     */
    val model: String? = null,
    /** 父亲消息 id；空串表示这是当前分支的根（§17）。 */
    val parentId: String = "",
    /** 同父兄弟间的版本号，0 起。 */
    val variantIndex: Int = 0,
    /** 同父兄弟总数，用于渲染 `‹ n/m ›`。 */
    val variantCount: Int = 1,
    /** 首字延迟，用于性能仪表（设计文档 §9.1 P1）。 */
    val ttftMs: Long? = null,
    /** 每秒输出 token 数估算。 */
    val tps: Float? = null,
    /**
     * 内容块时间线（仅 Anthropic 兼容通道有值）。
     *
     * 空 = 这条回复没有结构（OpenAI 兼容通道、或老数据），界面走原来的
     * 「思考栏 + 正文」渲染。非空 = 按块渲染：思考 / 搜索 / 浏览网页 / 正文 + 引用角标。
     */
    val timeline: List<com.simplechat.app.net.ReplyBlock> = emptyList(),
    /**
     * 结束原因（`end_turn` / `max_tokens` / `tool_use` / `refusal`）。
     *
     * 保留两条通道的原始结束原因。Anthropic 的 `max_tokens` 和 OpenAI 的
     * `length` 都表示输出被截断，可在支持前缀的端点上继续。
     */
    val stopReason: String? = null,
    /** Local tool progress only; historical citations remain in the final answer. */
    val historyLookupStatus: String? = null,
    /** Captured when the request starts, before the first search block arrives; not persisted. */
    val collapseSearchThinking: Boolean = false,
    /** UI association; the generation record owns its request and progress. */
    val imageGeneration: com.simplechat.app.media.ImageGeneration? = null,
    /** 非阻塞手账确认便签（未点击「落笔开画」前不调付费生图接口）。 */
    val pendingImageProposal: com.simplechat.app.media.PendingImageProposal? = null,
    /** 模糊意图时主 LLM 提供的 2–3 张可点选构图方向便签。 */
    val imageDirectionProposal: com.simplechat.app.media.ImageDirectionProposal? = null,
    /** Effective start of live reasoning, including earlier reasoning spans and excluding tool waits. */
    val reasoningTimerStartedAt: Long? = null,
    /** Live memory tool progress only; cleared when the tool finishes or stream settles. */
    val memoryToolStatus: String? = null,
    val mcpToolStatus: String? = null,
    /** 消息创建时间戳（毫秒），用于判断 24 小时朗读有效期；测试构造默认 0L。 */
    val createdAt: Long = 0L,
    /** Network state of the active request, not part of the saved message. */
    val streamStage: com.simplechat.app.net.ChatStreamStage? = null,
) {
    val streaming: Boolean get() = status == MessageStatus.STREAMING

    internal val contentTokenCounts by lazy { TokenEstimate.countCharacters(content) }
    private val allImageCount by lazy { attachments.count { it.isImage } }
    private val allTextAttachmentCounts by lazy {
        TokenEstimate.sumCounts(attachments.filterNot { it.isBinary }) {
            TokenEstimate.countCharacters(it.data)
        }
    }
    private val directImageCount by lazy { directVisionAttachments(attachments).count { it.isImage } }
    private val originalTextAttachmentCounts by lazy {
        val original = originalImageAttachments(attachments)
        if (original === attachments) allTextAttachmentCounts
        else TokenEstimate.sumCounts(original.filterNot { it.isBinary }) { TokenEstimate.countCharacters(it.data) }
    }
    internal val attachmentTokens by lazy { attachmentTokensFor(com.simplechat.app.net.TokenizerFamily.DEEPSEEK) }
    internal val historyAttachmentTokens by lazy { historyAttachmentTokensFor(com.simplechat.app.net.TokenizerFamily.DEEPSEEK) }

    internal fun attachmentTokensFor(family: com.simplechat.app.net.TokenizerFamily): Int =
        directImageCount * ImageTokenUpperBound + allTextAttachmentCounts.estimate(family)

    internal fun originalInputTokensFor(family: com.simplechat.app.net.TokenizerFamily): Int =
        allImageCount * ImageTokenUpperBound + originalTextAttachmentCounts.estimate(family)

    internal fun historyAttachmentTokensFor(family: com.simplechat.app.net.TokenizerFamily): Int =
        allTextAttachmentCounts.estimate(family)

    internal fun allAttachmentTokensFor(family: com.simplechat.app.net.TokenizerFamily): Int =
        allImageCount * ImageTokenUpperBound + allTextAttachmentCounts.estimate(family)

    /**
     * 思维链是否**还在**生成。
     *
     * 刻意不等于 [streaming] —— 后者是"整条回复还在生成"（思维链 + 正文），
     * 而思维链结束得早得多。用错的后果：正文都快写完了，思考栏还挂在
     * 「正在思考」的尾巴模式上，看起来模型还在想。
     */
    val reasoningStreaming: Boolean get() = streaming && !reasoningDone
}

internal fun ChatMessage.withoutAssistantCitations(text: String = content): String =
    if (role == MessageRole.ASSISTANT) withoutLocalCitationMarkers(text, available = localReferences(timeline)) else text

/**
 * 思考耗时 → 展示用秒数。
 *
 * 四舍五入，再兜底到 1：直接截断会把 0.9 秒的思考显示成「0 秒」，
 * 看着像计时坏了。
 *
 * `internal` 是为了能单测 —— 取整边界是最容易写错、又最不容易被发现的地方。
 */
internal fun thinkingSeconds(ms: Long): Long = ((ms + 500) / 1000).coerceAtLeast(1)
