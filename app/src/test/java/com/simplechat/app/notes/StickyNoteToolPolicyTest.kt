package com.simplechat.app.notes

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StickyNoteToolPolicyTest : StickyNoteStoreFixture() {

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
}
