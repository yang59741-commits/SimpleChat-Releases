package com.simplechat.app.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.medication.MedicationReminder
import com.simplechat.app.system.LiveUpdates
import com.simplechat.app.balance.BalanceController
import com.simplechat.app.balance.BalanceMonitor
import com.simplechat.app.balance.DeepSeekBalance
import com.simplechat.app.balance.DeepSeekCurrencyMode
import com.simplechat.app.data.AppLanguage
import com.simplechat.app.data.ContextBudget
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.NetworkPreferences
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.anthropic.AnthropicRequest
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingCatalogSearchHit
import com.simplechat.app.ui.chat.CompactionPromptMode
import com.simplechat.app.ui.chat.ReasoningLevel
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuDivider
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.theme.AccentColor
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.ThemeMode
import com.simplechat.app.ui.theme.primary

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
    onToggleAutoCollapse: (Boolean) -> Unit,
    onToggleSummaries: (Boolean) -> Unit,
    summaryBackfillStatus: String? = null,
    summaryBackfillBusy: Boolean = false,
    onBackfillSummaries: () -> Unit = {},
    onToggleRecentDirectory: (Boolean) -> Unit,
    onToggleAutoCompact: (Boolean) -> Unit,
    onContextCapChange: (Int) -> Unit,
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
    var compactModelMenuOpen by remember { mutableStateOf(false) }
    var compactionModeMenuOpen by remember { mutableStateOf(false) }
    var themeMenuOpen by remember { mutableStateOf(false) }
    var accentMenuOpen by remember { mutableStateOf(false) }
    var languageMenuOpen by remember { mutableStateOf(false) }
    val balance by balanceController.state.collectAsState()
    val deepSeek by deepSeekBalance.state.collectAsState()

    val activeKind = remember(stored.providerId) {
        runCatching { ProviderKind.valueOf(stored.providerId) }.getOrDefault(ProviderKind.DEEPSEEK)
    }
    val activeModel = remember(activeKind, stored.modelId, stored.activeProfile) {
        val base = ModelCatalog.find(activeKind, stored.modelId)
        stored.activeProfile?.applyOverrides(base) ?: base
    }
    val activeThinking = remember(activeModel, stored.reasoningLevelId) {
        val level = runCatching { ReasoningLevel.valueOf(stored.reasoningLevelId) }
            .getOrDefault(ReasoningLevel.OFF)
        activeModel.supportsThinking && level.enabled
    }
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

        // 压缩专用模型：留空则跟随当前会话模型
        val compactModelFollow = stored.compactModelProfileId.isBlank() || stored.compactModelId.isBlank()
        val matchedCompactProfile = if (compactModelFollow) {
            null
        } else {
            stored.providerProfiles.firstOrNull { it.id == stored.compactModelProfileId }
        }
        val compactModelValue = if (matchedCompactProfile != null) {
            val profileName = matchedCompactProfile.name.ifBlank { matchedCompactProfile.kind.displayName }
            "$profileName · ${stored.compactModelId}"
        } else {
            stringResource(R.string.settings_compact_model_follow)
        }
        Box {
            SettingsNavRow(
                icon = AppIcons.Brain,
                modifier = Modifier.guideAnchor(GuideTarget.ContextModel),
                settingKey = "chat.compact_model",
                label = stringResource(R.string.settings_compact_model),
                value = compactModelValue,
                onClick = { compactModelMenuOpen = true },
            )
            AppMenu(
                expanded = compactModelMenuOpen,
                onDismissRequest = { compactModelMenuOpen = false },
                width = 296.dp,
            ) {
                Text(
                    text = stringResource(R.string.settings_compact_model_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
                AppMenuDivider()
                Column(
                    modifier = Modifier
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    AppMenuItem(
                        label = stringResource(R.string.settings_compact_model_follow),
                        selected = compactModelFollow || matchedCompactProfile == null,
                        onClick = {
                            compactModelMenuOpen = false
                            onCompactModelChange("", "")
                        },
                    )
                    val compactModelOptions = remember(
                        stored.providerProfiles,
                        stored.compactModelProfileId,
                        stored.compactModelId,
                    ) {
                        stored.providerProfiles
                            .filter { profile ->
                                profile.showInModelPicker || profile.id == stored.compactModelProfileId
                            }
                            .flatMap { profile ->
                                val profileName = profile.name.ifBlank { profile.kind.displayName }
                                val alwaysInclude = if (profile.id == stored.compactModelProfileId) {
                                    stored.compactModelId.takeIf { it.isNotBlank() }
                                } else {
                                    null
                                }
                                val picked = profile.pickerModels(alwaysIncludeId = alwaysInclude)
                                val ids = buildList {
                                    picked.forEach { add(it.id) }
                                    if (alwaysInclude != null && none { it == alwaysInclude }) add(alwaysInclude)
                                }.filter(String::isNotBlank).distinct()
                                ids.map { modelId -> Triple(profile.id, modelId, "$profileName · $modelId") }
                            }
                    }
                    compactModelOptions.forEach { (profileId, modelId, label) ->
                        AppMenuItem(
                            label = label,
                            selected = !compactModelFollow &&
                                stored.compactModelProfileId == profileId &&
                                stored.compactModelId == modelId,
                            onClick = {
                                compactModelMenuOpen = false
                                onCompactModelChange(profileId, modelId)
                            },
                        )
                    }
                }
            }
        }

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

    // ── 个性化：只影响观感 ──
    SettingsSectionLabel(stringResource(R.string.settings_group_personal), modifier = Modifier.guideAnchor(GuideTarget.SettingsStyle))

    var profileSheetOpen by remember { mutableStateOf(false) }
    if (profileSheetOpen) {
        com.simplechat.app.ui.common.AssistantProfileSheet(onDismiss = { profileSheetOpen = false })
    }

    SettingsCard {
        // 助手形象：聊天页顶上的头像和名字
        SettingsNavRow(
            icon = AppIcons.Users,
            label = stringResource(R.string.assistant_profile),
            value = stored.resolvedAssistantName(stringResource(R.string.assistant_default_name)),
            onClick = { profileSheetOpen = true },
        )

        RowDivider()

        // 外观：三个互斥选项，直接弹菜单
        Box {
            SettingsNavRow(
                icon = AppIcons.Contrast,
                label = stringResource(R.string.settings_appearance),
                value = when (themeMode) {
                    ThemeMode.SYSTEM -> stringResource(R.string.value_follow_system)
                    ThemeMode.LIGHT -> stringResource(R.string.value_light)
                    ThemeMode.DARK -> stringResource(R.string.value_dark)
                },
                onClick = { themeMenuOpen = true },
            )
            AppMenu(
                expanded = themeMenuOpen,
                onDismissRequest = { themeMenuOpen = false },
            ) {
                ThemeMode.entries.forEach { mode ->
                    AppMenuItem(
                        label = when (mode) {
                            ThemeMode.SYSTEM -> stringResource(R.string.value_follow_system)
                            ThemeMode.LIGHT -> stringResource(R.string.value_light)
                            ThemeMode.DARK -> stringResource(R.string.value_dark)
                        },
                        selected = mode == themeMode,
                        onClick = {
                            themeMenuOpen = false
                            onThemeChange(mode)
                        },
                    )
                }
            }
        }

        RowDivider()

        SettingsNavRow(
            icon = AppIcons.Palette,
            label = stringResource(R.string.fu_studio_title),
            value = stringResource(R.string.fu_studio_entry_subtitle),
            onClick = { onOpen(SettingsPage.CHARACTER_STUDIO) },
        )
        RowDivider()
        SettingsSwitchRow(
            label = stringResource(R.string.cold_start_animation),
            checked = stored.coldStartAnimation,
            onCheckedChange = onToggleColdStartAnimation,
        )
        RowDivider()

        SettingsNavRow(
            icon = AppIcons.Sparkles,
            label = stringResource(R.string.birthday_title),
            value = stored.splashBirthday?.let { birthdayLabel(it) } ?: stringResource(R.string.birthday_unset),
            modifier = Modifier.guideAnchor(GuideTarget.SettingsBirthday),
            onClick = { onOpen(SettingsPage.BIRTHDAY) },
        )
        RowDivider()

        // 语言：三个互斥选项，弹菜单。换语言 = 改缓存 + 整页重建（见 MainActivity）
        Box {
            SettingsNavRow(
                icon = AppIcons.Globe,
                label = stringResource(R.string.settings_language),
                value = when (language) {
                    AppLanguage.SYSTEM -> stringResource(R.string.value_follow_system)
                    AppLanguage.ZH -> stringResource(R.string.lang_chinese)
                    AppLanguage.EN -> stringResource(R.string.lang_english)
                },
                onClick = { languageMenuOpen = true },
            )
            AppMenu(
                expanded = languageMenuOpen,
                onDismissRequest = { languageMenuOpen = false },
            ) {
                listOf(
                    AppLanguage.SYSTEM to stringResource(R.string.value_follow_system),
                    AppLanguage.ZH to stringResource(R.string.lang_chinese),
                    AppLanguage.EN to stringResource(R.string.lang_english),
                ).forEach { (option, label) ->
                    AppMenuItem(
                        label = label,
                        selected = option == language,
                        onClick = {
                            languageMenuOpen = false
                            onLanguageChange(option)
                        },
                    )
                }
            }
        }

        RowDivider()

        // 主题色：点开弹一排色块
        Box {
            SettingsNavRow(
                icon = AppIcons.Palette,
                label = stringResource(R.string.settings_accent),
                value = accentColor.label,
                onClick = { accentMenuOpen = true },
            )
            AppMenu(
                expanded = accentMenuOpen,
                onDismissRequest = { accentMenuOpen = false },
                // 几个色块横排
                width = AccentMenuWidth,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AccentColor.entries.forEach { color ->
                        AccentSwatch(
                            color = color,
                            selected = color == accentColor,
                            onClick = {
                                accentMenuOpen = false
                                onAccentChange(color)
                            },
                        )
                    }
                }
            }
        }

        RowDivider()

        SettingsNavRow(
            icon = AppIcons.FontSize,
            label = stringResource(R.string.settings_font_size),
            value = if (stored.followSystemFont) stringResource(R.string.sw_system_font) else stringResource(
                fontSizeSteps
                    .minByOrNull { kotlin.math.abs(it.first - stored.fontScale) }
                    ?.second ?: R.string.font_step_standard,
            ),
            onClick = { onOpen(SettingsPage.FONT) },
        )
        RowDivider()
        SettingsSwitchRow(
            label = stringResource(R.string.journal_focus),
            icon = AppIcons.JournalBook,
            hint = stringResource(R.string.journal_focus_hint),
            checked = focusReading,
            onCheckedChange = onFocusReading,
        )
    }

    // ── 系统与后台：超级岛实时活动与熄屏语音通话 ──
    val context = LocalContext.current
    val supportsPromoted = remember { LiveUpdates.supportsPromotedLiveUpdates() }
    var notificationsAllowed by remember { mutableStateOf(MedicationReminder.canPostNotifications(context)) }
    var promotedAllowed by remember { mutableStateOf(LiveUpdates.canPostPromoted(context)) }
    LifecycleResumeEffect(context) {
        notificationsAllowed = MedicationReminder.canPostNotifications(context)
        promotedAllowed = LiveUpdates.canPostPromoted(context)
        onPauseOrDispose {}
    }
    val hostActivity = androidx.activity.compose.LocalActivity.current
    val notificationPrefs = remember(context) { context.getSharedPreferences("notification-permission", android.content.Context.MODE_PRIVATE) }
    var pendingToggle by rememberSaveable { mutableStateOf("") }
    fun commitNotificationToggle() {
        when (pendingToggle) {
            "live" -> onToggleLiveUpdates(true)
            "voice" -> onToggleBackgroundVoiceCall(true)
        }
        pendingToggle = ""
    }
    val notificationSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        notificationsAllowed = MedicationReminder.canPostNotifications(context)
        if (notificationsAllowed) commitNotificationToggle() else pendingToggle = ""
    }
    fun openNotificationSettings() {
        notificationSettings.launch(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName))
    }
    val notifyPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationsAllowed = granted || MedicationReminder.canPostNotifications(context)
        if (notificationsAllowed) { commitNotificationToggle(); com.simplechat.app.memory.MemoryReminderScheduler.syncAsync(context) } else pendingToggle = ""
        promotedAllowed = LiveUpdates.canPostPromoted(context)
    }
    fun maybeRequestNotifyPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationsAllowed) {
            if (notificationPrefs.getBoolean("asked", false) && hostActivity != null &&
                !hostActivity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                openNotificationSettings()
            } else {
                notificationPrefs.edit().putBoolean("asked", true).apply()
                notifyPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else if (!notificationsAllowed) openNotificationSettings() else commitNotificationToggle()
    }

    SettingsSectionLabel(stringResource(R.string.settings_group_system), modifier = Modifier.guideAnchor(GuideTarget.SettingsBackground))

    SettingsCard {
        SettingsSwitchRow(
            icon = AppIcons.Bell,
            settingKey = "system.live_updates",
            label = stringResource(R.string.settings_live_updates),
            hint = stringResource(R.string.settings_live_updates_hint),
            checked = stored.liveUpdatesEnabled,
            onCheckedChange = { enabled ->
                if (enabled) { pendingToggle = "live"; maybeRequestNotifyPermission() } else onToggleLiveUpdates(false)
            },
        )
        RowDivider()
        SettingsSwitchRow(
            icon = AppIcons.Phone,
            settingKey = "system.background_voice_call",
            label = stringResource(R.string.settings_bg_voice_call),
            hint = stringResource(R.string.settings_bg_voice_call_hint),
            checked = stored.backgroundVoiceCallEnabled,
            onCheckedChange = { enabled ->
                if (enabled) { pendingToggle = "voice"; maybeRequestNotifyPermission() } else onToggleBackgroundVoiceCall(false)
            },
        )
        if (supportsPromoted || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationsAllowed)) {
            RowDivider()
            SettingsActionRow(
                icon = AppIcons.ExternalLink,
                label = stringResource(R.string.settings_live_updates_permission),
                hint = stringResource(
                    if (notificationsAllowed && (!supportsPromoted || promotedAllowed)) {
                        R.string.settings_live_updates_permission_on
                    } else {
                        R.string.settings_live_updates_permission_off
                    },
                ),
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationsAllowed) {
                        maybeRequestNotifyPermission()
                    } else {
                        runCatching { context.startActivity(LiveUpdates.openPromotionSettingsIntent(context)) }
                    }
                },
            )
        }
    }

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

    SettingsCard {
        SettingsNavRow(
            icon = AppIcons.Chalkboard,
            label = stringResource(R.string.journal_replay),
            value = null,
            onClick = onReplayGuide,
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

/** 主题色菜单的宽度：四个 30dp 色块 + 间距 + 两侧留白。 */
private val AccentMenuWidth = 170.dp

/**
 * 主题色菜单里的一个色块。
 *
 * 选中的那个在**外面**套一圈描边，而不是压着色块边缘画 ——
 * 色块本身不因为"选中"而变形，只是外圈标出"当前是这个"。
 *
 * 描边色用 `onSurface`（浅色下近黑、深色下近白）：不写死黑色，
 * 否则深色主题下选中态就看不见了。
 */
@Composable
private fun AccentSwatch(
    color: AccentColor,
    selected: Boolean,
    onClick: () -> Unit,
) {
    // 色块展示的是**当前主题模式下**的那个档位（深色下用提亮过的那一档）
    val dark = LocalIsDarkTheme.current
    val swatchDesc = stringResource(R.string.a11y_accent_color, color.label)
    Box(
        modifier = Modifier.size(30.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(color.primary(dark)),
        )
        if (selected) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape),
            )
        }
        /*
         * 点击层单独一个**圆形**节点，而且放在最上面。
         *
         * ⚠️ 不能把 `clickable` 挂到外层 Box 上：水波纹的形状就是**节点的裁剪形状**，
         * 而外层恰恰**不能裁剪**（选中那圈描边是外溢到 30dp 之外的，裁了就会缺一圈）——
         * 于是波纹就成了一个方块。这里让一层 30dp 的圆来吃点击，波纹自然是圆的。
         */
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(CircleShape)
                .semantics { contentDescription = swatchDesc }
                .clickable(onClick = onClick),
        )
    }
}
