package com.simplechat.app.zine

import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.theme.LocalIsDarkTheme

internal enum class CoverLeafSpecies { GINKGO, MAPLE, OAK, LINDEN }

internal data class CoverLeafMetric(
    val species: CoverLeafSpecies,
    val value: String,
    val label: String,
)

private data class ScatterSlot(
    val xFrac: Float,
    val yDp: Float,
    val tiltDeg: Float,
    val flipHorizontal: Boolean = false,
)

private data class LeafPalette(
    val fillLight: Color,
    val fillDeep: Color,
    val vein: Color,
    val textInk: Color,
    val subInk: Color,
    val textHalo: Color,
)

private data class ButterflyPalette(
    val wingLight: Color,
    val wingDeep: Color,
    val wingDot: Color,
    val ink: Color,
    val trail: Color,
)

/**
 * 周刊封面下半区：真·蜡笔手绘落叶数据贴片 + 散落叶间的迷你半翅小蝴蝶标签。
 *
 * - 紧凑体量，3 叶 / 4 叶与心情蝴蝶均在一屏内完整呈现，无需下滑；
 * - 无数据项自动隐藏（例如语音为 0m 时不放落叶）；
 * - 采用 `ZineCrayonArt` 倾斜干笔蜡笔排线、纸齿噪点与双遍手抖轮廓线，呈现真正蜡笔手绘质感。
 */
@Composable
internal fun ZineCoverBotanicalCollage(
    issueId: String,
    stats: ZineStats,
    moods: List<String>,
    onOpenPage: (Int) -> Unit = {},
    onOpenMemories: () -> Unit = { onOpenPage(2) },
    modifier: Modifier = Modifier,
) {
    val turnsLabel = stringResource(R.string.zine_stat_turns)
    val memLabel = stringResource(R.string.zine_stat_new_mem)
    val stampsLabel = zineLabel(R.string.zine_stat_stamps, R.string.zp_habit)
    val voiceLabel = stringResource(R.string.zine_stat_voice)

    val leaves = remember(stats, turnsLabel, memLabel, stampsLabel, voiceLabel) {
        buildList {
            if (stats.turns > 0) {
                add(CoverLeafMetric(CoverLeafSpecies.GINKGO, "${stats.turns}", turnsLabel))
            }
            if (stats.newMemories > 0) {
                add(CoverLeafMetric(CoverLeafSpecies.MAPLE, "+${stats.newMemories}", memLabel))
            }
            if (stats.medDone > 0) {
                add(CoverLeafMetric(CoverLeafSpecies.OAK, "${stats.medDone}/${stats.medTotal}", stampsLabel))
            }
            if (stats.voiceMinutes > 0) {
                add(CoverLeafMetric(CoverLeafSpecies.LINDEN, "${stats.voiceMinutes}m", voiceLabel))
            }
        }
    }
    val visibleMoods = remember(moods) {
        moods.map { it.trim() }.filter { it.isNotEmpty() }.take(4)
    }

    if (leaves.isEmpty() && visibleMoods.isEmpty()) return

    val isDark = LocalIsDarkTheme.current
    val seed = remember(issueId) { issueId.hashCode() and 0x7fffffff }

    val (leafSlots, butterflySlots, collageHeight) = remember(leaves.size, visibleMoods.size) {
        computeBotanicalLayout(leaves.size, visibleMoods.size)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(collageHeight),
    ) {
        val availW = maxWidth
        val leafWidthFrac = if (leaves.size >= 4) 0.305f else 0.32f
        val leafW = (availW * leafWidthFrac).coerceIn(88.dp, 106.dp)
        val leafH = leafW * 0.77f
        val maxLeafX = (availW - leafW).coerceAtLeast(0.dp)
        val maxFlyX = (availW - 92.dp).coerceAtLeast(0.dp)

        // 背景手抖风痕虚线 + 极淡蜡笔碎屑点缀
        Canvas(modifier = Modifier.fillMaxSize()) {
            val breezeColor = if (isDark) Color(0x2AE5D3B8) else Color(0x348C6D4F)
            val breezePath = Path().apply {
                moveTo(size.width * 0.06f, size.height * 0.50f)
                cubicTo(
                    size.width * 0.32f, size.height * 0.34f,
                    size.width * 0.65f, size.height * 0.64f,
                    size.width * 0.92f, size.height * 0.44f,
                )
            }
            drawPath(
                path = breezePath.toCrayonJittered(
                    step = 5.dp.toPx(),
                    amplitude = 1.4.dp.toPx(),
                    frequency = 0.03f,
                    seed = seed + 3,
                ),
                color = breezeColor,
                style = Stroke(
                    width = 1.15.dp.toPx(),
                    cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 6.dp.toPx())),
                ),
            )
            val speckColor = if (isDark) Color(0x3CD7BE9C) else Color(0x3A9C7754)
            listOf(
                Offset(0.38f, 0.20f) to 1.8f,
                Offset(0.62f, 0.46f) to 1.6f,
                Offset(0.14f, 0.86f) to 1.7f,
                Offset(0.84f, 0.80f) to 1.5f,
            ).forEach { (norm, r) ->
                drawCircle(
                    color = speckColor,
                    radius = r.dp.toPx(),
                    center = Offset(size.width * norm.x, size.height * norm.y),
                )
            }
        }

        // 第 1 层：小巧精悍的蜡笔手绘落叶（按品类使用不同树叶与随性角度）
        leaves.forEachIndexed { idx, metric ->
            val slot = leafSlots.getOrElse(idx) { ScatterSlot(0.25f, 10f + idx * 54f, -6f) }
            val jitterDeg = ((seed + idx * 17) % 5) - 2f
            val jitterY = (((seed + idx * 13) % 5) - 2).dp
            val xOffset = (maxLeafX * slot.xFrac).coerceIn(0.dp, maxLeafX)
            val yOffset = (slot.yDp.dp + jitterY).coerceAtLeast(1.dp)

            BotanicalStatLeaf(
                metric = metric,
                seed = seed + idx * 41 + 7,
                isDark = isDark,
                tiltDeg = slot.tiltDeg + jitterDeg,
                modifier = Modifier
                    .offset(x = xOffset, y = yOffset)
                    .size(width = leafW, height = leafH)
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .clickable {
                        when (metric.species) {
                            CoverLeafSpecies.GINKGO -> onOpenPage(2)
                            CoverLeafSpecies.MAPLE -> onOpenMemories()
                            CoverLeafSpecies.OAK -> onOpenPage(1)
                            CoverLeafSpecies.LINDEN -> onOpenPage(3)
                        }
                    },
            )
        }

        // 第 2 层：迷你半翅蜡笔小蝴蝶心情标签，轻盈散布在叶间留白处
        visibleMoods.forEachIndexed { idx, mood ->
            val slot = butterflySlots.getOrElse(idx) { ScatterSlot(0.45f, 14f + idx * 42f, 4f) }
            val jitterDeg = ((seed + idx * 23) % 7) - 3f
            val xOffset = (maxFlyX * slot.xFrac).coerceIn(0.dp, maxFlyX)
            val yOffset = slot.yDp.dp.coerceAtLeast(1.dp)

            BotanicalButterflyTag(
                mood = mood,
                paletteIndex = (seed + idx) % 4,
                seed = seed + idx * 59 + 19,
                isDark = isDark,
                tiltDeg = slot.tiltDeg + jitterDeg,
                wingOnRight = slot.flipHorizontal,
                modifier = Modifier.offset(x = xOffset, y = yOffset),
            )
        }
    }
}

private data class BotanicalLayoutPlan(
    val leaves: List<ScatterSlot>,
    val butterflies: List<ScatterSlot>,
    val height: Dp,
)

private fun computeBotanicalLayout(leafCount: Int, moodCount: Int): BotanicalLayoutPlan = when (leafCount) {
    0 -> BotanicalLayoutPlan(
        leaves = emptyList(),
        butterflies = listOf(
            ScatterSlot(0.06f, 8f, -6f, flipHorizontal = false),
            ScatterSlot(0.56f, 12f, 7f, flipHorizontal = true),
            ScatterSlot(0.26f, 48f, -4f, flipHorizontal = false),
            ScatterSlot(0.62f, 54f, 6f, flipHorizontal = true),
        ),
        height = if (moodCount <= 2) 52.dp else 90.dp,
    )
    1 -> BotanicalLayoutPlan(
        leaves = listOf(
            ScatterSlot(0.06f, 10f, -9f),
        ),
        butterflies = listOf(
            ScatterSlot(0.58f, 10f, 6f, flipHorizontal = true),
            ScatterSlot(0.52f, 56f, -6f, flipHorizontal = false),
            ScatterSlot(0.14f, 96f, 5f, flipHorizontal = false),
            ScatterSlot(0.62f, 98f, -7f, flipHorizontal = true),
        ),
        height = if (moodCount <= 2) 104.dp else 132.dp,
    )
    2 -> BotanicalLayoutPlan(
        leaves = listOf(
            ScatterSlot(0.03f, 6f, -10f),
            ScatterSlot(0.95f, 34f, 9f),
        ),
        butterflies = listOf(
            ScatterSlot(0.54f, 6f, 6f, flipHorizontal = true),
            ScatterSlot(0.08f, 94f, -7f, flipHorizontal = false),
            ScatterSlot(0.52f, 104f, 5f, flipHorizontal = true),
            ScatterSlot(0.84f, 118f, -5f, flipHorizontal = false),
        ),
        height = if (moodCount <= 2) 128.dp else 156.dp,
    )
    3 -> BotanicalLayoutPlan(
        // 3 叶小巧错落三角：无需下滑，一屏舒展呈现
        leaves = listOf(
            ScatterSlot(0.02f, 2f, -11f),
            ScatterSlot(0.98f, 16f, 10f),
            ScatterSlot(0.24f, 84f, -6f),
        ),
        butterflies = listOf(
            ScatterSlot(0.49f, 8f, 5f, flipHorizontal = true),
            ScatterSlot(0.76f, 94f, -7f, flipHorizontal = false),
            ScatterSlot(0.90f, 128f, 6f, flipHorizontal = true),
            ScatterSlot(0.04f, 164f, -5f, flipHorizontal = false),
        ),
        height = if (moodCount >= 4) 212.dp else 180.dp,
    )
    else -> BotanicalLayoutPlan(
        // 4 叶紧凑非对称错层：左右各 2 叶，中间留出微风走廊供小蝴蝶穿行，一屏完整可见
        leaves = listOf(
            ScatterSlot(0.00f, 2f, -10f),
            ScatterSlot(1.00f, 10f, 10f),
            ScatterSlot(0.04f, 96f, 6f),
            ScatterSlot(0.96f, 102f, -9f),
        ),
        butterflies = listOf(
            ScatterSlot(0.47f, 4f, 5f, flipHorizontal = true),
            ScatterSlot(0.50f, 62f, -6f, flipHorizontal = false),
            ScatterSlot(0.47f, 120f, 6f, flipHorizontal = true),
            ScatterSlot(0.52f, 174f, -5f, flipHorizontal = false),
        ),
        height = if (moodCount <= 3) 202.dp else 216.dp,
    )
}

@Composable
private fun BotanicalStatLeaf(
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

/**
 * 迷你半翅蜡笔小蝴蝶心情标签：体量轻巧、真蜡笔排线涂色 + 双遍手抖线稿。
 */
@Composable
private fun BotanicalButterflyTag(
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
