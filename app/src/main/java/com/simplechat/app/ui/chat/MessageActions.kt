package com.simplechat.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.ReadAloudEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import kotlin.math.min

/** 气泡下方快捷操作栏的布局类型。 */
internal enum class MessageActionsKind {
    /** 普通 AI 回复：复制/选词 · 重来/换模型/续写 · 朗读(长按重合成) · 分支 ┆ 删除 + 版本切换 + 元信息。 */
    ASSISTANT,
    /** 用户消息（右对齐）：复制/选词 · 分支 ┆ 删除 + 版本切换 + 元信息。 */
    USER,
    /** 托管生图回复：保留拍立得卡片自身操作，下方仅补 分支 ┆ 删除 + 版本切换。 */
    MANAGED_IMAGE,
}

/**
 * 气泡下方轻量操作栏：
 * - 最新消息自动展开，过往消息点按气泡后才平滑浮出；
 * - 多版本切换 `‹ n/m ›` 只要存在兄弟分支就常驻可见；
 * - 复制图标直接拉起全屏「复制 / 选词」；刷新图标弹出锚定手绘菜单（重新生成 / 换模型重写 / 续写）；
 *   朗读图标单击朗读/停止、长按重新合成；分支与删除以细竖虚线隔开，防止误触。
 */
@Composable
internal fun MessageActions(
    message: UiMessage,
    kind: MessageActionsKind,
    showActions: Boolean,
    peeked: Boolean,
    canContinue: Boolean,
    canSpeak: Boolean = true,
    speaking: Boolean = false,
    speechLoading: Boolean = false,
    onOpenCopy: () -> Unit = {},
    onRegenerate: () -> Unit = {},
    onRewriteWithModel: (() -> Unit)? = null,
    onContinue: () -> Unit = {},
    onSpeak: () -> Unit = {},
    onRespeak: (() -> Unit)? = null,
    onFork: () -> Unit = {},
    onDelete: () -> Unit = {},
    onVariantChange: (Int) -> Unit = {},
) {
    val colors = LocalChatColors.current
    val alignEnd = kind == MessageActionsKind.USER
    var regenMenuOpen by remember(message.id) { mutableStateOf(false) }
    LaunchedEffect(showActions) {
        if (!showActions) regenMenuOpen = false
    }

    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = if (alignEnd) 0.dp else 4.dp,
                end = if (alignEnd) 4.dp else 0.dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(
            ToolGap,
            if (alignEnd) Alignment.End else Alignment.Start,
        ),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (showActions) {
            when (kind) {
                MessageActionsKind.ASSISTANT -> {
                    if (message.content.isNotBlank()) {
                        ToolButton(
                            icon = AppIcons.Copy,
                            description = stringResource(R.string.bookmark_copy_or_select),
                            onClick = onOpenCopy,
                        )
                    }
                    Box {
                        ToolButton(
                            icon = AppIcons.Refresh,
                            description = stringResource(R.string.bookmark_regen_menu),
                            onClick = { regenMenuOpen = true },
                        )
                        AppMenu(
                            expanded = regenMenuOpen,
                            onDismissRequest = { regenMenuOpen = false },
                            alignEnd = false,
                        ) {
                            AppMenuItem(
                                label = stringResource(R.string.msg_regenerate),
                                icon = AppIcons.Refresh,
                                onClick = {
                                    regenMenuOpen = false
                                    onRegenerate()
                                },
                            )
                            if (onRewriteWithModel != null) {
                                AppMenuItem(
                                    label = stringResource(R.string.msg_rewrite_with_model),
                                    icon = AppIcons.SwitchArrows,
                                    onClick = {
                                        regenMenuOpen = false
                                        onRewriteWithModel()
                                    },
                                )
                            }
                            if (canContinue) {
                                AppMenuItem(
                                    label = stringResource(R.string.msg_continue),
                                    icon = AppIcons.Play,
                                    onClick = {
                                        regenMenuOpen = false
                                        onContinue()
                                    },
                                )
                            }
                        }
                    }
                    // 朗读：严格遵循 24 小时有效期；正在朗读时保留停止入口，有效期内支持长按重新合成
                    if (ReadAloudEnabled && (canSpeak || speaking)) {
                        ToolButton(
                            icon = if (speaking) AppIcons.Stop else AppIcons.Volume,
                            description = stringResource(if (speaking) R.string.tts_stop else R.string.tts_speak),
                            onClick = onSpeak,
                            onLongClick = if (canSpeak) onRespeak else null,
                            onLongClickLabel = if (canSpeak && onRespeak != null) {
                                stringResource(R.string.tts_respeak)
                            } else null,
                            loading = speaking && speechLoading,
                        )
                    }
                    ToolButton(
                        icon = AppIcons.Branch,
                        description = stringResource(R.string.msg_fork_from_here),
                        onClick = onFork,
                    )
                    VerticalDashedDivider(color = colors.outline.copy(alpha = 0.85f))
                    ToolButton(
                        icon = AppIcons.Trash,
                        description = stringResource(R.string.action_delete),
                        onClick = onDelete,
                        tintOverride = colors.danger,
                    )
                }

                MessageActionsKind.USER -> {
                    if (message.content.isNotBlank()) {
                        ToolButton(
                            icon = AppIcons.Copy,
                            description = stringResource(R.string.bookmark_copy_or_select),
                            onClick = onOpenCopy,
                        )
                    }
                    ToolButton(
                        icon = AppIcons.Branch,
                        description = stringResource(R.string.msg_fork_from_here),
                        onClick = onFork,
                    )
                    VerticalDashedDivider(color = colors.outline.copy(alpha = 0.85f))
                    ToolButton(
                        icon = AppIcons.Trash,
                        description = stringResource(R.string.action_delete),
                        onClick = onDelete,
                        tintOverride = colors.danger,
                    )
                }

                MessageActionsKind.MANAGED_IMAGE -> {
                    ToolButton(
                        icon = AppIcons.Branch,
                        description = stringResource(R.string.msg_fork_from_here),
                        onClick = onFork,
                    )
                    VerticalDashedDivider(color = colors.outline.copy(alpha = 0.85f))
                    ToolButton(
                        icon = AppIcons.Trash,
                        description = stringResource(R.string.action_delete),
                        onClick = onDelete,
                        tintOverride = colors.danger,
                    )
                }
            }
        }

        if (message.variantCount > 1) {
            VariantSwitcher(
                index = message.variantIndex,
                count = message.variantCount,
                onChange = onVariantChange,
            )
        }

        if (kind != MessageActionsKind.MANAGED_IMAGE) {
            AnimatedVisibility(
                visible = peeked,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(120)),
            ) {
                MessageMeta(
                    message = message,
                    modifier = Modifier.padding(
                        start = if (alignEnd) 0.dp else 6.dp,
                        end = if (alignEnd) 6.dp else 0.dp,
                    ),
                )
            }
        }
    }
}

/** 竖向细虚线（`┆`，1dp × 16dp），把常规操作与危险「删除」清楚隔开。 */
@Composable
private fun VerticalDashedDivider(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .padding(horizontal = 3.dp)
            .size(width = 1.dp, height = 16.dp),
    ) {
        val dashPx = 3.dp.toPx()
        val gapPx = 2.5.dp.toPx()
        val step = dashPx + gapPx
        val r = CornerRadius(size.width / 2f, size.width / 2f)
        var y = 0f
        while (y < size.height) {
            val h = min(dashPx, size.height - y)
            drawRoundRect(
                color = color,
                topLeft = Offset(0f, y),
                size = Size(size.width, h),
                cornerRadius = r,
            )
            y += step
        }
    }
}

/**
 * 「这条是谁写的、占多少 token」。
 *
 * token 数**算的是它进上下文的那部分**：正文 + 附件。
 * 思维链不计 —— 它只在本地展示，构造请求时不回传（§11.1），
 * 算进去会让这个数字与实际占用对不上。
 */
@Composable
private fun MessageMeta(message: UiMessage, modifier: Modifier = Modifier) {
    val colors = LocalChatColors.current
    val tokens = TokenEstimate.of(message.content) +
        attachmentTokenEstimate(message.attachments)

    // 老数据（v3 以前）与用户消息没有 model 这一列 → 只显示 token 数，不猜一个模型填上去
    val label = listOfNotNull(
        message.model?.takeIf { it.isNotBlank() },
        "$tokens tokens",
    ).joinToString(" · ")

    Text(
        text = label,
        modifier = modifier,
        style = MaterialTheme.typography.labelSmall,
        color = colors.placeholder,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** 操作栏按钮（demo `.tools button`）：40×40 触摸区、图标 17。 */
private val ToolButtonWidth = 40.dp
private val ToolButtonHeight = 40.dp
private val ToolIconSize = 17.dp
private val ToolGap = 2.dp
private val ToolButtonShape = RoundedCornerShape(8.dp)

/** demo `.tools button`：平时透明，按下垫一块输入框底色；不铺水波纹。支持可选长按。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ToolButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    loading: Boolean = false,
    tintOverride: Color? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) {
    val colors = LocalChatColors.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val tint = when {
        !enabled -> colors.placeholder
        tintOverride != null -> tintOverride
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
            onLongClick = onLongClick,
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
        modifier = Modifier
            .size(ToolButtonWidth, ToolButtonHeight)
            .background(if (pressed) colors.fieldBackground else Color.Transparent, ToolButtonShape)
            .then(clickModifier),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 1.8.dp,
                color = tint,
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = description,
                tint = tint,
                modifier = Modifier.size(ToolIconSize),
            )
        }
    }
}

/** 版本切换器 `‹ 2/3 ›`，对应槽位模型的多版本。 */
@Composable
fun VariantSwitcher(
    index: Int,
    count: Int,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToolButton(
            icon = AppIcons.ChevronLeft,
            description = stringResource(R.string.msg_variant_prev),
            onClick = { onChange(index - 1) },
            enabled = index > 0,
        )
        Text(
            text = "${index + 1}/$count",
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
            color = colors.processText,
            maxLines = 1,
            overflow = TextOverflow.Clip,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 30.dp),
        )
        ToolButton(
            icon = AppIcons.ChevronRight,
            description = stringResource(R.string.msg_variant_next),
            onClick = { onChange(index + 1) },
            enabled = index < count - 1,
        )
    }
}
