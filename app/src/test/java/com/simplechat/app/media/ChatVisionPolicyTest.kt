package com.simplechat.app.media

import com.simplechat.app.data.Attachment
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.ChatRequestDto
import com.simplechat.app.net.OutMessageDto
import com.simplechat.app.net.anthropic.AnthropicRequest
import com.simplechat.app.ui.chat.MessageRole
import com.simplechat.app.ui.chat.UiMessage
import com.simplechat.app.ui.chat.buildAnthropicRequest
import com.simplechat.app.ui.chat.userContent
import org.junit.Assert.*
import org.junit.Test

class ChatVisionPolicyTest {
    @Test fun `deepseek routing follows model name including gateway namespaces`() {
        listOf(
            "deepseek",
            "deepseek-flash",
            "deepseek-v4-pro",
            "deepseek/deepseek-flash",
            "monetwl/deepseek-v4-pro",
            "gateway/vendor/DeepSeek-V4-Pro",
            " DEEPSEEK-FLASH ",
        ).forEach { assertTrue(it, isDeepSeekModel(it)) }

        listOf(
            "",
            "glm-5.3",
            "deepseek/glm-5.3",
            "qwen-vl",
            "gateway/not-deepseek-flash",
            "deepseekish",
        ).forEach { assertFalse(it, isDeepSeekModel(it)) }
    }

    @Test fun `direct vision selects by image ordinal and keeps the uncached middle image and normal text in order`() {
        val inline = Attachment(Attachment.Kind.IMAGE, "inline.png", "image/png", "AQID")
        val stored = Attachment(Attachment.Kind.IMAGE, "stored.png", "image/png", "", path = "stored.png")
        val notes = Attachment(Attachment.Kind.TEXT, "notes.txt", data = "用户资料")
        val last = inline.copy(name = "third.png", data = "BwgJ")
        val firstDescription = VisionDescriptions.attachment(0, "第一张")
        val lastDescription = VisionDescriptions.attachment(2, "第三张")
        val attachments = listOf(inline, firstDescription, notes, stored, last, lastDescription)

        assertEquals(listOf(firstDescription, notes, stored, lastDescription), directVisionAttachments(attachments))
        assertEquals(listOf(inline, stored, last), attachments.filter { it.isImage })
    }

    @Test fun `switching to direct vision and back preserves relay cache and original images`() {
        val image = Attachment(Attachment.Kind.IMAGE, "photo.png", "image/png", "AQID")
        val description = VisionDescriptions.attachment(0, "已有识图结果")
        val saved = VisionDescriptions.replace(listOf(image), listOf(description))

        assertEquals(listOf(description), directVisionAttachments(saved))
        assertEquals(listOf(description), saved.filterNot { it.isImage })
        assertEquals(listOf(image, description), saved)
    }

    @Test fun `direct vision preserves descriptions from backups without an original image`() {
        val notes = Attachment(Attachment.Kind.TEXT, "notes.txt", data = "用户资料")
        val saved = listOf(VisionDescriptions.attachment(0, "旧缓存"), notes)

        assertEquals(saved, directVisionAttachments(saved))
        assertEquals(emptyList<Attachment>(), directVisionAttachments(emptyList()))
    }

    @Test fun `both protocols send new image bytes and only the description for an already recognized image`() {
        val image = Attachment(Attachment.Kind.IMAGE, "photo.png", "image/png", "AQID")
        val notes = Attachment(Attachment.Kind.TEXT, "notes.txt", data = "ordinary-notes")
        val recognized = image.copy(name = "recognized.png", data = "BAUG")
        val saved = listOf(image, notes, recognized, VisionDescriptions.attachment(1, "cached-relay-result"))
        val direct = directVisionAttachments(saved)
        val json = ChatApi.defaultJson()
        val openAi = json.encodeToString(ChatRequestDto.serializer(), ChatRequestDto(
            model = "native-vision", messages = listOf(OutMessageDto("user", userContent("question", direct))), stream = true,
        ))
        val anthropic = json.encodeToString(AnthropicRequest.serializer(), buildAnthropicRequest(
            model = "native-vision", systemPrompt = "assistant",
            path = listOf(UiMessage("user", MessageRole.USER, "question", attachments = direct, model = null)),
            searchEnabled = false, thinkingEnabled = false, requestTitle = false, latestReminder = null,
        ))

        assertTrue(openAi.contains("data:image/png;base64,AQID"))
        assertTrue(anthropic.contains("\"type\":\"image\""))
        assertTrue(anthropic.contains("\"data\":\"AQID\""))
        listOf(openAi, anthropic).forEach {
            assertTrue(it.contains("ordinary-notes"))
            assertTrue(it.contains("cached-relay-result"))
            assertFalse(it.contains(recognized.data))
        }
        assertTrue(isDeepSeekModel("gateway/deepseek-flash"))
        assertTrue(saved.any(VisionDescriptions::isDescription))
        val relay = userContent("question", saved.filterNot { it.isImage }).toString()
        assertTrue(relay.contains("cached-relay-result"))
        assertFalse(relay.contains("data:image"))
    }
}
