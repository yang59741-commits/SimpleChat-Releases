package com.simplechat.app.memory

import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryDiversityTest {
    private val original = MemoryEntry(
        "first", "我喜欢周末去河边散步看晚霞和白鹭，路过公园时顺便拍些花草的照片。", category = "preference",
    )
    private val almostSame = original.copy(id = "similar", content = original.content + "很开心。")
    private val another = original.copy(id = "music", content = "我喜欢周末听民谣。")

    @Test fun nearbyDescriptionsYieldToDifferentRelevantDetailsWithoutDiscardingRecords() {
        val scores = mapOf(original to 12.0, almostSame to 11.0, another to 10.0)
        val ranked = MemoryDiversity.rank(emptyList(), listOf(original, almostSame, another), scores)
        assertEquals(listOf(original, another, almostSame), ranked)
        assertEquals(listOf(another, almostSame), MemoryDiversity.rank(listOf(original), listOf(almostSame, another), scores))
    }

    @Test fun doNotDemoteRevisionsAmountsAgreementsOrAConsiderablyBetterMatch() {
        for (entry in listOf(
            almostSame.copy(content = original.content + "仅限周末。"),
            almostSame.copy(content = original.content + "9点。"),
            almostSame.copy(category = "agreement"),
            almostSame.copy(content = original.content + "不再去了。"),
        )) {
            val ranked = MemoryDiversity.rank(listOf(original), listOf(entry, another), mapOf(entry to 12.0, another to 11.0))
            assertEquals(entry, ranked.first())
        }
        assertEquals(almostSame, MemoryDiversity.rank(listOf(original), listOf(almostSame, another),
            mapOf(almostSame to 12.0, another to 2.0)).first())
    }
}
