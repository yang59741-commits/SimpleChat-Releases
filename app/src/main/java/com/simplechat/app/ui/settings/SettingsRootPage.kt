package com.simplechat.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.simplechat.app.net.NetworkPreferences
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.theme.AccentColor
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.ThemeMode
import com.simplechat.app.ui.theme.primary

@Composable
internal fun SettingsRootPage(
    stored: StoredSettings,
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
) {
    var capMenuOpen by remember { mutableStateOf(false) }
    var themeMenuOpen by remember { mutableStateOf(false) }
    var accentMenuOpen by remember { mutableStateOf(false) }
    var languageMenuOpen by remember { mutableStateOf(false) }
    val balance by balanceController.state.collectAsState()
    val deepSeek by deepSeekBalance.state.collectAsState()

    // ── 模型与服务：先能连上，才谈得上别的 ──
    SettingsSectionLabel(stringResource(R.string.settings_group_models))

    SettingsCard {
        SettingsActionRow(
            label = stringResource(R.string.services_import),
            hint = stringResource(R.string.services_import_hint),
            onClick = onImportServiceConfig,
        )
    }
    Spacer(Modifier.size(12.dp))

    SettingsCard {
        SettingsNavRow(
            icon = AppIcons.Server,
            label = stringResource(R.string.settings_api),
            value = null,
            onClick = { onOpen(SettingsPage.API) },
        )
        RowDivider()
        SettingsNavRow(
            icon = AppIcons.Key,
            label = stringResource(R.string.settings_services),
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
        BalanceNavRow(
            state = balance,
            deepSeek = deepSeek,
            deepSeekCurrency = DeepSeekCurrencyMode.fromId(stored.deepSeekCurrencyId).resolvedCode(),
            onClick = { onOpen(SettingsPage.BALANCE) },
        )
    }

    // ── 对话：影响每一轮回答的东西 ──
    SettingsSectionLabel(stringResource(R.string.settings_group_chat))

    SettingsCard {
        SettingsNavRow(
            icon = AppIcons.Edit,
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
                onClick = onBackfillSummaries,
            )
        }

        RowDivider()

        SettingsSwitchRow(
            icon = AppIcons.Search,
            label = stringResource(R.string.settings_recent_directory),
            hint = stringResource(R.string.settings_recent_directory_hint),
            checked = stored.recentDirectory,
            onCheckedChange = onToggleRecentDirectory,
        )

        RowDivider()

        SettingsSwitchRow(
            icon = AppIcons.Collapse,
            label = stringResource(R.string.settings_auto_compact),
            hint = stringResource(
                R.string.settings_auto_compact_hint,
                TokenEstimate.format(ContextBudget.compactThreshold(stored.contextCapTokens)),
            ),
            checked = stored.autoCompact,
            onCheckedChange = onToggleAutoCompact,
        )

        RowDivider()

        // 展示上限：四档；压缩线固定为它的 2/3，所以只需要选这一个数
        Box {
            SettingsNavRow(
                icon = AppIcons.Sliders,
                label = stringResource(R.string.settings_context_cap),
                value = TokenEstimate.format(stored.contextCapTokens),
                onClick = { capMenuOpen = true },
            )
            AppMenu(
                expanded = capMenuOpen,
                onDismissRequest = { capMenuOpen = false },
            ) {
                ContextBudget.CAP_PRESETS.forEach { cap ->
                    AppMenuItem(
                        label = stringResource(
                            R.string.context_cap_option,
                            TokenEstimate.format(cap),
                            TokenEstimate.format(ContextBudget.compactThreshold(cap)),
                        ),
                        selected = cap == stored.contextCapTokens,
                        onClick = {
                            capMenuOpen = false
                            onContextCapChange(cap)
                        },
                    )
                }
            }
        }

        RowDivider()

        SettingsSwitchRow(
            icon = AppIcons.Collapse,
            label = stringResource(R.string.settings_auto_collapse),
            checked = stored.autoCollapseThinking,
            onCheckedChange = onToggleAutoCollapse,
        )

        RowDivider()

        // 朗读音色：系统 TTS 引擎提供，进二级页挑选（见 VoicePage）
        SettingsNavRow(
            icon = AppIcons.Volume,
            label = stringResource(R.string.tts_voice),
            value = stored.ttsVoiceLabel.ifBlank { stringResource(R.string.tts_voice_default) },
            onClick = { onOpen(SettingsPage.VOICE) },
        )
    }

    // ── 个性化：只影响观感 ──
    SettingsSectionLabel(stringResource(R.string.settings_group_personal))

    var profileSheetOpen by remember { mutableStateOf(false) }
    if (profileSheetOpen) {
        com.simplechat.app.ui.common.AssistantProfileSheet(onDismiss = { profileSheetOpen = false })
    }

    SettingsCard {
        // 助手形象：聊天页顶上的头像和名字
        SettingsNavRow(
            icon = AppIcons.Users,
            label = stringResource(R.string.assistant_profile),
            value = com.simplechat.app.ui.common.rememberAssistantProfile().name,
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
            value = stringResource(
                fontSizeSteps
                    .minByOrNull { kotlin.math.abs(it.first - stored.fontScale) }
                    ?.second ?: R.string.font_step_standard,
            ),
            onClick = { onOpen(SettingsPage.FONT) },
        )
    }

    // ── 数据 ──
    SettingsSectionLabel(stringResource(R.string.settings_group_data))

    SettingsCard {
        SettingsNavRow(
            icon = AppIcons.Database,
            label = stringResource(R.string.settings_data),
            value = stringResource(R.string.settings_data_summary),
            onClick = { onOpen(SettingsPage.DATA) },
        )
    }

    SettingsSectionLabel(stringResource(R.string.settings_about))

    SettingsCard {
        SettingsNavRow(
            icon = AppIcons.Info,
            label = stringResource(R.string.settings_about_title),
            value = null,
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
