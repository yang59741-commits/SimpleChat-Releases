package com.simplechat.app.notes

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.net.combineClientTools
import com.simplechat.app.ui.chat.ProposalDueOverride
import com.simplechat.app.ui.chat.applyProposalEdits
import com.simplechat.app.ui.chat.effectiveProposalDueAt
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneOffset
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
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StickyNoteStoreAndToolsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val utc: ZoneOffset = ZoneOffset.UTC

    private fun epochUtc(year: Int, month: Int, day: Int, hour: Int = 9, minute: Int = 0): Long =
        LocalDateTime.of(year, month, day, hour, minute).toInstant(utc).toEpochMilli()

    /** 确定性可逆假加密（XOR 0x5A + 魔数头），用于在纯 JVM 下验证二进制加密落盘与 fail-closed 行为。 */
    private fun xorEncrypt(bytes: ByteArray): ByteArray =
        byteArrayOf(0x73, 0x6E, 0x01) + bytes.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()

    private fun xorDecrypt(bytes: ByteArray): ByteArray? {
        if (bytes.size <= 3 || bytes[0] != 0x73.toByte() || bytes[1] != 0x6E.toByte() || bytes[2] != 0x01.toByte()) {
            return null
        }
        return bytes.copyOfRange(3, bytes.size).map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
    }

    private fun newStore(
        file: File = File(tempFolder.root, "notes/sticky_notes.enc"),
        clock: () -> Long = { epochUtc(2026, 12, 16, 10, 0) },
        encrypt: (ByteArray) -> ByteArray? = ::xorEncrypt,
        decrypt: (ByteArray) -> ByteArray? = ::xorDecrypt,
    ): StickyNoteStore = StickyNoteStore(
        file = file,
        encryptBytes = encrypt,
        decryptBytes = decrypt,
        clock = clock,
    )

    private fun parseObj(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject
    private fun statusOf(raw: String): String = parseObj(raw)["status"]!!.jsonPrimitive.content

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
    fun `incognito, roleplay, and continuation turns inject zero context and declare zero tools (D6)`() = runBlocking {
        val now = epochUtc(2026, 12, 16, 10, 0)
        val store = newStore(clock = { now })
        store.createManual("秘密待办")
        val notes = store.read().notes

        assertEquals("", StickyNoteContext.buildForTurn(notes, memoryPaused = true, roleplay = false, nowMs = now, zone = utc).text)
        assertEquals("", StickyNoteContext.buildForTurn(notes, memoryPaused = false, roleplay = true, nowMs = now, zone = utc).text)
        assertEquals("", StickyNoteContext.buildForTurn(notes, memoryPaused = false, roleplay = false, isContinuation = true, nowMs = now, zone = utc).text)

        assertEquals("", StickyNoteContext.buildForTurn(notes, memoryPaused = null, roleplay = false).text)
        assertNull(StickyNoteToolSession.createForTurn("c", "m", store, memoryPaused = null, roleplay = false))
        assertNull(StickyNoteToolSession.createForTurn("c", "m", store, memoryPaused = true, roleplay = false))
        assertNull(StickyNoteToolSession.createForTurn("c", "m", store, memoryPaused = false, roleplay = true))
        assertNull(StickyNoteToolSession.createForTurn("c", "m", store, memoryPaused = false, roleplay = false, isContinuation = true))

        val normalCtx = StickyNoteContext.buildForTurn(notes, memoryPaused = false, roleplay = false, nowMs = now, zone = utc)
        assertTrue(normalCtx.text.contains("秘密待办"))
        assertNotNull(StickyNoteToolSession.createForTurn("c", "m", store, memoryPaused = false, roleplay = false, preseededContext = normalCtx))
    }

    @Test
    fun `StickyNoteContext excludes DONE and DELETED, prioritizes overdue and upcoming, and caps at 12 items and 1200 chars`() {
        val now = epochUtc(2026, 12, 16, 10, 0)
        // Empty / only DONE & DELETED emits 0 chars (0 tokens).
        val nonActive = listOf(
            StickyNote(id = "d1", content = "已完成", status = StickyNoteStatus.DONE, updatedAt = now),
            StickyNote(id = "del1", content = "回收站", status = StickyNoteStatus.DELETED, deletedAt = now, updatedAt = now),
        )
        assertEquals("", StickyNoteContext.build(nonActive, nowMs = now, zone = utc).text)

        val overdue = StickyNote(id = "overdue", content = "逾期任务", dueAt = epochUtc(2026, 12, 15, 18, 0), updatedAt = 100L)
        val soonLocked = StickyNote(id = "soon", content = "三天后交稿", locked = true, dueAt = epochUtc(2026, 12, 19, 12, 0), updatedAt = 200L)
        val farFuture = StickyNote(id = "far", content = "明年二月续签", dueAt = epochUtc(2027, 2, 1, 9, 0), updatedAt = 500L)
        val recentNoDue = StickyNote(id = "recent", content = "刚想到的点子", updatedAt = 900L)
        val fillers = (1..15).map { idx ->
            StickyNote(id = "f-$idx", content = "普通待办 $idx", updatedAt = 300L + idx)
        }

        val payload = StickyNoteContext.build(
            listOf(farFuture, recentNoDue, soonLocked, overdue) + fillers + nonActive,
            nowMs = now,
            zone = utc,
        )
        assertEquals(StickyNoteContext.MAX_INJECTED, payload.injectedNotes.size)
        assertTrue(payload.overflowed)
        assertTrue(payload.text.length <= StickyNoteContext.MAX_CHARS)
        // Exact priority ordering: overdue -> soonLocked -> recentNoDue (updatedAt=900) -> farFuture (updatedAt=500)
        assertEquals(listOf("overdue", "soon", "recent", "far"), payload.injectedNotes.take(4).map { it.id })
        assertEquals("N1", payload.aliases["overdue"])
        assertEquals("N2", payload.aliases["soon"])
        assertTrue(payload.text.contains("- [N1] 逾期任务（截止：2026-12-15 18:00）"))
        assertTrue(payload.text.contains("- [N2] [锁定] 三天后交稿（截止：2026-12-19 12:00）"))
        assertTrue(payload.text.contains("另有 7 条活跃便签未展开，需要时可用 read_notes 查看。"))
        assertFalse(payload.text.contains("已完成"))
        assertFalse(payload.text.contains("回收站"))

        // Verify 1200-char hard cap even with long 260-char notes.
        val longNotes = (1..10).map { idx ->
            StickyNote(id = "long-$idx", content = "长计划$idx " + "测".repeat(250), updatedAt = 1000L + idx)
        }
        val longPayload = StickyNoteContext.build(longNotes, nowMs = now, zone = utc)
        assertTrue(longPayload.text.length <= StickyNoteContext.MAX_CHARS)
        assertTrue(longPayload.injectedNotes.size < 10)
        assertTrue(longPayload.overflowed)
        assertTrue(longPayload.text.contains("未展开"))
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
    fun `proactive policy and tool schemas encourage future-plan proposals and relative due_at reminders`() {
        val policy = StickyNoteToolSession.POLICY
        // Preserve required tiering assertions.
        assertTrue(policy.contains("大约半年以内"))
        assertTrue(policy.contains("超过半年左右"))
        assertTrue(policy.contains("非硬性日期限制"))
        assertTrue(policy.contains("长期记忆（goal）"))
        assertTrue(policy.contains("show_note_board"))
        assertFalse(policy.contains("几天到数周"))
        // Passive dampening line must be removed.
        assertFalse(policy.contains("仅提及计划不等于要新增或修改便签。"))
        // Proactive contrast + lightweight confirmation + relative time reminder guidance + anti-spam guardrails.
        assertTrue(policy.contains("轻量确认条"))
        assertTrue(policy.contains("propose_add_note"))
        assertTrue(policy.contains("propose_edit_note"))
        assertTrue(policy.contains("当前本地时间"))
        assertTrue(policy.contains("到期弹窗提醒"))
        assertTrue(policy.contains("切勿提前声称已保存"))

        val addDef = StickyNoteToolSession.DEFINITIONS
            .first { it.function["name"]!!.jsonPrimitive.content == StickyNoteToolSession.PROPOSE_ADD_NOTE }
            .function
        val addDesc = addDef["description"]!!.jsonPrimitive.content
        val addDueDesc = addDef["parameters"]!!.jsonObject["properties"]!!.jsonObject["due_at"]!!
            .jsonObject["description"]!!.jsonPrimitive.content
        assertTrue(addDesc.contains("主动"))
        assertTrue(addDesc.contains("轻量确认条"))
        assertTrue(addDueDesc.contains("当前本地时间"))
        assertTrue(addDueDesc.contains("到期弹窗提醒"))

        val editDef = StickyNoteToolSession.DEFINITIONS
            .first { it.function["name"]!!.jsonPrimitive.content == StickyNoteToolSession.PROPOSE_EDIT_NOTE }
            .function
        val editDesc = editDef["description"]!!.jsonPrimitive.content
        val editDueDesc = editDef["parameters"]!!.jsonObject["properties"]!!.jsonObject["due_at"]!!
            .jsonObject["description"]!!.jsonPrimitive.content
        assertTrue(editDesc.contains("改期"))
        assertTrue(editDesc.contains("主动"))
        assertTrue(editDueDesc.contains("当前本地时间"))
        assertTrue(editDueDesc.contains("到期弹窗提醒"))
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
