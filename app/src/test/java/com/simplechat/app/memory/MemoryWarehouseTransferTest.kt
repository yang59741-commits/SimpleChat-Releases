package com.simplechat.app.memory

import android.content.SharedPreferences
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.memory.MemoryWarehouseTest.StoreFixture
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryWarehouseTransferTest : MemoryWarehouseFixtures() {
    @Test
    fun `legacy archivedGoals auto-migrate into warehouse and deleteStaleGoals writes directly to warehouse`() = runBlocking {
        val fixture = StoreFixture(tempDir, nowMs = { baseNowMs })
        val legacyGoal = MemoryEntry(id = "legacy-g1", topic = "旧考试", content = "去年考驾照", category = "goal", updatedAt = oldEnoughMs)
        val activeStaleGoal = MemoryEntry(
            id = "stale-g2",
            topic = "旧计划",
            content = "读完一本书",
            category = "goal",
            updatedAt = baseNowMs - 100L * MemoryStaleness.DAY_MS,
        )
        // Seed raw SharedPreferences directly so first read() triggers migration.
        fixture.seedRawState(MemoryState(entries = listOf(activeStaleGoal), archivedGoals = listOf(legacyGoal)))

        val stateAfterRead = fixture.memoryStore.read()
        assertTrue(stateAfterRead.archivedGoals.isEmpty())
        val wh1 = fixture.warehouseStore.read()
        assertEquals(listOf("legacy-g1"), wh1.pending.map { it.entry.id })
        assertEquals(WarehouseReason.STALE_GOAL_ARCHIVED, wh1.pending.single().reason)

        // deleteStaleGoals archives stale-g2 directly into warehouseStore, leaving MemoryState.archivedGoals empty.
        assertEquals(1, fixture.memoryStore.deleteStaleGoals(listOf(activeStaleGoal)))
        assertTrue(fixture.memoryStore.read().entries.isEmpty())
        assertTrue(fixture.memoryStore.read().archivedGoals.isEmpty())
        val wh2 = fixture.warehouseStore.read()
        assertEquals(setOf("legacy-g1", "stale-g2"), wh2.pending.map { it.entry.id }.toSet())
        assertTrue(wh2.pending.all { it.reason == WarehouseReason.STALE_GOAL_ARCHIVED })
    }

    @Test
    fun `recordTurnUsage increments counter, tracks signals, migrates stale entries to warehouse, and signals compression`() = runBlocking {
        val fixture = StoreFixture(tempDir, nowMs = { baseNowMs })
        val active = MemoryEntry(
            id = "hot",
            topic = "工作",
            content = "安卓开发工程师",
            category = "goal",
            updatedAt = oldEnoughMs,
            lastReferencedTurn = 0L,
            lastReferencedAt = oldEnoughMs,
        )
        val stale = MemoryEntry(
            id = "cold",
            topic = "临时目标",
            content = "整理书架",
            category = "goal",
            updatedAt = oldEnoughMs,
            lastReferencedTurn = 0L,
            lastReferencedAt = oldEnoughMs,
        )
        fixture.memoryStore.restore { MemoryState(entries = listOf(active, stale), globalTurnCounter = 19L) to Unit }

        // Already over 100,000 characters. Incoming raw text is queued separately.
        fixture.seedBriefs(coldEntries())

        val result = fixture.engine.recordTurnUsage(
            conversationId = "conv-1",
            userText = "今天写点代码",
            citedMemoryIds = setOf("hot"),
            nowMs = baseNowMs,
        )
        assertEquals(20L, result.turnCounter)
        assertEquals(1, result.touchedCount)
        assertEquals(listOf("cold"), result.migratedEntries.map { it.id })
        assertTrue(result.shouldTriggerCompression)

        val stateAfter = fixture.memoryStore.read()
        assertEquals(20L, stateAfter.globalTurnCounter)
        assertEquals(listOf("hot"), stateAfter.entries.map { it.id })
        assertEquals(1, stateAfter.entries.single().referenceCount)
        val warehouse = fixture.warehouseStore.read()
        assertEquals(201, warehouse.entries.size)
        assertEquals(stale, warehouse.pending.single().entry)
    }

    @Test
    fun readOnlyNeverMovesAnOldMemoryIntoThePendingQueue() = runBlocking {
        val fixture = StoreFixture(tempDir) { baseNowMs }
        val old = MemoryEntry(id = "old", content = "喜欢爵士乐", updatedAt = oldEnoughMs)
        fixture.seedRawState(MemoryState(
            writeMode = MemoryWriteMode.READ_ONLY, entries = listOf(old), globalTurnCounter = 100,
        ))
        assertTrue(fixture.engine.recordTurnUsage("turn", "Hello").migratedEntries.isEmpty())
        assertEquals(old.id, fixture.memoryStore.read().entries.single().id)
        assertTrue(fixture.warehouseStore.read().pending.isEmpty())
        fixture.memoryStore.setWriteMode(MemoryWriteMode.HYBRID)
        assertEquals(old.id, fixture.engine.recordTurnUsage("turn", "Hello").migratedEntries.single().id)
    }

    @Test
    fun `manual archive keeps pending reminders scheduled until delivered`() = runBlocking {
        val fixture = StoreFixture(tempDir) { baseNowMs }
        val dueAt = baseNowMs + 60_000L
        val entry = MemoryEntry(id = "pending", content = "Reminder", remindAt = dueAt)
        fixture.seedRawState(MemoryState(entries = listOf(entry)))
        val failure = runCatching { fixture.engine.demoteToWarehouse(entry.id) }.exceptionOrNull()
        assertEquals(R.string.memory_warehouse_pending_reminder, (failure as? AppTextException)?.text?.resId)
        assertEquals(listOf(entry), MemoryReminderTime.dueEntries(fixture.memoryStore.read().entries, dueAt))
        assertEquals(0, fixture.warehouseStore.read().totalEntryCount)
        fixture.memoryStore.restore { it.copy(entries = listOf(entry.copy(remindedAt = dueAt))) to Unit }
        assertTrue(fixture.engine.demoteToWarehouse(entry.id))
        assertEquals(entry.id, fixture.warehouseStore.read().pending.single().entry.id)
    }

    @Test
    fun `migration above 400 briefs preserves prior records and queues unclassified items`() = runBlocking {
        val fixture = StoreFixture(tempDir) { baseNowMs }
        val stale = MemoryEntry(id = "stale", content = "Old goal", category = "", updatedAt = oldEnoughMs)
        fixture.seedRawState(MemoryState(entries = listOf(stale), globalTurnCounter = MemoryTiering.STALE_TURN_THRESHOLD_N))
        val full = coldEntries(401)
        fixture.seedBriefs(full)
        val result = fixture.memoryStore.recordTurnUsage("turn", "Hello")
        assertEquals(listOf(stale), result.migratedEntries)
        assertTrue(result.shouldTriggerCompression)
        assertTrue(fixture.memoryStore.read().entries.isEmpty())
        val warehouse = fixture.warehouseStore.read()
        assertEquals(full, warehouse.entries)
        assertEquals(stale, warehouse.pending.single().entry)
        assertEquals(402, warehouse.totalEntryCount)
    }

    @Test
    fun `full active store archives the only cold entry then protects new memories until manual transfer frees space`() = runBlocking {
        val fixture = StoreFixture(tempDir) { baseNowMs }
        val pinned = (1 until MemoryRules.MAX_ENTRIES).map { i ->
            MemoryEntry(id = "pin-$i", content = "Pinned entry $i", pinned = true)
        }
        val cold = MemoryEntry(id = "cold", content = "Old goal", category = "goal", updatedAt = oldEnoughMs)
        fixture.seedRawState(MemoryState(entries = pinned + cold, globalTurnCounter = 30L))
        val first = MemoryEntry(id = "first", content = "Practice piano", category = "goal")
        val second = MemoryEntry(id = "second", content = "Study French", category = "goal")
        fixture.memoryStore.upsert(first)
        val archived = fixture.warehouseStore.read().pending.single()
        assertEquals(cold, archived.entry)
        assertEquals(WarehouseReason.CAPACITY_EVICTED, archived.reason)
        val activeAfterFirst = fixture.memoryStore.read().entries
        assertEquals((pinned + first).map { it.id }.toSet(), activeAfterFirst.map { it.id }.toSet())

        val failure = runCatching { fixture.memoryStore.upsert(second) }.exceptionOrNull()
        assertEquals(R.string.err_memory_full, (failure as? AppTextException)?.text?.resId)
        assertEquals(activeAfterFirst, fixture.memoryStore.read().entries)
        assertEquals(listOf(archived), fixture.warehouseStore.read().pending)

        assertTrue(fixture.engine.demoteToWarehouse(pinned.first().id))
        fixture.memoryStore.upsert(second)
        val finalActive = fixture.memoryStore.read().entries
        assertEquals(MemoryRules.MAX_ENTRIES, finalActive.size)
        assertEquals((pinned.drop(1) + first + second).map { it.id }.toSet(), finalActive.map { it.id }.toSet())
        assertEquals(setOf(cold, pinned.first()), fixture.warehouseStore.read().pending.map { it.entry }.toSet())
    }
}
