package com.simplechat.app.zine

import com.simplechat.app.data.BackupZine
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.ui.chat.MessageRole
import com.simplechat.app.ui.chat.UiMessage
import com.simplechat.app.ui.chat.clipChatExcerpt
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JournalEntryTest {
    @get:Rule val dir = TemporaryFolder()
    private val sunday = LocalDate.of(2026, 12, 13)
    private val monday = sunday.plusDays(1)
    private val saturday = sunday.minusDays(1)
    private val zone = ZoneId.systemDefault()
    private val window = ZineCompiler.weekWindow(sunday)
    private val off = MedicationState()
    private val morning = ZineSettings(deliveryTime = ZineSettings.DELIVERY_MONDAY_MORNING)
    private fun noon(day: LocalDate) = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    private fun issue(date: LocalDate = sunday) = ZineIssue(
        window.id, 1, "", window.start.toString(), window.end.toString(), "", "", "", "Test", "",
        createdAt = noon(date), autoBound = true,
    )

    @Test fun sundayDraftChangesToReaderWhenBound() {
        val state = ZineState()
        assertFalse(journalForDate(saturday, state, off).weekly)
        assertTrue(journalForDate(sunday, state, off).weekly)
        assertNull(journalForDate(sunday, state, off).issue)
        val published = state.copy(issues = listOf(issue()))
        assertEquals(issue(), journalForDate(sunday, published, off).issue)
        assertFalse(journalForDate(monday, published, off).weekly)
    }

    @Test fun mondayBelongsToThePreviousWeekIncludingAcrossNewYear() {
        val state = ZineState(settings = morning)
        assertFalse(journalForDate(sunday, state, off).weekly)
        assertEquals(sunday, journalForDate(monday, state, off).date)
        val first = LocalDate.of(2024, 1, 1)
        assertEquals("2023-W52", ZineCompiler.weekWindow(journalForDate(first, state, off).date).id)
        val arrived = state.copy(issues = listOf(issue(monday)))
        assertEquals(window.id, journalForDate(monday, arrived, off).issue?.id)
    }

    @Test fun sundayCheckInHasPriorityAndMondayFallbackDoesNotRepeatABoundIssue() {
        val med = MedicationState(enabled = true, reminderTime = LocalTime.of(23, 0), graceHours = 3)
        val state = ZineState(settings = morning)
        assertTrue(journalForDate(sunday, state, med).weekly)
        assertTrue(journalForDate(monday, state, med).weekly)
        assertFalse(journalForDate(monday, state.copy(issues = listOf(issue())), med).weekly)
        assertEquals(issue(monday), journalForDate(monday, state.copy(issues = listOf(issue(monday))), med).issue)
    }

    @Test fun manualModeShowsDailyUnlessAPublicationActuallyArrivedToday() {
        val manual = ZineState(settings = ZineSettings(autoBind = false))
        assertFalse(journalForDate(sunday, manual, off).weekly)
        val actual = issue(saturday).copy(autoBound = false)
        val published = manual.copy(issues = listOf(actual))
        assertEquals(actual, journalForDate(saturday, published, off).issue)
        assertFalse(journalForDate(sunday, published, off).weekly)
    }

    @Test fun excerptChangesFromDraftToBoundWithoutDuplicatingAndCanBeRemoved() {
        val folder = dir.newFolder()
        val source = ZineStore(folder)
        source.clipExcerpt("  evening  ", " note ", 3, noon(saturday))
        val loaded = ZineStore(folder)
        val entry = loaded.read().pendingExcerpts.single()
        assertEquals("evening", entry.text)
        assertEquals("note", entry.note)
        assertTrue(loaded.read().hasDayEntry(saturday, zone))
        assertFalse(loaded.read().hasDayEntry(sunday, zone))
        val editable = issue().copy(createdAt = System.currentTimeMillis())
        loaded.saveIssue(editable)
        assertTrue(loaded.read().pendingExcerpts.isEmpty())
        loaded.clipExcerpt("after binding", "", 0, noon(sunday))
        loaded.saveIssue(editable)
        assertEquals(listOf("after binding", "evening"), loaded.read().issues.single().excerpts.map { it.text })
        val stale = loaded.read().issues.single()
        loaded.removeExcerpt(entry)
        loaded.saveIssue(stale)
        val rebuilt = ZineStore(folder)
        assertEquals("after binding", rebuilt.read().excerptsFor(window.id).single().text)
        assertFalse(rebuilt.read().hasDayEntry(saturday, zone))
        rebuilt.deleteIssue(window.id)
        assertTrue(rebuilt.read().excerptsFor(window.id).isEmpty())
    }

    @Test fun failedWriteKeepsPreviousExcerptsAndAllowsRetry() {
        val folder = dir.newFolder()
        val store = ZineStore(folder)
        store.clipExcerpt("original", "note", 1, noon(saturday))
        val original = store.read().pendingExcerpts.single()
        val blocker = store.dir.resolve("zine_state.json.tmp")
        assertTrue(blocker.mkdir())
        assertThrows(IOException::class.java) { store.clipExcerpt("second", "", 0, noon(sunday)) }
        assertThrows(IOException::class.java) { store.removeExcerpt(original) }
        assertEquals(listOf(original), store.flow.value.pendingExcerpts)
        assertEquals(listOf(original), ZineStore(folder).read().pendingExcerpts)
        assertTrue(blocker.delete())
        store.clipExcerpt("second", "", 0, noon(sunday))
        assertEquals(listOf("second", "original"), ZineStore(folder).read().pendingExcerpts.map { it.text })
    }

    @Test fun chatClipsLinkToTheChosenVersionAndProtectTheOriginalTitle() = runBlocking {
        val folder = dir.newFolder()
        val message = UiMessage(
            id = "assistant-2", role = MessageRole.ASSISTANT, content = "完整回复",
            variantIndex = 1, variantCount = 3, createdAt = noon(sunday),
        )
        ZineStore(folder).clipChatExcerpt("chat", "私密打卡记录", message, "回复", "批注", 2)
        val saved = ZineStore(folder).read().pendingExcerpts.single()
        assertEquals("回复", saved.text)
        val source = ZineExcerptSource("chat", message.id, 1, "assistant", message.createdAt, conversationTitle = "私密打卡记录")
        assertEquals(source, saved.source)
        assertEquals(source.copy(conversationTitle = "打卡记录"), saved.checkInCopy().source)
    }

    @Test fun sourceVersionSurvivesReloadAndRebindingWhileOlderEntriesHaveNoLink() {
        val folder = dir.newFolder()
        val store = ZineStore(folder)
        val origin = ZineExcerptSource("chat", "variant-b", 1, "assistant", noon(saturday))
        store.clipExcerpt("excerpt", "", 2, noon(sunday), origin)
        val loaded = ZineStore(folder)
        assertEquals(origin, loaded.saveIssue(issue()).excerpts.single().source)
        loaded.saveIssue(issue())
        assertEquals(origin, ZineStore(folder).read().issues.single().excerpts.single().source)
        val legacy = """{"id":"old","weekId":"2026-W50","text":"old","note":"","color":0,"createdAt":1}"""
        assertNull(Json.decodeFromString<ZineExcerpt>(legacy).source)
    }

    @Test fun importedExcerptsStayInJournalWithoutChangingAnAlreadyFinalIssue() {
        val folder = dir.newFolder()
        val store = ZineStore(folder)
        val frozen = issue().copy(createdAt = 1L)
        val entry = ZineExcerpt("new", window.id, "note", "", 0, noon(saturday))
        store.restore(listOf(frozen), null)
        repeat(2) { store.restore(emptyList(), null, incomingExcerpts = listOf(entry)) }
        val loaded = ZineStore(folder).read()
        assertEquals(frozen, loaded.issues.single())
        assertEquals(listOf(entry), loaded.excerptsFor(window.id))
        val restored = ZineStore(dir.newFolder())
        restored.restore(loaded.issues, null, incomingExcerpts = loaded.pendingExcerpts)
        assertEquals(frozen, restored.read().issues.single())
        assertEquals(listOf(entry), restored.read().pendingExcerpts)
    }

    @Test fun bothDraftAndBoundBackupMergeByIdAndLegacyBackupRemainsReadable() {
        assertTrue(Json.decodeFromString<BackupZine>("{}").pendingExcerpts.isEmpty())
        val entry = ZineExcerpt("id", window.id, "private note", "annotation", 2, noon(saturday),
            ZineExcerptSource("chat", "version-2", 1, "assistant", noon(saturday)))
        val raw = Json.encodeToString(BackupZine(pendingExcerpts = listOf(entry)))
        val backup = Json.decodeFromString<BackupZine>(raw)
        val store = ZineStore(dir.newFolder())
        store.restore(emptyList(), null, incomingExcerpts = backup.pendingExcerpts)
        store.restore(listOf(issue().copy(createdAt = System.currentTimeMillis())), null)
        store.restore(emptyList(), null, incomingExcerpts = backup.pendingExcerpts)
        assertTrue(store.read().pendingExcerpts.isEmpty())
        assertEquals(entry, store.read().issues.single().excerpts.single())
    }
}
