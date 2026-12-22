package com.simplechat.app.memory

import com.simplechat.app.data.SplashBirthday
import java.time.LocalDate

internal fun birthdayMemory(birthday: SplashBirthday?, today: LocalDate): String {
    if (birthday == null) return ""
    val calendar = when {
        birthday.leapMonth -> "农历闰"
        birthday.lunar -> "农历"
        else -> "公历"
    }
    val occasion = when (val date = birthday.nextOnOrAfter(today)) {
        today -> "今天（公历$date）是用户的生日。请结合对话自然地送上一句生日祝福，已祝福过就不必重复。"
        null -> "下次生日的公历日期尚未确定，不要猜测或主动提起。"
        else -> "下次生日是公历$date。今天不主动提起生日。"
    }
    return "用户设置的生日是$calendar${birthday.month}月${birthday.day}日。${occasion}不要据此推测出生年份或年龄。"
}
