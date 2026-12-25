package com.simplechat.app.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.annotation.StringRes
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
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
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
                    add(buildJsonObject { put("type", "image_url"); putJsonObject("image_url") { put("url", imageDataUri(image)) } })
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
        private const val REFERENCE_MAX_EDGE = 1536
        private const val REFERENCE_COMPRESS_THRESHOLD_BYTES = 700 * 1024
        private const val MAX_RESPONSE = 32 * 1024 * 1024
        private const val MAX_MODELS_RESPONSE = 4 * 1024 * 1024
        private const val MAX_IMAGE_REDIRECTS = 5
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val DATA_URI_BASE64_PREFIX =
            Regex("""^data:[A-Za-z0-9.+/-]+(?:;[A-Za-z0-9.=+-]+)*;base64,""", RegexOption.IGNORE_CASE)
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

        /**
         * 上传参考图前做端侧缩放与体积保护：
         * - 不透明大图缩到长边 ≤1536px 压 JPEG，降低移动网超时与流量开销；
         * - 含真实透明通道的 PNG/WebP 保留 PNG Alpha（服务透明贴纸与局部编辑）；
         * - 在纯 JVM 单测环境或小图上自动原样跳过，不破坏合成字节测试。
         */
        internal fun compressReferenceForUpload(image: Attachment, preserveAlpha: Boolean = false): Attachment {
            if (!image.isImage || image.isStored || image.data.isBlank()) return image
            val raw = runCatching { Base64.getDecoder().decode(image.data) }.getOrNull() ?: return image
            val needsResize = max(image.width, image.height) > REFERENCE_MAX_EDGE || raw.size > REFERENCE_COMPRESS_THRESHOLD_BYTES
            if (!needsResize) return image
            return runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
                val longestEdge = max(bounds.outWidth, bounds.outHeight)
                val options = BitmapFactory.Options()
                var sample = 1
                while (longestEdge / sample / 2 >= REFERENCE_MAX_EDGE) sample *= 2
                options.inSampleSize = sample
                val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, options) ?: return image
                try {
                    val longest = max(decoded.width, decoded.height)
                    val scaled = if (longest > REFERENCE_MAX_EDGE) {
                        val ratio = REFERENCE_MAX_EDGE.toFloat() / longest
                        Bitmap.createScaledBitmap(
                            decoded,
                            (decoded.width * ratio).roundToInt().coerceAtLeast(1),
                            (decoded.height * ratio).roundToInt().coerceAtLeast(1),
                            true,
                        )
                    } else {
                        decoded
                    }
                    try {
                        val keepAlpha = (preserveAlpha && scaled.hasAlpha()) || hasTransparentPixels(scaled)
                        val out = ByteArrayOutputStream()
                        val mime = if (keepAlpha) {
                            scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
                            "image/png"
                        } else {
                            scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)
                            "image/jpeg"
                        }
                        val bytes = out.toByteArray()
                        if (bytes.isEmpty() || (bytes.size >= raw.size && longestEdge <= REFERENCE_MAX_EDGE)) {
                            image
                        } else {
                            image.copy(
                                mime = mime,
                                data = Base64.getEncoder().encodeToString(bytes),
                                width = scaled.width,
                                height = scaled.height,
                            )
                        }
                    } finally {
                        if (scaled !== decoded) scaled.recycle()
                    }
                } finally {
                    decoded.recycle()
                }
            }.getOrDefault(image)
        }

        internal fun hasTransparentPixels(bitmap: Bitmap): Boolean {
            if (!bitmap.hasAlpha()) return false
            val w = bitmap.width
            val h = bitmap.height
            if (w <= 0 || h <= 0) return false
            val row = IntArray(w)
            for (y in 0 until h) {
                bitmap.getPixels(row, 0, w, 0, y, w, 1)
                if (row.any { (it ushr 24) < 255 }) return true
            }
            return false
        }

        internal fun supportsTransparentOutput(model: String): Boolean =
            model.substringBeforeLastVersion() !in setOf("doubao-seedream-5-0-lite", "doubao-seedream-4-5", "doubao-seedream-4-0")

        internal fun supportsTransparentOutput(config: MediaConfig): Boolean = when (config.imageProtocol) {
            ImageProtocol.SILICONFLOW, ImageProtocol.QWEN -> false
            ImageProtocol.SEEDREAM -> supportsTransparentOutput(config.imageModel)
            ImageProtocol.OPENAI -> true
        }

        internal fun requiresSingleTransparentReference(model: String): Boolean =
            model.substringBeforeLastVersion() in setOf("doubao-seedream-5-0-pro", "doubao-seedream-5-0-flash")

        internal fun validateTransparentInput(config: MediaConfig, options: ImageOptions, references: List<Attachment>): Boolean {
            if (!options.transparent) return false
            return when {
                // The single-PNG requirement only applies on the official Ark service.
                config.isArkImageEndpoint && requiresSingleTransparentReference(config.imageModel) -> {
                    mediaRequire(references.singleOrNull()?.mime.equals("image/png", ignoreCase = true),
                        R.string.media_err_transparent_reference)
                    true
                }
                !supportsTransparentOutput(config) -> mediaError(R.string.media_err_transparent_model)
                else -> false
            }
        }

        internal fun imageBody(config: MediaConfig, prompt: String, reference: Attachment?): JsonObject =
            imageBody(config, prompt, listOfNotNull(reference), ImageOptions())

        /**
         * 一张参考图发字符串（与旧请求逐字节一致），多张发数组。
         *
         * 严格遵循 Seedream 5.5 兼容约束：仅透传支持的字段（`background="transparent"` 按需下发），
         * 绝不向 `doubao-seedream-5-5*` 附加 `stream` / `sequential_image_generation` / `web_search`。
         */
        internal fun imageBody(
            config: MediaConfig,
            prompt: String,
            references: List<Attachment>,
            options: ImageOptions,
        ): JsonObject {
            mediaRequire(references.size <= MAX_REFERENCES, R.string.media_err_too_many_references)
            var totalRefBytes = 0L
            val uris = references.map { ref ->
                val uri = imageDataUri(ref)
                totalRefBytes += (ref.data.length.toLong() * 3L) / 4L
                mediaRequire(totalRefBytes <= MAX_TOTAL_REFERENCE_BYTES, R.string.media_err_payload_too_big)
                uri
            }
            return imageGenerationBody(config.imageProtocol, config.imageModel, prompt, uris, options)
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
 * Seedream 5.5 兼容的安全 2K 画幅预设（像素总数均 ≥ 3,686,400 且为 64 倍数）。
 */
@Serializable
enum class ImageAspectPreset(
    val apiLabel: String,
    val seedreamSize: String,
    val ratio: Float,
) {
    AUTO("auto", "2K", 1f),
    SQUARE_1_1("1:1", "2048x2048", 1f),
    PORTRAIT_3_4("3:4", "1728x2304", 3f / 4f),
    WALLPAPER_9_16("9:16", "1440x2560", 9f / 16f),
    LANDSCAPE_4_3("4:3", "2304x1728", 4f / 3f),
    LANDSCAPE_16_9("16:9", "2560x1440", 16f / 9f),
    ;

    companion object {
        fun fromLabel(raw: String?): ImageAspectPreset {
            val normalized = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.apiLabel == normalized } ?: AUTO
        }
    }
}

/**
 * 生图请求的可选项。默认值与既有行为一致：2K、带 AI 水印、普通底色。
 *
 * @property size `2K` 这类档位，或 `宽x高` 的像素值（如竖屏壁纸 `1440x2560`）。
 * @property watermark 是否保留 AI 生成水印。
 * @property transparent 为 true 时请求原生透明底 RGBA PNG（Seedream 5.5 `background: "transparent"`）。
 * @property aspectRatio 语义画幅标签（`""` / `"1:1"` / `"3:4"` / `"9:16"` / `"4:3"` / `"16:9"`）。
 */
@Serializable
data class ImageOptions(
    val size: String = "2K",
    val watermark: Boolean = true,
    val transparent: Boolean = false,
    val aspectRatio: String = "",
) {
    val preset: ImageAspectPreset
        get() = if (aspectRatio.isNotBlank()) ImageAspectPreset.fromLabel(aspectRatio)
        else ImageAspectPreset.entries.firstOrNull { it != ImageAspectPreset.AUTO && it.seedreamSize.equals(size, ignoreCase = true) }
            ?: ImageAspectPreset.AUTO

    val effectiveSize: String
        get() = if (size.isNotBlank() && size != "2K") size
        else if (aspectRatio.isNotBlank()) ImageAspectPreset.fromLabel(aspectRatio).seedreamSize
        else "2K"

    val placeholderAspectRatio: Float
        get() {
            val parts = effectiveSize.lowercase().split('x')
            if (parts.size == 2) {
                val w = parts[0].toFloatOrNull()
                val h = parts[1].toFloatOrNull()
                if (w != null && h != null && h > 0f) return (w / h).coerceIn(0.45f, 2.2f)
            }
            return preset.ratio
        }

    companion object {
        fun fromPreset(
            preset: ImageAspectPreset,
            watermark: Boolean = true,
            transparent: Boolean = false,
        ): ImageOptions = ImageOptions(
            size = preset.seedreamSize,
            watermark = watermark,
            transparent = transparent,
            aspectRatio = if (preset == ImageAspectPreset.AUTO) "" else preset.apiLabel,
        )

        /** Only the official Ark endpoint is covered by its public price list. */
        fun pricingModel(config: MediaConfig): String = if (config.isArkImageEndpoint) config.imageModel else ""

        /** Estimated single-image price in fen, or -1 when the model has no known rate. */
        fun estimatedCostFen(referenceCount: Int, options: ImageOptions = ImageOptions(),
            model: String = "doubao-seedream-5-5", output: Attachment? = null): Int {
            val refs = referenceCount.coerceIn(0, MediaApi.MAX_REFERENCES)
            val size = options.effectiveSize.lowercase()
            val pixels = if (output != null && output.width > 0 && output.height > 0) {
                output.width.toLong() * output.height
            } else when (size) {
                "1k" -> 1024L * 1024
                "1.5k" -> 1536L * 1536
                "2k" -> 2048L * 2048
                else -> {
                    val width = size.substringBefore('x', "").toIntOrNull() ?: return -1
                    val height = size.substringAfter('x', "").toIntOrNull() ?: return -1
                    if (width <= 0 || height <= 0) return -1
                    width.toLong() * height
                }
            }
            return when (model.substringBeforeLastVersion()) {
                "doubao-seedream-5-5" -> when {
                    pixels <= 2_610_000 -> 13
                    pixels <= 4_630_000 -> 23
                    pixels <= 8_300_000 -> 52
                    else -> return -1
                } + refs * 5
                "doubao-seedream-5-0-pro" -> (if (pixels <= 2_610_000) 30 else 60) + (refs - 1).coerceAtLeast(0) * 2
                "doubao-seedream-5-0-flash" -> 12
                "doubao-seedream-5-0-lite" -> 22
                "doubao-seedream-4-5" -> 25
                "doubao-seedream-4-0" -> 20
                else -> -1
            }
        }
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

private val MediaConfig.isArkImageEndpoint: Boolean
    get() {
        val url = imageBaseUrl.toHttpUrlOrNull() ?: return false
        return url.isHttps && url.port == 443 && url.host == "ark.cn-beijing.volces.com"
    }

private fun String.substringBeforeLastVersion(): String = trim().replace(Regex("-[0-9]{6}$"), "")
