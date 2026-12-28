package com.simplechat.app.memory

import com.simplechat.app.memory.MemoryWarehouseTest.StoreFixture
import com.simplechat.app.net.MemoryMutation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryWarehouseToolIntegrationTest : MemoryWarehouseFixtures() {
    private fun status(raw: String): String =
        Json.parseToJsonElement(raw).jsonObject["status"]!!.jsonPrimitive.content

    @Test
    fun `C9 deep recall read_memories include_archive and restore_memory enforce batch separation, limits, eviction, and undo`() = runBlocking {
        val fixture = StoreFixture(tempDir, nowMs = { baseNowMs })
        val activeEntries = (1..MemoryRules.MAX_ENTRIES).map { i ->
            MemoryEntry(
                id = "act-$i",
                topic = "活跃话题$i",
                content = "活跃内容 $i",
                category = "goal",
                updatedAt = oldEnoughMs + i * 1000L,
                lastReferencedTurn = 0L,
                decayScore = 0.0,
            )
        }
        fixture.memoryStore.restore { MemoryState(entries = activeEntries, writeMode = MemoryWriteMode.HYBRID, globalTurnCounter = 25L) to Unit }

        val coldDirect = MemoryEntry(id = "cold-1", topic = "手冲咖啡", content = "常用 V60 滤杯冲耶加雪菲", category = "preference")
        val coldSecond = MemoryEntry(id = "cold-2", topic = "饮品", content = "常喝浅烘豆", category = "daily")
        fixture.warehouseStore.restore {
            MemoryWarehouseState(
                entries = listOf(
                    WarehouseEntry(coldDirect, archivedAt = baseNowMs),
                    WarehouseEntry(coldSecond, archivedAt = baseNowMs, keywords = listOf("咖啡")),
                ),
                pending = listOf(WarehouseEntry(MemoryEntry(id = "not-ready", content = "咖啡临时原文"), baseNowMs)),
                clusters = listOf(
                    CompressedCluster(
                        id = "c-coffee",
                        topic = "咖啡器具与风味",
                        category = "preference",
                        summary = "浅烘豆与手摇磨豆机配置",
                        keywords = listOf("耶加雪菲", "咖啡豆", "磨豆机"),
                        compressedAt = baseNowMs,
                    ),
                ),
            ) to Unit
        }

        val aliases = linkedMapOf<String, String>()
        var nextAlias = 1
        fun aliasFor(entry: MemoryEntry): String = aliases.getOrPut(entry.id) { "M${nextAlias++}" }
        val mutations = mutableListOf<MemoryMutation>()
        val engaged = mutableSetOf<String>()

        val tools = fixture.engine.toolsForTurn(
            conversationId = "conv-1",
            userMessageId = "msg-1",
            userText = "帮我推荐一款适合手冲耶加雪菲的研磨度",
            aliasOf = ::aliasFor,
            aliasResolver = { token -> aliases.entries.firstOrNull { it.value.equals(token, ignoreCase = true) }?.key },
            onMutation = { mutations += it },
            onActiveMemoryEngaged = { engaged += it },
        )!!

        // Verify restore_memory is not read-only and is included in definitions.
        assertFalse(tools.isReadOnly("restore_memory"))
        assertTrue(tools.definitions.any { (it.function["name"] as? JsonPrimitive)?.content == "restore_memory" })

        // Empty reads do not disclose archive records or count as a recall.
        val plainRead = Json.parseToJsonElement(tools.execute("read_memories", "{}")).jsonObject
        assertEquals("ok", plainRead["status"]!!.jsonPrimitive.content)
        assertFalse("warehouse_entries" in plainRead)
        assertFalse("compressed_matches" in plainRead)
        val optOut = tools.execute("read_memories", """{"query":"咖啡","include_archive":false}""")
        assertEquals("ok", status(optOut))
        assertFalse("warehouse_entries" in optOut)
        assertFalse("compressed_matches" in optOut)
        assertTrue(engaged.isEmpty())

        // 2. C9: same-batch read_memories(query) + restore_memory MUST reject restore_memory with read_required.
        tools.onToolBatchStart()
        val archiveReadRaw = tools.execute("read_memories", """{"query":"咖啡"}""")
        val archiveRead = Json.parseToJsonElement(archiveReadRaw).jsonObject
        assertEquals("ok", archiveRead["status"]!!.jsonPrimitive.content)
        val found = archiveRead.getValue("warehouse_entries").jsonArray.associate {
            it.jsonObject.getValue("memory_id").jsonPrimitive.content to it.jsonObject
        }
        assertEquals(setOf("cold-1", "cold-2"), found.keys)
        assertEquals(2, archiveRead.getValue("warehouse_count").jsonPrimitive.content.toInt())
        assertEquals(1, archiveRead.getValue("compressed_cluster_count").jsonPrimitive.content.toInt())
        assertFalse("临时原文" in archiveReadRaw)
        val summary = archiveRead.getValue("compressed_matches").jsonArray.single().jsonObject
        assertEquals("浅烘豆与手摇磨豆机配置", summary.getValue("summary").jsonPrimitive.content)
        assertFalse("matched_raw_entries" in summary)
        assertTrue(found.values.all { it.getValue("can_restore").jsonPrimitive.content == "true" })
        assertEquals("咖啡", found.getValue("cold-2").getValue("keywords").jsonArray.single().jsonPrimitive.content)
        val cold1Alias = found.getValue("cold-1").getValue("ref_id").jsonPrimitive.content
        val cold2Alias = found.getValue("cold-2").getValue("ref_id").jsonPrimitive.content
        assertEquals("read_required", status(tools.execute("restore_memory", """{"memory_id":"$cold1Alias"}""")))
        tools.onToolBatchEnd()

        // 3. Next batch: restore cold-1 via M alias -> succeeds even in HYBRID mode, evicts coldest act-1 to warehouse!
        tools.onToolBatchStart()
        val restore1Raw = tools.execute("restore_memory", """{"memory_id":"$cold1Alias","reason":"当前在聊手冲咖啡"}""")
        val restore1 = Json.parseToJsonElement(restore1Raw).jsonObject
        assertEquals("restored", restore1["status"]!!.jsonPrimitive.content)
        assertEquals("cold-1", restore1["memory_id"]!!.jsonPrimitive.content)
        assertEquals("act-1", restore1["evicted_memory_id"]!!.jsonPrimitive.content)

        // Summary IDs are never restorable, only the individual briefs are.
        assertEquals("read_required", status(tools.execute("restore_memory", """{"memory_id":"c-coffee"}""")))
        val restore2Raw = tools.execute("restore_memory", """{"memory_id":"$cold2Alias"}""")
        assertEquals("restored", status(restore2Raw))

        // 3rd restore in same turn hits MAX_RESTORES = 2.
        assertEquals("limit", status(tools.execute("restore_memory", """{"memory_id":"cold-1"}""")))
        tools.onToolBatchEnd()

        assertEquals(2, mutations.size)
        assertTrue(mutations.all { it.action == "restored" && it.canUndo })
        val afterRestoreActive = fixture.memoryStore.read().entries
        assertEquals(MemoryRules.MAX_ENTRIES, afterRestoreActive.size)
        assertTrue(afterRestoreActive.any { it.id == "cold-1" })
        assertEquals("", afterRestoreActive.single { it.id == "cold-2" }.category)
        assertFalse(afterRestoreActive.any { it.id == "act-1" })
        val whAfterRestore = fixture.warehouseStore.read()
        assertTrue(whAfterRestore.pending.any { it.entry.id == "act-1" && it.reason == WarehouseReason.CAPACITY_EVICTED })
        assertTrue(whAfterRestore.pending.any { it.entry.id == "act-2" })
        assertTrue(whAfterRestore.entries.isEmpty())
        assertEquals("c-coffee", whAfterRestore.clusters.single().id)

        // Undo the restored mutation -> moves cold-1 cleanly back to warehouse (MANUAL_ARCHIVED).
        assertTrue(fixture.engine.undoMutation(mutations.first()))
        assertFalse(fixture.memoryStore.read().entries.any { it.id == "cold-1" })
        val restoredBackToWh = fixture.warehouseStore.read().pending.firstOrNull { it.entry.id == "cold-1" }
        assertNotNull(restoredBackToWh)
        assertEquals(WarehouseReason.MANUAL_ARCHIVED, restoredBackToWh!!.reason)
    }

    @Test
    fun `hybrid preview holds eviction until confirmation and compression ignores pending originals`() = runBlocking {
        val fixture = StoreFixture(tempDir) { baseNowMs }
        val store = fixture.memoryStore
        val batch = coldEntries()
        fixture.seedBriefs(batch)
        val cold = MemoryTiering.initializeNewEntry(
            MemoryEntry(id = "old", content = "未提炼原文", updatedAt = oldEnoughMs),
            currentTurn = 20L, nowMs = oldEnoughMs,
        )
        val pinned = List(MemoryRules.MAX_ENTRIES - 1) { MemoryEntry(content = "Pinned $it", pinned = true) }
        val active = pinned + cold
        fixture.seedRawState(MemoryState(entries = active, globalTurnCounter = 30L))
        val queued = mutableListOf<VoiceMemoryExtractor.Candidate>()
        val session = fixture.engine.toolsForTurn(
            conversationId = "chat", userMessageId = "message", userText = "我平时喜欢喝冰美式",
            preseededSnapshot = active, onSuggestion = { queued += it },
        )!!
        val args = """{"topic":"饮品偏好","category":"preference","content":"喜欢喝冰美式","evidence":"我平时喜欢喝冰美式"}"""
        assertEquals("queued_for_confirmation", status(session.execute("save_memory", args)))
        assertEquals(active, store.read().entries)
        assertTrue(fixture.warehouseStore.read().pending.isEmpty())
        assertEquals(1, store.saveSuggestions(queued, MemoryOrigin.MODEL_SUGGEST).savedCount)
        val saved = store.read().entries.single { !it.pinned }
        assertEquals("喜欢喝冰美式", saved.content)
        assertEquals(30L, saved.createdAtTurn)
        assertTrue(store.recordTurnUsage("chat", "Hello").shouldTriggerCompression)
        val compressed = fixture.engine.compressWarehouseWith(manual = false, conversationId = "chat") { _, prompt ->
            assertFalse(prompt.contains(cold.content))
            assertFalse(prompt.contains(saved.content))
            grouping(prompt)
        }
        assertEquals("compressed", compressed.status)
        val warehouse = fixture.warehouseStore.read()
        assertEquals(cold, warehouse.pending.single().entry)
        assertEquals("Test pair", warehouse.clusters.single().summary)
        assertEquals(batch.size - 2, warehouse.entries.size)
        assertEquals(batch.size, warehouse.totalEntryCount)
        assertEquals(saved.id, store.read().entries.single { !it.pinned }.id)
    }

    @Test
    fun `tool saves and evicts one entry into pending even beyond 400 briefs`() = runBlocking {
        val fixture = StoreFixture(tempDir) { baseNowMs }
        val active = List(MemoryRules.MAX_ENTRIES) { MemoryEntry(content = "Active $it") }
        val full = coldEntries(401)
        fixture.seedRawState(MemoryState(entries = active, writeMode = MemoryWriteMode.AUTO))
        fixture.seedBriefs(full)
        val session = fixture.engine.toolsForTurn(
            conversationId = "chat", userMessageId = "message", userText = "我平时喜欢喝冰美式",
            preseededSnapshot = active,
        )!!
        val args = """{"topic":"饮品偏好","category":"preference","content":"喜欢喝冰美式","evidence":"我平时喜欢喝冰美式"}"""
        assertEquals("saved", status(session.execute("save_memory", args)))
        assertEquals("", fixture.memoryStore.read().lastError)
        val remaining = fixture.memoryStore.read().entries
        assertEquals(MemoryRules.MAX_ENTRIES, remaining.size)
        assertTrue(remaining.any { it.content == "喜欢喝冰美式" })
        val afterSave = fixture.warehouseStore.read()
        assertEquals(full, afterSave.entries)
        assertEquals(active.single { original -> remaining.none { it.id == original.id } }, afterSave.pending.single().entry)
        assertEquals(WarehouseReason.CAPACITY_EVICTED, afterSave.pending.single().reason)
    }
}
