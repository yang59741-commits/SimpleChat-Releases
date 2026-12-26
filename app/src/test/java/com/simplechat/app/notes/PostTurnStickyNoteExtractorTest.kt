package com.simplechat.app.notes

import com.simplechat.app.memory.VoiceMemoryExtractor
import com.simplechat.app.net.ModelInfo
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PostTurnStickyNoteExtractorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val utc: ZoneOffset = ZoneOffset.UTC

    private val testModel = ModelInfo(
        id = "test-aux-model",
        displayName = "Test Aux",
        contextWindow = 32_000,
        maxOutputTokens = 4_096,
    )

    private fun epochUtc(year: Int, month: Int, day: Int, hour: Int = 9, minute: Int = 0): Long =
        LocalDateTime.of(year, month, day, hour, minute).toInstant(utc).toEpochMilli()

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
    ): StickyNoteStore = StickyNoteStore(
        file = file,
        encryptBytes = ::xorEncrypt,
        decryptBytes = ::xorDecrypt,
        clock = clock,
    )

    @Test
    fun `model can suggest notes for implicit plans without trigger words or a fixed date`() = runBlocking {
        val store = newStore()
        val queued = PostTurnStickyNoteExtractor.extractAndQueueWith(
            store, testModel, "chat", "u2", "靠窗那桌，咱俩", "那就坐窗边。",
            previousAssistantText = "聚餐要订哪一桌？",
        ) { _, prompt ->
            assertTrue(prompt.contains("聚餐要订哪一桌"))
            assertTrue(prompt.contains("靠窗那桌"))
            """{"proposals":[{"action":"ADD","content":"聚餐订靠窗的双人桌"}]}"""
        }
        assertEquals("聚餐订靠窗的双人桌", queued.single().proposedContent)
        assertNull(queued.single().proposedDueAt)
        assertTrue(store.read().notes.isEmpty())
    }

    @Test
    fun `only safe text reaches the model and it can decline a suggestion`() = runBlocking {
        val store = newStore()
        val requests = mutableListOf<String>()
        val safe = listOf("明天要去医院", "谢谢你", "What about the blue one?", "要是明天不用上班就好了", "昨天去了图书馆")
        val blocked = listOf(
            "", "   ", "我打算下周去旅行，但别记进便签", "我明天要考驾照，不要记住这件事",
            "明天要换一下 API Key: sk-abcdefghijk123456", "Don't add the appointment to my notes",
            "别把这事写进便签", "这件事别记进便签", "不要把刚才说的事情加入待办",
            "Please don't save what I just said", "Do not add my previous message to your notes",
        )
        for (text in safe + blocked) {
            val queued = PostTurnStickyNoteExtractor.extractAndQueueWith(
                store, testModel, "chat", "u", text, "好的，机票不会记录",
                previousUserText = "刚才的机票别记进便签",
                previousAssistantText = "机票的事不会记下来",
            ) { _, prompt ->
                assertFalse(prompt.contains("机票"))
                requests += Json.parseToJsonElement(prompt).jsonObject.getValue("user_message").jsonPrimitive.content
                """{"proposals":[]}"""
            }
            assertTrue(queued.isEmpty())
        }
        assertEquals(safe, requests)
        assertTrue(store.read().pendingProposals.isEmpty())
    }

    @Test
    fun `voice passes implicit and split turns to the model but excludes visual and refused content`() = runBlocking {
        val store = newStore()
        val transcripts = mutableListOf<String>()
        suspend fun extract(vararg turns: VoiceMemoryExtractor.Turn) =
            PostTurnStickyNoteExtractor.extractFromVoiceTranscriptWith(store, testModel, "voice", turns.toList()) { _, prompt ->
                transcripts += Json.parseToJsonElement(prompt).jsonObject.getValue("transcript").jsonPrimitive.content
                """{"proposals":[]}"""
            }

        val visual = VoiceMemoryExtractor.Turn("visual", "屏幕上写着周五前提交报告", "v1")
        extract(visual)
        for (refusal in listOf("刚才那句不要记住", "刚才那句别记进便签")) {
            extract(
                VoiceMemoryExtractor.Turn("user", "我打算下周考驾照", "u1"),
                VoiceMemoryExtractor.Turn("user", refusal, "u2"),
            )
        }
        extract(VoiceMemoryExtractor.Turn("user", "明天要换 API Key: sk-abcdefghijk123456", "u1"))
        assertTrue(transcripts.isEmpty())

        extract(visual, VoiceMemoryExtractor.Turn("user", "靠窗那桌", "u1"))
        assertEquals("用户：靠窗那桌", transcripts.single())
        extract(
            VoiceMemoryExtractor.Turn("user", "我下周", "u1"),
            VoiceMemoryExtractor.Turn("user", "要去医院体检", "u2"),
        )
        assertEquals("用户：我下周\n用户：要去医院体检", transcripts.last())
    }

    @Test
    fun voiceRefusalRemovesReferencedTurnAndRepliesButKeepsIndependentTurns() = runBlocking {
        val store = newStore()
        for (refusal in listOf(
            "这件事别记进便签", "别把这事写进便签", "刚才那句不要加入待办", "这件事不用记住",
            "Do not save that", "Don't save what I just said", "Don’t put my last message in your notes", "Don't write it down",
        )) {
            val turns = listOf(
                VoiceMemoryExtractor.Turn("user", "晚饭吃面"),
                VoiceMemoryExtractor.Turn("assistant", "好呀"),
                VoiceMemoryExtractor.Turn("user", "明天去医院复查"),
                VoiceMemoryExtractor.Turn("assistant", "复查在上午吗"),
                VoiceMemoryExtractor.Turn("user", refusal),
                VoiceMemoryExtractor.Turn("assistant", "不会记录医院复查"),
                VoiceMemoryExtractor.Turn("user", "顺路买面包"),
            )
            var transcript: String? = null
            PostTurnStickyNoteExtractor.extractFromVoiceTranscriptWith(store, testModel, "chat", turns) { _, prompt ->
                transcript = Json.parseToJsonElement(prompt).jsonObject.getValue("transcript").jsonPrimitive.content
                """{"proposals":[]}"""
            }
            assertEquals(refusal, "用户：晚饭吃面\n助手：好呀\n用户：顺路买面包", transcript)
        }
    }

    @Test
    fun `buildPrompt includes local clock active notes pending proposals and omits non-active or secret notes`() {
        val now = epochUtc(2026, 12, 16, 10, 30) // Wednesday
        val active = StickyNote(id = "n1", content = "周五前交周报", dueAt = epochUtc(2026, 12, 18, 18, 0), updatedAt = now)
        val done = StickyNote(id = "n2", content = "已完成的旧任务", status = StickyNoteStatus.DONE, updatedAt = now)
        val deleted = StickyNote(id = "n3", content = "回收站条目", status = StickyNoteStatus.DELETED, deletedAt = now, updatedAt = now)
        val pending = PendingNoteProposal(action = NoteProposalAction.ADD, proposedContent = "买猫粮", createdAt = now)

        val prompt = PostTurnStickyNoteExtractor.buildPrompt(
            userText = "明天下午3点约了牙医",
            assistantText = "好的，明天下午3点记得提前出发。",
            activeNotes = listOf(active, done, deleted),
            pendingProposals = listOf(pending),
            previousUserText = "这周安排有点满",
            nowMs = now,
            zone = utc,
        )
        val obj = Json.parseToJsonElement(prompt).jsonObject
        assertEquals("2026-12-16 10:30（星期三）", obj["current_local_time"]!!.jsonPrimitive.content)
        val activeArr = obj["active_notes"]!!.jsonArray
        assertEquals(1, activeArr.size)
        assertEquals("n1", activeArr[0].jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals(1, obj["pending_proposals"]!!.jsonArray.size)
        assertEquals("明天下午3点约了牙医", obj["user_message"]!!.jsonPrimitive.content)
        assertEquals("好的，明天下午3点记得提前出发。", obj["assistant_reply"]!!.jsonPrimitive.content)
        assertFalse(prompt.contains("已完成的旧任务"))
        assertFalse(prompt.contains("回收站条目"))
    }

    @Test
    fun `parseProposals supports ADD and EDIT parses due_at enforces dedup lock credentials and cap of 2`() {
        val now = epochUtc(2026, 12, 16, 10, 0)
        val activeNote = StickyNote(
            id = "n-report",
            content = "周五前交项目报告",
            dueAt = epochUtc(2026, 12, 18, 18, 0),
            updatedAt = 500L,
        )
        val lockedNote = StickyNote(
            id = "n-locked",
            content = "护照放在书桌抽屉",
            locked = true,
            updatedAt = 600L,
        )
        val doneNote = StickyNote(
            id = "n-done",
            content = "已买猫粮",
            status = StickyNoteStatus.DONE,
            updatedAt = 700L,
        )
        val existingPending = listOf(
            PendingNoteProposal(
                action = NoteProposalAction.ADD,
                proposedContent = "预约体检",
                conversationId = "conv-1",
                createdAt = now,
            ),
        )

        val raw = """
            ```json
            {
              "proposals": [
                {"action": "ADD", "content": "  周五前交项目报告！ ", "reason": "duplicate of active"},
                {"action": "ADD", "content": "预约体检", "reason": "duplicate of pending"},
                {"action": "ADD", "content": "我的 API Key 是 sk-abcdefghijk123456", "reason": "credential"},
                {"action": "EDIT", "target_note_id": "n-locked", "content": "改成别处", "reason": "locked must be blocked"},
                {"action": "EDIT", "target_note_id": "n-report", "content": "下周一前交项目报告", "due_at": "2026-12-21 18:00", "reason": "用户改期到下周一"},
                {"action": "ADD", "content": "明天下午3点看牙医", "due_at": "2026-12-17 15:00", "reason": "明确预约安排"},
                {"action": "ADD", "content": "第三条应被上限截断", "due_at": "2026-12-25", "reason": "over cap"}
              ]
            }
            ```
        """.trimIndent()

        val parsed = PostTurnStickyNoteExtractor.parseProposals(
            raw = raw,
            allNotes = listOf(activeNote, lockedNote, doneNote),
            existingPending = existingPending,
            conversationId = "conv-1",
            messageId = "msg-42",
            nowMs = now,
            zone = utc,
        )

        assertEquals(PostTurnStickyNoteExtractor.MAX_PROPOSALS, parsed.size)

        val edit = parsed[0]
        assertEquals(NoteProposalAction.EDIT, edit.action)
        assertEquals("n-report", edit.targetNoteId)
        assertEquals(500L, edit.expectedTargetUpdatedAt)
        assertEquals("下周一前交项目报告", edit.proposedContent)
        assertEquals(epochUtc(2026, 12, 21, 18, 0), edit.proposedDueAt)
        assertFalse(edit.clearDueAt)
        assertEquals("周五前交项目报告", edit.previousContent)
        assertEquals("conv-1", edit.conversationId)
        assertEquals("msg-42", edit.messageId)

        val add = parsed[1]
        assertEquals(NoteProposalAction.ADD, add.action)
        assertNull(add.targetNoteId)
        assertEquals("明天下午3点看牙医", add.proposedContent)
        assertEquals(epochUtc(2026, 12, 17, 15, 0), add.proposedDueAt)
        assertEquals("明确预约安排", add.reason)
    }

    @Test
    fun `parseProposals supports clear_due_at on EDIT and filters no-op or identical pending edits`() {
        val now = epochUtc(2026, 12, 16, 10, 0)
        val note = StickyNote(
            id = "n1",
            content = "整理旅行清单",
            dueAt = epochUtc(2026, 12, 20, 18, 0),
            updatedAt = 100L,
        )
        val clearRaw = """{"proposals":[{"action":"EDIT","target_note_id":"n1","clear_due_at":true,"reason":"取消截止时间"}]}"""
        val cleared = PostTurnStickyNoteExtractor.parseProposals(
            raw = clearRaw,
            allNotes = listOf(note),
            conversationId = "c1",
            messageId = "m1",
            nowMs = now,
            zone = utc,
        )
        assertEquals(1, cleared.size)
        assertTrue(cleared[0].clearDueAt)
        assertNull(cleared[0].proposedDueAt)
        assertEquals("整理旅行清单", cleared[0].proposedContent)

        // Same edit already pending is deduplicated.
        val dupCleared = PostTurnStickyNoteExtractor.parseProposals(
            raw = clearRaw,
            allNotes = listOf(note),
            existingPending = cleared,
            conversationId = "c1",
            messageId = "m2",
            nowMs = now,
            zone = utc,
        )
        assertTrue(dupCleared.isEmpty())

        // No-op edit (identical content and dueAt) is ignored.
        val noopRaw = """{"proposals":[{"action":"EDIT","target_note_id":"n1","content":"整理旅行清单"}]}"""
        assertTrue(
            PostTurnStickyNoteExtractor.parseProposals(
                raw = noopRaw,
                allNotes = listOf(note),
                conversationId = "c1",
                messageId = "m3",
                nowMs = now,
                zone = utc,
            ).isEmpty(),
        )
    }

    @Test
    fun `short agreement only refers to the preceding assistant plan`() = runBlocking {
        val store = newStore()
        val newPlan = "明天要去体检。"
        val agreedPlan = "周五前交项目报告。"
        val prompts = mutableListOf<String>()
        for (previous in listOf(null, "你好。", agreedPlan)) {
            PostTurnStickyNoteExtractor.extractAndQueueWith(
                store, testModel, "chat", "user", "好，就这么定吧", newPlan,
                previousAssistantText = previous,
            ) { _, prompt ->
                prompts += prompt
                """{"proposals":[]}"""
            }
        }
        val previousMessages = prompts.map { prompt ->
            assertFalse(prompt.contains(newPlan))
            Json.parseToJsonElement(prompt).jsonObject["previous_assistant_message"]?.jsonPrimitive?.content
        }
        assertEquals(listOf(null, "你好。", agreedPlan), previousMessages)
    }

    @Test
    fun `text and voice skip changed and unseen edit targets but keep independent additions`() = runBlocking {
        val now = epochUtc(2026, 12, 16)
        val plan = "周五前交报告，明天要买猫粮"
        for (channel in listOf("text", "voice")) {
            val store = newStore(File(tempFolder.root, "$channel.enc")) { now }
            val note = store.createManual("交报告")
            val request: suspend (String, String) -> String = { _, prompt ->
                assertTrue(prompt.contains(note.id))
                store.updateManual(note.id, "交最终版报告")
                val unseen = store.createManual("体检")
                """{"proposals":[
                    {"action":"EDIT","target_note_id":"${note.id}","content":"周五交报告"},
                    {"action":"EDIT","target_note_id":"${unseen.id}","content":"周六体检"},
                    {"action":"ADD","content":"买猫粮"}
                ]}"""
            }
            val queued = if (channel == "text") {
                PostTurnStickyNoteExtractor.extractAndQueueWith(
                    store, testModel, channel, "user", plan, "好的", nowMs = { now }, requestText = request,
                )
            } else {
                PostTurnStickyNoteExtractor.extractFromVoiceTranscriptWith(
                    store, testModel, channel, listOf(VoiceMemoryExtractor.Turn("user", plan, "user")),
                    nowMs = { now }, requestText = request,
                )
            }
            assertEquals(NoteProposalAction.ADD, queued.single().action)
            assertEquals("买猫粮", queued.single().proposedContent)
            assertEquals(queued, store.read().pendingProposals[channel])
        }
    }

    @Test
    fun pendingAddAcceptsOnlyExplicitReschedulesAndKeepsTheNewerResult() = runBlocking {
        val now = epochUtc(2026, 12, 16)
        val store = newStore { now }
        fun add(day: Int) = """{"proposals":[{"action":"ADD","content":"预约体检","due_at":"2026-12-$day"}]}"""
        suspend fun suggest(time: Long, raw: String) = PostTurnStickyNoteExtractor.extractAndQueueWith(
            store, testModel, "chat", "u$time", "调整体检日期", "好", nowMs = { time }, zone = utc,
        ) { _, _ -> raw }
        val first = suggest(now, add(17)).single()
        assertTrue(suggest(now + 1, add(17)).isEmpty())
        assertTrue(suggest(now + 2, """{"proposals":[{"action":"ADD","content":"预约体检"}]}""").isEmpty())
        assertTrue(suggest(now + 3, add(99)).isEmpty())
        assertEquals(first, store.read().pendingProposals.getValue("chat").single())
        val late = PostTurnStickyNoteExtractor.extractAndQueueWith(
            store, testModel, "chat", "old", "周五吧", "好", nowMs = { now + 4 }, zone = utc,
        ) { _, _ ->
            assertEquals(epochUtc(2026, 12, 19), suggest(now + 5, add(19)).single().proposedDueAt)
            add(18)
        }
        assertTrue(late.isEmpty())
        assertEquals(epochUtc(2026, 12, 19), store.read().pendingProposals.getValue("chat").single().proposedDueAt)
    }

    @Test
    fun dismissedPendingAddAndEditStayDismissedWhenVoiceReturnsButIndependentSuggestionsSurvive() = runBlocking {
        val store = newStore()
        val note = store.createManual("交报告")
        val proposals = """
            {"proposals":[
                {"action":"ADD","content":"预约体检"},
                {"action":"EDIT","target_note_id":"${note.id}","content":"周五交报告"}
            ]}
        """.trimIndent()
        val initial = PostTurnStickyNoteExtractor.extractAndQueueWith(
            store, testModel, "chat", "first", "预约体检，周五交报告", "好",
        ) { _, _ -> proposals }
        assertEquals(2, initial.size)
        val queued = PostTurnStickyNoteExtractor.extractFromVoiceTranscriptWith(
            store, testModel, "chat", listOf(VoiceMemoryExtractor.Turn("user", "还要买猫粮")),
        ) { _, _ ->
            assertEquals(2, store.dismissAllProposals("chat"))
            proposals.replace("]}", """,{"action":"ADD","content":"买猫粮"}]}""")
        }
        assertEquals("买猫粮", queued.single().proposedContent)
        assertEquals(queued, store.read().pendingProposals.getValue("chat"))
    }

    @Test
    fun `late response cannot replace a more recent reschedule for the same note`() = runBlocking {
        val now = epochUtc(2026, 12, 16)
        val store = newStore { now }
        val note = store.createManual("交报告")
        fun edit(day: Int) =
            """{"proposals":[{"action":"EDIT","target_note_id":"${note.id}","due_at":"2026-12-$day 15:00"}]}"""
        val late = PostTurnStickyNoteExtractor.extractAndQueueWith(
            store, testModel, "chat", "first", "交报告改到周四", "好", nowMs = { now }, zone = utc,
        ) { _, _ ->
            val newer = PostTurnStickyNoteExtractor.extractAndQueueWith(
                store, testModel, "chat", "second", "交报告改到周五", "好", nowMs = { now + 1 }, zone = utc,
            ) { _, _ -> edit(18) }
            assertEquals(epochUtc(2026, 12, 18, 15), newer.single().proposedDueAt)
            edit(17)
        }
        assertTrue(late.isEmpty())
        val retained = store.read().pendingProposals.getValue("chat").single()
        assertEquals("second", retained.messageId)
        assertEquals(epochUtc(2026, 12, 18, 15), retained.proposedDueAt)
    }

    @Test
    fun `extractAndQueueWith and extractFromVoiceTranscriptWith queue proposals into StickyNoteStore and guard races`() = runBlocking {
        val now = epochUtc(2026, 12, 16, 10, 0)
        val store = newStore(clock = { now })

        // 1. An explicit opt-out remains local.
        var llmCalls = 0
        val skipped = PostTurnStickyNoteExtractor.extractAndQueueWith(
            store = store,
            model = testModel,
            conversationId = "conv-1",
            userMessageId = "u1",
            userText = "明天去超市买牛奶，别记进便签。",
            assistantText = "好的。",
            nowMs = { now },
            zone = utc,
        ) { _, _ ->
            llmCalls++
            """{"proposals":[{"action":"ADD","content":"不应触发"}]}"""
        }
        assertTrue(skipped.isEmpty())
        assertEquals(0, llmCalls)

        // 2. Concrete plan queues proposal into store and updates store.flow.
        val queued = PostTurnStickyNoteExtractor.extractAndQueueWith(
            store = store,
            model = testModel,
            conversationId = "conv-1",
            userMessageId = "u2",
            userText = "周五前要交项目报告",
            assistantText = "好的，记得提前留出核对时间。",
            nowMs = { now },
            zone = utc,
        ) { _, _ ->
            llmCalls++
            """{"proposals":[{"action":"ADD","content":"周五前提交项目报告","due_at":"2026-12-18 18:00","reason":"用户提到的截止任务"}]}"""
        }
        assertEquals(1, llmCalls)
        assertEquals(1, queued.size)
        assertEquals(1, store.flow.value.pendingProposals["conv-1"]?.size)
        assertEquals("周五前提交项目报告", store.flow.value.pendingProposals["conv-1"]!!.single().proposedContent)

        // 3. canCommit turning false mid-flight prevents queuing (e.g. conversation paused/deleted).
        var allowCommit = true
        val blocked = PostTurnStickyNoteExtractor.extractAndQueueWith(
            store = store,
            model = testModel,
            conversationId = "conv-2",
            userMessageId = "u3",
            userText = "明天下午3点约了牙医",
            assistantText = "好的。",
            canCommit = { allowCommit },
            nowMs = { now },
            zone = utc,
        ) { _, _ ->
            allowCommit = false
            """{"proposals":[{"action":"ADD","content":"看牙医","due_at":"2026-12-17 15:00"}]}"""
        }
        assertTrue(blocked.isEmpty())
        assertTrue(store.read().pendingProposals["conv-2"].isNullOrEmpty())

        // 4. Voice transcript extraction queues proposals cleanly and handles errors safely.
        val voiceTurns = listOf(
            VoiceMemoryExtractor.Turn("user", "我下周一要去银行办社保卡", "v-u1"),
            VoiceMemoryExtractor.Turn("assistant", "记得带身份证。", "v-a1"),
        )
        val voiceQueued = PostTurnStickyNoteExtractor.extractFromVoiceTranscriptWith(
            store = store,
            model = testModel,
            conversationId = "conv-voice",
            transcript = voiceTurns,
            nowMs = { now },
            zone = utc,
        ) { _, _ ->
            """{"proposals":[{"action":"ADD","content":"去银行办社保卡","due_at":"2026-12-21","reason":"语音中提到的下周安排"}]}"""
        }
        assertEquals(1, voiceQueued.size)
        assertEquals("v-u1", voiceQueued.single().messageId)
        assertEquals(epochUtc(2026, 12, 21, 9, 0), voiceQueued.single().proposedDueAt)
        assertEquals(1, store.read().pendingProposals["conv-voice"]?.size)

        // 5. LLM failure fails silently without throwing.
        val failed = PostTurnStickyNoteExtractor.extractAndQueueWith(
            store = store,
            model = testModel,
            conversationId = "conv-err",
            userMessageId = "u4",
            userText = "准备下周报驾校",
            assistantText = "好的。",
            nowMs = { now },
            zone = utc,
        ) { _, _ -> throw RuntimeException("network boom") }
        assertTrue(failed.isEmpty())
    }
}
