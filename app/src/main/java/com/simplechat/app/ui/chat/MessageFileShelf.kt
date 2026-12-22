package com.simplechat.app.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.theme.WenKai
import java.text.BreakIterator
import java.util.Locale

@Composable
internal fun MessageFileShelf(
    slots: ChatAttachmentSlots,
    onOpen: (Attachment) -> Unit,
    onOpenImageAt: (Int) -> Unit,
    onLongClick: (() -> Unit)?,
) {
    val files = slots.shelf
    val gap = 4.dp
    val rowHeight = 136.dp
    val inset = 9.dp
    val margin = 4.dp
    val head = 14.dp
    BoxWithConstraints(Modifier.widthIn(max = 340.dp).fillMaxWidth()) {
        val density = LocalDensity.current
        val split = remember(files, constraints.maxWidth, density) {
            with(density) {
                val available = constraints.maxWidth - 2 * (inset.roundToPx() + margin.roundToPx())
                shelfSplit(files.map { it.value.shelfWidth().roundToPx() }, available, gap.roundToPx())
            }
        }
        val rows = if (split == files.size) 1 else 2
        val scroll = rememberScrollState()
        Column(
            Modifier.fillMaxWidth().shelfFrame(scroll, divider = if (rows == 2) head + rowHeight else null)
                .padding(start = inset, end = inset, top = head, bottom = 13.dp)
                .horizontalScroll(scroll).padding(horizontal = margin),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            repeat(rows) { row ->
                val start = if (row == 0) 0 else split
                val end = if (row == 0) split else files.size
                Row(
                    Modifier.height(rowHeight),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    for (i in start until end) {
                        val (index, file) = files[i]
                        if (file.isImage) {
                            // 同一张图可以重复添加，原始附件位置决定预览页码。
                            val ordinal = slots.images.indexOfFirst { it.index == index }
                            ShelfPhotoFrame(file, ordinal, onOpenImageAt, onLongClick)
                        } else {
                            ShelfItem(file, index, onOpen, onLongClick)
                        }
                    }
                }
            }
        }
    }
}

// 先排满上层。两层仍需横滑时，选取最长一排最短的分界，两层共用一个滚动位置。
internal fun shelfSplit(widths: List<Int>, available: Int, gap: Int): Int {
    val total = widths.sum() + gap * (widths.size - 1)
    if (widths.size < 2 || total <= available) return widths.size
    var best = 1
    var shortest = Int.MAX_VALUE
    var first = 0
    for (i in 1 until widths.size) {
        first += widths[i - 1] + if (i == 1) 0 else gap
        val second = total - first - gap
        val widest = maxOf(available, first, second)
        if (widest <= shortest) {
            shortest = widest
            best = i
        }
    }
    return best
}

private fun Attachment.shelfWidth() = when {
    isImage -> 54.dp
    isOriginal && mime.startsWith("audio/") -> 94.dp
    isOriginal && mime.startsWith("video/") -> 38.dp
    else -> 40.dp
}

@Composable
private fun ShelfPhotoFrame(
    image: Attachment,
    ordinal: Int,
    onOpen: (Int) -> Unit,
    onLongClick: (() -> Unit)?,
) {
    val label = stringResource(R.string.chat_image_position, ordinal + 1, image.name)
    val frame = painterResource(R.drawable.chat_shelf_photo_frame)
    val target = with(LocalDensity.current) { 88.dp.roundToPx() }
    Box(
        Modifier.width(image.shelfWidth()).height(88.dp)
            .combinedClickable(role = Role.Button, onClick = { onOpen(ordinal) }, onLongClick = onLongClick)
            .semantics { contentDescription = label },
    ) {
        Box(
            Modifier.matchParentSize().shelfPhotoPlane().background(Color(0xFFFFF1CD)),
            contentAlignment = Alignment.Center,
        ) {
            ChatImageContent(image, target, ContentScale.Crop, label = null)
        }
        Image(frame, null, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds)
    }
}

@Composable
private fun ShelfItem(file: Attachment, index: Int, onOpen: (Attachment) -> Unit, onLongClick: (() -> Unit)?) {
    val label = remember(file.name, file.mime) { file.messageFileLabel() }
    val info = fileInfoLabel(file, label)
    val audio = file.isOriginal && file.mime.startsWith("audio/")
    val video = file.isOriginal && file.mime.startsWith("video/")
    val item = Modifier.width(file.shelfWidth()).then(when {
        audio -> Modifier
        video -> Modifier.height(126.dp)
        else -> Modifier.height((136 - index % 3 * 3).dp)
    })
    Box(item.combinedClickable(role = Role.Button, onClick = { onOpen(file) }, onLongClick = onLongClick)
        .semantics {
            contentDescription = file.name
            stateDescription = info
        }) {
        val art = Modifier.clearAndSetSemantics {}
        if (audio) ShelfRecord(label, info, art)
        else ShelfSpine(label, video, index, art.matchParentSize())
    }
}

private val LabelInk = Color(0xFF382722)
private val ShelfType = TextStyle(fontFamily = WenKai, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)

@Composable
private fun ShelfRecord(label: MessageFileLabel, info: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Image(painterResource(R.drawable.chat_file_vinyl), null, Modifier.fillMaxWidth())
        val shape = RoundedCornerShape(5.dp)
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 1.dp).background(Color(0xFFFFEBC3), shape)
                .crayonBorder(shape, Color(0xFF765343), 1.5.dp, seed = 19).padding(horizontal = 6.dp, vertical = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val size = minOf(14f, with(LocalDensity.current) { 17.dp.toSp().value }).sp
            FadingFileTitle(label.title, ShelfType.copy(color = LabelInk, fontSize = size))
            BasicText(info, style = ShelfType.copy(color = Color(0xFF774435)), maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 5.sp, maxFontSize = 10.sp))
        }
    }
}

@Composable
private fun ShelfSpine(label: MessageFileLabel, video: Boolean, index: Int, modifier: Modifier) {
    val formatInk = if (video) Color(0xFFFFF0C4) else LabelInk
    Box(if (video) modifier else modifier.bookSpine(index)) {
        if (video) Image(painterResource(R.drawable.chat_shelf_tape), null, Modifier.matchParentSize())
        val inset = if (video) 24.dp else 25.dp
        Box(Modifier.fillMaxSize().padding(vertical = inset, horizontal = 6.dp), contentAlignment = Alignment.Center) {
            val size = minOf(14f, with(LocalDensity.current) { 17.dp.toSp().value }).sp
            val type = ShelfType.copy(color = LabelInk, fontSize = size, lineHeight = size * 1.08f)
            val stacked = remember(label.title) { verticalTitle(label.title) }
            if (stacked != null) FadingFileTitle(stacked, type, vertical = true)
            else FadingFileTitle(label.title, type, Modifier.sideways())
        }
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 7.dp).size(30.dp, 14.dp),
            contentAlignment = Alignment.Center) {
            BasicText(label.format, style = ShelfType.copy(color = formatInk), maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 4.sp, maxFontSize = 10.sp))
        }
    }
}

// 中文直排，保留组合字符。西文整行旋转，渐隐随书脊方向一起旋转。
private fun verticalTitle(name: String): String? {
    if (name.none { it.code >= 0x2e80 }) return null
    val iterator = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(name) }
    return buildString {
        var start = iterator.first()
        while (true) {
            val end = iterator.next()
            if (end == BreakIterator.DONE) break
            if (start != 0) append('\n')
            append(name, start, end)
            start = end
        }
    }
}

private fun Modifier.sideways() = layout { measurable, constraints ->
    val line = measurable.measure(Constraints(maxWidth = constraints.maxHeight, maxHeight = constraints.maxWidth))
    layout(line.height, line.width) {
        line.place((line.height - line.width) / 2, (line.width - line.height) / 2)
    }
}.graphicsLayer { rotationZ = 90f }
