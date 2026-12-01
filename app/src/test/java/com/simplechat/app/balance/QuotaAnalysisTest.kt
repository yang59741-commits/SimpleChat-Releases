package com.simplechat.app.balance

import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class QuotaAnalysisTest {
    private val now = Instant.parse("2026-11-23T12:00:00Z")

    /** values[i] 是「距今 (size-1-i) 天」那一刻的余额；最后一个点就是 now 前 [lastAgo]。 */
    private fun daily(vararg values: Double, lastAgo: Duration = Duration.ZERO): List<BalanceSample> {
        val end = now.minus(lastAgo)
        return values.mapIndexed { index, value ->
            BalanceSample(end.minus(Duration.ofDays((values.size - 1 - index).toLong())), value)
        }
    }

    @Test fun `no samples gives no analysis`() {
        assertNull(analyzeQuota(emptyList(), now))
    }

    @Test fun `single sample has unknown base and never a fake percentage`() {
        val a = analyzeQuota(daily(50.0), now)!!
        assertEquals(QuotaStatus.BASE, a.status)
        assertNull(a.base)
        assertNull(a.used)
        assertNull(a.perDay)
        assertNull(a.daysLeft)
    }

    @Test fun `healthy balance is ok with rate and runway`() {
        val a = analyzeQuota(daily(100.0, 95.0, 90.0, 85.0, 80.0), now)!!
        assertEquals(QuotaStatus.OK, a.status)
        assertEquals(100.0, a.base!!, 1e-9)
        assertEquals(0.2, a.used!!, 1e-9)
        assertEquals(5.0, a.perDay!!, 1e-9)
        assertEquals(16.0, a.daysLeft!!, 1e-9)
    }

    @Test fun `used level thresholds are 70 and 90 percent inclusive`() {
        // 只断言「按比例分级」；按速度分级另有测试。
        val warn = analyzeQuota(daily(100.0, 99.0, 98.0, 97.0, 96.0, 95.0, 30.0, 30.0), now)!!
        assertEquals(0.7, warn.used!!, 1e-9)
        assertEquals(QuotaStatus.WARN, warn.byLevel)
        val danger = analyzeQuota(daily(100.0, 99.0, 98.0, 97.0, 96.0, 95.0, 10.0, 10.0), now)!!
        assertEquals(0.9, danger.used!!, 1e-9)
        assertEquals(QuotaStatus.DANGER, danger.byLevel)
    }

    @Test fun `fast burn escalates even when plenty of money is left`() {
        // 100 -> 85 in one day: only 15% used, but 15/day leaves 5.7 days.
        val a = analyzeQuota(daily(100.0, 85.0), now)!!
        assertEquals(QuotaStatus.OK, a.byLevel)
        assertEquals(QuotaStatus.WARN, a.byPace)
        assertEquals(QuotaStatus.WARN, a.status)
        assertEquals(85.0 / 15.0, a.daysLeft!!, 1e-9)
    }

    @Test fun `pace under two days is danger`() {
        val a = analyzeQuota(daily(100.0, 50.0), now)!!
        assertEquals(QuotaStatus.OK, a.byLevel)
        assertEquals(1.0, a.daysLeft!!, 1e-9)
        assertEquals(QuotaStatus.DANGER, a.byPace)
        assertEquals(QuotaStatus.DANGER, a.status)
    }

    @Test fun `top up starts a new cycle and resets base`() {
        // 前一轮烧到 5，随后充值到 200，再用掉一点。
        val a = analyzeQuota(daily(100.0, 40.0, 5.0, 200.0, 190.0, 180.0), now)!!
        assertEquals(200.0, a.base!!, 1e-9)
        assertEquals(0.1, a.used!!, 1e-9)
        assertEquals(now.minus(Duration.ofDays(2)), a.cycleStart)
        assertEquals(10.0, a.perDay!!, 1e-9) // 只看充值之后的 2 天
    }

    @Test fun `a tiny top up still counts as a new cycle`() {
        val a = analyzeQuota(daily(50.0, 40.0, 40.5, 40.0), now)!!
        assertEquals(40.5, a.base!!, 1e-9)
        assertEquals(now.minus(Duration.ofDays(1)), a.cycleStart)
    }

    @Test fun `flat balance is not a top up`() {
        val a = analyzeQuota(daily(80.0, 80.0, 80.0), now)!!
        assertEquals(now.minus(Duration.ofDays(2)), a.cycleStart)
        assertEquals(0.0, a.perDay!!, 1e-9)
        assertNull(a.daysLeft) // 日均 0 → 没有可推算的天数
        assertEquals(QuotaStatus.OK, a.status)
    }

    @Test fun `span under one day gives null rate not zero`() {
        val samples = listOf(
            BalanceSample(now.minus(Duration.ofHours(10)), 90.0),
            BalanceSample(now, 80.0),
        )
        val a = analyzeQuota(samples, now)!!
        assertNull(a.perDay)
        assertNull(a.daysLeft)
        assertEquals(0.1111, a.used!!, 1e-3)
        assertEquals(QuotaStatus.OK, a.status)
    }

    @Test fun `span of exactly one day is enough for a rate`() {
        val a = analyzeQuota(daily(90.0, 80.0), now)!!
        assertEquals(10.0, a.perDay!!, 1e-9)
        assertEquals(8.0, a.daysLeft!!, 1e-9)
    }

    @Test fun `rate only looks at the last seven days of the cycle`() {
        // 10 天前的 1000 -> 100 那笔大额支出落在 7 天窗口之外；窗口内 100 -> 97，共 7 天。
        val a = analyzeQuota(
            daily(1000.0, 100.0, 100.0, 100.0, 100.0, 100.0, 100.0, 100.0, 99.0, 98.0, 97.0),
            now,
        )!!
        assertEquals(3.0 / 7.0, a.perDay!!, 1e-9)
    }

    @Test fun `depleted balance is empty even if other signals are fine`() {
        val a = analyzeQuota(daily(100.0, 50.0, 0.0), now)!!
        assertEquals(QuotaStatus.EMPTY, a.status)
        assertEquals(1.0, a.used!!, 1e-9)
        assertEquals(0.0, a.daysLeft!!, 1e-9)
    }

    @Test fun `stale data wins over every other state and stays honest`() {
        val a = analyzeQuota(daily(100.0, 20.0, 10.0, lastAgo = Duration.ofHours(7)), now)!!
        assertTrue(a.stale)
        assertEquals(QuotaStatus.STALE, a.status)
        assertEquals(Duration.ofHours(7), a.staleFor)
    }

    @Test fun `exactly six hours old is still fresh`() {
        val a = analyzeQuota(daily(100.0, 90.0, lastAgo = Duration.ofHours(6)), now)!!
        assertFalse(a.stale)
        assertNotEquals(QuotaStatus.STALE, a.status)
    }

    @Test fun `unsorted input is sorted before analysis`() {
        val shuffled = daily(100.0, 95.0, 90.0).reversed()
        val a = analyzeQuota(shuffled, now)!!
        assertEquals(90.0, a.left, 1e-9)
        assertEquals(5.0, a.perDay!!, 1e-9)
    }

    @Test fun `daily spend ignores top ups and groups by local day`() {
        val zone = ZoneOffset.UTC
        val samples = listOf(
            BalanceSample(Instant.parse("2026-11-20T08:00:00Z"), 100.0),
            BalanceSample(Instant.parse("2026-11-20T20:00:00Z"), 90.0),
            BalanceSample(Instant.parse("2026-11-21T09:00:00Z"), 200.0), // 充值
            BalanceSample(Instant.parse("2026-11-21T10:00:00Z"), 195.0),
        )
        val spend = dailySpend(samples, zone).toMap()
        assertEquals(10.0, spend.getValue(java.time.LocalDate.of(2026, 11, 20)), 1e-9)
        assertEquals(5.0, spend.getValue(java.time.LocalDate.of(2026, 11, 21)), 1e-9)
    }

    @Test fun `append keeps only the last sample in a minute and prunes past retention`() {
        val old = BalanceSample(now.minus(Duration.ofDays(31)), 10.0)
        val inRange = BalanceSample(now.minus(Duration.ofDays(1)), 9.0)
        val sameMinuteEarly = BalanceSample(Instant.parse("2026-11-23T11:59:05Z"), 8.0)
        val sameMinuteLate = BalanceSample(Instant.parse("2026-11-23T11:59:55Z"), 7.5)
        val result = appendSample(listOf(old, inRange, sameMinuteEarly), sameMinuteLate, now)
        assertEquals(listOf(inRange, sameMinuteLate), result)
    }

    @Test fun `unchanged balance inside the heartbeat window is not recorded again`() {
        val first = BalanceSample(now.minus(Duration.ofMinutes(10)), 50.0)
        val repeat = BalanceSample(now, 50.0)
        assertEquals(listOf(first), appendSample(listOf(first), repeat, now))
    }

    @Test fun `unchanged balance is recorded again once the heartbeat is due`() {
        val first = BalanceSample(now.minus(Duration.ofMinutes(30)), 50.0)
        val repeat = BalanceSample(now, 50.0)
        assertEquals(listOf(first, repeat), appendSample(listOf(first), repeat, now))
    }

    @Test fun `changed balance is always recorded`() {
        val first = BalanceSample(now.minus(Duration.ofMinutes(5)), 50.0)
        val next = BalanceSample(now, 49.99)
        assertEquals(listOf(first, next), appendSample(listOf(first), next, now))
    }

    @Test fun `sample count is capped by dropping the oldest`() {
        val many = (0 until QuotaThresholds.MAX_SAMPLES).map {
            BalanceSample(now.minus(Duration.ofMinutes((QuotaThresholds.MAX_SAMPLES - it + 1).toLong())), 100.0 - it * 0.001)
        }
        val result = appendSample(many, BalanceSample(now, 1.0), now)
        assertEquals(QuotaThresholds.MAX_SAMPLES, result.size)
        assertEquals(now, result.last().at)
        assertEquals(many[1], result.first())
    }

    @Test fun `only depleted danger and warn raise the banner and rank in that order`() {
        assertTrue(QuotaStatus.EMPTY.alertRank > QuotaStatus.DANGER.alertRank)
        assertTrue(QuotaStatus.DANGER.alertRank > QuotaStatus.WARN.alertRank)
        assertTrue(QuotaStatus.WARN.alertRank > 0)
        assertEquals(0, QuotaStatus.OK.alertRank)
        assertEquals(0, QuotaStatus.STALE.alertRank)
        assertEquals(0, QuotaStatus.BASE.alertRank)
    }
}
