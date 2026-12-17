package com.simplechat.app.data

import java.time.LocalDate
import java.time.Month
import java.time.MonthDay

/** 生日只保存原历法的月和日。闰月出生时，只有同名闰月才会替代该年的普通月。 */
data class SplashBirthday(
    val month: Int,
    val day: Int,
    val lunar: Boolean = false,
    val leapMonth: Boolean = false,
) {
    constructor(date: LocalDate) : this(date.monthValue, date.dayOfMonth)

    init {
        require(month in 1..12 && day in 1..birthdayMonthLength(month, lunar))
        require(lunar || !leapMonth)
    }

    fun nextOnOrAfter(today: LocalDate): LocalDate? {
        if (!lunar) {
            val date = MonthDay.of(month, day)
            var year = today.year
            if (date < MonthDay.from(today)) year++
            // MonthDay.atYear 在平年会把 2 月 29 日调整到 28 日，公历生日沿用精确匹配。
            while (!date.isValidYear(year)) year++
            return date.atYear(year)
        }
        // 岁末生日可能在下一公历年的一、二月。同一公历年也可能有两次不同农历年的生日。
        for (year in today.year - 1..today.year + 1) {
            val date = lunarMonths(year)?.occurrence(month, day, leapMonth) ?: continue
            if (date >= today) return date
        }
        return null
    }
}

internal fun birthdayMonthLength(month: Int, lunar: Boolean): Int =
    if (lunar) 30 else Month.of(month).maxLength()

internal class LunarMonths(
    year: Int,
    firstMonth: Int,
    firstDay: Int,
    private val leapMonth: Int,
    private vararg val days: Int,
) {
    private val start = LocalDate.of(year, firstMonth, firstDay)

    fun occurrence(month: Int, day: Int, preferLeap: Boolean): LocalDate? {
        val afterLeap = leapMonth != 0 && (month > leapMonth || (preferLeap && month == leapMonth))
        val index = if (afterLeap) month else month - 1
        val length = days[index]
        // 只在完整小月把三十移到廿九，不能把对照表边界当作月末。
        val actualDay = if (day == 30 && length == 29) 29 else day
        if (actualDay > length) return null
        var offset = actualDay - 1
        for (i in 0 until index) offset += days[i]
        return start.plusDays(offset.toLong()).takeIf { it.year >= 1901 }
    }
}
