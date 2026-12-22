package com.simplechat.app.ui.chat

import com.simplechat.app.media.visibleSpeechPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeechPlaybackBarTest {

    @Test
    fun `release gate hides speech segment position`() {
        assertNull(visibleSpeechPosition(0 to 1, showProgress = false))
        assertNull(visibleSpeechPosition(3 to 5, showProgress = false))
    }

    @Test
    fun `debug gate retains speech segment position`() {
        assertEquals(0 to 1, visibleSpeechPosition(0 to 1, showProgress = true))
        assertEquals(2 to 4, visibleSpeechPosition(2 to 4, showProgress = true))
    }

    @Test
    fun `null position remains null regardless of gate`() {
        assertNull(visibleSpeechPosition(null, showProgress = true))
        assertNull(visibleSpeechPosition(null, showProgress = false))
    }
}
