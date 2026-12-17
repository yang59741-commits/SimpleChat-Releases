package com.simplechat.app.zine

import java.time.YearMonth
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZineShelfLayoutTest {

    private fun issue(
        id: String,
        vol: Int,
        weekStartIso: String,
        weekEndIso: String,
        monthGroup: String = "",
    ) = ZineIssue(
        id = id,
        vol = vol,
        monthGroup = monthGroup,
        weekStartIso = weekStartIso,
        weekEndIso = weekEndIso,
        dateRange = "${weekStartIso.takeLast(5).replace('-', '.')} - ${weekEndIso.takeLast(5).replace('-', '.')}",
        postmarkPlace = "手账邮局",
        postmarkDate = weekEndIso.replace('-', '.'),
        title = "第 $vol 期",
        epigraph = "这一周过得很踏实",
    )

    @Test
    fun footprintPawSlotsCapAtTenAndSlideWindowPastTen() {
        val three = (1..3).map { v -> issue("2026-W0$v", v, "2026-01-01", "2026-01-07") }
        val slotsThree = buildFootprintPawSlots(three)
        assertEquals(MAX_FOOTPRINT_PAWS, slotsThree.size)
        assertEquals((1..10).toList(), slotsThree.map { it.vol })
        assertEquals(3, slotsThree.count { it.issue != null })
        assertNotNull(slotsThree[0].issue)
        assertNotNull(slotsThree[2].issue)
        assertNull(slotsThree[3].issue)

        val fourteen = (1..14).map { v -> issue("2026-W$v", v, "2026-01-01", "2026-01-07") }
        val slotsFourteen = buildFootprintPawSlots(fourteen)
        assertEquals(10, slotsFourteen.size)
        assertEquals((5..14).toList(), slotsFourteen.map { it.vol })
        assertTrue(slotsFourteen.all { it.issue != null })
    }

    @Test
    fun monthlyGroupsOrderMonthsAndWeeksAndTriggerFiveIssueSlot() {
        val nov = issue("2026-W47", 1, "2026-11-16", "2026-11-22", "2026 年 11 月")
        val decIssues = listOf(
            issue("2026-W52", 6, "2026-12-28", "2026-12-31", "2026 年 12 月"),
            issue("2026-W49", 3, "2026-12-07", "2026-12-13", "2026 年 12 月"),
            issue("2026-W48", 2, "2026-11-30", "2026-12-06", "2026 年 12 月"),
            issue("2026-W50", 4, "2026-12-14", "2026-12-20", "2026 年 12 月"),
            issue("2026-W51", 5, "2026-12-21", "2026-12-27", "2026 年 12 月"),
        )
        // Store order is typically newest-first.
        val groups = buildMonthlyZineGroups(decIssues + nov)
        assertEquals(2, groups.size)

        val novGroup = groups[0]
        assertEquals(YearMonth.of(2026, 11), novGroup.yearMonth)
        assertFalse(novGroup.hasFiveOrMore)
        assertEquals("11月", novGroup.shortHeaderLabel(Locale.SIMPLIFIED_CHINESE, showYear = false))
        assertEquals("2026年11月", novGroup.shortHeaderLabel(Locale.SIMPLIFIED_CHINESE, showYear = true))
        assertEquals("Nov", novGroup.shortHeaderLabel(Locale.US, showYear = false))
        assertEquals("Nov 2026", novGroup.shortHeaderLabel(Locale.US, showYear = true))

        val decGroup = groups[1]
        assertEquals(YearMonth.of(2026, 12), decGroup.yearMonth)
        assertTrue(decGroup.hasFiveOrMore)
        assertEquals(listOf(2, 3, 4, 5, 6), decGroup.issues.map { it.vol })
        assertEquals("12月", decGroup.shortHeaderLabel(Locale.SIMPLIFIED_CHINESE, showYear = false))
    }

    @Test
    fun parseIssueYearMonthFallsBackToChineseMonthGroup() {
        val legacy = issue("legacy", 1, "", "", "2025年5月")
        assertEquals(YearMonth.of(2025, 5), parseIssueYearMonth(legacy))
    }
}
