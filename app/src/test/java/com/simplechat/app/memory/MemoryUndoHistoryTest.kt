package com.simplechat.app.memory

import android.content.SharedPreferences
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryUndoHistoryTest {
    private val baseNowMs = 1_800_000_000_000L

    @Test
    fun `3-step undo history caps FIFO at 3, survives normal edits, and supports sequential rollback`() = runBlocking {
        val dir = Files.createTempDirectory("undo-history-fifo").toFile()
        try {
            var clock = baseNowMs
            val fixture = UndoFixture(dir, nowMs = { clock })
            val initial = (1..5).map { i ->
                MemoryEntry(id = "e$i", topic = "话题$i", content = "内容 $i", category = "preference", updatedAt = baseNowMs)
            }
            fixture.store.restore { MemoryState(entries = initial) to Unit }

            // Op 1: delete e1
            clock += 1_000L
            fixture.store.delete("e1")
            // No-op delete of unknown ID must not pollute history
            fixture.store.delete("nonexistent")
            assertEquals(1, fixture.store.read().effectiveUndoHistory.size)

            // Op 2: demote e2 to warehouse
            clock += 1_000L
            assertTrue(fixture.store.demoteToWarehouse("e2"))
            assertFalse(fixture.store.demoteToWarehouse("nonexistent"))
            val pending = fixture.warehouseStore.read().pending
            assertEquals(listOf("e2"), pending.map { it.entry.id })

            // Op 3: consolidation dropping e3
            clock += 1_000L
            val curBeforeConsolidate = fixture.store.read().entries
            val plan = MemoryConsolidation.parseAndPlan("""{"ops":[{"op":"drop","id":"e3"}]}""", curBeforeConsolidate)!!
            assertTrue(fixture.store.applyConsolidation(plan))

            // Op 4: batch deleteSelected e4 -> pushes out Op 1 (FIFO cap = 3)
            clock += 1_000L
            fixture.store.deleteSelected(setOf("e4"))

            // Ordinary manual edit must NOT wipe consolidationUndoHistory
            fixture.store.upsert(fixture.store.read().entries.single().copy(content = "内容 5 修改版"))

            val history = fixture.store.read().effectiveUndoHistory
            assertEquals(MemoryRules.MAX_UNDO_HISTORY, history.size)
            assertEquals(
                listOf(
                    MemoryUndoSnapshot.KIND_DELETE,
                    MemoryUndoSnapshot.KIND_CONSOLIDATION,
                    MemoryUndoSnapshot.KIND_ARCHIVE,
                ),
                history.map { it.kind },
            )
            assertEquals(2, history[0].activeCountBefore)
            assertEquals(1, history[0].activeCountAfter)
            assertEquals(3, history[1].activeCountBefore)
            assertEquals(2, history[1].activeCountAfter)
            assertEquals(4, history[2].activeCountBefore)
            assertEquals(3, history[2].activeCountAfter)

            // Sequential rollback across all 3 snapshots
            assertTrue(fixture.store.undoHistorySnapshot(history[0].id))
            assertEquals(listOf("e4", "e5"), fixture.store.read().entries.map { it.id })
            assertEquals(2, fixture.store.read().effectiveUndoHistory.size)

            assertTrue(fixture.store.undoHistorySnapshot(history[1].id))
            assertEquals(listOf("e3", "e4", "e5"), fixture.store.read().entries.map { it.id })
            assertEquals(1, fixture.store.read().effectiveUndoHistory.size)

            assertTrue(fixture.store.undoHistorySnapshot(history[2].id))
            assertEquals(listOf("e2", "e3", "e4", "e5"), fixture.store.read().entries.map { it.id })
            assertTrue(fixture.warehouseStore.read().pending.isEmpty())
            assertFalse(fixture.warehouseStore.commitBriefs(pending, pending))
            assertTrue(fixture.warehouseStore.read().entries.isEmpty())
            assertEquals("内容 5 修改版", fixture.store.read().entries.last().content)
            assertTrue(fixture.store.read().effectiveUndoHistory.isEmpty())
            assertFalse(fixture.store.undoHistorySnapshot(history[2].id))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `jumping straight to snapshot #2 preserves older snapshot #3, preserves delivered remindedAt, and deduplicates warehouse`() = runBlocking {
        val dir = Files.createTempDirectory("undo-history-jump").toFile()
        try {
            var clock = baseNowMs
            val fixture = UndoFixture(dir, nowMs = { clock })
            val reminded = MemoryEntry(
                id = "rem",
                topic = "体检",
                content = "明天去体检",
                category = "goal",
                remindAt = baseNowMs + 60_000L,
                remindedAt = null,
            )
            val archived = MemoryEntry(id = "arch", topic = "摄影", content = "喜欢胶片摄影", category = "preference")
            val deleted = MemoryEntry(id = "del", topic = "临时", content = "待删条目", category = "goal")
            fixture.store.restore { MemoryState(entries = listOf(reminded, archived, deleted)) to Unit }

            // Op 1 (oldest, index 2 after 3 ops): delete del
            clock += 1_000L
            fixture.store.delete("del")
            // Op 2 (index 1): archive arch -> warehouse
            clock += 1_000L
            assertTrue(fixture.store.demoteToWarehouse("arch"))
            val pending = fixture.warehouseStore.read().pending
            assertEquals(listOf("arch"), pending.map { it.entry.id })
            assertTrue(fixture.warehouseStore.commitBriefs(pending, pending))
            assertEquals(listOf("arch"), fixture.warehouseStore.read().entries.map { it.entry.id })
            // Op 3 (newest, index 0): delete rem? No, keep rem in Active and deliver its reminder, then delete a new entry.
            val extra = MemoryEntry(id = "extra", topic = "附加", content = "附加内容", category = "goal")
            fixture.store.upsert(extra)
            // Deliver reminder on live `rem` entry after Op 2 snapshot was captured
            val deliveredAt = baseNowMs + 120_000L
            fixture.store.restore { state ->
                state.copy(
                    entries = state.entries.map { if (it.id == "rem") it.copy(remindedAt = deliveredAt) else it },
                ) to Unit
            }
            clock += 1_000L
            fixture.store.delete("extra")

            val history = fixture.store.read().effectiveUndoHistory
            assertEquals(3, history.size)
            assertEquals(MemoryUndoSnapshot.KIND_DELETE, history[0].kind)
            assertEquals(MemoryUndoSnapshot.KIND_ARCHIVE, history[1].kind)
            assertEquals(MemoryUndoSnapshot.KIND_DELETE, history[2].kind)

            // A tap made before the last delete must not silently undo the new operation.
            assertFalse(fixture.store.undoHistorySnapshot(history[1].id, expectedStepIds = listOf(history[1].id)))
            assertEquals(history, fixture.store.read().effectiveUndoHistory)
            assertEquals(listOf("arch"), fixture.warehouseStore.read().entries.map { it.entry.id })

            // Jump directly back to snapshot #2 (index 1, KIND_ARCHIVE)
            assertTrue(fixture.store.undoHistorySnapshot(history[1].id, expectedStepIds = history.take(2).map { it.id }))

            val afterJump = fixture.store.read()
            assertEquals(listOf("rem", "arch"), afterJump.entries.map { it.id })
            // Delivered remindedAt is preserved so already-delivered reminder never fires twice
            assertEquals(deliveredAt, afterJump.entries.first { it.id == "rem" }.remindedAt)
            // Older snapshot #3 (index 2) is preserved so user can still roll back further
            assertEquals(listOf(history[2].id), afterJump.effectiveUndoHistory.map { it.id })
            // Warehouse duplicate for restored `arch` was pruned automatically
            assertTrue(fixture.warehouseStore.read().entries.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `legacy consolidationUndoEntries falls back via effectiveUndoHistory and rolls back cleanly`() = runBlocking {
        val dir = Files.createTempDirectory("undo-history-legacy").toFile()
        try {
            val fixture = UndoFixture(dir, nowMs = { baseNowMs })
            val beforeA = MemoryEntry(id = "a", topic = "语言", content = "中文", category = "preference")
            val beforeB = MemoryEntry(id = "b", topic = "风格", content = "简洁", category = "preference")
            val afterMerged = MemoryEntry(id = "a", topic = "语言", content = "中文且简洁", category = "preference")

            fixture.store.restore {
                MemoryState(
                    entries = listOf(afterMerged),
                    consolidationUndoEntries = listOf(beforeA, beforeB),
                    consolidationUndoHistory = emptyList(),
                ) to Unit
            }

            val history = fixture.store.read().effectiveUndoHistory
            assertEquals(1, history.size)
            val legacy = history.single()
            assertEquals("legacy", legacy.id)
            assertEquals(0L, legacy.createdAt)
            assertEquals(MemoryUndoSnapshot.KIND_CONSOLIDATION, legacy.kind)
            assertEquals(2, legacy.activeCountBefore)
            assertEquals(1, legacy.activeCountAfter)

            assertTrue(fixture.store.undoHistorySnapshot("legacy"))
            val restored = fixture.store.read()
            assertEquals(listOf("a", "b"), restored.entries.map { it.id })
            assertNull(restored.consolidationUndoEntries)
            assertTrue(restored.effectiveUndoHistory.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `undo keeps later additions and edits and refuses to overflow or duplicate an entry`() = runBlocking {
        val dir = Files.createTempDirectory("memory-undo-edits").toFile()
        try {
            val fixture = UndoFixture(dir, nowMs = { baseNowMs })
            val a = MemoryEntry(id = "a", content = "旧计划")
            val b = MemoryEntry(id = "b", content = "旧习惯")
            fixture.store.restore { MemoryState(entries = listOf(a, b)) to Unit }
            fixture.store.delete("a")
            val deletion = fixture.store.read().effectiveUndoHistory.single()
            fixture.store.upsert(b.copy(content = "新习惯", pinned = true))
            fixture.store.upsert(MemoryEntry(id = "c", content = "新计划"))
            val current = fixture.store.read()
            assertEquals(listOf(deletion), current.effectiveUndoHistory)
            val undo = current.effectiveUndoHistory.single().id
            val full = current.copy(entries = current.entries + List(MemoryRules.MAX_ENTRIES - 2) { MemoryEntry(content = "条目 $it") })
            assertNull(full.planHistoryUndo(undo, MemoryWarehouseState()))
            val duplicate = current.copy(entries = current.entries + a.copy(id = "duplicate"))
            assertNull(duplicate.planHistoryUndo(undo, MemoryWarehouseState()))
            // 重新创建存储实例，验证删除标记和撤回历史确实已写入，而非只在缓存中有效。
            val reopened = fixture.openStore()
            assertTrue(reopened.undoHistorySnapshot(undo))
            assertEquals(listOf(a) + current.entries, fixture.openStore().read().entries)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `undo cannot overwrite a newer warehouse edit or revive a permanently deleted row`() = runBlocking {
        val dir = Files.createTempDirectory("memory-undo-archive").toFile()
        try {
            val fixture = UndoFixture(dir, nowMs = { baseNowMs })
            val entry = MemoryEntry(id = "a", content = "旧计划")
            fixture.store.restore { MemoryState(entries = listOf(entry)) to Unit }
            assertTrue(fixture.store.demoteToWarehouse(entry.id))
            val undo = fixture.store.read().effectiveUndoHistory.single().id
            val pending = fixture.warehouseStore.read().pending
            assertEquals(listOf(entry), pending.map { it.entry })
            assertFalse(fixture.warehouseStore.updateEntry(entry.copy(content = "新版计划")))
            assertTrue(fixture.warehouseStore.commitBriefs(pending, pending))
            val active = fixture.store.read()
            val warehouse = fixture.warehouseStore.read()
            val expiry = baseNowMs + 7 * MemoryStaleness.DAY_MS
            assertEquals(undo, active.availableUndoHistory(warehouse, expiry - 1).single().id)
            assertTrue(active.availableUndoHistory(warehouse, expiry).isEmpty())
            assertNull(active.planHistoryUndo(undo, warehouse, expiry))
            assertTrue(fixture.warehouseStore.updateEntry(entry.copy(content = "新版计划")))
            assertFalse(fixture.store.undoHistorySnapshot(undo))
            assertEquals("新版计划", fixture.warehouseStore.read().entries.single().entry.content)
            assertTrue(fixture.warehouseStore.deleteEntry(entry.id))
            assertFalse(fixture.store.undoHistorySnapshot(undo))
            assertTrue(fixture.store.read().entries.isEmpty())
            fixture.store.clear()
            assertTrue(fixture.store.read().effectiveUndoHistory.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    private class UndoFixture(
        dir: File,
        private val nowMs: () -> Long,
    ) {
        private var rawPrefs: String? = null

        private val prefs = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getString" -> rawPrefs ?: args!![1]
                "edit" -> editor()
                "registerOnSharedPreferenceChangeListener", "unregisterOnSharedPreferenceChangeListener" -> null
                else -> error("Unexpected preferences op ${method.name}")
            }
        } as SharedPreferences

        val warehouseStore = MemoryWarehouseStore(
            file = File(dir, "memory/warehouse.enc"),
            encrypt = { plain -> byteArrayOf(1, 2, 3, 4) + plain },
            decrypt = { cipher -> if (cipher.size <= 4) null else cipher.copyOfRange(4, cipher.size) },
            nowMs = nowMs,
        )

        val store = openStore()

        fun openStore() = MemoryStore(
            prefs = prefs,
            encrypt = { plain -> "enc:$plain" },
            decrypt = { raw -> raw.removePrefix("enc:").takeIf { raw.startsWith("enc:") }.orEmpty() },
            warehouseStore = warehouseStore,
            nowMs = nowMs,
        )

        private fun editor(): SharedPreferences.Editor {
            var pending: String? = null
            return Proxy.newProxyInstance(
                SharedPreferences.Editor::class.java.classLoader,
                arrayOf(SharedPreferences.Editor::class.java),
            ) { editor, method, args ->
                when (method.name) {
                    "putString" -> {
                        pending = args!![1] as String?
                        editor
                    }
                    "commit" -> {
                        rawPrefs = pending
                        true
                    }
                    else -> error("Unexpected editor op ${method.name}")
                }
            } as SharedPreferences.Editor
        }
    }
}
