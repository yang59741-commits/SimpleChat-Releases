package com.simplechat.app.net.anthropic

import com.simplechat.app.net.ChatStreamLogTag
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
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
    ): Flow<StreamEvent> {
        val resumeServerSearch = isNativeClaudeEndpoint(url) && request.tools.any {
            it == AnthropicTool.NativeWebSearch || it == AnthropicTool.WebSearch
        }
        if (memoryTools == null && !resumeServerSearch) return streamOnce(url, apiKey, request, extraHeaders)
        return AnthropicMemoryStream(memoryTools, resumeServerSearch) { next, receive ->
            streamOnce(url, apiKey, next, extraHeaders, receive)
        }.stream(request)
    }

    private fun streamOnce(
        url: String,
        apiKey: String,
        request: AnthropicRequest,
        extraHeaders: Map<String, String>,
        receive: ((String) -> Boolean)? = null,
    ): Flow<StreamEvent> = flow {
        val native = isNativeClaudeEndpoint(url)
        val deepSeek = isDeepSeekAnthropicEndpoint(url)
        val payload = request.toWireJson(json, nativeClaude = native)
        val body = payload.toRequestBody(JSON_MEDIA_TYPE)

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
                else -> {
                    // 第三方 Anthropic 兼容网关/中转：同时兼容 Bearer 与 x-api-key 两种鉴权头
                    builder.header("Authorization", "Bearer $apiKey")
                    builder.header("x-api-key", apiKey)
                }
            }
        }
        extraHeaders.forEach { (name, value) -> builder.header(name, value) }

        val httpRequest = builder.build()

        var attempt = 0
        var emittedAny = false
        while (true) {
            attempt++
            val parser = AnthropicStreamParser(json)
            val routed = com.simplechat.app.net.NetworkRouting.client(client, "chat")
            val transport = when {
                native -> routed.newBuilder().followRedirects(false).build()
                else -> routed.withChatRedirectPolicy(httpRequest, protectAll = true)
            }
            val call = transport.newCall(httpRequest)
            val cancellationWatcher = CoroutineScope(currentCoroutineContext()).launch(
                Dispatchers.IO, start = CoroutineStart.UNDISPATCHED,
            ) {
                try { awaitCancellation() } finally { call.cancel() }
            }
            try {
                call.execute().use { response ->
                    val source = response.body?.source()
                    if (!response.isSuccessful || source == null) {
                        val raw = runCatching { response.body?.string() }.getOrNull()
                        val serverMessage = parser.parseErrorMessage(raw)
                        logWarn("HTTP ${response.code}: $raw", null)
                        emit(parser.requestCacheUsage)
                        emit(
                            StreamEvent.Error(
                                message = httpErrorText(response.code, serverMessage),
                                code = response.code,
                                retryable = response.code == 429 || response.code >= 500,
                            ),
                        )
                        return@use
                    }

                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val line = source.readUtf8Line() ?: throw IOException("Anthropic SSE ended before message_stop")
                        // Local tool arguments may have been received before anything was displayed.
                        if (receive?.invoke(line) == true) emittedAny = true
                        when (val result = parser.parse(line)) {
                            is AnthropicStreamParser.Result.Events -> {
                                result.events.forEach {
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
                emit(parser.requestCacheUsage)
                // 一个字都还没发出去 → 重发是安全的（与 SseClient 同一条规则，见那里的说明）
                if (!emittedAny && e !is CrossOriginRedirect && attempt < StreamMaxAttempts) {
                    logWarn("stream reset before any event; retrying", e)
                    delay(retryDelayMs)
                    continue
                }
                logWarn("stream interrupted", e)
                emit(StreamEvent.Error(networkErrorText(e), retryable = e !is CrossOriginRedirect))
                return@flow
            } finally {
                cancellationWatcher.cancel()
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
        url?.host == "api.deepseek.com" && url.encodedPath.trimEnd('/') == "/v1" ->
            url.newBuilder().encodedPath("/anthropic/v1/messages").build().toString()
        base.endsWith("/messages") -> base
        base.endsWith("/anthropic/v1") -> "$base/messages"
        base.endsWith("/anthropic") -> "$base/v1/messages"
        else -> "$base/anthropic/v1/messages"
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
