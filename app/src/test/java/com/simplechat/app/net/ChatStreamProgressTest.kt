package com.simplechat.app.net

import com.simplechat.app.net.anthropic.AnthropicApi
import com.simplechat.app.net.anthropic.AnthropicMessageParam
import com.simplechat.app.net.anthropic.AnthropicRequest
import com.simplechat.app.net.anthropic.AnthropicThinking
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class ChatStreamProgressTest {
    private fun exchange(
        anthropic: Boolean = false,
        deadlineMs: Long = 800,
        respond: HttpExchange.(CountDownLatch) -> Unit,
        check: suspend (Flow<StreamEvent>, ChatStreamProgress, CompletableDeferred<Unit>) -> Unit,
    ) = runBlocking {
        val requests = AtomicInteger()
        val uploaded = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val workers = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = workers
            createContext("/") { exchange ->
                exchange.use {
                    requests.incrementAndGet()
                    it.requestBody.use { body -> body.readBytes() }
                    uploaded.complete(Unit)
                    it.respond(release)
                }
            }
            start()
        }
        val client = ChatApi.defaultClient()
        val json = ChatApi.defaultJson()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
        val url = "http://127.0.0.1:${server.address.port}/v1"
        val progress = ChatStreamProgress(firstResponseMs = deadlineMs)
        try {
            val events = if (anthropic) {
                val request = AnthropicRequest(
                    model = "claude-sonnet-4-6", system = "test",
                    messages = listOf(AnthropicMessageParam("user", JsonPrimitive("hi"))),
                    thinking = AnthropicThinking.Disabled,
                )
                api.streamMessage(url, "fixture", request, progress = progress)
            } else {
                api.streamChat(
                    url, "fixture", ModelInfo("test"),
                    listOf(OutMessageDto("user", MessageContent.text("hi"))),
                    thinkingEnabled = false, progress = progress,
                )
            }
            withTimeout(8_000) { check(events, progress, uploaded) }
            assertEquals(1, requests.get())
        } finally {
            release.countDown()
            server.stop(0)
            workers.shutdownNow()
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdownNow()
        }
    }

    private fun HttpExchange.startStream() {
        responseHeaders.add("Content-Type", "text/event-stream")
        sendResponseHeaders(200, 0)
    }

    private fun HttpExchange.send(data: String) {
        responseBody.write("data: $data\n\n".toByteArray())
        responseBody.flush()
    }

    @Test fun `waiting for HTTP headers expires without replaying the post`() = exchange(
        respond = { it.await(12, TimeUnit.SECONDS) },
    ) { events, progress, _ ->
        val error = events.toList().filterIsInstance<StreamEvent.Error>().single()
        assertTrue(error.message.contains("Timed out"))
        assertEquals(ChatStreamStage.WAITING, progress.stage)
    }

    @Test fun `Anthropic heartbeat and empty text block do not satisfy the deadline`() = exchange(
        anthropic = true,
        respond = {
            startStream()
            send("""{"type":"ping"}""")
            send("""{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""")
            it.await(12, TimeUnit.SECONDS)
        },
    ) { events, progress, _ ->
        val received = events.toList()
        assertTrue(received.any { it is StreamEvent.BlockStart })
        assertTrue(received.filterIsInstance<StreamEvent.Error>().single().message.contains("Timed out"))
        assertEquals(ChatStreamStage.WAITING, progress.stage)
    }

    @Test fun `content lifts the deadline for a slow second chunk`() = exchange(
        respond = {
            startStream()
            send("""{"choices":[{"delta":{"content":"a"}}]}""")
            Thread.sleep(1_200)
            send("""{"choices":[{"delta":{"content":"b"}}]}""")
            send("[DONE]")
        },
    ) { events, progress, _ ->
        val received = events.toList()
        assertEquals(listOf("a", "b"), received.filterIsInstance<StreamEvent.Content>().map { it.text })
        assertEquals(StreamEvent.Done, received.last())
        assertEquals(ChatStreamStage.RECEIVING, progress.stage)
    }

    @Test fun `user cancellation stops a pending call without a timeout error`() = exchange(
        deadlineMs = 30_000,
        respond = { it.await(12, TimeUnit.SECONDS) },
    ) { events, _, uploaded ->
        coroutineScope {
            val received = mutableListOf<StreamEvent>()
            val job = launch { events.toList(received) }
            uploaded.await()
            job.cancelAndJoin()
            assertTrue(received.isEmpty())
        }
    }

    @Test fun `OpenAI error followed by EOF preserves the original status and message`() = exchange(
        respond = {
            startStream()
            send("""{"error":{"message":"invalid option","code":400}}""")
        },
    ) { events, _, _ ->
        val received = events.toList()
        assertEquals(StreamEvent.Error("invalid option", 400), received.filterIsInstance<StreamEvent.Error>().single())
        assertFalse(received.contains(StreamEvent.Done))
    }
}
