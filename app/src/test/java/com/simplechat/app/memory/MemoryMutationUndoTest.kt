package com.simplechat.app.memory

import com.simplechat.app.net.MemoryMutation
import com.simplechat.app.data.BackupMemory
import com.simplechat.app.data.PersonalArchive
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class MemoryMutationUndoTest {
    private val old = MemoryEntry(
        id = "m", topic = "语言", content = "喜欢中文", category = "preference", pinned = true,
        evidence = "请用中文", updatedAt = 123, sourceMessageId = "earlier", sourceConversationId = "first",
    )
    private val update = MemoryWrite("喜欢英文", "语言", "preference", "请用英文", "chat", "msg", old.id)
    private val initial = MemoryState(entries = listOf(old))

    @Test fun `undo restores the exact entry including source evidence and is single use`() {
        val (state, result) = MemoryRules.saveFromTool(initial, update, initial.entries)
        val receipt = Json.decodeFromString<MemoryMutation>(Json.encodeToString(result.mutation!!))
        val restored = MemoryRules.undoMutation(state, receipt)!!
        assertEquals(initial, restored)
        assertNull(MemoryRules.undoMutation(restored, receipt))
    }

    @Test fun `older saves never remove later versions and legacy receipts are read only`() {
        val (saved, first) = MemoryRules.saveFromTool(MemoryState(), update.copy(memoryId = null), emptyList())
        val receipt = first.mutation!!
        assertTrue(MemoryRules.undoMutation(saved, receipt)!!.entries.isEmpty())
        val (changed, _) = MemoryRules.saveFromTool(saved, update.copy(memoryId = first.entry!!.id, content = "想用德文"), saved.entries)
        assertNull(MemoryRules.undoMutation(changed, receipt))
        val legacy = Json.decodeFromString<MemoryMutation>("""{"action":"saved","memoryId":"${first.entry.id}"}""")
        assertFalse(legacy.canUndo)
        assertNull(MemoryRules.undoMutation(saved, legacy))
    }

    @Test fun `undo deletion respects replacement entries and later deletions of the same ID`() {
        val (deleted, result) = MemoryRules.deleteFromTool(initial, old.id, initial.entries)
        val receipt = result.mutation!!
        val restored = MemoryRules.undoMutation(deleted, receipt)!!
        assertEquals(old, restored.entries.single())
        assertNull(MemoryRules.undoMutation(restored, receipt))
        val (deletedAgain, _) = MemoryRules.deleteFromTool(restored, old.id, restored.entries)
        assertNull(MemoryRules.undoMutation(deletedAgain, receipt))
        val backup = BackupMemory(entries = listOf(old.copy(content = "新版本")))
        val merged = PersonalArchive.mergeMemory(deleted, backup).state
        val imported = MemoryRules.invalidateChangedReceipts(deleted, merged)
        assertNull(MemoryRules.undoMutation(imported, receipt))
        assertFalse(imported.undoOperations.containsKey(old.id))
    }

    @Test fun `manual edits invalidate only the affected receipt and duplicate restores are refused`() {
        val (state, result) = MemoryRules.saveFromTool(initial, update, initial.entries)
        val receipt = result.mutation!!
        val pinnedChanged = MemoryRules.invalidateChangedReceipts(state, state.copy(entries = listOf(state.entries.single().copy(pinned = false))))
        assertNull(MemoryRules.undoMutation(pinnedChanged, receipt))
        val duplicate = state.copy(entries = state.entries + old.copy(id = "other"))
        assertNull(MemoryRules.undoMutation(duplicate, receipt))
        val independent = state.copy(entries = state.entries + old.copy(id = "other", content = "另一个话题"))
        val restored = MemoryRules.undoMutation(MemoryRules.invalidateChangedReceipts(state, independent), receipt)!!
        assertEquals(listOf(old, independent.entries.last()), restored.entries)
    }

    @Test fun `only the most recent library of deletion receipts is retained independently of live entries`() {
        val (saved, live) = MemoryRules.saveFromTool(MemoryState(), update.copy(memoryId = null), emptyList())
        var state = saved
        val deleted = mutableListOf<MemoryMutation>()
        repeat(MemoryRules.MAX_ENTRIES + 1) { i ->
            val entry = old.copy(id = "removed-$i")
            val withEntry = state.copy(entries = state.entries + entry)
            val (next, result) = MemoryRules.deleteFromTool(withEntry, entry.id, withEntry.entries)
            deleted += result.mutation!!
            // The last deletion occurs after reopening the persisted memory library.
            state = if (i == MemoryRules.MAX_ENTRIES - 1) {
                Json.decodeFromString<MemoryState>(Json.encodeToString(next))
            } else next
        }
        assertEquals(MemoryRules.MAX_ENTRIES + 1, state.undoOperations.size)
        assertNull(MemoryRules.undoMutation(state, deleted.first()))
        assertNotNull(MemoryRules.undoMutation(state, deleted[1]))
        assertNotNull(MemoryRules.undoMutation(state, live.mutation!!))
        val restored = MemoryRules.undoMutation(state, deleted.last())!!
        assertNull(MemoryRules.undoMutation(restored, deleted.last()))
    }
}
