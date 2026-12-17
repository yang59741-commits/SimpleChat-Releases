package com.simplechat.app.data

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import java.time.MonthDay
import java.time.format.DateTimeParseException

// 保留原有公历 --MM-dd，农历和闰月显式标记。农历二月三十不能用 MonthDay 表示。
private val splashBirthdayKey = stringPreferencesKey("splash_birthday")
private val lunarDate = Regex("""(lunar|leap):(\d{1,2})-(\d{1,2})""")

internal val Preferences.splashBirthday: SplashBirthday?
    get() {
        val stored = this[splashBirthdayKey] ?: return null
        lunarDate.matchEntire(stored)?.let { match ->
            val (kind, monthText, dayText) = match.destructured
            val month = monthText.toInt()
            val day = dayText.toInt()
            if (month !in 1..12 || day !in 1..30) return null
            return SplashBirthday(month, day, lunar = true, leapMonth = kind == "leap")
        }
        return try {
            val date = MonthDay.parse(stored)
            SplashBirthday(date.monthValue, date.dayOfMonth)
        } catch (_: DateTimeParseException) {
            null
        }
    }

internal fun MutablePreferences.setSplashBirthday(value: SplashBirthday?) {
    if (value == null) {
        remove(splashBirthdayKey)
        return
    }
    this[splashBirthdayKey] = if (value.lunar) {
        val prefix = if (value.leapMonth) "leap" else "lunar"
        "$prefix:${value.month}-${value.day}"
    } else {
        MonthDay.of(value.month, value.day).toString()
    }
}
