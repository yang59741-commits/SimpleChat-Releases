package com.simplechat.app.zine

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.random.Random

private const val ALIE_HOLD_ASPECT = 502f / 512f

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EmptyZineShelf(
    settings: ZineSettings,
    draftProgress: ZineDraftProgress,
    memoryCount: Int,
    medReminderEnabled: Boolean,
    onGenerateNow: () -> Unit,
    onOpenSample: () -> Unit,
    onPreviewDraft: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val scheduleLabel = zineDeliveryScheduleLabel(settings, medReminderEnabled)

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .hardShadow(ZineCardShape, offsetX = 2.dp, offsetY = 3.dp)
                    .background(colors.card, ZineCardShape)
                    .border(1.dp, colors.outline, ZineCardShape)
                    .padding(horizontal = 14.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.zine_empty_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = if (settings.autoBind) zineLabel(R.string.zine_empty_desc_schedule, R.string.zine_checkin_auto, scheduleLabel)
                    else zineLabel(R.string.zine_empty_desc_manual, R.string.zine_checkin_manual),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    lineHeight = 20.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )

                // 本周七天攒稿印章收集板（阿烈从右侧双手托举展示）
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${stringResource(R.string.zine_draft_stamp_label)} · ${draftProgress.window.dateRange}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "${draftProgress.stampedCount} / 7",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    WeeklyDraftStampBoard(
                        draftProgress = draftProgress,
                        settings = settings,
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ZineSmallTag(stringResource(R.string.zine_empty_tag_memories, memoryCount))
                    ZineSmallTag(stringResource(R.string.zine_draft_tag_turns, draftProgress.weekChatTurns))
                    ZineSmallTag(stringResource(R.string.zine_draft_tag_med, draftProgress.weekMedDone))
                    if (settings.autoBind) {
                        ZineSmallTag(stringResource(R.string.zine_empty_tag_schedule, scheduleLabel))
                    }
                }

                Spacer(Modifier.height(2.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DraftPreviewButton(onPreviewDraft)
                    Row(
                        modifier = Modifier
                            .zinePressable(
                                shape = ZinePillShape,
                                background = MaterialTheme.colorScheme.primary,
                                onClick = onGenerateNow,
                                borderWidth = 0.dp,
                            )
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = AppIcons.Chalkboard,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.zine_generate_now),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
                TextButton(onClick = onOpenSample) {
                    Icon(AppIcons.JournalBook, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.journal_sample))
                }
            }
        }
    }
}

@Composable
private fun DraftPreviewButton(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .zinePressable(
                shape = ZinePillShape,
                background = LocalChatColors.current.card,
                onClick = onClick,
                shadow = false,
            )
            .padding(horizontal = 11.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.NotePen, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        Text(
            text = stringResource(R.string.journal_preview),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
internal fun WeeklyDraftingCard(
    vol: Int,
    currentWeekBound: Boolean,
    draftProgress: ZineDraftProgress,
    settings: ZineSettings,
    medReminderEnabled: Boolean,
    onPreviewDraft: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val fullWeek = draftProgress.stampedCount >= 7
    val scheduleLabel = zineDeliveryScheduleLabel(settings, medReminderEnabled)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .hardShadow(ZineCardShape, offsetX = 2.dp, offsetY = 3.dp)
            .background(colors.card, ZineCardShape)
            .border(1.dp, colors.outline, ZineCardShape)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(
                        if (currentWeekBound) R.string.zine_draft_card_title_bound else R.string.zine_draft_card_title_next,
                        vol,
                    ),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = when {
                        fullWeek -> stringResource(R.string.zine_draft_card_sub_full, draftProgress.window.dateRange)
                        !settings.autoBind || currentWeekBound -> draftProgress.window.dateRange
                        else -> stringResource(R.string.zine_draft_card_sub_schedule, draftProgress.window.dateRange, scheduleLabel)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .background(colors.capsuleSelected, RoundedCornerShape(999.dp))
                    .padding(horizontal = 9.dp, vertical = 3.dp),
            ) {
                Text(
                    text = "${draftProgress.stampedCount} / 7",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        WeeklyDraftStampBoard(
            draftProgress = draftProgress,
            settings = settings,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(
                    R.string.zine_draft_summary_line,
                    draftProgress.weekChatTurns,
                    draftProgress.weekNewMemories,
                    draftProgress.weekMedDone,
                ),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).padding(horizontal = 2.dp),
            )
            DraftPreviewButton(onPreviewDraft)
        }
    }
}

internal fun weeklyStampRotations(weekStart: LocalDate): List<Float> {
    val random = Random(weekStart.toEpochDay())
    val span = 30f / 7f
    // Keep draws within [-15°, +15°] across 7 distinct upright bands so every paw stays upright yet hand-stamped.
    return List(7) { index -> -15f + (index + 0.25f + random.nextFloat() * 0.5f) * span }
        .shuffled(random)
}

/**
 * 七天攒稿印章收集板 + 阿烈贴纸风托举立绘：
 * 左侧为手绘边框的 1..7 印章收集卡，右侧阿烈双手从上下两角紧握纸板右侧边缘。
 */
@Composable
internal fun WeeklyDraftStampBoard(
    draftProgress: ZineDraftProgress,
    settings: ZineSettings,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val assistantName = rememberAssistantProfile().name
    val primary = MaterialTheme.colorScheme.primary
    val boardBg = if (isDark) Color(0xFF2B241E) else Color(0xFFFFFCF4)
    val stampRotations = remember(draftProgress.window.start) { weeklyStampRotations(draftProgress.window.start) }
    val shadowFilter = remember(colors.hardShadow) { ColorFilter.tint(colors.hardShadow) }
    val locale = LocalConfiguration.current.locales[0]
    val dayFormat = remember(locale) { DateTimeFormatter.ofPattern("EEE MM.dd", locale) }
    var selectedDayIndex by rememberSaveable(draftProgress.window.id) { mutableStateOf<Int?>(null) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val alieHeight = (maxWidth * 0.345f).coerceIn(92.dp, 114.dp)
            val alieWidth = alieHeight * ALIE_HOLD_ASPECT
            val pawOverlap = alieWidth * 0.264f
            val boardEndPadding = (alieWidth - pawOverlap).coerceAtLeast(0.dp)
            val boardTopOffset = alieHeight * 0.222f
            val boardHeight = alieHeight * 0.578f
            val innerEndClearance = pawOverlap + 1.dp
            val boardInnerWidth = (maxWidth - boardEndPadding - 6.dp - innerEndClearance).coerceAtLeast(132.dp)
            val slotWidth = boardInnerWidth / 7f
            val stampSize = minOf(slotWidth - 2.dp, boardHeight - 28.dp).coerceIn(20.dp, 30.dp)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(alieHeight),
            ) {
                // 左侧 1..7 印章收集板（位于阿烈双爪下方，使双爪自然压在右边缘形成握持感）
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .padding(top = boardTopOffset, end = boardEndPadding)
                        .height(boardHeight)
                        .hardShadow(ZineSmallCardShape, offsetX = 1.5.dp, offsetY = 2.5.dp)
                        .background(boardBg, ZineSmallCardShape)
                        .border(1.dp, colors.outline, ZineSmallCardShape)
                        .padding(start = 6.dp, end = innerEndClearance, top = 4.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    draftProgress.days.take(7).forEachIndexed { idx, day ->
                        val selected = selectedDayIndex == idx
                        val dateLabel = day.date.format(dayFormat)
                        val statusLabel = draftDayDetail(day)
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(7.dp))
                                .background(
                                    if (selected) colors.capsuleSelected.copy(alpha = 0.55f) else Color.Transparent,
                                )
                                .clickable {
                                    selectedDayIndex = if (selected) null else idx
                                }
                                .semantics {
                                    contentDescription = dateLabel
                                    stateDescription = statusLabel
                                    this.selected = selected
                                }
                                .padding(vertical = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "${idx + 1}",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = if (day.isToday || selected || day.stamped) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 10.sp,
                                    lineHeight = 12.sp,
                                ),
                                color = when {
                                    day.isToday || selected -> primary
                                    day.stamped -> MaterialTheme.colorScheme.onSurface
                                    day.isFuture -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                softWrap = false,
                            )

                            Box(
                                modifier = Modifier.size(stampSize),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (day.stamped) {
                                    val animal = ZineStamps.pickAnimal(
                                        mode = settings.stampMode,
                                        seasonAnimal = draftProgress.window.seasonAnimal,
                                        dayIndex = idx,
                                        seasonOverride = settings.seasonOverride,
                                    )
                                    ZineCutoutStamp(
                                        animal = animal,
                                        tone = settings.stampTone,
                                        size = stampSize,
                                        tiltDeg = stampRotations[idx],
                                        customStampFile = settings.seasonBadge(animal),
                                        milestone = day.milestone,
                                    )
                                } else {
                                    val ringColor = when {
                                        day.isToday -> primary
                                        day.isFuture -> colors.outline.copy(alpha = 0.55f)
                                        else -> colors.outline.copy(alpha = 0.85f)
                                    }
                                    val fillTint = if (day.isToday) {
                                        colors.capsuleSelected.copy(alpha = 0.45f)
                                    } else {
                                        Color.Transparent
                                    }
                                    Canvas(modifier = Modifier.size(stampSize - 2.dp)) {
                                        val radius = size.minDimension / 2f - 1.dp.toPx()
                                        if (fillTint != Color.Transparent) {
                                            drawCircle(color = fillTint, radius = radius)
                                        }
                                        drawCircle(
                                            color = ringColor,
                                            radius = radius,
                                            style = Stroke(
                                                width = if (day.isToday) 1.5.dp.toPx() else 1.2.dp.toPx(),
                                                pathEffect = PathEffect.dashPathEffect(
                                                    floatArrayOf(3.dp.toPx(), 2.5.dp.toPx()),
                                                ),
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 右侧阿烈托举贴纸（与 StickerArt 相同的硬阴影与夜间柔光处理）
                val aliePainter = painterResource(R.drawable.zine_draft_alie)
                Image(
                    painter = aliePainter,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    colorFilter = shadowFilter,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 1.5.dp, y = 2.dp)
                        .size(width = alieWidth, height = alieHeight)
                        .zIndex(1f),
                )
                Image(
                    painter = aliePainter,
                    contentDescription = stringResource(R.string.zine_draft_alie_desc, assistantName),
                    contentScale = ContentScale.Fit,
                    colorFilter = if (isDark) ZineAlieNightInk else null,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(width = alieWidth, height = alieHeight)
                        .zIndex(2f),
                )
            }
        }

        val selectedDay = selectedDayIndex?.let { draftProgress.days.getOrNull(it) }
        AnimatedVisibility(visible = selectedDay != null) {
            if (selectedDay != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.fieldBackground, RoundedCornerShape(9.dp))
                        .border(1.dp, colors.outline, RoundedCornerShape(9.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = selectedDay.date.format(dayFormat),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = if (selectedDay.stamped || selectedDay.isToday) primary else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                    Text(
                        text = draftDayDetail(selectedDay),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun draftDayDetail(day: ZineDraftDay): String {
    val reasons = buildList {
        if (day.hasChat) add(stringResource(R.string.zine_draft_day_chat))
        if (day.hasMemory) add(stringResource(R.string.zine_draft_day_memory))
        if (day.hasMed) add(stringResource(R.string.zine_draft_day_med))
        else if (day.isToday && isNotEmpty()) add(zineLabel(R.string.zine_draft_day_med_pending, R.string.zine_checkin_pending))
    }
    return when {
        reasons.isNotEmpty() -> reasons.joinToString(" · ")
        day.isToday -> zineLabel(R.string.zine_draft_day_today_pending, R.string.zine_checkin_today)
        day.isFuture -> stringResource(R.string.zine_draft_day_future)
        else -> stringResource(R.string.zine_draft_day_missed)
    }
}
