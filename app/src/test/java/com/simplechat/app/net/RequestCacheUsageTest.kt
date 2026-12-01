package com.simplechat.app.net

import com.simplechat.app.net.anthropic.AnthropicApi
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
import org.junit.Test

class RequestCacheUsageTest {
    private val url = "https://example.test/chat"

    private fun sseClient(vararg responses: List<String>): OkHttpClient {
        val remaining = responses.iterator()
        return OkHttpClient.Builder().addInterceptor { chain ->
            val body = remaining.next().joinToString("") { "data: $it\n\n" }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body(body.toResponseBody("text/event-stream".toMediaType())).build()
        }.build()
    }

    @Test fun openAiSearchReportsEachRequestIncludingMissingUsage() = runBlocking {
        val client = SseClient(sseClient(
            listOf(
                """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c","function":{"name":"web_search","arguments":"{\"query\":\"topic\"}"}}]},"finish_reason":"tool_calls"}]}""",
                """{"usage":{"prompt_tokens":96,"prompt_tokens_details":{"cached_tokens":0}}}""",
                """{"usage":{"prompt_tokens":100,"prompt_tokens_details":{"cached_tokens":0}}}""",
                "[DONE]",
            ),
            listOf("""{"choices":[{"delta":{"content":"answer"},"finish_reason":"stop"}]}""", "[DONE]"),
        ), ChatApi.defaultJson())
        val request = ChatRequestDto("model", emptyList(), true)
        val events = SearchChatStream(search = { emptyList() }, complete = {
            client.stream(url, "", it)
        }).stream(request).toList()
        assertEquals(listOf(StreamEvent.RequestCacheUsage(100, 0), StreamEvent.RequestCacheUsage()),
            events.filterIsInstance<StreamEvent.RequestCacheUsage>())
    }

    @Test fun anthropicMergesCumulativeFramesWithinEachToolRequest() = runBlocking {
        val client = sseClient(
            listOf(
                """{"type":"message_start","message":{"usage":{"input_tokens":8,"cache_creation_input_tokens":2,"cache_read_input_tokens":40}}}""",
                """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","name":"lookup","id":"c","input":{}}}""",
                """{"type":"content_block_stop","index":0}""",
                """{"type":"message_delta","delta":{"stop_reason":"tool_use"},"usage":{"input_tokens":10,"output_tokens":5}}""",
                """{"type":"message_stop"}""",
            ),
            listOf(
                """{"type":"message_start","message":{"usage":{"input_tokens":20}}}""",
                """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":8}}""",
                """{"type":"message_stop"}""",
            ),
        )
        val tools = object : MemoryTools {
            override val policy = ""
            override val definitions = listOf(ToolDto(function = buildJsonObject { put("name", "lookup") }))
            override suspend fun execute(name: String, arguments: String) = "found"
        }
        val events = AnthropicApi(client, ChatApi.defaultJson()).streamMessage(
            url, "", AnthropicRequest("model", "", emptyList(), AnthropicThinking.Disabled), memoryTools = tools,
        ).toList()
        assertEquals(listOf(StreamEvent.RequestCacheUsage(52, 40), StreamEvent.RequestCacheUsage(20, null)),
            events.filterIsInstance<StreamEvent.RequestCacheUsage>())
    }
}
