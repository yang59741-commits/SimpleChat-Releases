package com.simplechat.app.memory

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.theme.TextPrimaryLight

/** 脑区左下两片功能叶与左侧树干上枝共用的位置与叶柄锚点。 */
internal data class BrainLeafLayout(
    val tidyLeft: Dp,
    val tidyTop: Dp,
    val tidySize: Dp,
    val searchLeft: Dp,
    val searchTop: Dp,
    val searchSize: Dp,
) {
    /** 未翻面鲜绿叶柄尖端在叶框内的实测比例 (0.859, 0.043)。 */
    val tidyStemX: Dp get() = tidyLeft + tidySize * 0.859f
    val tidyStemY: Dp get() = tidyTop + tidySize * 0.043f

    /** 左右翻面并顺时针旋转 9° 后叶柄尖端的实测比例 (0.217, -0.008)。 */
    val searchStemX: Dp get() = searchLeft + searchSize * 0.217f
    val searchStemY: Dp get() = searchTop - searchSize * 0.008f
}

internal fun computeBrainLeafLayout(
    dioramaLeft: Dp,
    brainLeft: Dp,
    brainTop: Dp,
    brainWidth: Dp,
    brainHeight: Dp,
    heroHeight: Dp,
): BrainLeafLayout {
    val tidySize = (brainWidth * 0.18f).coerceIn(56.dp, 64.dp)
    val searchSize = (tidySize - 4.dp).coerceAtLeast(52.dp)
    val tidyLeft = (dioramaLeft + 21.dp).coerceAtLeast(brainLeft + brainWidth * 0.01f)
    val maxSearchTop = (heroHeight - searchSize - 4.dp).coerceAtLeast(brainTop)
    val searchTop = (brainTop + brainHeight * 0.89f).coerceAtMost(maxSearchTop)
    val tidyTop = (brainTop + brainHeight * 0.81f).coerceAtMost((searchTop - 16.dp).coerceAtLeast(brainTop))
    val searchLeft = tidyLeft + tidySize + 6.dp
    return BrainLeafLayout(
        tidyLeft = tidyLeft,
        tidyTop = tidyTop,
        tidySize = tidySize,
        searchLeft = searchLeft,
        searchTop = searchTop,
        searchSize = searchSize,
    )
}

/**
 * 脑区左下角的两片鲜绿功能叶（「整理」与「搜索」）。
 * 脑区叶色约定：功能按钮一律使用鲜绿叶 [R.drawable.memory_tidy_leaf_btn]，
 * 不用黄叶或枯叶，以区别于树枝历史叶及档案抽屉枯黄落叶的新旧语义。
 */
@Composable
internal fun BoxScope.BrainActionLeaves(
    leafPainter: Painter,
    layout: BrainLeafLayout,
    showTidyLeaf: Boolean,
    canConsolidate: Boolean,
    consolidating: Boolean,
    onConsolidate: () -> Unit,
    showSearchLeaf: Boolean,
    onOpenSearch: () -> Unit,
    dark: Boolean,
    motion: Boolean,
) {
    if (showTidyLeaf) {
        BrainLeafButton(
            leafPainter = leafPainter,
            size = layout.tidySize,
            icon = AppIcons.NotePen,
            label = stringResource(R.string.memory_timeline_consolidate),
            contentDescription = stringResource(R.string.memory_consolidate),
            enabled = canConsolidate && !consolidating,
            loading = consolidating,
            flipHorizontal = false,
            rotationDeg = 0f,
            contentPadding = PaddingValues(end = 5.dp, top = 8.dp),
            dark = dark,
            motion = motion,
            onClick = onConsolidate,
            modifier = Modifier
                .align(AbsoluteAlignment.TopLeft)
                .absolutePadding(left = layout.tidyLeft, top = layout.tidyTop)
                .zIndex(25f),
        )
    }
    if (showSearchLeaf) {
        BrainLeafButton(
            leafPainter = leafPainter,
            size = layout.searchSize,
            icon = AppIcons.Search,
            label = stringResource(R.string.memory_leaf_search),
            contentDescription = stringResource(R.string.memory_leaf_search_cd),
            enabled = true,
            loading = false,
            flipHorizontal = true,
            rotationDeg = 9f,
            contentPadding = PaddingValues(start = 5.dp, top = 8.dp),
            dark = dark,
            motion = motion,
            onClick = onOpenSearch,
            modifier = Modifier
                .align(AbsoluteAlignment.TopLeft)
                .absolutePadding(left = layout.searchLeft, top = layout.searchTop)
                .guideAnchor(GuideTarget.BrainSearch)
                .zIndex(25f),
        )
    }
}

@Composable
internal fun BrainLeafButton(
    leafPainter: Painter,
    size: Dp,
    icon: ImageVector,
    label: String,
    contentDescription: String,
    enabled: Boolean,
    loading: Boolean,
    flipHorizontal: Boolean,
    rotationDeg: Float,
    contentPadding: PaddingValues,
    dark: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.92f else 1f,
        animationSpec = if (motion) spring(dampingRatio = 0.65f, stiffness = 480f) else snap(),
        label = "brainLeafScale",
    )
    val activeAlpha = if (enabled || loading) 1f else 0.56f
    val ink = TextPrimaryLight
    val shadowColor = if (dark) Color.Black else Color(0xFF2D2119)
    val shadowAlpha = (if (dark) 0.42f else 0.18f) * activeAlpha
    val labelStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold,
    )
    val textSize = rememberTextMeasurer().measure(label, labelStyle, softWrap = false).size
    val showLabel = with(LocalDensity.current) {
        textSize.width.toDp() <= size * 0.50f && textSize.height.toDp() <= size * 0.29f
    }
    val spriteScaleX = if (flipHorizontal) -1f else 1f

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                rotationZ = rotationDeg
                scaleX = scale
                scaleY = scale
                alpha = activeAlpha
            }
            .semantics(mergeDescendants = true) { this.contentDescription = contentDescription }
            .clickable(
                interactionSource = interactions,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Subtle hand-drawn drop shadow behind the fresh-green crayon leaf sprite
        Image(
            painter = leafPainter,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            colorFilter = ColorFilter.tint(shadowColor),
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = 2.dp.toPx()
                    translationY = 3.dp.toPx()
                    scaleX = spriteScaleX
                    alpha = shadowAlpha
                },
        )
        Image(
            painter = leafPainter,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            colorFilter = memoryNightArtworkFilter(dark),
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = spriteScaleX
                },
        )
        // Aligned to the visual center of the green leaf blade; counter-rotate slightly so text stays readable.
        Column(
            modifier = Modifier
                .padding(contentPadding)
                .graphicsLayer {
                    rotationZ = -rotationDeg * 0.6f
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
        ) {
            val iconSize = if (showLabel) (size * 0.22f).coerceIn(12.dp, 14.dp) else 18.dp
            if (loading) {
                CircularProgressIndicator(Modifier.size(iconSize), color = ink, strokeWidth = 1.8.dp)
            } else {
                Icon(icon, null, Modifier.size(iconSize), tint = ink)
            }
            if (showLabel) Text(label, style = labelStyle, color = ink, maxLines = 1, softWrap = false)
        }
    }
}
