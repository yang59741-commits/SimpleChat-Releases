package com.simplechat.app.memory

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.hypot
import kotlin.math.roundToInt

// Sampled directly from memory_history_branch.webp so the upper sprout twig matches trunk & branch bark.
private val BarkFill = Color(0xFFBA8F65)
private val BarkHighlight = Color(0xFFCCA27A)
private val BarkInk = Color(0xFF53443E)

// Measured pixel geometry of the 3 seamless hand-painted trunk slices (drawable-nodpi).
private const val TrunkEdgePx = 148f
private const val TrunkTopSrcW = 357f
private const val TrunkTopSrcH = 854f
private const val TrunkMidSrcW = 192f
private const val TrunkMidSrcH = 400f
private const val TrunkRootsSrcW = 568f
private const val TrunkRootsSrcH = 686f
private val TrunkVisibleWidth = 16.5.dp

internal data class MemoryTreeLayout(
    val brainTop: Dp,
    val brainHeight: Dp,
    val drawerTop: Dp,
    val groundHeight: Dp,
    val leaves: BrainLeafLayout,
    val showTidyLeaf: Boolean,
    val showSearchLeaf: Boolean,
)

internal fun computeMemoryTreeLayout(
    availWidth: Dp,
    brainTop: Dp,
    brainWidth: Dp,
    brainHeight: Dp,
    heroHeight: Dp,
    brainToBranchGap: Dp,
    timelineHeight: Dp,
    drawerRevealGap: Dp,
    groundWidth: Dp,
    showTidyLeaf: Boolean,
    showSearchLeaf: Boolean,
): MemoryTreeLayout {
    val dioramaWidth = availWidth.coerceAtMost(448.dp)
    val dioramaLeft = (availWidth - dioramaWidth) / 2
    val brainLeft = (availWidth - brainWidth) / 2
    val leaves = computeBrainLeafLayout(
        dioramaLeft = dioramaLeft,
        brainLeft = brainLeft,
        brainTop = brainTop,
        brainWidth = brainWidth,
        brainHeight = brainHeight,
        heroHeight = heroHeight,
    )
    val drawerTop = heroHeight + brainToBranchGap + timelineHeight + drawerRevealGap
    return MemoryTreeLayout(
        brainTop = brainTop,
        brainHeight = brainHeight,
        drawerTop = drawerTop,
        groundHeight = groundWidth / ArchiveGroundAspectRatio,
        leaves = leaves,
        showTidyLeaf = showTidyLeaf,
        showSearchLeaf = showSearchLeaf,
    )
}

/**
 * 沿记忆页最左侧贯穿整页的手绘绘本树干：
 * - 使用三段无缝透明 WebP（带嫩芽分叉的树梢、可平铺中段、底部盘根）按整数像素拼接，贴紧视口左缘 `x = 0`；
 * - 上段在「约定」拼图下缘抽出微拱渐变细枝接入可见的「整理」「搜索」功能叶；
 * - 中段无缝衬在历史树枝（`MemoryHistoryTimeline`）后方；
 * - 下段盘根落入底部档案抽屉左侧的秋日落叶丛中。
 */
@Composable
internal fun MemoryTreeTrunk(
    artwork: MemoryArtwork,
    layout: MemoryTreeLayout,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    val trunk = artwork.trunk ?: return
    val shadowColor = if (dark) Color.Black else Color(0xFF2D2119)
    val shadowAlpha = if (dark) 0.40f else 0.16f
    val artworkFilter = memoryNightArtworkFilter(dark)
    val shadowFilter = ColorFilter.tint(shadowColor)

    Spacer(
        modifier = modifier
            .clipToBounds()
            .drawWithCache {
                val pxScale = TrunkVisibleWidth.toPx() / TrunkEdgePx
                val topW = (TrunkTopSrcW * pxScale).roundToInt().coerceAtLeast(1)
                val topH = (TrunkTopSrcH * pxScale).roundToInt().coerceAtLeast(1)
                val midW = (TrunkMidSrcW * pxScale).roundToInt().coerceAtLeast(1)
                val midH = (TrunkMidSrcH * pxScale).roundToInt().coerceAtLeast(1)
                val rootsW = (TrunkRootsSrcW * pxScale).roundToInt().coerceAtLeast(1)
                val rootsH = (TrunkRootsSrcH * pxScale).roundToInt().coerceAtLeast(1)

                val targetMidStartY = (layout.brainTop + layout.brainHeight * 0.51f).toPx().roundToInt()
                val topY = (targetMidStartY - topH).coerceAtLeast(2.dp.toPx().roundToInt())
                val midStartY = topY + topH
                val rootsBottomY = (layout.drawerTop + layout.groundHeight * 0.80f).toPx().roundToInt()
                val rootsTopY = (rootsBottomY - rootsH).coerceAtLeast(midStartY)

                val shadowDxPx = 1.5.dp.toPx()
                val shadowDyPx = 3.dp.toPx()
                val shadowDxInt = shadowDxPx.roundToInt()
                val shadowDyInt = shadowDyPx.roundToInt()

                // Upper sprout twig emerging with a tapered collar and gentle arch into visible action leaves
                val sproutY = (layout.brainTop + layout.brainHeight * 0.785f).toPx()
                val sproutOrigin = Offset(10.5.dp.toPx(), sproutY)
                val trunkEdgeX = TrunkVisibleWidth.toPx() - 0.7.dp.toPx()
                val tidyStem = Offset(layout.leaves.tidyStemX.toPx(), layout.leaves.tidyStemY.toPx())
                val searchStem = Offset(layout.leaves.searchStemX.toPx(), layout.leaves.searchStemY.toPx())
                val tuckPx = 2.dp.toPx()
                val archLiftPx = 3.dp.toPx()

                val twigFillMain: Path?
                val twigOutlineMain: Path?
                val twigFillSub: Path?
                val twigOutlineSub: Path?
                val collarFillNear: Path?
                val collarOutlineNear: Path?
                val collarFillMid: Path?
                val collarOutlineMid: Path?

                fun buildCollarPair(p0: Offset, ctrl: Offset, p2: Offset, collarT: Float, endT: Float): Pair<Path, Path> {
                    val fillPath = quadSegmentPath(p0, ctrl, p2, 0f, endT)
                    val outPath = quadSegmentPath(p0, ctrl, p2, collarT.coerceAtMost(endT), endT)
                    return fillPath to outPath
                }

                if (layout.showTidyLeaf && layout.showSearchLeaf) {
                    val join = Offset(tidyStem.x + 1.5.dp.toPx(), tidyStem.y - 1.dp.toPx())
                    val ctrl1 = Offset(
                        x = lerp(sproutOrigin.x, join.x, 0.48f),
                        y = minOf(sproutOrigin.y, join.y) - archLiftPx,
                    )
                    val ctrl2 = Offset(
                        x = lerp(join.x, searchStem.x, 0.52f),
                        y = lerp(join.y, searchStem.y, 0.30f),
                    )
                    val searchEnd = extendPastTip(ctrl2, searchStem, tuckPx)
                    val collarT = collarParam(sproutOrigin.x, ctrl1.x, trunkEdgeX)
                    val collarStart = quadPoint(sproutOrigin, ctrl1, join, collarT)
                    val collarCtrl = quadControlTail(ctrl1, join, collarT)

                    twigFillMain = Path().apply {
                        moveTo(sproutOrigin.x, sproutOrigin.y)
                        quadraticTo(ctrl1.x, ctrl1.y, join.x, join.y)
                        quadraticTo(ctrl2.x, ctrl2.y, searchEnd.x, searchEnd.y)
                    }
                    twigOutlineMain = Path().apply {
                        moveTo(collarStart.x, collarStart.y)
                        quadraticTo(collarCtrl.x, collarCtrl.y, join.x, join.y)
                        quadraticTo(ctrl2.x, ctrl2.y, searchEnd.x, searchEnd.y)
                    }
                    val (nearFill, nearOut) = buildCollarPair(sproutOrigin, ctrl1, join, collarT, 0.16f)
                    val (midFill, midOut) = buildCollarPair(sproutOrigin, ctrl1, join, collarT, 0.30f)
                    collarFillNear = nearFill
                    collarOutlineNear = nearOut
                    collarFillMid = midFill
                    collarOutlineMid = midOut

                    val tidyEnd = Offset(tidyStem.x - 1.4.dp.toPx(), tidyStem.y + 1.4.dp.toPx())
                    val subPath = Path().apply {
                        moveTo(join.x, join.y)
                        lineTo(tidyEnd.x, tidyEnd.y)
                    }
                    twigFillSub = subPath
                    twigOutlineSub = subPath
                } else if (layout.showSearchLeaf) {
                    val ctrl = Offset(
                        x = lerp(sproutOrigin.x, searchStem.x, 0.52f),
                        y = minOf(sproutOrigin.y, searchStem.y) - archLiftPx,
                    )
                    val searchEnd = extendPastTip(ctrl, searchStem, tuckPx)
                    val collarT = collarParam(sproutOrigin.x, ctrl.x, trunkEdgeX)
                    val collarStart = quadPoint(sproutOrigin, ctrl, searchEnd, collarT)
                    val collarCtrl = quadControlTail(ctrl, searchEnd, collarT)

                    twigFillMain = Path().apply {
                        moveTo(sproutOrigin.x, sproutOrigin.y)
                        quadraticTo(ctrl.x, ctrl.y, searchEnd.x, searchEnd.y)
                    }
                    twigOutlineMain = Path().apply {
                        moveTo(collarStart.x, collarStart.y)
                        quadraticTo(collarCtrl.x, collarCtrl.y, searchEnd.x, searchEnd.y)
                    }
                    val (nearFill, nearOut) = buildCollarPair(sproutOrigin, ctrl, searchEnd, collarT, 0.14f)
                    val (midFill, midOut) = buildCollarPair(sproutOrigin, ctrl, searchEnd, collarT, 0.26f)
                    collarFillNear = nearFill
                    collarOutlineNear = nearOut
                    collarFillMid = midFill
                    collarOutlineMid = midOut
                    twigFillSub = null
                    twigOutlineSub = null
                } else if (layout.showTidyLeaf) {
                    val ctrl = Offset(
                        x = lerp(sproutOrigin.x, tidyStem.x, 0.48f),
                        y = minOf(sproutOrigin.y, tidyStem.y) - archLiftPx,
                    )
                    val tidyEnd = Offset(tidyStem.x - 1.1.dp.toPx(), tidyStem.y + 1.0.dp.toPx())
                    val collarT = collarParam(sproutOrigin.x, ctrl.x, trunkEdgeX)
                    val collarStart = quadPoint(sproutOrigin, ctrl, tidyStem, collarT)
                    val collarCtrl = quadControlTail(ctrl, tidyStem, collarT)

                    twigFillMain = Path().apply {
                        moveTo(sproutOrigin.x, sproutOrigin.y)
                        quadraticTo(ctrl.x, ctrl.y, tidyStem.x, tidyStem.y)
                        lineTo(tidyEnd.x, tidyEnd.y)
                    }
                    twigOutlineMain = Path().apply {
                        moveTo(collarStart.x, collarStart.y)
                        quadraticTo(collarCtrl.x, collarCtrl.y, tidyStem.x, tidyStem.y)
                        lineTo(tidyEnd.x, tidyEnd.y)
                    }
                    val (nearFill, nearOut) = buildCollarPair(sproutOrigin, ctrl, tidyStem, collarT, 0.16f)
                    val (midFill, midOut) = buildCollarPair(sproutOrigin, ctrl, tidyStem, collarT, 0.30f)
                    collarFillNear = nearFill
                    collarOutlineNear = nearOut
                    collarFillMid = midFill
                    collarOutlineMid = midOut
                    twigFillSub = null
                    twigOutlineSub = null
                } else {
                    twigFillMain = null
                    twigOutlineMain = null
                    twigFillSub = null
                    twigOutlineSub = null
                    collarFillNear = null
                    collarOutlineNear = null
                    collarFillMid = null
                    collarOutlineMid = null
                }

                val collarNearInkStroke = Stroke(width = 5.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val collarNearFillStroke = Stroke(width = 3.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val collarMidInkStroke = Stroke(width = 5.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val collarMidFillStroke = Stroke(width = 3.1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val twigMainInkStroke = Stroke(width = 4.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val twigMainFillStroke = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val twigMainHiStroke = Stroke(width = 1.0.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val twigSubInkStroke = Stroke(width = 3.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val twigSubFillStroke = Stroke(width = 2.0.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val twigSubHiStroke = Stroke(width = 0.85.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val twigHiDx = -0.4.dp.toPx()
                val twigHiDy = -0.6.dp.toPx()

                val hasTwig = twigOutlineMain != null
                val twigLayerPaint = if (hasTwig) {
                    artworkFilter?.let { filter -> Paint().apply { colorFilter = filter } }
                } else null
                val twigLayerBounds = if (hasTwig) {
                    val right = (maxOf(
                        if (layout.showSearchLeaf) searchStem.x else 0f,
                        if (layout.showTidyLeaf) tidyStem.x else 0f,
                    ) + 16.dp.toPx()).coerceAtMost(size.width)
                    val top = (minOf(sproutY, tidyStem.y, searchStem.y) - 18.dp.toPx()).coerceAtLeast(0f)
                    val bottom = (maxOf(sproutY, tidyStem.y, searchStem.y) + 16.dp.toPx()).coerceAtMost(size.height)
                    Rect(left = 0f, top = top, right = right, bottom = bottom)
                } else Rect.Zero

                fun DrawScope.drawTrunkSlices(
                    offsetX: Int,
                    offsetY: Int,
                    filter: ColorFilter?,
                    alpha: Float,
                ) {
                    drawImage(
                        image = trunk.top,
                        dstOffset = IntOffset(offsetX, topY + offsetY),
                        dstSize = IntSize(topW, topH),
                        alpha = alpha,
                        colorFilter = filter,
                    )
                    if (rootsTopY > midStartY) {
                        val span = rootsTopY - midStartY
                        val tileCount = (span.toFloat() / midH).roundToInt().coerceAtLeast(1)
                        for (i in 0 until tileCount) {
                            val y0 = midStartY + (i * span) / tileCount
                            val y1 = midStartY + ((i + 1) * span) / tileCount
                            drawImage(
                                image = trunk.mid,
                                dstOffset = IntOffset(offsetX, y0 + offsetY),
                                dstSize = IntSize(midW, (y1 - y0).coerceAtLeast(1)),
                                alpha = alpha,
                                colorFilter = filter,
                            )
                        }
                    }
                    drawImage(
                        image = trunk.roots,
                        dstOffset = IntOffset(offsetX, rootsTopY + offsetY),
                        dstSize = IntSize(rootsW, rootsH),
                        alpha = alpha,
                        colorFilter = filter,
                    )
                }

                fun DrawScope.drawTwigOutlinePass(color: Color, alpha: Float = 1f) {
                    collarOutlineNear?.let { drawPath(it, color = color, alpha = alpha, style = collarNearInkStroke) }
                    collarOutlineMid?.let { drawPath(it, color = color, alpha = alpha, style = collarMidInkStroke) }
                    twigOutlineMain?.let { drawPath(it, color = color, alpha = alpha, style = twigMainInkStroke) }
                    twigOutlineSub?.let { drawPath(it, color = color, alpha = alpha, style = twigSubInkStroke) }
                }

                fun DrawScope.drawTwigFillPass() {
                    collarFillNear?.let { drawPath(it, color = BarkFill, style = collarNearFillStroke) }
                    collarFillMid?.let { drawPath(it, color = BarkFill, style = collarMidFillStroke) }
                    twigFillMain?.let { drawPath(it, color = BarkFill, style = twigMainFillStroke) }
                    twigFillSub?.let { drawPath(it, color = BarkFill, style = twigSubFillStroke) }
                }

                onDrawBehind {
                    // 1. Soft drop shadow underneath the 3-slice trunk and upper sprout twig
                    drawTrunkSlices(shadowDxInt, shadowDyInt, shadowFilter, shadowAlpha)
                    if (hasTwig) {
                        translate(left = shadowDxPx, top = shadowDyPx) {
                            twigOutlineMain?.let { drawPath(it, color = shadowColor, alpha = shadowAlpha, style = twigMainInkStroke) }
                            twigOutlineSub?.let { drawPath(it, color = shadowColor, alpha = shadowAlpha, style = twigSubInkStroke) }
                        }
                    }

                    // 2. Hand-painted 3-slice storybook trunk (with unified night filter)
                    drawTrunkSlices(0, 0, artworkFilter, 1f)

                    // 3. Upper sprout twig emerging cleanly from trunk bark into visible action leaves
                    if (hasTwig) {
                        if (twigLayerPaint != null) {
                            drawContext.canvas.saveLayer(twigLayerBounds, twigLayerPaint)
                        }
                        try {
                            drawTwigOutlinePass(BarkInk)
                            drawTwigFillPass()
                            translate(left = twigHiDx, top = twigHiDy) {
                                twigOutlineMain?.let { drawPath(it, color = BarkHighlight, alpha = 0.78f, style = twigMainHiStroke) }
                                twigOutlineSub?.let { drawPath(it, color = BarkHighlight, alpha = 0.78f, style = twigSubHiStroke) }
                            }
                        } finally {
                            if (twigLayerPaint != null) {
                                drawContext.canvas.restore()
                            }
                        }
                    }
                }
            },
    )
}

private fun collarParam(startX: Float, ctrlX: Float, edgeX: Float): Float {
    val denom = 2f * (ctrlX - startX)
    if (denom <= 0.001f) return 0.08f
    return ((edgeX - startX) / denom).coerceIn(0.04f, 0.18f)
}

private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

private fun quadPoint(p0: Offset, c: Offset, p2: Offset, t: Float): Offset {
    val u = 1f - t
    return Offset(
        x = u * u * p0.x + 2f * u * t * c.x + t * t * p2.x,
        y = u * u * p0.y + 2f * u * t * c.y + t * t * p2.y,
    )
}

private fun quadControlTail(c: Offset, p2: Offset, t: Float): Offset =
    Offset(lerp(c.x, p2.x, t), lerp(c.y, p2.y, t))

/** Subdivides a quadratic Bezier cleanly onto [t0, t1] via de Casteljau's algorithm. */
private fun quadSegmentPath(p0: Offset, c: Offset, p2: Offset, t0: Float, t1: Float): Path {
    val a = quadPoint(p0, c, p2, t0)
    val cTail = quadControlTail(c, p2, t0)
    val span = (1f - t0).coerceAtLeast(1e-4f)
    val u = ((t1 - t0) / span).coerceIn(0f, 1f)
    val b = quadPoint(a, cTail, p2, u)
    val cSeg = Offset(lerp(a.x, cTail.x, u), lerp(a.y, cTail.y, u))
    return Path().apply {
        moveTo(a.x, a.y)
        quadraticTo(cSeg.x, cSeg.y, b.x, b.y)
    }
}

private fun extendPastTip(from: Offset, tip: Offset, extraPx: Float): Offset {
    val dx = tip.x - from.x
    val dy = tip.y - from.y
    val len = hypot(dx, dy)
    if (len < 0.001f) return tip
    return Offset(tip.x + dx / len * extraPx, tip.y + dy / len * extraPx)
}
