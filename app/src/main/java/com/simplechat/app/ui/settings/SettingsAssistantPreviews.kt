package com.simplechat.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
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
import com.simplechat.app.settings.catalog.SettingsUndoSnapshot
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode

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
