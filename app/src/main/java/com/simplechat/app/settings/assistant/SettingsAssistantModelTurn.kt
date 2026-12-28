package com.simplechat.app.settings.assistant

import com.simplechat.app.balance.TokenLedgerEntry
import com.simplechat.app.balance.TokenLedgerStore
import com.simplechat.app.data.ContextBudget
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.auxiliaryModel
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.StreamEvent
import com.simplechat.app.net.anthropic.AnthropicPromptCaching
import com.simplechat.app.net.anthropic.AnthropicRequest
import com.simplechat.app.net.anthropic.AnthropicThinking
import com.simplechat.app.net.anthropic.isNativeClaudeEndpoint
import com.simplechat.app.net.headersFor
import com.simplechat.app.net.streamPlainText
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingsAssistantContext
import com.simplechat.app.settings.catalog.SettingsCatalogEngine
import com.simplechat.app.settings.catalog.SettingsChangeProposal
import com.simplechat.app.settings.catalog.SettingsNavigationAction
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal class SettingsAssistantModelTurn(
    private val engine: SettingsCatalogEngine,
    private val chatApi: ChatApi,
    private val openCodeSessionId: String,
    private val tokenLedgerStore: TokenLedgerStore?,
    private val nowMs: () -> Long,
    private val state: MutableStateFlow<SettingsAssistantUiState>,
    private val prompts: SettingsAssistantPrompts,
    private val uiText: (String, String) -> String,
) {
    private val unsupportedToolModels = ConcurrentHashMap.newKeySet<String>()

    internal fun clearUnsupportedToolsCache() {
        unsupportedToolModels.clear()
    }

    // ── 核心流式调度与 400 自动降级 ────────────────────────────

    suspend fun executeModelTurn(
        replyId: String,
        userText: String,
        priorHistory: List<Pair<SettingsAssistantRole, String>>,
        stored: StoredSettings,
        providerKind: ProviderKind,
        ctx: SettingsAssistantContext,
    ) {
        val baseUrl = stored.baseUrl.ifBlank { providerKind.defaultBaseUrl }
        val model = stored.auxiliaryModel()
        val style = stored.resolvedApiStyle
        val credentials = stored.activeCredentials()
        val headers = providerKind.headersFor(openCodeSessionId)
        val modelKey = "${stored.activeProfileId}:${model.id}"

        val outputLimit = ContextBudget.plan(
            model = model,
            cap = ContextBudget.MODEL_MAX_CAP,
            thinkingEnabled = false,
            userMaxTokens = MAX_ASSISTANT_OUTPUT_TOKENS,
            requiresOutputLimit = AnthropicRequest.requiresOutputLimit(style, baseUrl, model.id),
        ).requestMaxTokens

        val requestUsages = mutableListOf<StreamEvent.RequestCacheUsage>()
        var fallbackPromptTokens = 0
        var totalCompletionTokens = 0

        fun recordUsage(event: StreamEvent.Usage) {
            if (event.promptTokens > 0) fallbackPromptTokens += event.promptTokens
            if (event.completionTokens > 0) totalCompletionTokens += event.completionTokens
        }

        var needFallback = modelKey in unsupportedToolModels
        var nativeSucceeded = false
        var terminalError: String? = null

        if (!needFallback) {
            val collectedProposals = mutableListOf<SettingsChangeProposal>()
            val collectedNavActions = mutableListOf<SettingsNavigationAction>()
            val textBuf = StringBuilder()
            var toolRanSinceText = false
            var lastFlushMs = 0L

            val turnJob = currentCoroutineContext()[Job]
            val toolSession = SettingsToolSession(
                engine = engine,
                context = ctx,
                isActive = { turnJob?.isActive == true },
                onStatus = { hint ->
                    if (hint != null) toolRanSinceText = true
                    patchMessage(replyId) { it.copy(statusHint = hint) }
                },
                onProposal = { proposal ->
                    synchronized(collectedProposals) {
                        collectedProposals += proposal
                    }
                    state.update { st ->
                        st.copy(
                            proposalStatuses = st.proposalStatuses + (proposal.id to ProposalCardStatus.PENDING),
                            messages = st.messages.map { msg ->
                                if (msg.id == replyId) msg.copy(proposals = msg.proposals + proposal) else msg
                            },
                        )
                    }
                },
                onNavigateAction = { action ->
                    val added = synchronized(collectedNavActions) {
                        if (collectedNavActions.any { it.route == action.route && it.highlightKey == action.highlightKey }) {
                            false
                        } else {
                            collectedNavActions += action
                            true
                        }
                    }
                    if (added) {
                        patchMessage(replyId) { it.copy(navActions = it.navActions + action.withLocalizedRoute()) }
                    }
                },
            )

            fun appendVisibleText(delta: String) {
                if (delta.isEmpty()) return
                if (toolRanSinceText && textBuf.isNotEmpty() && !textBuf.endsWith("\n")) {
                    textBuf.append("\n\n")
                }
                toolRanSinceText = false
                textBuf.append(delta)
                val now = nowMs()
                if (now - lastFlushMs >= STREAM_UI_FLUSH_MS || textBuf.length <= delta.length) {
                    lastFlushMs = now
                    val snapshot = textBuf.toString()
                    patchMessage(replyId) { it.copy(text = snapshot) }
                }
            }

            var streamError: StreamEvent.Error? = null
            val flow = if (style == ApiStyle.ANTHROPIC) {
                val nativeClaude = isNativeClaudeEndpoint(baseUrl)
                val anthropicMessages = prompts.buildAnthropicMessages(priorHistory, userText)
                val request = AnthropicRequest(
                    model = model.id,
                    system = SETTINGS_ASSISTANT_SYSTEM_PROMPT,
                    cacheableSystem = SETTINGS_ASSISTANT_SYSTEM_PROMPT,
                    messages = anthropicMessages,
                    thinking = AnthropicThinking.Disabled,
                    tools = emptyList(),
                    title = null,
                    maxTokens = outputLimit,
                    promptCaching = AnthropicPromptCaching.shouldEnable(baseUrl, model.id),
                    nativeClaude = nativeClaude,
                )
                chatApi.streamMessage(
                    baseUrl = baseUrl,
                    apiKey = stored.apiKey,
                    request = request,
                    extraHeaders = headers,
                    memoryTools = toolSession,
                    credentials = credentials,
                )
            } else {
                val openAiMessages = prompts.buildOpenAiMessages(priorHistory, userText)
                chatApi.streamChat(
                    baseUrl = baseUrl,
                    apiKey = stored.apiKey,
                    model = model,
                    messages = openAiMessages,
                    thinkingEnabled = false,
                    offReasoningEffort = stored.offReasoningEffort,
                    maxTokens = outputLimit,
                    temperature = ASSISTANT_TEMPERATURE,
                    extraHeaders = headers,
                    search = null,
                    historySearch = null,
                    historyRead = null,
                    memoryTools = toolSession,
                    credentials = credentials,
                )
            }

            flow.collect { event ->
                when (event) {
                    is StreamEvent.Content -> appendVisibleText(event.text)
                    is StreamEvent.BlockStart -> (event.block as? ReplyBlock.Text)?.let { appendVisibleText(it.text) }
                    is StreamEvent.TextDelta -> appendVisibleText(event.text)
                    is StreamEvent.Usage -> recordUsage(event)
                    is StreamEvent.RequestCacheUsage -> requestUsages += event
                    is StreamEvent.Error -> streamError = event
                    else -> Unit
                }
            }

            val err = streamError
            val hasAnyOutput = textBuf.isNotEmpty() || collectedProposals.isNotEmpty() || collectedNavActions.isNotEmpty()
            if (err != null && !hasAnyOutput && SettingsAssistantController.isUnsupportedToolsError(err.code, err.message)) {
                unsupportedToolModels += modelKey
                needFallback = true
            } else if (err != null) {
                terminalError = err.message
                patchMessage(replyId) {
                    it.copy(
                        text = textBuf.toString(),
                        streaming = false,
                        statusHint = null,
                        errorMessage = err.message,
                    )
                }
            } else {
                nativeSucceeded = true
                patchMessage(replyId) {
                    it.copy(
                        text = textBuf.toString().trim(),
                        streaming = false,
                        statusHint = null,
                        errorMessage = null,
                    )
                }
            }
        }

        if (needFallback) {
            requestUsages.clear()
            fallbackPromptTokens = 0
            totalCompletionTokens = 0
            patchMessage(replyId) {
                it.copy(
                    text = "",
                    usedFallbackMode = true,
                    statusHint = uiText("当前模型不支持原生工具调用，已切换纯文本兼容模式…", "Using text compatibility mode for this model…"),
                    errorMessage = null,
                )
            }
            val fallbackSystemPrompt = prompts.buildFallbackSystemPrompt(userText, ctx)
            val fallbackUserPrompt = prompts.buildFallbackUserPrompt(priorHistory, userText)
            val rawBuf = StringBuilder()
            var lastFlushMs = 0L
            var fallbackError: String? = null

            chatApi.streamPlainText(
                stored = stored,
                model = model,
                openCodeSessionId = openCodeSessionId,
                systemPrompt = fallbackSystemPrompt,
                userPrompt = fallbackUserPrompt,
                maxTokens = outputLimit,
                temperature = ASSISTANT_TEMPERATURE,
                protocol = style,
            ).collect { event ->
                when (event) {
                    is StreamEvent.Content -> {
                        rawBuf.append(event.text)
                        val now = nowMs()
                        if (now - lastFlushMs >= STREAM_UI_FLUSH_MS) {
                            lastFlushMs = now
                            val visible = SettingsActionFallbackParser.stripActionBlocksForDisplay(
                                rawBuf.toString(),
                                streaming = true,
                            )
                            patchMessage(replyId) { it.copy(text = visible, statusHint = null) }
                        }
                    }
                    is StreamEvent.BlockStart -> (event.block as? ReplyBlock.Text)?.let { block ->
                        if (block.text.isNotEmpty()) {
                            rawBuf.append(block.text)
                            val visible = SettingsActionFallbackParser.stripActionBlocksForDisplay(
                                rawBuf.toString(),
                                streaming = true,
                            )
                            patchMessage(replyId) { it.copy(text = visible, statusHint = null) }
                        }
                    }
                    is StreamEvent.TextDelta -> {
                        rawBuf.append(event.text)
                        val now = nowMs()
                        if (now - lastFlushMs >= STREAM_UI_FLUSH_MS) {
                            lastFlushMs = now
                            val visible = SettingsActionFallbackParser.stripActionBlocksForDisplay(
                                rawBuf.toString(),
                                streaming = true,
                            )
                            patchMessage(replyId) { it.copy(text = visible, statusHint = null) }
                        }
                    }
                    is StreamEvent.Usage -> recordUsage(event)
                    is StreamEvent.RequestCacheUsage -> requestUsages += event
                    is StreamEvent.Error -> fallbackError = event.message
                    else -> Unit
                }
            }

            if (fallbackError != null) {
                terminalError = fallbackError
                val partialVisible = SettingsActionFallbackParser.stripActionBlocksForDisplay(
                    rawBuf.toString(),
                    streaming = false,
                )
                patchMessage(replyId) {
                    it.copy(
                        text = partialVisible,
                        streaming = false,
                        statusHint = null,
                        usedFallbackMode = true,
                        errorMessage = fallbackError,
                    )
                }
            } else {
                val parsed = SettingsActionFallbackParser.parse(rawBuf.toString(), engine, ctx)
                state.update { st ->
                    val nextStatuses = st.proposalStatuses.toMutableMap()
                    parsed.proposals.forEach { p -> nextStatuses[p.id] = ProposalCardStatus.PENDING }
                    st.copy(
                        proposalStatuses = nextStatuses,
                        messages = st.messages.map { msg ->
                            if (msg.id == replyId) {
                                msg.copy(
                                    text = parsed.cleanText,
                                    proposals = parsed.proposals,
                                    navActions = parsed.navActions.filterNot {
                                        it.route == AppSettingRoute.TAB_MEDICATION && engine.medicationPrivacyEnabled
                                    }.map { it.withLocalizedRoute() },
                                    usedFallbackMode = true,
                                    streaming = false,
                                    statusHint = null,
                                    errorMessage = null,
                                )
                            } else msg
                        },
                    )
                }
                nativeSucceeded = true
            }
        }

        if (nativeSucceeded && terminalError == null) {
            recordTokenLedger(
                replyId = replyId,
                modelId = model.id,
                requestUsages = requestUsages,
                fallbackPromptTokens = fallbackPromptTokens,
                totalCompletionTokens = totalCompletionTokens,
            )
        }
    }

    private fun SettingsNavigationAction.withLocalizedRoute(): SettingsNavigationAction =
        if (label == route.labelZh) copy(label = uiText(route.labelZh, route.labelEn)) else this

    private fun recordTokenLedger(
        replyId: String,
        modelId: String,
        requestUsages: List<StreamEvent.RequestCacheUsage>,
        fallbackPromptTokens: Int,
        totalCompletionTokens: Int,
    ) {
        val store = tokenLedgerStore ?: return
        val promptTokens = requestUsages.mapNotNull { it.promptTokens }.sum()
            .takeIf { it > 0 } ?: fallbackPromptTokens.takeIf { it > 0 }
        val completionTokens = totalCompletionTokens.takeIf { it > 0 }
        if (promptTokens == null && completionTokens == null) return
        val cacheRead = requestUsages.mapNotNull { it.cacheHitTokens }.sum()
        val cacheWrite = requestUsages.mapNotNull { it.cacheWriteTokens }.sum()
        val measured = requestUsages
            .filter { it.cacheHitTokens != null || it.cacheWriteTokens != null }
            .mapNotNull { it.promptTokens }
            .takeIf { it.isNotEmpty() }
            ?.sum()
        store.append(
            TokenLedgerEntry(
                messageId = replyId,
                conversationId = SettingsAssistantController.LEDGER_CONVERSATION_ID,
                model = modelId,
                promptTokens = promptTokens ?: 0,
                completionTokens = completionTokens ?: 0,
                cacheReadTokens = cacheRead,
                cacheWriteTokens = cacheWrite,
                createdAt = nowMs(),
                cacheMeasuredInputTokens = measured,
            ),
        )
    }

    fun patchMessage(
        messageId: String,
        transform: (SettingsAssistantMessage) -> SettingsAssistantMessage,
    ) {
        state.update { current ->
            val idx = current.messages.indexOfFirst { it.id == messageId }
            if (idx < 0) current
            else {
                val updated = current.messages.toMutableList()
                updated[idx] = transform(updated[idx])
                current.copy(messages = updated)
            }
        }
    }
}

private const val MAX_ASSISTANT_OUTPUT_TOKENS = 2_048
private const val ASSISTANT_TEMPERATURE = 0.2
private const val STREAM_UI_FLUSH_MS = 40L
