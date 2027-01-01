package com.simplechat.app.net

import com.simplechat.app.BuildConfig
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.ContextBudget
import com.simplechat.app.data.GatewayCredentials
import com.simplechat.app.net.anthropic.AnthropicApi
import com.simplechat.app.net.anthropic.AnthropicRequest
import com.simplechat.app.net.anthropic.anthropicMessagesUrl
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 对话接口门面。
 *
 * 负责请求构造与**参数条件化**（设计文档 §5.4）—— 这是协议层的硬约束，
 * 不做的话用户会以为参数生效了，其实被服务端静默忽略。
 */
class ChatApi(
    private val client: OkHttpClient,
    private val sseClient: SseClient,
    private val anthropicApi: AnthropicApi,
    private val json: Json,
    private val keyPool: GatewayKeyPool = GatewayKeyPool(),
) {

    internal fun preferredKey(credentials: GatewayCredentials): String =
        keyPool.peekPreferredKey(credentials)

    /**
     * 走 Anthropic 兼容通道发起流式对话（扩展模式：搜索 / 读链接 / 引用 / 服务端标题）。
     *
     * 与 [streamChat] 并列而不是合并：两条通道的请求体、事件模型、结束信号都不同，
     * 合并只会让两套判断缠在一起（见 `AnthropicApi` 的注释）。
     */
    fun streamMessage(
        baseUrl: String,
        apiKey: String,
        request: AnthropicRequest,
        extraHeaders: Map<String, String> = emptyMap(),
        memoryTools: MemoryTools? = null,
        credentials: GatewayCredentials? = null,
        uploads: ChatUploads? = null,
        progress: ChatStreamProgress? = null,
    ): Flow<StreamEvent> {
        val effectiveCredentials = credentials ?: GatewayCredentials.single(apiKey, baseUrl = baseUrl)
        return anthropicApi.streamMessage(
            url = anthropicMessagesUrl(baseUrl),
            credentials = effectiveCredentials,
            keyPool = keyPool,
            request = request,
            extraHeaders = extraHeaders,
            memoryTools = memoryTools,
            uploads = uploads,
            progress = progress,
        )
    }

    /**
     * 发起流式对话。
     *
     * 参数条件化规则：
     * - 指定了 [offReasoningEffort]（如猫猫站统一在关闭思考时发 `low`）且当前未开启思考
     *   → 不发 `thinking`，改发 `reasoning_effort = offReasoningEffort`
     * - 模型不支持思考且无 [offReasoningEffort] → 完全不带 `thinking` / `reasoning_effort` 字段
     * - 思考开启 → **省略 `temperature`**（思考模式下它会被静默忽略）
     * - 思考关闭 → **省略 `top_p`**（非思考模式下它恒为 1.0）
     */
    fun streamChat(
        baseUrl: String,
        apiKey: String,
        model: ModelInfo,
        messages: List<OutMessageDto>,
        thinkingEnabled: Boolean,
        reasoningEffort: String? = null,
        offReasoningEffort: String? = null,
        maxTokens: Int? = null,
        temperature: Double? = null,
        topP: Double? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        search: (suspend (String) -> List<WebSource>)? = null,
        historySearch: (suspend (HistoryQuery) -> String)? = null,
        historyRead: (suspend (HistoryReadQuery) -> String)? = null,
        historyReadable: () -> Collection<String> = { emptyList() },
        memoryTools: MemoryTools? = null,
        credentials: GatewayCredentials? = null,
        uploads: ChatUploads? = null,
        requireTerminalEvent: Boolean = false,
        progress: ChatStreamProgress? = null,
        immersiveHistory: Boolean = false,
        historyDirectory: () -> Map<String, String> = { emptyMap() },
    ): Flow<StreamEvent> {
        val request = buildChatRequest(
            model = model,
            messages = messages,
            thinkingEnabled = thinkingEnabled,
            reasoningEffort = reasoningEffort,
            offReasoningEffort = offReasoningEffort,
            maxTokens = maxTokens,
            temperature = temperature,
            topP = topP,
            baseUrl = baseUrl,
        )
        val effectiveCredentials = credentials ?: GatewayCredentials.single(apiKey, baseUrl = baseUrl)
        val url = chatCompletionsUrl(baseUrl)

        if (search != null || historySearch != null || memoryTools != null) {
            return flow {
                var preferredKeyId: String? = null
                emitAll(
                    SearchChatStream(
                        search = search,
                        complete = { next ->
                            keyPool.executeStream(
                                credentials = effectiveCredentials,
                                preferredKeyId = preferredKeyId,
                                onKeySucceeded = { keyId -> preferredKeyId = keyId },
                            ) { key, onHttpFailure ->
                                sseClient.streamAttempt(
                                    url, key, next, extraHeaders, uploads, onHttpFailure,
                                    requireTerminalEvent = requireTerminalEvent,
                                    progress = progress,
                                    poolControlsRetry = effectiveCredentials.retryFirstKeyOnly,
                                )
                            }
                        },
                        historySearch = historySearch,
                        historyRead = historyRead,
                        memoryTools = memoryTools,
                        historyReadable = historyReadable,
                        immersiveHistory = immersiveHistory,
                        historyDirectory = historyDirectory,
                    ).stream(request),
                )
            }
        }

        return keyPool.executeStream(effectiveCredentials) { key, onHttpFailure ->
            sseClient.streamAttempt(
                url = url,
                apiKey = key,
                request = request,
                extraHeaders = extraHeaders,
                uploads = uploads,
                failureSink = onHttpFailure,
                requireTerminalEvent = requireTerminalEvent,
                progress = progress,
                poolControlsRetry = effectiveCredentials.retryFirstKeyOnly,
            )
        }
    }

    /**
     * 拉取模型列表及其元数据（单密钥直连，不经过密钥池故障切换，供单 Key 测试使用）。
     * 失败不抛异常，由调用方决定提示方式。
     */
    suspend fun fetchModelMetadata(baseUrl: String, apiKey: String, style: ApiStyle? = null): Result<List<RemoteModelInfo>> =
        withContext(Dispatchers.IO) {
            try {
                Result.success(fetchModelMetadataOnce(baseUrl, apiKey, style))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Result.failure(error)
            }
        }

    /**
     * 拉取模型列表及其元数据（经由 [GatewayKeyPool] 调度与故障切换）。
     * 失败不抛异常，由调用方决定提示方式。
     */
    suspend fun fetchModelMetadata(baseUrl: String, credentials: GatewayCredentials, style: ApiStyle? = null): Result<List<RemoteModelInfo>> =
        withContext(Dispatchers.IO) {
            keyPool.execute(
                credentials = credentials,
                classifyFailure = { error ->
                    (error as? GatewayHttpException)?.let {
                        GatewayKeyPool.UnaryFailureInfo(
                            httpCode = it.code,
                            // 仅供凭据轮换分类。不能将网关返回的原文留在密钥健康提示里。
                            rawBody = listOfNotNull(it.serverMessage, it.rawBody).joinToString(" "),
                            retryAfterMs = it.retryAfterMs,
                        )
                    }
                },
            ) { key ->
                fetchModelMetadataOnce(baseUrl, key, style)
            }
        }

    private fun fetchModelMetadataOnce(baseUrl: String, apiKey: String, style: ApiStyle?): List<RemoteModelInfo> {
        val builder = Request.Builder().url(modelsUrl(baseUrl, style)).get()
        if (com.simplechat.app.net.anthropic.isNativeClaudeEndpoint(baseUrl) ||
            (style == ApiStyle.ANTHROPIC && !com.simplechat.app.net.anthropic.isDeepSeekAnthropicEndpoint(baseUrl))) {
            builder.header("anthropic-version", "2023-06-01")
            if (apiKey.isNotBlank()) builder.header("x-api-key", apiKey)
        } else if (apiKey.isNotBlank()) {
            builder.header("Authorization", "Bearer $apiKey")
        }
        val request = builder.build()
        val call = NetworkRouting.chatClient(client, request).withChatRedirectPolicy(request).newCall(request)
        // 对话流允许长时间等待，模型列表测试需要明确的结束时间。
        val timeout = call.timeout()
        if (timeout.timeoutNanos() == 0L || timeout.timeoutNanos() > TimeUnit.SECONDS.toNanos(15)) {
            timeout.timeout(15, TimeUnit.SECONDS)
        }
        return call.execute().use { response ->
            if (!response.isSuccessful) {
                val raw = runCatching { response.body.string() }.getOrNull()
                val serverMessage = SseLineParser(json).parseErrorMessage(raw)
                val retryAfterMs = GatewayKeyPool.parseRetryAfterMs(response.header("Retry-After"))
                throw GatewayHttpException(
                    code = response.code,
                    serverMessage = serverMessage,
                    rawBody = raw?.take(500),
                    retryAfterMs = retryAfterMs,
                )
            }
            val text = response.body.string()
            val entries = try {
                json.decodeFromString(ModelListDto.serializer(), text).data
            } catch (_: SerializationException) {
                throw AppTextException(R.string.api_directory_invalid)
            }
            entries.mapNotNull { entry ->
                val id = entry.id.trim()
                if (id.isEmpty() || id.any(Char::isISOControl)) return@mapNotNull null
                RemoteModelInfo(id, entry.resolvedContextWindow, entry.resolvedMaxOutputTokens)
            }.distinctBy { it.id }.ifEmpty { throw AppTextException(R.string.api_directory_empty) }
        }
    }

    /**
     * 拉取模型列表。OpenCode Go 的 `/models` 无需鉴权（设计文档 §5.2）。
     * 失败不抛异常，由调用方决定提示方式。
     */
    suspend fun fetchModels(baseUrl: String, apiKey: String): Result<List<String>> =
        fetchModelMetadata(baseUrl, apiKey).map { list -> list.map { it.id } }

    companion object {

        private val OPENAI_REASONING_MODEL_REGEX = Regex("""^(?:o[134]|gpt-5)(?:$|[-_.])""")

        internal fun isNativeOpenAiEndpoint(baseUrl: String): Boolean {
            val host = baseUrl.trim().toHttpUrlOrNull()?.host?.lowercase() ?: return false
            return host == "api.openai.com" ||
                host.endsWith(".openai.com") ||
                host.endsWith(".openai.azure.com")
        }

        internal fun isOpenAiReasoningModel(modelId: String): Boolean {
            val normalized = modelId.substringAfterLast('/').trim().lowercase()
            return OPENAI_REASONING_MODEL_REGEX.containsMatchIn(normalized)
        }

        internal fun isGeminiEndpoint(baseUrl: String): Boolean {
            val host = baseUrl.trim().toHttpUrlOrNull()?.host?.lowercase() ?: return false
            return host == "generativelanguage.googleapis.com" ||
                host.endsWith(".generativelanguage.googleapis.com")
        }

        internal fun isGeminiModel(modelId: String): Boolean {
            val normalized = modelId.substringAfterLast('/').trim().lowercase()
            return normalized.startsWith("gemini")
        }

        internal fun buildChatRequest(
            model: ModelInfo,
            messages: List<OutMessageDto>,
            thinkingEnabled: Boolean,
            reasoningEffort: String? = null,
            offReasoningEffort: String? = null,
            maxTokens: Int? = null,
            temperature: Double? = null,
            topP: Double? = null,
            baseUrl: String = "",
        ): ChatRequestDto {
            val thinkingActive = model.supportsThinking && thinkingEnabled
            val fallbackOffEffort = if (!thinkingActive) {
                offReasoningEffort?.trim()?.takeIf { it.isNotEmpty() }
            } else {
                null
            }
            val minimumEffort = ModelCatalog.nativeMinimumReasoningEffort(model.id, baseUrl)
            val openAiReasoning = minimumEffort != null || isOpenAiReasoningModel(model.id)
            val nativeOpenAi = isNativeOpenAiEndpoint(baseUrl)
            val deepSeek = com.simplechat.app.net.anthropic.isDeepSeekAnthropicEndpoint(baseUrl) ||
                (baseUrl.isBlank() && model.id.startsWith("deepseek", ignoreCase = true))
            val isGemini = !nativeOpenAi && (isGeminiEndpoint(baseUrl) || isGeminiModel(model.id))
            val effectiveOutputCap = ContextBudget.effectiveMaxOutputTokens(model, maxTokens)
            val normalizedReasoningEffort = if (minimumEffort == null && (openAiReasoning || nativeOpenAi || isGemini)) {
                reasoningEffort?.let { effort ->
                    if (effort.trim().equals("max", ignoreCase = true)) "high" else effort
                }
            } else {
                reasoningEffort
            }
            return ChatRequestDto(
                model = model.id,
                messages = messages,
                stream = true,
                streamOptions = StreamOptionsDto(includeUsage = true),
                thinking = when {
                    !deepSeek -> null
                    thinkingActive -> ThinkingDto.Enabled
                    fallbackOffEffort != null -> null
                    !model.supportsThinking -> null
                    else -> ThinkingDto.Disabled
                },
                reasoningEffort = when {
                    thinkingActive -> normalizedReasoningEffort
                    fallbackOffEffort != null -> fallbackOffEffort
                    else -> minimumEffort
                },
                maxTokens = if (openAiReasoning) null else effectiveOutputCap,
                maxCompletionTokens = if (openAiReasoning) effectiveOutputCap else null,
                temperature = if (openAiReasoning || (deepSeek && thinkingActive)) null else temperature,
                topP = if (openAiReasoning || (deepSeek && !thinkingActive)) null else topP,
            )
        }

        /**
         * 官方要求客户端明确标识自身，不要使用宽泛（如 okhttp/x.y）的 User-Agent。
         *
         * 版本号**从 BuildConfig 取**，不写死 —— 写死之后每次改版本都会忘记同步，
         * 服务端看到的客户端版本就成了假的（改包名 / 定 0.9.0-beta 那次就漏了）。
         */
        val USER_AGENT: String = "SimpleChat/${BuildConfig.VERSION_NAME} (Android)"

        /**
         * 本地 OkHttpClient。
         *
         * 流式响应不能设 readTimeout —— 模型思考时可能几十秒不吐一个字节，
         * 交互式对话的首次有效响应由 ChatStreamAttempt 单独计时，不限制整个回复的时长。
         */
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                chain.proceed(
                    chain.request().newBuilder()
                        .header("User-Agent", USER_AGENT)
                        .build(),
                )
            }
            .build()

        fun defaultJson(): Json = Json {
            ignoreUnknownKeys = true
            // 必须为 true：`stream` / `thinking.type` 这类字段一旦被当作默认值省略，
            // 请求语义就完全变了（见 ChatRequestDto.stream 的注释）。
            encodeDefaults = true
            isLenient = true
            explicitNulls = false
        }
    }
}

/** 远端 `/models` 返回的单条模型元数据。 */
data class RemoteModelInfo(
    val id: String,
    val contextWindow: Int? = null,
    val maxOutputTokens: Int? = null,
)

/** 构造消息 `content`。文本 → 字符串；带图 → content block 数组。 */
object MessageContent {

    fun text(text: String): JsonElement = JsonPrimitive(text)

    /**
     * 带图片的 content。
     *
     * ⚠️ 图片**只允许出现在 user 消息中**，放在 system / assistant 会返回 400（§11.3）。
     */
    fun withImages(text: String, images: List<ImageInput>): JsonElement = buildJsonArray {
        if (text.isNotBlank()) {
            add(
                buildJsonObject {
                    put("type", "text")
                    put("text", text)
                },
            )
        }
        images.forEach { add(imagePart(it)) }
    }

    internal fun imagePart(image: ImageInput) = buildJsonObject {
        put("type", "image_url")
        putJsonObject("image_url") {
            put("url", image.dataUrl)
            put("detail", image.detail)
        }
    }
}

/**
 * 图片输入。[dataUrl] 形如 `data:image/jpeg;base64,...`。
 *
 * `detail` 的实际取值由调用方决定（见 `ui/chat/RequestContent.kt` 的 `ImageDetail`）——
 * 本项目固定用 `high`：`low` 会把图缩到 512×512，截图里的小字会糊掉，
 * 而"看截图里的文字"恰恰是最常用的场景。
 */
data class ImageInput(
    val dataUrl: String,
    val detail: String = "high",
)
