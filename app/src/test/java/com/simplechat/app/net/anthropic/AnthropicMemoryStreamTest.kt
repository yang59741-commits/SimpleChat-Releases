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
        val events = AnthropicMemoryStream(tools) { _, receive -> flow {
            turns++
            toolFrames().forEach { receive("data: $it") }
            emit(StreamEvent.Done)
        } }.stream(request).toList()
        assertEquals(com.simplechat.app.net.SearchChatStream.MAX_TOOL_TURNS + 1, turns)
        assertEquals(com.simplechat.app.net.SearchChatStream.MAX_TOOL_TURNS, tools.writes)
        assertTrue(events.any { it is StreamEvent.Error })
        val failedTools = Tools()
        AnthropicMemoryStream(failedTools) { _, receive -> flow {
            toolFrames().forEach { receive("data: $it") }
            emit(StreamEvent.Error("service failed"))
        } }.stream(request).toList()
        assertEquals(0, failedTools.writes)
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
}
