package com.simplechat.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyReasoningClockTest {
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
