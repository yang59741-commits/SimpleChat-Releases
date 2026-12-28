package com.simplechat.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.balance.BalanceController
import com.simplechat.app.balance.BalanceError
import com.simplechat.app.balance.BalanceMonitor
import com.simplechat.app.balance.BalanceSnapshots
import com.simplechat.app.balance.BalanceUiState
import com.simplechat.app.balance.DeepSeekBalance
import com.simplechat.app.balance.DeepSeekBalanceOption
import com.simplechat.app.balance.DeepSeekCurrencyMode
import com.simplechat.app.balance.MonetwlBalance
import com.simplechat.app.balance.currencySymbol
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.PillShape
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.launch

@Composable
internal fun BalancePage(
    controller: BalanceController,
    deepSeek: BalanceMonitor<DeepSeekBalance>,
    snapshots: BalanceSnapshots,
    currencyMode: DeepSeekCurrencyMode,
    onCurrencyModeChange: (DeepSeekCurrencyMode) -> Unit,
    onConfigureDeepSeek: () -> Unit,
    database: com.simplechat.app.db.AppDatabase? = null,
    tokenLedgerStore: com.simplechat.app.balance.TokenLedgerStore? = null,
    deepSeekBalanceOptions: List<DeepSeekBalanceOption> = emptyList(),
    onDeepSeekBalanceShared: (String, String, Boolean) -> Unit = { _, _, _ -> },
) {
    var ledgerRefresh by remember { mutableIntStateOf(0) }
    val state by controller.state.collectAsState()
    val deepSeekState by deepSeek.state.collectAsState()
    val deepSeekCurrency = currencyMode.resolvedCode()
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var editing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(false) }
    var dialogError by remember { mutableStateOf<BalanceError?>(null) }
    val busy = state.saving || pending

    Spacer(Modifier.height(24.dp))
    BalanceHeroCard(
        monetwl = state,
        deepSeek = deepSeekState,
        deepSeekCurrency = deepSeekCurrency,
        refreshEnabled = !busy,
        onRefresh = {
            ledgerRefresh++
            scope.launch { deepSeek.refresh() }
            scope.launch { controller.refresh() }
        },
    )

    QuotaSection(monetwl = state, deepSeek = deepSeekState, deepSeekCurrency = deepSeekCurrency, snapshots = snapshots)

    if (database != null && tokenLedgerStore != null) {
        TokenLedgerSection(database = database, ledgerStore = tokenLedgerStore, refresh = ledgerRefresh)
    }

    SettingsSectionLabel(
        text = stringResource(R.string.balance_accounts),
        help = stringResource(R.string.balance_account_note),
    )
    SettingsCard {
        DeepSeekAccountSection(state = deepSeekState, currency = deepSeekCurrency, onConfigure = onConfigureDeepSeek)
        for (option in deepSeekBalanceOptions) {
            RowDivider(20.dp)
            SettingsSwitchRow(
                label = stringResource(R.string.balance_deepseek_shared, option.name),
                hint = stringResource(R.string.balance_deepseek_shared_hint),
                collapseLongHint = false,
                checked = option.shared,
                onCheckedChange = { shared -> onDeepSeekBalanceShared(option.currentId, option.otherId, shared) },
            )
        }
        RowDivider(20.dp)
        MonetwlAccountSection(state)
    }

    SettingsSectionLabel(
        text = stringResource(R.string.balance_currency_section),
        help = stringResource(R.string.balance_currency_note),
    )
    SettingsCard {
        DeepSeekCurrencyRow(mode = currencyMode, resolved = deepSeekCurrency, onChange = onCurrencyModeChange)
    }

    SettingsSectionLabel(stringResource(R.string.balance_updates))
    SettingsCard {
        SettingsSwitchRow(
            label = stringResource(R.string.balance_auto_refresh),
            checked = state.autoRefresh,
            enabled = !busy,
            hint = stringResource(R.string.balance_auto_refresh_note),
            onCheckedChange = { enabled ->
                if (!busy) {
                    pending = true
                    scope.launch {
                        try { controller.setAutoRefresh(enabled) } finally { pending = false }
                    }
                }
            },
        )
    }

    SettingsSectionLabel(
        text = stringResource(R.string.balance_token),
        help = stringResource(R.string.balance_token_note),
    )
    SettingsCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(AppIcons.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(21.dp))
            Text(
                stringResource(if (state.configured) R.string.balance_token_configured else R.string.balance_token_missing),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        RowDivider(16.dp)
        BalanceAction(
            stringResource(if (state.configured) R.string.balance_replace_token else R.string.balance_add_token),
            enabled = !busy,
            icon = AppIcons.Key,
        ) { dialogError = null; editing = true }
        if (state.configured) {
            RowDivider(16.dp)
            BalanceAction(stringResource(R.string.balance_remove_token), enabled = !busy, destructive = true) {
                dialogError = null
                removing = true
            }
        }
        RowDivider(16.dp)
        BalanceAction(stringResource(R.string.balance_open_keys), icon = AppIcons.Globe) {
            runCatching { uriHandler.openUri("https://monetwl.com/app/keys") }
        }
        RowDivider(16.dp)
        BalanceAction(stringResource(R.string.balance_open_docs), icon = AppIcons.Info) {
            runCatching { uriHandler.openUri("https://monetwl.com/app/docs#balance") }
        }
    }
    Spacer(Modifier.height(24.dp))

    if (editing || removing) {
        BalanceTokenDialog(
            removing = removing,
            saving = busy,
            error = dialogError,
            onDismiss = { if (!busy) { editing = false; removing = false } },
            onConfirm = { token ->
                if (!busy) {
                    pending = true
                    dialogError = null
                    scope.launch {
                        try {
                            val success = if (removing) controller.removeToken() else controller.saveToken(token)
                            if (success) {
                                editing = false
                                removing = false
                            } else {
                                dialogError = controller.state.value.error ?: BalanceError.STORAGE
                            }
                        } finally { pending = false }
                    }
                }
            },
        )
    }
}

/** 设置首页的「余额」入口行：与 API 配置 / 模型与密钥 / 网络连接同卡同款，右侧只放合计。 */
@Composable
internal fun BalanceNavRow(
    state: BalanceUiState<MonetwlBalance>,
    deepSeek: BalanceUiState<DeepSeekBalance>,
    deepSeekCurrency: String,
    onClick: () -> Unit,
) {
    val totals = balanceHeroTotals(state, deepSeek, deepSeekCurrency)
    val total = totals.total
    val value = when {
        total != null -> stringResource(
            R.string.balance_currency_amount,
            stringResource(R.string.balance_currency_symbol),
            total.money(),
        )
        totals.deepSeekOther != null -> stringResource(R.string.balance_currency_amount, currencySymbol(totals.deepSeekOther.currency, "").trim(), totals.deepSeekOther.total.money())
        state.configured || deepSeek.configured -> stringResource(R.string.balance_no_amount)
        else -> stringResource(R.string.balance_badge_unconfigured)
    }
    SettingsNavRow(
        icon = AppIcons.Wallet,
        label = stringResource(R.string.settings_balance),
        value = value,
        onClick = onClick,
    )
}

@Composable
internal fun BalanceAction(
    label: String,
    enabled: Boolean = true,
    destructive: Boolean = false,
    icon: ImageVector? = null,
    loading: Boolean = false,
    emphasized: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val tint = when {
        !enabled -> colors.placeholder
        destructive -> colors.danger
        else -> MaterialTheme.colorScheme.primary
    }
    Row(
        Modifier.fillMaxWidth().clip(PillShape)
            .background(if (emphasized) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f) else Color.Transparent)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (loading) CircularProgressIndicator(Modifier.size(18.dp), color = MaterialTheme.colorScheme.primary, strokeWidth = 2.dp)
        else if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = tint)
        Text(label, style = MaterialTheme.typography.titleSmall, color = tint, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun BalanceTokenDialog(
    removing: Boolean,
    saving: Boolean,
    error: BalanceError?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val colors = LocalChatColors.current
    // The existing token is never read; a replacement starts with an empty field.
    var token by remember { mutableStateOf("") }
    JournalDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(if (removing) R.string.balance_remove_title else R.string.balance_token), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(stringResource(if (removing) R.string.balance_remove_note else R.string.balance_token_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!removing) {
                BasicTextField(
                    value = token,
                    onValueChange = { token = it },
                    readOnly = saving,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().clip(PillShape).background(colors.fieldBackground)
                        .heightIn(min = 48.dp).padding(16.dp),
                    decorationBox = { inner ->
                        Box {
                            if (token.isEmpty()) Text(stringResource(R.string.balance_token_placeholder), style = MaterialTheme.typography.bodyMedium, color = colors.placeholder)
                            inner()
                        }
                    },
                )
            }
            if (error != null) Text(balanceErrorText(error), style = MaterialTheme.typography.bodySmall, color = colors.dangerText)
            BalanceAction(
                stringResource(if (saving) R.string.balance_saving else if (removing) R.string.balance_remove_token else R.string.balance_save_token),
                enabled = !saving && (removing || token.isNotBlank()),
                destructive = removing,
                loading = saving,
            ) { onConfirm(token) }
            BalanceAction(stringResource(R.string.balance_cancel), enabled = !saving, onClick = onDismiss)
        }
    }
}
