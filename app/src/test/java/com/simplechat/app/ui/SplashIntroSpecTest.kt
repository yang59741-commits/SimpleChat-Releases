package com.simplechat.app.ui

import com.simplechat.app.ui.SplashIntroSpec.EndMs
import com.simplechat.app.ui.SplashIntroSpec.SkipDurationMs
import com.simplechat.app.ui.SplashIntroSpec.TurnStartMs
import com.simplechat.app.ui.SplashIntroSpec.turnProgress
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SplashIntroSpecTest {
    @Test
    fun `chat stays covered during lettering and wave then the page opens monotonically even with slow frames`() {
        for (ms in 0L..TurnStartMs step 16L) assertEquals(0f, turnProgress(ms), 0f)
        var previous = turnProgress(TurnStartMs)
        assertEquals(0f, previous, 0f)
        for (ms in TurnStartMs + 1 until EndMs step 16L) {
            val progress = turnProgress(ms)
            assertTrue("Turn at $ms ms", progress >= previous && progress <= 1f)
            previous = progress
        }
        assertTrue(previous > 0f)
        assertEquals(1f, turnProgress(EndMs), 0f)
        assertEquals(1f, turnProgress(EndMs + 500L), 0f)
    }

    @Test
    fun `a late tap in a long frame only counts the time since the tap`() {
        val tap = 1395L
        val progress = turnProgress(1400L, tap)
        assertTrue(progress > 0f && progress < turnProgress(tap + SkipDurationMs / 2, tap))
        assertEquals(turnProgress(425L, 420L), progress, 1e-5f)
        assertEquals(1f, turnProgress(tap + SkipDurationMs, tap), 0f)
    }

    @Test
    fun `early and mid turn taps accelerate without rewinding and late taps never delay completion`() {
        for (tap in listOf(420L, TurnStartMs + 120L, EndMs - 50L)) {
            var previous = turnProgress(tap)
            assertEquals(previous, turnProgress(tap, tap), 0f)
            val deadline = minOf(tap + SkipDurationMs, EndMs)
            for (ms in tap + 1 until deadline step 16L) {
                val progress = turnProgress(ms, tap)
                assertTrue("Tap at $tap ms, frame $ms ms", progress > previous && progress >= turnProgress(ms))
                previous = progress
            }
            assertEquals(1f, turnProgress(deadline, tap), 0f)
        }
    }

    @Test
    fun `fold crosses from bottom right past top left without covering any revealed corner again`() {
        for ((width, height) in listOf(390f to 844f, 844f to 390f, 720f to 720f)) {
            for (x in listOf(0f, width)) for (y in listOf(0f, height)) {
                fun clearance(progress: Float): Float {
                    val fold = SplashIntroSpec.fold(width, height, progress)
                    return x * sin(fold.radians) + y * cos(fold.radians) - fold.distance
                }

                val corner = "($x, $y) on $width x $height"
                if (x == width && y == height) assertEquals(corner, 0f, clearance(0f), 1e-3f)
                else assertTrue(corner, clearance(0f) < 0f)
                var revealed = false
                for (step in 1..100) {
                    val visible = clearance(step / 100f) > 0f
                    assertTrue("$corner covered again at $step%", !revealed || visible)
                    revealed = visible
                }
                assertTrue("$corner still covered at the end", revealed)
            }
        }
    }
}
