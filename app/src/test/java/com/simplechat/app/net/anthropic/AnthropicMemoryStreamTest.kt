package com.simplechat.app.net.anthropic

import com.simplechat.app.net.MemoryTools
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.StreamEvent
import com.simplechat.app.net.ToolDto
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class AnthropicMemoryStreamTest {
    private val request = AnthropicRequest("model", "system", emptyList(), AnthropicThinking.Enabled,
        tools = listOf(AnthropicTool.WebSearch, AnthropicTool.ReadUrl))
    private class Tools : MemoryTools {
        override val policy = "memory policy"
        override val definitions = listOf(ToolDto(function = buildJsonObject {
            put("name", "save_memory"); put("description", "save")
            put("parameters", buildJsonObject { put("type", "object") })
        }))
        var writes = 0
        override suspend fun execute(name: String, arguments: String): String {
            writes++
            assertEquals("save_memory", name)
            assertEquals("中文", Json.parseToJsonElement(arguments).jsonObject["content"]?.jsonPrimitive?.content)
            return "{\"status\":\"saved\"}"
        }
    }

    private fun toolFrames(name: String = "save_memory", stop: String = "tool_use", finish: Boolean = true) = buildList {
        add("""{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":"","signature":""}}""")
        add("""{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"consider"}}""")
        add("""{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"signed"}}""")
        add("""{"type":"content_block_stop","index":0}""")
        add("""{"type":"content_block_start","index":1,"content_block":{"type":"server_tool_use","id":"srv","name":"deepseek_read_url","kind":"read_link","input":{"url":"https://example.com"}}}""")
        add("""{"type":"content_block_stop","index":1}""")
        add("""{"type":"content_block_start","index":2,"content_block":{"type":"tool_use","id":"local","name":"$name","input":{}}}""")
        add("""{"type":"content_block_delta","index":2,"delta":{"type":"input_json_delta","partial_json":"{\"content\":\"中文\"}"}}""")
        add("""{"type":"content_block_stop","index":2}""")
        add("""{"type":"message_delta","delta":{"stop_reason":"$stop"}}""")
        if (finish) add("""{"type":"message_stop"}""")
    }

    private val searchResult = """{"type":"web_search_tool_result","tool_use_id":"srv","content":[{"type":"web_search_result","url":"https://example.test","title":"Example","encrypted_content":"fixture"}]}"""
    private fun serverPause(receive: (String) -> Unit) {
        receive("""data: {"type":"content_block_start","index":0,"content_block":$searchResult}""")
        receive("""data: {"type":"content_block_stop","index":0}""")
        receive("""data: {"type":"message_delta","delta":{"stop_reason":"pause_turn"}}""")
        receive("""data: {"type":"message_stop"}""")
    }

    @Test fun `a server pause after a local tool sends only the raw assistant turn and preserves accounting`() = runBlocking {
        val tools = Tools()
        var calls = 0
        val events = AnthropicMemoryStream(tools, resumeServerSearch = true) { next, receive -> flow {
            when (++calls) {
                1 -> toolFrames().forEach { receive("data: $it") }
                2 -> {
                    serverPause { receive(it) }
                    emit(StreamEvent.Stopped("pause_turn"))
                }
                else -> {
                    assertEquals(listOf("assistant", "user", "assistant"), next.messages.map { it.role })
                    assertEquals(Json.parseToJsonElement(searchResult), next.messages.last().content.jsonArray.single())
                    receive("""data: {"type":"message_stop"}""")
                    emit(StreamEvent.BlockStart(0, ReplyBlock.Text("final")))
                    emit(StreamEvent.Stopped("end_turn"))
                }
            }
            emit(StreamEvent.RequestCacheUsage(0, 0))
            emit(StreamEvent.Done)
        } }.stream(request).toList()
        assertEquals(1, tools.writes)
        assertEquals(3, calls)
        assertEquals(3, events.filterIsInstance<StreamEvent.RequestCacheUsage>().size)
        assertEquals(listOf("end_turn"), events.filterIsInstance<StreamEvent.Stopped>().map { it.reason })
        assertEquals(4, events.filterIsInstance<StreamEvent.BlockStart>().single().index)
        assertEquals(1, events.count { it == StreamEvent.Done })
    }

    @Test fun `repeated server pauses stop at the pause turn cap without client tools`() = runBlocking {
        assertEquals(2, AnthropicMemoryStream.MAX_PAUSE_TURNS)
        var calls = 0
        val events = AnthropicMemoryStream(null, resumeServerSearch = true) { _, receive -> flow {
            calls++
            serverPause { receive(it) }
            emit(StreamEvent.Stopped("pause_turn"))
            emit(StreamEvent.Done)
        } }.stream(request).toList()
        assertEquals(AnthropicMemoryStream.MAX_PAUSE_TURNS + 1, calls)
        assertEquals(1, events.filterIsInstance<StreamEvent.Error>().size)
        assertEquals(1, events.count { it == StreamEvent.Done })
        assertTrue(events.none { it is StreamEvent.Stopped })
    }

    @Test fun `two server pauses followed by end turn succeed while a third pause stops before tool turn cap`() = runBlocking {
        var okCalls = 0
        val okEvents = AnthropicMemoryStream(null, resumeServerSearch = true) { _, receive -> flow {
            okCalls++
            if (okCalls <= AnthropicMemoryStream.MAX_PAUSE_TURNS) {
                serverPause { receive(it) }
                emit(StreamEvent.Stopped("pause_turn"))
            } else {
                receive("""data: {"type":"message_delta","delta":{"stop_reason":"end_turn"}}""")
                receive("""data: {"type":"message_stop"}""")
                emit(StreamEvent.BlockStart(0, ReplyBlock.Text("done")))
                emit(StreamEvent.Stopped("end_turn"))
            }
            emit(StreamEvent.Done)
        } }.stream(request).toList()
        assertEquals(AnthropicMemoryStream.MAX_PAUSE_TURNS + 1, okCalls)
        assertTrue(okEvents.none { it is StreamEvent.Error })
        assertEquals(listOf("end_turn"), okEvents.filterIsInstance<StreamEvent.Stopped>().map { it.reason })

        val tools = Tools()
        var mixedCalls = 0
        val mixedEvents = AnthropicMemoryStream(tools, resumeServerSearch = true) { _, receive -> flow {
            mixedCalls++
            if (mixedCalls == 1) {
                toolFrames().forEach { receive("data: $it") }
            } else {
                serverPause { receive(it) }
                emit(StreamEvent.Stopped("pause_turn"))
            }
            emit(StreamEvent.Done)
        } }.stream(request).toList()
        assertEquals(1, tools.writes)
        // 1 client-tool turn + 2 pause continuations + 1 final pause that hits MAX_PAUSE_TURNS = 4 calls (< MAX_TOOL_TURNS + 1 = 7)
        assertEquals(1 + AnthropicMemoryStream.MAX_PAUSE_TURNS + 1, mixedCalls)
        assertEquals(1, mixedEvents.filterIsInstance<StreamEvent.Error>().size)
        assertEquals(1, mixedEvents.count { it == StreamEvent.Done })
    }

    @Test fun `native tools retain server capabilities native blocks and signed thinking on continuation`() = runBlocking {
        val tools = Tools()
        var turns = 0
        val events = AnthropicMemoryStream(tools) { next, receive -> flow {
            turns++
            assertEquals(listOf(AnthropicTool.WebSearch, AnthropicTool.ReadUrl), next.tools.take(2))
            assertEquals("save_memory", next.tools.last().name)
            assertTrue(next.system.contains(tools.policy))
            if (turns == 1) toolFrames().forEach { receive("data: $it") }
            else {
                val assistant = next.messages[next.messages.lastIndex - 1].content.jsonArray
                assertEquals("signed", assistant[0].jsonObject["signature"]?.jsonPrimitive?.content)
                assertEquals("consider", assistant[0].jsonObject["thinking"]?.jsonPrimitive?.content)
                assertEquals("srv", assistant[1].jsonObject["id"]?.jsonPrimitive?.content)
                assertEquals("中文", assistant[2].jsonObject["input"]?.jsonObject?.get("content")?.jsonPrimitive?.content)
                assertEquals("local", next.messages.last().content.jsonArray[0].jsonObject["tool_use_id"]?.jsonPrimitive?.content)
                emit(StreamEvent.BlockStart(0, ReplyBlock.Text("完成")))
                emit(StreamEvent.Stopped("end_turn"))
                receive("""data: {"type":"message_stop"}""")
            }
            emit(StreamEvent.Done)
        } }.stream(request).toList()
        assertEquals(1, tools.writes)
        assertEquals(2, turns)
        assertEquals(3, events.filterIsInstance<StreamEvent.BlockStart>().single().index)
        assertEquals(1, events.count { it == StreamEvent.Done })
    }

    @Test fun `incomplete and truncated tool responses cannot execute memory writes`() = runBlocking {
        for ((stop, finish) in listOf("tool_use" to false, "max_tokens" to true)) {
            val tools = Tools()
            val events = AnthropicMemoryStream(tools) { _, receive -> flow {
                toolFrames(stop = stop, finish = finish).forEach { receive("data: $it") }
                emit(StreamEvent.Done)
            } }.stream(request).toList()
            assertEquals(0, tools.writes)
            assertTrue(events.any { it is StreamEvent.Error })
        }
    }

    @Test fun `undeclared client tool returns rejection without execution`() = runBlocking {
        val tools = Tools()
        var turns = 0
        AnthropicMemoryStream(tools) { next, receive -> flow {
            if (++turns == 1) toolFrames(name = "erase_everything").forEach { receive("data: $it") }
            else {
                assertTrue(next.messages.last().content.toString().contains("rejected"))
                receive("""data: {"type":"message_stop"}""")
            }
            emit(StreamEvent.Done)
        } }.stream(request).toList()
        assertEquals(0, tools.writes)
        assertEquals(2, turns)
    }

    @Test fun `mixed tool batches observe earlier memory mutations`() = runBlocking {
        val names = listOf("delete_memory", "read_memories", "search_conversations")
        var remembered = true
        val tools = object : MemoryTools {
            override val policy = ""
            override val definitions = names.map { name -> ToolDto(function = buildJsonObject { put("name", name) }) }
            override suspend fun execute(name: String, arguments: String): String {
                if (name == "delete_memory") remembered = false
                return if (remembered) "old entry" else "empty"
            }
        }
        var turns = 0
        AnthropicMemoryStream(tools) { next, receive -> flow {
            if (++turns == 1) {
                names.forEachIndexed { index, name ->
                    receive("""data: {"type":"content_block_start","index":$index,"content_block":{"type":"tool_use","id":"call$index","name":"$name","input":{}}}""")
                    receive("""data: {"type":"content_block_stop","index":$index}""")
                }
                receive("""data: {"type":"message_delta","delta":{"stop_reason":"tool_use"}}""")
            } else {
                val read = next.messages.last().content.jsonArray[1].jsonObject
                assertEquals("empty", read.getValue("content").jsonPrimitive.content)
            }
            receive("""data: {"type":"message_stop"}""")
            emit(StreamEvent.Done)
        } }.stream(request).toList()
        assertEquals(2, turns)
    }

    @Test fun `ordinary response does not start another model request`() = runBlocking {
        val tools = Tools()
        var turns = 0
        AnthropicMemoryStream(tools) { _, receive -> flow {
            turns++
            receive("""data: {"type":"message_delta","delta":{"stop_reason":"end_turn"}}""")
            receive("""data: {"type":"message_stop"}""")
            emit(StreamEvent.Done)
        } }.stream(request).toList()
        assertEquals(1, turns)
        assertEquals(0, tools.writes)
    }

    @Test fun `client declaration omits type and retains server tool declaration`() = runBlocking {
        AnthropicMemoryStream(Tools()) { next, receive -> flow {
            val payload = ChatApi.defaultJson().encodeToJsonElement(AnthropicRequest.serializer(), next).jsonObject
            val declarations = payload.getValue("tools").jsonArray
            assertEquals("deepseek_web_search", declarations[0].jsonObject.getValue("type").jsonPrimitive.content)
            assertFalse(declarations.last().jsonObject.containsKey("type"))
            assertEquals("object", declarations.last().jsonObject.getValue("input_schema").jsonObject.getValue("type").jsonPrimitive.content)
            receive("""data: {"type":"message_stop"}""")
            emit(StreamEvent.Done)
        } }.stream(request).toList()
        Unit
    }

    @Test fun `tool loops terminate and a response error prevents side effects`() = runBlocking {
        val tools = Tools()
        var turns = 0
        val events = AnthropicMemoryStream(tools, terminalText = { "tools finished" }) { next, receive -> flow {
            turns++
            val wire = Json.parseToJsonElement(next.toWireJson(ChatApi.defaultJson())).jsonObject
            if (turns == com.simplechat.app.net.SearchChatStream.MAX_TOOL_TURNS + 1) {
                assertFalse("tool_choice" in wire)
                assertFalse("tools" in wire)
            } else assertFalse("tool_choice" in wire)
            toolFrames().forEach { receive("data: $it") }
            emit(StreamEvent.Done)
        } }.stream(request).toList()
        assertEquals(com.simplechat.app.net.SearchChatStream.MAX_TOOL_TURNS + 1, turns)
        assertEquals(com.simplechat.app.net.SearchChatStream.MAX_TOOL_TURNS, tools.writes)
        assertEquals("tools finished", events.filterIsInstance<StreamEvent.Content>().last().text)
        assertEquals(StreamEvent.Done, events.last())
        assertTrue(events.none { it is StreamEvent.Error })
        val failedTools = Tools()
        AnthropicMemoryStream(failedTools) { _, receive -> flow {
            toolFrames().forEach { receive("data: $it") }
            emit(StreamEvent.Error("service failed"))
        } }.stream(request).toList()
        assertEquals(0, failedTools.writes)
    }

    @Test fun `a delta after block stop cannot authorize stale tool arguments`() = runBlocking {
        val tools = Tools()
        val events = AnthropicMemoryStream(tools) { _, receive -> flow {
            for (frame in toolFrames()) {
                receive("data: $frame")
                if (frame.contains("content_block_stop") && frame.contains("\"index\":2")) {
                    receive("""data: {"type":"content_block_delta","index":2,"delta":{"type":"input_json_delta","partial_json":"{}"}}""")
                }
            }
            emit(StreamEvent.Done)
        } }.stream(request).toList()
        assertEquals(0, tools.writes)
        assertTrue(events.any { it is StreamEvent.Error })
    }

    @Test fun `malformed tool json and unclosed blocks remain incomplete`() {
        val receipt = NativeTurn()
        toolFrames().filterNot { it.contains("content_block_stop") && it.contains("\"index\":2") }
            .forEach { receipt.receive("data: $it") }
        assertFalse(receipt.isComplete)
        val malformed = NativeTurn()
        toolFrames().map { if (it.contains("partial_json"))
            """{"type":"content_block_delta","index":2,"delta":{"type":"input_json_delta","partial_json":"{"}}""" else it
        }.forEach { malformed.receive("data: $it") }
        assertFalse(malformed.isComplete)
    }

    @Test fun `EOF without terminal frame reports an interrupted ordinary response`() = runBlocking {
        val tools = Tools()
        val events = AnthropicMemoryStream(tools) { _, receive -> flow {
            receive("""data: {"type":"message_delta","delta":{"stop_reason":"end_turn"}}""")
            emit(StreamEvent.Done)
        } }.stream(request).toList()
        assertTrue(events.any { it is StreamEvent.Error })
        assertEquals(0, tools.writes)
    }

    @Test fun `empty partial_json on read_memories succeeds with empty object`() = runBlocking {
        val observedArgs = mutableListOf<String>()
        val readTools = object : MemoryTools {
            override val policy = "read policy"
            override val definitions = listOf(ToolDto(function = buildJsonObject {
                put("name", "read_memories")
                put("parameters", buildJsonObject { put("type", "object") })
            }))
            override suspend fun execute(name: String, arguments: String): String {
                assertEquals("read_memories", name)
                observedArgs += arguments
                return """{"status":"ok","entries":[]}"""
            }
        }
        var turns = 0
        val events = AnthropicMemoryStream(readTools) { _, receive -> flow {
            if (++turns == 1) {
                receive("""data: {"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"call-read","name":"read_memories","input":{}}}""")
                receive("""data: {"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":""}}""")
                receive("""data: {"type":"content_block_stop","index":0}""")
                receive("""data: {"type":"message_delta","delta":{"stop_reason":"tool_use"}}""")
                receive("""data: {"type":"message_stop"}""")
            } else {
                receive("""data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""")
                receive("""data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"已读完"}}""")
                receive("""data: {"type":"content_block_stop","index":0}""")
                receive("""data: {"type":"message_stop"}""")
                emit(StreamEvent.BlockStart(0, ReplyBlock.Text("已读完")))
                emit(StreamEvent.Stopped("end_turn"))
            }
            emit(StreamEvent.Done)
        } }.stream(request).toList()
        assertEquals(2, turns)
        assertEquals(listOf("{}"), observedArgs)
        assertTrue(events.none { it is StreamEvent.Error })
    }

    @Test fun `JsonNull in signature and partial_json does not corrupt fields into literal null`() {
        val receipt = NativeTurn()
        listOf(
            """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":"","signature":null}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"step"}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"sig-real"}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":null}}""",
            """{"type":"content_block_stop","index":0}""",
            """{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"call-1","name":"save_memory","input":{}}}""",
            """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":null}}""",
            """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{\"content\":\"中文\"}"}}""",
            """{"type":"content_block_stop","index":1}""",
            """{"type":"message_delta","delta":{"stop_reason":"tool_use"}}""",
            """{"type":"message_stop"}""",
        ).forEach { receipt.receive("data: $it") }

        assertTrue(receipt.isComplete)
        assertEquals("sig-real", receipt.blocks[0]!!["signature"]!!.jsonPrimitive.content)
        assertEquals("中文", receipt.blocks[1]!!["input"]!!.jsonObject["content"]!!.jsonPrimitive.content)
    }

    @Test fun `DONE sentinel finishes plain text cleanly while still blocking unauthorized tool side effects`() = runBlocking {
        // 1. Plain text ending with [DONE] (no message_stop) completes without error.
        val tools = Tools()
        val textEvents = AnthropicMemoryStream(tools) { _, receive -> flow {
            receive("""data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""")
            receive("""data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"普通回复"}}""")
            receive("""data: {"type":"content_block_stop","index":0}""")
            receive("""data: [DONE]""")
            emit(StreamEvent.BlockStart(0, ReplyBlock.Text("普通回复")))
            emit(StreamEvent.Done)
        } }.stream(request).toList()
        assertTrue(textEvents.none { it is StreamEvent.Error })
        assertEquals(0, tools.writes)

        // 2. Tool use ending with [DONE] (no message_stop) refuses to execute side effects and emits an error.
        val blockedTools = Tools()
        val toolEvents = AnthropicMemoryStream(blockedTools) { _, receive -> flow {
            toolFrames(finish = false).forEach { receive("data: $it") }
            receive("""data: [DONE]""")
            emit(StreamEvent.Done)
        } }.stream(request).toList()
        assertEquals(0, blockedTools.writes)
        assertTrue(toolEvents.any { it is StreamEvent.Error })
    }

    @Test fun `cacheablePolicy propagates into cacheableSystem while dynamicPolicy remains uncached`() = runBlocking {
        val staticPolicy = "STATIC_MEMORY_POLICY " + "规".repeat(600)
        val dynamicTail = "DYNAMIC_TURN_SLOT_ID=slot-42"
        val splitTools = object : MemoryTools {
            override val cacheablePolicy = staticPolicy
            override val dynamicPolicy = dynamicTail
            override val policy = "$staticPolicy\n\n$dynamicTail"
            override val definitions = listOf(ToolDto(function = buildJsonObject {
                put("name", "save_memory")
                put("description", "Save durable user memory entry " + "d".repeat(500))
                put("parameters", buildJsonObject { put("type", "object") })
            }))
            override suspend fun execute(name: String, arguments: String): String = """{"status":"ok"}"""
        }
        val cachingRequest = AnthropicRequest(
            model = "claude-sonnet-4-5",
            system = "Base persona\n\nExisting dynamic note",
            cacheableSystem = "Base persona",
            messages = listOf(AnthropicMessageParam("user", JsonPrimitive("hi"))),
            thinking = AnthropicThinking.Disabled,
            promptCaching = true,
            nativeClaude = true,
        )
        var captured: AnthropicRequest? = null
        AnthropicMemoryStream(splitTools) { next, receive -> flow {
            captured = next
            receive("""data: {"type":"message_stop"}""")
            emit(StreamEvent.Done)
        } }.stream(cachingRequest).toList()

        val req = captured!!
        assertEquals("Base persona\n\n$staticPolicy", req.cacheableSystem)
        assertTrue(req.system.startsWith(req.cacheableSystem))
        assertTrue(req.system.contains("Existing dynamic note"))
        assertTrue(req.system.contains(dynamicTail))
        assertFalse(req.cacheableSystem.contains(dynamicTail))

        val wire = Json.parseToJsonElement(req.toWireJson(ChatApi.defaultJson())).jsonObject
        val systemBlocks = wire["system"]!!.jsonArray
        assertEquals(2, systemBlocks.size)
        assertEquals(req.cacheableSystem, systemBlocks[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("ephemeral", systemBlocks[0].jsonObject["cache_control"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertFalse("cache_control" in systemBlocks[1].jsonObject)
        assertTrue(systemBlocks[1].jsonObject["text"]!!.jsonPrimitive.content.contains(dynamicTail))
    }
}
