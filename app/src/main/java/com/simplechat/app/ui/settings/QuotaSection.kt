package com.simplechat.app.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.balance.BalanceAccounts
import com.simplechat.app.balance.BalanceSample
import com.simplechat.app.balance.BalanceSnapshots
import com.simplechat.app.balance.BalanceUiState
import com.simplechat.app.balance.DeepSeekBalance
import com.simplechat.app.balance.MonetwlBalance
import com.simplechat.app.balance.QuotaAnalysis
import com.simplechat.app.balance.QuotaStatus
import com.simplechat.app.balance.QuotaThresholds
import com.simplechat.app.balance.alertRank
import com.simplechat.app.balance.analyzeQuota
import com.simplechat.app.balance.currencySymbol
import com.simplechat.app.balance.shownCurrency
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

private data class QuotaAccountSpec(val key: String, val name: String, val symbol: String)

/**
 * 余额页的「额度监控」：提示条（只在需要行动时出现）+ 每个账户一行仪表 + 走势与预测。
 * 余额接口只给「当前余额」，已用比例与可用天数都由本地快照推出，所以没有任何快照时整段不显示。
 */
@Composable
internal fun QuotaSection(
    monetwl: BalanceUiState<MonetwlBalance>,
    deepSeek: BalanceUiState<DeepSeekBalance>,
    /** 想展示的 DeepSeek 币种代码；两种币种的快照都照常记录，这里只画选中的那一条。 */
    deepSeekCurrency: String,
    snapshots: BalanceSnapshots,
) {
    val yuan = stringResource(R.string.balance_currency_symbol)
    val monetwlName = stringResource(R.string.quota_account_monetwl)
    val specs = mutableListOf<QuotaAccountSpec>()
    if (monetwl.configured) specs += QuotaAccountSpec(BalanceAccounts.MONETWL, monetwlName, yuan)
    val deepSeekBalance = deepSeek.balance.takeIf { deepSeek.configured }
    deepSeekBalance?.shownCurrency(deepSeekCurrency)?.entry?.let { currency ->
        specs += QuotaAccountSpec(
            key = BalanceAccounts.deepSeek(deepSeek.sourceId, currency.currency),
            name = stringResource(R.string.quota_account_deepseek, currency.currency),
            symbol = currencySymbol(currency.currency, yuan),
        )
    }
    if (specs.isEmpty()) return

    val keys = specs.map { it.key }
    val flow: Flow<List<List<BalanceSample>>> = remember(keys, snapshots) {
        combine(keys.map { snapshots.samples(it) }) { it.toList() }
    }
    val loaded by flow.collectAsState(initial = null)
    val samplesByAccount = loaded ?: return
    // 「现在」随快照变化而刷新；重新进入页面时也会重算，足够判断 6 小时的过期线。
    val now = remember(samplesByAccount) { Instant.now() }

    val accounts = specs.mapIndexedNotNull { index, spec ->
        val samples = samplesByAccount.getOrNull(index).orEmpty()
        analyzeQuota(samples, now)?.let { QuotaAccountUi(spec.key, spec.name, spec.symbol, samples, it) }
    }
    if (accounts.isEmpty()) return

    val configuration = LocalConfiguration.current
    val dates = remember(configuration) { QuotaDateFormats(Locale.getDefault(), ZoneId.systemDefault()) }

    SettingsSectionLabel(
        text = stringResource(R.string.quota_title),
        help = stringResource(R.string.quota_foot),
    )
    val alert = accounts.filter { it.analysis.status.alertRank > 0 }.maxByOrNull { it.analysis.status.alertRank }
    if (alert != null) {
        QuotaAlertBanner(alert, dates)
        Spacer(Modifier.height(12.dp))
    }
    SettingsCard {
        accounts.forEachIndexed { index, account ->
            if (index > 0) RowDivider(16.dp)
            QuotaAccountRow(account, dates)
        }
    }
    Spacer(Modifier.height(12.dp))
    QuotaTrendCard(accounts)
}

@Composable
private fun QuotaAccountRow(account: QuotaAccountUi, dates: QuotaDateFormats) {
    val analysis = account.analysis
    val money = { value: Double -> account.symbol + value.quotaMoney() }
    val base = analysis.base
    val used = analysis.used
    val pct = when {
        used == null -> stringResource(R.string.quota_used_unknown)
        // 还有余额就不显示「已用 100%」。
        else -> stringResource(R.string.quota_used_pct, usedPercent(analysis))
    }
    QuotaMeterRow(
        name = account.name,
        status = analysis.status,
        chip = analysis.status.chipText(),
        used = used?.toFloat(),
        big = money(analysis.left),
        unit = if (base != null) stringResource(R.string.quota_remaining_of, money(base)) else stringResource(R.string.quota_remaining),
        pct = pct,
        note = quotaNote(analysis, money, dates),
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

@Composable
private fun QuotaAlertBanner(account: QuotaAccountUi, dates: QuotaDateFormats) {
    val analysis = account.analysis
    val leftPercent = (100 - usedPercent(analysis)).coerceIn(0, 100)
    val daysLeft = analysis.daysLeft
    val title: String
    val text: String
    if (analysis.status == QuotaStatus.EMPTY) {
        title = stringResource(R.string.quota_banner_empty_title, account.name)
        text = stringResource(R.string.quota_banner_empty_text)
    } else if (analysis.byPace.alertRank > analysis.byLevel.alertRank && daysLeft != null) {
        // 余额占比还宽裕，但近期消耗快：单独点明，别让「还剩 85%」掩盖真正的风险。
        title = stringResource(R.string.quota_banner_fast_title, account.name)
        text = stringResource(R.string.quota_banner_fast_text, leftPercent, daysText(daysLeft))
    } else {
        title = stringResource(
            if (analysis.status == QuotaStatus.DANGER) R.string.quota_banner_danger_title else R.string.quota_banner_low_title,
            account.name,
        )
        text = if (daysLeft != null && daysLeft < QuotaThresholds.WARN_DAYS) {
            stringResource(R.string.quota_banner_text, leftPercent, daysText(daysLeft))
        } else {
            stringResource(R.string.quota_banner_text_level, leftPercent)
        }
    }
    QuotaBanner(analysis.status, title, text)
}

/** 一句话说明：只讲这个账户眼下最该知道的一件事，且永远带数字。 */
@Composable
private fun quotaNote(analysis: QuotaAnalysis, money: (Double) -> String, dates: QuotaDateFormats): String? {
    val perDay = analysis.perDay
    val daysLeft = analysis.daysLeft
    return when {
        analysis.status == QuotaStatus.EMPTY -> stringResource(R.string.quota_note_empty)
        analysis.stale -> {
            val hours = analysis.staleFor.toHours()
            if (hours >= 48) {
                stringResource(R.string.quota_note_stale_days, analysis.staleFor.toDays().toInt(), money(analysis.left))
            } else {
                stringResource(R.string.quota_note_stale_hours, hours.toInt(), money(analysis.left))
            }
        }
        analysis.status == QuotaStatus.BASE -> stringResource(R.string.quota_note_base)
        perDay == null -> stringResource(R.string.quota_note_no_trend)
        daysLeft == null -> stringResource(R.string.quota_note_no_spend)
        daysLeft > 60 -> stringResource(R.string.quota_note_long, money(perDay))
        else -> stringResource(
            R.string.quota_note_forecast,
            money(perDay),
            dates.day(analysis.last.toEpochMilli() + (daysLeft * DAY_MILLIS).toLong()),
            daysText(daysLeft),
        )
    }
}

/** 已用百分比：四舍五入，但余额没用完时封顶 99，避免「已用 100%」与「还剩 ¥0.30」同时出现。 */
private fun usedPercent(analysis: QuotaAnalysis): Int {
    val used = analysis.used ?: return 0
    val rounded = (used * 100).roundToInt().coerceIn(0, 100)
    return if (analysis.left > 0) minOf(rounded, 99) else rounded
}

/** 天数：不到 10 天保留一位小数，之后取整。 */
private fun daysText(days: Double): String =
    if (days < 10) String.format(Locale.getDefault(), "%.1f", days) else days.roundToInt().toString()
