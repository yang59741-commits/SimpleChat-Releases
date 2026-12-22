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
import com.simplechat.app.ui.common.JournalPin
import com.simplechat.app.ui.theme.LocalIsDarkTheme

/** 分类的文字标签仍保留。小插画只负责快速辨认，避免挤压正文。 */
@Composable
internal fun MemoryMark(category: String, modifier: Modifier = Modifier) {
    val dark = LocalIsDarkTheme.current
    Canvas(modifier.size(19.dp)) {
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
                "daily" -> rotate(-4f) {
                    val grape = if (dark) Color(0xFFB99BD0) else Color(0xFF8E6EA6)
                    drawRoundRect(grape, Offset(3f, 5f), Size(18f, 16f), CornerRadius(3f))
                    drawLine(ink, Offset(8f, 3f), Offset(8f, 6.8f), 2.2f, StrokeCap.Round)
                    drawLine(ink, Offset(16f, 3f), Offset(16f, 6.8f), 2.2f, StrokeCap.Round)
                    drawLine(cream, Offset(5.5f, 10.2f), Offset(18.5f, 10.2f), 1.5f, StrokeCap.Round)
                    drawLine(cream, Offset(6.5f, 14f), Offset(15.5f, 14f), 1.8f, StrokeCap.Round)
                    drawLine(cream, Offset(6.5f, 17.5f), Offset(13f, 17.5f), 1.8f, StrokeCap.Round)
                    drawCircle(cream, 1.15f, Offset(16.6f, 17.5f))
                }
            }
        }
    }
}

@Composable
internal fun MemoryZoneIcon(zone: MemoryZone, modifier: Modifier = Modifier) {
    val sized = modifier.size(19.dp)
    when (zone) {
        MemoryZone.GOAL -> MemoryMark("goal", sized)
        MemoryZone.AGREEMENT -> MemoryMark("agreement", sized)
        MemoryZone.PROFILE -> MemoryMark("profile", sized)
        MemoryZone.PREFERENCE -> MemoryMark("preference", sized)
        MemoryZone.DAILY -> MemoryMark("daily", sized)
        MemoryZone.PINNED -> JournalPin(sized)
        MemoryZone.WAREHOUSE -> WarehouseDrawerMark(sized)
    }
}

@Composable
private fun WarehouseDrawerMark(modifier: Modifier = Modifier) {
    val dark = LocalIsDarkTheme.current
    Canvas(modifier.size(19.dp)) {
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            val cream = Color(0xFFFFF1CE)
            val oak = if (dark) Color(0xFFD5A982) else Color(0xFFC28E61)
            val outline = if (dark) Color(0xFF4A3B31) else Color(0xFF5A4030)
            drawRoundRect(oak, Offset(2.5f, 6f), Size(19f, 12f), CornerRadius(3.5f))
            drawRoundRect(
                color = outline.copy(alpha = 0.65f),
                topLeft = Offset(2.5f, 6f),
                size = Size(19f, 12f),
                cornerRadius = CornerRadius(3.5f),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.6f),
            )
            drawLine(cream, Offset(8.5f, 12f), Offset(15.5f, 12f), 2.2f, StrokeCap.Round)
        }
    }
}
