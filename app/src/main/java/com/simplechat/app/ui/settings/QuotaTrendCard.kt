package com.simplechat.app.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.balance.BalanceSample
import com.simplechat.app.balance.QuotaAnalysis
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.TabularNumbers
import java.time.ZoneId
import java.util.Locale

/** 一个被监控的账户：名称、货币符号、快照与分析结果（分析结果已按「现在」算好）。 */
@Immutable
internal data class QuotaAccountUi(
    val key: String,
    val name: String,
    val symbol: String,
    val samples: List<BalanceSample>,
    val analysis: QuotaAnalysis,
)

/** 趋势卡：图表 / 表格切换 + 账户切换 + 图例 + 读数 + 一句口径说明。 */
@Composable
internal fun QuotaTrendCard(accounts: List<QuotaAccountUi>) {
    if (accounts.isEmpty()) return
    var accountKey by rememberSaveable { mutableStateOf(accounts.first().key) }
    val account = accounts.firstOrNull { it.key == accountKey } ?: accounts.first()
    var showTable by rememberSaveable { mutableStateOf(false) }
    val configuration = LocalConfiguration.current
    val zone = remember(configuration) { ZoneId.systemDefault() }
    val dates = remember(configuration, zone) { QuotaDateFormats(Locale.getDefault(), zone) }
    val model = remember(account.samples, account.analysis, zone) {
        buildQuotaChart(account.samples, account.analysis, zone)
    }
    var selected by remember(model) { mutableStateOf<Int?>(null) }
    val symbol = account.symbol
    val money: (Double) -> String = remember(symbol) { { value: Double -> symbol + value.quotaMoney() } }
    val tone = account.analysis.status.tone(LocalChatColors.current, MaterialTheme.colorScheme.primary)

    SettingsCard {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.quota_trend_title), style = MaterialTheme.typography.titleSmall)
            val graphLabel = stringResource(R.string.quota_view_chart)
            val tableLabel = stringResource(R.string.quota_view_table)
            val modeLabel = stringResource(R.string.quota_view_selector)
            SegmentedSwitch(
                options = listOf(false, true),
                selected = showTable,
                onSelect = { showTable = it },
                label = { if (it) tableLabel else graphLabel },
                modifier = Modifier.semantics { contentDescription = modeLabel },
                height = 48.dp,
            )
            if (accounts.size > 1) {
                val accountLabel = stringResource(R.string.quota_account_selector)
                SegmentedSwitch(
                    options = accounts,
                    selected = account,
                    onSelect = { accountKey = it.key },
                    label = { it.name },
                    modifier = Modifier.semantics { contentDescription = accountLabel },
                    height = 48.dp,
                )
            }
            if (showTable) {
                QuotaTable(account.samples, model, account.analysis.perDay, zone, dates, money)
            } else {
                QuotaLegend(model, tone)
                val last = account.samples.maxBy { it.at }.value
                val runOut = model.projection?.takeIf { it.runsOut }
                val description = if (runOut != null) {
                    stringResource(R.string.quota_chart_description_forecast, account.name, money(last), dates.day(runOut.toMillis))
                } else {
                    stringResource(R.string.quota_chart_description, account.name, money(last))
                }
                QuotaChartCanvas(
                    model = model,
                    projectionTone = tone,
                    selected = selected,
                    onSelect = { selected = it },
                    dates = dates,
                    money = money,
                    description = description,
                )
                QuotaReadout(model, selected, dates, money)
            }
            Text(
                stringResource(
                    when {
                        showTable -> R.string.quota_chart_note_table
                        account.analysis.stale -> R.string.quota_chart_note_stale
                        model.projection != null -> R.string.quota_chart_note_forecast
                        else -> R.string.quota_chart_note_none
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun QuotaLegend(model: QuotaChartModel, tone: Color) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LegendItem(stringResource(R.string.quota_legend_balance)) {
            Canvas(Modifier.size(width = 18.dp, height = 10.dp)) {
                drawLine(primary, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx(), StrokeCap.Round)
            }
        }
        if (model.projection != null) {
            LegendItem(stringResource(R.string.quota_legend_forecast)) {
                Canvas(Modifier.size(width = 18.dp, height = 10.dp)) {
                    drawLine(
                        tone, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx(), StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.1f, 5.dp.toPx())),
                    )
                }
            }
        }
        if (model.columns.isNotEmpty()) {
            LegendItem(stringResource(R.string.quota_legend_spend)) {
                Box(
                    Modifier.size(width = 10.dp, height = 10.dp)
                        .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                        .background(primary.copy(alpha = 0.5f)),
                )
            }
        }
        if (model.warnLine != null) {
            LegendItem(stringResource(R.string.quota_legend_zones)) {
                Row {
                    Box(Modifier.size(9.dp, 10.dp).background(colors.warning.copy(alpha = 0.35f)))
                    Box(Modifier.size(9.dp, 10.dp).background(colors.danger.copy(alpha = 0.35f)))
                }
            }
        }
    }
}

@Composable
private fun LegendItem(text: String, swatch: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        swatch()
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 选中读数：live region，读屏点选 / 步进后会自动念出；未选中时给出操作提示。 */
@Composable
private fun QuotaReadout(model: QuotaChartModel, selected: Int?, dates: QuotaDateFormats, money: (Double) -> String) {
    val projection = model.projection
    var headline: String? = null
    var detail: String? = null
    if (selected != null && selected < model.points.size) {
        val point = model.points[selected]
        headline = stringResource(R.string.quota_readout_day, dates.day(point.atMillis), money(point.value))
        val parts = mutableListOf<String>()
        val spend = model.columnFor(point.atMillis)?.spend
        if (spend != null && spend > 0) parts += stringResource(R.string.quota_readout_spend, money(spend))
        if (point.topUp > 0) parts += stringResource(R.string.quota_readout_topup, money(point.topUp))
        if (parts.isNotEmpty()) detail = parts.joinToString("  ")
    } else if (selected != null && projection != null) {
        headline = stringResource(R.string.quota_readout_forecast, dates.day(projection.toMillis), money(projection.toValue))
    }
    Column(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (headline == null) {
            Text(stringResource(R.string.quota_readout_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(
                headline,
                style = MaterialTheme.typography.bodyMedium.merge(TabularNumbers),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall.merge(TabularNumbers), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** 表格视图：与图表同源的按日数据，最新的在前；预测行（若有）放最上面。不依赖点按或悬停。 */
@Composable
private fun QuotaTable(
    samples: List<BalanceSample>,
    model: QuotaChartModel,
    perDay: Double?,
    zone: ZoneId,
    dates: QuotaDateFormats,
    money: (Double) -> String,
) {
    val rows = remember(samples, zone) { dailyRows(samples, zone) }
    val runOut = model.projection?.takeIf { it.runsOut }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TableCell(stringResource(R.string.quota_col_date), 1.1f, header = true)
            TableCell(stringResource(R.string.quota_col_balance), 1f, header = true)
            TableCell(stringResource(R.string.quota_col_change), 1.2f, header = true)
        }
        RowDivider(inset = 0.dp)
        if (runOut != null && perDay != null) {
            Row(Modifier.padding(vertical = 10.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TableCell(stringResource(R.string.quota_table_forecast), 1.1f, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TableCell(stringResource(R.string.quota_table_runout, dates.day(runOut.toMillis), money(perDay)), 2.2f, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            RowDivider(inset = 0.dp)
        }
        rows.forEachIndexed { index, row ->
            val changes = mutableListOf<String>()
            if (row.spend > 0) changes += stringResource(R.string.quota_change_spend, money(row.spend))
            if (row.topUp > 0) changes += stringResource(R.string.quota_readout_topup, money(row.topUp))
            Row(Modifier.padding(vertical = 10.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TableCell(dates.day(row.date), 1.1f)
                TableCell(money(row.closing), 1f)
                TableCell(if (changes.isEmpty()) stringResource(R.string.quota_change_none) else changes.joinToString("\n"), 1.2f, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (index < rows.lastIndex) RowDivider(inset = 0.dp)
        }
    }
}

@Composable
private fun RowScope.TableCell(
    text: String,
    weight: Float,
    header: Boolean = false,
    color: Color? = null,
) {
    Text(
        text,
        style = (if (header) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall).merge(TabularNumbers),
        color = color ?: if (header) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.weight(weight),
    )
}
