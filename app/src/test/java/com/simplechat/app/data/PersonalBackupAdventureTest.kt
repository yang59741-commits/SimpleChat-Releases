package com.simplechat.app.data

import com.simplechat.app.memory.ADVENTURE_MEMORY_TAG
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryOrigin
import com.simplechat.app.memory.MemoryRules
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.MemoryWarehouseState
import com.simplechat.app.memory.isAdventureMemory
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalBackupAdventureTest {
    private fun ordinary(index: Int) = MemoryEntry(id = "real-$index", content = "日常 $index")
    private fun story(index: Int) = MemoryEntry(
        id = "story-$index", content = ADVENTURE_MEMORY_TAG + "云桥 $index", topic = "奇遇",
        sourceConversationId = "trip-$index", sourceMessageId = "line-$index",
    )

    @Test fun roundTripRestoresBothFullPoolsAndUpgradesLegacyStoryLabels() {
        val entries = List(160, ::ordinary) + List(120, ::story)
        val backup = PersonalArchive.memoryOf(MemoryState(entries = entries))
        val encoded = Json.encodeToString(BackupMemory.serializer(), backup)
        val restored = MemoryArchive.mergeMemory(
            MemoryState(), Json.decodeFromString(BackupMemory.serializer(), encoded),
        )
        assertEquals(280, restored.added)
        assertTrue(restored.overflowToWarehouse.isEmpty())
        assertEquals(entries.map { it.content }, restored.state.entries.map { it.content })
        val last = restored.state.entries.last()
        assertEquals(MemoryOrigin.ADVENTURE, last.origin)
        assertEquals("", last.category)
        assertEquals("trip-119", last.sourceConversationId)
        assertEquals("line-119", last.sourceMessageId)
    }

    @Test fun regularAndStoryOverflowRespectProtectedEntriesSeparately() {
        val local = MemoryState(entries = List(159, ::ordinary) + List(119, ::story))
        val incoming = BackupMemory(entries = listOf(
            ordinary(159), story(119), story(120).copy(pinned = true), ordinary(160).copy(pinned = true),
        ))
        val merged = MemoryArchive.mergeMemory(local, incoming)
        assertEquals(2, merged.added)
        assertEquals(0, merged.overLimit)
        assertEquals(setOf("real-160", "story-120"), merged.state.entries.takeLast(2).map { it.id }.toSet())
        val warehouse = MemoryArchive.mergeWarehouse(
            MemoryWarehouseState(), merged.state.entries, incoming, merged.overflowToWarehouse,
        )
        assertEquals(1, warehouse.addedPending)
        assertEquals(1, warehouse.addedEntries)
        assertEquals("real-159", warehouse.state.pending.single().entry.id)
        val brief = warehouse.state.entries.single().entry
        assertTrue(brief.isAdventureMemory)
        assertEquals("daily", brief.category)
        assertEquals(story(119).content, brief.content)
        assertEquals("trip-119", brief.sourceConversationId)
    }

    @Test fun fullAdventurePoolCannotBorrowUnusedRegularSlots() {
        val local = MemoryState(entries = List(MemoryRules.MAX_ADVENTURE_ENTRIES, ::story))
        val extra = story(120).copy(content = "旅途终点", origin = MemoryOrigin.ADVENTURE)
        val result = MemoryArchive.mergeMemory(local, BackupMemory(entries = listOf(extra, ordinary(0))))
        assertEquals("real-0", result.state.entries.last().id)
        assertEquals(1, result.added)
        assertEquals(ADVENTURE_MEMORY_TAG + "旅途终点", result.overflowToWarehouse.single().entry.content)
    }
}
