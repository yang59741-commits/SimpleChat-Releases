package com.simplechat.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.balance.BalanceError
import com.simplechat.app.balance.BalanceUiState
import com.simplechat.app.balance.DeepSeekBalance
import com.simplechat.app.balance.DeepSeekCurrencyMode
import com.simplechat.app.balance.MonetwlBalance
import com.simplechat.app.balance.QuotaStatus
import com.simplechat.app.balance.isCny
import com.simplechat.app.balance.shownCurrency
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.PillShape
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.TabularNumbers
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** 账户明细里的 Monetwl 区块：金额、精确值与 credits、状态。刷新入口统一放在顶部英雄卡。 */
@Composable
internal fun MonetwlAccountSection(state: BalanceUiState<MonetwlBalance>) {
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BalanceHeading(stringResource(R.string.balance_account), state)
        BalanceAmount(monetwlAmount(state), fontSize = 28.sp)
        BalanceStatus(state)
        val balance = state.balance.takeIf { state.configured }
        if (balance != null) {
            RowDivider(0.dp)
            BalanceDetails(
                stringResource(R.string.balance_exact_yuan) to balance.yuan.toPlainString(),
                stringResource(R.string.balance_credits) to balance.credits.toPlainString(),
            )
            Text(
                stringResource(R.string.balance_source_time, balanceTime(balance.updatedAt)),
                style = MaterialTheme.typography.labelSmall.merge(TabularNumbers),
                color = LocalChatColors.current.processText,
            )
        }
    }
}

/** 想展示的 DeepSeek 币种代码；[DeepSeekCurrencyMode.AUTO] 时按界面当前生效的语言定。 */
@Composable
internal fun DeepSeekCurrencyMode.resolvedCode(): String =
    preferredCode(LocalConfiguration.current.locales[0].language)

/** 「显示币种」选择行：与「语言」「外观」同一个手势，点开弹单选菜单。 */
@Composable
internal fun DeepSeekCurrencyRow(
    mode: DeepSeekCurrencyMode,
    resolved: String,
    onChange: (DeepSeekCurrencyMode) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val autoValue = stringResource(
        R.string.balance_currency_auto_value,
        stringResource(if (isCny(resolved)) R.string.balance_currency_short_cny else R.string.balance_currency_short_usd),
    )
    val labels = listOf(
        DeepSeekCurrencyMode.AUTO to stringResource(R.string.balance_currency_auto),
        DeepSeekCurrencyMode.CNY to stringResource(R.string.balance_currency_cny),
        DeepSeekCurrencyMode.USD to stringResource(R.string.balance_currency_usd),
    )
    Box {
        SettingsNavRow(
            icon = null,
            label = stringResource(R.string.balance_currency_label),
            value = if (mode == DeepSeekCurrencyMode.AUTO) autoValue else labels.first { it.first == mode }.second,
            onClick = { open = true },
        )
        AppMenu(expanded = open, onDismissRequest = { open = false }) {
            labels.forEach { (option, label) ->
                AppMenuItem(
                    label = label,
                    selected = option == mode,
                    onClick = {
                        open = false
                        onChange(option)
                    },
                )
            }
        }
    }
}

@Composable
internal fun DeepSeekAccountSection(
    state: BalanceUiState<DeepSeekBalance>,
    currency: String,
    onConfigure: () -> Unit,
) {
    val balance = state.balance.takeIf { state.configured }
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BalanceHeading(stringResource(R.string.balance_deepseek_account), state)
        state.sourceName?.takeIf { it.isNotBlank() }?.let { name ->
            BalanceDetail(stringResource(R.string.balance_deepseek_connection), name)
        }
        if (balance != null) {
            Text(
                stringResource(
                    if (balance.available) R.string.balance_deepseek_available
                    else R.string.balance_deepseek_unavailable,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = if (balance.available) LocalChatColors.current.processText else LocalChatColors.current.warning,
            )
            if (balance.balances.isEmpty()) {
                Text(
                    stringResource(R.string.balance_deepseek_no_currencies),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalChatColors.current.processText,
                )
            }
            // 官方可能同时返回人民币与美元两条；只展示选中的那一种，不做汇率折算。
            balance.shownCurrency(currency)?.let { shown ->
                val entry = shown.entry
                RowDivider(0.dp)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.balance_deepseek_total),
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalChatColors.current.processText,
                    )
                    BalanceAmount(entry.total.toPlainString(), entry.currency, fontSize = 28.sp)
                    BalanceDetails(
                        stringResource(R.string.balance_deepseek_topped_up) to entry.toppedUp.toPlainString(),
                        stringResource(R.string.balance_deepseek_granted) to entry.granted.toPlainString(),
                    )
                    if (shown.fellBack) {
                        Text(
                            stringResource(R.string.balance_currency_fallback, currency.uppercase(), entry.currency.uppercase()),
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalChatColors.current.processText,
                        )
                    }
                }
            }
        }
        BalanceStatus(state, isDeepSeek = true)
        if (!state.configured || state.error == BalanceError.AUTH || state.error == BalanceError.INVALID_TOKEN) {
            BalanceAction(
                label = stringResource(R.string.balance_deepseek_configure),
                icon = AppIcons.Key,
                emphasized = !state.configured,
                onClick = onConfigure,
            )
        }
    }
}

@Composable
private fun BalanceHeading(title: String, state: BalanceUiState<*>) {
    val colors = LocalChatColors.current
    val failure = state.error.takeUnless { state.refreshing }
    val label = when {
        state.refreshing -> R.string.balance_badge_refreshing
        failure == BalanceError.AUTH -> R.string.balance_badge_auth
        failure != null -> R.string.balance_badge_stale
        state.balance != null -> R.string.balance_badge_connected
        state.configured -> R.string.balance_badge_pending
        else -> R.string.balance_badge_unconfigured
    }
    val tint = when {
        failure == BalanceError.AUTH -> colors.danger
        failure != null -> colors.warning
        state.configured -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val ink = when {
        failure == BalanceError.AUTH -> colors.dangerText
        failure != null -> colors.warningText
        else -> MaterialTheme.colorScheme.onSurface
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val badge: @Composable () -> Unit = {
            Row(
                Modifier.clip(PillShape).background(tint.copy(alpha = 0.09f)).padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                when (failure) {
                    null -> Box(Modifier.size(5.dp).background(tint, CircleShape))
                    BalanceError.AUTH -> QuotaStatusIcon(QuotaStatus.DANGER, tint)
                    else -> QuotaStatusIcon(QuotaStatus.WARN, tint)
                }
                Text(stringResource(label), style = MaterialTheme.typography.labelSmall, color = ink)
            }
        }
        val titleStyle = MaterialTheme.typography.labelMedium
        if (maxWidth < 240.dp || LocalDensity.current.fontScale > 1.25f) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = titleStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                badge()
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = titleStyle, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                badge()
            }
        }
    }
}

private fun monetwlAmount(state: BalanceUiState<MonetwlBalance>): String? =
    state.balance?.takeIf { state.configured }?.yuan?.setScale(2, RoundingMode.HALF_UP)?.toPlainString()

@Composable
private fun BalanceAmount(
    amount: String?,
    currency: String = stringResource(R.string.balance_currency_symbol),
    fontSize: TextUnit = 36.sp,
) {
    Text(
        text = buildAnnotatedString {
            if (amount != null) {
                withStyle(SpanStyle(color = LocalChatColors.current.processText, fontSize = fontSize * 0.55f)) {
                    append(currency)
                    append(" ")
                }
                append(amount)
            } else append(stringResource(R.string.balance_no_amount))
        },
        style = MaterialTheme.typography.headlineLarge.merge(TabularNumbers).copy(
            fontSize = fontSize,
            lineHeight = fontSize * 1.22f,
            fontWeight = FontWeight.Medium,
        ),
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
        softWrap = true,
    )
}

@Composable
private fun BalanceStatus(state: BalanceUiState<*>, isDeepSeek: Boolean = false) {
    val colors = LocalChatColors.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val status = when {
            state.refreshing -> when {
                state.balance == null -> stringResource(R.string.balance_loading)
                state.error != null -> stringResource(R.string.balance_refreshing)
                else -> null
            }
            state.error != null -> balanceErrorText(state.error, isDeepSeek)
            !state.configured -> stringResource(
                if (isDeepSeek) R.string.balance_deepseek_unconfigured else R.string.balance_unconfigured,
            )
            state.balance == null -> stringResource(R.string.balance_not_checked)
            else -> null
        }
        if (status != null) {
            val ink = when {
                state.refreshing -> MaterialTheme.colorScheme.onSurfaceVariant
                state.error == BalanceError.AUTH || state.error == BalanceError.INVALID_TOKEN -> colors.dangerText
                state.error != null -> colors.warningText
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Text(status, style = MaterialTheme.typography.bodySmall, color = ink)
        }
        if (state.configured && state.balance != null) {
            val timestamp = state.checkedAt
            Text(
                if (timestamp != null) stringResource(R.string.balance_last_success, balanceTime(timestamp))
                else stringResource(R.string.balance_success_time_unknown),
                style = MaterialTheme.typography.labelSmall.merge(TabularNumbers),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.error != null && !state.refreshing) {
                Text(
                    stringResource(R.string.balance_retained),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun BalanceDetails(first: Pair<String, String>, second: Pair<String, String>) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 280.dp && LocalDensity.current.fontScale <= 1.25f) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                BalanceDetail(first.first, first.second, Modifier.weight(1f))
                BalanceDetail(second.first, second.second, Modifier.weight(1f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                BalanceDetail(first.first, first.second)
                BalanceDetail(second.first, second.second)
            }
        }
    }
}

@Composable
private fun BalanceDetail(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = LocalChatColors.current.processText)
        Text(value, style = MaterialTheme.typography.bodyMedium.merge(TabularNumbers), color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
internal fun balanceTime(value: Instant): String {
    val locale = LocalConfiguration.current.locales[0]
    return remember(value, locale) {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withLocale(locale)
            .withZone(ZoneId.systemDefault()).format(value)
    }
}

@Composable
internal fun balanceErrorText(error: BalanceError, isDeepSeek: Boolean = false): String = stringResource(
    when (error) {
        BalanceError.INVALID_TOKEN -> if (isDeepSeek) R.string.balance_deepseek_error_auth else R.string.balance_error_invalid_token
        BalanceError.AUTH -> if (isDeepSeek) R.string.balance_deepseek_error_auth else R.string.balance_error_auth
        BalanceError.RATE_LIMIT -> R.string.balance_error_rate_limit
        BalanceError.NETWORK -> R.string.balance_error_network
        BalanceError.SERVICE -> if (isDeepSeek) R.string.balance_deepseek_error_service else R.string.balance_error_service
        BalanceError.INVALID_RESPONSE -> R.string.balance_error_response
        BalanceError.STORAGE -> if (isDeepSeek) R.string.balance_deepseek_error_storage else R.string.balance_error_storage
    },
)
