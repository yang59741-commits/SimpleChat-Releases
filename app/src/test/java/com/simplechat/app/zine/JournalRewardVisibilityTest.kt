package com.simplechat.app.zine

import com.simplechat.app.medication.MedicationRecord
import com.simplechat.app.medication.MedicationRetention
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardImage
import com.simplechat.app.medication.RewardState
import com.simplechat.app.medication.WeatherKind
import com.simplechat.app.medication.WeatherNow
import com.simplechat.app.memory.MemoryState
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JournalRewardVisibilityTest {
    @get:Rule val temporary = TemporaryFolder()
    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = LocalDate.of(2026, 12, 11)
    private val window = ZineCompiler.weekWindow(day, zone)
    private val afterMidnight = day.plusDays(1).atTime(0, 15).atZone(zone).toInstant().toEpochMilli()
    private val reward = RewardImage("reward.jpg", "milestone-7", WeatherNow(WeatherKind.RAIN, 12))
    private val rewards = RewardState(images = mapOf(day to reward))

    @Test
    fun prefetchedImageAndItsCluesStayHiddenWithoutACheckIn() {
        val slice = ZineCompiler.buildMedicationSlice(window, MedicationState(enabled = true), rewards, zone)
        val stamp = slice.days.single { it.isoDate == day.toString() }
        val draft = ZineCompiler.draftProgress(day, emptyList(), MemoryState(), MedicationState(), rewards, zone)
        assertNull(draft.days.single { it.date == day }.rewardFile)
        assertFalse(stamp.done)
        assertNull(stamp.rewardFile)
        assertTrue(stamp.rewardTitle.isBlank() && stamp.weather.isBlank() && stamp.temp.isBlank())
        assertFalse(stamp.milestone)
        assertTrue(slice.rewardPolaroids.isEmpty())
    }

    @Test
    fun textSupplementsCountWithoutRevealingRewardsOrMilestones() {
        for (kind in listOf(MedicationRetention.TEXT_ONLY, MedicationRetention.TEXT_STREAK)) {
            val state = MedicationState(records = mapOf(day to MedicationRecord(afterMidnight, kind)))
            val slice = ZineCompiler.buildMedicationSlice(window, state, rewards, zone)
            val stamp = slice.days.single { it.isoDate == day.toString() }
            assertTrue(stamp.done)
            assertNull(stamp.rewardFile)
            assertFalse(stamp.milestone)
            assertTrue(stamp.weather.isBlank() && stamp.temp.isBlank())
            assertTrue(slice.rewardPolaroids.isEmpty())
            val draft = ZineCompiler.draftProgress(day.plusDays(1), emptyList(), MemoryState(), state, rewards, zone)
            assertFalse(draft.days.single { it.date == day }.milestone)
            assertNull(draft.days.single { it.date == day }.rewardFile)
        }
    }

    @Test
    fun undoRetractsTheRewardFromTheGalleryAndAutomaticCoverOnly() {
        val checked = MedicationState(records = mapOf(day to MedicationRecord(afterMidnight, "proof.jpg")))
        val raw = ZineCompiler.collectWeekData(window, emptyList(), emptyList(), MemoryState(), checked, rewards, "", zone)
        val bound = ZineCompiler.assembleIssue(raw, 1, null, "阿烈", null)
        assertEquals(reward.file, bound.coverFile)
        val undone = ZineCompiler.syncIssueWithMedication(bound, MedicationState(), rewards, zone = zone)
        assertNull(undone.coverFile)
        assertTrue(undone.polaroids.isEmpty())
        assertTrue(undone.days.all { it.rewardFile == null })
        val custom = bound.copy(coverFile = "custom.jpg")
        val retained = ZineCompiler.syncIssueWithMedication(custom, MedicationState(), rewards, zone = zone)
        assertEquals("custom.jpg", retained.coverFile)
    }

    @Test
    fun retakingAndUndoingWithoutRewardsReplaceOnlyAutomaticPhotoReferences() {
        val checked = MedicationState(records = mapOf(day to MedicationRecord(afterMidnight, "proof.jpg")))
        val raw = ZineCompiler.collectWeekData(window, emptyList(), emptyList(), MemoryState(), checked, RewardState(), "", zone)
        val bound = ZineCompiler.assembleIssue(raw, 1, null, "阿烈", null)
        assertEquals("proof.jpg", bound.coverFile)
        val retaken = MedicationState(records = mapOf(day to MedicationRecord(afterMidnight, "replacement.jpg")))
        val replaced = ZineCompiler.syncIssueWithMedication(bound, retaken, RewardState(), zone = zone)
        assertEquals("replacement.jpg", replaced.coverFile)
        assertEquals("replacement.jpg", replaced.polaroids.single().imageFile)
        val undone = ZineCompiler.syncIssueWithMedication(replaced, MedicationState(), RewardState(), zone = zone)
        assertNull(undone.coverFile)
        assertTrue(undone.polaroids.isEmpty())

        val clip = ZinePolaroid("周五", "12.11", "My photo", imageFile = "clip-2026-W50-1.jpg", isReward = false)
        val manual = bound.copy(coverFile = "cover-2026-W50-2.jpg", polaroids = bound.polaroids + clip)
        val retained = ZineCompiler.syncIssueWithMedication(manual, MedicationState(), RewardState(), zone = zone)
        assertEquals(manual.coverFile, retained.coverFile)
        assertEquals(listOf(clip), retained.polaroids)
        val locked = bound.copy(createdAt = 1L)
        assertNull(ZineCompiler.syncIssueWithMedication(locked, retaken, RewardState(), zone = zone).coverFile)
        val manualLock = bound.copy(coverLockedByUser = true)
        val withdrawn = ZineCompiler.syncIssueWithMedication(manualLock, MedicationState(), RewardState(), listOf(
            ClippedZinePolaroid(weekId = window.id, day = "周五", date = "12.11", title = "clip", imageFile = "clip.jpg"),
        ), zone)
        assertNull(withdrawn.coverFile)
        assertTrue(withdrawn.coverLockedByUser)
        assertEquals("clip.jpg", withdrawn.polaroids.single().imageFile)
    }

    @Test
    fun syncingAnArchivedCheckInKeepsTheLocalCopiesOfItsProofAndReward() {
        val record = MedicationRecord(afterMidnight, "proof.jpg")
        val checked = MedicationState(records = mapOf(day to record))
        val raw = ZineCompiler.collectWeekData(window, emptyList(), emptyList(), MemoryState(), checked, rewards, "", zone)
        val store = ZineStore(temporary.newFolder())
        store.saveIssue(ZineCompiler.assembleIssue(raw, 1, null, "阿烈", null))
        for (name in listOf(record.photo, reward.file)) {
            assertTrue(store.preserveExternalImage(name, temporary.newFile(name).apply { writeText("photo") }))
        }
        val before = store.read().issues.single()
        val archived = MedicationState(records = mapOf(day to record.copy(photo = MedicationRetention.DEFAULT_PILL_PLACEHOLDER)))
        val after = ZineCompiler.syncIssueWithMedication(before, archived, RewardState(), zone = zone)
        assertEquals(before.days, after.days)
        assertEquals(before.coverFile, after.coverFile)
        assertEquals(before.polaroids, after.polaroids)
    }

    @Test
    fun dateSpecificSyncUpdatesOlderBoundWeekWithoutRevealingSupplementRewards() {
        val store = ZineStore(temporary.newFolder())
        val earlier = LocalDate.of(2025, 5, 6)
        val earlierWindow = ZineCompiler.weekWindow(earlier, zone)
        val raw = ZineCompiler.collectWeekData(
            earlierWindow, emptyList(), emptyList(), MemoryState(), MedicationState(), RewardState(), "", zone,
        )
        store.saveIssue(ZineCompiler.assembleIssue(raw, 1, null, "阿烈", null))
        val at = earlier.plusWeeks(3).atStartOfDay(zone).toInstant().toEpochMilli()
        val supplemented = MedicationState(records = mapOf(earlier to MedicationRecord(at, MedicationRetention.TEXT_ONLY)))
        assertTrue(store.syncMedication(supplemented, RewardState(images = mapOf(earlier to reward)), earlier, zone))
        val updated = store.read().issues.single()
        assertEquals(1, updated.medSummary.done)
        assertTrue(updated.days.single { it.isoDate == earlier.toString() }.done)
        assertTrue(updated.polaroids.isEmpty())
        assertNull(updated.coverFile)
    }

    @Test
    fun aLockedCoverNeverPicksAnotherPhotoWhenRewardsArriveOrAreRetracted() {
        val checked = MedicationState(records = mapOf(day to MedicationRecord(afterMidnight, "proof.jpg")))
        val raw = ZineCompiler.collectWeekData(window, emptyList(), emptyList(), MemoryState(), checked, rewards, "", zone)
        val locked = ZineCompiler.assembleIssue(raw, 1, null, "阿烈", null).copy(coverLockedByUser = true)
        val clip = ClippedZinePolaroid(
            weekId = window.id, day = "周五", date = "12.11", title = "My photo", imageFile = "clip.jpg",
        )
        val undone = ZineCompiler.syncIssueWithMedication(locked, MedicationState(), rewards, listOf(clip), zone)
        assertNull(undone.coverFile)
        assertEquals(clip.imageFile, undone.polaroids.single().imageFile)
        val restored = ZineCompiler.syncIssueWithMedication(undone, checked, rewards, listOf(clip), zone)
        assertTrue(restored.polaroids.any { it.imageFile == reward.file })
        assertNull(restored.coverFile)
    }

    @Test
    fun finalizedIssueWithdrawsInvalidImagesWithoutAddingNewPhotosOrRewritingTheIssue() {
        val checked = MedicationState(records = mapOf(day to MedicationRecord(afterMidnight, "proof.jpg")))
        val raw = ZineCompiler.collectWeekData(window, emptyList(), emptyList(), MemoryState(), checked, rewards, "", zone)
        val finalized = ZineCompiler.assembleIssue(raw, 1, null, "阿烈", null, nowMs = 1L)
        val clip = ClippedZinePolaroid(
            weekId = window.id, day = "周五", date = "12.11", title = "My photo", imageFile = "clip.jpg",
        )
        val undone = ZineCompiler.syncIssueWithMedication(finalized, MedicationState(), rewards, listOf(clip), zone)
        assertNull(undone.coverFile)
        assertTrue(undone.polaroids.isEmpty())
        assertTrue(undone.days.none { it.photoFile != null || it.rewardFile != null })
        assertEquals(finalized.letter, undone.letter)
        assertEquals(finalized.epigraph, undone.epigraph)
        assertEquals(undone, ZineCompiler.syncIssueWithMedication(undone, checked, rewards, listOf(clip), zone))
    }

    @Test
    fun oldIssueOnDiskOrInBackupCannotRevealAnUncheckedDay() {
        val raw = ZineCompiler.collectWeekData(window, emptyList(), emptyList(), MemoryState(), MedicationState(), rewards, "", zone)
        val oldStamp = ZineDayStamp("周五", "12.11", done = false, rewardFile = reward.file, milestone = true, weather = "雨")
        val visible = ZineDayStamp("周四", "12.10", done = true, rewardFile = "earned.jpg")
        val old = ZineCompiler.assembleIssue(raw, 1, null, "阿烈", null).copy(days = listOf(visible, oldStamp))
        val files = temporary.newFolder()
        val folder = files.resolve("zine").apply { mkdirs() }
        folder.resolve("zine_state.json").writeText(Json.encodeToString(ZineDiskBundle(issues = listOf(old))))
        val restored = ZineStore(temporary.newFolder()).apply { restore(listOf(old), null) }
        for (store in listOf(ZineStore(files), restored)) {
            val days = store.read().issues.single().days
            assertEquals(visible, days.first())
            assertNull(days.last().rewardFile)
            assertFalse(days.last().milestone)
            assertTrue(days.last().weather.isBlank())
        }
    }

    @Test
    fun afterMidnightPhotoAndItsArchiveUnlockOnlyTheRecordedDoseDay() {
        val next = day.plusDays(1)
        val both = RewardState(images = mapOf(day to reward, next to reward.copy(file = "next.jpg")))
        for (photo in listOf("proof.jpg", MedicationRetention.DEFAULT_PILL_PLACEHOLDER)) {
            val state = MedicationState(records = mapOf(day to MedicationRecord(afterMidnight, photo)))
            val slice = ZineCompiler.buildMedicationSlice(window, state, both, zone)
            val stamp = slice.days.single { it.isoDate == day.toString() }
            assertEquals(reward.file, stamp.rewardFile)
            assertTrue(stamp.milestone)
            assertNull(slice.days.single { it.isoDate == next.toString() }.rewardFile)
            assertEquals(reward.file, slice.rewardPolaroids.single().imageFile)
            val draft = ZineCompiler.draftProgress(next, emptyList(), MemoryState(), state, both, zone)
            assertEquals(reward.file, draft.days.single { it.date == day }.rewardFile)
            assertNull(draft.days.single { it.date == next }.rewardFile)
        }
    }
}
