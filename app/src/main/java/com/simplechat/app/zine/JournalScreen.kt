package com.simplechat.app.zine

import android.database.sqlite.SQLiteException
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.db.ZineMessageRow
import com.simplechat.app.medication.LocalMedicationPrivacy
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardState
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.notes.StickyNoteState
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun JournalScreen(
    day: LocalDate,
    weekly: Boolean,
    onBack: () -> Unit,
    onOpenShelf: () -> Unit,
    onOpenIssue: (String) -> Unit,
    onBind: (Boolean) -> Unit,
    onMemory: (String) -> Unit,
    onChat: (String, String) -> Unit,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val app = (context.applicationContext as App).container
    val colors = LocalChatColors.current
    val zone = ZoneId.systemDefault()
    // 翻页只切换这周已读取的内容，装订周期与已读标记仍由入口日期决定。
    var page by rememberSaveable(day, weekly) { mutableStateOf(day) }
    val week = remember(day, zone) { ZineCompiler.weekWindow(day, zone) }
    val state by app.zineStore.flow.collectAsStateWithLifecycle()
    val privateCheckIns = LocalMedicationPrivacy.current
    val medication by app.medicationStore.flow.collectAsStateWithLifecycle(initialValue = MedicationState())
    val rewards by app.rewardStore.flow.collectAsStateWithLifecycle(initialValue = RewardState())
    var memoryError by remember { mutableStateOf(false) }
    val source = remember(app) {
        app.memoryStore.flow.catch {
            memoryError = true
            Log.w("Journal", "Memory unavailable", it)
        }
    }
    val memory by source.collectAsStateWithLifecycle(initialValue = MemoryState(enabled = false))
    val stickySource = remember(app) {
        app.stickyNoteStore.flow.catch {
            Log.w("Journal", "Sticky notes unavailable", it)
        }
    }
    val stickyState by stickySource.collectAsStateWithLifecycle(initialValue = StickyNoteState())
    LaunchedEffect(app) {
        try {
            app.stickyNoteStore.read()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("Journal", "Sticky notes unavailable", error)
        }
    }
    var messages by remember(week.id) { mutableStateOf<List<ZineMessageRow>?>(null) }
    var chatError by remember(week.id) { mutableStateOf(false) }
    LaunchedEffect(week) {
        messages = try {
            app.database.messageDao().zineMessagesBetween(week.startEpochMs, week.endEpochMs)
        } catch (error: SQLiteException) {
            Log.w("Journal", "Chat unavailable", error)
            chatError = true
            emptyList()
        }
    }
    val progress = remember(day, messages, memory, medication, rewards) {
        ZineCompiler.draftProgress(day, messages.orEmpty(), memory, medication, rewards, zone)
    }
    fun includes(at: Long): Boolean = at >= week.startEpochMs && at <= week.endEpochMs && (weekly || at.localDate(zone) == page)
    val entries = remember(page, weekly, memory) {
        if (!memory.enabled) emptyList() else memory.entries.filter { includes(ZineCompiler.effectiveCreatedAt(it)) }
            .sortedByDescending(ZineCompiler::effectiveCreatedAt)
    }
    val turns = remember(page, weekly, messages) {
        messages.orEmpty().filter { includes(it.createdAt) && it.role.equals("user", true) }
    }
    val topics = remember(turns) { turns.asReversed().distinctBy { it.conversationId } }
    val issue = state.issues.find { it.id == week.id }
    val finalized = rememberIssueFinalized(issue)
    val frozenExcerpts = remember(finalized, issue?.excerpts) {
        if (finalized) issue?.excerpts.orEmpty().mapTo(hashSetOf()) { it.id } else emptySet()
    }
    val weekClips = state.excerptsFor(week.id)
    val clips = remember(page, weekly, weekClips, privateCheckIns) {
        weekClips.filter { weekly || includes(it.createdAt) }.map { if (privateCheckIns) it.checkInCopy() else it }
    }
    val stickyNotes = remember(page, weekly, week, stickyState.notes, zone) {
        if (weekly) stickyNotesForJournalWeek(stickyState.notes, week, zone)
        else stickyNotesForJournalDate(stickyState.notes, page, zone)
    }
    val scrapDates = remember(week.id, weekClips, state.clippedPolaroids, stickyState.notes, zone) {
        buildSet {
            weekClips.forEach { add(it.createdAt.localDate(zone)) }
            state.clippedPolaroids.filter { it.weekId == week.id }.forEach { add(it.createdAt.localDate(zone)) }
            addAll(stickyNoteJournalDatesInWeek(stickyState.notes, week, zone))
        }
    }
    val rewardLabel = stringResource(R.string.journal_reward)
    val art = remember(weekly, page, state.clippedPolaroids, progress.days, rewardLabel, privateCheckIns) {
        state.clippedPolaroids.filter { it.weekId == week.id && (weekly || includes(it.createdAt)) }
            .sortedByDescending { it.createdAt }.map { it.imageFile to if (privateCheckIns) it.title.checkInText() else it.title } +
            progress.days.filter { weekly || it.date == page }
                .mapNotNull { slot -> slot.rewardFile?.let { it to rewardLabel } }
    }
    var removing by remember(week.id, finalized) { mutableStateOf<ZineExcerpt?>(null) }
    var picture by remember(art) { mutableStateOf<Pair<String, String>?>(null) }
    PageGuide(TourChapter.JOURNAL, ready = !weekly && messages != null && !chatError && !memoryError &&
        picture == null && removing == null)
    val stamped = progress.days.any { it.hasMed && (weekly || it.date == page) }
    val hasItems = turns.isNotEmpty() || entries.isNotEmpty() || clips.isNotEmpty() || art.isNotEmpty() || stickyNotes.isNotEmpty()
    LaunchedEffect(page, weekly, hasItems, stamped) {
        if (!weekly && page == day && (hasItems || stamped)) context.journalPrefs().edit().putString("seen_day", day.toString()).apply()
    }
    val summary = if (weekly) emptyList() else {
        listOfNotNull(
            if (turns.isNotEmpty()) stringResource(R.string.daily_turns, turns.size) else null,
            if (stickyNotes.isNotEmpty()) "${stringResource(R.string.sticky_board_title)} ${stickyNotes.size}" else null,
            if (clips.isNotEmpty()) stringResource(R.string.daily_clips, clips.size) else null,
            if (entries.isNotEmpty()) stringResource(R.string.daily_memories, entries.size) else null,
            if (art.isNotEmpty()) stringResource(R.string.daily_pictures, art.size) else null,
            if (stamped) stringResource(R.string.zine_draft_day_med) else null,
        )
    }
    var allStickyNotes by rememberSaveable(page, weekly) { mutableStateOf(false) }
    var allTopics by rememberSaveable(page, weekly) { mutableStateOf(false) }
    var allEntries by rememberSaveable(page, weekly) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().paper().pointerInput(Unit) { detectTapGestures { } }
        .statusBarsPadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (!weekly) DailyTopBar(page == day, onBack, onOpenShelf)
        else Row(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TopBarCircleButton(AppIcons.ChevronLeft, stringResource(R.string.action_back), onBack)
            Text(stringResource(R.string.journal_draft),
                Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            TextButton(onClick = onOpenShelf) { Text(stringResource(R.string.journal_shelf)) }
        }
        key(weekly, page) {
            LazyColumn(Modifier.widthIn(max = 600.dp).fillMaxSize(),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(JournalItemSpacing)) {
                if (!weekly) {
                    item { DailyPostcard(page, page == day, summary) }
                    item { DailyWeek(progress, state.settings, page, scrapDates, onPage = { page = it }) }
                } else item {
                    val schedule = zineDeliveryScheduleLabel(state.settings, medication.enabled)
                    val lastWeek = week.end < LocalDate.now(zone)
                    val caption = when {
                        issue != null -> stringResource(R.string.journal_made, issue.vol)
                        !state.settings.autoBind -> stringResource(R.string.journal_manual)
                        lastWeek && state.settings.waitForMedication && medication.enabled -> stringResource(R.string.journal_waiting)
                        else -> stringResource(R.string.journal_plan, schedule)
                    }
                    Column(Modifier.fillMaxWidth().hardShadow(ZineCardShape, offsetX = 2.dp, offsetY = 3.dp)
                        .background(colors.card, ZineCardShape).border(1.dp, colors.outline, ZineCardShape)
                        .padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(week.dateRange, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold)
                            ZineSeasonArt(week.end.toString(), Modifier.size(42.dp))
                        }
                        Text(stringResource(R.string.journal_summary, turns.size, entries.size, art.size),
                            style = MaterialTheme.typography.bodyMedium)
                        WeeklyDraftStampBoard(progress, state.settings)
                        Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        when {
                            issue != null -> Button(onClick = { onOpenIssue(issue.id) }) {
                                Text(stringResource(R.string.journal_open_issue, issue.vol))
                            }
                            else -> {
                                Text(stringResource(R.string.journal_draft_hint), style = MaterialTheme.typography.bodySmall)
                                Button(onClick = { onBind(lastWeek) }) { Text(stringResource(R.string.journal_bind)) }
                            }
                        }
                    }
                }
                if (messages == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                if (chatError) item { Text(stringResource(R.string.journal_chat_error), color = MaterialTheme.colorScheme.error) }
                if (memoryError) item { Text(stringResource(R.string.journal_memory_error), color = MaterialTheme.colorScheme.error) }
                if (!hasItems && messages != null && !chatError && !memoryError) item {
                    if (!weekly) DailyLetter(page == day, stamped, onBack)
                    else if (!stamped) Text(stringResource(R.string.journal_preview_empty),
                        Modifier.padding(8.dp), style = MaterialTheme.typography.bodyLarge)
                }
                if (clips.isNotEmpty()) {
                    item { JournalHeading(weekly, R.string.journal_notes, clips.size) }
                    if (clips.any { it.id in frozenExcerpts }) item {
                        Text(stringResource(R.string.zine_issue_finalized), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(clips, key = { "note-" + it.id }) { clip ->
                        val remove: (() -> Unit)? = if (clip.id in frozenExcerpts) null else ({ removing = clip })
                        if (!weekly) {
                            ScrapNote(clip, onChat, remove)
                            return@items
                        }
                        val paper = listOf(0xFFFFE7AA, 0xFFFFD7E1, 0xFFD2E9FF, 0xFFDAF1D7)
                        val ink = Color(0xFF3B342F)
                        Row(Modifier.fillMaxWidth().background(Color(paper[clip.color.coerceIn(0, 3)]), ZineInnerCardShape)
                            .padding(start = 14.dp, top = 8.dp, bottom = 10.dp)) {
                            Column(Modifier.weight(1f).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                JournalStickerText(clip.text, color = ink)
                                if (clip.note.isNotBlank()) JournalStickerText(clip.note, color = ink.copy(alpha = .78f),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold))
                                JournalExcerptSource(clip.source, ink, onChat)
                            }
                            if (remove != null) IconButton(onClick = remove) {
                                Icon(AppIcons.Trash, stringResource(R.string.action_delete), Modifier.size(18.dp), tint = ink)
                            }
                        }
                    }
                }
                if (stickyNotes.isNotEmpty()) {
                    item { JournalStickyHeading(weekly, stickyNotes.size) }
                    journalStickyWall(stickyNotes, allStickyNotes, privateCheckIns, zone)
                    if (stickyNotes.size > JournalStickyPreviewCount) {
                        item { MoreButton(allStickyNotes, stickyNotes.size) { allStickyNotes = !allStickyNotes } }
                    }
                }
                if (art.isNotEmpty()) {
                    item { JournalHeading(weekly, R.string.journal_gallery, art.size) }
                    items(art.chunked(2)) { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            pair.forEachIndexed { index, image ->
                                if (!weekly) {
                                    ScrapPicture(image, index == 1, Modifier.weight(1f)) { picture = image }
                                    return@forEachIndexed
                                }
                                Column(Modifier.weight(1f).clip(ZineInnerCardShape).background(colors.card)
                                    .clickable { picture = image }.padding(7.dp)) {
                                    val bitmap = rememberZineImage(image.first, 480)
                                    if (bitmap != null) Image(bitmap, stringResource(R.string.journal_open_painting),
                                        Modifier.fillMaxWidth().aspectRatio(1.25f).clip(ZineSmallCardShape),
                                        contentScale = ContentScale.Crop)
                                    Text(image.second, Modifier.padding(6.dp), style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(if (weekly) 1f else .52f))
                        }
                    }
                }
                if (entries.isNotEmpty()) {
                    item { JournalHeading(weekly, R.string.journal_memory, entries.size) }
                    items(if (allEntries) entries else entries.take(3)) { entry ->
                        val content = if (privateCheckIns) entry.content.checkInText() else entry.content
                        JournalLink(content, if (weekly) null else ZineCompiler.effectiveCreatedAt(entry),
                            memory = true) { onMemory(entry.id) }
                    }
                    if (entries.size > 3) item { MoreButton(allEntries, entries.size) { allEntries = !allEntries } }
                }
                if (topics.isNotEmpty()) {
                    item { JournalHeading(weekly, R.string.journal_chat, topics.size) }
                    items(if (allTopics) topics else topics.take(3)) { row ->
                        val content = if (privateCheckIns) row.content.checkInText() else row.content
                        JournalLink(content.ifBlank { stringResource(R.string.journal_chat_pic) },
                            if (weekly) null else row.createdAt, memory = false) {
                            onChat(row.conversationId, row.id)
                        }
                    }
                    if (topics.size > 3) item { MoreButton(allTopics, topics.size) { allTopics = !allTopics } }
                }
                if (!weekly && page == day && hasItems) item {
                    Text(stringResource(R.string.journal_ready), Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    removing?.let { entry ->
        val scope = rememberCoroutineScope()
        var deleting by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        AppConfirmDialog(stringResource(R.string.journal_remove),
            stringResource(if (failed) R.string.journal_remove_failed else R.string.journal_remove_body),
            stringResource(R.string.action_delete), onDismiss = { if (!deleting) removing = null }, onConfirm = {
                if (!deleting) {
                    deleting = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { app.zineStore.removeExcerpt(entry) }
                            removing = null
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: ZineFinalizedException) {
                            removing = null
                            Toast.makeText(context, R.string.zine_issue_finalized, Toast.LENGTH_SHORT).show()
                        } catch (error: Exception) {
                            Log.w("Journal", "Could not remove excerpt", error)
                            failed = true
                        } finally {
                            deleting = false
                        }
                    }
                }
            }, destructive = true)
    }
    picture?.let { image ->
        Dialog(onDismissRequest = { picture = null }) {
            val bitmap = rememberZineImage(image.first, 1600)
            if (bitmap != null) Image(bitmap, image.second, Modifier.fillMaxWidth().clickable { picture = null })
            else TextButton(onClick = { picture = null }) { Text(stringResource(R.string.action_back)) }
        }
    }
}

@Composable
private fun JournalStickyHeading(weekly: Boolean, count: Int) {
    if (weekly) {
        Text(
            stringResource(R.string.sticky_board_title) + "  ·  " + count,
            Modifier.padding(top = 6.dp),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        return
    }
    val highlight = Color(0xFFE8B45A)
    Row(
        Modifier.fillMaxWidth().padding(top = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            AppIcons.Pin,
            null,
            Modifier.size(21.dp).rotate(-11f),
            tint = if (LocalIsDarkTheme.current) highlight else Color.Black.copy(alpha = .72f),
        )
        Text(
            stringResource(R.string.sticky_board_title),
            Modifier.marker(highlight.copy(alpha = .48f)),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            "× $count",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun JournalHeading(weekly: Boolean, label: Int, count: Int) {
    if (!weekly) return ScrapHeading(label, count)
    Text(stringResource(label) + "  ·  " + count, Modifier.padding(top = 6.dp),
        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
}

@Composable
private fun JournalLink(text: String, time: Long?, memory: Boolean, onClick: () -> Unit) {
    if (time != null) return ScrapLink(time, text, memory, onClick)
    Row(Modifier.fillMaxWidth().clip(ZineInnerCardShape).background(LocalChatColors.current.card)
        .clickable(onClick = onClick).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        JournalStickerText(text, Modifier.weight(1f), maxLines = 3)
        Icon(AppIcons.ChevronRight, null, Modifier.size(18.dp))
    }
}

@Composable
private fun MoreButton(expanded: Boolean, count: Int, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Text(if (expanded) stringResource(R.string.journal_less) else stringResource(R.string.journal_more, count))
    }
}
