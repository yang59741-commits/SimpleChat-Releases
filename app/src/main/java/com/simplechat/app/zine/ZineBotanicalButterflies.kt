package com.simplechat.app.zine

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class ButterflyPalette(
    val wingLight: Color,
    val wingDeep: Color,
    val wingDot: Color,
    val ink: Color,
    val trail: Color,
)

/**
 * 迷你半翅蜡笔小蝴蝶心情标签：体量轻巧、真蜡笔排线涂色 + 双遍手抖线稿。
 */
@Composable
internal fun BotanicalButterflyTag(
    mood: String,
    paletteIndex: Int,
    seed: Int,
    isDark: Boolean,
    tiltDeg: Float,
    wingOnRight: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = remember(paletteIndex, isDark) { butterflyPaletteFor(paletteIndex, isDark) }
    val outlineColor = if (isDark) Color(0xFF28201A) else Color(0xFF47372C)
    val rimColor = if (isDark) Color(0x4ACEBBA0) else Color.Transparent

    Box(modifier = modifier.widthIn(max = 92.dp).rotate(tiltDeg)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.padding(horizontal = 1.dp, vertical = 1.dp),
        ) {
            if (!wingOnRight) {
                HalfButterflyIcon(
                    palette = palette,
                    outlineColor = outlineColor,
                    rimColor = rimColor,
                    seed = seed,
                    isDark = isDark,
                    mirrored = false,
                    modifier = Modifier.size(width = 22.dp, height = 20.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f, fill = false),
                horizontalAlignment = if (wingOnRight) Alignment.End else Alignment.Start,
            ) {
                Text(
                    text = "# $mood",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 12.sp,
                    ),
                    color = palette.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Canvas(
                    modifier = Modifier
                        .width(54.dp)
                        .height(5.dp),
                ) {
                    val path = Path().apply {
                        if (wingOnRight) {
                            moveTo(2f, size.height * 0.72f)
                            quadraticTo(size.width * 0.5f, 0f, size.width - 2f, size.height * 0.52f)
                        } else {
                            moveTo(2f, size.height * 0.48f)
                            quadraticTo(size.width * 0.5f, size.height, size.width - 2f, size.height * 0.28f)
                        }
                    }
                    drawPath(
                        path = path.toCrayonJittered(
                            step = 3.dp.toPx(),
                            amplitude = 0.7.dp.toPx(),
                            frequency = 0.08f,
                            seed = seed + 11,
                        ),
                        color = palette.trail,
                        style = Stroke(
                            width = 1.1.dp.toPx(),
                            cap = StrokeCap.Round,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.6.dp.toPx(), 3.4.dp.toPx())),
                        ),
                    )
                }
            }
            if (wingOnRight) {
                HalfButterflyIcon(
                    palette = palette,
                    outlineColor = outlineColor,
                    rimColor = rimColor,
                    seed = seed,
                    isDark = isDark,
                    mirrored = true,
                    modifier = Modifier.size(width = 22.dp, height = 20.dp),
                )
            }
        }
    }
}

@Composable
private fun HalfButterflyIcon(
    palette: ButterflyPalette,
    outlineColor: Color,
    rimColor: Color,
    seed: Int,
    isDark: Boolean,
    mirrored: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val sx = size.width / 40f
        val sy = size.height / 36f
        val grainLight = if (isDark) Color(0x28FFF7E8) else Color(0x40FFFDF6)
        val grainDark = if (isDark) Color(0x2818120C) else Color(0x24463222)

        val drawContent: DrawScope.() -> Unit = {
            val hindWing = Path().apply {
                moveTo(26f * sx, 22f * sy)
                cubicTo(16f * sx, 19f * sy, 8f * sx, 24f * sy, 10f * sx, 30f * sy)
                cubicTo(12f * sx, 35f * sy, 21f * sx, 33f * sy, 26f * sx, 26f * sy)
                close()
            }
            val foreWing = Path().apply {
                moveTo(27f * sx, 22f * sy)
                cubicTo(24f * sx, 9f * sy, 10f * sx, 2f * sy, 4f * sx, 9f * sy)
                cubicTo(0f * sx, 15f * sy, 8f * sx, 24f * sy, 25f * sx, 24f * sy)
                close()
            }
            val jitteredHind = hindWing.toCrayonJittered(3.2f * sx, 1.2f * sx, 0.14f / sx, seed + 1)
            val jitteredFore = foreWing.toCrayonJittered(3.2f * sx, 1.2f * sx, 0.14f / sx, seed + 5)

            translate(1.1f * sx, 1.5f * sy) {
                drawPath(jitteredHind, color = Color(0x203E2E22))
                drawPath(jitteredFore, color = Color(0x203E2E22))
            }

            drawWaxCrayonFill(
                jitteredPath = jitteredHind,
                baseLight = palette.wingDeep,
                baseDeep = palette.wingDeep,
                seed = seed + 3,
                angleDeg = -28f,
                strokeSpacingPx = 2.6f * sx,
                strokeWidthPx = 2.6f * sx,
                underwashAlpha = 0.52f,
                grainColor = grainLight,
                deepGrainColor = grainDark,
            )
            drawWaxCrayonStroke(
                source = hindWing,
                color = outlineColor,
                widthPx = 1.9f * sx,
                stepPx = 3.2f * sx,
                amplitudePx = 1.1f * sx,
                frequency = 0.14f / sx,
                seed = seed + 1,
                rimColor = rimColor,
            )

            drawWaxCrayonFill(
                jitteredPath = jitteredFore,
                baseLight = palette.wingLight,
                baseDeep = palette.wingDeep,
                seed = seed + 9,
                angleDeg = -42f,
                strokeSpacingPx = 2.4f * sx,
                strokeWidthPx = 2.5f * sx,
                underwashAlpha = 0.48f,
                grainColor = grainLight,
                deepGrainColor = grainDark,
            )
            drawCircle(color = palette.wingDot, radius = 2.6f * sx, center = Offset(12.5f * sx, 12.5f * sy))
            drawWaxCrayonStroke(
                source = foreWing,
                color = outlineColor,
                widthPx = 2.0f * sx,
                stepPx = 3.2f * sx,
                amplitudePx = 1.15f * sx,
                frequency = 0.14f / sx,
                seed = seed + 5,
                rimColor = rimColor,
            )

            val body = Path().apply {
                moveTo(29.5f * sx, 16.5f * sy)
                quadraticTo(27.8f * sx, 23f * sy, 25.0f * sx, 29.5f * sy)
            }
            drawWaxCrayonStroke(body, outlineColor, 2.7f * sx, 3f * sx, 0.8f * sx, 0.14f / sx, seed + 15)

            val ant1 = Path().apply {
                moveTo(29.6f * sx, 16.4f * sy)
                quadraticTo(33.5f * sx, 11.2f * sy, 36.2f * sx, 12.4f * sy)
            }
            val ant2 = Path().apply {
                moveTo(29.2f * sx, 17.0f * sy)
                quadraticTo(34.2f * sx, 14.5f * sy, 36.8f * sx, 16.5f * sy)
            }
            drawPath(ant1, color = outlineColor, style = Stroke(width = 1.35f * sx, cap = StrokeCap.Round))
            drawPath(ant2, color = outlineColor, style = Stroke(width = 1.2f * sx, cap = StrokeCap.Round))
        }

        if (mirrored) {
            scale(scaleX = -1f, scaleY = 1f, pivot = Offset(size.width / 2f, size.height / 2f)) {
                drawContent()
            }
        } else {
            drawContent()
        }
    }
}

private fun butterflyPaletteFor(index: Int, isDark: Boolean): ButterflyPalette = when (index % 4) {
    0 -> if (isDark) {
        ButterflyPalette(Color(0xFFEA9A74), Color(0xFFC06844), Color(0xFFFFE5CC), Color(0xFFF3B391), Color(0x76E7956E))
    } else {
        ButterflyPalette(Color(0xFFF7BA97), Color(0xFFE0835A), Color(0xFFFFF4E6), Color(0xFF9B4320), Color(0x7CD6784E))
    }
    1 -> if (isDark) {
        ButterflyPalette(Color(0xFFBE9FE6), Color(0xFF886CB0), Color(0xFFF1E6FF), Color(0xFFD0BCEF), Color(0x76B99CE0))
    } else {
        ButterflyPalette(Color(0xFFD9C6F2), Color(0xFFAD8FD6), Color(0xFFFAF5FF), Color(0xFF624390), Color(0x7C9272BF))
    }
    2 -> if (isDark) {
        ButterflyPalette(Color(0xFF8DBDE0), Color(0xFF5788A8), Color(0xFFE2F4FF), Color(0xFFAAD2EB), Color(0x7689B9D8))
    } else {
        ButterflyPalette(Color(0xFFB5DCF0), Color(0xFF74ADD0), Color(0xFFF2FAFF), Color(0xFF2B5F82), Color(0x7C5994B8))
    }
    else -> if (isDark) {
        ButterflyPalette(Color(0xFFE6C46D), Color(0xFFB78E38), Color(0xFFFFF5D4), Color(0xFFF0D58E), Color(0x76E3C069))
    } else {
        ButterflyPalette(Color(0xFFF8E094), Color(0xFFDFB44D), Color(0xFFFFFBE8), Color(0xFF845C12), Color(0x7CC49630))
    }
}
