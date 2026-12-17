package com.simplechat.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import com.simplechat.app.ui.common.PaperGrain
import kotlin.math.hypot
import kotlin.math.roundToInt

internal fun Modifier.splashPaper(dark: Boolean, progress: () -> Float) = drawWithCache {
    val w = size.width
    val h = size.height
    val unit = SplashIntroSpec.artScale(w, h)
    val span = hypot(w, h)
    val paper = Brush.linearGradient(
        colors = if (dark) listOf(Color(0xFF302721), Color(0xFF271F1A), Color(0xFF1F1A16))
        else listOf(Color(0xFFFFF9EF), Color(0xFFFFF6E6), Color(0xFFFFEFD5)),
        start = Offset(.07f * w, 0f), end = Offset(.67f * w, h),
    )
    val grain = PaperGrain.brush(dark, density)
    val dots = paperDots(unit, if (dark) Color(0x24FFE1C0) else Color(0x2A9F7254))
    val back = if (dark) Color(0xFF45352C) else Color(0xFFF5E3CA)
    val stamp = if (dark) Color(0xFFAC7858) else Color(0xFFDCA376)
    val shadow = Brush.verticalGradient(
        listOf(if (dark) Color(0x80000000) else Color(0x4756321A), Color.Transparent),
        endY = 48f * unit,
    )
    val curl = Brush.verticalGradient(
        0f to if (dark) Color(0xA0211108) else Color(0x8AB8824A),
        .1f to Color(0x33EBC49C),
        .35f to if (dark) Color(0x38FFD7B1) else Color(0xCFFFFDF0),
        1f to Color.Transparent,
        endY = 88f * unit,
    )
    onDrawWithContent {
        val p = progress()
        if (p >= 1f || unit <= 0f) return@onDrawWithContent
        val front = this
        fun drawFront() {
            front.drawRect(paper)
            front.drawRect(grain)
            front.drawRect(dots)
            front.drawContent()
        }
        if (p == 0f) {
            drawFront()
            return@onDrawWithContent
        }

        // In crease coordinates the visible front is y <= edge. Reflect only the back
        // of the sheet about that line so the letters never appear mirrored.
        val fold = SplashIntroSpec.fold(w, h, p)
        val degrees = Math.toDegrees(fold.radians.toDouble()).toFloat()
        val edge = fold.distance
        rotate(-degrees, Offset.Zero) {
            translate(0f, edge) {
                drawRect(shadow, Offset(-span, 0f), Size(2f * span, 48f * unit),
                    alpha = ((1f - p) * 12f).coerceAtMost(1f))
            }
            clipRect(-span, -span, span, edge) {
                rotate(degrees, Offset.Zero) { drawFront() }
                withTransform({
                    translate(0f, 2f * edge)
                    scale(1f, -1f, Offset.Zero)
                    rotate(degrees, Offset.Zero)
                    clipRect()
                }) {
                    drawRect(back)
                    drawRect(grain)
                    drawRect(dots, alpha = .32f)
                    drawCornerPaw(unit, stamp)
                    rotate(-degrees, Offset.Zero) {
                        translate(0f, edge) {
                            drawRect(curl, Offset(-span, 0f), Size(2f * span, 88f * unit))
                        }
                    }
                }
            }
        }
    }
}

private fun paperDots(unit: Float, tint: Color): ShaderBrush {
    val step = (17f * unit).roundToInt().coerceAtLeast(1)
    val tile = Bitmap.createBitmap(step, step, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tint.toArgb() }
    Canvas(tile).drawCircle(step / 2f, step / 2f, .77f * unit, paint)
    return ShaderBrush(BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT))
}

private val pawPad by lazy {
    PathParser().parsePathString("M-7 5 Q0 -6 7 5 C12 14 3 12 0 11 C-3 12 -12 14 -7 5Z").toPath()
}

private fun DrawScope.drawCornerPaw(unit: Float, stamp: Color) {
    val stampScale = 34f / 22f * unit
    withTransform({
        translate(size.width - 54f * unit, size.height - 62f * unit)
        rotate(-13.75f, Offset.Zero)
        scale(stampScale, stampScale, Offset.Zero)
    }) {
        drawPath(pawPad, stamp)
        for (sign in -1..1 step 2) {
            fun toe(x: Float, y: Float, angle: Float) {
                val center = Offset(sign * x, y)
                rotate(sign * angle, center) {
                    drawOval(stamp, center - Offset(2.8f, 3.9f), Size(5.6f, 7.8f))
                }
            }
            toe(3.7f, -6.5f, 9f)
            toe(9.6f, -1f, 30f)
        }
    }
}
