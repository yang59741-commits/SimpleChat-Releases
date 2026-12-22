package com.simplechat.app.memory

import com.simplechat.app.data.SplashBirthday
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class BirthdayMemoryTest {
    @Test
    fun changingAndClearingTheSettingReplacesTheBirthdayImmediately() {
        val today = LocalDate.of(2025, 2, 28)
        val current = birthdayMemory(SplashBirthday(today), today)
        assertTrue("公历2月28日" in current && "生日祝福" in current)
        val changed = birthdayMemory(SplashBirthday(2, 29), today)
        assertTrue("公历2月29日" in changed && "2028-02-29" in changed)
        assertFalse("2月28日" in changed || "生日祝福" in changed)
        assertEquals("", birthdayMemory(null, today))
    }

    @Test
    fun lunarLeapMonthUsesTheSameCelebrationDayAsTheSplash() {
        val birthday = SplashBirthday(6, 1, lunar = true, leapMonth = true)
        val regular = birthdayMemory(birthday, LocalDate.of(2025, 6, 25))
        assertTrue("农历闰6月1日" in regular && "2025-07-25" in regular)
        assertFalse("生日祝福" in regular)
        assertTrue("生日祝福" in birthdayMemory(birthday, LocalDate.of(2025, 7, 25)))
    }

    @Test
    fun shortLunarMonthPreservesTheOriginalDateAndGreetsOnTheObservedDay() {
        val memory = birthdayMemory(SplashBirthday(2, 30, lunar = true), LocalDate.of(2026, 4, 16))
        assertTrue("农历2月30日" in memory && "2026-04-16" in memory && "生日祝福" in memory)
    }

    @Test
    fun lunarTableEndKeepsOnlyTheKnownBirthday() {
        val memory = birthdayMemory(SplashBirthday(12, 30, lunar = true), LocalDate.of(2100, 12, 31))
        assertTrue("农历12月30日" in memory)
        assertFalse("生日祝福" in memory || "null" in memory || "2101" in memory)
    }
}
