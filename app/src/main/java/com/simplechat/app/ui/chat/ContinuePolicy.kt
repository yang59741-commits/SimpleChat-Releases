package com.simplechat.app.ui.chat

import com.simplechat.app.net.MessageContent
import com.simplechat.app.net.OutMessageDto
import com.simplechat.app.net.ReplyBlock

/** Only the final interrupted or truncated assistant can be resumed in place. */
internal fun canContinueReply(
    message: UiMessage,
    isLastOnPath: Boolean,
    openAiPrefix: Boolean = false,
): Boolean {
    if (!isLastOnPath || message.role != MessageRole.ASSISTANT) return false
    if (openAiPrefix && message.content.isBlank()) return false
    if (!openAiPrefix && message.timeline.isEmpty()) return false
    if (message.timeline.any { it is ReplyBlock.ToolUse || it is ReplyBlock.SearchResult || it is ReplyBlock.FetchResult }) return false
    return when (message.status) {
        MessageStatus.STOPPED -> true
        MessageStatus.DONE -> message.stopReason == ReplyMaxTokens || (openAiPrefix && message.stopReason == "length")
        else -> false
    }
}

internal fun UiMessage.asOpenAiPrefix(thinking: Boolean) = OutMessageDto(
    role = "assistant",
    content = MessageContent.text(content),
    reasoningContent = reasoning?.takeIf { thinking && it.isNotEmpty() },
    prefix = true,
)

internal const val ReplyMaxTokens = "max_tokens"
