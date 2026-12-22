package com.simplechat.app.zine

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.balance.QuotaThresholds
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZoneId

internal enum class ZineChartUnit { CNY, USD, TURNS, IMAGES }

internal data class ZineChartSeries(
    val unit: ZineChartUnit,
    val total: Double,
    val days: List<Double>,
    val estimated: Boolean = false,
)

internal fun formatZineMoney(amount: Double): String {
    val safe = if (amount.isFinite()) amount.coerceAtLeast(0.0) else 0.0
    return BigDecimal.valueOf(safe).setScale(2, RoundingMode.HALF_UP).toPlainString()
}

internal fun shouldReloadWeeklyCost(
    issue: ZineIssue,
    today: LocalDate = LocalDate.now(),
): Boolean {
    if (issue.voiceClips.isNotEmpty()) return false
    val snapshot = issue.weeklyCost ?: return true
    if (!snapshot.hasBalanceSpend || snapshot.daily.size != 7) return true
    val weekEnd = runCatching { LocalDate.parse(issue.weekEndIso) }.getOrNull() ?: return false
    // 连接的共用余额设置可能在装订后才确定，原始记录尚在时允许重新归并。
    if ((snapshot.deepSeekCny != null || snapshot.deepSeekUsd != null) &&
        !weekEnd.isBefore(today.minusDays(QuotaThresholds.RETENTION.toDays()))
    ) return true
    // 周日晚装订时，最后一根柱子还可能缺少当晚的聊天或封面。
    val endExclusive = weekEnd.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    return !today.isAfter(weekEnd) || issue.createdAt < endExclusive
}

/** 一张图只用一种单位。窄屏只取第一项，缺少费用记录时才以活动次数为主。 */
internal fun weeklyChartSeries(cost: ZineWeeklyCost): List<ZineChartSeries> = buildList {
    val days = cost.daily.takeIf { it.size == 7 }.orEmpty()
    val yuan = cost.totalCny
    val usd = cost.deepSeekUsd
    if (yuan != null && yuan > 0) {
        add(ZineChartSeries(ZineChartUnit.CNY, yuan, days.map { it.totalCny }, cost.arkImageCostFen > 0))
    }
    if (usd != null && usd > 0) {
        add(ZineChartSeries(ZineChartUnit.USD, usd, days.map { it.deepSeekUsd }))
    }
    if (size < 2 && cost.turnCount > 0) {
        add(ZineChartSeries(ZineChartUnit.TURNS, cost.turnCount.toDouble(), days.map { it.turnCount.toDouble() }))
    }
    if (cost.imageCount > 0 && (isEmpty() || first().unit == ZineChartUnit.TURNS)) {
        add(ZineChartSeries(ZineChartUnit.IMAGES, cost.imageCount.toDouble(), days.map { it.imageCount.toDouble() }))
    }
    if (isEmpty() && cost.hasBalanceSpend) {
        val unit = if (yuan != null) ZineChartUnit.CNY else ZineChartUnit.USD
        add(ZineChartSeries(unit, 0.0, days.map { 0.0 }))
    }
}

internal fun fitsTwoWeeklyCharts(width: Dp, height: Dp, fontScale: Float): Boolean {
    // 两张方格纸之间留 12dp，每张纸要能读清七个星期标签。
    val scale = fontScale.coerceAtLeast(1f)
    return width >= 12.dp + 296.dp * scale && height >= 155.dp * scale
}

@Composable
internal fun ZineChartSeries.caption(value: Double = total): String = when (unit) {
    ZineChartUnit.CNY -> if (estimated) stringResource(R.string.zine_page4_cost_approx_cny, formatZineMoney(value))
        else "¥${formatZineMoney(value)}"
    ZineChartUnit.USD -> "$${formatZineMoney(value)}"
    ZineChartUnit.TURNS -> stringResource(R.string.zine_page4_cost_turns, value.toInt())
    ZineChartUnit.IMAGES -> stringResource(R.string.zine_page4_cost_images_count, value.toInt())
}

@Composable
internal fun ZineWeeklyCostSection(
    cost: ZineWeeklyCost?,
    loading: Boolean,
    modifier: Modifier = Modifier,
) {
    val series = remember(cost) { cost?.let(::weeklyChartSeries).orEmpty() }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val summaryOnly = series.isNotEmpty() && series.first().days.isEmpty()
        val pair = !summaryOnly && series.size == 2 && fitsTwoWeeklyCharts(maxWidth, maxHeight, LocalDensity.current.fontScale)
        val visible = if (pair) series else series.take(1)
        val activity = visible.any { it.unit == ZineChartUnit.TURNS || it.unit == ZineChartUnit.IMAGES }
        val title = stringResource(if (activity) R.string.zine_page4_cost_activity else R.string.zine_page4_cost_title)
        val summary = visible.singleOrNull()?.caption().orEmpty()
        Column(verticalArrangement = Arrangement.spacedBy(if (maxHeight < 150.dp) 6.dp else 12.dp)) {
            ZineSectionHeader(title = title, minor = summary)
            if (summaryOnly || series.isEmpty()) {
                Text(
                    text = stringResource(when {
                        loading -> R.string.zine_page4_cost_loading
                        summaryOnly -> R.string.zine_page4_cost_summary_only
                        else -> R.string.zine_page4_cost_empty
                    }),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    visible.forEachIndexed { index, chart ->
                        ZineWeeklyBars(
                            chart = chart,
                            caption = chart.caption(),
                            paired = pair,
                            right = index == 1,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}
