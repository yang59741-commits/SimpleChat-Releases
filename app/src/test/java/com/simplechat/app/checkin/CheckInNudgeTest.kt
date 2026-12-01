package com.simplechat.app.checkin

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CheckInNudgeTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 11, 17)

    private fun at(hour: Int, minute: Int) = ZonedDateTime.of(today, java.time.LocalTime.of(hour, minute), zone)

    /** 前三天都打了卡，今晚没打。 */
    private val history = (1L..3L).associate { today.minusDays(it) to CheckInRecord(it, "$it.jpg") }

    private fun state(
        enabled: Boolean = true,
        gate: CheckInGate = CheckInGate.STRICT,
        records: Map<LocalDate, CheckInRecord> = history,
    ) = CheckInState(enabled = enabled, records = records, gate = gate)

    @Test
    fun `status before the reminder time is not overdue`() {
        val status = CheckInNudge.status(state(), at(21, 0))
        assertTrue(status.active)
        assertFalse(status.overdue)
        assertEquals(3, status.streak)
        assertFalse(CheckInNudge.showBanner(status))
        assertFalse(CheckInNudge.shouldHold(status, 0L, 0L))
        assertNull(CheckInNudge.prompt(status, 0L, null))
    }

    @Test
    fun `overdue shows the banner, holds the send and adds a reminder prompt`() {
        val status = CheckInNudge.status(state().copy(projectName = "Reading"), at(22, 30))
        assertTrue(status.overdue)
        assertTrue(CheckInNudge.showBanner(status))
        assertTrue(CheckInNudge.shouldHold(status, 1_000L, 0L))
        val prompt = CheckInNudge.prompt(status, 1_000L, null)
        assertNotNull(prompt)
        assertFalse(prompt!!.contains("Reading"))
        assertTrue(prompt.contains("3-day check-in streak"))
        assertTrue(prompt.contains("same language the user is using"))
    }

    @Test
    fun `overdue prompt without a streak leaves the streak line out`() {
        val status = CheckInNudge.status(state(records = emptyMap()), at(22, 30))
        val prompt = CheckInNudge.prompt(status, 1_000L, null)!!
        assertFalse(prompt.contains("streak"))
        assertTrue(prompt.contains("same language the user is using"))
    }

    @Test
    fun `bypass stops holding but the model still reminds`() {
        val status = CheckInNudge.status(state(), at(22, 30))
        val now = 10_000L
        val until = now + CheckInNudge.BYPASS_MS
        assertFalse(CheckInNudge.shouldHold(status, now, until))
        assertNotNull(CheckInNudge.prompt(status, now, null))
        assertTrue(CheckInNudge.shouldHold(status, until, until))
    }

    @Test
    fun `remind mode never holds the send`() {
        val status = CheckInNudge.status(state(gate = CheckInGate.REMIND), at(22, 30))
        assertTrue(CheckInNudge.showBanner(status))
        assertFalse(CheckInNudge.shouldHold(status, 0L, 0L))
        assertNotNull(CheckInNudge.prompt(status, 0L, null))
    }

    @Test
    fun `off or reminders disabled leaves chat alone`() {
        for (s in listOf(state(gate = CheckInGate.OFF), state(enabled = false))) {
            val status = CheckInNudge.status(s, at(22, 30))
            assertFalse(status.active)
            assertFalse(CheckInNudge.showBanner(status))
            assertFalse(CheckInNudge.shouldHold(status, 0L, 0L))
            assertNull(CheckInNudge.prompt(status, 0L, null))
        }
    }

    @Test
    fun `fresh check-in is praised once`() {
        val checkedAt = at(22, 20).toInstant().toEpochMilli()
        val records = history + (today to CheckInRecord(checkedAt, "today.jpg"))
        val status = CheckInNudge.status(state(records = records), at(22, 30))
        assertFalse(status.overdue)
        assertEquals(4, status.streak)
        val now = checkedAt + 60_000L
        val praise = CheckInNudge.prompt(status, now, null)
        assertNotNull(praise)
        assertTrue(praise!!.contains("4-day check-in streak"))
        assertTrue(praise.contains("same language the user is using"))
        // 同一次打卡已经夸过
        assertNull(CheckInNudge.prompt(status, now, checkedAt))
        // 过了窗口不再夸
        assertNull(CheckInNudge.prompt(status, checkedAt + CheckInNudge.PRAISE_WINDOW_MS + 1, null))
    }

    @Test
    fun `praise mentions a milestone`() {
        val checkedAt = at(22, 20).toInstant().toEpochMilli()
        val records = (1L..6L).associate { today.minusDays(it) to CheckInRecord(it, "$it.jpg") } +
            (today to CheckInRecord(checkedAt, "today.jpg"))
        val status = CheckInNudge.status(state(records = records), at(22, 30))
        assertEquals(7, status.streak)
        assertTrue(CheckInNudge.prompt(status, checkedAt, null)!!.contains("7-day streak milestone"))
    }

    @Test
    fun `reminders stop when the check-in window closes`() {
        // 17 号 22:00 的打卡，12 小时补打卡：18 号 10:00 之前都还能补
        val last = ZonedDateTime.of(LocalDate.of(2026, 11, 18), java.time.LocalTime.of(10, 0), zone)
        val within = CheckInNudge.status(state(), last)
        assertTrue(within.overdue)
        assertEquals(today, within.day)
        assertEquals(3, within.streak)
        assertTrue(CheckInNudge.shouldHold(within, 0L, 0L))

        // 过了 1 分钟：这一次作废，聊天不再拦、不再提醒；连续天数归零（昨晚没补上）
        val after = CheckInNudge.status(state(), last.plusMinutes(1))
        assertFalse(after.overdue)
        assertEquals(LocalDate.of(2026, 11, 18), after.day)
        assertEquals(0, after.streak)
        assertFalse(CheckInNudge.showBanner(after))
        assertFalse(CheckInNudge.shouldHold(after, 0L, 0L))
        assertNull(CheckInNudge.prompt(after, 0L, null))
    }

    @Test
    fun `makeup window length comes from the settings`() {
        val s = state().copy(graceHours = 6)
        val edge = ZonedDateTime.of(LocalDate.of(2026, 11, 18), java.time.LocalTime.of(4, 0), zone)
        assertTrue(CheckInNudge.status(s, edge).overdue)
        assertFalse(CheckInNudge.status(s, edge.plusMinutes(1)).overdue)
    }

    @Test
    fun `custom reminder time drives overdue`() {
        val s = state().copy(reminderTime = java.time.LocalTime.of(9, 0))
        assertFalse(CheckInNudge.status(s, at(8, 59)).overdue)
        assertTrue(CheckInNudge.status(s, at(9, 0)).overdue)
    }
}
