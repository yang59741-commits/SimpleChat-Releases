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
        assertEquals(ImageGenStage.COMPOSING, LiveUpdatePlanner.imageStageForElapsed(5))
        assertEquals(ImageGenStage.COLORING, LiveUpdatePlanner.imageStageForElapsed(6))
        assertEquals(ImageGenStage.COLORING, LiveUpdatePlanner.imageStageForElapsed(14))
        assertEquals(ImageGenStage.REFINING, LiveUpdatePlanner.imageStageForElapsed(15))

        val task = ActiveImageTask(id = "i1", conversationId = "c1", prompt = "  Sunset cat  ", startedAtMs = 1_000L)
        val summary = LiveUpdatePlanner.summarize(emptyList(), listOf(task), nowMs = 10_000L)
        assertNotNull(summary)
        requireNotNull(summary)
        assertEquals(LiveTaskKind.IMAGE, summary.kind)
        assertEquals(ImageGenStage.COLORING, summary.imageStage)
        assertEquals(ImageGenStage.COLORING.progress, summary.progress)
        assertEquals("Sunset cat", summary.title)
        assertEquals(LiveStageBadge.PALETTE, LiveUpdatePlanner.badgeForTask(summary))
    }

    @Test
    fun stageBadgesMatchInAppProcessAnimations() {
        fun chatBadge(phase: ChatStreamPhase) = LiveUpdatePlanner.badgeForTask(
            LiveTaskSummary(
                kind = LiveTaskKind.CHAT,
                conversationId = "c1",
                taskCount = 1,
                progress = phase.progress,
                startedAtMs = 0L,
                chatPhase = phase,
            ),
        )
        assertEquals(LiveStageBadge.COFFEE, chatBadge(ChatStreamPhase.PREPARING))
        assertEquals(LiveStageBadge.SCRIBBLE, chatBadge(ChatStreamPhase.THINKING))
        assertEquals(LiveStageBadge.SEARCH, chatBadge(ChatStreamPhase.SEARCHING))
        assertEquals(LiveStageBadge.HISTORY, chatBadge(ChatStreamPhase.HISTORY_LOOKUP))
        assertEquals(LiveStageBadge.PALETTE, chatBadge(ChatStreamPhase.IMAGE_TOOL))
        assertEquals(LiveStageBadge.QUILL, chatBadge(ChatStreamPhase.RESPONDING))

        assertEquals(LiveStageBadge.CALL, LiveUpdatePlanner.badgeForVoiceCall(CallLivePhase.CONNECTING))
        assertEquals(LiveStageBadge.VOICE_BARS, LiveUpdatePlanner.badgeForVoiceCall(CallLivePhase.LISTENING))
        assertEquals(LiveStageBadge.VOICE_BARS, LiveUpdatePlanner.badgeForVoiceCall(CallLivePhase.SPEAKING))
        assertEquals(LiveStageBadge.CALL, LiveUpdatePlanner.badgeForVoiceCall(CallLivePhase.CONNECTED))
        assertEquals(LiveStageBadge.MIC_OFF, LiveUpdatePlanner.badgeForVoiceCall(CallLivePhase.MUTED))

        assertEquals(LiveStageBadge.CHAT_DONE, LiveUpdatePlanner.badgeForCompleted(LiveTaskKind.CHAT))
        assertEquals(LiveStageBadge.PALETTE, LiveUpdatePlanner.badgeForCompleted(LiveTaskKind.IMAGE))
        assertEquals(LiveStageBadge.STICKY_NOTE, LiveUpdatePlanner.badgeForStickyNoteReminder())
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
        val connecting = VoiceCallLiveSnapshot("Alie", CallLivePhase.CONNECTING, connectedAtEpochMs = 1000L)
        val muted = VoiceCallLiveSnapshot("Alie", CallLivePhase.MUTED, connectedAtEpochMs = 1000L)
        val speaking = VoiceCallLiveSnapshot("Alie", CallLivePhase.SPEAKING, connectedAtEpochMs = 1000L)
        val unanchored = VoiceCallLiveSnapshot("Alie", CallLivePhase.CONNECTED, connectedAtEpochMs = 0L)

        assertFalse(connecting.showChronometer)
        assertTrue(muted.showChronometer)
        assertFalse(unanchored.showChronometer)
        assertTrue(speaking.showChronometer)
    }
}
