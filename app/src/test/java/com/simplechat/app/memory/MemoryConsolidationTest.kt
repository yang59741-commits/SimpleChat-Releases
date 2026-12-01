package com.simplechat.app.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryConsolidationTest {
    private val e1 = MemoryEntry(id = "m1", topic = "写作风格", content = "回答尽量简洁", category = "preference", pinned = true)
    private val e2 = MemoryEntry(id = "m2", topic = "写作习惯", content = "喜欢分点列出结论", category = "preference")
    private val e3 = MemoryEntry(id = "m3", topic = "旧目标", content = "本月看完 Kotlin 协程书", category = "goal")

    @Test fun `merge preserves pinned status and drops merged secondary entry`() {
        val raw = """```json
            {"ops":[
              {"op":"merge","keep_id":"m1","drop_ids":["m2"],"topic":"写作风格","category":"preference","content":"回答简洁，喜欢分点列出结论","reason":"合并同义写作偏好"}
            ]}
            ```""".trimIndent()
        val plan = MemoryConsolidation.parseAndPlan(raw, listOf(e1, e2, e3))
        assertNotNull(plan)
        plan!!
        assertEquals(1, plan.changes.size)
        assertEquals(MemoryConsolidation.Kind.MERGE, plan.changes.single().kind)
        assertEquals(2, plan.resultingEntries.size)
        val merged = plan.resultingEntries.first { it.id == "m1" }
        assertTrue(merged.pinned)
        assertEquals("回答简洁，喜欢分点列出结论", merged.content)
    }

    @Test fun `pinned entries cannot be dropped and credential payloads are ignored`() {
        val raw = """{"ops":[
            {"op":"drop","id":"m1","reason":"删除置顶"},
            {"op":"refine","id":"m2","topic":"密钥","category":"profile","content":"密码是: secret123","reason":"bad"},
            {"op":"drop","id":"nonexistent","reason":"hallucinated"}
        ]}"""
        val plan = MemoryConsolidation.parseAndPlan(raw, listOf(e1, e2, e3))!!
        assertTrue(plan.isEmpty)
        assertEquals(3, plan.resultingEntries.size)
    }

    @Test fun `empty ops produces empty plan and malformed json returns null`() {
        val empty = MemoryConsolidation.parseAndPlan("""{"ops":[]}""", listOf(e1, e2))!!
        assertTrue(empty.isEmpty)
        assertNull(MemoryConsolidation.parseAndPlan("不是JSON", listOf(e1)))
    }

    @Test fun `a refinement colliding with a pinned entry cannot remove it outside the preview`() {
        val plan = MemoryConsolidation.parseAndPlan(
            """{"ops":[{"op":"refine","id":"m2","content":"回答尽量简洁"},{"op":"drop","id":"m3"}]}""",
            listOf(e2, e1, e3),
        )!!
        assertEquals(listOf("m3"), plan.changes.flatMap { it.affectedIds })
        assertEquals(listOf(e2, e1), plan.resultingEntries)
    }

    @Test fun `preview rejects additions deletions and edits made before confirmation`() {
        val entries = listOf(e1, e2)
        val plan = MemoryConsolidation.parseAndPlan("""{"ops":[{"op":"drop","id":"m2"}]}""", entries)!!
        assertEquals(listOf(e1), plan.applyTo(MemoryState(entries = entries))!!.entries)
        for (changed in listOf(entries + e3, listOf(e1), listOf(e1.copy(pinned = false), e2))) {
            assertNull(plan.applyTo(MemoryState(entries = changed)))
        }
    }
}
