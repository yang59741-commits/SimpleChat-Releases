package com.simplechat.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.booleanResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.memory.MemoryRules
import com.simplechat.app.settings.assistant.SettingsAssistantRole
import com.simplechat.app.settings.assistant.SettingsAssistantUiState
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingsChangeProposal
import com.simplechat.app.settings.catalog.SettingsUndoSnapshot
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SheetHandle
import com.simplechat.app.ui.common.JournalSheetWindow
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalChatColors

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
