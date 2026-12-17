package com.simplechat.app.ui

import android.content.res.Resources
import android.graphics.Paint
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.simplechat.app.R
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

// Keep the same 390 x 468 viewport as the transparent B animation in the FIT_CENTER ImageView.
internal fun Modifier.splashGreeting(art: SplashArtwork, dark: Boolean, timeMs: () -> Long) = drawWithCache {
    val unit = SplashIntroSpec.artScale(size.width, size.height)
    val x = ((size.width - 390f * unit) / 2f).roundToInt().toFloat()
    val y = ((size.height - 468f * unit) / 2f).roundToInt().toFloat()
    val tint = art.look.accent
    // Lift the navy and forest yarn off the night paper without filling transparent pixels.
    val lightOnYarn = if (dark) ColorFilter.tint(Color.White.copy(alpha = .25f), BlendMode.SrcAtop) else null
    val glow = Brush.radialGradient(
        listOf(tint.copy(alpha = .17f), tint.copy(alpha = 0f)),
        center = Offset(195f, 170f), radius = 253f,
    )
    onDrawWithContent {
        if (unit <= 0f) return@onDrawWithContent
        val ms = timeMs().toFloat()
        withTransform({
            translate(x, y)
            scale(unit, unit, Offset.Zero)
        }) {
            drawRect(glow, Offset(-60f, -85f), Size(510f, 510f), alpha = ease(ms, 160f, 850f))
            if (art.look.flourish == SplashFlourish.CONFETTI && ms > 1030f) {
                drawConfetti(tint, ms)
            }
            if (ms > 800f && art.wish != null) drawWish(art.wish, dark, tint, ms)
            if (ms > 540f) {
                // The bottom edge stays behind the upper row of letters as Alie peeks out.
                clipRect(0f, 0f, 390f, 265f) { drawAlie(art, ms) }
            }
        }
        drawContent()
        if (ms > 930f) {
            withTransform({
                translate(x, y)
                scale(unit, unit, Offset.Zero)
            }) {
                // Only recolour the settled letters. The ears and the curled y keep moving below.
                drawImage(
                    art.overlay, dstOffset = IntOffset(0, 156), dstSize = IntSize(390, 262),
                    alpha = ease(ms, 930f, 1170f), colorFilter = lightOnYarn, filterQuality = FilterQuality.Low,
                )
                if (ms > 1030f) drawFlourish(art.look, ms)
            }
        }
    }
}

private fun ease(ms: Float, start: Float, end: Float): Float {
    val p = ((ms - start) / (end - start)).coerceIn(0f, 1f)
    return p * p * (3f - 2f * p)
}

private fun pop(ms: Float, start: Float, end: Float): Float {
    val p = ((ms - start) / (end - start)).coerceIn(0f, 1f) - 1f
    return 1f + p * p * (2.34f * p + 1.34f)
}

private fun DrawScope.drawAlie(art: SplashArtwork, ms: Float) {
    val lift = pop(ms, 540f, 950f)
    val rise = if (lift > 1f) 1f + (lift - 1f) * .34f else lift
    val nod = sin(PI.toFloat() * ease(ms, 930f, 1140f))
    val rest = 2.4f * sin((ms - 1100f) / 100f) * ease(ms, 1100f, 1280f)
    val angle = 5.3f - 9.8f * ease(ms, 630f, 910f) + 8.8f * ease(ms, 910f, 1140f) -
        5.1f * ease(ms, 1140f, 1460f)
    val pose: ImageBitmap = if (ms < 1020f) art.entrance else art.character
    val fit = minOf(224f / pose.height, 238f / pose.width)
    withTransform({
        translate(195f + 6f * nod, 490f - 231f * rise + rest + 10f * nod)
        rotate(angle, Offset.Zero)
        scale(fit, fit, Offset.Zero)
    }) {
        drawImage(pose, Offset(-pose.width * .5f, -pose.height.toFloat()))
    }
}

private val bubble by lazy {
    PathParser().parsePathString("M12 16Q-19 21 -23 4C-32 -25 21 -27 24 -4Q26 5 19 11L23 22Z").toPath()
}
private val sparkle by lazy {
    PathParser().parsePathString("M0 -14 Q2 -2 11 0 Q2 2 0 14 Q-2 2 -11 0 Q-2 -2 0 -14Z").toPath()
}
private val heart by lazy {
    PathParser().parsePathString("M0 10 C-26 -6 -7 -17 0 -7 C7 -17 26 -6 0 10 Z").toPath()
}
private val leaf by lazy {
    PathParser().parsePathString("M-10 7 Q-11 -6 11 -9 Q9 10 -10 7Z").toPath()
}

internal class SplashBirthdayWish(resources: Resources) {
    val text = resources.getString(R.string.splash_birthday_wish)
    val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = resources.getFont(R.font.lxgw_wenkai_medium)
        textSize = 24f
        letterSpacing = .125f
        textAlign = Paint.Align.CENTER
    }
    val baseline = -(ink.ascent() + ink.descent()) * .5f
    val margin = ink.measureText(text) * .5f + 21f
}

private fun DrawScope.drawWish(wish: SplashBirthdayWish, dark: Boolean, tint: Color, ms: Float) {
    val amount = pop(ms, 800f, 1040f)
    withTransform({
        translate(195f, 431f)
        rotate(-2.52f, Offset.Zero)
        scale(amount, amount, Offset.Zero)
    }) {
        wish.ink.color = (if (dark) Color(0xFFFFE9D5) else Color(0xFF674534)).toArgb()
        drawIntoCanvas { it.nativeCanvas.drawText(wish.text, 0f, wish.baseline, wish.ink) }
        for (sign in -1..1 step 2) {
            withTransform({
                translate(sign * wish.margin, 0f)
                rotate(sign * 14f, Offset.Zero)
                scale(.45f, .45f, Offset.Zero)
            }) { drawPath(heart, tint) }
        }
    }
}

private fun DrawScope.drawFlourish(look: SplashLook, ms: Float) {
    val accent = look.accent
    val kind = look.flourish
    val amount = pop(ms, 1030f, 1290f)
    val drift = ease(ms, 1060f, 1770f)
    val gold = Color(0xFFFFB635)
    if (kind != SplashFlourish.QUIET) {
        withTransform({
            translate(56f, 63f)
            rotate(-9f, Offset.Zero)
            scale(amount, amount, Offset.Zero)
        }) {
            drawPath(bubble, Color(0xFFFFFDFA))
            drawPath(bubble, Color(0xFF543B31), style = Stroke(2.4f))
            if (kind == SplashFlourish.HEARTS || kind == SplashFlourish.CONFETTI) {
                drawPath(heart, accent)
            } else {
                for (i in -1..1) {
                    val hop = sin(PI.toFloat() * ease(ms, 1110f + i * 57f, 1400f + i * 57f))
                    drawCircle(accent, 3.13f, Offset(i * 10f, -1f - 3f * hop))
                }
            }
        }
    }
    fun detail(x: Float, y: Float, size: Float, angle: Float, color: Color) {
        withTransform({
            translate(x, y)
            rotate(angle, Offset.Zero)
            scale(size * amount, size * amount, Offset.Zero)
        }) {
            when (kind) {
                SplashFlourish.LEAVES, SplashFlourish.QUIET -> drawPath(leaf, color)
                SplashFlourish.PAWS -> {
                    drawCircle(color, 6f, Offset(0f, 4f))
                    drawCircle(color, 2.7f, Offset(-9f, -1f))
                    drawCircle(color, 2.7f, Offset(9f, -1f))
                    drawCircle(color, 2.9f, Offset(-3.6f, -7f))
                    drawCircle(color, 2.9f, Offset(3.6f, -7f))
                }
                SplashFlourish.BUBBLES -> {
                    drawCircle(color, 10f, Offset.Zero, alpha = .21f)
                    drawCircle(color, 10f, Offset.Zero, style = Stroke(1.8f))
                    drawCircle(Color.White, 2.7f, Offset(-3f, -4f))
                }
                SplashFlourish.PETALS -> {
                    for (i in 0..4) {
                        withTransform({ rotate(i * 72f, Offset.Zero) }) {
                            drawCircle(color, 4.6f, Offset(0f, -6f))
                        }
                    }
                    drawCircle(Color(0xFFFFE48C), 3f, Offset.Zero)
                }
                SplashFlourish.HEARTS -> drawPath(heart, color)
                SplashFlourish.SNOW -> {
                    for (i in 0..2) {
                        withTransform({ rotate(i * 60f, Offset.Zero) }) {
                            drawLine(color, Offset(-10f, 0f), Offset(10f, 0f), strokeWidth = 3f)
                        }
                    }
                }
                else -> drawPath(sparkle, color)
            }
        }
    }
    val travel = drift * when (kind) {
        SplashFlourish.LEAVES, SplashFlourish.SNOW, SplashFlourish.PETALS, SplashFlourish.QUIET -> 24f
        SplashFlourish.BUBBLES -> -31f
        else -> -9f
    }
    val secondary = when (kind) {
        SplashFlourish.QUIET -> Color(0xFF89B862)
        SplashFlourish.SNOW, SplashFlourish.BUBBLES -> Color(0xFF89C9E3)
        SplashFlourish.PETALS -> Color(0xFFFCA3AB)
        else -> gold
    }
    detail(327f, 83f + travel, .98f, -17f + 25f * drift, accent)
    detail(348f, 104f + travel, .51f, 11f, secondary)
    detail(59f, 154f + travel, .76f, 17f + 32f * drift, secondary)
}

private val confettiSpread = floatArrayOf(43f, 86f, 61f, 94f)

private fun DrawScope.drawConfetti(accent: Color, ms: Float) {
    // Keep the two sprays behind the paws and speech bubble.
    for (side in -1..1 step 2) {
        for (i in confettiSpread.indices) {
            val p = ((ms - 1050f - i * 32f - side * 19f) / 630f).coerceIn(0f, 1f)
            val x = 195f + side * (104f + confettiSpread[i] * p)
            val y = 136f + 15f * i - (442f - 34f * i) * p + 410f * p * p
            withTransform({
                translate(x, y)
                rotate(side * (43f * i + 270f * p), Offset.Zero)
            }) {
                drawRect(
                    when (i) {
                        0, 3 -> Color(0xFFFFB635)
                        1 -> accent
                        else -> Color(0xFF56BE9C)
                    },
                    Offset(-1.9f, -4.5f), Size(3.8f, 9f),
                    alpha = ease(p, 0f, .19f) * (1f - ease(p, .8f, 1f)),
                )
            }
        }
    }
}
