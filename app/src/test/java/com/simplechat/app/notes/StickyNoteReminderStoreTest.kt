package com.simplechat.app.notes

import com.simplechat.app.ui.chat.resolveCrossedNotesForBoard
import java.io.File
import java.util.TimeZone
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StickyNoteReminderStoreTest : StickyNoteReminderFixture() {

    private fun newStore(
        file: File = File(tempFolder.root, "notes/sticky_notes.enc"),
        clock: () -> Long,
    ): StickyNoteStore = StickyNoteStore(
        file = file,
        encryptBytes = ::xorEncrypt,
        decryptBytes = ::xorDecrypt,
        clock = clock,
        zone = zone,
    )

    // ── 5. StickyNoteStore atomic reminder operations & zero spurious conflicts ───────

    @Test
    fun onlyLatestDeliveryAcceptsActionsEvenWhenTheAlarmWasLate() = runBlocking {
        var now = epoch(2026, 12, 20, 10)
        val store = newStore(clock = { now })
        val due = epoch(2026, 12, 20, 18)
        val hour = epoch(2026, 12, 20, 17)
        val note = store.createManual("交报告", dueAt = due)
        now = hour + 60_000
        assertNotNull(store.claimReminderDelivery(note.id, hour, now, zone))
        val old = StickyNoteReminderLaunch(note.id, note.content, due, hour, note.updatedAt)
        assertNotNull(old.currentNote(store.read()))
        now = due + 60_000
        val latest = requireNotNull(store.claimReminderDelivery(note.id, due, now, zone))
        assertNull(old.currentNote(store.read()))
        assertFalse(store.applyReminderMarkDone(note.id, hour, now, zone, note.updatedAt))
        assertFalse(store.applyReminderSnooze(note.id, hour, now + 60_000, now, zone, note.updatedAt))
        assertEquals(latest, store.read().notes.single())
        val snooze = now + StickyNoteReminderRules.SNOOZE_DURATION_MS
        assertTrue(store.applyReminderSnooze(note.id, due, snooze, now, zone, latest.updatedAt))
        assertNotNull(store.claimReminderDelivery(note.id, snooze, snooze, zone))
        assertFalse(store.applyReminderMarkDone(note.id, due, snooze, zone, note.updatedAt))
        assertTrue(store.applyReminderMarkDone(note.id, snooze, snooze, zone, note.updatedAt))
    }

    @Test
    fun zoneChangeRevalidatesQueueAndSuppressesPastLeadTimesOnBothEditPaths() = runBlocking {
        val original = TimeZone.getDefault()
        var now = epoch(2026, 12, 18, 10)
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            val store = StickyNoteStore(
                file = File(tempFolder.root, "zones.enc"), encryptBytes = ::xorEncrypt,
                decryptBytes = ::xorDecrypt, clock = { now },
            )
            val due = epoch(2026, 12, 23, 10)
            val manual = store.createManual("开会")
            val proposed = store.createManual("取件")
            val early = store.createManual("体检", dueAt = due)
            val otherDue = epoch(2026, 12, 22, 17, 10)
            val other = store.createManual("寄信", dueAt = otherDue)
            val beforeChange = epoch(2026, 12, 22, 17)
            val lead = requireNotNull(store.claimReminderDelivery(early.id, beforeChange, beforeChange))
            val old = StickyNoteReminderLaunch(lead.id, lead.content, due, beforeChange, lead.updatedAt)
            assertNotNull(old.currentNote(store.read()))
            StickyNoteReminderEvents.emit(old, bringToFront = true)
            TimeZone.setDefault(TimeZone.getTimeZone(zone))
            val delivered = requireNotNull(store.claimReminderDelivery(other.id, otherDue, otherDue))
            val fresh = StickyNoteReminderLaunch(other.id, other.content, otherDue, otherDue, delivered.updatedAt)
            StickyNoteReminderEvents.emit(fresh)
            val pending = StickyNoteReminderEvents.pending.value
            val state = store.read()
            assertEquals(fresh to delivered, StickyNoteReminderEvents.firstCurrent(pending, state))
            assertNull(StickyNoteReminderEvents.firstCurrent(pending, state.copy(remindersEnabled = false)))
            assertNull(StickyNoteReminderEvents.firstCurrent(listOf(old), state))
            StickyNoteReminderEvents.discardStale(store.read())
            assertEquals(listOf(fresh), StickyNoteReminderEvents.pending.value)

            now = epoch(2026, 12, 23, 13)
            val target = epoch(2026, 12, 24, 10)
            store.updateManual(manual.id, manual.content, dueAt = target)
            val edit = PendingNoteProposal(
                action = NoteProposalAction.EDIT, targetNoteId = proposed.id, expectedTargetUpdatedAt = proposed.updatedAt,
                proposedContent = proposed.content, proposedDueAt = target,
            )
            store.queueProposals("chat", listOf(edit))
            assertEquals(NoteConfirmResult.APPLIED, store.confirmProposal("chat", edit.id))
            val edited = store.read().notes.filter { it.id == manual.id || it.id == proposed.id }
            assertEquals(2, edited.size)
            assertTrue(StickyNoteReminderRules.dueNotes(edited, now).isEmpty())
            assertEquals(epoch(2026, 12, 24, 9), StickyNoteReminderRules.nextUpcoming(edited, now)?.triggerAt)
        } finally {
            TimeZone.setDefault(original)
            StickyNoteReminderEvents.clearAll()
        }
    }

    @Test
    fun contentChangeInvalidatesOldReminderButKeepsNextDeadline() = runBlocking {
        var now = epoch(2026, 12, 20, 10)
        val store = newStore(clock = { now })
        val due = epoch(2026, 12, 20, 18)
        val note = store.createManual("交报告", dueAt = due)
        val trigger = due - StickyNoteReminderRules.HOUR_BEFORE_LEAD_MS
        now = trigger
        val delivered = requireNotNull(store.claimReminderDelivery(note.id, trigger, now, zone))
        val launch = StickyNoteReminderLaunch(note.id, note.content, due, trigger, delivered.updatedAt)
        assertEquals(delivered, launch.currentNote(store.read()))

        val edited = requireNotNull(store.updateManual(note.id, "预约体检"))
        assertNull(launch.currentNote(store.read()))
        assertFalse(store.applyReminderSnooze(note.id, trigger, now + 60_000, now, zone, delivered.updatedAt))
        assertFalse(store.applyReminderMarkDone(note.id, trigger, now, zone, delivered.updatedAt))
        assertEquals(edited, store.read().notes.single())
        assertEquals(due, StickyNoteReminderRules.nextUpcoming(listOf(edited), now, zone)?.triggerAt)

        now = due
        val fresh = requireNotNull(store.claimReminderDelivery(note.id, due, now, zone))
        assertTrue(store.applyReminderMarkDone(note.id, due, now, zone, fresh.updatedAt))
        assertEquals(StickyNoteStatus.DONE, store.read().notes.single().status)
    }

    @Test
    fun storeAtomicReminderMethodsPreserveUpdatedAtAndAvoidSpuriousConflicts() = runBlocking {
        var now = epoch(2026, 12, 20, 10, 0)
        val dueAt = epoch(2026, 12, 20, 18, 0)
        val file = File(tempFolder.root, "store/sticky_notes.enc")
        val store = newStore(file = file, clock = { now })

        val created = store.createManual("提交月度总结", dueAt = dueAt)
        val initialUpdatedAt = created.updatedAt

        // Queue a pending EDIT proposal before background reminder fires
        val proposal = PendingNoteProposal(
            id = "prop-1",
            action = NoteProposalAction.EDIT,
            targetNoteId = created.id,
            expectedTargetUpdatedAt = initialUpdatedAt,
            proposedContent = "提交月度总结（附数据图）",
            conversationId = "c1",
        )
        store.queueProposals("c1", listOf(proposal))

        // Background HOUR_BEFORE reminder fires at 17:00 -> sets remindedAt WITHOUT bumping updatedAt!
        val hourBefore = epoch(2026, 12, 20, 17, 0)
        now = hourBefore + 5_000L
        val claimed = store.claimReminderDelivery(created.id, hourBefore, now, zone)
        assertNotNull(claimed)
        assertEquals(now, claimed!!.remindedAt)
        assertEquals(initialUpdatedAt, claimed.updatedAt)

        // Duplicate claim is rejected atomically
        assertNull(store.claimReminderDelivery(created.id, hourBefore, now + 1_000L, zone))

        // Rollback restores previous remindedAt (null) cleanly
        store.rollbackReminderDelivery(created.id, expectedRemindedAt = now, previousRemindedAt = null)
        assertNull(store.read().notes.single().remindedAt)

        // Re-claim succeeds after rollback
        val reclaimed = store.claimReminderDelivery(created.id, hourBefore, now + 2_000L, zone)
        assertNotNull(reclaimed)

        // Snooze +30m preserves dueAt AND does NOT bump updatedAt
        val snoozeUntil = now + 2_000L + StickyNoteReminderRules.SNOOZE_DURATION_MS
        assertTrue(store.applyReminderSnooze(created.id, hourBefore, snoozeUntil, now + 2_000L, zone, initialUpdatedAt))
        val afterSnooze = store.read().notes.single()
        assertEquals(dueAt, afterSnooze.dueAt)
        assertEquals(snoozeUntil, afterSnooze.snoozedUntil)
        assertEquals(initialUpdatedAt, afterSnooze.updatedAt)
        // Duplicate snooze on same trigger is rejected
        assertFalse(store.applyReminderSnooze(created.id, hourBefore, snoozeUntil + 60_000L, now + 3_000L, zone, initialUpdatedAt))

        // Tool cross-off using pre-reminder snapshot MUST NOT fail with read_required!
        // (Verify contentIdentity() equality on mutateFromTool and resolveCrossedNotesForBoard)
        assertEquals(created.contentIdentity(), afterSnooze.contentIdentity())
        assertEquals(
            listOf(afterSnooze.copy(status = StickyNoteStatus.DONE)),
            resolveCrossedNotesForBoard(
                crossedNotes = listOf(created.copy(status = StickyNoteStatus.DONE)),
                notes = listOf(afterSnooze.copy(status = StickyNoteStatus.DONE)),
            ),
        )

        // Pending proposal still applies cleanly without CONFLICT because updatedAt never bumped!
        assertEquals(NoteConfirmResult.APPLIED, store.confirmProposal("c1", "prop-1"))
        val afterConfirm = store.read().notes.single()
        // Content-only edit preserved remindedAt & snoozedUntil!
        assertEquals(reclaimed!!.remindedAt, afterConfirm.remindedAt)
        assertEquals(snoozeUntil, afterConfirm.snoozedUntil)

        // Changing dueAt via updateManual resets remindedAt & snoozedUntil
        val newDueAt = epoch(2026, 12, 21, 18, 0)
        val rescheduled = store.updateManual(created.id, afterConfirm.content, dueAt = newDueAt)!!
        assertNull(rescheduled.remindedAt)
        assertNull(rescheduled.snoozedUntil)

        // Old notification Mark Done action is rejected after dueAt reschedule
        assertFalse(store.applyReminderMarkDone(created.id, hourBefore, now + 10_000L, zone, initialUpdatedAt))

        // Deliver new AT_DUE and Mark Done
        now = newDueAt
        assertNotNull(store.claimReminderDelivery(created.id, newDueAt, now, zone))
        assertTrue(store.applyReminderMarkDone(created.id, newDueAt, now + 5_000L, zone, rescheduled.updatedAt))
        val finished = store.read().notes.single()
        assertEquals(StickyNoteStatus.DONE, finished.status)
        assertEquals(now + 5_000L, finished.remindedAt)
        assertNull(finished.snoozedUntil)
        assertTrue(finished.updatedAt > rescheduled.updatedAt)

        // setRemindersEnabled persists across reload and disables delivery claims
        store.setRemindersEnabled(false)
        val reloaded = newStore(file = file, clock = { now }).read()
        assertFalse(reloaded.remindersEnabled)

        // End-to-end mutateFromTool verification: background reminder delivery/snooze NEVER triggers read_required
        val store2 = newStore(file = File(tempFolder.root, "store/tool_identity.enc"), clock = { now })
        val due2 = now + 3 * 60 * 60_000L
        val original = store2.createManual("准备周会材料", dueAt = due2)
        val trigger2 = due2 - StickyNoteReminderRules.HOUR_BEFORE_LEAD_MS
        assertNotNull(store2.claimReminderDelivery(original.id, trigger2, trigger2 + 1_000L, zone))
        assertTrue(store2.applyReminderSnooze(original.id, trigger2, trigger2 + 31 * 60_000L, trigger2 + 1_000L, zone, original.updatedAt))
        val toolResult = store2.crossOffFromTool(original)
        assertEquals("completed", toolResult.status)
        assertEquals(StickyNoteStatus.DONE, store2.read().notes.single().status)
    }

    @Test
    fun updateManualAndConfirmProposalOnOlderNoteSuppressPastLeadMilestonesWhileKeepingFutureOnes() = runBlocking {
        var now = epoch(2026, 12, 15, 10, 0)
        val store = newStore(file = File(tempFolder.root, "store/older_due_update.enc"), clock = { now })

        val manualNote = store.createManual("补开发票")
        val proposalNote = store.createManual("提交报销单")

        // 5 days later at 14:00, set dueAt = today 18:00 (4h from now).
        // Because createdAt was Dec 15, span >= 36h would produce DAY_BEFORE = Dec 19 18:00 (20h ago).
        // That already-past lead milestone must be suppressed so saving does NOT fire an immediate popup,
        // while HOUR_BEFORE (17:00) and AT_DUE (18:00) remain scheduled!
        now = epoch(2026, 12, 20, 14, 0)
        val todaySixPm = epoch(2026, 12, 20, 18, 0)
        val updatedManual = store.updateManual(manualNote.id, manualNote.content, dueAt = todaySixPm)!!
        assertTrue(StickyNoteReminderRules.dueNotes(listOf(updatedManual), now, zone).isEmpty())
        val nextManual = StickyNoteReminderRules.nextUpcoming(listOf(updatedManual), now, zone)
        assertEquals(StickyReminderMilestoneKind.HOUR_BEFORE, nextManual?.milestone?.kind)
        assertEquals(epoch(2026, 12, 20, 17, 0), nextManual?.triggerAt)

        // At 17:30, updating dueAt to 18:05 (35m away) suppresses both DAY_BEFORE and HOUR_BEFORE (17:05),
        // keeping AT_DUE (18:05) as next upcoming!
        now = epoch(2026, 12, 20, 17, 30)
        val sixOhFive = epoch(2026, 12, 20, 18, 5)
        val updatedNear = store.updateManual(manualNote.id, manualNote.content, dueAt = sixOhFive)!!
        assertTrue(StickyNoteReminderRules.dueNotes(listOf(updatedNear), now, zone).isEmpty())
        val nextNear = StickyNoteReminderRules.nextUpcoming(listOf(updatedNear), now, zone)
        assertEquals(StickyReminderMilestoneKind.AT_DUE, nextNear?.milestone?.kind)
        assertEquals(sixOhFive, nextNear?.triggerAt)

        // Same guarantee for confirmProposal(EDIT) adding a dueAt to an older note.
        now = epoch(2026, 12, 20, 14, 0)
        val editProposal = PendingNoteProposal(
            id = "p-old-due",
            action = NoteProposalAction.EDIT,
            targetNoteId = proposalNote.id,
            expectedTargetUpdatedAt = proposalNote.updatedAt,
            proposedContent = proposalNote.content,
            proposedDueAt = todaySixPm,
            conversationId = "c-old",
            createdAt = now,
        )
        store.queueProposals("c-old", listOf(editProposal))
        assertEquals(NoteConfirmResult.APPLIED, store.confirmProposal("c-old", editProposal.id))
        val confirmed = store.read().notes.first { it.id == proposalNote.id }
        assertTrue(StickyNoteReminderRules.dueNotes(listOf(confirmed), now, zone).isEmpty())
        val nextConfirmed = StickyNoteReminderRules.nextUpcoming(listOf(confirmed), now, zone)
        assertEquals(StickyReminderMilestoneKind.HOUR_BEFORE, nextConfirmed?.milestone?.kind)
        assertEquals(epoch(2026, 12, 20, 17, 0), nextConfirmed?.triggerAt)
    }
}
