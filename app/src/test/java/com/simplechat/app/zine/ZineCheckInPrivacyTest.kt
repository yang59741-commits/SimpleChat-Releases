package com.simplechat.app.zine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ZineCheckInPrivacyTest {
    private val day = ZineDayStamp("周五", "12.11", done = true, photoFile = "proof.jpg", rewardFile = "reward.jpg")
    private val clip = ClippedZinePolaroid(
        weekId = "2026-W50", day = "周五", date = "12.11", title = "山海", imageFile = "clip-2026-W50-234.jpg",
    )
    private val issue = ZineIssue(
        "2026-W50", 1, "", "2026-12-07", "2026-12-13", "", "", "", "每日私密打卡", "私密打卡提醒",
        days = listOf(day), coverFile = day.photoFile, coverLockedByUser = true,
        stats = ZineStats(medDone = 1), medSummary = ZineMedSummary(done = 1, headline = "私密打卡记录"),
        letter = ZineLetter(stickerId = "alie_happy", paragraphs = listOf("这周 7 天私密打卡印章全部集齐了。")),
        polaroids = listOf(
            ZinePolaroid("周五", "12.11", "留念", imageFile = day.photoFile, isReward = false),
            ZinePolaroid("周五", "12.11", "奖励", imageFile = day.rewardFile),
            clip.toPolaroid(),
        ),
    )

    @Test fun protectsLockedProofWithoutHidingCheckInsArtworkOrChangingTheOriginal() {
        val shown = issue.checkInCopy(listOf(clip))
        assertNull(shown.coverFile)
        assertNull(shown.days.single().photoFile)
        assertEquals(day.rewardFile, shown.days.single().rewardFile)
        assertEquals(listOf(day.rewardFile, clip.imageFile), shown.polaroids.map { it.imageFile })
        assertEquals(issue.stats, shown.stats)
        assertEquals("每日打卡", shown.title)
        assertEquals("打卡提醒", shown.epigraph)
        assertEquals("打卡记录", shown.medSummary.headline)
        assertFalse(shown.letter.paragraphs.single().contains("私密打卡"))
        assertEquals("alie_happy", shown.letter.stickerId)
        assertEquals("proof.jpg", issue.coverFile)
        assertEquals("proof.jpg", issue.days.single().photoFile)
        assertEquals("每日私密打卡", issue.title)
    }

    @Test fun archivedCoverAndPolaroidCanHaveDifferentNamesForTheSameProof() {
        val archived = day.copy(photoFile = "clip-2026-W50-1.jpg")
        val old = issue.copy(
            coverFile = "cover-2026-W50-2.jpg", days = listOf(archived),
            polaroids = listOf(issue.polaroids.first().copy(imageFile = archived.photoFile), clip.toPolaroid()),
        )
        assertNull(old.checkInCover())
        val shown = old.checkInCopy(listOf(clip))
        assertNull(shown.coverFile)
        assertEquals(listOf(clip.toPolaroid()), shown.polaroids)
        assertNull(old.copy(days = listOf(day.copy(photoFile = null))).checkInCover())
    }

    @Test fun keepsUnrelatedCoverAndRecognizedRewardButNeverFallsBackToAnUnmarkedImage() {
        for (cover in listOf("cover-2026-W50-3.jpg", day.rewardFile, clip.imageFile)) {
            assertEquals(cover, issue.copy(coverFile = cover).checkInCopy(listOf(clip)).coverFile)
        }
        assertNull(issue.copy(coverFile = "old-proof.jpg").checkInCover())
        assertEquals("check-in reminders", "Private check-in reminders".checkInText())
        assertEquals("海边的一天", "海边的一天".checkInText())
    }

    @Test fun recognizesArtworkCoverConsistentlyAndClearsMagazineWhenCoverRedacted() {
        val archivedDay = day.copy(photoFile = "clip-2026-W50-1.jpg")
        val selfReportedDay = day.copy(photoFile = null)
        val artworkCover = issue.copy(
            coverFile = "cover-2026-W50-9.jpg",
            magazineCoverFile = "cover-2026-W50-10.jpg",
            magazineCoverIsFull = true,
            coverIsArtwork = true,
            days = listOf(archivedDay, selfReportedDay),
        )
        assertEquals("cover-2026-W50-9.jpg", artworkCover.checkInCover())
        assertEquals(artworkCover.magazineSource(), artworkCover.checkInCover())
        val copiedArtwork = artworkCover.checkInCopy(listOf(clip))
        assertEquals("cover-2026-W50-9.jpg", copiedArtwork.coverFile)
        assertEquals("cover-2026-W50-10.jpg", copiedArtwork.magazineCoverFile)
        assertEquals(true, copiedArtwork.magazineCoverIsFull)

        val proofWithMagazine = issue.copy(
            coverFile = day.photoFile,
            magazineCoverFile = "cover-2026-W50-11.jpg",
            magazineCoverIsFull = true,
            coverIsArtwork = false,
        )
        val redacted = proofWithMagazine.checkInCopy(listOf(clip))
        assertNull(redacted.coverFile)
        assertNull(redacted.magazineCoverFile)
        assertFalse(redacted.magazineCoverIsFull)
    }

    @Test fun hidesPrivateCheckInLabelsInBothLanguages() {
        assertEquals("check-in", "private check-ins".checkInText())
        assertEquals("打卡", "签到照片".checkInText())
        assertEquals("check-in", "proof image".checkInText())
    }
}
