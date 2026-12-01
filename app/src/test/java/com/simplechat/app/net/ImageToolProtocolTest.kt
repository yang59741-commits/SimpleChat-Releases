package com.simplechat.app.net

import com.simplechat.app.media.ChatImageTools
import com.simplechat.app.media.ImageGeneration
import com.simplechat.app.media.ImageGenerationStatus
import com.simplechat.app.net.anthropic.*
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ImageToolProtocolTest {
    private fun memory() = object : MemoryTools {
        override val policy = "memory policy"
        override val definitions = listOf(ToolDto(function = buildJsonObject { put("name", "read_memories") }))
        override suspend fun execute(name: String, arguments: String) = "{\"status\":\"read\"}"
    }

    @Test fun `combined image and memory tools keep original owner dispatch`(): Unit = runBlocking {
        val tools = combineClientTools(memory(), ChatImageTools("画一张图", emptyMap()) { prompt, _ ->
            ImageGeneration(prompt = prompt, status = ImageGenerationStatus.SUCCEEDED)
        })!!
        assertEquals(listOf("read_memories", "generate_image"), tools.definitions.map { it.function["name"]!!.jsonPrimitive.content })
        assertTrue(tools.policy.contains("memory policy"))
        assertEquals("read", Json.parseToJsonElement(tools.execute("read_memories", "{}")).jsonObject["status"]!!.jsonPrimitive.content)
        assertTrue(tools.execute("unavailable", "{}").contains("rejected"))
        assertNull(combineClientTools(null))
        assertThrows(IllegalArgumentException::class.java) { combineClientTools(memory(), memory()) }
    }

    @Test fun `openai only executes complete image call and continues with receipt`() = runBlocking {
        for (finish in listOf("tool_calls", "length")) {
            var generated = 0
            var turns = 0
            val tools = combineClientTools(memory(), ChatImageTools("画一张图", emptyMap()) { prompt, _ ->
                generated++; ImageGeneration(id = "image-id", prompt = prompt, status = ImageGenerationStatus.SUCCEEDED)
            })!!
            val events = SearchChatStream(search = null, memoryTools = tools, complete = { next ->
                if (++turns == 1) flowOf(
                    StreamEvent.ToolCallDelta(ToolCallDeltaDto(0, "image-call", FunctionDeltaDto("generate_image", "{\"prompt\":\"cat\"}"))),
                    StreamEvent.Stopped(finish), StreamEvent.Done,
                ) else {
                    assertTrue(next.messages.last().content.toString().contains("image-id"))
                    flowOf(StreamEvent.Content("完成"), StreamEvent.Done)
                }
            }).stream(ChatRequestDto("model", emptyList(), true)).toList()
            assertEquals(if (finish == "tool_calls") 1 else 0, generated)
            assertEquals(finish != "tool_calls", events.any { it is StreamEvent.Error })
        }
    }

    @Test fun `anthropic combined tools execute image only after complete tool turn`() = runBlocking {
        for (completeTurn in listOf(true, false)) {
            var generated = 0
            var turns = 0
            val tools = combineClientTools(memory(), ChatImageTools("生成一张图", emptyMap()) { prompt, _ ->
                generated++; ImageGeneration(id = "image-id", prompt = prompt, status = ImageGenerationStatus.SUCCEEDED)
            })!!
            val events = AnthropicMemoryStream(tools) { next, receive -> flow {
                assertTrue(next.tools.any { it.name == "generate_image" })
                assertTrue(next.tools.any { it.name == "read_memories" })
                if (++turns == 1) {
                    receive("""data: {"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"img","name":"generate_image","input":{"prompt":"cat"}}}""")
                    receive("""data: {"type":"content_block_stop","index":0}""")
                    receive("""data: {"type":"message_delta","delta":{"stop_reason":"tool_use"}}""")
                    if (completeTurn) receive("""data: {"type":"message_stop"}""")
                } else {
                    assertTrue(next.messages.last().content.toString().contains("image-id"))
                    receive("""data: {"type":"message_stop"}""")
                }
                emit(StreamEvent.Done)
            } }.stream(AnthropicRequest("model", "system", emptyList(), AnthropicThinking.Disabled)).toList()
            assertEquals(if (completeTurn) 1 else 0, generated)
            assertEquals(!completeTurn, events.any { it is StreamEvent.Error })
        }
    }
}
