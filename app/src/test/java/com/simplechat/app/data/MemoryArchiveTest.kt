package com.simplechat.app.data

import com.simplechat.app.data.PersonalArchiveSamples.memory
import com.simplechat.app.memory.CompressedCluster
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryRules
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.MemoryWarehouseState
import com.simplechat.app.memory.MemoryWriteMode
import com.simplechat.app.memory.WarehouseEntry
import com.simplechat.app.memory.WarehouseReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryArchiveTest {
    // ── 记忆 ─────────────────────────────────────────────

    @Test
    fun `记忆按 id 与内容去重，本机已有的不动`() {
        val local = MemoryState(entries = listOf(memory("a", "喜欢喝乌龙茶")))
        val incoming = BackupMemory(
            entries = listOf(
                memory("a", "被改过的内容"),
                memory("b", "  喜欢喝乌龙茶 "),
                memory("c", "住在杭州"),
            ),
        )
        val merge = MemoryArchive.mergeMemory(local, incoming)
        assertEquals(1, merge.added)
        assertEquals(listOf("喜欢喝乌龙茶", "住在杭州"), merge.state.entries.map { it.content })
    }

    @Test
    fun `活跃区满 160 条后的溢出项进入待提炼队列，仓库超过 400 条仍可导入`() {
        val local = MemoryState(entries = (1..159).map { memory("l$it", "本机 $it") }, globalTurnCounter = 12L)
        val incoming = BackupMemory(
            entries = (1..3).map { memory("i$it", "备份 $it") },
            globalTurnCounter = 25L,
        )
        val merge = MemoryArchive.mergeMemory(local, incoming, nowMs = 5_000L)
        assertEquals(1, merge.added)
        assertEquals(0, merge.overLimit)
        assertEquals(MemoryRules.MAX_ENTRIES, merge.state.entries.size)
        assertEquals(25L, merge.state.globalTurnCounter)
        assertEquals(2, merge.overflowToWarehouse.size)
        assertTrue(merge.overflowToWarehouse.all { it.reason == WarehouseReason.CAPACITY_EVICTED })

        val whMerge = MemoryArchive.mergeWarehouse(
            local = MemoryWarehouseState(),
            mergedActive = merge.state.entries,
            incoming = incoming,
            overflowEntries = merge.overflowToWarehouse,
            nowMs = 5_000L,
        )
        assertEquals(2, whMerge.addedPending)
        assertEquals(0, whMerge.addedEntries)
        assertEquals(listOf("i2", "i3"), whMerge.state.pending.map { it.entry.id })
        assertTrue(whMerge.state.pending.all { it.archivedAt == 5_000L })

        val fullWarehouse = MemoryWarehouseState(
            entries = (1..401).map {
                WarehouseEntry(entry = memory("w$it", "仓库 $it"), archivedAt = 1_000L)
            },
        )
        val fullMerge = MemoryArchive.mergeWarehouse(
            local = fullWarehouse,
            mergedActive = merge.state.entries,
            incoming = incoming,
            overflowEntries = merge.overflowToWarehouse,
            nowMs = 5_000L,
        )
        assertEquals(2, fullMerge.addedPending)
        assertEquals(2, fullMerge.totalAdded)
        assertEquals(fullWarehouse.entries, fullMerge.state.entries)
        assertEquals(whMerge.state.pending, fullMerge.state.pending)
    }

    @Test
    fun `不合规的记忆跳过而不是整段失败`() {
        val incoming = BackupMemory(entries = listOf(memory("x", "   "), memory("y", "字".repeat(501)), memory("z", "好的")))
        val merge = MemoryArchive.mergeMemory(MemoryState(), incoming)
        assertEquals(listOf("好的"), merge.state.entries.map { it.content })
    }

    @Test
    fun `记忆开关只在本机为空时跟随备份`() {
        val off = BackupMemory(enabled = false, entries = listOf(memory("b", "备份")))
        assertFalse(MemoryArchive.mergeMemory(MemoryState(), off).state.enabled)
        val used = MemoryState(enabled = true, entries = listOf(memory("a", "本机")))
        assertTrue(MemoryArchive.mergeMemory(used, off).state.enabled)
    }

    @Test
    fun `full backup restores renamed memory pauses and keeps local pauses`() {
        val exported = PersonalArchive.memoryOf(MemoryState(pausedConversationIds = setOf("source")))
        val decoded = backupJson.decodeFromString<BackupMemory>(backupJson.encodeToString(exported))
        val renamed = MemoryArchive.remapMemorySources(decoded, mapOf("source" to "copy"), emptyMap())
        val local = MemoryState(pausedConversationIds = setOf("local"))
        assertEquals(setOf("local", "copy"), MemoryArchive.mergeMemory(local, renamed).state.pausedConversationIds)
        val oldBackup = backupJson.decodeFromString<BackupMemory>("""{"enabled":false}""")
        assertEquals(setOf("local"), MemoryArchive.mergeMemory(local, oldBackup).state.pausedConversationIds)
    }

    @Test
    fun `remapMemorySources remaps renamed conversation and message ids and preserves settings on empty local store`() {
        val incoming = BackupMemory(
            enabled = true,
            writeMode = com.simplechat.app.memory.MemoryWriteMode.AUTO,
            remindersEnabled = false,
            backgroundReminderCloud = true,
            entries = listOf(
                MemoryEntry(
                    id = "m1",
                    topic = "  饮品  偏好 ",
                    content = "喜欢冰美式",
                    category = "preference",
                    sourceConversationId = "conv-old",
                    sourceMessageId = "msg-old",
                    createdAt = 1_700_000_000_000L,
                    origin = com.simplechat.app.memory.MemoryOrigin.MODEL_CHAT,
                ),
                MemoryEntry(
                    id = "m2",
                    topic = "未知分类",
                    content = "测试非法分类清洗",
                    category = "not_a_category",
                    sourceConversationId = "conv-unmapped",
                    sourceMessageId = "",
                ),
            ),
        )

        val remapped = MemoryArchive.remapMemorySources(
            memory = incoming,
            conversationIdMap = mapOf("conv-old" to "conv-new"),
            messageIdMap = mapOf("msg-old" to "conv-new#msg-old"),
        )
        assertEquals("conv-new", remapped.entries[0].sourceConversationId)
        assertEquals("conv-new#msg-old", remapped.entries[0].sourceMessageId)
        assertEquals("conv-unmapped", remapped.entries[1].sourceConversationId)
        assertEquals("", remapped.entries[1].sourceMessageId)

        val merged = MemoryArchive.mergeMemory(MemoryState(), remapped)
        assertEquals(2, merged.added)
        assertEquals(com.simplechat.app.memory.MemoryWriteMode.AUTO, merged.state.writeMode)
        assertFalse(merged.state.remindersEnabled)
        assertTrue(merged.state.backgroundReminderCloud)
        assertEquals("饮品 偏好", merged.state.entries[0].topic)
        assertEquals(1_700_000_000_000L, merged.state.entries[0].createdAt)
        assertEquals(com.simplechat.app.memory.MemoryOrigin.MODEL_CHAT, merged.state.entries[0].origin)
        assertEquals("", merged.state.entries[1].category)
    }

    @Test
    fun `restore preserves warehouse-only device preferences and newer records across tiers`() {
        val local = MemoryState(enabled = false, writeMode = MemoryWriteMode.READ_ONLY, remindersEnabled = false)
        val cold = WarehouseEntry(memory("w", "本机更新的地址").copy(updatedAt = 50L), archivedAt = 60L)
        val cluster = CompressedCluster(
            id = "group", topic = "偏好", category = "preference", summary = "本机的偏好",
            compressedAt = 60L,
        )
        for (warehouse in listOf(
            MemoryWarehouseState(entries = listOf(cold)),
            MemoryWarehouseState(pending = listOf(cold)),
            MemoryWarehouseState(clusters = listOf(cluster)),
        )) {
            val existing = if (warehouse.clusters.isEmpty()) cold.entry else memory(cluster.id, cluster.summary)
            val incoming = BackupMemory(
                enabled = true, writeMode = MemoryWriteMode.AUTO, backgroundReminderCloud = true,
                entries = listOf(
                    memory(existing.id, "旧版备份内容"),
                    memory("same-content", existing.content),
                    memory("fresh", "新导入的记录"),
                ),
                warehouseEntries = listOf(WarehouseEntry(memory("extra", "另一个归档"), archivedAt = 10L)),
            )
            val active = MemoryArchive.mergeMemory(local, incoming, localWarehouse = warehouse)
            val restored = MemoryArchive.mergeWarehouse(warehouse, active.state.entries, incoming, active.overflowToWarehouse)
            assertEquals(listOf("fresh"), active.state.entries.map { it.id })
            assertFalse(active.state.enabled)
            assertEquals(MemoryWriteMode.READ_ONLY, active.state.writeMode)
            assertFalse(active.state.remindersEnabled)
            assertFalse(active.state.backgroundReminderCloud)
            assertEquals(warehouse.entries, restored.state.entries)
            assertEquals(warehouse.pending + incoming.warehouseEntries, restored.state.pending)
            assertEquals(warehouse.clusters, restored.state.clusters)
        }
    }

    @Test
    fun oldWarehouseImportQueuesOriginalsAndRestoresDistinctSnapshots() {
        val incoming = backupJson.decodeFromString<BackupMemory>(
            """{
                "warehouseEntries":[{"entry":{"id":"old","content":"未提炼原文"},"archivedAt":19}],
                "compressedClusters":[{
                    "id":"tea","topic":"口味","category":"preference","summary":"喜欢水果茶",
                    "keywords":[" 柠檬 ","柠檬","草莓"],"compressedAt":50,
                    "rawSnapshots":[{"id":"a","content":"旧口味"},{"id":"b","content":"旧配方"}],
                    "snapshotReasons":{"a":"manual_archived"}
                }],
                "compressionUndo":{"replacedEntries":[{"entry":{"id":"c","content":"旧记录"}}]}
            }""",
        )
        val result = MemoryArchive.mergeWarehouse(MemoryWarehouseState(), listOf(memory("a", "本机新版")), incoming)
        assertEquals(3, result.totalAdded)
        assertEquals("旧配方", result.state.entries.single().entry.content)
        assertEquals(19L, result.state.pending.single().archivedAt)
        assertEquals("未提炼原文", result.state.pending.single().entry.content)
        val restored = result.state.clusters.single()
        assertEquals("喜欢水果茶", restored.summary)
        assertEquals(listOf("柠檬", "草莓"), restored.keywords)
        val encoded = backupJson.encodeToString(PersonalArchive.memoryOf(MemoryState(), result.state))
        assertTrue("旧配方" in encoded)
        for (removed in listOf("rawSnapshots", "snapshotReasons", "compressionUndo", "旧口味", "旧记录")) {
            assertFalse(removed in encoded)
        }
        assertEquals(0, MemoryArchive.mergeWarehouse(result.state, emptyList(), incoming).totalAdded)
    }

    @Test
    fun importedSummariesHaveNoGroupLimitAndExpiredItemsDoNotGainAnotherWeek() {
        val groups = List(201) { CompressedCluster(
            id = "g$it", topic = "近期", category = "daily", summary = "近期记录 $it", compressedAt = 50L,
        ) }
        val now = 1_700_000_100_000L
        val incoming = BackupMemory(
            warehouseVersion = 2,
            compressedClusters = groups,
            warehouseEntries = listOf(42L, 0L, now + 10).mapIndexed { i, stamp ->
                WarehouseEntry(memory("r$i", "简记 $i").copy(category = "daily", evidence = "不再保留"), archivedAt = stamp)
            },
        )
        val result = MemoryArchive.mergeWarehouse(MemoryWarehouseState(), emptyList(), incoming, nowMs = now)
        assertEquals(204, result.totalAdded)
        assertEquals(groups, result.state.clusters)
        assertEquals(listOf(42L, 0L, 0L), result.state.entries.map { it.archivedAt })
        assertTrue(result.state.entries.all { it.entry.category == "daily" && it.entry.evidence.isEmpty() })
        assertTrue(result.state.entries.none { it.canRestoreAt(now) })
    }

    @Test
    fun `tiered memory warehouse and clusters round-trip remap and merge cleanly`() {
        val active = MemoryEntry(
            id = "a1",
            topic = "活跃",
            content = "常用 Kotlin",
            category = "profile",
            sourceConversationId = "conv-old",
            sourceMessageId = "msg-1",
        )
        val cold = WarehouseEntry(
            entry = MemoryEntry(
                id = "w1",
                topic = "旧项目",
                content = "曾做过 Flutter 调研",
                category = "goal",
                sourceConversationId = "conv-old",
                sourceMessageId = "msg-2",
            ),
            archivedAt = 1_700_000_000_000L,
            archivedAtTurn = 18L,
            reason = WarehouseReason.STALE_UNREFERENCED,
            keywords = listOf("Flutter"),
        )
        val pending = WarehouseEntry(
            entry = memory("p1", "待提炼经历").copy(sourceConversationId = "conv-old", sourceMessageId = "msg-3"),
            archivedAt = 1_700_000_050_000L,
        )
        val cluster = CompressedCluster(
            id = "cl-1",
            topic = "饮品习惯",
            category = "preference",
            summary = "偏爱手冲咖啡与乌龙茶。",
            keywords = listOf("咖啡", "乌龙茶"),
            compressedAt = 1_700_000_100_000L,
            compressedAtTurn = 24L,
        )
        val exported = PersonalArchive.memoryOf(
            state = MemoryState(entries = listOf(active), globalTurnCounter = 42L),
            warehouse = MemoryWarehouseState(
                entries = listOf(cold.copy(entry = cold.entry.copy(evidence = "不能保留的证据"))),
                pending = listOf(pending), clusters = listOf(cluster), compressionPending = true,
            ),
        )
        val decoded = backupJson.decodeFromString<BackupMemory>(backupJson.encodeToString(exported))
        assertEquals(42L, decoded.globalTurnCounter)
        assertEquals(2, decoded.warehouseVersion)
        assertEquals(listOf(cold), decoded.warehouseEntries)
        assertEquals(listOf(pending), decoded.pendingWarehouseEntries)
        assertEquals(listOf(cluster), decoded.compressedClusters)
        assertTrue(decoded.compressionPending)
        val backup = BackupFile(exportedAt = 99L, memory = decoded)
        assertEquals(4, backup.personalRecordCount())
        val pendingOnly = backup.copy(memory = BackupMemory(pendingWarehouseEntries = listOf(pending)))
        assertTrue(com.simplechat.app.R.string.backup_section_warehouse in pendingOnly.personalSections())
        assertEquals(1, pendingOnly.personalRecordCount())

        val remapped = MemoryArchive.remapMemorySources(
            memory = decoded,
            conversationIdMap = mapOf("conv-old" to "conv-new"),
            messageIdMap = mapOf("msg-1" to "n-1", "msg-2" to "n-2", "msg-3" to "n-3"),
        )
        assertEquals("conv-new", remapped.entries.single().sourceConversationId)
        assertEquals("n-1", remapped.entries.single().sourceMessageId)
        assertEquals("conv-new", remapped.warehouseEntries.single().entry.sourceConversationId)
        assertEquals("n-2", remapped.warehouseEntries.single().entry.sourceMessageId)
        assertEquals("conv-new", remapped.pendingWarehouseEntries.single().entry.sourceConversationId)
        assertEquals("n-3", remapped.pendingWarehouseEntries.single().entry.sourceMessageId)
        assertEquals(listOf(cluster), remapped.compressedClusters)

        val mergedWh = MemoryArchive.mergeWarehouse(
            local = MemoryWarehouseState(),
            mergedActive = remapped.entries,
            incoming = remapped,
            nowMs = 1_700_000_200_000L,
        )
        assertEquals(listOf(cluster), mergedWh.state.clusters)
        assertEquals(remapped.warehouseEntries, mergedWh.state.entries)
        assertEquals(remapped.pendingWarehouseEntries, mergedWh.state.pending)
        assertTrue(mergedWh.state.compressionPending)
        assertTrue(mergedWh.state.entries.single().canRestoreAt(cold.restoreUntilMs - 1))
        assertFalse(mergedWh.state.entries.single().canRestoreAt(cold.restoreUntilMs))
        assertEquals(3, mergedWh.totalAdded)
        assertEquals(0, MemoryArchive.mergeWarehouse(mergedWh.state, remapped.entries, remapped).totalAdded)
    }
}
