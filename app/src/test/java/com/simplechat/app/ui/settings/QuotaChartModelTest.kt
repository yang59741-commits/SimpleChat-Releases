package com.simplechat.app.ui.settings

import com.simplechat.app.balance.BalanceSample
import com.simplechat.app.balance.analyzeQuota
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class QuotaChartModelTest {
    private val now = Instant.parse("2026-11-23T12:00:00Z")
    private val zone = ZoneOffset.UTC

    private fun daily(vararg values: Double, lastAgo: Duration = Duration.ZERO): List<BalanceSample> {
        val end = now.minus(lastAgo)
        return values.mapIndexed { index, value ->
            BalanceSample(end.minus(Duration.ofDays((values.size - 1 - index).toLong())), value)
        }
    }

    private fun model(samples: List<BalanceSample>) =
        buildQuotaChart(samples, analyzeQuota(samples, now)!!, zone)

    @Test fun `niceMax rounds up to one two two and a half five or ten`() {
        assertEquals(100.0, niceMax(100.0), 1e-9)
        assertEquals(200.0, niceMax(101.0), 1e-9)
        assertEquals(250.0, niceMax(240.0), 1e-9)
        assertEquals(500.0, niceMax(300.0), 1e-9)
        assertEquals(1000.0, niceMax(501.0), 1e-9)
        assertEquals(0.5, niceMax(0.3), 1e-9)
        assertEquals(1.0, niceMax(0.0), 1e-9)
    }

    @Test fun `axis numbers use fewer decimals as values grow`() {
        assertEquals("250", axisNumber(250.0))
        assertEquals("12.5", axisNumber(12.5))
        assertEquals("2.50", axisNumber(2.5))
    }

    @Test fun `top ups are marked and break the line`() {
        val m = model(daily(100.0, 40.0, 5.0, 200.0, 190.0))
        assertEquals(listOf(0.0, 0.0, 0.0, 195.0, 0.0), m.points.map { it.topUp })
    }

    @Test fun `projection runs from the latest point at the daily rate`() {
        val m = model(daily(100.0, 90.0, 80.0)) // 10/day, 8 days left
        val p = m.projection!!
        assertEquals(80.0, p.fromValue, 1e-9)
        assertEquals(m.points.last().atMillis, p.fromMillis)
        assertEquals(0.0, p.toValue, 1e-9)
        assertEquals(m.points.last().atMillis + 8 * DAY_MILLIS, p.toMillis)
        assertTrue(p.runsOut)
        assertEquals(m.points.last().atMillis + 9 * DAY_MILLIS, m.endMillis)
    }

    @Test fun `projection is clamped to the fourteen day horizon and stops short of zero`() {
        val m = model(daily(1000.0, 990.0, 980.0)) // 10/day, 98 days left
        val p = m.projection!!
        assertFalse(p.runsOut)
        assertEquals(m.points.last().atMillis + 14 * DAY_MILLIS, p.toMillis)
        assertEquals(980.0 - 140.0, p.toValue, 1e-9)
    }

    @Test fun `no projection when stale or when there is no trend`() {
        assertNull(model(daily(100.0, 90.0, lastAgo = Duration.ofHours(8))).projection)
        assertNull(model(daily(50.0)).projection)
        assertNull(model(daily(80.0, 80.0, 80.0)).projection)
    }

    @Test fun `zones come from the cycle base and are absent when it is unknown`() {
        val known = model(daily(100.0, 90.0))
        assertEquals(30.0, known.warnLine!!, 1e-9)
        assertEquals(10.0, known.dangerLine!!, 1e-9)
        val unknown = model(daily(100.0))
        assertNull(unknown.warnLine)
        assertNull(unknown.dangerLine)
    }

    @Test fun `time range starts at local midnight of the first day`() {
        val m = model(daily(100.0, 90.0, 80.0))
        assertEquals(Instant.parse("2026-11-21T00:00:00Z").toEpochMilli(), m.startMillis)
    }

    @Test fun `columns are centered at local noon and carry daily spend`() {
        val m = model(daily(100.0, 90.0, 80.0))
        assertEquals(2, m.columns.size)
        assertEquals(LocalDate.of(2026, 11, 22), m.columns[0].date)
        assertEquals(Instant.parse("2026-11-22T12:00:00Z").toEpochMilli(), m.columns[0].centerMillis)
        assertEquals(10.0, m.maxSpend, 1e-9)
    }

    @Test fun `daily rows are newest first and net spend and top up per day`() {
        val samples = listOf(
            BalanceSample(Instant.parse("2026-11-20T08:00:00Z"), 100.0),
            BalanceSample(Instant.parse("2026-11-20T20:00:00Z"), 90.0),
            BalanceSample(Instant.parse("2026-11-21T09:00:00Z"), 200.0),
            BalanceSample(Instant.parse("2026-11-21T10:00:00Z"), 195.0),
        )
        val rows = dailyRows(samples, zone)
        assertEquals(listOf(LocalDate.of(2026, 11, 21), LocalDate.of(2026, 11, 20)), rows.map { it.date })
        assertEquals(DailyRow(LocalDate.of(2026, 11, 21), 195.0, 5.0, 110.0), rows[0])
        assertEquals(DailyRow(LocalDate.of(2026, 11, 20), 90.0, 10.0, 0.0), rows[1])
    }

    @Test fun `segments break at every top up`() {
        val segments = model(daily(100.0, 40.0, 5.0, 200.0, 190.0)).segments()
        assertEquals(listOf(3, 2), segments.map { it.size })
        assertEquals(200.0, segments[1].first().value, 1e-9)
        assertEquals(1, model(daily(50.0)).segments().size)
    }

    @Test fun `readings are the measured points plus the forecast end`() {
        assertEquals(4, model(daily(100.0, 90.0, 80.0)).readingCount())
        assertEquals(1, model(daily(50.0)).readingCount())
    }

    @Test fun `nearest reading snaps to the closest point and clamps to the forecast end`() {
        val m = model(daily(100.0, 90.0, 80.0))
        val t = m.points[1].atMillis
        assertEquals(1, m.nearestReading(t + 3_600_000L))
        assertEquals(0, m.nearestReading(0L))
        val forecastEnd = m.projection!!.toMillis
        assertEquals(3, m.nearestReading(forecastEnd))
        assertEquals(3, m.nearestReading(forecastEnd + 100 * DAY_MILLIS))
        assertEquals(0, model(daily(50.0)).nearestReading(Long.MAX_VALUE / 2))
    }

    @Test fun `column lookup finds the day of a reading and nothing outside the range`() {
        val m = model(daily(100.0, 90.0, 80.0))
        assertEquals(LocalDate.of(2026, 11, 23), m.columnFor(now.toEpochMilli())!!.date)
        assertNull(m.columnFor(Instant.parse("2026-11-21T12:00:00Z").toEpochMilli()))
    }

    @Test fun `money is rounded half up to two decimals`() {
        assertEquals("0.13", 0.125.quotaMoney()) // 0.125 在二进制里精确可表示，恰在中点
        assertEquals("0.00", 0.0.quotaMoney())
        assertEquals("80.00", 80.0.quotaMoney())
    }
}
