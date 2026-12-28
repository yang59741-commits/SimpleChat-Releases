package com.simplechat.app.ui.adventure

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Test

class AdventureImeTest {
    @Test fun boardUsesTheSamePositionWhileOpeningAndClosingTheKeyboard() {
        fun progress(current: Int, from: Int, to: Int) = AdventureIme(
            WindowInsets(bottom = current), WindowInsets(bottom = from), WindowInsets(bottom = to),
        ).progress(Density(1f))

        assertEquals(0.4f, progress(240, 0, 600), 0.001f)
        assertEquals(0.4f, progress(240, 600, 0), 0.001f)
        assertEquals(0f, progress(0, 600, 0), 0f)
        assertEquals(1f, progress(600, 0, 0), 0f)
    }

    @Test fun followingReusesClosedHeightUntilTheKeyboardSettlesEvenOnReversal() {
        val viewport = AdventureViewport()
        fun frame(space: Int, progress: Float) = viewport.measure(1080, space, progress, follow = true)
        assertEquals(1500, frame(1500, 0f))
        assertEquals(1500, frame(1240, 0.5f))
        assertEquals(1500, frame(1130, 0.8f))
        assertEquals(1500, frame(1400, 0.2f))
        assertEquals(1020, frame(1020, 1f))
        assertEquals(1500, frame(1200, 0.6f))
        assertEquals(1500, frame(1500, 0f))
    }

    @Test fun onlyOverflowingMessagesMoveUpAndHistoryAndRotationUseActualBounds() {
        val viewport = AdventureViewport()
        viewport.measure(840, 1200, 0f, follow = true)
        viewport.measure(840, 900, 0.6f, follow = true)
        assertEquals(0, viewport.shift(900, contentBottom = 450))
        assertEquals(90, viewport.shift(900, contentBottom = 990))
        assertEquals(300, viewport.shift(900, contentBottom = 1300))
        assertEquals(900, viewport.measure(840, 900, 0.6f, follow = false))
        assertEquals(0, viewport.shift(900, contentBottom = 1300))
        assertEquals(350, viewport.measure(1700, 350, 0.4f, follow = true))
    }
}
