package com.simplechat.app.zine

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.ClipboardBinderClipArt
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.WenKai

@Composable
internal fun ZineStickyBoardDeskSection(
    issueId: String,
    stickyBoard: ZineStickyBoard,
    modifier: Modifier = Modifier,
) {
    val ink = if (LocalIsDarkTheme.current) Color(0xFFF9ECD5) else Color(0xFF413229)
    val accent = if (LocalIsDarkTheme.current) Color(0xFFFFBA91) else Color(0xFF924329)
    val seed = remember(issueId) { issueId.hashCode() }
    val fallback = stringResource(R.string.zine_sticky_remark_all_done)
    val remark = remember(stickyBoard.assistantComment, fallback) {
        deskRemark(stickyBoard.assistantComment, fallback)
    }
    Box(
        modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(Modifier.widthIn(max = 508.dp).fillMaxWidth()) {
            val desk = ZineClipboardLayout(stickyBoard, maxWidth, LocalDensity.current.fontScale)
            val label = stringResource(R.string.zine_sticky_a11y_board, desk.notes.size)
            Column(Modifier.fillMaxWidth().semantics { contentDescription = label }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    key(issueId, desk.notes.map { it.id }) {
                        ZineClipboardDeck(desk, Modifier.weight(1f)) { i, front ->
                            val note = desk.notes[i]
                            TaskClipboard(note, desk, seed + note.tiltSeed, ink, accent, front)
                        }
                    }
                    if (desk.marginWidth > 0.dp) {
                        Column(
                            Modifier.width(desk.marginWidth).padding(horizontal = 3.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            DeskRemark(remark, accent)
                            Spacer(Modifier.height(14.dp))
                            ZineDeskStationery(Modifier.size(72.dp, 102.dp))
                        }
                    }
                }
                if (desk.marginWidth == 0.dp) {
                    Row(
                        Modifier.align(Alignment.End).padding(start = 12.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        DeskRemark(remark, accent, Modifier.weight(1f, fill = false))
                        ZineDeskStationery(Modifier.size(55.dp, 78.dp))
                    }
                }
            }
        }
    }
}

// 旧刊可能保存了较长的评语。优先取完整短句，不把截断的半句话写在页边。
internal fun deskRemark(raw: String, fallback: String): String {
    val text = ZineCompiler.sanitizeDisplayText(raw).trim()
    val max = if (text.any { it.code >= 0x2E80 }) 10 else 22
    if (text.isEmpty()) return fallback
    if (text.length <= max) return text
    val end = text.indexOfAny(charArrayOf('。', '！', '？', '!', '?', '.'))
    return if (end in 1 until max) text.substring(0, end + 1) else fallback
}

@Composable
private fun DeskRemark(remark: String, accent: Color, modifier: Modifier = Modifier) {
    Text(
        text = remark,
        style = LocalTextStyle.current.copy(lineBreak = LineBreak.Heading),
        modifier = modifier.rotate(-6f).drawBehind {
            val tint = accent.copy(alpha = .55f)
            val y = size.height + 2.dp.toPx()
            drawLine(tint, Offset(0f, y), Offset(size.width, y - 2.dp.toPx()), 1.3.dp.toPx(), StrokeCap.Round)
            drawLine(tint, Offset(size.width * .38f, y + 3.dp.toPx()), Offset(size.width * .92f, y + 1.dp.toPx()), 1.dp.toPx(), StrokeCap.Round)
        },
        fontFamily = WenKai,
        fontSize = 14.sp,
        lineHeight = 19.sp,
        textAlign = TextAlign.Center,
        fontWeight = FontWeight.Medium,
        color = accent,
    )
}

private val LightBoards = listOf(Color(0xFFDFAB6C), Color(0xFFE69E87), Color(0xFF8EB7A2), Color(0xFF91B1CD))
private val DarkBoards = listOf(Color(0xFF906444), Color(0xFF955B51), Color(0xFF4B7766), Color(0xFF526D89))

@Composable
private fun TaskClipboard(
    note: ZineStickyNoteItem,
    desk: ZineClipboardLayout,
    seed: Int,
    ink: Color,
    accent: Color,
    front: Boolean,
) {
    val dark = LocalIsDarkTheme.current
    val colors = LocalChatColors.current
    val palette = if (dark) DarkBoards else LightBoards
    val boardColor = palette[Math.floorMod(note.colorIndex, palette.size)]
    val rule = if (dark) Color(0x506CABB8) else Color(0x505B94A4)
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(top = desk.boardTop)
                .hardShadow(SketchShapes.Card, offsetX = 2.dp, offsetY = 3.dp, cacheMask = false)
                .crayonBorder(SketchShapes.Card, colors.crayonLine, width = 1.5.dp, seed = seed)
                .clip(SketchShapes.Card)
                .paper(boardColor)
                .padding(horizontal = desk.frame)
                .padding(top = desk.paperInsetTop, bottom = desk.frame + 1.dp),
        ) {
            val paper = if (dark) Color(0xFF392F28) else Color(0xFFFFF6DB)
            val scroll = rememberScrollState()
            Column(
                Modifier
                    .fillMaxSize()
                    .hardShadow(SketchShapes.Small, Color.Black.copy(alpha = .18f), 1.dp, 1.5.dp, cacheMask = false)
                    .crayonBorder(SketchShapes.Small, colors.crayonLine.copy(alpha = .55f), 1.dp, seed + 1)
                    .clip(SketchShapes.Small)
                    .paper(paper)
                    .drawBehind {
                        val x = desk.gutter.toPx()
                        drawLine(accent.copy(alpha = .33f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                        val pitch = 22.sp.toPx()
                        var y = desk.paperHeadroom.toPx() + pitch
                        while (y < size.height) {
                            drawLine(rule, Offset(0f, y), Offset(size.width, y), .8.dp.toPx())
                            y += pitch
                        }
                    }
                    .padding(top = desk.paperHeadroom, bottom = 6.dp)
                    .drawWithContent {
                        drawContent()
                        if (front && scroll.maxValue > 0) {
                            val thumb = size.height * size.height / (size.height + scroll.maxValue)
                            val y = (size.height - thumb) * scroll.value / scroll.maxValue
                            val x = size.width - 2.dp.toPx()
                            drawLine(ink.copy(alpha = .45f), Offset(x, y), Offset(x, y + thumb), 2.dp.toPx(), StrokeCap.Round)
                        }
                    }
                    .verticalScroll(scroll, enabled = front),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                ClipboardTask(note, desk, ink, accent, dark)
                val stamp = if (dark) Color(0xFF98DDB5) else Color(0xFF28735F)
                Text(
                    stringResource(R.string.sticky_proposal_status_done),
                    modifier = Modifier.align(Alignment.End)
                        .padding(top = 11.dp, end = 11.dp, bottom = 6.dp)
                        .rotate(-8f)
                        .crayonBorder(SketchShapes.Small, stamp.copy(alpha = .8f), 1.5.dp, seed)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                        .clearAndSetSemantics {},
                    color = stamp,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    fontFamily = WenKai,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        val scale = desk.clipHeight / 28.dp
        ClipboardBinderClipArt(
            dark = dark,
            inkColor = colors.crayonLine,
            shadowColor = colors.hardShadow,
            modifier = Modifier.align(Alignment.TopCenter).width(desk.clipWidth)
                .graphicsLayer(scaleX = scale, scaleY = scale, transformOrigin = TransformOrigin(.5f, 0f)),
        )
    }
}

@Composable
private fun ClipboardTask(note: ZineStickyNoteItem, desk: ZineClipboardLayout, ink: Color, accent: Color, dark: Boolean) {
    val status = stringResource(R.string.sticky_proposal_status_done)
    val content = remember(note.content) { ZineCompiler.sanitizeDisplayText(note.content).trim() }
    val shortStyle = LocalTextStyle.current.copy(lineBreak = LineBreak.Heading)
    val check = if (dark) Color(0xFF98DDB5) else Color(0xFF216D57)
    Row(
        Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { stateDescription = status },
    ) {
        Canvas(
            Modifier
                .padding(horizontal = (desk.gutter - 14.dp) / 2)
                .padding(top = 3.dp)
                .size(14.dp)
                .crayonBorder(SketchShapes.Small, ink.copy(alpha = 0.7f), 1.dp, note.tiltSeed),
        ) {
            val elbow = Offset(size.width * 0.43f, size.height * 0.76f)
            drawLine(check, Offset(size.width * 0.18f, size.height * 0.48f), elbow, 2.dp.toPx(), StrokeCap.Round)
            drawLine(check, elbow, Offset(size.width, size.height * 0.07f), 2.dp.toPx(), StrokeCap.Round)
        }
        Column(Modifier.weight(1f).padding(horizontal = if (desk.compact) 4.dp else 6.dp)) {
            Text(
                text = content,
                style = if (content.length <= ShortPlanLength) shortStyle else LocalTextStyle.current,
                fontFamily = WenKai,
                fontSize = if (desk.compact) 14.sp else 16.sp,
                lineHeight = 22.sp,
                color = ink.copy(alpha = .86f),
                textDecoration = TextDecoration.LineThrough,
            )
            val locked = if (note.locked) stringResource(R.string.sticky_board_locked_badge) else null
            val due = if (note.dueLabel.isNotBlank()) stringResource(R.string.sticky_board_due_label, note.dueLabel) else null
            if (locked != null || due != null) {
                Text(
                    text = listOfNotNull(locked, due).joinToString(" · "),
                    style = shortStyle,
                    fontFamily = WenKai,
                    fontSize = 12.sp,
                    lineHeight = 22.sp,
                    color = accent,
                )
            }
        }
    }
}
