package com.simplechat.app.ui.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactChatComposerTest {
    @Test fun onlyCrowdedLandscapeKeyboardsUseTheCompactComposer() {
        // The 1440 × 720 capture leaves 242 px above the IME, with a 222 px header.
        assertTrue(needsCompactChatComposer(true, 720, 478, 222, 240))
        assertFalse(needsCompactChatComposer(false, 720, 478, 222, 240))
        assertFalse(needsCompactChatComposer(true, 720, 0, 222, 240))
        assertFalse(needsCompactChatComposer(true, 720, 200, 222, 240))
    }
}
