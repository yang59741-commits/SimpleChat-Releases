package com.simplechat.app.zine

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
