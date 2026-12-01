package com.simplechat.app.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class MemoryToolStreamTest {
    private val request = ChatRequestDto("current-model", listOf(OutMessageDto("user", MessageContent.text("以后用中文回答"))), true)
    private fun call(name: String, arguments: String = "{}", id: String? = "call-1") =
        StreamEvent.ToolCallDelta(ToolCallDeltaDto(0, id, FunctionDeltaDto(name, arguments)))

    private class Tools(private val action: suspend (String, String) -> String = { _, _ -> "{\"status\":\"saved\"}" }) : MemoryTools {
        val calls = mutableListOf<Pair<String, String>>()
        override val policy = "只按需保存长期事实，先读取再决定。"
        override val definitions = listOf("read_memories", "save_memory").map { name ->
            ToolDto(function = buildJsonObject { put("name", name); put("parameters", buildJsonObject { put("type", "object") }) })
        }
        override suspend fun execute(name: String, arguments: String): String {
            calls += name to arguments
            return action(name, arguments)
        }
    }

    @Test fun `read and save continue the current model with tool receipts and original reasoning`() = runBlocking {
        val tools = Tools()
        val requests = mutableListOf<ChatRequestDto>()
        val events = SearchChatStream(search = null, memoryTools = tools, complete = {
            requests += it
            when (requests.size) {
                1 -> flowOf(StreamEvent.Reasoning("判断长期价值"), call("read_memories"), StreamEvent.Stopped("tool_calls"), StreamEvent.Done)
                2 -> flowOf(call("save_memory", "{\"content\":\"偏好中文\"}", "save-1"), StreamEvent.Stopped("tool_calls"), StreamEvent.Done)
                else -> flowOf(StreamEvent.Content("已记住。"), StreamEvent.Done)
            }
        }).stream(request.copy(thinking = ThinkingDto.Enabled)).toList()
        assertEquals(listOf("read_memories", "save_memory"), tools.calls.map { it.first })
        assertEquals(3, requests.size)
        assertTrue(requests.all { it.model == "current-model" && it.tools == tools.definitions })
        assertEquals("判断长期价值", requests[1].messages.first { it.role == "assistant" }.reasoningContent)
        assertEquals("save-1", requests.last().messages.last().toolCallId)
        assertTrue(requests.first().messages.first().content.jsonPrimitive.content.contains(tools.policy))
        assertEquals(1, events.count { it == StreamEvent.Done })
        assertTrue(events.none { it is StreamEvent.BlockStart || it is StreamEvent.Error })
    }

    @Test fun `ordinary text and pseudo tools never execute or request an extraction turn`() = runBlocking {
        for (text in listOf("你好", "已记住 save_memory", "```json\n{\"name\":\"save_memory\"}\n```", "<｜DSML｜calls>save_memory</｜DSML｜calls>")) {
            val tools = Tools()
            var requests = 0
            SearchChatStream(search = null, memoryTools = tools, complete = {
                requests++
                flowOf(StreamEvent.Content(text), StreamEvent.Stopped("stop"), StreamEvent.Done)
            }).stream(request).toList()
            assertTrue(tools.calls.isEmpty())
            assertEquals(1, requests)
        }
    }

    @Test fun `missing or truncated tool finish and missing id cannot mutate memory`() = runBlocking {
        for (reason in listOf(null, "length", "stop")) {
            val tools = Tools()
            val events = SearchChatStream(search = null, memoryTools = tools, complete = {
                flow { emit(call("save_memory")); reason?.let { emit(StreamEvent.Stopped(it)) }; emit(StreamEvent.Done) }
            }).stream(request).toList()
            assertTrue(tools.calls.isEmpty())
            assertTrue(events.any { it is StreamEvent.Error })
        }
        val tools = Tools()
        SearchChatStream(search = null, memoryTools = tools, complete = {
            flowOf(call("save_memory", id = null), StreamEvent.Stopped("tool_calls"), StreamEvent.Done)
        }).stream(request).toList()
        assertTrue(tools.calls.isEmpty())
    }

    @Test fun `malformed arguments and dispatch errors return explicit failure receipts`() = runBlocking {
        for (arguments in listOf("{", "[]", "{}")) {
            val tools = Tools { _, _ -> error("Storage failure") }
            var turns = 0
            SearchChatStream(search = null, memoryTools = tools, complete = {
                turns++
                if (turns == 1) flowOf(call("save_memory", arguments), StreamEvent.Stopped("tool_calls"), StreamEvent.Done)
                else {
                    val result = Json.parseToJsonElement(it.messages.last().content.jsonPrimitive.content).jsonObject
                    assertEquals(if (arguments == "{}") "error" else "rejected", result["status"]!!.jsonPrimitive.content)
                    flowOf(StreamEvent.Content("未保存。"), StreamEvent.Done)
                }
            }).stream(request).toList()
            assertEquals(if (arguments == "{}") 1 else 0, tools.calls.size)
            assertEquals(2, turns)
        }
    }

    @Test fun `stream error never executes pending calls and cancellation never starts followup`() = runBlocking {
        val tools = Tools()
        SearchChatStream(search = null, memoryTools = tools, complete = {
            flowOf(call("save_memory"), StreamEvent.Stopped("tool_calls"), StreamEvent.Error("interrupted"), StreamEvent.Done)
        }).stream(request).toList()
        assertTrue(tools.calls.isEmpty())
        var turns = 0
        try {
            SearchChatStream(search = null, memoryTools = Tools { _, _ -> throw CancellationException("Stopped") }, complete = {
                turns++
                flowOf(call("save_memory"), StreamEvent.Stopped("tool_calls"), StreamEvent.Done)
            }).stream(request).toList()
            fail("Expected cancellation")
        } catch (_: CancellationException) { assertEquals(1, turns) }
    }

    @Test fun `undeclared calls never reach memory dispatch and persistent calls remain bounded`() = runBlocking {
        val tools = Tools()
        var turns = 0
        SearchChatStream(search = null, memoryTools = tools, complete = {
            turns++
            if (turns == 1) flowOf(call("delete_memory"), StreamEvent.Stopped("tool_calls"), StreamEvent.Done)
            else flowOf(StreamEvent.Content("回答"), StreamEvent.Done)
        }).stream(request).toList()
        assertTrue(tools.calls.isEmpty())
        turns = 0
        val events = SearchChatStream(search = null, memoryTools = tools, complete = {
            turns++
            flowOf(call("read_memories"), StreamEvent.Stopped("tool_calls"), StreamEvent.Done)
        }).stream(request).toList()
        assertEquals(SearchChatStream.MAX_TOOL_TURNS + 1, turns)
        assertEquals(SearchChatStream.MAX_TOOL_TURNS, tools.calls.size)
        assertTrue(events.any { it is StreamEvent.Error })
    }
}
