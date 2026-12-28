package com.simplechat.app.ui.chat

import com.simplechat.app.db.CompactionEntity
import com.simplechat.app.db.RecapSegment
import com.simplechat.app.db.RecapSegments
import com.simplechat.app.net.TokenizerFamily
import org.junit.Assert.*
import org.junit.Test

class CompactionCheckpointsTest {
    private val family = TokenizerFamily.DEEPSEEK
    private val mode = CompactionPromptMode.GENERAL

    private fun user(id: String, body: String) = UiMessage(id, MessageRole.USER, body)
    private fun answer(id: String, body: String) = UiMessage(id, MessageRole.ASSISTANT, body)
    private val old = CompactionEntity("old", "c", "a0", "叫我小河，记得这次约定。", 100, 120, "u0")
    private val question = user("u1", "继续")
    private val answer = answer("a1", "有件事想告诉你。".repeat(190))
    private val turns = listOf(question, answer)
    private val path = listOf("u0", "a0", "u1", "a1")

    @Test fun shortQuestionPlusOversizeReplyDoesNotCommitOrJudgeSavingsMidway() {
        val log = CompactionCheckpoints(turns, path, old, mode, family, "回顾")
        val windows = CompactionWindows(turns, "旧", "新", "问", "答", "图", 280) { it }
        var calls = 0
        var final: CompletedRecap? = null
        while (windows.hasNext) {
            calls++
            val window = requireNotNull(windows.next(null))
            val result = log.add(window, "片段$calls。")
            if (windows.hasNext) {
                assertFalse(window.canCommit)
                assertNull(result)
            } else final = requireNotNull(result)
        }
        assertTrue(calls > 2)
        val recap = requireNotNull(final)
        assertEquals("a1", recap.through)
        assertTrue(recap.savesTokens)
        assertEquals(2, recap.segments.size)
        assertTrue(recap.overview.contains("叫我小河"))
        for (n in 1..calls) assertTrue("片段$n。" in recap.segments.last().text)
    }

    @Test fun cancelledIntermediateWindowLeavesPriorCommitAndUncoveredPairIntact() {
        val next = listOf(user("u2", "继续"), answer("a2", "这件事还没完。".repeat(110)))
        val log = CompactionCheckpoints(turns + next, path, old, mode, family, "回顾")
        val full = CompactionWindow(CompactionBatch("一轮", 2), 2, true)
        val checkpoint = requireNotNull(log.add(full, "讨论星空。"))
        assertTrue(checkpoint.savesTokens)
        log.committed(checkpoint)
        assertNull(log.add(CompactionWindow(CompactionBatch("问", 1), 3, false), "问题。"))
        val after = old.copy(throughMessageId = checkpoint.through, summary = checkpoint.overview, segments = checkpoint.segments)
        assertEquals(next, orderedOutgoingMessages(turns + next, after))
        assertFalse("问题" in after.summary)
        assertEquals("a1", after.segments.last().endId)
    }

    @Test fun legacyHalfTurnRepairsOnNextQuestionWhileCompleteRecapsStayUntouched() {
        val last = user("u2", "你刚才怎么回答的？")
        val history = turns + last
        assertEquals(history, orderedOutgoingMessages(history, old.copy(throughMessageId = "u1")))
        assertEquals(listOf(last), orderedOutgoingMessages(history, old.copy(throughMessageId = "a1")))
    }

    @Test fun shortOpeningCanAmortizeHeaderWithFollowingCompleteTurn() {
        val first = listOf(user("tiny", "嗯"), answer("a", "好"))
        val log = CompactionCheckpoints(first + turns, emptyList(), null, mode, family, "这是历史回顾")
        val firstPage = log.add(CompactionWindow(CompactionBatch("a", 2), 2, true), "确认。")
        assertFalse(requireNotNull(firstPage).savesTokens)
        val second = requireNotNull(log.add(CompactionWindow(CompactionBatch("b", 2), 4, true), "继续。"))
        assertTrue(second.savesTokens)
        assertEquals(listOf("a", "a1"), second.segments.map { it.endId })
        assertTrue("确认" in second.overview)
    }

    @Test fun newOverviewKeepsCommitmentAndRecentSceneWhileSectionsRetainDetails() {
        val pages = listOf(
            RecapSegment("u0", "a0", "约定称呼小河。星图藏在阁楼南边。"),
            RecapSegment("u1", "a1", (1..700).joinToString("") { "放好第${it}本书。" } + "最后在门外等回复。"),
        )
        val text = CompactionOverview.render(pages, mode, family)
        assertTrue("最后在门外等回复" in text)
        assertTrue("约定称呼小河" in text)
        assertFalse("星图藏在" in text)
        val recap = old.copy(throughMessageId = "a1", summary = text, segments = pages)
        val q = "还记得星图吗？"
        val source = listOf(user("u0", "聊聊地图"), answer("a0", "收好了。")) + turns + user("q", q)
        fun find(msg: String = q, rows: List<UiMessage> = source, room: Int = 260) =
            RecapRecall.select(recap, rows, msg, room, family)
        assertTrue(requireNotNull(find()).contains("星图藏在阁楼南边"))
        assertNull(find(rows = source.filterNot { it.id == "a0" }))
        assertNull(find(room = 4))
        assertNull(find("不要回忆以前说过的星图"))
        assertNull(find("星图的原话怎么说的"))
        assertFalse(CompactionOverview.onPath(recap, path.reversed()))
        assertEquals(listOf(RecapSegment("u0","a0",old.summary)), CompactionOverview.initial(old, path))
        assertTrue(CompactionOverview.initial(old.copy(summary = ""), path).isEmpty())
    }

    @Test fun longLivedIndexesFoldAdjacentOldSectionsWithinStorageBudget() {
        val pieces = (1..RecapSegments.MAX_PARTS).map { i -> RecapSegment("u$i", "a$i", "第$i 次远足。") }
        val pages = CompactionOverview.append(pieces, RecapSegment("u200","a200","最近一次。"), family)
        assertTrue(pages.size in 2..RecapSegments.MAX_PARTS)
        assertEquals("u1", pages.first().startId)
        assertEquals("a200", pages.last().endId)
        assertTrue(pages.first().text.contains("远足"))
        assertTrue(RecapSegments().encode(pages).length <= RecapSegments.MAX_CHARS)
    }

    @Test fun backoffExpiresAndDoesNotBlockAnotherBranch() {
        val block = CompactionRetry("a1", 20_000L)
        assertTrue(block.applies(turns, 19_000L))
        assertFalse(block.applies(listOf(question, answer.copy(id = "b1")), 10_000L))
        assertFalse(block.applies(turns, 20_000L))
    }
}
