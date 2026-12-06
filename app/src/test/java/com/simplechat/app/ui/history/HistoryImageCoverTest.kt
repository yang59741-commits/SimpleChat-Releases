package com.simplechat.app.ui.history

import com.simplechat.app.data.Attachment
import com.simplechat.app.media.ImageGeneration
import com.simplechat.app.media.ImageGenerationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class HistoryImageCoverTest {

    private fun imageAttachment(name: String, path: String = "image-history/$name.png") = Attachment(
        kind = Attachment.Kind.IMAGE,
        name = name,
        mime = "image/png",
        data = "",
        path = path,
    )

    @Test
    fun picksEarliestSucceededGeneratedImagePerConversation() {
        val first = imageAttachment("first")
        val second = imageAttachment("second")
        val failedImg = imageAttachment("failed")
        val otherFirst = imageAttachment("other-first")

        val records = listOf(
            // 较晚生成的图排在前面，依然应取最早生成的那张
            ImageGeneration(
                id = "g-2",
                prompt = "second prompt",
                image = second,
                status = ImageGenerationStatus.SUCCEEDED,
                createdAt = 2_000L,
                sourceConversationId = "conv-a",
            ),
            // 更早但失败/未成功且不应覆盖有效首图
            ImageGeneration(
                id = "g-0",
                prompt = "failed attempt",
                image = failedImg,
                status = ImageGenerationStatus.FAILED,
                createdAt = 500L,
                sourceConversationId = "conv-a",
            ),
            ImageGeneration(
                id = "g-1",
                prompt = "first prompt",
                image = first,
                status = ImageGenerationStatus.SUCCEEDED,
                createdAt = 1_000L,
                sourceConversationId = "conv-a",
            ),
            ImageGeneration(
                id = "g-running",
                prompt = "running attempt",
                image = null,
                status = ImageGenerationStatus.RUNNING,
                createdAt = 800L,
                sourceConversationId = "conv-empty",
            ),
            ImageGeneration(
                id = "g-blank",
                prompt = "no conversation",
                image = otherFirst,
                status = ImageGenerationStatus.SUCCEEDED,
                createdAt = 900L,
                sourceConversationId = "",
            ),
            ImageGeneration(
                id = "g-other",
                prompt = "other conv",
                image = otherFirst,
                status = ImageGenerationStatus.SUCCEEDED,
                createdAt = 3_000L,
                sourceConversationId = "conv-b",
            ),
        )

        val covers = firstGeneratedImageByConversation(records)
        assertEquals(mapOf("conv-a" to first, "conv-b" to otherFirst), covers)
        assertFalse("conv-empty" in covers)
        assertFalse("" in covers)
    }
}
