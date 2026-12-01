package com.simplechat.app.net.anthropic

import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.StreamEvent

import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Test

class AnthropicCancellationTest {
    @Test fun `cancellation closes a socket blocked waiting for the next SSE line`() = runBlocking {
        val server = ServerSocket(0)
        val disconnected = CountDownLatch(1)
        val connected = CompletableDeferred<Socket>()
        val content = CompletableDeferred<Unit>()
        val worker = thread(isDaemon = true) {
            try {
                server.accept().use { socket ->
                    connected.complete(socket)
                    val input = socket.getInputStream().buffered()
                    fun line(): String = buildString {
                        while (true) {
                            val byte = input.read()
                            if (byte < 0 || byte == 10) break
                            if (byte != 13) append(byte.toChar())
                        }
                    }
                    var length = 0
                    while (true) {
                        val header = line()
                        if (header.isEmpty()) break
                        if (header.startsWith("Content-Length:", ignoreCase = true)) {
                            length = header.substringAfter(':').trim().toInt()
                        }
                    }
                    repeat(length) { input.read() }
                    val payload = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n" +
                        "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"hello\"}}\n\n"
                    socket.getOutputStream().apply { write(payload.toByteArray()); flush() }
                    try { while (input.read() >= 0) Unit } catch (_: java.io.IOException) { }
                    disconnected.countDown()
                }
            } catch (_: java.io.IOException) { }
        }
        val job = launch {
            AnthropicApi(OkHttpClient(), ChatApi.defaultJson()).streamMessage(
                "http://127.0.0.1:${server.localPort}/chat/completions", "",
                AnthropicRequest("test", "system", emptyList(), AnthropicThinking.Disabled),
            ).collect { if (it is StreamEvent.BlockStart) content.complete(Unit) }
        }
        try {
            withTimeout(5000) { content.await() }
            withTimeout(3000) { job.cancelAndJoin() }
            assertTrue("Cancellation did not close the network socket", disconnected.await(3, TimeUnit.SECONDS))
        } finally {
            job.cancel()
            if (connected.isCompleted) connected.await().close()
            server.close()
            worker.join(1000)
        }
    }
}

