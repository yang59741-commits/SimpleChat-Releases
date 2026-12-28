package com.simplechat.app.memory

import com.simplechat.app.memory.MemoryWarehouseTest.StoreFixture
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryWarehouseCompressionTest : MemoryWarehouseFixtures() {
    @Test
    fun `C7 compression parser rejects invalid clusters and engine enforces size thresholds and 6h backoff`() = runBlocking {
        val fixture = StoreFixture(tempDir, nowMs = { baseNowMs })
        val coldEntries = coldEntries().mapIndexed { i, item -> item.copy(entry = item.entry.copy(id = "w-" + (i + 1))) }
        val justBelow = MemoryWarehouseState(entries = coldEntries.take(200))
        assertEquals(100_000, justBelow.textLength)
        assertFalse(MemoryTiering.canAutoCompress(justBelow, baseNowMs))
        val withSummary = justBelow.copy(clusters = listOf(
            CompressedCluster("summary", "字数测试", "daily", "茶", compressedAt = baseNowMs),
        ))
        assertTrue(MemoryTiering.canAutoCompress(withSummary, baseNowMs))
        fixture.seedBriefs(coldEntries)
        val sources = MemoryWarehouseCompression.sources(fixture.warehouseStore.read())

        // Parser rejects <2 items, overlapping IDs, unknown IDs, and credentials.
        val badJson = """
            {"clusters":[
              {"source_ids":["w-1"],"topic":"单条","category":"preference","summary":"不能单条压缩"},
              {"source_ids":["w-1","w-2"],"topic":"凭据","category":"preference","summary":"密码是: secret123456"},
              {"source_ids":["w-1","unknown-id"],"topic":"未知","category":"preference","summary":"包含不存在ID"}
            ]}
        """.trimIndent()
        assertNull(MemoryWarehouseCompression.parseAndPlan(badJson, sources, baseNowMs))
        val tiny = sources.take(2).map { it.copy(content = "茶") }
        val unchanged = """{"clusters":[{"source_ids":["w-1","w-2"],"topic":"茶","summary":"茶叶"}]}"""
        assertNull(MemoryWarehouseCompression.parseAndPlan(unchanged, tiny, baseNowMs))

        // Overlapping cluster: first valid cluster wins, overlapping second cluster is rejected.
        val overlapJson = """
            {"clusters":[
              {"source_ids":["w-1","w-2","w-3"],"topic":"咖啡偏好","category":"preference","summary":"平时偏爱黑咖啡与手冲","keywords":["咖啡","黑咖啡","手冲"]},
              {"source_ids":["w-3","w-4"],"topic":"冲突组","category":"preference","summary":"试图复用 w-3"}
            ]}
        """.trimIndent()
        val overlapPlan = MemoryWarehouseCompression.parseAndPlan(overlapJson, sources, baseNowMs)!!
        assertEquals(1, overlapPlan.clusters.size)
        assertEquals(listOf("w-1", "w-2", "w-3"), overlapPlan.replaced.map { it.id })

        // Auto-compression failure sets 6h backoff without mutating warehouse.entries.
        val failedAuto = fixture.engine.compressWarehouseWith(manual = false, nowMs = baseNowMs) { _, _ -> badJson }
        assertEquals("failed", failedAuto.status)
        assertEquals(coldEntries, fixture.warehouseStore.read().entries)
        assertEquals(baseNowMs, fixture.warehouseStore.read().lastCompressionFailedAt)

        // Within 6h backoff, auto-compression is skipped without invoking LLM.
        var llmCalled = false
        val skipped = fixture.engine.compressWarehouseWith(manual = false, nowMs = baseNowMs + 60_000L) { _, _ ->
            llmCalled = true
            overlapJson
        }
        assertEquals("skipped_backoff", skipped.status)
        assertFalse(llmCalled)

        // Manual compression ignores 6h backoff and succeeds!
        val manualRes = fixture.engine.compressWarehouseWith(manual = true, nowMs = baseNowMs + 60_000L) { _, _ ->
            overlapJson
        }
        assertEquals("compressed", manualRes.status)
        assertEquals(1, manualRes.clustersCreated)
        assertEquals(3, manualRes.entriesCompressed)

        val afterCompress = fixture.warehouseStore.read()
        assertEquals(coldEntries.drop(3), afterCompress.entries)
        assertEquals("平时偏爱黑咖啡与手冲", afterCompress.clusters.single().summary)
        assertEquals(listOf("咖啡", "黑咖啡", "手冲"), afterCompress.clusters.single().keywords)
        assertTrue(afterCompress.textLength in 80_001..100_000)
        assertTrue(afterCompress.compressionPending)
        assertTrue(MemoryTiering.canAutoCompress(afterCompress, baseNowMs + 60_000L))
        assertEquals("not_found", fixture.engine.promoteFromWarehouse("w-1").status)
        assertEquals("not_found", fixture.engine.promoteFromWarehouse(afterCompress.clusters.single().id).status)
        assertFalse(Json.encodeToString(afterCompress).contains(coldEntries.first().entry.content))

        fixture.warehouseStore.restore { it.copy(entries = coldEntries.takeLast(160), clusters = emptyList()) to Unit }
        val atTarget = fixture.warehouseStore.read()
        assertEquals(80_000, atTarget.textLength)
        assertFalse(atTarget.compressionPending)
        assertFalse(MemoryTiering.canAutoCompress(atTarget, baseNowMs))
    }

    @Test
    fun `read only and paused conversations block automatic requests before and during compression`() = runBlocking {
        val fixture = StoreFixture(tempDir) { baseNowMs }
        val cold = coldEntries()
        fixture.seedBriefs(cold)
        val store = fixture.memoryStore
        val engine = fixture.engine
        var requests = 0
        for (pause in listOf(false, true)) {
            assertTrue(engine.recordTurnUsage("turn", "Hello").shouldTriggerCompression)
            val inFlight = engine.compressWarehouseWith(manual = false, conversationId = "turn") { _, prompt ->
                requests++
                if (pause) store.setConversationPaused("turn", true)
                else store.setWriteMode(MemoryWriteMode.READ_ONLY)
                grouping(prompt)
            }
            assertEquals("disabled", inFlight.status)
            assertFalse(engine.recordTurnUsage("turn", "Hello").shouldTriggerCompression)
            val blocked = engine.compressWarehouseWith(manual = false, conversationId = "turn") { _, _ ->
                error("Disallowed request")
            }
            assertEquals("disabled", blocked.status)
            assertEquals(MemoryWarehouseState(entries = cold, compressionPending = true), fixture.warehouseStore.read())
            store.setConversationPaused("turn", false)
            store.setWriteMode(MemoryWriteMode.HYBRID)
        }
        assertEquals(2, requests)
    }

    @Test
    fun `empty grouping delays automatic retries for six hours but permits a manual retry`() = runBlocking {
        var now = baseNowMs
        val fixture = StoreFixture(tempDir) { now }
        fixture.seedBriefs(coldEntries())
        val engine = fixture.engine
        val empty = """{"clusters":[]}"""
        var firstBatch = ""
        val first = engine.compressWarehouseWith(manual = false) { _, prompt ->
            firstBatch = prompt
            empty
        }
        assertEquals("empty", first.status)
        now += 6 * 60 * 60 * 1000L - 1
        assertFalse(engine.recordTurnUsage("turn", "Hello").shouldTriggerCompression)
        val blocked = engine.compressWarehouseWith(manual = false) { _, _ -> error("Repeated empty batch") }
        assertEquals("skipped_backoff", blocked.status)
        now++
        assertTrue(engine.recordTurnUsage("turn", "Hello").shouldTriggerCompression)
        val nextBatch = engine.compressWarehouseWith(manual = false) { _, prompt ->
            assertFalse(prompt == firstBatch)
            empty
        }
        assertEquals("empty", nextBatch.status)
        assertEquals("compressed", engine.compressWarehouseWith(manual = true) { _, prompt -> grouping(prompt) }.status)
        assertEquals(0L, fixture.warehouseStore.read().lastEmptyCompressionAt)
    }
}
