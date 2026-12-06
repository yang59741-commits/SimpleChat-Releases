package com.simplechat.app.medication

import com.simplechat.app.data.PersonalArchive
import com.simplechat.app.zine.ZineDayStamp
import com.simplechat.app.zine.ZineIssue
import com.simplechat.app.zine.ZinePolaroid
import com.simplechat.app.zine.ZineStore
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MedicationRetentionTest {

    // ── 证明图 30 天自动替换为默认打卡占位图 ────────────────────

    @Test
    fun `expiredProofDays keeps recent 30 days and archives strictly older real photos`() {
        val today = LocalDate.of(2026, 12, 6)
        val records = mapOf(
            today to MedicationRecord(1L, "2026-12-06-1.jpg"),
            today.minusDays(30) to MedicationRecord(2L, "2026-11-06-2.jpg"),
            today.minusDays(31) to MedicationRecord(3L, "2026-11-05-3.jpg"),
            today.minusDays(45) to MedicationRecord(4L, "2026-10-22-4.jpg"),
            today.minusDays(60) to MedicationRecord(5L, MedicationRetention.DEFAULT_PILL_PLACEHOLDER),
        )

        val expired = MedicationRetention.expiredProofDays(records, today)
        assertEquals(
            listOf(today.minusDays(45), today.minusDays(31)),
            expired,
        )
        assertTrue(records.getValue(today.minusDays(60)).isPlaceholder)
        assertFalse(records.getValue(today).isPlaceholder)
    }

    // ── 年度奖励图清理（往年 1–9 月 + 里程碑永久豁免）─────────

    @Test
    fun `annual cleanup targets Jan to Sep of previous year and earlier years while keeping Oct to Dec buffer and current year`() {
        val today = LocalDate.of(2026, 1, 1)
        val images = mapOf(
            LocalDate.of(2024, 11, 20) to RewardImage("2024-11-20.jpg", "desk_lamp"),
            LocalDate.of(2025, 1, 1) to RewardImage("2025-01-01.jpg", "desk_lamp"),
            LocalDate.of(2025, 9, 30) to RewardImage("2025-09-30.jpg", "night_tea"),
            LocalDate.of(2025, 10, 1) to RewardImage("2025-10-01.jpg", "night_tea"),
            LocalDate.of(2025, 12, 31) to RewardImage("2025-12-31.jpg", "desk_lamp"),
            LocalDate.of(2026, 1, 1) to RewardImage("2026-01-01.jpg", "desk_lamp"),
        )
        val checkedIn = images.keys

        val plan = MedicationRetention.planAnnualRewardCleanup(
            images = images,
            downloadedDays = setOf(LocalDate.of(2025, 1, 1)),
            checkedInDays = checkedIn,
            today = today,
        )

        assertEquals(
            listOf(
                LocalDate.of(2024, 11, 20),
                LocalDate.of(2025, 1, 1),
                LocalDate.of(2025, 9, 30),
            ),
            plan.candidates,
        )
        assertEquals(listOf(LocalDate.of(2025, 1, 1)), plan.downloaded)
        assertEquals(
            listOf(LocalDate.of(2024, 11, 20), LocalDate.of(2025, 9, 30)),
            plan.undownloaded,
        )
        assertTrue(plan.needsWarning)
        assertFalse(plan.canAutoCleanSilently)
    }

    @Test
    fun `annual cleanup does not touch current year Jan to Sep before next calendar year`() {
        val today = LocalDate.of(2026, 12, 6)
        val images = mapOf(
            LocalDate.of(2026, 2, 14) to RewardImage("2026-02-14.jpg", "desk_lamp"),
            LocalDate.of(2026, 9, 30) to RewardImage("2026-09-30.jpg", "desk_lamp"),
        )
        val plan = MedicationRetention.planAnnualRewardCleanup(
            images = images,
            downloadedDays = images.keys,
            checkedInDays = images.keys,
            today = today,
        )
        assertFalse(plan.hasWork)
        assertFalse(plan.needsWarning)
        assertFalse(plan.canAutoCleanSilently)
    }

    @Test
    fun `milestone reward images are permanently exempt from annual cleanup`() {
        val today = LocalDate.of(2026, 1, 5)
        val milestone7 = LocalDate.of(2024, 6, 1)
        val milestone30 = LocalDate.of(2025, 3, 15)
        val milestone100 = LocalDate.of(2025, 7, 1)
        val normalDay = LocalDate.of(2025, 5, 10)
        val images = mapOf(
            milestone7 to RewardImage("2024-06-01.jpg", RewardScenes.milestone(7).key),
            milestone30 to RewardImage("2025-03-15.jpg", RewardScenes.milestone(30).key),
            milestone100 to RewardImage("2025-07-01.jpg", RewardScenes.milestone(100).key),
            normalDay to RewardImage("2025-05-10.jpg", "desk_lamp"),
        )

        val plan = MedicationRetention.planAnnualRewardCleanup(
            images = images,
            downloadedDays = setOf(normalDay), // 即使里程碑未下载，也不得触发警告或清理
            checkedInDays = images.keys,
            today = today,
        )

        assertEquals(listOf(normalDay), plan.candidates)
        assertEquals(listOf(milestone7, milestone30, milestone100), plan.exemptedMilestones)
        assertTrue(plan.canAutoCleanSilently)
        assertFalse(plan.needsWarning)
    }

    @Test
    fun `annual cleanup cleans silently only when every non-milestone candidate is downloaded`() {
        val today = LocalDate.of(2026, 2, 1)
        val d1 = LocalDate.of(2025, 3, 1)
        val d2 = LocalDate.of(2025, 8, 1)
        val images = mapOf(
            d1 to RewardImage("2025-03-01.jpg", "desk_lamp"),
            d2 to RewardImage("2025-08-01.jpg", "night_tea"),
        )

        val allSaved = MedicationRetention.planAnnualRewardCleanup(
            images = images,
            downloadedDays = setOf(d1, d2),
            checkedInDays = setOf(d1, d2),
            today = today,
        )
        assertTrue(allSaved.canAutoCleanSilently)
        assertFalse(allSaved.needsWarning)

        val oneMissing = MedicationRetention.planAnnualRewardCleanup(
            images = images,
            downloadedDays = setOf(d1),
            checkedInDays = setOf(d1, d2),
            today = today,
        )
        assertFalse(oneMissing.canAutoCleanSilently)
        assertTrue(oneMissing.needsWarning)
        assertEquals(listOf(d2), oneMissing.undownloaded)
    }

    @Test
    fun `expiredUnrevealedRewardDays selects only missed past days before currentDoseDay`() {
        val currentDoseDay = LocalDate.of(2026, 12, 6)
        val images = mapOf(
            LocalDate.of(2026, 12, 4) to RewardImage("missed.jpg", "desk_lamp"),
            LocalDate.of(2026, 12, 5) to RewardImage("checked.jpg", "desk_lamp"),
            LocalDate.of(2026, 12, 6) to RewardImage("tonight_prefetch.jpg", "desk_lamp"),
        )
        val expired = MedicationRetention.expiredUnrevealedRewardDays(
            images = images,
            checkedInDays = setOf(LocalDate.of(2026, 12, 5)),
            currentDoseDay = currentDoseDay,
        )
        assertEquals(listOf(LocalDate.of(2026, 12, 4)), expired)
    }

    // ── 备份与恢复兼容：占位图不报缺失 + downloadedDays 往返 ───

    @Test
    fun `PersonalArchive exports and restores placeholder check-ins and downloadedDays without missing files`() {
        val archivedDay = LocalDate.of(2026, 1, 10)
        val recentDay = LocalDate.of(2026, 12, 5)
        val medState = MedicationState(
            enabled = true,
            records = mapOf(
                archivedDay to MedicationRecord(1_000L, MedicationRetention.DEFAULT_PILL_PLACEHOLDER),
                recentDay to MedicationRecord(2_000L, "2026-12-05-2000.jpg"),
            ),
        )
        val rewardState = RewardState(
            settings = RewardSettings(enabled = true),
            images = mapOf(
                archivedDay to RewardImage("2026-01-10-1000.jpg", "desk_lamp"),
                recentDay to RewardImage("2026-12-05-2000.jpg", "night_tea"),
            ),
            downloadedDays = setOf(archivedDay),
        )

        val backup = PersonalArchive.medicationOf(medState, rewardState)
        assertEquals(listOf("2026-01-10"), backup.reward.downloadedDays)

        val entries = PersonalArchive.photoEntries(backup).map { it.first }
        assertFalse(
            "Placeholder check-in must not expect a file entry in archive",
            entries.any { it.contains(MedicationRetention.DEFAULT_PILL_PLACEHOLDER) },
        )
        assertTrue(entries.contains(PersonalArchive.PHOTO_DIR + "2026-12-05-2000.jpg"))

        val archiveFiles = entries.toSet()
        val plan = PersonalArchive.planMedication(
            local = MedicationState(),
            localReward = RewardState(),
            incoming = backup,
            hasEntry = { it in archiveFiles },
        )
        assertEquals(0, plan.missingFiles)
        assertEquals(setOf(archivedDay, recentDay), plan.checkIns.keys)
        assertTrue(plan.checkIns.getValue(archivedDay).isPlaceholder)
        assertEquals(listOf(PersonalArchive.PHOTO_DIR + "2026-12-05-2000.jpg" to "2026-12-05-2000.jpg"), plan.photoFiles)
        assertEquals(setOf(archivedDay), plan.rewardDownloadedDays)
    }

    // ── 周刊引用保护：删原图前自动归档到 zine/ ────────────────

    @Test
    fun `ZineStore preserveExternalImage copies referenced medication and reward files into zine dir`() {
        val tempRoot = Files.createTempDirectory("zine-preserve-test").toFile()
        try {
            val zineStore = ZineStore(tempRoot)
            val externalFileName = "2025-05-10-9999.jpg"
            val externalFile = File(tempRoot, externalFileName).apply {
                writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0xFF.toByte(), 0xD9.toByte()))
            }

            val issue = ZineIssue(
                id = "2025-W19",
                vol = 1,
                monthGroup = "2025年5月",
                weekStartIso = "2025-05-05",
                weekEndIso = "2025-05-11",
                dateRange = "05.05 – 05.11",
                postmarkPlace = "本地",
                postmarkDate = "2025.05.11",
                title = "五月手账",
                epigraph = "慢慢来",
                polaroids = listOf(
                    ZinePolaroid(day = "周六", date = "05.10", title = "打卡留念", imageFile = externalFileName),
                ),
                days = listOf(
                    ZineDayStamp(wd = "周六", date = "05.10", isoDate = "2025-05-10", done = true, rewardFile = externalFileName),
                ),
            )
            zineStore.saveIssue(issue)

            val preserved = zineStore.preserveExternalImage(externalFileName, externalFile)
            assertTrue(preserved)

            // 模拟原文件被清理删除
            assertTrue(externalFile.delete())

            val updated = zineStore.read().issues.single()
            val archivedPolaroid = updated.polaroids.single().imageFile!!
            val archivedStamp = updated.days.single().rewardFile!!
            assertEquals(archivedPolaroid, archivedStamp)
            assertTrue("Archived filename must satisfy ZineStore.isClipName", ZineStore.isClipName(archivedPolaroid))
            assertTrue("Archived image must exist inside zine/", File(zineStore.dir, archivedPolaroid).isFile)
            assertEquals(6L, File(zineStore.dir, archivedPolaroid).length())
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
