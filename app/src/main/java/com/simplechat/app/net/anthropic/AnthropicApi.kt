package com.simplechat.app.net.anthropic

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.net.ChatUploads
import com.simplechat.app.net.UploadReadFailure
import com.simplechat.app.net.chatErrorBody
import com.simplechat.app.net.uploadErrorText
import com.simplechat.app.data.GatewayCredentials
import com.simplechat.app.net.ChatStreamLogTag
import com.simplechat.app.net.ChatStreamAttempt
import com.simplechat.app.net.ChatStreamProgress
import com.simplechat.app.net.GatewayKeyPool
import com.simplechat.app.net.StreamEvent
import com.simplechat.app.net.StreamMaxAttempts
import com.simplechat.app.net.StreamRetryDelayMs
import com.simplechat.app.net.MemoryTools
import com.simplechat.app.net.httpErrorText
import com.simplechat.app.net.networkText
import java.io.IOException
import com.simplechat.app.net.CrossOriginRedirect
import com.simplechat.app.net.withChatRedirectPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Anthropic 兼容通道的流式客户端（`POST /anthropic/v1/messages`）。
 *
 * 与 [com.simplechat.app.net.SseClient] 刻意**不合并**成"一个带分支的客户端"：
 *
 * - 结束信号不同（`message_stop` vs `[DONE]`），合并会让两套判断缠在一起；
 * - 事件模型不同（块级 vs 增量），解析器本来就是两份；
 * - 两条通道要能**各自独立演进** —— 官方扩展先落到这条上，坏也只坏这条。
 *
 * 相同的是**取消语义**：独立挂起的观察协程在取消时调用 `call.cancel()`，
 * 点「停止」瞬间断开 socket，阻塞中的 `readUtf8Line()` 抛 IOException 退出（§5.5）。
 */
class AnthropicApi internal constructor(
    private val client: OkHttpClient,
    private val json: Json,
    private val networkErrorText: (IOException) -> String = { error ->
        runCatching { error.networkText() }.getOrElse { error.message ?: "network error" }
    },
    private val logWarn: (String, Throwable?) -> Unit = { msg, err ->
        runCatching {
            if (err != null) android.util.Log.w(ChatStreamLogTag, msg, err)
            else android.util.Log.w(ChatStreamLogTag, msg)
        }
    },
    private val retryDelayMs: Long = StreamRetryDelayMs,
) {
    constructor(client: OkHttpClient, json: Json) : this(
        client = client,
        json = json,
        retryDelayMs = StreamRetryDelayMs,
    )

    fun streamMessage(
        url: String,
        apiKey: String,
        request: AnthropicRequest,
        extraHeaders: Map<String, String> = emptyMap(),
        memoryTools: MemoryTools? = null,
        uploads: ChatUploads? = null,
    ): Flow<StreamEvent> {
        val resumeServerSearch = !isDeepSeekAnthropicEndpoint(url) && request.tools.any {
            it == AnthropicTool.NativeWebSearch || it == AnthropicTool.WebSearch
        }
        if (memoryTools == null && !resumeServerSearch) return streamOnce(url, apiKey, request, extraHeaders, uploads = uploads)
        return AnthropicMemoryStream(memoryTools, resumeServerSearch) { next, receive ->
            streamOnce(url, apiKey, next, extraHeaders, receive, uploads = uploads)
        }.stream(request)
    }

    internal fun streamMessage(
        url: String,
        credentials: GatewayCredentials,
        keyPool: GatewayKeyPool,
        request: AnthropicRequest,
        extraHeaders: Map<String, String> = emptyMap(),
        memoryTools: MemoryTools? = null,
        uploads: ChatUploads? = null,
        progress: ChatStreamProgress? = null,
    ): Flow<StreamEvent> {
        val resumeServerSearch = !isDeepSeekAnthropicEndpoint(url) && request.tools.any {
            it == AnthropicTool.NativeWebSearch || it == AnthropicTool.WebSearch
        }
        if (memoryTools == null && !resumeServerSearch) {
            return keyPool.executeStream(credentials) { key, onHttpFailure ->
                streamOnce(url, key, request, extraHeaders, uploads = uploads, failureSink = onHttpFailure,
                    progress = progress, poolControlsRetry = credentials.retryFirstKeyOnly)
            }
        }
        return flow {
            var preferredKeyId: String? = null
            emitAll(
                AnthropicMemoryStream(memoryTools, resumeServerSearch) { next, receive ->
                    keyPool.executeStream(
                        credentials = credentials,
                        preferredKeyId = preferredKeyId,
                        onKeySucceeded = { keyId -> preferredKeyId = keyId },
                    ) { key, onHttpFailure ->
                        streamOnce(url, key, next, extraHeaders, receive, uploads = uploads, failureSink = onHttpFailure,
                            progress = progress, poolControlsRetry = credentials.retryFirstKeyOnly)
                    }
                }.stream(request),
            )
        }
    }

    private fun streamOnce(
        url: String,
        apiKey: String,
        request: AnthropicRequest,
        extraHeaders: Map<String, String>,
        receive: ((String) -> Boolean)? = null,
        uploads: ChatUploads? = null,
        failureSink: ((GatewayKeyPool.StreamAttemptFailure) -> Unit)? = null,
        progress: ChatStreamProgress? = null,
        poolControlsRetry: Boolean = false,
    ): Flow<StreamEvent> = flow {
        val native = isNativeClaudeEndpoint(url)
        val deepSeek = isDeepSeekAnthropicEndpoint(url)
        val payload = request.toWireJson(json, nativeClaude = !deepSeek)
        val originals = uploads?.takeUnless { it.isEmpty }
        val hasUploads = originals != null
        val body = originals?.requestBody(payload, JSON_MEDIA_TYPE) ?: payload.toRequestBody(JSON_MEDIA_TYPE)

        val extraHeaderNames = extraHeaders.keys.map { it.lowercase() }.toSet()
        val builder = Request.Builder()
            .url(url)
            .post(body)
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
        if ((native || !deepSeek || request.promptCaching) && "anthropic-version" !in extraHeaderNames) {
            builder.header("anthropic-version", "2023-06-01")
        }
        if (apiKey.isNotBlank() && "authorization" !in extraHeaderNames && "x-api-key" !in extraHeaderNames) {
            when {
                native -> builder.header("x-api-key", apiKey)
                deepSeek || "x-opencode-session" in extraHeaderNames -> builder.header("Authorization", "Bearer $apiKey")
                else -> builder.header("x-api-key", apiKey)
            }
        }
        extraHeaders.forEach { (name, value) -> builder.header(name, value) }

        val httpRequest = builder.build()

        var attempt = 0
        var emittedAny = false
        while (true) {
            attempt++
            val parser = AnthropicStreamParser(json)
            val connection = ChatStreamAttempt(progress, poolControlsRetry)
            try {
                val routed = com.simplechat.app.net.NetworkRouting.chatClient(client, httpRequest)
                val transport = if (native) routed.newBuilder().followRedirects(false).build() else routed.withChatRedirectPolicy(httpRequest, protectAll = true)
                connection.start(transport, httpRequest).execute().use { response ->
                    connection.headers(response.code)
                    val source = response.body.source()
                    if (!response.isSuccessful) {
                        val raw = response.chatErrorBody(hasUploads)
                        val serverMessage = parser.parseErrorMessage(raw)
                        val retryAfterMs = GatewayKeyPool.parseRetryAfterMs(response.header("Retry-After"))
                        logWarn("HTTP ${response.code}", null)
                        val errorEvent = StreamEvent.Error(
                            message = if (hasUploads) uploadErrorText(response.code, serverMessage)
                                else httpErrorText(response.code, serverMessage),
                            code = response.code,
                            retryable = response.code == 429 || response.code >= 500,
                        )
                        if (failureSink != null && !emittedAny) {
                            failureSink(
                                GatewayKeyPool.StreamAttemptFailure(
                                    event = errorEvent,
                                    httpCode = response.code,
                                    serverMessage = serverMessage,
                                    rawBody = raw?.take(500),
                                    retryAfterMs = retryAfterMs,
                                    requestCacheUsage = parser.requestCacheUsage,
                                ),
                            )
                        } else {
                            emit(parser.requestCacheUsage)
                            emit(errorEvent)
                        }
                        return@use
                    }

                    var receivedText = false
                    val openBlocks = mutableSetOf<Int>()
                    var usedTool = false
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val line = source.readUtf8Line()
                        if (line == null) {
                            if (receivedText && openBlocks.isEmpty() && !usedTool) break
                            throw IOException("Anthropic SSE ended before message_stop")
                        }
                        // Local tool arguments may have been received before anything was displayed.
                        if (receive?.invoke(line) == true) emittedAny = true
                        when (val result = parser.parse(line)) {
                            is AnthropicStreamParser.Result.Events -> {
                                result.events.forEach {
                                    connection.onEvent(it)
                                    when (it) {
                                        is StreamEvent.TextDelta -> { if (it.text.isNotBlank()) receivedText = true; openBlocks += it.index }
                                        is StreamEvent.BlockStop -> openBlocks.remove(it.index)
                                        is StreamEvent.BlockStart -> {
                                            openBlocks += it.index
                                            if (it.block is com.simplechat.app.net.ReplyBlock.ToolUse) usedTool = true
                                        }
                                        else -> Unit
                                    }
                                    emit(it)
                                    emittedAny = true
                                }
                                if (result.events.any { it is StreamEvent.Error }) break
                            }
                            AnthropicStreamParser.Result.Done -> break
                            AnthropicStreamParser.Result.Ignore -> Unit
                        }
                    }

                    emit(parser.requestCacheUsage)
                    emit(StreamEvent.Done)
                    emittedAny = true
                }
                return@flow
            } catch (e: IOException) {
                // 用户主动取消造成的 IOException 不应报告为错误
                if (!currentCoroutineContext().isActive) return@flow
                if (e is UploadReadFailure) throw AppTextException(R.string.chat_original_unreadable)
                val canRetry = !emittedAny && connection.canRetry(e)
                if (!poolControlsRetry && canRetry && attempt < StreamMaxAttempts) {
                    emit(parser.requestCacheUsage)
                    logWarn("stream reset before any event; retrying", e)
                    delay(retryDelayMs)
                    continue
                }
                logWarn("stream interrupted", e)
                val error = StreamEvent.Error(connection.errorText(e, networkErrorText), retryable = e !is CrossOriginRedirect)
                if (poolControlsRetry && canRetry && failureSink != null) {
                    failureSink(GatewayKeyPool.StreamAttemptFailure(
                        error, requestCacheUsage = parser.requestCacheUsage, retryableDisconnect = true,
                    ))
                } else {
                    emit(parser.requestCacheUsage)
                    emit(error)
                }
                return@flow
            } finally {
                connection.stop()
            }
        }
    }.flowOn(Dispatchers.IO)

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

/**
 * 拼装 `/messages` 地址。
 *
 * 用户填的 Base URL 什么形态都有，这里按"最具体的先试"逐级退化：
 *
 * | 用户填的 | 实际请求 |
 * |---|---|
 * | `https://api.deepseek.com` | `https://api.deepseek.com/anthropic/v1/messages` |
 * | `https://api.deepseek.com/anthropic` | `.../anthropic/v1/messages` |
 * | `https://api.deepseek.com/anthropic/v1` | `.../anthropic/v1/messages` |
 * | `https://gw.example.com/messages` | 原样（已经是最具体的） |
 *
 * 纯函数，有单测：这一层错了只会表现为 404，从界面上看不出是哪一环。
 */
fun anthropicMessagesUrl(baseUrl: String): String {
    val base = baseUrl.trim().trimEnd('/')
    val url = base.toHttpUrlOrNull()
    return when {
        url != null && isNativeClaudeEndpoint(base) ->
            url.newBuilder().encodedPath("/v1/messages").build().toString()
        url != null && isDeepSeekAnthropicEndpoint(base) && url.encodedPath.trimEnd('/') in setOf("", "/v1") ->
            url.newBuilder().encodedPath("/anthropic/v1/messages").build().toString()
        base.endsWith("/messages") -> base
        base.endsWith("/v1") -> "$base/messages"
        else -> "$base/v1/messages"
    }
}

/** Official Claude Messages endpoints, including the two supported base URL forms. */
fun isNativeClaudeEndpoint(url: String): Boolean {
    val parsed = url.trim().toHttpUrlOrNull() ?: return false
    return parsed.isHttps && parsed.host == "api.anthropic.com" && parsed.port == 443 &&
        parsed.encodedPath.trimEnd('/') in setOf("", "/v1", "/v1/messages")
}

internal fun isDeepSeekAnthropicEndpoint(url: String): Boolean {
    val host = url.trim().toHttpUrlOrNull()?.host?.lowercase().orEmpty()
    return host == "api.deepseek.com" || host.endsWith(".deepseek.com")
}
