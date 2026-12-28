package com.simplechat.app.ui.chat

import com.simplechat.app.chat.withoutAssistantCitations
import com.simplechat.app.net.MessageContent
import com.simplechat.app.net.OutMessageDto
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 组装 OpenAI 兼容通道的 `messages` 数组（纯函数，可直接单测）。
 *
 * 历史 `assistant` 消息一律不回传 `reasoning_content`（`reasoningContent = null`），
 * 仅在续写场景下由末尾 `prefix.asOpenAiPrefix(thinkingEnabled)` 携带当前前缀思考。
 */
internal fun buildOpenAiRequestMessages(
    thinkingEnabled: Boolean,
    turnContext: TurnContext?,
    system: String,
    summary: String?,
    recapIntro: String,
    path: List<UiMessage>,
    prefix: UiMessage?,
    assistantStickersEnabled: Boolean = true,
    continuationInstruction: String? = null,
): List<OutMessageDto> {
    val request = mutableListOf<OutMessageDto>()

    if (system.isNotBlank()) {
        request += OutMessageDto(role = "system", content = MessageContent.text(system))
    }

    if (!summary.isNullOrBlank()) {
        request += OutMessageDto(
            role = "system",
            content = MessageContent.text(recapIntro + summary),
        )
    }

    path.forEach { message ->
        val text = AlieStickers.outgoingText(
            raw = message.withoutAssistantCitations(),
            isUser = message.role == MessageRole.USER,
            assistantStickersEnabled = assistantStickersEnabled,
        )
        val role = if (message.role == MessageRole.USER) "user" else "assistant"
        val content = userContent(text, message.attachments).withTurnContext(message, turnContext)
        val previous = request.lastOrNull()
        if (role == "user" && previous?.role == role) {
            val previousContent = previous.content
            val merged = if (previousContent is JsonPrimitive && content is JsonPrimitive) {
                MessageContent.text(previousContent.content + "\n\n" + content.content)
            } else {
                fun parts(value: JsonElement) = if (value is JsonArray) value.toList() else
                    listOf(JsonObject(mapOf("type" to JsonPrimitive("text"), "text" to value)))
                JsonArray(parts(previousContent) + parts(content))
            }
            request[request.lastIndex] = previous.copy(content = merged)
        } else request += OutMessageDto(
            role = role,
            content = content,
            reasoningContent = null,
        )
    }

    if (prefix != null) {
        if (continuationInstruction == null) {
            request += prefix.asOpenAiPrefix(thinkingEnabled)
        } else {
            // Non-prefix endpoints resume with a normal turn, without forwarding private reasoning.
            request += OutMessageDto(role = "assistant", content = MessageContent.text(prefix.content))
            request += OutMessageDto(role = "user", content = MessageContent.text(continuationInstruction))
        }
    }
    return request
}
