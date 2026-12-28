package com.simplechat.app.notes

import com.simplechat.app.net.combineClientTools
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StickyNoteToolSessionTest : StickyNoteStoreFixture() {

    private fun parseObj(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject
    private fun statusOf(raw: String): String = parseObj(raw)["status"]!!.jsonPrimitive.content

    @Test
    fun `tool session enforces read_only flag, KV-stable definitions, decoupled policy, and batch visibility`() = runBlocking {
        var now = epochUtc(2026, 12, 16, 10, 0)
        val store = newStore(clock = { now })
        val n2 = store.createManual("买咖啡豆")
        now += 1_000L
        val n1 = store.createManual("周五交周报") // newer updatedAt -> deterministically N1
        now += 1_000L
        val doneNote = store.createManual("已完成的任务").also { store.toggleDone(it.id) }
        val deleted = store.createManual("旧待办").also { store.softDeleteManual(it.id) }

        val proposals = mutableListOf<PendingNoteProposal>()
        val shownFilters = mutableListOf<String>()
        val session = StickyNoteToolSession(
            conversationId = "conv-1",
            messageId = "msg-1",
            store = store,
            onProposal = { proposals += it },
            onShowBoard = { shownFilters += it },
            clock = { now },
            zone = utc,
        )

        // Exact 5 tools, only read_notes is read-only, policy lives in cacheablePolicy.
        val names = session.definitions.map { it.function["name"]!!.jsonPrimitive.content }
        assertEquals(listOf("read_notes", "propose_add_note", "propose_edit_note", "delete_note", "show_note_board"), names)
        assertTrue(session.isReadOnly("read_notes"))
        for (nonReadOnly in listOf("propose_add_note", "propose_edit_note", "delete_note", "show_note_board")) {
            assertFalse(session.isReadOnly(nonReadOnly))
        }
        assertEquals("", session.dynamicPolicy)
        assertTrue(session.cacheablePolicy.contains("长期记忆（goal）"))
        assertTrue(session.cacheablePolicy.contains("大约半年以内"))
        assertTrue(session.cacheablePolicy.contains("超过半年左右"))
        assertTrue(session.cacheablePolicy.contains("非硬性日期限制"))
        assertFalse(session.cacheablePolicy.contains("几天到数周"))
        assertTrue(session.cacheablePolicy.contains("show_note_board"))
        val addContentDesc = session.definitions
            .first { it.function["name"]!!.jsonPrimitive.content == StickyNoteToolSession.PROPOSE_ADD_NOTE }
            .function["parameters"]!!.jsonObject["properties"]!!.jsonObject["content"]!!.jsonObject["description"]!!.jsonPrimitive.content
        assertTrue(addContentDesc.contains("大约半年以内"))
        assertNotNull(combineClientTools(session))

        // Same-batch read_notes + propose_edit_note / delete_note MUST be blocked with read_required!
        session.onToolBatchStart()
        val readResp = parseObj(session.execute("read_notes", "{}"))
        assertEquals("ok", readResp["status"]!!.jsonPrimitive.content)
        assertEquals(2, readResp["active_count"]!!.jsonPrimitive.int)
        assertEquals(1, readResp["done_count"]!!.jsonPrimitive.int)
        val noteObjs = readResp["notes"]!!.jsonArray.map { it.jsonObject }
        val returnedIds = noteObjs.map { it["note_id"]!!.jsonPrimitive.content }.toSet()
        assertEquals(setOf(n1.id, n2.id), returnedIds)
        assertEquals(n1.id, noteObjs.first()["note_id"]!!.jsonPrimitive.content)
        assertEquals("N1", noteObjs.first()["ref_id"]!!.jsonPrimitive.content)
        assertFalse(noteObjs.first()["locked"]!!.jsonPrimitive.boolean)
        assertFalse(doneNote.id in returnedIds)
        assertFalse(deleted.id in returnedIds) // Recycle bin notes NEVER returned by read_notes.

        val sameBatchEdit = session.execute("propose_edit_note", """{"note_id":"N1","content":"改成周四交周报"}""")
        assertEquals("read_required", statusOf(sameBatchEdit))
        val sameBatchDelete = session.execute("delete_note", """{"note_id":"${n2.id}"}""")
        assertEquals("read_required", statusOf(sameBatchDelete))
        session.onToolBatchEnd()

        // Next batch after onToolBatchEnd: N1 alias and UUID are now visible and work cleanly!
        session.onToolBatchStart()
        // Validation guards on propose_edit_note
        assertEquals("no_change", statusOf(session.execute("propose_edit_note", """{"note_id":"N1","content":"周五交周报"}""")))
        assertEquals("duplicate", statusOf(session.execute("propose_edit_note", """{"note_id":"N1","content":"买咖啡豆"}""")))
        assertEquals("invalid_arguments", statusOf(session.execute("propose_edit_note", """{"note_id":"N1","status":"DELETED"}""")))
        assertEquals("invalid_arguments", statusOf(session.execute("propose_edit_note", """{"note_id":"N1","due_at":"2026-12-20","clear_due_at":true}""")))

        val editResp = parseObj(session.execute("propose_edit_note", """{"note_id":"n1","content":"周四前交周报","due_at":"2026-12-17 18:00"}"""))
        assertEquals("queued_for_confirmation", editResp["status"]!!.jsonPrimitive.content)
        assertEquals(1, proposals.size)
        assertEquals(n1.id, proposals.single().targetNoteId)
        // Text edits are still proposals and do not open the board.
        assertEquals("周五交周报", store.read().notes.first { it.id == n1.id }.content)
        assertTrue(shownFilters.isEmpty())

        // DELETED note returns not_found once board was read.
        assertEquals("not_found", statusOf(session.execute("delete_note", """{"note_id":"${deleted.id}"}""")))
        session.onToolBatchEnd()

        // read_notes with include_done=true includes DONE note but STILL hides DELETED; enforces MAX_READS = 2.
        val readWithDone = parseObj(session.execute("read_notes", """{"include_done":true}"""))
        assertEquals("ok", readWithDone["status"]!!.jsonPrimitive.content)
        val allLiveIds = readWithDone["notes"]!!.jsonArray.map { it.jsonObject["note_id"]!!.jsonPrimitive.content }.toSet()
        assertEquals(setOf(n1.id, n2.id, doneNote.id), allLiveIds)
        assertFalse(deleted.id in allLiveIds)
        assertEquals("limit", statusOf(session.execute("read_notes", "{}")))
    }

    @Test
    fun `locked notes are rejected at both tool call time and proposal confirmation time (D1 & D2)`() = runBlocking {
        var now = epochUtc(2026, 12, 16, 10, 0)
        val store = newStore(clock = { now })
        val lockedNote = store.createManual("护照放在书桌第二抽屉", locked = true)
        val unlockedNote = store.createManual("买牛奶", locked = false)

        val ctx = StickyNoteContext.build(store.read().notes, nowMs = now, zone = utc)
        val queued = mutableListOf<PendingNoteProposal>()
        val session = StickyNoteToolSession(
            conversationId = "conv-lock",
            messageId = "msg-lock",
            store = store,
            preseededNotes = ctx.injectedNotes,
            preseededAliases = ctx.aliases,
            onProposal = { queued += it },
            clock = { now },
            zone = utc,
        )

        // D1: Tool call immediately rejects locked note for both edit and delete.
        assertEquals("locked_protected", statusOf(session.execute("propose_edit_note", """{"note_id":"${lockedNote.id}","content":"改成别的"}""")))
        assertEquals("locked_protected", statusOf(session.execute("delete_note", """{"note_id":"${lockedNote.id}"}""")))
        assertTrue(queued.isEmpty())
        assertEquals(StickyNoteStatus.ACTIVE, store.read().notes.first { it.id == lockedNote.id }.status)

        // D2 (lock after proposal): Model queues edit on unlockedNote, then user locks it before tapping Confirm.
        val editRes = session.execute("propose_edit_note", """{"note_id":"${unlockedNote.id}","content":"买燕麦奶"}""")
        assertEquals("queued_for_confirmation", statusOf(editRes))
        val proposal = queued.single()
        store.queueProposals("conv-lock", listOf(proposal))

        // User locks the note before confirming.
        store.toggleLocked(unlockedNote.id)
        val confirmResult = store.confirmProposal("conv-lock", proposal.id)
        assertEquals(NoteConfirmResult.LOCKED, confirmResult)
        // Original content preserved and stale proposal removed.
        assertEquals("买牛奶", store.read().notes.first { it.id == unlockedNote.id }.content)
        assertTrue(store.read().pendingProposals["conv-lock"].isNullOrEmpty())
    }

    @Test
    fun `stale expectedTargetUpdatedAt and deleted target reject confirmation with CONFLICT (D2)`() = runBlocking {
        var now = epochUtc(2026, 12, 16, 10, 0)
        val store = newStore(clock = { now })
        val noteA = store.createManual("周六修自行车")
        val noteB = store.createManual("预约牙医")

        val ctx = StickyNoteContext.build(store.read().notes, nowMs = now, zone = utc)
        val queued = mutableListOf<PendingNoteProposal>()
        val session = StickyNoteToolSession(
            conversationId = "conv-conflict",
            messageId = "msg-conflict",
            store = store,
            preseededNotes = ctx.injectedNotes,
            preseededAliases = ctx.aliases,
            onProposal = { queued += it },
            clock = { now },
            zone = utc,
        )

        assertEquals("queued_for_confirmation", statusOf(session.execute("propose_edit_note", """{"note_id":"${noteA.id}","content":"周日修自行车"}""")))
        assertEquals("queued_for_confirmation", statusOf(session.execute("propose_edit_note", """{"note_id":"${noteB.id}","content":"预约下午的牙医","status":"DONE"}""")))
        store.queueProposals("conv-conflict", queued)

        // User manually edits noteA (even without advancing wall clock, monotonic updatedAt advances!).
        store.updateManual(noteA.id, "周六下午去车行换胎")
        assertEquals(NoteConfirmResult.CONFLICT, store.confirmProposal("conv-conflict", queued[0].id))
        assertEquals("周六下午去车行换胎", store.read().notes.first { it.id == noteA.id }.content)

        // User deletes noteB before confirming.
        store.softDeleteManual(noteB.id)
        assertEquals(NoteConfirmResult.CONFLICT, store.confirmProposal("conv-conflict", queued[1].id))
        assertEquals(StickyNoteStatus.DELETED, store.read().notes.first { it.id == noteB.id }.status)
        assertTrue(store.read().pendingProposals["conv-conflict"].isNullOrEmpty())
    }

    @Test
    fun `propose_add_note validates credentials, duplicates, caps, shared MAX_PROPOSALS and confirms with overrides`() = runBlocking {
        var now = epochUtc(2026, 12, 16, 10, 0)
        val store = newStore(clock = { now })
        store.createManual("已有待办")

        val queued = mutableListOf<PendingNoteProposal>()
        val shown = mutableListOf<String>()
        val session = StickyNoteToolSession(
            conversationId = "conv-add",
            messageId = "msg-add",
            store = store,
            onProposal = { queued += it },
            onShowBoard = { shown += it },
            clock = { now },
            zone = utc,
        )

        // D8: Credentials rejected.
        assertEquals("rejected", statusOf(session.execute("propose_add_note", """{"content":"我的 API Key 是 sk-abcdefghijk12345"}""")))
        assertEquals("rejected", statusOf(session.execute("propose_add_note", """{"content":"服务器密码: supersecret123"}""")))
        // Invalid content / bad date / duplicate rejected without burning proposal quota.
        assertEquals("invalid_arguments", statusOf(session.execute("propose_add_note", """{"content":"   "}""")))
        assertEquals("invalid_arguments", statusOf(session.execute("propose_add_note", """{"content":"${"字".repeat(301)}"}""")))
        assertEquals("invalid_arguments", statusOf(session.execute("propose_add_note", """{"content":"合法内容","due_at":"明天"}""")))
        assertEquals("existing", statusOf(session.execute("propose_add_note", """{"content":"  已有待办！ "}""")))
        assertTrue(queued.isEmpty())

        // 3 valid proposals succeed; 4th hits MAX_PROPOSALS = 3.
        assertEquals("queued_for_confirmation", statusOf(session.execute("propose_add_note", """{"content":"买水果","due_at":"2026-12-18 18:00"}""")))
        assertEquals("queued_for_confirmation", statusOf(session.execute("propose_add_note", """{"content":"洗羽绒服"}""")))
        assertEquals("queued_for_confirmation", statusOf(session.execute("propose_add_note", """{"content":"整理桌面"}""")))
        assertEquals("limit", statusOf(session.execute("propose_add_note", """{"content":"第四条超限"}""")))
        assertEquals(3, queued.size)
        // Store still has only the 1 original note; board never opened (D3).
        assertEquals(1, store.read().notes.size)
        assertTrue(shown.isEmpty())

        // Queue and confirm with user override (content + colorIndex + clearDueAt).
        store.queueProposals("conv-add", queued)
        val confirm = store.confirmProposal(
            conversationId = "conv-add",
            proposalId = queued[0].id,
            overrideContent = "买草莓和蓝莓",
            overrideColorIndex = 3,
            overrideClearDueAt = true,
        )
        assertEquals(NoteConfirmResult.APPLIED, confirm)
        val addedNote = store.read().notes.first { it.content == "买草莓和蓝莓" }
        assertEquals(3, addedNote.colorIndex)
        assertNull(addedNote.dueAt)
        assertEquals("conv-add", addedNote.sourceConversationId)
        assertEquals("msg-add", addedNote.sourceMessageId)

        // Conversation deletion cleans up pending proposals while preserving committed notes!
        store.removeProposalsForConversations(listOf("conv-add"))
        assertTrue(store.read().pendingProposals["conv-add"].isNullOrEmpty())
        assertEquals(2, store.read().notes.size)
    }

    @Test
    fun `DONE immediately commits and notifies once while combined edits still require confirmation`() = runBlocking {
        val store = newStore()
        val notes = (1..4).map { store.createManual("待办 $it") }
        val locked = store.createManual("不能改", locked = true)
        val crossedOff = mutableListOf<StickyNote>()
        val queued = mutableListOf<PendingNoteProposal>()
        val session = requireNotNull(StickyNoteToolSession.createForTurn(
            conversationId = "c", messageId = "m", store = store,
            memoryPaused = false, roleplay = false,
            preseededContext = StickyNoteContext.build(store.read().notes),
            onProposal = { queued += it },
            onCrossedOff = { crossedOff += it },
        ))
        suspend fun finish(note: StickyNote) = statusOf(session.execute(
            "propose_edit_note", """{"note_id":"${note.id}","status":"DONE"}""",
        ))
        assertEquals("locked_protected", finish(locked))
        val combined = session.execute(
            "propose_edit_note", """{"note_id":"${notes.last().id}","status":"DONE","due_at":"2027-01-10"}""",
        )
        assertEquals("queued_for_confirmation", statusOf(combined))
        assertEquals(StickyNoteStatus.DONE, queued.single().proposedStatus)
        assertEquals(notes.last(), store.read().notes.first { it.id == notes.last().id })
        for (item in notes.take(3)) {
            assertEquals("completed", finish(item))
            assertEquals("no_change", finish(item))
        }
        assertEquals(1, queued.size)
        assertEquals(notes.take(3).map { it.id }, crossedOff.map { it.id })
        assertTrue(crossedOff.all { it.status == StickyNoteStatus.DONE && it in store.read().notes })
        assertEquals("deleted", statusOf(session.execute("delete_note", """{"note_id":"${notes.first().id}"}""")))
        val restored = newStore().undoDeleteBatch(session.turnDeleteBatchId).single()
        assertEquals(StickyNoteStatus.DONE, restored.status)
        assertFalse(restored.wasDoneBeforeDelete)
        assertNull(restored.deletedBatchId)
    }

    @Test
    fun `stale aliases cannot delete or cross off unseen changes until a new read batch finishes`() = runBlocking {
        val store = newStore()
        val old = store.createManual("旧任务")
        val session = StickyNoteToolSession("c", "m", store, listOf(old), mapOf(old.id to "N1"))
        val fresh = requireNotNull(store.updateManual(old.id, "新正文"))
        val deleteArgs = """{"note_id":"N1"}"""
        val editArgs = """{"note_id":"${old.id}","status":"DONE"}"""
        val stale = session.execute("delete_note", deleteArgs)
        assertEquals("read_required", statusOf(stale))
        assertFalse(stale.contains(fresh.content))
        assertEquals("read_required", statusOf(session.execute("propose_edit_note", editArgs)))
        assertEquals("read_required", store.deleteNoteFromToolChecked(old, "obsolete").status)
        assertEquals("read_required", store.crossOffFromTool(old).status)
        session.onToolBatchStart()
        assertTrue(session.execute("read_notes", "{}").contains(fresh.content))
        assertEquals("read_required", statusOf(session.execute("delete_note", deleteArgs)))
        assertEquals(fresh, store.read().notes.single())
        session.onToolBatchEnd()
        assertEquals("deleted", statusOf(session.execute("delete_note", deleteArgs)))
    }

    @Test
    fun `recycle bin and batch undo restore original status of active and completed notes`() = runBlocking {
        val store = newStore()
        val first = store.createManual("待处理")
        val second = store.createManual("已处理")
        store.toggleDone(second.id)
        val session = StickyNoteToolSession("c", "m", store)
        session.execute("read_notes", """{"include_done":true}""")
        for (note in listOf(first, second)) {
            assertEquals("deleted", statusOf(session.execute("delete_note", """{"note_id":"${note.id}"}""")))
        }
        val expected = mapOf(first.id to StickyNoteStatus.ACTIVE, second.id to StickyNoteStatus.DONE)
        assertEquals(expected, store.undoDeleteBatch(session.turnDeleteBatchId).associate { it.id to it.status })
        store.softDeleteManual(first.id)
        store.softDeleteManual(second.id)
        assertEquals(expected, newStore().restoreBatch(expected.keys).associate { it.id to it.status })
    }

    @Test
    fun `autonomous cleanup shares one undo batch for more than two notes`() = runBlocking {
        var now = epochUtc(2026, 12, 16, 10, 0)
        val store = newStore(clock = { now })
        val n1 = store.createManual("任务一")
        val n2 = store.createManual("任务二")
        val n3 = store.createManual("任务三")

        val ctx = StickyNoteContext.build(store.read().notes, nowMs = now, zone = utc)
        val deletedEvents = mutableListOf<Pair<StickyNote, String>>()
        val shown = mutableListOf<String>()
        val session = StickyNoteToolSession(
            conversationId = "conv-del",
            messageId = "msg-del",
            store = store,
            preseededNotes = ctx.injectedNotes,
            preseededAliases = ctx.aliases,
            onDeleted = { note, batchId -> deletedEvents += note to batchId },
            onShowBoard = { shown += it },
            clock = { now },
            zone = utc,
        )

        assertEquals("deleted", statusOf(session.execute("delete_note", """{"note_id":"${n1.id}"}""")))
        assertEquals("deleted", statusOf(session.execute("delete_note", """{"note_id":"${n2.id}"}""")))
        assertEquals("deleted", statusOf(session.execute("delete_note", """{"note_id":"${n3.id}"}""")))
        assertTrue(shown.isEmpty()) // The deletion callback drives animation without a show_note_board call.

        assertEquals(3, deletedEvents.size)
        val batchId = deletedEvents[0].second
        assertTrue(deletedEvents.all { it.second == batchId })
        val undoBatch = NoteDeleteUndoBatch(
            batchId = batchId,
            conversationId = "conv-del",
            deletedNotes = deletedEvents.map { it.first },
            createdAt = now,
        )
        assertEquals(now + 8_000L, undoBatch.expiresAtMillis)

        val midState = store.read()
        assertEquals(StickyNoteStatus.DELETED, midState.notes.first { it.id == n1.id }.status)
        assertEquals(StickyNoteStatus.DELETED, midState.notes.first { it.id == n2.id }.status)
        assertEquals(StickyNoteStatus.DELETED, midState.notes.first { it.id == n3.id }.status)

        // Single undo restores all deleted notes in the batch back to ACTIVE.
        val restored = store.undoDeleteBatch(batchId)
        assertEquals(setOf(n1.id, n2.id, n3.id), restored.map { it.id }.toSet())
        val afterUndo = store.read()
        assertTrue(afterUndo.notes.all { it.status == StickyNoteStatus.ACTIVE && it.deletedAt == null && it.deletedBatchId == null })
    }

    @Test
    fun `show_note_board is decoupled, returns accurate counts, validates filter, and enforces MAX_SHOW = 1`() = runBlocking {
        val now = epochUtc(2026, 12, 16, 10, 0)
        val store = newStore(clock = { now })
        store.createManual("今天截止", dueAt = epochUtc(2026, 12, 16, 18, 0))
        store.createManual("下周截止", dueAt = epochUtc(2026, 12, 22, 9, 0))
        store.createManual("远期无紧急截止", dueAt = epochUtc(2027, 2, 1, 9, 0))
        val done = store.createManual("已完成事项")
        store.toggleDone(done.id)

        val shown = mutableListOf<String>()
        val session = StickyNoteToolSession(
            conversationId = "conv-show",
            messageId = "msg-show",
            store = store,
            onShowBoard = { shown += it },
            clock = { now },
            zone = utc,
        )

        assertEquals("invalid_arguments", statusOf(session.execute("show_note_board", """{"filter":"deleted"}""")))
        assertTrue(shown.isEmpty())

        val resp = parseObj(session.execute("show_note_board", """{"filter":"upcoming"}"""))
        assertEquals("shown", resp["status"]!!.jsonPrimitive.content)
        assertEquals("upcoming", resp["filter"]!!.jsonPrimitive.content)
        assertEquals(3, resp["active_count"]!!.jsonPrimitive.int)
        assertEquals(2, resp["upcoming_count"]!!.jsonPrimitive.int)
        assertEquals(listOf("upcoming"), shown)

        // Second show_note_board in the same turn hits MAX_SHOW = 1.
        assertEquals("limit", statusOf(session.execute("show_note_board", """{"filter":"active"}""")))
        assertEquals(listOf("upcoming"), shown)
    }

    @Test
    fun `background claimReminderDelivery and applyReminderSnooze never trigger spurious read_required or CONFLICT`() = runBlocking {
        var now = epochUtc(2026, 12, 20, 10, 0)
        val dueAt = epochUtc(2026, 12, 20, 13, 0)
        val hourBefore = dueAt - StickyNoteReminderRules.HOUR_BEFORE_LEAD_MS
        val store = StickyNoteStore(
            file = File(tempFolder.root, "notes/reminder_tool_compat.enc"),
            encryptBytes = ::xorEncrypt,
            decryptBytes = ::xorDecrypt,
            clock = { now },
            zone = utc,
        )
        val nEdit = store.createManual("提交月度复盘", dueAt = dueAt)
        val nCross = store.createManual("整理会议纪要", dueAt = dueAt)
        val nDelete = store.createManual("打印报销凭证", dueAt = dueAt)
        val nRealEdit = store.createManual("准备评审材料", dueAt = dueAt)

        val ctx = StickyNoteContext.build(store.read().notes, nowMs = now, zone = utc)
        val proposals = mutableListOf<PendingNoteProposal>()
        val crossed = mutableListOf<StickyNote>()
        val deleted = mutableListOf<StickyNote>()
        val session = StickyNoteToolSession(
            conversationId = "conv-rem",
            messageId = "msg-rem",
            store = store,
            preseededNotes = ctx.injectedNotes,
            preseededAliases = ctx.aliases,
            onProposal = { proposals += it },
            onDeleted = { note, _ -> deleted += note },
            onCrossedOff = { crossed += it },
            clock = { now },
            zone = utc,
        )

        // Simulate background reminder delivery + user snooze between preseed and tool execution.
        now = hourBefore + 5_000L
        val snoozeUntil = now + StickyNoteReminderRules.SNOOZE_DURATION_MS
        for (note in listOf(nEdit, nCross, nDelete)) {
            assertNotNull(store.claimReminderDelivery(note.id, hourBefore, now, utc))
            assertTrue(store.applyReminderSnooze(note.id, hourBefore, snoozeUntil, now, utc, note.updatedAt))
            val latest = store.read().notes.first { it.id == note.id }
            assertEquals(now, latest.remindedAt)
            assertEquals(snoozeUntil, latest.snoozedUntil)
            assertEquals(note.updatedAt, latest.updatedAt)
        }

        // 1. propose_edit_note queues cleanly without read_required, and confirmProposal applies without CONFLICT.
        val editAlias = ctx.aliases.getValue(nEdit.id)
        val editResp = session.execute(
            "propose_edit_note",
            """{"note_id":"$editAlias","content":"提交月度复盘与数据表"}""",
        )
        assertEquals("queued_for_confirmation", statusOf(editResp))
        val queuedProposal = proposals.single()
        store.queueProposals("conv-rem", listOf(queuedProposal))
        assertEquals(NoteConfirmResult.APPLIED, store.confirmProposal("conv-rem", queuedProposal.id))
        val confirmed = store.read().notes.first { it.id == nEdit.id }
        assertEquals("提交月度复盘与数据表", confirmed.content)
        assertEquals(now, confirmed.remindedAt)
        assertEquals(snoozeUntil, confirmed.snoozedUntil)

        // 2. Direct cross-off (status=DONE) succeeds without read_required.
        val crossAlias = ctx.aliases.getValue(nCross.id)
        val crossResp = session.execute("propose_edit_note", """{"note_id":"$crossAlias","status":"DONE"}""")
        assertEquals("completed", statusOf(crossResp))
        assertEquals(listOf(nCross.id), crossed.map { it.id })

        // 3. Direct delete_note succeeds without read_required.
        val deleteAlias = ctx.aliases.getValue(nDelete.id)
        val delResp = session.execute("delete_note", """{"note_id":"$deleteAlias"}""")
        assertEquals("deleted", statusOf(delResp))
        assertEquals(listOf(nDelete.id), deleted.map { it.id })

        // 4. Genuine content change STILL triggers read_required as expected.
        store.updateManual(nRealEdit.id, "准备评审材料（新版）")
        val realEditAlias = ctx.aliases.getValue(nRealEdit.id)
        assertEquals("read_required", statusOf(session.execute("delete_note", """{"note_id":"$realEditAlias"}""")))
    }
}
