package com.simplechat.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SplashIntroSpecTest {

    @Test
    fun `outer medallions pop in staggered order with elastic overshoot and clean settle`() {
        for (i in 0 until SplashIntroSpec.OuterCount) {
            val start = SplashIntroSpec.OuterFirstDelayMs + i * SplashIntroSpec.OuterStaggerMs
            val before = SplashIntroSpec.outerMedallion(i, SplashIntroSpec.ClockState(elapsedMs = start - 1f))
            assertEquals(0f, before.scale, 1e-4f)
            assertEquals(0f, before.alpha, 1e-4f)

            // Peak overshoot around 58% of pop duration
            val peakMs = start + SplashIntroSpec.OuterPopDurationMs * 0.58f
            val peak = SplashIntroSpec.outerMedallion(i, SplashIntroSpec.ClockState(elapsedMs = peakMs))
            assertTrue("Expected elastic overshoot > 1.10 at index $i, got ${peak.scale}", peak.scale > 1.10f)
            assertEquals(1f, peak.alpha, 1e-3f)

            // Settled before finale
            val settled = SplashIntroSpec.outerMedallion(i, SplashIntroSpec.ClockState(elapsedMs = 1150f))
            assertEquals(1f, settled.scale, 1e-3f)
            assertEquals(1f, settled.alpha, 1e-3f)
        }
    }

    @Test
    fun `hero medallion waits until HeroDelayMs then pops and expands in finale`() {
        val preHero = SplashIntroSpec.heroMedallion(SplashIntroSpec.ClockState(elapsedMs = 720f))
        assertEquals(0f, preHero.scale, 1e-4f)
        assertEquals(0f, preHero.alpha, 1e-4f)

        val peakHero = SplashIntroSpec.heroMedallion(
            SplashIntroSpec.ClockState(elapsedMs = SplashIntroSpec.HeroDelayMs + SplashIntroSpec.HeroPopDurationMs * 0.58f),
        )
        assertTrue(peakHero.scale > 1.12f)
        assertEquals(1f, peakHero.alpha, 1e-3f)

        val settledHero = SplashIntroSpec.heroMedallion(SplashIntroSpec.ClockState(elapsedMs = 1200f))
        assertEquals(1.04f, settledHero.scale, 1e-3f)
        assertEquals(1f, settledHero.alpha, 1e-3f)

        val postFinale = SplashIntroSpec.heroMedallion(SplashIntroSpec.ClockState(elapsedMs = 1800f))
        assertEquals(0f, postFinale.alpha, 1e-4f)
        assertTrue(postFinale.scale > 2.0f)
    }

    @Test
    fun `clock holds before hero entrance while custom profile is loading but releases on ready or timeout`() {
        var state = SplashIntroSpec.ClockState(elapsedMs = 710f)
        // Advance 5 frames of 20ms while profileReady = false -> should hold at HeroHoldPointMs (720ms)
        repeat(5) {
            state = SplashIntroSpec.stepClock(state, rawDeltaMs = 20f, profileReady = false)
        }
        assertEquals(SplashIntroSpec.HeroHoldPointMs, state.elapsedMs, 1e-3f)
        assertTrue(state.profileWaitMs > 0f)
        assertFalse(state.finished)

        // As soon as profileReady becomes true, clock resumes immediately past HeroDelayMs
        state = SplashIntroSpec.stepClock(state, rawDeltaMs = 20f, profileReady = true)
        assertEquals(SplashIntroSpec.HeroHoldPointMs + 20f, state.elapsedMs, 1e-3f)

        // Bounded timeout check: even if profileReady stays false forever, it never deadlocks
        var slowState = SplashIntroSpec.ClockState(elapsedMs = 710f)
        repeat(120) {
            slowState = SplashIntroSpec.stepClock(slowState, rawDeltaMs = 25f, profileReady = false)
        }
        assertTrue("Expected splash to complete even if profile stays unready", slowState.finished)
        assertEquals(SplashIntroSpec.TotalDurationMs, slowState.elapsedMs, 1e-3f)
    }

    @Test
    fun `slow frames consume real elapsed time including bounded profile wait`() {
        var state = SplashIntroSpec.ClockState()
        repeat(18) {
            state = SplashIntroSpec.stepClock(state, 100f, profileReady = true)
        }
        assertEquals(1800f, state.elapsedMs, 1e-3f)
        assertFalse(state.finished)
        assertTrue(SplashIntroSpec.stepClock(state, 50f, profileReady = true).finished)

        val stalled = SplashIntroSpec.stepClock(
            SplashIntroSpec.ClockState(), SplashIntroSpec.TotalDurationMs + SplashIntroSpec.MaxProfileWaitMs,
            profileReady = false,
        )
        assertTrue(stalled.finished)
        assertEquals(SplashIntroSpec.MaxProfileWaitMs, stalled.profileWaitMs, 1e-3f)
    }

    @Test
    fun `iris wipe stays closed until finale then opens monotonically to 1`() {
        assertEquals(0f, SplashIntroSpec.irisProgress(SplashIntroSpec.ClockState(elapsedMs = 0f)), 1e-4f)
        assertEquals(0f, SplashIntroSpec.irisProgress(SplashIntroSpec.ClockState(elapsedMs = SplashIntroSpec.FinaleStartMs)), 1e-4f)

        var prev = 0f
        var t = SplashIntroSpec.FinaleStartMs + 20f
        while (t <= SplashIntroSpec.TotalDurationMs) {
            val cur = SplashIntroSpec.irisProgress(SplashIntroSpec.ClockState(elapsedMs = t))
            assertTrue("Iris must be monotonic at t=$t: $cur >= $prev", cur >= prev - 1e-5f)
            prev = cur
            t += 20f
        }
        assertEquals(1f, prev, 1e-4f)
    }

    @Test
    fun `late tap in a long frame starts the skip at the input timestamp`() {
        val before = SplashIntroSpec.ClockState(elapsedMs = 1000f)
        val after = SplashIntroSpec.stepClock(before, 400f, profileReady = true, sinceSkipRequestMs = 5f)
        assertEquals(1395f, after.skipStartElapsedMs, 1e-3f)
        assertEquals(5f, after.skipElapsedMs, 1e-3f)
        assertFalse(after.finished)
        val irisAtTap = SplashIntroSpec.irisProgress(SplashIntroSpec.ClockState(elapsedMs = 1395f))
        assertTrue(SplashIntroSpec.irisProgress(after) >= irisAtTap)
        assertTrue(SplashIntroSpec.stepClock(after, 235f, true, 240f).finished)
    }

    @Test
    fun `tap to skip fast forwards before finale and never rewinds iris during finale`() {
        // Skip before FinaleStartMs: completes within SkipDurationMs
        var early = SplashIntroSpec.ClockState(elapsedMs = 420f)
        repeat(10) {
            early = SplashIntroSpec.stepClock(early, rawDeltaMs = 30f, profileReady = true, sinceSkipRequestMs = (it + 1) * 30f)
        }
        assertTrue(early.finished)
        assertEquals(1f, SplashIntroSpec.irisProgress(early), 1e-4f)
        assertEquals(0f, SplashIntroSpec.outerMedallion(0, early).alpha, 1e-4f)

        // Skip requested AFTER FinaleStartMs when iris is already half-open: must NOT snap iris back to 0
        val midFinale = SplashIntroSpec.ClockState(elapsedMs = 1480f)
        val irisBefore = SplashIntroSpec.irisProgress(midFinale)
        assertTrue(irisBefore > 0.4f)
        val afterTap = SplashIntroSpec.stepClock(midFinale, rawDeltaMs = 16f, profileReady = true, sinceSkipRequestMs = 16f)
        val irisAfter = SplashIntroSpec.irisProgress(afterTap)
        assertTrue("Iris must keep advancing, was $irisBefore -> $irisAfter", irisAfter > irisBefore)
        assertTrue(SplashIntroSpec.stepClock(afterTap, SplashIntroSpec.SkipDurationMs - 16f, true, SplashIntroSpec.SkipDurationMs).finished)

        val almostDone = SplashIntroSpec.ClockState(elapsedMs = SplashIntroSpec.TotalDurationMs - 50f)
        assertTrue(SplashIntroSpec.stepClock(almostDone, 50f, true, 50f).finished)
    }
}
