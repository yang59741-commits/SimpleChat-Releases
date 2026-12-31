package com.simplechat.app.ui.adventure

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.ui.chat.AdventureHoney
import com.simplechat.app.ui.chat.AdventureInk
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.translucentPaper
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun AdventureChoiceBoard(
    title: String,
    options: List<String>,
    enabled: Boolean,
    onChoose: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = LocalIsDarkTheme.current
    val ink = if (dark) Color(0xFFFFEBD0) else Color(0xFF3D2715)
    val edge = if (dark) Color(0xFFA5835A) else Color(0xFF6B4B2A)
    val wood = if (dark) Color(0xFF493521) else Color(0xFFE8C695)
    val paper = if (dark) Color(0xFF30271F) else Color(0xFFFFF9EA)
    val accent = if (dark) AdventureHoney else AdventureInk

    Column(
        modifier = modifier.guideAnchor(GuideTarget.YiHuiChoices)
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .translucentPaper(SketchShapes.CardNeat, wood.copy(alpha = 0.9f))
            .crayonBorder(SketchShapes.CardNeat, edge, width = 1.8.dp, seed = 53)
            .clip(SketchShapes.CardNeat)
            .verticalScroll(rememberScrollState())
            .padding(start = 10.dp, end = 10.dp, top = 7.dp, bottom = 11.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ShootingBottleCap(accent)
            Text(
                text = title,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 16.sp, lineHeight = 23.sp),
                fontWeight = FontWeight.Bold,
                color = ink,
            )
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEachIndexed { index, option ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (enabled) 1f else 0.64f)
                        .background(paper, SketchShapes.Small)
                        .crayonBorder(
                            SketchShapes.Small,
                            color = edge.copy(alpha = 0.65f),
                            width = 1.dp,
                            seed = 71 + index,
                        )
                        .clip(SketchShapes.Small)
                        .clickable(enabled = enabled, role = Role.Button) { onChoose(index) }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = option,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 22.sp),
                        color = ink,
                    )
                    Icon(
                        imageVector = AppIcons.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(19.dp),
                        tint = accent,
                    )
                }
            }
        }
    }
}

/** 瓶盖上的星星拖出两笔流星尾迹。 */
@Composable
private fun ShootingBottleCap(trail: Color) {
    Box(Modifier.size(width = 38.dp, height = 26.dp), contentAlignment = Alignment.CenterEnd) {
        Canvas(Modifier.matchParentSize()) {
            val r = size.height / 2f
            val x = size.width - r
            val stroke = 1.4.dp.toPx()
            drawLine(trail, Offset(0f, r * 0.36f), Offset(x, r), stroke, StrokeCap.Round)
            drawLine(trail, Offset(r * 0.34f, r), Offset(x, r * 1.33f), stroke, StrokeCap.Round)
            val cap = Path().apply {
                for (i in 0 until 24) {
                    val angle = i * PI / 12
                    val radius = r * if (i % 2 == 0) 0.92f else 0.78f
                    val px = x + radius * cos(angle).toFloat()
                    val py = r + radius * sin(angle).toFloat()
                    if (i == 0) moveTo(px, py) else lineTo(px, py)
                }
                close()
            }
            drawPath(cap, AdventureHoney)
            drawPath(cap, AdventureInk, style = Stroke(stroke, join = StrokeJoin.Round))
        }
        Icon(AppIcons.StarFilled, null, Modifier.padding(end = 6.dp).size(14.dp), tint = AdventureInk)
    }
}
