package com.simplechat.app.ui.chat

import com.simplechat.app.data.StoredSettings
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.WebSearchApi
import com.simplechat.app.net.WebSearchProvider
import com.simplechat.app.net.WebSource
import com.simplechat.app.net.anthropic.AnthropicTool
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class ReplyWebSearchTest {
    private val requestText = "请联网搜索一下北京天气"
    private val settings = StoredSettings(apiKey = "official-only", webSearch = true)
    private val answer = """{"results":[{"title":"Forecast","url":"https://weather.test/","summary":"Light rain"}]}"""

    // Exercise the normal routing and HTTP encoding without sending data to any service.
    private class SearchStub(vararg replies: Pair<Int, String>) {
        val requests = mutableListOf<Request>()
        val api = WebSearchApi(OkHttpClient.Builder().addInterceptor { chain ->
            val (code, body) = replies[requests.size]
            requests += chain.request()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("fixture").body(body.toResponseBody()).build()
        }.build())
    }

    @Test fun onlyChatKeyAndThinkingSearchBeforeBothKindsOfChatRequest() = runBlocking {
        for (extended in listOf(true, false)) {
            val http = SearchStub(200 to answer)
            val blocks = mutableListOf<ReplyBlock>()
            val web = prepareReplyWebSearch(
                true, false, extended, false, requestText, { MediaConfig() },
                { media, query -> http.api.searchWithFallback(media, settings, query) },
                { blocks += it },
            )
            val sent = http.requests.single()
            assertEquals("https://api.deepseek.com/v1/tools/search", sent.url.toString())
            assertEquals("Bearer official-only", sent.header("Authorization"))
            val json = Json.parseToJsonElement(Buffer().also { sent.body!!.writeTo(it) }.readUtf8()).jsonObject
            assertEquals(setOf("query", "count"), json.keys)
            assertEquals("北京天气", json.getValue("query").jsonPrimitive.content)
            val used = blocks.first() as ReplyBlock.ToolUse
            val result = blocks.last() as ReplyBlock.SearchResult
            assertEquals(used.id, result.toolUseId)
            assertEquals("https://weather.test/", result.results.single().url)
            assertFalse(web.serverTool)
            assertNull(web.openAiSearch)
            assertNull(web.clientTool)
            val path = listOf(UiMessage("u", MessageRole.USER, requestText))
            val context = TurnContext("u", checkNotNull(web.context))
            val system = web.systemPrompt("system")
            assertTrue(system.startsWith("system"))
            assertTrue(system.contains("检索回执"))
            assertFalse(system.contains("Light rain"))
            val content = if (extended) {
                val request = buildAnthropicRequest(
                    model = "deepseek-flash", systemPrompt = system, path = path, searchEnabled = web.serverTool,
                    thinkingEnabled = true, requestTitle = false, latestReminder = null, turnContext = context,
                )
                assertFalse(AnthropicTool.WebSearch in request.tools)
                request.messages.last().content
            } else {
                buildOpenAiRequestMessages(true, context, system, null, "", path, null).last().content
            }
            assertTrue(content.toString().contains("Light rain"))
            assertTrue(content.toString().contains("https://weather.test/"))
        }
    }

    @Test fun anExplicitRequestUsesTheWorkingDedicatedKeyBeforeAnyOfficialKey() = runBlocking {
        val config = MediaConfig(searchProvider = WebSearchProvider.BOCHA, searchApiKey = "bocha-first",
            otherSearchApiKeys = listOf("tavily-second"))
        val http = SearchStub(401 to "", 200 to """{"results":[{"title":"Forecast","url":"https://weather.test/","content":"Sunny"}]}""")
        val web = prepareReplyWebSearch(true, false, true, false, requestText, { config },
            { media, query -> http.api.searchWithFallback(media, settings, query) }, {})
        assertEquals(listOf("api.bocha.cn", "api.tavily.com"), http.requests.map { it.url.host })
        assertTrue(requireNotNull(web.context).contains("Sunny"))
    }

    @Test fun disabledSearchAndContinuationNeverSendTheMessageOrDeclareSearch() = runBlocking {
        for (extended in listOf(true, false)) for ((enabled, continuing) in listOf(false to false, true to true)) {
            val web = prepareReplyWebSearch(enabled, continuing, extended, false, requestText,
                { error("Read search configuration") }, { _, _ -> error("Searched") }, { error("Unexpected block") })
            assertFalse(web.serverTool)
            assertNull(web.openAiSearch)
            assertNull(web.clientTool)
            assertNull(web.context)
            assertEquals("unchanged", web.systemPrompt("unchanged"))
        }
    }

    @Test fun ordinaryTurnsAreLazyAndDedicatedSearchAlsoWinsInExtendedMode() = runBlocking {
        val queries = mutableListOf<String>()
        suspend fun prepare(extended: Boolean, config: MediaConfig, native: Boolean = false) =
            prepareReplyWebSearch(true, false, extended, native, "你好", { config }, { _, query ->
                queries += query
                listOf(WebSource("https://weather.test/", snippet = "Cloudy"))
            }, {})
        val noKeys = MediaConfig()
        val otherKey = MediaConfig(otherSearchApiKeys = listOf("only-alternate"))
        val officialOnly = prepare(true, noKeys)
        assertFalse(officialOnly.serverTool)
        assertNotNull(officialOnly.clientTool)
        assertNull(officialOnly.context)
        assertTrue(prepare(true, otherKey, native = true).serverTool)
        assertNotNull(prepare(false, noKeys).openAiSearch)
        val extended = prepare(true, otherKey)
        assertFalse(extended.serverTool)
        assertTrue(queries.isEmpty())
        val tool = checkNotNull(extended.clientTool)
        val result = tool.execute("web_search", """{"query":"weather"}""")
        assertTrue(result.contains("Cloudy"))
        assertEquals(listOf("weather"), queries)
    }
}
