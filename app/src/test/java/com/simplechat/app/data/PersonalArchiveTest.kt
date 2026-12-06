package com.simplechat.app.data

import com.simplechat.app.data.archive.ChatArchive
import com.simplechat.app.medication.MedicationGate
import com.simplechat.app.medication.MedicationRecord
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardImage
import com.simplechat.app.medication.RewardSettings
import com.simplechat.app.medication.RewardState
import com.simplechat.app.medication.RewardStyle
import com.simplechat.app.medication.WeatherNow
import com.simplechat.app.medication.WeatherPlace
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryRules
import com.simplechat.app.memory.MemoryState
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
 * 长期记忆与每日事宜打卡进备份：导出快照、合并规则、归档往返。
 *
 * 这些数据**生成不回来**（打卡照片是当天拍的），所以「能导出、导不回来」和
 * 「导入时把本机覆盖掉」两种错都要钉死。
 */
class PersonalArchiveTest {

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
    fun `记忆满 80 条后多出来的如实计数`() {
        val local = MemoryState(entries = (1..79).map { memory("l$it", "本机 $it") })
        val incoming = BackupMemory(entries = (1..3).map { memory("i$it", "备份 $it") })
        val merge = PersonalArchive.mergeMemory(local, incoming)
        assertEquals(1, merge.added)
        assertEquals(2, merge.overLimit)
        assertEquals(MemoryRules.MAX_ENTRIES, merge.state.entries.size)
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
            projectName = "每天喝水",
        ),
        RewardState(
            settings = rewardSettings,
            images = mapOf(day1 to RewardImage("2026-11-01-r.jpg", "rain", WeatherNow.decode("RAIN:12"))),
        ),
    )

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
        assertEquals("每天喝水", settings.projectName)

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
}
