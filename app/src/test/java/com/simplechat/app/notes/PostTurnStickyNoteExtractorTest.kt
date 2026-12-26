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
    fun `hasFuturePlanCue catches Chinese and English future plans intentions errands and deadlines`() {
        val positives = listOf(
            "我打算下周开始学 Rust",
            "准备下个月考驾照",
            "周五前要交项目报告",
            "明天下午3点约了牙医",
            "后天晚上8点记得开会",
            "别忘了月底前把房租交了",
            "想开始每天背 30 个单词",
            "想学弹吉他",
            "想买一台新显示器",
            "下周一要去银行办卡",
            "今晚要复习高数",
            "这周把体检预约了",
            "报名参加下个月的半程马拉松",
            "把交报告的时间改到下周三",
            "这个任务的 ddl 是 12 月 20 号",
            "昨天忘交了，明天一定要把报销单提交上去",
            "上周复习了前半本，下周打算把剩下的刷完",
            "我已经约了明天下午3点的牙医",
            "I plan to finish the draft by Friday",
            "I'm going to renew my passport next week",
            "Need to submit the reimbursement form before the deadline",
            "Remind me to buy coffee beans tomorrow",
        )
        for (text in positives) {
            assertTrue("Expected cue match for: $text", PostTurnStickyNoteExtractor.hasFuturePlanCue(text))
        }

        // User short confirmation of an assistant-laid-out concrete plan also passes pre-screen.
        assertTrue(
            PostTurnStickyNoteExtractor.hasFuturePlanCue(
                userText = "好，就这么定吧",
                assistantText = "那你明天晚上先整理大纲，周五前把初稿交上去。",
            ),
        )
    }

    @Test
    fun `hasFuturePlanCue filters out casual chat past tense hypotheticals refusals and credentials`() {
        val negatives = listOf(
            "",
            "   ",
            "好呀",
            "谢谢你",
            "明天天气怎么样？",
            "后天会下雨吗？",
            "这周过得好快啊",
            "好累啊",
            "好想去玩",
            "要是明天不用上班就好了",
            "如果明天中了彩票我就买游艇",
            "昨天去了图书馆",
            "上周考完试了",
            "去年打算学游泳，后来放弃了",
            "之前准备买那台相机，昨天已经买到了",
            "已经把周报提交完了",
            "什么是计划经济？",
            "你准备好了吗？",
            "How is the weather tomorrow?",
            "Yesterday I went to the dentist",
            "Explain how a planet forms.",
            "我打算下周去旅行，但别记进便签",
            "我明天要考驾照，不要记住这件事",
            "明天要换一下 API Key: sk-abcdefghijk123456",
        )
        for (text in negatives) {
            assertFalse("Expected NO cue match for: $text", PostTurnStickyNoteExtractor.hasFuturePlanCue(text))
        }

        // Unsolicited assistant advice when user only complained must NOT trigger extraction.
        assertFalse(
            PostTurnStickyNoteExtractor.hasFuturePlanCue(
                userText = "好累啊，今天加班太久了",
                assistantText = "辛苦了，明天记得早点休息，周末可以安排放松一下。",
            ),
        )
    }

    @Test
    fun `hasFuturePlanCueInTranscript detects user plans including split turns while ignoring visual and refused turns`() {
        val visualOnly = listOf(
            VoiceMemoryExtractor.Turn("visual", "屏幕上写着周五前提交报告", "v1"),
            VoiceMemoryExtractor.Turn("user", "帮我看看这张图讲了什么", "u1"),
        )
        assertFalse(PostTurnStickyNoteExtractor.hasFuturePlanCueInTranscript(visualOnly))

        val refused = listOf(
            VoiceMemoryExtractor.Turn("user", "我打算下周考驾照", "u1"),
            VoiceMemoryExtractor.Turn("user", "刚才那句不要记住", "u2"),
        )
        assertFalse(PostTurnStickyNoteExtractor.hasFuturePlanCueInTranscript(refused))

        val refusedSticky = listOf(
            VoiceMemoryExtractor.Turn("user", "我打算下周考驾照", "u1"),
            VoiceMemoryExtractor.Turn("user", "刚才那句别记进便签", "u2"),
        )
        assertFalse(PostTurnStickyNoteExtractor.hasFuturePlanCueInTranscript(refusedSticky))

        val splitUserPlan = listOf(
            VoiceMemoryExtractor.Turn("user", "我下周", "u1"),
            VoiceMemoryExtractor.Turn("user", "要去医院体检", "u2"),
        )
        assertTrue(PostTurnStickyNoteExtractor.hasFuturePlanCueInTranscript(splitUserPlan))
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
    fun `extractAndQueueWith and extractFromVoiceTranscriptWith queue proposals into StickyNoteStore and guard races`() = runBlocking {
        val now = epochUtc(2026, 12, 16, 10, 0)
        val store = newStore(clock = { now })

        // 1. Casual chat skips LLM completely (0 requests).
        var llmCalls = 0
        val skipped = PostTurnStickyNoteExtractor.extractAndQueueWith(
            store = store,
            model = testModel,
            conversationId = "conv-1",
            userMessageId = "u1",
            userText = "明天天气怎么样？",
            assistantText = "明天晴天。",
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
