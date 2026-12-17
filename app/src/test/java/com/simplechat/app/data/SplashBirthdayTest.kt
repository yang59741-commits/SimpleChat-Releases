package com.simplechat.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class SplashBirthdayTest {
    @Test
    fun lunarNewYearIncludesTodayAndMovesWithEachLunarYear() {
        val birthday = SplashBirthday(1, 1, lunar = true)
        birthday.checkNext("2025-01-29", "2025-01-29")
        birthday.checkNext("2025-01-30", "2026-02-17")
        birthday.checkNext("2026-02-18", "2027-02-06")
    }

    @Test
    fun twelfthLunarMonthCanOccurTwiceInOneGregorianYear() {
        val birthday = SplashBirthday(12, 1, lunar = true)
        birthday.checkNext("2026-12-31", "2027-01-08")
        birthday.checkNext("2027-01-01", "2027-01-08")
        birthday.checkNext("2027-01-09", "2027-12-28")
    }

    @Test
    fun leapSixthMonthReplacesTheOrdinaryBirthdayOnlyForLeapMonthBirths() {
        val ordinary = SplashBirthday(6, 1, lunar = true)
        val leap = ordinary.copy(leapMonth = true)

        ordinary.checkNext("2025-06-25", "2025-06-25")
        leap.checkNext("2025-06-25", "2025-07-25")
        ordinary.checkNext("2025-06-26", "2026-07-14")
        leap.checkNext("2025-07-26", "2026-07-14")
    }

    @Test
    fun thirtiethMovesToTheLastDayOnlyInShortLunarMonths() {
        val birthday = SplashBirthday(2, 30, lunar = true)
        birthday.checkNext("2026-04-16", "2026-04-16")
        birthday.checkNext("2026-04-17", "2027-04-06")
    }

    @Test
    fun gregorianLeapDaySkipsNonLeapYears() {
        val birthday = SplashBirthday(2, 29)
        birthday.checkNext("2025-02-28", "2028-02-29")
        birthday.checkNext("2028-02-29", "2028-02-29")
        birthday.checkNext("2028-03-01", "2032-02-29")
    }

    @Test
    fun partialMonthsAtTheCalendarEdgesDoNotInventBirthdays() {
        SplashBirthday(11, 11, lunar = true).checkNext("1901-01-01", "1901-01-01")
        SplashBirthday(12, 1, lunar = true).checkNext("2100-12-30", "2100-12-31")
        val end = LocalDate.of(2100, 12, 31)
        assertNull(SplashBirthday(12, 30, lunar = true).nextOnOrAfter(end))
        assertNull(SplashBirthday(1, 1, lunar = true).nextOnOrAfter(end))
    }

    private fun SplashBirthday.checkNext(today: String, expected: String) {
        assertEquals(LocalDate.parse(expected), nextOnOrAfter(LocalDate.parse(today)))
    }
}
