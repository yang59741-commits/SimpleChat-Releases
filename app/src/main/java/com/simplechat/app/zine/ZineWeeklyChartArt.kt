package com.simplechat.app.zine

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.WenKai

@Composable
internal fun ZineWeeklyBars(
    chart: ZineChartSeries,
    caption: String,
    paired: Boolean,
    right: Boolean,
    modifier: Modifier = Modifier,
) {
    val dark = LocalIsDarkTheme.current
    val outline = LocalChatColors.current.crayonLine
    val ink = MaterialTheme.colorScheme.onSurface
    val paper = if (dark) Color(0xFF392F28) else Color(0xFFFFFAE9)
    val rule = if (dark) Color(0x357FADAD) else Color(0x3059949D)
    val accent = if (dark) Color(0xFFFFBA91) else Color(0xFFA14727)
    val tape = if (right) Color(0xE4B6DACE) else Color(0xEAF5CF91)
    val weekdays = stringArrayResource(R.array.zine_chart_weekdays)
    val labels = if (paired) stringArrayResource(R.array.sample_zine_days) else weekdays
    val peak = chart.days.max()
    val reading = chart.days.mapIndexed { i, value -> "${weekdays[i]} ${chart.caption(value)}" }.joinToString("，")
    BoxWithConstraints(modifier.fillMaxHeight().clearAndSetSemantics { contentDescription = "$caption，$reading" }) {
        val compact = maxHeight < 118.dp
        val pawSize = if (compact) 0.dp else if (paired) 17.dp else 22.dp
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = if (paired) 11.dp else 6.dp, bottom = 3.dp)
                .hardShadow(SketchShapes.Small, Color.Black.copy(alpha = .12f), 1.5.dp, 2.dp)
                .crayonBorder(SketchShapes.Small, outline.copy(alpha = .75f), 1.15.dp, seed = if (right) 74 else 37)
                .clip(SketchShapes.Small)
                .paper(paper)
                .drawBehind {
                    val pitch = 11.dp.toPx()
                    var pos = pitch
                    while (pos < size.maxDimension) {
                        drawLine(rule, Offset(pos, 0f), Offset(pos, size.height), .55.dp.toPx())
                        drawLine(rule, Offset(0f, pos), Offset(size.width, pos), .55.dp.toPx())
                        pos += pitch
                    }
                }
                .padding(horizontal = if (paired) 7.dp else 10.dp)
                .padding(top = if (paired) 14.dp else 8.dp, bottom = if (compact) 3.dp else 7.dp),
        ) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                ZineCrayonCanvas(Modifier.matchParentSize()) {
                    drawWeeklyBars(chart.days, peak, pawSize.toPx(), right, dark, ink)
                }
                if (!compact && peak > 0.0) {
                    Row(Modifier.fillMaxWidth()) {
                        chart.days.forEach { value ->
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                if (value == peak) {
                                    Image(
                                        painterResource(if (dark) R.drawable.stamp_alie_paw_bright else R.drawable.stamp_alie_paw),
                                        contentDescription = null,
                                        modifier = Modifier.size(pawSize).rotate(-12f),
                                        colorFilter = ColorFilter.tint(accent),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
                labels.forEachIndexed { index, label ->
                    val top = peak > 0.0 && chart.days[index] == peak
                    BasicText(
                        text = label,
                        modifier = Modifier.weight(1f).padding(horizontal = 1.dp),
                        style = TextStyle(
                            fontFamily = WenKai,
                            fontWeight = if (top) FontWeight.Bold else FontWeight.Normal,
                            textAlign = TextAlign.Center,
                            color = if (top) accent else ink,
                        ),
                        autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 12.sp),
                        maxLines = 1,
                    )
                }
            }
        }
        if (paired) {
            Box(Modifier.align(Alignment.TopCenter).rotate(if (right) 2f else -2f)) {
                PaperTape(tape, Modifier.matchParentSize())
                BasicText(
                    text = caption,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                    style = TextStyle(fontFamily = WenKai, fontWeight = FontWeight.Bold, color = Color(0xFF47342C)),
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 13.sp),
                )
            }
        } else {
            PaperTape(tape, Modifier.align(Alignment.TopCenter).rotate(-3f).size(58.dp, 12.dp))
        }
    }
}

private fun DrawScope.drawWeeklyBars(
    values: List<Double>,
    peak: Double,
    paw: Float,
    right: Boolean,
    dark: Boolean,
    ink: Color,
) {
    val step = size.width / values.size
    val half = minOf(step * .32f, 18.dp.toPx())
    val base = size.height - 2.dp.toPx()
    val height = (base - paw - 4.dp.toPx()).coerceAtLeast(0f)
    val color = if (right) Color(0xFF72B393) else Color(0xFF71ABCA)
    val highlight = Color(0xFFEE8855)
    val edge = if (dark) Color(0xFFFFE4C0) else Color(0xFF594739)
    crayonLayer(CrayonTooth.Heavy.onPaper(dark), grainAngle = -26f) {
        values.forEachIndexed { i, value ->
            if (value <= 0.0) return@forEachIndexed
            val cx = step * (i + .5f)
            val top = base - height * (value / peak).toFloat()
            val seed = 319 + 47 * i
            val shape = Path().apply {
                addRoundRect(RoundRect(cx - half, top, cx + half, base, CornerRadius(minOf(half * .35f, (base - top) / 2))))
            }
            val tint = if (value == peak) highlight else color
            drawPath(shape, tint.copy(alpha = .36f))
            crayonScribbleFill(
                shape, tint, -26f, 1.4.dp.toPx(), 2.1.dp.toPx(), seed,
                extend = .55.dp.toPx(), passAlphaMin = .60f, passAlphaMax = .98f,
            )
            crayonClosedOutline(shape, 1.dp.toPx(), edge.copy(alpha = .84f), seed, wobble = .32.dp.toPx())
        }
    }
    crayonStroke(Path().apply { moveTo(0f, base); lineTo(size.width, base) }, 1.2.dp.toPx(), ink, 730)
}
