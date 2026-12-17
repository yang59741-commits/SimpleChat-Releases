package com.simplechat.app.ui

import com.simplechat.app.data.SplashBirthday
import com.simplechat.app.medication.Season
import com.simplechat.app.ui.SplashOccasion.*
import java.time.DayOfWeek
import java.time.LocalDate

internal enum class SplashOccasion {
    EVERYDAY, BIRTHDAY, NEW_YEAR, LITTLE_NEW_YEAR, NEW_YEAR_EVE, SPRING_FESTIVAL,
    LANTERN, QINGMING, LABOUR, CHILDREN, DRAGON_BOAT, QIXI, MID_AUTUMN, NATIONAL_DAY,
    DOUBLE_NINTH, WINTER_SOLSTICE, LABA, VALENTINE, EASTER, MOTHER, FATHER, HALLOWEEN,
    THANKSGIVING, CHRISTMAS,
    SPRING_BEGINS, RAIN_WATER, INSECTS_AWAKEN, SPRING_EQUINOX, GRAIN_RAIN, SUMMER_BEGINS,
    GRAIN_BUDS, GRAIN_IN_EAR, SUMMER_SOLSTICE, MINOR_HEAT, MAJOR_HEAT, AUTUMN_BEGINS, END_HEAT,
    WHITE_DEW, AUTUMN_EQUINOX, COLD_DEW, FROST_DESCENT, WINTER_BEGINS, LIGHT_SNOW, HEAVY_SNOW,
    MINOR_COLD, GREAT_COLD,
    DRAGON_HEAD, FLOWER_FESTIVAL, VISITING_HOME, WELCOME_FORTUNE, RENRI, GRANARY, SHANGSI,
    BUDDHA_BIRTHDAY, SUN_CLOTHES, ZHONGYUAN, WINTER_CLOTHES, XIAYUAN, TOFU_DAY, PAPER_CUTTING,
    WOMEN, ARBOR, SPACE_CHINA, YOUTH, NURSE, TOURISM, LOVE_520, JULY_FIRST, AUGUST_FIRST,
    DOCTORS, TEACHERS, YEAR_END,
    WHITE_DAY, ST_PATRICK, APRIL_FOOLS, HINAMATSURI, KOINOBORI, TANABATA, SONGKRAN, CARNIVAL,
    TOMATINA, HOLI, DIWALI, EID, FRANCE_DAY, OKTOBERFEST, SHICHIGOSAN, DAY_OF_DEAD,
    CHRISTMAS_EVE, BOXING_DAY,
    POLAR_BEAR, PANDA, PENGUIN, SEA_TURTLE, TIGER, CAT, ELEPHANT, WOLF, DOG, ANIMAL_DAY,
    MIGRATORY_BIRDS, RED_PANDA,
    WETLANDS, FORESTS, WATER, WEATHER, EARTH, BIODIVERSITY, ENVIRONMENT, OCEANS, MOON, FOOD,
    SCIENCE, MOUNTAINS,
    EDUCATION, RADIO, HEALTH, ART, BOOK, DANCE, MUSEUM, TEA, FOOTBALL, BICYCLE, FRIENDSHIP,
    POST, VOLUNTEERS, PEACE, JAZZ, TELEVISION, TOURISM_WORLD, CHINESE_LANGUAGE, HAPPINESS,
    FAMILY_DAY,
}

internal data class SplashDay(val season: Season, val occasion: SplashOccasion)

internal fun splashDay(date: LocalDate, birthday: SplashBirthday? = null): SplashDay {
    val occasion = when {
        birthday?.nextOnOrAfter(date) == date -> BIRTHDAY
        date.dayOfWeek == DayOfWeek.SUNDAY && date.monthValue == 5 && date.dayOfMonth in 8..14 -> MOTHER
        date.dayOfWeek == DayOfWeek.SUNDAY && date.monthValue == 6 && date.dayOfMonth in 15..21 -> FATHER
        else -> chineseOccasion(date) ?: solarOccasion(date)
    }
    return SplashDay(Season.of(date), occasion)
}

private fun solarOccasion(date: LocalDate): SplashOccasion {
    val month = date.monthValue
    val day = date.dayOfMonth
    val mmdd = month * 100 + day
    val weekday = date.dayOfWeek
    when (mmdd) {
        101 -> return NEW_YEAR
        214 -> return VALENTINE
        501 -> return LABOUR
        601 -> return CHILDREN
        1001 -> return NATIONAL_DAY
        1031 -> return HALLOWEEN
        1224 -> return CHRISTMAS_EVE
        1225 -> return CHRISTMAS
        1231 -> return YEAR_END
    }
    if (month in 2..4) {
        val easter = westernEaster(date.year)
        if (date == easter) return EASTER
        if (date == easter.minusDays(47)) return CARNIVAL
    }
    if (month == 11 && day in 22..28 && weekday == DayOfWeek.THURSDAY) return THANKSGIVING

    // Specific celebrations can break up the longer National Day theme.
    regionalOccasion(date.year, mmdd)?.let { return it }
    solarTerm(date)?.let { return it }
    when {
        (month == 5 || month == 10) && day in 8..14 && weekday == DayOfWeek.SATURDAY -> return MIGRATORY_BIRDS
        month == 8 && day >= 25 && weekday == DayOfWeek.WEDNESDAY -> return TOMATINA
        month == 9 && day in 15..21 && weekday == DayOfWeek.SATURDAY -> return RED_PANDA
        // First Sunday of the festival, just after its opening Saturday.
        month == 9 && day in 17..23 && weekday == DayOfWeek.SUNDAY -> return OKTOBERFEST
    }
    return when (mmdd) {
        124 -> EDUCATION
        202 -> WETLANDS
        213 -> RADIO
        227 -> POLAR_BEAR
        303 -> HINAMATSURI
        308 -> WOMEN
        312 -> ARBOR
        314 -> WHITE_DAY
        316 -> PANDA
        317 -> ST_PATRICK
        320 -> HAPPINESS
        321 -> FORESTS
        322 -> WATER
        323 -> WEATHER
        401 -> APRIL_FOOLS
        407 -> HEALTH
        413 -> SONGKRAN
        415 -> ART
        420 -> CHINESE_LANGUAGE
        422 -> EARTH
        423 -> BOOK
        424 -> SPACE_CHINA
        425 -> PENGUIN
        429 -> DANCE
        430 -> JAZZ
        504 -> YOUTH
        505 -> KOINOBORI
        512 -> NURSE
        515 -> FAMILY_DAY
        518 -> MUSEUM
        519 -> TOURISM
        520 -> LOVE_520
        521 -> TEA
        522 -> BIODIVERSITY
        525 -> FOOTBALL
        603 -> BICYCLE
        605 -> ENVIRONMENT
        608 -> OCEANS
        616 -> SEA_TURTLE
        701 -> JULY_FIRST
        707 -> TANABATA
        714 -> FRANCE_DAY
        720 -> MOON
        729 -> TIGER
        730 -> FRIENDSHIP
        801 -> AUGUST_FIRST
        808 -> CAT
        812 -> ELEPHANT
        813 -> WOLF
        819 -> DOCTORS
        826 -> DOG
        910 -> TEACHERS
        921 -> PEACE
        927 -> TOURISM_WORLD
        1004 -> ANIMAL_DAY
        1009 -> POST
        1016 -> FOOD
        1102 -> DAY_OF_DEAD
        1110 -> SCIENCE
        1115 -> SHICHIGOSAN
        1121 -> TELEVISION
        1205 -> VOLUNTEERS
        1211 -> MOUNTAINS
        1226 -> BOXING_DAY
        in 1002..1007 -> NATIONAL_DAY
        else -> EVERYDAY
    }
}

// Approximate local observances. India uses the colour day of Holi and the main
// Diwali celebration. Eid follows the Saudi Umm al-Qura calendar, including both
// occurrences in 2033. Dates may differ with local moon sighting.
// https://panchang.astrosage.com/calendars/hindu-calendar?date=2027
// https://www.al-habib.info/islamic-calendar/ummulqura/islamic-calendar-ummulqura-2027-ce.htm
private class RegionalDates(val holi: Int, val diwali: Int, val eid: Int, val secondEid: Int? = null)

private fun regionalOccasion(year: Int, mmdd: Int): SplashOccasion? {
    val dates = when (year) {
        2024 -> RegionalDates(325, 1031, 410)
        2025 -> RegionalDates(314, 1020, 330)
        2026 -> RegionalDates(304, 1108, 320)
        2027 -> RegionalDates(322, 1029, 309)
        2028 -> RegionalDates(311, 1017, 226)
        2029 -> RegionalDates(301, 1105, 214)
        2030 -> RegionalDates(320, 1026, 204)
        2031 -> RegionalDates(309, 1114, 124)
        2032 -> RegionalDates(327, 1102, 114)
        2033 -> RegionalDates(316, 1022, 102, 1223)
        2034 -> RegionalDates(305, 1110, 1212)
        2035 -> RegionalDates(324, 1030, 1201)
        2036 -> RegionalDates(312, 1018, 1119)
        2037 -> RegionalDates(302, 1107, 1108)
        2038 -> RegionalDates(321, 1027, 1029)
        2039 -> RegionalDates(311, 1115, 1019)
        2040 -> RegionalDates(329, 1104, 1007)
        2041 -> RegionalDates(318, 1024, 926)
        2042 -> RegionalDates(307, 1112, 915)
        2043 -> RegionalDates(326, 1101, 904)
        2044 -> RegionalDates(314, 1020, 824)
        2045 -> RegionalDates(303, 1108, 814)
        2046 -> RegionalDates(322, 1029, 803)
        2047 -> RegionalDates(312, 1018, 724)
        2048 -> RegionalDates(301, 1105, 712)
        2049 -> RegionalDates(320, 1026, 701)
        2050 -> RegionalDates(309, 1114, 620)
        else -> return null
    }
    return when (mmdd) {
        dates.holi -> HOLI
        dates.diwali -> DIWALI
        dates.eid, dates.secondEid -> EID
        else -> null
    }
}

// Meeus/Jones/Butcher Gregorian computus.
private fun westernEaster(year: Int): LocalDate {
    val a = year % 19
    val b = year / 100
    val c = year % 100
    val f = (b + 8) / 25
    val g = (b - f + 1) / 3
    val h = (19 * a + b - b / 4 - g + 15) % 30
    val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
    val m = (a + 11 * h + 22 * l) / 451
    val value = h + l - 7 * m + 114
    return LocalDate.of(year, value / 31, value % 31 + 1)
}
