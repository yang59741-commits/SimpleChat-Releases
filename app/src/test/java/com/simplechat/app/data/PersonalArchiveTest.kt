package com.simplechat.app.data

import com.simplechat.app.data.archive.ChatArchive
import com.simplechat.app.medication.MedicationRetention
import com.simplechat.app.medication.MedicationGate
import com.simplechat.app.medication.MedicationRecord
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardImage
import com.simplechat.app.medication.RewardSettings
import com.simplechat.app.medication.RewardState
import com.simplechat.app.medication.RewardStyle
import com.simplechat.app.medication.WeatherNow
import com.simplechat.app.medication.WeatherPlace
import com.simplechat.app.memory.CompressedCluster
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryRules
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.MemoryWarehouseState
import com.simplechat.app.memory.MemoryWriteMode
import com.simplechat.app.memory.WarehouseEntry
import com.simplechat.app.memory.WarehouseReason
import com.simplechat.app.notes.NoteProposalAction
import com.simplechat.app.notes.PendingNoteProposal
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteRules
import com.simplechat.app.notes.StickyNoteState
import com.simplechat.app.notes.StickyNoteStatus
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalTime
import java.util.zip.ZipInputStream
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 长期记忆与每日打卡进备份：导出快照、合并规则、归档往返。
 *
 * 这些数据**生成不回来**（打卡照片是那一晚拍的），所以「能导出、导不回来」和
 * 「导入时把本机覆盖掉」两种错都要钉死。
 */
class PersonalArchiveTest {
    @Test
    fun mcpArchiveDefaultsAndLanOptInPreserveUrlRedaction() {
        val legacy = backupJson.decodeFromString<BackupMcpEndpoint>("""{"name":"Public","url":"https://example.org/mcp"}""")
        assertFalse(legacy.allowLanHttp)
        assertTrue(legacy.disabledTools.isEmpty())
        val address = "http://192.168.10.33:8844/mcp?key=hidden#private"
        assertNull(BackupMcpEndpoint.from("LAN", address))
        val endpoint = BackupMcpEndpoint.from("LAN", address, true, setOf("write", "remove"))
        assertEquals(BackupMcpEndpoint("LAN", address.substringBefore('?'), true, setOf("write", "remove")), endpoint)
        assertNull(BackupMcpEndpoint.from("LAN", "http://192.168.10.33/mcp/opaque-secret", true))
        assertNull(BackupMcpEndpoint.from("Public", "http://example.org/mcp", true))
    }

    @Test
    fun archiveMetadataRoundTripKeepsOnlyPortableEndpointAndSupplementRecords() {
        val endpoint = BackupMcpEndpoint.from("Tools", "https://user:pass@example.org/mcp?token=secret#secret")!!
        val assets = BackupPersonalAssets(assistantName = "Notebook", hasAvatar = true, endpoints = listOf(endpoint))
        val medication = BackupMedication(checkIns = listOf(BackupCheckIn("2026-12-01", 100L, MedicationRetention.TEXT_ONLY)))
        val original = BackupFile(exportedAt = 1L, personalAssets = assets, medication = medication)
        val encoded = backupJson.encodeToString(original)
        assertFalse(encoded.contains("secret"))
        assertFalse(encoded.contains("pass@"))
        val restored = backupJson.decodeFromString<BackupFile>(encoded)
        assertEquals(assets, restored.personalAssets)
        val plan = PersonalArchive.planMedication(MedicationState(), RewardState(), restored.medication!!) { false }
        assertEquals(0, plan.missingFiles)
        assertTrue(plan.checkIns.values.single().selfReported)
        assertTrue(plan.photoFiles.isEmpty())
    }


    private val day1 = LocalDate.of(2026, 11, 1)
    private val day2 = LocalDate.of(2026, 11, 2)
    private val day3 = LocalDate.of(2026, 11, 3)

    private fun memory(id: String, content: String) = MemoryEntry(id = id, content = content, updatedAt = 1L)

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
        val merge = PersonalArchive.mergeMemory(local, incoming)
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
        val merge = PersonalArchive.mergeMemory(local, incoming, nowMs = 5_000L)
        assertEquals(1, merge.added)
        assertEquals(0, merge.overLimit)
        assertEquals(MemoryRules.MAX_ENTRIES, merge.state.entries.size)
        assertEquals(25L, merge.state.globalTurnCounter)
        assertEquals(2, merge.overflowToWarehouse.size)
        assertTrue(merge.overflowToWarehouse.all { it.reason == WarehouseReason.CAPACITY_EVICTED })

        val whMerge = PersonalArchive.mergeWarehouse(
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
        val fullMerge = PersonalArchive.mergeWarehouse(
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
        val merge = PersonalArchive.mergeMemory(MemoryState(), incoming)
        assertEquals(listOf("好的"), merge.state.entries.map { it.content })
    }

    @Test
    fun `记忆开关只在本机为空时跟随备份`() {
        val off = BackupMemory(enabled = false, entries = listOf(memory("b", "备份")))
        assertFalse(PersonalArchive.mergeMemory(MemoryState(), off).state.enabled)
        val used = MemoryState(enabled = true, entries = listOf(memory("a", "本机")))
        assertTrue(PersonalArchive.mergeMemory(used, off).state.enabled)
    }

    @Test
    fun `full backup restores renamed memory pauses and keeps local pauses`() {
        val exported = PersonalArchive.memoryOf(MemoryState(pausedConversationIds = setOf("source")))
        val decoded = backupJson.decodeFromString<BackupMemory>(backupJson.encodeToString(exported))
        val renamed = PersonalArchive.remapMemorySources(decoded, mapOf("source" to "copy"), emptyMap())
        val local = MemoryState(pausedConversationIds = setOf("local"))
        assertEquals(setOf("local", "copy"), PersonalArchive.mergeMemory(local, renamed).state.pausedConversationIds)
        val oldBackup = backupJson.decodeFromString<BackupMemory>("""{"enabled":false}""")
        assertEquals(setOf("local"), PersonalArchive.mergeMemory(local, oldBackup).state.pausedConversationIds)
    }

    // ── 打卡与奖励图 ──────────────────────────────────────

    private val rewardSettings = RewardSettings(
        enabled = true,
        characterRefs = listOf("ref-character-1.jpg", "ref-character-2.jpg"),
        characterNote = "黑猫",
        styles = listOf(RewardStyle("s1", "ref-style-1.jpg", "水彩"), RewardStyle("s2", note = "厚涂")),
        watermark = false,
        place = WeatherPlace("杭州", 30.27, 120.15, "杭州 · 浙江"),
    )

    private fun sampleMedication(): BackupMedication = PersonalArchive.medicationOf(
        MedicationState(
            enabled = true,
            records = mapOf(
                day1 to MedicationRecord(100L, "2026-11-01-100.jpg"),
                day2 to MedicationRecord(200L, "2026-11-02-200.jpg"),
            ),
            reminderTime = LocalTime.of(21, 30),
            gate = MedicationGate.REMIND,
            graceHours = 6,
        ),
        RewardState(
            settings = rewardSettings,
            images = mapOf(day1 to RewardImage("2026-11-01-r.jpg", "rain", WeatherNow.decode("RAIN:12"))),
        ),
    )

    @Test
    fun `未开提醒也没有打卡记录时仍能恢复全天模式和定时时限`() {
        val allDay = MedicationState(anytime = true)
        for (source in listOf(allDay, allDay.copy(reminderTime = LocalTime.of(22, 30), graceHours = 5))) {
            val snapshot = PersonalArchive.medicationOf(source, RewardState())
            val decoded = backupJson.decodeFromString<BackupMedication>(backupJson.encodeToString(snapshot))
            val plan = PersonalArchive.planMedication(MedicationState(), RewardState(), decoded) { false }
            assertEquals(source, plan.settings)
        }
        val merge = PersonalArchive.planMedication(allDay, RewardState(), sampleMedication()) { true }
        assertNull(merge.settings)
        assertEquals(setOf(day1, day2), merge.checkIns.keys)
    }

    @Test
    fun `旧备份保留定时模式并限制过长的补打卡时限`() {
        val old = backupJson.decodeFromString<BackupMedication>("""{"enabled":true,"graceHours":24}""")
        val plan = PersonalArchive.planMedication(MedicationState(), RewardState(), old) { false }
        assertEquals(MedicationState(enabled = true, graceHours = 12, anytime = false), plan.settings)
    }

    @Test
    fun `新手机上恢复全部记录与设置`() {
        val incoming = sampleMedication()
        val plan = PersonalArchive.planMedication(MedicationState(), RewardState(), incoming) { true }

        assertEquals(setOf(day1, day2), plan.checkIns.keys)
        assertEquals("2026-11-02-200.jpg", plan.checkIns[day2]?.photo)
        assertNotNull(plan.settings)
        val settings = plan.settings!!
        assertTrue(settings.enabled)
        assertEquals(LocalTime.of(21, 30), settings.reminderTime)
        assertEquals(MedicationGate.REMIND, settings.gate)
        assertEquals(6, settings.graceHours)

        assertEquals("rain", plan.rewardImages[day1]?.scene)
        assertEquals(WeatherNow.decode("RAIN:12"), plan.rewardImages[day1]?.weather)
        assertEquals(rewardSettings, plan.rewardSettings)
        assertEquals(0, plan.missingFiles)
        assertEquals(
            setOf("2026-11-01-r.jpg", "ref-character-1.jpg", "ref-character-2.jpg", "ref-style-1.jpg"),
            plan.rewardFiles.map { it.second }.toSet(),
        )
    }

    @Test
    fun `本机已在用时只补没有的那几天，设置不动`() {
        val local = MedicationState(
            enabled = true,
            records = mapOf(day2 to MedicationRecord(999L, "local.jpg")),
        )
        val localReward = RewardState(settings = RewardSettings(enabled = true))
        val plan = PersonalArchive.planMedication(local, localReward, sampleMedication()) { true }

        assertEquals(setOf(day1), plan.checkIns.keys)
        assertNull(plan.settings)
        assertNull(plan.rewardSettings)
        assertEquals(setOf(day1), plan.rewardImages.keys)
    }

    @Test
    fun `照片不在包里的记录跳过并计数`() {
        val plan = PersonalArchive.planMedication(MedicationState(), RewardState(), sampleMedication()) { name ->
            !name.endsWith("2026-11-02-200.jpg") && !name.endsWith("ref-style-1.jpg")
        }
        assertEquals(setOf(day1), plan.checkIns.keys)
        assertEquals(1, plan.missingFiles)
        assertEquals(1, plan.missingReferences)
        // 参考图缺了就不设，那套画风的描述和其余设置照常恢复
        assertEquals(
            listOf(RewardStyle("s1", null, "水彩"), RewardStyle("s2", note = "厚涂")),
            plan.rewardSettings?.styles,
        )
        assertEquals(listOf("ref-character-1.jpg", "ref-character-2.jpg"), plan.rewardSettings?.characterRefs)
    }

    @Test
    fun `只有一张角色图一套画风的旧备份折算成列表`() {
        val json = Json { ignoreUnknownKeys = true }
        val old = BackupMedication(
            reward = json.decodeFromString(
                BackupReward.serializer(),
                """{"enabled":true,"characterRef":"ref-character-1.jpg","styleRef":"ref-style-1.jpg","characterNote":"黑猫","styleNote":"水彩"}""",
            ),
        )
        val plan = PersonalArchive.planMedication(MedicationState(), RewardState(), old) { true }
        assertEquals(listOf("ref-character-1.jpg"), plan.rewardSettings?.characterRefs)
        assertEquals(listOf(RewardStyle("legacy", "ref-style-1.jpg", "水彩")), plan.rewardSettings?.styles)
        assertEquals(setOf("ref-character-1.jpg", "ref-style-1.jpg"), plan.rewardFiles.map { it.second }.toSet())
        assertEquals(
            setOf("ref-character-1.jpg", "ref-style-1.jpg"),
            PersonalArchive.photoEntries(old).map { it.second }.toSet(),
        )
    }

    @Test
    fun `不安全的文件名一律不认`() {
        listOf("../evil.jpg", "a/b.jpg", "..", ".hidden", "a\\b.jpg", "", "x..y.jpg").forEach {
            assertFalse(it, PersonalArchive.isSafeName(it))
        }
        assertTrue(PersonalArchive.isSafeName("2026-11-01-1731234567890.jpg"))

        val evil = BackupMedication(
            checkIns = listOf(BackupCheckIn(day3.toString(), 1L, "../../shared_prefs/x.xml")),
            reward = BackupReward(images = listOf(BackupRewardImage(day3.toString(), "r.jpg", "a=b"))),
        )
        val plan = PersonalArchive.planMedication(MedicationState(), RewardState(), evil) { true }
        assertTrue(plan.checkIns.isEmpty())
        assertTrue(plan.rewardImages.isEmpty())
        assertTrue(PersonalArchive.photoEntries(evil).none { it.second.contains("..") })
    }

    @Test
    fun `没用过的功能不产生设置`() {
        val plan = PersonalArchive.planMedication(MedicationState(), RewardState(), BackupMedication()) { true }
        assertNull(plan.settings)
        assertNull(plan.rewardSettings)
        assertTrue(plan.checkIns.isEmpty())
    }

    // ── 往返 ──────────────────────────────────────────────

    @Test
    fun `旧备份没有个人数据段也能读`() {
        val json = Json { ignoreUnknownKeys = true }
        val old = """{"format":"simplechat-backup","version":2,"exportedAt":1,"conversations":[],"presets":[]}"""
        val file = json.decodeFromString(BackupFile.serializer(), old)
        assertNull(file.memory)
        assertNull(file.medication)
    }

    @Test
    fun `归档带上照片并能原样读回`() {
        val dir = Files.createTempDirectory("personal").toFile()
        try {
            val medication = sampleMedication()
            val photo = File(dir, "2026-11-01-100.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val backup = BackupFile(
                exportedAt = 1L,
                memory = BackupMemory(entries = listOf(memory("a", "住在杭州"))),
                medication = medication,
            )
            val out = ByteArrayOutputStream()
            ChatArchive.write(
                backup,
                emptyList(),
                out,
                listOf(
                    ChatArchive.ExtraFile(PersonalArchive.PHOTO_DIR + photo.name, photo),
                    // 导出途中被删的照片：跳过，不让整包失败
                    ChatArchive.ExtraFile(PersonalArchive.PHOTO_DIR + "gone.jpg", File(dir, "gone.jpg")),
                ),
            )

            val entries = mutableMapOf<String, ByteArray>()
            ZipInputStream(out.toByteArray().inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries[entry.name] = zip.readBytes()
                }
            }
            assertArrayEquals(byteArrayOf(1, 2, 3), entries[PersonalArchive.PHOTO_DIR + photo.name])
            assertFalse(entries.containsKey(PersonalArchive.PHOTO_DIR + "gone.jpg"))
            assertTrue(entries.getValue(ChatArchive.MANIFEST).decodeToString().contains("\"checkIns\":2"))

            val read = ChatArchive.readBackupJson { entries[it] }
            assertEquals(backup.memory, read?.memory)
            assertEquals(medication, read?.medication)
        } finally {
            dir.deleteRecursively()
        }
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

        val remapped = PersonalArchive.remapMemorySources(
            memory = incoming,
            conversationIdMap = mapOf("conv-old" to "conv-new"),
            messageIdMap = mapOf("msg-old" to "conv-new#msg-old"),
        )
        assertEquals("conv-new", remapped.entries[0].sourceConversationId)
        assertEquals("conv-new#msg-old", remapped.entries[0].sourceMessageId)
        assertEquals("conv-unmapped", remapped.entries[1].sourceConversationId)
        assertEquals("", remapped.entries[1].sourceMessageId)

        val merged = PersonalArchive.mergeMemory(MemoryState(), remapped)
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
            val active = PersonalArchive.mergeMemory(local, incoming, localWarehouse = warehouse)
            val restored = PersonalArchive.mergeWarehouse(warehouse, active.state.entries, incoming, active.overflowToWarehouse)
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
        val result = PersonalArchive.mergeWarehouse(MemoryWarehouseState(), listOf(memory("a", "本机新版")), incoming)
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
        assertEquals(0, PersonalArchive.mergeWarehouse(result.state, emptyList(), incoming).totalAdded)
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
        val result = PersonalArchive.mergeWarehouse(MemoryWarehouseState(), emptyList(), incoming, nowMs = now)
        assertEquals(204, result.totalAdded)
        assertEquals(groups, result.state.clusters)
        assertEquals(listOf(42L, 0L, 0L), result.state.entries.map { it.archivedAt })
        assertTrue(result.state.entries.all { it.entry.category == "daily" && it.entry.evidence.isEmpty() })
        assertTrue(result.state.entries.none { it.canRestoreAt(now) })
    }

    @Test
    fun `note capacity skips and failed restores are reported even without additions`() {
        val full = List(StickyNoteRules.MAX_LIVE_NOTES) { StickyNote(id = "local-$it", content = "本机便签 $it") }
        val incoming = BackupStickyNotes(
            notes = listOf(full.first(), StickyNote(content = "备份便签甲"), StickyNote(content = "备份便签乙")),
        )
        val merged = PersonalArchive.mergeStickyNotes(full, incoming)
        assertEquals(0, merged.added)
        assertEquals(2, merged.skippedOverLimit)
        val skipped = PersonalRestoreReport(stickyNotesOverLimit = merged.skippedOverLimit)
        assertFalse(skipped.isEmpty)
        assertTrue("2" in skipped.summary())
        val failure = PersonalRestoreReport(stickyNotesFailed = true)
        assertFalse(failure.isEmpty)
        val description = failure.summary()
        assertTrue("失败" in description || "failed" in description)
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

        val remapped = PersonalArchive.remapMemorySources(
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

        val mergedWh = PersonalArchive.mergeWarehouse(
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
        assertEquals(0, PersonalArchive.mergeWarehouse(mergedWh.state, remapped.entries, remapped).totalAdded)
    }

    @Test
    fun `sticky notes round-trip through backup json remap sources and merge additively`() {
        val now = 2_000_000_000_000L
        val activeNote = StickyNote(
            id = "n1",
            content = "周五前提交报销单",
            status = StickyNoteStatus.ACTIVE,
            locked = true,
            dueAt = now + 86_400_000L,
            colorIndex = 2,
            createdAt = now - 10_000L,
            updatedAt = now - 5_000L,
            sourceConversationId = "conv-old",
            sourceMessageId = "msg-old",
        )
        val freshDeleted = StickyNote(
            id = "n2",
            content = "买猫砂",
            status = StickyNoteStatus.DELETED,
            deletedAt = now - 2L * 86_400_000L,
            createdAt = now - 5L * 86_400_000L,
            updatedAt = now - 2L * 86_400_000L,
        )
        val expiredDeleted = StickyNote(
            id = "n3",
            content = "半个月前删掉的便签",
            status = StickyNoteStatus.DELETED,
            deletedAt = now - StickyNoteRules.RECYCLE_BIN_RETENTION_MS - 1_000L,
            createdAt = now - 20L * 86_400_000L,
            updatedAt = now - 15L * 86_400_000L,
        )
        val state = StickyNoteState(
            notes = listOf(activeNote, freshDeleted, expiredDeleted),
            remindersEnabled = false,
            pendingProposals = mapOf(
                "conv-old" to listOf(
                    PendingNoteProposal(action = NoteProposalAction.ADD, proposedContent = "临时提案不进备份"),
                ),
            ),
        )

        val snapshot = PersonalArchive.stickyNotesOf(state, nowMs = now)
        assertEquals(listOf("n1", "n2"), snapshot.notes.map { it.id })

        val backup = BackupFile(exportedAt = now, stickyNotes = snapshot)
        val encoded = backupJson.encodeToString(backup)
        assertFalse(encoded.contains("临时提案不进备份"))
        val decoded = backupJson.decodeFromString<BackupFile>(encoded)
        assertEquals(snapshot, decoded.stickyNotes)

        // Legacy backup without stickyNotes decodes to null
        val legacy = backupJson.decodeFromString<BackupFile>(
            """{"format":"simplechat-backup","version":2,"exportedAt":1,"conversations":[],"presets":[]}""",
        )
        assertNull(legacy.stickyNotes)

        val remapped = PersonalArchive.remapStickyNoteSources(
            decoded.stickyNotes!!,
            conversationIdMap = mapOf("conv-old" to "conv-new"),
            messageIdMap = mapOf("msg-old" to "conv-new#msg-old"),
        )
        assertEquals("conv-new", remapped.notes.first().sourceConversationId)
        assertEquals("conv-new#msg-old", remapped.notes.first().sourceMessageId)

        val local = listOf(
            StickyNote(id = "local-1", content = "本机已有便签", createdAt = now - 1_000L, updatedAt = now - 1_000L),
        )
        val before = StickyNoteState(notes = local, pendingProposals = state.pendingProposals)
        val (restored, merged) = PersonalArchive.restoreStickyNotes(before, remapped, nowMs = now)
        assertFalse(restored.remindersEnabled)
        assertEquals(before.pendingProposals, restored.pendingProposals)
        assertEquals(2, merged.added)
        assertEquals(listOf("local-1", "n1", "n2"), restored.notes.map { it.id })

        assertFalse(PersonalRestoreReport(warehouseMemoriesAdded = 1).isEmpty)
        assertFalse(PersonalRestoreReport(stickyNotesAdded = 1).isEmpty)
        assertTrue(PersonalRestoreReport().isEmpty)
    }

    @Test
    fun `empty board restores either reminder setting and legacy backups preserve the local setting`() {
        val legacy = backupJson.decodeFromString<BackupStickyNotes>("""{"notes":[]}""")
        for (enabled in listOf(true, false)) {
            val local = StickyNoteState(
                notes = listOf(StickyNote(id = "local", content = "本机便签")),
                remindersEnabled = !enabled,
            )
            val snapshot = PersonalArchive.stickyNotesOf(StickyNoteState(remindersEnabled = enabled))
            val encoded = backupJson.encodeToString(BackupFile(exportedAt = 1L, stickyNotes = snapshot))
            val decoded = backupJson.decodeFromString<BackupFile>(encoded)
            assertTrue(com.simplechat.app.R.string.backup_section_notes in decoded.personalSections())
            val (restored, _) = PersonalArchive.restoreStickyNotes(local, decoded.stickyNotes!!, nowMs = 1L)
            assertEquals(local.copy(remindersEnabled = enabled), restored)
            assertEquals(local, PersonalArchive.restoreStickyNotes(local, legacy, nowMs = 1L).first)
        }
    }

    @Test
    fun `sticky note reminder fields are backward-compatible with legacy backup json`() {
        val legacyState = backupJson.decodeFromString<StickyNoteState>(
            """{"schemaVersion":1,"notes":[{"id":"legacy-1","content":"旧版本便签","dueAt":2000000000000}]}""",
        )
        assertTrue(legacyState.remindersEnabled)
        assertNull(legacyState.notes.single().remindedAt)
        assertNull(legacyState.notes.single().snoozedUntil)

        val withReminder = StickyNote(
            id = "n-rem",
            content = "带提醒状态的便签",
            dueAt = 2_000_000_000_000L,
            remindedAt = 1_999_996_400_000L,
            snoozedUntil = 2_000_001_800_000L,
        )
        val encoded = backupJson.encodeToString(BackupStickyNotes(notes = listOf(withReminder)))
        val decoded = backupJson.decodeFromString<BackupStickyNotes>(encoded)
        assertEquals(withReminder, decoded.notes.single())
    }
}
