package com.simplechat.app.zine

import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZineWeeklyCostFormatTest {
    @Test
    fun formatsMoneyHalfUpAndClampsNegatives() {
        assertEquals("0.00", formatZineMoney(0.0))
        assertEquals("0.00", formatZineMoney(-0.5))
        assertEquals("0.00", formatZineMoney(Double.NaN))
        assertEquals("1.20", formatZineMoney(1.2))
        assertEquals("12.35", formatZineMoney(12.345))
    }

    @Test
    fun separatesCurrenciesAndMarksTheMixedYuanTotalAsEstimated() {
        val daily = List(7) { day ->
            when (day) {
                0 -> ZineCostDay(monetwlYuan = 3.2, deepSeekUsd = 0.45, turnCount = 3)
                6 -> ZineCostDay(deepSeekCny = 1.1, arkImageCostFen = 60, imageCount = 2)
                else -> ZineCostDay()
            }
        }
        val series = weeklyChartSeries(
            ZineWeeklyCost(
                monetwlYuan = 3.2, deepSeekCny = 1.1, deepSeekUsd = 0.45, arkImageCostFen = 60,
                turnCount = 3, imageCount = 2, daily = daily,
            ),
        )
        assertEquals(2, series.size)
        val cny = series.single { it.unit == ZineChartUnit.CNY }
        val usd = series.single { it.unit == ZineChartUnit.USD }
        assertTrue(cny.estimated)
        assertFalse(usd.estimated)
        assertEquals(4.9, cny.total, 1e-6)
        assertEquals(0.45, usd.total, 1e-6)
        assertEquals(3.2, cny.days.first(), 1e-6)
        assertEquals(1.7, cny.days.last(), 1e-6)
        assertEquals(0.45, usd.days.first(), 1e-6)
        for (line in series) {
            assertEquals(7, line.days.size)
            assertEquals(line.total, line.days.sum(), 1e-6)
        }
    }

    @Test
    fun legacyTotalsDoNotInventDaysOrAnotherCurrency() {
        val usd = weeklyChartSeries(ZineWeeklyCost(deepSeekUsd = 0.85)).single()
        assertEquals(ZineChartUnit.USD, usd.unit)
        assertEquals(0.85, usd.total, 1e-6)
        assertTrue(usd.days.isEmpty())

        val ark = weeklyChartSeries(ZineWeeklyCost(imageCount = 2, arkImageCostFen = 60)).single()
        assertEquals(ZineChartUnit.CNY, ark.unit)
        assertEquals(0.6, ark.total, 1e-6)
        assertTrue(ark.estimated)
        assertTrue(ark.days.isEmpty())
        val mixed = weeklyChartSeries(ZineWeeklyCost(deepSeekUsd = 0.85, imageCount = 2, arkImageCostFen = 60))
        assertEquals(usd.total, mixed.single { it.unit == ZineChartUnit.USD }.total, 1e-6)
        assertEquals(ark.total, mixed.single { it.unit == ZineChartUnit.CNY }.total, 1e-6)
    }

    @Test
    fun activityReplacesZeroSpendWithoutDisplayingTokensAsTurns() {
        val daily = List(7) { if (it == 2) ZineCostDay(turnCount = 9, imageCount = 2) else ZineCostDay() }
        val series = weeklyChartSeries(
            ZineWeeklyCost(monetwlYuan = 0.0, inputTokens = 12000L, turnCount = 9, imageCount = 2, daily = daily),
        )
        assertEquals(listOf(ZineChartUnit.TURNS, ZineChartUnit.IMAGES), series.map { it.unit })
        assertEquals(listOf(9.0, 2.0), series.map { it.total })
        for (line in series) {
            assertEquals(line.total, line.days[2], 1e-6)
            assertEquals(line.total, line.days.sum(), 1e-6)
        }
        assertTrue(weeklyChartSeries(ZineWeeklyCost(inputTokens = 500L)).isEmpty())
        assertTrue(weeklyChartSeries(ZineWeeklyCost()).isEmpty())
    }

    @Test
    fun narrowShortOrEnlargedPagesKeepTheSpendingChartFirst() {
        val week = ZineWeeklyCost(
            monetwlYuan = 3.0, turnCount = 4,
            daily = List(7) { if (it == 5) ZineCostDay(monetwlYuan = 3.0, turnCount = 4) else ZineCostDay() },
        )
        val charts = weeklyChartSeries(week)
        assertEquals(listOf(ZineChartUnit.CNY, ZineChartUnit.TURNS), charts.map { it.unit })
        assertEquals(3.0, charts.first().days[5], 1e-6)
        assertTrue(fitsTwoWeeklyCharts(325.dp, 220.dp, 1f))
        assertFalse(fitsTwoWeeklyCharts(255.dp, 220.dp, 1f))
        assertFalse(fitsTwoWeeklyCharts(325.dp, 120.dp, 1f))
        assertFalse(fitsTwoWeeklyCharts(325.dp, 220.dp, 1.3f))
    }

    @Test
    fun reloadsLiveCostOnlyWhenVoiceEmptyAndSnapshotNeedsRefresh() {
        val base = ZineIssue(
            id = "2026-W50",
            vol = 1,
            monthGroup = "2026 年 12 月",
            weekStartIso = "2026-12-07",
            weekEndIso = "2026-12-13",
            dateRange = "12.07 — 12.13",
            postmarkPlace = "",
            postmarkDate = "2026.12.13",
            title = "",
            epigraph = "",
        )
        val todayPast = LocalDate.of(2026, 12, 20)
        val todayInWeek = LocalDate.of(2026, 12, 13)

        val withVoice = base.copy(
            voiceClips = listOf(ZineVoiceClip("vc-1", "Call", "周一", "05:00", "hi")),
        )
        assertFalse(shouldReloadWeeklyCost(withVoice, todayPast))
        assertTrue(shouldReloadWeeklyCost(base, todayPast))

        val weekBoundary = todayInWeek.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val cost = ZineWeeklyCost(monetwlYuan = 2.5, daily = List(7) { ZineCostDay(monetwlYuan = if (it == 0) 2.5 else 0.0) })
        val fullSnapshot = base.copy(createdAt = weekBoundary, weeklyCost = cost)
        assertFalse(shouldReloadWeeklyCost(fullSnapshot, todayPast))
        val deepSeek = fullSnapshot.copy(weeklyCost = cost.copy(deepSeekCny = 1.0))
        assertTrue(shouldReloadWeeklyCost(deepSeek, todayPast))
        assertFalse(shouldReloadWeeklyCost(deepSeek, todayPast.plusMonths(2)))
        assertTrue(shouldReloadWeeklyCost(fullSnapshot, todayInWeek))
        assertTrue(shouldReloadWeeklyCost(fullSnapshot.copy(createdAt = weekBoundary - 60_000L), todayPast))
        assertTrue(shouldReloadWeeklyCost(fullSnapshot.copy(weeklyCost = cost.copy(daily = emptyList())), todayPast))
        val tokensOnly = ZineWeeklyCost(inputTokens = 500L, turnCount = 2, daily = List(7) { ZineCostDay() })
        assertTrue(shouldReloadWeeklyCost(fullSnapshot.copy(weeklyCost = tokensOnly), todayPast))
    }
}
