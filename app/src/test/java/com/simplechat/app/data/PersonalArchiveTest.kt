package com.simplechat.app.data

import com.simplechat.app.data.archive.ChatArchive
import com.simplechat.app.checkin.CheckInGate
import com.simplechat.app.checkin.CheckInRecord
import com.simplechat.app.checkin.CheckInState
import com.simplechat.app.checkin.RewardImage
import com.simplechat.app.checkin.RewardSettings
import com.simplechat.app.checkin.RewardState
import com.simplechat.app.checkin.RewardStyle
import com.simplechat.app.checkin.WeatherNow
import com.simplechat.app.checkin.WeatherPlace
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
 * 长期记忆与每日打卡进备份：导出快照、合并规则、归档往返。
 *
 * 这些数据**生成不回来**（打卡照片是那一晚拍的），所以「能导出、导不回来」和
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
                memory("c", "喜欢读书"),
            ),
        )
        val merge = PersonalArchive.mergeMemory(local, incoming)
        assertEquals(1, merge.added)
        assertEquals(listOf("喜欢喝乌龙茶", "喜欢读书"), merge.state.entries.map { it.content })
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

    // ── 打卡与奖励图 ──────────────────────────────────────

    private val rewardSettings = RewardSettings(
        enabled = true,
        characterRefs = listOf("ref-character-1.jpg", "ref-character-2.jpg"),
        characterNote = "黑猫",
        styles = listOf(RewardStyle("s1", "ref-style-1.jpg", "水彩"), RewardStyle("s2", note = "厚涂")),
        watermark = false,
        place = WeatherPlace("Sample City", 10.0, 20.0, "Sample City · Sample Region"),
    )

    private fun sampleCheckIn(): BackupCheckInProject = PersonalArchive.checkInOf(
        CheckInState(
            enabled = true,
            records = mapOf(
                day1 to CheckInRecord(100L, "2026-11-01-100.jpg"),
                day2 to CheckInRecord(200L, "2026-11-02-200.jpg"),
            ),
            reminderTime = LocalTime.of(21, 30),
            projectName = "Reading",
            gate = CheckInGate.REMIND,
            graceHours = 6,
        ),
        RewardState(
            settings = rewardSettings,
            images = mapOf(day1 to RewardImage("2026-11-01-r.jpg", "rain", WeatherNow.decode("RAIN:12"))),
        ),
    )

    @Test
    fun `旧打卡备份保留提醒时间并使用默认项目名`() {
        val old = """{"exportedAt":1,"medication":{"enabled":true,"reminderMinutes":570}}"""
        val incoming = Json.decodeFromString(BackupFile.serializer(), old).checkIn!!
        val settings = PersonalArchive.planCheckIn(CheckInState(), RewardState(), incoming) { true }.settings!!
        assertEquals(LocalTime.of(9, 30), settings.reminderTime)
        assertTrue(settings.projectName.isEmpty())
    }

    @Test
    fun `已有项目名称即使尚未打卡也优先保留本机设置`() {
        val local = CheckInState(projectName = "Walking")
        val plan = PersonalArchive.planCheckIn(local, RewardState(), sampleCheckIn()) { true }
        assertNull(plan.settings)
    }

    @Test
    fun `新手机上恢复全部记录与设置`() {
        val incoming = sampleCheckIn()
        val plan = PersonalArchive.planCheckIn(CheckInState(), RewardState(), incoming) { true }

        assertEquals(setOf(day1, day2), plan.checkIns.keys)
        assertEquals("2026-11-02-200.jpg", plan.checkIns[day2]?.photo)
        assertNotNull(plan.settings)
        val settings = plan.settings!!
        assertTrue(settings.enabled)
        assertEquals(LocalTime.of(21, 30), settings.reminderTime)
        assertEquals("Reading", settings.projectName)
        assertEquals(CheckInGate.REMIND, settings.gate)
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
        val local = CheckInState(
            enabled = true,
            records = mapOf(day2 to CheckInRecord(999L, "local.jpg")),
        )
        val localReward = RewardState(settings = RewardSettings(enabled = true))
        val plan = PersonalArchive.planCheckIn(local, localReward, sampleCheckIn()) { true }

        assertEquals(setOf(day1), plan.checkIns.keys)
        assertNull(plan.settings)
        assertNull(plan.rewardSettings)
        assertEquals(setOf(day1), plan.rewardImages.keys)
    }

    @Test
    fun `照片不在包里的记录跳过并计数`() {
        val plan = PersonalArchive.planCheckIn(CheckInState(), RewardState(), sampleCheckIn()) { name ->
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
        val old = BackupCheckInProject(
            reward = json.decodeFromString(
                BackupReward.serializer(),
                """{"enabled":true,"characterRef":"ref-character-1.jpg","styleRef":"ref-style-1.jpg","characterNote":"黑猫","styleNote":"水彩"}""",
            ),
        )
        val plan = PersonalArchive.planCheckIn(CheckInState(), RewardState(), old) { true }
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

        val evil = BackupCheckInProject(
            checkIns = listOf(BackupCheckIn(day3.toString(), 1L, "../../shared_prefs/x.xml")),
            reward = BackupReward(images = listOf(BackupRewardImage(day3.toString(), "r.jpg", "a=b"))),
        )
        val plan = PersonalArchive.planCheckIn(CheckInState(), RewardState(), evil) { true }
        assertTrue(plan.checkIns.isEmpty())
        assertTrue(plan.rewardImages.isEmpty())
        assertTrue(PersonalArchive.photoEntries(evil).none { it.second.contains("..") })
    }

    @Test
    fun `没用过的功能不产生设置`() {
        val plan = PersonalArchive.planCheckIn(CheckInState(), RewardState(), BackupCheckInProject()) { true }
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
        assertNull(file.checkIn)
    }

    @Test
    fun `归档带上照片并能原样读回`() {
        val dir = Files.createTempDirectory("personal").toFile()
        try {
            val checkIn = sampleCheckIn()
            val photo = File(dir, "2026-11-01-100.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val backup = BackupFile(
                exportedAt = 1L,
                memory = BackupMemory(entries = listOf(memory("a", "喜欢读书"))),
                checkIn = checkIn,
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
            assertEquals(checkIn, read?.checkIn)
        } finally {
            dir.deleteRecursively()
        }
    }
}
