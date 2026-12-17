package com.simplechat.app.memory

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.theme.LocalIsDarkTheme

/** 分类的文字标签仍保留。小插画只负责快速辨认，避免挤压正文。 */
@Composable
internal fun MemoryMark(category: String) {
    val dark = LocalIsDarkTheme.current
    Canvas(Modifier.size(19.dp)) {
        scale(size.minDimension / 24, pivot = Offset.Zero) {
            val cream = Color(0xFFFFF1CE)
            val ink = if (dark) cream else Color(0xFF725340)
            when (category) {
                "preference" -> drawPath(Path().apply {
                    moveTo(12f, 21f)
                    cubicTo(-8f, 8f, 6f, -2f, 12f, 7f)
                    cubicTo(19f, -3f, 31f, 8f, 12f, 21f)
                }, if (dark) Color(0xFFF59A8A) else Color(0xFFD96959))
                "goal" -> {
                    drawLine(ink, Offset(7f, 22f), Offset(5f, 3f), 2.5f, StrokeCap.Round)
                    drawPath(Path().apply {
                        moveTo(6f, 4f)
                        quadraticTo(12f, 1f, 21f, 5f)
                        lineTo(17f, 9f)
                        lineTo(21f, 13f)
                        quadraticTo(14f, 11f, 7f, 14f)
                        close()
                    }, Color(0xFFF1A140))
                }
                "profile" -> rotate(-6f) {
                    drawRoundRect(Color(0xFF5995A9), Offset(1f, 4f), Size(22f, 16f), CornerRadius(3f))
                    drawCircle(cream, 3f, Offset(8f, 10f))
                    drawLine(cream, Offset(5f, 16f), Offset(11f, 16f), 3f, StrokeCap.Round)
                    for (y in listOf(10f, 14f)) drawLine(cream, Offset(15f, y), Offset(20f, y), 1.5f, StrokeCap.Round)
                }
                "agreement" -> rotate(6f) {
                    drawRoundRect(Color(0xFF769565), Offset(4f, 3f), Size(16f, 19f), CornerRadius(3f))
                    drawLine(cream, Offset(9f, 5f), Offset(15f, 5f), 3f, StrokeCap.Round)
                    drawLine(cream, Offset(8f, 13f), Offset(11f, 16f), 2.4f, StrokeCap.Round)
                    drawLine(cream, Offset(11f, 16f), Offset(16f, 10f), 2.4f, StrokeCap.Round)
                }
            }
        }
    }
}
