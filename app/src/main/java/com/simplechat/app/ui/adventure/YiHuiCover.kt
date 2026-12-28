package com.simplechat.app.ui.adventure

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val Outline = Stroke(1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round)
private val Gold = Color(0xFFFFD36B)
private val Starlight = Color(0xFFFFF8D9)

/** 按原有封面的 152 高度作画。书签缩略图较窄，横向只延展山脊，瓶子和寺庙各自保持比例。 */
@Composable
internal fun YiHuiCover(dark: Boolean, modifier: Modifier) {
    Canvas(modifier.clipToBounds()) {
        if (size.isEmpty()) return@Canvas
        val zoom = size.height / 152f
        val w = size.width / zoom
        val ink = if (dark) Color(0xFFF2DDBD) else Color(0xFF423036)
        val hill = if (dark) Color(0xFF3B515C) else Color(0xFF83AAA7)
        val templeX = w * 0.68f
        scale(zoom, pivot = Offset.Zero) {
            meteorSky(w, dark)
            drawPath(Path().apply {
                moveTo(0f, 77f)
                cubicTo(w * 0.14f, 61f, w * 0.22f, 120f, w * 0.39f, 93f)
                cubicTo(w * 0.59f, 58f, w * 0.64f, 123f, w * 0.85f, 82f)
                quadraticTo(w * 0.96f, 60f, w, 69f)
                lineTo(w, 152f)
                lineTo(0f, 152f)
                close()
            }, if (dark) Color(0xFF665674) else Color(0xFFB69FB7))
            translate(templeX, 84f) { hilltopTemple(ink, dark) }
            drawPath(Path().apply {
                moveTo(0f, 103f)
                cubicTo(w * 0.31f, 158f, templeX - 80f, 86f, templeX - 22f, 83f)
                cubicTo(templeX + 42f, 79f, w * 0.87f, 108f, w, 100f)
                lineTo(w, 152f)
                lineTo(0f, 152f)
                close()
            }, hill, ink)
            for (i in 0..7) {
                val x = templeX - i * i * 0.85f
                val y = 87f + i * 4.6f
                drawLine(Starlight.copy(alpha = 0.76f), Offset(x - 6f - i, y), Offset(x + 6f + i, y), 2.1f, StrokeCap.Round)
            }
            drawPath(Path().apply {
                moveTo(-3f, 121f)
                cubicTo(w * 0.26f, 114f, w * 0.52f, 128f, w + 3f, 117f)
                lineTo(w + 3f, 156f)
                lineTo(-3f, 156f)
                close()
            }, if (dark) Color(0xFF584037) else Color(0xFFDEAD84), ink)
            drawLine(ink, Offset(0f, 141f), Offset(w, 139f), 1.7f)
            translate(w * 0.27f, 129f) { sharedSoda(ink, dark) }
        }
    }
}

private fun DrawScope.meteorSky(w: Float, dark: Boolean) {
    val sky = if (dark) listOf(Color(0xFF192B46), Color(0xFF454368), Color(0xFFC2807D))
        else listOf(Color(0xFF80ADCE), Color(0xFFB3B7DB), Color(0xFFFFD7AD))
    drawRect(Brush.verticalGradient(sky, endY = 93f), size = Size(w, 152f))
    val grain = Path().apply {
        for (x in -128..w.toInt() step 7) {
            moveTo(x.toFloat(), 0f)
            lineTo(x + 124f, 106f)
        }
    }
    drawPath(grain, Starlight.copy(alpha = if (dark) 0.09f else 0.2f),
        style = Stroke(0.95f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 3f))))
    for (i in 1..25) {
        drawCircle(Starlight, if (i % 4 == 0) 1.45f else 0.85f, Offset(w * i / 26f, 5f + i * 23 % 61))
    }
    fun meteor(x: Float, y: Float, length: Float, r: Float) {
        val head = Offset(x, y)
        val tail = Offset(x + length, y - length * 0.46f)
        drawLine(Brush.linearGradient(listOf(Starlight, Starlight.copy(alpha = 0f)), head, tail),
            head, tail, r * 0.5f, StrokeCap.Round)
        drawCircle(Gold.copy(alpha = 0.27f), r * 1.4f, head)
        drawPath(star(head, 4, r, r * 0.34f), Starlight)
    }
    meteor(w * 0.12f, 29f, 49f, 4.2f)
    meteor(w * 0.40f, 48f, 92f, 7f)
    meteor(w * 0.48f, 54f, 49f, 3.4f)
    meteor(w * 0.79f, 26f, 42f, 4.6f)
}

private fun DrawScope.hilltopTemple(ink: Color, dark: Boolean) {
    val roof = if (dark) Color(0xFF413859) else Color(0xFF756497)
    val red = if (dark) Color(0xFFAA4E40) else Color(0xFFE57B54)
    val wall = if (dark) Color(0xFF725048) else Color(0xFFFFEDD1)
    for (side in listOf(-1f, 1f)) {
        translate(side * 40f, 6f) {
            drawPath(Path().apply {
                moveTo(0f, if (side < 0) -29f else -37f)
                lineTo(8f, -15f)
                lineTo(4f, -15f)
                lineTo(13f, 3f)
                lineTo(-11f, 3f)
                lineTo(-5f, -14f)
                lineTo(-8f, -14f)
                close()
            }, if (dark) Color(0xFF245052) else Color(0xFF53857D), ink)
        }
    }
    drawRect(wall, Offset(-21f, -24f), Size(42f, 24f))
    drawRect(Gold, Offset(-8f, -17f), Size(16f, 17f))
    for (x in listOf(-21f, -8f, 0f, 8f, 21f)) {
        drawLine(ink, Offset(x, -20f), Offset(x, 0f), if (x == 0f) 1.3f else 3.4f)
    }
    drawRect(red, Offset(-13f, -36f), Size(26f, 18f))
    drawRect(ink, Offset(-13f, -36f), Size(26f, 18f), style = Outline)
    drawLine(ink, Offset(0f, -55f), Offset(0f, -43f), 2f)
    drawCircle(Gold, 2.7f, Offset(0f, -55f))
    drawCircle(ink, 2.7f, Offset(0f, -55f), style = Outline)
    fun eaves(span: Float) {
        drawPath(Path().apply {
            moveTo(-span, -5f)
            quadraticTo(-span * 0.42f, -4f, -3f, -17f)
            lineTo(3f, -17f)
            quadraticTo(span * 0.48f, -3f, span, -6f)
            quadraticTo(span * 0.9f, 4f, -span * 0.88f, 0f)
            close()
        }, roof, ink)
    }
    translate(top = -31f) { eaves(23f) }
    translate(top = -18f) { eaves(32f) }
    for (x in listOf(-26f, 26f)) {
        drawLine(ink, Offset(x, -19f), Offset(x, -5f), 1.4f)
        drawCircle(red, 4f, Offset(x, -12f))
        drawCircle(ink, 4f, Offset(x, -12f), style = Outline)
        drawCircle(Gold, 1.5f, Offset(x, -12f))
    }
}

private fun DrawScope.sharedSoda(ink: Color, dark: Boolean) {
    val glass = if (dark) Color(0xFF407488) else Color(0xFFB2E8E4)
    val soda = if (dark) Color(0xFF258989) else Color(0xFF64C9C6)
    drawOval(Color(0x38301B25), Offset(-26f, -4f), Size(80f, 10f))
    for (side in listOf(-1f, 1f)) {
        val straw = Path().apply {
            moveTo(side * 2f, -66f)
            lineTo(side * 10f, -85f)
            lineTo(side * 23f, if (side < 0) -88f else -82f)
        }
        drawPath(straw, ink, style = Stroke(5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(straw, if (side < 0) Gold else Color(0xFFEB7456), style = Outline)
    }
    val bottle = Path().apply {
        moveTo(-7f, -67f)
        lineTo(7f, -67f)
        cubicTo(5f, -49f, 17f, -52f, 17f, -37f)
        lineTo(16f, -6f)
        quadraticTo(16f, 1f, 8f, 0f)
        lineTo(-10f, 0f)
        quadraticTo(-16f, 0f, -16f, -6f)
        lineTo(-17f, -37f)
        cubicTo(-17f, -51f, -6f, -47f, -7f, -67f)
        close()
    }
    drawPath(bottle, glass, ink)
    drawRoundRect(glass, Offset(-9f, -70f), Size(18f, 5f), CornerRadius(2f))
    drawRoundRect(ink, Offset(-9f, -70f), Size(18f, 5f), CornerRadius(2f), style = Outline)
    drawRoundRect(soda, Offset(-13f, -36f), Size(26f, 32f), CornerRadius(4f))
    drawLine(Starlight, Offset(-11f, -42f), Offset(-11f, -29f), 2.3f, StrokeCap.Round)
    for (i in 0..6) {
        drawCircle(Starlight, 1.3f + i % 2, Offset(-7f + i * 11 % 16, -9f - i * 5f), style = Stroke(1f))
    }
    val center = Offset(33f, -8f)
    drawPath(star(center, 14, 14f, 11.9f), Gold, ink)
    drawCircle(Color(0xFFCC6048), 9.2f, center)
    drawPath(star(center, 5, 7.4f, 3.6f), Starlight)
}

private fun DrawScope.drawPath(path: Path, fill: Color, ink: Color) {
    drawPath(path, fill)
    drawPath(path, ink, style = Outline)
}

private fun star(center: Offset, points: Int, outer: Float, inner: Float) = Path().apply {
    for (i in 0 until 2 * points) {
        val angle = i * PI / points - PI / 2
        val r = if (i % 2 == 0) outer else inner
        val x = center.x + r * cos(angle).toFloat()
        val y = center.y + r * sin(angle).toFloat()
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}
