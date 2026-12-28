package com.simplechat.app.memory

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AdventureMemoryTest {
    @get:Rule val folder = TemporaryFolder()
    private fun fixture() = MemoryWarehouseTest.StoreFixture(folder.newFolder()) { 1_805_000_000_000L }

    @Test fun dailyAdventureIsTaggedInOrdinaryRecallAndNeverOverwritesReality() = runBlocking {
        val f = fixture()
        val real = MemoryEntry(content = "用户在现实里喜欢吃冰淇淋", topic = "奇遇·虚构故事")
        f.seedRawState(MemoryState(entries = listOf(real)))
        val store = f.memoryStore
        assertTrue(store.saveAdventureMemory("story", "last", "两人乘上云端列车", "城堡末班车", "钟响之前"))
        assertTrue(store.saveAdventureMemory("story", "retry", "另一个结局"))
        val entries = store.read().entries
        assertEquals(2, entries.size)
        assertEquals(real, entries.first())
        val entry = entries.last()
        assertTrue(entry.isAdventureMemory)
        assertEquals(MemoryOrigin.ADVENTURE, entry.origin)
        assertTrue("城堡末班车" in entry.topic && "钟响之前" in entry.topic)
        assertEquals("story", entry.sourceConversationId)
        assertEquals("last", entry.sourceMessageId)
        assertEquals("", entry.category)
        assertTrue(entry in MemoryZone.entriesFor(MemoryZone.DAILY, entries))
        assertTrue(ADVENTURE_MEMORY_TAG in f.engine.contextFor("列车", "daily"))
        assertTrue(ADVENTURE_MEMORY_TAG in f.engine.voiceContext("daily"))
        val tools = requireNotNull(f.engine.toolsForTurn("daily", "question", "还记得列车吗"))
        assertTrue(ADVENTURE_MEMORY_TAG in tools.execute("read_memories", """{"query":"列车"}"""))
        val daily = tools.execute("read_memories", """{"category":"daily","query":"列车","include_archive":false}""")
        assertTrue(ADVENTURE_MEMORY_TAG in daily)
        assertTrue("钟响之前" in daily)
        assertTrue(store.saveAdventureMemory("second", "m2", "在海边和小猫躲雨"))
        store.delete(entry.id)
        assertEquals(2, store.read().entries.size)
        assertFalse(ADVENTURE_MEMORY_TAG + "两人乘上云端列车" in f.engine.contextFor("列车", "daily"))
    }

    @Test fun honorsPauseDisabledReadOnlyAndCapacityProtection() = runBlocking {
        val f = fixture()
        for (state in listOf(
            MemoryState(enabled = false),
            MemoryState(writeMode = MemoryWriteMode.READ_ONLY),
            MemoryState(pausedConversationIds = setOf("story")),
            MemoryState(entries = List(120) { legacyStory(it).copy(pinned = true) } + MemoryEntry(content = "普通记录")),
        )) {
            f.seedRawState(state)
            assertFalse(f.memoryStore.saveAdventureMemory("story", "m", "我们追上了列车"))
            assertEquals(state, f.memoryStore.read())
        }
    }

    @Test fun storyKeepsItsFictionTagWhenArchivedAndCannotMergeIntoFacts() = runBlocking {
        val f = fixture()
        val store = f.memoryStore
        store.setWriteMode(MemoryWriteMode.AUTO)
        assertTrue(store.saveAdventureMemory("story", "m", "云端列车上我们拉着手穿过吊桥"))
        val entry = store.read().entries.single()
        val real = MemoryEntry(id = "real", content = "用户周末乘火车")
        val plan = MemoryConsolidation.parseAndPlan(
            """{"ops":[{"op":"merge","keep_id":"real","drop_ids":["${entry.id}"],"content":"用户周末乘云端列车"}]}""",
            listOf(entry, real),
        )
        assertTrue(requireNotNull(plan).isEmpty)
        assertTrue(store.demoteToWarehouse(entry.id))
        assertTrue(store.saveAdventureMemory("story", "m", "另一个版本"))
        assertTrue(store.read().entries.isEmpty())
        val warehouse = f.warehouseStore.read()
        assertTrue(warehouse.pending.isEmpty())
        val brief = warehouse.entries.single()
        assertEquals(entry.content, brief.entry.content)
        assertEquals("story", brief.entry.sourceConversationId)
        assertEquals("m", brief.entry.sourceMessageId)
        assertTrue(MemoryWarehouseIntake.parse(
            """{"entries":[{"id":"${entry.id}","topic":"档案","brief":"一起乘上云端列车","category":"profile"}]}""",
            listOf(brief),
        ).isEmpty())
        assertTrue(brief.entry.isAdventureMemory)
        assertEquals("daily", brief.entry.category)
        val mixed = warehouse.copy(entries = warehouse.entries + WarehouseEntry(real, archivedAt = 1L))
        assertEquals(listOf(real.id), MemoryWarehouseCompression.selectBatch(mixed).map { it.id })
        val tools = requireNotNull(f.engine.toolsForTurn("daily", "question", "列车"))
        assertTrue(ADVENTURE_MEMORY_TAG in tools.execute("read_memories", """{"category":"daily","query":"列车"}"""))
    }

    private fun legacyStory(index: Int) = MemoryEntry(
        id = "old-$index", content = ADVENTURE_MEMORY_TAG + "云桥 $index", updatedAt = 10L + index,
        topic = "奇遇", sourceConversationId = "trip-$index", sourceMessageId = "message-$index",
    )

    @Test fun legacyOverflowIsArchivedOnceAndDoesNotConsumeOrdinarySlots() = runBlocking {
        val f = fixture()
        val old = List(124, ::legacyStory)
        val ordinary = MemoryEntry(id = "real", content = "喜欢骑车")
        f.seedRawState(MemoryState(entries = listOf(ordinary) + old))
        val active = f.memoryStore.read().entries
        assertEquals(120, active.count { it.isAdventureMemory })
        assertTrue(ordinary in active)
        val archived = f.memoryStore.readWarehouse()
        assertEquals(4, archived.entries.size)
        assertTrue(archived.pending.isEmpty())
        assertEquals(0, archived.compressibleLength)
        assertEquals(old.map { it.id }.toSet(), (active.filter { it.isAdventureMemory } +
            archived.entries.map { it.entry }).map { it.id }.toSet())
        assertEquals(active, f.memoryStore.read().entries)
    }

    @Test fun episodesUseTheirOwnTitleAndEndingWithNoSharedRawTranscript() = runBlocking {
        val f = fixture()
        val store = f.memoryStore
        val memory = "你牵住了我的手，我们没有上车。"
        for (ending in listOf("折返", "站台之夜")) {
            assertTrue(store.saveAdventureMemory(ending, "last", memory + "[NODE:end]", "云桥", ending))
        }
        val episodes = store.read().entries
        assertEquals(2, episodes.size)
        assertTrue(episodes.all { it.content == ADVENTURE_MEMORY_TAG + memory && it.evidence.isEmpty() })
        assertTrue(episodes.all { "云桥" in it.topic && it.sourceConversationId in it.topic })
        assertEquals(memory, adventureBrief(memory + "云".repeat(100)))
        assertNull(adventureBrief("云".repeat(200)))
        assertNull(adventureBrief("[NODE:ending_a]【奇遇结束】"))
    }

    @Test fun everydayContextStaysFocusedAndStoryRecallIsBounded() {
        val ordinary = MemoryEntry(id = "real", content = "喜欢骑车")
        val pool = List(120, ::legacyStory) + ordinary
        assertEquals(listOf(ordinary), MemorySelection.selectedEntries(pool, "骑车"))
        val trip = MemorySelection.selectedEntries(pool, "还记得云桥吗")
        assertEquals(3, trip.count { it.isAdventureMemory })
        assertTrue(ordinary in trip)
        assertEquals("old-119", trip.first().id)
        assertFalse(existingMemoriesForExtraction(pool).toString().contains("云桥"))
        assertFalse(MemoryConsolidation.buildPrompt(pool).contains("云桥"))
    }

    @Test fun pinnedOrdinaryPoolAllowsLastAdventureSlotAndArchiveUndo() = runBlocking {
        val f = fixture()
        val real = List(160) { MemoryEntry(content = "普通记录 $it", pinned = true) }
        f.seedRawState(MemoryState(entries = real + List(119, ::legacyStory)))
        val store = f.memoryStore
        assertTrue(store.saveAdventureMemory("story", "m", "我们追上了列车"))
        val full = store.read().entries
        assertEquals(280, full.size)
        assertEquals(real, full.filterNot { it.isAdventureMemory })
        assertEquals(120, full.count { it.isAdventureMemory })
        assertTrue(store.demoteToWarehouse(full.last().id))
        assertTrue(store.undoConsolidation())
        assertEquals(full, store.read().entries)
        assertTrue(f.warehouseStore.read().entries.isEmpty())
    }

    @Test fun capacityEvictionAndPromotionStayInTheirOwnPool() = runBlocking {
        val f = fixture()
        val real = List(160) { MemoryEntry(id = "real-$it", content = "普通记录 $it", updatedAt = 1L + it) }
        val stories = List(120, ::legacyStory)
        f.seedRawState(MemoryState(entries = real + stories))
        val store = f.memoryStore
        assertTrue(store.saveAdventureMemory("story", "m", "乘上最后一班车"))
        val after = store.read().entries
        assertEquals(real, after.filterNot { it.isAdventureMemory })
        assertEquals(120, after.count { it.isAdventureMemory })
        assertEquals("old-0", f.warehouseStore.read().entries.single().entry.id)
        val promoted = store.promoteFromWarehouse("old-0")
        assertEquals("promoted", promoted.status)
        assertEquals("old-1", promoted.evictedEntry?.id)
        val active = store.read().entries
        assertEquals(real, active.filterNot { it.isAdventureMemory })
        val restored = active.single { it.id == "old-0" }
        assertTrue(restored.isAdventureMemory)
        assertEquals("", restored.category)
        assertEquals("trip-0", restored.sourceConversationId)
        // 另起一个快照，让奇遇成为全局最冷条目。普通写入也只能移出普通记忆。
        f.seedRawState(MemoryState(entries = active.map {
            if (it.isAdventureMemory) it else it.copy(updatedAt = it.updatedAt + 1_000L)
        }))
        store.upsert(MemoryEntry(content = "新日常"))
        assertEquals(active.filter { it.isAdventureMemory }, store.read().entries.filter { it.isAdventureMemory })
        assertEquals("real-0", f.warehouseStore.read().pending.single().entry.id)
        assertEquals("old-1", f.warehouseStore.read().entries.single().entry.id)
    }

    @Test fun activeAndArchivedEditsKeepLegacyFictionLabels() = runBlocking {
        val f = fixture()
        val legacy = legacyStory(1)
        f.seedRawState(MemoryState(entries = listOf(legacy)))
        val store = f.memoryStore
        store.upsert(legacy.copy(content = "云桥起雾了", category = "profile"), original = legacy)
        val active = store.read().entries.single()
        assertEquals(ADVENTURE_MEMORY_TAG + "云桥起雾了", active.content)
        assertEquals(MemoryOrigin.ADVENTURE, active.origin)
        assertEquals("", active.category)
        assertTrue(store.demoteToWarehouse(active.id))
        val archived = f.warehouseStore.read().entries.single().entry
        assertTrue(f.warehouseStore.updateEntry(archived.copy(content = "桥上看星星", category = "profile")))
        val edited = f.warehouseStore.read().entries.single().entry
        assertEquals(ADVENTURE_MEMORY_TAG + "桥上看星星", edited.content)
        assertEquals("daily", edited.category)
        assertEquals(legacy.sourceConversationId, edited.sourceConversationId)
        assertFalse(store.undoConsolidation())
    }

    @Test fun ordinaryToolCannotForgeOrOverwriteAdventures() {
        val story = legacyStory(1)
        val state = MemoryState(entries = listOf(story))
        val request = MemoryWrite("周末去图书馆", "周末", "preference", "图书馆", "chat", "message")
        for (write in listOf(
            request.copy(content = ADVENTURE_MEMORY_TAG + request.content),
            request.copy(origin = MemoryOrigin.ADVENTURE),
            request.copy(memoryId = story.id),
        )) {
            val (next, result) = MemoryRules.saveFromTool(state, write, state.entries)
            assertEquals("conflict", result.status)
            assertEquals(state, next)
        }
    }
}
