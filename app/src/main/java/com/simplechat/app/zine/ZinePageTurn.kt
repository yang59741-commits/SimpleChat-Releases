package com.simplechat.app.zine

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.math.sin

/** 让下面的阅读器随封面一起放大，翻开后停在预览选中的页。 */
internal fun Modifier.zineReaderEntrance(progress: () -> Float): Modifier = graphicsLayer {
    val time = progress()
    alpha = (time / 0.38f).coerceIn(0f, 1f)
    val lift = (time / 0.78f).coerceIn(0f, 1f)
    scaleX = 1f - 0.16f * (1f - lift) * (1f - lift)
    scaleY = scaleX
}

/** 纸张从右下角揭起。沿折线裁出正面，再把四角沿同一条折线反射，得到纸背。 */
internal fun Modifier.turnMagazinePage(paper: Color, progress: () -> Float): Modifier = drawWithCache {
    val front = Path()
    val back = Path()
    val ink = Color(0xFF402613)
    val light = Color(0xFFFFF3DA)
    onDrawWithContent {
        val time = ((progress() - 0.12f) / 0.88f).coerceIn(0f, 1f)
        if (time == 0f) {
            drawContent()
            return@onDrawWithContent
        }
        if (time == 1f) return@onDrawWithContent

        val t = time * time * (3f - 2f * time)
        val width = size.width
        val height = size.height
        // 折痕先斜穿右下角，再逐渐与左侧书脊平行。
        val slope = 0.42f * (1f - t)
        val direction = Offset(1f, slope)
        val normal = direction / direction.getDistance()
        val span = width * normal.x + height * normal.y
        val distance = span * (1f - t)
        val crease = normal * distance
        val top = distance / normal.x
        front.rewind()
        front.moveTo(-2f * width, -height)
        front.lineTo(top + slope * height, -height)
        front.lineTo(top - slope * height * 2f, height * 2f)
        front.lineTo(-2f * width, height * 2f)
        front.close()

        fun reflect(x: Float, y: Float): Offset =
            Offset(x, y) - normal * (2f * (x * normal.x + y * normal.y - distance))
        back.rewind()
        reflect(0f, 0f).let { back.moveTo(it.x, it.y) }
        reflect(width, 0f).let { back.lineTo(it.x, it.y) }
        reflect(width, height).let { back.lineTo(it.x, it.y) }
        reflect(0f, height).let { back.lineTo(it.x, it.y) }
        back.close()

        val lift = sin(Math.PI * t).toFloat()
        val curl = 3.dp.toPx() + width * 0.24f * lift
        drawRect(Brush.linearGradient(
            colors = listOf(ink.copy(alpha = 0.28f * lift), Color.Transparent),
            start = crease,
            end = crease + normal * (curl * 0.63f),
        ))
        clipPath(front) {
            this@onDrawWithContent.drawContent()
            // 宽屏的书脊左边还有留白，纸背在收进书脊前渐隐，避免最后一帧突然消失。
            val backAlpha = ((1f - time) / 0.14f).coerceAtMost(1f)
            drawPath(back, paper, alpha = backAlpha)
            drawPath(back, Brush.linearGradient(
                0f to ink.copy(alpha = 0.08f),
                0.48f to light.copy(alpha = 0.28f),
                0.88f to ink.copy(alpha = 0.18f),
                1f to light.copy(alpha = 0.55f),
                start = crease - normal * curl,
                end = crease,
            ), alpha = backAlpha)
        }
    }
}
