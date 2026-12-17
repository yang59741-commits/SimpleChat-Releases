package com.simplechat.app.zine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ZineReaderPagingTest {
    @Test
    fun immediateSwipeOnlyPreparesStampsUntilTheGestureFinishes() {
        assertEquals(1, zineCoverPageLimit(coverReady = false, settledPage = 0, targetPage = 0, position = 0f))
        assertEquals(1, zineCoverPageLimit(coverReady = false, settledPage = 0, targetPage = 1, position = 0.8f))
        assertNull(zineCoverPageLimit(coverReady = false, settledPage = 1, targetPage = 1, position = 1f))
    }

    @Test
    fun idleCoverPreparesMemoriesAndKeepsVoiceOutOfTheFirstTurn() {
        assertEquals(2, zineCoverPageLimit(coverReady = true, settledPage = 0, targetPage = 0, position = 0f))
        assertEquals(2, zineCoverPageLimit(coverReady = true, settledPage = 0, targetPage = 1, position = 0.6f))
        assertEquals(2, zineCoverPageLimit(coverReady = true, settledPage = 0, targetPage = 0, position = 0.2f))
        assertNull(zineCoverPageLimit(coverReady = true, settledPage = 1, targetPage = 0, position = 0.4f))
    }

    @Test
    fun directBookmarksAndLongDragsCanSkipStamps() {
        assertNull(zineCoverPageLimit(coverReady = false, settledPage = 0, targetPage = 2, position = 0f))
        assertNull(zineCoverPageLimit(coverReady = true, settledPage = 0, targetPage = 4, position = 0f))
        assertNull(zineCoverPageLimit(coverReady = false, settledPage = 0, targetPage = 1, position = 1.01f))
    }
}
