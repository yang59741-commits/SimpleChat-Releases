package com.simplechat.app.medication

import androidx.compose.foundation.background
import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.dashedBorder
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.SimpleChatTheme
import kotlin.random.Random

/** Translucent paper and wax marks are drawn independently of the private image beneath them. */
@Composable
internal fun RewardSeal(
    milestone: Int?,
    hint: String,
    progress: () -> Float,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val theme = MaterialTheme.colorScheme
    Box(
        modifier = modifier.drawWithCache {
            val sx = size.width / 320f
            val sy = size.height / 400f
            val seam = listOf(
                Offset(0f, 215f), Offset(19f, 209f), Offset(36f, 224f), Offset(57f, 219f),
                Offset(72f, 230f), Offset(96f, 222f), Offset(113f, 244f), Offset(136f, 238f),
                Offset(155f, 249f), Offset(177f, 242f), Offset(193f, 255f), Offset(216f, 250f),
                Offset(236f, 267f), Offset(257f, 260f), Offset(277f, 274f), Offset(299f, 267f),
                Offset(320f, 278f),
            )
            val top = paperHalf(seam, bottom = false)
            val bottom = paperHalf(seam, bottom = true)
            val tear = Path().apply {
                moveTo(seam.first().x, seam.first().y)
                for (point in seam.drop(1)) lineTo(point.x, point.y)
            }
            val ink = colors.crayonLine
            val gold = colors.warning
            val accent = theme.primary
            val paper = colors.pageBackground.copy(alpha = 0.77f)
            val grain = Random(71).let { random ->
                List(360) { Offset(random.nextFloat() * 320f, random.nextFloat() * 400f) }
            }
            val stars = listOf(Offset(25f, 170f), Offset(281f, 94f), Offset(272f, 341f), Offset(57f, 327f))
            val starPaths = stars.map { waxStar(it, 7f) }
            val crown = Path().apply {
                moveTo(220f, 72f)
                lineTo(216f, 46f)
                lineTo(231f, 57f)
                lineTo(242f, 41f)
                lineTo(252f, 58f)
                lineTo(267f, 46f)
                lineTo(263f, 72f)
                close()
            }
            val moon = Path().apply {
                moveTo(53f, 63f)
                cubicTo(28f, 65f, 29f, 105f, 59f, 98f)
                cubicTo(46f, 90f, 42f, 76f, 53f, 63f)
                close()
            }
            val cord = Path().apply {
                moveTo(8f, 28f)
                quadraticTo(146f, 61f, 312f, 25f)
            }
            val wave = Path().apply {
                moveTo(27f, 352f)
                quadraticTo(41f, 341f, 53f, 352f)
                quadraticTo(66f, 363f, 80f, 349f)
                quadraticTo(91f, 337f, 107f, 349f)
            }
            val pennants = List(8) { index ->
                pennant(27f + 37f * index, 31f + 14f * (1f - kotlin.math.abs(index - 3.5f) / 3.5f))
            }
            val sparkPaths = seam.filterIndexed { i, _ -> i % 3 == 1 }.map { waxStar(it, 7f) }
            val dashed = Stroke(2f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 5f)))
            val wax = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            onDrawBehind {
                val step = progress()
                if (step >= 1f) return@onDrawBehind
                scale(sx, sy, Offset.Zero) {
                    for (side in 0..1) {
                        val direction = if (side == 0) -1f else 1f
                        val fade = 1f - step
                        translate(direction * 320f * step, direction * 109f * step) {
                            rotate(direction * 13f * step, if (side == 0) Offset(54f, 80f) else Offset(267f, 322f)) {
                                clipPath(if (side == 0) top else bottom) {
                                    drawRect(paper.copy(alpha = paper.alpha * fade), size = Size(320f, 400f))
                                    drawPoints(grain, PointMode.Points, ink.copy(alpha = 0.12f * fade), 1.4f, StrokeCap.Round)
                                    for (star in starPaths) drawPath(star, gold.copy(alpha = 0.64f * fade), style = wax)
                                    if (milestone != null) {
                                        drawPath(cord, ink.copy(alpha = 0.53f * fade), style = wax)
                                        pennants.forEachIndexed { index, pennant ->
                                            drawPath(pennant, (if (index % 2 == 0) accent else gold).copy(alpha = 0.70f * fade))
                                        }
                                        drawPath(crown, gold.copy(alpha = 0.3f * fade))
                                        drawPath(crown, gold.copy(alpha = 0.9f * fade), style = wax)
                                        drawLine(gold.copy(alpha = 0.8f * fade), Offset(221f, 77f), Offset(262f, 78f), 2f, StrokeCap.Round)
                                        drawPath(wave, accent.copy(alpha = 0.65f * fade), style = dashed)
                                    } else {
                                        drawPath(moon, gold.copy(alpha = 0.4f * fade))
                                        drawPath(moon, gold.copy(alpha = 0.87f * fade), style = wax)
                                        drawPath(wave, ink.copy(alpha = 0.48f * fade), style = dashed)
                                    }
                                }
                            }
                        }
                    }
                    val seamAlpha = (1f - step * 4f).coerceAtLeast(0f)
                    if (seamAlpha > 0f) {
                        drawPath(tear, ink.copy(alpha = 0.73f * seamAlpha), style = dashed)
                        val tape = Offset(117f, 223f)
                        rotate(11f, Offset(160f, 235f)) {
                            drawRoundRect(
                                color = colors.fieldBackground.copy(alpha = 0.90f * seamAlpha),
                                topLeft = tape,
                                size = Size(86f, 24f),
                                cornerRadius = CornerRadius(5f),
                            )
                            for (mark in 0..7) {
                                val x = tape.x + 7f + 9.5f * mark
                                drawLine(accent.copy(alpha = 0.27f * seamAlpha), Offset(x, 225f), Offset(x + 5f, 245f), 2f)
                            }
                        }
                    }
                    val sparkAlpha = (1f - kotlin.math.abs(step - 0.30f) * 2.2f).coerceIn(0f, 1f) *
                        (step * 5f).coerceAtMost(1f)
                    if (sparkAlpha > 0f) for (spark in sparkPaths) {
                        drawPath(spark, gold.copy(alpha = sparkAlpha))
                    }
                }
            }
        },
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 292.dp)
                .fillMaxWidth(0.86f)
                .offset(y = (-24).dp)
                .graphicsLayer {
                    alpha = (1f - progress() * 4f).coerceAtLeast(0f)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .background(colors.card.copy(alpha = 0.89f), SketchShapes.CardNeat)
                .dashedBorder(SketchShapes.CardNeat, theme.primary.copy(alpha = 0.64f), width = 1.4.dp)
                .padding(horizontal = 10.dp, vertical = 9.dp)
                .align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.background(colors.capsuleSelected, SketchShapes.Chip).padding(horizontal = 8.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(AppIcons.Award, null, modifier = Modifier.size(13.dp), tint = theme.onSurface)
                Text(
                    text = milestone?.let { stringResource(R.string.med_reward_milestone, it) }
                        ?: stringResource(R.string.v3_med_reward_seal),
                    style = MaterialTheme.typography.labelSmall,
                    color = theme.onSurface,
                    textAlign = TextAlign.Center,
                )
            }
            Text(
                text = milestone?.let { stringResource(R.string.med_reward_ready_milestone, it) }
                    ?: stringResource(R.string.v3_med_reward_ready),
                style = MaterialTheme.typography.titleSmall,
                color = theme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = colors.actionText,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private fun paperHalf(seam: List<Offset>, bottom: Boolean): Path = Path().apply {
    val edge = if (bottom) 400f else 0f
    moveTo(0f, edge)
    lineTo(320f, edge)
    for (point in seam.asReversed()) lineTo(point.x, point.y)
    close()
}

private fun pennant(x: Float, y: Float): Path = Path().apply {
    moveTo(x, y)
    lineTo(x + 23f, y + 1f)
    lineTo(x + 11f, y + 19f)
    close()
}

private fun waxStar(center: Offset, radius: Float): Path = Path().apply {
    val (x, y) = center
    moveTo(x, y - radius)
    lineTo(x + radius * 0.28f, y - radius * 0.28f)
    lineTo(x + radius, y)
    lineTo(x + radius * 0.28f, y + radius * 0.28f)
    lineTo(x, y + radius)
    lineTo(x - radius * 0.28f, y + radius * 0.28f)
    lineTo(x - radius, y)
    lineTo(x - radius * 0.28f, y - radius * 0.28f)
    close()
}

@Preview(name = "Normal reward wrap", widthDp = 360)
@Preview(name = "Normal reward wrap at night", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun NormalRewardSealPreview() = RewardSealPreview(milestone = null)

@Preview(name = "Milestone reward wrap", widthDp = 360)
@Preview(name = "Milestone reward wrap at night", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun MilestoneRewardSealPreview() = RewardSealPreview(milestone = 7)

@Composable
private fun RewardSealPreview(milestone: Int?) {
    SimpleChatTheme {
        Box(
            Modifier.fillMaxWidth().paper().padding(18.dp).aspectRatio(4f / 5f)
                .clip(SketchShapes.CardNeat).paper(LocalChatColors.current.fieldBackground),
        ) {
            RewardSeal(
                milestone = milestone,
                hint = stringResource(R.string.v3_med_reward_tear_hint),
                progress = { 0f },
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}
