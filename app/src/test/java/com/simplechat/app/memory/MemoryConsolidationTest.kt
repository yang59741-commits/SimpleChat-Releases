package com.simplechat.app.memory

import kotlinx.serialization.json.jsonArray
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

    @Test
    fun `MemoryConsolidation extractJsonObject ignores prose braces and merge preserves source links and earliest createdAt`() {
        val proseWithFenced = """
            好的，注意不要把 {example} 这种占位符当成结果，下面是严格整理方案：
            ```json
            {"ops":[{"op":"merge","keep_id":"m1","drop_ids":["m2"],"topic":"饮品偏好","category":"preference","content":"喜欢喝冰美式 {无糖}","reason":"合并同义"}]}
            ```
            如有需要可参考 {footer}。
        """.trimIndent()
        val extractedFenced = MemoryConsolidation.extractJsonObject(proseWithFenced)
        assertNotNull(extractedFenced)
        assertTrue("ops" in extractedFenced!!)

        val proseWithUnfencedBalanced = """
            前文说明 {placeholder} 与 {"note":"unrelated"} 都不含 ops，真实方案如下：
            {"ops":[{"op":"drop","id":"m2","reason":"包含 {花括号} 的理由"}]} 尾部说明 {end}
        """.trimIndent()
        val extractedBalanced = MemoryConsolidation.extractJsonObject(proseWithUnfencedBalanced)
        assertNotNull(extractedBalanced)
        assertEquals(1, extractedBalanced!!["ops"]!!.jsonArray.size)

        val keepWithoutSource = MemoryEntry(
            id = "m1",
            topic = "饮品偏好",
            content = "喜欢喝美式",
            category = "preference",
            sourceConversationId = "",
            sourceMessageId = "",
            createdAt = 2_000L,
            updatedAt = 3_000L,
        )
        val dropWithEarlierSource = MemoryEntry(
            id = "m2",
            topic = "咖啡",
            content = "不加糖",
            category = "preference",
            sourceConversationId = "conv-origin",
            sourceMessageId = "msg-origin",
            createdAt = 1_000L,
            updatedAt = 2_500L,
        )
        val plan = MemoryConsolidation.parseAndPlan(proseWithFenced, listOf(keepWithoutSource, dropWithEarlierSource))!!
        val merged = plan.resultingEntries.single()
        assertEquals("m1", merged.id)
        assertEquals("conv-origin", merged.sourceConversationId)
        assertEquals("msg-origin", merged.sourceMessageId)
        assertEquals(1_000L, merged.createdAt)
        assertEquals("喜欢喝冰美式 {无糖}", merged.content)
    }
}
