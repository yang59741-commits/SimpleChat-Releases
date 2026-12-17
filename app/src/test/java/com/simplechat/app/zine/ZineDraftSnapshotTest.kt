package com.simplechat.app.zine

import com.simplechat.app.db.ZineMessageRow
import com.simplechat.app.medication.MedicationRecord
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardImage
import com.simplechat.app.medication.RewardState
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryState
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ZineDraftSnapshotTest {
    @get:Rule val temporary = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 12, 4)
    private val yesterday = today.minusDays(1)
    private val message = ZineMessageRow("m1", "c1", "user", "hello", null, timestamp(today))
    private val memory = MemoryEntry(content = "A note", createdAt = timestamp(yesterday))

    @Test
    fun rebuildRestoresSameWeekStampsBeforeMessagesAndMemoriesLoad() {
        val filesDir = temporary.newFolder()
        val store = ZineStore(filesDir)
        val actual = progress(messages = listOf(message), memoryState = MemoryState(entries = listOf(memory)))
        store.cacheWeekMessages(actual.window.id, listOf(message))
        store.updateDraftSnapshot(ZineDraftSnapshot.from(actual))

        val rebuilt = ZineStore(filesDir)
        assertNull(rebuilt.cachedWeekMessages(actual.window.id))
        val medicationDay = today.minusDays(2)
        val initial = progress(
            medicationState = MedicationState(records = mapOf(medicationDay to MedicationRecord(timestamp(medicationDay), "photo.jpg"))),
            rewardState = RewardState(images = mapOf(medicationDay to RewardImage("reward.jpg", "milestone-7"))),
            snapshot = rebuilt.read().draftSnapshot,
        )
        assertEquals(1, initial.stampedCount)
        assertTrue(initial.days.single { it.isToday }.let { !it.stamped && it.hasChat && !it.hasMed })
        assertTrue(initial.days.single { it.date == yesterday }.let { !it.stamped && it.hasMemory })
        assertTrue(initial.days.single { it.date == medicationDay }.let { it.stamped && it.hasMed && it.milestone })
    }

    @Test
    fun savedDaysAreIgnoredForAnEarlierDateAndForANewWeek() {
        val filesDir = temporary.newFolder()
        val store = ZineStore(filesDir)
        store.updateDraftSnapshot(ZineDraftSnapshot.from(progress(messages = listOf(message))))
        val snapshot = ZineStore(filesDir).read().draftSnapshot

        val earlier = progress(date = yesterday, snapshot = snapshot)
        assertEquals(0, earlier.stampedCount)
        assertFalse(earlier.days.any { it.hasChat })
        val nextWeek = progress(date = today.plusWeeks(1), snapshot = snapshot)
        assertEquals(0, nextWeek.stampedCount)
        assertFalse(nextWeek.days.any { it.hasChat })
    }

    @Test
    fun confirmedEmptyResultsReplaceSavedStampsOnDisk() {
        val filesDir = temporary.newFolder()
        val original = ZineStore(filesDir)
        original.updateDraftSnapshot(ZineDraftSnapshot.from(progress(messages = listOf(message))))

        val rebuilt = ZineStore(filesDir)
        val weekId = progress().window.id
        assertTrue(progress(snapshot = rebuilt.read().draftSnapshot).days.single { it.isToday }.hasChat)
        rebuilt.cacheWeekMessages(weekId, emptyList())
        val reconciled = progress(messages = checkNotNull(rebuilt.cachedWeekMessages(weekId)))
        assertFalse(reconciled.days.single { it.isToday }.hasChat)
        rebuilt.updateDraftSnapshot(ZineDraftSnapshot.from(reconciled))

        val nextLaunch = progress(snapshot = ZineStore(filesDir).read().draftSnapshot)
        assertFalse(nextLaunch.days.single { it.isToday }.hasChat)
    }

    @Test
    fun sameStampedDaysDoNotRewriteTheStateFile() {
        val store = ZineStore(temporary.newFolder())
        val snapshot = ZineDraftSnapshot.from(progress(messages = listOf(message)))
        store.updateDraftSnapshot(snapshot)
        val stateFile = store.dir.resolve("zine_state.json")
        assertTrue(stateFile.setLastModified(1_700_000_000_000L))
        val previousWrite = stateFile.lastModified()

        store.updateDraftSnapshot(snapshot)
        val sameDays = progress(messages = listOf(message, message.copy(id = "m2")))
        assertEquals(2, sameDays.weekChatTurns)
        store.updateDraftSnapshot(ZineDraftSnapshot.from(sameDays))

        assertEquals(previousWrite, stateFile.lastModified())
    }

    @Test
    fun legacyJsonLoadsAndSettingsWritesPreserveTheNewSnapshot() {
        val filesDir = temporary.newFolder()
        val directory = File(filesDir, "zine").apply { mkdirs() }
        directory.resolve("zine_state.json").writeText("""{"settings":{"deliveryTime":"20:30"}}""")
        val store = ZineStore(filesDir)
        assertEquals("20:30", store.read().settings.deliveryTime)
        assertNull(store.read().draftSnapshot)

        val snapshot = ZineDraftSnapshot.from(progress(messages = listOf(message)))
        store.updateDraftSnapshot(snapshot)
        store.updateSettings { it.copy(deliveryTime = "22:00") }

        val rebuilt = ZineStore(filesDir).read()
        assertEquals("22:00", rebuilt.settings.deliveryTime)
        assertEquals(snapshot, rebuilt.draftSnapshot)
    }

    private fun timestamp(day: LocalDate): Long = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    private fun progress(
        date: LocalDate = today,
        messages: List<ZineMessageRow> = emptyList(),
        memoryState: MemoryState = MemoryState(),
        medicationState: MedicationState = MedicationState(),
        rewardState: RewardState = RewardState(),
        snapshot: ZineDraftSnapshot? = null,
    ): ZineDraftProgress = ZineCompiler.draftProgress(
        today = date,
        messages = messages,
        memoryState = memoryState,
        medicationState = medicationState,
        rewardState = rewardState,
        zone = zone,
        snapshot = snapshot,
    )
}
