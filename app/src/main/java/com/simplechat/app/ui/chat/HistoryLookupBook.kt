package com.simplechat.app.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.common.rememberMotionEnabled
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun HistoryLookupBook(
    reading: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val turn = if (rememberMotionEnabled()) {
        val phase = remember { Animatable(0f) }
        val isReading by rememberUpdatedState(reading)
        // 一页翻完才换节奏，查找切到阅读时纸张不会跳回右侧。
        LaunchedEffect(Unit) {
            while (isActive) {
                phase.animateTo(1f, tween(if (isReading) 920 else 620, easing = LinearEasing))
                phase.snapTo(0f)
                delay(if (isReading) 680L else 180L)
            }
        }
        phase
    } else null

    Spacer(
        modifier.size(22.dp, 18.dp).drawWithCache {
            val outline = Stroke(1.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val pen = Stroke(1f, cap = StrokeCap.Round)
            val book = Path().apply {
                moveTo(1.5f, 4f)
                quadraticTo(6.5f, 2.7f, 11f, 5.5f)
                quadraticTo(15.5f, 2.7f, 20.5f, 4f)
                lineTo(20.5f, 15f)
                quadraticTo(15.5f, 13.7f, 11f, 16.5f)
                quadraticTo(6.5f, 13.7f, 1.5f, 15f)
                close()
                moveTo(11f, 5.5f)
                lineTo(11f, 16.5f)
            }
            val notes = Path().apply {
                moveTo(4f, 7.2f)
                quadraticTo(6f, 7f, 8.5f, 7.9f)
                moveTo(4f, 10f)
                quadraticTo(5.5f, 9.9f, 7f, 10.3f)
                moveTo(13.5f, 7.9f)
                quadraticTo(15.5f, 7f, 18f, 7.2f)
                moveTo(13.5f, 10.7f)
                quadraticTo(15f, 10.1f, 17f, 10f)
            }
            val leaf = Path()
            onDrawBehind {
                val angle = PI * (turn?.value ?: 0f)
                val lift = sin(angle).toFloat()
                scale(size.width / 22f, size.height / 18f, pivot = Offset.Zero) {
                    drawPath(book, color, alpha = 0.07f)
                    drawPath(book, color, style = outline)
                    drawPath(notes, color, alpha = 0.62f - 0.48f * lift, style = pen)
                    if (angle > 0.0 && angle < PI) {
                        val side = cos(angle).toFloat()
                        val edge = 11f + 9.5f * side
                        val bend = 11f + 4.5f * side + 1.5f * lift
                        leaf.rewind()
                        leaf.moveTo(11f, 5.5f)
                        leaf.quadraticTo(bend, 2.7f - lift, edge, 4f - 3f * lift)
                        leaf.quadraticTo(edge + lift, 9.5f - 3f * lift, edge, 15f - 3f * lift)
                        leaf.quadraticTo(bend, 13.7f - lift, 11f, 16.5f)
                        leaf.close()
                        drawPath(leaf, color, alpha = 0.32f * lift)
                        drawPath(leaf, color, style = outline)
                    }
                }
            }
        },
    )
}
