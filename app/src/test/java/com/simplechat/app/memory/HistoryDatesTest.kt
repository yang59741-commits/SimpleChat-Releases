package com.simplechat.app.memory

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryDatesTest {
    private val zone = ZoneId.of("America/New_York")
    private fun start(date: String) = LocalDate.parse(date).atStartOfDay(zone).toInstant().toEpochMilli()
    private val now = start("2026-03-18") + 3_600_000L
    private fun range(text: String) = HistoryDates.range(text, now, zone)

    @Test fun calendarBoundariesRespectZoneAndDaylightSaving() {
        val dst = start("2026-03-08") until start("2026-03-09")
        assertEquals(dst, range("还记得2026年3月8日我们聊过什么吗？"))
        assertEquals(dst, range("What did we talk about on March 8, 2026?"))
        assertEquals(start("2026-03-09") until start("2026-03-16"), range("上周咱们聊过什么？"))
        assertEquals(start("2026-02-01") until start("2026-03-01"), range("What did we discuss last month?"))
        assertEquals(start("2026-03-17") until start("2026-03-18"), range("昨天你说的那件事呢？"))
        assertEquals(start("2026-03-12") until now, range("最近7天我们聊过什么？"))
        assertEquals(start("2026-03-16") until now, range("过去三天我们聊了什么？"))
        assertEquals(start("2026-03-13") until start("2026-03-14"), range("上周五我们聊了什么？"))
        assertEquals(start("2026-03-13") until start("2026-03-14"), range("What did we discuss 5 days ago?"))
    }

    @Test fun explicitRangesAreInclusiveAndRejectBadOrFutureDates() {
        val expected = start("2025-12-02") until start("2025-12-07")
        assertEquals(expected, range("从2025年12月2日到6日我们说过什么？"))
        assertEquals(expected, range("What did we discuss between 2025-12-02 and 2025-12-06?"))
        assertNull(range("2025年2月29日我们聊过什么"))
        assertNull(range("2027年1月1日我们聊了什么"))
        assertNull(range("2025-03-09 到 2025-03-08 聊了什么"))
    }

    @Test fun plannedEventsDoNotRestrictTheSearchToTheirOwnDates() {
        assertNull(range("你还记得我们说好3月12日去看海吗？"))
        assertNull(range("我们约好改到2026年3月8日聊天"))
        assertNull(range("Do you remember our plans for March 8, 2026?"))
        assertNull(range("We discussed March 8, 2026 as a tentative date."))
        assertEquals(start("2026-03-17") until start("2026-03-18"), range("昨天聊的3月22日去看海的计划呢？"))
    }

    @Test fun vagueReferencesInheritOnlyAuthorizedShortLivedContext() {
        val previous = "I finally got my aquarium."
        val question = "Where did we leave off?"
        assertTrue(RecallQuery.isReference(question))
        assertTrue(RecallQuery.isReference("那件事后来呢？"))
        assertFalse(RecallQuery.isReference("换个话题，说说那件事"))
        assertEquals("$question\n$previous", RecallQuery.forTurn(question, previous, 2_000))
        assertEquals(question, RecallQuery.forTurn(question, previous, 1_800_001))
        assertEquals(question, RecallQuery.forTurn(question, "不要记住这段聊天", 2_000))
    }
}
