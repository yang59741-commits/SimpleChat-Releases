package com.simplechat.app.zine

import com.simplechat.app.db.ZineMessageRow
import com.simplechat.app.media.DoubaoRealtimeProtocol
import com.simplechat.app.medication.MedicationRecord
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardImage
import com.simplechat.app.medication.RewardState
import com.simplechat.app.medication.WeatherKind
import com.simplechat.app.medication.WeatherNow
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryState
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZineScheduleAndProgressTest : ZineWeekFixture() {

    @Test
    fun lateSundayJobFinalizesItsOwnPreviewOnlyOnceAcrossRestart() {
        val sunday = LocalDate.of(2026, 12, 6)
        val due = sunday.atTime(21, 0).atZone(zone)
        val monday = due.plusHours(4)
        assertEquals(sunday, ZineScheduler.dueSunday(sunday.toString(), due.toInstant().toEpochMilli(), monday))
        val window = ZineCompiler.weekWindow(sunday)
        val preview = ZineIssue(window.id, 1, "", "", "", "", "", "", "", "", createdAt = System.currentTimeMillis())
        assertTrue(ZineState(issues = listOf(preview)).needsScheduledIssue(window.id))
        val formal = preview.copy(autoBound = true)
        val encoded = Json.encodeToString(ZineIssue.serializer(), formal)
        val restored = Json.decodeFromString(ZineIssue.serializer(), encoded)
        assertFalse(ZineState(issues = listOf(restored)).needsScheduledIssue(window.id))
        assertTrue(ZineState(issues = listOf(restored)).needsScheduledIssue(ZineCompiler.weekWindow(monday.toLocalDate()).id))
    }

    @Test
    fun weeklyStampRotations_areStablePerWeekAndStayUpright() {
        val monday = LocalDate.of(2026, 11, 30)
        val rotations = weeklyStampRotations(monday)
        assertEquals(rotations, weeklyStampRotations(monday))
        assertFalse(rotations == weeklyStampRotations(monday.plusWeeks(1)))
        assertTrue(rotations.all { it in -15f..15f })
        assertEquals((0..6).toList(), rotations.map { ((it + 15f) / (30f / 7f)).toInt() }.sorted())
    }

    @Test
    fun stampsAndScheduler_pickExpectedSeasonalValues() {
        assertEquals(ZineSeasonAnimal.DOG, ZineStamps.pickAnimal(ZineStampMode.SEASON, ZineSeasonAnimal.DOG, 2))
        assertEquals(ZineSeasonAnimal.WOLF, ZineStamps.pickAnimal(ZineStampMode.SEASON, ZineSeasonAnimal.DOG, 2, ZineSeasonAnimal.WOLF))
        assertTrue(ZineStamps.isBrightTone(ZineStampTone.AUTO, isDark = true))
        assertFalse(ZineStamps.isBrightTone(ZineStampTone.VINTAGE, isDark = true))

        // Wednesday -> next Sunday 21:00
        val wed = ZonedDateTime.of(2026, 12, 2, 10, 0, 0, 0, zone)
        val next = ZineScheduler.nextSundayTrigger(wed, LocalTime.of(21, 0))
        assertEquals(LocalDate.of(2026, 12, 6), next.toLocalDate())
        assertEquals(LocalTime.of(21, 0), next.toLocalTime())

        // Sunday 21:05 -> next week's Sunday 21:00
        val sunLate = ZonedDateTime.of(2026, 12, 6, 21, 5, 0, 0, zone)
        val nextWeek = ZineScheduler.nextSundayTrigger(sunLate, LocalTime.of(21, 0))
        assertEquals(LocalDate.of(2026, 12, 13), nextWeek.toLocalDate())
    }

    @Test
    fun draftProgress_stampsOnlyCheckInDaysAndTracksChatAndMemoryActivity() {
        val thursday = LocalDate.of(2026, 12, 3)
        val win = ZineCompiler.weekWindow(thursday, zone)
        val mon = win.start // 2026-11-30
        val tue = mon.plusDays(1) // 2026-12-01
        val wed = mon.plusDays(2) // 2026-12-02
        val thu = mon.plusDays(3) // 2026-12-03 (today)
        val fri = mon.plusDays(4) // 2026-12-04 (future)
        val prevSun = mon.minusDays(1)

        fun ts(day: LocalDate, hour: Int = 10): Long =
            day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

        val msgs = listOf(
            ZineMessageRow("m0", "c0", "user", "last week", null, ts(prevSun, 22)),
            ZineMessageRow("m1", "c1", "user", "周一早安", null, ts(mon, 9)),
            ZineMessageRow("m2", "c1", "assistant", "早安呀", "deepseek-chat", ts(mon, 9) + 3_000),
            ZineMessageRow("m3", "c2", "assistant", "语音通话片段", DoubaoRealtimeProtocol.MODEL_LABEL, ts(tue, 21)),
            // Assistant-only non-voice rollover on Friday should not stamp Friday
            ZineMessageRow("m4", "c1", "assistant", "rollover", "deepseek-chat", ts(fri, 0)),
        )
        val mems = MemoryState(
            enabled = true,
            entries = listOf(
                MemoryEntry(id = "mem-prev", content = "上周记忆", updatedAt = ts(prevSun, 20)),
                MemoryEntry(id = "mem-wed", content = "周三新记忆", updatedAt = ts(wed, 14)),
            ),
        )
        val meds = MedicationState(
            enabled = true,
            records = mapOf(
                prevSun to MedicationRecord(ts(prevSun, 22), "old.jpg"),
                thu to MedicationRecord(ts(thu, 21), "thu.jpg"),
            ),
        )
        val rewards = RewardState(
            images = mapOf(
                thu to RewardImage("r-thu.jpg", "milestone-7", WeatherNow(WeatherKind.CLEAR, 8)),
            ),
        )

        val progress = ZineCompiler.draftProgress(
            today = thursday,
            messages = msgs,
            memoryState = mems,
            medicationState = meds,
            rewardState = rewards,
            zone = zone,
        )

        assertEquals(7, progress.days.size)
        assertEquals(1, progress.stampedCount)
        assertEquals(1, progress.weekChatTurns)
        assertEquals(1, progress.weekNewMemories)
        assertEquals(1, progress.weekMedDone)

        assertTrue(!progress.days[0].stamped && progress.days[0].hasChat)
        assertTrue(!progress.days[1].stamped && progress.days[1].hasChat)
        assertTrue(!progress.days[2].stamped && progress.days[2].hasMemory && !progress.days[2].hasChat)
        assertTrue(progress.days[3].stamped && progress.days[3].hasMed && progress.days[3].milestone && progress.days[3].isToday)
        assertFalse(progress.days[4].stamped)
        assertTrue(progress.days[4].isFuture)
        assertFalse(progress.days[5].stamped)
        assertFalse(progress.days[6].stamped)

        val disabledMemory = ZineCompiler.draftProgress(
            today = thursday,
            messages = msgs,
            memoryState = mems.copy(enabled = false),
            medicationState = meds,
            rewardState = rewards,
            zone = zone,
        )
        assertEquals(1, disabledMemory.stampedCount)
        assertEquals(0, disabledMemory.weekNewMemories)
        assertFalse(disabledMemory.days[2].hasMemory)
        assertFalse(disabledMemory.days[2].stamped)
    }

    @Test
    fun draftProgress_includesRecordedActivityOnlyWhenItsLocalDayArrives() {
        val thursday = LocalDate.of(2026, 12, 3)
        val friday = thursday.plusDays(1)
        val midnight = friday.atStartOfDay(zone).toInstant().toEpochMilli()
        val messages = listOf(ZineMessageRow("m", "c", "user", "hello", null, midnight))
        val memories = MemoryState(entries = listOf(MemoryEntry(id = "e", content = "note", updatedAt = midnight)))
        val medication = MedicationState(records = mapOf(friday to MedicationRecord(midnight, "fri.jpg")))

        fun progress(date: LocalDate) = ZineCompiler.draftProgress(date, messages, memories, medication, zone = zone)

        val before = progress(thursday)
        assertTrue(before.days[4].isFuture)
        assertEquals(0, before.stampedCount)
        assertEquals(0, before.weekChatTurns)
        assertEquals(0, before.weekNewMemories)
        assertEquals(0, before.weekMedDone)

        val after = progress(friday)
        assertTrue(after.days[4].isToday)
        assertEquals(1, after.stampedCount)
        assertEquals(1, after.weekChatTurns)
        assertEquals(1, after.weekNewMemories)
        assertEquals(1, after.weekMedDone)
    }

    @Test
    fun anytimeCheckInKeepsSundayOpenAfterTheMorningReminder() {
        val sunday = LocalDate.of(2026, 12, 6)
        val settings = ZineSettings(autoBind = true, waitForMedication = true)
        val medication = MedicationState(
            enabled = true,
            anytime = true,
            reminderTime = LocalTime.of(9, 0),
            graceHours = 1,
        )
        val plan = ZineScheduler.nextBindPlan(sunday.atTime(21, 0).atZone(zone), settings, medication)
        assertTrue(plan.waitingForMedication)
        assertEquals(sunday, plan.sunday)
        assertEquals(sunday.plusDays(1).atTime(8, 0).atZone(zone), plan.triggerAt)
    }

    @Test
    fun waitForMedicationDefersSundayAutoBindAndSyncsFullAttendanceIntoBoundIssue() {
        // Existing settings JSON without waitForMedication defaults to true while keeping allowBackgroundCloud=false
        val legacySettings = Json.decodeFromString(ZineSettings.serializer(), """{"autoBind":true,"deliveryTime":"21:00"}""")
        assertTrue(legacySettings.waitForMedication)
        assertFalse(legacySettings.allowBackgroundCloud)

        val sunday = LocalDate.of(2026, 12, 6)
        val sunday21 = ZonedDateTime.of(2026, 12, 6, 21, 0, 0, 0, zone)
        val medState = MedicationState(
            enabled = true,
            anytime = false,
            reminderTime = LocalTime.of(22, 12),
            graceHours = 12,
        )
        val plan = ZineScheduler.nextBindPlan(sunday21, legacySettings, medState)
        assertEquals(sunday, plan.sunday)
        assertTrue(plan.waitingForMedication)
        // The 03:00 cutoff shortens the 12-hour window. Overnight delivery waits until 08:00.
        assertEquals(ZonedDateTime.of(2026, 12, 7, 8, 0, 0, 0, zone), plan.triggerAt)

        // Short grace window closing at 00:12 Monday clamps overnight fallback to Monday 08:00
        val shortGracePlan = ZineScheduler.nextBindPlan(sunday21, legacySettings, medState.copy(graceHours = 2))
        assertEquals(ZonedDateTime.of(2026, 12, 7, 8, 0, 0, 0, zone), shortGracePlan.triggerAt)

        val sameDayPlan = ZineScheduler.nextBindPlan(sunday21, legacySettings, medState.copy(graceHours = 1))
        assertEquals(sunday.atTime(23, 12).atZone(zone), sameDayPlan.triggerAt)

        // Once this week is already auto-bound, nextBindPlan schedules next week's Sunday
        val window = ZineCompiler.weekWindow(sunday, zone)
        val nextPlan = ZineScheduler.nextBindPlan(sunday21, legacySettings, medState, alreadyAutoBoundWeekIds = setOf(window.id))
        assertEquals(sunday.plusWeeks(1), nextPlan.sunday)

        // Monday morning fixed schedule when waitForMedication is disabled
        val monMorningSettings = legacySettings.copy(waitForMedication = false, deliveryTime = ZineSettings.DELIVERY_MONDAY_MORNING)
        val monPlan = ZineScheduler.nextBindPlan(sunday21, monMorningSettings, medState)
        assertEquals(sunday, monPlan.sunday)
        assertFalse(monPlan.waitingForMedication)
        assertEquals(ZonedDateTime.of(2026, 12, 7, 8, 0, 0, 0, zone), monPlan.triggerAt)

        // Syncing Sunday's late check-in into an already-bound 6/7 fallback issue upgrades it to 7/7 full attendance
        val monToSat = (0..5).associate { offset ->
            val day = window.start.plusDays(offset.toLong())
            day to MedicationRecord(day.atTime(22, 12).atZone(zone).toInstant().toEpochMilli(), "p$offset.jpg")
        }
        val rawBefore = ZineCompiler.collectWeekData(
            window = window,
            conversations = emptyList(),
            messages = listOf(ZineMessageRow("u1", "c1", "user", "你好呀", null, window.startEpochMs + 1_000L)),
            memoryState = MemoryState(),
            medicationState = medState.copy(records = monToSat),
            rewardState = RewardState(),
            placeName = "长沙市",
            zone = zone,
        )
        val boundSix = ZineCompiler.assembleIssue(rawBefore, vol = 1, llmJsonRaw = null, assistantName = "戍孝", coverFile = "cover-2026-W49-1.jpg")
            .copy(sealed = false, capsuleSealed = true, autoBound = true)
        assertEquals(6, boundSix.stats.medDone)
        assertFalse(boundSix.medSummary.full)
        assertTrue(boundSix.moods.contains("认真打卡"))

        val fullWeekRecords = monToSat + (sunday to MedicationRecord(sunday.atTime(22, 14).atZone(zone).toInstant().toEpochMilli(), "p6.jpg"))
        val synced = ZineCompiler.syncIssueWithMedication(
            issue = boundSix,
            medicationState = medState.copy(records = fullWeekRecords),
            rewardState = RewardState(images = mapOf(sunday to RewardImage("r6.jpg", "warm-lamp", WeatherNow(WeatherKind.CLEAR, 17)))),
            zone = zone,
        )
        assertEquals(7, synced.stats.medDone)
        assertTrue(synced.medSummary.full)
        assertTrue(synced.days[6].done)
        assertEquals("22:14", synced.days[6].time)
        assertTrue(synced.moods.contains("七日满勤"))
        assertFalse(synced.moods.contains("认真打卡"))
        assertTrue(synced.epigraph.contains("盖下 7 枚印章"))
        assertTrue(synced.letter.paragraphs.any { it.contains("7 天打卡印章全部集齐") })
        assertEquals("cover-2026-W49-1.jpg", synced.coverFile)
        assertFalse(synced.sealed)
        assertTrue(synced.capsuleSealed)
        assertTrue(synced.autoBound)
    }
}
