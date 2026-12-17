package com.simplechat.app.data

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SplashBirthdayPreferencesTest {
    private val birthdayKey = stringPreferencesKey("splash_birthday")

    @Test
    fun birthdayRoundTripsAsIsoMonthDayWithoutYear() {
        val preferences = mutablePreferencesOf()
        val birthday = SplashBirthday(3, 7)

        preferences.setSplashBirthday(birthday)

        assertEquals("--03-07", preferences[birthdayKey])
        assertEquals(birthday, preferences.splashBirthday)
    }

    @Test
    fun leapDayIsReadWithoutAdjustingToTheCurrentYear() {
        val preferences = mutablePreferencesOf(birthdayKey to "--02-29")
        assertEquals(SplashBirthday(2, 29), preferences.splashBirthday)
    }

    @Test
    fun lunarDatesRetainTheirOriginalDayAndLeapMonthFlag() {
        val preferences = mutablePreferencesOf()
        val secondMonth = SplashBirthday(2, 30, lunar = true)
        val leapSixth = SplashBirthday(6, 1, lunar = true, leapMonth = true)

        preferences.setSplashBirthday(secondMonth)
        assertEquals("lunar:2-30", preferences[birthdayKey])
        assertEquals(secondMonth, preferences.splashBirthday)

        preferences.setSplashBirthday(leapSixth)
        assertEquals("leap:6-1", preferences[birthdayKey])
        assertEquals(leapSixth, preferences.splashBirthday)
    }

    @Test
    fun missingOrInvalidBirthdayIsTreatedAsUnset() {
        val preferences = mutablePreferencesOf()
        assertNull(preferences.splashBirthday)
        val invalid = listOf(
            "", "2024-03-07", "--02-30", "--13-01",
            "lunar:0-1", "lunar:2-31", "leap:13-1", "leap:6-0", "lunar:1-",
        )
        for (value in invalid) {
            preferences[birthdayKey] = value
            assertNull(value, preferences.splashBirthday)
        }
    }

    @Test
    fun clearingBirthdayRemovesOnlyItsKey() {
        val otherKey = stringPreferencesKey("other")
        val preferences = mutablePreferencesOf(otherKey to "keep")

        for (stored in listOf("--12-31", "lunar:2-30", "leap:6-1")) {
            preferences[birthdayKey] = stored
            preferences.setSplashBirthday(null)

            assertNull(preferences[birthdayKey])
            assertNull(preferences.splashBirthday)
            assertEquals("keep", preferences[otherKey])
        }
    }
}
