package com.simplechat.app.ui.settings

import androidx.compose.runtime.Immutable
import com.simplechat.app.balance.BalanceSample
import com.simplechat.app.balance.QuotaAnalysis
import com.simplechat.app.balance.QuotaThresholds
import com.simplechat.app.balance.dailySpend
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

internal const val DAY_MILLIS = 86_400_000L

/** [topUp] > 0 表示这个点比上一个点高（视为充值），折线在这里断开，不画斜着的「回血」线。 */
@Immutable
internal data class ChartPoint(val atMillis: Long, val value: Double, val topUp: Double)

@Immutable
internal data class ChartColumn(val date: LocalDate, val centerMillis: Long, val spend: Double)

@Immutable
internal data class ChartProjection(
    val fromMillis: Long,
    val fromValue: Double,
    val toMillis: Long,
    val toValue: Double,
    /** 预测线是否在图的范围内走到了零（决定是否标「预计用尽」）。 */
    val runsOut: Boolean,
)

@Immutable
internal data class QuotaChartModel(
    val startMillis: Long,
    val endMillis: Long,
    val yMax: Double,
    val points: List<ChartPoint>,
    val projection: ChartProjection?,
    val columns: List<ChartColumn>,
    val maxSpend: Double,
    /** 余额低于此值进入「注意」底色（本轮总额的 30%）；基准未知为 null。 */
    val warnLine: Double?,
    val dangerLine: Double?,
)

@Immutable
internal data class DailyRow(val date: LocalDate, val closing: Double, val spend: Double, val topUp: Double)

/** 预测只在数据新鲜、且近 7 天确有消耗时给出；其余情况只画历史。 */
internal fun buildQuotaChart(
    samples: List<BalanceSample>,
    analysis: QuotaAnalysis,
    zone: ZoneId,
): QuotaChartModel {
    val sorted = samples.sortedBy { it.at }
    val points = sorted.mapIndexed { index, sample ->
        val rise = if (index > 0) sample.value - sorted[index - 1].value else 0.0
        ChartPoint(
            atMillis = sample.at.toEpochMilli(),
            value = sample.value,
            topUp = if (index > 0 && QuotaThresholds.isTopUp(sorted[index - 1].value, rise)) rise else 0.0,
        )
    }
    val last = points.last()
    val daysLeft = analysis.daysLeft
    val perDay = analysis.perDay
    val showProjection = !analysis.stale && daysLeft != null && perDay != null
    val horizonDays = if (showProjection) (ceil(daysLeft).toInt() + 1).coerceIn(2, 14) else 1
    val projection = if (showProjection) {
        val span = min(daysLeft, horizonDays.toDouble())
        ChartProjection(
            fromMillis = last.atMillis,
            fromValue = last.value,
            toMillis = last.atMillis + (span * DAY_MILLIS).toLong(),
            toValue = max(0.0, last.value - perDay * span),
            runsOut = daysLeft <= horizonDays,
        )
    } else null

    val start = Instant.ofEpochMilli(points.first().atMillis).atZone(zone).toLocalDate()
        .atStartOfDay(zone).toInstant().toEpochMilli()
    val end = max(last.atMillis + horizonDays * DAY_MILLIS, start + DAY_MILLIS)
    val columns = dailySpend(sorted, zone).map { (date, spend) ->
        ChartColumn(date, date.atStartOfDay(zone).plusHours(12).toInstant().toEpochMilli(), spend)
    }
    val base = analysis.base
    return QuotaChartModel(
        startMillis = start,
        endMillis = end,
        yMax = niceMax(points.maxOf { it.value }),
        points = points,
        projection = projection,
        columns = columns,
        maxSpend = columns.maxOfOrNull { it.spend } ?: 0.0,
        warnLine = base?.let { it * (1 - QuotaThresholds.WARN_USED) },
        dangerLine = base?.let { it * (1 - QuotaThresholds.DANGER_USED) },
    )
}

/** 折线分段：每遇到充值就断开，充值点是新一段的第一个点。 */
internal fun QuotaChartModel.segments(): List<List<ChartPoint>> {
    val result = mutableListOf<MutableList<ChartPoint>>()
    for (point in points) {
        if (result.isEmpty() || point.topUp > 0) result += mutableListOf(point) else result.last() += point
    }
    return result
}

/** 可选读数 = 全部实测点 + 预测终点（若有，排在最后）。点按、拖动与读屏的「上一个 / 下一个」都在这个序列上走。 */
internal fun QuotaChartModel.readingCount(): Int = points.size + if (projection != null) 1 else 0

/** 距给定时刻最近的读数下标；与预测终点同样近时取实测点。 */
internal fun QuotaChartModel.nearestReading(millis: Long): Int {
    var best = 0
    var bestDistance = Long.MAX_VALUE
    points.forEachIndexed { index, point ->
        val distance = kotlin.math.abs(point.atMillis - millis)
        if (distance < bestDistance) { best = index; bestDistance = distance }
    }
    val end = projection
    if (end != null && kotlin.math.abs(end.toMillis - millis) < bestDistance) best = points.size
    return best
}

/** 某个时刻所在自然日的消耗柱；超出半天（再留 1 小时给夏令时）就认为没有。 */
internal fun QuotaChartModel.columnFor(millis: Long): ChartColumn? =
    columns.minByOrNull { kotlin.math.abs(it.centerMillis - millis) }
        ?.takeIf { kotlin.math.abs(it.centerMillis - millis) <= DAY_MILLIS / 2 + 3_600_000L }

/** 按本地自然日汇总，最新的在前；表格视图与读数都用它，不依赖悬停。 */
internal fun dailyRows(samples: List<BalanceSample>, zone: ZoneId): List<DailyRow> {
    val sorted = samples.sortedBy { it.at }
    val days = linkedMapOf<LocalDate, DoubleArray>() // [closing, spend, topUp]
    sorted.forEachIndexed { index, sample ->
        val date = sample.at.atZone(zone).toLocalDate()
        val row = days.getOrPut(date) { DoubleArray(3) }
        row[0] = sample.value
        if (index > 0) {
            val delta = sample.value - sorted[index - 1].value
            if (QuotaThresholds.isTopUp(sorted[index - 1].value, delta)) row[2] += delta
            else if (delta < -QuotaThresholds.EPSILON) row[1] += -delta
        }
    }
    return days.map { (date, row) -> DailyRow(date, row[0], row[1], row[2]) }.asReversed()
}

/** 纵轴上限：取 1 / 2 / 2.5 / 5 / 10 × 10^n，不再额外留空，避免图被压扁。 */
internal fun niceMax(value: Double): Double {
    if (value <= 0 || !value.isFinite()) return 1.0
    val power = 10.0.pow(floor(log10(value)))
    val normalized = value / power
    val step = when {
        normalized <= 1.0 -> 1.0
        normalized <= 2.0 -> 2.0
        normalized <= 2.5 -> 2.5
        normalized <= 5.0 -> 5.0
        else -> 10.0
    }
    return step * power
}

/** 坐标轴刻度：≥100 取整，<10 两位小数，其余一位。 */
internal fun axisNumber(value: Double): String = when {
    value >= 100 -> Math.round(value).toString()
    value < 10 -> String.format(java.util.Locale.US, "%.2f", value)
    else -> String.format(java.util.Locale.US, "%.1f", value)
}

internal fun Double.quotaMoney(): String =
    java.math.BigDecimal(this).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()
