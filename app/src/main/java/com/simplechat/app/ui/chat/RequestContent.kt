package com.simplechat.app.ui.chat

import com.simplechat.app.data.Attachment
import com.simplechat.app.data.TokenCalibration
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.net.ImageInput
import com.simplechat.app.net.MessageContent
import com.simplechat.app.net.OutMessageDto
import com.simplechat.app.net.TokenizerFamily
import com.simplechat.app.net.anthropic.AnthropicRequest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal data class TurnContext(val userMessageId: String, val text: String) {
    val note: String get() = "【本轮应用背景】\n" + text
}

internal fun JsonElement.withTurnContext(message: UiMessage, context: TurnContext?): JsonElement {
    if (context == null || message.role != MessageRole.USER ||
        message.id != context.userMessageId || context.text.isBlank()
    ) return this

    val note = context.note
    return if (this is JsonArray) {
        JsonArray(this + buildJsonObject {
            put("type", "text")
            put("text", note)
        })
    } else {
        JsonPrimitive(jsonPrimitive.content + "\n\n" + note)
    }
}

/**
 * 组装一条 **user** 消息的 `content`。
 *
 * 三种形态，按"能简单就简单"排：
 *
 * | 附件 | content |
 * |---|---|
 * | 无 | 纯字符串 |
 * | 只有文本文件 | 纯字符串（附件内容按定界块拼进去） |
 * | 有图片或 PDF 原件 | content block 数组 |
 *
 * ### 为什么图片必须走数组
 *
 * 官方 Vision 指南明确：图片只能出现在 **user** 消息里，且必须写成
 * `{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,..."}}`。
 * 放进 system / assistant 会直接 400。
 *
 * 上游已区分当轮需要读取的原图与历史识图文字，两种协议共用这一步选择。
 *
 * 抽成纯函数是为了能单测：这里错一处，表现是"模型对图片视而不见"
 * 或者"请求直接 400"，从界面上完全看不出是哪一环。
 */
fun userContent(text: String, attachments: List<Attachment>): JsonElement {
    if (attachments.isEmpty()) return MessageContent.text(text)

    val textFiles = attachments.filter { it.kind == Attachment.Kind.TEXT }
    // 只发有内容的图片：落盘附件的 data 要靠 `prepareRequestAttachments` 读回，
    // 万一漏了那一步，空 base64 发上去只会 400（见 AnthropicRequestBuilder 的同一条注释）
    val media = attachments.filter { it.isOriginal || (it.isImage && it.data.isNotBlank()) }

    val body = buildString {
        append(text)
        textFiles.forEach { file ->
            if (isNotEmpty()) appendLine()
            appendLine()
            append(file.toPromptBlock())
        }
    }.trim()

    if (media.isEmpty()) return MessageContent.text(body)
    if (media.none(Attachment::isOriginal)) {
        return MessageContent.withImages(body, media.map { ImageInput(it.toDataUrl(), detail = ImageDetail) })
    }
    return buildJsonArray {
        if (body.isNotBlank()) add(buildJsonObject { put("type", "text"); put("text", body) })
        for (attachment in media) {
            add(if (attachment.isImage) MessageContent.imagePart(ImageInput(attachment.toDataUrl(), ImageDetail))
                else attachment.openAiFilePart())
        }
    }
}

/**
 * 图片精度。
 *
 * 官方给了四档，这里固定用 `high`（保留原图，服务端再统一缩到约 1300×1300 等效）。
 *
 * 不用 `low` 的原因很实际：`low` 会把图**缩到 512×512**，
 * 而本项目最常见的图片用法就是"截图里有一段文字，帮我看看" ——
 * 512×512 下小字直接糊成一团。
 * 代价可控：每张图上限 1024 token，且只有带图的会话才会付这个成本。
 */
const val ImageDetail = "high"

/**
 * 附件折算的 token 估算，喂给上下文占用圆环。
 *
 * - 文本附件：按正文一样的规则估
 * - 图片：按官方给的**上限 1024/张** 记。实际通常低于这个数，
 *   但占用圆环宁可高估 —— 它要提示的是"快满了"，低估会让人措手不及。
 */
fun attachmentTokenEstimate(
    attachments: List<Attachment>,
    family: com.simplechat.app.net.TokenizerFamily = com.simplechat.app.net.TokenizerFamily.DEEPSEEK,
): Int {
    if (attachments.isEmpty()) return 0
    return attachments.sumOf { attachment ->
        when (attachment.kind) {
            Attachment.Kind.IMAGE -> ImageTokenUpperBound
            Attachment.Kind.TEXT -> TokenEstimate.of(attachment.data, family)
            Attachment.Kind.ORIGINAL -> 0 // 原件由服务端解析，Base64 字符数并非模型使用量。
        }
    }
}

/** 官方 Vision 指南给出的单图 token 上限。 */
const val ImageTokenUpperBound = com.simplechat.app.chat.ImageTokenUpperBound

/** Count the message blocks that the provider will receive, with image cost independent of Base64 size. */
private fun JsonElement.inputTokens(family: TokenizerFamily): Int = when (this) {
    is JsonPrimitive -> TokenEstimate.of(contentOrNull.orEmpty(), family)
    is JsonArray -> sumOf { it.inputTokens(family) }
    is JsonObject -> when ((this["type"] as? JsonPrimitive)?.contentOrNull) {
        "image", "image_url" -> ImageTokenUpperBound
        "file", "document" -> 0
        "text" -> this["text"]?.inputTokens(family) ?: 0
        "thinking" -> this["thinking"]?.inputTokens(family) ?: 0
        "web_fetch_tool_result" -> (this["content"]?.inputTokens(family) ?: 0) + TokenEstimate.MESSAGE_FRAMING_TOKENS
        "server_tool_use" -> TokenEstimate.of(
            listOfNotNull(
                (this["name"] as? JsonPrimitive)?.contentOrNull,
                this["input"]?.toString(),
            ).joinToString(" "),
            family,
        )
        else -> {
            val cleaned = if ("signature" in this) JsonObject(this - "signature") else this
            TokenEstimate.of(cleaned.toString(), family)
        }
    }
}

internal fun List<OutMessageDto>.estimatedInputTokens(family: TokenizerFamily): Int = sumOf { message ->
    TokenEstimate.MESSAGE_FRAMING_TOKENS + message.content.inputTokens(family) +
        TokenEstimate.of(message.reasoningContent.orEmpty(), family)
}

internal fun AnthropicRequest.estimatedInputTokens(family: TokenizerFamily): Int =
    TokenEstimate.of(system, family) + messages.sumOf { message ->
        TokenEstimate.MESSAGE_FRAMING_TOKENS + message.content.inputTokens(family)
    }

/**
 * 检查请求历史中是否包含带加密签名的 `web_fetch_tool_result` 块。
 *
 * 这类块的真实网页正文由服务端解密回注，本地看不到原文，因此该轮 `prompt_tokens`
 * 与本地估算存在不可观测差值，不应作为 `TokenCalibration` 校准样本。
 */
internal fun AnthropicRequest.hasOpaqueSignedFetch(): Boolean = messages.any { message ->
    val blocks = message.content as? JsonArray ?: return@any false
    blocks.any { element ->
        val obj = element as? JsonObject ?: return@any false
        (obj["type"] as? JsonPrimitive)?.contentOrNull == "web_fetch_tool_result" &&
            !(obj["signature"] as? JsonPrimitive)?.contentOrNull.isNullOrBlank()
    }
}

internal data class SizedChatRequest<T>(val request: T, val rawTokens: Int, val droppedMessages: Int)

/** Trim at real user turns, keeping each generated image with its original assistant message. */
internal fun <T> fitPreparedHistory(
    history: List<UiMessage>,
    inputCeiling: Int,
    calibration: Float?,
    build: (List<UiMessage>) -> T,
    estimate: (T) -> Int,
): SizedChatRequest<T> {
    fun from(start: Int): SizedChatRequest<T> {
        val request = build(generatedImageContext(history.subList(start, history.size)))
        return SizedChatRequest(request, estimate(request), start)
    }
    fun fits(request: SizedChatRequest<T>) = TokenCalibration.apply(request.rawTokens, calibration) <= inputCeiling

    val full = from(0)
    if (fits(full)) return full
    val starts = history.indices.filter { it > 0 && history[it].role == MessageRole.USER }
    var low = 0
    var high = starts.lastIndex
    var smallest = full
    var best: SizedChatRequest<T>? = null
    while (low <= high) {
        val mid = low + (high - low) / 2
        val candidate = from(starts[mid])
        if (fits(candidate)) {
            best = candidate
            high = mid - 1
        } else {
            smallest = candidate
            low = mid + 1
        }
    }
    return best ?: smallest
}
