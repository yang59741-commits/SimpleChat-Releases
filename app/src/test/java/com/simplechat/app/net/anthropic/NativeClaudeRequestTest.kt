package com.simplechat.app.net.anthropic

import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.ChatApi
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.modelsUrl
import com.simplechat.app.net.streamPlainText
import com.simplechat.app.ui.chat.MessageRole
import com.simplechat.app.ui.chat.UiMessage
import com.simplechat.app.ui.chat.buildAnthropicRequest
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeClaudeRequestTest {
    private val json = ChatApi.defaultJson()
    private val native = AnthropicRequest(
        model = "claude-sonnet-4-6",
        system = "system ".repeat(200),
        messages = listOf(AnthropicMessageParam("user", JsonPrimitive("question"))),
        thinking = AnthropicThinking.Enabled,
        promptCaching = true,
    )

    @Test
    fun `all official Messages URL forms select the native protocol`() {
        for (path in listOf("", "/", "/v1", "/v1/", "/v1/messages", "/v1/messages/")) {
            val url = "https://api.anthropic.com$path"
            assertTrue(isNativeClaudeEndpoint(url))
            assertEquals("https://api.anthropic.com/v1/messages", anthropicMessagesUrl(url))
            assertEquals("https://api.anthropic.com/v1/models", modelsUrl(url))
            assertEquals(ApiStyle.ANTHROPIC, ApiStyle.resolve(ProviderKind.CUSTOM, "AUTO", url))
            assertEquals(ApiStyle.OPENAI, ApiStyle.resolve(ProviderKind.CUSTOM, "OPENAI", url))
        }
        assertFalse(isNativeClaudeEndpoint("https://api.anthropic.com.example.test/v1"))
        for (base in listOf("https://gateway.test", "https://gateway.test/v1", "https://gateway.test/v1/messages")) {
            assertEquals("https://gateway.test/v1/messages", anthropicMessagesUrl(base))
            assertEquals("https://gateway.test/v1/models", modelsUrl(base, ApiStyle.ANTHROPIC))
        }
        assertEquals("https://api.deepseek.com/models", modelsUrl("https://api.deepseek.com/anthropic/v1/messages"))
    }

    @Test
    fun `native stream sends standard authentication caching and valid client and search tools`() = runBlocking {
        var sent: Request? = null
        var payload: JsonObject? = null
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            sent = req
            val buffer = Buffer()
            req.body!!.writeTo(buffer)
            payload = json.parseToJsonElement(buffer.readUtf8()).jsonObject
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body("data: {\"type\":\"message_stop\"}\n\n".toResponseBody("text/event-stream".toMediaType())).build()
        }.build()
        val req = native.copy(
            system = native.system + "changing tool instructions",
            title = AnthropicTitle(),
            tools = listOf(AnthropicTool.ReadUrl, AnthropicTool.WebSearch,
                AnthropicTool(name = "notes", inputSchema = json.parseToJsonElement("""{"type":"object"}"""))),
        )
        val api = AnthropicApi(client, json)
        api.streamMessage(anthropicMessagesUrl("https://api.anthropic.com"), "fixture", req).toList()
        val officialPayload = payload!!
        api.streamMessage(anthropicMessagesUrl("https://gateway.test/v1"), "fixture", req).toList()
        assertEquals("/v1/messages", sent!!.url.encodedPath)
        assertEquals(officialPayload, payload)
        assertEquals("fixture", sent!!.header("x-api-key"))
        assertEquals("2023-06-01", sent!!.header("anthropic-version"))
        assertNull(sent!!.header("Authorization"))
        val body = payload!!
        assertFalse("title" in body || "safety_check" in body)
        assertEquals("16384", body.getValue("max_tokens").jsonPrimitive.content)
        assertEquals("adaptive", body.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
        val sys = body.getValue("system").jsonArray
        assertTrue("cache_control" in sys[0].jsonObject)
        assertFalse("cache_control" in sys[1].jsonObject)
        val tools = body.getValue("tools").jsonArray.map { it.jsonObject }
        assertEquals(listOf("web_search", "notes"), tools.map { it.getValue("name").jsonPrimitive.content })
        assertEquals("web_search_20250305", tools.first().getValue("type").jsonPrimitive.content)
        assertTrue("input_schema" in tools.last())
        assertFalse("cache_control" in tools.first())
        assertEquals("ephemeral", tools.last().getValue("cache_control").jsonObject.getValue("type").jsonPrimitive.content)
    }

    @Test
    fun `model discovery uses standard gateway headers and the DeepSeek models endpoint`() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            requests += req
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"data":[{"id":"example-model"}]}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
        for (url in listOf("https://gateway.test", "https://api.deepseek.com/anthropic/v1/messages")) {
            val result = api.fetchModelMetadata(url, "fixture", ApiStyle.ANTHROPIC).getOrThrow()
            assertEquals(listOf("example-model"), result.map { it.id })
        }
        assertEquals(listOf("/v1/models", "/models"), requests.map { it.url.encodedPath })
        assertEquals(listOf("fixture", null), requests.map { it.header("x-api-key") })
        assertEquals(listOf(null, "Bearer fixture"), requests.map { it.header("Authorization") })
    }

    @Test
    fun `native non-thinking defaults to 8192 max_tokens`() {
        val body = json.parseToJsonElement(
            native.copy(thinking = AnthropicThinking.Disabled, maxTokens = null).toWireJson(json, nativeClaude = true),
        ).jsonObject
        assertEquals("8192", body.getValue("max_tokens").jsonPrimitive.content)
        assertFalse("thinking" in body)
    }

    @Test
    fun `automatic max tokens follows gateway limits and stays omitted for DeepSeek`() = runBlocking {
        val payloads = mutableListOf<JsonObject>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val buffer = Buffer()
            req.body!!.writeTo(buffer)
            payloads += json.parseToJsonElement(buffer.readUtf8()).jsonObject
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body("data: {\"type\":\"message_stop\"}\n\n".toResponseBody("text/event-stream".toMediaType())).build()
        }.build()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
        for ((url, id) in listOf(
            "https://gateway.test" to "claude-gateway",
            "https://api.anthropic.com" to "native-alias",
            "https://api.deepseek.com" to "deepseek-flash",
        )) {
            val model = ModelInfo(id, contextWindow = 32_000, maxOutputTokens = 4_096, isKnownWindow = true)
            api.streamPlainText(StoredSettings(baseUrl = url), model, "fixture", "system", "question",
                maxTokens = null, temperature = 0.3, protocol = ApiStyle.ANTHROPIC).toList()
        }
        assertEquals(listOf("4096", "4096", null), payloads.map { it["max_tokens"]?.jsonPrimitive?.content })
    }

    @Test
    fun `official search resumes without any local tool configured`() = runBlocking {
        val requests = mutableListOf<JsonObject>()
        val block = """{"type":"server_tool_use","id":"srv","name":"web_search","input":{"query":"topic"}}"""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val buffer = Buffer()
            req.body!!.writeTo(buffer)
            requests += json.parseToJsonElement(buffer.readUtf8()).jsonObject
            val frames = buildList {
                if (requests.size == 1) {
                    add("""{"type":"content_block_start","index":0,"content_block":$block}""")
                    add("""{"type":"content_block_stop","index":0}""")
                }
                val reason = if (requests.size == 1) "pause_turn" else "end_turn"
                add("""{"type":"message_delta","delta":{"stop_reason":"$reason"}}""")
                add("""{"type":"message_stop"}""")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(frames.joinToString("\n\n") { "data: $it" }.toResponseBody("text/event-stream".toMediaType())).build()
        }.build()
        val events = AnthropicApi(client, json).streamMessage(anthropicMessagesUrl("https://api.anthropic.com"),
            "fixture", native.copy(tools = listOf(AnthropicTool.NativeWebSearch))).toList()
        assertEquals(2, requests.size)
        val resumed = requests.last().getValue("messages").jsonArray.last().jsonObject
        assertEquals(JsonPrimitive("assistant"), resumed["role"])
        assertEquals(json.parseToJsonElement(block), resumed.getValue("content").jsonArray.single())
        assertEquals(listOf("end_turn"), events.filterIsInstance<com.simplechat.app.net.StreamEvent.Stopped>().map { it.reason })
    }

    @Test
    fun `native reminders and continuation remain ordinary messages without legacy prefill`() {
        val user = UiMessage("u", MessageRole.USER, "question", model = null)
        val prefix = UiMessage("a", MessageRole.ASSISTANT, "partial answer", model = native.model)
        val req = buildAnthropicRequest(native.model, "", listOf(user), false, false, true, "time",
            prefix = prefix, nativeClaude = true, continuationInstruction = { "continue from here" })
        val body = json.parseToJsonElement(req.toWireJson(json)).jsonObject
        assertFalse("system" in body || "thinking" in body || "tools" in body)
        assertEquals(listOf("user", "assistant", "user"), req.messages.map { it.role })
        val firstBlocks = req.messages.first().content.jsonArray.map { it.jsonObject.getValue("text").jsonPrimitive.content }
        assertEquals(listOf("time", "question"), firstBlocks)
        assertEquals("continue from here", req.messages.last().content.jsonPrimitive.content)
    }

    @Test
    fun `multi-turn native request with latestReminder keeps cache breakpoint on prior assistant`() {
        val path = listOf(
            UiMessage("u1", MessageRole.USER, "first question", model = null),
            UiMessage("a1", MessageRole.ASSISTANT, "first answer", model = native.model),
            UiMessage("u2", MessageRole.USER, "second question", model = null),
        )
        val req = buildAnthropicRequest(
            model = native.model,
            systemPrompt = "system ".repeat(200),
            path = path,
            searchEnabled = true,
            thinkingEnabled = true,
            requestTitle = false,
            latestReminder = "2026-12-04, Friday, Hangzhou",
            promptCaching = true,
            nativeClaude = true,
        )
        // Never emits consecutive user messages
        assertEquals(listOf("user", "assistant", "user"), req.messages.map { it.role })
        val lastUserTexts = req.messages[2].content.jsonArray.map { it.jsonObject.getValue("text").jsonPrimitive.content }
        assertEquals(listOf("2026-12-04, Friday, Hangzhou", "second question"), lastUserTexts)

        val wire = json.parseToJsonElement(req.toWireJson(json)).jsonObject
        val wireMessages = wire.getValue("messages").jsonArray
        assertEquals(3, wireMessages.size)
        val assistantBlock = wireMessages[1].jsonObject.getValue("content").jsonArray.last().jsonObject
        assertEquals("ephemeral", assistantBlock.getValue("cache_control").jsonObject.getValue("type").jsonPrimitive.content)
        val currentUserBlocks = wireMessages[2].jsonObject.getValue("content").jsonArray
        assertTrue(currentUserBlocks.none { "cache_control" in it.jsonObject })
    }

    @Test
    fun `manual thinking budget respects the user output cap on older models`() {
        fun wire(limit: Int?) = json.parseToJsonElement(native.copy(model = "claude-haiku-4-5", maxTokens = limit)
            .toWireJson(json, nativeClaude = true)).jsonObject
        val defaultThinking = wire(null)
        assertEquals("16384", defaultThinking.getValue("max_tokens").jsonPrimitive.content)
        assertEquals("10240", defaultThinking.getValue("thinking").jsonObject.getValue("budget_tokens").jsonPrimitive.content)
        val medium = wire(8192)
        assertEquals("4096", medium.getValue("thinking").jsonObject.getValue("budget_tokens").jsonPrimitive.content)
        val limited = wire(1600)
        assertEquals("1600", limited.getValue("max_tokens").jsonPrimitive.content)
        assertEquals("1599", limited.getValue("thinking").jsonObject.getValue("budget_tokens").jsonPrimitive.content)
        assertFalse("thinking" in wire(500))
    }
}
