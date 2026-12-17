package com.simplechat.app.zine

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import com.simplechat.app.ui.theme.LocalIsDarkTheme

@Composable
internal fun ZineDeskStationery(modifier: Modifier = Modifier) {
    val dark = LocalIsDarkTheme.current
    val shadow = if (dark) Color(0x66000000) else Color(0x304E372B)
    val ink = Color(0xFF523C30)
    val outline = Stroke(1.25f, join = StrokeJoin.Round)
    Canvas(modifier) {
        // 在同一张 72 × 102 的画稿中转动文具，窄边栏也保留笔尖和投影。
        val unit = minOf(size.width / 72f, size.height / 102f)
        withTransform({
            translate(center.x - 36f * unit, center.y - 51f * unit)
            scale(unit, unit, Offset.Zero)
        }) {
            rotate(-34f, Offset(20f, 30f)) {
                val wire = Path().apply {
                    moveTo(13f, 25f)
                    lineTo(13.3f, 39f)
                    cubicTo(13.5f, 48f, 27f, 48f, 27f, 39f)
                    lineTo(26.7f, 21f)
                    cubicTo(26.7f, 13f, 16.5f, 13f, 16.5f, 21f)
                    lineTo(16.8f, 37f)
                    cubicTo(17f, 42f, 23f, 42f, 23f, 37f)
                    lineTo(22.8f, 24f)
                }
                val edge = Stroke(2.6f, cap = StrokeCap.Round)
                translate(1f, 1.6f) { drawPath(wire, shadow, style = edge) }
                drawPath(wire, Color(0xFF844937), style = edge)
                drawPath(wire, Color(0xFFFF9777), style = Stroke(1.25f, cap = StrokeCap.Round))
            }

            rotate(28f, Offset(40f, 47f)) {
                val pencil = Path().apply {
                    moveTo(35f, 9f)
                    cubicTo(35f, 5f, 45f, 5f, 45f, 9f)
                    lineTo(45.2f, 77f)
                    lineTo(40f, 90f)
                    lineTo(34.8f, 77f)
                    close()
                }
                translate(2f, 1.5f) { drawPath(pencil, shadow) }
                drawPath(pencil, Color(0xFFFFE1AC))
                val paint = Path().apply {
                    moveTo(35f, 14f)
                    lineTo(45f, 14f)
                    lineTo(45f, 77f)
                    cubicTo(43f, 74f, 42f, 74f, 40f, 77f)
                    cubicTo(39f, 75f, 37f, 74f, 35f, 77f)
                    close()
                }
                drawPath(paint, if (dark) Color(0xFFE7A33A) else Color(0xFFFFC749))
                drawLine(Color(0xFFFFEC92), Offset(37f, 20f), Offset(37.3f, 73f), 1.6f)
                drawLine(Color(0xFFD88A2F), Offset(43.5f, 19f), Offset(43.3f, 75f), 2.5f)
                drawRoundRect(Color(0xFFEA8471), Offset(35f, 6.5f), Size(10f, 10f), CornerRadius(3f))
                drawRect(Color(0xFFBAC5BB), Offset(35f, 13f), Size(10f, 6f))
                for (y in listOf(13f, 16.5f, 19f)) {
                    drawLine(ink, Offset(35f, y), Offset(45f, y), .85f)
                }
                drawPath(Path().apply {
                    moveTo(38f, 85f)
                    lineTo(42f, 85f)
                    lineTo(40f, 90f)
                    close()
                }, Color(0xFF403938))
                drawPath(pencil, ink, style = outline)
            }

            rotate(16f, Offset(49f, 83f)) {
                val block = Size(32f, 16f)
                val corners = CornerRadius(3.5f)
                drawRoundRect(shadow, Offset(34.5f, 77.5f), block, corners)
                drawRoundRect(Color(0xFFFFE9D7), Offset(33f, 75f), block, corners)
                drawRoundRect(Color(0xFFEF9287), Offset(33f, 75f), Size(13f, 16f), corners)
                drawRoundRect(ink, Offset(33f, 75f), block, corners, style = outline)
                val sleeve = Offset(42f, 74.5f)
                val paper = Size(15f, 17f)
                drawRect(Color(0xFF79B7B2), sleeve, paper)
                drawRect(Color(0xFFFFF5D6), Offset(44f, 74.5f), Size(2f, 17f))
                drawRect(Color(0x40351F18), Offset(34f, 87f), Size(30f, 3f))
                drawRect(ink, sleeve, paper, style = outline)
            }
        }
    }
}
