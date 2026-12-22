package com.simplechat.app.data

import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryRules
import com.simplechat.app.memory.MemoryState
import org.junit.Assert.assertEquals
import org.junit.Test

class ProfileRestoreTest {
    @Test
    fun restoreDoesNotPrioritizeProfilesOrPersonaLabels() {
        val local = MemoryState(entries = List(MemoryRules.MAX_ENTRIES - 1) {
            MemoryEntry(id = "local-$it", content = "已有记忆 $it")
        })
        val ordinary = MemoryEntry(id = "book", content = "下个月准备读一本书", category = "goal")
        val profile = MemoryEntry(id = "profile", content = "叫我小雨", category = "profile")
        val persona = MemoryEntry(id = "persona", content = "灰色的狼", topic = "我的人设")
        val merged = PersonalArchive.mergeMemory(local, BackupMemory(entries = listOf(ordinary, profile, persona)))
        assertEquals(local.entries + ordinary, merged.state.entries)
        assertEquals(listOf(profile, persona), merged.overflowToWarehouse.map { it.entry })
        assertEquals(0, merged.overLimit)
    }

    @Test
    fun restoreReservesActiveSpaceForPinnedItemsAndPendingReminders() {
        val local = MemoryState(entries = List(MemoryRules.MAX_ENTRIES - 1) {
            MemoryEntry(id = "local-$it", content = "已有记忆 $it")
        })
        val ordinary = MemoryEntry(id = "book", content = "下个月准备读一本书")
        val pinned = MemoryEntry(id = "pinned", content = "固定记忆", pinned = true)
        val reminder = MemoryEntry(id = "reminder", content = "带书", remindAt = 10_000L)
        for (protectedItems in listOf(listOf(reminder, pinned), listOf(pinned, reminder))) {
            val merged = PersonalArchive.mergeMemory(local, BackupMemory(entries = listOf(ordinary) + protectedItems))
            assertEquals(local.entries + protectedItems.first(), merged.state.entries)
            assertEquals(listOf(ordinary), merged.overflowToWarehouse.map { it.entry })
            assertEquals(1, merged.overLimit)
        }
    }
}
