package com.simplechat.app.net

import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.ContextBudget
import com.simplechat.app.net.anthropic.AnthropicMessageParam
import com.simplechat.app.net.anthropic.AnthropicRequest
import com.simplechat.app.net.anthropic.AnthropicThinking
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
): Flow<StreamEvent> {
    val providerKind = ProviderKind.entries.firstOrNull { it.name == stored.providerId } ?: ProviderKind.DEEPSEEK
    val baseUrl = stored.baseUrl.ifBlank { providerKind.defaultBaseUrl }
    val headers = providerKind.headersFor(openCodeSessionId)
    val output = ContextBudget.plan(
        model = model,
        cap = ContextBudget.MODEL_MAX_CAP,
        userMaxTokens = maxTokens,
        requiresOutputLimit = AnthropicRequest.requiresOutputLimit(protocol, baseUrl, model.id),
    ).requestMaxTokens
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
                thinking = AnthropicThinking.Disabled,
                maxTokens = output,
            ),
            extraHeaders = headers,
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
            thinkingEnabled = false,
            offReasoningEffort = stored.offReasoningEffort,
            maxTokens = output,
            temperature = temperature,
            extraHeaders = headers,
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
): String? {
    val kind = ProviderKind.entries.firstOrNull { it.name == stored.providerId } ?: ProviderKind.DEEPSEEK
    if (stored.baseUrl.ifBlank { kind.defaultBaseUrl }.isBlank() || (!stored.hasKey && kind != ProviderKind.OPENCODE_GO)) return null
    val style = stored.resolvedApiStyle
    val events = streamPlainText(stored, model, openCodeSessionId, systemPrompt, userPrompt, maxTokens, temperature)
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
            is StreamEvent.Error -> failed = true
            else -> Unit
        }
    }
    // OpenAI-compatible streams can finish with [DONE] alone. Messages reports a separate stop reason.
    return text.toString().takeIf { !failed && done && (style == ApiStyle.OPENAI || stoppedNormally) }
}
