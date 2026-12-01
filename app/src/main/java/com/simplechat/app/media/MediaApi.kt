package com.simplechat.app.media

import androidx.annotation.StringRes
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.ApiImage
import com.simplechat.app.data.AppText
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.AppTextIOException
import com.simplechat.app.data.import.imageSizeOf
import com.simplechat.app.ui.chat.stripSpeechParentheses
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

internal class SynthesizedSpeech(val audio: ByteArray, val config: MediaConfig)

class MediaApi internal constructor(clientBuilder: OkHttpClient.Builder) {
    constructor() : this(OkHttpClient.Builder())

    // Redirects must not forward provider credentials to another endpoint.
    private val client = clientBuilder
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(30, TimeUnit.SECONDS).readTimeout(180, TimeUnit.SECONDS)
        .callTimeout(240, TimeUnit.SECONDS).build()

    suspend fun generateImage(config: MediaConfig, prompt: String, reference: Attachment? = null): Attachment =
        generateImage(config, prompt, listOfNotNull(reference))

    /**
     * 多参考图版本：Seedream 的 `image` 字段接受数组，按顺序就是提示词里的「图1 / 图2」。
     * 每日奖励图用它同时传角色图和画风图，并指定竖屏尺寸、可关水印（见 [ImageOptions]）。
     */
    suspend fun generateImage(
        config: MediaConfig,
        prompt: String,
        references: List<Attachment>,
        options: ImageOptions = ImageOptions(),
    ): Attachment {
        mediaRequire(prompt.isNotBlank(), R.string.media_err_prompt_empty)
        val root = requestJson(authRequest(endpoint(config.imageBaseUrl, "images/generations"), config.imageApiKey,
            imageBody(config, prompt, references, options)), "image")
        val item = (root["data"] as? JsonArray)?.firstOrNull() as? JsonObject ?: mediaError(R.string.media_err_no_image)
        val encoded = (item["b64_json"] as? JsonPrimitive)?.contentOrNull
        val bytes = if (!encoded.isNullOrBlank()) decodeAudioOrImage(encoded, MAX_IMAGE) else {
            val url = (item["url"] as? JsonPrimitive)?.contentOrNull ?: mediaError(R.string.media_err_no_image)
            exchange(Request.Builder().url(secureUrl(url, allowQuery = true)).get().build(), MAX_IMAGE, "image")
        }
        mediaRequire(bytes.isNotEmpty(), R.string.media_err_empty_image)
        val format = ApiImage.detect(bytes)
        mediaRequire(
            format in setOf(ApiImage.Format.JPEG, ApiImage.Format.PNG, ApiImage.Format.WEBP, ApiImage.Format.GIF),
            R.string.media_err_image_format,
        )
        val mime = ApiImage.mediaTypeOf(bytes, null)
        val size = imageSizeOf(bytes)
        return Attachment(Attachment.Kind.IMAGE, "generated.${mime.substringAfter('/')}", mime,
            Base64.getEncoder().encodeToString(bytes), width = size?.first ?: 0, height = size?.second ?: 0)
    }

    suspend fun recognize(config: MediaConfig, wav: ByteArray): String {
        mediaRequire(wav.isNotEmpty() && wav.size <= MAX_AUDIO, R.string.media_err_audio_size)
        val compatible = config.asrModel.startsWith("qwen3-asr", ignoreCase = true)
        val url = if (compatible) endpoint(config.asrBaseUrl, "chat/completions") else nativeAsrUrl(config.asrBaseUrl)
        val builder = authRequest(url, config.asrApiKey, asrBody(config, wav))
        val request = if (compatible) builder else builder.newBuilder().header("X-DashScope-SSE", "disable").build()
        return parseText(requestJson(request, "asr"))
    }

    suspend fun describeImage(config: MediaConfig, prompt: String, image: Attachment): String {
        val body = buildJsonObject {
            put("model", config.visionModel)
            put("stream", false)
            put("messages", buildJsonArray { add(buildJsonObject {
                put("role", "user")
                put("content", buildJsonArray {
                    add(buildJsonObject { put("type", "text"); put("text", prompt) })
                    add(buildJsonObject { put("type", "image_url"); putJsonObject("image_url") { put("url", imageDataUri(image)) } })
                })
            }) })
        }
        return parseText(requestJson(authRequest(endpoint(config.visionBaseUrl, "chat/completions"), config.visionApiKey, body), "vision"))
    }

    suspend fun synthesize(config: MediaConfig, text: String): ByteArray {
        val spoken = if (config.ttsFilterStageDirections) stripSpeechParentheses(text) else text
        return synthesizeForPlayback(config, spoken).audio
    }

    /** [text] is a prepared segment, shared by the playback cache and both request attempts. */
    internal suspend fun synthesizeForPlayback(
        config: MediaConfig,
        text: String,
        request: suspend (MediaConfig, String) -> ByteArray = ::synthesizeRequest,
    ): SynthesizedSpeech {
        return try {
            SynthesizedSpeech(request(config, text), config)
        } catch (error: AppTextException) {
            val rejectable = error.text == AppText.of(R.string.media_err_http, 400) ||
                error.text == AppText.of(R.string.media_err_tts_failed)
            if (config.effectiveTtsTone?.contextText == null || !rejectable) throw error

            // Some cloned voices reject tone instructions even on the expressive model.
            val fallback = config.copy(ttsToneMode = SpeechToneMode.OFF)
            SynthesizedSpeech(request(fallback, text), fallback)
        }
    }

    private suspend fun synthesizeRequest(config: MediaConfig, text: String): ByteArray {
        mediaRequire(text.isNotBlank(), R.string.tts_empty)
        mediaRequire(config.speechApiKey.isNotBlank() && config.speakerId.isNotBlank(), R.string.tts_cloud_need_config)
        validateKey(config.speechApiKey)
        val request = Request.Builder().url("https://openspeech.bytedance.com/api/v3/tts/unidirectional")
            .header("X-Api-Key", config.speechApiKey)
            .header("X-Api-Resource-Id", "seed-icl-2.0")
            .header("X-Api-Request-Id", UUID.randomUUID().toString())
            .header("X-Control-Require-Usage-Tokens-Return", "*")
            .post(ttsBody(config, text).toString().toRequestBody(JSON_TYPE)).build()
        return parseSpeech(String(exchange(request, MAX_RESPONSE, "tts"), Charsets.UTF_8))
    }

    private suspend fun requestJson(request: Request, service: String): JsonObject {
        val bytes = exchange(request, MAX_RESPONSE, service)
        return try { Json.parseToJsonElement(String(bytes, Charsets.UTF_8)).jsonObject }
        catch (_: Exception) { mediaError(R.string.media_err_bad_json) }
    }

    private suspend fun exchange(request: Request, limit: Int, service: String): ByteArray = suspendCancellableCoroutine { continuation ->
        val call = com.simplechat.app.net.NetworkRouting.client(client, service).newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWith(Result.failure(AppTextIOException(AppText.of(R.string.media_err_network))))
            }
            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        val body = it.body ?: mediaError(R.string.media_err_empty_response)
                        mediaRequire(body.contentLength() <= limit, R.string.media_err_response_size)
                        body.byteStream().use { stream ->
                            val output = ByteArrayOutputStream()
                            val buffer = ByteArray(8192)
                            while (true) {
                                val count = stream.read(buffer)
                                if (count < 0) break
                                mediaRequire(output.size() + count <= limit, R.string.media_err_response_size)
                                output.write(buffer, 0, count)
                            }
                            val bytes = output.toByteArray()
                            if (!it.isSuccessful) {
                                throw AppTextException(httpErrorMessage(it.code, String(bytes, Charsets.UTF_8)))
                            }
                            bytes
                        }
                    }
                }.recoverCatching { failure ->
                    if (failure is IOException) mediaError(R.string.media_err_read_failed)
                    throw failure
                }
                if (continuation.isActive) continuation.resumeWith(result)
            }
        })
    }

    companion object {
        internal const val MAX_AUDIO = 20 * 1024 * 1024
        internal const val MAX_IMAGE = 20 * 1024 * 1024
        private const val MAX_RESPONSE = 32 * 1024 * 1024
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

        /** 只带状态码，不带服务端原文 —— 原文里可能回显密钥。 */
        internal fun httpErrorMessage(status: Int, payload: String): AppText {
            val modelNotOpen = runCatching {
                val root = Json.parseToJsonElement(payload) as? JsonObject
                ((root?.get("error") as? JsonObject)?.get("code") as? JsonPrimitive)?.contentOrNull == "ModelNotOpen"
            }.getOrDefault(false)
            return if (modelNotOpen) AppText.of(R.string.media_err_model_not_open)
            else AppText.of(R.string.media_err_http, status)
        }

        internal fun secureUrl(value: String, allowQuery: Boolean = false): String {
            val url = value.trim().toHttpUrlOrNull()
            if (url == null || !(url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.fragment == null && (allowQuery || url.query == null))) {
                mediaError(R.string.media_err_https)
            }
            return url.toString()
        }

        internal fun endpoint(base: String, path: String): String = secureUrl(base).trimEnd('/') + "/" + path

        internal fun nativeAsrUrl(base: String): String {
            val url = secureUrl(base).trimEnd('/')
            return url.substringBefore("/compatible-mode") + "/api/v1/services/aigc/multimodal-generation/generation"
        }

        private fun authRequest(url: String, key: String, body: JsonObject): Request {
            mediaRequire(key.isNotBlank(), R.string.media_err_key_missing)
            validateKey(key)
            return Request.Builder().url(url).header("Authorization", "Bearer $key")
                .post(body.toString().toRequestBody(JSON_TYPE)).build()
        }

        private fun validateKey(key: String) {
            mediaRequire(key.all { it.code in 32..126 }, R.string.media_err_key_format)
        }

        private fun imageDataUri(image: Attachment): String {
            mediaRequire(image.isImage && !image.isStored && image.data.isNotBlank(), R.string.media_err_image_unloaded)
            decodeAudioOrImage(image.data, MAX_IMAGE)
            return image.toDataUrl()
        }

        internal fun imageBody(config: MediaConfig, prompt: String, reference: Attachment?): JsonObject =
            imageBody(config, prompt, listOfNotNull(reference), ImageOptions())

        /** 一张参考图发字符串（与旧请求逐字节一致），多张发数组。 */
        internal fun imageBody(
            config: MediaConfig,
            prompt: String,
            references: List<Attachment>,
            options: ImageOptions,
        ): JsonObject = buildJsonObject {
            mediaRequire(references.size <= MAX_REFERENCES, R.string.media_err_too_many_references)
            put("model", config.imageModel); put("prompt", prompt); put("size", options.size)
            put("response_format", "url"); put("output_format", "png"); put("watermark", options.watermark)
            when (references.size) {
                0 -> Unit
                1 -> put("image", imageDataUri(references.single()))
                else -> put("image", buildJsonArray { references.forEach { add(imageDataUri(it)) } })
            }
        }

        /** Seedream 多图输入的上限。 */
        internal const val MAX_REFERENCES = 10

        internal fun asrBody(config: MediaConfig, wav: ByteArray): JsonObject = buildJsonObject {
            put("model", config.asrModel)
            val messages = buildJsonArray { add(buildJsonObject {
                put("role", "user")
                put("content", buildJsonArray { add(buildJsonObject {
                    put("type", "input_audio")
                    putJsonObject("input_audio") { put("data", "data:audio/wav;base64," + Base64.getEncoder().encodeToString(wav)) }
                }) })
            }) }
            if (config.asrModel.startsWith("qwen3-asr", ignoreCase = true)) {
                put("messages", messages); put("stream", false)
            } else {
                putJsonObject("input") { put("messages", messages) }
                putJsonObject("parameters") { put("format", "wav"); put("sample_rate", "16000") }
            }
        }

        private fun ttsAdditionsJson(config: MediaConfig): String? {
            val prompt = config.effectiveTtsTone?.contextText ?: return null
            return buildJsonObject {
                putJsonArray("context_texts") { add(JsonPrimitive(prompt)) }
            }.toString()
        }

        internal fun ttsBody(
            config: MediaConfig,
            text: String,
        ): JsonObject = buildJsonObject {
            putJsonObject("user") { put("uid", "simplechat") }
            putJsonObject("req_params") {
                put("text", text)
                put("speaker", config.speakerId)
                put("model", config.ttsModel)
                putJsonObject("audio_params") {
                    put("format", "mp3")
                    put("sample_rate", 24000)
                    put("speech_rate", config.speechRate)
                    val loudness = config.ttsLoudnessRate.coerceIn(-50, 100)
                    if (loudness != 0) put("loudness_rate", loudness)
                }
                ttsAdditionsJson(config)?.let { put("additions", it) }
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

        private fun decodeAudioOrImage(value: String, limit: Int): ByteArray {
            mediaRequire(value.length <= (limit.toLong() + 2) / 3 * 4, R.string.media_err_media_size)
            val bytes = try { Base64.getDecoder().decode(value) } catch (_: IllegalArgumentException) { mediaError(R.string.media_err_bad_media) }
            mediaRequire(bytes.size <= limit, R.string.media_err_media_size)
            return bytes
        }

        internal fun parseSpeech(raw: String): ByteArray {
            mediaRequire(raw.length <= MAX_RESPONSE, R.string.media_err_speech_size)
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
                                val chunk = decodeAudioOrImage(it, MAX_AUDIO - audio.size())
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
}

/**
 * 生图请求的可选项。默认值就是独立生图面板一直用的：2K 方图、带 AI 水印。
 *
 * @property size `2K` 这类档位，或 `宽x高` 的像素值（如竖屏壁纸 `1440x2560`）。
 */
data class ImageOptions(val size: String = "2K", val watermark: Boolean = true)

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
