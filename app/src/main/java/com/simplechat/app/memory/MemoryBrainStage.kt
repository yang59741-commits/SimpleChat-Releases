package com.simplechat.app.memory

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.simplechat.app.R
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.TabularNumbers
import kotlin.math.roundToInt

@Composable
internal fun BrainHeroStage(
    artwork: MemoryArtwork,
    brainWidth: Dp,
    heroHeight: Dp,
    leafLayout: BrainLeafLayout,
    counts: Map<MemoryZone, Int>,
    selectedZone: MemoryZone?,
    staleGoalCount: Int,
    showTidyLeaf: Boolean,
    canConsolidate: Boolean,
    consolidating: Boolean,
    onConsolidate: () -> Unit,
    showSearchLeaf: Boolean,
    onOpenSearch: () -> Unit,
    dark: Boolean,
    motion: Boolean,
    onSelectZone: (MemoryZone) -> Unit,
    onTapEmpty: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(heroHeight).guideAnchor(GuideTarget.BrainZones),
    ) {
        // Full-size interactive 2.5D brain puzzle centered horizontally on clean paper
        BrainClayStage(
            artwork = artwork,
            brainWidth = brainWidth,
            counts = counts,
            selectedZone = selectedZone,
            staleGoalCount = staleGoalCount,
            dark = dark,
            motion = motion,
            onSelectZone = onSelectZone,
            onTapEmpty = onTapEmpty,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = BrainTopPadding)
                .zIndex(1f),
        )
        BrainActionLeaves(
            leafPainter = artwork[R.drawable.memory_tidy_leaf_btn],
            layout = leafLayout,
            showTidyLeaf = showTidyLeaf,
            canConsolidate = canConsolidate,
            consolidating = consolidating,
            onConsolidate = onConsolidate,
            showSearchLeaf = showSearchLeaf,
            onOpenSearch = onOpenSearch,
            dark = dark,
            motion = motion,
        )
    }
}

@Composable
private fun BrainClayStage(
    artwork: MemoryArtwork,
    brainWidth: Dp,
    counts: Map<MemoryZone, Int>,
    selectedZone: MemoryZone?,
    staleGoalCount: Int,
    dark: Boolean,
    motion: Boolean,
    onSelectZone: (MemoryZone) -> Unit,
    onTapEmpty: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val haptic = LocalHapticFeedback.current
    val lifts = MemoryZone.BRAIN_DRAW_ORDER.associateWith { zone ->
        animateFloatAsState(
            targetValue = if (selectedZone == zone) 1f else 0f,
            animationSpec = if (motion) spring(dampingRatio = 0.62f, stiffness = 360f) else snap(),
            label = "lobeLift_${zone.id}",
        )
    }
    val latestOnSelect by rememberUpdatedState(onSelectZone)
    val latestOnTapEmpty by rememberUpdatedState(onTapEmpty)
    val compactLabels = brainWidth < 260.dp || LocalDensity.current.fontScale > 1.15f

    Box(
        modifier = modifier
            .width(brainWidth)
            .pointerInput(selectedZone) {
                val top = BrainHeadroom.roundToPx()
                detectTapGestures { offset ->
                    val w = size.width.toFloat()
                    val h = (size.height - top).toFloat()
                    if (w <= 0f || h <= 0f) return@detectTapGestures
                    val hit = MemoryZone.hitTestDisplayedBrain(
                        offset.x / w, (offset.y - top) / h, LobeLift.toPx() / h, selectedZone,
                    ) { lifts.getValue(it).value }
                    if (hit != null) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        latestOnSelect(hit)
                    } else latestOnTapEmpty()
                }
            }
            .padding(top = BrainHeadroom)
            .aspectRatio(MemoryZone.BRAIN_ASPECT_RATIO),
    ) {
        MemoryZone.BRAIN_DRAW_ORDER.forEachIndexed { index, zone ->
            val selected = selectedZone == zone
            val lift = lifts.getValue(zone)
            val pieceAlpha = animateFloatAsState(
                targetValue = if (selectedZone != null && !selected) 0.82f else 1f,
                animationSpec = if (motion) tween(160) else snap(),
                label = "lobeAlpha_${zone.id}",
            )
            // 只在层级越过阈值时重组，逐帧位移和透明度留在图层内读取。
            val pieceZ by remember(zone, selectedZone, lift) {
                derivedStateOf { zone.layerZ(selectedZone, lift.value) }
            }
            ClaySpriteWithShadow(
                painter = artwork[zone.clayDrawableRes],
                contentDescription = null,
                lift = lift,
                liftDp = LobeLift,
                shadowDropDp = 7.dp,
                opacity = pieceAlpha,
                dark = dark,
                shadowZ = if (selected) 9.5f else pieceZ - 0.1f,
                spriteZ = pieceZ,
            )
            AnchoredOverlay(zone, lift, Modifier.fillMaxSize().zIndex(if (selected) 20f else 12f + index)) {
                BrainZonePill(
                    zone = zone,
                    compact = compactLabels,
                    count = counts[zone] ?: 0,
                    selected = selected,
                    showDot = zone == MemoryZone.GOAL && staleGoalCount > 0,
                    dotColor = colors.warning,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelectZone(zone)
                    },
                    modifier = Modifier.graphicsLayer {
                        alpha = if (selectedZone != null && !selected) 0.88f else 1f
                    },
                )
            }
        }
    }
}

@Composable
private fun ClaySpriteWithShadow(
    painter: Painter,
    contentDescription: String?,
    lift: State<Float>,
    liftDp: Dp,
    shadowDropDp: Dp,
    opacity: State<Float>,
    dark: Boolean,
    shadowZ: Float = 0f,
    spriteZ: Float = 1f,
) {
    val shadowColor = if (dark) Color.Black else Color(0xFF2D2119)
    val baseShadowAlpha = if (dark) 0.44f else 0.20f
    Image(
        painter = painter,
        contentDescription = null,
        contentScale = ContentScale.FillBounds,
        colorFilter = ColorFilter.tint(shadowColor),
        modifier = Modifier.fillMaxSize().zIndex(shadowZ).graphicsLayer {
            compositingStrategy = CompositingStrategy.ModulateAlpha
            val progress = lift.value
            translationX = (2.dp + 2.dp * progress).toPx()
            translationY = (5.dp + shadowDropDp * progress).toPx()
            scaleX = 1f + 0.02f * progress
            scaleY = scaleX
            this.alpha = baseShadowAlpha * (1f - 0.12f * progress)
        },
    )
    Image(
        painter = painter,
        contentDescription = contentDescription,
        contentScale = ContentScale.FillBounds,
        colorFilter = memoryNightArtworkFilter(dark),
        modifier = Modifier.fillMaxSize().zIndex(spriteZ).graphicsLayer {
            compositingStrategy = CompositingStrategy.ModulateAlpha
            translationY = -(liftDp.toPx() * lift.value)
            scaleX = MemoryZone.lobeScale(lift.value)
            scaleY = scaleX
            alpha = opacity.value
        },
    )
}

@Composable
internal fun BrainZonePill(
    zone: MemoryZone,
    count: Int,
    selected: Boolean,
    showDot: Boolean,
    dotColor: Color,
    onClick: () -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    Row(
        modifier = modifier
            .hardShadow(ChipShape, offsetX = 1.dp, offsetY = 1.5.dp, cacheMask = false)
            .clip(ChipShape)
            .background(if (selected) colors.capsuleSelected else colors.card.copy(alpha = 0.93f), ChipShape)
            .border(
                width = if (selected) 1.dp else 1.3.dp,
                color = if (selected) primary else zone.pillBorderColor(colors.card),
                shape = ChipShape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 4.dp else 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 4.dp),
    ) {
        if (!compact) MemoryZoneIcon(zone = zone, modifier = Modifier.size(13.dp))
        Text(
            text = stringResource(zone.shortLabelRes),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = if (selected) primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelSmall.merge(TabularNumbers).copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
            color = when {
                selected -> primary
                count == 0 -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            softWrap = false,
        )
        if (showDot) Box(Modifier.size(6.dp).background(dotColor, CircleShape))
    }
}

@Composable
private fun AnchoredOverlay(zone: MemoryZone, lift: State<Float>, modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val label = measurables.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
        val risePx = LobeLift.toPx()
        layout(width, height) {
            val transform = zone.labelTransform(width, height, label.width, label.height, lift.value, risePx)
            label.placeWithLayer(
                x = (zone.anchorX * width - label.width / 2f).roundToInt(),
                y = (zone.anchorY * height - label.height / 2f - transform.rise).roundToInt(),
            ) {
                scaleX = transform.scale
                scaleY = transform.scale
            }
        }
    }
}
