package com.simplechat.app.ui.chat

import com.simplechat.app.data.Attachment
import com.simplechat.app.media.VisionDescriptions
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.MessageContent
import com.simplechat.app.net.OutMessageDto
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.anthropic.AnthropicRequest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class GeneratedImageContextTest {
    private val image = Attachment(Attachment.Kind.IMAGE, "result.png", "image/png", "AQID")
    private val notes = Attachment(Attachment.Kind.TEXT, "notes.txt", data = "ordinary notes")

    @Test fun `generated assistant originals become adjacent user context without changing saved messages`() {
        val user = UiMessage("user", MessageRole.USER, "画一张图")
        val assistant = UiMessage("assistant", MessageRole.ASSISTANT, "已经生成", listOf(image, notes),
            reasoning = "reasoning", timeline = listOf(ReplyBlock.Text("已经生成")))
        val question = UiMessage("question", MessageRole.USER, "请修改背景")
        val input = listOf(user, assistant, question)
        val context = generatedImageContext(input)

        assertEquals(listOf("user", "assistant", "assistant-image-context", "question"), context.map { it.id })
        assertSame(user, context.first())
        assertSame(question, context.last())
        assertTrue(context[1].attachments.isEmpty())
        assertEquals(assistant.reasoning, context[1].reasoning)
        assertEquals(assistant.timeline, context[1].timeline)
        assertEquals(MessageRole.USER, context[2].role)
        assertEquals(listOf(image, notes), context[2].attachments)
        assertEquals(listOf(image, notes), assistant.attachments)
        assertEquals(3, input.size)
    }

    @Test fun `relay descriptions and text attachments survive after original image conversion`() {
        val cached = VisionDescriptions.attachment(0, "cached vision detail")
        val assistant = UiMessage("assistant", MessageRole.ASSISTANT, "", listOf(cached, notes))
        val context = generatedImageContext(listOf(assistant))
        assertEquals("图片已生成", context.first().content)
        assertEquals(listOf(cached, notes), context.last().attachments)
        val content = userContent(context.last().content, context.last().attachments).jsonPrimitive.content
        assertTrue(content.contains("cached vision detail"))
        assertTrue(content.contains("ordinary notes"))
    }

    @Test fun `ordinary user attachments and old assistant text remain unchanged`() {
        val user = UiMessage("user", MessageRole.USER, "question", listOf(image, notes))
        val assistant = UiMessage("old", MessageRole.ASSISTANT, "old answer")
        val context = generatedImageContext(listOf(user, assistant))
        assertEquals(listOf(user, assistant), context)
        assertSame(user, context[0])
        assertSame(assistant, context[1])
        assertTrue(generatedImageContext(emptyList()).isEmpty())
    }

    @Test fun `openai and anthropic serialize generated images only as user input and preserve notes`() {
        val context = generatedImageContext(listOf(UiMessage("result", MessageRole.ASSISTANT, "结果", listOf(image, notes))))
        val openAi = context.map { message -> OutMessageDto(
            role = if (message.role == MessageRole.USER) "user" else "assistant",
            content = if (message.attachments.isEmpty()) MessageContent.text(message.content)
                else userContent(message.content, message.attachments),
        ) }
        assertTrue(openAi.first().content is JsonPrimitive)
        assertEquals("assistant", openAi.first().role)
        assertEquals("user", openAi.last().role)
        assertTrue(openAi.last().content.toString().contains("data:image/png;base64,AQID"))
        assertTrue(openAi.last().content.toString().contains("ordinary notes"))

        val request = buildAnthropicRequest("model", "assistant", context, false, false, false, null)
        val encoded = ChatApi.defaultJson().encodeToString(AnthropicRequest.serializer(), request)
        assertEquals("assistant", request.messages.first().role)
        assertFalse(request.messages.first().content.toString().contains("\"type\":\"image\""))
        assertEquals("user", request.messages.last().role)
        assertTrue(request.messages.last().content.toString().contains("\"type\":\"image\""))
        assertTrue(encoded.contains("\"data\":\"AQID\""))
        assertTrue(encoded.contains("ordinary notes"))
    }
}
