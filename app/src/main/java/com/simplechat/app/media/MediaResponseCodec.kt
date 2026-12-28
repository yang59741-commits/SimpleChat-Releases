package com.simplechat.app.media

import androidx.annotation.StringRes
import com.simplechat.app.R
import com.simplechat.app.data.AppText
import com.simplechat.app.data.AppTextException
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlinx.serialization.json.*

internal object MediaResponseCodec {
    private val DATA_URI_BASE64_PREFIX =
        Regex("""^data:[A-Za-z0-9.+/-]+(?:;[A-Za-z0-9.=+-]+)*;base64,""", RegexOption.IGNORE_CASE)

    /** 只带白名单错误类型或状态码，不带服务端原文 —— 原文里可能回显密钥。 */
    internal fun httpErrorMessage(status: Int, payload: String): AppText {
        val code = runCatching {
            val root = Json.parseToJsonElement(payload) as? JsonObject
            val errorObj = root?.get("error") as? JsonObject
            (errorObj?.get("code") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: (errorObj?.get("type") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: (root?.get("code") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        }.getOrNull().orEmpty()
        val lower = code.lowercase()
        return when {
            "modelnotopen" in lower || "model_not_open" in lower || "invalidendpointormodel" in lower ->
                AppText.of(R.string.media_err_model_not_open)
            "sensitive" in lower || "safety" in lower || "content_policy" in lower || "moderation" in lower ->
                AppText.of(R.string.media_err_safety)
            "overdue" in lower || "insufficient" in lower || "quota" in lower || "balance" in lower ||
                "setlimitexceeded" in lower || "set_limit_exceeded" in lower || "exhausted" in lower ->
                AppText.of(R.string.media_err_quota)
            status == 413 -> AppText.of(R.string.media_err_payload_too_big)
            status == 429 || "ratelimit" in lower || "rate_limit" in lower || "toomanyrequests" in lower ->
                AppText.of(R.string.media_err_rate_limit)
            "invalidparameter" in lower || "invalid_parameter" in lower ->
                AppText.of(R.string.media_err_bad_request)
            else -> AppText.of(R.string.media_err_http, status)
        }
    }

    internal fun parseText(root: JsonObject): String {
        try {
            fun JsonObject.textAt(vararg path: String): String? {
                var current: JsonElement = this
                path.forEach { key -> current = (current as? JsonObject)?.get(key) ?: return null }
                return (current as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            }
            root.textAt("sentence", "text")?.let { return it }
            root.textAt("output", "sentence", "text")?.let { return it }
            root.textAt("output", "text")?.let { return it }
            root.textAt("output", "output", "sentence", "text")?.let { return it }
            val choices = root["choices"] ?: root["output"]?.jsonObject?.get("choices")
            val content = choices?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject?.get("content")
            val text = when (content) {
                is JsonPrimitive -> content.contentOrNull.orEmpty()
                is JsonArray -> content.joinToString("") { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull.orEmpty() }
                else -> ""
            }
            require(text.isNotBlank())
            return text
        } catch (_: Exception) { mediaError(R.string.media_err_no_text) }
    }

    internal fun decodeAudioOrImage(value: String, limit: Int): ByteArray {
        val maxEncoded = (limit.toLong() + 2) / 3 * 4
        mediaRequire(value.length <= maxEncoded + maxEncoded / 32 + 256, R.string.media_err_media_size)
        val trimmed = value.trim()
        val stripped = DATA_URI_BASE64_PREFIX.find(trimmed)?.let { trimmed.substring(it.range.last + 1) } ?: trimmed
        val compact = if (stripped.any { it == '\n' || it == '\r' || it == ' ' || it == '\t' }) {
            buildString(stripped.length) {
                for (ch in stripped) {
                    if (ch != '\n' && ch != '\r' && ch != ' ' && ch != '\t') append(ch)
                }
            }
        } else {
            stripped
        }
        mediaRequire(compact.isNotEmpty(), R.string.media_err_bad_media)
        mediaRequire(compact.length <= maxEncoded, R.string.media_err_media_size)
        val bytes = try { Base64.getDecoder().decode(compact) } catch (_: IllegalArgumentException) { mediaError(R.string.media_err_bad_media) }
        mediaRequire(bytes.size <= limit, R.string.media_err_media_size)
        return bytes
    }

    internal fun parseSpeech(raw: String, maxResponse: Int): ByteArray {
        mediaRequire(raw.length <= maxResponse, R.string.media_err_speech_size)
        val audio = ByteArrayOutputStream()
        var depth = 0; var quoted = false; var escaped = false; var start = -1; var terminal = false
        raw.forEachIndexed { index, ch ->
            if (depth == 0) {
                if (ch.isWhitespace()) return@forEachIndexed
                mediaRequire(ch == '{' && !terminal, R.string.media_err_speech_stream)
                start = index
            }
            if (quoted) {
                if (escaped) escaped = false else if (ch == '\\') escaped = true else if (ch == '"') quoted = false
            } else when (ch) {
                '"' -> quoted = true
                '{' -> depth++
                '}' -> depth--
            }
            if (depth == 0) {
                val event = try { Json.parseToJsonElement(raw.substring(start, index + 1)).jsonObject }
                catch (_: Exception) { mediaError(R.string.media_err_speech_stream) }
                when ((event["code"] as? JsonPrimitive)?.intOrNull) {
                    0, 20000000 -> {
                        (event["data"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
                            val chunk = decodeAudioOrImage(it, MediaApi.MAX_AUDIO - audio.size())
                            audio.write(chunk)
                        }
                        if ((event["code"] as? JsonPrimitive)?.intOrNull == 20000000) terminal = true
                    }
                    else -> mediaError(R.string.media_err_tts_failed)
                }
            }
        }
        mediaRequire(depth == 0 && terminal && audio.size() > 0, R.string.media_err_speech_incomplete)
        return audio.toByteArray()
    }
}

/**
 * 多媒体的报错一律带**资源 ID** 抛出，由界面层按当前语言落成文字（`userMessage()` / `text.resolve()`）。
 *
 * 不在这里直接 `Res.get`：MediaApi 的解析函数有纯 JVM 单测，那里没有 Android 资源。
 * [AppTextException] 是 IllegalArgumentException，原先按「校验类错误」分支处理的调用方不用改判断。
 */
internal fun mediaError(@StringRes id: Int, vararg args: Any): Nothing = throw AppTextException(id, *args)

/** `require` 的带翻译版：条件不成立就抛 [mediaError]。 */
internal fun mediaRequire(condition: Boolean, @StringRes id: Int) {
    if (!condition) mediaError(id)
}
