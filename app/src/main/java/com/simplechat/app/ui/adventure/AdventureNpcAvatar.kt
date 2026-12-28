package com.simplechat.app.ui.adventure

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.theme.LocalIsDarkTheme

private data class NpcPalette(val light: Color, val dark: Color)

private val npcPalettes = listOf(
    NpcPalette(Color(0xFFAEE2D4), Color(0xFF19544D)),
    NpcPalette(Color(0xFFFFCCAC), Color(0xFF783C22)),
    NpcPalette(Color(0xFFD9C9FA), Color(0xFF534080)),
    NpcPalette(Color(0xFFB9DDF8), Color(0xFF234F73)),
    NpcPalette(Color(0xFFF6C6D6), Color(0xFF7C314E)),
    NpcPalette(Color(0xFFE1E6AA), Color(0xFF4A551E)),
)

private fun npcPalette(index: Int) = npcPalettes[Math.floorMod(index, npcPalettes.size)]

private fun npcMonogram(name: String): String {
    val text = name.trim().ifEmpty { "?" }
    if (text.codePointCount(0, text.length) <= 3) return text
    val words = text.split(Regex("\\s+"))
    if (words.size > 1) {
        return buildString {
            appendCodePoint(words.first().codePointAt(0))
            appendCodePoint(words.last().codePointAt(0))
        }
    }
    return text.substring(0, text.offsetByCodePoints(0, 2))
}

@Composable
internal fun AdventureNpcAvatar(name: String, index: Int, size: Dp) {
    val palette = npcPalette(index)
    val dark = LocalIsDarkTheme.current
    val ink = if (dark) palette.light else palette.dark
    val initials = remember(name) { npcMonogram(name) }
    val scale = when (initials.codePointCount(0, initials.length)) {
        1 -> 0.5f
        2 -> 0.38f
        else -> 0.27f
    }
    // 圆章内的缩写按头像尺寸排版，旁边的完整姓名标签随系统字号缩放并由读屏朗读。
    val fontSize = with(LocalDensity.current) { (size * scale).toSp() }
    Box(
        modifier = Modifier
            .size(size)
            .clearAndSetSemantics {}
            .background(if (dark) palette.dark else palette.light, CircleShape)
            .drawBehind {
                val d = this.size.minDimension
                val grain = ink.copy(alpha = 0.13f)
                drawLine(grain, Offset(d * 0.22f, d * 0.24f), Offset(d * 0.62f, d * 0.22f), 1.dp.toPx())
                drawLine(grain, Offset(d * 0.4f, d * 0.78f), Offset(d * 0.78f, d * 0.76f), 1.dp.toPx())
            }
            .crayonBorder(CircleShape, color = ink.copy(alpha = 0.72f), width = 1.4.dp, seed = 31),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initials,
            color = ink,
            fontSize = fontSize,
            lineHeight = fontSize * 1.2f,
            letterSpacing = 0.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
internal fun AdventureNpcLabel(name: String, index: Int) {
    val palette = npcPalette(index)
    Text(
        text = name,
        color = if (LocalIsDarkTheme.current) palette.light else palette.dark,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
