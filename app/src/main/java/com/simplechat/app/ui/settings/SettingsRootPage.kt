package com.simplechat.app.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.balance.BalanceController
import com.simplechat.app.balance.BalanceMonitor
import com.simplechat.app.balance.DeepSeekBalance
import com.simplechat.app.balance.DeepSeekCurrencyMode
import com.simplechat.app.data.AppLanguage
import com.simplechat.app.data.ContextBudget
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.data.auxiliaryConnection
import com.simplechat.app.data.toReasoningLevel
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.NetworkPreferences
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.anthropic.AnthropicRequest
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingCatalogSearchHit
import com.simplechat.app.ui.chat.CompactionPromptMode
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.TourEditionSeen
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.theme.AccentColor
import com.simplechat.app.ui.theme.ThemeMode
import com.simplechat.app.zine.journalPrefs

@Composable
internal fun SettingsRootPage(
    stored: StoredSettings,
    contextOnly: Boolean = false,
    allKeysCooling: Boolean = false,
    balanceController: BalanceController,
    deepSeekBalance: BalanceMonitor<DeepSeekBalance>,
    presetCount: Int,
    network: NetworkPreferences?,
    themeMode: ThemeMode,
    accentColor: AccentColor,
    language: AppLanguage,
    onOpen: (SettingsPage) -> Unit,
    onImportServiceConfig: () -> Unit,
    onThemeChange: (ThemeMode) -> Unit,
    onToggleColdStartAnimation: (Boolean) -> Unit,
    onAccentChange: (AccentColor) -> Unit,
    onLanguageChange: (AppLanguage) -> Unit,
    onEditDefaultPreferences: () -> Unit,
    onEditUserDescription: () -> Unit,
    onToggleAutoCollapse: (Boolean) -> Unit,
    onToggleSummaries: (Boolean) -> Unit,
    summaryBackfillStatus: String? = null,
    summaryBackfillBusy: Boolean = false,
    onBackfillSummaries: () -> Unit = {},
    onToggleRecentDirectory: (Boolean) -> Unit,
    onToggleAutoCompact: (Boolean) -> Unit,
    onContextCapChange: (Int) -> Unit,
    onAuxiliaryModelChange: (String, String) -> Unit,
    onCompactModelChange: (String, String) -> Unit = { _, _ -> },
    onCompactionModeChange: (String) -> Unit = {},
    onToggleLiveUpdates: (Boolean) -> Unit = {},
    onToggleBackgroundVoiceCall: (Boolean) -> Unit = {},
    searchQuery: String = "",
    onSearchQueryChange: (String) -> Unit = {},
    searchHits: List<SettingCatalogSearchHit> = emptyList(),
    settingsIssueCount: Int = 0,
    onReplayGuide: () -> Unit = {},
    onQuickSetup: () -> Unit = {},
    focusReading: Boolean = false,
    onFocusReading: (Boolean) -> Unit = {},
    onOpenSettingsAssistant: (initialPrompt: String?) -> Unit = {},
    onNavigateSettingRoute: (AppSettingRoute, String?) -> Unit = { _, _ -> },
) {
    var capMenuOpen by remember { mutableStateOf(false) }
    var compactionModeMenuOpen by remember { mutableStateOf(false) }
    val balance by balanceController.state.collectAsState()
    val deepSeek by deepSeekBalance.state.collectAsState()

    val activeKind = remember(stored.providerId) {
        runCatching { ProviderKind.valueOf(stored.providerId) }.getOrDefault(ProviderKind.DEEPSEEK)
    }
    val activeModel = remember(activeKind, stored.modelId, stored.activeProfile) {
        val base = ModelCatalog.find(activeKind, stored.modelId)
        stored.activeProfile?.applyOverrides(base) ?: base
    }
    val activeThinking = stored.reasoningLevelId.toReasoningLevel().enabled
    val activeUserMaxTokens = stored.maxTokens.takeIf { it > 0 }
    val requiresOutputLimit = AnthropicRequest.requiresOutputLimit(
        stored.resolvedApiStyle, stored.baseUrl.ifBlank { activeKind.defaultBaseUrl }, activeModel.id,
    )
    val activePlan = remember(activeModel, stored.contextCapTokens, activeThinking, activeUserMaxTokens, requiresOutputLimit) {
        ContextBudget.plan(
            model = activeModel,
            cap = stored.contextCapTokens,
            thinkingEnabled = activeThinking,
            userMaxTokens = activeUserMaxTokens,
            requiresOutputLimit = requiresOutputLimit,
        )
    }

    if (contextOnly) {
        SettingsCard {
        SettingsSwitchRow(
            icon = AppIcons.Collapse,
            settingKey = "chat.auto_compact",
            label = stringResource(R.string.settings_auto_compact),
            hint = stringResource(
                R.string.settings_auto_compact_hint,
                TokenEstimate.format(activePlan.softCompactThreshold),
            ),
            checked = stored.autoCompact,
            collapseLongHint = false,
            onCheckedChange = onToggleAutoCompact,
        )

        RowDivider()

        // 最大上下文工作窗口：自动平衡 / 手动预设 / 模型上限
        Box {
            SettingsNavRow(
                icon = AppIcons.Sliders,
                modifier = Modifier.guideAnchor(GuideTarget.ContextLimit),
                settingKey = "chat.context_cap",
                label = stringResource(R.string.settings_context_cap),
                value = when (stored.contextCapTokens) {
                    ContextBudget.AUTO_CAP -> stringResource(R.string.context_cap_auto)
                    ContextBudget.MODEL_MAX_CAP -> stringResource(R.string.context_cap_model_max)
                    else -> TokenEstimate.format(stored.contextCapTokens)
                },
                onClick = { capMenuOpen = true },
            )
            AppMenu(
                expanded = capMenuOpen,
                onDismissRequest = { capMenuOpen = false },
                width = 308.dp,
            ) {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    ContextBudget.CAP_OPTIONS.forEach { cap ->
                        val plan = ContextBudget.plan(
                            model = activeModel,
                            cap = cap,
                            thinkingEnabled = activeThinking,
                            userMaxTokens = activeUserMaxTokens,
                            requiresOutputLimit = requiresOutputLimit,
                        )
                        val optionLabel = when (cap) {
                            ContextBudget.AUTO_CAP -> stringResource(
                                R.string.context_cap_auto_option,
                                TokenEstimate.format(plan.effectiveWindow),
                                TokenEstimate.format(plan.softCompactThreshold),
                            )
                            ContextBudget.MODEL_MAX_CAP -> stringResource(
                                R.string.context_cap_model_max_option,
                                TokenEstimate.format(plan.effectiveWindow),
                                TokenEstimate.format(plan.softCompactThreshold),
                            )
                            else -> stringResource(
                                R.string.context_cap_option,
                                TokenEstimate.format(cap),
                                TokenEstimate.format(plan.softCompactThreshold),
                            )
                        }
                        AppMenuItem(
                            label = optionLabel,
                            selected = cap == stored.contextCapTokens,
                            onClick = {
                                capMenuOpen = false
                                onContextCapChange(cap)
                            },
                        )
                    }
                }
            }
        }

        RowDivider()

        TaskModelPicker(
            profiles = stored.providerProfiles,
            profileId = stored.compactModelProfileId,
            modelId = stored.compactModelId,
            settingKey = "chat.compact_model",
            label = stringResource(R.string.settings_compact_model),
            defaultLabel = stringResource(R.string.settings_compact_model_follow),
            hint = stringResource(R.string.settings_compact_model_hint),
            onChange = onCompactModelChange,
            modifier = Modifier.guideAnchor(GuideTarget.ContextModel),
        )

        RowDivider()

        // 全局压缩风格：自动识别 / 通用对话 / 文学创作
        val currentCompactionMode = CompactionPromptMode.fromId(stored.compactionModeId)
        Box {
            SettingsNavRow(
                icon = AppIcons.Feather,
                modifier = Modifier.guideAnchor(GuideTarget.ContextMode),
                settingKey = "chat.compaction_mode",
                label = stringResource(R.string.compact_mode_label),
                value = when (currentCompactionMode) {
                    CompactionPromptMode.AUTO -> stringResource(R.string.compact_mode_auto)
                    CompactionPromptMode.GENERAL -> stringResource(R.string.compact_mode_general)
                    CompactionPromptMode.LITERARY -> stringResource(R.string.compact_mode_literary)
                },
                onClick = { compactionModeMenuOpen = true },
            )
            AppMenu(
                expanded = compactionModeMenuOpen,
                onDismissRequest = { compactionModeMenuOpen = false },
            ) {
                listOf(
                    CompactionPromptMode.AUTO to R.string.compact_mode_auto,
                    CompactionPromptMode.GENERAL to R.string.compact_mode_general,
                    CompactionPromptMode.LITERARY to R.string.compact_mode_literary,
                ).forEach { (mode, labelRes) ->
                    AppMenuItem(
                        label = stringResource(labelRes),
                        selected = mode == currentCompactionMode,
                        onClick = {
                            compactionModeMenuOpen = false
                            onCompactionModeChange(mode.name)
                        },
                    )
                }
            }
        }
        }
        return
    }

    // ── 本地搜索与独立设置助手入口（离线可用） ──
    SettingsSearchAssistantBar(
        query = searchQuery,
        onQueryChange = onSearchQueryChange,
        hits = searchHits,
        onOpenAssistant = onOpenSettingsAssistant,
        onNavigate = onNavigateSettingRoute,
        issueCount = settingsIssueCount,
        modifier = Modifier.guideAnchor(GuideTarget.SettingsSearch).padding(top = 4.dp, bottom = 10.dp),
    )

    // ── 模型与服务：先能连上，才谈得上别的 ──
    SettingsSectionLabel(stringResource(R.string.settings_group_models), modifier = Modifier.guideAnchor(GuideTarget.SettingsModels))

    SettingsCard {
        SettingsNavRow(
            icon = AppIcons.Server,
            settingKey = "api.active_profile",
            label = stringResource(R.string.settings_api),
            value = listOfNotNull(stored.activeProfile?.name ?: activeKind.displayName, stored.modelId, if (allKeysCooling) stringResource(R.string.sw_keys_cooling) else null).joinToString(" · "),
            onClick = { onOpen(SettingsPage.API) },
        )
        RowDivider()
        TaskModelPicker(
            profiles = stored.providerProfiles,
            profileId = stored.auxiliaryProfileId,
            modelId = stored.auxiliaryModelId,
            settingKey = "api.auxiliary_model",
            label = stringResource(R.string.auxiliary_model),
            defaultLabel = stringResource(R.string.auxiliary_default),
            hint = stringResource(R.string.auxiliary_hint),
            onChange = onAuxiliaryModelChange,
            unavailable = remember(stored) { stored.auxiliaryConnection() == null },
        )
        RowDivider()
        SettingsNavRow(
            icon = AppIcons.Zap,
            label = stringResource(R.string.quick_setup_title),
            hint = stringResource(R.string.quick_setup_entry_hint),
            value = null,
            onClick = onQuickSetup,
        )
        RowDivider()
        SettingsNavRow(
            icon = AppIcons.Key,
            label = stringResource(R.string.sw_services),
            value = null,
            onClick = { onOpen(SettingsPage.SERVICES) },
        )
        RowDivider()
        SettingsNavRow(
            icon = AppIcons.Network,
            label = stringResource(R.string.settings_network),
            value = network?.let { prefs ->
                val modes = listOf(prefs.chat, prefs.vision, prefs.embedding, prefs.image, prefs.asr, prefs.tts)
                when {
                    modes.all { it == "DIRECT" } -> stringResource(R.string.network_all_direct)
                    modes.all { it == "SYSTEM" } -> stringResource(R.string.network_all_system)
                    else -> stringResource(R.string.network_mixed)
                }
            },
            onClick = { onOpen(SettingsPage.NETWORK) },
        )
        RowDivider()
        val mcpServers by (LocalContext.current.applicationContext as com.simplechat.app.App)
            .container.mcpStore.servers.collectAsState()
        val enabledMcpTools = remember(mcpServers) {
            mcpServers.filter { it.enabled }.sumOf { it.tools.size }
        }
        SettingsNavRow(
            icon = AppIcons.Sliders,
            label = stringResource(R.string.settings_mcp),
            value = if (enabledMcpTools > 0) stringResource(R.string.mcp_tools_count, enabledMcpTools) else null,
            onClick = { onOpen(SettingsPage.MCP) },
        )
        RowDivider()
        BalanceNavRow(
            state = balance,
            deepSeek = deepSeek,
            deepSeekCurrency = DeepSeekCurrencyMode.fromId(stored.deepSeekCurrencyId).resolvedCode(),
            onClick = { onOpen(SettingsPage.BALANCE) },
        )
    }

    // ── 对话：影响每一轮回答的东西 ──
    SettingsSectionLabel(stringResource(R.string.settings_group_chat), modifier = Modifier.guideAnchor(GuideTarget.SettingsChat))

    SettingsCard {
        SettingsNavRow(
            icon = AppIcons.Edit,
            settingKey = "prompt.default_preferences",
            label = stringResource(R.string.settings_default_preferences),
            value = null,
            onClick = onEditDefaultPreferences,
        )

        RowDivider()

        SettingsNavRow(
            icon = AppIcons.Prompt,
            label = stringResource(R.string.settings_presets),
            value = if (presetCount == 0) stringResource(R.string.preset_count_empty) else stringResource(R.string.preset_count, presetCount),
            onClick = { onOpen(SettingsPage.PRESETS) },
        )

        RowDivider()
        SettingsSwitchRow(
            icon = AppIcons.Search,
            settingKey = "chat.conversation_summaries",
            label = stringResource(R.string.settings_conversation_summaries),
            hint = stringResource(R.string.settings_conversation_summaries_hint),
            checked = stored.conversationSummaries,
            onCheckedChange = onToggleSummaries,
        )

        if (stored.conversationSummaries) {
            RowDivider()
            SettingsActionRow(
                icon = AppIcons.Refresh,
                label = stringResource(R.string.settings_summaries_backfill),
                hint = summaryBackfillStatus ?: stringResource(R.string.settings_summaries_backfill_hint),
                enabled = !summaryBackfillBusy,
                collapseLongHint = summaryBackfillStatus == null,
                onClick = onBackfillSummaries,
            )
        }

        RowDivider()

        SettingsSwitchRow(
            icon = AppIcons.Search,
            settingKey = "chat.recent_directory",
            label = stringResource(R.string.settings_recent_directory),
            hint = stringResource(R.string.settings_recent_directory_hint),
            checked = stored.recentDirectory,
            onCheckedChange = onToggleRecentDirectory,
        )

        RowDivider()

        SettingsNavRow(icon = AppIcons.Sliders, label = stringResource(R.string.sw_context), value = null,
            onClick = { onOpen(SettingsPage.CONTEXT) })
        RowDivider()

        SettingsSwitchRow(
            icon = AppIcons.Collapse,
            settingKey = "chat.auto_collapse_thinking",
            label = stringResource(R.string.settings_auto_collapse),
            checked = stored.autoCollapseThinking,
            onCheckedChange = onToggleAutoCollapse,
        )

        RowDivider()

        // 朗读音色：系统 TTS 引擎提供，进二级页挑选（见 VoicePage）
        val asrState by (LocalContext.current.applicationContext as com.simplechat.app.App)
            .container.offlineAsrModelManager.state.collectAsState()
        SettingsNavRow(
            icon = AppIcons.Volume,
            label = stringResource(R.string.asr_voice_settings),
            value = stringResource(R.string.asr_voice_summary,
                stored.ttsVoiceLabel.ifBlank { stringResource(R.string.tts_voice_default) },
                stringResource(if (asrState is com.simplechat.app.media.offline.OfflineAsrModelState.Ready)
                    R.string.asr_ready_short else R.string.asr_missing_short)),
            onClick = { onOpen(SettingsPage.VOICE) },
        )
    }

    SettingsAppearanceSection(
        stored = stored,
        onEditUserDescription = onEditUserDescription,
        themeMode = themeMode,
        accentColor = accentColor,
        language = language,
        onOpen = onOpen,
        onThemeChange = onThemeChange,
        onToggleColdStartAnimation = onToggleColdStartAnimation,
        onAccentChange = onAccentChange,
        onLanguageChange = onLanguageChange,
        focusReading = focusReading,
        onFocusReading = onFocusReading,
    )

    SettingsNotificationSection(stored, onToggleLiveUpdates, onToggleBackgroundVoiceCall)

    // ── 数据 ──
    SettingsSectionLabel(stringResource(R.string.settings_group_data), modifier = Modifier.guideAnchor(GuideTarget.SettingsArchive))

    SettingsCard {
        SettingsNavRow(
            icon = AppIcons.Database,
            label = stringResource(R.string.settings_data),
            value = stringResource(R.string.settings_data_summary),
            onClick = { onOpen(SettingsPage.DATA) },
        )
    }

    SettingsSectionLabel(stringResource(R.string.settings_about))
    val update by (LocalContext.current.applicationContext as com.simplechat.app.App).container.appUpdates.state.collectAsState()

    val context = LocalContext.current
    var showTourUpdate by remember(context) {
        val prefs = context.journalPrefs()
        mutableStateOf(prefs.getBoolean("met", false) && !prefs.getBoolean(TourEditionSeen, false))
    }
    SettingsCard {
        SettingsNavRow(
            icon = AppIcons.Chalkboard,
            label = stringResource(R.string.journal_replay),
            value = if (showTourUpdate) stringResource(R.string.tour_updated) else null,
            onClick = {
                showTourUpdate = false
                onReplayGuide()
            },
        )
        RowDivider()
        SettingsNavRow(
            icon = AppIcons.Info,
            label = stringResource(R.string.settings_about_title),
            value = if (update.hasNotice) stringResource(R.string.net_update_ready) else null,
            onClick = { onOpen(SettingsPage.ABOUT) },
        )
    }
}
