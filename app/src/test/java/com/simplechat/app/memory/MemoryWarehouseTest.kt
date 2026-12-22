package com.simplechat.app.memory

import android.content.SharedPreferences
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.net.MemoryMutation
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MemoryWarehouseTest {

    private lateinit var tempDir: File
    private val baseNowMs = 1_800_000_000_000L
    private val oldEnoughMs = baseNowMs - MemoryTiering.MIN_STALE_AGE_MS - 10_000L

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("memory-warehouse-test").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun status(raw: String): String =
        Json.parseToJsonElement(raw).jsonObject["status"]!!.jsonPrimitive.content

    @Test
    fun `C10 encrypted warehouse round-trips cleanly and fails closed without overwriting corrupt disk state`() = runBlocking {
        val file = File(tempDir, "memory/warehouse.enc")
        var allowDecrypt = true
        val store = MemoryWarehouseStore(
            file = file,
            encrypt = { plain -> MAGIC_HEADER + plain.map { (it.toInt() xor 0x5A).toByte() }.toByteArray() },
            decrypt = { cipher ->
                if (!allowDecrypt || cipher.size <= MAGIC_HEADER.size) null
                else if (!cipher.copyOfRange(0, MAGIC_HEADER.size).contentEquals(MAGIC_HEADER)) null
                else cipher.copyOfRange(MAGIC_HEADER.size, cipher.size).map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
            },
            nowMs = { baseNowMs },
        )

        val cold = WarehouseEntry(
            entry = MemoryEntry(id = "w1", topic = "摄影", content = "喜欢胶片质感人像", category = "preference", updatedAt = oldEnoughMs),
            archivedAt = baseNowMs,
            archivedAtTurn = 25L,
            reason = WarehouseReason.STALE_UNREFERENCED,
        )
        store.enqueue(listOf(cold))
        assertTrue(file.isFile)
        // Raw bytes on disk must be encrypted (never contain plaintext).
        assertFalse(file.readBytes().toString(Charsets.UTF_8).contains("胶片质感"))

        // Reopen with a fresh store instance -> exact round-trip.
        val reopened = MemoryWarehouseStore(
            file = file,
            encrypt = { plain -> MAGIC_HEADER + plain.map { (it.toInt() xor 0x5A).toByte() }.toByteArray() },
            decrypt = { cipher ->
                if (!allowDecrypt || cipher.size <= MAGIC_HEADER.size) null
                else cipher.copyOfRange(MAGIC_HEADER.size, cipher.size).map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
            },
            nowMs = { baseNowMs },
        )
        val loaded = reopened.flow.first()
        assertEquals(listOf(cold), loaded.pending)

        // Simulate Keystore temporarily unavailable on cold read -> fail closed, file untouched.
        val savedCipher = file.readBytes()
        allowDecrypt = false
        val coldStore = MemoryWarehouseStore(
            file = file,
            encrypt = { plain -> MAGIC_HEADER + plain.map { (it.toInt() xor 0x5A).toByte() }.toByteArray() },
            decrypt = { cipher ->
                if (!allowDecrypt || cipher.size <= MAGIC_HEADER.size) null
                else if (!cipher.copyOfRange(0, MAGIC_HEADER.size).contentEquals(MAGIC_HEADER)) null
                else cipher.copyOfRange(MAGIC_HEADER.size, cipher.size).map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
            },
            nowMs = { baseNowMs },
        )
        val decryptErr = assertThrows(AppTextException::class.java) {
            runBlocking { coldStore.restore<Unit> { error("must fail before running plan") } }
        }
        assertEquals(R.string.err_memory_decrypt_failed, decryptErr.text.resId)
        assertTrue(file.readBytes().contentEquals(savedCipher))

        // Corrupt ciphertext on disk also invalidates warm cache and fails closed without overwriting.
        allowDecrypt = true
        val corruptBytes = byteArrayOf(0x00, 0x01, 0x02, 0x03)
        file.writeBytes(corruptBytes)
        val corruptErr = assertThrows(AppTextException::class.java) {
            runBlocking { reopened.restore<Unit> { error("must fail before running plan") } }
        }
        assertEquals(R.string.err_memory_decrypt_failed, corruptErr.text.resId)
        assertTrue(file.readBytes().contentEquals(corruptBytes))

        // Corrupt JSON payload inside valid encryption -> fail closed with err_memory_read_failed.
        file.writeBytes(MAGIC_HEADER + "not-json".toByteArray(Charsets.UTF_8).map { (it.toInt() xor 0x5A).toByte() }.toByteArray())
        val readErr = assertThrows(AppTextException::class.java) {
            runBlocking { reopened.read() }
        }
        assertEquals(R.string.err_memory_read_failed, readErr.text.resId)
    }

    @Test
    fun `C6 crash recovery deduplicates Active wins across pending entries and briefs`() = runBlocking {
        val fixture = StoreFixture(tempDir, nowMs = { baseNowMs })
        val dupA = MemoryEntry(id = "dup-a", topic = "咖啡", content = "喜欢美式", category = "preference")
        val siblingB = MemoryEntry(id = "sib-b", topic = "茶饮", content = "也喜欢乌龙茶", category = "preference")
        val dupEntry = MemoryEntry(id = "dup-c", topic = "运动", content = "每周游泳", category = "preference")

        // Simulate post-crash state where dup-a and dup-c exist in BOTH Active and Warehouse.
        fixture.memoryStore.restore { MemoryState(entries = listOf(dupA, dupEntry)) to Unit }
        fixture.warehouseStore.restore {
            MemoryWarehouseState(
                entries = listOf(WarehouseEntry(dupEntry, archivedAt = baseNowMs, reason = WarehouseReason.CAPACITY_EVICTED)),
                pending = listOf(
                    WarehouseEntry(dupA, archivedAt = baseNowMs),
                    WarehouseEntry(siblingB, archivedAt = baseNowMs, reason = WarehouseReason.MANUAL_ARCHIVED),
                ),
            ) to Unit
        }

        val deduped = fixture.memoryStore.readWarehouse()
        assertTrue(deduped.entries.isEmpty())
        assertEquals(listOf("sib-b"), deduped.pending.map { it.entry.id })
        assertEquals(WarehouseReason.MANUAL_ARCHIVED, deduped.pending.single().reason)
    }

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
    fun expiredBriefsAndPendingRecordsCannotReturnAfterSevenDays() = runBlocking {
        var now = baseNowMs
        val fixture = StoreFixture(tempDir) { now }
        val briefs = coldEntries(4).map { it.copy(archivedAt = now) }
        fixture.seedBriefs(briefs.take(2))
        fixture.warehouseStore.enqueue(briefs.drop(2))
        now = briefs.first().restoreUntilMs - 1L
        for (i in listOf(0, 2)) {
            assertEquals("promoted", fixture.engine.promoteFromWarehouse(briefs[i].entry.id).status)
        }
        now++
        for (i in listOf(1, 3)) {
            assertEquals("expired", fixture.engine.promoteFromWarehouse(briefs[i].entry.id).status)
        }
        val remaining = fixture.warehouseStore.read()
        assertEquals(listOf(briefs[1]), remaining.entries)
        assertEquals(listOf(briefs[3]), remaining.pending)
        assertEquals(setOf("cold-0", "cold-2"), fixture.memoryStore.read().entries.map { it.id }.toSet())
    }

    @Test
    fun editingAndDeletingASummaryDoesNotRecreateSourceRecords() = runBlocking {
        val fixture = StoreFixture(tempDir) { baseNowMs }
        val summary = CompressedCluster(
            id = "food", topic = "日料偏好", category = "preference",
            summary = "偏好拉面与抹茶", keywords = listOf("日料", "拉面"), compressedAt = baseNowMs,
        )
        fixture.warehouseStore.restore { it.copy(clusters = listOf(summary)) to Unit }
        assertTrue(fixture.warehouseStore.editClusterSummary("food", "日本料理偏好", "喜欢寿喜烧和抹茶"))
        val edited = fixture.warehouseStore.read().clusters.single()
        assertEquals("日本料理偏好", edited.topic)
        assertEquals("喜欢寿喜烧和抹茶", edited.summary)
        assertTrue(edited.keywords.isEmpty())
        assertTrue(fixture.warehouseStore.deleteCluster("food"))
        assertEquals(0, fixture.warehouseStore.read().totalEntryCount)
        assertTrue(fixture.memoryStore.read().entries.isEmpty())
    }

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
    fun `C11 legacy JSON without tier fields deserializes with safe defaults and warehouse state round-trips`() {
        val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        val legacyEntry = json.decodeFromString<MemoryEntry>("""{"id":"old-1","content":"喜欢喝茶","updatedAt":100}""")
        assertEquals(0, legacyEntry.referenceCount)
        assertEquals(0L, legacyEntry.lastReferencedTurn)
        assertEquals(0.0, legacyEntry.decayScore, 1e-9)
        assertEquals(0L, legacyEntry.promotedAtTurn)

        val legacyState = json.decodeFromString<MemoryState>("""{"enabled":true,"entries":[{"id":"old-1","content":"喜欢喝茶"}]}""")
        assertEquals(0L, legacyState.globalTurnCounter)

        val warehouse = MemoryWarehouseState(
            entries = listOf(WarehouseEntry(legacyEntry, archivedAt = baseNowMs, archivedAtTurn = 12L, reason = WarehouseReason.MANUAL_ARCHIVED)),
            clusters = listOf(
                CompressedCluster(
                    id = "cl-1",
                    topic = "饮品",
                    category = "preference",
                    summary = "喝茶习惯",
                    keywords = listOf("茶"),
                    compressedAt = baseNowMs,
                ),
            ),
            pending = listOf(WarehouseEntry(legacyEntry.copy(id = "pending"), archivedAt = baseNowMs)),
            lastCompressionFailedAt = 1234L,
        )
        val decoded = json.decodeFromString<MemoryWarehouseState>(json.encodeToString(warehouse))
        assertEquals(warehouse, decoded)
    }

    private fun coldEntries(count: Int = 201) = List(count) { i ->
        WarehouseEntry(
            MemoryEntry(id = "cold-$i", content = "Test item $i:".padEnd(500, '文'), updatedAt = oldEnoughMs),
            archivedAt = oldEnoughMs + i,
        )
    }

    private suspend fun StoreFixture.seedBriefs(entries: List<WarehouseEntry>) {
        warehouseStore.restore { state -> state.copy(entries = entries) to Unit }
    }

    private fun grouping(prompt: String): String {
        val sources = Json.parseToJsonElement(prompt).jsonArray.take(2)
        val ids = sources.joinToString(",") { it.jsonObject.getValue("id").toString() }
        return """{"clusters":[{"source_ids":[$ids],"topic":"Test","summary":"Test pair"}]}"""
    }

    @Test
    fun `clear removes active and archived memories including pending items and summaries`() = runBlocking {
        val fixture = StoreFixture(tempDir) { baseNowMs }
        val active = MemoryEntry(id = "hot", content = "Active item")
        fixture.seedRawState(MemoryState(entries = listOf(active), undoOperations = mapOf("hot" to "saved")))
        fixture.seedBriefs(coldEntries())
        fixture.warehouseStore.enqueue(listOf(WarehouseEntry(MemoryEntry(id = "next", content = "待提炼"), baseNowMs)))
        val result = fixture.engine.compressWarehouseWith(manual = false) { _, prompt -> grouping(prompt) }
        assertEquals("compressed", result.status)
        val grouped = fixture.warehouseStore.read()
        assertTrue(grouped.entries.isNotEmpty())
        assertTrue(grouped.clusters.isNotEmpty())
        assertEquals("next", grouped.pending.single().entry.id)

        fixture.memoryStore.clear()
        val state = fixture.memoryStore.read()
        assertTrue(state.entries.isEmpty())
        assertTrue(state.undoOperations.isEmpty())
        assertEquals(MemoryWarehouseState(), fixture.warehouseStore.read())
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

    internal class StoreFixture(
        dir: File,
        nowMs: () -> Long,
    ) {
        private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        var rawPrefs: String? = null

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
            encrypt = { plain -> MAGIC_HEADER + plain },
            decrypt = { cipher ->
                if (cipher.size <= MAGIC_HEADER.size) null else cipher.copyOfRange(MAGIC_HEADER.size, cipher.size)
            },
            nowMs = nowMs,
        )

        val memoryStore = MemoryStore(
            prefs = prefs,
            encrypt = { plain -> "enc:$plain" },
            decrypt = { raw -> raw.removePrefix("enc:").takeIf { raw.startsWith("enc:") }.orEmpty() },
            warehouseStore = warehouseStore,
            nowMs = nowMs,
        )

        val engine = MemoryEngine(memoryStore = memoryStore, nowMs = nowMs)

        fun seedRawState(state: MemoryState) {
            rawPrefs = "enc:" + json.encodeToString(state)
        }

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

    companion object {
        private val MAGIC_HEADER = byteArrayOf(0x53, 0x43, 0x57, 0x31)
    }
}
