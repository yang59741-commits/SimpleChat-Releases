package com.simplechat.app.net

import com.simplechat.app.R
import com.simplechat.app.data.Res
import java.io.IOException
import java.io.InterruptedIOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink

enum class ChatStreamStage { CONNECTING, WAITING, RECEIVING }

/** One interactive reply, including any transparent retries. Never stores URLs, headers or bodies. */
class ChatStreamProgress internal constructor(internal val firstResponseMs: Long = 90_000L) {
    @Volatile internal var stage: ChatStreamStage? = null
    @Volatile internal var httpCode: Int? = null
    private var startedAt: Long? = null

    internal fun connecting() {
        if (startedAt == null) startedAt = System.nanoTime()
        httpCode = null
        stage = ChatStreamStage.CONNECTING
    }

    internal fun failureText(message: String, code: Int?): String {
        val phase = when (stage) {
            ChatStreamStage.CONNECTING -> R.string.net_chat_connecting
            ChatStreamStage.WAITING -> R.string.net_chat_waiting
            ChatStreamStage.RECEIVING -> R.string.net_chat_receiving
            null -> return message
        }
        val elapsed = (System.nanoTime() - checkNotNull(startedAt)) / 1_000_000_000.0
        val status = when {
            httpCode != null -> "HTTP $httpCode"
            code != null -> Res.get(R.string.net_chat_stream_code, code)
            else -> null
        }
        val detail = Res.get(R.string.net_chat_elapsed, Res.get(phase), elapsed)
        return message + "\n" + listOfNotNull(status, detail).joinToString(" · ")
    }
}

/** One HTTP attempt. The deadline starts after upload and stops at the first meaningful SSE event. */
internal class ChatStreamAttempt(
    private val progress: ChatStreamProgress?,
    private val poolControlsRetry: Boolean,
) : EventListener() {
    private val startedAt = System.nanoTime()
    private val sent = CompletableDeferred<Unit>()
    private val received = CompletableDeferred<Unit>()
    @Volatile private var timedOut = false
    private var watcher: Job? = null

    init { progress?.connecting() }

    suspend fun start(client: OkHttpClient, request: Request): Call {
        val transport = if (progress == null) client else client.newBuilder().eventListener(this).build()
        // Only the pool may replay this POST. In particular, OkHttp can repeat a 503 with Retry-After: 0.
        val call = transport.newCall(if (poolControlsRetry) request.oneShotPost() else request)
        watcher = CoroutineScope(currentCoroutineContext()).launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try {
                if (progress != null) {
                    sent.await()
                    if (withTimeoutOrNull(progress.firstResponseMs) { received.await() } == null && !received.isCompleted) {
                        timedOut = true
                        return@launch
                    }
                }
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        return call
    }

    override fun requestBodyEnd(call: Call, byteCount: Long) = waiting()

    private fun waiting() {
        if (sent.complete(Unit)) progress?.stage = ChatStreamStage.WAITING
    }

    fun headers(code: Int) {
        waiting()
        if (code !in 200..299) progress?.httpCode = code
    }

    fun onEvent(event: StreamEvent) {
        if (received.isCompleted) return
        val meaningful = when (event) {
            is StreamEvent.Content -> event.text.isNotBlank()
            is StreamEvent.Reasoning -> event.text.isNotBlank()
            is StreamEvent.TextDelta -> event.text.isNotBlank()
            is StreamEvent.ThinkingDelta -> event.text.isNotBlank()
            is StreamEvent.BlockStart -> when (val block = event.block) {
                is ReplyBlock.Text -> block.text.isNotBlank()
                is ReplyBlock.Thinking -> block.thinking.isNotBlank()
                else -> true
            }
            is StreamEvent.ToolCallDelta, is StreamEvent.Error -> true
            else -> false
        }
        if (meaningful && received.complete(Unit)) progress?.stage = ChatStreamStage.RECEIVING
    }

    fun stop() { watcher?.cancel() }

    fun canRetry(error: IOException): Boolean =
        !timedOut && error !is InterruptedIOException && error !is CrossOriginRedirect &&
            error !is com.simplechat.app.data.AppTextIOException &&
            (System.nanoTime() - startedAt) / 1_000_000 < StreamRetryWindowMs

    fun errorText(error: IOException, networkMessage: (IOException) -> String): String =
        if (timedOut) runCatching { Res.get(R.string.net_chat_first_timeout) }
            .getOrDefault("Timed out waiting for the first reply.")
        else networkMessage(error)
}

internal fun Request.oneShotPost(): Request {
    val original = checkNotNull(body)
    return newBuilder().post(object : RequestBody() {
        override fun isOneShot() = true
        override fun contentType() = original.contentType()
        override fun contentLength() = original.contentLength()
        override fun writeTo(sink: BufferedSink) = original.writeTo(sink)
    }).build()
}
