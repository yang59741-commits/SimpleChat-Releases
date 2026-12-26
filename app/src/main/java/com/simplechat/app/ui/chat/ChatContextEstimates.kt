package com.simplechat.app.ui.chat

import com.simplechat.app.data.TokenCalibration
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.media.ChatImageTools
import com.simplechat.app.memory.MemorySaveResult
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.MemoryToolSession
import com.simplechat.app.memory.MemoryWriteMode
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.HistoryToolRunner
import com.simplechat.app.net.MemoryTools
import com.simplechat.app.net.TokenizerFamily

/** Anthropic 直接声明历史工具，OpenAI 的历史与搜索策略由外层循环追加。 */
internal fun estimateRequestToolTokens(
    tools: MemoryTools?,
    family: TokenizerFamily,
    anthropic: Boolean,
    historyAuthorized: Boolean,
    searchEnabled: Boolean,
    immersiveHistory: Boolean,
): Int {
    val schemas = tools?.let { clientToolsCharacterCounts(it).estimate(family) } ?: 0
    if (anthropic) return schemas + if (searchEnabled) ANTHROPIC_SEARCH_TOOL_BASELINE_TOKENS else 0
    if (!searchEnabled && !historyAuthorized && tools == null) return 0
    val history = if (historyAuthorized) historyToolsCounts.getValue(immersiveHistory).estimate(family)
        else TokenEstimate.of(HistoryToolRunner.DENIED_POLICY, family)
    return schemas + history + if (searchEnabled) searchToolsCounts.estimate(family) else 0
}

internal fun estimateToolPolicyBaselineTokens(
    includeHistory: Boolean,
    includeMemory: Boolean,
    includeWebSearch: Boolean,
    includeImageTools: Boolean = false,
    family: TokenizerFamily = TokenizerFamily.DEEPSEEK,
    memoryWriteMode: String,
    memoryReadOnly: Boolean = false,
    apiStyle: ApiStyle,
    immersiveHistory: Boolean,
): Int {
    var tokens = 0
    if (includeHistory) tokens += historyToolsCounts.getValue(immersiveHistory).estimate(family)
    if (includeMemory) {
        val counts = when {
            memoryReadOnly || memoryWriteMode == MemoryWriteMode.READ_ONLY -> memoryReadOnlyToolsCounts
            memoryWriteMode == MemoryWriteMode.AUTO -> memoryAutoToolsCounts
            else -> memoryHybridToolsCounts
        }
        tokens += counts.estimate(family)
    }
    if (includeWebSearch) {
        tokens += if (apiStyle == ApiStyle.ANTHROPIC) {
            ANTHROPIC_SEARCH_TOOL_BASELINE_TOKENS
        } else {
            searchToolsCounts.estimate(family)
        }
    }
    if (includeImageTools) tokens += imageToolsCounts.estimate(family)
    return tokens
}

internal fun estimateMcpSchemaTokens(
    tools: List<com.simplechat.app.mcp.McpToolSpec>,
    family: TokenizerFamily,
): Int = tools.sumOf { tool ->
    TokenEstimate.of(tool.name + "\n" + tool.description + "\n" + tool.inputSchemaJson, family)
}

internal fun estimateOutgoingAttachmentsRaw(
    outgoing: List<UiMessage>,
    family: TokenizerFamily,
    originalUserImages: Boolean,
    currentUserId: String? = outgoing.lastOrNull()?.takeIf { it.role == MessageRole.USER }?.id,
    includeGeneratedAssistantImages: Boolean = true,
): Int {
    val recentGeneratedAssistantIds = recentGeneratedImageIds(outgoing, includeGeneratedAssistantImages)
    return outgoing.sumOf { msg ->
        when {
            msg.id == currentUserId && originalUserImages -> msg.originalInputTokensFor(family)
            msg.id == currentUserId || msg.id in recentGeneratedAssistantIds -> msg.attachmentTokensFor(family)
            else -> msg.historyAttachmentTokensFor(family)
        }
    }
}

/** 计算压缩节省的 token 数并统一乘以当前模型校准系数，与顶部 `usedTokens` 口径对齐。 */
internal fun calibratedCompactedTokenSaving(
    originalTokens: Int,
    summaryRawTokens: Int,
    calibrationFactor: Float?,
): Int = TokenCalibration.apply((originalTokens - summaryRawTokens).coerceAtLeast(0), calibrationFactor)

/** 估算续写场景下末尾 assistant 前缀（正文 + 开启思考时的思维链 + 封装开销）的原始 token 数。 */
internal fun estimatePrefixRawTokens(
    prefix: UiMessage?,
    thinkingEnabled: Boolean,
    family: TokenizerFamily,
): Int {
    if (prefix == null) return 0
    val textTokens = prefix.contentTokenCounts.estimate(family)
    val thinkingTokens = if (thinkingEnabled && !prefix.reasoning.isNullOrBlank()) {
        TokenEstimate.of(prefix.reasoning, family)
    } else {
        0
    }
    return textTokens + thinkingTokens + TokenEstimate.MESSAGE_FRAMING_TOKENS
}

/** 发前硬保护拦截判定：经过压缩与硬截断后若仍超出输入上限（或单轮本身超限），禁止发出请求。 */
internal fun shouldBlockOversizedTurn(
    preSendCalibrated: Int,
    inputCeiling: Int,
    trimResult: HardTrimResult? = null,
): Boolean = preSendCalibrated > inputCeiling || trimResult?.exceedsBudget == true

private fun clientToolsCharacterCounts(tools: MemoryTools): TokenEstimate.CharacterCounts {
    var total = TokenEstimate.countCharacters(tools.policy)
    for (definition in tools.definitions) {
        total += TokenEstimate.countCharacters(definition.function.toString())
    }
    return total
}

/** 由真实工具政策与序列化 JSON Schema 推算的字符统计（按模型分词家族折算 token）。 */
private val historyToolsCounts by lazy {
    listOf(false, true).associateWith { immersive ->
        val runner = HistoryToolRunner(search = { "" }, read = { "" }, immersive = immersive)
        clientToolsCharacterCounts(checkNotNull(runner.asClientTools { }))
    }
}
private val memoryHybridToolsCounts: TokenEstimate.CharacterCounts by lazy {
    memoryToolsCharacterCounts(MemoryWriteMode.HYBRID, readOnly = false)
}
private val memoryAutoToolsCounts: TokenEstimate.CharacterCounts by lazy {
    memoryToolsCharacterCounts(MemoryWriteMode.AUTO, readOnly = false)
}
private val memoryReadOnlyToolsCounts: TokenEstimate.CharacterCounts by lazy {
    memoryToolsCharacterCounts(MemoryWriteMode.READ_ONLY, readOnly = true)
}
private val imageToolsCounts: TokenEstimate.CharacterCounts by lazy {
    val tools = ChatImageTools.enhanced(
        userText = "画一张猫",
        slots = emptyMap(),
        hasRecentImage = false,
        generate = { error("baseline only") },
        onDirectionProposal = {},
    )
    clientToolsCharacterCounts(tools)
}
/** OpenAI 通道 `SearchChatStream.SEARCH_POLICY + SEARCH_TOOL` 字符规模。 */
private val searchToolsCounts = TokenEstimate.CharacterCounts(cjk = 205, total = 415)
private const val ANTHROPIC_SEARCH_TOOL_BASELINE_TOKENS = 45

private fun memoryToolsCharacterCounts(writeMode: String, readOnly: Boolean): TokenEstimate.CharacterCounts {
    val session = MemoryToolSession(
        conversationId = "",
        messageId = "",
        userText = "",
        read = { MemoryState() },
        save = { _, _ -> MemorySaveResult("unavailable") },
        reportError = {},
        writeMode = writeMode,
        readOnly = readOnly,
    )
    return clientToolsCharacterCounts(session)
}
