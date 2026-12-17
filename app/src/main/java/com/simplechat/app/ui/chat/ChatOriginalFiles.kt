package com.simplechat.app.ui.chat

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.OriginalFileImport
import com.simplechat.app.data.Res
import com.simplechat.app.net.ApiStyle
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 网关的模型名称和能力由服务方决定。只在已知不支持的协议或端点上提前提示。 */
internal fun originalFileProblem(attachments: List<Attachment>, style: ApiStyle, baseUrl: String): Int? {
    val originals = attachments.filter(Attachment::isOriginal)
    if (originals.isEmpty()) return null
    if (originals.sumOf { it.sizeBytes.toLong() } > OriginalFileImport.MAX_BYTES) return R.string.chat_original_too_large
    val policy = OriginalFilePolicy(style, baseUrl)
    return originals.firstNotNullOfOrNull { policy.mimeProblem(it.mime) }
}

/** 选完文件后固定本批的协议与主机。发送时按实际使用的通道重新检查。 */
internal class OriginalFilePolicy(private val style: ApiStyle, baseUrl: String) {
    private val host = baseUrl.trim().toHttpUrlOrNull()?.host

    fun mimeProblem(mime: String): Int? = when {
        !OriginalFileImport.supportedMime(mime) -> R.string.chat_original_unsupported
        host == "api.deepseek.com" && mime == "application/pdf" -> R.string.chat_original_deepseek_pdf
        host == "api.deepseek.com" -> R.string.chat_original_endpoint_unsupported
        style == ApiStyle.ANTHROPIC && mime != "application/pdf" -> R.string.chat_original_pdf_only
        style == ApiStyle.OPENAI && host == "api.openai.com" && mime.startsWith("video/") ->
            R.string.chat_original_video_gateway
        style == ApiStyle.OPENAI && host == "api.openai.com" && mime.startsWith("audio/") &&
            mime != "audio/wav" && mime != "audio/mpeg" -> R.string.chat_original_audio_format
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
    val loaded = read(originals)
    if (loaded.size != originals.size || loaded.any { it.data.isBlank() || it.isStored }) {
        throw AppTextException(R.string.chat_original_unreadable)
    }
    val iterator = loaded.iterator()
    return copy(attachments = attachments.map { if (it.isOriginal) iterator.next() else it })
}

internal fun Attachment.openAiFilePart(): JsonObject = buildJsonObject {
    require(isOriginal && data.isNotBlank() && OriginalFileImport.supportedMime(mime))
    when {
        mime == "application/pdf" -> {
            put("type", "file")
            putJsonObject("file") {
                put("filename", name)
                put("file_data", "data:application/pdf;base64,$data")
            }
        }
        mime.startsWith("audio/") -> {
            put("type", "input_audio")
            putJsonObject("input_audio") {
                put("format", when (mime) {
                    "audio/mpeg" -> "mp3"
                    "audio/mp4" -> "m4a"
                    else -> mime.substringAfter('/')
                })
                put("data", data)
            }
        }
        else -> {
            val videoMime = if (mime == "video/quicktime") "video/mov" else mime
            put("type", "video_url")
            putJsonObject("video_url") { put("url", "data:$videoMime;base64,$data") }
        }
    }
}
