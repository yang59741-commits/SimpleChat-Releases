package com.simplechat.app.ui.adventure

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 与封面上同一枚十四齿金边瓶盖，竖靠在书旁。 */
@Composable
internal fun YiHuiBottleCap() {
    val description = stringResource(R.string.adventure_yi_hui_bottle_cap)
    val dark = LocalIsDarkTheme.current
    val ink = if (dark) Color(0xFF341813) else Color(0xFF5C2D1D)
    val gold = if (dark) Color(0xFFE6A34D) else Color(0xFFFFC352)
    val glint = if (dark) Color(0xFFFFE3A1) else Color(0xFFFFF5D3)
    val red = if (dark) Color(0xFFAC4333) else Color(0xFFCE4933)
    Canvas(
        Modifier.size(48.dp, 46.dp).semantics {
            contentDescription = description
            role = Role.Image
        },
    ) {
        scale(size.minDimension / 46f, pivot = Offset.Zero) {
            drawOval(Color.Black.copy(alpha = if (dark) 0.45f else 0.2f), Offset(6f, 40f), Size(41f, 6f))
            val face = Offset(22f, 21f)
            fun point(angle: Double, radius: Float) =
                face + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * radius
            fun stamp(teeth: Int, outer: Float, inner: Float) = Path().apply {
                for (i in 0 until teeth * 2) {
                    val p = point(PI * i / teeth - PI / 2, if (i % 2 == 0) outer else inner)
                    if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
                }
                close()
            }
            val rim = stamp(14, 20f, 17.2f)
            val outline = Stroke(1.55f, join = StrokeJoin.Round)
            translate(2f, 3.6f) {
                drawPath(rim, Color(0xFFAE5628))
                drawPath(rim, ink, style = outline)
            }
            val metal = Brush.linearGradient(
                listOf(gold, glint, gold, Color(0xFFCA6627), gold),
                start = Offset(8f, 4f), end = Offset(36f, 38f),
            )
            drawPath(rim, metal)
            drawPath(rim, ink, style = outline)
            for (i in 0 until 14) {
                val angle = PI * (2 * i + 1) / 14 - PI / 2
                drawLine(ink.copy(alpha = 0.65f), point(angle, 14f), point(angle, 17f), 1.1f, StrokeCap.Round)
            }
            drawCircle(red, 13.7f, face)
            drawCircle(ink, 13.7f, face, style = Stroke(1.2f))
            drawCircle(gold, 11.6f, face, style = Stroke(0.9f))
            drawArc(glint, 201f, 81f, false, Offset(7f, 6f), Size(30f, 30f), style = Stroke(1.5f, cap = StrokeCap.Round))
            val star = stamp(5, 9.5f, 4.8f)
            translate(0.6f, 1.2f) { drawPath(star, ink) }
            drawPath(star, glint)
        }
    }
}
