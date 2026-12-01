package com.simplechat.app.media

import com.simplechat.app.data.Attachment
import org.junit.Assert.*
import org.junit.Test

class VisionDescriptionsTest {
    @Test fun `vision description remains a text attachment for later turns and backups`() {
        val description = VisionDescriptions.attachment(0, "图片中有一只黑猫")
        assertTrue(VisionDescriptions.isDescription(description))
        assertFalse(description.isImage)
        assertTrue(description.toPromptBlock().contains("图片中有一只黑猫"))
        assertFalse(VisionDescriptions.isDescription(Attachment(Attachment.Kind.TEXT, "notes.txt", data = "原文")))
    }

    @Test fun `vision prompt asks for visual evidence relevant to the user question`() {
        val prompt = VisionDescriptions.prompt("图中标牌写了什么？")
        assertTrue(prompt.contains("图中标牌写了什么？"))
        assertTrue(prompt.contains("不要代替主聊天助手回答"))
    }

    @Test fun `replacing an image invalidates descriptions even with the same image count`() {
        val image = Attachment(Attachment.Kind.IMAGE, "photo.png", "image/png", "AQID")
        val description = VisionDescriptions.attachment(0, "旧图")
        val previous = listOf(image, description)
        assertEquals(previous, VisionDescriptions.afterEdit(previous, previous))
        val replacement = image.copy(data = "BAUG")
        assertEquals(listOf(replacement), VisionDescriptions.afterEdit(previous, listOf(replacement, description)))
        assertEquals(emptyList<Attachment>(), VisionDescriptions.afterEdit(previous, listOf(description)))
    }

    @Test fun `saving descriptions replaces previous results instead of duplicating them`() {
        val image = Attachment(Attachment.Kind.IMAGE, "photo.png", "image/png", "AQID")
        val old = VisionDescriptions.attachment(0, "旧描述")
        val fresh = VisionDescriptions.attachment(0, "新描述")
        assertEquals(listOf(image, fresh), VisionDescriptions.replace(listOf(image, old), listOf(fresh)))
    }
}
