package com.simplechat.app.ui.chat

import com.simplechat.app.net.MessageContent
import com.simplechat.app.net.OutMessageDto
import com.simplechat.app.net.ReplyBlock

private fun isReceiptOnlyCarrier(block: ReplyBlock): Boolean =
    block is ReplyBlock.Text &&
        block.text.isBlank() &&
        block.citations.isEmpty() &&
        (block.localReferences.isNotEmpty() || block.memoryMutations.isNotEmpty())

/** Only the final interrupted or truncated assistant can be resumed in place. */
internal fun canContinueReply(
    message: UiMessage,
    isLastOnPath: Boolean,
    openAiPrefix: Boolean = false,
): Boolean {
    if (!isLastOnPath || message.role != MessageRole.ASSISTANT) return false
    if (openAiPrefix && message.content.isBlank()) return false
    if (!openAiPrefix) {
        val hasContinuableBlock = message.timeline
            .asSequence()
            .filterNot(::isReceiptOnlyCarrier)
            .any { block ->
                when (block) {
                    is ReplyBlock.Text -> block.text.isNotBlank()
                    is ReplyBlock.Thinking -> block.thinking.isNotBlank()
                    else -> true
                }
            }
        if (!hasContinuableBlock && message.content.isBlank()) return false
    }
    if (message.timeline.any { it is ReplyBlock.ToolUse || it is ReplyBlock.SearchResult || it is ReplyBlock.FetchResult } &&
        message.content.isBlank()) return false
    return when (message.status) {
        MessageStatus.STOPPED -> true
        MessageStatus.ERROR -> message.content.isNotBlank()
        MessageStatus.DONE -> message.stopReason == ReplyMaxTokens || message.stopReason == "length"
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
