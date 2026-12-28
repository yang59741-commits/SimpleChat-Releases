package com.simplechat.app.ui.adventure

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.common.jitterContours
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.toJitteredPath
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal object AdventureTicketColors {
    fun paper(dark: Boolean) = if (dark) Color(0xFF41331F) else Color(0xFFFFF1D4)
    fun ink(dark: Boolean) = if (dark) Color(0xFFFFDF9C) else Color(0xFF57330F)
    fun sub(dark: Boolean) = if (dark) Color(0xFFD9BD8B) else Color(0xFF7D5A34)
    fun seal(dark: Boolean) = if (dark) Color(0xFFFFA27A) else Color(0xFFB3401C)
    fun hidden(dark: Boolean) = if (dark) Color(0xFFDFB3EA) else Color(0xFF8A4A97)
}

/** 车票的四种裁法：主票、票根、撕下来的主票、横着的旧票。 */
internal enum class TicketCut { MAIN, STUB, TORN, BAR }

/** [TicketCut.BAR] 右侧可撕部分的宽度。 */
internal val TicketBarTail = 104.dp

private fun Path.notch(x: Float, y: Float, r: Float, start: Float, sweep: Float) =
    arcTo(Rect(Offset(x, y), r), start, sweep, forceMoveTo = false)

private fun ticketPath(cut: TicketCut, w: Float, h: Float, r: Float, n: Float, split: Float, tooth: Float) = Path().apply {
    when (cut) {
        TicketCut.MAIN, TicketCut.TORN -> {
            moveTo(n, h)
            notch(0f, h, n, 0f, -90f)
            lineTo(0f, r)
            quadraticTo(0f, 0f, r, 0f)
            lineTo(w - r, 0f)
            quadraticTo(w, 0f, w, r)
            lineTo(w, h - n)
            notch(w, h, n, 270f, -90f)
            if (cut == TicketCut.TORN) {
                val count = ((w - 2 * n) / (tooth * 2f)).roundToInt().coerceAtLeast(2)
                for (i in count - 1 downTo 1) {
                    lineTo(n + (w - 2 * n) * i / count, h - if (i % 2 == 1) tooth else tooth * 0.1f)
                }
                close()
            }
        }
        TicketCut.STUB -> {
            moveTo(w - n, 0f)
            notch(w, 0f, n, 180f, -90f)
            lineTo(w, h - r)
            quadraticTo(w, h, w - r, h)
            lineTo(r, h)
            quadraticTo(0f, h, 0f, h - r)
            lineTo(0f, n)
            notch(0f, 0f, n, 90f, -90f)
        }
        TicketCut.BAR -> {
            moveTo(r, 0f)
            lineTo(split - n, 0f)
            notch(split, 0f, n, 180f, -180f)
            lineTo(w - r, 0f)
            quadraticTo(w, 0f, w, r)
            lineTo(w, h - r)
            quadraticTo(w, h, w - r, h)
            lineTo(split + n, h)
            notch(split, h, n, 0f, -180f)
            lineTo(r, h)
            quadraticTo(0f, h, 0f, h - r)
            lineTo(0f, r)
            quadraticTo(0f, 0f, r, 0f)
            close()
        }
    }
}

/** 票面底色、硬投影、蜡笔边和撕线。主票与票根上下紧贴，合起来是一张。 */
@Composable
internal fun Modifier.adventureTicket(cut: TicketCut, seed: Int = 47): Modifier {
    val colors = LocalChatColors.current
    val paper = AdventureTicketColors.paper(LocalIsDarkTheme.current)
    return drawWithCache {
        val n = 8.dp.toPx()
        val split = size.width - TicketBarTail.toPx()
        val fill = ticketPath(cut, size.width, size.height, 16.dp.toPx(), n, split, 3.6.dp.toPx())
        val line = jitterContours(fill, 3.dp.toPx(), 0.8.dp.toPx(), 1f / 22.dp.toPx(), seed).toJitteredPath()
        val edge = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val perforation = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 6.5.dp.toPx()))
        onDrawWithContent {
            translate(3.dp.toPx(), 4.dp.toPx()) { drawPath(fill, colors.hardShadow) }
            drawPath(fill, paper)
            drawContent()
            drawPath(line, colors.crayonLine, style = edge)
            val ends = when (cut) {
                TicketCut.MAIN -> Offset(n + 5.dp.toPx(), size.height) to Offset(size.width - n - 3.dp.toPx(), size.height)
                TicketCut.BAR -> Offset(split, n + 5.dp.toPx()) to Offset(split, size.height - n - 2.dp.toPx())
                else -> null
            }
            if (ends != null) {
                drawLine(
                    colors.crayonLine.copy(alpha = 0.6f), ends.first, ends.second,
                    strokeWidth = 2.4.dp.toPx(), cap = StrokeCap.Round, pathEffect = perforation,
                )
            }
        }
    }
}

/** 双圈印章。[stamping] 时落章一次，减弱动态效果下直接显示。 */
@Composable
internal fun AdventureSeal(
    text: String,
    color: Color,
    paper: Color,
    size: Dp,
    modifier: Modifier = Modifier,
    stamping: Boolean = false,
) {
    val motion = rememberMotionEnabled()
    val landed = remember { Animatable(if (stamping && motion) 0f else 1f) }
    LaunchedEffect(Unit) { if (landed.value < 1f) landed.animateTo(1f, tween(260, delayMillis = 300)) }
    val longest = text.lines().maxOf { it.length }.coerceAtLeast(2)
    // 印章里的字按印章尺寸排，不随系统字号撑破圆圈。
    val fontSize = with(LocalDensity.current) { minOf(size * 0.21f, size * 0.66f / longest).toSp() }
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                rotationZ = -13f
                alpha = (landed.value * 1.5f).coerceAtMost(1f)
                scaleX = 1.9f - 0.9f * landed.value
                scaleY = scaleX
            }
            .background(paper.copy(alpha = 0.88f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            val r = this.size.minDimension / 2f
            drawCircle(color, r - 1.5.dp.toPx(), style = Stroke(2.6.dp.toPx()))
            drawCircle(color, r - 6.5.dp.toPx(), style = Stroke(1.2.dp.toPx()))
        }
        Text(
            text = text,
            color = color,
            fontSize = fontSize,
            lineHeight = fontSize * 1.25f,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
    }
}

/** 票根上的星形孔：解锁的打穿，没解锁的只有虚线。 */
@Composable
internal fun AdventureStarHole(punched: Boolean, modifier: Modifier = Modifier) {
    val colors = LocalChatColors.current
    val faint = AdventureTicketColors.sub(LocalIsDarkTheme.current)
    Canvas(modifier.size(34.dp)) {
        val star = Path().apply {
            for (i in 0 until 10) {
                val angle = -PI / 2 + i * PI / 5
                val r = size.minDimension * (if (i % 2 == 1) 0.19f else 0.41f)
                val x = center.x + r * cos(angle).toFloat()
                val y = center.y + r * sin(angle).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
        if (punched) {
            translate(-1.dp.toPx(), -1.dp.toPx()) { drawPath(star, colors.hardShadow) }
            drawPath(star, colors.card)
            drawPath(star, colors.crayonLine, style = Stroke(1.9.dp.toPx(), join = StrokeJoin.Round))
        } else {
            drawPath(
                star, faint,
                style = Stroke(
                    1.5.dp.toPx(), join = StrokeJoin.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx())),
                ),
            )
        }
    }
}
