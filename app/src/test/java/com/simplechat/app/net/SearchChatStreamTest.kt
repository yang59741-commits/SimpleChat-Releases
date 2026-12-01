package com.simplechat.app.net

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SearchChatStreamTest {
    private val request = ChatRequestDto("deepseek", listOf(OutMessageDto("user", MessageContent.text("问题"))), true)
    private fun tool(index: Int, id: String? = null, name: String? = null, arguments: String? = null) =
        StreamEvent.ToolCallDelta(ToolCallDeltaDto(index, id, FunctionDeltaDto(name, arguments)))

    @Test fun `ordinary chat streams without calling search or a second model turn`() = runBlocking {
        var requests = 0
        val events = SearchChatStream(search = { error("Unexpected search") }, complete = {
            requests++
            assertEquals("auto", it.toolChoice)
            flowOf(StreamEvent.Content("你好"), StreamEvent.Done)
        }).stream(request).toList()
        assertEquals(1, requests)
        assertEquals(listOf(StreamEvent.Content("你好"), StreamEvent.Done), events)
    }

    @Test fun `fragmented calls preserve reasoning and return correctly numbered deduplicated sources`() = runBlocking {
        val requests = mutableListOf<ChatRequestDto>()
        val queries = mutableListOf<String>()
        val events = SearchChatStream(search = {
            queries += it
            listOf(WebSource("https://example.com/", "Example", snippet = "Facts"))
        }, complete = {
            requests += it
            if (requests.size == 1) flowOf(
                StreamEvent.Reasoning("想"),
                tool(0, "a", "web_search", "{\"query\":\"今"),
                tool(1, "b", "web_search", "{\"query\":\"另一个\"}"),
                tool(0, arguments = "天\"}"), StreamEvent.Done,
            ) else flowOf(StreamEvent.Content("答案 [1]"), StreamEvent.Done)
        }).stream(request.copy(thinking = ThinkingDto.Enabled)).toList()
        assertEquals(listOf("今天", "另一个"), queries)
        val followup = requests.last()
        assertTrue(followup.tools.orEmpty().any { it.function["name"].toString().contains("web_search") })
        assertEquals("auto", followup.toolChoice)
        assertEquals("想", followup.messages.first { it.role == "assistant" }.reasoningContent)
        assertEquals(listOf("a", "b"), followup.messages.filter { it.role == "tool" }.map { it.toolCallId })
        followup.messages.filter { it.role == "tool" }.forEach {
            assertTrue(it.content.toString().contains("\\\"index\\\":1"))
        }
        assertEquals(2, events.filterIsInstance<StreamEvent.BlockStart>().count { it.block is ReplyBlock.SearchResult })
        assertEquals(1, events.count { it == StreamEvent.Done })
    }

    @Test fun `failed and empty searches still produce an answer and no error event`() = runBlocking {
        for (throws in listOf(false, true)) {
            var requests = 0
            val events = SearchChatStream(search = {
                if (throws) throw IOException("Quota or timeout") else emptyList()
            }, complete = {
                requests++
                if (requests == 1) flowOf(tool(0, "a", "web_search", "{\"query\":\"新闻\"}"), StreamEvent.Done)
                else {
                    assertTrue(it.messages.last().content.toString().contains("当前未获取到实时搜索结果"))
                    flowOf(StreamEvent.Content("谨慎回答"), StreamEvent.Done)
                }
            }).stream(request).toList()
            assertEquals(2, requests)
            assertTrue(events.none { it is StreamEvent.Error })
            assertTrue(events.contains(StreamEvent.Content("谨慎回答")))
        }
    }

    @Test fun `cancelled search never triggers fallback generation`() = runBlocking {
        var requests = 0
        try {
            SearchChatStream(search = { throw CancellationException("Stopped") }, complete = {
                requests++
                flowOf(tool(0, "a", "web_search", "{\"query\":\"新闻\"}"), StreamEvent.Done)
            }).stream(request).toList()
            fail("Expected cancellation")
        } catch (_: CancellationException) { assertEquals(1, requests) }
    }

    @Test fun `tool arguments must be a supported function with bounded nonempty query`() {
        assertNull(SearchChatStream.parseQuery(FunctionCallDto("execute", "{\"query\":\"x\"}")))
        assertNull(SearchChatStream.parseQuery(FunctionCallDto("web_search", "{\"query\":12}")))
        assertNull(SearchChatStream.parseQuery(FunctionCallDto("web_search", "{\"query\":\" \"}")))
        assertNull(SearchChatStream.parseQuery(FunctionCallDto("web_search", "invalid")))
    }

    @Test fun `search budget is bounded but every declared call gets a tool response`() = runBlocking {
        var requests = 0
        var searches = 0
        SearchChatStream(search = { searches++; emptyList() }, complete = {
            requests++
            if (requests == 1) flowOf(
                tool(0, "a", "web_search", "{\"query\":\"a\"}"),
                tool(1, "b", "web_search", "{\"query\":\"b\"}"),
                tool(2, "c", "web_search", "{\"query\":\"c\"}"),
                tool(3, "d", "web_search", "{\"query\":\"d\"}"),
            ) else {
                assertEquals(4, it.messages.count { message -> message.role == "tool" })
                flowOf(StreamEvent.Content("回答"), StreamEvent.Done)
            }
        }).stream(request).toList()
        assertEquals(3, searches)
        assertEquals(2, requests)
    }

    @Test fun `output limit ending a tool call cannot execute its otherwise valid arguments`() = runBlocking {
        val result = SearchChatStream(search = { error("Truncated call executed") }, complete = {
            flowOf(tool(0, "a", "web_search", "{\"query\":\"news\"}"), StreamEvent.Stopped("length"), StreamEvent.Done)
        }).stream(request).toList()
        assertTrue(result.any { it is StreamEvent.Error })
        assertTrue(result.none { it is StreamEvent.BlockStart })
    }

    @Test fun `later search rounds keep tool schema and enforce one total search budget`() = runBlocking {
        var requests = 0
        var searches = 0
        val events = SearchChatStream(search = { searches++; emptyList() }, complete = {
            requests++
            assertEquals("auto", it.toolChoice)
            assertTrue(it.tools.orEmpty().isNotEmpty())
            if (requests < 5) flowOf(tool(0, "call-$requests", "web_search", "{\"query\":\"news\"}"), StreamEvent.Done)
            else {
                assertTrue(it.messages.last().content.toString().contains("搜索次数已用尽"))
                flowOf(StreamEvent.Content("资料不足，尚未核实。"), StreamEvent.Done)
            }
        }).stream(request).toList()
        assertEquals(3, searches)
        assertEquals(5, requests)
        assertTrue(events.none { it is StreamEvent.Error })
        assertEquals(1, events.count { it == StreamEvent.Done })
    }

    @Test fun `model that keeps requesting tools ends with an explicit error within bounded turns`() = runBlocking {
        var requests = 0
        var searches = 0
        val received = mutableListOf<ChatRequestDto>()
        val events = SearchChatStream(search = { searches++; emptyList() }, complete = {
            requests++
            received += it
            flowOf(tool(0, "call-$requests", "web_search", "{\"query\":\"news\"}"), StreamEvent.Done)
        }).stream(request).toList()
        assertEquals(SearchChatStream.MAX_TOOL_TURNS + 1, requests)
        assertEquals(3, searches)
        assertTrue(received.last().messages.last().content.toString().contains("工具调用轮次已达上限"))
        assertTrue(events.any { it is StreamEvent.Error })
        assertEquals(1, events.count { it == StreamEvent.Done })
    }

    @Test fun `reads after a deletion see the new memory state in a mixed tool batch`() = runBlocking {
        var remembered = true
        val memory = object : MemoryTools {
            override val policy = ""
            override val definitions = listOf("delete_memory", "read_memories").map { name ->
                ToolDto(function = buildJsonObject { put("name", name) })
            }
            override suspend fun execute(name: String, arguments: String): String {
                if (name == "delete_memory") remembered = false
                return if (remembered) "old entry" else "empty"
            }
        }
        val requests = mutableListOf<ChatRequestDto>()
        SearchChatStream(search = { emptyList() }, memoryTools = memory, complete = {
            requests += it
            if (requests.size == 1) flowOf(
                tool(0, "delete", "delete_memory", "{}"),
                tool(1, "read", "read_memories", "{}"),
                tool(2, "web", "web_search", """{"query":"example"}"""),
                StreamEvent.Stopped("tool_calls"), StreamEvent.Done,
            ) else flowOf(StreamEvent.Done)
        }).stream(request).toList()
        val read = requests.last().messages.single { it.toolCallId == "read" }
        assertEquals("empty", read.content.jsonPrimitive.content)
    }

    @Test fun `parallel read-only web searches preserve call order and deduplicated source indices`() = runBlocking {
        var active = 0
        var maxConcurrent = 0
        val requests = mutableListOf<ChatRequestDto>()
        val events = SearchChatStream(search = { query ->
            active++
            if (active > maxConcurrent) maxConcurrent = active
            kotlinx.coroutines.delay(40)
            active--
            listOf(WebSource("https://example.com/$query", query, snippet = "Snippet $query"))
        }, complete = {
            requests += it
            if (requests.size == 1) flowOf(
                tool(0, "c1", "web_search", "{\"query\":\"first\"}"),
                tool(1, "c2", "web_search", "{\"query\":\"second\"}"),
                StreamEvent.Done,
            ) else flowOf(StreamEvent.Content("done"), StreamEvent.Done)
        }).stream(request).toList()
        assertTrue("Expected concurrent execution", maxConcurrent >= 2)
        val toolMsgs = requests.last().messages.filter { it.role == "tool" }
        assertEquals(listOf("c1", "c2"), toolMsgs.map { it.toolCallId })
        assertTrue(toolMsgs[0].content.toString().contains("\\\"index\\\":1"))
        assertTrue(toolMsgs[1].content.toString().contains("\\\"index\\\":2"))
        assertTrue(events.none { it is StreamEvent.Error })
    }

    @Test fun `tool looking content is never executable authorization`() = runBlocking {
        val content = "<｜DSML｜calls><｜DSML｜invoke name=\"web_search\">query</｜DSML｜invoke></｜DSML｜calls>"
        val events = SearchChatStream(search = { error("Content must not execute") }, complete = {
            flowOf(StreamEvent.Content(content), StreamEvent.Stopped("stop"), StreamEvent.Done)
        }).stream(request).toList()
        assertTrue(events.none { it is StreamEvent.BlockStart })
        assertTrue(events.contains(StreamEvent.Content(content)))
    }

}
