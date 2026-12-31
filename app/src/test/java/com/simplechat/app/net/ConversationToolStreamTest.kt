package com.simplechat.app.net

import com.simplechat.app.data.ConversationDirectory
import com.simplechat.app.db.LinkedConversationRow
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ConversationToolStreamTest {
    private val request = ChatRequestDto("deepseek", listOf(OutMessageDto("user", MessageContent.text("问题"))), true)
    private fun tool(name: String, id: String, target: String? = null): StreamEvent =
        StreamEvent.ToolCallDelta(ToolCallDeltaDto(0, id, FunctionDeltaDto(name, buildJsonObject {
            put("query", "发布计划")
            target?.let { put("conversation_id", it) }
        }.toString())))

    private fun names(request: ChatRequestDto): List<String> = request.tools.orEmpty().map {
        it.function["name"]!!.jsonPrimitive.content
    }

    @Test fun `without authorized history callbacks no history tool is declared or executed`() = runBlocking {
        var turns = 0
        val events = SearchChatStream(search = null, complete = {
            turns++
            assertTrue(names(it).isEmpty())
            flowOf(tool("search_conversations", "unauthorized"), StreamEvent.Done)
        }).stream(request).toList()
        assertEquals(1, turns)
        assertTrue(events.any { it is StreamEvent.Error })
        assertTrue(events.none { it is StreamEvent.HistoryStatus })
    }

    @Test fun `model searches candidates then reads evidence then answers with exact tool response linkage`() = runBlocking {
        val requests = mutableListOf<ChatRequestDto>()
        val searchQueries = mutableListOf<String>()
        val readTargets = mutableListOf<String>()
        val events = SearchChatStream(search = null, historySearch = {
            searchQueries += it.query
            """{"candidates":[{"conversation_id":"candidate-1","title":"发布计划"}]}"""
        }, historyRead = { req ->
            assertEquals("发布计划", req.query)
            readTargets += req.conversationId
            """{"conversation_id":"candidate-1","messages":[{"message_id":"m1","text":"周五发布"}]}"""
        }, complete = {
            requests += it
            when (requests.size) {
                1 -> {
                    // Both tools are declared from turn 1 so tools[] stays byte-identical for KV cache hits.
                    assertEquals(listOf("search_conversations", "read_conversation"), names(it))
                    flowOf(StreamEvent.Reasoning("先找候选"), tool("search_conversations", "search-1"), StreamEvent.Done)
                }
                2 -> {
                    assertEquals(requests.first().tools, it.tools)
                    val assistant = it.messages.first { message -> message.role == "assistant" }
                    assertEquals("search-1", assistant.toolCalls!!.single().id)
                    assertEquals("先找候选", assistant.reasoningContent)
                    assertEquals("search-1", it.messages.last().toolCallId)
                    assertTrue(it.messages.last().content.jsonPrimitive.content.contains("candidate-1"))
                    flowOf(tool("read_conversation", "read-1", "candidate-1"), StreamEvent.Done)
                }
                else -> {
                    assertEquals(listOf("search-1", "read-1"), it.messages.filter { message -> message.role == "tool" }.map { message -> message.toolCallId })
                    assertTrue(it.messages.last().content.jsonPrimitive.content.contains("周五发布"))
                    flowOf(StreamEvent.Content("根据发布计划会话，周五发布。"), StreamEvent.Done)
                }
            }
        }).stream(request.copy(thinking = ThinkingDto.Enabled)).toList()
        assertEquals(3, requests.size)
        assertEquals(listOf("发布计划"), searchQueries)
        assertEquals(listOf("candidate-1"), readTargets)
        assertEquals(1, events.count { it == StreamEvent.Done })
        assertTrue(events.any { it is StreamEvent.Content })
        assertTrue(events.none { it is StreamEvent.Error })
    }

    private fun bare(name: String, id: String, arguments: String): StreamEvent =
        StreamEvent.ToolCallDelta(ToolCallDeltaDto(0, id, FunctionDeltaDto(name, arguments)))

    @Test fun `the model can leave every directory entry unopened`() = runBlocking {
        val directory = ConversationDirectory.snapshot(listOf(LinkedConversationRow("old", "上周的旅行", 1)))
        val greeting = OutMessageDto("user", MessageContent.text("抱抱我吧\n" + directory.text))
        val events = SearchChatStream(
            search = null,
            historyDirectory = { directory.idsByAlias },
            historySearch = { throw AssertionError("No search requested") },
            historyRead = { throw AssertionError("No read requested") },
            complete = {
                assertEquals("auto", it.toolChoice)
                flowOf(StreamEvent.Content("来，抱一下。"), StreamEvent.Done)
            },
        ).stream(request.copy(messages = listOf(greeting))).toList()
        assertEquals(listOf(StreamEvent.Content("来，抱一下。"), StreamEvent.Done), events)
    }

    @Test fun `a greeting lets the model read its chosen directory entry without a keyword or search turn`() = runBlocking {
        val directory = ConversationDirectory.snapshot(listOf(
            LinkedConversationRow("private-one", "最近的电影", 2),
            LinkedConversationRow("private-two", "面试准备", 1),
        ))
        val greeting = OutMessageDto("user", MessageContent.text("我回来啦\n" + directory.text))
        val reads = mutableListOf<HistoryReadQuery>()
        var turns = 0
        val events = SearchChatStream(
            search = null,
            historyDirectory = { directory.idsByAlias },
            historySearch = { throw AssertionError("Unexpected keyword search") },
            historyRead = {
                reads += it
                """{"conversation_id":"private-two","messages":[{"role":"user","text":"明天下午三点去面试"}]}"""
            },
            complete = { req ->
                turns++
                if (turns == 1) {
                    assertTrue(reads.isEmpty())
                    assertTrue("D2 面试准备" in req.messages.last().content.jsonPrimitive.content)
                    assertTrue("不必有共同关键词" in req.messages.first().content.jsonPrimitive.content)
                    assertFalse("private-two" in req.messages.toString() + req.tools.toString())
                    flowOf(bare("read_conversation", "direct", """{"conversation_id":"D2"}"""), StreamEvent.Done)
                } else {
                    assertEquals("direct", req.messages.last().toolCallId)
                    assertTrue("三点去面试" in req.messages.last().content.jsonPrimitive.content)
                    flowOf(StreamEvent.Content("回来啦，下午还顺利吗？"), StreamEvent.Done)
                }
            },
        ).stream(request.copy(messages = listOf(greeting))).toList()
        assertEquals(2, turns)
        assertEquals(listOf(HistoryReadQuery("private-two")), reads)
        assertEquals(listOf("reading", "done"), events.filterIsInstance<StreamEvent.HistoryStatus>().map { it.stage })
    }

    @Test fun `keyword-free search and read run with an empty query instead of being refused`() = runBlocking {
        val searchQueries = mutableListOf<String>()
        val readQueries = mutableListOf<String>()
        var turns = 0
        val events = SearchChatStream(search = null, historySearch = {
            searchQueries += it.query
            """{"mode":"recent","candidates":[{"conversation_id":"recent-1","title":"饮食"}]}"""
        }, historyRead = { req ->
            readQueries += req.query
            """{"conversation_id":"recent-1","messages":[{"message_id":"m1","text":"我在控糖"}]}"""
        }, complete = {
            turns++
            when (turns) {
                // Models omit every argument either as "{}" or as an empty string.
                1 -> flowOf(bare("search_conversations", "s", ""), StreamEvent.Done)
                2 -> flowOf(bare("read_conversation", "r", """{"conversation_id":"recent-1"}"""), StreamEvent.Done)
                else -> {
                    assertTrue(it.messages.last().content.jsonPrimitive.content.contains("控糖"))
                    flowOf(StreamEvent.Content("你最近在控糖。"), StreamEvent.Done)
                }
            }
        }).stream(request).toList()
        assertEquals(listOf(""), searchQueries)
        assertEquals(listOf(""), readQueries)
        assertTrue(events.none { it is StreamEvent.Error })
    }

    @Test fun `history tool schemas make the keyword optional and the policy forbids asking for examples`() = runBlocking {
        var checked = false
        SearchChatStream(search = null, historySearch = { "{}" }, historyRead = { "{}" }, complete = {
            if (!checked) {
                checked = true
                val search = it.tools!!.first { tool -> tool.function["name"]!!.jsonPrimitive.content == "search_conversations" }
                assertNull(search.function["parameters"]!!.jsonObject["required"])
                assertTrue(it.messages.first().content.jsonPrimitive.content.contains("不要要求用户补充例子"))
            }
            flowOf(StreamEvent.Done)
        }).stream(request).toList()
        assertTrue(checked)
    }

    @Test fun `read never executes for an id absent from current candidate results`() = runBlocking {
        var turns = 0
        var reads = 0
        SearchChatStream(search = null, historySearch = {
            """{"candidates":[{"conversation_id":"allowed"}]}"""
        }, historyRead = { reads++; error("Noncandidate must never reach storage") }, complete = {
            turns++
            when (turns) {
                1 -> flowOf(tool("search_conversations", "s"), StreamEvent.Done)
                2 -> flowOf(tool("read_conversation", "r", "not-a-candidate"), StreamEvent.Done)
                else -> {
                    assertTrue(it.messages.last().content.jsonPrimitive.content.contains("未取得可用历史会话证据"))
                    flowOf(StreamEvent.Content("没有核实的资料"), StreamEvent.Done)
                }
            }
        }).stream(request).toList()
        assertEquals(0, reads)
        assertEquals(3, turns)
    }

    @Test fun `failed history search returns unavailable evidence and still lets model answer`() = runBlocking {
        var turns = 0
        val events = SearchChatStream(search = null, historySearch = { throw IOException("Unavailable") }, complete = {
            turns++
            if (turns == 1) flowOf(tool("search_conversations", "s"), StreamEvent.Done)
            else {
                assertTrue(it.messages.last().content.jsonPrimitive.content.contains("未取得可用历史会话证据"))
                flowOf(StreamEvent.Content("无法核实历史记录"), StreamEvent.Done)
            }
        }).stream(request).toList()
        assertEquals(2, turns)
        assertTrue(events.none { it is StreamEvent.Error })
    }

    @Test fun `history cancellation propagates without starting a fallback model request`() = runBlocking {
        var turns = 0
        try {
            SearchChatStream(search = null, historySearch = { throw CancellationException("User stopped") }, complete = {
                turns++
                flowOf(tool("search_conversations", "s"), StreamEvent.Done)
            }).stream(request).toList()
            fail("Expected cancellation")
        } catch (_: CancellationException) { assertEquals(1, turns) }
    }

    @Test fun `failed read never becomes evidence and read cancellation starts no next model turn`() = runBlocking {
        for (cancel in listOf(false, true)) {
            var turns = 0
            val stream = SearchChatStream(search = null, historySearch = {
                """{"candidates":[{"conversation_id":"allowed"}]}"""
            }, historyRead = {
                if (cancel) throw CancellationException("Stopped reading") else throw IOException("Read failed")
            }, complete = {
                turns++
                when (turns) {
                    1 -> flowOf(tool("search_conversations", "s"), StreamEvent.Done)
                    2 -> flowOf(tool("read_conversation", "r", "allowed"), StreamEvent.Done)
                    else -> {
                        assertTrue(it.messages.last().content.jsonPrimitive.content.contains("未取得可用历史会话证据"))
                        flowOf(StreamEvent.Content("无法核实历史内容"), StreamEvent.Done)
                    }
                }
            })
            try {
                val events = stream.stream(request).toList()
                assertFalse("Read cancellation must propagate", cancel)
                assertEquals(3, turns)
                assertTrue(events.none { it is StreamEvent.Error })
            } catch (_: CancellationException) {
                assertTrue(cancel)
                assertEquals(2, turns)
            }
        }
    }
}
