package com.simplechat.app.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.ApiImage
import com.simplechat.app.data.AppText
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.AppTextIOException
import com.simplechat.app.data.import.imageSizeOf
import com.simplechat.app.net.oneShotPost
import com.simplechat.app.ui.chat.stripSpeechParentheses
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink

internal class SynthesizedSpeech(val audio: ByteArray, val config: MediaConfig)

class MediaApi internal constructor(clientBuilder: OkHttpClient.Builder) {
    constructor() : this(OkHttpClient.Builder())

    // Redirects must not forward provider credentials to another endpoint.
    private val client = clientBuilder
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(30, TimeUnit.SECONDS).readTimeout(180, TimeUnit.SECONDS)
        .callTimeout(240, TimeUnit.SECONDS).build()

    private val directoryClient = client.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    internal val imageRates = ImageDirectoryRates()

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
        oneShot: Boolean = false,
    ): Attachment = withContext(Dispatchers.Default) {
        mediaRequire(references.size <= MAX_REFERENCES, R.string.media_err_too_many_references)
        mediaRequire(prompt.isNotBlank(), R.string.media_err_prompt_empty)
        val needsAlphaInput = validateTransparentInput(config, options, references)
        val preparedRefs = references.map { compressReferenceForUpload(it, preserveAlpha = needsAlphaInput) }
        if (needsAlphaInput) {
            val raw = Base64.getDecoder().decode(preparedRefs.single().data)
            val probe = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = 128 })
            try {
                mediaRequire(ApiImage.detect(raw) == ApiImage.Format.PNG && probe?.hasAlpha() == true,
                    R.string.media_err_transparent_reference)
            } finally { probe?.recycle() }
        }
        val root = if (config.imageProtocol == ImageProtocol.OPENAI && preparedRefs.isNotEmpty()) {
            val body = compatibleImageEdit(config.imageModel, prompt, preparedRefs, options)
            val url = endpoint(serviceBase(config.imageBaseUrl, "image"), "images/edits")
            withImageKey(config) { key ->
                validateKey(key)
                val request = Request.Builder().url(url).header("Authorization", "Bearer $key").post(body).build()
                requestJson(request.oneShotPost(), "image")
            }
        } else {
            requestImageJson(config, imageBody(config, prompt, preparedRefs, options), oneShot)
        }
        generatedImage(root, service = "image")
    }

    internal suspend fun generateMonetwlDecoration(config: MonetwlCoverConfig, prompt: String): Attachment =
        withContext(Dispatchers.Default) {
            mediaRequire(config.isSupportedModel(), R.string.zine_cover_model_unsupported)
            mediaRequire(prompt.isNotBlank(), R.string.media_err_prompt_empty)
            val payload = buildJsonObject {
                put("model", config.model)
                put("prompt", prompt)
                put("n", 1)
                put("size", "1024x1536")
                put("quality", "high")
            }.toString().encodeToByteArray()
            // A gateway may already have billed a POST when the connection drops.
            val body = object : RequestBody() {
                override fun isOneShot() = true
                override fun contentType() = JSON_TYPE
                override fun contentLength() = payload.size.toLong()
                override fun writeTo(sink: BufferedSink) { sink.write(payload) }
            }
            val request = Request.Builder().url(endpoint(config.baseUrl, "images/generations"))
                .header("Authorization", "Bearer ${config.apiKey}").post(body).build()
            val service = "chat"
            val root = requestJson(request, service)
            generatedImage(root, service)
        }

    internal suspend fun generateMonetwlMagazineCover(
        config: MonetwlCoverConfig,
        prompt: String,
        sourceImage: ByteArray,
        sourceMimeType: String = "image/jpeg",
        layoutReference: ByteArray? = null,
        onUnavailable: (suspend () -> Attachment?)? = null,
    ): Attachment = withContext(Dispatchers.Default) {
        mediaRequire(config.isSupportedModel(), R.string.zine_cover_model_unsupported)
        mediaRequire(prompt.isNotBlank(), R.string.media_err_prompt_empty)
        mediaRequire(sourceImage.isNotEmpty() && sourceImage.size <= MAX_IMAGE, R.string.media_err_media_size)
        val cleanMime = sourceMimeType.trim().lowercase()
        val ext = when (cleanMime) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> mediaError(R.string.media_err_image_format)
        }
        val refBytes = layoutReference?.takeIf { it.isNotEmpty() }
        if (refBytes != null) {
            mediaRequire(refBytes.size <= MAX_IMAGE, R.string.media_err_media_size)
        }
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", config.model)
            .addFormDataPart("prompt", prompt)
            .addFormDataPart("n", "1")
            .addFormDataPart("size", "1024x1536")
            .addFormDataPart("quality", "high")
            .apply {
                // OpenAI / NewAPI /images/edits expects image[] when sending multiple images, image for single.
                val fieldName = if (refBytes != null) "image[]" else "image"
                addFormDataPart(fieldName, "cover.$ext", sourceImage.toRequestBody(cleanMime.toMediaType()))
                if (refBytes != null) {
                    val refMime = ApiImage.mediaTypeOf(refBytes, "image/jpeg")
                    val refExt = when (refMime) {
                        "image/png" -> "png"
                        "image/webp" -> "webp"
                        else -> "jpg"
                    }
                    addFormDataPart(fieldName, "layout_ref.$refExt", refBytes.toRequestBody(refMime.toMediaType()))
                }
            }
            .build()
        // A gateway may already have billed a POST when the connection drops.
        val body = object : RequestBody() {
            @Volatile var uploadStarted = false
            override fun isOneShot() = true
            override fun contentType() = multipart.contentType()
            override fun contentLength() = multipart.contentLength()
            override fun writeTo(sink: BufferedSink) {
                uploadStarted = true
                multipart.writeTo(sink)
            }
        }
        val request = Request.Builder()
            .url(endpoint(config.baseUrl, "images/edits"))
            .header("Authorization", "Bearer ${config.apiKey}")
            .post(body)
            .build()
        val service = "chat"
        // Only fall back before upload or on an explicit service failure. A lost response or a
        // failed download can still belong to an already billed cover.
        val root = try {
            requestJson(request, service)
        } catch (error: AppTextIOException) {
            if (body.uploadStarted) throw error
            return@withContext onUnavailable?.invoke() ?: throw error
        } catch (error: AppTextException) {
            val status = error.text.takeIf { it.resId == R.string.media_err_http }?.args?.firstOrNull() as? Int
            if (!shouldFallbackImageKey(error) && status !in listOf(402, 404, 405, 408, 410) &&
                (status == null || status !in 500..599)
            ) throw error
            return@withContext onUnavailable?.invoke() ?: throw error
        }
        generatedImage(root, service)
    }

    internal suspend fun fetchMonetwlModels(baseUrl: String, apiKey: String): Result<List<String>> =
        withContext(Dispatchers.Default) {
            try {
                mediaRequire(MonetwlCoverConfig.isValidKey(apiKey), R.string.media_err_key_format)
                Result.success(fetchDirectory(endpoint(baseUrl, "models"), apiKey, "chat").map { it.id })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            }
        }

    private suspend fun generatedImage(root: JsonObject, service: String): Attachment {
        val items = root["data"] as? JsonArray ?: root["images"] as? JsonArray
        val item = items?.firstOrNull() as? JsonObject ?: mediaError(R.string.media_err_no_image)
        val encoded = (item["b64_json"] as? JsonPrimitive)?.contentOrNull
        val bytes = if (!encoded.isNullOrBlank()) decodeAudioOrImage(encoded, MAX_IMAGE) else {
            val url = (item["url"] as? JsonPrimitive)?.contentOrNull ?: mediaError(R.string.media_err_no_image)
            downloadImageUrl(url, service)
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

    // Generated image URLs are unauthenticated and may redirect to a CDN/object store.
    private suspend fun downloadImageUrl(initialUrl: String, service: String): ByteArray {
        var currentUrl = secureUrl(initialUrl, allowQuery = true)
        repeat(MAX_IMAGE_REDIRECTS + 1) { hop ->
            val request = Request.Builder().url(currentUrl).get().build()
            when (val outcome = executeExchange(request, MAX_IMAGE, service, client, captureRedirect = true)) {
                is ExchangeOutcome.Bytes -> return outcome.data
                is ExchangeOutcome.Redirect -> {
                    if (hop >= MAX_IMAGE_REDIRECTS) mediaError(R.string.media_err_http, outcome.code)
                    val resolved = request.url.resolve(outcome.location)?.toString()
                        ?: mediaError(R.string.media_err_https)
                    currentUrl = secureUrl(resolved, allowQuery = true)
                }
            }
        }
        mediaError(R.string.media_err_http, 302)
    }

    /**
     * 按当前优先账号发起生图请求；若配置了第二个账号，遇到额度不足、限流、未开通或鉴权失败时自动回退。
     */
    internal suspend fun requestImageJson(
        config: MediaConfig,
        body: JsonObject,
        oneShot: Boolean = false,
        request: suspend (String, JsonObject) -> JsonObject = { key, payload ->
            val post = authRequest(endpoint(serviceBase(config.imageBaseUrl, "image"), "images/generations"), key, payload)
            requestJson(if (oneShot) post.oneShotPost() else post, "image")
        },
    ): JsonObject = withImageKey(config) { key -> request(key, body) }

    private suspend fun withImageKey(config: MediaConfig, request: suspend (String) -> JsonObject): JsonObject {
        val keys = config.imageApiKeys()
        mediaRequire(keys.isNotEmpty(), R.string.media_err_key_missing)
        var lastError: AppTextException? = null
        for ((index, key) in keys.withIndex()) {
            try {
                return request(key)
            } catch (error: AppTextException) {
                lastError = error
                if (index + 1 >= keys.size || !shouldFallbackImageKey(error)) throw error
            }
        }
        throw lastError ?: AppTextException(R.string.media_err_key_missing)
    }

    internal suspend fun checkModelDirectory(url: String, key: String, service: String): List<String> =
        serviceModels(url, key, service).map { it.id }

    internal suspend fun serviceModels(url: String, key: String, service: String): List<ServiceModel> =
        withContext(Dispatchers.Default) {
            mediaRequire(key.isNotBlank(), R.string.media_err_key_missing)
            validateKey(key)
            val base = serviceBase(secureUrl(url), service)
            val models = fetchDirectory(endpoint(base, "models"), key, service)
            mediaRequire(models.isNotEmpty(), R.string.media_err_empty_response)
            if (service == "image") imageRates.update(base, key, models)
            models
        }

    private suspend fun fetchDirectory(url: String, key: String, service: String): List<ServiceModel> {
        val request = Request.Builder().url(url).header("Authorization", "Bearer $key").get().build()
        val bytes = exchange(request, MAX_MODELS_RESPONSE, service, directoryClient)
        val root = try {
            Json.parseToJsonElement(String(bytes, Charsets.UTF_8))
        } catch (_: Exception) {
            mediaError(R.string.media_err_bad_json)
        }
        val entries = when (root) {
            is JsonArray -> root
            is JsonObject -> root["data"] as? JsonArray ?: root["models"] as? JsonArray
            else -> null
        } ?: mediaError(R.string.media_err_empty_response)
        return parseServiceModels(entries)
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
                    add(buildJsonObject { put("type", "image_url"); putJsonObject("image_url") { put("url", MediaImagePayloads.imageDataUri(image)) } })
                })
            }) })
        }
        val base = serviceBase(config.visionBaseUrl, "vision")
        return parseText(requestJson(authRequest(endpoint(base, "chat/completions"), config.visionApiKey, body), "vision"))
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
        if (config.useCompatibleTts) {
            mediaRequire(config.hasSpeechOutput, R.string.tts_cloud_need_config)
            val base = serviceBase(config.ttsBaseUrl, "tts")
            val request = authRequest(endpoint(base, "audio/speech"), config.ttsApiKey.trim(), compatibleSpeechBody(config, text))
            val bytes = exchange(request.oneShotPost(), MAX_AUDIO, "tts")
            // 部分中转会用 HTTP 200 返回 JSON 错误，不能把它当作音频写入缓存。
            mediaRequire(bytes.size >= 3 && (
                (bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()) ||
                    (bytes[0] == 0xff.toByte() && (bytes[1].toInt() and 0xe0) == 0xe0)
            ), R.string.media_err_tts_failed)
            return bytes
        }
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

    private sealed interface ExchangeOutcome {
        class Bytes(val data: ByteArray) : ExchangeOutcome
        class Redirect(val code: Int, val location: String) : ExchangeOutcome
    }

    private suspend fun exchange(
        request: Request,
        limit: Int,
        service: String,
        httpClient: OkHttpClient = client,
    ): ByteArray = when (val outcome = executeExchange(request, limit, service, httpClient, captureRedirect = false)) {
        is ExchangeOutcome.Bytes -> outcome.data
        is ExchangeOutcome.Redirect -> mediaError(R.string.media_err_http, outcome.code)
    }

    private suspend fun executeExchange(
        request: Request,
        limit: Int,
        service: String,
        httpClient: OkHttpClient,
        captureRedirect: Boolean,
    ): ExchangeOutcome = suspendCancellableCoroutine { continuation ->
        val call = com.simplechat.app.net.NetworkRouting.client(httpClient, service).newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWith(Result.failure(AppTextIOException(AppText.of(R.string.media_err_network))))
            }
            override fun onResponse(call: Call, response: Response) {
                val result = runCatching<ExchangeOutcome> {
                    response.use {
                        if (captureRedirect && it.code in REDIRECT_CODES) {
                            val location = it.header("Location")?.trim()
                            if (!location.isNullOrEmpty()) return@runCatching ExchangeOutcome.Redirect(it.code, location)
                        }
                        val body = it.body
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
                            ExchangeOutcome.Bytes(bytes)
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
        internal const val MAX_TOTAL_REFERENCE_BYTES = 16 * 1024 * 1024
        private const val MAX_RESPONSE = 32 * 1024 * 1024
        private const val MAX_MODELS_RESPONSE = 4 * 1024 * 1024
        private const val MAX_IMAGE_REDIRECTS = 5
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

        internal fun shouldFallbackImageKey(error: AppTextException): Boolean = when (error.text) {
            AppText.of(R.string.media_err_quota),
            AppText.of(R.string.media_err_rate_limit),
            AppText.of(R.string.media_err_model_not_open),
            AppText.of(R.string.media_err_http, 401),
            AppText.of(R.string.media_err_http, 403),
            -> true
            else -> false
        }

        internal fun httpErrorMessage(status: Int, payload: String): AppText =
            MediaResponseCodec.httpErrorMessage(status, payload)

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

        internal fun compressReferenceForUpload(image: Attachment, preserveAlpha: Boolean = false): Attachment =
            MediaImagePayloads.compressReferenceForUpload(image, preserveAlpha)

        internal fun hasTransparentPixels(bitmap: Bitmap): Boolean = MediaImagePayloads.hasTransparentPixels(bitmap)

        internal fun supportsTransparentOutput(model: String): Boolean = MediaImagePayloads.supportsTransparentOutput(model)

        internal fun supportsTransparentOutput(config: MediaConfig): Boolean = MediaImagePayloads.supportsTransparentOutput(config)

        internal fun requiresSingleTransparentReference(model: String): Boolean =
            MediaImagePayloads.requiresSingleTransparentReference(model)

        internal fun validateTransparentInput(config: MediaConfig, options: ImageOptions, references: List<Attachment>): Boolean =
            MediaImagePayloads.validateTransparentInput(config, options, references)

        internal fun imageBody(config: MediaConfig, prompt: String, reference: Attachment?): JsonObject =
            imageBody(config, prompt, listOfNotNull(reference), ImageOptions())

        internal fun imageBody(
            config: MediaConfig,
            prompt: String,
            references: List<Attachment>,
            options: ImageOptions,
        ): JsonObject = MediaImagePayloads.imageBody(config, prompt, references, options)

        /** Seedream 多图输入的上限。 */
        internal const val MAX_REFERENCES = 10

        internal fun asrBody(config: MediaConfig, wav: ByteArray): JsonObject = MediaSpeechPayloads.asrBody(config, wav)

        internal fun ttsBody(config: MediaConfig, text: String): JsonObject = MediaSpeechPayloads.ttsBody(config, text)

        internal fun parseText(root: JsonObject): String = MediaResponseCodec.parseText(root)

        internal fun decodeAudioOrImage(value: String, limit: Int): ByteArray = MediaResponseCodec.decodeAudioOrImage(value, limit)

        internal fun parseSpeech(raw: String): ByteArray = MediaResponseCodec.parseSpeech(raw, MAX_RESPONSE)
    }
}
