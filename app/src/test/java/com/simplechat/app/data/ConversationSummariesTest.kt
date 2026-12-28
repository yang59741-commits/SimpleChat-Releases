package com.simplechat.app.data

import com.simplechat.app.db.ConversationSummaryEntity
import com.simplechat.app.db.LinkedMessageRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationSummariesTest {
    private fun path(count: Int, length: Int = 10) = (1..count).map {
        LinkedMessageRow("m$it", "", true, false, "DONE", if (it % 2 == 1) "user" else "assistant", "第${it}条" + "字".repeat(length), it.toLong())
    }

    private fun summary(count: Int, through: String) = ConversationSummaryEntity("c", "旧摘要", "", count, through, 0L)

    @Test fun anActiveDescendantOfAnAbandonedBranchCannotSupplyPriorContext() {
        val rows = path(5).mapIndexed { i, row ->
            row.copy(parentId = listOf("", "m1", "m2", "m1", "m4")[i], active = i != 1)
        }
        val current = ConversationLookup.activeEvidence(rows)
        val abandoned = summary(3, "m3")
        assertEquals(listOf("m1", "m4", "m5"), current.map { it.id })
        assertFalse(ConversationSummaries.matchesPath(current, abandoned))
        assertTrue(ConversationSummaries.matchesPath(current, summary(2, "m4")))
    }

    @Test fun changedCoverageRequiresARewriteEvenWhenTheLastMessageIsStillVisible() {
        val shortened = path(6).filterNot { it.id == "m2" }
        val old = summary(4, "m4")
        assertFalse(ConversationSummaries.matchesPath(shortened, old))
        assertTrue(ConversationSummaries.needsSummary(shortened, old, minNew = 4))
        assertTrue(ConversationSummaries.matchesPath(path(6), old))
    }

    @Test fun `parse reads both lines and splits keywords`() {
        val parsed = ConversationSummaries.parse("摘要：讨论了减脂期间的饮食安排。\n关键词：减脂、减肥，饮食；控糖、减脂")
        assertEquals("讨论了减脂期间的饮食安排。", parsed!!.summary)
        assertEquals(listOf("减脂", "减肥", "饮食", "控糖"), parsed.keywords)
    }

    @Test fun `parse tolerates markdown decoration and english labels`() {
        val parsed = ConversationSummaries.parse("**Summary:** Planned the release.\n- **Keywords**: release, deploy")
        assertEquals("Planned the release.", parsed!!.summary)
        assertEquals(listOf("release", "deploy"), parsed.keywords)
    }

    @Test fun `parse rejects output without a summary line`() {
        assertNull(ConversationSummaries.parse("好的，这段对话讲了减脂。"))
        assertNull(ConversationSummaries.parse("关键词：减脂"))
        assertNull(ConversationSummaries.parse(""))
    }

    @Test fun `parse caps keyword count and overly long summaries`() {
        val keywords = (1..20).joinToString("、") { "词$it" }
        val parsed = ConversationSummaries.parse("摘要：" + "长".repeat(1000) + "\n关键词：$keywords")!!
        assertEquals(ConversationSummaries.MAX_KEYWORDS, parsed.keywords.size)
        assertTrue(parsed.summary.length <= ConversationSummaries.SUMMARY_CHARS * 2 + 1)
    }

    @Test fun `short conversations never need a summary unless substantive`() {
        assertFalse(ConversationSummaries.needsSummary(path(3), null, 1))
        assertTrue(ConversationSummaries.needsSummary(path(2, length = 150), null, 4))
        assertTrue(ConversationSummaries.needsSummary(path(4), null, 4))
    }

    @Test fun `existing summaries are rewritten after enough new messages or a branch change`() {
        assertFalse(ConversationSummaries.needsSummary(path(6), summary(4, "m4"), 4))
        assertTrue(ConversationSummaries.needsSummary(path(6), summary(4, "m4"), 2))
        assertTrue(ConversationSummaries.needsSummary(path(8), summary(4, "m4"), 4))
        // The message the summary ended at is no longer on the active path.
        assertTrue(ConversationSummaries.needsSummary(path(5), summary(4, "edited"), 4))
    }

    @Test fun `material includes title, previous summary and the full transcript when it fits`() {
        val text = ConversationSummaries.material("饮食", "旧摘要", path(4))
        assertTrue(text.startsWith("会话标题：饮食"))
        assertTrue("此前的摘要：旧摘要" in text)
        assertTrue("用户：第1条" in text)
        assertTrue("助手：第4条" in text)
        assertFalse("中间省略" in text)
    }

    @Test fun `long transcripts keep the beginning and the end and mark the gap`() {
        val text = ConversationSummaries.material("长会话", null, path(200, 300))
        assertTrue("用户：第1条" in text)
        assertTrue("助手：第200条" in text)
        assertTrue("中间省略" in text)
        assertFalse("此前的摘要" in text)
        assertTrue(text.length < 7000)
    }
}
