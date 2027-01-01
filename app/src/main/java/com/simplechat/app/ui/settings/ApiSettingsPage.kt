package com.simplechat.app.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.AppTextIOException
import com.simplechat.app.data.GatewayKeyEntry
import com.simplechat.app.data.Res
import com.simplechat.app.data.GatewayKeyStrategy
import com.simplechat.app.data.ModelVisibilityMode
import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.labelRes
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.GatewayHttpException
import com.simplechat.app.net.GatewayKeyPool
import com.simplechat.app.net.httpErrorText
import com.simplechat.app.net.networkFailureRes
import java.io.IOException
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.NetworkPreferences
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.chatBaseUrl
import kotlinx.coroutines.delay

/** 配置页只显示本地文案，网关错误和解码异常可能含请求凭据。 */
internal fun modelDirectoryFailure(error: Throwable): String = when (error) {
    is AppTextException -> error.text.resolve()
    is AppTextIOException -> error.text.resolve()
    is GatewayHttpException -> httpErrorText(error.code, null)
    is IOException -> Res.get(networkFailureRes(error))
    else -> Res.get(R.string.quick_setup_test_error)
}

internal fun gatewayUrlError(value: String, allowLanHttp: Boolean): Int? {
    if (value.isBlank()) return R.string.api_directory_need_url
    return try {
        chatBaseUrl(value, allowLanHttp)
        null
    } catch (error: AppTextException) {
        error.text.resId
    }
}

@Composable
internal fun StoredSettings.directoryRequirement(provider: ProviderKind): Int? {
    val network by NetworkRouting.flow.collectAsState(initial = NetworkPreferences())
    val address = baseUrl.ifBlank { provider.defaultBaseUrl }
    return gatewayUrlError(address, network.allowLanHttp)
        ?: R.string.api_directory_need_key.takeIf { provider.modelListNeedsAuth && !hasKey && !canOmitKey }
}

@Composable
internal fun ApiPage(
    stored: StoredSettings,
    provider: ProviderKind,
    gatewayKeyPool: GatewayKeyPool,
    testing: Boolean,
    testResult: String?,
    testFailed: Boolean = false,
    lastFetchedModelCount: Int?,
    onSelectProfile: (String) -> Unit,
    onAddProfile: (String, ProviderKind) -> Unit,
    onRenameProfile: (String, String) -> Unit,
    onRemoveProfile: (String) -> Unit,
    onShowInPickerChange: (Boolean) -> Unit,
    onOpenKeys: () -> Unit,
    onOpenModels: () -> Unit,
    onPick: (SettingsDialog) -> Unit,
    onTest: () -> Unit,
    onWebSearch: (Boolean) -> Unit,
    onOffThinkingAsLow: (Boolean) -> Unit,
) {
    val activeProfile = stored.activeProfile
    val profileId = activeProfile?.id ?: stored.activeProfileId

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

    val effectiveKeys = remember(activeProfile, stored.apiKey) {
        activeProfile?.effectiveKeys ?: stored.apiKey.trim().takeIf { it.isNotEmpty() }?.let {
            listOf(GatewayKeyEntry(id = ProviderProfile.LEGACY_KEY_ID, key = it))
        }.orEmpty()
    }
    val enabledKeys = effectiveKeys.filter { it.enabled && it.key.isNotBlank() }
    val coolingKeys = enabledKeys.filter { profileHealth[it.id]?.isCoolingAt(nowEpochMs) == true }
    val strategy = activeProfile?.keyStrategy ?: GatewayKeyStrategy.PRIORITY_FAILOVER

    val apiKeySummary = when {
        stored.canOmitKey -> stringResource(R.string.chat_gateway_key_optional)
        effectiveKeys.isEmpty() -> stringResource(R.string.api_key_unset)
        enabledKeys.isEmpty() -> stringResource(R.string.api_keys_summary_all_disabled, effectiveKeys.size)
        effectiveKeys.size == 1 && enabledKeys.size == 1 -> {
            if (coolingKeys.isNotEmpty()) {
                val rem = (profileHealth[coolingKeys.first().id]!!.cooldownUntilEpochMs - nowEpochMs)
                    .coerceAtLeast(0L)
                stringResource(R.string.api_keys_summary_single_cooling, formatCooldownRemaining(rem))
            } else {
                maskKey(enabledKeys.first().key)
            }
        }
        coolingKeys.isNotEmpty() -> stringResource(
            R.string.api_keys_summary_cooling,
            (enabledKeys.size - coolingKeys.size).coerceAtLeast(0),
            enabledKeys.size,
            coolingKeys.size,
        )
        else -> stringResource(
            R.string.api_keys_summary_multi,
            enabledKeys.size,
            stringResource(strategy.shortLabelRes()),
        )
    }

    val catalogCount = remember(activeProfile, provider) {
        activeProfile?.catalogModels()?.size ?: ModelCatalog.knownModels(provider).size
    }
    val visibleModelCount = remember(activeProfile, provider) {
        val models = activeProfile?.catalogModels() ?: ModelCatalog.knownModels(provider)
        if (activeProfile == null) models.size else models.count { activeProfile.isModelVisible(it.id) }
    }

    ProviderProfilesCard(
        stored = stored,
        onSelect = onSelectProfile,
        onAdd = onAddProfile,
        onRename = onRenameProfile,
        onRemove = onRemoveProfile,
    )

    SettingsSectionLabel(stringResource(R.string.settings_group_service))

    SettingsCard {
        SettingsNavRow(
            icon = null,
            settingKey = "api.active_profile",
            label = stringResource(R.string.label_provider),
            value = provider.displayName,
            onClick = { onPick(SettingsDialog.Provider) },
        )
        RowDivider(inset = 16.dp)
        SettingsNavRow(
            icon = null,
            modifier = Modifier.guideAnchor(GuideTarget.ApiEndpoint),
            settingKey = "api.base_url",
            label = "Base URL",
            value = stored.baseUrl.ifBlank { provider.defaultBaseUrl },
            onClick = { onPick(SettingsDialog.BaseUrl) },
        )
        RowDivider(inset = 16.dp)
        SettingsNavRow(
            icon = null,
            settingKey = "api.model",
            label = stringResource(R.string.label_model),
            value = stored.modelId,
            onClick = { onPick(SettingsDialog.Model) },
        )
        RowDivider(inset = 16.dp)
        SettingsNavRow(
            icon = null,
            settingKey = "api.model_curation",
            label = stringResource(R.string.api_models_title),
            value = stringResource(R.string.api_models_row_value, visibleModelCount, catalogCount),
            onClick = onOpenModels,
        )
        RowDivider(inset = 16.dp)
        SettingsSwitchRow(
            icon = null,
            settingKey = "api.show_in_model_picker",
            label = stringResource(R.string.api_show_in_picker),
            hint = stringResource(R.string.api_show_in_picker_hint),
            checked = activeProfile?.showInModelPicker ?: true,
            onCheckedChange = onShowInPickerChange,
        )
    }

    Spacer(Modifier.size(10.dp))
    GatewayLanSwitch()
    SettingsSectionLabel(stringResource(R.string.settings_group_auth))

    SettingsCard {
        SettingsNavRow(
            icon = null,
            modifier = Modifier.guideAnchor(GuideTarget.ApiAuth),
            label = "API Key",
            value = apiKeySummary,
            onClick = onOpenKeys,
        )
        RowDivider(inset = 16.dp)
        val required = stored.directoryRequirement(provider)
        SettingsActionRow(
            label = stringResource(if (testing) R.string.api_testing else R.string.sw_test_endpoint),
            hint = when {
                required != null -> stringResource(required)
                testResult == null -> stringResource(R.string.quick_setup_test_hint)
                else -> null
            },
            collapseLongHint = false,
            enabled = !testing && required == null,
            onClick = onTest,
        )
        testResult?.takeIf { required == null }?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelMedium,
                color = if (testFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            )
        }
    }

    val shouldSuggestCuration = lastFetchedModelCount != null &&
        lastFetchedModelCount > 15 &&
        activeProfile != null &&
        activeProfile.modelVisibilityMode == ModelVisibilityMode.EXCLUDE_HIDDEN &&
        activeProfile.hiddenModelIds.isEmpty()

    if (shouldSuggestCuration) {
        Spacer(Modifier.size(10.dp))
        SettingsCard {
            SettingsNavRow(
                icon = null,
                label = stringResource(R.string.api_test_curate_prompt, lastFetchedModelCount),
                value = null,
                onClick = onOpenModels,
            )
        }
    }

    /*
     * 通道与联网。
     *
     * 这一组是「扩展能力」的开关：协议通道决定走哪条端到端路径，
     * 智能搜索决定本轮是否可按需搜索，地区只进时间地点提醒。
     * 三者都不是必填项 —— 不碰它们，原来的行为一点不变。
     */
    SettingsSectionLabel(stringResource(R.string.settings_api_style))

    SettingsCard {
        SettingsNavRow(
            icon = null,
            modifier = Modifier.guideAnchor(GuideTarget.ApiProtocol),
            settingKey = "api.style",
            label = stringResource(R.string.settings_api_style),
            value = stringResource(ApiStylePreference.fromId(stored.apiStyleId).labelRes),
            onClick = { onPick(SettingsDialog.ApiStyle) },
        )
        if (stored.resolvedApiStyle == ApiStyle.OPENAI) {
            RowDivider(inset = 16.dp)
            SettingsSwitchRow(
                icon = null,
                label = stringResource(R.string.api_off_thinking_as_low),
                hint = stringResource(R.string.api_off_thinking_as_low_hint),
                checked = stored.offThinkingAsLow,
                onCheckedChange = onOffThinkingAsLow,
            )
        }
        if (stored.supportsWebSearch) {
            RowDivider(inset = 16.dp)
            SettingsSwitchRow(
                icon = null,
                settingKey = "chat.web_search",
                label = stringResource(R.string.settings_web_search),
                hint = stringResource(R.string.settings_web_search_hint),
                checked = stored.webSearch,
                onCheckedChange = onWebSearch,
            )
        }
        RowDivider(inset = 16.dp)
        SettingsNavRow(
            icon = null,
            settingKey = "chat.location_region",
            label = stringResource(R.string.settings_location),
            value = stored.locationRegion.ifBlank {
                stringResource(R.string.settings_location_hint_short)
            },
            onClick = { onPick(SettingsDialog.Location) },
        )
    }
}
