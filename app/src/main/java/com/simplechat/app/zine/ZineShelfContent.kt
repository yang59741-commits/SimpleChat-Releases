package com.simplechat.app.zine

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.medication.LocalMedicationPrivacy
import com.simplechat.app.ui.common.AppIcons
import java.time.LocalDate

@Composable
internal fun zineDeliveryScheduleLabel(settings: ZineSettings, medReminderEnabled: Boolean): String = when {
    settings.waitForMedication && medReminderEnabled -> zineLabel(R.string.zine_delivery_after_med_short, R.string.zine_checkin_schedule)
    settings.isMondayMorningDelivery -> stringResource(R.string.zine_delivery_mon_morning_short)
    else -> stringResource(R.string.zine_delivery_sun_time_short, settings.deliveryTime)
}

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
    medReminderEnabled: Boolean = false,
    onOpenIssue: (String) -> Unit,
    onOpenGenerate: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenSample: () -> Unit = {},
    onPreviewDraft: () -> Unit = {},
    onOpenIssueAt: ((String, Rect) -> Unit)? = null,
) {
    val privateCheckIns = LocalMedicationPrivacy.current
    val issues = remember(zineState.issues, privateCheckIns) {
        if (!privateCheckIns) zineState.issues else zineState.issues.map {
            val cover = it.checkInCover()
            val magazine = it.magazineForCover(cover)
            it.copy(
                title = it.title.checkInText(), epigraph = it.epigraph.checkInText(),
                coverFile = cover, magazineCoverFile = magazine,
                magazineCoverIsFull = magazine != null && it.magazineCoverIsFull,
            )
        }
    }

    if (issues.isEmpty()) {
        EmptyZineShelf(
            settings = zineState.settings,
            draftProgress = draftProgress,
            memoryCount = memoryCount,
            medReminderEnabled = medReminderEnabled,
            onGenerateNow = onOpenGenerate,
            onOpenSample = onOpenSample,
            onPreviewDraft = onPreviewDraft,
            modifier = modifier,
        )
        return
    }

    val summary = remember(issues) { ZineCompiler.chronicleSummary(issues) }
    var find by rememberSaveable(privateCheckIns) { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var monthsOpen by remember { mutableStateOf(false) }
    val filtered = remember(issues, filter, find, privateCheckIns) {
        val query = find.trim()
        fun matches(text: String) = query.isEmpty() ||
            (if (privateCheckIns) text.checkInText() else text).contains(query, ignoreCase = true)
        issues.filter { issue ->
            val topics = issue.topics.any { matches(it.name) }
            val memories = issue.memories.any { matches(it.content) || matches(it.topic) }
            when (filter) {
                1 -> topics
                2 -> memories
                3 -> issue.medSummary.full && (query.isEmpty() || issue.title.contains(query, true) || topics || memories)
                else -> query.isEmpty() || issue.title.contains(query, true) || topics || memories
            }
        }
    }
    val monthGroups = remember(filtered) { buildMonthlyZineGroups(filtered) }
    val latestId = issues.firstOrNull()?.id
    val currentWeekIssue = remember(issues, draftProgress.window.id) {
        issues.firstOrNull { it.id == draftProgress.window.id }
    }
    val nextVol = remember(issues, currentWeekIssue) {
        currentWeekIssue?.vol ?: ((issues.maxOfOrNull { it.vol } ?: 0) + 1)
    }
    var selectedMonthKey by rememberSaveable { mutableStateOf(monthGroups.lastOrNull()?.key.orEmpty()) }
    val latestMonth = monthGroups.lastOrNull()?.key
    var lastAvailableMonth by rememberSaveable { mutableStateOf(latestMonth) }
    androidx.compose.runtime.LaunchedEffect(latestMonth) {
        if (latestMonth != null && latestMonth != lastAvailableMonth) selectedMonthKey = latestMonth
        lastAvailableMonth = latestMonth
    }
    val selectedMonthIndex = remember(monthGroups, selectedMonthKey) {
        val idx = monthGroups.indexOfFirst { it.key == selectedMonthKey }
        if (idx >= 0) idx else monthGroups.lastIndex.coerceAtLeast(0)
    }
    val activeMonth = monthGroups.getOrNull(selectedMonthIndex)
    val showYearInMonthHeader = remember(monthGroups) {
        val years = monthGroups.mapNotNull { it.yearMonth?.year }.distinct()
        years.size > 1 || (years.size == 1 && years.first() != LocalDate.now().year)
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
        item(key = "chronicle_hero") {
            ChronicleHeroCard(
                summary = summary,
                issues = issues,
                onOpenIssue = onOpenIssue,
                onOpenIssueAt = onOpenIssueAt,
                onGenerateNow = onOpenGenerate,
            )
        }

        item(key = "weekly_draft_stamps") {
            WeeklyDraftingCard(
                vol = nextVol,
                currentWeekBound = currentWeekIssue != null,
                draftProgress = draftProgress,
                settings = zineState.settings,
                medReminderEnabled = medReminderEnabled,
                onPreviewDraft = onPreviewDraft,
            )
        }

        if (issues.size > 10) item(key = "shelf_filter") {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                androidx.compose.material3.OutlinedTextField(find, { find = it }, singleLine = true,
                    label = { Text(stringResource(R.string.zr_find)) }, modifier = Modifier.fillMaxWidth())
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(R.string.zr_topics, R.string.zr_memories, R.string.zr_full).forEachIndexed { idx, label ->
                        com.simplechat.app.ui.common.CapsuleButton(text = stringResource(label), selected = filter == idx + 1,
                            onClick = { filter = if (filter == idx + 1) 0 else idx + 1 })
                    }
                    Box {
                        com.simplechat.app.ui.common.CapsuleButton(text = stringResource(R.string.zr_month), onClick = { monthsOpen = true })
                        com.simplechat.app.ui.common.AppMenu(expanded = monthsOpen, onDismissRequest = { monthsOpen = false }) {
                            val locale = LocalConfiguration.current.locales[0]
                            monthGroups.asReversed().forEach { group ->
                                com.simplechat.app.ui.common.AppMenuItem(group.shortHeaderLabel(locale, true), AppIcons.ChevronRight) {
                                    selectedMonthKey = group.key
                                    monthsOpen = false
                                }
                            }
                        }
                    }
                }
            }
        }
        if (activeMonth != null) {
            item(key = "monthly_bento_showcase") {
                MonthlyZineShowcase(
                    group = activeMonth,
                    latestIssueId = latestId,
                    showYear = showYearInMonthHeader,
                    canGoPrev = selectedMonthIndex > 0,
                    canGoNext = selectedMonthIndex < monthGroups.lastIndex,
                    onPrevMonth = {
                        monthGroups.getOrNull(selectedMonthIndex - 1)?.let { selectedMonthKey = it.key }
                    },
                    onNextMonth = {
                        monthGroups.getOrNull(selectedMonthIndex + 1)?.let { selectedMonthKey = it.key }
                    },
                    onOpenIssue = onOpenIssue,
                    onOpenIssueAt = onOpenIssueAt,
                )
            }

            if (activeMonth.issues.size > 5) {
                items(activeMonth.issues.drop(5), key = { it.id }) { issue ->
                    ZineIssueCard(
                        issue = issue,
                        isLatest = issue.id == latestId,
                        onClick = { onOpenIssue(issue.id) },
                        onOpenIssueAt = onOpenIssueAt,
                    )
                }
            }
        }
    }
    }
}
