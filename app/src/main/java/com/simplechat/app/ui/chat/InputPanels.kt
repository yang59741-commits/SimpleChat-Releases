package com.simplechat.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.simplechat.app.R
import com.simplechat.app.ui.common.ContainerShape
import com.simplechat.app.data.ContextBudget
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.db.CompactionEntity
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.AppShadow
import com.simplechat.app.ui.common.AppSlider
import com.simplechat.app.ui.common.AppSwitch
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.PillShape
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.crayonPressable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.common.performToggle
import com.simplechat.app.ui.theme.CrayonGrapeDark
import com.simplechat.app.ui.theme.CrayonGrapeLight
import com.simplechat.app.ui.theme.CrayonMossDark
import com.simplechat.app.ui.theme.CrayonMossLight
import com.simplechat.app.ui.theme.CrayonSkyDark
import com.simplechat.app.ui.theme.CrayonSkyLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import kotlin.math.roundToInt

/** 输入栏上方的面板容器；展开时由输入区统一测高，为消息列表留出空间。 */
@Composable
fun InputPanel(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalChatColors.current
    val shape = SketchShapes.Card

    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(tween(200, easing = MotionEasing)) + fadeIn(tween(160)),
        exit = shrinkVertically(tween(150, easing = MotionEasing)) + fadeOut(tween(120)),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // 底下留 4dp 给硬投影：展开动画会按自身边界裁切
                .padding(start = 14.dp, end = 14.dp, bottom = 4.dp)
                .hardShadow(shape, cacheMask = false)
                .background(colors.card, shape)
                .crayonBorder(shape, seed = 11, growing = true)
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState())
                .padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 12.dp),
            content = content,
        )
    }
}

/** 面板内的小节标题。 */
@Composable
fun PanelSectionTitle(
    text: String,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = colors.processText,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

/** 面板里的输入框、只读框、可选行：demo `.edit textarea` / `.mtext` 的 14dp 圆角。 */
private val PanelFieldShape = RoundedCornerShape(14.dp)

@Composable
private fun PanelDivider(modifier: Modifier = Modifier) {
    // demo `.opts` 的 2px dashed 上边
    DashedDivider(modifier = modifier.fillMaxWidth())
}

// ══════════════════════════════════════════════════════════
//  面板一：思考档位 + 模型列表
// ══════════════════════════════════════════════════════════

/**
 * 思考档位与强度**合并为一个滑块**（3 档）：
 *
 * ```
 * 关闭  ────  high  ────  max
 * ```
 *
 * 滑到最左即关闭。这比「开关 + 强度」两个控件更省一次操作，
 * 也与服务端语义一致 —— `thinking.type` 与 `reasoning_effort` 本就是一件事。
 */
@Composable
fun ThinkingPanelContent(
    settings: ConversationSettings,
    onSettingsChange: (ConversationSettings) -> Unit,
    models: List<ModelInfo>,
    onRefreshModels: () -> Unit,
    refreshing: Boolean = false,
    hint: String? = null,
    /** 当前通道是否支持智能搜索；不支持时不显示这一项。 */
    showWebSearch: Boolean = false,
    webSearchEnabled: Boolean = false,
    onToggleWebSearch: () -> Unit = {},
    modelGroups: List<ProviderModelGroup> = emptyList(),
    activeProfileId: String = "",
    onSelectModel: (String, ModelInfo) -> Unit = { _, model -> onSettingsChange(settings.copy(model = model)) },
    modelSelectionEnabled: Boolean = true,
    /** 手动声明当前模型支持 / 不支持思考；能力表不认识的模型靠它解锁滑块。 */
    onToggleModelThinking: (Boolean) -> Unit = {},
    /** 当前服务商关闭思考时是否统一发 `reasoning_effort = "low"`。 */
    offThinkingAsLow: Boolean = false,
    /** 当前会话是否启用「记住本会话模型」锁定。 */
    conversationModelLocked: Boolean = false,
    canLockConversationModel: Boolean = false,
    onToggleConversationModelLock: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val haptic = LocalHapticFeedback.current
    val levels = ReasoningLevel.sliderOrder
    val supportsThinking = settings.model.supportsThinking

    Column(modifier = modifier.fillMaxWidth()) {

        /*
         * ── 智能搜索 ──────────────────────────────────────
         *
         * 放在**最前面**：它是这一轮"要不要联网"的开关，与下面的思考档位同属
         * "这一条消息怎么生成"。原先它在输入栏上是个独立图标，和思考入口并排时
         * 两个都是"打开面板"的形状，功能却不同类 —— 收进同一个面板后语义就清楚了。
         */
        if (showWebSearch) {
            PanelSectionTitle(text = stringResource(R.string.web_search))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    // 整行就是一个开关（同设置页的开关行）：点哪都能拨，读屏只念一次「开关，已开启」。
                    // 原先是整行 clickable + 开关自己也能点：读屏念两遍，点行和点开关的手感也不一样
                    .toggleable(
                        value = webSearchEnabled,
                        role = Role.Switch,
                        onValueChange = { on ->
                            haptic.performToggle(on)
                            onToggleWebSearch()
                        },
                    )
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.web_search),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                // 全应用同一个 AppSwitch —— 别在这里用 M3 的 Switch（52dp，比行标题还大）
                AppSwitch(checked = webSearchEnabled, onCheckedChange = null)
            }
            Spacer(Modifier.size(12.dp))
        }

        // ── 思考档位 ──────────────────────────────────────
        val offLabel = if (offThinkingAsLow) stringResource(R.string.reasoning_low) else ReasoningLevel.OFF.label
        PanelSectionTitle(
            text = stringResource(R.string.input_thinking),
            trailing = {
                Text(
                    text = when {
                        supportsThinking && settings.reasoningLevel.enabled -> settings.reasoningLevel.label
                        supportsThinking && offThinkingAsLow -> stringResource(R.string.reasoning_off_low)
                        supportsThinking -> settings.reasoningLevel.label
                        offThinkingAsLow -> stringResource(R.string.reasoning_low)
                        else -> stringResource(R.string.input_model_unsupported)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (supportsThinking || offThinkingAsLow) MaterialTheme.colorScheme.primary else colors.placeholder,
                )
            },
        )

        Spacer(Modifier.size(4.dp))

        // demo `.opts .seg`：思考档位是一排分段小纸片（关闭 / high / max），点哪档就是哪档
        SegmentedSwitch(
            options = levels,
            selected = settings.reasoningLevel.takeIf { it in levels } ?: levels.first(),
            onSelect = { level ->
                if (level != settings.reasoningLevel) {
                    haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    onSettingsChange(settings.copy(reasoningLevel = level))
                }
            },
            label = { if (it == ReasoningLevel.OFF) offLabel else it.label },
            enabled = supportsThinking,
            height = 36.dp,
        )

        Spacer(Modifier.size(8.dp))

        Text(
            text = when {
                supportsThinking && offThinkingAsLow -> stringResource(R.string.input_thinking_hint_off_low)
                supportsThinking -> stringResource(R.string.input_thinking_hint)
                offThinkingAsLow -> stringResource(R.string.input_thinking_unsupported_off_low)
                else -> stringResource(R.string.input_thinking_unsupported)
            },
            style = MaterialTheme.typography.labelSmall,
            color = colors.placeholder,
        )

        Spacer(Modifier.size(8.dp))

        // 手动开关：能力表只认识少数模型，其余默认不支持；用户知道自己的模型能思考时在这里解锁
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = supportsThinking,
                    enabled = modelSelectionEnabled,
                    role = Role.Switch,
                    onValueChange = { on ->
                        haptic.performToggle(on)
                        onToggleModelThinking(on)
                    },
                )
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.input_thinking_manual),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.input_thinking_manual_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.placeholder,
                )
            }
            AppSwitch(checked = supportsThinking, onCheckedChange = null)
        }

        Spacer(Modifier.size(16.dp))
        PanelDivider()
        Spacer(Modifier.size(16.dp))

        // ── 模型列表 ──────────────────────────────────────
        PanelSectionTitle(
            text = stringResource(R.string.label_model),
            trailing = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (canLockConversationModel) {
                        CapsuleButton(
                            text = stringResource(
                                if (conversationModelLocked) R.string.model_lock_on else R.string.model_lock_off,
                            ),
                            leadingIcon = if (conversationModelLocked) AppIcons.Check else AppIcons.Pin,
                            onClick = onToggleConversationModelLock,
                        )
                    }
                    CapsuleButton(
                        text = if (refreshing) stringResource(R.string.models_refreshing) else stringResource(R.string.models_refresh),
                        leadingIcon = AppIcons.Refresh,
                        enabled = !refreshing,
                        onClick = onRefreshModels,
                    )
                }
            },
        )

        hint?.let {
            Spacer(Modifier.size(6.dp))
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color = colors.placeholder,
            )
        }

        Spacer(Modifier.size(8.dp))

        if (modelGroups.isNotEmpty()) {
            val flattened = remember(modelGroups) {
                buildList {
                    modelGroups.forEachIndexed { groupIdx, group ->
                        add(ThinkingModelListItem.GroupHeader("grp-$groupIdx-${group.profileId}", group.name))
                        if (group.models.isEmpty()) {
                            add(ThinkingModelListItem.GroupEmpty("empty-$groupIdx-${group.profileId}"))
                        } else {
                            group.models.forEachIndexed { modelIdx, model ->
                                add(
                                    ThinkingModelListItem.ModelEntry(
                                        key = "m-$groupIdx-$modelIdx-${group.profileId}-${model.id}",
                                        profileId = group.profileId,
                                        model = model,
                                        fromGroup = true,
                                    ),
                                )
                            }
                        }
                        add(ThinkingModelListItem.GroupSpacer("sp-$groupIdx-${group.profileId}"))
                    }
                }
            }
            val totalModels = remember(modelGroups) { modelGroups.sumOf { it.models.size } }
            if (totalModels > LazyModelThreshold) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 240.dp),
                ) {
                    items(
                        items = flattened,
                        key = { it.key },
                        contentType = { it.contentType },
                    ) { item ->
                        ThinkingModelItemView(
                            item = item,
                            activeProfileId = activeProfileId,
                            selectedModelId = settings.model.id,
                            enabled = modelSelectionEnabled,
                            onSelectGrouped = onSelectModel,
                            onSelectFlat = { onSettingsChange(settings.copy(model = it)) },
                        )
                    }
                }
            } else {
                flattened.forEach { item ->
                    ThinkingModelItemView(
                        item = item,
                        activeProfileId = activeProfileId,
                        selectedModelId = settings.model.id,
                        enabled = modelSelectionEnabled,
                        onSelectGrouped = onSelectModel,
                        onSelectFlat = { onSettingsChange(settings.copy(model = it)) },
                    )
                }
            }
        } else if (models.isEmpty()) {
            Text(
                text = stringResource(R.string.models_empty),
                style = MaterialTheme.typography.labelSmall,
                color = colors.placeholder,
            )
        } else if (models.size > LazyModelThreshold) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 240.dp),
            ) {
                itemsIndexed(
                    items = models,
                    key = { idx, model -> "flat-$idx-${model.id}" },
                ) { _, model ->
                    ModelRow(
                        model = model,
                        selected = model.id == settings.model.id,
                        enabled = modelSelectionEnabled,
                        onClick = { onSettingsChange(settings.copy(model = model)) },
                    )
                }
            }
        } else {
            models.forEach { model ->
                ModelRow(
                    model = model,
                    selected = model.id == settings.model.id,
                    enabled = modelSelectionEnabled,
                    onClick = { onSettingsChange(settings.copy(model = model)) },
                )
            }
        }
    }
}

private const val LazyModelThreshold = 12

private val ModelRowShape = RoundedCornerShape(14.dp)

private sealed interface ThinkingModelListItem {
    val key: String
    val contentType: String

    data class GroupHeader(override val key: String, val name: String) : ThinkingModelListItem {
        override val contentType: String get() = "header"
    }

    data class GroupEmpty(override val key: String) : ThinkingModelListItem {
        override val contentType: String get() = "empty"
    }

    data class GroupSpacer(override val key: String) : ThinkingModelListItem {
        override val contentType: String get() = "spacer"
    }

    data class ModelEntry(
        override val key: String,
        val profileId: String,
        val model: ModelInfo,
        val fromGroup: Boolean,
    ) : ThinkingModelListItem {
        override val contentType: String get() = "model"
    }
}

@Composable
private fun ThinkingModelItemView(
    item: ThinkingModelListItem,
    activeProfileId: String,
    selectedModelId: String,
    enabled: Boolean,
    onSelectGrouped: (String, ModelInfo) -> Unit,
    onSelectFlat: (ModelInfo) -> Unit,
) {
    val colors = LocalChatColors.current
    when (item) {
        is ThinkingModelListItem.GroupHeader -> PanelSectionTitle(text = item.name)
        is ThinkingModelListItem.GroupEmpty -> Text(
            stringResource(R.string.models_empty),
            style = MaterialTheme.typography.labelSmall,
            color = colors.placeholder,
        )
        is ThinkingModelListItem.GroupSpacer -> Spacer(Modifier.size(8.dp))
        is ThinkingModelListItem.ModelEntry -> ModelRow(
            model = item.model,
            selected = if (item.fromGroup) {
                item.profileId == activeProfileId && item.model.id == selectedModelId
            } else {
                item.model.id == selectedModelId
            },
            enabled = enabled,
            onClick = {
                if (item.fromGroup) onSelectGrouped(item.profileId, item.model)
                else onSelectFlat(item.model)
            },
        )
    }
}

@Composable
private fun ModelRow(
    model: ModelInfo,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val tagVision = stringResource(R.string.model_tag_vision)
    val tagThinking = stringResource(R.string.model_tag_thinking)
    val defaultWindowTag = stringResource(R.string.model_window_default_tag)
    val subtitle = remember(
        model.id,
        model.supportsVision,
        model.supportsThinking,
        model.contextWindow,
        model.isKnownWindow,
        tagVision,
        tagThinking,
        defaultWindowTag,
    ) {
        buildString {
            append(model.id)
            if (model.supportsVision) append(" · $tagVision")
            if (model.supportsThinking) append(" · $tagThinking")
            append(" · ${TokenEstimate.format(model.contextWindow)}")
            if (!model.isKnownWindow) append(" ($defaultWindowTag)")
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            // demo `.conv.on` 同款：当前项铺一块淡品牌色纸片，按下往右下压一点
            .crayonPressable(
                shape = ModelRowShape,
                background = if (selected) colors.capsuleSelected else Color.Transparent,
                onClick = onClick,
                shadow = false,
                borderWidth = 0.dp,
                enabled = enabled,
            )
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = model.displayName,
                style = MaterialTheme.typography.titleSmall,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = colors.placeholder,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) {
            Icon(
                imageVector = AppIcons.Check,
                contentDescription = stringResource(R.string.model_current),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

// ══════════════════════════════════════════════════════════
//  面板二：对话统计 + 上下文压缩
// ══════════════════════════════════════════════════════════

/**
 * 统计面板。
 *
 * 面板标明上下文占用是本地估算，缓存命中率来自服务端用量。
 */
@Composable
fun ContextPanelContent(
    stats: ContextStats,
    compaction: CompactionEntity?,
    compacting: Boolean,
    compactPreview: String,
    onCompact: () -> Unit,
    onCancelCompact: () -> Unit,
    onClearCompaction: () -> Unit,
    onUpdateSummary: (String) -> Unit,
    modifier: Modifier = Modifier,
    model: ModelInfo? = null,
    conversationCapOverride: Int? = null,
    effectiveCapTokens: Int = ContextBudget.AUTO_CAP,
    onConversationCapChange: ((Int?) -> Unit)? = null,
    conversationCompactionModeOverride: CompactionPromptMode? = null,
    effectiveCompactionMode: CompactionPromptMode = CompactionPromptMode.AUTO,
    onConversationCompactionModeChange: ((CompactionPromptMode?) -> Unit)? = null,
    onEditModelWindow: ((Int?) -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val primaryColor = MaterialTheme.colorScheme.primary
    var capMenuOpen by remember { mutableStateOf(false) }
    var modeMenuOpen by remember { mutableStateOf(false) }
    var windowDialogOpen by remember { mutableStateOf(false) }

    val historyColor = when {
        stats.ratio >= 0.9f -> colors.danger
        stats.ratio >= 0.75f -> colors.warning
        else -> primaryColor
    }
    val mossColor = if (dark) CrayonMossDark else CrayonMossLight
    val skyColor = if (dark) CrayonSkyDark else CrayonSkyLight
    val grapeColor = if (dark) CrayonGrapeDark else CrayonGrapeLight
    val memoryColor = if (historyColor == mossColor) grapeColor else mossColor
    val attachmentColor = if (historyColor == skyColor) grapeColor else skyColor
    val segments = listOf(
        UsageSegment(stringResource(R.string.stats_seg_system), stats.systemAndToolsTokens, colors.processText),
        UsageSegment(stringResource(R.string.stats_seg_memory), stats.memoryAndContextTokens, memoryColor),
        UsageSegment(stringResource(R.string.stats_seg_attachments), stats.attachmentTokens, attachmentColor),
        UsageSegment(stringResource(R.string.stats_seg_history), stats.historyTokens, historyColor),
    ).filter { it.tokens > 0 }

    if (windowDialogOpen && model != null && onEditModelWindow != null) {
        ModelWindowEditDialog(
            model = model,
            onSelect = { window ->
                windowDialogOpen = false
                onEditModelWindow(window)
            },
            onDismiss = { windowDialogOpen = false },
        )
    }

    Column(modifier = modifier.fillMaxWidth()) {

        // ── 占用 ──────────────────────────────────────────
        PanelSectionTitle(
            text = stringResource(R.string.stats_context_usage),
            trailing = {
                Text(
                    text = "${stats.percent}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = historyColor,
                )
            },
        )

        Spacer(Modifier.size(8.dp))

        UsageBar(
            ratio = stats.ratio,
            segments = segments,
            markRatio = if (stats.windowTokens > 0 && stats.compactThresholdTokens > 0) {
                stats.compactThresholdTokens.toFloat() / stats.windowTokens
            } else null,
        )

        if (segments.isNotEmpty()) {
            Spacer(Modifier.size(6.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                segments.forEach { segment ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .background(segment.color, CircleShape),
                        )
                        Text(
                            text = "${segment.label} ${TokenEstimate.format(segment.tokens)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.processText,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.size(8.dp))

        Text(
            text = if (stats.outputReserveTokens > 0) {
                stringResource(
                    R.string.stats_tokens_budget_detail,
                    TokenEstimate.format(stats.usedTokens),
                    TokenEstimate.format(stats.windowTokens),
                    stringResource(if (stats.isCalibrated) R.string.stats_calibrated_tag else R.string.stats_estimated_tag),
                    TokenEstimate.format(stats.outputReserveTokens),
                )
            } else {
                stringResource(
                    R.string.stats_tokens_estimate,
                    TokenEstimate.format(stats.usedTokens),
                    TokenEstimate.format(stats.windowTokens),
                )
            },
            style = MaterialTheme.typography.labelSmall,
            color = colors.placeholder,
        )

        Spacer(Modifier.size(6.dp))
        Text(
            text = if (stats.compactThresholdTokens > 0) {
                stringResource(R.string.stats_compact_threshold, TokenEstimate.format(stats.compactThresholdTokens))
            } else {
                stringResource(R.string.stats_compact_threshold_off)
            },
            style = MaterialTheme.typography.labelSmall,
            color = colors.placeholder,
        )

        if (compacting) {
            val compactPulse = rememberCompactingPulse(true)
            Spacer(Modifier.size(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .then(
                            if (compactPulse != null) {
                                Modifier.graphicsLayer { alpha = compactPulse.value }
                            } else {
                                Modifier
                            },
                        )
                        .background(primaryColor, CircleShape),
                )
                Text(
                    text = stringResource(R.string.stats_compacting_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = primaryColor,
                )
            }
        }

        if (stats.compactedTokenSaving > 0) {
            Spacer(Modifier.size(6.dp))
            Text(
                text = stringResource(
                    R.string.stats_compacted_saving,
                    TokenEstimate.format(stats.compactedTokenSaving),
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        if (stats.maskedAttachmentCount > 0) {
            Spacer(Modifier.size(6.dp))
            Text(
                text = stringResource(R.string.stats_masked_attachments, stats.maskedAttachmentCount),
                style = MaterialTheme.typography.labelSmall,
                color = colors.processText,
            )
        }

        if (!stats.isKnownModelWindow) {
            Spacer(Modifier.size(6.dp))
            val canEditWindow = model != null && onEditModelWindow != null
            Text(
                text = stringResource(
                    R.string.context_model_window_unknown_warn,
                    TokenEstimate.format(stats.effectiveWindowTokens),
                ),
                style = MaterialTheme.typography.labelSmall,
                color = colors.warningText,
                modifier = if (canEditWindow) {
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) { windowDialogOpen = true }
                        .padding(vertical = 2.dp)
                } else {
                    Modifier
                },
            )
        }

        if (stats.pricingCliffWarning) {
            Spacer(Modifier.size(6.dp))
            Text(
                text = stringResource(R.string.context_pricing_cliff_warn),
                style = MaterialTheme.typography.labelSmall,
                color = colors.warning,
            )
        }

        val hasCapControl = onConversationCapChange != null
        val hasModeControl = onConversationCompactionModeChange != null
        val hasWindowControl = model != null && onEditModelWindow != null
        if (hasCapControl || hasModeControl || hasWindowControl) {
            Spacer(Modifier.size(12.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(SketchShapes.Small)
                    .background(colors.fieldBackground, SketchShapes.Small)
                    .crayonBorder(SketchShapes.Small, color = colors.outline, width = 1.15.dp, seed = 31),
            ) {
                var rowCount = 0

                if (hasCapControl) {
                    val capValueLabel = when (conversationCapOverride) {
                        null -> stringResource(R.string.context_cap_follow_global)
                        ContextBudget.AUTO_CAP -> stringResource(R.string.context_cap_auto)
                        ContextBudget.MODEL_MAX_CAP -> stringResource(R.string.context_cap_model_max)
                        else -> TokenEstimate.format(conversationCapOverride)
                    }
                    Box(modifier = Modifier.fillMaxWidth()) {
                        ContextSettingRow(
                            label = stringResource(R.string.context_cap_conversation),
                            value = capValueLabel,
                            trailingIcon = AppIcons.ChevronDown,
                            highlighted = conversationCapOverride != null,
                            onClick = { capMenuOpen = true },
                        )
                        AppMenu(
                            expanded = capMenuOpen,
                            onDismissRequest = { capMenuOpen = false },
                            width = 256.dp,
                            alignEnd = true,
                        ) {
                            Column(
                                modifier = Modifier
                                    .heightIn(max = 320.dp)
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                val globalShort = when (effectiveCapTokens) {
                                    ContextBudget.AUTO_CAP -> stringResource(R.string.context_cap_auto)
                                    ContextBudget.MODEL_MAX_CAP -> stringResource(R.string.context_cap_model_max)
                                    else -> TokenEstimate.format(effectiveCapTokens)
                                }
                                AppMenuItem(
                                    label = if (conversationCapOverride == null) {
                                        "${stringResource(R.string.context_cap_follow_global)} · $globalShort"
                                    } else {
                                        stringResource(R.string.context_cap_follow_global)
                                    },
                                    selected = conversationCapOverride == null,
                                    onClick = {
                                        capMenuOpen = false
                                        onConversationCapChange(null)
                                    },
                                )
                                ContextBudget.CAP_OPTIONS.forEach { cap ->
                                    val label = when (cap) {
                                        ContextBudget.AUTO_CAP -> stringResource(R.string.context_cap_auto)
                                        ContextBudget.MODEL_MAX_CAP -> if (model != null) {
                                            "${stringResource(R.string.context_cap_model_max)} · ${TokenEstimate.format(model.contextWindow)}"
                                        } else {
                                            stringResource(R.string.context_cap_model_max)
                                        }
                                        else -> TokenEstimate.format(cap)
                                    }
                                    AppMenuItem(
                                        label = label,
                                        selected = conversationCapOverride == cap,
                                        onClick = {
                                            capMenuOpen = false
                                            onConversationCapChange(cap)
                                        },
                                    )
                                }
                            }
                        }
                    }
                    rowCount++
                }

                if (hasModeControl) {
                    if (rowCount > 0) PanelDivider(modifier = Modifier.padding(horizontal = 12.dp))
                    val modeValueLabel = when (conversationCompactionModeOverride) {
                        null -> stringResource(R.string.compact_mode_follow_global)
                        CompactionPromptMode.AUTO -> stringResource(R.string.compact_mode_auto)
                        CompactionPromptMode.GENERAL -> stringResource(R.string.compact_mode_general)
                        CompactionPromptMode.LITERARY -> stringResource(R.string.compact_mode_literary)
                    }
                    Box(modifier = Modifier.fillMaxWidth()) {
                        ContextSettingRow(
                            label = stringResource(R.string.compact_mode_label),
                            value = modeValueLabel,
                            trailingIcon = AppIcons.ChevronDown,
                            highlighted = conversationCompactionModeOverride != null,
                            onClick = { modeMenuOpen = true },
                        )
                        AppMenu(
                            expanded = modeMenuOpen,
                            onDismissRequest = { modeMenuOpen = false },
                            width = 232.dp,
                            alignEnd = true,
                        ) {
                            val effectiveModeName = when (effectiveCompactionMode) {
                                CompactionPromptMode.AUTO -> stringResource(R.string.compact_mode_auto)
                                CompactionPromptMode.GENERAL -> stringResource(R.string.compact_mode_general)
                                CompactionPromptMode.LITERARY -> stringResource(R.string.compact_mode_literary)
                            }
                            AppMenuItem(
                                label = if (conversationCompactionModeOverride == null) {
                                    "${stringResource(R.string.compact_mode_follow_global)} · $effectiveModeName"
                                } else {
                                    stringResource(R.string.compact_mode_follow_global)
                                },
                                selected = conversationCompactionModeOverride == null,
                                onClick = {
                                    modeMenuOpen = false
                                    onConversationCompactionModeChange(null)
                                },
                            )
                            listOf(
                                CompactionPromptMode.AUTO to R.string.compact_mode_auto,
                                CompactionPromptMode.GENERAL to R.string.compact_mode_general,
                                CompactionPromptMode.LITERARY to R.string.compact_mode_literary,
                            ).forEach { (mode, labelRes) ->
                                AppMenuItem(
                                    label = stringResource(labelRes),
                                    selected = conversationCompactionModeOverride == mode,
                                    onClick = {
                                        modeMenuOpen = false
                                        onConversationCompactionModeChange(mode)
                                    },
                                )
                            }
                        }
                    }
                    rowCount++
                }

                if (hasWindowControl) {
                    if (rowCount > 0) PanelDivider(modifier = Modifier.padding(horizontal = 12.dp))
                    val windowText = TokenEstimate.format(stats.effectiveWindowTokens)
                    val windowValueLabel = if (!stats.isKnownModelWindow) {
                        "$windowText · ${stringResource(R.string.stats_estimated_tag)}"
                    } else {
                        windowText
                    }
                    ContextSettingRow(
                        label = stringResource(R.string.context_model_window_label),
                        value = windowValueLabel,
                        trailingIcon = AppIcons.ChevronRight,
                        warning = !stats.isKnownModelWindow,
                        onClick = { windowDialogOpen = true },
                    )
                }
            }
        }

        Spacer(Modifier.size(16.dp))
        PanelDivider()
        Spacer(Modifier.size(16.dp))

        // ── 统计 ──────────────────────────────────────────
        PanelSectionTitle(text = stringResource(R.string.stats_title))

        Spacer(Modifier.size(10.dp))

        StatRow(stringResource(R.string.stats_total_tokens), "${TokenEstimate.format(stats.totalTokens)} tokens")
        Text(
            text = stringResource(R.string.stats_total_tokens_hint),
            style = MaterialTheme.typography.labelSmall,
            color = colors.placeholder,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        StatRow(stringResource(R.string.stats_message_count), stringResource(R.string.stats_messages, stats.messageCount))
        StatRow(
            label = stringResource(R.string.stats_turn_cache_hit_rate),
            value = stats.cacheUsage?.let { usage ->
                stringResource(
                    R.string.stats_turn_cache_usage,
                    100.0 * usage.hitTokens / usage.inputTokens,
                    usage.hitTokens,
                    usage.inputTokens,
                )
            } ?: stringResource(R.string.stats_turn_cache_unavailable),
        )
        StatRow(
            label = stringResource(R.string.stats_avg_ttft),
            value = stats.avgTtftMs?.let { "$it ms" } ?: "—",
        )
        StatRow(
            label = stringResource(R.string.stats_avg_tps),
            value = stats.avgTps?.let { "${it.roundToInt()} tok/s" } ?: "—",
        )
        StatRow(
            label = stringResource(R.string.stats_total_thinking),
            value = stats.totalThinkingSeconds?.let { stringResource(R.string.stats_seconds, it) } ?: "—",
        )

        Spacer(Modifier.size(16.dp))
        PanelDivider()
        Spacer(Modifier.size(16.dp))

        // ── 压缩 ──────────────────────────────────────────
        CompactionSection(
            compaction = compaction,
            compacting = compacting,
            compactPreview = compactPreview,
            onCompact = onCompact,
            onCancelCompact = onCancelCompact,
            onClearCompaction = onClearCompaction,
            onUpdateSummary = onUpdateSummary,
        )
    }
}

private data class UsageSegment(
    val label: String,
    val tokens: Int,
    val color: Color,
)

private val ModelWindowPresets = listOf(32_000, 64_000, 128_000, 200_000, 256_000, 512_000, 1_000_000)

@Composable
private fun ModelWindowEditDialog(
    model: ModelInfo,
    onSelect: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    JournalDialog(onDismissRequest = onDismiss) {
        Text(
            text = stringResource(R.string.context_model_window_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = stringResource(R.string.context_model_window_hint, model.displayName),
            style = MaterialTheme.typography.bodySmall,
            color = colors.processText,
        )
        Spacer(Modifier.size(12.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ModelWindowPresets.forEach { preset ->
                val label = if (preset >= 1_000_000) "1M" else "${preset / 1_000}K"
                CapsuleButton(
                    text = label,
                    selected = model.isKnownWindow && model.contextWindow == preset,
                    onClick = { onSelect(preset) },
                )
            }
        }
        Spacer(Modifier.size(14.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            JournalDialogAction(
                text = stringResource(R.string.context_model_window_reset),
                onClick = { onSelect(null) },
            )
            JournalDialogAction(
                text = stringResource(R.string.action_close),
                onClick = onDismiss,
            )
        }
    }
}

/** 线性分段占用条。只读，不可拖。 */
@Composable
private fun UsageBar(
    ratio: Float,
    segments: List<UsageSegment> = emptyList(),
    markRatio: Float? = null,
) {
    val colors = LocalChatColors.current
    val accent = when {
        ratio >= 0.9f -> colors.danger
        ratio >= 0.75f -> colors.warning
        else -> MaterialTheme.colorScheme.primary
    }
    val fillRatio = ratio.coerceIn(0f, 1f)
    val positiveSegments = segments.filter { it.tokens > 0 }
    // 手账风的进度条：输入框底色的浅槽 + 一圈细蜡笔边，里面一段实心/分段色（demo `.rpill` 那种纸条感）
    val track = RoundedCornerShape(6.dp)
    Box(modifier = Modifier.fillMaxWidth().height(12.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(12.dp)
                .clip(track)
                .background(colors.fieldBackground),
        ) {
            if (fillRatio > 0f) {
                if (positiveSegments.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth(fillRatio)
                            .fillMaxHeight(),
                    ) {
                        positiveSegments.forEach { segment ->
                            Box(
                                modifier = Modifier
                                    .weight(segment.tokens.toFloat())
                                    .fillMaxHeight()
                                    .background(segment.color),
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fillRatio)
                            .fillMaxHeight()
                            .background(accent),
                    )
                }
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(12.dp)
                .crayonBorder(track, width = 1.6.dp, seed = 21),
        )
        // 自动压缩线：一道细竖线，用户一眼看出离压缩还有多远
        if (markRatio != null && markRatio > 0f) {
            Box(modifier = Modifier.fillMaxWidth(markRatio.coerceIn(0f, 1f)).height(12.dp)) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(2.dp)
                        .height(12.dp)
                        .background(colors.crayonLine.copy(alpha = 0.65f)),
                )
            }
        }
    }
}

@Composable
private fun ContextSettingRow(
    label: String,
    value: String,
    trailingIcon: ImageVector,
    onClick: () -> Unit,
    highlighted: Boolean = false,
    warning: Boolean = false,
) {
    val colors = LocalChatColors.current
    val valueColor = when {
        warning -> colors.warningText
        highlighted -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    val iconColor = when {
        warning -> colors.warningText
        highlighted -> MaterialTheme.colorScheme.primary
        else -> colors.placeholder
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.processText,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            imageVector = trailingIcon,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.processText,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun CompactionSection(
    compaction: CompactionEntity?,
    compacting: Boolean,
    compactPreview: String,
    onCompact: () -> Unit,
    onCancelCompact: () -> Unit,
    onClearCompaction: () -> Unit,
    onUpdateSummary: (String) -> Unit,
) {
    val colors = LocalChatColors.current
    var editing by remember { mutableStateOf(false) }
    var draft by remember(compaction?.id) { mutableStateOf(compaction?.summary.orEmpty()) }

    PanelSectionTitle(text = stringResource(R.string.compact_title))

    Spacer(Modifier.size(6.dp))

    Text(
        text = stringResource(R.string.compact_note),
        style = MaterialTheme.typography.labelSmall,
        color = colors.placeholder,
    )

    Spacer(Modifier.size(12.dp))

    when {
        // ── 正在压缩 ─────────────────────────────────────
        compacting -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.compact_running),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                CapsuleButton(text = stringResource(R.string.action_cancel), onClick = onCancelCompact)
            }
            if (compactPreview.isNotBlank()) {
                Spacer(Modifier.size(8.dp))
                ReadOnlyBox(text = compactPreview, maxHeight = 160.dp)
            }
        }

        // ── 已有摘要 ─────────────────────────────────────
        compaction != null -> {
            Text(
                text = stringResource(R.string.compact_summarized),
                style = MaterialTheme.typography.labelSmall,
                color = colors.placeholder,
            )
            Spacer(Modifier.size(8.dp))

            if (editing) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.fieldBackground, PanelFieldShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 260.dp),
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    )
                }
                Spacer(Modifier.size(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                ) {
                    CapsuleButton(
                        text = stringResource(R.string.action_cancel),
                        onClick = {
                            draft = compaction.summary
                            editing = false
                        },
                    )
                    Spacer(Modifier.size(8.dp))
                    CapsuleButton(
                        text = stringResource(R.string.action_save),
                        selected = true,
                        onClick = {
                            onUpdateSummary(draft)
                            editing = false
                        },
                    )
                }
            } else {
                ReadOnlyBox(text = compaction.summary, maxHeight = 200.dp)
                Spacer(Modifier.size(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CapsuleButton(
                        text = stringResource(R.string.action_edit),
                        leadingIcon = AppIcons.Edit,
                        onClick = {
                            draft = compaction.summary
                            editing = true
                        },
                    )
                    CapsuleButton(
                        text = stringResource(R.string.compact_redo),
                        leadingIcon = AppIcons.Refresh,
                        onClick = onCompact,
                    )
                    CapsuleButton(
                        text = stringResource(R.string.compact_discard),
                        leadingIcon = AppIcons.Close,
                        onClick = onClearCompaction,
                    )
                }
            }
        }

        // ── 尚未压缩 ─────────────────────────────────────
        else -> {
            CapsuleButton(
                text = stringResource(R.string.compact_start),
                leadingIcon = AppIcons.Collapse,
                /*
                 * ⚠️ 这里**不要** `selected = true`。
                 *
                 * `selected` 的语义是"这个选项当前是开着的"，而这个分支的前提恰恰是
                 * **还没压缩** —— 顶着一个选中态等于告诉用户"已经压过了"。
                 * 之前它的底色是淡蓝、不扎眼；换成别的主题色之后一眼就是错的。
                 *
                 * 这一屏只有它一个按钮、下面还跟着说明，本来就是视觉重心，
                 * 不需要再借选中态来强调。
                 */
                onClick = onCompact,
            )
            Spacer(Modifier.size(8.dp))
            Text(
                text = stringResource(R.string.compact_desc),
                style = MaterialTheme.typography.labelSmall,
                color = colors.placeholder,
            )
        }
    }
}

@Composable
private fun ReadOnlyBox(text: String, maxHeight: androidx.compose.ui.unit.Dp) {
    val colors = LocalChatColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.fieldBackground, PanelFieldShape)
            .heightIn(max = maxHeight)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = colors.processText,
        )
    }
}

// ══════════════════════════════════════════════════════════
//  面板四：对话设置
// ══════════════════════════════════════════════════════════

/**
 * 对话设置面板：对话模式 / 系统提示词 / 采样参数。
 *
 * 参数区严格按服务端真实行为置灰（设计文档 §5.4）：
 * `temperature` 思考模式下**静默失效**，`top_p` 反而只在思考模式下生效。
 * 这两条不说明白，用户会以为参数生效了其实没有。
 */
/**
 * 对话名称输入框。
 *
 * ### 为什么要自己存一份草稿
 *
 * 不能直接把库里的标题当输入值：那个值是**异步观察**回来的
 * （抽屉改名、AI 起名都会让 Flow 重发），而流式期间会话行还会被 checkpoint
 * 反复更新 —— 直接绑库，打字打到一半就可能被旧值盖回去。
 *
 * 所以草稿留在本地、落库走防抖；顶栏与抽屉由库那边统一同步。
 *
 * [conversationId] 只当 `remember` 的 key：换会话要换一份草稿。「新对话」时是 `null`，
 * 那一份草稿跟它的待用标题一样，都挂在还没建的那个会话名下。
 */
@Composable
private fun NameField(
    conversationId: String?,
    title: String,
    onTitleChange: (String) -> Unit,
) {
    val colors = LocalChatColors.current
    var draft by remember(conversationId) { mutableStateOf(title) }
    var focused by remember(conversationId) { mutableStateOf(false) }

    /*
     * 外部改名（抽屉 / AI 起名）时跟上，但**正在输入时不打断**。
     *
     * 刻意只把 `title` 当 key、不把 `focused` 一起放进去：失焦那一瞬间库里
     * 往往还是旧值（防抖刚落库），那时重跑会把用户刚打的字盖回去。
     */
    LaunchedEffect(title) {
        if (!focused) draft = title
    }

    // 停手 400ms 落库 —— 与「会话补充提示词」同一档。理由也一样：
    // 逐字写库会让抽屉里的排序和标题一路乱跳
    LaunchedEffect(draft) {
        if (draft == title) return@LaunchedEffect
        delay(400)
        onTitleChange(draft)
    }

    PanelSectionTitle(text = stringResource(R.string.input_conversation_name))
    Spacer(Modifier.size(8.dp))
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.fieldBackground, PanelFieldShape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        BasicTextField(
            value = draft,
            onValueChange = { draft = it },
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                color = MaterialTheme.colorScheme.onSurface,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            decorationBox = { inner ->
                Box {
                    if (draft.isEmpty()) {
                        Text(
                            text = stringResource(R.string.input_conversation_name_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.placeholder,
                        )
                    }
                    inner()
                }
            },
        )
    }
}

@Composable
fun ConversationSettingsPanelContent(
    settings: ConversationSettings,
    onSettingsChange: (ConversationSettings) -> Unit,
    presets: List<Preset>,
    /** 当前会话 id；未落库的新对话为 null。 */
    conversationId: String?,
    /** 当前标题。**从库来**（见 `ChatViewModel.observeTitle`），不是本地副本。 */
    title: String,
    /** 改名回调；未落库的新对话传 null（还没有会话可改）。 */
    onTitleChange: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    /** 有会话可导出时为非空；未落库的新对话传 null。 */
    onExportMarkdown: (() -> Unit)? = null,
    onExportJson: (() -> Unit)? = null,
    onExportText: (() -> Unit)? = null,
    exportHint: String? = null,
    contextCap: Int = ContextBudget.AUTO_CAP,
    memoryPaused: Boolean = false,
    onToggleMemoryPaused: (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    var promptPreviewExpanded by remember { mutableStateOf(false) }
    var exportMenuOpen by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {

        /*
         * ── ⓪ 对话名称 ────────────────────────────────────
         *
         * 放在**最上面**：它是这个面板里唯一"改完立刻在别处看得见"的项
         * （顶栏 + 抽屉），而下面的系统提示词、预设都只影响下一轮请求。
         *
         * 到这里为止，标题一共有**四种**确定方式：抽屉里重命名、AI 用 flash
         * 档起名、这个框、以及**「新对话」的待用标题**（发出第一条消息之前
         * 就起好的名，见 §35）。前三者都只写库、界面统一由 `observeTitle` 回流；
         * 待用标题是例外 —— 那时库里还没有行，内存里这份就是唯一的真相。
         */
        if (onTitleChange != null) {
            NameField(
                conversationId = conversationId,
                title = title,
                onTitleChange = onTitleChange,
            )
            Spacer(Modifier.size(12.dp))
        }

        if (onToggleMemoryPaused != null) {
            val haptic = LocalHapticFeedback.current
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = memoryPaused,
                        role = Role.Switch,
                        onValueChange = { on ->
                            haptic.performToggle(on)
                            onToggleMemoryPaused()
                        },
                    )
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Brain,
                    contentDescription = null,
                    tint = if (memoryPaused) MaterialTheme.colorScheme.primary else colors.processText,
                    modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.memory_conv_pause),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.memory_conv_pause_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.placeholder,
                    )
                }
                AppSwitch(checked = memoryPaused, onCheckedChange = null)
            }
            Spacer(Modifier.size(12.dp))
            PanelDivider()
            Spacer(Modifier.size(12.dp))
        }

        /*
         * 对话模式切换**暂时撤下**：扮演模式是远期功能，现在把两个选项
         * 并列摆出来，等于让用户在两件当前不等价的事情之间做选择。
         * 默认创作模式，`ConversationMode` 与 `SegmentedSwitch` 都保留给以后。
         */

        // ── ① 系统提示词 ──────────────────────────────────
        PanelSectionTitle(
            text = stringResource(R.string.input_system_prompt),
            trailing = {
                Text(
                    text = stringResource(
                        R.string.input_preset_count,
                        settings.enabledPresetIds.size,
                        presets.size,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.placeholder,
                )
            },
        )

        Spacer(Modifier.size(8.dp))

        // 预设：可多选、按序拼接（扮演模式下每张预设即一个角色）
        presets.forEach { preset ->
            val enabled = preset.id in settings.enabledPresetIds
            val shape = PanelFieldShape
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .crayonPressable(
                        shape = shape,
                        background = if (enabled) colors.capsuleSelected else Color.Transparent,
                        onClick = {
                            val next = if (enabled) {
                                settings.enabledPresetIds - preset.id
                            } else {
                                settings.enabledPresetIds + preset.id
                            }
                            onSettingsChange(settings.copy(enabledPresetIds = next))
                        },
                        shadow = false,
                        borderWidth = 0.dp,
                    )
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = if (enabled) AppIcons.CircleCheck else AppIcons.Circle,
                    contentDescription = null,
                    tint = if (enabled) MaterialTheme.colorScheme.primary else colors.placeholder,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = preset.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = preset.content,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.placeholder,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Spacer(Modifier.size(12.dp))

        PanelSectionTitle(text = stringResource(R.string.input_extra_prompt))
        Spacer(Modifier.size(8.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.fieldBackground, PanelFieldShape)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            BasicTextField(
                value = settings.systemPrompt,
                onValueChange = { onSettingsChange(settings.copy(systemPrompt = it)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp, max = 140.dp),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { inner ->
                    Box {
                        if (settings.systemPrompt.isEmpty()) {
                            Text(
                                text = stringResource(R.string.input_extra_prompt_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.placeholder,
                            )
                        }
                        inner()
                    }
                },
            )
        }

        // 最终提示词预览：创作工具最怕黑盒，必须能一眼看到实际发出去的内容
        Spacer(Modifier.size(10.dp))
        val composed = settings.composedSystemPrompt(presets)
        Row(
            modifier = Modifier
                .clip(PillShape)
                .clickable { promptPreviewExpanded = !promptPreviewExpanded }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = if (composed.isBlank()) {
                    stringResource(R.string.input_prompt_empty)
                } else {
                    stringResource(R.string.input_prompt_preview)
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Icon(
                imageVector = if (promptPreviewExpanded) AppIcons.ChevronUp else AppIcons.ChevronDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp),
            )
        }

        AnimatedVisibility(visible = promptPreviewExpanded) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.fieldBackground, PanelFieldShape)
                    .padding(12.dp),
            ) {
                Text(
                    text = composed.ifBlank { stringResource(R.string.input_prompt_blank) },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.processText,
                )
            }
        }

        Spacer(Modifier.size(16.dp))
        PanelDivider()
        Spacer(Modifier.size(16.dp))

        // ── ③ 采样参数 ────────────────────────────────────
        PanelSectionTitle(text = stringResource(R.string.input_sampling))

        Spacer(Modifier.size(8.dp))

        ParamSlider(
            label = stringResource(R.string.input_param_temperature),
            valueText = formatFloat(settings.temperature),
            value = settings.temperature,
            range = 0f..2f,
            enabled = !settings.thinkingEnabled,
            disabledHint = stringResource(R.string.input_param_temp_disabled),
            onValueChange = { onSettingsChange(settings.copy(temperature = it)) },
        )

        ParamSlider(
            label = "top_p",
            valueText = formatFloat(settings.topP),
            value = settings.topP,
            range = 0.95f..1f,
            enabled = settings.thinkingEnabled,
            disabledHint = stringResource(R.string.input_param_top_p_disabled),
            onValueChange = { onSettingsChange(settings.copy(topP = it)) },
        )

        Spacer(Modifier.size(8.dp))
        var maxTokensMenuOpen by remember { mutableStateOf(false) }
        val activeMaxTokens = ContextBudget.plan(settings.model, contextCap, userMaxTokens = settings.maxTokens).requestMaxTokens
        val outputPresets = remember(settings.model, contextCap) {
            ContextBudget.outputPresetsFor(settings.model, contextCap)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.input_param_max_tokens),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Box {
                CapsuleButton(
                    text = activeMaxTokens?.let(::formatMaxOutputTokens)
                        ?: stringResource(R.string.input_param_max_tokens_auto),
                    trailingIcon = AppIcons.ChevronDown,
                    selected = activeMaxTokens != null,
                    onClick = { maxTokensMenuOpen = true },
                )
                AppMenu(
                    expanded = maxTokensMenuOpen,
                    onDismissRequest = { maxTokensMenuOpen = false },
                ) {
                    outputPresets.forEach { preset ->
                        val target = preset.takeIf { it > 0 }
                        AppMenuItem(
                            label = target?.let(::formatMaxOutputTokens)
                                ?: stringResource(R.string.input_param_max_tokens_auto),
                            selected = activeMaxTokens == target,
                            onClick = {
                                maxTokensMenuOpen = false
                                onSettingsChange(settings.copy(maxTokens = target))
                            },
                        )
                    }
                }
            }
        }

        // ── 导出当前对话 ──────────────────────────────────
        Spacer(Modifier.size(16.dp))
        PanelDivider()
        Spacer(Modifier.size(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.input_export_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = if (onExportMarkdown != null) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        colors.placeholder
                    },
                )
                Text(
                    text = exportHint ?: stringResource(R.string.conversation_export_formats_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.placeholder,
                )
            }
            if (onExportMarkdown != null) {
                Box {
                    CapsuleButton(
                        text = stringResource(R.string.input_export),
                        leadingIcon = AppIcons.Download,
                        onClick = { exportMenuOpen = true },
                    )
                    AppMenu(
                        expanded = exportMenuOpen,
                        onDismissRequest = { exportMenuOpen = false },
                    ) {
                        AppMenuItem(stringResource(R.string.input_export_markdown), AppIcons.Feather) {
                            exportMenuOpen = false
                            onExportMarkdown()
                        }
                        if (onExportText != null) {
                            AppMenuItem(stringResource(R.string.export_conversation_txt), AppIcons.FileText) {
                                exportMenuOpen = false
                                onExportText()
                            }
                        }
                        AppMenuItem(stringResource(R.string.input_export_json), AppIcons.Database) {
                            exportMenuOpen = false
                            onExportJson?.invoke()
                        }
                    }
                }
            }
        }
    }
}

/** 带条件说明的参数滑块。禁用时会明确写出原因，而不是只置灰。 */
@Composable
private fun ParamSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    disabledHint: String,
    onValueChange: (Float) -> Unit,
) {
    val colors = LocalChatColors.current

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else colors.placeholder,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) MaterialTheme.colorScheme.primary else colors.placeholder,
            )
        }

        AppSlider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            enabled = enabled,
            valueLabel = valueText,
        )

        if (!enabled) {
            Text(
                text = disabledHint,
                style = MaterialTheme.typography.labelSmall,
                color = colors.placeholder,
            )
            Spacer(Modifier.size(8.dp))
        }
    }
}

private fun formatFloat(value: Float): String =
    ((value * 100f).roundToInt() / 100f).toString()

private fun formatMaxOutputTokens(tokens: Int): String =
    if (tokens % 1024 == 0) "${tokens / 1024}K" else TokenEstimate.format(tokens)
