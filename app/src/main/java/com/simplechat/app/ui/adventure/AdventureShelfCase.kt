package com.simplechat.app.ui.adventure

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBlueprint
import com.simplechat.app.adventure.AdventureBookProgress
import com.simplechat.app.adventure.AdventureBookStatus
import com.simplechat.app.adventure.isYiHui
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.io.File
import kotlin.math.abs

internal const val BooksPerShelf = 4
private val BookHeights = intArrayOf(156, 146, 160, 152, 150, 145, 164, 138, 154, 149, 152)
private val BookmarkRed = Color(0xFFCF4B3C)

internal fun adventureShelfWall(dark: Boolean) = if (dark) Color(0xFF2A211A) else Color(0xFFEFE3CD)

/** 没读完的那本放在书柜上方，点一下回到上次的位置。 */
@Composable
internal fun AdventureResumeCard(
    book: AdventureBlueprint,
    coverFile: File?,
    lastNode: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .crayonPressable(
                shape = SketchShapes.Chip,
                background = colors.card,
                borderColor = colors.softLine,
                borderWidth = SoftLineWidth,
                shadowX = 2.dp,
                shadowY = 3.dp,
                onClick = onClick,
            )
            .padding(start = 8.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AdventureCoverPicture(book, coverFile, Modifier.size(88.dp, 54.dp).clip(RoundedCornerShape(10.dp)))
        Column(Modifier.weight(1f)) {
            Text(
                book.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (lastNode.isNullOrBlank()) stringResource(R.string.adventure_shelf_unfinished)
                else stringResource(R.string.adventure_shelf_bookmark_at, lastNode),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            stringResource(R.string.adventure_book_bookmark),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = colors.sayText,
        )
    }
}

@Composable
internal fun AdventureShelfTier(
    books: List<AdventureBlueprint>,
    firstIndex: Int,
    ornament: ShelfOrnamentKind,
    ornamentOnLeft: Boolean,
    progressFor: (String) -> AdventureBookProgress,
    isConversationPlaying: (String) -> Boolean,
    onBookClick: (AdventureBlueprint) -> Unit,
) {
    // 复用这一层的摆件位置，跟着《回忆》放，满排时也不用额外挤窄书脊。
    val capIndex = books.indexOfFirst { it.isYiHui && progressFor(it.id).isFullyCollected(it) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(186.dp).padding(start = 22.dp, end = 20.dp)
                .then(if (firstIndex == 0) Modifier.guideAnchor(GuideTarget.TripBooks) else Modifier),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            if (capIndex < 0 && ornamentOnLeft) AdventureShelfKnickKnack(ornament, Modifier.padding(end = 6.dp))
            books.forEachIndexed { index, book ->
                val progress = progressFor(book.id)
                val playing = progress.activeConversationId?.let(isConversationPlaying) == true
                val leaning = !ornamentOnLeft && index > 0 && index == books.lastIndex
                BookSpine(
                    book = book,
                    reading = progress.status(playing) == AdventureBookStatus.IN_PROGRESS,
                    finished = progress.unlockedEndingIds.isNotEmpty() ||
                        progress.status(playing) == AdventureBookStatus.COMPLETED,
                    allClear = progress.isFullyCollected(book),
                    leaning = leaning,
                    height = BookHeights[(firstIndex + index) % BookHeights.size],
                    onClick = { onBookClick(book) },
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (index == capIndex) YiHuiBottleCap()
            }
            if (capIndex < 0 && !ornamentOnLeft) AdventureShelfKnickKnack(ornament, Modifier.padding(start = 12.dp))
        }
        ShelfPlank()
    }
}

@Composable
private fun ShelfPlank() {
    val dark = LocalIsDarkTheme.current
    val top = if (dark) Color(0xFF6B4E34) else Color(0xFFC99A67)
    val front = if (dark) Color(0xFF523A25) else Color(0xFFAB7A4A)
    val line = if (dark) Color(0xFF9C7E5E) else Color(0xFF5B412A)
    Canvas(Modifier.fillMaxWidth().height(17.dp)) {
        val fold = size.height * 0.48f
        drawRect(top)
        drawRect(front, Offset(0f, fold), Size(size.width, size.height - fold))
        val stroke = 1.5.dp.toPx()
        for (y in floatArrayOf(stroke / 2, fold, size.height - stroke / 2)) {
            drawLine(line, Offset(0f, y), Offset(size.width, y), stroke)
        }
        val span = size.width - 60.dp.toPx()
        if (span > 0) for (i in 0 until 9) {
            val x = (i * 97 + 13).dp.toPx() % span
            val y = size.height * 0.62f + (i % 3) * 2.dp.toPx()
            drawLine(line.copy(alpha = 0.4f), Offset(x, y), Offset(x + (22 + i * 31 % 40).dp.toPx(), y), 1.dp.toPx())
        }
    }
}

/** 竖排书名切成一列或两列，两列时优先在「的、了」这类字后面换列。 */
internal fun spineColumns(title: String): List<List<String>> {
    val chars = buildList {
        var i = 0
        while (i < title.length) {
            val next = title.offsetByCodePoints(i, 1)
            add(title.substring(i, next))
            i = next
        }
    }
    if (chars.size <= 7) return listOf(chars)
    val half = (chars.size + 1) / 2
    val cut = (2 until chars.size - 1)
        .filter { chars[it - 1] in "的了日出开么着" && maxOf(it, chars.size - it) <= maxOf(8, half) }
        .minByOrNull { abs(it - half) } ?: half
    return listOf(chars.take(cut), chars.drop(cut))
}

@Composable
private fun BookSpine(
    book: AdventureBlueprint,
    reading: Boolean,
    finished: Boolean,
    allClear: Boolean,
    leaning: Boolean,
    height: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = LocalIsDarkTheme.current
    val base = Color(book.spineColorHex)
    val paper = if (dark) lerp(Color(0xFF211A15), base, 0.46f) else base
    val ink = if (dark) Color(0xFFF7ECD9) else Color(0xFF3A2D24)
    val edge = if (dark) Color(0xFFA08A72) else Color(0xFF4E3B2E)
    val shape = RoundedCornerShape(topStart = 6.dp, topEnd = 7.dp, bottomStart = 3.dp, bottomEnd = 3.dp)
    val columns = remember(book.title) { spineColumns(book.title) }
    val rows = columns.maxOf { it.size }.coerceAtLeast(1)
    // 书脊尺寸固定，字号跟着书脊走，书名再长也完整露出来。读屏念完整书名。
    val glyph = minOf(13.5f, (height - 52f) / rows)
    val density = LocalDensity.current
    val glyphSp = with(density) { glyph.dp.toSp() }
    val labelSp = with(density) { 11.5.dp.toSp() }
    val status = stringResource(
        when {
            reading -> R.string.adventure_shelf_unfinished
            allClear -> R.string.adventure_book_stamp_all
            finished -> R.string.adventure_book_stamp_clear
            else -> R.string.adventure_book_unplayed
        },
    )
    Box(
        modifier = modifier
            .padding(start = if (leaning) 7.dp else 0.dp)
            .width(if (columns.size > 1) 57.dp else 45.dp)
            .height(height.dp)
            .graphicsLayer {
                if (leaning) {
                    rotationZ = -5f
                    transformOrigin = TransformOrigin(0f, 1f)
                }
            }
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = book.title; stateDescription = status },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(paper, shape)
                .crayonBorder(shape, color = edge, width = 1.6.dp, seed = Math.floorMod(book.id.hashCode(), 97))
                .clearAndSetSemantics {}
                .padding(top = 7.dp, bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Canvas(Modifier.fillMaxWidth().height(5.dp).padding(horizontal = 3.dp)) {
                val thin = 1.2.dp.toPx()
                drawLine(ink.copy(alpha = 0.35f), Offset(0f, 0f), Offset(size.width, 0f), thin)
                drawLine(ink.copy(alpha = 0.35f), Offset(0f, size.height), Offset(size.width, size.height), thin)
            }
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                // 竖排从右往左读，第二列放左边。
                columns.asReversed().forEach { column ->
                    Text(
                        text = column.joinToString("\n"),
                        fontSize = glyphSp,
                        lineHeight = glyphSp * 1.06f,
                        fontWeight = FontWeight.Bold,
                        color = ink,
                        textAlign = TextAlign.Center,
                        softWrap = false,
                    )
                }
            }
            Text(
                text = book.genreLabel.take(3),
                fontSize = labelSp,
                lineHeight = labelSp * 1.4f,
                color = Color(0xFF5B4535),
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .background(if (dark) Color(0xFFE2D5BD) else Color(0xFFFFF9EA), RoundedCornerShape(3.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
        if (reading) {
            Canvas(
                Modifier.align(Alignment.TopEnd).offset(x = (-8).dp, y = (-9).dp).size(11.dp, 36.dp),
            ) {
                drawPath(
                    Path().apply {
                        lineTo(size.width, 0f)
                        lineTo(size.width, size.height)
                        lineTo(size.width / 2, size.height * 0.78f)
                        lineTo(0f, size.height)
                        close()
                    },
                    BookmarkRed,
                )
            }
        }
        if (finished) {
            val red = Color(0xFFB3401C)
            Box(
                modifier = Modifier
                    .align(if (reading) Alignment.TopStart else Alignment.TopEnd)
                    .offset(x = if (reading) (-6).dp else 6.dp, y = (-9).dp)
                    .size(23.dp)
                    .rotate(-14f)
                    .background(Color(0xFFFFF4E3), CircleShape)
                    .crayonBorder(CircleShape, color = red, width = 1.6.dp, seed = 5, wobble = 0.4f)
                    .clearAndSetSemantics {},
                contentAlignment = Alignment.Center,
            ) {
                val sealSp = with(density) { 12.dp.toSp() }
                Text(
                    if (allClear) "★" else "完",
                    fontSize = sealSp, lineHeight = sealSp, fontWeight = FontWeight.Bold, color = red,
                )
            }
        }
    }
}
