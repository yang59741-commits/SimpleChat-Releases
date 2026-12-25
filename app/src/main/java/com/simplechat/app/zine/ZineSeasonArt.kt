package com.simplechat.app.zine

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.WenKai

/** Use the closing Sunday, as the compiler does for seasonal stamps. */
@Composable
internal fun ZineSeasonArt(weekEndIso: String, modifier: Modifier = Modifier) {
    val month = weekEndIso.split('-').getOrNull(1)?.toIntOrNull() ?: return
    val dark = LocalIsDarkTheme.current
    val blue = if (dark) Color(0xFFA3D9E9) else Color(0xFF4787A3)
    val gold = Color(0xFFE9AF47)
    Canvas(modifier.size(34.dp)) {
        val u = size.width / 34f
        fun pt(x: Int, y: Int) = Offset(x * u, y * u)
        when (ZineSeasonAnimal.ofMonth(month)) {
            ZineSeasonAnimal.DOG -> {
                repeat(5) { petal ->
                    rotate(petal * 72f + 8f) {
                        drawOval(Color(0xFFE698A1), pt(12, 3), Size(10 * u, 14 * u))
                    }
                }
                drawCircle(gold, 3 * u)
                drawCircle(Color(0xFF91A872), 2 * u, pt(29, 27))
            }
            ZineSeasonAnimal.TIGER -> {
                drawCircle(gold, 7 * u, pt(19, 12))
                repeat(2) { row ->
                    val y = (21 + row * 5) * u
                    val wave = Path().apply {
                        moveTo(2 * u, y)
                        cubicTo(8 * u, y - 7 * u, 20 * u, y + 7 * u, 31 * u, y)
                    }
                    drawPath(wave, blue, style = Stroke(2 * u, cap = StrokeCap.Round))
                }
            }
            ZineSeasonAnimal.BEAR -> {
                rotate(34f) {
                    val leaf = Path().apply {
                        moveTo(17 * u, 2 * u)
                        cubicTo(4 * u, 14 * u, 7 * u, 22 * u, 17 * u, 27 * u)
                        cubicTo(28 * u, 23 * u, 29 * u, 13 * u, 17 * u, 2 * u)
                    }
                    drawPath(leaf, Color(0xFFD97643))
                    drawLine(gold, pt(17, 10), pt(17, 32), 2 * u, StrokeCap.Round)
                    drawLine(gold, pt(17, 20), pt(23, 15), 1.5f * u, StrokeCap.Round)
                }
            }
            ZineSeasonAnimal.WOLF -> {
                repeat(6) { spoke ->
                    rotate(spoke * 60f + 10f) {
                        drawLine(blue, center, pt(17, 3), 1.8f * u, StrokeCap.Round)
                        drawLine(blue, pt(17, 10), pt(13, 6), 1.5f * u, StrokeCap.Round)
                        drawLine(blue, pt(17, 10), pt(21, 6), 1.5f * u, StrokeCap.Round)
                    }
                }
                drawCircle(gold, 2.5f * u)
            }
        }
    }
}

@Composable
internal fun ZineExcerptNote(excerpt: ZineExcerpt, index: Int, onChat: ((String, String) -> Unit)?) {
    val paper = when (excerpt.color) {
        1 -> Color(0xFFF9DCD9)
        2 -> Color(0xFFDCEEF7)
        3 -> Color(0xFFE0EED5)
        else -> Color(0xFFFAEDC0)
    }
    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(
            Modifier.fillMaxWidth().background(paper, RoundedCornerShape(4.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            JournalStickerText(excerpt.text, color = Color(0xFF463830),
                style = LocalTextStyle.current.copy(fontFamily = WenKai, fontSize = 17.sp, lineHeight = 26.sp))
            if (excerpt.note.isNotBlank()) {
                JournalStickerText(excerpt.note, color = Color(0xFF40627A),
                    style = LocalTextStyle.current.copy(fontFamily = WenKai, fontSize = 15.sp, lineHeight = 23.sp))
            }
            JournalExcerptSource(excerpt.source, Color(0xFF463830), onChat)
        }
        Box(
            Modifier.align(Alignment.TopCenter).offset(y = (-6).dp).rotate(if (index % 2 == 0) -4f else 4f)
                .size(62.dp, 13.dp).background(Color(0xC5E5CEA5)),
        )
    }
}
