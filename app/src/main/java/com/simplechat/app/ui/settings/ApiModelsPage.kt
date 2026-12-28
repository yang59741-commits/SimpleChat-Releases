package com.simplechat.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.ModelVisibilityMode
import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.Res
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.ui.chat.imageTagRes
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.theme.LocalChatColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ApiModelsPage(
    stored: StoredSettings,
    provider: ProviderKind,
    fetching: Boolean,
    fetchMessage: String?,
    onFetchModels: () -> Unit,
    onSetVisibilityMode: (mode: ModelVisibilityMode, hiddenIds: Set<String>, visibleIds: List<String>) -> Unit,
    onToggleVisible: (modelId: String, visible: Boolean) -> Unit,
    onBatchSetVisible: (modelIds: Collection<String>, visible: Boolean) -> Unit,
    onTogglePinned: (modelId: String) -> Unit,
    onAddCustomModel: (modelId: String) -> Unit,
    onRemoveCustomModel: (modelId: String) -> Unit,
    onSetModelThinking: (modelId: String, enabled: Boolean?) -> Unit,
    onSetModelWindow: (modelId: String, window: Int?) -> Unit,
    onSetDefault: (String) -> Unit = {},
    onSetMaxOutput: (String, Int?) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    fetchFailed: Boolean = false,
) {
    val colors = LocalChatColors.current
    val activeProfile = stored.activeProfile
    val gatewayName = activeProfile?.name?.ifBlank { provider.displayName } ?: provider.displayName
    val defaultModelId = activeProfile?.modelId?.trim().orEmpty().ifBlank { stored.modelId.trim() }

    val catalog = remember(activeProfile, provider) {
        activeProfile?.catalogModels() ?: ModelCatalog.knownModels(provider)
    }
    val pinnedOrder = remember(activeProfile?.pinnedModelIds) {
        val map = LinkedHashMap<String, Int>()
        activeProfile?.pinnedModelIds.orEmpty().forEach { id ->
            val clean = id.trim()
            if (clean.isNotEmpty() && clean !in map) map[clean] = map.size
        }
        map
    }
    val sortedCatalog = remember(catalog, pinnedOrder) {
        if (pinnedOrder.isEmpty()) {
            catalog
        } else {
            val pinned = ArrayList<ModelInfo>()
            val rest = ArrayList<ModelInfo>(catalog.size)
            for (model in catalog) {
                if (model.id in pinnedOrder) pinned += model else rest += model
            }
            pinned.sortBy { pinnedOrder.getValue(it.id) }
            pinned + rest
        }
    }

    val customSet = remember(activeProfile?.customModelIds) {
        activeProfile?.customModelIds.orEmpty().map(String::trim).toSet()
    }
    val visibilityMode = activeProfile?.modelVisibilityMode ?: ModelVisibilityMode.EXCLUDE_HIDDEN
    val visibleCount = remember(catalog, activeProfile) {
        if (activeProfile == null) catalog.size else catalog.count { activeProfile.isModelVisible(it.id) }
    }
    val hiddenCount = (catalog.size - visibleCount).coerceAtLeast(0)

    val availableVendors = remember(catalog) {
        ModelVendorFilter.entries.filter { vendor -> catalog.any(vendor::matches) }
    }

    var searchQuery by remember(activeProfile?.id) { mutableStateOf("") }
    var statusTab by remember(activeProfile?.id) { mutableStateOf(ModelVisibilityTab.ALL) }
    var selectedVendor by remember(activeProfile?.id) { mutableStateOf<ModelVendorFilter?>(null) }
    val activeVendor = selectedVendor?.takeIf { it in availableVendors }

    val filteredModels = remember(sortedCatalog, activeProfile, searchQuery, statusTab, activeVendor) {
        sortedCatalog.filter { model ->
            val visible = activeProfile?.isModelVisible(model.id) ?: true
            val tabMatch = when (statusTab) {
                ModelVisibilityTab.ALL -> true
                ModelVisibilityTab.VISIBLE -> visible
                ModelVisibilityTab.HIDDEN -> !visible
            }
            tabMatch &&
                (activeVendor == null || activeVendor.matches(model)) &&
                matchesSearchQuery(model, searchQuery)
        }
    }

    val nonChatTargets = remember(catalog, activeProfile) {
        catalog.filter { model ->
            ProviderProfile.isLikelyNonChatModel(model.id) &&
                (activeProfile?.isModelVisible(model.id) ?: true)
        }
    }

    var pruneConfirmOpen by remember { mutableStateOf(false) }
    var addCustomDialogOpen by remember { mutableStateOf(false) }
    var removeCustomTarget by remember { mutableStateOf<ModelInfo?>(null) }
    var overrideTarget by remember { mutableStateOf<ModelInfo?>(null) }
    var localNotice by remember(activeProfile?.id) { mutableStateOf<String?>(null) }

    Column(modifier = modifier) {
        // ── 顶部固定概览 + 搜索框（独立于 LazyColumn，避免输入时失焦）──
        Spacer(Modifier.size(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = gatewayName,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.size(8.dp))
            Text(
                text = stringResource(R.string.api_models_row_value, visibleCount, catalog.size),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        Spacer(Modifier.size(8.dp))

        Row(
            modifier = Modifier
                .guideAnchor(GuideTarget.ModelSearch)
                .fillMaxWidth()
                .background(colors.fieldBackground, SketchShapes.Small)
                .crayonBorder(SketchShapes.Small, color = colors.outline, width = 1.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = AppIcons.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(17.dp),
            )
            BasicTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                enabled = !LocalInspectionMode.current,
                modifier = Modifier.weight(1f),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                singleLine = true,
                decorationBox = { inner ->
                    Box {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = stringResource(R.string.api_models_search_placeholder),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.placeholder,
                            )
                        }
                        inner()
                    }
                },
            )
            if (searchQuery.isNotEmpty()) {
                IconCircleButton(
                    icon = AppIcons.Close,
                    contentDescription = stringResource(R.string.action_clear),
                    onClick = { searchQuery = "" },
                    size = 24.dp,
                    iconSize = 14.dp,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.size(10.dp))

        // ── 虚拟化列表：筛选条 + 精简控制卡 + 模型列表 ──
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 筛选芯片条
            item(key = "filter_chips", contentType = "filters") {
                Row(
                    modifier = Modifier
                        .guideAnchor(GuideTarget.ModelVisibility)
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ModelFilterChip(
                        label = stringResource(R.string.api_models_filter_all, catalog.size),
                        selected = statusTab == ModelVisibilityTab.ALL,
                        onClick = { statusTab = ModelVisibilityTab.ALL },
                    )
                    ModelFilterChip(
                        label = stringResource(R.string.api_models_filter_visible, visibleCount),
                        selected = statusTab == ModelVisibilityTab.VISIBLE,
                        onClick = { statusTab = ModelVisibilityTab.VISIBLE },
                    )
                    ModelFilterChip(
                        label = stringResource(R.string.api_models_filter_hidden, hiddenCount),
                        selected = statusTab == ModelVisibilityTab.HIDDEN,
                        onClick = { statusTab = ModelVisibilityTab.HIDDEN },
                    )
                    availableVendors.forEach { vendor ->
                        ModelFilterChip(
                            label = vendor.label,
                            selected = activeVendor == vendor,
                            onClick = {
                                selectedVendor = if (activeVendor == vendor) null else vendor
                            },
                        )
                    }
                }
            }

            // 模式切换与快捷精简卡片
            item(key = "controls_card", contentType = "controls") {
                Column {
                    SettingsCard {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val excludeModeLabel = stringResource(R.string.api_models_mode_exclude)
                            val onlySelectedModeLabel = stringResource(R.string.api_models_mode_only_selected)
                            SegmentedSwitch(
                                options = listOf(
                                    ModelVisibilityMode.EXCLUDE_HIDDEN,
                                    ModelVisibilityMode.ONLY_SELECTED,
                                ),
                                selected = visibilityMode,
                                enabled = activeProfile != null,
                                onSelect = { nextMode ->
                                    if (nextMode != visibilityMode && activeProfile != null) {
                                        localNotice = null
                                        when (nextMode) {
                                            ModelVisibilityMode.ONLY_SELECTED -> {
                                                // 黑名单 -> 白名单：从当前可见项初始化，避免现有模型意外消失
                                                val currentlyVisible = catalog
                                                    .filter { activeProfile.isModelVisible(it.id) }
                                                    .map { it.id }
                                                onSetVisibilityMode(
                                                    ModelVisibilityMode.ONLY_SELECTED,
                                                    activeProfile.hiddenModelIds,
                                                    currentlyVisible,
                                                )
                                            }
                                            ModelVisibilityMode.EXCLUDE_HIDDEN -> {
                                                // 白名单 -> 黑名单：把当前未选项转为隐藏集，无缝衔接
                                                val currentlyHidden = catalog
                                                    .filterNot { activeProfile.isModelVisible(it.id) }
                                                    .map { it.id }
                                                    .toSet()
                                                onSetVisibilityMode(
                                                    ModelVisibilityMode.EXCLUDE_HIDDEN,
                                                    currentlyHidden,
                                                    activeProfile.visibleModelIds,
                                                )
                                            }
                                        }
                                    }
                                },
                                label = { mode ->
                                    when (mode) {
                                        ModelVisibilityMode.EXCLUDE_HIDDEN -> excludeModeLabel
                                        ModelVisibilityMode.ONLY_SELECTED -> onlySelectedModeLabel
                                    }
                                },
                                height = 36.dp,
                            )
                            Text(
                                text = stringResource(
                                    if (visibilityMode == ModelVisibilityMode.EXCLUDE_HIDDEN) {
                                        R.string.api_models_mode_exclude_hint
                                    } else {
                                        R.string.api_models_mode_only_selected_hint
                                    },
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        RowDivider(inset = 16.dp)

                        SettingsActionRow(
                            label = stringResource(R.string.api_models_prune_non_chat),
                            hint = if (nonChatTargets.isNotEmpty()) {
                                stringResource(R.string.api_models_prune_non_chat_hint, nonChatTargets.size)
                            } else {
                                stringResource(R.string.api_models_prune_non_chat_none)
                            },
                            enabled = nonChatTargets.isNotEmpty(),
                            onClick = { pruneConfirmOpen = true },
                        )

                        RowDivider(inset = 16.dp)

                        val filteredHasHidden = filteredModels.any { !(activeProfile?.isModelVisible(it.id) ?: true) }
                        val filteredHasVisible = filteredModels.any { activeProfile?.isModelVisible(it.id) ?: true }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            // 第一行：批量筛选勾选操作（柔和底色，左右等宽对齐）
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ModelManageActionTile(
                                    text = stringResource(R.string.api_models_select_filtered),
                                    icon = AppIcons.Check,
                                    enabled = filteredHasHidden,
                                    emphasized = false,
                                    accent = false,
                                    seed = 101,
                                    onClick = {
                                        localNotice = null
                                        onBatchSetVisible(filteredModels.map { it.id }, true)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                ModelManageActionTile(
                                    text = stringResource(R.string.api_models_hide_filtered),
                                    icon = AppIcons.Close,
                                    enabled = filteredHasVisible,
                                    emphasized = false,
                                    accent = false,
                                    seed = 103,
                                    onClick = {
                                        localNotice = null
                                        onBatchSetVisible(filteredModels.map { it.id }, false)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }

                            val required = stored.directoryRequirement(provider)
                            // 第二行：模型来源操作（拉取远端 / 手动添加，主次分明且等宽成对）
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ModelManageActionTile(
                                    text = stringResource(
                                        if (fetching) R.string.models_refreshing else R.string.api_models_fetch_remote,
                                    ),
                                    icon = AppIcons.Refresh,
                                    enabled = !fetching && required == null,
                                    emphasized = true,
                                    accent = false,
                                    seed = 107,
                                    onClick = {
                                        localNotice = null
                                        onFetchModels()
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                ModelManageActionTile(
                                    text = stringResource(R.string.api_models_add_custom),
                                    icon = AppIcons.Add,
                                    enabled = true,
                                    emphasized = true,
                                    accent = true,
                                    seed = 109,
                                    onClick = { addCustomDialogOpen = true },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            val feedback = when {
                                fetching -> stringResource(R.string.models_refreshing)
                                required != null -> stringResource(required)
                                else -> fetchMessage
                            }
                            if (!feedback.isNullOrBlank()) {
                                Text(
                                    text = feedback,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (fetchFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    localNotice?.let { SettingsFootnote(text = it, color = MaterialTheme.colorScheme.primary) }
                }
            }

            if (filteredModels.isEmpty()) {
                item(key = "empty_models", contentType = "empty") {
                    SettingsCard {
                        Text(
                            text = stringResource(R.string.api_models_empty_search),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 20.dp),
                        )
                    }
                }
            } else {
                items(
                    items = filteredModels,
                    key = { it.id },
                    contentType = { "model_row" },
                ) { model ->
                    val isVisible = activeProfile?.isModelVisible(model.id) ?: true
                    val isPinned = model.id in pinnedOrder
                    val isDefault = model.id == defaultModelId
                    val isCustom = model.id in customSet
                    val hasOverride = activeProfile != null && (
                        model.id in activeProfile.thinkingOverrides ||
                            model.id in activeProfile.contextWindowOverrides || model.id in activeProfile.maxOutputOverrides
                        )

                    ModelManageRow(
                        model = model,
                        imageTagRes = model.imageTagRes(activeProfile?.kind ?: provider),
                        visible = isVisible,
                        pinned = isPinned,
                        isDefault = isDefault,
                        isCustom = isCustom,
                        hasOverride = hasOverride,
                        onToggleVisible = { onToggleVisible(model.id, !isVisible) },
                        onTogglePinned = { onTogglePinned(model.id) },
                        onOpenOverrides = { overrideTarget = model },
                        onRemoveCustom = if (isCustom) {
                            { removeCustomTarget = model }
                        } else null,
                    )
                }
            }

            item(key = "nav_spacer", contentType = "spacer") {
                Spacer(Modifier.navigationBarsPadding())
            }
        }
    }

    // ── 弹窗 ──
    if (pruneConfirmOpen && nonChatTargets.isNotEmpty()) {
        val sampleLines = buildString {
            nonChatTargets.take(6).forEach { m ->
                append("• ")
                appendLine(m.id)
            }
            if (nonChatTargets.size > 6) {
                append(stringResource(R.string.api_models_prune_confirm_more, nonChatTargets.size))
            }
        }.trimEnd()
        AppConfirmDialog(
            title = stringResource(R.string.api_models_prune_confirm_title, nonChatTargets.size),
            message = stringResource(R.string.api_models_prune_confirm_body, sampleLines),
            confirmText = stringResource(R.string.api_models_prune_confirm_btn),
            onDismiss = { pruneConfirmOpen = false },
            onConfirm = {
                val ids = nonChatTargets.map { it.id }
                pruneConfirmOpen = false
                onBatchSetVisible(ids, false)
                localNotice = Res.get(R.string.api_models_prune_done, ids.size)
            },
        )
    }

    if (addCustomDialogOpen) {
        TextInputDialog(
            title = stringResource(R.string.api_models_add_custom_title),
            initial = "",
            placeholder = stringResource(R.string.api_models_add_custom_placeholder),
            description = stringResource(R.string.api_models_add_custom_hint),
            onDismiss = { addCustomDialogOpen = false },
            onConfirm = { raw ->
                val clean = raw.trim()
                if (clean.isNotEmpty()) {
                    addCustomDialogOpen = false
                    onAddCustomModel(clean)
                }
            },
        )
    }

    removeCustomTarget?.let { target ->
        AppConfirmDialog(
            title = stringResource(R.string.api_models_remove_custom_title),
            message = stringResource(R.string.api_models_remove_custom_body, target.id),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { removeCustomTarget = null },
            onConfirm = {
                removeCustomTarget = null
                onRemoveCustomModel(target.id)
            },
        )
    }

    overrideTarget?.let { target ->
        val latestModel = catalog.firstOrNull { it.id == target.id } ?: target
        val thinkingOverride = activeProfile?.thinkingOverrides?.get(target.id)
        val windowOverride = activeProfile?.contextWindowOverrides?.get(target.id)
        ModelCapabilityOverrideDialog(
            model = latestModel,
            thinkingOverride = thinkingOverride,
            windowOverride = windowOverride,
            maxOutput = activeProfile?.maxOutputOverrides?.get(target.id),
            onSetDefault = if (target.id != defaultModelId) ({ onSetDefault(target.id) }) else null,
            onMaxOutputChange = { onSetMaxOutput(target.id, it) },
            onThinkingChange = { next -> onSetModelThinking(target.id, next) },
            onWindowChange = { next -> onSetModelWindow(target.id, next) },
            onDismiss = { overrideTarget = null },
        )
    }
}
