package com.simplechat.app.zine

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteRules
import com.simplechat.app.notes.StickyNoteStatus
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.time.ZoneId
import kotlin.math.roundToInt

internal val JournalItemSpacing = 12.dp
internal const val JournalStickyPreviewCount = 4

// 展开时首屏四张保留原位，其余分组由手账已有的 LazyColumn 按需加载。
internal fun LazyListScope.journalStickyWall(
    notes: List<StickyNote>,
    expanded: Boolean,
    privateCheckIns: Boolean,
    zone: ZoneId,
) {
    val visible = if (expanded) notes else notes.take(JournalStickyPreviewCount)
    val groups = visible.chunked(JournalStickyPreviewCount)
    items(
        count = groups.size,
        key = { "sticky-wall-" + groups[it].first().id },
        contentType = { "sticky-wall" },
    ) { index ->
        val group = groups[index]
        Layout(
            modifier = Modifier.fillMaxWidth().wallPaper(index == 0, index == groups.lastIndex),
            content = {
                group.forEach { note ->
                    key(note.id) { WallNote(note, privateCheckIns, zone) }
                }
            },
        ) { children, constraints ->
            val papers = ArrayList<Placeable>(children.size)
            val slots = layoutJournalStickies(constraints.maxWidth, density, fontScale, group) { i, width ->
                val paper = children[i].measure(Constraints.fixedWidth(width))
                papers.add(paper)
                paper.height
            }
            val height = slots.maxOf { it.y + it.height } + 14.dp.roundToPx()
            layout(constraints.maxWidth, height) {
                papers.forEachIndexed { i, paper ->
                    val slot = slots[i]
                    paper.placeRelativeWithLayer(slot.x, slot.y) { rotationZ = slot.tilt }
                }
            }
        }
    }
}

internal data class JournalStickySlot(val x: Int, val y: Int, val width: Int, val height: Int, val tilt: Float)

internal fun layoutJournalStickies(
    widthPx: Int,
    density: Float,
    fontScale: Float,
    notes: List<StickyNote>,
    measureHeight: (index: Int, width: Int) -> Int,
): List<JournalStickySlot> {
    fun px(dp: Int) = (dp * density).roundToInt()
    val lanes = if (notes.size > 1 && widthPx >= px(292) * fontScale.coerceAtLeast(1f)) 2 else 1
    val nextY = IntArray(lanes) { px(if (it == 0) 12 else 30) }
    return notes.mapIndexed { index, note ->
        val seed = note.tiltSeed.takeUnless { it == 0 } ?: StickyNoteRules.defaultTiltSeed(note.id)
        val wide = lanes == 1 || note.content.length > 96
        val lane = if (wide || nextY[0] <= nextY[1]) 0 else 1
        val available = if (wide) widthPx else widthPx / lanes
        val margin = minOf(px(10), available / 5)
        val slack = if (wide) minOf(available / 6, px(54)) else px(Math.floorMod(seed, 7))
        val width = (available - 2 * margin - slack).coerceAtLeast(0)
        val x = lane * available + margin + if (index % 2 == 0) slack / 5 else slack * 4 / 5
        val y = (if (wide) nextY.max() else nextY[lane]) + px(Math.floorMod(seed, 6))
        val height = measureHeight(index, width)
        // 限制转角在纸张四周产生的位移，长正文和大字号不会侵入旁边的便签。
        val limit = 500f * density / maxOf(1, width, height)
        val tilt = minOf(limit, 1.2f + Math.floorMod(seed, 5) * 0.3f) * if (index % 2 == 0) -1f else 1f
        val bottom = y + height + px(14)
        if (wide) {
            nextY[0] = bottom
            if (lanes == 2) nextY[1] = bottom + px(16)
        } else {
            nextY[lane] = bottom
        }
        JournalStickySlot(x, y, width, height, tilt)
    }
}

@Composable
private fun Modifier.wallPaper(first: Boolean, last: Boolean): Modifier {
    val dark = LocalIsDarkTheme.current
    val wall = if (dark) Color(0xFF302A25) else Color(0xFFF0E2CD)
    val grain = if (dark) Color(0x35F4CF95) else Color(0x3084572A)
    return drawBehind {
        // 上下各延伸半个手账条目间隔，让连续的分组共用同一块墙面。
        val gap = JournalItemSpacing.toPx() / 2f
        val y = if (first) 0f else -gap
        val end = size.height + if (last) 0f else gap
        val corner = 12.dp.toPx()
        drawRoundRect(wall, Offset(0f, y), Size(size.width, end - y), CornerRadius(corner))
        if (!first) drawRect(wall, Offset(0f, y), Size(size.width, corner))
        if (!last) drawRect(wall, Offset(0f, end - corner), Size(size.width, corner))
        val step = 14.dp.toPx()
        var row = step / 2
        while (row < size.height) {
            drawCircle(grain, 0.85.dp.toPx(), Offset(step / 2, row))
            drawCircle(grain, 0.85.dp.toPx(), Offset(size.width - step / 2, row))
            row += step
        }
    }
}

private val LightPapers = listOf(Color(0xFFFFF0AE), Color(0xFFFFDCC4), Color(0xFFE2EECF), Color(0xFFD7E9F4))
private val DarkPapers = listOf(Color(0xFF514329), Color(0xFF553931), Color(0xFF344634), Color(0xFF304253))
private val Tapes = listOf(Color(0xDCE9B760), Color(0xDCE28D80), Color(0xDC8FB59D), Color(0xDC84B5BD))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WallNote(note: StickyNote, privateCheckIns: Boolean, zone: ZoneId) {
    val dark = LocalIsDarkTheme.current
    val tone = StickyNoteRules.normalizeColorIndex(note.colorIndex)
    val ink = if (dark) Color(0xFFFFF2DF) else Color(0xFF43372D)
    val paperColor = (if (dark) DarkPapers else LightPapers)[tone]
    val done = note.status == StickyNoteStatus.DONE
    val text = if (privateCheckIns) note.content.checkInText() else note.content
    val due = remember(note.dueAt, zone) { note.dueAt?.let { ZineCompiler.formatStickyDueLabel(it, zone) } }
    Box(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(top = 7.dp)
                .hardShadow(TornPaper, offsetX = 2.dp, offsetY = 4.dp, cacheMask = false)
                .clip(TornPaper).paper(paperColor),
        ) {
            Spacer(Modifier.fillMaxWidth().height(13.dp).background(ink.copy(alpha = .065f)))
            Column(
                Modifier.fillMaxWidth().padding(start = 11.dp, end = 11.dp, top = 7.dp, bottom = 15.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                JournalStickerText(
                    text, color = if (done) ink.copy(alpha = .76f) else ink, seed = note.createdAt,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 15.sp, lineHeight = 22.sp,
                        textDecoration = if (done) TextDecoration.LineThrough else TextDecoration.None,
                    ),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        Modifier.background(ink.copy(alpha = .08f), RoundedCornerShape(5.dp))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        if (done) Icon(AppIcons.Check, null, Modifier.size(13.dp), tint = ink)
                        Text(
                            stringResource(if (done) R.string.sticky_proposal_status_done else R.string.sticky_proposal_status_active),
                            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = ink,
                        )
                    }
                    if (note.locked) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(AppIcons.Lock, null, Modifier.size(13.dp), tint = ink)
                            Text(
                                stringResource(R.string.sticky_board_locked_badge),
                                style = MaterialTheme.typography.labelSmall, color = ink,
                            )
                        }
                    }
                }
                if (!due.isNullOrBlank()) {
                    Text(stringResource(R.string.sticky_board_due_label, due),
                        style = MaterialTheme.typography.labelSmall, color = ink.copy(alpha = .83f))
                }
            }
        }
        PaperTape(
            Tapes[tone],
            Modifier.align(Alignment.TopCenter).rotate(if (tone % 2 == 0) -3f else 3f).size(58.dp, 13.dp),
        )
    }
}
