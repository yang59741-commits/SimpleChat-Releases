package com.simplechat.app.ui.chat

import com.simplechat.app.media.VisionDescriptions
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Short-lived display data only. Never retain requests, signed tool blocks or attachment payloads. */
internal class SentContext(
    val replyId: String,
    val model: String,
    val summary: String?,
    val trimmed: Int,
    val messageCount: Int,
    val imageCount: Int,
    val descriptionCount: Int,
    val originalFileCount: Int,
    val messages: List<SentMessage>,
)

internal data class SentMessage(
    val user: Boolean,
    val excerpt: String,
    val images: List<String>,
    val originalFiles: List<String> = emptyList(),
)

private const val MaxMessages = 256
private const val ExcerptLength = 240

private fun String.excerpt(limit: Int): String {
    if (length <= limit) return this
    val end = if (this[limit - 1].isHighSurrogate()) limit - 1 else limit
    return take(end) + "…"
}

/** Both providers merge adjacent users and may drop empty blocks. Read the final request for order
 * and content, using the matching suffix of the prepared history only for local attachment labels. */
internal fun sentContext(
    replyId: String,
    model: String,
    summary: String?,
    prepared: List<UiMessage>,
    dropped: Int,
    messages: List<Pair<String, JsonElement>>,
    turnContext: TurnContext? = null,
    reminder: String? = null,
): SentContext {
    val imageNames = ArrayDeque<String>()
    // 同类按附件顺序匹配。跳过某种媒体时，其他类型仍能对应正确的本地文件名。
    val audioNames = ArrayDeque<String>()
    val videoNames = ArrayDeque<String>()
    val pdfNames = ArrayDeque<String>()
    var descriptions = 0
    for (index in dropped until prepared.size) {
        prepared[index].attachments.forEach { attachment ->
            if (attachment.isImage && attachment.data.isNotBlank()) imageNames.addLast(attachment.name.excerpt(90))
            if (attachment.isOriginal && attachment.data.isNotBlank()) {
                val name = attachment.name.takeUnless {
                    it.startsWith("data:", ignoreCase = true) || "://" in it || it == attachment.data
                }?.excerpt(90).orEmpty()
                when {
                    attachment.mime.startsWith("audio/") -> audioNames.addLast(name)
                    attachment.mime.startsWith("video/") -> videoNames.addLast(name)
                    attachment.mime == "application/pdf" -> pdfNames.addLast(name)
                }
            }
            if (VisionDescriptions.isDescription(attachment)) descriptions++
        }
    }
    val note = turnContext?.note
    val recent = ArrayDeque<SentMessage>()
    var count = 0
    var images = 0
    var originalFiles = 0
    for ((role, content) in messages) {
        if (role != "user" && role != "assistant") continue
        val text = StringBuilder()
        val names = mutableListOf<String>()
        val files = mutableListOf<String>()
        fun addText(raw: String) {
            if (text.length > ExcerptLength || raw == reminder) return
            val visible = if (role == "user" && note != null) raw.removeSuffix(note) else raw
            if (visible.isBlank()) return
            if (text.isNotEmpty()) text.append('\n')
            text.append(visible, 0, minOf(visible.length, ExcerptLength + 1 - text.length))
        }
        when (content) {
            is JsonPrimitive -> addText(content.content)
            is JsonArray -> for (block in content) {
                val obj = block as? JsonObject ?: continue
                when ((obj["type"] as? JsonPrimitive)?.content) {
                    "text" -> (obj["text"] as? JsonPrimitive)?.content?.let(::addText)
                    "image_url", "image" -> names.add(imageNames.removeFirstOrNull().orEmpty())
                    "input_audio" -> files.add(audioNames.removeFirstOrNull().orEmpty())
                    "video_url" -> files.add(videoNames.removeFirstOrNull().orEmpty())
                    "file", "document" -> files.add(pdfNames.removeFirstOrNull().orEmpty())
                }
            }
            else -> Unit
        }
        if (text.isBlank() && names.isEmpty() && files.isEmpty()) continue
        images += names.size
        originalFiles += files.size
        count++
        if (recent.size == MaxMessages) recent.removeFirst()
        recent.addLast(SentMessage(role == "user", text.toString().trim().excerpt(ExcerptLength), names, files))
    }
    return SentContext(
        replyId, model, summary?.takeIf { it.isNotBlank() }?.excerpt(4096),
        dropped, count, images, descriptions, originalFiles, recent.toList(),
    )
}
