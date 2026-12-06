package com.simplechat.app.zine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 记忆页内的「时间胶囊周刊」编年史书架视图（与 demo 的 `renderMemoryShelf()` 对齐）。
 * 不新增第 5 个底部标签，直接由记忆页顶部分段控件切换。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ZineShelfContent(
    zineState: ZineState,
    draftProgress: ZineDraftProgress,
    memoryCount: Int,
    onOpenIssue: (String) -> Unit,
    onOpenGenerate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val issues = zineState.issues

    if (issues.isEmpty()) {
        EmptyZineShelf(
            settings = zineState.settings,
            draftProgress = draftProgress,
            memoryCount = memoryCount,
            onGenerateNow = onOpenGenerate,
            modifier = modifier,
        )
        return
    }

    val summary = remember(issues) { ZineCompiler.chronicleSummary(issues) }
    val grouped = remember(issues) { issues.groupBy { it.monthGroup } }
    val latestId = issues.firstOrNull()?.id
    val currentWeekIssue = remember(issues, draftProgress.window.id) {
        issues.firstOrNull { it.id == draftProgress.window.id }
    }
    val nextVol = remember(issues, currentWeekIssue) {
        currentWeekIssue?.vol ?: ((issues.maxOfOrNull { it.vol } ?: 0) + 1)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "chronicle_hero") {
            ChronicleHeroCard(
                summary = summary,
                issues = issues,
                onOpenIssue = onOpenIssue,
                onGenerateNow = onOpenGenerate,
            )
        }

        item(key = "weekly_draft_stamps") {
            WeeklyDraftingCard(
                vol = nextVol,
                currentWeekBound = currentWeekIssue != null,
                draftProgress = draftProgress,
                settings = zineState.settings,
            )
        }

        grouped.forEach { (month, list) ->
            item(key = "month_$month") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, start = 2.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(15.dp)
                                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)),
                        )
                        Text(
                            text = month,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    Text(
                        text = stringResource(R.string.zine_month_count, list.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            items(list, key = { it.id }) { issue ->
                ZineIssueCard(
                    issue = issue,
                    settings = zineState.settings,
                    isLatest = issue.id == latestId,
                    onClick = { onOpenIssue(issue.id) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyZineShelf(
    settings: ZineSettings,
    draftProgress: ZineDraftProgress,
    memoryCount: Int,
    onGenerateNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .hardShadow(SketchShapes.Card)
                    .background(colors.card, SketchShapes.Card)
                    .crayonBorder(SketchShapes.Card, seed = 21)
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
                    text = if (settings.autoBind) stringResource(R.string.zine_empty_desc, settings.deliveryTime)
                    else stringResource(R.string.zine_empty_desc_manual),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    lineHeight = 20.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )

                // 本周七天攒稿印章收集板（全宽手账纸卡布局）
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
                        ZineSmallTag(stringResource(R.string.zine_empty_tag_sunday, settings.deliveryTime))
                    }
                }

                Spacer(Modifier.height(2.dp))
                Row(
                    modifier = Modifier
                        .crayonPressable(
                            shape = SketchShapes.Pill,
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
        }
    }
}

@Composable
private fun WeeklyDraftingCard(
    vol: Int,
    currentWeekBound: Boolean,
    draftProgress: ZineDraftProgress,
    settings: ZineSettings,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val fullWeek = draftProgress.stampedCount >= 7

    Column(
        modifier = modifier
            .fillMaxWidth()
            .hardShadow(SketchShapes.Card)
            .background(colors.card, SketchShapes.Card)
            .crayonBorder(SketchShapes.Card, seed = 27)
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
                        else -> stringResource(R.string.zine_draft_card_sub, draftProgress.window.dateRange, settings.deliveryTime)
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

        Text(
            text = stringResource(
                R.string.zine_draft_summary_line,
                draftProgress.weekChatTurns,
                draftProgress.weekNewMemories,
                draftProgress.weekMedDone,
            ),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

internal fun weeklyStampRotations(weekStart: LocalDate): List<Float> {
    val random = Random(weekStart.toEpochDay())
    val sector = 360f / 7
    // Keep draws near each sector's center so adjacent sectors still look distinct.
    return List(7) { index -> (index + 0.3f + random.nextFloat() * 0.4f) * sector }
        .shuffled(random)
}

/**
 * 七天攒稿印章收集板：饱满舒展的全宽手账纸卡，支持逐日点击查看当天攒稿来源。
 */
@Composable
private fun WeeklyDraftStampBoard(
    draftProgress: ZineDraftProgress,
    settings: ZineSettings,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val zineStore = remember(context) { (context.applicationContext as? App)?.container?.zineStore }
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val primary = MaterialTheme.colorScheme.primary
    val boardBg = if (isDark) Color(0xFF2B241E) else Color(0xFFFFFCF4)
    val stampRotations = remember(draftProgress.window.start) { weeklyStampRotations(draftProgress.window.start) }
    val locale = LocalConfiguration.current.locales[0]
    val dayFormat = remember(locale) { DateTimeFormatter.ofPattern("EEE MM.dd", locale) }
    var selectedDayIndex by rememberSaveable(draftProgress.window.id) { mutableStateOf<Int?>(null) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val innerWidth = (maxWidth - 16.dp).coerceAtLeast(168.dp)
            val slotWidth = innerWidth / 7f
            val stampSize = (slotWidth - 4.dp).coerceIn(24.dp, 38.dp)
            val boardHeight = (stampSize + 36.dp).coerceIn(66.dp, 82.dp)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(boardHeight)
                    .hardShadow(SketchShapes.Small, offsetX = 2.dp, offsetY = 3.dp)
                    .background(boardBg, SketchShapes.Small)
                    .crayonBorder(SketchShapes.Small, width = 1.5.dp, seed = 23)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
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
                            .clip(RoundedCornerShape(8.dp))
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
                                fontSize = 10.5.sp,
                                lineHeight = 13.sp,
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
                                    milestone = day.milestone,
                                    customStampFile = zineStore?.seasonStampFile(settings, animal),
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
    }
    return when {
        reasons.isNotEmpty() -> reasons.joinToString(" · ")
        day.isToday -> stringResource(R.string.zine_draft_day_today_pending)
        day.isFuture -> stringResource(R.string.zine_draft_day_future)
        else -> stringResource(R.string.zine_draft_day_missed)
    }
}

@Composable
private fun ChronicleHeroCard(
    summary: ZineChronicleSummary,
    issues: List<ZineIssue>,
    onOpenIssue: (String) -> Unit,
    onGenerateNow: () -> Unit,
) {
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val zinePage = if (isDark) Color(0xFF2B241E) else Color(0xFFFFFCF4)
    val tint = colors.capsuleSelected
    val byVol = remember(issues) { issues.associateBy { it.vol } }
    val maxVol = remember(issues) { maxOf(12, issues.maxOfOrNull { it.vol } ?: 12) }
    val startVol = (maxVol - 11).coerceAtLeast(1)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .hardShadow(SketchShapes.Card)
            .background(Brush.linearGradient(listOf(zinePage, tint)), SketchShapes.Card)
            .crayonBorder(SketchShapes.Card, seed = 31)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.zine_chronicle_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.zine_chronicle_since, summary.startedSince),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box(
                modifier = Modifier
                    .crayonPressable(
                        shape = SketchShapes.Pill,
                        background = colors.card,
                        onClick = onGenerateNow,
                        borderWidth = 1.4.dp,
                        seed = 13,
                    )
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = AppIcons.Chalkboard,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = stringResource(R.string.zine_bind_this_week),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        // 4 格编年史数字
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ChronicleStatBox("${summary.totalWeeks}", stringResource(R.string.zine_stat_weeks), Modifier.weight(1f))
            ChronicleStatBox("${summary.totalMemories}", stringResource(R.string.zine_stat_memories), Modifier.weight(1f))
            ChronicleStatBox("${summary.totalMedDays}", stringResource(R.string.zine_badge_stat_stamps), Modifier.weight(1f))
            ChronicleStatBox("${summary.totalVoiceMinutes}m", stringResource(R.string.zine_stat_voice), Modifier.weight(1f))
        }

        // 12 周编年史点阵（已生成的可直接点击打开）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (v in startVol until startVol + 12) {
                val issue = byVol[v]
                val playable = issue != null
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(20.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (playable) MaterialTheme.colorScheme.primary else colors.fieldBackground,
                        )
                        .border(
                            1.dp,
                            if (playable) MaterialTheme.colorScheme.primary else colors.outline,
                            RoundedCornerShape(6.dp),
                        )
                        .then(if (issue != null) Modifier.clickable { onOpenIssue(issue.id) } else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "$v",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 9.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = if (playable) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun ChronicleStatBox(value: String, label: String, modifier: Modifier = Modifier) {
    val colors = LocalChatColors.current
    Column(
        modifier = modifier
            .background(colors.card.copy(alpha = 0.85f), RoundedCornerShape(10.dp))
            .border(1.dp, colors.outline, RoundedCornerShape(10.dp))
            .padding(vertical = 6.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
            ),
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ZineIssueCard(
    issue: ZineIssue,
    settings: ZineSettings,
    isLatest: Boolean,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val zineStore = remember(context) { (context.applicationContext as? App)?.container?.zineStore }
    val colors = LocalChatColors.current
    val thumbImage = rememberZineImage(issue.coverFile, maxEdge = 360)
    val seasonAnimal = ZineSeasonAnimal.fromId(issue.seasonAnimal)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .crayonPressable(
                shape = SketchShapes.Card,
                background = colors.card,
                onClick = onClick,
                seed = issue.vol * 7 + 3,
            )
            .padding(11.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        // Mini cover thumbnail
        Box(
            modifier = Modifier
                .width(88.dp)
                .height(104.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(colors.fieldBackground)
                .border(1.4.dp, colors.outline, RoundedCornerShape(11.dp)),
        ) {
            if (thumbImage != null) {
                Image(
                    bitmap = thumbImage,
                    contentDescription = issue.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    ZineCutoutStamp(
                        animal = seasonAnimal,
                        tone = settings.stampTone,
                        size = 48.dp,
                        customStampFile = zineStore?.seasonStampFile(settings, seasonAnimal),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp)
                    .background(Color(0xB8221A15), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            ) {
                Text(
                    text = String.format(Locale.US, "VOL.%02d", issue.vol),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.5.sp,
                    ),
                    color = Color(0xFFFFF8EC),
                )
            }
            if (issue.sealed || isLatest) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = stringResource(if (issue.sealed) R.string.zine_badge_unsealed else R.string.zine_badge_latest),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .height(104.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = issue.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, lineHeight = 19.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${issue.dateRange} · ${issue.postmarkPlace}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ZineSmallTag(stringResource(R.string.zine_tag_stamps, issue.stats.medDone, issue.stats.medTotal))
                ZineSmallTag(stringResource(R.string.zine_tag_memories, issue.stats.newMemories))
                if (issue.stats.voiceMinutes > 0) {
                    ZineSmallTag(stringResource(R.string.zine_tag_voice, issue.stats.voiceMinutes))
                }
                if (issue.capsuleSealed) {
                    ZineSmallTag(stringResource(R.string.zine_tag_sealed), accent = true)
                }
            }
        }
    }
}

@Composable
internal fun ZineSmallTag(text: String, accent: Boolean = false) {
    val colors = LocalChatColors.current
    Box(
        modifier = Modifier
            .background(if (accent) colors.capsuleSelected else colors.fieldBackground, RoundedCornerShape(7.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
            color = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

private const val ZineImageCacheBytes = 16 * 1024 * 1024 // 16 MB

private val ZineImageCache = object : LruCache<String, ImageBitmap>(ZineImageCacheBytes) {
    override fun sizeOf(key: String, value: ImageBitmap): Int =
        value.asAndroidBitmap().allocationByteCount.coerceAtLeast(1)
}

/** 释放周刊封面、拍立得与自定义印章内存缓存（供 `App.onTrimMemory` 调用）。 */
fun clearZineImageCache() {
    ZineImageCache.evictAll()
    ZineStamps.clearStampCache()
}

/** 从 zineDir / rewardDir / medicationPhotoDir 中异步安全解码并缓存为 `ImageBitmap`（带采样防 OOM）。 */
@Composable
internal fun rememberZineImage(fileName: String?, maxEdge: Int = 960): ImageBitmap? {
    val context = LocalContext.current
    val cacheKey = if (!fileName.isNullOrBlank()) "$fileName@$maxEdge" else null
    val cached = remember(cacheKey) { cacheKey?.let { ZineImageCache.get(it) } }
    var image by remember(cacheKey) { mutableStateOf(cached) }
    LaunchedEffect(cacheKey) {
        if (fileName.isNullOrBlank() || cacheKey == null) {
            image = null
            return@LaunchedEffect
        }
        val hit = ZineImageCache.get(cacheKey)
        if (hit != null) {
            image = hit
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) {
            val container = (context.applicationContext as App).container
            val file = ZinePosterRenderer.resolveImageFile(
                name = fileName,
                zineStore = container.zineStore,
                rewardStore = container.rewardStore,
                medicationStore = container.medicationStore,
            ) ?: return@withContext null
            decodeSampledFile(file, maxEdge)?.asImageBitmap()
        }
        if (decoded != null) {
            val bytes = decoded.asAndroidBitmap().allocationByteCount
            if (bytes <= ZineImageCacheBytes / 2) {
                ZineImageCache.put(cacheKey, decoded)
            }
        }
        image = decoded
    }
    return image
}

/** 从 zineDir / rewardDir / medicationPhotoDir 中异步安全解码本地图片（复用进程级 `LruCache<String, ImageBitmap>`）。 */
@Composable
internal fun rememberZineImageBitmap(fileName: String?, maxEdge: Int = 960): Bitmap? =
    rememberZineImage(fileName, maxEdge)?.asAndroidBitmap()

internal fun decodeSampledFile(file: File, maxEdge: Int): Bitmap? {
    if (!file.isFile) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    val longest = maxOf(bounds.outWidth, bounds.outHeight)
    if (longest <= 0) return null
    var sample = 1
    while (longest / (sample * 2) >= maxEdge) sample *= 2
    return runCatching {
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()
}
