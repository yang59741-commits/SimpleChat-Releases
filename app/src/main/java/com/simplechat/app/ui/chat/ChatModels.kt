package com.simplechat.app.ui.chat

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import com.simplechat.app.R
import com.simplechat.app.data.Res
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.media.directVisionAttachments
import com.simplechat.app.media.originalImageAttachments
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.StreamEvent

/**
 * 会话模式。由「创作模式 / 扮演模式」的差异驱动系统提示词模板与空态文案。
 *
 * - [CREATIVE] 创作模式：AI 作为写作助手产出台词与正文
 * - [ROLEPLAY] 扮演模式：AI 扮演角色，以对话与动作推进剧情
 *
 * 文案（名称 / 空态标题 / 说明）随界面语言取（`mode_*`）。
 */
enum class ConversationMode(
    @StringRes private val titleRes: Int,
    @StringRes private val emptyTitleRes: Int,
    @StringRes private val captionRes: Int,
) {
    CREATIVE(
        titleRes = R.string.mode_creative_title,
        emptyTitleRes = R.string.mode_creative_empty,
        captionRes = R.string.mode_creative_caption,
    ),
    ROLEPLAY(
        titleRes = R.string.mode_roleplay_title,
        emptyTitleRes = R.string.mode_roleplay_empty,
        captionRes = R.string.mode_roleplay_caption,
    ),
    ;

    val title: String get() = Res.get(titleRes)

    val emptyTitle: String get() = Res.get(emptyTitleRes)

    val caption: String get() = Res.get(captionRes)
}

enum class MessageRole { USER, ASSISTANT }

/** 消息状态。真实流式需要区分「正常结束 / 用户中断 / 出错」三种终态。 */
enum class MessageStatus { DONE, STREAMING, STOPPED, ERROR }

internal enum class ReplyRecovery { KEYS, RESET, COMPACT, SYSTEM_ROUTE, RETRY }
internal data class FailedReply(val conversationId: String, val replyId: String, val profileId: String, val error: String, val action: ReplyRecovery)

/**
 * 思考档位。**开关与强度合并为一个滑块**，3 档：
 *
 * ```
 * 关闭  ────  high  ────  max
 *  ↑ 最左即关闭
 * ```
 *
 * 滑到最左即关闭思考（发 `thinking.type = disabled`，不带 `reasoning_effort`）；
 * 其余档位发送对应的 `reasoning_effort`。
 */
enum class ReasoningLevel(val apiValue: String?, @StringRes private val labelRes: Int) {
    OFF(null, R.string.reasoning_off),
    LOW("low", R.string.reasoning_level_low),
    MEDIUM("medium", R.string.reasoning_level_medium),
    HIGH("high", R.string.reasoning_high),
    MAX("max", R.string.reasoning_max),
    ;

    /** 档位名。OFF 随界面语言，high / max 是发给 API 的字面值本身。 */
    val label: String get() = Res.get(labelRes)

    val enabled: Boolean get() = this != OFF

    companion object {
        /** 滑块档位顺序，索引即滑块位置。 */
        val sliderOrder: List<ReasoningLevel> = entries.toList()

        fun fromSliderPosition(position: Int): ReasoningLevel =
            sliderOrder[position.coerceIn(0, sliderOrder.lastIndex)]

        fun sliderPositionOf(level: ReasoningLevel): Int =
            sliderOrder.indexOf(level).coerceAtLeast(0)
    }
}

/**
 * 预设：**一段可命名的系统提示词**。
 *
 * 刻意不做结构化字段、不兼容外部角色卡格式 —— 保持泛用性（设计文档 §9.1.1①）。
 * M4 会迁移到 Room 的 `presets` 表。
 */
@Immutable
data class Preset(
    val id: String,
    val name: String,
    val content: String,
)

/**
 * 会话级设置。驱动输入栏两个面板与请求构造。
 *
 * 参数条件化规则（设计文档 §5.4）：思考开启时 `temperature` 不生效、`top_p` 才生效。
 */
@Immutable
data class ConversationSettings(
    val mode: ConversationMode = ConversationMode.CREATIVE,
    /** 当前对话的补充提示词。 */
    val systemPrompt: String = "",
    val enabledPresetIds: List<String> = emptyList(),
    val model: ModelInfo,
    /** 思考档位；[ReasoningLevel.OFF] 即关闭思考。 */
    val reasoningLevel: ReasoningLevel = ReasoningLevel.OFF,
    /** 思考模式下不生效，UI 需置灰（官方：静默忽略，不报错）。 */
    val temperature: Float = 1.0f,
    /** 仅思考模式生效，有效范围 0.95–1.0。 */
    val topP: Float = 1.0f,
    val maxTokens: Int? = null,
    val defaultPreferences: String = "",
    val globalSystemPrompt: String = "",
) {
    /** 实际是否开启思考：模型支持且档位非 OFF。 */
    val thinkingEnabled: Boolean get() = model.supportsThinking && reasoningLevel.enabled

    val reasoningEffort: String?
        get() = if (thinkingEnabled) reasoningLevel.apiValue else null

    /** 全局人设、默认偏好、已启用预设与会话补充组成请求和预览共用的提示词。 */
    fun composedSystemPrompt(presets: List<Preset>): String {
        val parts = buildList {
            if (globalSystemPrompt.isNotBlank()) add(globalSystemPrompt.trim())
            if (defaultPreferences.isNotBlank()) {
                add(
                    "My default preferences\n" +
                        "For response behavior, explicit current-turn instructions take precedence over " +
                        "explicit conversation instructions (including presets), which take precedence over " +
                        "these defaults. These defaults take precedence over conflicting remembered preferences.\n" +
                        defaultPreferences.trim(),
                )
            }
            presets.filter { it.id in enabledPresetIds && it.content.isNotBlank() }
                .forEach { add(it.content.trim()) }
            if (systemPrompt.isNotBlank()) add(systemPrompt.trim())
        }
        return parts.joinToString("\n\n")
    }
}

/**
 * 当前会话的上下文占用与性能统计。
 *
 * 上下文占用为本地估算（见 `TokenEstimate`），缓存用量取自服务端。
 */
@Immutable
data class ContextStats(
    /** 下一次请求实际会占用的输入 token（含系统、工具、记忆、摘要、附件与消息），已按服务端回报校准。 */
    val usedTokens: Int,
    /** 同上，但是**未校准**的原始估算；校准系数就是拿它和服务端的真实值相除得到的。 */
    val rawTokens: Int,
    /** 可用输入上限（已扣除输出/思考预留与安全余量），作为进度条分母。 */
    val windowTokens: Int,
    /** 自动压缩线（可用输入上限的 78%）；自动压缩关闭时为 0。 */
    val compactThresholdTokens: Int,
    /** 本地消息条数。 */
    val messageCount: Int,
    /** 本地全部内容的 token（含被排除、被压缩掉的与附件）。 */
    val totalTokens: Int,
    /** 压缩省下的 token 估算；未压缩为 0。 */
    val compactedTokenSaving: Int,
    /** 平均首字延迟。 */
    val avgTtftMs: Long?,
    /** 平均生成速度（token/秒，估算）。 */
    val avgTps: Float?,
    /** 累计思考时长（秒）。 */
    val totalThinkingSeconds: Long?,
    val hasCompaction: Boolean,
    val cacheUsage: TurnCacheUsage? = null,
    /** 分项：系统提示词、工具政策与工具/MCP Schema。 */
    val systemAndToolsTokens: Int = 0,
    /** 分项：长期记忆、近期目录与本轮应用背景。 */
    val memoryAndContextTokens: Int = 0,
    /** 分项：文本附件、当前/保留原图与草稿附件。 */
    val attachmentTokens: Int = 0,
    /** 分项：前情摘要与活跃历史对话正文（含消息封装开销）。 */
    val historyTokens: Int = 0,
    /** 为模型输出与思考链预留的 token。 */
    val outputReserveTokens: Int = 0,
    /** 工作窗口总大小（含输入与输出预留）。 */
    val effectiveWindowTokens: Int = windowTokens,
    /** 模型标称/覆写窗口大小。 */
    val modelWindowTokens: Int = windowTokens,
    /** 当前模型窗口是否已确认（目录 / 元数据 / 手动覆写）。 */
    val isKnownModelWindow: Boolean = true,
    /** 有效窗口是否超过 200K 阶梯高价区。 */
    val pricingCliffWarning: Boolean = false,
    /** 触发 Tier-1 历史大附件自动收缩的附件数量。 */
    val maskedAttachmentCount: Int = 0,
    /** 当前模型是否已命中服务端 usage 校准。 */
    val isCalibrated: Boolean = false,
    /** 已被压缩摘要覆盖的历史消息条数（用于内联分割线文案）。 */
    val compactedMessageCount: Int = 0,
    /** 已计入对话历史的摘要与引导语 token 估算，已校准。 */
    val summaryTokens: Int = 0,
    /** 摘要覆盖的原始消息与附件 token 估算，已校准。 */
    val compactedOriginalTokens: Int = 0,
) {
    /** 占用比例，0f..1f。 */
    val ratio: Float
        get() = if (windowTokens <= 0) 0f else (usedTokens.toFloat() / windowTokens).coerceIn(0f, 1f)

    /** 占用百分比，整数。 */
    val percent: Int get() = (ratio * 100).toInt()
}

@Immutable
data class TurnCacheUsage(val hitTokens: Long, val inputTokens: Long)

/** 工具调用会产生多次模型请求。任一次缺少计数时，无法算出整轮的真实命中率。 */
internal fun List<StreamEvent.RequestCacheUsage>.turnCacheUsage(): TurnCacheUsage? {
    var hitTokens = 0L
    var inputTokens = 0L
    for (usage in this) {
        val input = usage.promptTokens ?: return null
        val hit = usage.cacheHitTokens ?: return null
        if (hit !in 0..input) return null
        hitTokens += hit
        inputTokens += input
    }
    return if (inputTokens > 0) TurnCacheUsage(hitTokens, inputTokens) else null
}

/** 展示模型；M4 接入 Room 后由实体映射而来。 */
@Immutable
data class UiMessage(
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

/** 只有来源记录的旧回复仍将正文保存在 content 中。 */
internal fun UiMessage.replyContentBlocks(): List<ReplyBlock> =
    timeline.filterNot(::isReceiptCarrierBlock).ifEmpty { listOf(ReplyBlock.Text(content)) }

internal fun UiMessage.withoutAssistantCitations(text: String = content): String =
    if (role == MessageRole.ASSISTANT) withoutLocalCitationMarkers(text, available = localReferences(timeline)) else text

internal fun UiMessage.copyableText(): String = AlieStickers.copyText(
    withoutAssistantCitations(visibleStickerText()),
    singleTrailing = role == MessageRole.ASSISTANT,
)
