package com.simplechat.app.notes

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.ui.chat.ProposalDueOverride
import com.simplechat.app.ui.chat.applyProposalEdits
import com.simplechat.app.ui.chat.effectiveProposalDueAt
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class StickyNoteStoreAndToolsTest : StickyNoteStoreFixture() {

    @Test
    fun `deleting a message subtree removes only its suggestions and blocks late responses`() = runBlocking {
        val store = newStore()
        val saved = store.createManual("已确认的事")
        fun proposal(id: String) = PendingNoteProposal(
            action = NoteProposalAction.ADD, proposedContent = "任务 $id", messageId = id, conversationId = "first",
        )
        val keep = proposal("parent")
        val deleted = proposal("child")
        store.queueProposals("first", listOf(keep, deleted))
        store.removeProposalsForMessages(setOf("branch", "child"))
        store.queueProposals("first", listOf(deleted)) { false }
        val late = store.queueExtractedProposals("first", canCommit = { false }) { listOf(deleted) }
        assertTrue(late.isEmpty())
        val reloaded = newStore().read()
        assertEquals(listOf(keep), reloaded.pendingProposals["first"])
        assertEquals(listOf(saved), reloaded.notes)
    }

    @Test
    fun `failed reminder writes leave the active reminder retryable`() = runBlocking {
        var canWrite = true
        val now = epochUtc(2026, 12, 16, 10)
        val due = now + 60_000L
        val store = newStore(clock = { now }, encrypt = { if (canWrite) xorEncrypt(it) else null })
        val note = store.createManual("体检", dueAt = due)
        val delivery = requireNotNull(store.claimReminderDelivery(note.id, due, due, utc))
        canWrite = false
        assertTrue(runCatching { store.applyReminderSnooze(note.id, due, due + 60_000, due, utc, note.updatedAt) }.isFailure)
        assertTrue(runCatching { store.applyReminderMarkDone(note.id, due, due, utc, note.updatedAt) }.isFailure)
        assertTrue(runCatching { store.setRemindersEnabled(false) }.isFailure)
        assertTrue(store.read().remindersEnabled)
        assertEquals(delivery, store.flow.value.notes.single())
        canWrite = true
        assertTrue(store.applyReminderMarkDone(note.id, due, due, utc, note.updatedAt))
    }

    @Test
    fun `encrypted round trip persists notes and proposals across restart and fails closed on decrypt error`() = runBlocking {
        val file = File(tempFolder.root, "roundtrip/sticky_notes.enc")
        var now = epochUtc(2026, 12, 16, 10, 0)
        val store1 = newStore(file = file, clock = { now })

        val created = store1.createManual(
            content = "  周五前提交报销单  ",
            colorIndex = 5, // out-of-range normalizes via floorMod(4) -> 1
            dueAt = epochUtc(2026, 12, 18, 18, 0),
            locked = true,
        )
        assertEquals("周五前提交报销单", created.content)
        assertEquals(1, created.colorIndex)
        assertTrue(created.locked)

        val proposal = PendingNoteProposal(
            action = NoteProposalAction.ADD,
            proposedContent = "买猫粮",
            conversationId = "conv-1",
            messageId = "msg-1",
            createdAt = now,
        )
        store1.queueProposals("conv-1", listOf(proposal))

        // On-disk bytes must NOT contain plaintext content.
        val rawDisk = file.readBytes()
        assertFalse(rawDisk.toString(Charsets.UTF_8).contains("报销单"))
        assertFalse(rawDisk.toString(Charsets.UTF_8).contains("买猫粮"))

        // Fresh store instance reloads notes + persisted pendingProposals (D5).
        val store2 = newStore(file = file, clock = { now })
        val reloaded = store2.read()
        assertEquals(1, reloaded.notes.size)
        assertEquals(created.id, reloaded.notes.single().id)
        assertEquals(1, reloaded.notes.single().colorIndex)
        assertTrue(reloaded.notes.single().locked)
        assertEquals(1, reloaded.pendingProposals["conv-1"]?.size)
        assertEquals("买猫粮", reloaded.pendingProposals["conv-1"]!!.single().proposedContent)
        assertEquals(reloaded, store2.flow.value)

        // Fail-closed: decrypt returning null must throw AppTextException and MUST NOT overwrite disk.
        val brokenDecryptStore = newStore(file = file, decrypt = { null }, clock = { now })
        try {
            brokenDecryptStore.read()
            fail("Expected AppTextException on decrypt failure")
        } catch (err: AppTextException) {
            assertEquals(R.string.err_file_read, err.text.resId)
        }
        try {
            brokenDecryptStore.createManual("不应覆盖磁盘")
            fail("Expected write to fail closed when existing file cannot be decrypted")
        } catch (err: AppTextException) {
            assertEquals(R.string.err_file_read, err.text.resId)
        }
        assertTrue(file.readBytes().contentEquals(rawDisk))

        // Fail-closed: encrypt failure throws AppTextException and preserves previous file.
        val brokenEncryptStore = newStore(file = file, encrypt = { null }, clock = { now })
        try {
            brokenEncryptStore.createManual("加密失败不应破坏原文件")
            fail("Expected AppTextException on encrypt failure")
        } catch (err: AppTextException) {
            assertEquals(R.string.error_write_failed, err.text.resId)
        }
        assertTrue(file.readBytes().contentEquals(rawDisk))
    }

    @Test
    fun `color normalization uses 4 colors and handles negative indices via floorMod`() {
        assertEquals(4, StickyNoteRules.COLOR_COUNT)
        assertEquals(0, StickyNoteRules.normalizeColorIndex(0))
        assertEquals(3, StickyNoteRules.normalizeColorIndex(3))
        assertEquals(0, StickyNoteRules.normalizeColorIndex(4))
        assertEquals(1, StickyNoteRules.normalizeColorIndex(5))
        assertEquals(3, StickyNoteRules.normalizeColorIndex(-1))
        assertEquals(2, StickyNoteRules.normalizeColorIndex(-6))
        assertTrue(StickyNoteRules.defaultColorIndex(0, "note-id") in 0..3)
    }

    @Test
    fun `enforces 60 live cap, 100 recycle bin cap, and 14-day recycle bin auto purge`() = runBlocking {
        val file = File(tempFolder.root, "caps/sticky_notes.enc")
        var now = epochUtc(2026, 12, 1, 9, 0)
        val store = newStore(file = file, clock = { now })

        // Create 60 live notes (cap).
        val createdIds = mutableListOf<String>()
        for (i in 1..StickyNoteRules.MAX_LIVE_NOTES) {
            now += 10L
            createdIds += store.createManual("计划条目 $i").id
        }
        // 61st live note must be rejected.
        try {
            store.createManual("第 61 条超限")
            fail("Expected 60 live notes cap")
        } catch (_: IllegalStateException) {
            // expected
        }

        // Delete 50 notes, create 55 more and delete them -> 105 deleted -> recycle bin caps at 100 (oldest 5 purged).
        val deletedOrder = mutableListOf<String>()
        for (i in 0 until 50) {
            now += 1_000L
            store.softDeleteManual(createdIds[i])
            deletedOrder += createdIds[i]
        }
        for (i in 1..55) {
            now += 1_000L
            val extra = store.createManual("补充条目 $i")
            now += 1_000L
            store.softDeleteManual(extra.id)
            deletedOrder += extra.id
        }
        val afterBinOverflow = store.read()
        val binNotes = afterBinOverflow.notes.filter { it.status == StickyNoteStatus.DELETED }
        assertEquals(StickyNoteRules.MAX_RECYCLE_BIN_NOTES, binNotes.size)
        // Oldest 5 deleted notes were purged, newest 100 survive.
        val survivingBinIds = binNotes.map { it.id }.toSet()
        for (oldId in deletedOrder.take(5)) {
            assertFalse("Oldest deleted note $oldId should be purged", oldId in survivingBinIds)
        }
        for (recentId in deletedOrder.takeLast(100)) {
            assertTrue("Recent deleted note $recentId should remain in bin", recentId in survivingBinIds)
        }

        // Add one freshly deleted note later -> bin hits 101 so 1 oldest of the 100 is evicted, leaving 99 old + 1 fresh.
        val oldBatchLastDeleteTime = now
        now += 2L * 24 * 60 * 60 * 1000L // +2 days
        val freshDeleted = store.softDeleteManual(createdIds[50])!!

        // Advance clock to 14 days + 1s after oldBatchLastDeleteTime (so the 99 old notes expire, freshDeleted is 12d old).
        now = oldBatchLastDeleteTime + StickyNoteRules.RECYCLE_BIN_RETENTION_MS + 1_000L
        val purgedCount = store.pruneExpiredRecycleBin()
        assertEquals(99, purgedCount)

        val afterPurge = store.read()
        val remainingBin = afterPurge.notes.filter { it.status == StickyNoteStatus.DELETED }
        assertEquals(listOf(freshDeleted.id), remainingBin.map { it.id })
        // Reloading from disk confirms purge was persisted.
        val reloaded = newStore(file = file, clock = { now }).read()
        assertEquals(listOf(freshDeleted.id), reloaded.notes.filter { it.status == StickyNoteStatus.DELETED }.map { it.id })
    }

    @Test
    fun `manual user actions bypass lock and manage lifecycle cleanly`() = runBlocking {
        var now = epochUtc(2026, 12, 16, 10, 0)
        val store = newStore(clock = { now })

        val lockedNote = store.createManual("买猫粮", colorIndex = 0, dueAt = epochUtc(2026, 12, 20), locked = true)
        assertTrue(lockedNote.locked)

        // Manual edit, toggleDone, softDelete, restore, clearDone, purge, emptyBin all work on locked note.
        val edited = store.updateManual(lockedNote.id, "买猫粮和猫砂", colorIndex = 2, clearDueAt = true)!!
        assertEquals("买猫粮和猫砂", edited.content)
        assertEquals(2, edited.colorIndex)
        assertNull(edited.dueAt)
        assertTrue(edited.locked)

        val done = store.toggleDone(lockedNote.id)!!
        assertEquals(StickyNoteStatus.DONE, done.status)

        val clearedDone = store.clearDoneNotes()
        assertEquals(1, clearedDone)
        assertEquals(StickyNoteStatus.DELETED, store.read().notes.single().status)

        val restored = store.restoreFromRecycleBin(lockedNote.id)!!
        assertEquals(StickyNoteStatus.DONE, restored.status)
        assertNull(restored.deletedAt)

        val unlocked = store.toggleLocked(lockedNote.id)!!
        assertFalse(unlocked.locked)

        store.softDeleteManual(lockedNote.id)
        assertTrue(store.purgeFromRecycleBin(lockedNote.id))
        assertTrue(store.read().notes.isEmpty())

        val n1 = store.createManual("清理测试 1")
        val n2 = store.createManual("清理测试 2")
        store.softDeleteManual(n1.id)
        store.softDeleteManual(n2.id)
        assertEquals(2, store.emptyRecycleBin())
        assertTrue(store.read().notes.isEmpty())
    }

    @Test
    fun `backup merge is additive, enforces limits and filters expired or credential notes, and RENAME remaps sources`() = runBlocking {
        val now = epochUtc(2026, 12, 16, 10, 0)
        val local = listOf(
            StickyNote(id = "local-1", content = "买猫粮", colorIndex = 0, updatedAt = now),
            StickyNote(id = "local-bin", content = "本地回收站", status = StickyNoteStatus.DELETED, deletedAt = now - 1000L, updatedAt = now),
        )
        val incoming = listOf(
            StickyNote(id = "local-1", content = "同 ID 不覆盖本地", updatedAt = now + 1000L),
            StickyNote(id = "dup-content", content = "  买猫粮！ ", updatedAt = now),
            StickyNote(id = "cred-note", content = "token 是 sk-abcdefghijk123456", updatedAt = now),
            StickyNote(
                id = "expired-bin",
                content = "过期回收站",
                status = StickyNoteStatus.DELETED,
                deletedAt = now - StickyNoteRules.RECYCLE_BIN_RETENTION_MS - 1_000L,
                updatedAt = now,
            ),
            StickyNote(
                id = "valid-bin",
                content = "未过期回收站",
                status = StickyNoteStatus.DELETED,
                deletedAt = now - 2_000L,
                deletedBatchId = "old-batch",
                colorIndex = 7,
                updatedAt = now,
            ),
            StickyNote(
                id = "new-live",
                content = "整理旅行清单",
                colorIndex = -1,
                sourceConversationId = "old-conv",
                sourceMessageId = "old-msg",
                updatedAt = now,
            ),
        )

        val remapped = StickyNoteRules.remapNoteSources(
            notes = incoming,
            conversationIdMap = mapOf("old-conv" to "new-conv"),
            messageIdMap = mapOf("old-msg" to "new-msg"),
        )
        val merged = StickyNoteRules.mergeNotes(local = local, incoming = remapped, nowMs = now)
        assertEquals(2, merged.added)
        assertEquals(0, merged.skippedOverLimit)
        val byId = merged.notes.associateBy { it.id }
        assertEquals("买猫粮", byId["local-1"]!!.content)
        assertNull(byId["dup-content"])
        assertNull(byId["cred-note"])
        assertNull(byId["expired-bin"])

        val importedLive = byId["new-live"]!!
        assertEquals("new-conv", importedLive.sourceConversationId)
        assertEquals("new-msg", importedLive.sourceMessageId)
        assertEquals(3, importedLive.colorIndex) // floorMod(-1, 4) == 3

        val importedBin = byId["valid-bin"]!!
        assertEquals(3, importedBin.colorIndex) // floorMod(7, 4) == 3
        assertNull(importedBin.deletedBatchId)

        // replaceMergedNotes preserves local pendingProposals while updating notes.
        val store = newStore(clock = { now })
        store.queueProposals("conv-keep", listOf(PendingNoteProposal(action = NoteProposalAction.ADD, proposedContent = "保留的提案")))
        store.replaceMergedNotes(merged.notes)
        val finalState = store.read()
        assertEquals(4, finalState.notes.size)
        assertEquals(1, finalState.pendingProposals["conv-keep"]?.size)
    }

    @Test
    fun `pending proposals deduplicate by targetNoteId or normalized content and cap at 6 per conversation`() = runBlocking {
        val now = epochUtc(2026, 12, 16, 10, 0)
        val store = newStore(clock = { now })

        val initial = listOf(
            PendingNoteProposal(id = "p1", action = NoteProposalAction.ADD, proposedContent = "买苹果", createdAt = 1L),
            PendingNoteProposal(id = "p2", action = NoteProposalAction.EDIT, targetNoteId = "t1", proposedContent = "旧修改", createdAt = 2L),
        )
        store.queueProposals("c1", initial)

        // Duplicate ADD (different spacing/punct) and duplicate EDIT (same targetNoteId) replace older ones.
        val replacement = listOf(
            PendingNoteProposal(id = "p1-new", action = NoteProposalAction.ADD, proposedContent = "  买苹果！ ", createdAt = 3L),
            PendingNoteProposal(id = "p2-new", action = NoteProposalAction.EDIT, targetNoteId = "t1", proposedContent = "新修改", createdAt = 4L),
        )
        val afterDedup = store.queueProposals("c1", replacement)
        assertEquals(listOf("p1-new", "p2-new"), afterDedup.map { it.id })

        // Queue 6 more unique ADD proposals -> capped at 6 newest.
        val more = (1..6).map { i ->
            PendingNoteProposal(id = "extra-$i", action = NoteProposalAction.ADD, proposedContent = "额外待办 $i", createdAt = 10L + i)
        }
        val capped = store.queueProposals("c1", more)
        assertEquals(StickyNoteRules.MAX_PROPOSALS_PER_CONVERSATION, capped.size)
        assertEquals((1..6).map { "extra-$it" }, capped.map { it.id })

        assertTrue(store.dismissProposal("c1", "extra-1"))
        assertEquals(5, store.read().pendingProposals["c1"]?.size)
        assertEquals(5, store.dismissAllProposals("c1"))
        assertTrue(store.read().pendingProposals.isEmpty())

        // clearAllProposals clears every conversation.
        store.queueProposals("c1", listOf(PendingNoteProposal(action = NoteProposalAction.ADD, proposedContent = "A")))
        store.queueProposals("c2", listOf(PendingNoteProposal(action = NoteProposalAction.ADD, proposedContent = "B")))
        store.clearAllProposals()
        assertTrue(store.read().pendingProposals.isEmpty())
    }

    @Test
    fun `proposal dialog due overrides set change preserve and clear due_at through confirmProposal`() = runBlocking {
        val now = epochUtc(2026, 12, 16, 10, 0)
        val initialDue = epochUtc(2026, 12, 18, 18, 0)
        val updatedDue = epochUtc(2026, 12, 20, 15, 30)
        val store = newStore(clock = { now })
        val existing = store.createManual("提交报销单", dueAt = initialDue)

        val addProposal = PendingNoteProposal(
            id = "p-add",
            action = NoteProposalAction.ADD,
            proposedContent = "买咖啡豆",
            proposedDueAt = null,
            conversationId = "conv-due",
            messageId = "m-1",
            createdAt = now,
        )
        val editProposal = PendingNoteProposal(
            id = "p-edit",
            action = NoteProposalAction.EDIT,
            targetNoteId = existing.id,
            expectedTargetUpdatedAt = existing.updatedAt,
            proposedContent = "提交报销单并附发票",
            proposedStatus = StickyNoteStatus.ACTIVE,
            proposedDueAt = null,
            clearDueAt = false,
            previousContent = existing.content,
            previousStatus = existing.status,
            previousDueAt = existing.dueAt,
            conversationId = "conv-due",
            messageId = "m-2",
            createdAt = now,
        )
        store.queueProposals("conv-due", listOf(addProposal, editProposal))

        // Without user override, EDIT inherits existing target's due date in preview.
        assertEquals(initialDue, effectiveProposalDueAt(editProposal, existing, dueOverride = null))
        assertNull(effectiveProposalDueAt(addProposal, targetNote = null, dueOverride = null))

        // User sets due date on ADD proposal and clears due date on EDIT proposal.
        val editedAdd = applyProposalEdits(
            proposal = addProposal,
            editedContent = "买耶加雪菲咖啡豆",
            dueOverride = ProposalDueOverride(dueAt = updatedDue, clearDueAt = false),
        )
        assertEquals(updatedDue, effectiveProposalDueAt(addProposal, null, ProposalDueOverride(updatedDue, false)))
        assertEquals(updatedDue, editedAdd.proposedDueAt)
        assertFalse(editedAdd.clearDueAt)

        val editedEdit = applyProposalEdits(
            proposal = editProposal,
            editedContent = null,
            dueOverride = ProposalDueOverride(dueAt = null, clearDueAt = true),
        )
        assertNull(effectiveProposalDueAt(editProposal, existing, ProposalDueOverride(null, true)))
        assertNull(editedEdit.proposedDueAt)
        assertTrue(editedEdit.clearDueAt)

        // Confirming through StickyNoteStore uses overrideDueAt / overrideClearDueAt cleanly.
        assertEquals(
            NoteConfirmResult.APPLIED,
            store.confirmProposal(
                conversationId = "conv-due",
                proposalId = editedAdd.id,
                overrideContent = editedAdd.proposedContent,
                overrideDueAt = editedAdd.proposedDueAt,
                overrideClearDueAt = editedAdd.clearDueAt,
            ),
        )
        assertEquals(
            NoteConfirmResult.APPLIED,
            store.confirmProposal(
                conversationId = "conv-due",
                proposalId = editedEdit.id,
                overrideContent = null,
                overrideDueAt = editedEdit.proposedDueAt,
                overrideClearDueAt = editedEdit.clearDueAt,
            ),
        )

        val notes = store.read().notes
        assertEquals(updatedDue, notes.first { it.content == "买耶加雪菲咖啡豆" }.dueAt)
        assertNull(notes.first { it.id == existing.id }.dueAt)
        assertEquals("提交报销单并附发票", notes.first { it.id == existing.id }.content)
    }
}
