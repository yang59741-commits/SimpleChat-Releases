package com.simplechat.app.zine

import android.text.format.DateFormat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.*
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.util.Date

@Composable
private fun clockLabel(at: Long): String {
    val context = LocalContext.current
    return remember(at, context) { DateFormat.getTimeFormat(context).format(Date(at)) }
}

@Composable
internal fun ScrapHeading(label: Int, count: Int) {
    val (icon, color) = when (label) {
        R.string.journal_notes -> AppIcons.NotePen to Color(0xFFEBAF4A)
        R.string.journal_gallery -> AppIcons.Brush to Color(0xFF79B3DA)
        R.string.journal_memory -> AppIcons.Feather to Color(0xFF77BE9D)
        else -> AppIcons.MessageCircle to Color(0xFFE98B73)
    }
    Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, null, Modifier.size(22.dp).rotate(-9f),
            tint = if (LocalIsDarkTheme.current) color else Color.Black.copy(alpha = .72f))
        Text(stringResource(label), Modifier.marker(color.copy(.48f)), style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold)
        Text("× $count", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun ScrapNote(clip: ZineExcerpt, onChat: (String, String) -> Unit, remove: (() -> Unit)?) {
    val dark = LocalIsDarkTheme.current
    val paper = if (dark) listOf(0xFF54442B, 0xFF573942, 0xFF304759, 0xFF304B40)
        else listOf(0xFFFFE9AE, 0xFFFFDBDE, 0xFFD7EBF5, 0xFFD8EED9)
    val ink = if (dark) Color(0xFFFFF2DF) else Color(0xFF43372D)
    val tone = clip.color.coerceIn(0, 3)
    val tab = listOf(0xE68FB59D, 0xE6DF9A9A, 0xE6EBC481, 0xE684B5BD)[tone]
    Box(Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 4.dp)) {
        Column(Modifier.fillMaxWidth().hardShadow(TornPaper, offsetX = 1.dp, offsetY = 3.dp)
            .clip(TornPaper).paper(Color(paper[tone])).padding(start = 16.dp, bottom = 18.dp, end = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("“", fontFamily = FontFamily.Serif, fontSize = 38.sp, lineHeight = 40.sp,
                    color = ink.copy(.52f), fontWeight = FontWeight.Bold, modifier = Modifier.offset(y = 5.dp))
                Spacer(Modifier.weight(1f))
                Text(clockLabel(clip.createdAt), color = ink.copy(.76f), style = MaterialTheme.typography.labelMedium)
                if (remove != null) IconButton(onClick = remove) {
                    Icon(AppIcons.Trash, stringResource(R.string.action_delete), Modifier.size(17.dp), tint = ink.copy(.72f))
                }
            }
            JournalStickerText(clip.text, Modifier.padding(end = 12.dp), color = ink, seed = clip.createdAt,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, lineHeight = 27.sp))
            if (clip.note.isNotBlank()) {
                HorizontalDivider(Modifier.padding(top = 12.dp, bottom = 9.dp, end = 10.dp), color = ink.copy(.17f))
                Row(Modifier.padding(end = 10.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Icon(AppIcons.Edit, null, Modifier.size(17.dp), tint = ink.copy(.78f))
                    JournalStickerText(clip.note, color = ink.copy(.85f), seed = clip.createdAt + 1,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold))
                }
            }
            JournalExcerptSource(clip.source, ink, onChat)
        }
        PaperTape(Color(tab), Modifier.align(Alignment.TopCenter).offset(y = (-5).dp).rotate(-4f).size(72.dp, 14.dp))
    }
}

@Composable
internal fun ScrapPicture(image: Pair<String, String>, right: Boolean, modifier: Modifier, onOpen: () -> Unit) {
    val colors = LocalChatColors.current
    val photo = rememberZineImageState(image.first, 560)
    val frame = RoundedCornerShape(3.dp)
    Box(modifier.padding(vertical = 8.dp).rotate(if (right) 2.1f else -2.1f)) {
        Column(Modifier.fillMaxWidth().hardShadow(frame, offsetX = 1.dp, offsetY = 3.dp)
            .background(colors.card, frame).border(1.dp, colors.outline, frame)
            .clickable(enabled = photo is LoadedImage.Ready, onClick = onOpen).padding(7.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(1.28f).background(colors.fieldBackground),
                contentAlignment = Alignment.Center) {
                when (photo) {
                    is LoadedImage.Ready -> Image(photo.bitmap, stringResource(R.string.journal_open_painting),
                        Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                    LoadedImage.Loading -> CircularProgressIndicator(Modifier.size(21.dp), strokeWidth = 2.dp)
                    LoadedImage.Missing -> Text(stringResource(R.string.daily_art_missing), style = MaterialTheme.typography.bodySmall)
                }
            }
            Text(image.second, Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp, bottom = 4.dp),
                style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        PaperTape(if (right) Color(0xE9C4D9B5) else Color(0xE9E7BAAC),
            Modifier.align(Alignment.TopCenter).offset(y = (-5).dp).rotate(if (right) -5f else 4f).size(54.dp, 14.dp))
    }
}

@Composable
internal fun ScrapLink(at: Long, text: String, memory: Boolean, onOpen: () -> Unit) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val ink = MaterialTheme.colorScheme.onSurface
    val accent = if (memory) (if (dark) Color(0xFF99CEAE) else Color(0xFF40765F))
        else if (dark) Color(0xFFEFA993) else Color(0xFFA5553C)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp)).clickable(onClick = onOpen)
        .drawBehind {
            val x = 9.dp.toPx()
            val y = 14.dp.toPx()
            drawLine(accent.copy(.32f), Offset(x, y + 8.dp.toPx()), Offset(x, size.height - 4.dp.toPx()),
                1.4.dp.toPx(), StrokeCap.Round)
            drawCircle(accent.copy(.22f), 7.dp.toPx(), Offset(x, y))
            drawCircle(accent, 3.6.dp.toPx(), Offset(x, y))
            drawLine(colors.outline, Offset(25.dp.toPx(), size.height), Offset(size.width, size.height), 1.dp.toPx())
        }.padding(start = 25.dp, top = 4.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        JournalStickerText(text, Modifier.weight(1f), color = ink, seed = at,
            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 25.sp), maxLines = 3) {
            Text(clockLabel(at), color = accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        }
        Icon(AppIcons.ChevronRight, null, Modifier.padding(start = 10.dp).size(18.dp), tint = ink.copy(.58f))
    }
}

@Composable
internal fun DailyLetter(today: Boolean, stamped: Boolean, onBack: () -> Unit) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val title = when {
        stamped -> R.string.daily_stamp
        today -> R.string.daily_blank
        else -> R.string.daily_past_empty
    }
    val text = when {
        stamped && today -> R.string.journal_empty
        stamped -> R.string.daily_stamped
        today -> R.string.daily_hint
        else -> R.string.daily_past_tip
    }
    Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp)) {
        Column(Modifier.fillMaxWidth().hardShadow(TornPaper, offsetX = 2.dp, offsetY = 3.dp)
            .clip(TornPaper).paper(colors.card).drawBehind {
                val step = 23.dp.toPx()
                var y = step
                while (y < size.height) {
                    drawLine(Color(0x2675A0BC), Offset(0f, y), Offset(size.width, y), .9.dp.toPx())
                    y += step
                }
                val x = 18.dp.toPx()
                drawLine(Color(0x60D98571), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
            }.padding(start = 31.dp, end = 18.dp, top = 22.dp, bottom = 19.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(stringResource(title), Modifier.marker(Color(0x668CC7AC)), style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold)
            Text(stringResource(text), style = MaterialTheme.typography.bodyLarge, lineHeight = 23.sp)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (today) {
                    Row(Modifier.clip(ZineSmallCardShape).clickable(onClick = onBack).padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(AppIcons.MessageCircle, null, Modifier.size(18.dp))
                        Text(stringResource(R.string.daily_return), style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold)
                        Icon(AppIcons.ChevronRight, null, Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.weight(1f))
                Image(painterResource(if (dark) R.drawable.stamp_alie_paw_bright else R.drawable.stamp_alie_paw),
                    null, Modifier.size(38.dp).rotate(13f), alpha = .72f)
            }
        }
        PaperTape(Color(0xE69ABFAA), Modifier.align(Alignment.TopCenter).offset(y = (-6).dp).rotate(-3f).size(89.dp, 16.dp))
    }
}
