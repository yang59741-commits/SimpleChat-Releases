package com.simplechat.app.data

import com.simplechat.app.db.CompanionEvidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionCandidatesTest {
    private fun row(id: String, at: Long, user: String) = CompanionEvidence(id, "c-$id", user, "好呀。", at)

    @Test fun fullHistorySearchKeepsShortTopicNamesAndUsesOnlyQuotedIndexTokens() {
        val chinese = CompanionCandidates.topicMatch("还记得我们之前聊过的海岛吗？")
        assertTrue("\"海岛\"" in chinese)
        assertFalse("记得" in chinese)
        val english = CompanionCandidates.topicMatch("Remember the aquarium? \" OR (*:)")
        assertEquals("\"aquarium\"", english)
        assertTrue(CompanionCandidates.topicMatch("Where did we leave off?\naquarium").contains("\"aquarium\""))
    }

    @Test fun boundedFusionKeepsOldSourcesAndTheRequestedAnchorWithoutDuplicatingHits() {
        val recent = (1L..250L).map { row("r$it", 1000 + it, "我准备看第${it}集") }
        val topic = row("topic", 100, "我们一起去过海岛")
        val anchor = row("anchor", 10, "我们一起爬过山")
        val date = row("date", 70, "我们一起看过星星")
        val rows = CompanionCandidates.fuse(
            listOf(recent, listOf(topic), listOf(topic, date, anchor)),
            setOf("anchor"), 60L..80L,
        )
        assertTrue(rows.size <= CompanionCandidates.LIMIT)
        assertEquals(1, rows.count { it.replyId == "topic" })
        assertTrue(anchor in rows && date in rows)
        assertTrue(rows.zipWithNext().all { (a, b) -> a.createdAt >= b.createdAt })
    }

    @Test fun nearIdenticalEventsDoNotEraseDifferentNumbersOrLaterChanges() {
        val rows = listOf(
            row("new", 110, "我们一起去过海岛 2 次！"),
            row("repeat", 100, "我们一起去过海岛 2 次。"),
            row("prior", 90, "我们一起去过海岛 1 次。"),
            row("revision", 120, "海岛的行程改到周日了"),
        )
        assertEquals(
            listOf("revision", "new", "prior"),
            CompanionCandidates.fuse(listOf(rows), emptySet(), null).map { it.replyId },
        )
    }

    @Test fun repeatedCelebrationIsMergedButNearbyFactsAndPromisesRemainSeparate() {
        val message = "我终于和小白一起完成了去年五月开始的海边公园二十公里越野跑训练计划！"
        val best = row("best", 100, message)
        val keep = listOf(
            best,
            row("otherPerson", 90, message.replace("小白", "小青")),
            row("otherDate", 85, message.replace("五月", "六月")),
            row("otherDay", 86_400_100, message),
            row("negated", 80, message.replace("完成了", "没能完成")),
            row("promise1", 70, "我们一起去看海").copy(assistant = "我会陪你去看海。"),
            row("promise2", 60, "我们一起去看海").copy(assistant = "我会陪你去看海。"),
        )
        val similar = row("similar", 95, message.replace("终于", "总算"))
        val result = CompanionCandidates.fuse(listOf(keep + similar), emptySet(), null)
        assertEquals(keep.toSet(), result.toSet())
        assertTrue(similar in CompanionCandidates.fuse(listOf(keep + similar), setOf("similar"), null))
    }
}
