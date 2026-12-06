package com.simplechat.app.media

import androidx.annotation.StringRes
import com.simplechat.app.R
import com.simplechat.app.net.NetworkRouting
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/**
 * 豆包 Seeduplex 实时语音 WebSocket 传输层。
 *
 * - 固定连接 `wss://openspeech.bytedance.com/api/v3/duplex/realtime/dialogue`；
 * - 走 `NetworkRouting.client(baseClient, "tts")`，与普通聊天朗读保持同一路由策略；
 * - 不启用 OkHttp 主动 WebSocket ping（避免上游不回复 Pong 触发误断流）；
 * - 上行音频帧发送前检查写队列积压，拥塞时直接丢弃旧包，避免恢复后积压音频突喷。
 */
internal class DoubaoRealtimeTransport(
    private val endpoint: String = DoubaoRealtimeProtocol.URL,
    private val clientFactory: (OkHttpClient) -> WebSocket.Factory = { NetworkRouting.client(it, "tts") },
    private val endTimeoutMs: Long = 3_000,
) {
    interface Listener {
        fun onMessage(text: String)
        fun onClosed(clean: Boolean)
        fun onFailure(@StringRes messageRes: Int)
    }

    private val baseClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val closeScope = CoroutineScope(Dispatchers.Default)
    private var current: Connection? = null

    @Synchronized
    fun connect(apiKey: String, sessionCreateJson: String, listener: Listener) {
        close(immediate = true)
        val request = Request.Builder()
            .url(endpoint)
            .header("X-Api-Key", apiKey.trim())
            .build()
        val client = clientFactory(baseClient)
        val connection = Connection(sessionCreateJson, listener)
        current = connection
        connection.socket = client.newWebSocket(request, connection)
    }

    private inner class Connection(
        private val createMessage: String,
        val events: Listener,
    ) : WebSocketListener() {
        var socket: WebSocket? = null
        var createSent = false
        var endTimeout: Job? = null

        override fun onOpen(webSocket: WebSocket, response: Response) {
            val sendFailed = synchronized(this@DoubaoRealtimeTransport) {
                if (current !== this) return
                createSent = webSocket.send(createMessage)
                !createSent
            }
            if (sendFailed) events.onFailure(R.string.voicechat_err_send)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            synchronized(this@DoubaoRealtimeTransport) {
                if (current !== this) {
                    if (endTimeout != null && isSessionClosed(text)) {
                        stopWaiting()
                        webSocket.close(1000, "done")
                    }
                    return
                }
            }
            events.onMessage(text)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            synchronized(this@DoubaoRealtimeTransport) { if (current !== this) return }
            events.onFailure(R.string.voicechat_err_protocol)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            synchronized(this@DoubaoRealtimeTransport) {
                stopWaiting()
                webSocket.close(1000, null)
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (finish()) events.onClosed(clean = code == 1000)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (finish()) {
                val error = when (response?.code) {
                    401, 403 -> R.string.voicechat_err_auth
                    else -> R.string.voicechat_err_connect
                }
                events.onFailure(error)
            }
        }

        private fun finish(): Boolean = synchronized(this@DoubaoRealtimeTransport) {
            stopWaiting()
            if (current !== this) return false
            current = null
            true
        }

        fun stopWaiting() {
            endTimeout?.cancel()
            endTimeout = null
        }
    }

    /** 发送 640 字节（20ms）16kHz PCM 分片；队列积压时直接丢弃避免延迟堆积。 */
    @Synchronized
    fun sendAudio(pcm: ByteArray): Boolean {
        val ws = current?.takeIf { it.createSent }?.socket ?: return false
        if (ws.queueSize() >= MAX_OUTBOUND_QUEUE_BYTES) return true
        return ws.send(DoubaoRealtimeProtocol.buildAudioAppendJson(pcm))
    }

    @Synchronized
    fun sendControl(control: RealtimeControl): Boolean {
        val ws = current?.takeIf { it.createSent }?.socket ?: return false
        return ws.send(DoubaoRealtimeProtocol.buildControlJson(control))
    }

    @Synchronized
    fun sendRawJson(payload: String): Boolean {
        val ws = current?.takeIf { it.createSent }?.socket ?: return false
        return ws.send(payload)
    }

    /** 等待当前连接的结束回执；页面可以立即销毁，也可以在此期间开始下一通电话。 */
    @Synchronized
    fun requestGracefulEnd() {
        val ending = current ?: return
        current = null
        val ws = ending.socket ?: return
        if (!ending.createSent || !ws.send(DoubaoRealtimeProtocol.buildControlJson(RealtimeControl.END))) {
            ws.cancel()
            return
        }
        ending.endTimeout = closeScope.launch {
            delay(endTimeoutMs)
            synchronized(this@DoubaoRealtimeTransport) {
                if (ending.endTimeout != null) {
                    ending.endTimeout = null
                    ws.cancel()
                }
            }
        }
    }

    @Synchronized
    fun close(immediate: Boolean = false) {
        val connection = current ?: return
        current = null
        val ws = connection.socket ?: return
        if (immediate) ws.cancel() else ws.close(1000, "done")
    }

    private fun isSessionClosed(text: String): Boolean {
        if (text.length > DoubaoRealtimeProtocol.MAX_MESSAGE_BYTES) return false
        val event = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }
        return (event?.get("type") as? JsonPrimitive)?.content == "session.closed"
    }

    companion object {
        /** 约 16 包（320ms）上行缓冲上限，对齐英语阅读前端 6400 字节二进制背压策略。 */
        private const val MAX_OUTBOUND_QUEUE_BYTES = 16_384L
    }
}
