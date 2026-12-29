package com.simplechat.app.ui.chat

import com.simplechat.app.chat.isReceiptCarrierBlock
import com.simplechat.app.chat.withoutAssistantCitations
import androidx.compose.runtime.Immutable
import com.simplechat.app.R
import com.simplechat.app.data.Res
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.StreamEvent

// 保留已有界面调用入口，仓库直接使用共享模型。
typealias UiMessage = com.simplechat.app.chat.ChatMessage
typealias ConversationMode = com.simplechat.app.chat.ConversationMode
typealias MessageRole = com.simplechat.app.chat.MessageRole
typealias MessageStatus = com.simplechat.app.chat.MessageStatus
typealias ReasoningLevel = com.simplechat.app.chat.ReasoningLevel
typealias Preset = com.simplechat.app.chat.Preset

val ConversationMode.title: String get() = Res.get(when (this) {
    ConversationMode.CREATIVE -> R.string.mode_creative_title
    ConversationMode.ROLEPLAY -> R.string.mode_roleplay_title
})

val ConversationMode.emptyTitle: String get() = Res.get(when (this) {
    ConversationMode.CREATIVE -> R.string.mode_creative_empty
    ConversationMode.ROLEPLAY -> R.string.mode_roleplay_empty
})

val ConversationMode.caption: String get() = Res.get(when (this) {
    ConversationMode.CREATIVE -> R.string.mode_creative_caption
    ConversationMode.ROLEPLAY -> R.string.mode_roleplay_caption
})

val ReasoningLevel.label: String get() = when (this) {
    ReasoningLevel.OFF -> "Off"
    ReasoningLevel.LOW -> "Low"
    ReasoningLevel.MEDIUM -> "Medium"
    ReasoningLevel.HIGH -> "High"
    ReasoningLevel.MAX -> "Max"
}

internal enum class ReplyRecovery { KEYS, RESET, COMPACT, SYSTEM_ROUTE, RETRY }
internal data class FailedReply(val conversationId: String, val replyId: String, val profileId: String, val error: String, val action: ReplyRecovery)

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
    val thinkingEnabled: Boolean get() = reasoningLevel.enabled

    /** 选档即按原来的手动启用方式请求思考，只覆盖聊天请求，不改写服务商保存的能力标记。 */
    internal val requestModel: ModelInfo
        get() = if (thinkingEnabled && !model.supportsThinking) model.copy(supportsThinking = true) else model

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

/** 只有来源记录的旧回复仍将正文保存在 content 中。 */
internal fun UiMessage.replyContentBlocks(): List<ReplyBlock> =
    timeline.filterNot(::isReceiptCarrierBlock).ifEmpty { listOf(ReplyBlock.Text(content)) }

internal fun UiMessage.copyableText(): String = AlieStickers.copyText(
    withoutAssistantCitations(visibleStickerText()),
    singleTrailing = role == MessageRole.ASSISTANT,
)
