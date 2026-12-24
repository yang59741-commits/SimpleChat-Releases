package com.simplechat.app.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.settings.assistant.ProposalCardStatus
import com.simplechat.app.settings.assistant.SettingsAssistantMessage
import com.simplechat.app.settings.assistant.SettingsAssistantRole
import com.simplechat.app.settings.assistant.SettingsAssistantUiState
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingCatalogSearchHit
import com.simplechat.app.settings.catalog.SettingCategory
import com.simplechat.app.settings.catalog.SettingDescriptor
import com.simplechat.app.settings.catalog.SettingHealthItem
import com.simplechat.app.settings.catalog.SettingHealthSeverity
import com.simplechat.app.settings.catalog.SettingProposalItem
import com.simplechat.app.settings.catalog.SettingRejectedItem
import com.simplechat.app.settings.catalog.SettingRiskLevel
import com.simplechat.app.settings.catalog.SettingRollbackEntry
import com.simplechat.app.settings.catalog.SettingScope
import com.simplechat.app.settings.catalog.SettingValueSpec
import com.simplechat.app.settings.catalog.SettingsChangeProposal
import com.simplechat.app.settings.catalog.SettingsNavigationAction
import com.simplechat.app.settings.catalog.SettingsUndoSnapshot
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.ChatComposerPill
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.MenuShape
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.WobblyCircleShape
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode

// ══════════════════════════════════════════════════════════
//  1. 「更多」设置页顶部入口效果
// ══════════════════════════════════════════════════════════

@Preview(
    name = "1. More settings entry · day",
    locale = "zh",
    widthDp = 390,
    heightDp = 844,
    showBackground = true,
)
@Composable
private fun PreviewSettingsEntryInMorePage() {
    SimpleChatTheme(themeMode = ThemeMode.LIGHT) {
        val colors = LocalChatColors.current
        Column(
            modifier = Modifier
                .fillMaxSize()
                .paper(),
        ) {
            SettingsTopBar(title = stringResource(R.string.tab_more))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                Spacer(Modifier.size(4.dp))
                SettingsSearchAssistantBar(
                    query = "",
                    onQueryChange = {},
                    hits = emptyList(),
                    onOpenAssistant = {},
                    onNavigate = { _, _ -> },
                    issueCount = 1,
                )

                SettingsSectionLabel(stringResource(R.string.settings_group_models))

                SettingsCard {
                    SettingsActionRow(
                        label = stringResource(R.string.services_import),
                        hint = stringResource(R.string.services_import_hint),
                        onClick = {},
                    )
                }

                Spacer(Modifier.size(12.dp))

                SettingsCard {
                    SettingsNavRow(
                        icon = AppIcons.Server,
                        label = stringResource(R.string.settings_api),
                        value = "DeepSeek · deepseek-chat",
                        onClick = {},
                    )
                    RowDivider()
                    SettingsNavRow(
                        icon = AppIcons.Key,
                        label = stringResource(R.string.settings_services),
                        value = null,
                        onClick = {},
                    )
                    RowDivider()
                    SettingsNavRow(
                        icon = AppIcons.Network,
                        label = stringResource(R.string.settings_network),
                        value = "全部直连",
                        onClick = {},
                    )
                    RowDivider()
                    SettingsNavRow(
                        icon = AppIcons.Sliders,
                        label = stringResource(R.string.settings_mcp),
                        value = "3 个工具",
                        onClick = {},
                    )
                    RowDivider()
                    SettingsNavRow(
                        icon = AppIcons.Wallet,
                        label = stringResource(R.string.balance_title),
                        value = "¥42.80",
                        onClick = {},
                    )
                }

                SettingsSectionLabel(stringResource(R.string.settings_group_chat))

                SettingsCard {
                    SettingsNavRow(
                        icon = AppIcons.Prompt,
                        label = stringResource(R.string.settings_presets),
                        value = "2 套",
                        onClick = {},
                    )
                    RowDivider()
                    SettingsSwitchRow(
                        icon = AppIcons.Collapse,
                        label = stringResource(R.string.settings_auto_compact),
                        hint = "估算接近 96K 时自动压缩",
                        checked = true,
                        onCheckedChange = {},
                    )
                }
            }

            PreviewBottomTabBar(selectedIndex = 3, outline = colors.outline)
        }
    }
}

// ══════════════════════════════════════════════════════════
//  2. 聊天页入口（顶栏菜单 + 报错排查/回退 Banner + /setting 浮条）
// ══════════════════════════════════════════════════════════

@Preview(
    name = "2. Chat slash & top menu · day",
    locale = "zh",
    widthDp = 390,
    heightDp = 844,
    showBackground = true,
)
@Composable
private fun PreviewChatSlashAndTopMenuEntries() {
    SimpleChatTheme(themeMode = ThemeMode.LIGHT) {
        val colors = LocalChatColors.current
        val namePillShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 17.dp to 17.dp)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .paper(),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // ── 复刻 ChatTopBar ──
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp),
                ) {
                    TopBarCircleButton(
                        icon = AppIcons.MenuShort,
                        contentDescription = "",
                        onClick = {},
                        modifier = Modifier.align(Alignment.TopStart),
                    )

                    Column(
                        modifier = Modifier.align(Alignment.TopCenter),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .hardShadow(CircleShape, offsetX = 2.dp, offsetY = 3.dp)
                                .crayonBorder(CircleShape, width = 1.8.dp, seed = 9),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(CircleShape)
                                    .paper(colors.pageBackground)
                                    .padding(3.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    painter = painterResource(R.drawable.settings_assistant_engineer),
                                    contentDescription = stringResource(R.string.settings_assistant_title),
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .hardShadow(namePillShape, offsetX = 2.dp, offsetY = 3.dp)
                                .background(colors.card, namePillShape)
                                .crayonBorder(namePillShape, width = 1.6.dp, seed = 5)
                                .padding(horizontal = 13.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.assistant_default_name),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.align(Alignment.TopEnd),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        TopBarCircleButton(AppIcons.Phone, "", {})
                        TopBarCircleButton(AppIcons.More, "", {})
                    }
                }

                // ── 真实对话内容区 ──
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        Box(
                            modifier = Modifier
                                .hardShadow(SketchShapes.UserBubble, offsetX = 2.dp, offsetY = 3.dp)
                                .background(colors.userBubble, SketchShapes.UserBubble)
                                .crayonBorder(SketchShapes.UserBubble, color = colors.userBubbleLine, width = 1.4.dp)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Text(
                                text = "帮我把这一章的结尾改得更有悬念一点。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onUserBubble,
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.86f)
                            .hardShadow(SketchShapes.AiBubble, offsetX = 2.dp, offsetY = 3.dp)
                            .background(colors.aiBubble, SketchShapes.AiBubble)
                            .crayonBorder(SketchShapes.AiBubble, color = colors.crayonLine.copy(alpha = 0.45f), width = 1.3.dp)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = "可以在雨声停歇的那一秒，让门外的脚步声反向离去，同时桌上那封未拆的信悄悄滑落一角……",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                // ── V3 报错 Banner（含「帮我排查」+「回退上次设置」）──
                ChatTroubleshootBanner(
                    message = "请求失败（400）：当前协议通道不支持所选推理参数",
                    onDismiss = {},
                    onTroubleshoot = {},
                    onRollback = {},
                )

                // ── 输入 /setting 时浮现的斜杠提示条 ──
                ChatSlashSettingBanner(
                    onOpenAssistant = {},
                    extractedPrompt = "帮我配一个省钱又能联网的日常模式",
                    onDismiss = {},
                )

                Spacer(Modifier.size(4.dp))

                // ── 复刻 InputBar 胶囊与输入栏 ──
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PreviewComposerChip(
                            icon = AppIcons.Brain,
                            label = "思考 · high",
                            selected = true,
                            trailingChevron = true,
                        )
                        PreviewComposerChip(
                            icon = AppIcons.Globe,
                            label = stringResource(R.string.web_search),
                            selected = false,
                        )
                        Spacer(Modifier.weight(1f))
                        PreviewComposerChip(
                            icon = AppIcons.Collapse,
                            label = "12%",
                            selected = false,
                        )
                    }

                    ChatComposerPill {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier.size(40.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = AppIcons.Add,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            Text(
                                text = "/setting 帮我配个省钱日常模式",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .background(MaterialTheme.colorScheme.primary, WobblyCircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = AppIcons.ArrowUp,
                                    contentDescription = null,
                                    tint = colors.card,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.size(8.dp))
                PreviewBottomTabBar(selectedIndex = 0, outline = colors.outline)
            }

            // ── 展开态顶栏「···」菜单（内联绘制以确保 Preview 稳定渲染）──
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 66.dp, end = 16.dp)
                    .width(188.dp)
                    .hardShadow(MenuShape, offsetX = 3.dp, offsetY = 4.dp)
                    .clip(MenuShape)
                    .background(colors.menuBackground)
                    .crayonBorder(MenuShape, color = colors.crayonLine.copy(alpha = 0.65f), width = 1.4.dp, seed = 23)
                    .padding(vertical = 6.dp),
            ) {
                PreviewMenuItemRow(AppIcons.MessageSquarePlus, stringResource(R.string.topbar_new_chat), accent = false)
                PreviewMenuItemRow(AppIcons.Wand, stringResource(R.string.attach_generate_image), accent = false)
                DashedDivider(modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp), color = colors.divider, width = 1.dp)
                PreviewMenuItemRow(AppIcons.WrenchScrewdriver, stringResource(R.string.settings_assistant_title), accent = true)
            }
        }
    }
}

// ══════════════════════════════════════════════════════════
//  3a. 独立设置助手 Sheet：在线默认首页态（Help 2D 立体字标 + 螺帽快捷问）
// ══════════════════════════════════════════════════════════

@Preview(
    name = "3a. Assistant Help hero home · day",
    locale = "zh",
    widthDp = 390,
    heightDp = 844,
    showBackground = true,
)
@Composable
private fun PreviewSettingsAssistantOnlineHomeDay() {
    SimpleChatTheme(themeMode = ThemeMode.LIGHT) {
        val state = SettingsAssistantUiState(
            hasApiKey = true,
            activeModelLabel = "DeepSeek · deepseek-chat",
            activeConversationTitle = "长篇小说·第一章",
            healthItems = emptyList(),
        )
        PreviewSheetBackdrop {
            SettingsAssistantSheetContent(
                state = state,
                inputText = "",
                onInputTextChange = {},
                onSend = {},
                onStop = {},
                onClear = {},
                onDismiss = {},
                onLocalSearchChange = {},
                onApplyProposal = { _, _ -> },
                onDismissProposal = {},
                onUndoProposal = { _, _ -> },
                onNavigate = { _, _ -> },
            )
        }
    }
}

@Preview(
    name = "3b. Assistant Help hero home · night",
    locale = "zh",
    widthDp = 390,
    heightDp = 844,
    showBackground = true,
)
@Composable
private fun PreviewSettingsAssistantOnlineHomeNight() {
    SimpleChatTheme(themeMode = ThemeMode.DARK) {
        val state = SettingsAssistantUiState(
            hasApiKey = true,
            activeModelLabel = "DeepSeek · deepseek-chat",
            activeConversationTitle = "长篇小说·第一章",
            healthItems = emptyList(),
        )
        PreviewSheetBackdrop {
            SettingsAssistantSheetContent(
                state = state,
                inputText = "",
                onInputTextChange = {},
                onSend = {},
                onStop = {},
                onClear = {},
                onDismiss = {},
                onLocalSearchChange = {},
                onApplyProposal = { _, _ -> },
                onDismissProposal = {},
                onUndoProposal = { _, _ -> },
                onNavigate = { _, _ -> },
            )
        }
    }
}

// ══════════════════════════════════════════════════════════
//  3c. 独立设置助手 Sheet：冷启动 / 无 Key 离线首页态
// ══════════════════════════════════════════════════════════

@Preview(
    name = "3. Assistant offline home · day",
    locale = "zh",
    widthDp = 390,
    heightDp = 844,
    showBackground = true,
)
@Composable
private fun PreviewSettingsAssistantOfflineHome() {
    SimpleChatTheme(themeMode = ThemeMode.LIGHT) {
        val state = SettingsAssistantUiState(
            hasApiKey = false,
            healthItems = listOf(
                SettingHealthItem(
                    id = "no_api_key",
                    severity = SettingHealthSeverity.ERROR,
                    title = "尚未配置主聊天 API Key",
                    detail = "配好密钥即可正常对话，并解锁模型自动诊断与修改提案。",
                    route = AppSettingRoute.API,
                    actionLabel = "去 API 配置",
                ),
                SettingHealthItem(
                    id = "web_search_missing_key",
                    severity = SettingHealthSeverity.WARNING,
                    title = "已开启联网搜索，但没有可用的搜索密钥",
                    detail = "请配置 Tavily 或博查（Bocha）密钥，或在 API 设置中配置 DeepSeek 官方连接。官方搜索只发送关键词，单独按量计费。",
                    route = AppSettingRoute.SERVICES,
                    actionLabel = "去模型与多模态服务",
                ),
            ),
            localSearchQuery = "温度",
            localSearchHits = listOf(
                SettingCatalogSearchHit(
                    descriptor = SettingDescriptor(
                        key = "chat.temperature",
                        category = SettingCategory.CHAT_SAMPLING,
                        titleZh = "温度 (temperature)",
                        titleEn = "Temperature",
                        summaryZh = "控制回复随机度，开启深度思考时静默失效",
                        summaryEn = "Controls sampling randomness",
                        keywords = listOf("温度", "temperature"),
                        scope = SettingScope.GLOBAL,
                        riskLevel = SettingRiskLevel.L1_SAFE,
                        valueSpec = SettingValueSpec.FloatRange(0f, 2f),
                        route = AppSettingRoute.CHAT_PANEL_SETTINGS,
                    ),
                    currentDisplay = "1.00",
                    score = 10f,
                ),
                SettingCatalogSearchHit(
                    descriptor = SettingDescriptor(
                        key = "chat.reasoning_level",
                        category = SettingCategory.CHAT_SAMPLING,
                        titleZh = "思考强度",
                        titleEn = "Reasoning Level",
                        summaryZh = "关闭 / high / max 三档推理深度",
                        summaryEn = "Thinking effort level",
                        keywords = listOf("思考", "温度"),
                        scope = SettingScope.GLOBAL,
                        riskLevel = SettingRiskLevel.L1_SAFE,
                        valueSpec = SettingValueSpec.EnumChoice(emptyList()),
                        route = AppSettingRoute.CHAT_PANEL_THINKING,
                    ),
                    currentDisplay = "high",
                    score = 7f,
                ),
            ),
        )

        PreviewSheetBackdrop {
            SettingsAssistantSheetContent(
                state = state,
                inputText = "",
                onInputTextChange = {},
                onSend = {},
                onStop = {},
                onClear = {},
                onDismiss = {},
                onLocalSearchChange = {},
                onApplyProposal = { _, _ -> },
                onDismissProposal = {},
                onUndoProposal = { _, _ -> },
                onNavigate = { _, _ -> },
            )
        }
    }
}

// ══════════════════════════════════════════════════════════
//  4a. 独立设置助手 Sheet：跨页多参数提案确认卡（日间）
// ══════════════════════════════════════════════════════════

@Preview(
    name = "4a. Assistant proposal · day",
    locale = "zh",
    widthDp = 390,
    heightDp = 844,
    showBackground = true,
)
@Composable
private fun PreviewSettingsAssistantProposalDay() {
    SimpleChatTheme(themeMode = ThemeMode.LIGHT) {
        val proposal = sampleMultiParamProposal()
        val state = SettingsAssistantUiState(
            hasApiKey = true,
            activeModelLabel = "DeepSeek · deepseek-chat",
            activeConversationTitle = "长篇小说·第一章",
            messages = listOf(
                SettingsAssistantMessage(
                    id = "u1",
                    role = SettingsAssistantRole.USER,
                    text = "帮我配省钱又带联网的日常模式，顺便把 API Key 换成 sk-test",
                ),
                SettingsAssistantMessage(
                    id = "a1",
                    role = SettingsAssistantRole.ASSISTANT,
                    text = "已整理 2 项跨全局与当前会话的修改提案；API Key 属 L3 红线已自动拦截。",
                    proposals = listOf(proposal),
                ),
            ),
            proposalStatuses = mapOf(proposal.id to ProposalCardStatus.PENDING),
        )

        PreviewSheetBackdrop {
            SettingsAssistantSheetContent(
                state = state,
                inputText = "",
                onInputTextChange = {},
                onSend = {},
                onStop = {},
                onClear = {},
                onDismiss = {},
                onLocalSearchChange = {},
                onApplyProposal = { _, _ -> },
                onDismissProposal = {},
                onUndoProposal = { _, _ -> },
                onNavigate = { _, _ -> },
            )
        }
    }
}

// ══════════════════════════════════════════════════════════
//  4b. 独立设置助手 Sheet：已应用 + 原地一键撤销 + 密钥护栏（夜间）
// ══════════════════════════════════════════════════════════

@Preview(
    name = "4b. Assistant proposal & undo · night",
    locale = "zh",
    widthDp = 390,
    heightDp = 844,
    showBackground = true,
)
@Composable
private fun PreviewSettingsAssistantProposalNight() {
    SimpleChatTheme(themeMode = ThemeMode.DARK) {
        val proposal = sampleAppliedNightProposal()
        val undoSnapshot = SettingsUndoSnapshot(
            id = "undo-1",
            summary = "省钱联网日常模式",
            entries = listOf(
                SettingRollbackEntry(
                    key = "chat.web_search",
                    scope = SettingScope.GLOBAL,
                    conversationId = null,
                    previousRawValue = "false",
                    title = "智能联网搜索",
                    previousDisplay = "关闭",
                ),
            ),
            isConnectivityCritical = true,
        )
        val state = SettingsAssistantUiState(
            hasApiKey = true,
            activeModelLabel = "DeepSeek · deepseek-chat",
            activeConversationTitle = "长篇小说·第一章",
            messages = listOf(
                SettingsAssistantMessage(
                    id = "u1",
                    role = SettingsAssistantRole.USER,
                    text = "切到省钱日常模式并开联网，帮我改下密钥",
                ),
                SettingsAssistantMessage(
                    id = "a1",
                    role = SettingsAssistantRole.ASSISTANT,
                    text = "已应用省钱联网日常模式，随时可原地撤销。",
                    usedFallbackMode = true,
                    proposals = listOf(proposal),
                ),
            ),
            proposalStatuses = mapOf(proposal.id to ProposalCardStatus.APPLIED),
            proposalUndoSnapshots = mapOf(proposal.id to undoSnapshot),
            proposalFeedback = mapOf(proposal.id to "已应用 2 项设置，随时可原地撤销。"),
        )

        PreviewSheetBackdrop {
            SettingsAssistantSheetContent(
                state = state,
                inputText = "sk-demo1234567890abcd",
                onInputTextChange = {},
                onSend = {},
                onStop = {},
                onClear = {},
                onDismiss = {},
                onLocalSearchChange = {},
                onApplyProposal = { _, _ -> },
                onDismissProposal = {},
                onUndoProposal = { _, _ -> },
                onNavigate = { _, _ -> },
            )
        }
    }
}

// ── Preview 共享辅助组件与假数据 ─────────────────────────────

@Composable
private fun PreviewSheetBackdrop(
    content: @Composable () -> Unit,
) {
    val colors = LocalChatColors.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .paper()
            .background(colors.scrim),
        contentAlignment = Alignment.BottomCenter,
    ) {
        SettingsAssistantSheetShell(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.94f)
                .padding(start = 8.dp, end = 8.dp + 3.dp, bottom = 8.dp + 4.dp),
            content = content,
        )
    }
}

@Composable
private fun PreviewComposerChip(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    trailingChevron: Boolean = false,
) {
    val colors = LocalChatColors.current
    val fg = if (selected) colors.sayText else MaterialTheme.colorScheme.onBackground
    Row(
        modifier = Modifier
            .background(if (selected) colors.capsuleSelected else colors.card, SketchShapes.Chip)
            .crayonBorder(SketchShapes.Chip, color = colors.crayonLine, width = 1.5.dp, seed = 21)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
            color = fg,
            maxLines = 1,
        )
        if (trailingChevron) {
            Icon(AppIcons.ChevronDown, contentDescription = null, tint = fg, modifier = Modifier.size(12.dp))
        }
    }
}

@Composable
private fun PreviewMenuItemRow(
    icon: ImageVector,
    label: String,
    accent: Boolean,
) {
    val tint = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = tint,
            maxLines = 1,
        )
    }
}

@Composable
private fun PreviewBottomTabBar(
    selectedIndex: Int,
    outline: Color,
) {
    val colors = LocalChatColors.current
    val tabs = listOf(
        AppIcons.TabChat to stringResource(R.string.tab_chat),
        AppIcons.TabMemory to stringResource(R.string.tab_memory),
        AppIcons.TabMedication to stringResource(R.string.tab_medication),
        AppIcons.TabMore to stringResource(R.string.tab_more),
    )
    Column(modifier = Modifier.fillMaxWidth().paper()) {
        DashedDivider(color = outline, width = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { idx, (icon, label) ->
                val selected = idx == selectedIndex
                val fg = if (selected) MaterialTheme.colorScheme.primary else colors.inactiveTab
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(21.dp))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = fg,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private fun sampleMultiParamProposal(): SettingsChangeProposal = SettingsChangeProposal(
    id = "prop-day-1",
    summary = "省钱联网日常模式（跨全局与当前会话）",
    items = listOf(
        SettingProposalItem(
            id = "i1",
            key = "chat.web_search",
            title = "智能联网搜索",
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            route = AppSettingRoute.API,
            oldValueRaw = "false",
            oldValueDisplay = "关闭",
            newValueRaw = "true",
            newValueDisplay = "开启",
            reason = "实时检索最新信息",
            impactNote = "明确要求联网并给出简短主题时，应用会先搜再答。Tavily 和博查都没有可用密钥时才尝试 DeepSeek 独立搜索，只发送搜索词，单独按量计费。",
        ),
        SettingProposalItem(
            id = "i2",
            key = "conversation.compaction_mode",
            title = "压缩风格覆盖",
            scope = SettingScope.CONVERSATION,
            riskLevel = SettingRiskLevel.L1_SAFE,
            route = AppSettingRoute.CHAT_PANEL_STATS,
            oldValueRaw = "AUTO",
            oldValueDisplay = "自动",
            newValueRaw = "LITERARY",
            newValueDisplay = "文学长篇",
            reason = "长篇小说保留情节与人设细节",
        ),
    ),
    rejected = listOf(
        SettingRejectedItem(
            key = "api.key",
            reason = "API 密钥属于 L3 高危项，永不允许模型修改",
            suggestedRoute = AppSettingRoute.API_KEYS,
        ),
    ),
)

private fun sampleAppliedNightProposal(): SettingsChangeProposal = SettingsChangeProposal(
    id = "prop-night-1",
    summary = "省钱联网日常模式（已应用）",
    items = listOf(
        SettingProposalItem(
            id = "n1",
            key = "chat.web_search",
            title = "智能联网搜索",
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            route = AppSettingRoute.API,
            oldValueRaw = "false",
            oldValueDisplay = "关闭",
            newValueRaw = "true",
            newValueDisplay = "开启",
            reason = "日常问答自动补充实时检索",
            isConnectivityCritical = true,
        ),
        SettingProposalItem(
            id = "n2",
            key = "conversation.memory_paused",
            title = "暂停本会话长期记忆",
            scope = SettingScope.CONVERSATION,
            riskLevel = SettingRiskLevel.L1_SAFE,
            route = AppSettingRoute.CHAT_PANEL_SETTINGS,
            oldValueRaw = "false",
            oldValueDisplay = "开启提取",
            newValueRaw = "true",
            newValueDisplay = "已暂停",
            reason = "小说创作不混入个人现实记忆",
        ),
    ),
)
