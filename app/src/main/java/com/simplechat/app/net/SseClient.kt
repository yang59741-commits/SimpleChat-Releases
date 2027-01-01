package com.simplechat.app.net

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * OpenAI 兼容的 SSE 流式客户端。
 *
 * 设计要点：
 * - **不用 Retrofit**：直接 OkHttp + 手写行解析，少一层抽象、少一份反射。
 * - **取消瞬时生效**：独立挂起的取消观察协程在 finally 中 `call.cancel()`，
 *   取消时立刻断开 socket，阻塞中的 `readUtf8Line()` 会抛 IOException 而退出。
 *   这是「点停止立刻停」的关键（见设计文档 §5.5）。
 * - **解析逻辑外置**：行解析在 [SseLineParser] 里，每次请求独立统计用量。
 *
 * ### 断流自动重试（只在"一个字都没收到"时）
 *
 * 服务端偶尔会把流掐断（HTTP/2 `stream was reset: INTERNAL_ERROR`）。这种失败
 * 发生在**任何内容下发之前**时，重发一次是安全的：用户看到的是回答正常出现，
 * 而不是一条英文报错。
 *
 * 反过来，只要已经收到过任何事件就**绝不重发** —— 重发会让同一段回答出现两遍，
 * 那比让用户点一次「重试」更糟。
 */
class SseClient(
    private val client: OkHttpClient,
    private val json: Json,
) {

    fun stream(
        url: String,
        apiKey: String,
        request: ChatRequestDto,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Flow<StreamEvent> = streamAttempt(
        url = url,
        apiKey = apiKey,
        request = request,
        extraHeaders = extraHeaders,
        failureSink = null,
    )

    internal fun streamAttempt(
        url: String,
        apiKey: String,
        request: ChatRequestDto,
        extraHeaders: Map<String, String> = emptyMap(),
        uploads: ChatUploads? = null,
        failureSink: ((GatewayKeyPool.StreamAttemptFailure) -> Unit)? = null,
        requireTerminalEvent: Boolean = false,
        progress: ChatStreamProgress? = null,
        poolControlsRetry: Boolean = false,
    ): Flow<StreamEvent> = flow {
        val payload = json.encodeToString(ChatRequestDto.serializer(), request)
        val originals = uploads?.takeUnless { it.isEmpty }
        val hasUploads = originals != null
        val body = originals?.requestBody(payload, JSON_MEDIA_TYPE) ?: payload.toRequestBody(JSON_MEDIA_TYPE)

        val builder = Request.Builder()
            .url(url)
            .post(body)
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
        if (apiKey.isNotBlank()) {
            builder.header("Authorization", "Bearer $apiKey")
        }
        extraHeaders.forEach { (name, value) -> builder.header(name, value) }
        val httpRequest = builder.build()

        var attempt = 0
        var emittedAny = false
        while (true) {
            attempt++
            val parser = SseLineParser(json)
            val connection = ChatStreamAttempt(progress, poolControlsRetry)
            try {
                val transport = NetworkRouting.chatClient(client, httpRequest).withChatRedirectPolicy(httpRequest, protectAll = hasUploads)
                connection.start(transport, httpRequest).execute().use { response ->
                    connection.headers(response.code)
                    val source = response.body.source()
                    if (!response.isSuccessful) {
                        val raw = response.chatErrorBody(hasUploads)
                        // 已知状态码 → 一句人话；否则用服务端自己给的文案；再否则带状态码兜底
                        val serverMessage = parser.parseErrorMessage(raw)
                        val retryAfterMs = GatewayKeyPool.parseRetryAfterMs(response.header("Retry-After"))
                        runCatching {
                            android.util.Log.w(ChatStreamLogTag, "HTTP ${response.code}")
                        }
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

                    val reader = SseEventReader(parser)
                    var finished = false
                    var terminalReceived = false
                    var receivedText = false
                    var pendingTool = false
                    while (!finished) {
                        currentCoroutineContext().ensureActive()

                        val line = source.readUtf8Line()
                        if (line == null) finished = true
                        when (val result = reader.accept(line)) {
                            is SseLineParser.Result.Events -> {
                                result.events.forEach {
                                    if (it is StreamEvent.Content && it.text.isNotBlank()) receivedText = true
                                    if (it is StreamEvent.ToolCallDelta) pendingTool = true
                                    connection.onEvent(it)
                                    // Gateways commonly close immediately after an error, without [DONE].
                                    if (it is StreamEvent.Error) {
                                        emit(parser.requestCacheUsage)
                                        emit(it)
                                        return@use
                                    }
                                    emit(it)
                                    emittedAny = true
                                }
                                result.finishReason?.let {
                                    terminalReceived = true
                                    emit(StreamEvent.Stopped(it))
                                    emittedAny = true
                                }
                            }

                            SseLineParser.Result.Done -> {
                                terminalReceived = true
                                finished = true
                            }
                            SseLineParser.Result.Ignore -> Unit
                        }
                    }
                    // Cacheable results need an explicit finish reason or [DONE], even at a clean text boundary.
                    if (!terminalReceived && (requireTerminalEvent || !receivedText || pendingTool || parser.malformedTail)) {
                        throw IOException("SSE ended before a terminal event")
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
                    // 一个字都还没发出去 → 重发是安全的（不会出现两份内容）
                    runCatching { android.util.Log.w(ChatStreamLogTag, "stream reset before any event; retrying", e) }
                    delay(StreamRetryDelayMs)
                    continue
                }
                // 原始异常进日志（排查要用），界面拿到的是"连接被中断、请重试"这类人话
                runCatching { android.util.Log.w(ChatStreamLogTag, "stream interrupted", e) }
                val message = connection.errorText(e) { error ->
                    runCatching { error.networkText() }.getOrElse { error.message ?: "network error" }
                }
                val error = StreamEvent.Error(message, retryable = e !is CrossOriginRedirect)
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

/** 只记录状态码和网络异常，避免把服务端报文里的用户数据写入日志。 */
internal const val ChatStreamLogTag = "SimpleChat/Stream"

/** 断流重试次数上限（含首次请求）。 */
internal const val StreamMaxAttempts = 2

/** 断流重试前的等待：给上游一点恢复时间，又不至于让用户觉得卡住。 */
internal const val StreamRetryDelayMs = 600L
