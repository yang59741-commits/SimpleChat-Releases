package com.simplechat.app.ui.chat

import com.simplechat.app.net.ModelInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyReasoningClockTest {
    @Test fun maomaoShowsThinkingEvenBeforeTheModelReturnsAnyReasoning() {
        val enabled = ConversationSettings(
            model = ModelInfo("gpt-6.3-astro", supportsThinking = true),
            reasoningLevel = ReasoningLevel.LOW,
        )
        val relay = "https://relay.example.test/sec/v1"
        val direct = "https://monetwl.com/v1"
        val other = "https://relay.example.test/v1"
        assertTrue(enabled.showThinkingWhilePending("", direct))
        assertFalse(enabled.showThinkingWhilePending("中转", relay))
        assertTrue(enabled.showThinkingWhilePending("猫猫站", other))
        assertTrue(enabled.copy(model = enabled.model.copy(id = "custom-alias")).showThinkingWhilePending("", direct))
        assertFalse(enabled.showThinkingWhilePending("", other))
        assertFalse(enabled.copy(reasoningLevel = ReasoningLevel.OFF).showThinkingWhilePending("猫猫站", relay))
        val basic = enabled.copy(model = ModelInfo("basic"))
        assertTrue(basic.showThinkingWhilePending("猫猫站", direct))
        assertFalse(basic.copy(reasoningLevel = ReasoningLevel.OFF).showThinkingWhilePending("猫猫站", direct))
    }

    @Test fun preambleAndRepeatedSearchEventsExcludeTheirWaitFromTheTotal() {
        val clock = ReplyReasoningClock()
        assertNull(clock.duration(500))
        assertTrue(clock.start(1_000))
        assertFalse(clock.start(2_000))
        clock.pause(4_000)  // The assistant announces the search.
        clock.pause(7_000)  // The gateway sends a tool status after the preamble.
        assertNull(clock.activeStart)
        assertEquals(3_000L, clock.duration(18_000))

        assertTrue(clock.start(21_000))
        assertEquals(18_000L, clock.activeStart)
        clock.pause(23_000)
        clock.pause(30_000)
        assertEquals(5_000L, clock.duration(31_000))
    }

    @Test fun continuingAReplyCountsItsPreviouslySavedThinkingOnlyOnce() {
        val clock = ReplyReasoningClock(previousMillis = 2_400, previousEnd = 10_000)
        assertNull(clock.activeStart)
        assertEquals(2_400L, clock.duration(25_000))
        assertTrue(clock.start(40_000))
        assertEquals(37_600L, clock.activeStart)
        clock.pause(40_800)
        assertEquals(3_200L, clock.duration(55_000))
    }
}
