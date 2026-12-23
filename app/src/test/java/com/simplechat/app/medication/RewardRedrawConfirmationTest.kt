package com.simplechat.app.medication

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RewardRedrawConfirmationTest {
    private val today = LocalDate.of(2026, 12, 23)
    private val submitted = mutableListOf<LocalDate>()
    private val redraw = RewardRedrawConfirmation { submitted.add(it) }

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
