package com.simplechat.app.net

import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.ProviderProfiles
import com.simplechat.app.net.anthropic.AnthropicApi
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.Collections
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class ProviderConnectionRoutingTest {
    private data class Received(val path: String, val authorization: String?, val body: String)

    @Test fun `selecting equal model ids switches model listing and stream address and bearer together`() = runBlocking {
        val received = List(2) { Collections.synchronizedList(mutableListOf<Received>()) }
        val servers = List(2) { index ->
            HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                createContext("/v1/") { exchange ->
                    val body = exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) }
                    received[index] += Received(exchange.requestURI.path, exchange.requestHeaders.getFirst("Authorization"), body)
                    val models = exchange.requestURI.path.endsWith("/models")
                    val payload = if (models) "{\"data\":[{\"id\":\"same-model\"}]}"
                    else "data: {\"choices\":[{\"delta\":{\"content\":\"reply-$index\"}}]}\n\ndata: [DONE]\n\n"
                    val bytes = payload.toByteArray(Charsets.UTF_8)
                    exchange.responseHeaders.add("Content-Type", if (models) "application/json" else "text/event-stream")
                    exchange.sendResponseHeaders(200, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                    exchange.close()
                }
                start()
            }
        }
        val client = ChatApi.defaultClient()
        val json = ChatApi.defaultJson()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
        try {
            val profiles = servers.mapIndexed { index, server ->
                ProviderProfile("profile-$index", "Provider $index", ProviderKind.CUSTOM.name,
                    "http://127.0.0.1:${server.address.port}/v1", "same-model", "key-$index")
            }
            var state = ProviderProfiles(profiles, profiles.first().id)
            withTimeout(10_000) {
                listOf(0, 1, 0).forEach { index ->
                    state = state.select(profiles[index].id, "same-model")
                    val active = state.active
                    assertEquals(listOf("same-model"), api.fetchModels(active.effectiveBaseUrl, active.apiKey).getOrThrow())
                    val events = api.streamChat(
                        active.effectiveBaseUrl, active.apiKey, ModelInfo(active.modelId),
                        listOf(OutMessageDto("user", MessageContent.text("hi"))), thinkingEnabled = false,
                    ).toList()
                    assertEquals("reply-$index", events.filterIsInstance<StreamEvent.Content>().joinToString("") { it.text })
                    assertTrue(events.any { it == StreamEvent.Done })
                    assertFalse(events.any { it is StreamEvent.Error })
                }
            }
            assertEquals(4, received[0].size)
            assertEquals(2, received[1].size)
            received.forEachIndexed { index, requests ->
                assertEquals(List(requests.size / 2) { listOf("/v1/models", "/v1/chat/completions") }.flatten(), requests.map { it.path })
                assertTrue(requests.all { it.authorization == "Bearer key-$index" })
                requests.filter { it.path.endsWith("/chat/completions") }.forEach {
                    assertEquals("same-model", json.parseToJsonElement(it.body).jsonObject.getValue("model").jsonPrimitive.content)
                }
            }
        } finally {
            servers.forEach { it.stop(0) }
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdownNow()
        }
    }
}
