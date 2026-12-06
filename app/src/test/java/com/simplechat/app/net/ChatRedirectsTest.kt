package com.simplechat.app.net

import com.simplechat.app.net.anthropic.AnthropicApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ChatRedirectsTest {
    @Test fun `SSE binds OpenCode installation headers and leaves ordinary Bearer requests alone`() = runBlocking {
        val sent = mutableListOf<Request>()
        val client = fixtureClient(sent, "text/event-stream", "data: [DONE]\n\n")
        val sse = SseClient(client, ChatApi.defaultJson())
        val request = ChatRequestDto("model", listOf(OutMessageDto("user", MessageContent.text("hello"))), true)
        sse.stream("https://opencode.ai/zen/go/v1/chat/completions", "fixture", request,
            ProviderKind.OPENCODE_GO.headersFor("test-installation")).toList()
        sse.stream("https://relay.example.test/v1/chat/completions", "fixture", request).toList()

        assertEquals("test-installation", sent[0].header("x-opencode-session"))
        assertEquals(1, client.withChatRedirectPolicy(sent[0]).networkInterceptors.size)
        assertEquals("Bearer fixture", sent[1].header("Authorization"))
        assertSame(client, client.withChatRedirectPolicy(sent[1]))
    }

    @Test fun `model discovery binds the Claude key while preserving the relay policy`() = runBlocking {
        val sent = mutableListOf<Request>()
        val client = fixtureClient(sent, "application/json", """{"data":[{"id":"model"}]}""")
        val json = ChatApi.defaultJson()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
        assertEquals(listOf("model"), api.fetchModels("https://api.anthropic.com/v1", "fixture").getOrThrow())
        assertEquals(listOf("model"), api.fetchModels("https://relay.example.test/v1", "fixture").getOrThrow())

        assertEquals("fixture", sent[0].header("x-api-key"))
        assertEquals(1, client.withChatRedirectPolicy(sent[0]).networkInterceptors.size)
        assertEquals("Bearer fixture", sent[1].header("Authorization"))
        assertSame(client, client.withChatRedirectPolicy(sent[1]))
    }

    private fun fixtureClient(sent: MutableList<Request>, type: String, body: String) =
        OkHttpClient.Builder().addInterceptor { chain ->
            sent += chain.request()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("fixture").body(body.toResponseBody(type.toMediaType())).build()
        }.build()
}
