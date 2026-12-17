package com.simplechat.app.zine

import com.simplechat.app.data.BackupZine
import com.simplechat.app.data.PersonalArchive
import java.util.Locale
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ZinePosterPrivacyTest {
    @Test fun stampsAndPhotosFitTheirSectionAndTallPostersKeepTheFooter() {
        val stripBottom = 24 + 38 + 132
        val stampBottom = stripBottom + 16 + 104
        assertFalse(stampBottom + 16 > ZinePosterRenderer.stampSectionHeight(false))
        assertFalse(stampBottom + 18 + 178 + 16 > ZinePosterRenderer.stampSectionHeight(true))
        assertEquals(2f, ZinePosterRenderer.outputScale(2400f, 2f), 0f)
        assertEquals(12_000f, 9000f * ZinePosterRenderer.outputScale(9000f, 2f), .01f)
    }

    private val detail = "private fixture"
    private val issue = ZineIssue(
        id = "2026-W49", vol = 3, monthGroup = detail, weekStartIso = "2026-11-30",
        weekEndIso = "2026-12-06", dateRange = detail, postmarkPlace = detail, postmarkDate = detail,
        title = detail, epigraph = detail, coverFile = "checkin-photo.jpg", coverCaption = detail,
        moods = listOf(detail), stats = ZineStats(turns = 7, medDone = 1),
        days = listOf(ZineDayStamp(detail, detail, done = true, time = "23:48", photoFile = "checkin-photo.jpg")),
        polaroids = listOf(ZinePolaroid(detail, detail, detail, imageFile = "checkin-photo.jpg")),
        topics = listOf(ZineTopic(detail, 1, 100, quote = detail)),
        memories = listOf(ZineMemoryItem("m", "profile", detail, detail)),
        voiceClips = listOf(ZineVoiceClip("v", detail, "23:48", "2m", detail)),
        letter = ZineLetter(action = detail, paragraphs = listOf(detail)),
    )

    @Test fun redactionKeepsTheWeekAndTotalsWithoutPassingPrivateTextOrPhotosToTheCanvas() {
        val public = ZinePosterRenderer.redactedIssue(issue, "Weekly journal", "One stamp per day", Locale.US)
        val serialized = Json.encodeToString(public)
        assertFalse(serialized.contains(detail))
        assertFalse(serialized.contains("23:48"))
        assertFalse(serialized.contains("checkin-photo.jpg"))
        assertEquals("11.30 — 12.06", public.dateRange)
        assertEquals(issue.stats, public.stats)
        assertEquals("Mon", public.days.single().wd)
        assertEquals(true, public.days.single().done)
        assertEquals(listOf("One stamp per day"), public.letter.paragraphs)
        assertEquals("checkin-photo.jpg", issue.coverFile)
    }

    @Test fun archiveCopiesOnlyFilesMatchingTheirRecordedAssetRole() {
        val cover = "cover-2026-W49-100.jpg"
        val paw = "custom-paw-200.png"
        val season = "custom-stamp-dog-300.png"
        fun entries(stamp: String, seasonStamp: String, art: String) = PersonalArchive.zineEntries(
            BackupZine(
                settings = ZineSettings(
                    customPawFile = stamp,
                    customSeasonStamps = mapOf("dog" to seasonStamp),
                ),
                issues = listOf(issue.copy(coverFile = art)),
            ),
        ).map { it.second }
        assertEquals(listOf(paw, season, cover), entries(paw, season, cover))
        assertEquals(emptyList<String>(), entries(cover, cover, paw))
    }
}
