package com.simplechat.app.zine

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import com.simplechat.app.ui.common.CrayonNoise
import com.simplechat.app.ui.common.jitterContours
import com.simplechat.app.ui.common.toJitteredPath
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 周刊插画专用真·蜡笔手绘绘制原语：
 * 复用全站 `CrayonNoise` + `jitterContours`，在形状内部铺设倾斜干笔排线、
 * 纸面颗粒留白与双遍微错位手抖轮廓线，避免平滑矢量感。
 */
internal fun Path.toCrayonJittered(
    step: Float,
    amplitude: Float,
    frequency: Float,
    seed: Int,
    pinEnds: Boolean = false,
): Path = jitterContours(
    source = this,
    step = step.coerceAtLeast(1.5f),
    amplitude = amplitude,
    frequency = frequency,
    seed = seed,
    pinEnds = pinEnds,
).toJitteredPath()

/**
 * 在闭合区域内铺设真实蜡笔涂色质感：
 * 1. 薄底晕（透出底层纸纹，不画死板塑料色块）；
 * 2. 沿指定角度的粗细起伏干笔蜡笔排线（含轻微压力深浅与笔触间隙）；
 * 3. 边缘加重叠涂与纸齿噪点，呈现真实蜡笔在糙纸上着色后的颗粒呼吸感。
 */
internal fun DrawScope.drawWaxCrayonFill(
    jitteredPath: Path,
    baseLight: Color,
    baseDeep: Color,
    seed: Int,
    angleDeg: Float = -36f,
    strokeSpacingPx: Float = 3.2f,
    strokeWidthPx: Float = 3.0f,
    underwashAlpha: Float = 0.46f,
    grainColor: Color = Color(0x28FFFDF6),
    deepGrainColor: Color = Color(0x223E2D20),
) {
    val bounds = jitteredPath.getBounds()
    if (bounds.width <= 1f || bounds.height <= 1f) return

    clipPath(jitteredPath) {
        // 1. 柔和纸面底色薄涂
        drawPath(jitteredPath, color = baseLight.copy(alpha = baseLight.alpha * underwashAlpha))

        // 2. 主向干笔蜡笔排线（每条线都带轻微手抖弧度、分段干笔断墨与深浅压力变化）
        val rad = Math.toRadians(angleDeg.toDouble())
        val dx = cos(rad).toFloat()
        val dy = sin(rad).toFloat()
        val nx = -dy
        val ny = dx
        val cx = bounds.center.x
        val cy = bounds.center.y
        val diag = hypot(bounds.width, bounds.height) * 0.65f
        val step = strokeSpacingPx.coerceAtLeast(2.0f)
        val count = ((diag * 2f) / step).toInt().coerceIn(6, 90)

        for (i in -count / 2..count / 2) {
            val offsetAlongNormal = i * step
            val t = ((i + count / 2f) / count.coerceAtLeast(1)).coerceIn(0f, 1f)
            val noiseA = CrayonNoise.sample(i * 0.63f, seed * 0.37f, seed)
            val noiseB = CrayonNoise.sample(i * 0.91f + 11.3f, seed * 0.51f, seed + 17)
            val lineColor = lerp(baseLight, baseDeep, (t * 0.78f + (noiseA * 0.22f + 0.12f)).coerceIn(0f, 1f))
            val alpha = (0.48f + (noiseB * 0.5f + 0.5f) * 0.36f).coerceIn(0.32f, 0.86f)
            val width = strokeWidthPx * (0.76f + (noiseA * 0.5f + 0.5f) * 0.46f)

            val mx = cx + nx * offsetAlongNormal
            val my = cy + ny * offsetAlongNormal
            val sx = mx - dx * diag
            val sy = my - dy * diag
            val ex = mx + dx * diag
            val ey = my + dy * diag

            // 分成 3~4 段略微错动的蜡笔短划，留出自然的纸齿干擦感
            val segs = 4
            for (s in 0 until segs) {
                val u0 = s / segs.toFloat()
                val u1 = (s + 1) / segs.toFloat()
                val segNoise = CrayonNoise.sample(i * 0.7f + s * 2.3f, seed * 0.4f, seed + 53)
                if (segNoise < -0.62f) continue // 偶尔跳笔露纸纹
                val wobble = segNoise * step * 0.55f
                val p0x = sx + (ex - sx) * u0 + nx * wobble * 0.4f
                val p0y = sy + (ey - sy) * u0 + ny * wobble * 0.4f
                val p1x = sx + (ex - sx) * u1 - nx * wobble * 0.35f
                val p1y = sy + (ey - sy) * u1 - ny * wobble * 0.35f
                drawLine(
                    color = lineColor.copy(alpha = lineColor.alpha * alpha),
                    start = Offset(p0x, p0y),
                    end = Offset(p1x, p1y),
                    strokeWidth = width,
                    cap = StrokeCap.Round,
                )
            }
        }

        // 3. 边缘轻扫重色蜡笔（模拟沿着轮廓补涂时的压笔感）
        drawPath(
            path = jitteredPath,
            color = baseDeep.copy(alpha = baseDeep.alpha * 0.34f),
            style = Stroke(width = strokeWidthPx * 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // 4. 糙纸蜡笔碎屑噪点（亮纸齿 + 深色蜡粒）
        val cols = (bounds.width / (strokeSpacingPx * 2.4f)).toInt().coerceIn(5, 22)
        val rows = (bounds.height / (strokeSpacingPx * 2.4f)).toInt().coerceIn(4, 18)
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val n1 = CrayonNoise.sample(c * 1.37f, r * 1.53f, seed + 131)
                val n2 = CrayonNoise.sample(c * 1.83f + 7f, r * 1.19f - 4f, seed + 197)
                if (n1 > 0.34f) {
                    val px = bounds.left + (c + 0.5f + n2 * 0.38f) * (bounds.width / cols)
                    val py = bounds.top + (r + 0.5f + n1 * 0.32f) * (bounds.height / rows)
                    val radius = (0.75f + (n1 - 0.34f) * 2.1f) * (strokeWidthPx * 0.32f)
                    drawCircle(color = grainColor, radius = radius, center = Offset(px, py))
                } else if (n1 < -0.40f) {
                    val px = bounds.left + (c + 0.5f + n2 * 0.36f) * (bounds.width / cols)
                    val py = bounds.top + (r + 0.5f - n1 * 0.30f) * (bounds.height / rows)
                    val radius = (0.7f + (-n1 - 0.40f) * 1.9f) * (strokeWidthPx * 0.30f)
                    drawCircle(color = deepGrainColor, radius = radius, center = Offset(px, py))
                }
            }
        }
    }
}

/**
 * 双遍手绘蜡笔轮廓线：主遍稳重压笔 + 次遍微错位干笔复描，让线稿有真实的蜡笔笔触毛边。
 */
internal fun DrawScope.drawWaxCrayonStroke(
    source: Path,
    color: Color,
    widthPx: Float,
    stepPx: Float,
    amplitudePx: Float,
    frequency: Float,
    seed: Int,
    pinEnds: Boolean = false,
    rimColor: Color = Color.Transparent,
) {
    val primary = source.toCrayonJittered(
        step = stepPx,
        amplitude = amplitudePx,
        frequency = frequency,
        seed = seed,
        pinEnds = pinEnds,
    )
    val sketchPass = source.toCrayonJittered(
        step = stepPx * 1.15f,
        amplitude = amplitudePx * 1.25f,
        frequency = frequency * 1.12f,
        seed = seed + 29,
        pinEnds = pinEnds,
    )

    if (rimColor != Color.Transparent) {
        drawPath(
            path = primary,
            color = rimColor,
            style = Stroke(width = widthPx * 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }

    // 主笔触
    drawPath(
        path = primary,
        color = color.copy(alpha = color.alpha * 0.90f),
        style = Stroke(width = widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )

    // 次遍轻扫错位复描，模拟手绘蜡笔边缘微微起毛的质感
    translate(widthPx * 0.24f, widthPx * 0.18f) {
        drawPath(
            path = sketchPass,
            color = color.copy(alpha = color.alpha * 0.36f),
            style = Stroke(width = widthPx * 0.72f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}
