package com.simplechat.app.medication

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RewardRedrawConfirmationTest {
    private val today = LocalDate.of(2026, 12, 23)
    private val submitted = mutableListOf<LocalDate>()
    private val redraw = RewardRedrawConfirmation { submitted.add(it) }

    @Test fun expiredUnclaimedRewardCannotBeRequestedAfterOpeningTheDialog() {
        val state = MedicationState(reminderTime = LocalTime.of(9, 0), graceHours = 1)
        val deadline = ZonedDateTime.parse("2026-12-23T10:00:00Z")
        assertTrue(state.canRequestReward(today, deadline))
        assertFalse(state.canRequestReward(today, deadline.plusSeconds(1)))
        assertFalse(state.canRequestReward(today.plusDays(1), deadline.plusSeconds(1)))
        assertFalse(state.canRequestReward(today, deadline.plusDays(1)))
        val completed = state.copy(records = mapOf(today to MedicationRecord(1L, "proof.jpg")))
        assertTrue(completed.canRequestReward(today, deadline.plusDays(1)))
    }

    @Test fun dismissCancelsTheRequestEvenIfConfirmationArrivesLater() {
        redraw.request(today)
        assertEquals(today, redraw.pendingDay)
        assertTrue(submitted.isEmpty())

        redraw.dismiss()
        assertNull(redraw.pendingDay)
        redraw.confirm()
        assertTrue(submitted.isEmpty())
    }

    @Test fun confirmingAnOlderRewardAfterCancellationSubmitsOnlyThatDayOnce() {
        val earlier = today.minusDays(7)
        redraw.request(today)
        redraw.dismiss()
        redraw.request(earlier)
        assertEquals(earlier, redraw.pendingDay)
        assertTrue(submitted.isEmpty())

        redraw.confirm()
        assertNull(redraw.pendingDay)
        assertEquals(listOf(earlier), submitted)
        redraw.confirm()
        assertEquals(listOf(earlier), submitted)
    }
}
