package com.simplechat.app.ui.chat

import com.simplechat.app.data.StoredSettings
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.HistoryToolRunner
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.StreamEvent
import com.simplechat.app.net.WebSearchApi
import com.simplechat.app.net.anthropic.AnthropicApi
import com.simplechat.app.net.combineClientTools
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class DeepSeekSearchTurnTest {
    @Test fun thinkingTurnWithOnlyAnOfficialKeyUsesClientSearchAndReturnsTheSource() = runBlocking {
        val settings = StoredSettings(apiKey = "fixture-chat", webSearch = true)
        val question = "最近有什么新闻"
        val requests = CopyOnWriteArrayList<Request>()
        // Capture both model turns and the independent search before DNS.
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            val body = if (request.url.encodedPath == "/v1/tools/search") {
                """{"results":[{"title":"当天简报","url":"https://source.test/report","summary":"新闻摘要样本"}]}"""
                    .toResponseBody("application/json".toMediaType())
            } else {
                val frames = if (requests.size == 1) listOf(
                    """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":"check","signature":"signed"}}""",
                    """{"type":"content_block_stop","index":0}""",
                    """{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"lookup","name":"web_search","input":{}}}""",
                    """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{\"query\":\"今日要闻\"}"}}""",
                    """{"type":"content_block_stop","index":1}""",
                    """{"type":"message_delta","delta":{"stop_reason":"tool_use"}}""",
                ) else listOf(
                    """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                    """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"简报 [1]"}}""",
                    """{"type":"content_block_stop","index":0}""",
                    """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}""",
                )
                (frames + """{"type":"message_stop"}""").joinToString("") { "data: $it\n\n" }
                    .toResponseBody("text/event-stream".toMediaType())
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body).build()
        }.build()
        val blocks = mutableListOf<ReplyBlock>()
        val web = prepareReplyWebSearch(
            settings.webSearch, false, true, false, question, { MediaConfig() },
            { config, query -> WebSearchApi(client).searchWithFallback(config, settings, query) },
            { blocks += it },
        )
        assertNotNull(web.clientTool)
        assertTrue(requests.isEmpty())
        val history = HistoryToolRunner({ error("Unexpected history lookup") }, null).asClientTools {}
        val request = buildAnthropicRequest(
            model = settings.modelId, systemPrompt = "system", path = listOf(UiMessage("u", MessageRole.USER, question)),
            searchEnabled = web.serverTool, thinkingEnabled = true, requestTitle = false, latestReminder = null,
        )
        val json = ChatApi.defaultJson()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
        val events = api.streamMessage(
            settings.baseUrl, settings.apiKey, request, memoryTools = combineClientTools(history, web.clientTool),
        ).toList()
        assertTrue(events.none { it is StreamEvent.Error })
        assertEquals("简报 [1]", events.filterIsInstance<StreamEvent.TextDelta>().single().text)
        val chatUrl = "https://api.deepseek.com/anthropic/v1/messages"
        assertEquals(listOf(chatUrl, "https://api.deepseek.com/v1/tools/search", chatUrl), requests.map { it.url.toString() })
        fun Request.payload() = Json.parseToJsonElement(Buffer().also { body!!.writeTo(it) }.readUtf8()).jsonObject
        val first = requests.first().payload()
        assertEquals("enabled", first.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
        val names = first.getValue("tools").jsonArray.map { it.jsonObject.getValue("name").jsonPrimitive.content }
        assertTrue(HistoryToolRunner.SEARCH_NAME in names)
        assertTrue("web_search" in names)
        assertFalse("deepseek_web_search" in names)
        assertEquals("Bearer fixture-chat", requests[1].header("Authorization"))
        assertEquals("今日要闻", requests[1].payload().getValue("query").jsonPrimitive.content)
        val result = requests.last().payload().getValue("messages").jsonArray.last().jsonObject
        assertEquals("user", result.getValue("role").jsonPrimitive.content)
        val tool = result.getValue("content").jsonArray.single().jsonObject
        assertEquals("tool_result", tool.getValue("type").jsonPrimitive.content)
        assertEquals("lookup", tool.getValue("tool_use_id").jsonPrimitive.content)
        val content = Json.parseToJsonElement(tool.getValue("content").jsonPrimitive.content).jsonObject
        val source = content.getValue("sources").jsonArray.single().jsonObject
        assertEquals("新闻摘要样本", source.getValue("snippet").jsonPrimitive.content)
        assertEquals("https://source.test/report", source.getValue("url").jsonPrimitive.content)
        assertEquals(source["url"]?.jsonPrimitive?.content, blocks.filterIsInstance<ReplyBlock.SearchResult>().single().results.single().url)
    }
}
