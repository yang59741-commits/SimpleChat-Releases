package com.simplechat.app.ui.chat

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.OriginalFileImport
import com.simplechat.app.data.Res
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 老消息和草稿可能仍含音视频原件，只允许发送 PDF。 */
internal fun originalFileProblem(attachments: List<Attachment>, baseUrl: String): Int? {
    val originals = attachments.filter(Attachment::isOriginal)
    if (originals.isEmpty()) return null
    if (originals.sumOf { it.sizeBytes.toLong() } > OriginalFileImport.MAX_BYTES) return R.string.chat_original_too_large
    val policy = OriginalFilePolicy(baseUrl)
    return originals.firstNotNullOfOrNull { policy.mimeProblem(it.mime) }
}

/** 选完文件后固定本批的主机。发送时按实际使用的通道重新检查。 */
internal class OriginalFilePolicy(baseUrl: String) {
    private val host = baseUrl.trim().toHttpUrlOrNull()?.host

    fun mimeProblem(mime: String): Int? = when {
        mime != "application/pdf" -> R.string.chat_original_unsupported
        host == "api.deepseek.com" -> R.string.chat_original_deepseek_pdf
        else -> null
    }
}

/** 仅处理本轮主动提交的原件。追问和续写不重复加载之前的二进制资料。 */
internal suspend fun UiMessage.prepareOriginalFiles(
    currentUserId: String?,
    read: suspend (List<Attachment>) -> List<Attachment>,
    historyNote: (String) -> String = { Res.get(R.string.chat_original_history, it) },
): UiMessage {
    val originals = attachments.filter(Attachment::isOriginal)
    if (originals.isEmpty()) return this
    if (id != currentUserId || role != MessageRole.USER) {
        val note = historyNote(originals.joinToString { it.name })
        return copy(
            content = if (content.isBlank()) note else "$content\n$note",
            attachments = attachments.filterNot(Attachment::isOriginal),
        )
    }
    if (originals.any { it.mime != "application/pdf" }) throw AppTextException(R.string.chat_original_unsupported)
    val loaded = read(originals)
    if (loaded.size != originals.size || loaded.any { it.data.isBlank() || it.isStored }) {
        throw AppTextException(R.string.chat_original_unreadable)
    }
    val iterator = loaded.iterator()
    return copy(attachments = attachments.map { if (it.isOriginal) iterator.next() else it })
}

internal fun Attachment.openAiFilePart(): JsonObject = buildJsonObject {
    require(isOriginal && data.isNotBlank() && mime == "application/pdf")
    put("type", "file")
    putJsonObject("file") {
        put("filename", name)
        put("file_data", "data:application/pdf;base64,$data")
    }
}
