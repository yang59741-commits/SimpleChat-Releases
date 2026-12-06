package com.simplechat.app.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveUpdatePlannerTest {

    @Test
    fun summarizeReturnsNullWhenNoTasksActive() {
        assertNull(LiveUpdatePlanner.summarize(emptyList(), emptyList(), nowMs = 10_000L))
    }

    @Test
    fun summarizePrefersMostRecentlyUpdatedChatTaskOverImageTask() {
        val olderChat = ActiveChatTask(
            conversationId = "c1",
            title = "Older chat",
            phase = ChatStreamPhase.THINKING,
            startedAtMs = 1_000L,
            updatedAtMs = 2_000L,
        )
        val newerChat = ActiveChatTask(
            conversationId = "c2",
            title = "Web search chat",
            phase = ChatStreamPhase.SEARCHING,
            startedAtMs = 1_500L,
            updatedAtMs = 5_000L,
            searchSourceCount = 6,
        )
        val image = ActiveImageTask(
            id = "img1",
            conversationId = "c3",
            prompt = "A warm watercolor notebook",
            startedAtMs = 4_000L,
        )

        val summary = LiveUpdatePlanner.summarize(listOf(olderChat, newerChat), listOf(image), nowMs = 8_500L)
        assertNotNull(summary)
        requireNotNull(summary)
        assertEquals(LiveTaskKind.CHAT, summary.kind)
        assertEquals("c2", summary.conversationId)
        assertEquals(3, summary.taskCount)
        assertEquals(ChatStreamPhase.SEARCHING, summary.chatPhase)
        assertEquals(ChatStreamPhase.SEARCHING.progress, summary.progress)
        assertEquals(6, summary.searchSourceCount)
        assertEquals(7, summary.elapsedSeconds)
    }

    @Test
    fun imageGenerationStagesAdvanceMonotonicallyWithElapsedTime() {
        assertEquals(ImageGenStage.COMPOSING, LiveUpdatePlanner.imageStageForElapsed(0))
        assertEquals(ImageGenStage.COMPOSING, LiveUpdatePlanner.imageStageForElapsed(9))
        assertEquals(ImageGenStage.COLORING, LiveUpdatePlanner.imageStageForElapsed(10))
        assertEquals(ImageGenStage.COLORING, LiveUpdatePlanner.imageStageForElapsed(21))
        assertEquals(ImageGenStage.REFINING, LiveUpdatePlanner.imageStageForElapsed(22))

        val task = ActiveImageTask(id = "i1", conversationId = "c1", prompt = "  Sunset cat  ", startedAtMs = 1_000L)
        val summary = LiveUpdatePlanner.summarize(emptyList(), listOf(task), nowMs = 15_000L)
        assertNotNull(summary)
        requireNotNull(summary)
        assertEquals(LiveTaskKind.IMAGE, summary.kind)
        assertEquals(ImageGenStage.COLORING, summary.imageStage)
        assertEquals(ImageGenStage.COLORING.progress, summary.progress)
        assertEquals("Sunset cat", summary.title)
    }

    @Test
    fun progressSegmentsSumToOneHundred() {
        assertEquals(100, LiveUpdatePlanner.SEGMENT_LENGTHS.sum())
    }

    @Test
    fun sanitizeChipTextCollapsesWhitespaceAndBoundsLength() {
        assertEquals("思考中", LiveUpdatePlanner.sanitizeChipText("  思考中 \n "))
        assertEquals("1234567890", LiveUpdatePlanner.sanitizeChipText("1234567890abcdef", maxChars = 10))
    }

    @Test
    fun voiceCallChronometerOnlyShowsWhileActivelyConnected() {
        val connecting = VoiceCallLiveSnapshot("Fu", CallLivePhase.CONNECTING, connectedAtEpochMs = 1000L)
        val muted = VoiceCallLiveSnapshot("Fu", CallLivePhase.MUTED, connectedAtEpochMs = 1000L)
        val speaking = VoiceCallLiveSnapshot("Fu", CallLivePhase.SPEAKING, connectedAtEpochMs = 1000L)
        val unanchored = VoiceCallLiveSnapshot("Fu", CallLivePhase.CONNECTED, connectedAtEpochMs = 0L)

        assertFalse(connecting.showChronometer)
        assertFalse(muted.showChronometer)
        assertFalse(unanchored.showChronometer)
        assertTrue(speaking.showChronometer)
    }
}
