package com.simplechat.app.media

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuDivider
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors

private val StudioToolSize = 40.dp
private val StudioToolIconSize = 17.dp
internal val StudioToolGap = 2.dp
internal val StudioToolShape = RoundedCornerShape(8.dp)

/**
 * 画室安静图标按钮（与聊天 `MessageActions` 的 `ToolButton` 一致）：
 * 40×40dp 触摸区、17dp 图标、平时透明、按下或菜单打开时垫 `fieldBackground`。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StudioToolButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) {
    val colors = LocalChatColors.current
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val tint = when {
        !enabled -> colors.placeholder
        active -> MaterialTheme.colorScheme.onSurface
        else -> colors.processText
    }
    val clickModifier = if (onLongClick != null) {
        Modifier.combinedClickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onClickLabel = description,
            onLongClickLabel = onLongClickLabel,
            onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongClick()
            },
            onClick = onClick,
        )
    } else {
        Modifier.clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onClickLabel = description,
            onClick = onClick,
        )
    }
    Box(
        modifier = modifier
            .size(StudioToolSize)
            .background(
                if (pressed || active) colors.fieldBackground else Color.Transparent,
                StudioToolShape,
            )
            .then(clickModifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = tint,
            modifier = Modifier.size(StudioToolIconSize),
        )
    }
}

/**
 * 作品卡下方的安静图标操作行（与聊天 `MessageActions` 同套语言），同行整合多版本切换与可展开缩略图条：
 * `[圈改]` · `[重画 ▾]` · `[保存(长按另存为)]` · `[⋯]` (+ `10dp` + `‹ n/m ›`)
 */
@Composable
internal fun StudioArtworkActionRow(
    showActions: Boolean,
    favorite: Boolean,
    referenced: Boolean,
    attachedToChat: Boolean,
    canEditDraft: Boolean,
    canSubmit: Boolean,
    submitting: Boolean,
    onCircleEdit: () -> Unit,
    onRedraw: () -> Unit,
    onReuse: () -> Unit,
    onSave: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleReference: () -> Unit,
    onAttachToChat: () -> Unit,
    onClipToZine: () -> Unit,
    onMintSticker: () -> Unit,
    onSaveToVault: () -> Unit,
    onCopyPrompt: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    onContinue: (() -> Unit)? = null,
    onSaveAs: (() -> Unit)? = null,
    variantGroup: StudioTurnGroup? = null,
    variantIndex: Int = 0,
    onVariantChange: (Int) -> Unit = {},
    stripExpanded: Boolean? = null,
    onToggleStrip: (() -> Unit)? = null,
) {
    val groupKey = variantGroup?.key.orEmpty()
    val activeKey = variantGroup?.variants?.getOrNull(variantIndex)?.id.orEmpty()
    var redoOpen by remember(groupKey, activeKey) { mutableStateOf(false) }
    var moreOpen by remember(groupKey, activeKey) { mutableStateOf(false) }
    LaunchedEffect(showActions) {
        if (!showActions) {
            redoOpen = false
            moreOpen = false
        }
    }

    StudioActionRowShell(
        showActions = showActions,
        variantGroup = variantGroup,
        variantIndex = variantIndex,
        onVariantChange = onVariantChange,
        stripExpanded = stripExpanded,
        onToggleStrip = onToggleStrip,
        modifier = modifier,
    ) {
        StudioToolButton(
            icon = AppIcons.Edit,
            description = stringResource(R.string.markup_action),
            enabled = canSubmit,
            onClick = onCircleEdit,
        )
        StudioRedoMenuButton(
            expanded = redoOpen,
            onExpandedChange = { redoOpen = it },
            canEditDraft = canEditDraft,
            canSubmit = canSubmit,
            onRedraw = onRedraw,
            onReuse = onReuse,
            onContinue = onContinue,
        )
        StudioToolButton(
            icon = AppIcons.Download,
            description = stringResource(R.string.imagegen_save),
            enabled = canEditDraft,
            onClick = onSave,
            onLongClick = onSaveAs,
            onLongClickLabel = onSaveAs?.let { stringResource(R.string.studio_save_as) },
        )
        Box {
            StudioToolButton(
                icon = AppIcons.More,
                description = stringResource(R.string.studio_more),
                enabled = canEditDraft || !submitting,
                active = moreOpen,
                onClick = { moreOpen = true },
            )
            AppMenu(
                expanded = moreOpen,
                onDismissRequest = { moreOpen = false },
                alignEnd = false,
                scrollable = true,
            ) {
                AppMenuItem(
                    label = stringResource(if (favorite) R.string.studio_remove_favorite else R.string.gallery_favorite),
                    icon = if (favorite) AppIcons.StarFilled else AppIcons.Star,
                ) {
                    moreOpen = false
                    onToggleFavorite()
                }
                AppMenuItem(
                    label = stringResource(if (referenced) R.string.imagegen_as_reference_added else R.string.imagegen_as_reference),
                    icon = if (referenced) AppIcons.Check else AppIcons.Image,
                ) {
                    moreOpen = false
                    if (canEditDraft) onToggleReference()
                }
                AppMenuItem(
                    label = stringResource(if (attachedToChat) R.string.imagegen_attach_done else R.string.imagegen_attach),
                    icon = if (attachedToChat) AppIcons.Check else AppIcons.PlusCircle,
                ) {
                    moreOpen = false
                    if (!attachedToChat && !submitting) onAttachToChat()
                }
                AppMenuDivider()
                AppMenuItem(stringResource(R.string.zine_clip_action), AppIcons.Feather) {
                    moreOpen = false
                    onClipToZine()
                }
                AppMenuItem(stringResource(R.string.sticker_mint_action), AppIcons.Sticker) {
                    moreOpen = false
                    onMintSticker()
                }
                AppMenuItem(stringResource(R.string.vault_save_as_char), AppIcons.Users) {
                    moreOpen = false
                    onSaveToVault()
                }
                AppMenuDivider()
                AppMenuItem(stringResource(R.string.imagegen_copy_prompt), AppIcons.Copy) {
                    moreOpen = false
                    onCopyPrompt()
                }
                AppMenuItem(stringResource(R.string.action_delete), AppIcons.Trash, destructive = true) {
                    moreOpen = false
                    if (canEditDraft) onDelete()
                }
            }
        }
    }
}

/**
 * 无成图轮次（绘制中 / 失败 / 已停止 / 已中断）下方的安静行：
 * - 绘制中仅在多版本时显示版本切换；
 * - 失败/停止/中断在展开态提供 `[重画 ▾ (重画 / 改描述再画)]` 与 `[⋯ (复制提示词 / 删除)]`，并同行整合版本切换。
 */
@Composable
internal fun StudioNoImageActionRow(
    showActions: Boolean,
    canEditDraft: Boolean,
    canSubmit: Boolean,
    submitting: Boolean,
    onRedraw: () -> Unit,
    onReuse: () -> Unit,
    onCopyPrompt: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    variantGroup: StudioTurnGroup? = null,
    variantIndex: Int = 0,
    onVariantChange: (Int) -> Unit = {},
    stripExpanded: Boolean? = null,
    onToggleStrip: (() -> Unit)? = null,
) {
    val groupKey = variantGroup?.key.orEmpty()
    val activeKey = variantGroup?.variants?.getOrNull(variantIndex)?.id.orEmpty()
    var redoOpen by remember(groupKey, activeKey) { mutableStateOf(false) }
    var moreOpen by remember(groupKey, activeKey) { mutableStateOf(false) }
    LaunchedEffect(showActions) {
        if (!showActions) {
            redoOpen = false
            moreOpen = false
        }
    }

    StudioActionRowShell(
        showActions = showActions,
        variantGroup = variantGroup,
        variantIndex = variantIndex,
        onVariantChange = onVariantChange,
        stripExpanded = stripExpanded,
        onToggleStrip = onToggleStrip,
        modifier = modifier,
    ) {
        StudioRedoMenuButton(
            expanded = redoOpen,
            onExpandedChange = { redoOpen = it },
            canEditDraft = canEditDraft,
            canSubmit = canSubmit,
            onRedraw = onRedraw,
            onReuse = onReuse,
        )
        Box {
            StudioToolButton(
                icon = AppIcons.More,
                description = stringResource(R.string.studio_more),
                enabled = canEditDraft || !submitting,
                active = moreOpen,
                onClick = { moreOpen = true },
            )
            AppMenu(
                expanded = moreOpen,
                onDismissRequest = { moreOpen = false },
                alignEnd = false,
            ) {
                AppMenuItem(stringResource(R.string.imagegen_copy_prompt), AppIcons.Copy) {
                    moreOpen = false
                    onCopyPrompt()
                }
                AppMenuItem(stringResource(R.string.action_delete), AppIcons.Trash, destructive = true) {
                    moreOpen = false
                    if (canEditDraft) onDelete()
                }
            }
        }
    }
}

@Composable
private fun StudioRedoMenuButton(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    canEditDraft: Boolean,
    canSubmit: Boolean,
    onRedraw: () -> Unit,
    onReuse: () -> Unit,
    onContinue: (() -> Unit)? = null,
) {
    Box {
        StudioToolButton(
            icon = AppIcons.Refresh,
            description = stringResource(R.string.studio_redo_menu),
            enabled = canEditDraft || canSubmit,
            active = expanded,
            onClick = { onExpandedChange(true) },
        )
        AppMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
            alignEnd = false,
        ) {
            if (canSubmit) {
                AppMenuItem(
                    label = stringResource(R.string.imagegen_redo),
                    icon = AppIcons.Refresh,
                ) {
                    onExpandedChange(false)
                    onRedraw()
                }
            }
            if (canEditDraft) {
                AppMenuItem(
                    label = stringResource(R.string.studio_edit_and_redo),
                    icon = AppIcons.FileText,
                ) {
                    onExpandedChange(false)
                    onReuse()
                }
            }
            if (canSubmit && onContinue != null) {
                AppMenuItem(
                    label = stringResource(R.string.studio_continue_version),
                    icon = AppIcons.Branch,
                ) {
                    onExpandedChange(false)
                    onContinue()
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StudioActionRowShell(
    showActions: Boolean,
    variantGroup: StudioTurnGroup?,
    variantIndex: Int,
    onVariantChange: (Int) -> Unit,
    stripExpanded: Boolean?,
    onToggleStrip: (() -> Unit)?,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit,
) {
    val variants = variantGroup?.variants.orEmpty()
    val hasVariants = variants.size > 1
    val groupKey = variantGroup?.key.orEmpty()
    var localStripExpanded by rememberSaveable(groupKey) { mutableStateOf(false) }
    val expanded = stripExpanded ?: localStripExpanded
    val toggleStrip = onToggleStrip ?: { localStripExpanded = !localStripExpanded }
    val motionEnabled = rememberMotionEnabled()

    AnimatedVisibility(
        visible = showActions || hasVariants,
        enter = if (motionEnabled) fadeIn(tween(160)) + expandVertically(tween(180)) else EnterTransition.None,
        exit = if (motionEnabled) fadeOut(tween(120)) + shrinkVertically(tween(140)) else ExitTransition.None,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(StudioToolGap),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (showActions) actions()
                if (showActions && hasVariants) Spacer(Modifier.width(10.dp))
                if (hasVariants) {
                    StudioInlineVariantSwitcher(
                        index = variantIndex,
                        count = variants.size,
                        expanded = expanded,
                        onChange = onVariantChange,
                        onToggleExpanded = toggleStrip,
                    )
                }
            }
            if (hasVariants && expanded) {
                StudioVariantThumbnailStrip(
                    variants = variants,
                    index = variantIndex,
                    onChange = onVariantChange,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
    }
}
