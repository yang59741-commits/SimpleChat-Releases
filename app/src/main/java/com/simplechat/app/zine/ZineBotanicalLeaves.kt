package com.simplechat.app.zine

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class LeafPalette(
    val fillLight: Color,
    val fillDeep: Color,
    val vein: Color,
    val textInk: Color,
    val subInk: Color,
    val textHalo: Color,
)

@Composable
internal fun BotanicalStatLeaf(
    metric: CoverLeafMetric,
    seed: Int,
    isDark: Boolean,
    tiltDeg: Float,
    modifier: Modifier = Modifier,
) {
    val palette = remember(metric.species, isDark) { leafPaletteFor(metric.species, isDark) }
    val outlineColor = if (isDark) Color(0xFF28201A) else Color(0xFF47372C)
    val rimColor = if (isDark) Color(0x4ACBB89C) else Color.Transparent
    val shadowColor = if (isDark) Color(0x5E090705) else Color(0x22443428)

    Box(
        modifier = modifier.rotate(tiltDeg),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            when (metric.species) {
                CoverLeafSpecies.GINKGO -> drawCrayonGinkgoLeaf(palette, outlineColor, rimColor, shadowColor, seed, isDark)
                CoverLeafSpecies.MAPLE -> drawCrayonMapleLeaf(palette, outlineColor, rimColor, shadowColor, seed, isDark)
                CoverLeafSpecies.OAK -> drawCrayonOakLeaf(palette, outlineColor, rimColor, shadowColor, seed, isDark)
                CoverLeafSpecies.LINDEN -> drawCrayonLindenLeaf(palette, outlineColor, rimColor, shadowColor, seed, isDark)
            }
        }

        val textOffsetY = when (metric.species) {
            CoverLeafSpecies.GINKGO -> (-5).dp
            CoverLeafSpecies.MAPLE -> (-1).dp
            CoverLeafSpecies.OAK -> 0.dp
            CoverLeafSpecies.LINDEN -> 1.dp
        }
        val textOffsetX = when (metric.species) {
            CoverLeafSpecies.OAK -> 2.dp
            CoverLeafSpecies.LINDEN -> (-2).dp
            else -> 0.dp
        }

        Column(
            modifier = Modifier
                .offset(x = textOffsetX, y = textOffsetY)
                .padding(horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = metric.value,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 14.5.sp,
                    lineHeight = 16.sp,
                ),
                color = palette.textInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = metric.label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 11.sp,
                ),
                color = palette.subInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ══════════════════════════════════════════════════════════
//  4 种真·蜡笔手绘植物落叶（银杏 / 枫叶 / 橡树叶 / 椴树叶）
// ══════════════════════════════════════════════════════════

private fun DrawScope.drawCrayonGinkgoLeaf(
    palette: LeafPalette,
    outlineColor: Color,
    rimColor: Color,
    shadowColor: Color,
    seed: Int,
    isDark: Boolean,
) {
    val sx = size.width / 140f
    val sy = size.height / 110f

    val blade = Path().apply {
        moveTo(70f * sx, 86f * sy)
        cubicTo(48f * sx, 83f * sy, 14f * sx, 68f * sy, 10f * sx, 44f * sy)
        cubicTo(7f * sx, 22f * sy, 34f * sx, 7f * sy, 58f * sx, 11f * sy)
        cubicTo(65f * sx, 12f * sy, 68f * sx, 18f * sy, 70f * sx, 23f * sy)
        cubicTo(72f * sx, 18f * sy, 75f * sx, 12f * sy, 82f * sx, 11f * sy)
        cubicTo(106f * sx, 7f * sy, 133f * sx, 22f * sy, 130f * sx, 44f * sy)
        cubicTo(126f * sx, 68f * sy, 92f * sx, 83f * sy, 70f * sx, 86f * sy)
        close()
    }
    val stem = Path().apply {
        moveTo(70f * sx, 84f * sy)
        quadraticTo(69f * sx, 93f * sy, 65f * sx, 100f * sy)
    }

    drawCrayonLeafComposite(
        blade = blade,
        stem = stem,
        palette = palette,
        outlineColor = outlineColor,
        rimColor = rimColor,
        shadowColor = shadowColor,
        haloCenter = Offset(70f * sx, 47f * sy),
        haloRadius = 36f * sx,
        sx = sx,
        seed = seed,
        hatchAngleDeg = -32f,
        isDark = isDark,
    ) {
        listOf(
            Offset(26f * sx, 38f * sy),
            Offset(44f * sx, 22f * sy),
            Offset(63f * sx, 26f * sy),
            Offset(77f * sx, 26f * sy),
            Offset(96f * sx, 22f * sy),
            Offset(114f * sx, 38f * sy),
        ).forEachIndexed { i, end ->
            val v = Path().apply {
                moveTo(70f * sx, 82f * sy)
                quadraticTo((70f * sx + end.x) * 0.5f, (82f * sy + end.y) * 0.54f, end.x, end.y)
            }
            drawPath(
                v.toCrayonJittered(4.5f * sx, 1.2f * sx, 0.08f / sx, seed + 30 + i, pinEnds = true),
                color = palette.vein,
                style = Stroke(width = 1.4f * sx, cap = StrokeCap.Round),
            )
        }
    }
}

private fun DrawScope.drawCrayonMapleLeaf(
    palette: LeafPalette,
    outlineColor: Color,
    rimColor: Color,
    shadowColor: Color,
    seed: Int,
    isDark: Boolean,
) {
    val sx = size.width / 140f
    val sy = size.height / 110f

    val blade = Path().apply {
        moveTo(70f * sx, 91f * sy)
        cubicTo(80f * sx, 92f * sy, 96f * sx, 94f * sy, 104f * sx, 84f * sy)
        cubicTo(107f * sx, 79f * sy, 101f * sx, 73f * sy, 108f * sx, 68f * sy)
        cubicTo(124f * sx, 64f * sy, 134f * sx, 51f * sy, 128f * sx, 40f * sy)
        cubicTo(123f * sx, 31f * sy, 108f * sx, 34f * sy, 99f * sx, 35f * sy)
        cubicTo(97f * sx, 20f * sy, 84f * sx, 6f * sy, 70f * sx, 6f * sy)
        cubicTo(56f * sx, 6f * sy, 43f * sx, 20f * sy, 41f * sx, 35f * sy)
        cubicTo(32f * sx, 34f * sy, 17f * sx, 31f * sy, 12f * sx, 40f * sy)
        cubicTo(6f * sx, 51f * sy, 16f * sx, 64f * sy, 32f * sx, 68f * sy)
        cubicTo(39f * sx, 73f * sy, 33f * sx, 79f * sy, 36f * sx, 84f * sy)
        cubicTo(44f * sx, 94f * sy, 60f * sx, 92f * sy, 70f * sx, 91f * sy)
        close()
    }
    val stem = Path().apply {
        moveTo(70f * sx, 90f * sy)
        quadraticTo(73f * sx, 98f * sy, 78f * sx, 103f * sy)
    }

    drawCrayonLeafComposite(
        blade = blade,
        stem = stem,
        palette = palette,
        outlineColor = outlineColor,
        rimColor = rimColor,
        shadowColor = shadowColor,
        haloCenter = Offset(70f * sx, 53f * sy),
        haloRadius = 34f * sx,
        sx = sx,
        seed = seed,
        hatchAngleDeg = 38f,
        isDark = isDark,
    ) {
        val origin = Offset(70f * sx, 84f * sy)
        listOf(
            Offset(70f * sx, 20f * sy),
            Offset(26f * sx, 46f * sy),
            Offset(114f * sx, 46f * sy),
            Offset(46f * sx, 78f * sy),
            Offset(94f * sx, 78f * sy),
        ).forEachIndexed { i, end ->
            val v = Path().apply {
                moveTo(origin.x, origin.y)
                lineTo(end.x, end.y)
            }
            drawPath(
                v.toCrayonJittered(4.5f * sx, 1.3f * sx, 0.08f / sx, seed + 40 + i, pinEnds = true),
                color = palette.vein,
                style = Stroke(width = 1.5f * sx, cap = StrokeCap.Round),
            )
        }
    }
}

private fun DrawScope.drawCrayonOakLeaf(
    palette: LeafPalette,
    outlineColor: Color,
    rimColor: Color,
    shadowColor: Color,
    seed: Int,
    isDark: Boolean,
) {
    val sx = size.width / 140f
    val sy = size.height / 110f

    val blade = Path().apply {
        moveTo(22f * sx, 57f * sy)
        cubicTo(22f * sx, 38f * sy, 36f * sx, 22f * sy, 50f * sx, 24f * sy)
        cubicTo(56f * sx, 25f * sy, 58f * sx, 16f * sy, 72f * sx, 14f * sy)
        cubicTo(86f * sx, 12f * sy, 92f * sx, 24f * sy, 99f * sx, 23f * sy)
        cubicTo(116f * sx, 21f * sy, 132f * sx, 38f * sy, 130f * sx, 55f * sy)
        cubicTo(131f * sx, 74f * sy, 114f * sx, 90f * sy, 98f * sx, 86f * sy)
        cubicTo(90f * sx, 84f * sy, 86f * sx, 96f * sy, 71f * sx, 95f * sy)
        cubicTo(57f * sx, 94f * sy, 55f * sx, 83f * sy, 46f * sx, 85f * sy)
        cubicTo(32f * sx, 87f * sy, 22f * sx, 73f * sy, 22f * sx, 57f * sy)
        close()
    }
    val stem = Path().apply {
        moveTo(23f * sx, 57f * sy)
        quadraticTo(14f * sx, 58f * sy, 9f * sx, 63f * sy)
    }

    drawCrayonLeafComposite(
        blade = blade,
        stem = stem,
        palette = palette,
        outlineColor = outlineColor,
        rimColor = rimColor,
        shadowColor = shadowColor,
        haloCenter = Offset(76f * sx, 55f * sy),
        haloRadius = 36f * sx,
        sx = sx,
        seed = seed,
        hatchAngleDeg = -44f,
        isDark = isDark,
    ) {
        val midrib = Path().apply {
            moveTo(25f * sx, 57f * sy)
            quadraticTo(74f * sx, 53f * sy, 118f * sx, 55f * sy)
        }
        drawPath(
            midrib.toCrayonJittered(4.5f * sx, 1.3f * sx, 0.08f / sx, seed + 51, pinEnds = true),
            color = palette.vein,
            style = Stroke(width = 1.7f * sx, cap = StrokeCap.Round),
        )
        listOf(
            Offset(48f * sx, 56f * sy) to Offset(45f * sx, 33f * sy),
            Offset(74f * sx, 54f * sy) to Offset(72f * sx, 25f * sy),
            Offset(98f * sx, 55f * sy) to Offset(104f * sx, 33f * sy),
            Offset(48f * sx, 56f * sy) to Offset(46f * sx, 78f * sy),
            Offset(74f * sx, 54f * sy) to Offset(72f * sx, 85f * sy),
            Offset(98f * sx, 55f * sy) to Offset(104f * sx, 77f * sy),
        ).forEachIndexed { i, (a, b) ->
            val v = Path().apply { moveTo(a.x, a.y); lineTo(b.x, b.y) }
            drawPath(
                v.toCrayonJittered(4f * sx, 1.1f * sx, 0.09f / sx, seed + 55 + i, pinEnds = true),
                color = palette.vein,
                style = Stroke(width = 1.35f * sx, cap = StrokeCap.Round),
            )
        }
    }
}

private fun DrawScope.drawCrayonLindenLeaf(
    palette: LeafPalette,
    outlineColor: Color,
    rimColor: Color,
    shadowColor: Color,
    seed: Int,
    isDark: Boolean,
) {
    val sx = size.width / 140f
    val sy = size.height / 110f

    val blade = Path().apply {
        moveTo(126f * sx, 46f * sy)
        cubicTo(116f * sx, 22f * sy, 86f * sx, 8f * sy, 56f * sx, 14f * sy)
        cubicTo(28f * sx, 20f * sy, 12f * sx, 39f * sy, 16f * sx, 62f * sy)
        cubicTo(20f * sx, 86f * sy, 48f * sx, 98f * sy, 78f * sx, 92f * sy)
        cubicTo(106f * sx, 86f * sy, 121f * sx, 66f * sy, 126f * sx, 46f * sy)
        close()
    }
    val stem = Path().apply {
        moveTo(19f * sx, 64f * sy)
        quadraticTo(11f * sx, 70f * sy, 8f * sx, 78f * sy)
    }

    drawCrayonLeafComposite(
        blade = blade,
        stem = stem,
        palette = palette,
        outlineColor = outlineColor,
        rimColor = rimColor,
        shadowColor = shadowColor,
        haloCenter = Offset(68f * sx, 55f * sy),
        haloRadius = 35f * sx,
        sx = sx,
        seed = seed,
        hatchAngleDeg = 30f,
        isDark = isDark,
    ) {
        val midrib = Path().apply {
            moveTo(22f * sx, 62f * sy)
            quadraticTo(70f * sx, 54f * sy, 116f * sx, 47f * sy)
        }
        drawPath(
            midrib.toCrayonJittered(4.5f * sx, 1.3f * sx, 0.08f / sx, seed + 61, pinEnds = true),
            color = palette.vein,
            style = Stroke(width = 1.65f * sx, cap = StrokeCap.Round),
        )
        listOf(
            Offset(46f * sx, 58f * sy) to Offset(49f * sx, 29f * sy),
            Offset(74f * sx, 54f * sy) to Offset(80f * sx, 27f * sy),
            Offset(48f * sx, 58f * sy) to Offset(53f * sx, 84f * sy),
            Offset(76f * sx, 53f * sy) to Offset(88f * sx, 77f * sy),
        ).forEachIndexed { i, (a, b) ->
            val v = Path().apply { moveTo(a.x, a.y); lineTo(b.x, b.y) }
            drawPath(
                v.toCrayonJittered(4f * sx, 1.1f * sx, 0.09f / sx, seed + 65 + i, pinEnds = true),
                color = palette.vein,
                style = Stroke(width = 1.3f * sx, cap = StrokeCap.Round),
            )
        }
    }
}

private fun DrawScope.drawCrayonLeafComposite(
    blade: Path,
    stem: Path,
    palette: LeafPalette,
    outlineColor: Color,
    rimColor: Color,
    shadowColor: Color,
    haloCenter: Offset,
    haloRadius: Float,
    sx: Float,
    seed: Int,
    hatchAngleDeg: Float,
    isDark: Boolean,
    drawVeins: DrawScope.() -> Unit,
) {
    val stepPx = 4.2f * sx
    val ampPx = 2.0f * sx
    val freq = 0.068f / sx
    val jitteredBlade = blade.toCrayonJittered(step = stepPx, amplitude = ampPx, frequency = freq, seed = seed)

    // 1. 柔和纸面投影
    translate(2.8f * sx, 3.8f * sx) {
        drawPath(jitteredBlade, color = shadowColor)
    }

    // 2. 手抖叶柄
    drawWaxCrayonStroke(
        source = stem,
        color = outlineColor,
        widthPx = 3.2f * sx,
        stepPx = 3.5f * sx,
        amplitudePx = 1.2f * sx,
        frequency = 0.09f / sx,
        seed = seed + 3,
        pinEnds = true,
    )

    // 3. 真·蜡笔排线涂色 + 糙纸颗粒
    drawWaxCrayonFill(
        jitteredPath = jitteredBlade,
        baseLight = palette.fillLight,
        baseDeep = palette.fillDeep,
        seed = seed + 11,
        angleDeg = hatchAngleDeg,
        strokeSpacingPx = 3.3f * sx,
        strokeWidthPx = 3.4f * sx,
        underwashAlpha = 0.42f,
        grainColor = if (isDark) Color(0x28FFF4DC) else Color(0x46FFFBF2),
        deepGrainColor = if (isDark) Color(0x32160F0A) else Color(0x28563A22),
    )

    // 4. 手绘抖动叶脉
    drawVeins()

    // 5. 中央极淡柔和纸晕，让数字清晰不与叶脉打架
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(palette.textHalo, palette.textHalo.copy(alpha = 0f)),
            center = haloCenter,
            radius = haloRadius,
        ),
        center = haloCenter,
        radius = haloRadius,
    )

    // 6. 双遍手抖蜡笔描边
    drawWaxCrayonStroke(
        source = blade,
        color = outlineColor,
        widthPx = 2.8f * sx,
        stepPx = stepPx,
        amplitudePx = ampPx,
        frequency = freq,
        seed = seed,
        rimColor = rimColor,
    )
}

private fun leafPaletteFor(species: CoverLeafSpecies, isDark: Boolean): LeafPalette = when (species) {
    CoverLeafSpecies.GINKGO -> if (isDark) {
        LeafPalette(
            fillLight = Color(0xFFD9AE54),
            fillDeep = Color(0xFFA27422),
            vein = Color(0x5A3F2908),
            textInk = Color(0xFFFFF8E8),
            subInk = Color(0xECFDEFD2),
            textHalo = Color(0x528E6318),
        )
    } else {
        LeafPalette(
            fillLight = Color(0xFFF9E18E),
            fillDeep = Color(0xFFE3AE42),
            vein = Color(0x54785212),
            textInk = Color(0xFF3E280A),
            subInk = Color(0xFF634315),
            textHalo = Color(0x6EFFF6D6),
        )
    }

    CoverLeafSpecies.MAPLE -> if (isDark) {
        LeafPalette(
            fillLight = Color(0xFFCF7454),
            fillDeep = Color(0xFF8F4127),
            vein = Color(0x583C1408),
            textInk = Color(0xFFFFF5EE),
            subInk = Color(0xECFDE7DA),
            textHalo = Color(0x52843820),
        )
    } else {
        LeafPalette(
            fillLight = Color(0xFFF8B290),
            fillDeep = Color(0xFFDD714B),
            vein = Color(0x56722812),
            textInk = Color(0xFF42170A),
            subInk = Color(0xFF662916),
            textHalo = Color(0x6EFFE8DA),
        )
    }

    CoverLeafSpecies.OAK -> if (isDark) {
        LeafPalette(
            fillLight = Color(0xFF89AC6B),
            fillDeep = Color(0xFF53703C),
            vein = Color(0x581E3012),
            textInk = Color(0xFFF6FCEB),
            subInk = Color(0xECE4F2D6),
            textHalo = Color(0x52486432),
        )
    } else {
        LeafPalette(
            fillLight = Color(0xFFCCE3AE),
            fillDeep = Color(0xFF8BB467),
            vein = Color(0x56344E1E),
            textInk = Color(0xFF1F3310),
            subInk = Color(0xFF355020),
            textHalo = Color(0x70EDF7DE),
        )
    }

    CoverLeafSpecies.LINDEN -> if (isDark) {
        LeafPalette(
            fillLight = Color(0xFF73A8A3),
            fillDeep = Color(0xFF406D68),
            vein = Color(0x5814302D),
            textInk = Color(0xFFF1FCF9),
            subInk = Color(0xECD8F2EE),
            textHalo = Color(0x5237625E),
        )
    } else {
        LeafPalette(
            fillLight = Color(0xFFBCE2DE),
            fillDeep = Color(0xFF75B0AA),
            vein = Color(0x56214C47),
            textInk = Color(0xFF143330),
            subInk = Color(0xFF264E4A),
            textHalo = Color(0x70E5F8F6),
        )
    }
}
