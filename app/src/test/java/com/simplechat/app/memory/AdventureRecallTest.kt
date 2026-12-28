package com.simplechat.app.memory

import com.simplechat.app.data.ContextBudget
import com.simplechat.app.net.ModelInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AdventureRecallTest {
    @get:Rule val folder = TemporaryFolder()
    private fun fixture() = MemoryWarehouseTest.StoreFixture(folder.newFolder()) { 1_805_000_000_000L }

    private fun story(index: Int) = MemoryEntry(
        id = "story-$index", sourceConversationId = "run-$index",
        topic = "奇遇·浮空城·灯火归途", content = ADVENTURE_MEMORY_TAG + "去集市买果子",
    )

    @Test fun theFictionLabelDoesNotCountAsEvidenceOfRealExperience() {
        val stories = List(120, ::story)
        val query = "我的现实经历"
        assertEquals(0, MemorySelection.relevance(stories.first(), MemorySelection.terms(query)))
        assertTrue(MemorySelection.selectedEntries(stories, query).isEmpty())
        assertTrue(MemoryTiering.collectTurnHits(stories, userText = query).isEmpty())
        assertEquals(3, MemorySelection.selectedEntries(stories, "奇遇").size)
        val cited = MemoryTiering.collectTurnHits(stories, userText = "奇遇", citedMemoryIds = setOf("story-2"))
        assertEquals(setOf("story-2"), cited.keys)
        for (specific in listOf("还记得我们去集市买果子吗", "浮空城", "灯火归途")) {
            val selected = MemorySelection.selectedEntries(stories, specific)
            assertEquals(3, selected.size)
            assertTrue(selected.all { it.content.startsWith(ADVENTURE_MEMORY_TAG) })
        }
        val archive = MemoryWarehouseState(entries = listOf(WarehouseEntry(story(0), archivedAt = 1L)))
        assertTrue(MemoryWarehouseSearch.search(archive, "现实经历").warehouseEntries.isEmpty())
        assertEquals(1, MemoryWarehouseSearch.search(archive, "奇遇").warehouseEntries.size)
        assertEquals(1, MemoryWarehouseSearch.search(archive, "集市").warehouseEntries.size)
    }

    @Test fun browsingTheCategoryDoesNotCreditEveryAdventure() = runBlocking {
        val f = fixture()
        f.seedRawState(MemoryState(entries = List(3, ::story)))
        val engaged = mutableSetOf<String>()
        suspend fun read(args: String): String {
            val tools = requireNotNull(f.engine.toolsForTurn("chat", "user", "奇遇", onActiveMemoryEngaged = { engaged += it }))
            return tools.execute("read_memories", args)
        }
        assertFalse("去集市" in read("""{"query":"现实经历"}"""))
        assertTrue("去集市" in read("""{"query":"奇遇"}"""))
        assertTrue("去集市" in read("""{"category":"daily"}"""))
        assertTrue(engaged.isEmpty())
        assertTrue("去集市" in read("""{"query":"集市"}"""))
        assertEquals(3, engaged.size)
    }

    @Test fun legacyAndBatchCategorizedAdventuresStayDailyAndAppearOnlyOnceInVoice() = runBlocking {
        val f = fixture()
        val legacy = story(0).copy(category = "profile")
        val real = MemoryEntry(id = "real", content = "早餐喜欢豆浆")
        f.seedRawState(MemoryState(entries = listOf(legacy, real)))
        assertEquals("", f.memoryStore.read().entries.first().category)
        f.memoryStore.setCategory(setOf(legacy.id, real.id), "preference")
        val entries = f.memoryStore.read().entries
        assertEquals(listOf("", "preference"), entries.map { it.category })
        val tools = requireNotNull(f.engine.toolsForTurn("chat", "user", "偏好"))
        val prefs = tools.execute("read_memories", """{"category":"preference"}""")
        assertTrue("豆浆" in prefs && "去集市" !in prefs)
        assertEquals(1, MemorySelection.voiceContext(listOf(legacy)).lines().count { "去集市" in it })
    }

    @Test fun editorUsesRunIdentityEvenIfTwoMemoriesHaveIdenticalText() {
        val first = story(1)
        val second = story(2)
        val entries = listOf(first, second)
        assertFalse(MemoryRules.duplicateForEdit(entries, first, first.content))
        assertTrue(MemoryRules.duplicateForEdit(entries, first.copy(id = "other"), "内容修改"))
        val regular = MemoryEntry(content = "晴天")
        assertTrue(MemoryRules.duplicateForEdit(listOf(regular), null, "晴天。"))
    }

    @Test fun smallWindowExtractionReservesItsDeduplicationBudgetForOrdinaryMemories() {
        val stories = List(30) { story(it).copy(pinned = true) }
        val ordinary = List(75) { MemoryEntry(id = "book-$it", topic = "读书", content = "书".repeat(190) + it) }
        val model = ModelInfo("test", "Test", contextWindow = 4096, isKnownWindow = true)
        val user = "我每天晚上喜欢读书"
        val prompt = requireNotNull(fitMemoryExtractionPrompt(
            stories + ordinary, user, model, ContextBudget.MODEL_MAX_CAP, PostTurnMemoryExtractor.SYSTEM_PROMPT,
        ) { PostTurnMemoryExtractor.buildPrompt(user, "", it) })
        assertTrue("book-" in prompt)
        assertFalse("去集市" in prompt)
    }
}
