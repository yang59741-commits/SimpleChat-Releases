package com.simplechat.app.memory

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** Parse only dates qualifying a discussion, not dates of the plans discussed. */
internal object HistoryDates {
    private const val DAY = """(?:\d{4}[-/.年])?\d{1,2}[-/.月]\d{1,2}[日号]?"""
    private const val COUNT = """(?:\d{1,3}|[一二两三四五六七八九十])"""
    private val months = java.time.Month.values().associateBy { it.name.take(3).lowercase(Locale.ROOT) }
    private const val EN_DAY = """\b(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:tember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?) \d{1,2}(?:,? \d{4})?\b"""
    private val period = Regex(
        """(?<!\d)($DAY|$EN_DAY|(?:\d{4}年)?\d{1,2}月份?|昨天|前天|今天|上上周|上周[一二三四五六日天末]?|本周|这周|上个月|上月|本月|这个月|去年|""" +
            """(?:最近|过去|近)\s*$COUNT\s*天|$COUNT\s*天前|\b(?:yesterday|today|last week|this week|last month|this month|last year|(?:last|past) \d{1,3} days|\d{1,3} days? ago)\b)""" +
            """(?:\s*(?:到|至|~|～|—|–|-|to|through|and)\s*($DAY|$EN_DAY|\d{1,2}[日号]))?(?!\d)""",
    )
    private val after = Regex(
        """^[，,、\s]*(?:那天|期间|的时候)?(?:我们|我和你|咱们|你|我)?(?:在这里|一起|跟你|和你|曾经|曾|还|都|有|的){0,3}""" +
            """(?:聊|提起|提过|说|讨论|谈过|谈的|讲过|发的|发过|问过|问的|告诉|消息|对话|聊天记录|记录|提到|约好|答应)|""" +
            """^[\s,]*(?:when )?(?:we |you |i )?(?:talked|chatted|mentioned|discussed|said|told|asked|promised|chats?|messages?|conversation)\b""",
    )
    private val before = Regex(
        """(?:聊天记录|对话记录|历史消息|翻一下|查一下记录|回看)(?:里|中|从)?$|""" +
            """\b(?:talked(?: about)?|talk about|say|said|mentioned?|discuss(?:ed)?|promised?|asked|chatted|chat(?:s)?|conversation|messages?)""" +
            """(?:\s+(?:on|in|from|between|during|the)){0,3}$""",
    )
    private val englishPossessive = Regex("""^['’]s\s+(?:chat|discussion|messages?|conversation)\b""")
    private val possiblyPlanned = Regex("""\b(?:discussed|talked about|said|promised|mentioned|asked)$""")
    private val planned = Regex("""(?:计划|安排|定在|改到|准备|预订|预约|打算|要去|\b(?:scheduled for|planned for|moved to|due on))\s*$""")

    fun range(text: String, now: Long, zone: ZoneId = ZoneId.systemDefault()): LongRange? {
        if (text.length !in 1..512 || now <= 0) return null
        val input = text.lowercase(Locale.ROOT)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        for (m in period.findAll(input)) {
            val left = input.substring(0, m.range.first).trimEnd()
            val right = input.substring(m.range.last + 1)
            if (planned.containsMatchIn(left)) continue
            if (possiblyPlanned.containsMatchIn(left) &&
                (m.value.first().isDigit() || m.value.take(3) in months) && !m.value.endsWith("ago")
            ) continue
            if (!after.containsMatchIn(right) && !before.containsMatchIn(left) &&
                !englishPossessive.containsMatchIn(right)
            ) continue
            try {
                val first = dates(m.groupValues[1], today) ?: continue
                val end = m.groupValues[2]
                val last = when {
                    end.isEmpty() -> first.second
                    end.dropLast(1).toIntOrNull() != null && end.last() in "日号" ->
                        first.first.withDayOfMonth(end.dropLast(1).toInt())
                    else -> dates(end, today, first.first.year)?.second ?: continue
                }
                if (first.first > last || first.first > today) return null
                return first.first.atStartOfDay(zone).toInstant().toEpochMilli()..
                    minOf(now - 1, last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1)
            } catch (_: DateTimeException) {
                return null
            }
        }
        return null
    }

    private val digits = Regex("""\d+""")

    private fun dates(text: String, today: LocalDate, year: Int? = null): Pair<LocalDate, LocalDate>? {
        val monday = today.minusDays(today.dayOfWeek.value - 1L)
        val month = today.withDayOfMonth(1)
        return when (text) {
            "昨天", "yesterday" -> today.minusDays(1).let { it to it }
            "前天" -> today.minusDays(2).let { it to it }
            "今天", "today" -> today to today
            "上上周" -> monday.minusWeeks(2) to monday.minusDays(8)
            "上周", "last week" -> monday.minusWeeks(1) to monday.minusDays(1)
            "上周末" -> monday.minusDays(2) to monday.minusDays(1)
            "本周", "这周", "this week" -> monday to today
            "上月", "上个月", "last month" -> month.minusMonths(1) to month.minusDays(1)
            "本月", "这个月", "this month" -> month to today
            "去年", "last year" -> today.withDayOfYear(1).let { it.minusYears(1) to it.minusDays(1) }
            else -> {
                val values = digits.findAll(text).map { it.value.toInt() }.toList()
                when {
                    text.startsWith("上周") -> {
                        val offset = "一二三四五六日天".indexOf(text.last()).coerceAtMost(6)
                        monday.minusDays(7L - offset).let { it to it }
                    }
                    text.take(3) in months -> {
                        val date = LocalDate.of(values.getOrNull(1) ?: year ?: today.year,
                            months.getValue(text.take(3)), values.first())
                        date to date
                    }
                    text.endsWith("天前") || text.endsWith("ago") || text.endsWith("天") || text.endsWith("days") -> {
                        val count = values.firstOrNull() ?: "零一二三四五六七八九十".indexOf(
                            text.removeSuffix("前").removeSuffix("天").trimEnd().last().let { if (it == '两') '二' else it },
                        )
                        if (count <= 0) return null
                        if (text.endsWith("天前") || text.endsWith("ago")) today.minusDays(count.toLong()).let { it to it }
                        else today.minusDays(count - 1L) to today
                    }
                    text.endsWith("月") || text.endsWith("月份") -> {
                        val start = LocalDate.of(values.getOrNull(values.size - 2) ?: today.year, values.last(), 1)
                        start to start.plusMonths(1).minusDays(1)
                    }
                    values.size == 2 || values.size == 3 -> {
                        val day = LocalDate.of(values.getOrNull(values.size - 3) ?: year ?: today.year,
                            values[values.size - 2], values.last())
                        day to day
                    }
                    else -> null
                }
            }
        }
    }
}
