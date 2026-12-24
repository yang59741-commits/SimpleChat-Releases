package com.simplechat.app.net

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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

    @Test fun `explicit and client searches share citations and deduplicate within a turn`() = runBlocking {
        val queries = mutableListOf<String>()
        val blocks = mutableListOf<ReplyBlock>()
        val session = WebSearchSession { query ->
            queries += query
            listOf(WebSource("https://example.com/", "Example", snippet = "Facts"))
        }
        val initial = session.searchOnce("  Local   news ") { blocks += it }
        assertTrue(initial.contains("Facts"))
        val tools = session.asClientTools { blocks += it }
        assertFalse(tools.isReadOnly("web_search"))
        tools.onToolBatchStart()
        tools.execute("web_search", """{"query":"local news"}""")
        tools.execute("web_search", """{"query":42}""")
        val again = tools.execute("web_search", """{"query":"related"}""")
        assertTrue(again.contains("内容见前文 [1]"))
        assertEquals(listOf("Local   news", "related"), queries)
        assertEquals(4, blocks.size)
        val ids = blocks.chunked(2).map { (start, end) ->
            val id = (start as ReplyBlock.ToolUse).id
            val result = end as ReplyBlock.SearchResult
            assertEquals(id, result.toolUseId)
            assertEquals(listOf(1), result.gatewayOrder?.indexes)
            id
        }
        assertEquals(2, ids.distinct().size)
    }

    @Test fun `client searches keep failures private and retry only in a new batch within turn budget`() = runBlocking {
        val queries = mutableListOf<String>()
        val blocks = mutableListOf<ReplyBlock>()
        val tools = WebSearchSession { query ->
            queries += query
            if (queries.size == 1) throw IOException("private diagnostic")
            listOf(WebSource("https://example.com/$query", snippet = "found"))
        }.asClientTools { blocks += it }
        suspend fun invoke(q: String) = tools.execute("web_search", """{"query":"$q"}""")
        tools.onToolBatchStart()
        assertEquals(SearchChatStream.NO_RESULTS, invoke("retry"))
        assertTrue((blocks.last() as ReplyBlock.SearchResult).failed)
        invoke("RETRY")
        invoke("another")
        invoke("excess")
        assertEquals(listOf("retry", "another"), queries)
        tools.onToolBatchStart()
        assertTrue(invoke("retry").contains("found"))
        invoke("one-more")
        assertEquals(listOf("retry", "another", "retry"), queries)
        assertEquals(6, blocks.size)
    }

    @Test fun `failed keyword can retry next round within budget while same batch is deduplicated`() = runBlocking {
        for (parallel in listOf(false, true)) {
            val calls = mutableListOf<String>()
            val requests = mutableListOf<ChatRequestDto>()
            SearchChatStream(search = { query ->
                calls += query
                if (query == "retry" && calls.count { it == query } == 1) throw IOException("offline")
                listOf(WebSource("https://example.com/$query"), WebSource("https://example.com/$query", snippet = "fact"))
            }, complete = { input ->
                requests += input
                val retry = tool(0, "retry-${requests.size}", "web_search", """{"query":"retry"}""")
                when (requests.size) {
                    1 -> {
                        val duplicate = tool(1, "duplicate", "web_search", """{"query":"RETRY"}""")
                        if (parallel) flowOf(retry, duplicate, tool(2, "other", "web_search", """{"query":"other"}"""), StreamEvent.Done)
                        else flowOf(retry, duplicate, StreamEvent.Done)
                    }
                    2 -> flowOf(retry, StreamEvent.Done)
                    else -> flowOf(StreamEvent.Content("done"), StreamEvent.Done)
                }
            }).stream(request).toList()
            assertEquals(2, calls.count { it == "retry" })
            assertEquals(if (parallel) 3 else 2, calls.size)
            val result = requests.last().messages.last()
            assertEquals("retry-2", result.toolCallId)
            assertTrue(result.content.toString().contains("https://example.com/retry"))
            assertTrue(result.content.toString().contains("fact"))
        }
    }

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
        val toolMessages = followup.messages.filter { it.role == "tool" }
        toolMessages.forEach {
            assertTrue(it.content.toString().contains("\\\"index\\\":1"))
        }
        assertTrue(toolMessages[0].content.toString().contains("Facts"))
        assertTrue(toolMessages[1].content.toString().contains("内容见前文 [1]"))
        assertEquals(2, events.filterIsInstance<StreamEvent.BlockStart>().count { it.block is ReplyBlock.SearchResult })
        assertEquals(1, events.count { it == StreamEvent.Done })
    }

    @Test fun `repeat searches keep new excerpts under the original citation number`() = runBlocking {
        val pages = listOf(
            listOf(
                WebSource("https://example.com/a", "Page A", snippet = null),
                WebSource("https://example.com/b", "Page B", snippet = "First fact"),
            ),
            listOf(
                WebSource("https://example.com/a", "Page A", snippet = "Added A"),
                WebSource("https://example.com/b", "Page B", snippet = "Additional fact"),
            ),
            listOf(
                WebSource("https://example.com/b", "Page B", snippet = "First fact"),
            ),
        )
        val requests = mutableListOf<ChatRequestDto>()
        SearchChatStream(search = { query -> pages[query.toInt()] }, complete = { input ->
            val round = requests.size
            requests += input
            if (round in pages.indices) {
                flowOf(tool(0, "call-$round", "web_search", """{"query":"$round"}"""), StreamEvent.Done)
            } else flowOf(StreamEvent.Content("done"), StreamEvent.Done)
        }).stream(request).toList()

        val sources = requests.last().messages.filter { it.role == "tool" }.flatMap { message ->
            Json.parseToJsonElement(message.content.jsonPrimitive.content)
                .jsonObject.getValue("sources").jsonArray.map { it.jsonObject }
        }
        assertEquals(listOf(1, 2, 1, 2, 2), sources.map { it.getValue("index").jsonPrimitive.int })
        assertEquals(
            listOf("", "First fact", "Added A", "Additional fact", "内容见前文 [2]"),
            sources.map { it.getValue("snippet").jsonPrimitive.content },
        )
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

    @Test fun `search budget is bounded per round and across turn while every declared call gets a tool response`() = runBlocking {
        assertEquals(3, SearchChatStream.MAX_SEARCHES)
        assertEquals(2, SearchChatStream.MAX_SEARCHES_PER_ROUND)
        assertEquals(12, SearchChatStream.MAX_TOTAL_SOURCES)
        var requests = 0
        val executed = mutableListOf<String>()
        val captured = mutableListOf<ChatRequestDto>()
        SearchChatStream(search = { query -> executed += query; emptyList() }, complete = {
            requests++
            captured += it
            when (requests) {
                1 -> kotlinx.coroutines.flow.flow {
                    repeat(3) { idx ->
                        emit(tool(idx, "round0-$idx", "web_search", """{"query":"q-$idx"}"""))
                    }
                }
                2 -> flowOf(
                    tool(0, "round1-0", "web_search", """{"query":"q-2"}"""),
                    tool(1, "round1-1", "web_search", """{"query":"q-3"}"""),
                    StreamEvent.Done,
                )
                else -> flowOf(StreamEvent.Content("回答"), StreamEvent.Done)
            }
        }).stream(request).toList()
        assertEquals(listOf("q-0", "q-1", "q-2"), executed)
        assertEquals(SearchChatStream.MAX_SEARCHES, executed.size)
        assertEquals(3, requests)
        val round0Tools = captured[1].messages.filter { it.role == "tool" }
        assertEquals(listOf("round0-0", "round0-1", "round0-2"), round0Tools.map { it.toolCallId })
        assertTrue(round0Tools[2].content.jsonPrimitive.content.contains("并行执行 2 次"))
        val round1Tools = captured[2].messages.filter { it.role == "tool" }.takeLast(2)
        assertEquals(listOf("round1-0", "round1-1"), round1Tools.map { it.toolCallId })
        assertTrue(round1Tools[1].content.jsonPrimitive.content.contains("搜索次数已用尽"))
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
            when (requests) {
                1 -> flowOf(
                    tool(0, "call-1-a", "web_search", "{\"query\":\"news-a\"}"),
                    tool(1, "call-1-b", "web_search", "{\"query\":\"news-b\"}"),
                    StreamEvent.Done,
                )
                2 -> flowOf(
                    tool(0, "call-2-c", "web_search", "{\"query\":\"news-c\"}"),
                    StreamEvent.Done,
                )
                3 -> flowOf(tool(0, "call-over", "web_search", "{\"query\":\"news-over\"}"), StreamEvent.Done)
                else -> {
                    assertTrue(it.messages.last().content.toString().contains("搜索次数已用尽"))
                    flowOf(StreamEvent.Content("资料不足，尚未核实。"), StreamEvent.Done)
                }
            }
        }).stream(request).toList()
        assertEquals(SearchChatStream.MAX_SEARCHES, searches)
        assertEquals(4, requests)
        assertTrue(events.none { it is StreamEvent.Error })
        assertEquals(1, events.count { it == StreamEvent.Done })
    }

    @Test fun `model that keeps requesting tools finishes after the tool-free wrap up`() = runBlocking {
        var requests = 0
        var searches = 0
        val received = mutableListOf<ChatRequestDto>()
        val events = SearchChatStream(search = { searches++; emptyList() }, terminalText = { "tools finished" }, complete = {
            requests++
            received += it
            flowOf(tool(0, "call-$requests", "web_search", """{"query":"news-$requests"}"""), StreamEvent.Done)
        }).stream(request).toList()
        assertEquals(SearchChatStream.MAX_TOOL_TURNS + 1, requests)
        assertEquals(SearchChatStream.MAX_SEARCHES, searches)
        assertTrue(received.last().messages.last().content.toString().contains("工具调用轮次已达上限"))
        assertTrue(received.last().tools.isNullOrEmpty())
        assertEquals("tools finished", events.filterIsInstance<StreamEvent.Content>().last().text)
        assertTrue(events.none { it is StreamEvent.Error })
        assertEquals(1, events.count { it == StreamEvent.Done })
    }

    @Test fun `search deduplicates urls before capping and omits search policy when disabled`() = runBlocking {
        val searchEvents = SearchChatStream(search = {
            listOf(
                WebSource("https://example.com/0", "S0", snippet = "a"),
                WebSource("https://example.com/0", "S0-dup", snippet = "dup"),
            ) + (1..WebSearchApi.MAX_RESULTS).map { idx ->
                WebSource("https://example.com/$idx", "S$idx", snippet = "body-$idx")
            }
        }, complete = {
            if (it.messages.none { msg -> msg.role == "tool" }) {
                assertTrue(it.messages.first().content.jsonPrimitive.content.contains("web_search"))
                flowOf(tool(0, "c0", "web_search", """{"query":"kotlin"}"""), StreamEvent.Done)
            } else {
                flowOf(StreamEvent.Content("done"), StreamEvent.Done)
            }
        }).stream(request).toList()
        val resultBlock = searchEvents.filterIsInstance<StreamEvent.BlockStart>()
            .map { it.block }
            .filterIsInstance<ReplyBlock.SearchResult>()
            .single()
        assertEquals(WebSearchApi.MAX_RESULTS, resultBlock.results.size)
        assertEquals(WebSearchApi.MAX_RESULTS, resultBlock.results.map { it.url }.distinct().size)

        var systemWithoutSearch = ""
        SearchChatStream(search = null, complete = {
            systemWithoutSearch = it.messages.filter { msg -> msg.role == "system" }
                .joinToString("\n") { msg -> msg.content.jsonPrimitive.content }
            flowOf(StreamEvent.Content("hi"), StreamEvent.Done)
        }).stream(request).toList()
        assertFalse(systemWithoutSearch.contains("web_search"))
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

    @Test fun `total unique sources are capped across rounds while ui and llm keep identical indices`() = runBlocking {
        val requests = mutableListOf<ChatRequestDto>()
        val events = SearchChatStream(search = { query ->
            when (query) {
                "first" -> (1..5).map { WebSource("https://example.com/$it", "Title $it", snippet = "S$it") }
                "second" -> (6..10).map { WebSource("https://example.com/$it", "Title $it", snippet = "S$it") }
                "third" -> listOf(
                    WebSource("https://example.com/2", "Title 2", snippet = "Updated 2"),
                    WebSource("https://example.com/11", "Title 11", snippet = "S11"),
                    WebSource("https://example.com/12", "Title 12", snippet = "S12"),
                    WebSource("https://example.com/13", "Title 13", snippet = "S13"),
                    WebSource("https://example.com/14", "Title 14", snippet = "S14"),
                )
                else -> emptyList()
            }
        }, complete = { input ->
            requests += input
            when (requests.size) {
                1 -> flowOf(
                    tool(0, "c1", "web_search", """{"query":"first"}"""),
                    tool(1, "c2", "web_search", """{"query":"second"}"""),
                    StreamEvent.Done,
                )
                2 -> flowOf(
                    tool(0, "c3", "web_search", """{"query":"third"}"""),
                    StreamEvent.Done,
                )
                else -> flowOf(StreamEvent.Content("done"), StreamEvent.Done)
            }
        }).stream(request).toList()

        val resultBlocks = events.filterIsInstance<StreamEvent.BlockStart>()
            .map { it.block }
            .filterIsInstance<ReplyBlock.SearchResult>()
        assertEquals(3, resultBlocks.size)
        val allUniqueUrls = resultBlocks.flatMap { it.results }.map { it.url }.distinct()
        assertEquals(SearchChatStream.MAX_TOTAL_SOURCES, allUniqueUrls.size)
        assertEquals(
            listOf("https://example.com/2", "https://example.com/11", "https://example.com/12"),
            resultBlocks[2].results.map { it.url },
        )
        val thirdToolPayload = Json.parseToJsonElement(
            requests.last().messages.last { it.role == "tool" }.content.jsonPrimitive.content,
        ).jsonObject.getValue("sources").jsonArray.map { it.jsonObject }
        assertEquals(listOf(2, 11, 12), thirdToolPayload.map { it.getValue("index").jsonPrimitive.int })
        assertEquals(
            listOf("https://example.com/2", "https://example.com/11", "https://example.com/12"),
            thirdToolPayload.map { it.getValue("url").jsonPrimitive.content },
        )
    }

    @Test fun `normalized duplicate queries reuse earlier results without burning search budget`() = runBlocking {
        val executed = mutableListOf<String>()
        val requests = mutableListOf<ChatRequestDto>()
        val events = SearchChatStream(search = { query ->
            executed += query
            listOf(WebSource("https://example.com/${executed.size}", query, snippet = "Fact $query"))
        }, complete = { input ->
            requests += input
            when (requests.size) {
                1 -> flowOf(
                    tool(0, "c0", "web_search", """{"query":"  Kotlin   Coroutines "}"""),
                    tool(1, "c1", "web_search", """{"query":"kotlin coroutines"}"""),
                    tool(2, "c2", "web_search", """{"query":"Kotlin Flow"}"""),
                    StreamEvent.Done,
                )
                2 -> flowOf(
                    tool(0, "c3", "web_search", """{"query":"KOTLIN\tCOROUTINES"}"""),
                    tool(1, "c4", "web_search", """{"query":"Kotlin Serialization"}"""),
                    StreamEvent.Done,
                )
                else -> flowOf(StreamEvent.Content("done"), StreamEvent.Done)
            }
        }).stream(request).toList()

        assertEquals(listOf("Kotlin   Coroutines", "Kotlin Flow", "Kotlin Serialization"), executed)
        val toolMsgs = requests.last().messages.filter { it.role == "tool" }.associateBy { it.toolCallId }
        assertTrue(toolMsgs.getValue("c1").content.jsonPrimitive.content.contains("已搜索过"))
        assertTrue(toolMsgs.getValue("c3").content.jsonPrimitive.content.contains("已搜索过"))
        assertEquals(3, events.filterIsInstance<StreamEvent.BlockStart>().count { it.block is ReplyBlock.ToolUse })
        assertEquals(3, events.filterIsInstance<StreamEvent.BlockStart>().count { it.block is ReplyBlock.SearchResult })
    }

    @Test fun `tool looking content is never executable authorization`() = runBlocking {
        val content = "<｜DSML｜calls><｜DSML｜invoke name=\"web_search\">query</｜DSML｜invoke></｜DSML｜calls>"
        val events = SearchChatStream(search = { error("Content must not execute") }, complete = {
            flowOf(StreamEvent.Content(content), StreamEvent.Stopped("stop"), StreamEvent.Done)
        }).stream(request).toList()
        assertTrue(events.none { it is StreamEvent.BlockStart })
        assertTrue(events.contains(StreamEvent.Content(content)))
    }

    @Test fun `parallel search emits faster query result before slower query finishes while preserving tool message order and indices`() = runBlocking {
        val releaseSlow = CompletableDeferred<Unit>()
        var slowFinished = false
        var fastEmittedWhileSlowPending = false
        val emittedResultIds = mutableListOf<String>()
        val emittedResults = mutableListOf<ReplyBlock.SearchResult>()
        val requests = mutableListOf<ChatRequestDto>()

        SearchChatStream(search = { query ->
            if (query == "slow") {
                releaseSlow.await()
                slowFinished = true
            }
            listOf(WebSource("https://example.com/$query", "Title $query", snippet = "Body $query"))
        }, complete = { input ->
            requests += input
            if (requests.size == 1) flowOf(
                tool(0, "c1", "web_search", """{"query":"slow"}"""),
                tool(1, "c2", "web_search", """{"query":"fast"}"""),
                StreamEvent.Done,
            ) else flowOf(StreamEvent.Content("done"), StreamEvent.Done)
        }).stream(request).collect { event ->
            val result = (event as? StreamEvent.BlockStart)?.block as? ReplyBlock.SearchResult ?: return@collect
            emittedResultIds += result.toolUseId
            emittedResults += result
            if (result.toolUseId == "c2") {
                fastEmittedWhileSlowPending = !slowFinished
                releaseSlow.complete(Unit)
            }
        }

        assertTrue("Expected fast query SearchResult to emit before slow query finishes", fastEmittedWhileSlowPending)
        assertEquals(listOf("c2", "c1"), emittedResultIds)

        // Tool messages sent back to LLM remain in original planned order (c1, then c2),
        // and each SearchResult carries matching completion-order indices for UI citation parity.
        val toolMsgs = requests.last().messages.filter { it.role == "tool" }
        assertEquals(listOf("c1", "c2"), toolMsgs.map { it.toolCallId })
        assertTrue(toolMsgs[0].content.toString().contains("\\\"index\\\":2"))
        assertTrue(toolMsgs[1].content.toString().contains("\\\"index\\\":1"))
        assertEquals(listOf(1), emittedResults[0].gatewayOrder?.indexes)
        assertEquals(listOf(2), emittedResults[1].gatewayOrder?.indexes)
        assertEquals(emittedResults[0].gatewayOrder?.requestId, emittedResults[1].gatewayOrder?.requestId)
    }

    @Test fun `leading system messages merge with tool policy into a single system message with static prefix first`() = runBlocking {
        val captured = mutableListOf<ChatRequestDto>()
        val memory = object : MemoryTools {
            override val policy = "按需读写长期记忆。"
            override val definitions = listOf(ToolDto(function = buildJsonObject { put("name", "read_memories") }))
            override suspend fun execute(name: String, arguments: String) = "{}"
        }
        val multiSystemReq = ChatRequestDto(
            model = "deepseek",
            messages = listOf(
                OutMessageDto("system", MessageContent.text("静态角色设定")),
                OutMessageDto("system", MessageContent.text("前情提要：主角在杭州")),
                OutMessageDto("user", MessageContent.text("继续")),
            ),
            stream = true,
        )
        SearchChatStream(
            search = { emptyList() },
            memoryTools = memory,
            complete = {
                captured += it
                flowOf(StreamEvent.Content("好的"), StreamEvent.Done)
            },
        ).stream(multiSystemReq).toList()

        val sent = captured.single().messages
        assertEquals(2, sent.size)
        assertEquals(listOf("system", "user"), sent.map { it.role })
        val systemText = sent[0].content.jsonPrimitive.content
        assertTrue(systemText.startsWith("静态角色设定"))
        val staticIdx = systemText.indexOf("静态角色设定")
        val summaryIdx = systemText.indexOf("前情提要：主角在杭州")
        val searchIdx = systemText.indexOf("web_search")
        val memoryIdx = systemText.indexOf("按需读写长期记忆。")
        assertTrue(staticIdx < summaryIdx && summaryIdx < searchIdx && searchIdx < memoryIdx)
    }

}
