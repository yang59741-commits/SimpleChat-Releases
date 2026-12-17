package com.simplechat.app.ui.chat

import com.simplechat.app.notes.NoteDeleteUndoBatch
import com.simplechat.app.notes.NoteProposalAction
import com.simplechat.app.notes.PendingNoteProposal
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteStatus
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StickyNoteUiStateTest {

    private fun sampleNote(
        id: String,
        content: String = "计划 $id",
        status: StickyNoteStatus = StickyNoteStatus.ACTIVE,
        locked: Boolean = false,
        dueAt: Long? = null,
        colorIndex: Int = 0,
        tiltSeed: Int = 0,
        createdAt: Long = 1_000L,
        updatedAt: Long = 1_000L,
        deletedAt: Long? = null,
        deletedBatchId: String? = null,
        sourceConversationId: String = "conv-1",
        sourceMessageId: String = "msg-1",
    ): StickyNote = StickyNote(
        id = id,
        content = content,
        status = status,
        locked = locked,
        dueAt = dueAt,
        colorIndex = colorIndex,
        tiltSeed = tiltSeed,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
        deletedBatchId = deletedBatchId,
        sourceConversationId = sourceConversationId,
        sourceMessageId = sourceMessageId,
    )

    private fun sampleProposal(
        id: String,
        action: NoteProposalAction,
        targetNoteId: String? = null,
        expectedTargetUpdatedAt: Long? = null,
        proposedContent: String = "新内容",
        proposedStatus: StickyNoteStatus = StickyNoteStatus.ACTIVE,
        proposedDueAt: Long? = null,
        clearDueAt: Boolean = false,
        previousContent: String = "",
        previousStatus: StickyNoteStatus? = null,
        previousDueAt: Long? = null,
        reason: String = "",
        conversationId: String = "conv-1",
        messageId: String = "msg-1",
        createdAt: Long = 2_000L,
    ): PendingNoteProposal = PendingNoteProposal(
        id = id,
        action = action,
        targetNoteId = targetNoteId,
        expectedTargetUpdatedAt = expectedTargetUpdatedAt,
        proposedContent = proposedContent,
        proposedStatus = proposedStatus,
        proposedDueAt = proposedDueAt,
        clearDueAt = clearDueAt,
        previousContent = previousContent,
        previousStatus = previousStatus,
        previousDueAt = previousDueAt,
        reason = reason,
        conversationId = conversationId,
        messageId = messageId,
        createdAt = createdAt,
    )

    @Test
    fun modelCrossingsStayVisibleOnceAcrossFiltersAndLeaveWhenRestoredOrEdited() {
        val done = sampleNote("done", status = StickyNoteStatus.DONE)
        val deleted = sampleNote("removed", status = StickyNoteStatus.DELETED)
        val older = sampleNote("other", status = StickyNoteStatus.DELETED)
        val crossed = listOf(deleted, done)
        for (filter in listOf("active", "all", "upcoming")) {
            val shown = buildStickyBoardSections(listOf(done, deleted, older), filter, crossedNotes = crossed)
            assertEquals(crossed, shown.crossedNotes)
            assertTrue(shown.doneNotes.isEmpty())
        }
        val restored = deleted.copy(status = StickyNoteStatus.ACTIVE, updatedAt = 2000L)
        val edited = done.copy(content = "changed", updatedAt = 2000L)
        val refreshed = buildStickyBoardSections(listOf(restored, edited, older), crossedNotes = crossed)
        assertTrue(refreshed.crossedNotes.isEmpty())
        assertEquals(listOf(restored), refreshed.activeNotes)
        assertEquals(listOf(edited), refreshed.doneNotes)
    }

    @Test
    fun completedOnlyBoardShowsItsRowsInsteadOfAnEmptyPrompt() {
        val done = sampleNote("finished", status = StickyNoteStatus.DONE)
        val active = sampleNote("pending")
        val finished = buildStickyBoardSections(listOf(done))
        assertFalse(finished.showEmptyState)
        assertTrue(finished.expandDoneByDefault)
        assertTrue(buildStickyBoardSections(listOf(done), "upcoming").showEmptyState)
        assertFalse(buildStickyBoardSections(listOf(done, active)).expandDoneByDefault)
        assertTrue(buildStickyBoardSections(listOf(done, active), "all").expandDoneByDefault)
    }

    @Test
    fun freshCrossingWinsWhenAnOlderSnapshotHasTheSameId() {
        val old = sampleNote("one", status = StickyNoteStatus.DONE)
        val deleted = old.copy(status = StickyNoteStatus.DELETED, updatedAt = 2_000L, deletedAt = 2_000L)
        val board = buildStickyBoardSections(listOf(deleted), crossedNotes = listOf(old, deleted, deleted))
        assertEquals(listOf(deleted), board.crossedNotes)
        assertFalse(board.showEmptyState)
    }

    @Test
    fun boardSectionsExcludeDeletedAndSortOverdueUpcomingFirst() {
        val day = 86_400_000L
        val now = 100L * day
        val notes = listOf(
            sampleNote(id = "undated-old", updatedAt = now - 5_000L),
            sampleNote(id = "deleted-note", status = StickyNoteStatus.DELETED, deletedAt = now - 1_000L),
            sampleNote(id = "done-old", status = StickyNoteStatus.DONE, updatedAt = now - 9_000L),
            sampleNote(id = "far-future", dueAt = now + 30L * day, updatedAt = now),
            sampleNote(id = "upcoming-2d", dueAt = now + 2L * day, updatedAt = now - 2_000L),
            sampleNote(id = "overdue-1d", dueAt = now - 1L * day, updatedAt = now - 8_000L),
            sampleNote(id = "undated-new", updatedAt = now - 1_000L),
            sampleNote(id = "done-new", status = StickyNoteStatus.DONE, updatedAt = now - 500L),
        )

        val sections = buildStickyBoardSections(notes, filter = "active", nowMillis = now)
        assertEquals("active", sections.normalizedFilter)
        assertEquals(
            listOf("overdue-1d", "upcoming-2d", "far-future", "undated-new", "undated-old"),
            sections.activeNotes.map { it.id },
        )
        assertEquals(listOf("done-new", "done-old"), sections.doneNotes.map { it.id })
        assertFalse(sections.activeNotes.any { it.status == StickyNoteStatus.DELETED })
        assertFalse(sections.doneNotes.any { it.status == StickyNoteStatus.DELETED })
    }

    @Test
    fun boardSectionsUpcomingFilterShowsOnlyOverdueAndWithin14Days() {
        val day = 86_400_000L
        val now = 100L * day
        val notes = listOf(
            sampleNote(id = "overdue", dueAt = now - 3_600_000L),
            sampleNote(id = "soon", dueAt = now + 5L * day),
            sampleNote(id = "boundary-14d", dueAt = now + 14L * day),
            sampleNote(id = "too-far", dueAt = now + 15L * day),
            sampleNote(id = "undated", dueAt = null),
            sampleNote(id = "done-soon", status = StickyNoteStatus.DONE, dueAt = now + day),
            sampleNote(id = "deleted-soon", status = StickyNoteStatus.DELETED, dueAt = now + day, deletedAt = now),
        )

        val upcoming = buildStickyBoardSections(notes, filter = "  UPCOMING ", nowMillis = now)
        assertEquals("upcoming", upcoming.normalizedFilter)
        assertEquals(listOf("overdue", "soon", "boundary-14d"), upcoming.activeNotes.map { it.id })
        assertTrue(upcoming.doneNotes.isEmpty())

        val all = buildStickyBoardSections(notes, filter = "ALL", nowMillis = now)
        assertEquals("all", all.normalizedFilter)
        assertEquals(5, all.activeNotes.size)
        assertEquals(listOf("done-soon"), all.doneNotes.map { it.id })

        val unknown = buildStickyBoardSections(notes, filter = "unknown_mode", nowMillis = now)
        assertEquals("active", unknown.normalizedFilter)
    }

    @Test
    fun paletteWrapsColorIndexDefensivelyWithFloorMod() {
        val lightColors = (0..3).map { stickyNotePaperStyle(it, dark = false).background }.toSet()
        val darkColors = (0..3).map { stickyNotePaperStyle(it, dark = true).background }.toSet()
        assertEquals(4, lightColors.size)
        assertEquals(4, darkColors.size)

        assertEquals(stickyNotePaperStyle(0, false), stickyNotePaperStyle(4, false))
        assertEquals(stickyNotePaperStyle(1, false), stickyNotePaperStyle(5, false))
        assertEquals(stickyNotePaperStyle(3, false), stickyNotePaperStyle(-1, false))
        assertEquals(stickyNotePaperStyle(3, true), stickyNotePaperStyle(-5, true))
    }

    @Test
    fun tiltDegreesIsDeterministicAndBounded() {
        val seeds = listOf(-99, -2, -1, 0, 1, 2, 7, 42, Int.MIN_VALUE, Int.MAX_VALUE)
        seeds.forEach { seed ->
            val note = sampleNote(id = "note-$seed", tiltSeed = seed)
            val tilt1 = stickyNoteTiltDegrees(note)
            val tilt2 = stickyNoteTiltDegrees(note)
            assertEquals(tilt1, tilt2, 0.0001f)
            assertTrue("Expected tilt in [-1.3, 1.3], got $tilt1", tilt1 in -1.31f..1.31f)
        }
    }

    @Test
    fun manageTabsPartitionAndCountNotesCorrectly() {
        val now = 10_000L
        val notes = listOf(
            sampleNote(id = "a1", status = StickyNoteStatus.ACTIVE, updatedAt = 100L),
            sampleNote(id = "d1", status = StickyNoteStatus.DONE, locked = false, updatedAt = 200L),
            sampleNote(id = "d2", status = StickyNoteStatus.DONE, locked = true, updatedAt = 300L),
            sampleNote(id = "b1", status = StickyNoteStatus.DELETED, deletedAt = 1_000L),
            sampleNote(id = "b2", status = StickyNoteStatus.DELETED, deletedAt = 5_000L),
        )

        assertEquals(3, countLiveStickyNotes(notes))
        assertEquals(1, countUnlockedDoneStickyNotes(notes))
        assertEquals(listOf("a1"), filterNotesForManageTab(notes, StickyManageTab.ACTIVE, now).map { it.id })
        assertEquals(listOf("d2", "d1"), filterNotesForManageTab(notes, StickyManageTab.DONE, now).map { it.id })
        assertEquals(listOf("b2", "b1"), filterNotesForManageTab(notes, StickyManageTab.BIN, now).map { it.id })
    }

    @Test
    fun recycleBinRemainingDaysComputesCeilingAndClampsToRange() {
        val day = 86_400_000L
        val deletedAt = 1_000L * day

        assertEquals(14, recycleBinRemainingDays(deletedAt = null, nowMillis = deletedAt))
        assertEquals(14, recycleBinRemainingDays(deletedAt = deletedAt, nowMillis = deletedAt + 1_000L))
        assertEquals(13, recycleBinRemainingDays(deletedAt = deletedAt, nowMillis = deletedAt + day + day / 2))
        assertEquals(1, recycleBinRemainingDays(deletedAt = deletedAt, nowMillis = deletedAt + 13L * day + day / 2))
        assertEquals(0, recycleBinRemainingDays(deletedAt = deletedAt, nowMillis = deletedAt + 14L * day))
        assertEquals(0, recycleBinRemainingDays(deletedAt = deletedAt, nowMillis = deletedAt + 20L * day))
        // Clock skew (deletedAt slightly in future) clamps cleanly to retentionDays
        assertEquals(14, recycleBinRemainingDays(deletedAt = deletedAt + day, nowMillis = deletedAt))
    }

    @Test
    fun dueDatePresetHandlesMorningVsEveningTodayAndFutureDays() {
        val utc = ZoneOffset.UTC
        val morningNow = LocalDateTime.of(2026, 12, 16, 10, 30).toInstant(utc).toEpochMilli()
        val todayMorning = Instant.ofEpochMilli(dueDatePresetMillis(0L, morningNow, utc)).atZone(utc)
        assertEquals(2026, todayMorning.year)
        assertEquals(12, todayMorning.monthValue)
        assertEquals(16, todayMorning.dayOfMonth)
        assertEquals(18, todayMorning.hour)
        assertEquals(0, todayMorning.minute)

        val eveningNow = LocalDateTime.of(2026, 12, 16, 19, 15).toInstant(utc).toEpochMilli()
        val todayEvening = Instant.ofEpochMilli(dueDatePresetMillis(0L, eveningNow, utc)).atZone(utc)
        assertEquals(16, todayEvening.dayOfMonth)
        assertEquals(23, todayEvening.hour)
        assertEquals(59, todayEvening.minute)

        val plus3 = Instant.ofEpochMilli(dueDatePresetMillis(3L, eveningNow, utc)).atZone(utc)
        assertEquals(19, plus3.dayOfMonth)
        assertEquals(18, plus3.hour)
        assertEquals(0, plus3.minute)
    }

    @Test
    fun validateNoteProposalDetectsLockedDeletedStaleAndConfirmableTargets() {
        val liveOpen = sampleNote(id = "n-open", locked = false, updatedAt = 100L)
        val liveLocked = sampleNote(id = "n-locked", locked = true, updatedAt = 200L)
        val deleted = sampleNote(id = "n-bin", status = StickyNoteStatus.DELETED, deletedAt = 300L, updatedAt = 300L)
        val liveEdited = sampleNote(id = "n-stale", locked = false, updatedAt = 500L)
        val notes = listOf(liveOpen, liveLocked, deleted, liveEdited)

        val pAdd = sampleProposal(id = "p-add", action = NoteProposalAction.ADD)
        val pValidEdit = sampleProposal(
            id = "p-valid",
            action = NoteProposalAction.EDIT,
            targetNoteId = "n-open",
            expectedTargetUpdatedAt = 100L,
        )
        val pLocked = sampleProposal(
            id = "p-locked",
            action = NoteProposalAction.EDIT,
            targetNoteId = "n-locked",
            expectedTargetUpdatedAt = 200L,
        )
        val pDeleted = sampleProposal(
            id = "p-deleted",
            action = NoteProposalAction.EDIT,
            targetNoteId = "n-bin",
            expectedTargetUpdatedAt = 300L,
        )
        val pMissing = sampleProposal(
            id = "p-missing",
            action = NoteProposalAction.EDIT,
            targetNoteId = "n-ghost",
            expectedTargetUpdatedAt = 400L,
        )
        val pStale = sampleProposal(
            id = "p-stale",
            action = NoteProposalAction.EDIT,
            targetNoteId = "n-stale",
            expectedTargetUpdatedAt = 400L,
        )

        val vAdd = validateNoteProposal(pAdd, notes)
        assertEquals(ProposalTargetIssue.NONE, vAdd.issue)
        assertFalse(vAdd.isBlocked)
        assertFalse(vAdd.hasConflict)

        val vValid = validateNoteProposal(pValidEdit, notes)
        assertEquals(ProposalTargetIssue.NONE, vValid.issue)
        assertFalse(vValid.isBlocked)

        val vLocked = validateNoteProposal(pLocked, notes)
        assertEquals(ProposalTargetIssue.LOCKED, vLocked.issue)
        assertTrue(vLocked.isBlocked)
        assertTrue(vLocked.hasConflict)

        val vDeleted = validateNoteProposal(pDeleted, notes)
        assertEquals(ProposalTargetIssue.DELETED_OR_MISSING, vDeleted.issue)
        assertTrue(vDeleted.isBlocked)

        val vMissing = validateNoteProposal(pMissing, notes)
        assertEquals(ProposalTargetIssue.DELETED_OR_MISSING, vMissing.issue)
        assertTrue(vMissing.isBlocked)

        val vStale = validateNoteProposal(pStale, notes)
        assertEquals(ProposalTargetIssue.STALE_MODIFIED, vStale.issue)
        assertTrue(vStale.isStale)
        assertTrue(vStale.hasConflict)
        assertFalse(vStale.isBlocked)

        val confirmable = filterConfirmableProposals(
            listOf(pAdd, pValidEdit, pLocked, pDeleted, pMissing, pStale),
            notes,
        )
        assertEquals(listOf("p-add", "p-valid", "p-stale"), confirmable.map { it.id })
    }

    @Test
    fun undoBatchCalculatesRemainingMsProgressAndSingleVsBatchLabels() {
        val singleNote = sampleNote(id = "u1", content = "  周五前提交报销单并核对所有发票明细  ")
        val singleBatch = NoteDeleteUndoBatch(
            batchId = "batch-1",
            conversationId = "conv-1",
            deletedNotes = listOf(singleNote),
            createdAt = 10_000L,
            expiresAtMillis = 18_000L,
        )

        assertEquals(8_000L, undoRemainingMillis(singleBatch, nowMillis = 10_000L))
        assertEquals(4_000L, undoRemainingMillis(singleBatch, nowMillis = 14_000L))
        assertEquals(0L, undoRemainingMillis(singleBatch, nowMillis = 18_000L))
        assertEquals(0L, undoRemainingMillis(singleBatch, nowMillis = 25_000L))

        assertEquals(1.0f, undoProgressFraction(singleBatch, nowMillis = 10_000L), 0.001f)
        assertEquals(0.5f, undoProgressFraction(singleBatch, nowMillis = 14_000L), 0.001f)
        assertEquals(0.0f, undoProgressFraction(singleBatch, nowMillis = 19_000L), 0.001f)

        val singleInfo = buildStickyUndoDisplayInfo(singleBatch, maxTitleChars = 12)
        assertFalse(singleInfo.isBatch)
        assertEquals(1, singleInfo.count)
        assertEquals("周五前提交报销单并核对所…", singleInfo.singleTitlePreview)

        val shortSingleBatch = singleBatch.copy(
            deletedNotes = listOf(sampleNote(id = "u2", content = "买猫粮")),
        )
        assertEquals("买猫粮", buildStickyUndoDisplayInfo(shortSingleBatch).singleTitlePreview)

        val multiBatch = NoteDeleteUndoBatch(
            batchId = "batch-2",
            conversationId = "conv-1",
            deletedNotes = listOf(
                sampleNote(id = "m1", content = "买猫粮"),
                sampleNote(id = "m2", content = "取快递"),
                sampleNote(id = "m3", content = "缴水电费"),
            ),
            createdAt = 20_000L,
            expiresAtMillis = 28_000L,
        )
        val multiInfo = buildStickyUndoDisplayInfo(multiBatch)
        assertTrue(multiInfo.isBatch)
        assertEquals(3, multiInfo.count)
    }

    // 从屏幕右边缘量到夹板上的点。负值表示该点已经探出屏幕。
    private fun StickyClipboardDimensions.rightGap(end: Float, y: Float): Double {
        val angle = Math.toRadians(tiltDegrees.toDouble())
        val dx = widthDp / 2 - end
        val dy = y - heightDp / 2
        return widthDp / 2 - offsetXDp - dx * cos(angle) + dy * sin(angle)
    }

    @Test
    fun clipboardLeansOutOfRightEdgeWithoutCoveringHalfTheChat() {
        for ((width, height) in listOf(360f to 640f, 393f to 680f, 411f to 915f)) {
            val board = computeStickyClipboardDimensions(width, height)
            val visibleFraction = board.rightGap(board.widthDp, 0f) / width
            assertTrue(board.tiltDegrees in -20f..-10f)
            assertTrue("visible fraction = $visibleFraction", visibleFraction in 0.32..0.41)
            assertTrue(board.rightGap(0f, 0f) in 0.0..12.0)
            assertTrue(board.rightGap(0f, board.heightDp) < 0)
        }
    }

    @Test
    fun rotatedClipboardFitsMessageViewportAndKeepsControlsOnScreen() {
        // 高度为扣除顶栏、输入区和键盘后的可用空间。
        for ((width, height) in listOf(320f to 480f, 393f to 680f, 393f to 245f, 640f to 320f, 740f to 142f)) {
            for (scale in listOf(1f, 1.5f, 2f)) {
                val board = computeStickyClipboardDimensions(width, height, scale)
                val angle = Math.toRadians(board.tiltDegrees.toDouble())
                val rotatedHeight = board.heightDp * cos(angle) + board.widthDp * abs(sin(angle))
                val context = "viewport=$width x $height, scale=$scale, board=$board"
                assertTrue(context, rotatedHeight <= height + 0.01)
                assertTrue(context, board.rightGap(board.contentEndDp, board.heightDp - 37f) >= 0)
                assertTrue(context, board.rightGap(board.footerEndDp, board.heightDp) >= 0)
                assertTrue(context, board.widthDp - board.footerEndDp >= 64f)
            }
        }
    }

    @Test
    fun resolveCrossedNotesKeepsUnchangedDropsRestoredEditedMissingAndDeduplicates() {
        val deletedSnapshot = sampleNote(id = "c1", content = "买猫粮", status = StickyNoteStatus.DELETED, deletedAt = 2_000L)
        val restoredSnapshot = sampleNote(id = "c2", content = "写周报", status = StickyNoteStatus.DELETED, deletedAt = 2_000L)
        val editedSnapshot = sampleNote(id = "c3", content = "取快递", status = StickyNoteStatus.DONE)
        val missingSnapshot = sampleNote(id = "c4", content = "已清空", status = StickyNoteStatus.DELETED, deletedAt = 2_000L)
        val unchangedDoneSnapshot = sampleNote(id = "c5", content = "交水电费", status = StickyNoteStatus.DONE)

        val liveNotes = listOf(
            deletedSnapshot,
            restoredSnapshot.copy(status = StickyNoteStatus.ACTIVE, deletedAt = null),
            editedSnapshot.copy(content = "取快递（已更新）", updatedAt = 3_000L),
            unchangedDoneSnapshot,
        )

        val resolved = resolveCrossedNotesForBoard(
            crossedNotes = listOf(
                deletedSnapshot,
                restoredSnapshot,
                editedSnapshot,
                missingSnapshot,
                unchangedDoneSnapshot,
                deletedSnapshot,
            ),
            notes = liveNotes,
        )
        assertEquals(listOf("c1", "c5"), resolved.map { it.id })
    }
}
