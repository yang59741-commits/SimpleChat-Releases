package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppSwitch
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.ModelVendorBadge
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.crayonPressable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import com.simplechat.app.ui.common.performToggle
import com.simplechat.app.ui.theme.LocalChatColors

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
    /** 跳转到设置里的「模型管理」页精简/置顶模型。 */
    onManageModels: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val haptic = LocalHapticFeedback.current
    val levels = ReasoningLevel.sliderOrder
    val supportsThinking = settings.model.supportsThinking

    val totalVisibleModels = remember(modelGroups, models) {
        if (modelGroups.isNotEmpty()) modelGroups.sumOf { it.models.size } else models.size
    }
    var modelSearchQuery by remember { mutableStateOf("") }
    val activeSearchQuery = if (totalVisibleModels > InlineSearchModelThreshold) {
        modelSearchQuery.trim()
    } else {
        ""
    }

    val rows: List<ThinkingModelListItem> = if (modelGroups.isNotEmpty()) {
        val filteredGroups = remember(modelGroups, activeSearchQuery) {
            if (activeSearchQuery.isEmpty()) {
                modelGroups
            } else {
                val tokens = activeSearchQuery.lowercase().split(Regex("\\s+")).filter(String::isNotEmpty)
                modelGroups.mapNotNull { group ->
                    val matched = group.models.filter { model ->
                        val hay = "${model.id} ${model.displayName} ${group.name}".lowercase()
                        tokens.all { hay.contains(it) }
                    }
                    if (matched.isEmpty()) null else group.copy(models = matched)
                }
            }
        }
        remember(filteredGroups) {
            buildList {
                filteredGroups.forEachIndexed { groupIdx, group ->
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
                                    imageTagRes = model.imageTagRes(group.kind),
                                    pinned = model.id in group.pinnedIds,
                                ),
                            )
                        }
                    }
                    add(ThinkingModelListItem.GroupSpacer("sp-$groupIdx-${group.profileId}"))
                }
            }
        }
    } else {
        remember(models, activeSearchQuery) {
            val tokens = activeSearchQuery.lowercase().split(Regex("\\s+")).filter(String::isNotEmpty)
            models.mapIndexedNotNull { index, model ->
                val hay = "${model.id} ${model.displayName}".lowercase()
                if (tokens.all(hay::contains)) {
                    ThinkingModelListItem.ModelEntry("flat-$index-${model.id}", "", model, fromGroup = false)
                } else null
            }
        }
    }

    LazyColumn(modifier = modifier.fillMaxWidth()) {
        item(key = "controls") {
            Column {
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
                    modifier = Modifier.guideAnchor(GuideTarget.Reasoning),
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
                    modifier = Modifier.guideAnchor(GuideTarget.ModelPicker),
                    trailing = {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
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
                            if (onManageModels != null) {
                                CapsuleButton(
                                    text = stringResource(R.string.models_manage),
                                    leadingIcon = AppIcons.Sliders,
                                    onClick = onManageModels,
                                )
                            }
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

                if (totalVisibleModels > InlineSearchModelThreshold) {
                    Spacer(Modifier.size(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.fieldBackground, PanelFieldShape)
                            .border(1.dp, colors.outline, PanelFieldShape)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = AppIcons.Search,
                            contentDescription = null,
                            tint = colors.placeholder,
                            modifier = Modifier.size(15.dp),
                        )
                        BasicTextField(
                            value = modelSearchQuery,
                            onValueChange = { modelSearchQuery = it },
                            modifier = Modifier.weight(1f),
                            textStyle = MaterialTheme.typography.bodySmall.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            singleLine = true,
                            decorationBox = { inner ->
                                Box {
                                    if (modelSearchQuery.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.models_search_placeholder),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.placeholder,
                                        )
                                    }
                                    inner()
                                }
                            },
                        )
                        if (modelSearchQuery.isNotEmpty()) {
                            Icon(
                                imageVector = AppIcons.Close,
                                contentDescription = stringResource(R.string.action_clear),
                                tint = colors.placeholder,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) { modelSearchQuery = "" },
                            )
                        }
                    }
                }

                Spacer(Modifier.size(8.dp))
            }
        }
        if (rows.isEmpty()) {
            item {
                Text(
                    text = stringResource(if (activeSearchQuery.isEmpty()) R.string.models_empty else R.string.models_search_empty),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.processText,
                )
            }
        }
        items(rows, key = { it.key }, contentType = { it.contentType }) { item ->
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
}

private const val InlineSearchModelThreshold = 15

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
        val imageTagRes: Int? = if (model.supportsVision) R.string.model_tag_vision else null,
        val pinned: Boolean = false,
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
            imageTagRes = item.imageTagRes,
            selected = if (item.fromGroup) {
                item.profileId == activeProfileId && item.model.id == selectedModelId
            } else {
                item.model.id == selectedModelId
            },
            pinned = item.pinned,
            enabled = enabled,
            onClick = {
                if (item.fromGroup) onSelectGrouped(item.profileId, item.model)
                else onSelectFlat(item.model)
            },
        )
    }
}

@Composable
internal fun ModelRow(
    model: ModelInfo,
    imageTagRes: Int?,
    selected: Boolean,
    pinned: Boolean = false,
    enabled: Boolean = true,
    badge: String? = null,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val imageTag = imageTagRes?.let { stringResource(it) }
    val tagThinking = stringResource(R.string.model_tag_thinking)
    val defaultWindowTag = stringResource(R.string.model_window_default_tag)
    val subtitle = remember(
        model.id,
        model.supportsThinking,
        model.contextWindow,
        model.isKnownWindow,
        imageTag,
        tagThinking,
        defaultWindowTag,
    ) {
        buildString {
            append(model.id)
            if (imageTag != null) append(" · $imageTag")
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
        ModelVendorBadge(
            modelId = model.id,
            selected = selected,
            size = 20.dp,
            iconSize = 13.dp,
        )
        Spacer(Modifier.size(9.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (pinned) {
                    Icon(
                        imageVector = AppIcons.Pin,
                        contentDescription = stringResource(R.string.action_pin),
                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                        modifier = Modifier.size(13.dp),
                    )
                }
                Text(
                    text = model.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = colors.placeholder,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (badge != null) {
            Text(badge, style = MaterialTheme.typography.labelSmall, color = colors.processText)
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
