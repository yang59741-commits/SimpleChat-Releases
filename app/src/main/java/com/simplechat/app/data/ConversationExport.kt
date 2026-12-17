package com.simplechat.app.data

import com.simplechat.app.R
import com.simplechat.app.ui.chat.MessageRole
import com.simplechat.app.ui.chat.UiMessage
import com.simplechat.app.ui.chat.withoutAssistantCitations
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun Attachment.exportLabel(): String =
    if (isImage) Res.get(R.string.export_image_attachment, name, width, height)
    else Res.get(R.string.export_attachment, name)

internal fun formatConversationMarkdown(title: String, model: String, path: List<UiMessage>): String {
    val exportedAt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        .format(Date(System.currentTimeMillis()))

    return buildString {
        appendLine("# $title")
        appendLine()
        // 头部两行的文案随界面语言（`export_meta` / `export_scope_note`）
        appendLine(
            "> ${model.ifBlank { Res.get(R.string.export_unknown_model) }} · " +
                Res.get(R.string.export_meta, path.size, exportedAt),
        )
        appendLine("> ${Res.get(R.string.export_scope_note)}")
        path.forEach { message ->
            appendLine()
            appendLine("---")
            appendLine()
            appendLine("**${Res.get(if (message.role == MessageRole.USER) R.string.export_role_me else R.string.export_role_ai)}**")
            appendLine()
            val body = message.withoutAssistantCitations().trim()
            if (body.isNotBlank()) {
                appendLine(body)
            }
            // 只有文本附件展开正文。图片和直传原件的字节只写入可恢复的备份。
            message.attachments.forEach { attachment ->
                appendLine()
                if (attachment.isBinary) {
                    appendLine("> ${attachment.exportLabel()}")
                } else {
                    appendLine("**${attachment.exportLabel()}**")
                    appendLine()
                    appendLine("```")
                    appendLine(attachment.data.trimEnd())
                    appendLine("```")
                }
            }
        }
        appendLine()
        appendLine("---")
    }
}

internal fun formatConversationText(title: String, path: List<UiMessage>): String {
    return buildString {
        appendLine(title)
        for (message in path) {
            appendLine()
            appendLine(Res.get(if (message.role == MessageRole.USER) R.string.export_role_me else R.string.export_role_ai))
            val body = message.withoutAssistantCitations()
            if (body.isNotBlank()) appendLine(body)
            for (attachment in message.attachments) {
                appendLine(attachment.exportLabel())
                if (!attachment.isBinary) appendLine(attachment.data)
            }
        }
    }
}
