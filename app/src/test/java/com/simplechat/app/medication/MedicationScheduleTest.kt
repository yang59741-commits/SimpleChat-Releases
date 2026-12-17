package com.simplechat.app.medication

import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MedicationScheduleTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val evening = LocalTime.of(22, 0)

    private fun at(day: Int, hour: Int, minute: Int, second: Int = 0) =
        ZonedDateTime.of(2026, 11, day, hour, minute, second, 0, zone)

    @Test
    fun `before the default start the next trigger is this morning`() {
        assertEquals(at(17, 9, 0), MedicationSchedule.nextTrigger(at(17, 8, 59)))
    }

    @Test
    fun `exactly at or after the default start the next trigger is tomorrow`() {
        assertEquals(at(18, 9, 0), MedicationSchedule.nextTrigger(at(17, 9, 0)))
        assertEquals(at(18, 9, 0), MedicationSchedule.nextTrigger(at(17, 23, 30)))
    }

    @Test
    fun `next trigger handles month end`() {
        val now = ZonedDateTime.of(2026, 11, 30, 23, 0, 0, 0, zone)
        assertEquals(ZonedDateTime.of(2026, 12, 1, 9, 0, 0, 0, zone), MedicationSchedule.nextTrigger(now))
    }

    @Test
    fun `check-ins before 4am count for the previous night`() {
        assertEquals(LocalDate.of(2026, 11, 16), MedicationSchedule.doseDay(at(17, 0, 30)))
        assertEquals(LocalDate.of(2026, 11, 16), MedicationSchedule.doseDay(at(17, 3, 59)))
        assertEquals(LocalDate.of(2026, 11, 17), MedicationSchedule.doseDay(at(17, 4, 0)))
        assertEquals(LocalDate.of(2026, 11, 17), MedicationSchedule.doseDay(at(17, 22, 15)))
    }

    @Test
    fun `streak counts back from today when checked in`() {
        val today = LocalDate.of(2026, 11, 17)
        val days = setOf(today, today.minusDays(1), today.minusDays(2), today.minusDays(4))
        assertEquals(3, MedicationSchedule.streak(days, today))
    }

    @Test
    fun `streak keeps yesterday's run while tonight is still pending`() {
        val today = LocalDate.of(2026, 11, 17)
        val days = setOf(today.minusDays(1), today.minusDays(2))
        assertEquals(2, MedicationSchedule.streak(days, today))
    }

    @Test
    fun `streak is zero after a missed night`() {
        val today = LocalDate.of(2026, 11, 17)
        assertEquals(0, MedicationSchedule.streak(setOf(today.minusDays(2)), today))
        assertEquals(0, MedicationSchedule.streak(emptySet(), today))
    }

    @Test
    fun `next trigger follows a custom reminder time`() {
        val time = LocalTime.of(8, 30)
        assertEquals(at(17, 8, 30), MedicationSchedule.nextTrigger(at(17, 7, 0), time))
        assertEquals(at(18, 8, 30), MedicationSchedule.nextTrigger(at(17, 9, 0), time))
    }

    @Test
    fun `reminder before the day boundary belongs to the previous check-in day`() {
        val day = LocalDate.of(2026, 11, 17)
        assertEquals(at(17, 9, 0), MedicationSchedule.reminderAt(day, at(17, 12, 0)))
        assertEquals(at(18, 1, 0), MedicationSchedule.reminderAt(day, at(17, 12, 0), LocalTime.of(1, 0)))
    }

    @Test
    fun `not overdue before the reminder time`() {
        assertFalse(MedicationSchedule.isOverdue(at(17, 21, 59), emptySet(), evening))
    }

    @Test
    fun `overdue from the reminder time until checked in`() {
        assertTrue(MedicationSchedule.isOverdue(at(17, 22, 0), emptySet(), evening))
        assertTrue(MedicationSchedule.isOverdue(at(17, 23, 59), emptySet(), evening))
        // 过了零点仍是前一天那次打卡
        assertTrue(MedicationSchedule.isOverdue(at(18, 2, 0), emptySet(), evening))
        assertFalse(MedicationSchedule.isOverdue(at(17, 23, 0), setOf(LocalDate.of(2026, 11, 17)), evening))
        assertFalse(MedicationSchedule.isOverdue(at(18, 2, 0), setOf(LocalDate.of(2026, 11, 17)), evening))
    }

    @Test
    fun `overdue ends when the makeup window closes, not at the day boundary`() {
        // 默认 12 小时补打卡：17 号 22:00 的每日事宜到 18 号 10:00 为止（含）
        assertTrue(MedicationSchedule.isOverdue(at(18, 4, 0), emptySet(), evening))
        assertTrue(MedicationSchedule.isOverdue(at(18, 10, 0), emptySet(), evening))
        assertFalse(MedicationSchedule.isOverdue(at(18, 10, 1), emptySet(), evening))
        assertFalse(MedicationSchedule.isOverdue(at(18, 12, 0), emptySet(), evening))
    }

    @Test
    fun `overdue follows a custom makeup window`() {
        assertTrue(MedicationSchedule.isOverdue(at(18, 4, 0), emptySet(), evening, graceHours = 6))
        assertFalse(MedicationSchedule.isOverdue(at(18, 4, 1), emptySet(), evening, graceHours = 6))
    }

    @Test
    fun `morning reminder is overdue the same day until its window closes`() {
        val time = LocalTime.of(8, 0)
        assertFalse(MedicationSchedule.isOverdue(at(17, 7, 59), emptySet(), time))
        assertTrue(MedicationSchedule.isOverdue(at(17, 8, 0), emptySet(), time))
        assertTrue(MedicationSchedule.isOverdue(at(17, 20, 0), emptySet(), time))
        // 08:00 + 12 小时 = 20:00，过了就作废
        assertFalse(MedicationSchedule.isOverdue(at(17, 20, 1), emptySet(), time))
    }

    @Test
    fun `after-midnight reminder is overdue only after it fires`() {
        val time = LocalTime.of(1, 0)
        // 17 号的每日事宜 18 号 01:00 提醒，补打卡到 13:00
        assertFalse(MedicationSchedule.isOverdue(at(17, 23, 0), emptySet(), time))
        assertFalse(MedicationSchedule.isOverdue(at(18, 0, 59), emptySet(), time))
        assertTrue(MedicationSchedule.isOverdue(at(18, 1, 0), emptySet(), time))
        assertTrue(MedicationSchedule.isOverdue(at(18, 4, 0), emptySet(), time))
        assertTrue(MedicationSchedule.isOverdue(at(18, 13, 0), emptySet(), time))
        assertFalse(MedicationSchedule.isOverdue(at(18, 13, 1), emptySet(), time))
    }

    @Test
    fun `check-in is locked until the scheduled time`() {
        val dose = MedicationSchedule.currentDose(at(17, 21, 59), evening)
        assertFalse(dose.open)
        assertEquals(LocalDate.of(2026, 11, 17), dose.day)
        assertEquals(at(17, 22, 0), dose.opensAt)
        assertEquals(at(18, 10, 0), dose.closesAt)
        // 前一天补打卡时限（10:00）一过，白天就一直锁着，等的是今天这一次
        assertFalse(MedicationSchedule.currentDose(at(17, 11, 0), evening).open)
        // 时限之前白天还是前一天的补打卡期：开着，记在 16 号
        val makeup = MedicationSchedule.currentDose(at(17, 9, 0), evening)
        assertTrue(makeup.open)
        assertEquals(LocalDate.of(2026, 11, 16), makeup.day)
    }

    @Test
    fun `check-in opens exactly at the scheduled time`() {
        val dose = MedicationSchedule.currentDose(at(17, 22, 0), evening)
        assertTrue(dose.open)
        assertEquals(LocalDate.of(2026, 11, 17), dose.day)
        assertEquals(at(17, 22, 0), dose.opensAt)
    }

    @Test
    fun `check-in window stays open across midnight until the limit, inclusive`() {
        val last = MedicationSchedule.currentDose(at(18, 10, 0), evening)
        assertTrue(last.open)
        assertEquals(LocalDate.of(2026, 11, 17), last.day)
        assertEquals(at(18, 10, 0), last.closesAt)
    }

    @Test
    fun `after the limit the check-in window is gone and the next one waits`() {
        val dose = MedicationSchedule.currentDose(at(18, 10, 1), evening)
        assertFalse(dose.open)
        assertEquals(LocalDate.of(2026, 11, 18), dose.day)
        assertEquals(at(18, 22, 0), dose.opensAt)
        assertEquals(at(19, 10, 0), dose.closesAt)
    }

    @Test
    fun `a custom makeup window moves the limit`() {
        assertTrue(MedicationSchedule.currentDose(at(18, 4, 0), evening, graceHours = 6).open)
        assertFalse(MedicationSchedule.currentDose(at(18, 4, 1), evening, graceHours = 6).open)
    }

    @Test
    fun `makeup window is clamped to 1 to 24 hours`() {
        assertTrue(MedicationSchedule.currentDose(at(17, 23, 0), evening, graceHours = 0).open)
        assertFalse(MedicationSchedule.currentDose(at(17, 23, 1), evening, graceHours = 0).open)
        // 24 小时：窗口刚好接到下一次，不重叠 —— 下一次开放的那一刻就切过去
        val old = MedicationSchedule.currentDose(at(18, 21, 59), evening, graceHours = 99)
        assertTrue(old.open)
        assertEquals(LocalDate.of(2026, 11, 17), old.day)
        val next = MedicationSchedule.currentDose(at(18, 22, 0), evening, graceHours = 99)
        assertTrue(next.open)
        assertEquals(LocalDate.of(2026, 11, 18), next.day)
    }

    @Test
    fun `morning check-in window opens at its time and closes twelve hours later`() {
        val time = LocalTime.of(8, 0)
        assertFalse(MedicationSchedule.currentDose(at(17, 7, 59), time).open)
        assertTrue(MedicationSchedule.currentDose(at(17, 8, 0), time).open)
        val closed = MedicationSchedule.currentDose(at(17, 20, 1), time)
        assertFalse(closed.open)
        assertEquals(LocalDate.of(2026, 11, 18), closed.day)
        assertEquals(at(18, 8, 0), closed.opensAt)
    }

    @Test
    fun `after-midnight check-in window belongs to the previous day`() {
        val time = LocalTime.of(1, 0)
        val open = MedicationSchedule.currentDose(at(18, 1, 0), time)
        assertTrue(open.open)
        assertEquals(LocalDate.of(2026, 11, 17), open.day)
        assertEquals(at(18, 13, 0), open.closesAt)
        val closed = MedicationSchedule.currentDose(at(18, 13, 1), time)
        assertFalse(closed.open)
        assertEquals(LocalDate.of(2026, 11, 18), closed.day)
        assertEquals(at(19, 1, 0), closed.opensAt)
    }

    @Test
    fun `best streak finds the longest run`() {
        val d = LocalDate.of(2026, 11, 1)
        val days = setOf(d, d.plusDays(1), d.plusDays(3), d.plusDays(4), d.plusDays(5), d.plusDays(7))
        assertEquals(3, MedicationSchedule.bestStreak(days))
        assertEquals(0, MedicationSchedule.bestStreak(emptySet()))
        assertEquals(1, MedicationSchedule.bestStreak(setOf(d)))
    }

    @Test
    fun `milestones`() {
        assertEquals(7, MedicationSchedule.milestoneReached(7))
        assertNull(MedicationSchedule.milestoneReached(8))
        assertEquals(3, MedicationSchedule.nextMilestone(0))
        assertEquals(7, MedicationSchedule.nextMilestone(3))
        assertEquals(14, MedicationSchedule.nextMilestone(8))
        assertNull(MedicationSchedule.nextMilestone(365))
    }

    @Test
    fun `milestone progress shows the share of the next streak goal`() {
        assertEquals(0f, MedicationSchedule.milestoneProgress(0), 0.001f)
        assertEquals(2f / 3, MedicationSchedule.milestoneProgress(2), 0.001f)
        assertEquals(6f / 7, MedicationSchedule.milestoneProgress(6), 0.001f)
        assertEquals(7f / 14, MedicationSchedule.milestoneProgress(7), 0.001f)
        assertEquals(12f / 14, MedicationSchedule.milestoneProgress(12), 0.001f)
        assertEquals(1f, MedicationSchedule.milestoneProgress(365), 0.001f)
        assertEquals(1f, MedicationSchedule.milestoneProgress(400), 0.001f)
    }

    @Test
    fun `month progress counts from the first check-in`() {
        val today = LocalDate.of(2026, 11, 17)
        // 11 号开始用，11..16 六天打了五天，今晚还没打 → 不算进分母
        val days = (11..16).filter { it != 13 }.map { LocalDate.of(2026, 11, it) }.toSet()
        assertEquals(MonthProgress(5, 6), MedicationSchedule.monthProgress(days, YearMonth.of(2026, 11), today))
        assertEquals(83, MonthProgress(5, 6).percent)
    }

    @Test
    fun `month progress includes tonight once checked in`() {
        val today = LocalDate.of(2026, 11, 17)
        val days = setOf(LocalDate.of(2026, 11, 16), today)
        assertEquals(MonthProgress(2, 2), MedicationSchedule.monthProgress(days, YearMonth.of(2026, 11), today))
    }

    @Test
    fun `month progress for a past month covers the whole month`() {
        val today = LocalDate.of(2026, 11, 17)
        val days = setOf(LocalDate.of(2026, 9, 30), LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31))
        assertEquals(MonthProgress(2, 31), MedicationSchedule.monthProgress(days, YearMonth.of(2026, 10), today))
    }

    @Test
    fun `month progress is empty before any check-in`() {
        val today = LocalDate.of(2026, 11, 17)
        assertEquals(MonthProgress(0, 0), MedicationSchedule.monthProgress(emptySet(), YearMonth.of(2026, 11), today))
        assertNull(MonthProgress(0, 0).percent)
        // 第一次打卡在这个月之后：这个月没有应打天数
        val days = setOf(LocalDate.of(2026, 11, 10))
        assertEquals(MonthProgress(0, 0), MedicationSchedule.monthProgress(days, YearMonth.of(2026, 10), today))
    }
}
