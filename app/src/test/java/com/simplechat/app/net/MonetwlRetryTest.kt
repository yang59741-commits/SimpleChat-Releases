package com.simplechat.app.net

import com.simplechat.app.data.GatewayKeyEntry
import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.net.anthropic.AnthropicApi
import com.simplechat.app.net.anthropic.AnthropicRequest
import com.simplechat.app.net.anthropic.AnthropicThinking
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.util.Collections
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class MonetwlRetryTest {
    private val profile = ProviderProfile(
        "test", "猫猫站", "CUSTOM", "https://relay.invalid/sec/v1", "test", "",
        apiKeys = listOf("a", "b", "c").map { GatewayKeyEntry(it, key = it) },
    )

    private fun api(client: OkHttpClient, pool: GatewayKeyPool): ChatApi {
        val json = ChatApi.defaultJson()
        return ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json, pool)
    }

    private fun ChatApi.events(anthropic: Boolean, target: ProviderProfile = profile) =
        if (anthropic) streamMessage(
            target.baseUrl, "", AnthropicRequest("test", "test", emptyList(), AnthropicThinking.Disabled),
            credentials = target.credentials(), progress = ChatStreamProgress(),
        ) else streamChat(
            target.baseUrl, "", ModelInfo("test"), emptyList(), false,
            credentials = target.credentials(), progress = ChatStreamProgress(),
        )

    @Test fun `chat retries recognize only a configured profile or direct host without changing model defaults`() {
        val renamed = profile.copy(name = "My relay")
        assertFalse(renamed.credentials().retryFirstKeyOnly)
        assertTrue(renamed.copy(baseUrl = "https://monetwl.com/v1").credentials().retryFirstKeyOnly)
        val relay = renamed.copy(baseUrl = "https://relay.example.test/sec/v1")
        assertFalse(relay.credentials().retryFirstKeyOnly)
        assertFalse(relay.effectiveOffThinkingAsLow)
    }

    @Test fun `disconnects and server responses share one retry on the first key in both protocols`() = runBlocking {
        for (anthropic in listOf(false, true)) {
            val used = mutableListOf<String>()
            val pool = GatewayKeyPool(pause = {})
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                used += request.header("x-api-key") ?: requireNotNull(request.header("Authorization")).removePrefix("Bearer ")
                if (used.size == 1 || used.last() == "b") throw IOException("reset")
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(502).message("gateway")
                    .body("{}".toResponseBody()).build()
            }.build()
            val result = api(client, pool).events(anthropic).toList()
            assertEquals(listOf("a", "a", "b", "c"), used)
            assertEquals(2, result.count { it == StreamEvent.KeyRotated })
            assertEquals(502, result.filterIsInstance<StreamEvent.Error>().single().code)
            assertNull(pool.healthFlow.value["test"]?.get("b"))
        }
    }

    @Test fun `429 skips the limited key and next request may retry its first available key`() = runBlocking {
        val used = mutableListOf<String>()
        val pool = GatewayKeyPool(pause = {})
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            used += requireNotNull(request.header("Authorization")).removePrefix("Bearer ")
            val code = when (used.size) { 1 -> 429; 3 -> 503; else -> 200 }
            val body = if (code == 200) "data: [DONE]\n\n" else "{}"
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("test")
                .body(body.toResponseBody()).build()
        }.build()
        val api = api(client, pool)
        repeat(2) { assertEquals(StreamEvent.Done, api.events(false).toList().last()) }
        assertEquals(listOf("a", "b", "b", "b"), used)
        assertEquals(GatewayKeyHealthStatus.COOLING_RATE_LIMIT, pool.healthFlow.value["test"]?.get("a")?.status)
    }

    @Test fun `503 Retry-After zero does not multiply actual HTTP posts inside OkHttp`() = runBlocking {
        val requests = Collections.synchronizedList(mutableListOf<String>())
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.use {
                    it.requestBody.readBytes()
                    requests += it.requestHeaders.getFirst("Authorization")
                    it.responseHeaders.add("Retry-After", "0")
                    it.sendResponseHeaders(503, -1)
                }
            }
            start()
        }
        val client = ChatApi.defaultClient()
        try {
            val target = profile.copy(baseUrl = "http://127.0.0.1:${server.address.port}/v1")
            val chat = api(client, GatewayKeyPool(pause = {}))
            val events = withTimeout(10_000) { chat.events(false, target).toList() }
            assertEquals(503, events.filterIsInstance<StreamEvent.Error>().single().code)
            val cooling = chat.events(false, target).toList().single() as StreamEvent.Error
            assertEquals(429, cooling.code)
            assertEquals(listOf("Bearer a", "Bearer a", "Bearer b", "Bearer c"), requests)
        } finally {
            server.stop(0)
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdownNow()
        }
    }
}
