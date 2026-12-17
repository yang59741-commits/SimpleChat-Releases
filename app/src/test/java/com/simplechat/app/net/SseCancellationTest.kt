package com.simplechat.app.net

import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.anthropic.AnthropicApi
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SseCancellationTest {
    @Test fun `only clean text EOF finishes without a terminal event`() = runBlocking {
        val text = """data: {"choices":[{"delta":{"content":"answer"}}]}"""
        val tool = """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call","function":{"name":"lookup","arguments":"{"}}]}}]}"""
        val corrupt = """data: {"choices":["""
        for (tail in listOf("", tool, corrupt)) {
            var attempts = 0
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                attempts++
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body((text + "\n\n" + tail).toResponseBody("text/event-stream".toMediaType())).build()
            }.build()
            val events = SseClient(client, ChatApi.defaultJson()).stream("https://gateway.test/v1/chat/completions", "",
                ChatRequestDto("test", listOf(OutMessageDto("user", MessageContent.text("hi"))), true)).toList()
            assertEquals(listOf("answer"), events.filterIsInstance<StreamEvent.Content>().map { it.text })
            assertEquals(1, attempts)
            if (tail.isEmpty()) {
                assertTrue(events.last() is StreamEvent.Done)
                assertFalse(events.any { it is StreamEvent.Error })
            } else {
                assertTrue(events.last() is StreamEvent.Error)
                assertFalse(StreamEvent.Done in events)
            }
        }
    }

    @Test fun `strict plain text rejects bare EOF but accepts either OpenAI terminal signal`() = runBlocking {
        val text = """data: {"choices":[{"delta":{"content":"partial"}}]}"""
        val stop = """data: {"choices":[{"delta":{},"finish_reason":"stop"}]}"""
        val json = ChatApi.defaultJson()
        for (tail in listOf("", stop, "data: [DONE]")) {
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("$text\n\n$tail\n\n".toResponseBody("text/event-stream".toMediaType())).build()
            }.build()
            val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
            val events = api.streamPlainText(
                stored = StoredSettings(providerId = "CUSTOM", baseUrl = "https://gateway.test/v1", apiKey = "test"),
                model = ModelCatalog.find(ProviderKind.CUSTOM, "gpt-4o"),
                openCodeSessionId = "test",
                systemPrompt = "Condense",
                userPrompt = "Sample",
                maxTokens = null,
                temperature = 0.3,
                protocol = ApiStyle.OPENAI,
                requireTerminalEvent = true,
            ).toList()
            assertEquals(listOf("partial"), events.filterIsInstance<StreamEvent.Content>().map { it.text })
            assertEquals(tail.isEmpty(), events.any { it is StreamEvent.Error })
            assertEquals(tail.isNotEmpty(), StreamEvent.Done in events)
        }
    }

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
                        "data: {\"choices\":[{\"delta\":{\"content\":\"hello\"}}]}\n\n"
                    socket.getOutputStream().apply { write(payload.toByteArray()); flush() }
                    try { while (input.read() >= 0) Unit } catch (_: java.io.IOException) { }
                    disconnected.countDown()
                }
            } catch (_: java.io.IOException) { }
        }
        val job = launch {
            SseClient(OkHttpClient(), ChatApi.defaultJson()).stream(
                "http://127.0.0.1:${server.localPort}/chat/completions", "",
                ChatRequestDto("test", listOf(OutMessageDto("user", MessageContent.text("hi"))), true),
            ).collect { if (it is StreamEvent.Content) content.complete(Unit) }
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
