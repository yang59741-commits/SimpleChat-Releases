package com.simplechat.app.ui.chat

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.data.ConversationModelLock
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.ModelVendorBadge
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.theme.LocalChatColors

// ══════════════════════════════════════════════════════════
//  面板一：思考档位 + 模型列表
// ══════════════════════════════════════════════════════════

@Composable
fun ThinkingPanelContent(
    settings: ConversationSettings,
    onSettingsChange: (ConversationSettings) -> Unit,
    models: List<ModelInfo>,
    onRefreshModels: () -> Unit,
    refreshing: Boolean = false,
    hint: String? = null,
    modelGroups: List<ProviderModelGroup> = emptyList(),
    activeProfileId: String = "",
    onSelectModel: (String, ModelInfo) -> Unit = { _, model -> onSettingsChange(settings.copy(model = model)) },
    modelSelectionEnabled: Boolean = true,
    conversationModelLock: ConversationModelLock? = null,
    canLockConversationModel: Boolean = false,
    onToggleConversationModelLock: (String, ModelInfo) -> Unit = { _, _ -> },
    /** 跳转到设置里的「模型管理」页精简/置顶模型。 */
    onManageModels: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current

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
                ThinkingLevelSelector(
                    level = settings.reasoningLevel,
                    onSelect = { level -> onSettingsChange(settings.copy(reasoningLevel = level)) },
                )
                Spacer(Modifier.size(8.dp))
                PanelDivider()
                Spacer(Modifier.size(8.dp))

                // ── 模型列表 ──────────────────────────────────────
                PanelSectionTitle(
                    text = stringResource(R.string.label_model),
                    modifier = Modifier.guideAnchor(GuideTarget.ModelPicker),
                    trailing = {
                        if (refreshing) {
                            val label = stringResource(R.string.models_refreshing)
                            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp).semantics { contentDescription = label },
                                    strokeWidth = 2.dp,
                                )
                            }
                        } else {
                            IconCircleButton(
                                icon = AppIcons.Refresh,
                                contentDescription = stringResource(R.string.models_refresh),
                                onClick = onRefreshModels,
                            )
                        }
                        if (onManageModels != null) {
                            IconCircleButton(
                                icon = AppIcons.Sliders,
                                contentDescription = stringResource(R.string.models_manage),
                                onClick = onManageModels,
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

                if (totalVisibleModels > InlineSearchModelThreshold) {
                    Spacer(Modifier.size(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .background(colors.fieldBackground, PanelFieldShape)
                            .border(1.dp, colors.outline, PanelFieldShape)
                            .padding(start = 10.dp),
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
                                    .size(48.dp)
                                    .clickable(role = Role.Button) { modelSearchQuery = "" }
                                    .padding(16.dp),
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
                conversationModelLock = conversationModelLock,
                canLockConversationModel = canLockConversationModel,
                onToggleConversationModelLock = onToggleConversationModelLock,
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
    conversationModelLock: ConversationModelLock?,
    canLockConversationModel: Boolean,
    onToggleConversationModelLock: (String, ModelInfo) -> Unit,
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
        is ThinkingModelListItem.ModelEntry -> {
            val profileId = if (item.fromGroup) item.profileId else activeProfileId
            val current = profileId == activeProfileId && item.model.id == selectedModelId
            val locked = conversationModelLock?.profileId == profileId && conversationModelLock.modelId == item.model.id
            val lockEnabled = enabled && canLockConversationModel
            val label = stringResource(if (locked) R.string.model_lock_on else R.string.model_lock_off)
            // 点锁只切换会话内的绑定，不能先触发模型行的全局选择。
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    ModelRow(
                        model = item.model,
                        imageTagRes = item.imageTagRes,
                        selected = current,
                        pinned = item.pinned,
                        enabled = enabled,
                        onClick = {
                            if (item.fromGroup) onSelectGrouped(profileId, item.model)
                            else onSelectFlat(item.model)
                        },
                    )
                }
                IconCircleButton(
                    icon = if (locked) AppIcons.Lock else AppIcons.Unlock,
                    contentDescription = "$label: ${item.model.displayName}",
                    modifier = Modifier.semantics { selected = locked },
                    enabled = lockEnabled,
                    tint = when {
                        locked -> MaterialTheme.colorScheme.primary
                        lockEnabled -> colors.processText
                        else -> colors.placeholder.copy(alpha = 0.5f)
                    },
                    onClick = { onToggleConversationModelLock(profileId, item.model) },
                )
            }
        }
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
