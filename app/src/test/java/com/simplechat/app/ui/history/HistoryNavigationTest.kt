package com.simplechat.app.ui.history

import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.media.ImageGeneration
import com.simplechat.app.media.ImageGenerationState
import com.simplechat.app.media.ImageGenerationStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryNavigationTest {
    private val studio = ConversationEntity(
        id = "studio", title = "Drawing", mode = "CREATIVE", provider = "", model = "",
        createdAt = 1L, updatedAt = 1L, imageChat = true,
    )
    private val drawing = ImageGeneration(
        id = "draw", prompt = "flower", sourceConversationId = studio.id,
        sourceMessageId = "prompt", resultMessageId = "output", status = ImageGenerationStatus.FAILED,
    )
    private val history = ImageGenerationState(loading = false, loaded = true, records = listOf(drawing))

    @Test fun drawerAndSearchRecognizeOnlyMessagesVisibleInTheSelectedStudio() {
        assertTrue(history.hasStudioHistoryTarget(studio, null))
        assertTrue(history.hasStudioHistoryTarget(studio, "prompt"))
        assertTrue(history.hasStudioHistoryTarget(studio, "output"))
        assertFalse(history.hasStudioHistoryTarget(studio, "text-only"))
        assertFalse(history.hasStudioHistoryTarget(studio.copy(id = "another"), "output"))
    }

    @Test fun ordinaryChatsWithPicturesAndOldChatsWithoutStudioRecordsOpenInChat() {
        assertFalse(history.hasStudioHistoryTarget(studio.copy(imageChat = false), null))
        assertFalse(history.hasStudioHistoryTarget(studio.copy(imageChat = null), "output"))
        assertFalse(history.copy(records = emptyList()).hasStudioHistoryTarget(studio, null))
    }

    @Test fun pendingFirstDrawingCanAlreadyOpenInStudio() {
        val pending = drawing.copy(status = ImageGenerationStatus.RUNNING)
        val starting = history.copy(records = emptyList(), pendingRequests = listOf(pending))
        assertTrue(starting.hasStudioHistoryTarget(studio, null))
        assertTrue(starting.hasStudioHistoryTarget(studio, pending.resultMessageId))
    }
}
