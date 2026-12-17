package com.simplechat.app.net

import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.ContextBudget
import com.simplechat.app.net.anthropic.AnthropicMessageParam
import com.simplechat.app.net.anthropic.AnthropicRequest
import com.simplechat.app.net.anthropic.AnthropicThinking
import com.simplechat.app.net.anthropic.isDeepSeekAnthropicEndpoint
import kotlinx.coroutines.flow.Flow

/** Streams a short text-only task using the connection selected for its conversation. */
internal fun ChatApi.streamPlainText(
    stored: StoredSettings,
    model: ModelInfo,
    openCodeSessionId: String,
    systemPrompt: String,
    userPrompt: String,
    maxTokens: Int?,
    temperature: Double,
    protocol: ApiStyle = stored.resolvedApiStyle,
    thinkingEnabled: Boolean = false,
    reasoningEffort: String? = null,
    requireTerminalEvent: Boolean = false,
): Flow<StreamEvent> {
    val providerKind = ProviderKind.entries.firstOrNull { it.name == stored.providerId } ?: ProviderKind.DEEPSEEK
    val baseUrl = stored.baseUrl.ifBlank { providerKind.defaultBaseUrl }
    val headers = providerKind.headersFor(openCodeSessionId)
    val thinkingActive = thinkingEnabled && model.supportsThinking
    val output = ContextBudget.plan(
        model = model,
        cap = ContextBudget.MODEL_MAX_CAP,
        thinkingEnabled = thinkingActive,
        userMaxTokens = maxTokens,
        requiresOutputLimit = AnthropicRequest.requiresOutputLimit(protocol, baseUrl, model.id),
    ).requestMaxTokens
    val credentials = stored.activeCredentials()
    return if (protocol == ApiStyle.ANTHROPIC) {
        streamMessage(
            baseUrl = baseUrl,
            apiKey = stored.apiKey,
            request = AnthropicRequest(
                model = model.id,
                system = systemPrompt,
                messages = listOf(
                    AnthropicMessageParam(
                        role = AnthropicMessageParam.RoleUser,
                        content = MessageContent.text(userPrompt),
                    ),
                ),
                thinking = if (thinkingActive) AnthropicThinking.Enabled else AnthropicThinking.Disabled,
                maxTokens = output,
                nativeClaude = !isDeepSeekAnthropicEndpoint(baseUrl),
            ),
            extraHeaders = headers,
            credentials = credentials,
        )
    } else {
        streamChat(
            baseUrl = baseUrl,
            apiKey = stored.apiKey,
            model = model,
            messages = listOf(
                OutMessageDto(role = "system", content = MessageContent.text(systemPrompt)),
                OutMessageDto(role = "user", content = MessageContent.text(userPrompt)),
            ),
            thinkingEnabled = thinkingActive,
            reasoningEffort = if (thinkingActive) reasoningEffort else null,
            offReasoningEffort = stored.offReasoningEffort,
            maxTokens = output,
            temperature = temperature,
            extraHeaders = headers,
            credentials = credentials,
            requireTerminalEvent = requireTerminalEvent,
        )
    }
}

/** Returns completed reply text for a short background request on the selected provider protocol. */
internal suspend fun ChatApi.requestPlainText(
    stored: StoredSettings,
    model: ModelInfo,
    openCodeSessionId: String,
    systemPrompt: String,
    userPrompt: String,
    maxTokens: Int,
    temperature: Double,
    onError: (StreamEvent.Error) -> Unit = {},
    thinkingEnabled: Boolean = false,
    reasoningEffort: String? = null,
): String? {
    val kind = ProviderKind.entries.firstOrNull { it.name == stored.providerId } ?: ProviderKind.DEEPSEEK
    if (stored.baseUrl.ifBlank { kind.defaultBaseUrl }.isBlank() || (!stored.hasKey && kind != ProviderKind.OPENCODE_GO)) return null
    val style = stored.resolvedApiStyle
    val events = streamPlainText(
        stored = stored,
        model = model,
        openCodeSessionId = openCodeSessionId,
        systemPrompt = systemPrompt,
        userPrompt = userPrompt,
        maxTokens = maxTokens,
        temperature = temperature,
        thinkingEnabled = thinkingEnabled,
        reasoningEffort = reasoningEffort,
    )
    val text = StringBuilder()
    var done = false
    var stoppedNormally = false
    var failed = false
    events.collect { event ->
        when (event) {
            is StreamEvent.Content -> text.append(event.text)
            is StreamEvent.BlockStart -> (event.block as? ReplyBlock.Text)?.let { text.append(it.text) }
            is StreamEvent.TextDelta -> text.append(event.text)
            is StreamEvent.Stopped -> when (event.reason) {
                "stop", "end_turn", "stop_sequence" -> stoppedNormally = true
                else -> failed = true
            }
            StreamEvent.Done -> done = true
            is StreamEvent.Error -> {
                failed = true
                onError(event)
            }
            else -> Unit
        }
    }
    // OpenAI-compatible streams can finish with [DONE] alone. Messages reports a separate stop reason.
    return text.toString().takeIf { !failed && done && (style == ApiStyle.OPENAI || stoppedNormally) }
}
