package com.simplechat.app.ui

import com.simplechat.app.data.SplashBirthday
import com.simplechat.app.medication.Season
import com.simplechat.app.ui.SplashOccasion.*
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class SplashCalendarTest {
    @Test fun birthdayRequiresAnExactMonthAndDayAndOverridesAllOtherOccasions() {
        val overlap = LocalDate.of(2025, 10, 6)
        assertEquals(MID_AUTUMN, splashDay(overlap).occasion)
        assertEquals(BIRTHDAY, splashDay(overlap, SplashBirthday(10, 6)).occasion)
        val birthday = SplashBirthday(2, 29)
        assertEquals(BIRTHDAY, splashDay(LocalDate.of(2028, 2, 29), birthday).occasion)
        assertEquals(EVERYDAY, splashDay(LocalDate.of(2027, 2, 28), birthday).occasion)
        assertEquals(EVERYDAY, splashDay(LocalDate.of(2027, 3, 1), birthday).occasion)
    }

    @Test fun seasonChangesOnTheFirstDayOfEachQuarterStartingInMarch() {
        listOf(Season.SPRING, Season.SUMMER, Season.AUTUMN, Season.WINTER).forEachIndexed { i, season ->
            val start = LocalDate.of(2026, 3 * (i + 1), 1)
            assertEquals(season, splashDay(start).season)
            assertEquals(season, splashDay(start.plusMonths(3).minusDays(1)).season)
        }
    }

    @Test fun fixedDatesAndHolidayRanges() {
        checkDates(
            "2026-12-31" to YEAR_END, "2027-01-01" to NEW_YEAR, "2027-01-02" to EVERYDAY,
            "2026-02-14" to VALENTINE, "2026-05-01" to LABOUR, "2026-06-01" to CHILDREN,
            "2026-10-01" to NATIONAL_DAY, "2026-10-07" to NATIONAL_DAY, "2026-10-08" to COLD_DEW,
            "2026-10-31" to HALLOWEEN, "2026-12-24" to CHRISTMAS_EVE, "2026-12-25" to CHRISTMAS,
        )
    }

    @Test fun solarTermsVaryAndTakePriorityOverEaster() {
        checkDates(
            "2024-04-04" to QINGMING, "2026-04-05" to QINGMING, "2042-04-04" to QINGMING,
            "2042-04-05" to EVERYDAY, "2043-04-05" to QINGMING, "2050-04-04" to QINGMING,
            "2025-12-21" to WINTER_SOLSTICE, "2026-12-22" to WINTER_SOLSTICE,
            "2050-12-22" to WINTER_SOLSTICE, "2051-12-22" to EVERYDAY,
        )
    }

    @Test fun movableWesternDates() {
        checkDates(
            "2024-03-31" to EASTER, "2025-04-20" to EASTER,
            "2025-05-11" to MOTHER, "2026-05-10" to MOTHER,
            "2025-06-15" to FATHER, "2026-06-21" to FATHER,
            "2024-11-28" to THANKSGIVING, "2026-11-26" to THANKSGIVING,
        )
    }

    @Test fun lunarYearEndFollowsBothThirtyAndTwentyNineDayMonths() {
        checkDates(
            "2024-02-08" to EVERYDAY, "2024-02-09" to NEW_YEAR_EVE,
            "2025-01-28" to NEW_YEAR_EVE, "2025-01-29" to SPRING_FESTIVAL,
            "2025-02-04" to RENRI, "2025-02-05" to EVERYDAY, "2025-02-12" to LANTERN,
        )
    }

    @Test fun lunarHolidaysSkipLeapMonthsAndOverrideNationalDay() {
        checkDates(
            "2009-05-28" to DRAGON_BOAT, "2009-06-27" to EVERYDAY, // Leap fifth month, day five.
            "2025-01-07" to LABA, "2025-01-22" to LITTLE_NEW_YEAR, "2025-01-23" to LITTLE_NEW_YEAR,
            "2025-05-31" to DRAGON_BOAT, "2025-08-29" to QIXI,
            "2025-10-06" to MID_AUTUMN, "2025-10-29" to DOUBLE_NINTH,
        )
    }

    @Test fun lunarDatesAcrossGregorianYearAndShortTwelfthMonth() {
        checkDates(
            "2022-01-10" to LABA, "2022-12-30" to LABA, "2023-12-30" to EVERYDAY,
            "2027-01-30" to LITTLE_NEW_YEAR, "2027-01-31" to LITTLE_NEW_YEAR,
            "2027-02-05" to NEW_YEAR_EVE, "2027-02-06" to SPRING_FESTIVAL,
            "2027-02-12" to RENRI, "2027-02-13" to RADIO,
            "2027-02-20" to LANTERN, "2027-02-21" to EVERYDAY,
        )
    }

    @Test fun traditionalDaysAndSolarTermsUseTheCalendarForThatYear() {
        checkDates(
            "2026-02-12" to TOFU_DAY, "2026-02-15" to PAPER_CUTTING,
            "2026-02-18" to VISITING_HOME, "2026-02-21" to WELCOME_FORTUNE,
            "2026-02-23" to RENRI, "2026-03-13" to GRANARY,
            "2026-03-20" to DRAGON_HEAD, "2026-03-30" to FLOWER_FESTIVAL,
            "2026-04-19" to SHANGSI, "2026-05-24" to BUDDHA_BIRTHDAY,
            "2026-07-19" to SUN_CLOTHES, "2026-08-27" to ZHONGYUAN,
            "2026-11-09" to WINTER_CLOTHES, "2026-11-23" to XIAYUAN,
            "2027-02-19" to RAIN_WATER, "2027-05-06" to SUMMER_BEGINS,
        )
    }

    @Test fun familyDaysOverrideMinorOccasionsAndYieldToBirthdays() {
        checkDates(
            "2024-06-16" to FATHER, "2026-06-21" to FATHER, "2046-05-13" to MOTHER,
            "2027-05-15" to FAMILY_DAY, "2026-10-04" to ANIMAL_DAY,
        )
        val father = LocalDate.of(2026, 6, 21)
        assertEquals(SUMMER_SOLSTICE, solarTerm(father))
        assertEquals(BIRTHDAY, splashDay(father, SplashBirthday(father)).occasion)
    }

    @Test fun regionalCelebrationsFollowTheirOwnDatesAndWeekdays() {
        checkDates(
            "2025-03-04" to CARNIVAL, "2026-03-04" to HOLI, "2026-11-08" to DIWALI,
            "2033-01-02" to EID, "2033-12-23" to EID,
            "2026-05-09" to MIGRATORY_BIRDS, "2026-10-10" to MIGRATORY_BIRDS,
            "2026-08-26" to TOMATINA, "2026-09-19" to RED_PANDA, "2026-09-20" to OKTOBERFEST,
            "2026-08-13" to WOLF, "2026-12-26" to BOXING_DAY,
        )
    }

    @Test fun everyOccasionHasAtLeastOneReachableDateDespiteCollisions() {
        val expected = SplashOccasion.entries.toSet() - BIRTHDAY
        val actual = mutableSetOf<SplashOccasion>()
        var date = LocalDate.of(2026, 1, 1)
        while (date.year <= 2050) {
            actual += splashDay(date).occasion
            date = date.plusDays(1)
        }
        assertEquals(expected, actual)
    }

    private fun checkDates(vararg cases: Pair<String, SplashOccasion>) {
        for ((date, expected) in cases) {
            assertEquals(date, expected, splashDay(LocalDate.parse(date)).occasion)
        }
    }
}
