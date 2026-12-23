package com.simplechat.app.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as BitmapCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplechat.app.zine.CrayonTooth
import com.simplechat.app.zine.crayonLayer
import com.simplechat.app.zine.crayonScribbleFill
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private const val ScribbleAngleDeg = -38f
private const val PassAlphaMin = 0.6f
private const val PassAlphaMax = 1f
private const val BaseSeed = 5
private const val SeedStep = 17
private const val LayerAlphaLight = 0.50f
private const val LayerAlphaDark = 0.46f
private const val FullRevealThreshold = 0.999f

private val BleedDp = 4.dp
private val InnerInsetDp = 1.dp
private val StrokeSpacingDp = 4.7.dp
private val StrokeWidthDp = 3.9.dp
private val StrokeExtendDp = 2.dp
private val StrokeWobbleDp = 0.7.dp

private val SinAngle = sin(abs(ScribbleAngleDeg) * PI / 180.0).toFloat()
private val CosAngle = cos(abs(ScribbleAngleDeg) * PI / 180.0).toFloat()

/** 按切换条总高度计算选中格涂色轮廓的基准圆角半径。 */
internal fun segmentScribbleRadius(switchHeight: Dp): Dp {
    val outer = (switchHeight * 0.4f).coerceAtMost(16.dp)
    return (outer - 4.dp).coerceAtLeast(6.dp)
}

/**
 * 切换条选中格的蜡笔涂色层。
 *
 * 在 `drawWithCache` 中把整块来回涂色（含四周 4dp 出界余量与纸齿镂空）离线画进一张 [ImageBitmap]，
 * 只在尺寸、主题色、深浅色、圆角或选项序号变化时重建；显现动效在绘制阶段读取 [progress] 与 [reverse]，
 * 先转 −38° 用 `clipRect` 按扫描线方向裁出已涂部分再转回贴图，动画期间不触发重组。
 */
@Composable
internal fun CrayonSegmentFill(
    color: Color,
    isDark: Boolean,
    cornerRadius: Dp,
    segmentIndex: Int,
    progress: () -> Float,
    reverse: () -> Boolean,
    modifier: Modifier = Modifier,
) {
    val currentProgress = rememberUpdatedState(progress)
    val currentReverse = rememberUpdatedState(reverse)
    val layerAlpha = if (isDark) LayerAlphaDark else LayerAlphaLight

    val drawModifier = remember(color, isDark, cornerRadius, segmentIndex) {
        val fillShape = SketchShape(
            topLeft = cornerRadius to cornerRadius,
            topRight = (cornerRadius + 1.dp) to cornerRadius,
            bottomRight = cornerRadius to (cornerRadius + 1.dp),
            bottomLeft = (cornerRadius + 1.dp) to cornerRadius,
        )
        Modifier.drawWithCache {
            val insetPx = InnerInsetDp.toPx()
            val innerWidth = size.width - insetPx * 2f
            val innerHeight = size.height - insetPx * 2f
            if (innerWidth <= 0f || innerHeight <= 0f) {
                return@drawWithCache onDrawBehind {}
            }

            val bleedPx = BleedDp.toPx()
            val bw = ceil(size.width + bleedPx * 2f).toInt().coerceAtLeast(1)
            val bh = ceil(size.height + bleedPx * 2f).toInt().coerceAtLeast(1)
            val shapePath = Path().apply {
                addRoundRect(fillShape.roundRect(Size(innerWidth, innerHeight), layoutDirection, this@drawWithCache))
                translate(Offset(insetPx, insetPx))
            }

            val bitmap = ImageBitmap(bw, bh)
            CanvasDrawScope().draw(
                density = this,
                layoutDirection = layoutDirection,
                canvas = BitmapCanvas(bitmap),
                size = Size(bw.toFloat(), bh.toFloat()),
            ) {
                // 位图本身已包含四周 4dp 余量，纸齿直接铺满整张位图即可。
                crayonLayer(
                    tooth = CrayonTooth.Medium.onPaper(isDark),
                    alpha = 1f,
                    grainAngle = ScribbleAngleDeg,
                    bleed = 0f,
                ) {
                    translate(bleedPx, bleedPx) {
                        crayonScribbleFill(
                            shape = shapePath,
                            color = color,
                            angleDeg = ScribbleAngleDeg,
                            spacing = StrokeSpacingDp.toPx(),
                            width = StrokeWidthDp.toPx(),
                            seed = BaseSeed + segmentIndex * SeedStep,
                            extend = StrokeExtendDp.toPx(),
                            wobble = StrokeWobbleDp.toPx(),
                            passAlphaMin = PassAlphaMin,
                            passAlphaMax = PassAlphaMax,
                        )
                    }
                }
            }
            bitmap.prepareToDraw()

            val halfSpan = (bw * SinAngle + bh * CosAngle) / 2f
            val fullSpan = halfSpan * 2f
            val diag = hypot(bw.toFloat(), bh.toFloat())
            val topLeft = Offset(-bleedPx, -bleedPx)

            onDrawBehind {
                val p = currentProgress.value().coerceIn(0f, 1f)
                if (p <= 0f) return@onDrawBehind
                if (p >= FullRevealThreshold) {
                    drawImage(image = bitmap, topLeft = topLeft, alpha = layerAlpha)
                    return@onDrawBehind
                }
                val isReverse = currentReverse.value()
                val cx = size.width / 2f
                val cy = size.height / 2f
                val pivot = Offset(cx, cy)
                val top = if (isReverse) cy + halfSpan - fullSpan * p else cy - halfSpan
                val bottom = if (isReverse) cy + halfSpan else cy - halfSpan + fullSpan * p
                rotate(degrees = ScribbleAngleDeg, pivot = pivot) {
                    clipRect(
                        left = cx - diag,
                        top = top,
                        right = cx + diag,
                        bottom = bottom,
                    ) {
                        rotate(degrees = -ScribbleAngleDeg, pivot = pivot) {
                            drawImage(image = bitmap, topLeft = topLeft, alpha = layerAlpha)
                        }
                    }
                }
            }
        }
    }

    Box(modifier.then(drawModifier))
}
