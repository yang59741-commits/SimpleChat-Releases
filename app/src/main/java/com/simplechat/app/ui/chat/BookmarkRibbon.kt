package com.simplechat.app.ui.chat

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.ui.common.CrayonNoise
import com.simplechat.app.ui.common.PaperGrain
import com.simplechat.app.ui.common.jitterContours
import com.simplechat.app.ui.common.toJitteredPath
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlin.math.roundToInt

/** 单条横向手绘纸片书签形状（供绘制与测试共享）。 */
@Immutable
internal class PaperBookmarkRibbonShape(
    private val anchorEdge: BookmarkSide,
    private val tail: BookmarkRibbonTail,
    private val seed: Int,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(
            buildRibbonTabPath(
                size = size,
                side = anchorEdge,
                tail = tail,
                seed = seed,
                density = density,
                inset = 0f,
                closeRoot = true,
            ),
        )

    override fun equals(other: Any?): Boolean =
        other is PaperBookmarkRibbonShape && anchorEdge == other.anchorEdge && tail == other.tail && seed == other.seed

    override fun hashCode(): Int = (anchorEdge.hashCode() * 31 + tail.hashCode()) * 31 + seed
}

@Composable
internal fun BookmarkRibbonTab(
    action: MessageAction,
    index: Int,
    side: BookmarkSide,
    mode: BookmarkAttachMode,
    seed: Int,
    motionEnabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    verticalAbove: Boolean? = null,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val paperColor = bookmarkRibbonPaperColor(index, dark)
    val borderColor = colors.crayonLine
    val tint = if (action.destructive) colors.danger else MaterialTheme.colorScheme.onSurface
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressPullPx by animateDpAsState(
        targetValue = if (pressed && motionEnabled) 2.dp else 0.dp,
        animationSpec = tween(80),
        label = "bookmarkRibbonPress$index",
    )
    val fill = if (pressed) lerp(paperColor, borderColor, if (dark) 0.14f else 0.08f) else paperColor
    val pullSign = if (side == BookmarkSide.RIGHT) 1 else -1
    val surface = Modifier.bookmarkRibbonSurface(
        side = side,
        mode = mode,
        tail = bookmarkRibbonTail(index),
        seed = seed,
        paperColor = fill,
        borderColor = borderColor,
        shadowColor = colors.hardShadow,
        dark = dark,
    )

    Box(
        modifier = modifier
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClickLabel = action.label,
                onClick = onClick,
            )
            .semantics { contentDescription = action.label },
        contentAlignment = Alignment.Center,
    ) {
        if (verticalAbove != null) {
            ShortBookmarkPaper(action, index, verticalAbove, pressPullPx, tint, surface)
            return@Box
        }
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = BookmarkTabVerticalInset)
                .offset { IntOffset(pressPullPx.roundToPx() * pullSign, 0) }
                .then(surface)
                .padding(
                    start = if (side == BookmarkSide.RIGHT) 10.dp else 14.dp,
                    end = if (side == BookmarkSide.RIGHT) 14.dp else 10.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (side == BookmarkSide.RIGHT) Arrangement.Start else Arrangement.End,
        ) {
            Icon(
                imageVector = action.icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = action.shortLabel,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = 12.5.sp,
                    lineHeight = 15.sp,
                ),
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun bookmarkRibbonPaperColor(index: Int, dark: Boolean): Color =
    when (Math.floorMod(index, 4)) {
        // 温柔杏桃纸（夹手账）
        0 -> if (dark) Color(0xFF42322A) else Color(0xFFFCE8D5)
        // 奶油鹅黄纸（记下来）
        1 -> if (dark) Color(0xFF3F3828) else Color(0xFFFAF0C8)
        // 雾蓝晴空纸（去画图）
        2 -> if (dark) Color(0xFF2B3844) else Color(0xFFDCEBF5)
        // 鼠尾草浅绿纸（看大图 / 第 4 条）
        else -> if (dark) Color(0xFF2C3B2D) else Color(0xFFDFF0DC)
    }

private fun Modifier.bookmarkRibbonSurface(
    side: BookmarkSide,
    mode: BookmarkAttachMode,
    tail: BookmarkRibbonTail,
    seed: Int,
    paperColor: Color,
    borderColor: Color,
    shadowColor: Color,
    dark: Boolean,
): Modifier = drawWithCache {
    val strokePx = BookmarkStrokeWidth.toPx()
    val insetPx = strokePx / 2f + 0.5.dp.toPx()
    val valid = size.width > insetPx * 2f + 16f && size.height > insetPx * 2f + 8f
    if (!valid) {
        return@drawWithCache onDrawWithContent { drawContent() }
    }

    val fillPath = buildRibbonTabPath(
        size = size,
        side = side,
        tail = tail,
        seed = seed,
        density = this,
        inset = 0f,
        closeRoot = true,
    )
    val openRoot = mode == BookmarkAttachMode.TUCKED_OUTSIDE
    val strokeSource = buildRibbonTabPath(
        size = size,
        side = side,
        tail = tail,
        seed = seed,
        density = this,
        inset = insetPx,
        closeRoot = !openRoot,
    )
    val borderPath = jitterContours(
        source = strokeSource,
        step = 3.2.dp.toPx(),
        amplitude = 0.65.dp.toPx(),
        frequency = 1f / 20.dp.toPx(),
        seed = seed,
        pinEnds = openRoot,
    ).toJitteredPath()
    val borderStroke = Stroke(
        width = strokePx,
        cap = StrokeCap.Round,
        join = StrokeJoin.Round,
    )
    val grainBrush = PaperGrain.brush(dark, density)
    val creaseWidthPx = BookmarkCreaseWidth.toPx().coerceAtMost(size.width * 0.28f)
    val creaseBrush = if (openRoot) {
        val creaseInk = shadowColor.copy(alpha = 0.24f)
        if (side == BookmarkSide.RIGHT) {
            Brush.horizontalGradient(
                colors = listOf(creaseInk, Color.Transparent),
                startX = 0f,
                endX = creaseWidthPx,
            )
        } else {
            Brush.horizontalGradient(
                colors = listOf(Color.Transparent, creaseInk),
                startX = size.width - creaseWidthPx,
                endX = size.width,
            )
        }
    } else {
        null
    }
    val creaseLeft = if (side == BookmarkSide.RIGHT) 0f else size.width - creaseWidthPx
    val shadowDx = if (side == BookmarkSide.RIGHT) (-3).dp.toPx() else 3.dp.toPx()
    val shadowDy = 3.dp.toPx()

    onDrawWithContent {
        if (!openRoot) {
            translate(shadowDx, shadowDy) {
                drawPath(fillPath, shadowColor)
            }
        }
        clipPath(fillPath) {
            drawPath(fillPath, paperColor)
            drawRect(brush = grainBrush)
            if (creaseBrush != null) {
                drawRect(
                    brush = creaseBrush,
                    topLeft = Offset(creaseLeft, 0f),
                    size = Size(creaseWidthPx, size.height),
                )
            }
        }
        drawContent()
        drawPath(borderPath, borderColor, style = borderStroke)
    }
}

private fun buildRibbonTabPath(
    size: Size,
    side: BookmarkSide,
    tail: BookmarkRibbonTail,
    seed: Int,
    density: Density,
    inset: Float,
    closeRoot: Boolean,
): Path = with(density) {
    val w = size.width
    val h = size.height
    if (w <= inset * 2f + 16f || h <= inset * 2f + 8f) return Path()

    val topY = inset
    val bottomY = h - inset
    val midY = (topY + bottomY) / 2f
    val innerW = w - inset * 2f
    val tailLen = 11.dp.toPx().coerceAtMost(innerW * 0.22f)
    val waveAmp = 0.85.dp.toPx()
    val scale = density.density.coerceAtLeast(0.5f)
    val horizSteps = (innerW / 8.dp.toPx()).roundToInt().coerceIn(4, 18)

    fun edgeWave(t: Float, xPx: Float, rowSeed: Int): Float {
        // 两端收平，保证与根边及旗尾尖角干净衔接
        val taper = (minOf(t, 1f - t) / 0.18f).coerceIn(0f, 1f)
        val smooth = taper * taper * (3f - 2f * taper)
        return CrayonNoise.sample((xPx / scale) * 0.055f, rowSeed * 0.7f, seed + rowSeed) * waveAmp * smooth
    }

    Path().apply {
        if (side == BookmarkSide.RIGHT) {
            val rootX = if (closeRoot) inset else 0f
            val outerX = w - inset
            val topEndX = when (tail) {
                BookmarkRibbonTail.SWALLOWTAIL -> outerX
                BookmarkRibbonTail.PENNANT -> outerX - tailLen
                BookmarkRibbonTail.ANGLED_CUT -> outerX
            }
            val bottomEndX = when (tail) {
                BookmarkRibbonTail.SWALLOWTAIL -> outerX
                BookmarkRibbonTail.PENNANT -> outerX - tailLen
                BookmarkRibbonTail.ANGLED_CUT -> outerX - tailLen * 0.65f
            }

            moveTo(rootX, topY)
            for (i in 1..horizSteps) {
                val t = i.toFloat() / horizSteps
                val x = lerpBookmarkFloat(rootX, topEndX, t)
                lineTo(x, topY + edgeWave(t, x, 1))
            }

            when (tail) {
                BookmarkRibbonTail.SWALLOWTAIL -> {
                    lineTo(outerX - tailLen * 0.85f, midY)
                    lineTo(bottomEndX, bottomY)
                }
                BookmarkRibbonTail.PENNANT -> {
                    lineTo(outerX, midY)
                    lineTo(bottomEndX, bottomY)
                }
                BookmarkRibbonTail.ANGLED_CUT -> {
                    for (j in 1..4) {
                        val u = j / 4f
                        val y = lerpBookmarkFloat(topY, bottomY, u)
                        val baseX = lerpBookmarkFloat(topEndX, bottomEndX, u)
                        val jitter = if (j < 4) CrayonNoise.sample(u * 3.1f, 2.3f, seed + 29) * 1.4.dp.toPx() else 0f
                        lineTo((baseX + jitter).coerceIn(rootX + 8f, outerX), y)
                    }
                }
            }

            for (i in 1..horizSteps) {
                val t = i.toFloat() / horizSteps
                val x = lerpBookmarkFloat(bottomEndX, rootX, t)
                lineTo(x, bottomY + edgeWave(t, x, 2))
            }
            if (closeRoot) close()
        } else {
            val rootX = if (closeRoot) w - inset else w
            val outerX = inset
            val topEndX = when (tail) {
                BookmarkRibbonTail.SWALLOWTAIL -> outerX
                BookmarkRibbonTail.PENNANT -> outerX + tailLen
                BookmarkRibbonTail.ANGLED_CUT -> outerX
            }
            val bottomEndX = when (tail) {
                BookmarkRibbonTail.SWALLOWTAIL -> outerX
                BookmarkRibbonTail.PENNANT -> outerX + tailLen
                BookmarkRibbonTail.ANGLED_CUT -> outerX + tailLen * 0.65f
            }

            moveTo(rootX, topY)
            for (i in 1..horizSteps) {
                val t = i.toFloat() / horizSteps
                val x = lerpBookmarkFloat(rootX, topEndX, t)
                lineTo(x, topY + edgeWave(t, x, 1))
            }

            when (tail) {
                BookmarkRibbonTail.SWALLOWTAIL -> {
                    lineTo(outerX + tailLen * 0.85f, midY)
                    lineTo(bottomEndX, bottomY)
                }
                BookmarkRibbonTail.PENNANT -> {
                    lineTo(outerX, midY)
                    lineTo(bottomEndX, bottomY)
                }
                BookmarkRibbonTail.ANGLED_CUT -> {
                    for (j in 1..4) {
                        val u = j / 4f
                        val y = lerpBookmarkFloat(topY, bottomY, u)
                        val baseX = lerpBookmarkFloat(topEndX, bottomEndX, u)
                        val jitter = if (j < 4) CrayonNoise.sample(u * 3.1f, 2.3f, seed + 29) * 1.4.dp.toPx() else 0f
                        lineTo((baseX - jitter).coerceIn(outerX, rootX - 8f), y)
                    }
                }
            }

            for (i in 1..horizSteps) {
                val t = i.toFloat() / horizSteps
                val x = lerpBookmarkFloat(bottomEndX, rootX, t)
                lineTo(x, bottomY + edgeWave(t, x, 2))
            }
            if (closeRoot) close()
        }
    }
}

internal fun lerpBookmarkFloat(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

private val BookmarkTabVerticalInset = 2.dp
private val BookmarkStrokeWidth = 1.6.dp
private val BookmarkCreaseWidth = 8.dp
