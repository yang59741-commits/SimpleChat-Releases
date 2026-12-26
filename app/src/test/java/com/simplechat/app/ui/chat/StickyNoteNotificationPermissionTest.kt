package com.simplechat.app.ui.chat

import com.simplechat.app.notes.NoteProposalAction
import com.simplechat.app.notes.PendingNoteProposal
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteState
import com.simplechat.app.notes.StickyNoteStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StickyNoteNotificationPermissionTest {
    private val note = StickyNote(id = "n", content = "检查 进度", dueAt = 123L)
    private val active = StickyNoteState(notes = listOf(note))

    @Test
    fun batchRequiresASuccessfullySavedActiveDeadlineAndEnabledReminders() {
        val add = PendingNoteProposal(action = NoteProposalAction.ADD, proposedContent = "检查   进度", proposedDueAt = 123L)
        val deleted = note.copy(id = "old", status = StickyNoteStatus.DELETED)
        val before = StickyNoteState(notes = listOf(deleted))
        val after = StickyNoteState(notes = listOf(deleted, note))
        assertTrue(shouldPromptForStickyReminders(before, after, listOf(add)))
        assertFalse(shouldPromptForStickyReminders(before, after, emptyList()))
        assertFalse(shouldPromptForStickyReminders(before, after.copy(remindersEnabled = false), listOf(add)))
        assertFalse(shouldPromptForStickyReminders(before, before, listOf(add)))
    }

    @Test
    fun editUsesSavedDeadlineAndStatusAndSkipsUnchangedOrClearedDeadlines() {
        val edit = PendingNoteProposal(action = NoteProposalAction.EDIT, targetNoteId = "n", proposedContent = note.content)
        fun changed(saved: StickyNote) =
            shouldPromptForStickyReminders(active, active.copy(notes = listOf(saved)), listOf(edit))
        assertTrue(changed(note.copy(dueAt = 456L)))
        assertFalse(changed(note.copy(content = "更新进度")))
        assertFalse(changed(note.copy(dueAt = null)))
        val done = note.copy(status = StickyNoteStatus.DONE, dueAt = 456L)
        assertFalse(changed(done))
        assertTrue(shouldPromptForStickyReminders(active.copy(notes = listOf(done)), active, listOf(edit)))
    }
}
