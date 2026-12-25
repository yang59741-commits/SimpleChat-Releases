package com.simplechat.app.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.data.GatewayKeyEntry
import com.simplechat.app.data.GatewayKeyStrategy
import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.Res
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.GatewayHttpException
import com.simplechat.app.net.GatewayKeyHealthStatus
import com.simplechat.app.net.GatewayKeyPool
import com.simplechat.app.net.GatewayKeyRuntimeHealth
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppSwitch
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.theme.CrayonMossDark
import com.simplechat.app.ui.theme.CrayonMossLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@StringRes
internal fun GatewayKeyStrategy.labelRes(): Int = when (this) {
    GatewayKeyStrategy.PRIORITY_FAILOVER -> R.string.api_keys_strategy_priority
    GatewayKeyStrategy.STICKY_FAILOVER -> R.string.api_keys_strategy_sticky
    GatewayKeyStrategy.ROUND_ROBIN -> R.string.api_keys_strategy_round_robin
}

@StringRes
internal fun GatewayKeyStrategy.shortLabelRes(): Int = when (this) {
    GatewayKeyStrategy.PRIORITY_FAILOVER -> R.string.api_keys_strategy_priority_short
    GatewayKeyStrategy.STICKY_FAILOVER -> R.string.api_keys_strategy_sticky_short
    GatewayKeyStrategy.ROUND_ROBIN -> R.string.api_keys_strategy_round_robin_short
}

@StringRes
internal fun GatewayKeyStrategy.descRes(): Int = when (this) {
    GatewayKeyStrategy.PRIORITY_FAILOVER -> R.string.api_keys_strategy_priority_desc
    GatewayKeyStrategy.STICKY_FAILOVER -> R.string.api_keys_strategy_sticky_desc
    GatewayKeyStrategy.ROUND_ROBIN -> R.string.api_keys_strategy_round_robin_desc
}

@Composable
internal fun formatCooldownRemaining(remainingMs: Long): String {
    val totalSec = ((remainingMs + 999L) / 1000L).coerceAtLeast(1L)
    return when {
        totalSec >= 3600L -> stringResource(
            R.string.api_keys_countdown_hour_min,
            (totalSec / 3600L).toInt(),
            ((totalSec % 3600L) / 60L).toInt(),
        )
        totalSec >= 60L -> stringResource(
            R.string.api_keys_countdown_min_sec,
            (totalSec / 60L).toInt(),
            (totalSec % 60L).toInt(),
        )
        else -> stringResource(R.string.api_keys_countdown_sec, totalSec.toInt())
    }
}

private data class SingleKeyTestResult(
    val ok: Boolean,
    val message: String,
)

private sealed interface KeyEditorTarget {
    data object New : KeyEditorTarget
    data class Edit(val entry: GatewayKeyEntry) : KeyEditorTarget
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ApiKeysPage(
    stored: StoredSettings,
    provider: ProviderKind,
    chatApi: ChatApi,
    gatewayKeyPool: GatewayKeyPool,
    onUpdateKeys: (profileId: String, keys: List<GatewayKeyEntry>, strategy: GatewayKeyStrategy?) -> Unit,
    onStrategyChange: (profileId: String, strategy: GatewayKeyStrategy) -> Unit,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val activeProfile = stored.activeProfile
    val profileId = activeProfile?.id ?: stored.activeProfileId
    val gatewayName = activeProfile?.name?.ifBlank { provider.displayName } ?: provider.displayName
    val baseUrl = stored.baseUrl.ifBlank { provider.defaultBaseUrl }
    val keys = remember(activeProfile, stored.apiKey) {
        activeProfile?.effectiveKeys ?: stored.apiKey.trim().takeIf { it.isNotEmpty() }?.let {
            listOf(GatewayKeyEntry(id = ProviderProfile.LEGACY_KEY_ID, key = it))
        }.orEmpty()
    }
    val strategy = activeProfile?.keyStrategy ?: GatewayKeyStrategy.PRIORITY_FAILOVER

    val allHealth by gatewayKeyPool.healthFlow.collectAsState()
    val profileHealth = allHealth[profileId].orEmpty()

    var nowEpochMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val hasActiveCooldown = profileHealth.values.any { it.isCoolingAt(nowEpochMs) }
    LaunchedEffect(profileId, profileHealth, hasActiveCooldown) {
        nowEpochMs = System.currentTimeMillis()
        while (profileHealth.values.any { it.isCoolingAt(nowEpochMs) }) {
            delay(1_000L)
            nowEpochMs = System.currentTimeMillis()
        }
    }

    val enabledCount = keys.count { it.enabled && it.key.isNotBlank() }
    val coolingCount = keys.count { entry ->
        entry.enabled && profileHealth[entry.id]?.isCoolingAt(nowEpochMs) == true
    }
    val hasAnyCooldownOrError = profileHealth.values.any {
        it.isCoolingAt(nowEpochMs) || it.status != GatewayKeyHealthStatus.HEALTHY || !it.lastError.isNullOrBlank()
    }

    var strategyDialogOpen by remember(profileId) { mutableStateOf(false) }
    var editorTarget by remember(profileId) { mutableStateOf<KeyEditorTarget?>(null) }
    var batchImportOpen by remember(profileId) { mutableStateOf(false) }
    var deleteTarget by remember(profileId) { mutableStateOf<Pair<GatewayKeyEntry, Int>?>(null) }
    var actionNotice by remember(profileId) { mutableStateOf<String?>(null) }

    // 切换地址或修改密钥后，停止原连接的测试队列并丢弃旧结果。
    val scope = key(profileId, baseUrl, stored.resolvedApiStyle, keys) { rememberCoroutineScope() }
    val testingIds = remember(scope) { mutableStateMapOf<String, Boolean>() }
    val testResults = remember(scope) { mutableStateMapOf<String, SingleKeyTestResult>() }
    var batchStatus by remember(scope) { mutableStateOf<String?>(null) }

    suspend fun testKey(entry: GatewayKeyEntry) {
        if (baseUrl.isBlank() || !entry.enabled || entry.key.isBlank() || testingIds[entry.id] == true) return
        testingIds[entry.id] = true
        testResults.remove(entry.id)
        try {
            val result = chatApi.fetchModelMetadata(baseUrl = baseUrl, apiKey = entry.key, style = stored.resolvedApiStyle)
            result.onSuccess { remoteModels ->
                gatewayKeyPool.recordSingleKeyTestSuccess(profileId, entry.id)
                testResults[entry.id] = SingleKeyTestResult(
                    ok = true,
                    message = Res.get(R.string.quick_setup_count, remoteModels.size),
                )
            }.onFailure { err ->
                val httpErr = err as? GatewayHttpException
                val reason = modelDirectoryFailure(err)
                gatewayKeyPool.recordSingleKeyTestFailure(
                    profileId = profileId,
                    keyId = entry.id,
                    httpCode = httpErr?.code,
                    errorMessage = reason,
                    retryAfterMs = httpErr?.retryAfterMs,
                )
                testResults[entry.id] = SingleKeyTestResult(
                    ok = false,
                    message = Res.get(R.string.api_keys_test_failed, reason),
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            testingIds.remove(entry.id)
        }

    }
    var batchPreview by remember(profileId) { mutableStateOf(emptyList<String>()) }
    var skippedKeys by remember { mutableIntStateOf(0) }
    // ── 当前服务商概览 ──
    Spacer(Modifier.size(14.dp))
    SettingsCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.api_keys_current_gateway, gatewayName),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (coolingCount > 0) {
                    stringResource(R.string.api_keys_gateway_stats_cooling, keys.size, enabledCount, coolingCount)
                } else {
                    stringResource(R.string.api_keys_gateway_stats, keys.size, enabledCount)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (coolingCount > 0) colors.warningText else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = baseUrl,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = colors.placeholder,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    // ── 调度策略 ──
    SettingsSectionLabel(stringResource(R.string.api_keys_strategy_section))
    SettingsCard {
        SettingsNavRow(
            icon = null,
            modifier = Modifier.guideAnchor(GuideTarget.KeyPolicy),
            label = stringResource(R.string.api_keys_strategy_label),
            value = stringResource(strategy.labelRes()),
            onClick = { strategyDialogOpen = true },
        )
    }
    SettingsFootnote(stringResource(strategy.descRes()))

    // ── 密钥列表 ──
    SettingsSectionLabel(stringResource(R.string.api_keys_list_section), modifier = Modifier.guideAnchor(GuideTarget.KeyPool))
    SettingsCard {
        if (keys.isEmpty()) {
            Text(
                text = stringResource(R.string.api_keys_empty_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
            )
        } else {
            val healthyColor = if (dark) CrayonMossDark else CrayonMossLight
            keys.forEachIndexed { index, entry ->
                if (index > 0) RowDivider(inset = 16.dp)
                val health = profileHealth[entry.id]
                val isTesting = testingIds[entry.id] == true
                val singleResult = testResults[entry.id]
                val displayLabel = entry.label.ifBlank { stringResource(R.string.api_keys_default_label, index + 1) }

                GatewayKeyEntryRow(
                    index = index,
                    totalCount = keys.size,
                    entry = entry,
                    displayLabel = displayLabel,
                    health = health,
                    nowEpochMs = nowEpochMs,
                    healthyColor = healthyColor,
                    testing = isTesting,
                    canTest = baseUrl.isNotBlank() && (batchStatus == null || testingIds.isEmpty()),
                    testResult = singleResult,
                    onToggleEnabled = { nextEnabled ->
                        val updated = keys.map {
                            if (it.id == entry.id) it.copy(enabled = nextEnabled) else it
                        }
                        onUpdateKeys(profileId, updated, null)
                    },
                    onTest = {
                        batchStatus = null
                        scope.launch { testKey(entry) }
                    },
                    onEdit = { editorTarget = KeyEditorTarget.Edit(entry) },
                    onMoveUp = {
                        if (index > 0) {
                            val mutable = keys.toMutableList()
                            val moved = mutable.removeAt(index)
                            mutable.add(index - 1, moved)
                            onUpdateKeys(profileId, mutable, null)
                        }
                    },
                    onMoveDown = {
                        if (index < keys.lastIndex) {
                            val mutable = keys.toMutableList()
                            val moved = mutable.removeAt(index)
                            mutable.add(index + 1, moved)
                            onUpdateKeys(profileId, mutable, null)
                        }
                    },
                    onDelete = { deleteTarget = entry to index },
                )
            }
        }
    }

    // ── 操作 ──
    SettingsSectionLabel(stringResource(R.string.api_keys_actions_section))
    SettingsCard {
        SettingsActionRow(
            label = stringResource(R.string.api_keys_add),
            hint = stringResource(R.string.api_keys_add_hint),
            onClick = {
                actionNotice = null
                editorTarget = KeyEditorTarget.New
            },
        )
        RowDivider(inset = 16.dp)
        SettingsActionRow(
            label = stringResource(R.string.api_keys_batch_import),
            hint = stringResource(R.string.api_keys_batch_import_hint),
            onClick = {
                actionNotice = null
                batchImportOpen = true
            },
        )
        RowDivider(inset = 16.dp)
        SettingsActionRow(
            label = stringResource(R.string.sw_test_all),
            hint = when {
                baseUrl.isBlank() -> stringResource(R.string.api_directory_need_url)
                enabledCount == 0 -> stringResource(R.string.api_directory_need_key)
                else -> batchStatus
            },
            collapseLongHint = false,
            enabled = baseUrl.isNotBlank() && enabledCount > 0 && testingIds.isEmpty(),
            onClick = {
                actionNotice = null
                scope.launch {
                    val batch = keys.filter { it.enabled && it.key.isNotBlank() }
                    batch.forEachIndexed { index, entry ->
                        batchStatus = Res.get(R.string.api_keys_test_progress, index + 1, batch.size)
                        testKey(entry)
                    }
                    val passed = batch.count { testResults[it.id]?.ok == true }
                    batchStatus = Res.get(R.string.api_keys_test_summary, batch.size, passed, batch.size - passed)
                }
            },
        )
        if (hasAnyCooldownOrError) {
            RowDivider(inset = 16.dp)
            SettingsActionRow(
                label = stringResource(R.string.api_keys_reset_cooldown),
                hint = stringResource(R.string.api_keys_reset_cooldown_hint),
                enabled = testingIds.isEmpty(),
                onClick = {
                    gatewayKeyPool.resetCooldown(profileId)
                    testResults.clear()
                    batchStatus = null
                    actionNotice = Res.get(R.string.api_keys_reset_cooldown_done)
                },
            )
        }
    }

    actionNotice?.let { notice ->
        SettingsFootnote(text = notice, color = MaterialTheme.colorScheme.primary)
    }
    SettingsFootnote(stringResource(R.string.api_keys_footnote))

    // ── 弹窗 ──
    if (strategyDialogOpen) {
        ChoiceDialog(
            title = stringResource(R.string.api_keys_strategy_label),
            options = GatewayKeyStrategy.entries.map { it to stringResource(it.labelRes()) },
            selected = strategy,
            onDismiss = { strategyDialogOpen = false },
            onSelect = { picked ->
                strategyDialogOpen = false
                onStrategyChange(profileId, picked)
            },
        )
    }

    editorTarget?.let { target ->
        val existingEntry = (target as? KeyEditorTarget.Edit)?.entry
        KeyEditorDialog(
            title = stringResource(
                if (existingEntry == null) R.string.api_keys_add else R.string.api_keys_edit_title,
            ),
            initialLabel = existingEntry?.label.orEmpty(),
            initialKey = existingEntry?.key.orEmpty(),
            existingKeys = keys,
            editingId = existingEntry?.id,
            onDismiss = { editorTarget = null },
            onConfirm = { label, secretKey ->
                val cleanLabel = label.trim()
                val cleanKey = secretKey.trim()
                val updated = if (existingEntry == null) {
                    keys + GatewayKeyEntry(
                        id = UUID.randomUUID().toString(),
                        label = cleanLabel,
                        key = cleanKey,
                        enabled = true,
                        addedAt = System.currentTimeMillis(),
                    )
                } else {
                    if (existingEntry.key != cleanKey) {
                        gatewayKeyPool.resetCooldown(profileId, existingEntry.id)
                        testResults.remove(existingEntry.id)
                    }
                    keys.map {
                        if (it.id == existingEntry.id) {
                            it.copy(label = cleanLabel, key = cleanKey)
                        } else {
                            it
                        }
                    }
                }
                editorTarget = null
                onUpdateKeys(profileId, updated, null)
            },
        )
    }

    if (batchImportOpen) {
        TextInputDialog(
            title = stringResource(R.string.api_keys_batch_import),
            initial = "",
            placeholder = stringResource(R.string.api_keys_batch_import_placeholder),
            description = stringResource(R.string.api_keys_batch_import_desc),
            confirmText = stringResource(R.string.api_keys_batch_import_confirm),
            multiline = true,
            onDismiss = { batchImportOpen = false },
            onConfirm = { raw ->
                batchImportOpen = false
                val parsed = ProviderProfile.parseBatchKeys(raw)
                val existingSet = keys.mapTo(HashSet()) { it.key }
                val newKeys = parsed.filter { existingSet.add(it) }
                skippedKeys = raw.split('\n', '\r', ',', '，', ';', '；').count { it.isNotBlank() } - newKeys.size
                batchPreview = newKeys
                if (newKeys.isEmpty()) actionNotice = Res.get(R.string.sw_key_preview, 0, skippedKeys)
            },
        )
    }

    if (batchPreview.isNotEmpty()) AppConfirmDialog(
        title = stringResource(R.string.api_keys_batch_import_confirm),
        message = stringResource(R.string.sw_key_preview, batchPreview.size, skippedKeys),
        confirmText = stringResource(R.string.action_ok),
        onDismiss = { batchPreview = emptyList() },
        onConfirm = {
            val existing = keys.mapTo(HashSet()) { it.key }
            val additions = batchPreview.filter { existing.add(it) }.map { raw ->
                GatewayKeyEntry(id = UUID.randomUUID().toString(), label = "", key = raw, enabled = true, addedAt = System.currentTimeMillis())
            }
            onUpdateKeys(profileId, keys + additions, null)
            batchPreview = emptyList()
        },
    )
    deleteTarget?.let { (entry, idx) ->
        val label = entry.label.ifBlank { stringResource(R.string.api_keys_default_label, idx + 1) }
        AppConfirmDialog(
            title = stringResource(R.string.api_keys_delete_title),
            message = stringResource(R.string.api_keys_delete_body, label, maskKey(entry.key)),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                deleteTarget = null
                testResults.remove(entry.id)
                gatewayKeyPool.resetCooldown(profileId, entry.id)
                onUpdateKeys(profileId, keys.filterNot { it.id == entry.id }, null)
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GatewayKeyEntryRow(
    index: Int,
    totalCount: Int,
    entry: GatewayKeyEntry,
    displayLabel: String,
    health: GatewayKeyRuntimeHealth?,
    nowEpochMs: Long,
    healthyColor: Color,
    testing: Boolean,
    canTest: Boolean,
    testResult: SingleKeyTestResult?,
    onToggleEnabled: (Boolean) -> Unit,
    onTest: () -> Unit,
    onEdit: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = LocalChatColors.current
    val cooling = health != null && health.isCoolingAt(nowEpochMs)
    val remainingMs = if (cooling) (health.cooldownUntilEpochMs - nowEpochMs).coerceAtLeast(0L) else 0L

    val statusText: String
    val statusColor: Color
    when {
        !entry.enabled -> {
            statusText = stringResource(R.string.api_keys_status_disabled)
            statusColor = colors.placeholder
        }
        cooling && health.status == GatewayKeyHealthStatus.COOLING_RATE_LIMIT -> {
            statusText = stringResource(R.string.api_keys_status_rate_limit, formatCooldownRemaining(remainingMs))
            statusColor = colors.warningText
        }
        cooling && health.status == GatewayKeyHealthStatus.COOLING_AUTH_OR_QUOTA -> {
            statusText = stringResource(R.string.api_keys_status_auth_quota_cd, formatCooldownRemaining(remainingMs))
            statusColor = colors.dangerText
        }
        cooling && health.status == GatewayKeyHealthStatus.COOLING_TRANSIENT -> {
            statusText = stringResource(R.string.api_keys_status_transient, formatCooldownRemaining(remainingMs))
            statusColor = colors.warningText
        }
        health?.status == GatewayKeyHealthStatus.COOLING_AUTH_OR_QUOTA -> {
            statusText = stringResource(R.string.api_keys_status_auth_quota)
            statusColor = colors.dangerText
        }
        else -> {
            statusText = stringResource(R.string.api_keys_status_healthy)
            statusColor = healthyColor
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "#${index + 1}",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                ),
                color = if (entry.enabled) MaterialTheme.colorScheme.primary else colors.placeholder,
                modifier = Modifier
                    .background(
                        if (entry.enabled) colors.capsuleSelected else colors.fieldBackground,
                        RoundedCornerShape(6.dp),
                    )
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = displayLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (entry.enabled) MaterialTheme.colorScheme.onSurface else colors.placeholder,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        color = statusColor,
                        modifier = Modifier
                            .background(statusColor.copy(alpha = 0.13f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
                Text(
                    text = maskKey(entry.key),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AppSwitch(
                checked = entry.enabled,
                onCheckedChange = onToggleEnabled,
            )
        }

        if (testResult != null) {
            Text(
                text = testResult.message,
                style = MaterialTheme.typography.labelSmall,
                color = if (testResult.ok) healthyColor else colors.dangerText,
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            KeyActionPill(
                text = stringResource(if (testing) R.string.api_keys_action_testing else R.string.api_keys_action_test),
                enabled = canTest && entry.enabled && entry.key.isNotBlank() && !testing,
                onClick = onTest,
            )
            KeyActionPill(
                text = stringResource(R.string.api_keys_action_edit),
                onClick = onEdit,
            )
            if (totalCount > 1) {
                KeyActionPill(
                    text = stringResource(R.string.api_keys_action_move_up),
                    enabled = index > 0,
                    onClick = onMoveUp,
                )
                KeyActionPill(
                    text = stringResource(R.string.api_keys_action_move_down),
                    enabled = index < totalCount - 1,
                    onClick = onMoveDown,
                )
            }
            KeyActionPill(
                text = stringResource(R.string.action_delete),
                destructive = true,
                onClick = onDelete,
            )
        }
    }
}

@Composable
private fun KeyActionPill(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    val colors = LocalChatColors.current
    val ink = when {
        !enabled -> colors.placeholder
        destructive -> colors.dangerText
        else -> MaterialTheme.colorScheme.onSurface
    }
    val bg = when {
        !enabled -> colors.fieldBackground.copy(alpha = 0.55f)
        destructive -> colors.danger.copy(alpha = 0.10f)
        else -> colors.fieldBackground
    }
    val border = when {
        !enabled -> colors.divider
        destructive -> colors.danger.copy(alpha = 0.45f)
        else -> colors.outline
    }
    Box(
        modifier = Modifier
            .crayonPressable(
                shape = SketchShapes.Small,
                background = bg,
                onClick = onClick,
                shadow = false,
                borderWidth = 1.dp,
                borderColor = border,
                enabled = enabled,
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = ink,
            maxLines = 1,
        )
    }
}

@Composable
private fun KeyEditorDialog(
    title: String,
    initialLabel: String,
    initialKey: String,
    existingKeys: List<GatewayKeyEntry>,
    editingId: String?,
    onDismiss: () -> Unit,
    onConfirm: (label: String, key: String) -> Unit,
) {
    val colors = LocalChatColors.current
    var labelField by remember {
        mutableStateOf(TextFieldValue(initialLabel, TextRange(initialLabel.length)))
    }
    var keyField by remember {
        mutableStateOf(TextFieldValue(initialKey, TextRange(initialKey.length)))
    }
    var revealKey by remember { mutableStateOf(false) }
    var errorRes by remember { mutableStateOf<Int?>(null) }
    val keyFocus = remember { FocusRequester() }

    JournalDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { keyFocus.requestFocus() }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.size(14.dp))

            Text(
                text = stringResource(R.string.api_keys_label_field),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(6.dp))
            FieldBox {
                BasicTextField(
                    value = labelField,
                    onValueChange = { labelField = it },
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    singleLine = true,
                    decorationBox = { inner ->
                        Box {
                            if (labelField.text.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.api_keys_label_placeholder),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            inner()
                        }
                    },
                )
            }

            Spacer(Modifier.size(12.dp))
            Text(
                text = "API Key",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(6.dp))
            FieldBox {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BasicTextField(
                        value = keyField,
                        onValueChange = {
                            keyField = it
                            errorRes = null
                        },
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(keyFocus),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontFamily = FontFamily.Monospace,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        singleLine = false,
                        maxLines = 4,
                        visualTransformation = if (revealKey) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        decorationBox = { inner ->
                            Box {
                                if (keyField.text.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.api_keys_secret_placeholder),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                    val toggleDesc = stringResource(
                        if (revealKey) R.string.a11y_hide_secret else R.string.a11y_show_secret,
                    )
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .semantics { contentDescription = toggleDesc }
                            .clickable(role = Role.Button) { revealKey = !revealKey },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (revealKey) AppIcons.EyeOff else EyeOpenIcon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            errorRes?.let { resId ->
                Spacer(Modifier.size(8.dp))
                Text(
                    text = stringResource(resId),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.danger,
                )
            }

            Spacer(Modifier.size(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextAction(stringResource(R.string.action_cancel), onClick = onDismiss)
                Spacer(Modifier.size(8.dp))
                TextAction(
                    text = stringResource(R.string.action_save),
                    primary = true,
                    onClick = {
                        val trimmedKey = keyField.text.trim()
                        if (trimmedKey.isEmpty()) {
                            errorRes = R.string.api_keys_error_empty
                            return@TextAction
                        }
                        if (!trimmedKey.all { it.code in 33..126 }) {
                            errorRes = R.string.media_err_key_format
                            return@TextAction
                        }
                        val duplicate = existingKeys.any { it.id != editingId && it.key == trimmedKey }
                        if (duplicate) {
                            errorRes = R.string.api_keys_error_duplicate
                            return@TextAction
                        }
                        onConfirm(labelField.text.trim(), trimmedKey)
                    },
                )
            }
        }
    }
}
