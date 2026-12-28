package com.simplechat.app.memory

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Interpret relative plans at the source message, never relative to the day that happens to recall it. */
internal data class CompanionSchedule(val label: String, val dueAt: Long, val expiresAt: Long) {
    fun stage(now: Long): String = when {
        now >= expiresAt -> "仅为历史约定，已过期，不主动追问"
        now >= dueAt -> "已到期，是否完成未知，先核实"
        else -> "原定时间，结果未知"
    }

    companion object {
        private val calendar = Regex("""(?<!\d)(?:(\d{4})[-/.年])?(\d{1,2})[-/月](\d{1,2})[号日]?(?!\d)""")
        private val dayOfMonth = Regex("""(下个?月|本月|这个月)?(\d{1,2})[号日]""")
        private val offset = Regex("""(\d{1,3})\s*(分钟|小时|天|周)(?:之)?后|\bin (\d{1,3}) (minutes?|hours?|days?|weeks?)\b""")
        private val weekday = Regex("""(下下|下个?|本|这)?(?:周|星期|礼拜)([一二三四五六日天末])""")
        private val englishWeekday = Regex("""\b(next |this )?(monday|tuesday|wednesday|thursday|friday|saturday|sunday)\b""")
        private val relative = Regex("""大后天|后天|明天|明早|明晚|明日|今晚|今天|今日|今早|下周|下星期|本周|这周|day after tomorrow|tomorrow|today|tonight|next week""")
        private val clock = Regex("""(凌晨|早上|上午|下午|晚上|傍晚|中午)?\s*(\d{1,2}|[零一二两三四五六七八九十]{1,3})(?:[:：](\d{2})|点(半|\d{1,2}分?)?)(?:\s*(am|pm))?""")
        private val hourWithMeridiem = Regex("""\b(\d{1,2})\s*(am|pm)\b""")
        private val relativeMonth = Regex("""下个?月|本月|这个月|\b(?:next|this) month\b""")
        private val timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)

        // Shared appointment times do not establish that two promises concern the same event.
        private val temporal = listOf(offset, calendar, dayOfMonth, weekday, englishWeekday, relativeMonth,
            relative, clock, hourWithMeridiem)

        fun subjectText(text: String): String =
            temporal.fold(text.lowercase(Locale.ROOT)) { body, pattern -> pattern.replace(body, " ") }

        fun parse(raw: String, created: Long, zone: ZoneId = ZoneId.systemDefault()): CompanionSchedule? {
            val source = Instant.ofEpochMilli(created).atZone(zone)
            val text = raw.lowercase(Locale.ROOT)
            val date = source.toLocalDate()
            try {
                val interval = offset.find(text)
                if (interval != null) {
                    val n = interval.groupValues[1].ifEmpty { interval.groupValues[3] }.toLong()
                    val target = when (interval.groupValues[2].ifEmpty { interval.groupValues[4] }.first()) {
                        '分', 'm' -> source.plusMinutes(n)
                        '小', 'h' -> source.plusHours(n)
                        '周', 'w' -> source.plusWeeks(n)
                        else -> source.plusDays(n)
                    }
                    return CompanionSchedule(timeFormat.format(target), target.toInstant().toEpochMilli(),
                        target.plusDays(3).toInstant().toEpochMilli())
                }
                val month = relativeMonth.find(text)?.value
                if (month != null && !dayOfMonth.containsMatchIn(text) && !calendar.containsMatchIn(text)) {
                    // An imprecise month is an interval. Do not invent a meeting day or chase it early.
                    val targetMonth = java.time.YearMonth.from(date).plusMonths(
                        if (month.startsWith("下") || month.startsWith("next")) 1 else 0,
                    )
                    val after = targetMonth.plusMonths(1).atDay(1).atStartOfDay(zone)
                    return CompanionSchedule(targetMonth.toString(), after.toInstant().toEpochMilli(),
                        after.plusDays(3).toInstant().toEpochMilli())
                }
                val day = dateOf(text, date) ?: return null
                val time = timeOf(text)
                val target = if (time != null) day.atTime(time).atZone(zone) else day.plusDays(1).atStartOfDay(zone)
                return CompanionSchedule(if (time == null) day.toString() else timeFormat.format(target),
                    target.toInstant().toEpochMilli(), target.plusDays(3).toInstant().toEpochMilli())
            } catch (_: DateTimeException) {
                return null // Impossible calendar dates are not evidence of a deadline.
            }
        }

        private fun dateOf(text: String, source: LocalDate): LocalDate? {
            calendar.find(text)?.let { match ->
                val (year, month, day) = match.destructured
                val result = LocalDate.of(year.toIntOrNull() ?: source.year, month.toInt(), day.toInt())
                return if (year.isBlank() && result < source) result.plusYears(1) else result
            }
            dayOfMonth.find(text)?.let { match ->
                val (month, day) = match.destructured
                val next = month.startsWith("下") || (month.isEmpty() && day.toInt() < source.dayOfMonth)
                return (if (next) source.plusMonths(1) else source).withDayOfMonth(day.toInt())
            }
            val monday = source.minusDays(source.dayOfWeek.value - 1L)
            val week = weekday.find(text) ?: englishWeekday.find(text)
            if (week != null) {
                val (prefix, name) = week.destructured
                val day = when {
                    name == "末" || name == "天" -> 7
                    name.length == 1 -> "一二三四五六日".indexOf(name) + 1
                    else -> java.time.DayOfWeek.valueOf(name.uppercase(Locale.ROOT)).value
                }
                val result = monday.plusDays(day - 1L)
                return when {
                    prefix == "下下" -> result.plusWeeks(2)
                    prefix.startsWith("下") || prefix.startsWith("next") -> result.plusWeeks(1)
                    prefix.isEmpty() && result < source -> result.plusWeeks(1)
                    else -> result
                }
            }
            return when (relative.find(text)?.value) {
                "今天", "今日", "今晚", "今早", "today", "tonight" -> source
                "明日", "明天", "明晚", "明早", "tomorrow" -> source.plusDays(1)
                "后天", "day after tomorrow" -> source.plusDays(2)
                "大后天" -> source.plusDays(3)
                "下周", "下星期", "next week" -> monday.plusDays(13)
                "本周", "这周" -> monday.plusDays(6)
                else -> null
            }
        }

        private fun timeOf(text: String): LocalTime? {
            val (part, h, minutes, afterPoint, ampm) = clock.find(weekday.replace(text, " "))?.destructured ?: run {
                val (hour, suffix) = hourWithMeridiem.find(text)?.destructured ?: return null
                val value = hour.toInt().takeIf { it in 1..12 } ?: return null
                return LocalTime.of((value % 12) + if (suffix == "pm") 12 else 0, 0)
            }
            fun digit(c: Char) = "零一二三四五六七八九".indexOf(if (c == '两') '二' else c)
            var hour = h.toIntOrNull() ?: when {
                h.length == 1 && h != "十" -> digit(h.first())
                '十' in h -> 10 * (h.substringBefore('十').singleOrNull()?.let(::digit) ?: 1) +
                    (h.substringAfter('十').singleOrNull()?.let(::digit) ?: 0)
                else -> return null
            }
            val pm = ampm == "pm" || part in setOf("下午", "晚上", "傍晚", "中午") ||
                part.isBlank() && ("今晚" in text || "明晚" in text)
            if (pm && hour < 12) hour += 12
            if ((ampm == "am" || part == "凌晨") && hour == 12) hour = 0
            val minute = if (afterPoint == "半") 30 else minutes.ifBlank { afterPoint.removeSuffix("分") }.toIntOrNull() ?: 0
            return LocalTime.of(hour, minute)
        }
    }
}
