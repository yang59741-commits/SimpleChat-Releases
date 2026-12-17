package com.simplechat.app.data

import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryRules
import com.simplechat.app.memory.MemoryState
import org.junit.Assert.assertEquals
import org.junit.Test

class ProfileRestoreTest {
    @Test
    fun restoreReservesActiveSpaceAndReportsProtectedOverflow() {
        val local = MemoryState(entries = List(MemoryRules.MAX_ENTRIES - 1) {
            MemoryEntry(id = "local-$it", content = "已有记忆 $it")
        })
        val ordinary = MemoryEntry(id = "book", content = "下个月准备读一本书", category = "goal")
        val profile = MemoryEntry(id = "profile", content = "叫我小雨", category = "profile")
        val persona = MemoryEntry(id = "persona", content = "灰色的狼", topic = "我的人设")
        val merged = PersonalArchive.mergeMemory(local, BackupMemory(entries = listOf(ordinary, profile, persona)))
        assertEquals(local.entries + profile, merged.state.entries)
        assertEquals(listOf(ordinary), merged.overflowToWarehouse.map { it.entry })
        assertEquals(1, merged.overLimit)
    }
}
