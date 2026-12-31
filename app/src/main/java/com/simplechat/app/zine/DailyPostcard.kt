package com.simplechat.app.zine

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.*
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle

internal fun Modifier.marker(color: Color) = drawBehind {
    val y = size.height * .78f
    drawLine(color, Offset(-1.dp.toPx(), y), Offset(size.width, y - 2.dp.toPx()),
        size.height * .32f, StrokeCap.Round)
    drawLine(color.copy(alpha = color.alpha * .5f), Offset(1.dp.toPx(), y - 1.dp.toPx()),
        Offset(size.width + 2.dp.toPx(), y), size.height * .25f, StrokeCap.Round)
}

@Composable
internal fun DailyTopBar(today: Boolean, onBack: () -> Unit, onShelf: () -> Unit) {
    Row(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        TopBarCircleButton(AppIcons.ChevronLeft, stringResource(R.string.action_back), onBack)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Text(stringResource(if (today) R.string.journal_today else R.string.daily_title),
                Modifier.marker(Color(0x66EDB849)), style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        }
        TopBarCircleButton(AppIcons.JournalBook, stringResource(R.string.journal_shelf), onShelf, seed = 52)
    }
}

// 固定的撕边轮廓，滚动重排时纸纤维保持在同一处。
internal val TornPaper = GenericShape { size, _ ->
    val edge = minOf(size.width * .018f, size.height * .06f)
    moveTo(0f, 0f)
    lineTo(size.width, 0f)
    for (n in 95 downTo 0) {
        val rag = (n * 37 + n * n * 17) % 43 / 43f
        lineTo(size.width * n / 95f, size.height - edge * rag)
    }
    close()
}

@Composable
internal fun PaperTape(color: Color, modifier: Modifier) {
    Canvas(modifier) {
        drawRect(color)
        val step = size.height * .65f
        var x = 0f
        while (x + step < size.width) {
            drawLine(Color.White.copy(.34f), Offset(x, size.height), Offset(x + step, 0f), step * .32f)
            x += step
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DailyPostcard(date: LocalDate, today: Boolean, summary: List<String>) {
    val colors = LocalChatColors.current
    val hour = remember { LocalTime.now().hour }
    val (scene, line) = when (hour) {
        in 6..10 -> R.drawable.sample_zine_49 to R.string.daily_dawn
        in 11..16 -> R.drawable.sample_zine_49 to R.string.daily_noon
        in 17..18 -> R.drawable.sample_zine_47 to R.string.daily_dusk
        else -> R.drawable.sample_zine_48 to R.string.daily_night
    }
    val frame = RoundedCornerShape(5.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 3.dp)
        .hardShadow(frame, offsetX = 2.dp, offsetY = 4.dp)
        .background(colors.outline, frame).padding(1.dp).background(colors.card, frame).padding(6.dp)) {
        val leafWidth = (maxWidth * .225f).coerceIn(73.dp, 94.dp)
        val sceneHeight = (maxWidth * .48f).coerceIn(152.dp, 225.dp)
        val alie = (maxWidth * .415f).coerceIn(104.dp, 164.dp)
        Column {
            Box(Modifier.fillMaxWidth().heightIn(min = sceneHeight)) {
                Image(painterResource(scene), null, Modifier.matchParentSize().clip(TornPaper),
                    contentScale = ContentScale.Crop, alignment = BiasAlignment(0f, -.45f))
                CalendarLeaf(date, leafWidth)
            }
            Column(Modifier.fillMaxWidth().padding(start = 11.dp, top = 6.dp, end = alie * .85f, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(if (today) line else R.string.daily_earlier),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (summary.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp),
                        maxItemsInEachRow = if (summary.size == 4) 2 else 3) {
                        summary.forEach { item ->
                            Text(item, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        MemoryEmptyAlie(Modifier.align(Alignment.BottomEnd).offset(x = 6.dp, y = 5.dp).size(alie))
        PaperTape(Color(0xE6EDD297), Modifier.align(Alignment.TopEnd).offset(x = 13.dp, y = (-6).dp)
            .rotate(21f).size(68.dp, 17.dp))
    }
}

@Composable
private fun CalendarLeaf(date: LocalDate, width: Dp) {
    val locale = LocalConfiguration.current.locales[0]
    val month = date.format(DateTimeFormatter.ofPattern(stringResource(R.string.daily_month), locale))
    val dayName = date.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
    val ink = Color(0xFF47352D)
    val shape = RoundedCornerShape(4.dp)
    // 月历是整张插画中的纸签，按固定比例落字。无障碍读出完整日期。
    val density = LocalDensity.current
    val label = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale))
    Box(Modifier.padding(top = 25.dp, bottom = 15.dp).offset(x = (-15).dp).rotate(-4f).width(width)
        .hardShadow(shape, color = Color(0x55422A22), offsetX = 2.dp, offsetY = 3.dp)
        .clip(shape).paper(Color(0xFFFFF8E8)).clearAndSetSemantics { contentDescription = label }) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Text(month, Modifier.fillMaxWidth().background(Color(0xFFBC503C)).padding(top = 7.dp, bottom = 4.dp),
                textAlign = TextAlign.Center, color = Color.White, fontWeight = FontWeight.Bold,
                fontSize = with(density) { (width * .13f).toSp() }, lineHeight = with(density) { 16.dp.toSp() })
            Text(date.dayOfMonth.toString(), color = ink, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold,
                fontSize = with(density) { 46.dp.toSp() }, lineHeight = with(density) { 52.dp.toSp() })
            Text(dayName, Modifier.padding(bottom = 9.dp).marker(Color(0x88F3C249)), color = ink,
                fontWeight = FontWeight.Bold, fontSize = with(density) { 14.dp.toSp() },
                lineHeight = with(density) { 19.dp.toSp() })
        }
        Canvas(Modifier.fillMaxWidth().height(8.dp)) {
            for (x in listOf(.23f, .77f)) {
                val pin = Offset(size.width * x, 5.dp.toPx())
                drawCircle(Color(0xFF763722), 3.dp.toPx(), pin)
                drawCircle(Color(0xFFFAEAD4), 2.dp.toPx(), pin)
            }
        }
    }
}

@Composable
internal fun DailyWeek(
    progress: ZineDraftProgress,
    settings: ZineSettings,
    page: LocalDate,
    scrapDates: Set<LocalDate>,
    onPage: (LocalDate) -> Unit,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val ink = MaterialTheme.colorScheme.onSurface
    val accent = if (dark) Color(0xFFFFAD87) else Color(0xFFAC432D)
    val locale = LocalConfiguration.current.locales[0]
    val rotations = remember(progress.window.start) { weeklyStampRotations(progress.window.start) }
    Column(Modifier.guideAnchor(GuideTarget.JournalWeek)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.daily_week), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.width(8.dp))
            val today = progress.days.first { it.isToday }.date
            if (page != today) {
                Text(stringResource(R.string.daily_today), Modifier.clickable { onPage(today) }.padding(vertical = 8.dp),
                    color = accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            } else {
                Text(stringResource(R.string.daily_tap), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall)
            }
        }
        Row(Modifier.fillMaxWidth().drawBehind {
            drawLine(colors.outline, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
        }.padding(bottom = 8.dp)) {
            progress.days.forEachIndexed { index, slot ->
                val selected = slot.date == page
                val label = slot.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale))
                val open = if (slot.isFuture) label else stringResource(R.string.daily_open_page, label)
                val text = if (slot.isFuture) ink.copy(.36f) else if (selected || slot.isToday) accent else ink
                Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                    .selectable(selected, enabled = !slot.isFuture, role = Role.Tab, onClick = { onPage(slot.date) })
                    .semantics { contentDescription = open }.padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(slot.date.dayOfWeek.getDisplayName(TextStyle.NARROW, locale), color = text,
                        style = MaterialTheme.typography.labelMedium)
                    Box(Modifier.size(35.dp).drawBehind {
                        if (selected) {
                            drawCircle(accent.copy(.09f))
                            drawOval(accent.copy(.86f), Offset(1.dp.toPx(), 2.dp.toPx()),
                                Size(size.width - 2.dp.toPx(), size.height - 4.dp.toPx()), style = Stroke(1.6.dp.toPx()))
                            drawArc(accent, 80f, 201f, false, Offset(2.dp.toPx(), 1.dp.toPx()),
                                Size(size.width - 3.dp.toPx(), size.height - 3.dp.toPx()), style = Stroke(.75.dp.toPx()))
                        }
                    }, contentAlignment = Alignment.Center) {
                        Text(slot.date.dayOfMonth.toString(), color = text, fontSize = 16.sp,
                            fontWeight = if (selected || slot.isToday) FontWeight.Bold else FontWeight.Medium)
                    }
                    Box(Modifier.height(14.dp), contentAlignment = Alignment.Center) {
                        if (slot.stamped) {
                            val animal = ZineStamps.pickAnimal(settings.stampMode, progress.window.seasonAnimal,
                                index, settings.seasonOverride)
                            ZineCutoutStamp(animal, settings.stampTone, 14.dp, rotations[index], slot.milestone,
                                customStampFile = settings.seasonBadge(animal))
                        } else if (slot.hasChat || slot.hasMemory || slot.date in scrapDates) {
                            Canvas(Modifier.size(5.dp)) { drawCircle(if (dark) Color(0xFFA8D8C6) else Color(0xFF558779)) }
                        }
                    }
                }
            }
        }
    }
}
