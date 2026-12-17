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
        store.upsertEntries(listOf(cold))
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
        assertEquals(listOf(cold), loaded.entries)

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
    fun `C6 crash recovery deduplicates Active wins across both entries and clusters`() = runBlocking {
        val fixture = StoreFixture(tempDir, nowMs = { baseNowMs })
        val dupA = MemoryEntry(id = "dup-a", topic = "咖啡", content = "喜欢美式", category = "preference")
        val siblingB = MemoryEntry(id = "sib-b", topic = "茶饮", content = "也喜欢乌龙茶", category = "preference")
        val dupEntry = MemoryEntry(id = "dup-c", topic = "运动", content = "每周游泳", category = "preference")

        // Simulate post-crash state where dup-a and dup-c exist in BOTH Active and Warehouse.
        fixture.memoryStore.restore { MemoryState(entries = listOf(dupA, dupEntry)) to Unit }
        fixture.warehouseStore.restore {
            MemoryWarehouseState(
                entries = listOf(WarehouseEntry(dupEntry, archivedAt = baseNowMs, reason = WarehouseReason.CAPACITY_EVICTED)),
                clusters = listOf(
                    CompressedCluster(
                        id = "c1",
                        topic = "饮品",
                        category = "preference",
                        summary = "日常咖啡与茶饮偏好",
                        keywords = listOf("咖啡", "茶"),
                        compressedAt = baseNowMs,
                        rawSnapshots = listOf(dupA, siblingB),
                        snapshotReasons = mapOf("dup-a" to WarehouseReason.STALE_UNREFERENCED, "sib-b" to WarehouseReason.MANUAL_ARCHIVED),
                    ),
                ),
            ) to Unit
        }

        val deduped = fixture.memoryStore.readWarehouse()
        // dup-c is ignored, dup-a is removed from cluster c1, and lone survivor sib-b is unwrapped to entries!
        assertEquals(listOf("sib-b"), deduped.entries.map { it.entry.id })
        assertEquals(WarehouseReason.MANUAL_ARCHIVED, deduped.entries.single().reason)
        assertTrue(deduped.clusters.isEmpty())
    }

    @Test
    fun `C7 compression parser rejects invalid clusters and engine enforces M=24 threshold, 6h backoff, and lossless undo`() = runBlocking {
        val fixture = StoreFixture(tempDir, nowMs = { baseNowMs })
        val coldEntries = (1..24).map { i ->
            WarehouseEntry(
                entry = MemoryEntry(
                    id = "w-$i",
                    topic = if (i <= 3) "咖啡习惯" else "冷话题$i",
                    content = "冷记忆内容 $i",
                    category = "preference",
                    updatedAt = oldEnoughMs + i * 1000L,
                ),
                archivedAt = oldEnoughMs + i * 1000L,
                reason = WarehouseReason.STALE_UNREFERENCED,
            )
        }
        fixture.warehouseStore.upsertEntries(coldEntries)

        // Parser rejects <2 items, overlapping IDs, unknown IDs, and credentials.
        val badJson = """
            {"clusters":[
              {"source_ids":["w-1"],"topic":"单条","category":"preference","summary":"不能单条压缩"},
              {"source_ids":["w-1","w-2"],"topic":"凭据","category":"preference","summary":"密码是: secret123456"},
              {"source_ids":["w-1","unknown-id"],"topic":"未知","category":"preference","summary":"包含不存在ID"}
            ]}
        """.trimIndent()
        assertNull(MemoryWarehouseCompression.parseAndPlan(badJson, coldEntries, baseNowMs))

        // Overlapping cluster: first valid cluster wins, overlapping second cluster is rejected.
        val overlapJson = """
            {"clusters":[
              {"source_ids":["w-1","w-2","w-3"],"topic":"咖啡偏好","category":"preference","summary":"平时偏爱黑咖啡与手冲","keywords":["咖啡","黑咖啡","手冲"]},
              {"source_ids":["w-3","w-4"],"topic":"冲突组","category":"preference","summary":"试图复用 w-3"}
            ]}
        """.trimIndent()
        val overlapPlan = MemoryWarehouseCompression.parseAndPlan(overlapJson, coldEntries, baseNowMs)!!
        assertEquals(1, overlapPlan.clusters.size)
        assertEquals(listOf("w-1", "w-2", "w-3"), overlapPlan.clusters.single().rawSnapshots.map { it.id })

        // Auto-compression failure sets 6h backoff without mutating warehouse.entries.
        val failedAuto = fixture.engine.compressWarehouseWith(manual = false, nowMs = baseNowMs) { _, _ -> badJson }
        assertEquals("failed", failedAuto.status)
        assertEquals(24, fixture.warehouseStore.read().entries.size)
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
        assertEquals(21, afterCompress.entries.size)
        assertEquals(1, afterCompress.clusters.size)
        assertEquals(3, afterCompress.clusters.single().rawSnapshots.size)
        assertNotNull(afterCompress.compressionUndo)

        // Promote w-1 to Active, then undoCompression: w-2 & w-3 return to warehouse.entries while w-1 stays Active-only!
        val promoted = fixture.engine.promoteFromWarehouse("w-1")
        assertEquals("promoted", promoted.status)
        assertTrue(fixture.engine.undoCompression())
        val afterUndo = fixture.warehouseStore.read()
        assertTrue(afterUndo.clusters.isEmpty())
        assertNull(afterUndo.compressionUndo)
        assertEquals(23, afterUndo.entries.size)
        assertFalse(afterUndo.entries.any { it.entry.id == "w-1" })
        assertTrue(afterUndo.entries.any { it.entry.id == "w-2" })
        assertTrue(afterUndo.entries.any { it.entry.id == "w-3" })
    }

    @Test
    fun `C8 restoring 1 snapshot from a 2-entry cluster unwraps the lone survivor and cluster management works`() = runBlocking {
        val fixture = StoreFixture(tempDir, nowMs = { baseNowMs })
        val snapA = MemoryEntry(id = "snap-a", topic = "旅行", content = "去过北海道看雪", category = "profile")
        val snapB = MemoryEntry(id = "snap-b", topic = "旅行", content = "计划再去京都赏枫", category = "goal")
        val snapC = MemoryEntry(id = "snap-c", topic = "美食", content = "喜欢拉面", category = "preference")
        val snapD = MemoryEntry(id = "snap-d", topic = "美食", content = "喜欢寿喜烧", category = "preference")
        val snapE = MemoryEntry(id = "snap-e", topic = "美食", content = "喜欢抹茶甜品", category = "preference")
        fixture.warehouseStore.restore {
            MemoryWarehouseState(
                clusters = listOf(
                    CompressedCluster(
                        id = "cluster-travel",
                        topic = "日本旅行",
                        category = "profile",
                        summary = "北海道与京都旅行经历与计划",
                        keywords = listOf("北海道", "京都", "日本"),
                        compressedAt = baseNowMs,
                        rawSnapshots = listOf(snapA, snapB),
                        snapshotReasons = mapOf("snap-a" to WarehouseReason.STALE_UNREFERENCED, "snap-b" to WarehouseReason.STALE_GOAL_ARCHIVED),
                    ),
                    CompressedCluster(
                        id = "cluster-food",
                        topic = "日料偏好",
                        category = "preference",
                        summary = "偏好拉面寿喜烧与抹茶",
                        keywords = listOf("日料", "拉面"),
                        compressedAt = baseNowMs,
                        rawSnapshots = listOf(snapC, snapD, snapE),
                    ),
                ),
            ) to Unit
        }

        // C8: promote snap-a out of 2-entry cluster -> snap-a moves to Active, snap-b unwraps to warehouse.entries, cluster-travel removed.
        val promoted = fixture.engine.promoteFromWarehouse("snap-a")
        assertEquals("promoted", promoted.status)
        assertEquals("cluster-travel", promoted.fromClusterId)
        assertEquals(listOf("snap-a"), fixture.memoryStore.read().entries.map { it.id })
        val wh1 = fixture.warehouseStore.read()
        assertEquals(listOf("snap-b"), wh1.entries.map { it.entry.id })
        assertEquals(WarehouseReason.STALE_GOAL_ARCHIVED, wh1.entries.single().reason)
        assertEquals(listOf("cluster-food"), wh1.clusters.map { it.id })

        // editClusterSummary updates topic & summary without touching rawSnapshots.
        assertTrue(fixture.warehouseStore.editClusterSummary("cluster-food", "日本料理偏好", "喜欢拉面、寿喜烧和抹茶"))
        val editedCluster = fixture.warehouseStore.read().clusters.single()
        assertEquals("日本料理偏好", editedCluster.topic)
        assertEquals(3, editedCluster.rawSnapshots.size)

        // deleteRawSnapshot: 3 -> 2 stays clustered; 2 -> 1 unwraps lone survivor and removes cluster.
        assertTrue(fixture.warehouseStore.deleteRawSnapshot("cluster-food", "snap-c"))
        assertEquals(2, fixture.warehouseStore.read().clusters.single().rawSnapshots.size)
        assertTrue(fixture.warehouseStore.deleteRawSnapshot("cluster-food", "snap-d"))
        val wh2 = fixture.warehouseStore.read()
        assertTrue(wh2.clusters.isEmpty())
        assertEquals(setOf("snap-b", "snap-e"), wh2.entries.map { it.entry.id }.toSet())

        // unwrapCluster restores all raw snapshots non-destructively.
        fixture.warehouseStore.restore {
            it.copy(
                clusters = listOf(
                    CompressedCluster(
                        id = "cluster-unwrap",
                        topic = "阅读",
                        category = "preference",
                        summary = "科幻小说偏好",
                        compressedAt = baseNowMs,
                        rawSnapshots = listOf(
                            MemoryEntry(id = "book-1", content = "喜欢三体"),
                            MemoryEntry(id = "book-2", content = "喜欢沙丘"),
                        ),
                    ),
                ),
            ) to Unit
        }
        assertTrue(fixture.warehouseStore.unwrapCluster("cluster-unwrap"))
        val wh3 = fixture.warehouseStore.read()
        assertTrue(wh3.clusters.isEmpty())
        assertTrue(wh3.entries.any { it.entry.id == "book-1" })
        assertTrue(wh3.entries.any { it.entry.id == "book-2" })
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
        val coldSnap1 = MemoryEntry(id = "snap-1", topic = "烘焙豆子", content = "偏好浅烘埃塞俄比亚咖啡豆", category = "preference")
        val coldSnap2 = MemoryEntry(id = "snap-2", topic = "研磨器具", content = "家里有一台手摇磨豆机", category = "profile")
        fixture.warehouseStore.restore {
            MemoryWarehouseState(
                entries = listOf(WarehouseEntry(coldDirect, archivedAt = baseNowMs, reason = WarehouseReason.STALE_UNREFERENCED)),
                clusters = listOf(
                    CompressedCluster(
                        id = "c-coffee",
                        topic = "咖啡器具与风味",
                        category = "preference",
                        summary = "浅烘豆与手摇磨豆机配置",
                        keywords = listOf("耶加雪菲", "咖啡豆", "磨豆机"),
                        compressedAt = baseNowMs,
                        rawSnapshots = listOf(coldSnap1, coldSnap2),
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

        // 1. Default read_memories() does NOT mark unfiltered entries as recalled, but exposes warehouse_count hint.
        val plainRead = Json.parseToJsonElement(tools.execute("read_memories", "{}")).jsonObject
        assertEquals("ok", plainRead["status"]!!.jsonPrimitive.content)
        assertEquals(1, plainRead["warehouse_count"]!!.jsonPrimitive.content.toInt())
        assertEquals(1, plainRead["compressed_cluster_count"]!!.jsonPrimitive.content.toInt())
        assertTrue(plainRead["instruction"]!!.jsonPrimitive.content.contains("include_archive=true"))
        assertTrue(engaged.isEmpty())

        // 2. C9: same-batch read_memories(include_archive=true) + restore_memory MUST reject restore_memory with read_required.
        tools.onToolBatchStart()
        val archiveReadRaw = tools.execute("read_memories", """{"query":"咖啡","include_archive":true}""")
        val archiveRead = Json.parseToJsonElement(archiveReadRaw).jsonObject
        assertEquals("ok", archiveRead["status"]!!.jsonPrimitive.content)
        assertEquals(1, archiveRead["warehouse_entries"]!!.jsonArray.size)
        assertEquals(1, archiveRead["compressed_matches"]!!.jsonArray.size)
        val cold1Alias = archiveRead["warehouse_entries"]!!.jsonArray.single().jsonObject["ref_id"]!!.jsonPrimitive.content
        val snap1Alias = archiveRead["compressed_matches"]!!.jsonArray.single().jsonObject["matched_raw_entries"]!!
            .jsonArray.first().jsonObject["ref_id"]!!.jsonPrimitive.content
        assertEquals("read_required", status(tools.execute("restore_memory", """{"memory_id":"$cold1Alias"}""")))
        tools.onToolBatchEnd()

        // 3. Next batch: restore cold-1 via M alias -> succeeds even in HYBRID mode, evicts coldest act-1 to warehouse!
        tools.onToolBatchStart()
        val restore1Raw = tools.execute("restore_memory", """{"memory_id":"$cold1Alias","reason":"当前在聊手冲咖啡"}""")
        val restore1 = Json.parseToJsonElement(restore1Raw).jsonObject
        assertEquals("restored", restore1["status"]!!.jsonPrimitive.content)
        assertEquals("cold-1", restore1["memory_id"]!!.jsonPrimitive.content)
        assertEquals("act-1", restore1["evicted_memory_id"]!!.jsonPrimitive.content)

        // Restore snap-1 from compressed cluster -> succeeds and unwraps snap-2!
        val restore2Raw = tools.execute("restore_memory", """{"memory_id":"$snap1Alias"}""")
        assertEquals("restored", status(restore2Raw))

        // 3rd restore in same turn hits MAX_RESTORES = 2.
        assertEquals("limit", status(tools.execute("restore_memory", """{"memory_id":"snap-2"}""")))
        tools.onToolBatchEnd()

        assertEquals(2, mutations.size)
        assertTrue(mutations.all { it.action == "restored" && it.canUndo })
        val afterRestoreActive = fixture.memoryStore.read().entries
        assertEquals(MemoryRules.MAX_ENTRIES, afterRestoreActive.size)
        assertTrue(afterRestoreActive.any { it.id == "cold-1" })
        assertTrue(afterRestoreActive.any { it.id == "snap-1" })
        assertFalse(afterRestoreActive.any { it.id == "act-1" })
        val whAfterRestore = fixture.warehouseStore.read()
        assertTrue(whAfterRestore.entries.any { it.entry.id == "act-1" && it.reason == WarehouseReason.CAPACITY_EVICTED })
        assertTrue(whAfterRestore.entries.any { it.entry.id == "snap-2" })
        assertTrue(whAfterRestore.clusters.isEmpty())

        // Undo the restored mutation -> moves cold-1 cleanly back to warehouse (MANUAL_ARCHIVED).
        assertTrue(fixture.engine.undoMutation(mutations.first()))
        assertFalse(fixture.memoryStore.read().entries.any { it.id == "cold-1" })
        val restoredBackToWh = fixture.warehouseStore.read().entries.firstOrNull { it.entry.id == "cold-1" }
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
            updatedAt = baseNowMs - 45L * MemoryStaleness.DAY_MS,
        )
        // Seed raw SharedPreferences directly so first read() triggers migration.
        fixture.seedRawState(MemoryState(entries = listOf(activeStaleGoal), archivedGoals = listOf(legacyGoal)))

        val stateAfterRead = fixture.memoryStore.read()
        assertTrue(stateAfterRead.archivedGoals.isEmpty())
        val wh1 = fixture.warehouseStore.read()
        assertEquals(listOf("legacy-g1"), wh1.entries.map { it.entry.id })
        assertEquals(WarehouseReason.STALE_GOAL_ARCHIVED, wh1.entries.single().reason)

        // deleteStaleGoals archives stale-g2 directly into warehouseStore, leaving MemoryState.archivedGoals empty.
        assertEquals(1, fixture.memoryStore.deleteStaleGoals(listOf(activeStaleGoal)))
        assertTrue(fixture.memoryStore.read().entries.isEmpty())
        assertTrue(fixture.memoryStore.read().archivedGoals.isEmpty())
        val wh2 = fixture.warehouseStore.read()
        assertEquals(setOf("legacy-g1", "stale-g2"), wh2.entries.map { it.entry.id }.toSet())
        assertTrue(wh2.entries.all { it.reason == WarehouseReason.STALE_GOAL_ARCHIVED })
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

        // Seed 23 warehouse entries so migrating 1 stale entry hits M = 24.
        fixture.warehouseStore.upsertEntries(
            (1..23).map { i ->
                WarehouseEntry(MemoryEntry(id = "pre-$i", content = "旧冷记忆 $i"), archivedAt = oldEnoughMs)
            },
        )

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
        assertEquals(24, fixture.warehouseStore.read().entries.size)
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
                    rawSnapshots = listOf(legacyEntry, legacyEntry.copy(id = "old-2", content = "喜欢咖啡")),
                    snapshotReasons = mapOf("old-1" to WarehouseReason.STALE_UNREFERENCED),
                ),
            ),
            compressionUndo = WarehouseCompressionUndo(
                createdAt = baseNowMs,
                replacedEntries = listOf(WarehouseEntry(legacyEntry, archivedAt = baseNowMs)),
                createdClusterIds = listOf("cl-1"),
            ),
            lastCompressionFailedAt = 1234L,
        )
        val decoded = json.decodeFromString<MemoryWarehouseState>(json.encodeToString(warehouse))
        assertEquals(warehouse, decoded)
    }

    private fun coldEntries(count: Int = MemoryTiering.WAREHOUSE_COMPRESS_THRESHOLD_M) =
        List(count) { i -> WarehouseEntry(MemoryEntry(id = "cold-$i", content = "Test item $i"), archivedAt = oldEnoughMs) }

    private val validGrouping = """{"clusters":[{"source_ids":["cold-0","cold-1"],"topic":"Test","summary":"Test pair"}]}"""

    @Test
    fun `clear removes active and archived memories including the last compression undo`() = runBlocking {
        val fixture = StoreFixture(tempDir) { baseNowMs }
        val active = MemoryEntry(id = "hot", content = "Active item")
        fixture.seedRawState(MemoryState(entries = listOf(active), undoOperations = mapOf("hot" to "saved")))
        fixture.warehouseStore.upsertEntries(coldEntries())
        val result = fixture.engine.compressWarehouseWith(manual = false) { _, _ -> validGrouping }
        assertEquals("compressed", result.status)
        val grouped = fixture.warehouseStore.read()
        assertTrue(grouped.entries.isNotEmpty())
        assertTrue(grouped.clusters.isNotEmpty())
        assertNotNull(grouped.compressionUndo)

        fixture.memoryStore.clear()
        val state = fixture.memoryStore.read()
        assertTrue(state.entries.isEmpty())
        assertTrue(state.undoOperations.isEmpty())
        assertEquals(MemoryWarehouseState(), fixture.warehouseStore.read())
        assertFalse(fixture.engine.undoCompression())
    }

    @Test
    fun `read only and paused conversations block automatic requests before and during compression`() = runBlocking {
        val fixture = StoreFixture(tempDir) { baseNowMs }
        val cold = coldEntries()
        fixture.warehouseStore.upsertEntries(cold)
        val store = fixture.memoryStore
        val engine = fixture.engine
        var requests = 0
        for (pause in listOf(false, true)) {
            assertTrue(engine.recordTurnUsage("turn", "Hello").shouldTriggerCompression)
            val inFlight = engine.compressWarehouseWith(manual = false, conversationId = "turn") { _, _ ->
                requests++
                if (pause) store.setConversationPaused("turn", true)
                else store.setWriteMode(MemoryWriteMode.READ_ONLY)
                validGrouping
            }
            assertEquals("disabled", inFlight.status)
            assertFalse(engine.recordTurnUsage("turn", "Hello").shouldTriggerCompression)
            val blocked = engine.compressWarehouseWith(manual = false, conversationId = "turn") { _, _ ->
                error("Disallowed request")
            }
            assertEquals("disabled", blocked.status)
            assertEquals(MemoryWarehouseState(entries = cold), fixture.warehouseStore.read())
            store.setConversationPaused("turn", false)
            store.setWriteMode(MemoryWriteMode.HYBRID)
        }
        assertEquals(2, requests)
    }

    @Test
    fun `empty grouping delays automatic retries for six hours but permits a manual retry`() = runBlocking {
        var now = baseNowMs
        val fixture = StoreFixture(tempDir) { now }
        fixture.warehouseStore.upsertEntries(coldEntries())
        val engine = fixture.engine
        val empty = """{"clusters":[]}"""
        val first = engine.compressWarehouseWith(manual = false) { _, _ -> empty }
        assertEquals("empty", first.status)
        now += 6 * 60 * 60 * 1000L - 1
        assertFalse(engine.recordTurnUsage("turn", "Hello").shouldTriggerCompression)
        val blocked = engine.compressWarehouseWith(manual = false) { _, _ -> error("Repeated empty batch") }
        assertEquals("skipped_backoff", blocked.status)
        now++
        assertTrue(engine.recordTurnUsage("turn", "Hello").shouldTriggerCompression)
        assertEquals("empty", engine.compressWarehouseWith(manual = false) { _, _ -> empty }.status)
        assertEquals("compressed", engine.compressWarehouseWith(manual = true) { _, _ -> validGrouping }.status)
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
        assertTrue(fixture.warehouseStore.read().entries.isEmpty())
        fixture.memoryStore.restore { it.copy(entries = listOf(entry.copy(remindedAt = dueAt))) to Unit }
        assertTrue(fixture.engine.demoteToWarehouse(entry.id))
    }

    @Test
    fun `full warehouse defers migration without dropping the active item or old warehouse records`() = runBlocking {
        val fixture = StoreFixture(tempDir) { baseNowMs }
        val stale = MemoryEntry(id = "stale", content = "Old goal", category = "goal", updatedAt = oldEnoughMs)
        fixture.seedRawState(MemoryState(entries = listOf(stale), globalTurnCounter = MemoryTiering.STALE_TURN_THRESHOLD_N))
        val full = coldEntries(MemoryTiering.MAX_WAREHOUSE_ENTRIES)
        fixture.warehouseStore.upsertEntries(full)
        val deferred = fixture.memoryStore.recordTurnUsage("turn", "Hello")
        assertTrue(deferred.migratedEntries.isEmpty())
        assertTrue(deferred.shouldTriggerCompression)
        assertEquals(listOf(stale), fixture.memoryStore.read().entries)
        assertEquals(full, fixture.warehouseStore.read().entries)
        assertTrue(fixture.warehouseStore.deleteEntry(full.first().entry.id))
        val retried = fixture.memoryStore.recordTurnUsage("turn", "Hello")
        assertEquals(listOf(stale), retried.migratedEntries)
        assertTrue(fixture.memoryStore.read().entries.isEmpty())
        assertEquals(stale, fixture.warehouseStore.findEntryOrSnapshot(stale.id)?.first)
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
        val archived = fixture.warehouseStore.read().entries.single()
        assertEquals(cold, archived.entry)
        assertEquals(WarehouseReason.CAPACITY_EVICTED, archived.reason)
        val activeAfterFirst = fixture.memoryStore.read().entries
        assertEquals((pinned + first).map { it.id }.toSet(), activeAfterFirst.map { it.id }.toSet())

        val failure = runCatching { fixture.memoryStore.upsert(second) }.exceptionOrNull()
        assertEquals(R.string.err_memory_full, (failure as? AppTextException)?.text?.resId)
        assertEquals(activeAfterFirst, fixture.memoryStore.read().entries)
        assertEquals(listOf(archived), fixture.warehouseStore.read().entries)

        assertTrue(fixture.engine.demoteToWarehouse(pinned.first().id))
        fixture.memoryStore.upsert(second)
        val finalActive = fixture.memoryStore.read().entries
        assertEquals(MemoryRules.MAX_ENTRIES, finalActive.size)
        assertEquals((pinned.drop(1) + first + second).map { it.id }.toSet(), finalActive.map { it.id }.toSet())
        assertEquals(setOf(cold, pinned.first()), fixture.warehouseStore.read().entries.map { it.entry }.toSet())
    }

    @Test
    fun `hybrid preview and confirmation use the same turn then archive and summarize without losing originals`() = runBlocking {
        val fixture = StoreFixture(tempDir) { baseNowMs }
        val store = fixture.memoryStore
        val batch = coldEntries()
        fixture.warehouseStore.upsertEntries(batch.drop(1))
        val cold = MemoryTiering.initializeNewEntry(batch.first().entry, currentTurn = 20L, nowMs = oldEnoughMs)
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
        assertEquals(1, store.saveSuggestions(queued, MemoryOrigin.MODEL_SUGGEST).savedCount)
        val saved = store.read().entries.single { !it.pinned }
        assertEquals("喜欢喝冰美式", saved.content)
        assertEquals(30L, saved.createdAtTurn)
        assertTrue(store.recordTurnUsage("chat", "Hello").shouldTriggerCompression)
        val compressed = fixture.engine.compressWarehouseWith(manual = false, conversationId = "chat") { _, prompt ->
            assertTrue(prompt.contains(cold.content))
            validGrouping
        }
        assertEquals("compressed", compressed.status)
        val warehouse = fixture.warehouseStore.read()
        assertTrue(cold in warehouse.clusters.single().rawSnapshots)
        assertEquals(batch.size, warehouse.totalEntryCount)
        assertEquals(saved.id, store.read().entries.single { !it.pinned }.id)
    }

    @Test
    fun `tool reports a full warehouse without a false service error or lost memory`() = runBlocking {
        val fixture = StoreFixture(tempDir) { baseNowMs }
        val active = List(MemoryRules.MAX_ENTRIES) { MemoryEntry(content = "Active $it") }
        val full = coldEntries(MemoryTiering.MAX_WAREHOUSE_ENTRIES)
        fixture.seedRawState(MemoryState(entries = active, writeMode = MemoryWriteMode.AUTO))
        fixture.warehouseStore.upsertEntries(full)
        val session = fixture.engine.toolsForTurn(
            conversationId = "chat", userMessageId = "message", userText = "我平时喜欢喝冰美式",
            preseededSnapshot = active,
        )!!
        val args = """{"topic":"饮品偏好","category":"preference","content":"喜欢喝冰美式","evidence":"我平时喜欢喝冰美式"}"""
        assertEquals("full", status(session.execute("save_memory", args)))
        assertEquals("", fixture.memoryStore.read().lastError)
        assertEquals(active, fixture.memoryStore.read().entries)
        assertEquals(full, fixture.warehouseStore.read().entries)
    }

    private class StoreFixture(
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
