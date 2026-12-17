package com.simplechat.app.zine

import android.content.Context
import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.simplechat.app.AppContainer
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteRules
import com.simplechat.app.notes.StickyNoteState
import com.simplechat.app.notes.StickyNoteStatus
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first

internal fun Context.journalPrefs() = getSharedPreferences("journal_display", Context.MODE_PRIVATE)

internal data class JournalEntry(
    val date: LocalDate,
    val weekly: Boolean,
    val issue: ZineIssue? = null,
    val unread: Boolean = false,
)

internal fun journalForDate(
    today: LocalDate,
    state: ZineState,
    medication: MedicationState,
    zone: ZoneId = ZoneId.systemDefault(),
): JournalEntry {
    val settings = state.settings
    val waiting = settings.waitForMedication && medication.enabled
    val monday = !waiting && settings.isMondayMorningDelivery
    val scheduled = when {
        !settings.autoBind -> null
        today.dayOfWeek == DayOfWeek.SUNDAY && !monday -> today
        today.dayOfWeek == DayOfWeek.MONDAY && monday -> today.minusDays(1)
        today.dayOfWeek == DayOfWeek.MONDAY && waiting -> {
            val sunday = today.minusDays(1)
            val lastId = ZineCompiler.weekWindow(sunday, zone).id
            val fallback = ZineScheduler.medicationFallbackTrigger(sunday, today.atStartOfDay(zone), medication)
            sunday.takeIf { fallback.toLocalDate() == today && state.issues.none { it.id == lastId && it.autoBound } }
        }
        else -> null
    }
    // 补发或手动出刊也算当天发布。周一出刊对应刚结束的一周。
    val published = state.issues.filter { it.createdAt > 0L && it.createdAt.localDate(zone) == today }
        .maxByOrNull { it.createdAt }
    val scheduledIssue = scheduled?.let { day ->
        val id = ZineCompiler.weekWindow(day, zone).id
        state.issues.firstOrNull { it.id == id }
    }
    val issue = scheduledIssue ?: published
    return JournalEntry(scheduled ?: today, scheduled != null || issue != null, issue)
}

internal fun Long.localDate(zone: ZoneId) = Instant.ofEpochMilli(this).atZone(zone).toLocalDate()

internal fun ZineIssue.seenKey() = "$id/$createdAt"

internal fun ZineState.hasDayEntry(date: LocalDate, zone: ZoneId): Boolean {
    val week = ZineCompiler.weekWindow(date, zone).id
    return excerptsFor(week).any { it.createdAt.localDate(zone) == date } ||
        clippedPolaroids.any { it.weekId == week && it.createdAt.localDate(zone) == date }
}

internal fun StickyNote.matchesJournalDate(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Boolean {
    if (!StickyNoteRules.isLive(this)) return false
    if (StickyNoteRules.normalizeContent(content).isEmpty()) return false
    return (createdAt > 0L && createdAt.localDate(zone) == date) ||
        (updatedAt > 0L && updatedAt.localDate(zone) == date) ||
        (dueAt != null && dueAt > 0L && dueAt.localDate(zone) == date)
}

internal fun StickyNoteState.hasDayEntry(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Boolean =
    notes.any { it.matchesJournalDate(date, zone) }

internal fun stickyNotesForJournalDate(
    notes: List<StickyNote>,
    date: LocalDate,
    zone: ZoneId = ZoneId.systemDefault(),
): List<StickyNote> = sortJournalStickyNotes(notes.filter { it.matchesJournalDate(date, zone) })

internal fun stickyNotesForJournalWeek(
    notes: List<StickyNote>,
    window: ZineCompiler.WeekWindow,
    zone: ZoneId = ZoneId.systemDefault(),
): List<StickyNote> = sortJournalStickyNotes(
    notes.filter { note ->
        if (!StickyNoteRules.isLive(note)) return@filter false
        if (StickyNoteRules.normalizeContent(note.content).isEmpty()) return@filter false
        (note.createdAt > 0L && note.createdAt in window.startEpochMs..window.endEpochMs) ||
            (note.updatedAt > 0L && note.updatedAt in window.startEpochMs..window.endEpochMs) ||
            (note.dueAt != null && note.dueAt > 0L && note.dueAt in window.startEpochMs..window.endEpochMs)
    },
)

internal fun stickyNoteJournalDatesInWeek(
    notes: List<StickyNote>,
    window: ZineCompiler.WeekWindow,
    zone: ZoneId = ZoneId.systemDefault(),
): Set<LocalDate> = buildSet {
    for (note in notes) {
        if (!StickyNoteRules.isLive(note) || StickyNoteRules.normalizeContent(note.content).isEmpty()) continue
        if (note.createdAt > 0L && note.createdAt in window.startEpochMs..window.endEpochMs) {
            add(note.createdAt.localDate(zone))
        }
        if (note.updatedAt > 0L && note.updatedAt in window.startEpochMs..window.endEpochMs) {
            add(note.updatedAt.localDate(zone))
        }
        val due = note.dueAt
        if (due != null && due > 0L && due in window.startEpochMs..window.endEpochMs) {
            add(due.localDate(zone))
        }
    }
}

private fun sortJournalStickyNotes(notes: List<StickyNote>): List<StickyNote> = notes.sortedWith(
    compareBy<StickyNote> { it.status == StickyNoteStatus.DONE }
        .thenBy { it.dueAt ?: Long.MAX_VALUE }
        .thenByDescending { maxOf(it.updatedAt, it.createdAt) }
        .thenByDescending { it.createdAt }
        .thenBy { it.id },
)

@Composable
internal fun rememberCoverLocked(issue: ZineIssue?): Boolean {
    if (issue == null) return false
    return issue.coverLockedByUser || rememberCoverFinalized(issue)
}

@Composable
internal fun rememberCoverFinalized(issue: ZineIssue): Boolean {
    val deadline = issue.coverLockAt
    val owner = LocalLifecycleOwner.current
    var locked by remember(deadline) { mutableStateOf(System.currentTimeMillis() >= deadline) }
    if (!locked) LaunchedEffect(owner, deadline) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            delay((deadline - System.currentTimeMillis()).coerceAtLeast(0L))
            locked = true
        }
    }
    return locked
}

@Composable
internal fun rememberJournalEntry(container: AppContainer): JournalEntry {
    val prefs = LocalContext.current.journalPrefs()
    val owner = LocalLifecycleOwner.current
    val state by container.zineStore.flow.collectAsStateWithLifecycle()
    val medication by container.medicationStore.flow.collectAsStateWithLifecycle(initialValue = MedicationState())
    var today by remember { mutableStateOf(LocalDate.now()) }
    var zone by remember { mutableStateOf(ZoneId.systemDefault()) }
    var lastDay by remember { mutableStateOf<String?>(null) }
    var lastIssue by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            lastDay = prefs.getString("seen_day", null)
            lastIssue = prefs.getString("seen_issue", null)
            while (true) {
                zone = ZoneId.systemDefault()
                today = LocalDate.now(zone)
                val midnight = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                delay((midnight - System.currentTimeMillis()).coerceAtLeast(1L))
            }
        }
    }
    val target = remember(today, zone, state, medication) { journalForDate(today, state, medication, zone) }
    if (target.weekly) {
        val issue = target.issue
        val ready = issue != null && (issue.sealed || issue.createdAt.localDate(zone) == today)
        return target.copy(unread = ready && issue.seenKey() != lastIssue)
    }
    if (lastDay == today.toString()) return target
    val memoryFlow = remember(container) {
        container.memoryStore.flow.catch { Log.w("Journal", "Memory unavailable for daily badge", it) }
    }
    val memory by memoryFlow.collectAsStateWithLifecycle(initialValue = MemoryState(enabled = false))
    val stickyFlow = remember(container) {
        container.stickyNoteStore.flow.catch { Log.w("Journal", "Sticky notes unavailable for daily badge", it) }
    }
    val stickyNotes by stickyFlow.collectAsStateWithLifecycle(initialValue = StickyNoteState())
    LaunchedEffect(container) {
        try {
            container.stickyNoteStore.read()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("Journal", "Sticky notes unavailable for daily badge", error)
        }
    }
    val saved = remember(today, zone, medication, memory, state, stickyNotes) {
        today in medication.records || state.hasDayEntry(today, zone) ||
            stickyNotes.hasDayEntry(today, zone) ||
            (memory.enabled && memory.entries.any { ZineCompiler.effectiveCreatedAt(it).localDate(zone) == today })
    }
    if (saved) return target.copy(unread = true)

    // 仅在今天还没有内容且未读时观察。找到第一条有效消息后即停止，不跟踪后续逐字写入。
    var chatted by remember(today, zone) { mutableStateOf(false) }
    LaunchedEffect(today, zone, owner) {
        val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                chatted = false
                container.database.invalidationTracker.createFlow("messages").conflate().first {
                    val rows = container.database.messageDao().zineMessagesBetween(start, end)
                    rows.any { row -> row.role.equals("user", true) }
                }
                chatted = true
            } catch (error: SQLiteException) {
                Log.w("Journal", "Chat unavailable for daily badge", error)
            }
        }
    }
    return target.copy(unread = chatted)
}
