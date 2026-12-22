package com.simplechat.app.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.booleanResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.memory.MemoryRules
import com.simplechat.app.settings.assistant.ProposalCardStatus
import com.simplechat.app.settings.assistant.SettingsAssistantMessage
import com.simplechat.app.settings.assistant.SettingsAssistantRole
import com.simplechat.app.settings.assistant.SettingsAssistantUiState
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingHealthItem
import com.simplechat.app.settings.catalog.SettingHealthSeverity
import com.simplechat.app.settings.catalog.SettingProposalItem
import com.simplechat.app.settings.catalog.SettingRejectedItem
import com.simplechat.app.settings.catalog.SettingRiskLevel
import com.simplechat.app.settings.catalog.SettingsChangeProposal
import com.simplechat.app.settings.catalog.SettingsNavigationAction
import com.simplechat.app.settings.catalog.SettingsUndoSnapshot
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.ChatComposerPill
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SheetHandle
import com.simplechat.app.ui.common.JournalSheetWindow
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.WobblyCircleShape
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.dashedBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.CrayonGrapeDark
import com.simplechat.app.ui.theme.CrayonGrapeLight
import com.simplechat.app.ui.theme.CrayonMossDark
import com.simplechat.app.ui.theme.CrayonMossLight
import com.simplechat.app.ui.theme.CrayonSkyDark
import com.simplechat.app.ui.theme.CrayonSkyLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme

private val AssistantSheetShape = SketchShape(26.dp to 26.dp, 30.dp to 30.dp, 24.dp to 24.dp, 28.dp to 28.dp)

/**
 * 独立隔离的「设置助手」底部手账弹层。
 *
 * - 不写入主聊天 `messages` 表，不进入长期记忆提取与周刊；
 * - 离线/无 API Key 时自动退化为本地检索 + 离线配置体检 + Deep Link 直达；
 * - 模型变更一律采用 Proposal-Only 确认卡片 + 本地快照一键撤销，L3 密钥与地址永不开放写权限。
 */
@Composable
fun SettingsAssistantSheet(
    state: SettingsAssistantUiState,
    onSend: (String) -> Unit,
    onRecipe: ((Int, String) -> Unit)? = null,
    onStop: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
    onLocalSearchChange: (String) -> Unit,
    onApplyProposal: (proposal: SettingsChangeProposal, selectedItemIds: Set<String>) -> Unit,
    onDismissProposal: (proposalId: String) -> Unit,
    onUndoProposal: (proposalId: String, snapshot: SettingsUndoSnapshot) -> Unit,
    onNavigate: (route: AppSettingRoute, highlightKey: String?) -> Unit,
    modifier: Modifier = Modifier,
    onRollbackConnectivity: ((SettingsUndoSnapshot) -> Unit)? = null,
    onDismissPrefilledError: (() -> Unit)? = null,
    containsCredential: (String) -> Boolean = { MemoryRules.containsCredential(it) },
) {
    val colors = LocalChatColors.current
    var inputText by rememberSaveable { mutableStateOf("") }

    JournalSheetWindow(onDismiss = onDismiss, modifier = modifier, scrim = colors.scrim) { handle, dismiss ->
        PageGuide(TourChapter.ASSISTANT, ready = !state.streaming && state.prefilledErrorBanner.isNullOrBlank())
        SettingsAssistantSheetShell(
            handle = handle,
            modifier = Modifier
                .widthIn(max = Space.ContentMaxWidth)
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .padding(start = 8.dp, end = 8.dp + 3.dp, bottom = 8.dp + 4.dp),
        ) {
            SettingsAssistantSheetContent(
                state = state,
                onRecipe = onRecipe,
                inputText = inputText,
                onInputTextChange = { inputText = it },
                onSend = { prompt ->
                    val clean = prompt.trim()
                    if (clean.isNotEmpty() && !containsCredential(clean)) {
                        if (inputText.trim() == clean) inputText = ""
                        onSend(clean)
                    }
                },
                onStop = onStop,
                onClear = {
                    inputText = ""
                    onClear()
                },
                onDismiss = dismiss,
                onLocalSearchChange = onLocalSearchChange,
                onApplyProposal = onApplyProposal,
                onDismissProposal = onDismissProposal,
                onUndoProposal = onUndoProposal,
                onNavigate = onNavigate,
                onRollbackConnectivity = onRollbackConnectivity,
                onDismissPrefilledError = onDismissPrefilledError,
                containsCredential = containsCredential,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** 底部手账弹层外壳：抓手 + 硬投影 + 暖纸面底色，供真实 Dialog 与 `@Preview` 复用。 */
@Composable
internal fun SettingsAssistantSheetShell(
    modifier: Modifier = Modifier,
    handle: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = LocalChatColors.current
    Column(
        modifier = modifier
            .hardShadow(AssistantSheetShape, cacheMask = false)
            .clip(AssistantSheetShape)
            .paper(colors.pageBackground)
            .crayonBorder(
                shape = AssistantSheetShape,
                color = colors.crayonLine.copy(alpha = 0.45f),
                width = 1.4.dp,
                seed = 41,
            )
            .clickable(interactionSource = null, indication = null, onClick = {}),
    ) {
        SheetHandle(handle.align(Alignment.CenterHorizontally))
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            content()
        }
    }
}

/**
 * 设置助手弹层纯状态内容体，便于真实运行与 Compose `@Preview` 零副作用直出。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsAssistantSheetContent(
    state: SettingsAssistantUiState,
    inputText: String,
    onInputTextChange: (String) -> Unit,
    onSend: (String) -> Unit,
    onRecipe: ((Int, String) -> Unit)? = null,
    onStop: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
    onLocalSearchChange: (String) -> Unit,
    onApplyProposal: (proposal: SettingsChangeProposal, selectedItemIds: Set<String>) -> Unit,
    onDismissProposal: (proposalId: String) -> Unit,
    onUndoProposal: (proposalId: String, snapshot: SettingsUndoSnapshot) -> Unit,
    onNavigate: (route: AppSettingRoute, highlightKey: String?) -> Unit,
    modifier: Modifier = Modifier,
    onRollbackConnectivity: ((SettingsUndoSnapshot) -> Unit)? = null,
    onDismissPrefilledError: (() -> Unit)? = null,
    containsCredential: (String) -> Boolean = { MemoryRules.containsCredential(it) },
) {
    val colors = LocalChatColors.current
    val isCjk = booleanResource(R.bool.ui_is_cjk)
    val listState = rememberLazyListState()

    val lastMsgTailLength = state.messages.lastOrNull()?.let { it.text.length + it.proposals.size * 100 } ?: 0
    LaunchedEffect(state.messages.size, lastMsgTailLength) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    val credentialDetected = remember(inputText) {
        inputText.isNotBlank() && containsCredential(inputText)
    }

    Column(modifier = modifier.fillMaxSize()) {
        // ── 顶部栏：标题 + 隔离副标 + 清空/关闭 ──
        AssistantHeader(
            state = state,
            isCjk = isCjk,
            onClear = onClear,
            onDismiss = onDismiss,
        )

        DashedDivider(
            modifier = Modifier.padding(horizontal = 14.dp),
            color = colors.outline,
            width = 1.5.dp,
        )

        // ── 报错排查上下文提示 / 连通性断连回滚护栏 ──
        if (!state.prefilledErrorBanner.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .background(colors.danger.copy(alpha = 0.10f), SoftShape)
                    .crayonBorder(SoftShape, color = colors.danger.copy(alpha = 0.45f), width = 1.1.dp, seed = 51)
                    .padding(horizontal = 11.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Info,
                    contentDescription = null,
                    tint = colors.danger,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = state.prefilledErrorBanner,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.dangerText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (onDismissPrefilledError != null) {
                    IconCircleButton(
                        icon = AppIcons.Close,
                        contentDescription = stringResource(R.string.chat_banner_close),
                        onClick = onDismissPrefilledError,
                        size = 24.dp,
                        iconSize = 13.dp,
                        background = Color.Transparent,
                        tint = colors.dangerText,
                    )
                }
            }
        }

        val connectivityUndo = state.lastConnectivityUndo
        if (connectivityUndo != null && onRollbackConnectivity != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 5.dp)
                    .background(colors.warning.copy(alpha = 0.12f), SoftShape)
                    .crayonBorder(SoftShape, color = colors.warning.copy(alpha = 0.55f), width = 1.1.dp, seed = 53)
                    .padding(horizontal = 11.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = connectivityUndo.summary.ifBlank {
                        stringResource(R.string.settings_assistant_banner_rollback)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.warningText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                CapsuleButton(
                    text = stringResource(R.string.settings_assistant_banner_rollback),
                    leadingIcon = AppIcons.Refresh,
                    selected = true,
                    onClick = { onRollbackConnectivity(connectivityUndo) },
                )
            }
        }

        // ── 主内容区 + 透明渐隐悬浮输入栏（对齐主聊天页，杜绝展开卡与输入栏硬裁切重叠） ──
        val density = LocalDensity.current
        var composerHeightPx by remember { mutableIntStateOf(0) }
        val composerHeightDp = if (composerHeightPx > 0) {
            with(density) { composerHeightPx.toDp() }
        } else {
            if (credentialDetected) 186.dp else 72.dp
        }
        val listBottomPadding = composerHeightDp + 18.dp
        val fadeBg = colors.pageBackground
        val bottomFadeBrush = remember(fadeBg) {
            Brush.verticalGradient(
                colorStops = arrayOf(
                    0f to fadeBg.copy(alpha = 0f),
                    0.26f to fadeBg.copy(alpha = 0.42f),
                    0.56f to fadeBg.copy(alpha = 0.90f),
                    0.82f to fadeBg,
                    1f to fadeBg,
                ),
            )
        }

        val isEmptyHome = state.messages.isEmpty()

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 14.dp,
                    end = 14.dp,
                    top = if (isEmptyHome) 12.dp else 10.dp,
                    bottom = listBottomPadding,
                ),
                verticalArrangement = if (isEmptyHome) {
                    Arrangement.spacedBy(12.dp, Alignment.CenterVertically)
                } else {
                    Arrangement.spacedBy(10.dp)
                },
            ) {
                if (isEmptyHome) {
                    item(key = "help_hero") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 2.dp, bottom = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            SettingsHelpHero(
                                modifier = Modifier.padding(horizontal = 6.dp),
                            )
                        }
                    }

                    if (!state.hasApiKey) {
                        item(key = "offline_notice") {
                            OfflineNoticeCard(
                                isCjk = isCjk,
                                onOpenApi = { onNavigate(AppSettingRoute.API, null) },
                            )
                        }
                    }

                    item(key = "quick_prompts") {
                        QuickPromptsBlock(
                            enabled = !state.streaming,
                            onPick = onSend,
                            onRecipe = onRecipe,
                        )
                    }

                    item(key = "local_search") {
                        AssistantLocalSearchBlock(
                            query = state.localSearchQuery,
                            hits = state.localSearchHits,
                            isCjk = isCjk,
                            onQueryChange = onLocalSearchChange,
                            onNavigate = onNavigate,
                            onAsk = onSend,
                        )
                    }

                    item(key = "health_check") {
                        OfflineHealthCard(
                            items = state.healthItems,
                            onNavigate = { route -> onNavigate(route, null) },
                        )
                    }
                } else {
                    items(
                        items = state.messages,
                        key = { it.id },
                    ) { message ->
                        AssistantMessageBlock(
                            message = message,
                            onRetry = {
                                val before = state.messages.takeWhile { it.id != message.id }
                                before.lastOrNull { it.role == SettingsAssistantRole.USER }?.let { onSend(it.text) }
                            },
                            isCjk = isCjk,
                            proposalStatuses = state.proposalStatuses,
                            proposalUndoSnapshots = state.proposalUndoSnapshots,
                            proposalFeedback = state.proposalFeedback,
                            onApplyProposal = onApplyProposal,
                            onDismissProposal = onDismissProposal,
                            onUndoProposal = onUndoProposal,
                            onNavigate = onNavigate,
                        )
                    }
                }
            }

            // 底部柔和透明渐隐托底（非实心不透明遮罩），让滚到输入栏后方的卡片自然化开
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height((composerHeightDp + 22.dp).coerceAtLeast(84.dp))
                    .background(bottomFadeBrush),
            )

            // ── 底部悬浮输入区（外层全透明） + 敏感凭据实时拦截警告 ──
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .guideAnchor(GuideTarget.AssistantInput)
                    .onSizeChanged { composerHeightPx = it.height }
                    .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (credentialDetected) {
                    CredentialGuardBanner(
                        isCjk = isCjk,
                        onOpenApi = { onNavigate(AppSettingRoute.API, null) },
                    )
                }

                AssistantInputComposer(
                    text = inputText,
                    onTextChange = onInputTextChange,
                    hasApiKey = state.hasApiKey,
                    streaming = state.streaming,
                    blockedByCredential = credentialDetected,
                    onSend = { onSend(inputText.trim()) },
                    onStop = onStop,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssistantHeader(
    state: SettingsAssistantUiState,
    isCjk: Boolean,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val mossColor = if (dark) CrayonMossDark else CrayonMossLight
    val grapeColor = if (dark) CrayonGrapeDark else CrayonGrapeLight

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 12.dp, top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingsAssistantAvatar(size = 42.dp, framed = true)

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_assistant_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.settings_assistant_subtitle),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.processText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (state.messages.isNotEmpty() || state.localSearchQuery.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .crayonPressable(
                            shape = SketchShapes.Chip,
                            background = colors.fieldBackground,
                            onClick = onClear,
                            shadow = false,
                            borderWidth = 1.dp,
                            borderColor = colors.outline,
                            seed = 15,
                        )
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.settings_assistant_clear),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            IconCircleButton(
                icon = AppIcons.Close,
                contentDescription = stringResource(R.string.settings_assistant_close),
                onClick = onDismiss,
                size = 34.dp,
                iconSize = 17.dp,
                background = colors.card,
                outlined = true,
                outlineColor = colors.outline,
            )
        }

        // 状态与关联上下文轻徽章行
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (state.hasApiKey && state.activeModelLabel.isNotBlank()) {
                MicroBadge(text = state.activeModelLabel, tint = mossColor)
            } else if (!state.hasApiKey) {
                MicroBadge(
                    text = if (isCjk) "离线模式 · 本地体检可用" else "Offline · Local tools ready",
                    tint = colors.warningText,
                )
            }
            state.activeConversationTitle?.takeIf { it.isNotBlank() }?.let { title ->
                val prefix = if (isCjk) "关联会话：" else "Chat: "
                MicroBadge(
                    text = "$prefix${title.take(18)}",
                    tint = grapeColor,
                )
            }
        }
    }
}

@Composable
private fun OfflineNoticeCard(
    isCjk: Boolean,
    onOpenApi: () -> Unit,
) {
    val colors = LocalChatColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.capsuleSelected.copy(alpha = 0.72f), SketchShapes.Card)
            .crayonBorder(
                shape = SketchShapes.Card,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                width = 1.3.dp,
                seed = 31,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = AppIcons.Info,
                contentDescription = null,
                tint = colors.sayText,
                modifier = Modifier.padding(top = 2.dp).size(16.dp),
            )
            Text(
                text = stringResource(R.string.settings_assistant_offline_notice),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
        }
        CapsuleButton(
            text = stringResource(R.string.settings_nav_go_prefix, AppSettingRoute.API.localizedLabel(isCjk)),
            leadingIcon = AppIcons.Key,
            selected = true,
            onClick = onOpenApi,
        )
    }
}

@Composable
private fun OfflineHealthCard(
    items: List<SettingHealthItem>,
    onNavigate: (AppSettingRoute) -> Unit,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val mossColor = if (dark) CrayonMossDark else CrayonMossLight
    val skyColor = if (dark) CrayonSkyDark else CrayonSkyLight

    SettingsCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(
                    Modifier
                        .size(9.dp, 4.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)),
                )
                Text(
                    text = stringResource(R.string.settings_assistant_health_title),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            if (items.isEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(mossColor))
                    Text(
                        text = stringResource(R.string.settings_assistant_health_all_good),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items.forEachIndexed { idx, item ->
                    if (idx > 0) DashedDivider(color = colors.divider, width = 1.dp)
                    val dotColor = when (item.severity) {
                        SettingHealthSeverity.ERROR -> colors.danger
                        SettingHealthSeverity.WARNING -> colors.warning
                        SettingHealthSeverity.INFO -> skyColor
                        SettingHealthSeverity.OK -> mossColor
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 6.dp)
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(dotColor),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                if (item.detail.isNotBlank()) {
                                    Text(
                                        text = item.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        if (item.actionLabel.isNotBlank()) {
                            Box(modifier = Modifier.padding(start = 16.dp)) {
                                CapsuleButton(
                                    text = item.actionLabel,
                                    trailingIcon = AppIcons.ChevronRight,
                                    selected = item.severity == SettingHealthSeverity.ERROR,
                                    onClick = { onNavigate(item.route) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantLocalSearchBlock(
    query: String,
    hits: List<com.simplechat.app.settings.catalog.SettingCatalogSearchHit>,
    isCjk: Boolean,
    onQueryChange: (String) -> Unit,
    onNavigate: (AppSettingRoute, String?) -> Unit,
    onAsk: (String) -> Unit,
) {
    val colors = LocalChatColors.current
    val trimmed = query.trim()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 42.dp)
                .background(colors.card, SketchShapes.Small)
                .crayonBorder(SketchShapes.Small, color = colors.outline, width = 1.2.dp, seed = 27)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = AppIcons.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.weight(1f),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { inner ->
                    Box {
                        if (query.isEmpty()) {
                            Text(
                                text = stringResource(R.string.settings_assistant_search_placeholder),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.placeholder,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )
            if (query.isNotEmpty()) {
                IconCircleButton(
                    icon = AppIcons.Close,
                    contentDescription = stringResource(R.string.action_clear),
                    onClick = { onQueryChange("") },
                    size = 22.dp,
                    iconSize = 13.dp,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (trimmed.isNotEmpty()) {
            SettingsCard {
                if (hits.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_assistant_search_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        CapsuleButton(
                            text = stringResource(R.string.settings_assistant_search_ask_btn, trimmed),
                            leadingIcon = AppIcons.MessageCircle,
                            selected = true,
                            onClick = { onAsk(trimmed) },
                        )
                    }
                } else {
                    hits.forEachIndexed { idx, hit ->
                        if (idx > 0) RowDivider(inset = 16.dp)
                        SettingsCatalogSearchHitRow(
                            hit = hit,
                            isCjk = isCjk,
                            onClick = { onNavigate(hit.descriptor.route, hit.descriptor.key) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickPromptsBlock(
    onRecipe: ((Int, String) -> Unit)?,
    enabled: Boolean,
    onPick: (String) -> Unit,
) {
    val colors = LocalChatColors.current
    val prompts = listOf(
        stringResource(R.string.settings_assistant_quick_1),
        stringResource(R.string.settings_assistant_quick_2),
        stringResource(R.string.settings_assistant_quick_3),
        stringResource(R.string.settings_assistant_quick_4),
    )
    val recipes = listOf(
        Triple(R.string.sw_recipe_offline, R.string.sw_offline_recipe, AppIcons.Sliders),
        Triple(R.string.sw_recipe_writing, R.string.sw_writing_recipe, AppIcons.Feather),
        Triple(R.string.sw_recipe_night, R.string.sw_night_recipe, AppIcons.Moon),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            recipes.forEachIndexed { index, (title, body, icon) ->
                val recipe = stringResource(body)
                val label = stringResource(title)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .background(colors.fieldBackground.copy(alpha = 0.72f), SketchShapes.Chip)
                        .crayonBorder(
                            shape = SketchShapes.Chip,
                            color = colors.outline,
                            width = 1.dp,
                            seed = 41 + index * 7,
                        )
                        .clip(SketchShapes.Chip)
                        .clickable(enabled = enabled, role = Role.Button) {
                            if (onRecipe != null) onRecipe(index, label) else onPick(recipe)
                        }
                        .padding(horizontal = 8.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        prompts.forEachIndexed { index, prompt ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.card, SketchShapes.Chip)
                    .dashedBorder(
                        shape = SketchShapes.Chip,
                        color = colors.crayonLine.copy(alpha = 0.42f),
                        width = 1.3.dp,
                    )
                    .clickable(enabled = enabled, role = Role.Button) { onPick(prompt) }
                    .padding(horizontal = 13.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = AppIcons.HexNut,
                    contentDescription = null,
                    tint = if (index == 1) MaterialTheme.colorScheme.primary else colors.processText,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = prompt,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = colors.placeholder,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssistantMessageBlock(
    message: SettingsAssistantMessage,
    onRetry: () -> Unit,
    isCjk: Boolean,
    proposalStatuses: Map<String, ProposalCardStatus>,
    proposalUndoSnapshots: Map<String, SettingsUndoSnapshot>,
    proposalFeedback: Map<String, String>,
    onApplyProposal: (SettingsChangeProposal, Set<String>) -> Unit,
    onDismissProposal: (String) -> Unit,
    onUndoProposal: (String, SettingsUndoSnapshot) -> Unit,
    onNavigate: (AppSettingRoute, String?) -> Unit,
) {
    val colors = LocalChatColors.current

    when (message.role) {
        SettingsAssistantRole.USER -> {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 296.dp)
                        .hardShadow(SketchShapes.UserBubble, offsetX = 2.dp, offsetY = 3.dp)
                        .background(colors.userBubble, SketchShapes.UserBubble)
                        .crayonBorder(
                            shape = SketchShapes.UserBubble,
                            color = colors.userBubbleLine,
                            width = 1.4.dp,
                            seed = 11,
                        )
                        .padding(horizontal = 13.dp, vertical = 9.dp),
                ) {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onUserBubble,
                    )
                }
            }
        }

        SettingsAssistantRole.SYSTEM_NOTE -> {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.processText,
                    modifier = Modifier
                        .background(colors.fieldBackground, RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }

        SettingsAssistantRole.ASSISTANT -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val hasBubbleContent = message.text.isNotBlank() ||
                    message.streaming ||
                    message.usedFallbackMode ||
                    !message.errorMessage.isNullOrBlank() ||
                    message.navActions.isNotEmpty()

                if (hasBubbleContent) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .hardShadow(SketchShapes.AiBubble, offsetX = 2.dp, offsetY = 3.dp)
                            .background(colors.aiBubble, SketchShapes.AiBubble)
                            .crayonBorder(
                                shape = SketchShapes.AiBubble,
                                color = colors.crayonLine.copy(alpha = 0.42f),
                                width = 1.3.dp,
                                seed = 17,
                                growing = message.streaming,
                            )
                            .padding(horizontal = 13.dp, vertical = 11.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (message.usedFallbackMode || message.streaming) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (message.streaming) {
                                    CircularProgressIndicator(
                                        strokeWidth = 1.8.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Text(
                                        text = message.statusHint?.takeIf { it.isNotBlank() }
                                            ?: if (isCjk) "正在整理设置建议…" else "Preparing settings advice…",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.processText,
                                    )
                                }
                                if (message.usedFallbackMode) {
                                    MicroBadge(
                                        text = stringResource(R.string.settings_assistant_fallback_badge),
                                        tint = colors.warningText,
                                    )
                                }
                            }
                        }

                        if (message.text.isNotBlank()) {
                            com.simplechat.app.ui.markdown.MarkdownText(message.text, streaming = message.streaming)
                        }

                        if (!message.errorMessage.isNullOrBlank()) {
                            Text(
                                text = message.errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.dangerText,
                            )
                            CapsuleButton(
                                text = stringResource(R.string.action_retry),
                                leadingIcon = AppIcons.Refresh,
                                onClick = onRetry,
                            )
                        }

                        if (message.navActions.isNotEmpty()) {
                            ValidatedNavActionsRow(
                                actions = message.navActions,
                                isCjk = isCjk,
                                onNavigate = onNavigate,
                            )
                        }
                    }
                }

                // 提案卡片紧随助手气泡下方，占满内容宽度以便清晰核对 Diff
                message.proposals.forEach { proposal ->
                    val status = proposalStatuses[proposal.id] ?: ProposalCardStatus.PENDING
                    val undo = proposalUndoSnapshots[proposal.id]
                    val feedback = proposalFeedback[proposal.id]
                    SettingsProposalCard(
                        proposal = proposal,
                        status = status,
                        undoSnapshot = undo,
                        feedback = feedback,
                        onApply = { selected -> onApplyProposal(proposal, selected) },
                        onDismiss = { onDismissProposal(proposal.id) },
                        onUndo = { snap -> onUndoProposal(proposal.id, snap) },
                        onNavigate = onNavigate,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ValidatedNavActionsRow(
    actions: List<SettingsNavigationAction>,
    isCjk: Boolean,
    onNavigate: (AppSettingRoute, String?) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        actions.forEach { action ->
            val label = action.label.ifBlank { action.route.localizedLabel(isCjk) }
            CapsuleButton(
                text = stringResource(R.string.settings_nav_go_prefix, label),
                leadingIcon = AppIcons.ExternalLink,
                selected = false,
                onClick = { onNavigate(action.route, action.highlightKey) },
            )
        }
    }
}

/**
 * 核心人机协同确认卡片（Proposal-Only Diff Card）。
 *
 * - 逐项展示勾选框、标题、`[全局]` / `[仅当前会话]` 作用域标、`[可逆]` / `[含影响/费用]` 风险标、`旧值 ──▶ 新值` 对比块；
 * - 对被拦截的 L3 高危或无效项明确解释原因并提供一键直达手动设置页的胶囊；
 * - 用户点击 `[应用已选]` 后原地翻转为 `已应用 ✓` + 常驻 `[撤销本次变更]` 按钮（纯本地快照回滚，不依赖模型）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsProposalCard(
    proposal: SettingsChangeProposal,
    status: ProposalCardStatus,
    undoSnapshot: SettingsUndoSnapshot?,
    feedback: String?,
    onApply: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
    onUndo: (SettingsUndoSnapshot) -> Unit,
    onNavigate: (AppSettingRoute, String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val isCjk = booleanResource(R.bool.ui_is_cjk)
    val mossColor = if (dark) CrayonMossDark else CrayonMossLight
    val hasImpactItem = proposal.items.any { it.riskLevel == SettingRiskLevel.L2_IMPACT }

    var selectedIds by remember(proposal.id) {
        mutableStateOf(
            proposal.items
                .filter { it.defaultSelected }
                .map { it.id }
                .toSet(),
        )
    }

    val cardBorderColor = when {
        status == ProposalCardStatus.APPLIED -> mossColor.copy(alpha = 0.78f)
        status == ProposalCardStatus.PENDING && hasImpactItem -> colors.warning.copy(alpha = 0.75f)
        status == ProposalCardStatus.PENDING -> MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
        else -> colors.outline
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .hardShadow(SketchShapes.Card, offsetX = 2.dp, offsetY = 4.dp)
            .clip(SketchShapes.Card)
            .background(colors.card)
            .crayonBorder(
                shape = SketchShapes.Card,
                color = cardBorderColor,
                width = 1.6.dp,
                seed = 61,
            )
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // ── 卡片顶栏：图标 + 标题 + 状态徽章 ──
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .background(
                        if (status == ProposalCardStatus.APPLIED) mossColor.copy(alpha = 0.16f)
                        else colors.capsuleSelected,
                        SketchShapes.Small,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (status == ProposalCardStatus.APPLIED) AppIcons.Check else AppIcons.Sliders,
                    contentDescription = null,
                    tint = if (status == ProposalCardStatus.APPLIED) mossColor else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_proposal_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (proposal.summary.isNotBlank()) {
                    Text(
                        text = proposal.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            ProposalStatusChip(status = status, mossColor = mossColor)
        }

        // ── 安全红线固定微提示 ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.fieldBackground, RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = AppIcons.Info,
                contentDescription = null,
                tint = colors.processText,
                modifier = Modifier.padding(top = 1.dp).size(14.dp),
            )
            Text(
                text = stringResource(R.string.settings_proposal_security_note),
                style = MaterialTheme.typography.labelSmall,
                color = colors.processText,
                modifier = Modifier.weight(1f),
            )
        }

        // ── 提案级全局警告（耦合/覆盖提示）──
        if (proposal.warnings.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.warning.copy(alpha = 0.12f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                proposal.warnings.forEach { warn ->
                    Text(
                        text = "• $warn",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.warningText,
                    )
                }
            }
        }

        // ── 变更条目明细（勾选框 + 作用域/风险标 + 旧值 ──▶ 新值）──
        if (proposal.items.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                proposal.items.forEachIndexed { index, item ->
                    if (index > 0) DashedDivider(color = colors.divider, width = 1.dp)
                    val checked = item.id in selectedIds
                    ProposalItemRow(
                        item = item,
                        checked = checked,
                        editable = status == ProposalCardStatus.PENDING,
                        isCjk = isCjk,
                        onToggle = {
                            selectedIds = if (checked) selectedIds - item.id else selectedIds + item.id
                        },
                    )
                }
            }
        }

        // ── 被拦截的 L3 高危或无效项 ──
        if (proposal.rejected.isNotEmpty()) {
            RejectedItemsBox(
                rejected = proposal.rejected,
                isCjk = isCjk,
                onNavigate = onNavigate,
            )
        }

        // ── 执行反馈文案 ──
        if (!feedback.isNullOrBlank()) {
            Text(
                text = feedback,
                style = MaterialTheme.typography.labelSmall,
                color = if (status == ProposalCardStatus.APPLIED) mossColor else colors.processText,
            )
        }

        // ── 底部动作区：应用 / 取消 / 已应用 + 撤销 ──
        when (status) {
            ProposalCardStatus.PENDING -> {
                if (proposal.items.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SheetButton(
                            text = stringResource(R.string.settings_proposal_cancel),
                            primary = false,
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f),
                        )
                        SheetButton(
                            text = stringResource(R.string.settings_proposal_apply, selectedIds.size),
                            primary = true,
                            enabled = selectedIds.isNotEmpty(),
                            onClick = { onApply(selectedIds) },
                            modifier = Modifier.weight(1.45f),
                        )
                    }
                }
            }

            ProposalCardStatus.APPLYING -> {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = if (isCjk) "正在应用所选设置…" else "Applying selected changes…",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            ProposalCardStatus.APPLIED -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = AppIcons.CircleCheck,
                            contentDescription = null,
                            tint = mossColor,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.settings_proposal_applied),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = mossColor,
                        )
                    }
                    if (undoSnapshot != null) {
                        CapsuleButton(
                            text = stringResource(R.string.settings_proposal_undo),
                            leadingIcon = AppIcons.Refresh,
                            selected = false,
                            onClick = { onUndo(undoSnapshot) },
                        )
                    }
                }
            }

            ProposalCardStatus.UNDONE -> {
                Text(
                    text = stringResource(R.string.settings_proposal_undone),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.processText,
                )
            }

            ProposalCardStatus.DISMISSED -> {
                Text(
                    text = stringResource(R.string.settings_proposal_dismissed),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.processText,
                )
            }
        }
    }
}

@Composable
private fun ProposalStatusChip(
    status: ProposalCardStatus,
    mossColor: Color,
) {
    val colors = LocalChatColors.current
    when (status) {
        ProposalCardStatus.PENDING -> Unit
        ProposalCardStatus.APPLYING -> MicroBadge(
            text = "…",
            tint = MaterialTheme.colorScheme.primary,
        )
        ProposalCardStatus.APPLIED -> MicroBadge(
            text = stringResource(R.string.settings_proposal_applied),
            tint = mossColor,
        )
        ProposalCardStatus.UNDONE -> MicroBadge(
            text = stringResource(R.string.settings_proposal_undone),
            tint = colors.processText,
        )
        ProposalCardStatus.DISMISSED -> MicroBadge(
            text = stringResource(R.string.settings_proposal_dismissed),
            tint = colors.processText,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProposalItemRow(
    item: SettingProposalItem,
    checked: Boolean,
    editable: Boolean,
    isCjk: Boolean,
    onToggle: () -> Unit,
) {
    val colors = LocalChatColors.current
    val effectiveAlpha = if (checked || !editable) 1f else 0.56f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .then(
                if (editable) Modifier.clickable(role = Role.Checkbox, onClick = onToggle) else Modifier,
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Icon(
            imageVector = if (checked) AppIcons.CircleCheck else AppIcons.Circle,
            contentDescription = null,
            tint = when {
                !editable -> colors.processText
                checked -> MaterialTheme.colorScheme.primary
                else -> colors.placeholder
            },
            modifier = Modifier.padding(top = 2.dp).size(20.dp),
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = effectiveAlpha),
            )

            // 作用域 + 风险标 + 断连回退保护标
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SettingScopeBadge(scope = item.scope)
                SettingRiskBadge(riskLevel = item.riskLevel, isCjk = isCjk, compact = false)
                if (item.isConnectivityCritical) {
                    MicroBadge(
                        text = if (isCjk) "支持断连回退" else "Rollback protected",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            // 旧值 → 新值 手绘箭头对比块
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.fieldBackground, RoundedCornerShape(9.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = item.oldValueDisplay.ifBlank { if (isCjk) "未设置" else "Unset" },
                    style = MaterialTheme.typography.bodySmall.copy(
                        textDecoration = if (checked) TextDecoration.LineThrough else TextDecoration.None,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HandDrawnArrowRight(color = MaterialTheme.colorScheme.primary)
                Text(
                    text = item.newValueDisplay,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            if (item.reason.isNotBlank()) {
                Text(
                    text = item.reason,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (item.impactNote.isNotBlank()) {
                Text(
                    text = item.impactNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.processText,
                )
            }

            if (item.warningNote.isNotBlank()) {
                Text(
                    text = "⚠ ${item.warningNote}",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = colors.warningText,
                )
            }
        }
    }
}

@Composable
private fun RejectedItemsBox(
    rejected: List<SettingRejectedItem>,
    isCjk: Boolean,
    onNavigate: (AppSettingRoute, String?) -> Unit,
) {
    val colors = LocalChatColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.danger.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
            .crayonBorder(
                shape = RoundedCornerShape(12.dp),
                color = colors.danger.copy(alpha = 0.48f),
                width = 1.15.dp,
                seed = 73,
            )
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = AppIcons.Key,
                contentDescription = null,
                tint = colors.danger,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = stringResource(R.string.settings_proposal_rejected_title),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.dangerText,
            )
        }

        rejected.forEach { item ->
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = "• ${com.simplechat.app.settings.catalog.SettingsCatalogRegistry.descriptor(item.key)?.let { if (isCjk) it.titleZh else it.titleEn } ?: stringResource(R.string.sw_restricted)} · ${item.reason}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                item.suggestedRoute?.let { route ->
                    CapsuleButton(
                        text = stringResource(R.string.settings_nav_go_prefix, route.localizedLabel(isCjk)),
                        leadingIcon = AppIcons.ExternalLink,
                        onClick = { onNavigate(route, item.key) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CredentialGuardBanner(
    isCjk: Boolean,
    onOpenApi: () -> Unit,
) {
    val colors = LocalChatColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.danger.copy(alpha = 0.10f), SoftShape)
            .crayonBorder(
                shape = SoftShape,
                color = colors.danger,
                width = 1.4.dp,
                seed = 83,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = AppIcons.Key,
                contentDescription = null,
                tint = colors.danger,
                modifier = Modifier.padding(top = 2.dp).size(16.dp),
            )
            Text(
                text = stringResource(R.string.settings_assistant_credential_warn),
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = colors.dangerText,
                modifier = Modifier.weight(1f),
            )
        }
        CapsuleButton(
            text = stringResource(R.string.settings_nav_go_prefix, AppSettingRoute.API.localizedLabel(isCjk)),
            leadingIcon = AppIcons.ExternalLink,
            selected = true,
            onClick = onOpenApi,
        )
    }
}

@Composable
private fun HandDrawnArrowRight(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier.size(width = 28.dp, height = 14.dp),
    ) {
        val w = size.width
        val h = size.height
        val midY = h * 0.54f
        val strokeWidth = 1.9.dp.toPx()
        // 带轻微弧度与抖动的手绘箭杆
        val shaft = Path().apply {
            moveTo(w * 0.06f, midY + h * 0.05f)
            quadraticTo(w * 0.46f, midY - h * 0.16f, w * 0.86f, midY - h * 0.02f)
        }
        drawPath(
            path = shaft,
            color = color,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        // 微微不对称的手绘箭头折线（非机械实心三角）
        val head = Path().apply {
            moveTo(w * 0.64f, midY - h * 0.34f)
            quadraticTo(w * 0.77f, midY - h * 0.15f, w * 0.90f, midY - h * 0.02f)
            quadraticTo(w * 0.75f, midY + h * 0.14f, w * 0.61f, midY + h * 0.32f)
        }
        drawPath(
            path = head,
            color = color,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun AssistantInputComposer(
    text: String,
    onTextChange: (String) -> Unit,
    hasApiKey: Boolean,
    streaming: Boolean,
    blockedByCredential: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    val colors = LocalChatColors.current
    val canSend = text.isNotBlank() && !blockedByCredential
    val pillShape = SketchShapes.PillNeat

    // 半透明纸面悬浮输入框，底色透出柔和渐隐，不与展开卡片产生硬遮挡
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.card.copy(alpha = 0.76f), pillShape)
            .crayonBorder(pillShape, seed = 3, wobble = 0.4f, growing = true)
            .padding(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Spacer(Modifier.width(6.dp))
            BasicTextField(
                value = text,
                onValueChange = onTextChange,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp, max = 112.dp)
                    .padding(vertical = 9.dp),
                enabled = !LocalInspectionMode.current,
                maxLines = 4,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (text.isEmpty()) {
                            Text(
                                text = stringResource(
                                    if (hasApiKey) {
                                        R.string.settings_assistant_input_placeholder
                                    } else {
                                        R.string.settings_assistant_input_offline_placeholder
                                    },
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.placeholder,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )

            val active = streaming || canSend
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .crayonPressable(
                        shape = if (streaming) CircleShape else WobblyCircleShape,
                        background = when {
                            streaming -> MaterialTheme.colorScheme.onBackground
                            canSend -> MaterialTheme.colorScheme.primary
                            else -> colors.fieldBackground
                        },
                        onClick = { if (streaming) onStop() else if (canSend) onSend() },
                        shadow = false,
                        borderWidth = 0.dp,
                        enabled = active,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (streaming) AppIcons.Stop else AppIcons.ArrowUp,
                    contentDescription = stringResource(
                        if (streaming) R.string.settings_assistant_stop else R.string.settings_assistant_send,
                    ),
                    tint = if (active) colors.card else colors.placeholder,
                    modifier = Modifier.size(if (streaming) 16.dp else 20.dp),
                )
            }
        }
    }
}
