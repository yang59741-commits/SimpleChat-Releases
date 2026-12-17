package com.simplechat.app.balance

import androidx.compose.runtime.Immutable
import java.time.Duration
import java.time.Instant

/**
 * 余额只有「当前值」，没有总额 / 已用 / 重置日；已用比例与可用天数只能由本地快照推出。
 * 这里是纯函数（无 Android 依赖），移植自 design/quota-demo 的 analyze()，阈值与现有 UsageBar 一致。
 */
@Immutable
data class BalanceSample(val at: Instant, val value: Double)

enum class QuotaStatus { OK, WARN, DANGER, EMPTY, STALE, BASE }

/** 挑选提示条用：数值越大越需要行动；OK / STALE / BASE 不触发提示条（它们在行内芯片里已经说明）。 */
val QuotaStatus.alertRank: Int
    get() = when (this) {
        QuotaStatus.EMPTY -> 3
        QuotaStatus.DANGER -> 2
        QuotaStatus.WARN -> 1
        QuotaStatus.OK, QuotaStatus.STALE, QuotaStatus.BASE -> 0
    }

@Immutable
data class QuotaAnalysis(
    val status: QuotaStatus,
    /** 当前余额（最近一次快照）。 */
    val left: Double,
    /** 本轮总额：本轮内见过的最高余额；只有一个点时为 null（基准未建立）。 */
    val base: Double?,
    /** 已用比例 0..1；基准未知为 null。 */
    val used: Double?,
    /** 近 7 天日均消耗；跨度不足 1 天为 null（不是 0）。 */
    val perDay: Double?,
    /** 按日均消耗推算的剩余天数；无消耗或数据不足为 null。 */
    val daysLeft: Double?,
    val stale: Boolean,
    val staleFor: Duration,
    val byLevel: QuotaStatus,
    val byPace: QuotaStatus,
    /** 本轮起点（最近一次充值后的第一个快照）。 */
    val cycleStart: Instant,
    val last: Instant,
)

object QuotaThresholds {
    const val WARN_USED = 0.70
    const val DANGER_USED = 0.90
    const val WARN_DAYS = 7.0
    const val DANGER_DAYS = 2.0
    val STALE_AFTER: Duration = Duration.ofHours(6)
    val MIN_SPAN: Duration = Duration.ofDays(1)
    val RATE_WINDOW: Duration = Duration.ofDays(7)
    val RETENTION: Duration = Duration.ofDays(30)
    val HEARTBEAT: Duration = Duration.ofMinutes(30)
    const val MAX_SAMPLES = 2000
    /** 低于此变化量视为同一余额（浮点与四舍五入噪声），不当作充值。 */
    fun isTopUp(previous: Double, gain: Double): Boolean =
        gain >= 0.5 || (previous > 0 && gain >= 0.05 && gain >= previous * 0.05)

    const val EPSILON = 1e-9
}

/** 以快照时间升序为前提；空列表返回 null（没有任何数据就没有什么可分析）。 */
fun analyzeQuota(samples: List<BalanceSample>, now: Instant): QuotaAnalysis? {
    if (samples.isEmpty()) return null
    val sorted = if (samples.zipWithNext().all { (a, b) -> !b.at.isBefore(a.at) }) samples
    else samples.sortedBy { it.at }
    val last = sorted.last()
    val left = last.value

    // 本轮起点：最近一次「余额上升」（视为充值）之后。
    var start = sorted.lastIndex
    while (start > 0) {
        val previous = sorted[start - 1].value
        val gain = sorted[start].value - previous
        if (QuotaThresholds.isTopUp(previous, gain)) break
        start--
    }
    val cycle = sorted.subList(start, sorted.size)

    val baseKnown = cycle.size >= 2
    val peak = cycle.maxOf { it.value }
    val used = if (baseKnown && peak > 0) ((peak - left) / peak).coerceIn(0.0, 1.0) else null

    val staleFor = Duration.between(last.at, now).coerceAtLeast(Duration.ZERO)
    val stale = staleFor > QuotaThresholds.STALE_AFTER

    val windowStart = last.at.minus(QuotaThresholds.RATE_WINDOW)
    val window = cycle.filter { !it.at.isBefore(windowStart) }
    val spanDays = Duration.between(window.first().at, last.at).toMillis() / DAY_MILLIS
    val perDay = if (spanDays >= QuotaThresholds.MIN_SPAN.toMillis() / DAY_MILLIS) {
        (window.first().value - left) / spanDays
    } else null
    val daysLeft = if (perDay != null && perDay > 0) left / perDay else null

    val byLevel = when {
        used == null -> QuotaStatus.OK
        used >= QuotaThresholds.DANGER_USED -> QuotaStatus.DANGER
        used >= QuotaThresholds.WARN_USED -> QuotaStatus.WARN
        else -> QuotaStatus.OK
    }
    val byPace = when {
        daysLeft == null -> QuotaStatus.OK
        daysLeft < QuotaThresholds.DANGER_DAYS -> QuotaStatus.DANGER
        daysLeft < QuotaThresholds.WARN_DAYS -> QuotaStatus.WARN
        else -> QuotaStatus.OK
    }
    val worse = if (byLevel.ordinal >= byPace.ordinal) byLevel else byPace
    val status = when {
        stale -> QuotaStatus.STALE
        left <= 0 -> QuotaStatus.EMPTY
        !baseKnown -> QuotaStatus.BASE
        else -> worse
    }
    return QuotaAnalysis(
        status = status,
        left = left,
        base = if (baseKnown) peak else null,
        used = used,
        perDay = perDay,
        daysLeft = daysLeft,
        stale = stale,
        staleFor = staleFor,
        byLevel = byLevel,
        byPace = byPace,
        cycleStart = cycle.first().at,
        last = last.at,
    )
}

/** 每个本地自然日的消耗（仅统计余额下降；充值日不计为负消耗）。键为 epoch day，按 zone 切日。 */
fun dailySpend(samples: List<BalanceSample>, zone: java.time.ZoneId): List<Pair<java.time.LocalDate, Double>> {
    val byDay = linkedMapOf<java.time.LocalDate, Double>()
    for ((prev, next) in samples.zipWithNext()) {
        val drop = prev.value - next.value
        if (drop <= QuotaThresholds.EPSILON) continue
        val day = next.at.atZone(zone).toLocalDate()
        byDay[day] = (byDay[day] ?: 0.0) + drop
    }
    return byDay.map { it.key to it.value }
}

/**
 * 一次成功查询要追加的快照。
 * - 同一分钟内只保留最后一条；超过保留期的丢弃。
 * - 余额没变且距上一条不足 [QuotaThresholds.HEARTBEAT] 时不重复记录（前台每 5 分钟一查，不压缩会无谓膨胀）；
 *   隔够久仍记一条「心跳」，让「数据是否过期」的判断有依据。
 * - 总量封顶 [QuotaThresholds.MAX_SAMPLES]，丢最旧的。
 */
fun appendSample(
    existing: List<BalanceSample>,
    sample: BalanceSample,
    now: Instant,
): List<BalanceSample> {
    val cutoff = now.minus(QuotaThresholds.RETENTION)
    val minute = sample.at.epochSecond / 60
    val kept = existing.filter { !it.at.isBefore(cutoff) && it.at.epochSecond / 60 != minute }
        .sortedBy { it.at }
    val last = kept.lastOrNull()
    if (last != null &&
        kotlin.math.abs(last.value - sample.value) <= QuotaThresholds.EPSILON &&
        Duration.between(last.at, sample.at) < QuotaThresholds.HEARTBEAT
    ) return kept
    return (kept + sample).sortedBy { it.at }.takeLast(QuotaThresholds.MAX_SAMPLES)
}

private const val DAY_MILLIS = 86_400_000.0
