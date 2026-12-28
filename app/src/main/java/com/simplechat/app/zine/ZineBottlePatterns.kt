package com.simplechat.app.zine

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal fun DrawScope.drawBottlePattern(
    pattern: DriftBottlePattern,
    accent: Color,
    seed: Int,
    sx: Float,
    sy: Float,
) {
    when (pattern) {
        DriftBottlePattern.SCROLL_RIBBON -> {
            // 卷轴腰间系一道丝带，打个蝴蝶结
            val band = Path().apply {
                moveTo(24.5f * sx, 58.5f * sy)
                quadraticTo(32f * sx, 60.2f * sy, 39.5f * sx, 58f * sy)
            }
            crayonStroke(band, 2f * sx, accent, seed, wobble = 0.3f * sx, taper = 1.5f * sx, minTaper = 0.6f)
            val loopLeft = Path().apply {
                moveTo(32f * sx, 59f * sy)
                cubicTo(27.5f * sx, 53.5f * sy, 25.5f * sx, 58.5f * sy, 31.5f * sx, 59.4f * sy)
            }
            val loopRight = Path().apply {
                moveTo(32f * sx, 59f * sy)
                cubicTo(36.5f * sx, 53.5f * sy, 38.5f * sx, 58.8f * sy, 32.4f * sx, 59.5f * sy)
            }
            crayonStroke(loopLeft, 1.4f * sx, accent, seed + 1, wobble = 0.2f * sx, taper = 1f * sx, minTaper = 0.5f)
            crayonStroke(loopRight, 1.4f * sx, accent, seed + 2, wobble = 0.2f * sx, taper = 1f * sx, minTaper = 0.5f)
            val tailLeft = Path().apply {
                moveTo(31.6f * sx, 60f * sy)
                lineTo(29.5f * sx, 64.5f * sy)
            }
            val tailRight = Path().apply {
                moveTo(32.6f * sx, 60f * sy)
                lineTo(35f * sx, 64f * sy)
            }
            crayonStroke(tailLeft, 1.3f * sx, accent, seed + 3, taper = 1.2f * sx, minTaper = 0.3f)
            crayonStroke(tailRight, 1.3f * sx, accent, seed + 4, taper = 1.2f * sx, minTaper = 0.3f)
        }
        DriftBottlePattern.STAR_DOTS -> {
            StarDots.forEachIndexed { i, dot ->
                val star = crayonStarPath(dot[0] * sx, dot[1] * sy, dot[2] * sx, seed + i * 5)
                drawPath(star, accent)
                crayonClosedOutline(star, 0.7f * sx, accent, seed + 30 + i, strokes = 1, misregister = 0f)
            }
        }
        DriftBottlePattern.TWINE_STRIPES -> {
            floatArrayOf(50f, 61f, 72f).forEachIndexed { i, y ->
                val stripe = Path().apply {
                    moveTo(18f * sx, (y + 3.2f) * sy)
                    quadraticTo(31f * sx, (y + 1.2f) * sy, 46f * sx, (y - 3f) * sy)
                }
                crayonStroke(stripe, 2.1f * sx, accent, seed + i, wobble = 0.4f * sx, taper = 3f * sx, minTaper = 0.35f)
            }
        }
        DriftBottlePattern.WAX_FLOWER -> {
            // 右肩上一朵五瓣小花：每瓣一笔圈出再涂满
            val cx = 43.5f * sx
            val cy = 53f * sy
            for (i in 0 until 5) {
                val a = (-PI / 2 + i * PI * 2 / 5 + 0.2).toFloat()
                val px = cx + cos(a) * 2.8f * sx
                val py = cy + sin(a) * 2.8f * sx
                val petal = Path().apply {
                    moveTo(cx, cy)
                    quadraticTo(px + cos(a + 0.9f) * 2.6f * sx, py + sin(a + 0.9f) * 2.6f * sx, px + cos(a) * 1.4f * sx, py + sin(a) * 1.4f * sx)
                    quadraticTo(px + cos(a - 0.9f) * 2.6f * sx, py + sin(a - 0.9f) * 2.6f * sx, cx, cy)
                }
                drawPath(petal, accent)
                crayonStroke(petal, 0.8f * sx, accent, seed + i, wobble = 0.15f * sx, taper = 0.8f * sx, minTaper = 0.5f)
            }
            crayonBlob(Offset(cx, cy), 1.5f * sx, Color(0xFFFFF0C6), seed + 9)
        }
        DriftBottlePattern.WAVE_SCALLOP -> {
            floatArrayOf(52f, 63f).forEachIndexed { i, y ->
                val scallop = Path().apply {
                    moveTo(17.5f * sx, y * sy)
                    quadraticTo(21.5f * sx, (y - 4f) * sy, 25.5f * sx, y * sy)
                    quadraticTo(29.5f * sx, (y + 4f) * sy, 33.5f * sx, y * sy)
                    quadraticTo(37.5f * sx, (y - 4f) * sy, 41.5f * sx, y * sy)
                    quadraticTo(44f * sx, (y + 2.5f) * sy, 46.5f * sx, (y + 0.5f) * sy)
                }
                crayonStroke(scallop, 1.8f * sx, accent, seed + i, wobble = 0.25f * sx, taper = 2f * sx, minTaper = 0.4f)
            }
        }
        DriftBottlePattern.LATTICE_MOON -> {
            // 瓶身罩一张粗绳网，网眼上方挂一弯小月亮
            LatticeCords.forEachIndexed { i, cord ->
                val line = Path().apply {
                    moveTo(cord[0] * sx, cord[1] * sy)
                    lineTo(cord[2] * sx, cord[3] * sy)
                }
                crayonStroke(line, 1.2f * sx, accent, seed + 1 + i, wobble = 0.35f * sx, taper = 2f * sx, minTaper = 0.4f)
            }
            val mx = 32f * sx
            val my = 46.5f * sy
            val r = 3.6f * sx
            val moon = Path().apply {
                for (i in 0..14) {
                    val a = (-PI * 0.6 + i / 14.0 * PI * 1.2).toFloat()
                    val x = mx - cos(a) * r
                    val y = my + sin(a) * r
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                for (i in 14 downTo 0) {
                    val a = (-PI * 0.6 + i / 14.0 * PI * 1.2).toFloat()
                    lineTo(mx - cos(a) * r * 0.35f - 0.8f * sx, my + sin(a) * r * 0.85f)
                }
                close()
            }
            drawPath(moon, Color(0xFFF3D98E))
            crayonClosedOutline(moon, 0.7f * sx, Color(0xFFE2BF62), seed + 7, strokes = 1, misregister = 0f)
        }
    }
}

/** 星点花纹：x, y, 半径（瓶身 64×92 网格）。 */
private val StarDots = arrayOf(floatArrayOf(21.5f, 50f, 3f), floatArrayOf(42f, 54f, 3.4f), floatArrayOf(36f, 76f, 2.6f), floatArrayOf(20.5f, 66f, 2.3f))

/** 绳网四根绳：x0, y0, x1, y1。 */
private val LatticeCords = arrayOf(
    floatArrayOf(16.5f, 52f, 45f, 78f),
    floatArrayOf(47f, 53f, 20f, 79f),
    floatArrayOf(15.5f, 64f, 33f, 82f),
    floatArrayOf(48f, 66f, 34f, 83f),
)

internal fun buildBottleBodyPath(shape: DriftBottleShape, sx: Float, sy: Float): Path = Path().apply {
    when (shape) {
        DriftBottleShape.CLASSIC -> {
            moveTo(25.5f * sx, 22f * sy)
            lineTo(25.5f * sx, 34f * sy)
            cubicTo(25.5f * sx, 39f * sy, 14f * sx, 40f * sy, 14f * sx, 50f * sy)
            lineTo(14f * sx, 76f * sy)
            cubicTo(14f * sx, 84f * sy, 22f * sx, 86f * sy, 32f * sx, 86f * sy)
            cubicTo(42f * sx, 86f * sy, 50f * sx, 84f * sy, 50f * sx, 76f * sy)
            lineTo(50f * sx, 50f * sy)
            cubicTo(50f * sx, 40f * sy, 38.5f * sx, 39f * sy, 38.5f * sx, 34f * sy)
            lineTo(38.5f * sx, 22f * sy)
            close()
        }
        DriftBottleShape.PLUMP -> {
            moveTo(26f * sx, 22f * sy)
            lineTo(26f * sx, 34f * sy)
            cubicTo(16f * sx, 38f * sy, 9.5f * sx, 50f * sy, 11.5f * sx, 66f * sy)
            cubicTo(13.5f * sx, 80f * sy, 22f * sx, 86f * sy, 32f * sx, 86f * sy)
            cubicTo(42f * sx, 86f * sy, 50.5f * sx, 80f * sy, 52.5f * sx, 66f * sy)
            cubicTo(54.5f * sx, 50f * sy, 48f * sx, 38f * sy, 38f * sx, 34f * sy)
            lineTo(38f * sx, 22f * sy)
            close()
        }
        DriftBottleShape.SLENDER -> {
            moveTo(26.5f * sx, 22f * sy)
            lineTo(26.5f * sx, 36f * sy)
            cubicTo(26.5f * sx, 42f * sy, 18f * sx, 44f * sy, 18f * sx, 54f * sy)
            lineTo(17f * sx, 78f * sy)
            cubicTo(17f * sx, 84.5f * sy, 23f * sx, 86f * sy, 32f * sx, 86f * sy)
            cubicTo(41f * sx, 86f * sy, 47f * sx, 84.5f * sy, 47f * sx, 78f * sy)
            lineTo(46f * sx, 54f * sy)
            cubicTo(46f * sx, 44f * sy, 37.5f * sx, 42f * sy, 37.5f * sx, 36f * sy)
            lineTo(37.5f * sx, 22f * sy)
            close()
        }
        DriftBottleShape.POTION -> {
            moveTo(26f * sx, 22f * sy)
            lineTo(26f * sx, 36f * sy)
            cubicTo(15f * sx, 41f * sy, 10f * sx, 54f * sy, 13f * sx, 68f * sy)
            cubicTo(16f * sx, 80f * sy, 23f * sx, 86f * sy, 32f * sx, 86f * sy)
            cubicTo(41f * sx, 86f * sy, 48f * sx, 80f * sy, 51f * sx, 68f * sy)
            cubicTo(54f * sx, 54f * sy, 49f * sx, 41f * sy, 38f * sx, 36f * sy)
            lineTo(38f * sx, 22f * sy)
            close()
        }
        DriftBottleShape.TEARDROP -> {
            moveTo(26f * sx, 22f * sy)
            lineTo(26f * sx, 32f * sy)
            cubicTo(23f * sx, 40f * sy, 11f * sx, 55f * sy, 13.5f * sx, 72f * sy)
            cubicTo(15.5f * sx, 82f * sy, 23f * sx, 86f * sy, 32f * sx, 86f * sy)
            cubicTo(41f * sx, 86f * sy, 48.5f * sx, 82f * sy, 50.5f * sx, 72f * sy)
            cubicTo(53f * sx, 55f * sy, 41f * sx, 40f * sy, 38f * sx, 32f * sy)
            lineTo(38f * sx, 22f * sy)
            close()
        }
        DriftBottleShape.JAR -> {
            moveTo(24.5f * sx, 22f * sy)
            lineTo(24.5f * sx, 31f * sy)
            cubicTo(19f * sx, 33f * sy, 13.5f * sx, 38f * sy, 13.5f * sx, 46f * sy)
            lineTo(13.5f * sx, 75f * sy)
            cubicTo(13.5f * sx, 83f * sy, 20f * sx, 86f * sy, 32f * sx, 86f * sy)
            cubicTo(44f * sx, 86f * sy, 50.5f * sx, 83f * sy, 50.5f * sx, 75f * sy)
            lineTo(50.5f * sx, 46f * sy)
            cubicTo(50.5f * sx, 38f * sy, 45f * sx, 33f * sy, 39.5f * sx, 31f * sy)
            lineTo(39.5f * sx, 22f * sy)
            close()
        }
    }
}
