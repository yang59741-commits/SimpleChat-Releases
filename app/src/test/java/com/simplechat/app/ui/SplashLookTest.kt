package com.simplechat.app.ui

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.simplechat.app.R.drawable as Art
import com.simplechat.app.data.setSplashBirthday
import com.simplechat.app.data.splashBirthday
import com.simplechat.app.data.SplashBirthday
import com.simplechat.app.medication.Season
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SplashLookTest {
    @Test fun birthdaysOverrideHolidaysWithSeasonalCharactersAndLettering() {
        fun checkBirthday(date: LocalDate, character: Int, lettering: Int) {
            val look = splashDay(date, SplashBirthday(date)).look()
            assertEquals(date.toString(), character, look.character)
            assertEquals(date.toString(), lettering, look.layer)
        }

        checkBirthday(LocalDate.of(2026, 5, 1), Art.splash_pose_birthday_spring, Art.splash_knit_birthday_spring)
        checkBirthday(LocalDate.of(2026, 6, 1), Art.splash_pose_birthday_summer, Art.splash_knit_birthday_summer)
        checkBirthday(LocalDate.of(2025, 10, 6), Art.splash_pose_birthday_autumn, Art.splash_knit_birthday_autumn)
        checkBirthday(LocalDate.of(2026, 12, 25), Art.splash_pose_birthday_winter, Art.splash_knit_birthday_winter)
    }

    @Test fun everyPreviewMatchesTheSavedGreetingAndClearingRestoresTheCalendar() {
        val prefs = mutablePreferencesOf()
        val first = LocalDate.of(2028, 1, 1)
        repeat(first.lengthOfYear()) { offset ->
            val today = first.plusDays(offset.toLong())
            val date = SplashBirthday(today)
            val next = requireNotNull(date.nextOnOrAfter(first))
            assertEquals(today, next)
            val preview = splashDay(next, SplashBirthday(next))
            prefs.setSplashBirthday(date)
            val greeting = splashDay(today, prefs.splashBirthday)
            assertEquals(today.toString(), SplashOccasion.BIRTHDAY, greeting.occasion)
            assertEquals(today.toString(), preview.look(), greeting.look())
            val tomorrow = today.plusDays(1)
            assertEquals(splashDay(tomorrow), splashDay(tomorrow, prefs.splashBirthday))
            prefs.setSplashBirthday(null)
            assertEquals(splashDay(today), splashDay(today, prefs.splashBirthday))
        }
    }

    @Test fun lunarPreviewUsesTheConvertedSeasonAndWinsOverHolidays() {
        val prefs = mutablePreferencesOf()
        val birthday = SplashBirthday(1, 15, lunar = true)
        prefs.setSplashBirthday(birthday)
        // 正月十五在 2025 年是冬天，2026 年已到春天。
        val winter = LocalDate.of(2025, 2, 12)
        val spring = LocalDate.of(2026, 3, 3)
        assertEquals(winter, birthday.nextOnOrAfter(LocalDate.of(2025, 1, 1)))
        assertEquals(spring, birthday.nextOnOrAfter(winter.plusDays(1)))
        assertEquals(Art.splash_pose_birthday_winter, splashDay(winter, prefs.splashBirthday).look().character)
        assertEquals(Art.splash_pose_birthday_spring, splashDay(spring, prefs.splashBirthday).look().character)
        assertEquals(SplashOccasion.LANTERN, splashDay(spring).occasion)
        prefs.setSplashBirthday(null)
        assertEquals(SplashOccasion.LANTERN, splashDay(spring, prefs.splashBirthday).occasion)
    }

    @Test fun eachThemeHasTwoExclusivePosesAndMatchingLettering() {
        val looks = Season.entries.flatMap { season ->
            SplashOccasion.entries.map { occasion -> SplashDay(season, occasion).look() }
        }
        val themes = looks.distinct()
        assertEquals(140, themes.size)
        assertEquals(themes.size, themes.map { it.layer }.toSet().size)
        assertEquals(2 * themes.size, themes.flatMap { listOf(it.character, it.entrance) }.toSet().size)
    }

    @Test fun parentalArtAndQuietDaysHaveTheIntendedEffects() {
        val father = splashDay(LocalDate.of(2026, 6, 21)).look()
        assertEquals(Art.splash_pose_peek_father, father.entrance)
        assertEquals(Art.splash_pose_father, father.character)
        assertEquals(SplashFlourish.HEARTS, father.flourish)
        val quietDays = listOf("2026-04-05", "2026-08-27", "2026-11-09", "2026-11-23")
        assertTrue(quietDays.all { splashDay(LocalDate.parse(it)).look().flourish == SplashFlourish.QUIET })
    }
}
