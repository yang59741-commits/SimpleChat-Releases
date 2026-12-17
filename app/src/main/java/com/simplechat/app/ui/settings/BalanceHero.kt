package com.simplechat.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.balance.BalanceError
import com.simplechat.app.balance.BalanceUiState
import com.simplechat.app.balance.DeepSeekBalance
import com.simplechat.app.balance.DeepSeekCurrencyBalance
import com.simplechat.app.balance.MonetwlBalance
import com.simplechat.app.balance.currencySymbol
import com.simplechat.app.balance.isCny
import com.simplechat.app.balance.shownCurrency
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.PillShape
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.TabularNumbers
import com.simplechat.app.ui.theme.ThemeMode
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant

/**
 * 余额页顶部「总览英雄卡」要展示的合计数据。
 *
 * 只把**人民币**余额相加：Monetwl 的 `yuan` 与 DeepSeek 的 CNY 币种。DeepSeek 只取用户选定的
 * 那一种币种（见 [shownCurrency]）；选到 USD 等非人民币时，不折算、不计入合计，记在 [excluded]
 * 里由界面提示，避免给出一个并不成立的总数。
 */
internal data class BalanceHeroTotals(
    val monetwl: BigDecimal?,
    val deepSeekCny: BigDecimal?,
    /** DeepSeek 展示的是非人民币币种（如 USD）时，芯片里显示的那一条；展示人民币时为 null。 */
    val deepSeekOther: DeepSeekCurrencyBalance?,
    /** 未计入合计的币种代码。 */
    val excluded: List<String>,
) {
    val total: BigDecimal? = listOfNotNull(monetwl, deepSeekCny).takeIf { it.isNotEmpty() }
        ?.fold(BigDecimal.ZERO, BigDecimal::add)

    /** Monetwl 在合计中的占比；仅当两边都有数据且合计为正时才有意义。 */
    val monetwlShare: Float? = if (monetwl != null && deepSeekCny != null && total != null && total.signum() > 0) {
        monetwl.divide(total, 4, RoundingMode.HALF_UP).toFloat().coerceIn(0f, 1f)
    } else null
}

/** [deepSeekCurrency] 是想展示的 DeepSeek 币种代码（`CNY` / `USD`），账户里没有时退而展示另一种。 */
internal fun balanceHeroTotals(
    monetwl: BalanceUiState<MonetwlBalance>,
    deepSeek: BalanceUiState<DeepSeekBalance>,
    deepSeekCurrency: String,
): BalanceHeroTotals {
    val shown = deepSeek.balance.takeIf { deepSeek.configured }?.shownCurrency(deepSeekCurrency)?.entry
    val cny = shown?.takeIf { isCny(it.currency) }
    val other = shown?.takeIf { cny == null }
    return BalanceHeroTotals(
        monetwl = monetwl.balance.takeIf { monetwl.configured }?.yuan,
        deepSeekCny = cny?.total,
        deepSeekOther = other,
        excluded = listOfNotNull(other?.currency?.uppercase()),
    )
}

internal fun BigDecimal.money(): String = setScale(2, RoundingMode.HALF_UP).toPlainString()

private val HeroInk = Color(0xFFFFF4E1)

@Composable
internal fun BalanceHeroCard(
    monetwl: BalanceUiState<MonetwlBalance>,
    deepSeek: BalanceUiState<DeepSeekBalance>,
    deepSeekCurrency: String,
    refreshEnabled: Boolean,
    onRefresh: () -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    val dark = LocalIsDarkTheme.current
    val heroPaper = primary.copy(alpha = if (dark) 0.22f else 0.18f)
        .compositeOver(if (dark) Color(0xFF332821) else Color(0xFF382C25))
    val heroSub = if (dark) Color(0xFFEAD6BF) else Color(0xFFECDBC4)
    val heroLine = if (dark) Color(0xFFF7D8AA) else Color(0xFFF6CC9B)

    val totals = balanceHeroTotals(monetwl, deepSeek, deepSeekCurrency)
    val configured = monetwl.configured || deepSeek.configured
    val refreshing = monetwl.refreshing || deepSeek.refreshing
    val failed = !refreshing && (monetwl.error != null || deepSeek.error != null)
    val checkedAt = listOfNotNull(
        monetwl.checkedAt.takeIf { monetwl.configured && monetwl.balance != null },
        deepSeek.checkedAt.takeIf { deepSeek.configured && deepSeek.balance != null },
    ).maxOrNull()

    Column(
        Modifier.guideAnchor(GuideTarget.BalanceOverview).fillMaxWidth()
            .hardShadow(SketchShapes.Card)
            .crayonBorder(SketchShapes.Card, color = heroLine.copy(alpha = 0.82f), width = 1.6.dp)
            .clip(SketchShapes.Card)
            .paper(heroPaper)
            .padding(start = 20.dp, top = 12.dp, end = 12.dp, bottom = 18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (totals.total == null && totals.deepSeekOther != null) stringResource(R.string.balance_foreign_title, totals.deepSeekOther.currency) else stringResource(R.string.balance_hero_title),
                style = MaterialTheme.typography.labelMedium,
                color = heroSub,
                modifier = Modifier.weight(1f).padding(top = 8.dp),
            )
            HeroRefreshButton(
                refreshing = refreshing,
                enabled = refreshEnabled && configured && !refreshing,
                onClick = onRefresh,
            )
        }
        Column(Modifier.padding(end = 8.dp)) {
            HeroAmount((totals.total ?: totals.deepSeekOther?.total)?.money(),
                if (totals.total == null && totals.deepSeekOther != null) currencySymbol(totals.deepSeekOther.currency, "").trim() else stringResource(R.string.balance_currency_symbol))
            Spacer(Modifier.height(14.dp))
            HeroFooter(
                badge = stringResource(heroBadge(monetwl, deepSeek, configured, refreshing)),
                time = checkedAt?.let { balanceTime(it) },
                alert = failed,
            )
            Spacer(Modifier.height(12.dp))
            totals.monetwlShare?.let { HeroShareBar(it.coerceIn(0.02f, 0.98f)) }
            Spacer(Modifier.height(if (totals.monetwlShare != null) 14.dp else 2.dp))
            val yuan = stringResource(R.string.balance_currency_symbol)
            HeroChips(
                monetwl = totals.monetwl?.let { "$yuan ${it.money()}" },
                deepSeek = when {
                    totals.deepSeekCny != null -> "$yuan ${totals.deepSeekCny.money()}"
                    totals.deepSeekOther != null ->
                        "${currencySymbol(totals.deepSeekOther.currency, yuan).trim()} ${totals.deepSeekOther.total.money()}"
                    else -> null
                },
                monetwlDot = HeroInk,
                deepSeekDot = heroLine,
            )
            val note = when {
                totals.total == null && refreshing -> stringResource(R.string.balance_loading)
                !configured -> stringResource(R.string.balance_hero_empty)
                totals.total == null && failed -> stringResource(R.string.balance_hero_error)
                totals.total == null && deepSeek.balance == null && monetwl.balance == null -> stringResource(R.string.balance_not_checked)
                failed -> stringResource(R.string.balance_hero_stale)
                else -> null
            }
            if (note != null) {
                Spacer(Modifier.height(12.dp))
                Text(note, style = MaterialTheme.typography.bodySmall, color = heroSub)
            }
            if (totals.excluded.isNotEmpty() && totals.total != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.balance_hero_excluded, totals.excluded.joinToString(" / ")),
                    style = MaterialTheme.typography.bodySmall,
                    color = heroSub,
                )
            }
        }
    }
}

private fun heroBadge(
    monetwl: BalanceUiState<MonetwlBalance>,
    deepSeek: BalanceUiState<DeepSeekBalance>,
    configured: Boolean,
    refreshing: Boolean,
): Int = when {
    refreshing -> R.string.balance_badge_refreshing
    monetwl.error == BalanceError.AUTH || deepSeek.error == BalanceError.AUTH -> R.string.balance_badge_auth
    monetwl.error != null || deepSeek.error != null -> R.string.balance_badge_stale
    monetwl.balance != null || deepSeek.balance != null -> R.string.balance_badge_connected
    configured -> R.string.balance_badge_pending
    else -> R.string.balance_badge_unconfigured
}

@Composable
private fun HeroRefreshButton(refreshing: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val label = stringResource(if (refreshing) R.string.balance_refreshing else R.string.balance_refresh)
    // 视觉圆钮 36dp，点击区保持 48dp。
    Box(
        Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = label }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(36.dp).background(Color(0x30150F0D), CircleShape)
                .border(1.dp, HeroInk.copy(alpha = if (enabled || refreshing) 0.64f else 0.32f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (refreshing) {
                CircularProgressIndicator(Modifier.size(16.dp), color = HeroInk, strokeWidth = 2.dp)
            } else {
                Icon(
                    AppIcons.Refresh, contentDescription = null, modifier = Modifier.size(18.dp),
                    tint = HeroInk.copy(alpha = if (enabled) 1f else 0.55f),
                )
            }
        }
    }
}

@Composable
private fun HeroAmount(amount: String?, symbol: String) {
    Text(
        text = buildAnnotatedString {
            if (amount != null) {
                withStyle(SpanStyle(fontSize = 22.sp, fontWeight = FontWeight.Normal, color = HeroInk.copy(alpha = 0.88f))) {
                    append(symbol)
                    append(" ")
                }
                append(amount)
            } else {
                append(stringResource(R.string.balance_no_amount))
            }
        },
        style = MaterialTheme.typography.headlineLarge.merge(TabularNumbers).copy(
            fontSize = 44.sp,
            lineHeight = 52.sp,
            fontWeight = FontWeight.SemiBold,
        ),
        color = HeroInk,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun HeroShareBar(monetwlShare: Float) {
    Row(
        Modifier.fillMaxWidth().height(8.dp).clip(PillShape).background(Color.White.copy(alpha = 0.18f)),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(Modifier.weight(monetwlShare).fillMaxHeight().background(Color.White, PillShape))
        Box(Modifier.weight(1f - monetwlShare).fillMaxHeight().background(Color.White.copy(alpha = 0.55f), PillShape))
    }
}

@Composable
private fun HeroChips(monetwl: String?, deepSeek: String?, monetwlDot: Color, deepSeekDot: Color) {
    // 两个金额都已带好币种符号（Monetwl 恒为人民币，DeepSeek 按所选币种）。
    val dash = stringResource(R.string.balance_no_amount)
    val first: @Composable (Modifier) -> Unit = { m ->
        HeroChip(stringResource(R.string.balance_hero_monetwl), monetwl ?: dash, monetwlDot, m)
    }
    val second: @Composable (Modifier) -> Unit = { m ->
        HeroChip(stringResource(R.string.balance_hero_deepseek), deepSeek ?: dash, deepSeekDot, m)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 260.dp || LocalDensity.current.fontScale > 1.3f) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                first(Modifier.fillMaxWidth())
                second(Modifier.fillMaxWidth())
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                first(Modifier.weight(1f))
                second(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun HeroChip(name: String, value: String, dot: Color, modifier: Modifier) {
    Column(
        modifier.background(HeroInk.copy(alpha = 0.10f), SketchShapes.Small)
            .border(1.dp, HeroInk.copy(alpha = 0.22f), SketchShapes.Small)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(7.dp).background(dot, CircleShape))
            Text(name, style = MaterialTheme.typography.labelSmall, color = HeroInk)
        }
        Text(
            value,
            style = MaterialTheme.typography.titleMedium.merge(TabularNumbers).copy(fontWeight = FontWeight.SemiBold),
            color = HeroInk,
        )
    }
}

@Composable
private fun HeroFooter(badge: String, time: String?, alert: Boolean) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val pill: @Composable () -> Unit = {
            Row(
                Modifier.clip(PillShape).background(Color.White.copy(alpha = if (alert) 0.3f else 0.18f)).padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (alert) Icon(AppIcons.Info, null, Modifier.size(13.dp), tint = HeroInk)
                else Box(Modifier.size(5.dp).background(HeroInk, CircleShape))
                Text(badge, style = MaterialTheme.typography.labelSmall, color = HeroInk)
            }
        }
        val stamp: @Composable (Modifier) -> Unit = { m ->
            Text(
                time ?: stringResource(R.string.balance_hero_never),
                modifier = m,
                style = MaterialTheme.typography.labelSmall.merge(TabularNumbers),
                color = HeroInk.copy(alpha = 0.9f),
            )
        }
        if (maxWidth < 240.dp || LocalDensity.current.fontScale > 1.25f) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { pill(); stamp(Modifier) }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pill()
                stamp(Modifier.weight(1f))
            }
        }
    }
}

@Preview(name = "Balance and quota · day", locale = "zh-CN", widthDp = 390)
@Composable
private fun BalanceDayPreview() = BalancePreview(ThemeMode.LIGHT)

@Preview(name = "Balance and quota · night", locale = "zh-CN", widthDp = 390)
@Composable
private fun BalanceNightPreview() = BalancePreview(ThemeMode.DARK)

@Composable
private fun BalancePreview(mode: ThemeMode) {
    val asOf = Instant.parse("2026-11-29T01:28:00Z")
    SimpleChatTheme(themeMode = mode) {
        Column(Modifier.fillMaxWidth().paper().padding(16.dp)) {
            BalanceHeroCard(
                monetwl = BalanceUiState(
                    configured = true,
                    balance = MonetwlBalance(BigDecimal("6240"), BigDecimal("62.40"), asOf),
                    checkedAt = asOf,
                ),
                deepSeek = BalanceUiState(
                    configured = true,
                    balance = DeepSeekBalance(true, listOf(
                        DeepSeekCurrencyBalance("CNY", BigDecimal("26.00"), BigDecimal("6.00"), BigDecimal("20.00")),
                    )),
                    checkedAt = asOf,
                ),
                deepSeekCurrency = "CNY",
                refreshEnabled = true,
                onRefresh = {},
            )
            SettingsSectionLabel(stringResource(R.string.quota_title))
            QuotaBanner(
                status = com.simplechat.app.balance.QuotaStatus.WARN,
                title = stringResource(R.string.quota_banner_low_title, "Monetwl"),
                text = stringResource(R.string.quota_banner_text_level, 26),
            )
        }
    }
}
