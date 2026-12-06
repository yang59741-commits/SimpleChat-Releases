package com.simplechat.app.embedding

import com.simplechat.app.data.ConversationLookup
import com.simplechat.app.db.LinkedConversationRow
import com.simplechat.app.db.LinkedMessageRow
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemorySelection
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddingHybridTest {

    @Test
    fun `int8 quantization preserves 512d cosine accuracy within 0_005 and uses 516 bytes`() {
        val dims = 512
        val a = FloatArray(dims) { i -> sin((i + 1) * 0.13).toFloat() }
        val b = FloatArray(dims) { i -> cos((i + 1) * 0.13 + 0.4).toFloat() }
        val opposite = FloatArray(dims) { i -> -a[i] }

        val qa = VectorQuantizer.quantize(a)
        val qb = VectorQuantizer.quantize(b)
        val qOpp = VectorQuantizer.quantize(opposite)

        assertEquals(4 + dims, qa.size)
        assertEquals(dims, VectorQuantizer.dimensionsOf(qa))

        val exactCos = floatCosine(a, b)
        val quantCos = VectorQuantizer.cosine(qa, qb)
        assertTrue("Expected |exact - quant| < 0.005, got ${abs(exactCos - quantCos)}", abs(exactCos - quantCos) < 0.005f)
        assertEquals(1.0f, VectorQuantizer.cosine(qa, qa), 0.001f)
        assertEquals(-1.0f, VectorQuantizer.cosine(qa, qOpp), 0.001f)
    }

    @Test
    fun `A2 text preparation strips code blocks skips trivial fillers and caps length`() {
        assertEquals("", EmbeddingText.forUserMessage("好"))
        assertEquals("", EmbeddingText.forUserMessage("继续！"))
        assertEquals("", EmbeddingText.forUserMessage("```kotlin\nval x = 1234567890\n```"))

        val withCode = "上次那个上海工作机会怎么选？\n```python\nprint('huge code block')\n```\n【记忆：M1】"
        assertEquals("上次那个上海工作机会怎么选？", EmbeddingText.forUserMessage(withCode))

        val longMsg = "减脂饮食计划".repeat(120)
        assertEquals(EmbeddingText.USER_CHAR_CAP, EmbeddingText.forUserMessage(longMsg).length)

        assertEquals("[饮食忌口] 海鲜过敏", EmbeddingText.forMemory("饮食忌口", "  海鲜过敏 \n "))
        assertEquals("", EmbeddingText.forSummary("新对话", "", ""))
        assertEquals("标题：东京五日自由行预算", EmbeddingText.forSummary("东京五日自由行预算", "", ""))

        val h1 = VectorQuantizer.contentHash("测试A")
        val h2 = VectorQuantizer.contentHash("测试B")
        assertEquals(32, h1.length)
        assertNotEquals(h1, h2)
    }

    @Test
    fun `RRF fusion boosts dual-hit conversations and recalls semantic-only matches`() {
        val fused = RrfFusion.fuse(
            lexicalIds = listOf("lex-only-1", "both-hit", "lex-only-2"),
            semanticIds = listOf("sem-only-1", "both-hit"),
        )
        assertEquals("both-hit", fused.first().id)
        assertTrue(fused.first().inLexical && fused.first().inSemantic)
        assertTrue(fused.any { it.id == "sem-only-1" && !it.inLexical && it.inSemantic })
    }

    @Test
    fun `vector store isolates signatures filters time windows and scores conversation anchors`() {
        val store = InMemoryVectorStore()
        val vCareer = VectorQuantizer.quantize(floatArrayOf(1f, 0f, 0f, 0f))
        val vDiet = VectorQuantizer.quantize(floatArrayOf(0f, 1f, 0f, 0f))

        val sigA = "https://bailian|qwen3.7-text-embedding|4"
        store.upsertBatch(
            sigA,
            listOf(
                VectorEntry("sum:c1", SqliteVectorStore.KIND_SUMMARY, "c1", "c1", 5000L, "h1", vCareer),
                VectorEntry("usr:m1", SqliteVectorStore.KIND_USER, "c1", "m1", 1000L, "h2", vCareer),
                VectorEntry("usr:m2", SqliteVectorStore.KIND_USER, "c2", "m2", 9000L, "h3", vDiet),
            ),
        )
        store.upsertBatch("old-sig", listOf(VectorEntry("sum:old", "sum", "old", "old", 1L, "h0", vCareer)))
        assertEquals(1, store.count("old-sig"))
        store.deleteOtherSignatures(sigA)
        assertEquals(0, store.count("old-sig"))

        // Exclude current conversation c1 -> nothing matches vCareer
        assertTrue(
            store.search(
                signature = sigA,
                queryVector = vCareer,
                kinds = setOf(SqliteVectorStore.KIND_SUMMARY, SqliteVectorStore.KIND_USER),
                excludeConversationId = "c1",
                minScore = 0.5f,
            ).isEmpty(),
        )

        // Time window since=5000 filters out old user message m1 (createdAt=1000) while keeping summary sum:c1
        val ranged = store.search(
            signature = sigA,
            queryVector = vCareer,
            kinds = setOf(SqliteVectorStore.KIND_SUMMARY, SqliteVectorStore.KIND_USER),
            since = 5000L,
            minScore = 0.5f,
        )
        assertEquals(listOf("sum:c1"), ranged.map { it.itemKey })

        // Conversation-scoped anchor scoring finds m1 inside c1
        val anchors = store.scoreConversationMessages(sigA, "c1", vCareer, minScore = 0.5f)
        assertEquals(listOf("m1"), anchors.map { it.refId })
    }

    @Test
    fun `evidenceJson includes semanticFocusIds alongside surrounding assistant turn when literal terms miss`() {
        val conv = LinkedConversationRow("c1", "周末随想", 10_000L)
        val rows = (1..20).flatMap { turn ->
            val uId = "u$turn"
            val aId = "a$turn"
            val parent = if (turn == 1) "" else "a${turn - 1}"
            listOf(
                LinkedMessageRow(uId, parent, active = true, excluded = false, status = "DONE", role = "user", content = if (turn == 5) "想去魔都换个工作环境" else "日常闲聊第 $turn 轮", createdAt = turn * 100L),
                LinkedMessageRow(aId, uId, active = true, excluded = false, status = "DONE", role = "assistant", content = if (turn == 5) "建议年底发完年终奖再搬去上海" else "好的第 $turn 轮", createdAt = turn * 100L + 10L),
            )
        }
        val json = ConversationLookup.evidenceJson(
            conversation = conv,
            rows = rows,
            terms = listOf("跳槽"),
            semanticFocusIds = setOf("u5"),
        )
        assertTrue(json.contains("想去魔都换个工作环境"))
        assertTrue(json.contains("建议年底发完年终奖再搬去上海"))
    }

    @Test
    fun `deleted memories cannot displace a live memory before the next index cleanup`() {
        val store = InMemoryVectorStore()
        val query = VectorQuantizer.quantize(floatArrayOf(1f, 0f, 0f, 0f))
        val related = VectorQuantizer.quantize(floatArrayOf(1f, 1f, 0f, 0f))
        val stale = (1..30).map { VectorEntry("mem:old-$it", SqliteVectorStore.KIND_MEMORY, "", "old-$it", 1, "", query) }
        val live = VectorEntry("mem:live", SqliteVectorStore.KIND_MEMORY, "", "live", 2, "", related)
        store.upsertBatch("sig", stale + live)
        val hits = store.search("sig", query, setOf(SqliteVectorStore.KIND_MEMORY), limit = 1, eligibleRefIds = setOf("live"))
        assertEquals(listOf("live"), hits.map { it.refId })
    }

    @Test
    fun `Bailian endpoint detection and overflow memory semantic reranking work as expected`() {
        assertTrue(EmbeddingApi.isBailianCompatibleEndpoint("https://ws-abc.cn-beijing.maas.aliyuncs.com/compatible-mode/v1"))
        assertFalse(EmbeddingApi.isBailianCompatibleEndpoint("https://api.openai.com/v1"))

        val fillerEntries = (1..35).map { idx ->
            MemoryEntry(
                id = "m-$idx",
                topic = "日常记录$idx",
                content = "这是一条较长的普通历史记录内容用于填满默认展开槽位编号 $idx",
                category = "context",
                updatedAt = 1_700_000_000_000L + idx,
            )
        }
        val allergy = MemoryEntry(
            id = "m-allergy",
            topic = "身体情况",
            content = "吃虾蟹会出现严重荨麻疹",
            category = "context",
            updatedAt = 1_690_000_000_000L,
        )
        val all = fillerEntries + allergy
        assertTrue(MemorySelection.wouldOverflow(all))

        // Without semantic score, literal query "今晚聚餐点什么菜" misses "吃虾蟹会出现严重荨麻疹" and drops old entry
        val withoutSem = MemorySelection.selectedEntries(all, "今晚聚餐点什么菜")
        assertFalse(withoutSem.any { it.id == "m-allergy" })

        // With semantic score, m-allergy is promoted into the active selected window
        val withSem = MemorySelection.selectedEntries(all, "今晚聚餐点什么菜", semanticScores = mapOf("m-allergy" to 0.62f))
        assertTrue(withSem.any { it.id == "m-allergy" })
    }

    private fun floatCosine(a: FloatArray, b: FloatArray): Float {
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        return (dot / (sqrt(na) * sqrt(nb))).toFloat()
    }
}
