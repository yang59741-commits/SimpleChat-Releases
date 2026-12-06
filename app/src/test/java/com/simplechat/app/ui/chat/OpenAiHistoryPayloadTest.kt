package com.simplechat.app.ui.chat

import com.simplechat.app.net.ChatApi
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 校验 OpenAI 兼容通道的历史载荷组装：
 * - 历史 assistant 消息绝不回传 `reasoning_content`（即便开启思考模式）；
 * - 仅续写前缀在思考开启时保留 `reasoning_content`；
 * - 压缩摘要按传入的前言文案作为独立 system 消息插入，且 TurnContext 只附着在当轮 user 消息上。
 */
class OpenAiHistoryPayloadTest {

    private val json = ChatApi.defaultJson()

    @Test
    fun `historical assistant messages omit reasoning_content even when thinking is enabled`() {
        val history = listOf(
            UiMessage(id = "u1", role = MessageRole.USER, content = "第一问"),
            UiMessage(
                id = "a1",
                role = MessageRole.ASSISTANT,
                content = "第一答",
                reasoning = "一段非常长的历史思维链，不该被回传给下一轮请求",
            ),
            UiMessage(id = "u2", role = MessageRole.USER, content = "第二问"),
            UiMessage(
                id = "a2",
                role = MessageRole.ASSISTANT,
                content = "第二答",
                reasoning = "另一段历史思维链",
            ),
            UiMessage(id = "u3", role = MessageRole.USER, content = "第三问"),
        )

        val payload = buildOpenAiRequestMessages(
            thinkingEnabled = true,
            turnContext = TurnContext(userMessageId = "u3", text = "长期记忆：喜欢简短回复"),
            system = "系统人设",
            summary = "此前讨论了架构方案",
            recapIntro = "【摘要】\n",
            path = history,
            prefix = null,
            assistantStickersEnabled = true,
        )

        assertEquals(7, payload.size)
        assertEquals("system", payload[0].role)
        assertEquals("系统人设", payload[0].content.jsonPrimitive.content)
        assertEquals("system", payload[1].role)
        assertEquals("【摘要】\n此前讨论了架构方案", payload[1].content.jsonPrimitive.content)

        val assistants = payload.filter { it.role == "assistant" }
        assertEquals(2, assistants.size)
        for (assistant in assistants) {
            assertNull(assistant.reasoningContent)
            val serialized = json.parseToJsonElement(json.encodeToString(assistant)).jsonObject
            assertFalse("reasoning_content" in serialized)
        }

        // TurnContext only attached to u3, not earlier user turns.
        assertFalse(payload[2].content.jsonPrimitive.content.contains("本轮应用背景"))
        assertFalse(payload[4].content.jsonPrimitive.content.contains("本轮应用背景"))
        assertTrue(payload[6].content.jsonPrimitive.content.contains("长期记忆：喜欢简短回复"))
    }

    @Test
    fun `continuation prefix preserves reasoning_content when thinking enabled while history stays clean`() {
        val history = listOf(
            UiMessage(id = "u1", role = MessageRole.USER, content = "写一首诗"),
            UiMessage(
                id = "a1",
                role = MessageRole.ASSISTANT,
                content = "旧版本回复",
                reasoning = "旧历史思考",
            ),
            UiMessage(id = "u2", role = MessageRole.USER, content = "继续写第二段"),
        )
        val prefix = UiMessage(
            id = "a2",
            role = MessageRole.ASSISTANT,
            content = "半截正文",
            reasoning = "当前续写思考",
            status = MessageStatus.STOPPED,
        )

        val withThinking = buildOpenAiRequestMessages(
            thinkingEnabled = true,
            turnContext = null,
            system = "",
            summary = null,
            recapIntro = "",
            path = history,
            prefix = prefix,
        )

        assertEquals(4, withThinking.size)
        // Historical assistant message drops reasoning_content.
        assertNull(withThinking[1].reasoningContent)
        // Continuation prefix retains reasoning_content and prefix=true.
        assertEquals("当前续写思考", withThinking[3].reasoningContent)
        assertEquals(true, withThinking[3].prefix)

        val withoutThinking = buildOpenAiRequestMessages(
            thinkingEnabled = false,
            turnContext = null,
            system = "",
            summary = null,
            recapIntro = "",
            path = history,
            prefix = prefix,
        )
        assertNull(withoutThinking[1].reasoningContent)
        assertNull(withoutThinking[3].reasoningContent)
        assertEquals(true, withoutThinking[3].prefix)
    }
}
