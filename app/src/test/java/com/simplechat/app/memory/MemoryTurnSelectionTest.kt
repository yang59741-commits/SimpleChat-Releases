package com.simplechat.app.memory

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class MemoryTurnSelectionTest {
    @Test fun overflowRankingPreservesCallerAliasesAndBudgetSkips() = runBlocking {
        val entries = listOf(
            MemoryEntry(id = "oversized", content = "长".repeat(4000), pinned = true),
            MemoryEntry(id = "topic", content = "项目", topic = "猫咪"),
        ) + (1..178).map { MemoryEntry(id = "m$it", content = "普通内容 $it", updatedAt = it.toLong()) }
        val scores = mapOf("m4" to 1f)
        val expectedCalls = mutableListOf<String>()
        val expected = MemorySelection.contextWithSources(entries, "猫咪", aliasOf = {
            expectedCalls += it.id
            "M${expectedCalls.size}"
        }, semanticScores = scores)

        val caller = Thread.currentThread()
        val calls = mutableListOf<String>()
        val actual = MemorySelection.contextForTurn(entries, "猫咪", aliasOf = {
            assertSame(caller, Thread.currentThread())
            calls += it.id
            "M${calls.size}"
        }, semanticScores = scores)

        assertEquals(listOf("oversized", "m4", "topic"), calls.take(3))
        assertEquals("M2", actual.aliases["m4"])
        assertEquals(expectedCalls, calls)
        assertEquals(expected, actual)
    }

    @Test fun mixedTermsKeepWholeWordsHanPairsAndStopWordFiltering() {
        assertEquals(
            listOf("cat2", "我的猫咪", "的猫", "猫咪"),
            MemorySelection.terms("CAT2  我的猫咪 cat2 what").toList(),
        )
    }
}
