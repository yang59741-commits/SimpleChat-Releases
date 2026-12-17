package com.simplechat.app.memory

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MemoryWarehouseIntegrityTest {
    @get:Rule val folder = TemporaryFolder()

    private fun store() = MemoryWarehouseStore(
        file = File(folder.root, "test.enc"),
        encrypt = { it },
        decrypt = { it },
    )

    private fun entry(id: String) = WarehouseEntry(
        MemoryEntry(id = id, content = "Preference $id", topic = id, category = "preference"),
        archivedAt = 100L,
    )

    private fun cluster(id: String, vararg items: WarehouseEntry) = CompressedCluster(
        id = id,
        topic = items.first().entry.topic,
        category = "preference",
        summary = items.joinToString { it.entry.content },
        keywords = items.map { it.entry.topic },
        compressedAt = 200L,
        rawSnapshots = items.map { it.entry },
    )

    private val batch = listOf(entry("lemonplanet"), entry("cocoa"), entry("cherry"))
    private val group = cluster("flavors", *batch.toTypedArray())
    private val plan = MemoryWarehouseCompression.Plan(listOf(group), batch)
    private val full = List(MemoryTiering.MAX_WAREHOUSE_ENTRIES) { entry("existing-$it") }

    private suspend fun assertFull(block: suspend () -> Unit) {
        val before = store().read()
        val failure = runCatching { block() }.exceptionOrNull()
        assertTrue("unexpected result $failure", failure is AppTextException)
        assertEquals(R.string.memory_warehouse_full, (failure as AppTextException).text.resId)
        assertEquals(before, store().read())
    }

    @Test fun removingMemberForgetsDerivedTextAndUndoNeverRestoresIt() = runBlocking {
        val ws = store()
        ws.upsertEntries(batch)
        assertTrue(ws.applyCompressionPlan(plan))
        assertTrue(ws.deleteRawSnapshot(group.id, "lemonplanet"))
        val after = store().read()
        assertTrue(MemoryWarehouseSearch.search(after, "lemonplanet").compressedMatches.isEmpty())
        assertTrue(MemoryWarehouseSearch.search(after, "cocoa").compressedMatches.isNotEmpty())
        assertTrue(ws.undoCompression())
        assertEquals(batch.drop(1), store().read().entries)
    }

    @Test fun deduplicationAndPromotionForgetOldSummaryAndTopic() = runBlocking {
        val ws = store()
        ws.restore { MemoryWarehouseState(clusters = listOf(group)) to Unit }
        val view = ws.readDeduplicated(setOf("lemonplanet"))
        assertTrue(MemoryWarehouseSearch.search(view, "lemonplanet").compressedMatches.isEmpty())
        assertEquals(batch.first().entry, ws.removeEntryOrSnapshot("lemonplanet"))
        assertEquals(view, store().read())
        assertEquals(batch.drop(1).map { it.entry }, view.clusters.single().rawSnapshots)
    }

    @Test fun fullWarehouseProtectsUnrelatedEntriesDuringUnwrapUndoAndInsert() = runBlocking {
        val ws = store()
        ws.upsertEntries(batch)
        assertTrue(ws.applyCompressionPlan(plan))
        ws.upsertEntries(full)
        assertFull { ws.unwrapCluster(group.id) }
        assertFull { ws.undoCompression() }
        assertFull { ws.upsertEntries(listOf(entry("overflow"))) }
        assertTrue(ws.deleteRawSnapshot(group.id, "lemonplanet"))
        assertTrue(ws.deleteRawSnapshot(group.id, "cocoa"))
        val after = store().read()
        assertEquals(full, after.entries)
        assertEquals(listOf(batch.last().entry), after.clusters.single().rawSnapshots)
        assertTrue(MemoryWarehouseSearch.search(after, "lemonplanet").compressedMatches.isEmpty())
        assertTrue(ws.deleteEntry(full.first().entry.id))
        assertTrue(ws.unwrapCluster(group.id))
        assertEquals(full.drop(1).map { it.entry } + batch.last().entry, ws.read().entries.map { it.entry })
    }

    @Test fun noCompressionGroupIsEvictedToMakeRoomForAnother() = runBlocking {
        val ws = store()
        val groups = List(MemoryTiering.MAX_COMPRESSED_CLUSTERS) { i ->
            cluster("old-$i", entry("a-$i"), entry("b-$i"))
        }
        ws.restore { MemoryWarehouseState(entries = batch, clusters = groups) to Unit }
        assertFull { ws.applyCompressionPlan(plan) }
    }

    @Test fun lateCompressionReplyCannotOverwriteAnEdit() = runBlocking {
        val ws = store()
        ws.upsertEntries(batch)
        val revised = "New preference"
        assertTrue(ws.updateEntry(batch.first().entry.copy(content = revised)))
        assertFalse(ws.applyCompressionPlan(plan))
        val after = store().read()
        assertEquals(revised, after.entries.first().entry.content)
        assertTrue(after.clusters.isEmpty())
    }
}
