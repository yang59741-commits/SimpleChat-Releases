package com.simplechat.app.net.anthropic

import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.headersFor
import com.simplechat.app.net.requireSameChatOrigin
import com.simplechat.app.net.StreamEvent
import com.simplechat.app.net.StreamMaxAttempts
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnthropicApiEofAndHeadersTest {

    private val json = ChatApi.defaultJson()
    private val sampleRequest = AnthropicRequest(
        model = "claude-sonnet-4-6",
        system = "system prompt",
        messages = listOf(AnthropicMessageParam("user", JsonPrimitive("hello"))),
        thinking = AnthropicThinking.Disabled,
    )

    private fun testApi(client: OkHttpClient): AnthropicApi = AnthropicApi(
        client = client,
        json = json,
        networkErrorText = { error -> error.message ?: "network error" },
        logWarn = { _, _ -> },
        retryDelayMs = 0L,
    )

    private fun sseResponse(request: Request, frames: List<String>): Response {
        val body = frames.joinToString("") { "data: $it\n\n" }
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(body.toResponseBody("text/event-stream".toMediaType()))
            .build()
    }

    private fun captureRequest(url: String, apiKey: String, headers: Map<String, String> = emptyMap()): Request = runBlocking {
        var sent: Request? = null
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            sent = chain.request()
            sseResponse(chain.request(), listOf("""{"type":"message_stop"}"""))
        }.build()

        testApi(client).streamMessage(url, apiKey, sampleRequest, headers).toList()
        requireNotNull(sent)
    }

    @Test
    fun `clean eof after a closed text block completes without another request`() = runBlocking {
        var requests = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests++
            sseResponse(chain.request(), listOf(
                """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"complete"}}""",
                """{"type":"content_block_stop","index":0}""",
            ))
        }.build()
        val events = testApi(client).streamMessage("https://relay.test/v1/messages", "fixture", sampleRequest).toList()
        assertEquals(1, requests)
        assertEquals(listOf("complete"), events.filterIsInstance<StreamEvent.TextDelta>().map { it.text })
        assertEquals(1, events.count { it == StreamEvent.Done })
        assertTrue(events.none { it is StreamEvent.Error })
    }

    @Test
    fun `premature eof after partial text emits error without done and does not retry`() = runBlocking {
        var attempts = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            attempts++
            sseResponse(
                chain.request(),
                listOf(
                    """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                    """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"partial answer"}}""",
                ),
            )
        }.build()

        val events = testApi(client).streamMessage(
            url = "https://relay.example.test/anthropic/v1/messages",
            apiKey = "test-key",
            request = sampleRequest,
        ).toList()

        assertEquals(1, attempts)
        assertEquals(listOf("partial answer"), events.filterIsInstance<StreamEvent.TextDelta>().map { it.text })
        val errors = events.filterIsInstance<StreamEvent.Error>()
        assertEquals(1, errors.size)
        assertTrue(errors.single().retryable)
        assertTrue(errors.single().message.contains("message_stop"))
        assertFalse(events.any { it == StreamEvent.Done })
    }

    @Test
    fun `premature eof before any event retries automatically and succeeds on second attempt`() = runBlocking {
        assertEquals(2, StreamMaxAttempts)
        var attempts = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            attempts++
            if (attempts == 1) {
                sseResponse(chain.request(), emptyList())
            } else {
                sseResponse(
                    chain.request(),
                    listOf(
                        """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                        """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"recovered"}}""",
                        """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}""",
                        """{"type":"message_stop"}""",
                    ),
                )
            }
        }.build()

        val events = testApi(client).streamMessage(
            url = "https://relay.example.test/anthropic/v1/messages",
            apiKey = "test-key",
            request = sampleRequest,
        ).toList()

        assertEquals(StreamMaxAttempts, attempts)
        assertEquals(listOf("recovered"), events.filterIsInstance<StreamEvent.TextDelta>().map { it.text })
        assertTrue(events.none { it is StreamEvent.Error })
        assertEquals(1, events.count { it == StreamEvent.Done })
    }

    @Test
    fun `premature eof on every attempt stops after StreamMaxAttempts and emits retryable error`() = runBlocking {
        var attempts = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            attempts++
            sseResponse(chain.request(), emptyList())
        }.build()

        val events = testApi(client).streamMessage(
            url = "https://relay.example.test/anthropic/v1/messages",
            apiKey = "test-key",
            request = sampleRequest,
        ).toList()

        assertEquals(StreamMaxAttempts, attempts)
        val errors = events.filterIsInstance<StreamEvent.Error>()
        assertEquals(1, errors.size)
        assertTrue(errors.single().retryable)
        assertFalse(events.any { it == StreamEvent.Done })
    }

    @Test
    fun `in stream sse error followed by eof emits only server error without spurious network error`() = runBlocking {
        var attempts = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            attempts++
            sseResponse(
                chain.request(),
                listOf(
                    """{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}""",
                ),
            )
        }.build()

        val events = testApi(client).streamMessage(
            url = "https://relay.example.test/anthropic/v1/messages",
            apiKey = "test-key",
            request = sampleRequest,
        ).toList()

        assertEquals(1, attempts)
        val errors = events.filterIsInstance<StreamEvent.Error>()
        assertEquals(1, errors.size)
        assertEquals("Overloaded", errors.single().message)
        assertEquals(529, errors.single().code)
        assertTrue(errors.single().retryable)
    }

    @Test
    fun `search retries a heartbeat-only stream and counts each HTTP attempt`() = runBlocking {
        var attempts = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            attempts++
            val frames = if (attempts == 1) listOf("""{"type":"ping"}""") else listOf(
                """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}""",
                """{"type":"message_stop"}""",
            )
            sseResponse(chain.request(), frames)
        }.build()
        val events = testApi(client).streamMessage("https://api.anthropic.com/v1/messages", "fixture",
            sampleRequest.copy(tools = listOf(AnthropicTool.NativeWebSearch))).toList()
        assertEquals(2, attempts)
        assertEquals(2, events.filterIsInstance<StreamEvent.RequestCacheUsage>().size)
        assertEquals(listOf("end_turn"), events.filterIsInstance<StreamEvent.Stopped>().map { it.reason })
        assertFalse(events.any { it is StreamEvent.Error })
    }

    @Test
    fun `an undisplayed client tool frame prevents retry after an incomplete stream`() = runBlocking {
        var attempts = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            attempts++
            sseResponse(chain.request(), listOf(
                """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"local","name":"notes","input":{}}}""",
            ))
        }.build()
        val events = testApi(client).streamMessage("https://api.anthropic.com/v1/messages", "fixture",
            sampleRequest.copy(tools = listOf(AnthropicTool.NativeWebSearch))).toList()
        assertEquals(1, attempts)
        assertEquals(1, events.filterIsInstance<StreamEvent.Error>().size)
        assertEquals(1, events.filterIsInstance<StreamEvent.RequestCacheUsage>().size)
    }

    @Test
    fun `server error ends the stream before any later data`() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            sseResponse(chain.request(), listOf(
                """{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}""",
                """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"extra"}}""",
            ))
        }.build()
        val events = testApi(client).streamMessage("https://relay.example.test/messages", "", sampleRequest).toList()
        assertEquals("Overloaded", events.filterIsInstance<StreamEvent.Error>().single().message)
        assertTrue(events.none { it is StreamEvent.TextDelta })
        assertEquals(1, events.filterIsInstance<StreamEvent.RequestCacheUsage>().size)
    }

    @Test
    fun `gateway redirects keep the entire request on its original origin`() {
        val origin = "https://relay.example.test/messages".toHttpUrl()
        requireSameChatOrigin("https://relay.example.test:443/v1/messages".toHttpUrl(), origin)
        for (other in listOf("https://other.example.test", "https://relay.example.test:444", "http://relay.example.test")) {
            assertTrue(runCatching { requireSameChatOrigin(other.toHttpUrl(), origin) }.exceptionOrNull()
                is java.net.ProtocolException)
        }
    }

    @Test
    fun `OpenCode retains its installation header and explicit authentication takes precedence`() {
        val headers = com.simplechat.app.net.ProviderKind.OPENCODE_GO.headersFor("fixture-session")
        val url = "https://opencode.ai/zen/go/v1/messages"
        val openCode = captureRequest(url, "fixture-key", headers)
        assertEquals("fixture-session", openCode.header("x-opencode-session"))
        assertEquals("Bearer fixture-key", openCode.header("Authorization"))
        assertNull(openCode.header("x-api-key"))
        val override = captureRequest("https://relay.example.test/messages", "unused",
            mapOf("X-API-KEY" to "explicit", "Anthropic-Version" to "custom"))
        assertEquals("explicit", override.header("x-api-key"))
        assertEquals("custom", override.header("anthropic-version"))
        assertNull(override.header("Authorization"))
        val bearer = captureRequest("https://api.anthropic.com/v1/messages", "unused",
            mapOf("AUTHORIZATION" to "Bearer explicit"))
        assertNull(bearer.header("x-api-key"))
        assertEquals("Bearer explicit", bearer.header("Authorization"))
    }

    @Test
    fun `third party messages gateway uses only x api key and version`() {
        val sent = captureRequest("https://relay.example.test/anthropic/v1/messages", "relay-key")

        assertNull(sent.header("Authorization"))
        assertEquals("relay-key", sent.header("x-api-key"))
        assertEquals("2023-06-01", sent.header("anthropic-version"))
    }

    @Test
    fun `deepseek endpoint receives bearer authorization and omits x api key`() {
        val sent = captureRequest("https://api.deepseek.com/anthropic/v1/messages", "deepseek-key")

        assertEquals("Bearer deepseek-key", sent.header("Authorization"))
        assertNull(sent.header("x-api-key"))
    }

    @Test
    fun `official claude endpoint receives x api key and anthropic version without authorization`() {
        val sent = captureRequest("https://api.anthropic.com/v1/messages", "claude-key")

        assertEquals("claude-key", sent.header("x-api-key"))
        assertEquals("2023-06-01", sent.header("anthropic-version"))
        assertNull(sent.header("Authorization"))
    }

    @Test
    fun `isDeepSeekAnthropicEndpoint distinguishes deepseek hosts from other endpoints`() {
        val positive = listOf(
            "https://api.deepseek.com/anthropic/v1/messages",
            "https://api.deepseek.com",
            "https://API.DEEPSEEK.COM/anthropic/v1/messages",
            "https://gateway.deepseek.com/anthropic/v1/messages",
            "  https://sub.api.deepseek.com/v1  ",
        )
        for (url in positive) {
            assertTrue("expected DeepSeek host for $url", isDeepSeekAnthropicEndpoint(url))
        }

        val negative = listOf(
            "https://api.anthropic.com/v1/messages",
            "https://relay.example.test/anthropic/v1/messages",
            "https://deepseek.com/anthropic/v1/messages",
            "https://api.deepseek.com.evil.test/anthropic/v1/messages",
            "https://fake-deepseek.com/anthropic/v1/messages",
            "not-a-url",
            "",
        )
        for (url in negative) {
            assertFalse("expected non-DeepSeek host for $url", isDeepSeekAnthropicEndpoint(url))
        }
    }
}
