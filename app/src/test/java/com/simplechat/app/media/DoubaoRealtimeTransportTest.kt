package com.simplechat.app.media

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DoubaoRealtimeTransportTest {
    private val factory = RecordingFactory()
    private val received = mutableListOf<String>()
    private val listener = object : DoubaoRealtimeTransport.Listener {
        override fun onMessage(text: String) { received += text }
        override fun onClosed(clean: Boolean) { received += "closed:$clean" }
        override fun onFailure(messageRes: Int) { received += "failed:$messageRes" }
    }

    private fun connect(transport: DoubaoRealtimeTransport): RecordingSocket {
        transport.connect("test", """{"type":"session.create"}""", listener)
        return factory.sockets.last()
    }

    @Test
    fun oldSessionWaitsForItsAcknowledgementAcrossReleaseAndReconnect() {
        val transport = DoubaoRealtimeTransport(clientFactory = { factory })
        val old = connect(transport)
        old.open()
        transport.requestGracefulEnd()
        transport.requestGracefulEnd()
        transport.close(immediate = true)
        assertFalse(transport.sendControl(RealtimeControl.COMMIT))
        assertFalse(transport.sendAudio(ByteArray(DoubaoRealtimeProtocol.INPUT_PACKET_BYTES)))
        assertEquals(listOf("session.create", "session.close"), old.sent)
        assertTrue(old.closes.isEmpty())

        val next = connect(transport)
        next.open()
        old.events.onMessage(old, """{"type":"response.text.delta","delta":"session.closed"}""")
        assertTrue(old.closes.isEmpty())
        old.events.onMessage(old, """{"type":"session.closed"}""")
        assertEquals(listOf(1000), old.closes)
        old.events.onClosed(old, 1000, "done")
        assertEquals(1L, old.cancelled.count)
        assertTrue(received.isEmpty())

        next.events.onMessage(next, "next session")
        assertEquals(listOf("next session"), received)
        assertTrue(transport.sendControl(RealtimeControl.COMMIT))
        assertEquals(listOf("session.create", "input_audio_buffer.commit"), next.sent)
        assertTrue(next.closes.isEmpty())
        transport.close(immediate = true)
    }

    @Test
    fun hangupBeforeOpenCancelsHandshakeWithoutSendingEndBeforeCreate() {
        val transport = DoubaoRealtimeTransport(clientFactory = { factory })
        val pending = connect(transport)
        transport.requestGracefulEnd()
        pending.open()
        assertTrue(pending.sent.isEmpty())
        assertEquals(0L, pending.cancelled.count)
        assertTrue(received.isEmpty())
    }

    @Test
    fun missingAcknowledgementCancelsOnlyTheExpiredConnection() {
        val transport = DoubaoRealtimeTransport(clientFactory = { factory }, endTimeoutMs = 50)
        val old = connect(transport)
        old.open()
        transport.requestGracefulEnd()
        val next = connect(transport)
        next.open()
        assertTrue(old.cancelled.await(5, TimeUnit.SECONDS))
        old.events.onFailure(old, IOException("cancelled"), null)
        assertTrue(received.isEmpty())
        assertTrue(transport.sendControl(RealtimeControl.PAUSE))
        assertEquals(1L, next.cancelled.count)
        transport.close(immediate = true)
    }

    @Test
    fun peerCanCloseBeforeSessionAcknowledgement() {
        val transport = DoubaoRealtimeTransport(clientFactory = { factory })
        val old = connect(transport)
        old.open()
        transport.requestGracefulEnd()
        old.events.onClosing(old, 1000, "finished")
        old.events.onClosed(old, 1000, "finished")
        assertEquals(listOf(1000), old.closes)
        assertTrue(received.isEmpty())
    }

    private class RecordingFactory : WebSocket.Factory {
        val sockets = mutableListOf<RecordingSocket>()
        override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket =
            RecordingSocket(request, listener).also { sockets += it }
    }

    private class RecordingSocket(
        private val handshake: Request,
        val events: WebSocketListener,
    ) : WebSocket {
        val sent = mutableListOf<String>()
        val closes = mutableListOf<Int>()
        val cancelled = CountDownLatch(1)

        fun open() {
            val response = Response.Builder().request(handshake).protocol(Protocol.HTTP_1_1)
                .code(101).message("Switching Protocols").build()
            events.onOpen(this, response)
        }

        override fun request() = handshake
        override fun queueSize() = 0L
        override fun send(text: String): Boolean {
            sent += Json.parseToJsonElement(text).jsonObject.getValue("type").jsonPrimitive.content
            return true
        }
        override fun send(bytes: ByteString): Boolean = error("Unexpected binary frame")
        override fun close(code: Int, reason: String?): Boolean {
            closes += code
            return true
        }
        override fun cancel() { cancelled.countDown() }
    }
}
