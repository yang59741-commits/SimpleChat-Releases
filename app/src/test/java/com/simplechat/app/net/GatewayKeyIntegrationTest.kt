package com.simplechat.app.net

import com.simplechat.app.data.GatewayKeyStrategy
import com.simplechat.app.net.GatewayKeyFixtures.Fixture
import com.simplechat.app.net.GatewayKeyFixtures.creds
import com.simplechat.app.net.anthropic.AnthropicApi
import com.simplechat.app.net.anthropic.AnthropicMessageParam
import com.simplechat.app.net.anthropic.AnthropicRequest
import com.simplechat.app.net.anthropic.AnthropicThinking
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GatewayKeyIntegrationTest {

    @Test
    fun `ChatApi end-to-end failover for OpenAI stream, Anthropic stream, fetchModelMetadata, and multi-tool affinity`() = runBlocking {
        val f = Fixture(initialTime = 100_000L)
        val json = ChatApi.defaultJson()

        // 1. OpenAI streamChat failover on 429 + Retry-After: 30
        run {
            val seenAuth = mutableListOf<String>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val auth = chain.request().header("Authorization").orEmpty()
                seenAuth += auth
                if (auth == "Bearer secret-a") {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(429)
                        .message("Too Many Requests")
                        .header("Retry-After", "30")
                        .body("""{"error":{"message":"slow down"}}""".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    val sse = """
                        data: {"choices":[{"delta":{"content":"hello from b"}}]}

                        data: {"choices":[{"delta":{},"finish_reason":"stop"}]}

                        data: [DONE]

                    """.trimIndent()
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(sse.toResponseBody("text/event-stream".toMediaType()))
                        .build()
                }
            }.build()
            val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json, f.pool)
            val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "openai-e2e", "ka" to "secret-a", "kb" to "secret-b")
            val events = api.streamChat(
                baseUrl = "https://relay.example.test/v1",
                apiKey = "secret-a",
                model = ModelInfo("gpt-4o", "GPT-4o"),
                messages = listOf(OutMessageDto("user", MessageContent.text("hi"))),
                thinkingEnabled = false,
                credentials = c,
            ).toList()

            assertEquals(listOf("Bearer secret-a", "Bearer secret-b"), seenAuth)
            assertEquals(listOf("hello from b"), events.filterIsInstance<StreamEvent.Content>().map { it.text })
            assertTrue(events.none { it is StreamEvent.Error })
            assertEquals(
                100_000L + 30_000L,
                f.pool.healthFlow.value["openai-e2e"]?.get("ka")?.cooldownUntilEpochMs,
            )
        }

        // 2. Anthropic streamMessage failover on 401
        run {
            val seenAuth = mutableListOf<String>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val auth = chain.request().header("x-api-key").orEmpty()
                seenAuth += auth
                assertNull(chain.request().header("Authorization"))
                if (auth == "anth-a") {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(401)
                        .message("Unauthorized")
                        .body("""{"error":{"message":"invalid key"}}""".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    val sse = listOf(
                        """data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                        """data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"claude ok"}}""",
                        """data: {"type":"content_block_stop","index":0}""",
                        """data: {"type":"message_delta","delta":{"stop_reason":"end_turn"}}""",
                        """data: {"type":"message_stop"}""",
                    ).joinToString("\n") + "\n"
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(sse.toResponseBody("text/event-stream".toMediaType()))
                        .build()
                }
            }.build()
            val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json, f.pool)
            val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "anth-e2e", "ka" to "anth-a", "kb" to "anth-b")
            val events = api.streamMessage(
                baseUrl = "https://relay.example.test",
                apiKey = "anth-a",
                request = AnthropicRequest(
                    model = "claude-sonnet-4-5",
                    system = "sys",
                    messages = listOf(AnthropicMessageParam(AnthropicMessageParam.RoleUser, MessageContent.text("hi"))),
                    thinking = AnthropicThinking.Disabled,
                    maxTokens = 256,
                ),
                credentials = c,
            ).toList()

            assertEquals(listOf("anth-a", "anth-b"), seenAuth)
            assertEquals(listOf("claude ok"), events.filterIsInstance<StreamEvent.TextDelta>().map { it.text })
            assertTrue(events.none { it is StreamEvent.Error })
        }

        // 3. fetchModelMetadata(credentials) rotates while fetchModelMetadata(apiKey) stays direct single-key
        run {
            val seenAuth = mutableListOf<String>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val auth = chain.request().header("Authorization").orEmpty()
                seenAuth += auth
                if (auth == "Bearer bad-key") {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(401)
                        .message("Unauthorized")
                        .body("""{"error":{"message":"bad key"}}""".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""{"data":[{"id":"m1"}]}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }.build()
            val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json, f.pool)
            // Direct single-key test does NOT failover
            val single = api.fetchModelMetadata("https://relay.example.test/v1", "bad-key")
            assertTrue(single.isFailure)
            assertEquals(401, (single.exceptionOrNull() as GatewayHttpException).code)
            assertEquals(listOf("Bearer bad-key"), seenAuth)

            // Pool-backed fetch rotates from bad-key to good-key
            seenAuth.clear()
            val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "models-e2e", "k1" to "bad-key", "k2" to "good-key")
            val pooled = api.fetchModelMetadata("https://relay.example.test/v1", c).getOrThrow()
            assertEquals(listOf("m1"), pooled.map { it.id })
            assertEquals(listOf("Bearer bad-key", "Bearer good-key"), seenAuth)
        }

        // 4. Multi-tool SearchChatStream keeps session affinity (preferredKeyId) even under ROUND_ROBIN
        run {
            val seenAuth = mutableListOf<String>()
            var turn = 0
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                seenAuth += chain.request().header("Authorization").orEmpty()
                val sse = if (turn++ == 0) {
                    """
                        data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","function":{"name":"web_search","arguments":"{\"query\":\"kotlin\"}"}}]}}]}

                        data: {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}

                        data: [DONE]

                    """.trimIndent()
                } else {
                    """
                        data: {"choices":[{"delta":{"content":"final answer"}}]}

                        data: {"choices":[{"delta":{},"finish_reason":"stop"}]}

                        data: [DONE]

                    """.trimIndent()
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(sse.toResponseBody("text/event-stream".toMediaType()))
                    .build()
            }.build()
            val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json, f.pool)
            val c = creds(GatewayKeyStrategy.ROUND_ROBIN, "tool-rr", "k1" to "rr-1", "k2" to "rr-2")
            val events = api.streamChat(
                baseUrl = "https://relay.example.test/v1",
                apiKey = "rr-1",
                model = ModelInfo("gpt-4o", "GPT-4o"),
                messages = listOf(OutMessageDto("user", MessageContent.text("search kotlin"))),
                thinkingEnabled = false,
                search = { listOf(WebSource("https://kotlinlang.org", "Kotlin", "Kotlin lang")) },
                credentials = c,
            ).toList()
            // Both tool-call turn and final answer turn stay pinned to rr-1!
            assertEquals(listOf("Bearer rr-1", "Bearer rr-1"), seenAuth)
            assertEquals(listOf("final answer"), events.filterIsInstance<StreamEvent.Content>().map { it.text })
        }

        // 5. OpenAI 404 with JSON error.code=ModelNotOpen (not in error.message) still rotates via rawBody
        run {
            val seenAuth = mutableListOf<String>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val auth = chain.request().header("Authorization").orEmpty()
                seenAuth += auth
                if (auth == "Bearer k-unopened") {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("""{"error":{"code":"ModelNotOpen","message":"resource unavailable"}}""".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    val sse = """
                        data: {"choices":[{"delta":{"content":"opened ok"}}]}

                        data: {"choices":[{"delta":{},"finish_reason":"stop"}]}

                        data: [DONE]

                    """.trimIndent()
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(sse.toResponseBody("text/event-stream".toMediaType()))
                        .build()
                }
            }.build()
            val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json, f.pool)
            val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "mno-e2e", "k1" to "k-unopened", "k2" to "k-opened")
            val events = api.streamChat(
                baseUrl = "https://relay.example.test/v1",
                apiKey = "k-unopened",
                model = ModelInfo("doubao-pro", "Doubao"),
                messages = listOf(OutMessageDto("user", MessageContent.text("hi"))),
                thinkingEnabled = false,
                credentials = c,
            ).toList()
            assertEquals(listOf("Bearer k-unopened", "Bearer k-opened"), seenAuth)
            assertEquals(listOf("opened ok"), events.filterIsInstance<StreamEvent.Content>().map { it.text })
            assertEquals(
                GatewayKeyHealthStatus.COOLING_AUTH_OR_QUOTA,
                f.pool.healthFlow.value["mno-e2e"]?.get("k1")?.status,
            )
        }

        // 6. Multi-tool AnthropicMemoryStream keeps session affinity (preferredKeyId) even under ROUND_ROBIN
        run {
            val seenAuth = mutableListOf<String>()
            var turn = 0
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                seenAuth += chain.request().header("x-api-key").orEmpty()
                assertNull(chain.request().header("Authorization"))
                val sse = if (turn++ == 0) {
                    listOf(
                        """data: {"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"tu_1","name":"read_memories","input":{}}}""",
                        """data: {"type":"content_block_stop","index":0}""",
                        """data: {"type":"message_delta","delta":{"stop_reason":"tool_use"}}""",
                        """data: {"type":"message_stop"}""",
                    ).joinToString("\n") + "\n"
                } else {
                    listOf(
                        """data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                        """data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"memory ok"}}""",
                        """data: {"type":"content_block_stop","index":0}""",
                        """data: {"type":"message_delta","delta":{"stop_reason":"end_turn"}}""",
                        """data: {"type":"message_stop"}""",
                    ).joinToString("\n") + "\n"
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(sse.toResponseBody("text/event-stream".toMediaType()))
                    .build()
            }.build()
            val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json, f.pool)
            val c = creds(GatewayKeyStrategy.ROUND_ROBIN, "anth-tool-rr", "k1" to "arr-1", "k2" to "arr-2")
            val memoryTools = object : MemoryTools {
                override val policy: String = "policy"
                override val definitions: List<ToolDto> = listOf(
                    ToolDto(
                        function = buildJsonObject {
                            put("name", "read_memories")
                            put("description", "read")
                            put("parameters", buildJsonObject { put("type", "object") })
                        },
                    ),
                )
                override suspend fun execute(name: String, arguments: String): String = """{"status":"ok"}"""
            }
            val events = api.streamMessage(
                baseUrl = "https://relay.example.test",
                apiKey = "arr-1",
                request = AnthropicRequest(
                    model = "claude-sonnet-4-5",
                    system = "sys",
                    messages = listOf(AnthropicMessageParam(AnthropicMessageParam.RoleUser, MessageContent.text("remember"))),
                    thinking = AnthropicThinking.Disabled,
                    maxTokens = 256,
                ),
                memoryTools = memoryTools,
                credentials = c,
            ).toList()
            assertEquals(listOf("arr-1", "arr-1"), seenAuth)
            assertEquals(listOf("memory ok"), events.filterIsInstance<StreamEvent.TextDelta>().map { it.text })
        }
    }
}
