package com.simplechat.app.medication

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class DailyGoalTest {
    private val today = LocalDate.of(2026, 12, 17)
    private val records = mapOf(today to MedicationRecord(100L, "test.jpg"))
    private val empty = MedicationState()

    @Test fun guideIsOnlyForNewUsersWhoHaveNotSkipped() {
        assertTrue(empty.needsGoalGuide(previouslyConfigured = false))
        assertFalse(empty.needsGoalGuide(previouslyConfigured = true))
        for (existing in listOf(
            empty.copy(projectName = "Walk"), empty.copy(records = records),
            empty.copy(enabled = true), empty.copy(reminderTime = LocalTime.NOON),
            empty.copy(gate = MedicationGate.REMIND), empty.copy(privacyEnabled = true), empty.copy(anytime = true),
        )) assertFalse(existing.needsGoalGuide(previouslyConfigured = false))
    }

    @Test fun renamingKeepsCheckInsPrivacyAndWindowLength() {
        val local = empty.copy(records = records, privacyEnabled = true, graceHours = 3)
        val goal = DailyGoal("  Read  ", LocalTime.of(9, 30), false, MedicationGate.OFF, local.graceHours, local.anytime)
        val saved = goal.applyTo(local)
        assertEquals("Read", saved.projectName)
        assertEquals(local.records, saved.records)
        assertTrue(saved.privacyEnabled)
        assertEquals(3, saved.graceHours)
        assertEquals(LocalTime.of(9, 30), saved.reminderTime)
        assertFalse(saved.enabled)
        assertEquals(MedicationGate.OFF, saved.gate)
        assertEquals("", goal.copy(name = " ").applyTo(saved).projectName)
    }

    @Test fun changingModeKeepsRecordsAndTimedPreferenceEvenWhenRemindersAreOff() {
        val local = empty.copy(records = records, privacyEnabled = true)
        val goal = DailyGoal("Walk", LocalTime.of(19, 15), false, MedicationGate.OFF, 5, anytime = true)
        val saved = goal.applyTo(local)
        assertTrue(saved.anytime)
        assertEquals(5, saved.graceHours)
        assertEquals(records, saved.records)
        assertTrue(saved.privacyEnabled)
        val morning = ZonedDateTime.parse("2026-12-18T06:00:00Z")
        assertTrue(saved.todayDose(morning).open)
        val timed = goal.copy(anytime = false).applyTo(saved)
        assertFalse(timed.todayDose(morning).open)
        assertEquals(ZonedDateTime.parse("2026-12-19T00:15:00Z"), timed.todayDose(morning).closesAt)
        assertEquals(12, goal.copy(graceHours = 24).applyTo(saved).graceHours)
    }

    @Test fun restoredCheckInsKeepTheirStreakChoiceAndDoNotTriggerPhotoPraise() {
        val local = empty.copy(
            enabled = true,
            records = mapOf(
                today.minusDays(1) to MedicationRecord(10L, MedicationRetention.TEXT_STREAK),
                today to MedicationRecord(100L, MedicationRetention.TEXT_ONLY),
            ),
        )
        assertEquals(setOf(today.minusDays(1)), local.streakDays)
        val status = MedicationNudge.status(local, ZonedDateTime.parse("2026-12-17T22:30:00Z"))
        assertFalse(status.overdue)
        assertFalse(MedicationNudge.showBanner(status))
        assertNull(MedicationNudge.prompt(status, 101L, null))
    }

    @Test fun privacyHidesGoalFromReminderAndPraiseAndCanBeReversed() {
        val local = DailyGoal("Read books", LocalTime.of(9, 0), true, MedicationGate.REMIND, 12, false).applyTo(empty)
        val now = ZonedDateTime.parse("2026-12-17T09:15:00Z")
        for (item in listOf(local, local.copy(records = records))) {
            val hidden = item.copy(privacyEnabled = true)
            val status = MedicationNudge.status(hidden, now)
            assertEquals("", status.projectName)
            assertFalse(MedicationNudge.prompt(status, 101L, null)!!.contains("Read books"))
            val visible = MedicationNudge.status(hidden.copy(privacyEnabled = false), now)
            assertTrue(MedicationNudge.prompt(visible, 101L, null)!!.contains("Read books"))
        }
    }
}
