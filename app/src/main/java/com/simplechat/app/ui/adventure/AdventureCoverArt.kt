package com.simplechat.app.ui.adventure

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
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.theme.LocalIsDarkTheme

internal enum class ShelfOrnamentKind {
    POTTED_PLANT,
    TEACUP,
    LANTERN,
    HOURGLASS,
    SLEEPY_CAT,
}

/**
 * 书架层板上的手账蜡笔风小摆件（盆栽、冒热气的花边茶杯、趴着打盹的小橘猫等）。
 */
@Composable
internal fun AdventureShelfKnickKnack(
    kind: ShelfOrnamentKind,
    modifier: Modifier = Modifier,
) {
    val dark = LocalIsDarkTheme.current
    val ink = if (dark) Color(0xFF2C221B) else Color(0xFF3A2E2A)
    val dim = if (dark) 0.82f else 1f
    val widthDp = if (kind == ShelfOrnamentKind.SLEEPY_CAT) 56.dp else 42.dp
    val heightDp = 54.dp

    Canvas(modifier = modifier.size(width = widthDp, height = heightDp)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun tint(c: Color) = Color(c.red * dim, c.green * dim, c.blue * dim, c.alpha)

        when (kind) {
            ShelfOrnamentKind.POTTED_PLANT -> {
                val potColor = tint(Color(0xFFD98C68))
                val leafDark = tint(Color(0xFF86B889))
                val leafLight = tint(Color(0xFF9CCB9A))
                val leftLeaf = Path().apply {
                    moveTo(w * 0.31f, h * 0.56f)
                    cubicTo(w * 0.12f, h * 0.44f, w * 0.08f, h * 0.30f, w * 0.17f, h * 0.22f)
                    cubicTo(w * 0.31f, h * 0.24f, w * 0.38f, h * 0.37f, w * 0.38f, h * 0.52f)
                }
                val rightLeaf = Path().apply {
                    moveTo(w * 0.64f, h * 0.56f)
                    cubicTo(w * 0.83f, h * 0.44f, w * 0.88f, h * 0.30f, w * 0.79f, h * 0.22f)
                    cubicTo(w * 0.64f, h * 0.24f, w * 0.57f, h * 0.37f, w * 0.57f, h * 0.52f)
                }
                val centerLeaf = Path().apply {
                    moveTo(w * 0.48f, h * 0.56f)
                    cubicTo(w * 0.33f, h * 0.39f, w * 0.36f, h * 0.19f, w * 0.48f, h * 0.06f)
                    cubicTo(w * 0.60f, h * 0.19f, w * 0.62f, h * 0.39f, w * 0.48f, h * 0.56f)
                    close()
                }
                drawPath(leftLeaf, leafDark); drawPath(leftLeaf, ink, style = stroke)
                drawPath(rightLeaf, leafDark); drawPath(rightLeaf, ink, style = stroke)
                drawPath(centerLeaf, leafLight); drawPath(centerLeaf, ink, style = stroke)

                val pot = Path().apply {
                    moveTo(w * 0.24f, h * 0.67f)
                    lineTo(w * 0.71f, h * 0.67f)
                    lineTo(w * 0.64f, h * 0.98f)
                    lineTo(w * 0.31f, h * 0.98f)
                    close()
                }
                drawPath(pot, potColor); drawPath(pot, ink, style = stroke)
                drawRoundRect(potColor, Offset(w * 0.17f, h * 0.54f), Size(w * 0.62f, h * 0.13f), CornerRadius(2.dp.toPx()))
                drawRoundRect(ink, Offset(w * 0.17f, h * 0.54f), Size(w * 0.62f, h * 0.13f), CornerRadius(2.dp.toPx()), style = stroke)
            }

            ShelfOrnamentKind.TEACUP -> {
                val cupColor = tint(Color(0xFFFFF6E2))
                val stripe = tint(Color(0xFFE07A4F))
                val steam = Path().apply {
                    moveTo(w * 0.36f, h * 0.43f)
                    cubicTo(w * 0.29f, h * 0.33f, w * 0.43f, h * 0.30f, w * 0.36f, h * 0.20f)
                    moveTo(w * 0.55f, h * 0.43f)
                    cubicTo(w * 0.48f, h * 0.33f, w * 0.62f, h * 0.30f, w * 0.55f, h * 0.20f)
                }
                drawPath(steam, ink.copy(alpha = 0.55f), style = stroke)
                drawArc(
                    color = ink,
                    startAngle = -65f,
                    sweepAngle = 155f,
                    useCenter = false,
                    topLeft = Offset(w * 0.65f, h * 0.60f),
                    size = Size(w * 0.24f, h * 0.22f),
                    style = stroke,
                )
                val body = Path().apply {
                    moveTo(w * 0.14f, h * 0.54f)
                    lineTo(w * 0.74f, h * 0.54f)
                    lineTo(w * 0.74f, h * 0.80f)
                    cubicTo(w * 0.74f, h * 0.92f, w * 0.64f, h * 0.98f, w * 0.52f, h * 0.98f)
                    lineTo(w * 0.36f, h * 0.98f)
                    cubicTo(w * 0.24f, h * 0.98f, w * 0.14f, h * 0.92f, w * 0.14f, h * 0.80f)
                    close()
                }
                drawPath(body, cupColor)
                drawLine(stripe, Offset(w * 0.15f, h * 0.65f), Offset(w * 0.73f, h * 0.65f), 2.2.dp.toPx())
                drawPath(body, ink, style = stroke)
            }

            ShelfOrnamentKind.SLEEPY_CAT -> {
                val bodyColor = tint(Color(0xFFEEB06A))
                val headColor = tint(Color(0xFFF3BD7C))
                val body = Path().apply {
                    moveTo(w * 0.08f, h * 0.98f)
                    cubicTo(w * 0.02f, h * 0.74f, w * 0.18f, h * 0.59f, w * 0.43f, h * 0.57f)
                    cubicTo(w * 0.75f, h * 0.55f, w * 0.93f, h * 0.74f, w * 0.91f, h * 0.98f)
                    close()
                }
                drawPath(body, bodyColor); drawPath(body, ink, style = stroke)
                val head = Path().apply {
                    moveTo(w * 0.08f, h * 0.98f)
                    cubicTo(w * 0.04f, h * 0.90f, w * 0.06f, h * 0.81f, w * 0.11f, h * 0.76f)
                    lineTo(w * 0.09f, h * 0.56f)
                    lineTo(w * 0.23f, h * 0.65f)
                    lineTo(w * 0.38f, h * 0.65f)
                    lineTo(w * 0.50f, h * 0.56f)
                    lineTo(w * 0.50f, h * 0.76f)
                    cubicTo(w * 0.57f, h * 0.85f, w * 0.55f, h * 0.94f, w * 0.52f, h * 0.98f)
                    close()
                }
                drawPath(head, headColor); drawPath(head, ink, style = stroke)
                // 眯眯眼、小鼻头与背部花纹
                drawLine(ink, Offset(w * 0.18f, h * 0.83f), Offset(w * 0.25f, h * 0.83f), 1.5.dp.toPx(), StrokeCap.Round)
                drawLine(ink, Offset(w * 0.36f, h * 0.83f), Offset(w * 0.43f, h * 0.83f), 1.5.dp.toPx(), StrokeCap.Round)
                val nose = Path().apply {
                    moveTo(w * 0.28f, h * 0.90f)
                    lineTo(w * 0.305f, h * 0.92f)
                    lineTo(w * 0.33f, h * 0.90f)
                }
                drawPath(nose, ink, style = Stroke(1.3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawLine(ink, Offset(w * 0.71f, h * 0.63f), Offset(w * 0.77f, h * 0.74f), 1.5.dp.toPx(), StrokeCap.Round)
                drawLine(ink, Offset(w * 0.61f, h * 0.59f), Offset(w * 0.65f, h * 0.70f), 1.5.dp.toPx(), StrokeCap.Round)
                val tail = Path().apply {
                    moveTo(w * 0.52f, h * 0.98f)
                    quadraticTo(w * 0.72f, h * 0.94f, w * 0.93f, h * 0.98f)
                }
                drawPath(tail, ink, style = stroke)
            }

            ShelfOrnamentKind.LANTERN -> {
                val glow = tint(Color(0xFFFFD882))
                val metal = tint(Color(0xFF8C6E52))
                drawCircle(glow.copy(alpha = 0.45f), radius = w * 0.26f, center = Offset(w * 0.5f, h * 0.68f))
                drawRoundRect(metal, Offset(w * 0.28f, h * 0.40f), Size(w * 0.44f, h * 0.08f), CornerRadius(2.dp.toPx()))
                drawRoundRect(glow.copy(alpha = 0.75f), Offset(w * 0.30f, h * 0.48f), Size(w * 0.40f, h * 0.38f), CornerRadius(4.dp.toPx()))
                drawRoundRect(ink, Offset(w * 0.30f, h * 0.48f), Size(w * 0.40f, h * 0.38f), CornerRadius(4.dp.toPx()), style = stroke)
                drawRoundRect(metal, Offset(w * 0.24f, h * 0.86f), Size(w * 0.52f, h * 0.11f), CornerRadius(3.dp.toPx()))
                drawRoundRect(ink, Offset(w * 0.24f, h * 0.86f), Size(w * 0.52f, h * 0.11f), CornerRadius(3.dp.toPx()), style = stroke)
                drawArc(ink, 180f, 180f, false, Offset(w * 0.36f, h * 0.24f), Size(w * 0.28f, h * 0.20f), style = stroke)
            }

            ShelfOrnamentKind.HOURGLASS -> {
                val wood = tint(Color(0xFFC39362))
                val sand = tint(Color(0xFFE8BE73))
                drawRoundRect(wood, Offset(w * 0.20f, h * 0.28f), Size(w * 0.60f, h * 0.08f), CornerRadius(2.dp.toPx()))
                drawRoundRect(wood, Offset(w * 0.20f, h * 0.88f), Size(w * 0.60f, h * 0.08f), CornerRadius(2.dp.toPx()))
                val glass = Path().apply {
                    moveTo(w * 0.28f, h * 0.36f)
                    lineTo(w * 0.72f, h * 0.36f)
                    lineTo(w * 0.52f, h * 0.62f)
                    lineTo(w * 0.72f, h * 0.88f)
                    lineTo(w * 0.28f, h * 0.88f)
                    lineTo(w * 0.48f, h * 0.62f)
                    close()
                }
                val lowerSand = Path().apply {
                    moveTo(w * 0.50f, h * 0.72f)
                    lineTo(w * 0.68f, h * 0.87f)
                    lineTo(w * 0.32f, h * 0.87f)
                    close()
                }
                drawPath(lowerSand, sand)
                drawPath(glass, ink, style = stroke)
                drawRoundRect(ink, Offset(w * 0.20f, h * 0.28f), Size(w * 0.60f, h * 0.08f), CornerRadius(2.dp.toPx()), style = stroke)
                drawRoundRect(ink, Offset(w * 0.20f, h * 0.88f), Size(w * 0.60f, h * 0.08f), CornerRadius(2.dp.toPx()), style = stroke)
            }
        }
    }
}
