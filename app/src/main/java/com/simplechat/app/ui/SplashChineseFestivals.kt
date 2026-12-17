package com.simplechat.app.ui

import com.simplechat.app.ui.SplashOccasion.*
import java.time.LocalDate

internal fun chineseOccasion(date: LocalDate): SplashOccasion? {
    val festivals = lunarDates(date.year) ?: return null
    if (date.monthValue == 4 || date.monthValue == 12) {
        // 清明和上巳可能同日，保留清明主题。
        val term = solarTerm(date)
        if (term == QINGMING || term == WINTER_SOLSTICE) return term
    }
    if (date.monthValue == 1 || date.monthValue == 12) {
        // 腊八比腊月廿三早 15 天，可能落在上一个公历年的 12 月。
        val later = date.plusDays(15)
        if (later.monthDay == lunarDates(later.year)?.littleNewYear) return LABA
    }
    if (date.monthValue <= 3) {
        when (date.dayOfYear - date.atMonthDay(festivals.littleNewYear).dayOfYear) {
            0, 1 -> return LITTLE_NEW_YEAR
            2 -> return TOFU_DAY
            5 -> return PAPER_CUTTING
        }
        when (date.dayOfYear - date.atMonthDay(festivals.springFestival).dayOfYear) {
            -1 -> return NEW_YEAR_EVE
            0, 2, 3, 5 -> return SPRING_FESTIVAL
            1 -> return VISITING_HOME
            4 -> return WELCOME_FORTUNE
            6 -> return RENRI
            14 -> return LANTERN
            24 -> return GRANARY
        }
    }
    return when (date.monthDay) {
        festivals.dragonHead -> DRAGON_HEAD
        festivals.flowerFestival -> FLOWER_FESTIVAL
        festivals.shangsi -> SHANGSI
        festivals.buddhaBirthday -> BUDDHA_BIRTHDAY
        festivals.dragonBoat -> DRAGON_BOAT
        festivals.sunClothes -> SUN_CLOTHES
        festivals.qixi -> QIXI
        festivals.zhongyuan -> ZHONGYUAN
        festivals.midAutumn -> MID_AUTUMN
        festivals.doubleNinth -> DOUBLE_NINTH
        festivals.winterClothes -> WINTER_CLOTHES
        festivals.xiayuan -> XIAYUAN
        else -> null
    }
}

private val LocalDate.monthDay get() = monthValue * 100 + dayOfMonth
private fun LocalDate.atMonthDay(mmdd: Int) = LocalDate.of(year, mmdd / 100, mmdd % 100)

// 香港天文台公历与农历对照表（含下方节气），设备 ICU 可能偏差一天，如 2027 年春节。
// https://www.hko.gov.hk/en/gts/time/conversion.htm
// 各列为非闰月节日对应的公历 MMDD。小年取腊月廿三，花朝取二月十二。
private class LunarDates(
    val littleNewYear: Int, val springFestival: Int, val dragonHead: Int, val flowerFestival: Int,
    val shangsi: Int, val buddhaBirthday: Int, val dragonBoat: Int, val sunClothes: Int,
    val qixi: Int, val zhongyuan: Int, val midAutumn: Int, val doubleNinth: Int,
    val winterClothes: Int, val xiayuan: Int,
)

private fun lunarDates(year: Int): LunarDates? = when (year) {
    2009 -> LunarDates(118, 126, 226, 308, 329, 502, 528, 727, 826, 903, 1003, 1026, 1117, 1201)
    2010 -> LunarDates(206, 214, 317, 327, 416, 521, 616, 717, 816, 824, 922, 1016, 1106, 1120)
    2011 -> LunarDates(126, 203, 306, 316, 405, 510, 606, 706, 806, 814, 912, 1005, 1027, 1110)
    2012 -> LunarDates(116, 123, 223, 304, 324, 428, 623, 724, 823, 831, 930, 1023, 1114, 1128)
    2013 -> LunarDates(203, 210, 313, 323, 412, 517, 612, 713, 813, 821, 919, 1013, 1103, 1117)
    2014 -> LunarDates(123, 131, 302, 312, 402, 506, 602, 702, 802, 810, 908, 1002, 1122, 1206)
    2015 -> LunarDates(211, 219, 321, 331, 421, 525, 620, 721, 820, 828, 927, 1021, 1112, 1126)
    2016 -> LunarDates(201, 208, 310, 320, 409, 514, 609, 709, 809, 817, 915, 1009, 1031, 1114)
    2017 -> LunarDates(120, 128, 227, 309, 330, 503, 530, 629, 828, 905, 1004, 1028, 1118, 1202)
    2018 -> LunarDates(208, 216, 318, 328, 418, 522, 618, 718, 817, 825, 924, 1017, 1108, 1122)
    2019 -> LunarDates(128, 205, 308, 318, 407, 512, 607, 708, 807, 815, 913, 1007, 1028, 1111)
    2020 -> LunarDates(117, 125, 224, 305, 326, 430, 625, 726, 825, 902, 1001, 1025, 1115, 1129)
    2021 -> LunarDates(204, 212, 314, 324, 414, 519, 614, 715, 814, 822, 921, 1014, 1105, 1119)
    2022 -> LunarDates(125, 201, 304, 314, 403, 508, 603, 704, 804, 812, 910, 1004, 1025, 1108)
    2023 -> LunarDates(114, 122, 221, 303, 422, 526, 622, 723, 822, 830, 929, 1023, 1113, 1127)
    2024 -> LunarDates(202, 210, 311, 321, 411, 515, 610, 711, 810, 818, 917, 1011, 1101, 1115)
    2025 -> LunarDates(122, 129, 301, 311, 331, 505, 531, 630, 829, 906, 1006, 1029, 1120, 1204)
    2026 -> LunarDates(210, 217, 320, 330, 419, 524, 619, 719, 819, 827, 925, 1018, 1109, 1123)
    2027 -> LunarDates(130, 206, 309, 319, 409, 513, 609, 709, 808, 816, 915, 1008, 1029, 1112)
    2028 -> LunarDates(119, 126, 226, 307, 328, 502, 528, 727, 826, 903, 1003, 1026, 1116, 1130)
    2029 -> LunarDates(206, 213, 316, 326, 416, 520, 616, 716, 816, 824, 922, 1016, 1106, 1120)
    2030 -> LunarDates(126, 203, 305, 315, 405, 509, 605, 706, 805, 813, 912, 1005, 1027, 1110)
    2031 -> LunarDates(116, 123, 222, 304, 325, 528, 624, 724, 824, 901, 1001, 1024, 1115, 1129)
    2032 -> LunarDates(204, 211, 313, 323, 412, 516, 612, 712, 812, 820, 919, 1012, 1103, 1117)
    2033 -> LunarDates(123, 131, 302, 312, 402, 506, 601, 702, 801, 809, 908, 1001, 1023, 1106)
    2034 -> LunarDates(211, 219, 321, 331, 421, 525, 620, 721, 820, 828, 927, 1020, 1111, 1125)
    2035 -> LunarDates(131, 208, 311, 321, 410, 515, 610, 710, 810, 818, 916, 1009, 1031, 1114)
    2036 -> LunarDates(120, 128, 228, 309, 330, 503, 530, 629, 828, 905, 1004, 1027, 1118, 1202)
    2037 -> LunarDates(207, 215, 318, 328, 418, 522, 618, 718, 817, 825, 924, 1017, 1107, 1121)
    2038 -> LunarDates(127, 204, 307, 317, 407, 511, 607, 707, 807, 815, 913, 1007, 1028, 1111)
    2039 -> LunarDates(117, 124, 224, 306, 327, 430, 527, 726, 826, 903, 1002, 1026, 1116, 1130)
    2040 -> LunarDates(205, 212, 314, 324, 413, 518, 614, 714, 814, 822, 920, 1014, 1105, 1119)
    2041 -> LunarDates(125, 201, 303, 313, 403, 507, 603, 703, 803, 811, 910, 1003, 1025, 1108)
    2042 -> LunarDates(114, 122, 221, 303, 422, 526, 622, 722, 822, 830, 928, 1022, 1113, 1127)
    2043 -> LunarDates(202, 210, 312, 322, 412, 516, 611, 712, 811, 819, 917, 1011, 1102, 1116)
    2044 -> LunarDates(122, 130, 301, 311, 331, 505, 531, 630, 731, 808, 1005, 1029, 1119, 1203)
    2045 -> LunarDates(209, 217, 320, 330, 419, 524, 619, 719, 819, 827, 925, 1018, 1109, 1123)
    2046 -> LunarDates(129, 206, 309, 319, 408, 513, 608, 709, 808, 816, 915, 1008, 1029, 1112)
    2047 -> LunarDates(118, 126, 226, 308, 328, 502, 529, 728, 827, 904, 1004, 1027, 1117, 1201)
    2048 -> LunarDates(206, 214, 315, 325, 415, 520, 615, 716, 816, 824, 922, 1016, 1106, 1120)
    2049 -> LunarDates(126, 202, 305, 315, 404, 509, 604, 705, 805, 813, 911, 1005, 1027, 1110)
    2050 -> LunarDates(116, 123, 222, 304, 325, 528, 623, 724, 823, 831, 930, 1024, 1114, 1128)
    else -> null
}

private val solarTerms = arrayOf(
    MINOR_COLD, GREAT_COLD, SPRING_BEGINS, RAIN_WATER, INSECTS_AWAKEN, SPRING_EQUINOX,
    QINGMING, GRAIN_RAIN, SUMMER_BEGINS, GRAIN_BUDS, GRAIN_IN_EAR, SUMMER_SOLSTICE,
    MINOR_HEAT, MAJOR_HEAT, AUTUMN_BEGINS, END_HEAT, WHITE_DEW, AUTUMN_EQUINOX,
    COLD_DEW, FROST_DESCENT, WINTER_BEGINS, LIGHT_SNOW, HEAVY_SNOW, WINTER_SOLSTICE,
)

internal fun solarTerm(date: LocalDate): SplashOccasion? {
    val days = solarTermDays(date.year) ?: return null
    val first = (date.monthValue - 1) * 2
    return when (date.dayOfMonth) {
        days[first] -> solarTerms[first]
        days[first + 1] -> solarTerms[first + 1]
        else -> null
    }
}

// 每月两个节气，只记公历日。按一月至十二月排列，每组三个月。
private fun solarTermDays(year: Int): IntArray? = when (year) {
    2009 -> intArrayOf(5, 20, 4, 18, 5, 20,  4, 20, 5, 21, 5, 21,  7, 23, 7, 23, 7, 23,  8, 23, 7, 22, 7, 22)
    2010 -> intArrayOf(5, 20, 4, 19, 6, 21,  5, 20, 5, 21, 6, 21,  7, 23, 7, 23, 8, 23,  8, 23, 7, 22, 7, 22)
    2011 -> intArrayOf(6, 20, 4, 19, 6, 21,  5, 20, 6, 21, 6, 22,  7, 23, 8, 23, 8, 23,  8, 24, 8, 23, 7, 22)
    2012 -> intArrayOf(6, 21, 4, 19, 5, 20,  4, 20, 5, 20, 5, 21,  7, 22, 7, 23, 7, 22,  8, 23, 7, 22, 7, 21)
    2013 -> intArrayOf(5, 20, 4, 18, 5, 20,  4, 20, 5, 21, 5, 21,  7, 22, 7, 23, 7, 23,  8, 23, 7, 22, 7, 22)
    2014 -> intArrayOf(5, 20, 4, 19, 6, 21,  5, 20, 5, 21, 6, 21,  7, 23, 7, 23, 8, 23,  8, 23, 7, 22, 7, 22)
    2015 -> intArrayOf(6, 20, 4, 19, 6, 21,  5, 20, 6, 21, 6, 22,  7, 23, 8, 23, 8, 23,  8, 24, 8, 22, 7, 22)
    2016 -> intArrayOf(6, 20, 4, 19, 5, 20,  4, 19, 5, 20, 5, 21,  7, 22, 7, 23, 7, 22,  8, 23, 7, 22, 7, 21)
    2017 -> intArrayOf(5, 20, 3, 18, 5, 20,  4, 20, 5, 21, 5, 21,  7, 22, 7, 23, 7, 23,  8, 23, 7, 22, 7, 22)
    2018 -> intArrayOf(5, 20, 4, 19, 5, 21,  5, 20, 5, 21, 6, 21,  7, 23, 7, 23, 8, 23,  8, 23, 7, 22, 7, 22)
    2019 -> intArrayOf(5, 20, 4, 19, 6, 21,  5, 20, 6, 21, 6, 21,  7, 23, 8, 23, 8, 23,  8, 24, 8, 22, 7, 22)
    2020 -> intArrayOf(6, 20, 4, 19, 5, 20,  4, 19, 5, 20, 5, 21,  6, 22, 7, 22, 7, 22,  8, 23, 7, 22, 7, 21)
    2021 -> intArrayOf(5, 20, 3, 18, 5, 20,  4, 20, 5, 21, 5, 21,  7, 22, 7, 23, 7, 23,  8, 23, 7, 22, 7, 21)
    2022 -> intArrayOf(5, 20, 4, 19, 5, 20,  5, 20, 5, 21, 6, 21,  7, 23, 7, 23, 7, 23,  8, 23, 7, 22, 7, 22)
    2023 -> intArrayOf(5, 20, 4, 19, 6, 21,  5, 20, 6, 21, 6, 21,  7, 23, 8, 23, 8, 23,  8, 24, 8, 22, 7, 22)
    2024 -> intArrayOf(6, 20, 4, 19, 5, 20,  4, 19, 5, 20, 5, 21,  6, 22, 7, 22, 7, 22,  8, 23, 7, 22, 6, 21)
    2025 -> intArrayOf(5, 20, 3, 18, 5, 20,  4, 20, 5, 21, 5, 21,  7, 22, 7, 23, 7, 23,  8, 23, 7, 22, 7, 21)
    2026 -> intArrayOf(5, 20, 4, 18, 5, 20,  5, 20, 5, 21, 5, 21,  7, 23, 7, 23, 7, 23,  8, 23, 7, 22, 7, 22)
    2027 -> intArrayOf(5, 20, 4, 19, 6, 21,  5, 20, 6, 21, 6, 21,  7, 23, 8, 23, 8, 23,  8, 23, 7, 22, 7, 22)
    2028 -> intArrayOf(6, 20, 4, 19, 5, 20,  4, 19, 5, 20, 5, 21,  6, 22, 7, 22, 7, 22,  8, 23, 7, 22, 6, 21)
    2029 -> intArrayOf(5, 20, 3, 18, 5, 20,  4, 20, 5, 21, 5, 21,  7, 22, 7, 23, 7, 23,  8, 23, 7, 22, 7, 21)
    2030 -> intArrayOf(5, 20, 4, 18, 5, 20,  5, 20, 5, 21, 5, 21,  7, 23, 7, 23, 7, 23,  8, 23, 7, 22, 7, 22)
    2031 -> intArrayOf(5, 20, 4, 19, 6, 21,  5, 20, 6, 21, 6, 21,  7, 23, 8, 23, 8, 23,  8, 23, 7, 22, 7, 22)
    2032 -> intArrayOf(6, 20, 4, 19, 5, 20,  4, 19, 5, 20, 5, 21,  6, 22, 7, 22, 7, 22,  8, 23, 7, 22, 6, 21)
    2033 -> intArrayOf(5, 20, 3, 18, 5, 20,  4, 20, 5, 21, 5, 21,  7, 22, 7, 23, 7, 23,  8, 23, 7, 22, 7, 21)
    2034 -> intArrayOf(5, 20, 4, 18, 5, 20,  5, 20, 5, 21, 5, 21,  7, 23, 7, 23, 7, 23,  8, 23, 7, 22, 7, 22)
    2035 -> intArrayOf(5, 20, 4, 19, 6, 21,  5, 20, 5, 21, 6, 21,  7, 23, 7, 23, 8, 23,  8, 23, 7, 22, 7, 22)
    2036 -> intArrayOf(6, 20, 4, 19, 5, 20,  4, 19, 5, 20, 5, 21,  6, 22, 7, 22, 7, 22,  8, 23, 7, 22, 6, 21)
    2037 -> intArrayOf(5, 20, 3, 18, 5, 20,  4, 20, 5, 21, 5, 21,  7, 22, 7, 23, 7, 23,  8, 23, 7, 22, 7, 21)
    2038 -> intArrayOf(5, 20, 4, 18, 5, 20,  5, 20, 5, 21, 5, 21,  7, 23, 7, 23, 7, 23,  8, 23, 7, 22, 7, 22)
    2039 -> intArrayOf(5, 20, 4, 19, 6, 21,  5, 20, 5, 21, 6, 21,  7, 23, 7, 23, 8, 23,  8, 23, 7, 22, 7, 22)
    2040 -> intArrayOf(6, 20, 4, 19, 5, 20,  4, 19, 5, 20, 5, 21,  6, 22, 7, 22, 7, 22,  8, 23, 7, 22, 6, 21)
    2041 -> intArrayOf(5, 20, 3, 18, 5, 20,  4, 20, 5, 20, 5, 21,  7, 22, 7, 23, 7, 22,  8, 23, 7, 22, 7, 21)
    2042 -> intArrayOf(5, 20, 4, 18, 5, 20,  4, 20, 5, 21, 5, 21,  7, 23, 7, 23, 7, 23,  8, 23, 7, 22, 7, 22)
    2043 -> intArrayOf(5, 20, 4, 19, 6, 21,  5, 20, 5, 21, 6, 21,  7, 23, 7, 23, 8, 23,  8, 23, 7, 22, 7, 22)
    2044 -> intArrayOf(6, 20, 4, 19, 5, 20,  4, 19, 5, 20, 5, 21,  6, 22, 7, 22, 7, 22,  7, 23, 7, 22, 6, 21)
    2045 -> intArrayOf(5, 20, 3, 18, 5, 20,  4, 19, 5, 20, 5, 21,  7, 22, 7, 23, 7, 22,  8, 23, 7, 22, 7, 21)
    2046 -> intArrayOf(5, 20, 4, 18, 5, 20,  4, 20, 5, 21, 5, 21,  7, 22, 7, 23, 7, 23,  8, 23, 7, 22, 7, 22)
    2047 -> intArrayOf(5, 20, 4, 19, 6, 21,  5, 20, 5, 21, 6, 21,  7, 23, 7, 23, 8, 23,  8, 23, 7, 22, 7, 22)
    2048 -> intArrayOf(6, 20, 4, 19, 5, 20,  4, 19, 5, 20, 5, 20,  6, 22, 7, 22, 7, 22,  7, 23, 7, 21, 6, 21)
    2049 -> intArrayOf(5, 19, 3, 18, 5, 20,  4, 19, 5, 20, 5, 21,  6, 22, 7, 22, 7, 22,  8, 23, 7, 22, 7, 21)
    2050 -> intArrayOf(5, 20, 3, 18, 5, 20,  4, 20, 5, 21, 5, 21,  7, 22, 7, 23, 7, 23,  8, 23, 7, 22, 7, 22)
    else -> null
}
