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

    @Test fun `ambiguous tool call IDs and missing payloads fail before dispatch`() = runBlocking {
        val tools = Tools()
        for (deltas in listOf(emptyList(), listOf(
            call("save_memory", id = "duplicate"),
            StreamEvent.ToolCallDelta(ToolCallDeltaDto(1, "duplicate", FunctionDeltaDto("read_memories", "{}"))),
        ))) {
            val events = SearchChatStream(search = null, memoryTools = tools, complete = {
                flow {
                    deltas.forEach { emit(it) }
                    emit(StreamEvent.Stopped("tool_calls"))
                    emit(StreamEvent.Done)
                }
            }).stream(request).toList()
            assertTrue(events.any { it is StreamEvent.Error })
            assertTrue(tools.calls.isEmpty())
        }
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
        val events = SearchChatStream(search = null, memoryTools = tools, terminalText = { "tools finished" }, complete = {
            turns++
            flowOf(call("read_memories"), StreamEvent.Stopped("tool_calls"), StreamEvent.Done)
        }).stream(request).toList()
        assertEquals(SearchChatStream.MAX_TOOL_TURNS + 1, turns)
        assertEquals(SearchChatStream.MAX_TOOL_TURNS, tools.calls.size)
        assertEquals("tools finished", events.filterIsInstance<StreamEvent.Content>().last().text)
        assertEquals(StreamEvent.Done, events.last())
        assertTrue(events.none { it is StreamEvent.Error })
    }

    @Test fun `repeated id and name deltas blank arguments reasoning without thinking flag and extra_content survive tool round`() = runBlocking {
        val tools = Tools { name, args ->
            if (name == "read_memories") """{"status":"ok","entries":[]}""" else """{"status":"saved"}"""
        }
        val extra = buildJsonObject {
            put("google", buildJsonObject { put("thought_signature", "gem-sig-1") })
        }
        val requests = mutableListOf<ChatRequestDto>()
        val events = SearchChatStream(search = null, memoryTools = tools, complete = { req ->
            requests += req
            when (requests.size) {
                1 -> flowOf(
                    StreamEvent.Reasoning("先读一下记忆"),
                    StreamEvent.ToolCallDelta(ToolCallDeltaDto(0, "call-dup", FunctionDeltaDto("read_memories", ""), extra)),
                    // Relay repeats identical id and name on a subsequent chunk with blank arguments.
                    StreamEvent.ToolCallDelta(ToolCallDeltaDto(0, "call-dup", FunctionDeltaDto("read_memories", ""), null)),
                    StreamEvent.Stopped("tool_calls"),
                    StreamEvent.Done,
                )
                else -> flowOf(StreamEvent.Content("完成"), StreamEvent.Stopped("stop"), StreamEvent.Done)
            }
        }).stream(request.copy(thinking = null)).toList()

        assertTrue(events.none { it is StreamEvent.Error })
        assertEquals(listOf("read_memories" to "{}"), tools.calls)
        val assistantMsg = requests[1].messages.first { it.role == "assistant" }
        assertEquals("先读一下记忆", assistantMsg.reasoningContent)
        val toolCall = assistantMsg.toolCalls!!.single()
        assertEquals("call-dup", toolCall.id)
        assertEquals("read_memories", toolCall.function.name)
        assertEquals("{}", toolCall.function.arguments)
        assertEquals(extra, toolCall.extraContent)
        assertEquals("call-dup", requests[1].messages.last().toolCallId)
    }

    @Test fun `final wrap-up turn omits tool schemas and tool choice`() = runBlocking {
        val tools = Tools { _, _ -> """{"status":"ok"}""" }
        val requests = mutableListOf<ChatRequestDto>()
        val events = SearchChatStream(search = null, memoryTools = tools, complete = { req ->
            requests += req
            if (requests.size <= SearchChatStream.MAX_TOOL_TURNS) {
                flowOf(call("read_memories", "", "call-${requests.size}"), StreamEvent.Stopped("tool_calls"), StreamEvent.Done)
            } else {
                flowOf(StreamEvent.Content("总结完毕"), StreamEvent.Stopped("stop"), StreamEvent.Done)
            }
        }).stream(request).toList()

        assertTrue(events.none { it is StreamEvent.Error })
        assertEquals(SearchChatStream.MAX_TOOL_TURNS + 1, requests.size)
        assertEquals("auto", requests.first().toolChoice)
        assertEquals(null, requests.last().toolChoice)
        assertEquals(null, requests.last().tools)
    }
}
