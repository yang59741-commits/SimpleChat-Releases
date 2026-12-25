package com.simplechat.app.medication

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MedicationNudgeTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 11, 17)

    private fun at(hour: Int, minute: Int) = ZonedDateTime.of(today, java.time.LocalTime.of(hour, minute), zone)

    /** 前三天都打了卡，今天还没打。 */
    private val history = (1L..3L).associate { today.minusDays(it) to MedicationRecord(it, "$it.jpg") }

    private fun state(
        enabled: Boolean = true,
        gate: MedicationGate = MedicationGate.STRICT,
        records: Map<LocalDate, MedicationRecord> = history,
        projectName: String = "",
    ) = MedicationState(enabled = enabled, records = records, gate = gate, projectName = projectName,
        reminderTime = java.time.LocalTime.of(22, 0))

    @Test
    fun `status before the reminder time is not overdue`() {
        val status = MedicationNudge.status(state(), at(21, 0))
        assertTrue(status.active)
        assertFalse(status.overdue)
        assertEquals(3, status.streak)
        assertFalse(MedicationNudge.showBanner(status))
        assertFalse(MedicationNudge.shouldHold(status, 0L, 0L))
        assertNull(MedicationNudge.prompt(status, 0L, null))
    }

    @Test
    fun `overdue shows the banner, holds the send and adds a reminder prompt`() {
        val status = MedicationNudge.status(state(), at(22, 30))
        assertTrue(status.overdue)
        assertTrue(MedicationNudge.showBanner(status))
        assertTrue(MedicationNudge.shouldHold(status, 1_000L, 0L))
        val prompt = MedicationNudge.prompt(status, 1_000L, null)
        assertNotNull(prompt)
        assertTrue(prompt!!.contains("Daily check-in"))
        assertTrue(prompt.contains("daily check-in"))
        assertFalse(prompt.contains("medication", ignoreCase = true))
        assertFalse(prompt.contains("medicine", ignoreCase = true))
        assertTrue(prompt.contains("22:00"))
        assertTrue(prompt.contains("3-day check-in streak"))
        assertTrue(prompt.contains("same language the user is using"))
    }

    @Test
    fun `overdue prompt without a streak leaves the streak line out`() {
        val status = MedicationNudge.status(state(records = emptyMap()), at(22, 30))
        val prompt = MedicationNudge.prompt(status, 1_000L, null)!!
        assertFalse(prompt.contains("streak"))
        assertTrue(prompt.contains("same language the user is using"))
    }

    @Test
    fun `bypass stops holding but the model still reminds`() {
        val status = MedicationNudge.status(state(), at(22, 30))
        val now = 10_000L
        val until = now + MedicationNudge.BYPASS_MS
        assertFalse(MedicationNudge.shouldHold(status, now, until))
        assertNotNull(MedicationNudge.prompt(status, now, null))
        assertTrue(MedicationNudge.shouldHold(status, until, until))
    }

    @Test
    fun `remind mode never holds the send`() {
        val status = MedicationNudge.status(state(gate = MedicationGate.REMIND), at(22, 30))
        assertTrue(MedicationNudge.showBanner(status))
        assertFalse(MedicationNudge.shouldHold(status, 0L, 0L))
        assertNotNull(MedicationNudge.prompt(status, 0L, null))
    }

    @Test
    fun `off or reminders disabled leaves chat alone`() {
        for (s in listOf(state(gate = MedicationGate.OFF), state(enabled = false))) {
            val status = MedicationNudge.status(s, at(22, 30))
            assertFalse(status.active)
            assertFalse(MedicationNudge.showBanner(status))
            assertFalse(MedicationNudge.shouldHold(status, 0L, 0L))
            assertNull(MedicationNudge.prompt(status, 0L, null))
        }
    }

    @Test
    fun `fresh check-in is praised once`() {
        val checkedAt = at(22, 20).toInstant().toEpochMilli()
        val records = history + (today to MedicationRecord(checkedAt, "today.jpg"))
        val status = MedicationNudge.status(state(records = records), at(22, 30))
        assertFalse(status.overdue)
        assertEquals(4, status.streak)
        val now = checkedAt + 60_000L
        val praise = MedicationNudge.prompt(status, now, null)
        assertNotNull(praise)
        assertTrue(praise!!.contains("Daily check-in"))
        assertTrue(praise.contains("daily photo check-in"))
        assertFalse(praise.contains("medication", ignoreCase = true))
        assertTrue(praise.contains("4-day check-in streak"))
        assertTrue(praise.contains("same language the user is using"))
        // 同一次打卡已经夸过
        assertNull(MedicationNudge.prompt(status, now, checkedAt))
        // 过了窗口不再夸
        assertNull(MedicationNudge.prompt(status, checkedAt + MedicationNudge.PRAISE_WINDOW_MS + 1, null))
    }

    @Test
    fun `praise mentions a milestone`() {
        val checkedAt = at(22, 20).toInstant().toEpochMilli()
        val records = (1L..6L).associate { today.minusDays(it) to MedicationRecord(it, "$it.jpg") } +
            (today to MedicationRecord(checkedAt, "today.jpg"))
        val status = MedicationNudge.status(state(records = records), at(22, 30))
        assertEquals(7, status.streak)
        assertTrue(MedicationNudge.prompt(status, checkedAt, null)!!.contains("7-day streak milestone"))
    }

    @Test
    fun `an unchecked task stops nagging and loses its streak at reward preparation`() {
        val cutoff = at(3, 0).plusDays(1)
        val within = MedicationNudge.status(state(), cutoff.minusSeconds(1))
        assertTrue(within.overdue)
        assertEquals(today, within.day)
        assertEquals(3, within.streak)
        assertTrue(MedicationNudge.shouldHold(within, 0L, 0L))

        val after = MedicationNudge.status(state(), cutoff)
        assertFalse(after.overdue)
        assertEquals(LocalDate.of(2026, 11, 18), after.day)
        assertEquals(0, after.streak)
        assertFalse(MedicationNudge.showBanner(after))
        assertFalse(MedicationNudge.shouldHold(after, 0L, 0L))
        assertNull(MedicationNudge.prompt(after, 0L, null))
    }

    @Test
    fun `custom project name is included in overdue and praise prompts`() {
        val overdueStatus = MedicationNudge.status(state(projectName = "喝水"), at(22, 30))
        val overduePrompt = MedicationNudge.prompt(overdueStatus, 1_000L, null)!!
        assertTrue(overduePrompt.contains("""daily task ("喝水")"""))
        assertFalse(overduePrompt.contains("medication", ignoreCase = true))

        val checkedAt = at(22, 20).toInstant().toEpochMilli()
        val doneRecords = history + (today to MedicationRecord(checkedAt, "today.jpg"))
        val praisedStatus = MedicationNudge.status(state(records = doneRecords, projectName = "喝水"), at(22, 30))
        val praisePrompt = MedicationNudge.prompt(praisedStatus, checkedAt + 10_000L, null)!!
        assertTrue(praisePrompt.contains("""daily task ("喝水")"""))
        assertFalse(praisePrompt.contains("medication", ignoreCase = true))
    }

    @Test
    fun `makeup window length comes from the settings`() {
        val s = state().copy(graceHours = 3)
        val edge = at(1, 0).plusDays(1)
        assertTrue(MedicationNudge.status(s, edge).overdue)
        assertFalse(MedicationNudge.status(s, edge.plusMinutes(1)).overdue)
    }

    @Test
    fun `anytime allows early completion without an early reminder or a later chat hold`() {
        val free = state().copy(anytime = true, graceHours = 1)
        val morning = at(7, 30)
        assertTrue(free.todayDose(morning).open)
        val early = MedicationNudge.status(free, morning)
        assertFalse(early.overdue)
        assertFalse(MedicationNudge.shouldHold(early, 0L, 0L))
        assertTrue(MedicationNudge.status(free, at(22, 0)).overdue)
        assertTrue(MedicationNudge.status(free, at(2, 59).plusDays(1)).overdue)
        val finished = free.copy(records = history + (today to MedicationRecord(morning.toInstant().toEpochMilli(), "morning.jpg")))
        assertFalse(MedicationNudge.status(finished, at(22, 0)).overdue)
        assertFalse(MedicationNudge.showBanner(MedicationNudge.status(finished, at(23, 30))))
        assertEquals(4, MedicationNudge.status(finished, at(23, 30)).streak)
        val next = MedicationNudge.status(free, at(3, 0).plusDays(1))
        assertEquals(today.plusDays(1), next.day)
        assertFalse(next.overdue)
    }

    @Test
    fun `custom reminder time drives overdue`() {
        val s = state().copy(reminderTime = java.time.LocalTime.of(9, 0))
        assertFalse(MedicationNudge.status(s, at(8, 59)).overdue)
        assertTrue(MedicationNudge.status(s, at(9, 0)).overdue)
    }
}
