package com.simplechat.app.data

import com.simplechat.app.db.LinkedConversationRow
import com.simplechat.app.db.LinkedMessageRow
import kotlin.math.ln
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchIndexTest {
    @Test fun `index splits cjk into overlapping bigrams and keeps other words whole`() {
        assertEquals("减脂 脂计 计划 kotlin 2024", SearchTokens.index("减脂计划，Kotlin 2024！"))
        // NFKC folds full-width letters and digits before lowercasing.
        assertEquals("abc 12", SearchTokens.index("ＡＢＣ　１２"))
        // A single CJK character between punctuation stays a token of its own.
        assertEquals("茶", SearchTokens.index("（茶）"))
    }

    @Test fun `query phrases use the same segmentation as the index`() {
        assertEquals("\"减脂\"", SearchTokens.query("减脂").match)
        assertEquals("\"kotlin 协程\"", SearchTokens.query("kotlin协程").match)
        // The last word of three or more letters becomes a prefix match.
        assertEquals("\"android*\"", SearchTokens.query("Android").match)
        // A lone CJK character next to a word is a bigram fragment, not a token.
        assertEquals("\"a\"", SearchTokens.query("a股").match)
    }

    @Test fun `query keeps one group per keyword and adds partial windows for long cjk runs`() {
        val query = SearchTokens.query("长期记忆检索 减脂")
        assertEquals(2, query.groups)
        val expressions = query.phrases.map { it.expression }
        assertTrue("\"长期 期记 记忆 忆检 检索\"" in expressions)
        assertTrue("\"长期 期记\"" in expressions)
        assertTrue("\"记忆 忆检\"" in expressions)
        assertEquals(setOf(0), query.phrases.filter { it.expression != "\"减脂\"" }.map { it.group }.toSet())
        assertEquals(1, query.phrases.single { it.expression == "\"减脂\"" }.group)
    }

    @Test fun `punctuation-only queries are empty`() {
        assertTrue(SearchTokens.query("？？ ，。").isEmpty)
        assertTrue(SearchTokens.query("").isEmpty)
    }

    private fun blob(vararg values: Int): ByteArray = ByteArray(values.size * 4).also { bytes ->
        values.forEachIndexed { i, v -> for (k in 0 until 4) bytes[i * 4 + k] = (v ushr (8 * k)).toByte() }
    }

    @Test fun `matchinfo parses pcnalx and scores bm25 per phrase`() {
        // p=1 c=2 n=10, a=[0,10], l=[0,5], x: column 0 (0,0,0), column 1 (2,6,3)
        val info = MatchInfo.parse(blob(1, 2, 10, 0, 10, 0, 5, 0, 0, 0, 2, 6, 3))
        assertNotNull(info)
        info!!
        assertEquals(1, info.phrases)
        assertEquals(2, info.columns)
        assertEquals(2, info.hits(0, 1))
        assertEquals(0.0, info.bm25(0)[0], 0.0)
        val idf = ln(1 + (10 - 3 + 0.5) / (3 + 0.5))
        val norm = 1 - 0.75 + 0.75 * 5 / 10.0
        assertEquals(idf * 2 * 2.2 / (2 + 1.2 * norm), info.bm25(1)[0], 1e-9)
    }

    @Test fun `malformed matchinfo blobs are rejected`() {
        assertNull(MatchInfo.parse(null))
        assertNull(MatchInfo.parse(ByteArray(5)))
        // Declares two phrases but carries data for one.
        assertNull(MatchInfo.parse(blob(2, 2, 10, 0, 10, 0, 5, 0, 0, 0, 2, 6, 3)))
    }

    private fun hit(conversation: String, ref: String, kind: String, vararg scores: Double) =
        HistoryRanking.Hit(conversation, ref, kind, 0L, scores)

    @Test fun `ranking rewards title hits and keyword coverage`() {
        val query = SearchTokens.query("减脂 计划")
        val now = 100L * 86_400_000
        val ranked = HistoryRanking.rank(
            listOf(
                hit("body-only", "m1", HistoryRanking.KIND_ASSISTANT, 1.0, 0.0),
                hit("title", "title", HistoryRanking.KIND_TITLE, 1.0, 1.0),
                hit("both-in-body", "m2", HistoryRanking.KIND_USER, 1.0, 1.0),
            ),
            query, updatedAt = { 0L }, now = now,
        )
        assertEquals(listOf("title", "both-in-body", "body-only"), ranked.map { it.conversationId })
        assertEquals(1.0, ranked.first().coverage, 0.0)
        assertEquals(0.5, ranked.last().coverage, 0.0)
        assertEquals(listOf("m1"), ranked.last().messageIds)
        assertTrue(ranked.first().messageIds.isEmpty())
    }

    @Test fun `ranking prefers recent conversations when relevance ties and drops zero scores`() {
        val query = SearchTokens.query("减脂")
        val now = 100L * 86_400_000
        val updated = mapOf("old" to 0L, "new" to now, "none" to now)
        val ranked = HistoryRanking.rank(
            listOf(
                hit("old", "a", HistoryRanking.KIND_USER, 1.0),
                hit("new", "b", HistoryRanking.KIND_USER, 1.0),
                hit("none", "c", HistoryRanking.KIND_USER, 0.0),
            ),
            query, updatedAt = { updated.getValue(it) }, now = now,
        )
        assertEquals(listOf("new", "old"), ranked.map { it.conversationId })
    }

    @Test fun `only the best three messages count with decaying weight`() {
        val query = SearchTokens.query("减脂")
        val many = HistoryRanking.rank(
            (1..6).map { hit("c", "m$it", HistoryRanking.KIND_ASSISTANT, 1.0) },
            query, updatedAt = { 0L }, now = Long.MAX_VALUE / 2,
        ).single()
        // 1 + 1/2 + 1/4, full coverage, no recency boost left.
        assertEquals(1.75, many.score, 1e-6)
        assertEquals(6, many.messageIds.size)
    }

    private fun row(id: String, at: Long, role: String = "user", content: String = "内容 $id") =
        LinkedMessageRow(id, "", true, false, "DONE", role, content, at)

    @Test fun `within keeps messages inside an inclusive range`() {
        val rows = listOf(row("a", 10), row("b", 20), row("c", 30))
        assertEquals(rows, ConversationLookup.within(rows, null, null))
        assertEquals(listOf("b", "c"), ConversationLookup.within(rows, 20, null).map { it.id })
        assertEquals(listOf("a", "b"), ConversationLookup.within(rows, null, 20).map { it.id })
        assertEquals(listOf("b"), ConversationLookup.within(rows, 15, 25).map { it.id })
    }

    @Test fun `candidates json carries the summary and focuses on ranked messages`() {
        val candidate = ConversationLookup.Candidate(
            LinkedConversationRow("c1", "饮食", 42L),
            listOf(row("m1", 1, content = "今天吃了什么"), row("m2", 2, "assistant", "建议减脂期控制碳水")),
            score = 0,
            summary = "讨论减脂饮食（关键词：减肥、控糖）",
            focusIds = listOf("m2"),
        )
        val root = Json.parseToJsonElement(ConversationLookup.candidatesJson(listOf(candidate), listOf("减肥"))).jsonObject
        val item = root["candidates"]!!.jsonArray.single().jsonObject
        assertEquals("讨论减脂饮食（关键词：减肥、控糖）", item["summary"]!!.jsonPrimitive.content)
        assertEquals(42L, item["updated_at"]!!.jsonPrimitive.content.toLong())
        val snippets = item["snippets"]!!.jsonArray.map { it.jsonObject["message_id"]!!.jsonPrimitive.content }
        assertEquals("m2", snippets.first())
    }

    @Test fun `candidates json omits a blank summary`() {
        val candidate = ConversationLookup.Candidate(LinkedConversationRow("c1", "t", 1L), listOf(row("m1", 1)), 0)
        val item = Json.parseToJsonElement(ConversationLookup.candidatesJson(listOf(candidate), emptyList())).jsonObject["candidates"]!!
            .jsonArray.single().jsonObject
        assertFalse("summary" in item)
    }

    @Test fun `attachment index extractor captures text files and vision descriptions while skipping images`() {
        val attachments = listOf(
            Attachment(Attachment.Kind.IMAGE, "photo.jpg", "image/jpeg", "BASE64DATA"),
            Attachment(Attachment.Kind.TEXT, "体检报告.txt", "text/plain", "血常规一切正常"),
            com.simplechat.app.media.VisionDescriptions.attachment(0, "截图显示周五下午三点开会"),
        )
        val extracted = SearchIndexer.extractAttachmentIndexText(Attachments.encode(attachments))
        assertTrue("体检报告.txt" in extracted)
        assertTrue("血常规一切正常" in extracted)
        assertTrue("周五下午三点开会" in extracted)
        assertFalse("BASE64DATA" in extracted)
        assertFalse("simplechat-vision-description-" in extracted)
    }

    @Test fun `ui search merge keeps exact hit snippet, appends summary synonym hits, and preserves pinned order`() {
        val c1 = com.simplechat.app.db.ConversationEntity(id = "c1", title = "置顶对话", mode = "CREATIVE", provider = "DEEPSEEK", model = "m", pinned = true, pinnedAt = 100L, createdAt = 1L, updatedAt = 10L)
        val c2 = com.simplechat.app.db.ConversationEntity(id = "c2", title = "减脂安排", mode = "CREATIVE", provider = "DEEPSEEK", model = "m", pinned = false, createdAt = 1L, updatedAt = 20L)
        val exact = listOf(com.simplechat.app.db.ConversationSearchHit(c2, null, null))
        val fts = listOf(
            com.simplechat.app.db.ConversationSearchHit(c2, "摘要命中：控制碳水", null),
            com.simplechat.app.db.ConversationSearchHit(c1, "摘要命中：减脂计划", "m9"),
        )
        val merged = ConversationSearch.mergeUiHits(exact, fts)
        assertEquals(listOf("c1", "c2"), merged.map { it.conversation.id })
        assertEquals("摘要命中：控制碳水", merged[1].snippet)
        assertEquals("m9", merged[0].messageId)
    }
}
