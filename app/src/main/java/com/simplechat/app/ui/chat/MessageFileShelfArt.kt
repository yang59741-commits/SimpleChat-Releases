package com.simplechat.app.ui.chat

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.withMatrix
import com.simplechat.app.ui.common.PaperGrain
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonFill
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.jitterContours
import com.simplechat.app.ui.common.toJitteredPath
import com.simplechat.app.ui.theme.LocalIsDarkTheme

// 与气泡共用蜡笔线。小图先在 dp 坐标中取样，密度变化时仍保留同一支笔的笔迹。
private fun Path.pencil(unit: Float, seed: Int, wobble: Float = 1f): Path =
    jitterContours(this, step = 1.8f, amplitude = wobble, frequency = .088f, seed = seed)
        .toJitteredPath().apply { transform(Matrix().apply { scale(unit, unit) }) }

private fun pen(width: Float) = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)

@Composable
internal fun Modifier.shelfFrame(scroll: ScrollState, divider: Dp?): Modifier {
    val dark = LocalIsDarkTheme.current
    val edge = if (dark) Color(0xFFCCAE8B) else Color(0xFF80553F)
    val wood = if (dark) Color(0xFF815C46) else Color(0xFFEABD85)
    val back = if (dark) Color(0xFF463730) else Color(0xFFF5E5C8)
    val shade = if (dark) Color(0xFF2C221E) else Color(0xFFDABA91)
    val shape = SketchShapes.Small
    return hardShadow(shape).crayonFill(wood, shape).crayonBorder(shape, edge, seed = 83, wobble = 1.35f)
        .drawWithCache {
            val u = 1.dp.toPx()
            val w = size.width / u
            val floor = size.height / u - 13f
            val grain = PaperGrain.brush(dark, density)
            val fronts = Path()
            val panels = Path()
            val shadows = Path()
            val hatching = Path()
            val knots = Path()
            val gleams = Path()
            fun cubby(top: Float, bottom: Float) {
                val right = w - 9f
                panels.addRoundRect(RoundRect(9f, top, right, bottom, CornerRadius(4f)))
                shadows.apply {
                    moveTo(9f, top + 4f)
                    quadraticTo(9f, top, 14f, top)
                    lineTo(right - 3f, top)
                    lineTo(right, top + 4f)
                    quadraticTo(w * .55f, top + 5f, 14f, top + 6f)
                    lineTo(10f, bottom - 4f)
                    close()
                }
                // 沿板边画几笔木纹，深浅两笔略微错开。
                val y = bottom + 5f
                knots.apply {
                    moveTo(14f, y)
                    quadraticTo(w * .21f, y + 2f, w * .35f, y)
                    moveTo(w * .39f, y + 1.5f)
                    lineTo(w * .46f, y + 1f)
                    moveTo(w * .65f, y)
                    cubicTo(w * .82f, y + 2f, right - 33f, y - 4f, right - 6f, y)
                    moveTo(right - 37f, y + 1f)
                    quadraticTo(right - 31f, y - 2f, right - 24f, y + 1f)
                    quadraticTo(right - 30f, y + 4f, right - 37f, y + 1f)
                    moveTo(5f, top + 17f); lineTo(5f, top + 49f)
                    moveTo(right + 4f, bottom - 39f); lineTo(right + 4f, bottom - 8f)
                }
                for (i in 0..5) {
                    val x = right - 5f - i * 3f
                    hatching.moveTo(x - 6f, top + 9f)
                    hatching.lineTo(x, top + 1f)
                    hatching.moveTo(x - 8f, bottom - 1f)
                    hatching.lineTo(x - 3f, bottom - 7f + i * .55f)
                }
                gleams.moveTo(12f, bottom + 2f); gleams.lineTo(w * .55f, bottom + 2f)
                fronts.moveTo(7f, bottom); fronts.lineTo(w - 7f, bottom)
            }
            gleams.moveTo(10f, 4f); gleams.lineTo(w * .33f, 4f)
            knots.moveTo(w * .55f, 5f); knots.lineTo(w * .86f, 5f)
            if (divider == null) cubby(9f, floor) else {
                cubby(9f, divider.value)
                cubby(divider.value + 11f, floor)
            }
            val openings = panels.pencil(u, 7, 1.25f)
            val ledges = fronts.pencil(u, 7, 1.25f)
            val shadow = shadows.pencil(u, 7, 1.25f)
            val woodgrain = knots.pencil(u, 10, .85f)
            val highlights = gleams.pencil(u, 17, .7f)
            val hatch = hatching.pencil(u, 39, .65f)
            val broad = pen(1.65f * u)
            val fine = pen(.85f * u)
            onDrawWithContent {
                drawPath(openings, back)
                drawPath(shadow, shade)
                drawPath(openings, edge, style = broad)
                drawPath(hatch, edge.copy(alpha = .4f), style = fine)
                drawPath(highlights, Color(0xFFFFE6B5), alpha = if (dark) .35f else .8f, style = broad)
                drawPath(woodgrain, edge.copy(alpha = .66f), style = fine)
                drawRoundRect(grain, cornerRadius = CornerRadius(11 * u))
                drawContent()
                drawPath(ledges, edge, style = broad)
                if (scroll.maxValue in 1 until Int.MAX_VALUE) {
                    val track = size.width - 24 * u
                    val fraction = scroll.viewportSize.toFloat() / (scroll.viewportSize + scroll.maxValue)
                    val x = 12 * u + track * (1f - fraction) * scroll.value / scroll.maxValue
                    val y = (floor + 7.5f) * u
                    drawLine(edge, Offset(x, y), Offset(x + track * fraction, y), 3 * u, StrokeCap.Round)
                }
            }
        }
}

// chat_shelf_photo_frame 的左上、右上、左下角。照片四周压进卡纸约 1 dp，避免高密度屏漏缝。
internal fun Modifier.shelfPhotoPlane() = drawWithCache {
    val x = size.width / 54f
    val y = size.height / 88f
    val plane = android.graphics.Matrix().apply {
        setPolyToPoly(
            floatArrayOf(0f, 0f, size.width, 0f, 0f, size.height), 0,
            floatArrayOf(12.6f * x, 10.8f * y, 41.7f * x, 16.8f * y, 6.7f * x, 72.4f * y), 0, 3,
        )
    }
    onDrawWithContent {
        drawContext.canvas.nativeCanvas.withMatrix(plane) { this@onDrawWithContent.drawContent() }
    }
}

private val Cloth = listOf(Color(0xFFF19D80), Color(0xFF92C8B4), Color(0xFF9EBEDC), Color(0xFFD4ADD0))
private val BindingInk = Color(0xFF61463B)

internal fun Modifier.bookSpine(index: Int) = drawWithCache {
    val u = 1.dp.toPx()
    val w = size.width / u
    val h = size.height / u
    val cx = w / 2
    val cloth = Cloth[index % Cloth.size]
    val ink = lerp(BindingInk, cloth, .14f)
    val cream = Color(0xFFFFF1C6)
    val grain = PaperGrain.brush(false, density)
    val cover = Path().apply {
        addRoundRect(RoundRect(1f, 1f, w - 1f, h - 1f, CornerRadius(4f)))
    }.pencil(u, index + 42, 1.15f)
    val binding = Path().apply {
        moveTo(w - 5.5f, 3f)
        quadraticTo(w - 7f, h / 2f, w - 5f, h - 3f)
        lineTo(w - 1.5f, h - 4f)
        lineTo(w - 1.5f, 4f)
        close()
    }.pencil(u, index + 42)
    val bands = Path().apply {
        moveTo(2f, 21f); lineTo(w - 2f, 21f)
        moveTo(2f, h - 22f); lineTo(w - 2f, h - 22f)
    }.pencil(u, index + 9, 1.25f)
    val strokes = Path().apply {
        moveTo(5f, 5f); quadraticTo(4f, 25f, 5f, 51f)
        moveTo(5f, 56f); lineTo(5f, 65f)
        moveTo(5f, h - 39f); lineTo(5f, h - 7f)
        for (i in 0..3) {
            moveTo(w - 9f, h - 30f - i * 3); lineTo(w - 4f, h - 36f - i * 3)
        }
    }.pencil(u, index + 72, .7f)
    val stamp = Path().apply {
        moveTo(cx - 4.5f, 14.5f)
        cubicTo(cx - 4f, 12f, cx - .5f, 9f, cx + 1f, 11f)
        cubicTo(cx + 4f, 12f, cx + 6f, 17f, cx + 3f, 17f)
        quadraticTo(cx, 15.5f, cx - 3f, 17f)
        quadraticTo(cx - 5f, 17f, cx - 4.5f, 14.5f)
    }.pencil(u, index + 3, .5f)
    val outline = pen(1.65f * u)
    val broad = pen(3.2f * u)
    val fine = pen(1.05f * u)
    onDrawBehind {
        drawPath(cover, cloth)
        drawPath(binding, ink, alpha = .25f)
        drawPath(strokes, cream, alpha = .82f, style = fine)
        drawPath(bands, ink, style = broad)
        drawPath(bands, cream, style = outline)
        drawPath(stamp, ink)
        drawCircle(ink, 1.55f * u, Offset((cx - 5.5f) * u, 10.5f * u))
        drawCircle(ink, 1.7f * u, Offset((cx - 2.2f) * u, 8f * u))
        drawCircle(ink, 1.65f * u, Offset((cx + 1.8f) * u, 7.6f * u))
        drawCircle(ink, 1.55f * u, Offset((cx + 5.3f) * u, 10f * u))
        drawPath(cover, grain)
        drawPath(cover, ink, style = outline)
    }
}
