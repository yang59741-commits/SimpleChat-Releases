package com.simplechat.app.media

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.ui.chat.ChipTextStyle
import com.simplechat.app.ui.chat.InputPanel
import com.simplechat.app.ui.chat.PanelSectionTitle
import com.simplechat.app.ui.chat.rememberAttachmentImage
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppSwitch
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.performToggle
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.settings.pulseSettingIntoView
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.TabularNumbers

/** 创作台尽量避开顶栏，键盘挤压时至少保留可用高度的一半。 */
internal fun Modifier.studioControlsBelowHeader(headerHeight: Density.() -> Int): Modifier =
    layout { measurable, constraints ->
        val maxH = constraints.maxHeight
        val cappedMaxH = if (maxH == Constraints.Infinity) {
            maxH
        } else {
            val belowHeader = maxH - headerHeight()
            maxOf(belowHeader, maxH / 2).coerceIn(constraints.minHeight, maxH)
        }
        val placeable = measurable.measure(constraints.copy(maxHeight = cappedMaxH))
        layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
    }

@Composable
private fun StudioToolbarButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    content: @Composable (Color) -> Unit,
) {
    val colors = LocalChatColors.current
    val ink = when {
        !enabled -> colors.placeholder
        active -> colors.sayText
        else -> MaterialTheme.colorScheme.onBackground
    }
    Row(
        modifier = modifier
            .heightIn(min = 44.dp)
            .crayonPressable(
                shape = SketchShapes.Chip,
                background = Color.Transparent,
                onClick = onClick,
                enabled = enabled,
                shadow = false,
                borderWidth = 0.dp,
            )
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        content(ink)
    }
}

/** 画幅、素材卡和上一张可横滑，预估费用固定在发送键旁。 */
@Composable
internal fun StudioComposerToolbar(
    aspectPreset: ImageAspectPreset,
    watermark: Boolean,
    transparent: Boolean,
    canvasPanelOpen: Boolean,
    vaultCount: Int,
    showLastReference: Boolean,
    estimatedFen: Int,
    enabled: Boolean,
    onToggleCanvasPanel: () -> Unit,
    onOpenVault: () -> Unit,
    onAttachLastReference: () -> Unit,
    modifier: Modifier = Modifier,
    lastReference: Attachment? = null,
) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    val hasCustomOptions = aspectPreset != ImageAspectPreset.AUTO || transparent || !watermark
    val chevronRotation by animateFloatAsState(
        targetValue = if (canvasPanelOpen) 180f else 0f,
        animationSpec = tween(180, easing = MotionEasing),
        label = "canvasChevron",
    )

    Row(
        modifier = modifier.fillMaxWidth().padding(end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StudioToolbarButton(
                active = canvasPanelOpen || hasCustomOptions,
                modifier = Modifier.guideAnchor(GuideTarget.StudioRatio),
                onClick = onToggleCanvasPanel,
                enabled = enabled,
            ) { ink ->
                AspectRatioMiniGlyph(
                    preset = aspectPreset,
                    color = ink,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = if (aspectPreset == ImageAspectPreset.AUTO) {
                        stringResource(R.string.imagegen_ratio_auto)
                    } else {
                        aspectPreset.apiLabel
                    },
                    style = ChipTextStyle,
                    color = ink,
                    maxLines = 1,
                )
                if (transparent || !watermark) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .background(if (enabled) primary else colors.placeholder, CircleShape),
                    )
                }
                Icon(
                    imageVector = AppIcons.ChevronDown,
                    contentDescription = null,
                    tint = ink,
                    modifier = Modifier
                        .size(13.dp)
                        .rotate(chevronRotation),
                )
            }

            StudioToolbarButton(
                active = vaultCount > 0,
                onClick = onOpenVault,
                enabled = enabled,
            ) { ink ->
                Icon(AppIcons.Palette, contentDescription = null, tint = ink, modifier = Modifier.size(15.dp))
                Text(
                    text = if (vaultCount > 0) {
                        stringResource(R.string.imagegen_opt_vault) + " · $vaultCount"
                    } else {
                        stringResource(R.string.imagegen_opt_vault)
                    },
                    style = ChipTextStyle,
                    color = ink,
                    maxLines = 1,
                )
            }

            if (showLastReference) {
                StudioToolbarButton(
                    onClick = onAttachLastReference,
                    enabled = enabled,
                ) { ink ->
                    val thumb = lastReference?.let { rememberAttachmentImage(it, 96) }
                    if (thumb != null) {
                        Image(thumb, null, Modifier.size(18.dp).clip(SketchShapes.Chip), contentScale = ContentScale.Crop)
                    } else {
                        Icon(AppIcons.StackedImages, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
                    }
                    Text(
                        text = stringResource(R.string.imagegen_reference_last),
                        style = ChipTextStyle,
                        color = ink,
                        maxLines = 1,
                    )
                }
            }
        }

        // 右端常驻预估费用（界面只显金额，读屏仍完整播报预估文案）
        if (estimatedFen < 0) {
            Text(
                text = stringResource(R.string.image_cost_unknown),
                style = MaterialTheme.typography.labelMedium.merge(TabularNumbers),
                color = colors.processText,
                maxLines = 1,
            )
        } else {
            val estCostLabel = stringResource(R.string.imagegen_est_cost, estimatedFen / 100.0)
            Text(
                text = stringResource(R.string.studio_cost_amount, estimatedFen / 100.0),
                style = MaterialTheme.typography.labelMedium.merge(TabularNumbers),
                color = colors.processText,
                maxLines = 1,
                modifier = Modifier.clearAndSetSemantics { contentDescription = estCostLabel },
            )
        }
    }
}

/**
 * 可视化「画幅与画面设置」展开面板（与主聊天 `ThinkingPanel` 共用 `InputPanel` 纸卡壳）：
 * - 3×2 可视化比例卡片（真实按比例画出小画框，一眼看懂竖屏手账/壁纸/横图）；
 * - 两个清爽的 `AppSwitch` 开关行：原生透明贴纸 + 去除 AI 水印。
 */
@Composable
internal fun StudioCanvasSettingsPanel(
    visible: Boolean,
    aspectPreset: ImageAspectPreset,
    watermark: Boolean,
    transparent: Boolean,
    enabled: Boolean,
    onSelectAspect: (ImageAspectPreset) -> Unit,
    onWatermarkChange: (Boolean) -> Unit,
    onTransparentChange: (Boolean) -> Unit,
    transparencySupported: Boolean = true,
    watermarkHighlight: Int = 0,
    onHighlightFinished: () -> Unit = {},
) {
    val colors = LocalChatColors.current
    val haptic = LocalHapticFeedback.current
    val presets = ImageAspectPreset.entries

    InputPanel(visible = visible) {
        PageGuide(TourChapter.CANVAS, ready = watermarkHighlight == 0)
        PanelSectionTitle(text = stringResource(R.string.imagegen_canvas_section_ratio), modifier = Modifier.guideAnchor(GuideTarget.CanvasRatio))
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            presets.chunked(3).forEachIndexed { rowIdx, rowPresets ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowPresets.forEachIndexed { colIdx, preset ->
                        AspectPresetCard(
                            preset = preset,
                            selected = preset == aspectPreset,
                            enabled = enabled,
                            seed = 61 + rowIdx * 11 + colIdx * 3,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectAspect(preset)
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        DashedDivider()
        Spacer(Modifier.height(12.dp))

        PanelSectionTitle(text = stringResource(R.string.imagegen_canvas_section_output))
        Spacer(Modifier.height(6.dp))

        CanvasToggleRow(
            modifier = Modifier.guideAnchor(GuideTarget.CanvasSticker),
            title = stringResource(R.string.imagegen_opt_transparent),
            subtitle = stringResource(if (transparencySupported) R.string.imagegen_canvas_opt_transparent_hint else R.string.media_err_transparent_model),
            checked = transparent && transparencySupported,
            enabled = enabled && transparencySupported,
            onCheckedChange = { on ->
                haptic.performToggle(on)
                onTransparentChange(on)
            },
        )
        CanvasToggleRow(
            modifier = Modifier.guideAnchor(GuideTarget.CanvasWatermark).then(if (watermarkHighlight > 0) {
                // Let InputPanel finish its 200 ms expansion before scrolling to the highlighted option.
                Modifier.pulseSettingIntoView(watermarkHighlight, settleMillis = 240, onFinished = onHighlightFinished)
            } else Modifier),
            title = stringResource(R.string.imagegen_canvas_opt_no_watermark),
            subtitle = stringResource(R.string.imagegen_canvas_opt_no_watermark_hint),
            checked = !watermark,
            enabled = enabled,
            onCheckedChange = { noWatermark ->
                haptic.performToggle(noWatermark)
                onWatermarkChange(!noWatermark)
            },
        )
    }
}

@Composable
private fun AspectPresetCard(
    preset: ImageAspectPreset,
    selected: Boolean,
    enabled: Boolean,
    seed: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    val title = if (preset == ImageAspectPreset.AUTO) {
        stringResource(R.string.imagegen_ratio_short_auto)
    } else {
        preset.apiLabel
    }
    val sub = stringResource(
        when (preset) {
            ImageAspectPreset.AUTO -> R.string.imagegen_ratio_sub_auto
            ImageAspectPreset.SQUARE_1_1 -> R.string.imagegen_ratio_sub_1_1
            ImageAspectPreset.PORTRAIT_3_4 -> R.string.imagegen_ratio_sub_3_4
            ImageAspectPreset.WALLPAPER_9_16 -> R.string.imagegen_ratio_sub_9_16
            ImageAspectPreset.LANDSCAPE_4_3 -> R.string.imagegen_ratio_sub_4_3
            ImageAspectPreset.LANDSCAPE_16_9 -> R.string.imagegen_ratio_sub_16_9
        },
    )
    val ink = when {
        !enabled -> colors.placeholder
        selected -> colors.sayText
        else -> MaterialTheme.colorScheme.onSurface
    }

    Column(
        modifier = modifier
            .crayonPressable(
                shape = SketchShapes.Small,
                background = if (selected) colors.capsuleSelected else colors.fieldBackground.copy(alpha = 0.55f),
                onClick = onClick,
                shadow = false,
                borderWidth = if (selected) 1.6.dp else 1.dp,
                borderColor = if (selected) primary else colors.outline,
                wobble = 0.45f,
                seed = seed,
                enabled = enabled,
            )
            .padding(vertical = 9.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        AspectRatioMiniGlyph(
            preset = preset,
            color = if (selected) primary else ink.copy(alpha = 0.78f),
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            color = ink,
            maxLines = 1,
        )
        Text(
            text = sub,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) colors.sayText.copy(alpha = 0.85f) else colors.processText,
            maxLines = 1,
        )
    }
}

@Composable
private fun CanvasToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = if (enabled) MaterialTheme.colorScheme.onSurface else colors.placeholder,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = colors.processText,
            )
        }
        AppSwitch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** 按真实画幅比例绘制的小画框图标（`AUTO` 用虚线小框表示自适应）。 */
@Composable
internal fun AspectRatioMiniGlyph(
    preset: ImageAspectPreset,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val strokePx = (size.minDimension * 0.11f).coerceIn(1.3.dp.toPx(), 2.dp.toPx())
        val maxSpan = size.minDimension - strokePx * 1.4f
        val (wFrac, hFrac) = when (preset) {
            ImageAspectPreset.AUTO -> 0.86f to 0.86f
            ImageAspectPreset.SQUARE_1_1 -> 0.84f to 0.84f
            ImageAspectPreset.PORTRAIT_3_4 -> 0.70f to 0.94f
            ImageAspectPreset.WALLPAPER_9_16 -> 0.56f to 0.98f
            ImageAspectPreset.LANDSCAPE_4_3 -> 0.94f to 0.70f
            ImageAspectPreset.LANDSCAPE_16_9 -> 0.98f to 0.56f
        }
        val rw = maxSpan * wFrac
        val rh = maxSpan * hFrac
        val left = (size.width - rw) / 2f
        val top = (size.height - rh) / 2f
        val corner = CornerRadius((size.minDimension * 0.14f).coerceAtLeast(2.dp.toPx()))
        val stroke = if (preset == ImageAspectPreset.AUTO) {
            Stroke(
                width = strokePx,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(strokePx * 2.2f, strokePx * 1.6f)),
            )
        } else {
            Stroke(width = strokePx)
        }
        drawRoundRect(
            color = color,
            topLeft = Offset(left, top),
            size = Size(rw, rh),
            cornerRadius = corner,
            style = stroke,
        )
    }
}
