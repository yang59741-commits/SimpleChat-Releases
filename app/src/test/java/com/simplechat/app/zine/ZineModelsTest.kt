package com.simplechat.app.zine

import com.simplechat.app.db.LinkedConversationRow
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
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZineModelsTest {
    @Test
    fun averageUsesWholeClockAndOmitsOppositePairs() {
        assertEquals(0, ZineCompiler.circularMeanMinute(listOf(1430, 10)))
        assertEquals(300, ZineCompiler.circularMeanMinute(listOf(299, 301)))
        assertEquals(null, ZineCompiler.circularMeanMinute(listOf(0, 720)))
    }

    @Test
    fun editorialSourceAndFullCountSurvivePreviewLimit() {
        val window = ZineCompiler.weekWindow(LocalDate.of(2026, 12, 6), zone)
        val memories = List(12) { MemoryEntry(content = "entry $it", updatedAt = window.startEpochMs + it) }
        val raw = ZineCompiler.collectWeekData(
            window, emptyList(), emptyList(), MemoryState(enabled = true, entries = memories),
            MedicationState(), RewardState(), "local", zone,
        )
        val local = ZineCompiler.assembleIssue(raw, 1, "{}", "assistant", null)
        assertEquals(12, local.stats.newMemories)
        assertEquals(8, local.memories.size)
        assertEquals(ZineEditorialSource.LOCAL_FALLBACK, local.editorialSource)
        assertEquals(ZineEditorialSource.AI, ZineCompiler.assembleIssue(raw, 1, """{"title":"AI title"}""", "assistant", null).editorialSource)
        assertEquals(0, ZineEditorialInput(raw).withMemoryPermission(false).raw.newMemoryCount)
        val draft = local.copy(autoBound = true, pendingCloudRetry = true)
        val state = ZineState(settings = ZineSettings(allowBackgroundCloud = true), issues = listOf(draft))
        assertTrue(state.needsScheduledIssue(local.id))
        assertFalse(state.copy(settings = state.settings.copy(allowBackgroundCloud = false)).needsScheduledIssue(local.id))
        val finalized = draft.copy(firstBoundAt = draft.createdAt - 24L * 60 * 60 * 1000)
        assertFalse(state.copy(issues = listOf(finalized)).needsScheduledIssue(local.id))
        assertFalse(state.copy(issues = listOf(finalized.copy(autoBound = false))).needsScheduledIssue(local.id))
    }

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    @Test
    fun unreadableMemoryFallsBackToDisabledAndCancellationPropagates() = runBlocking {
        val fallback = readZineMemory { error("Cannot decrypt fixture") }
        assertFalse(fallback.enabled)
        assertTrue(fallback.entries.isEmpty())
        val cancelled = CancellationException("job stopped")
        val failure = runCatching { readZineMemory { throw cancelled } }.exceptionOrNull()
        assertTrue(failure === cancelled)
    }

    @Test
    fun existingSettingsRequireOptInBeforeScheduledCloudCalls() {
        val settings = Json.decodeFromString(ZineSettings.serializer(), """{"autoBind":true,"autoCover":true}""")
        assertFalse(settings.allowsCloud(scheduled = true))
        assertTrue(settings.allowsCloud(scheduled = false))
        assertTrue(settings.copy(allowBackgroundCloud = true).allowsCloud(scheduled = true))
    }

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
    fun disabledMemoryIsAbsentFromBothTheBookAndTheModelPrompt() {
        val window = ZineCompiler.weekWindow(LocalDate.of(2026, 12, 6), zone)
        val entry = MemoryEntry(content = "private fixture memory", updatedAt = window.startEpochMs)
        val raw = ZineCompiler.collectWeekData(
            window, emptyList(), emptyList(), MemoryState(enabled = false, entries = listOf(entry)),
            MedicationState(), RewardState(), "local", zone,
        )
        assertTrue(raw.memories.isEmpty())
        assertFalse(ZineCompiler.buildUserPrompt(raw, "assistant", "").contains(entry.content))
    }

    @Test
    fun protectedWeeklyPromptKeepsTotalsAndOmitsThePurposeAndTime() {
        val window = ZineCompiler.weekWindow(LocalDate.of(2026, 12, 6), zone)
        val raw = ZineCompiler.collectWeekData(
            window, emptyList(), emptyList(), MemoryState(), MedicationState(), RewardState(), "local", zone,
        ).copy(medSummary = ZineMedSummary(done = 3, total = 7, avgTime = "22:42"))
        val hidden = ZineCompiler.buildUserPrompt(raw, "assistant", "按时私密打卡", privateCheckIns = true)
        assertTrue(hidden.contains("\"checkins_done\":3"))
        assertTrue(hidden.contains("\"checkins_total\":7"))
        assertFalse(hidden.contains("22:42"))
        assertFalse(hidden.contains("med_"))
        assertFalse(hidden.contains("私密"))
        assertFalse(ZineCompiler.systemPrompt(true).contains("私密打卡"))
        assertTrue(ZineCompiler.systemPrompt(true).contains("每日打卡"))
        val normal = ZineCompiler.buildUserPrompt(raw, "assistant", "按时私密打卡")
        assertTrue(normal.contains("22:42"))
        assertTrue(normal.contains("按时私密打卡"))
        val issue = ZineCompiler.assembleIssue(raw, 1, null, "assistant", null).copy(coverPrompt = "A check-in photo")
        assertEquals(ZineCompiler.seasonalCoverPrompt(window.seasonAnimal), issue.redrawPrompt(true, true))
        assertEquals("A check-in photo", issue.redrawPrompt(true, false))
    }

    @Test
    fun revokingMemoryAfterEditorialClearsDerivedTextAndOldCoverPrompts() {
        val window = ZineCompiler.weekWindow(LocalDate.of(2026, 12, 6), zone)
        val memory = MemoryEntry(content = "private fixture memory", updatedAt = window.startEpochMs)
        val raw = ZineCompiler.collectWeekData(
            window, emptyList(), emptyList(), MemoryState(entries = listOf(memory)),
            MedicationState(), RewardState(), "local", zone,
        )
        val editorial = ZineEditorialInput(raw, """{"title":"private title","cover_prompt":"private illustration"}""")
        val old = ZineCompiler.assembleIssue(raw, 1, editorial.modelJson, "assistant", null)
        assertEquals("private illustration", old.redrawPrompt(true))
        assertEquals(ZineCompiler.seasonalCoverPrompt(window.seasonAnimal), old.redrawPrompt(false))

        val filtered = editorial.withMemoryPermission(false).withMemoryPermission(true)
        val issue = ZineCompiler.assembleIssue(filtered.raw, 1, filtered.modelJson, "assistant", null)
        assertTrue(issue.memories.isEmpty())
        assertFalse(issue.title.contains("private"))
        assertEquals(ZineCompiler.seasonalCoverPrompt(window.seasonAnimal), issue.coverPrompt)
    }

    @Test
    fun weekWindow_alignsMondayToSundayAndSeason() {
        val win = ZineCompiler.weekWindow(LocalDate.of(2026, 11, 27), zone) // Friday
        assertEquals(LocalDate.of(2026, 11, 23), win.start)
        assertEquals(LocalDate.of(2026, 11, 29), win.end)
        assertEquals("11.23 — 11.29", win.dateRange)
        assertEquals("2026 年 11 月", win.monthGroup)
        assertEquals(ZineSeasonAnimal.BEAR, win.seasonAnimal)
    }

    @Test
    fun collectWeekData_aggregatesAllFourDomains() {
        val anchor = LocalDate.of(2026, 11, 29)
        val win = ZineCompiler.weekWindow(anchor, zone)
        val monAt22 = win.start.atTime(22, 10).atZone(zone).toInstant().toEpochMilli()
        val tueAt22 = win.start.plusDays(1).atTime(22, 20).atZone(zone).toInstant().toEpochMilli()

        val convs = listOf(LinkedConversationRow("c1", "周末阅读笔记", monAt22))
        val msgs = listOf(
            ZineMessageRow("m1", "c1", "user", "今晚想聊聊这本小说", null, monAt22),
            ZineMessageRow("m2", "c1", "assistant", "好呀，说说最打动你的部分", "deepseek-chat", monAt22 + 5_000),
            ZineMessageRow("m3", "c1", "user", "我刚刚下班回家有点累", null, tueAt22),
            ZineMessageRow("m4", "c1", "assistant", "辛苦啦，先喝口热茶歇一会儿", DoubaoRealtimeProtocol.MODEL_LABEL, tueAt22 + 30_000),
        )
        val mems = MemoryState(
            entries = listOf(
                MemoryEntry(id = "mem1", topic = "晚间习惯", category = "preference", content = "睡前喜欢听雨声白噪音", updatedAt = monAt22, pinned = true),
            ),
        )
        val meds = MedicationState(
            enabled = true,
            records = mapOf(
                win.start to MedicationRecord(monAt22, "p1.jpg"),
                win.start.plusDays(1) to MedicationRecord(tueAt22, "p2.jpg"),
            ),
        )
        val rewards = RewardState(
            images = mapOf(
                win.start to RewardImage("r1.jpg", "rainy-window", WeatherNow(WeatherKind.RAIN, 11)),
                win.start.plusDays(1) to RewardImage("r2.jpg", "milestone-7", WeatherNow(WeatherKind.CLEAR, 9)),
            ),
        )

        val raw = ZineCompiler.collectWeekData(
            window = win,
            conversations = convs,
            messages = msgs,
            memoryState = mems,
            medicationState = meds,
            rewardState = rewards,
            placeName = "杭州",
            zone = zone,
        )

        assertEquals(2, raw.totalTurns)
        assertEquals(2, raw.medSummary.done)
        assertEquals("22:15", raw.medSummary.avgTime)
        assertEquals(1, raw.memories.size)
        assertEquals(1, raw.voiceSessions.size)
        assertTrue(raw.days[1].milestone)
        assertEquals("雨", raw.days[0].weather)
        assertEquals(2, raw.polaroids.size)
        assertTrue(raw.polaroids.first().milestone)
    }

    @Test
    fun assembleIssue_parsesLlmJsonAndFallsBackOffline() {
        val win = ZineCompiler.weekWindow(LocalDate.of(2026, 12, 2), zone)
        val raw = ZineCompiler.collectWeekData(
            window = win,
            conversations = emptyList(),
            messages = emptyList(),
            memoryState = MemoryState(),
            medicationState = MedicationState(),
            rewardState = RewardState(),
            placeName = "北京",
            zone = zone,
        )

        val llmJson = """
            {
              "title": "冬夜台灯与慢下来的一周",
              "epigraph": "把忙碌轻轻收进折页里，留一点暖光给下周。",
              "moods": ["#暖灯", "冬日漫步"],
              "letter_action": "合上笔记本，推开一点窗缝：",
              "letter_paragraphs": ["这周辛苦啦。", "下周继续慢慢走。"],
              "letter_sticker": "alie_hug",
              "cover_caption": "冬夜台灯与热可可",
              "cover_prompt": "Warm crayon winter desk lamp illustration",
              "magazine_design": {"style":"papercut","motif":"forest","palette":"sage"}
            }
        """.trimIndent()

        val issue = ZineCompiler.assembleIssue(raw, vol = 3, llmJsonRaw = llmJson, assistantName = "阿烈", coverFile = "cover-1.jpg")
        assertEquals("冬夜台灯与慢下来的一周", issue.title)
        assertEquals(listOf("暖灯", "冬日漫步"), issue.moods)
        assertEquals("alie_hug", issue.letter.stickerId)
        assertEquals("cover-1.jpg", issue.coverFile)
        assertEquals("papercut:sage:forest", issue.magazineDesign)
        assertTrue(ZineCompiler.systemPrompt(privateCheckIns = true, designMagazine = true).contains("magazine_design"))
        assertFalse(ZineCompiler.systemPrompt(privateCheckIns = false).contains("magazine_design"))
        assertTrue(issue.sealed)
        assertFalse(issue.capsuleSealed)

        val offline = ZineCompiler.assembleIssue(raw, vol = 4, llmJsonRaw = null, assistantName = "阿烈", coverFile = null)
        assertTrue(offline.title.isNotBlank())
        assertEquals(null, offline.magazineDesign)
        assertTrue(offline.letter.paragraphs.isNotEmpty())
        assertEquals(4, offline.vol)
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
    fun collectWeekData_filtersMemoriesByCreatedAtAndMatchesVoiceMemorySavedBySource() {
        val anchor = LocalDate.of(2026, 12, 6) // Sunday of 2026-11-30..2026-12-06
        val window = ZineCompiler.weekWindow(anchor, zone)
        val lastMonth = window.start.minusDays(40).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val tueAt20 = window.start.plusDays(1).atTime(20, 0).atZone(zone).toInstant().toEpochMilli()
        val thuAt21 = window.start.plusDays(3).atTime(21, 0).atZone(zone).toInstant().toEpochMilli()

        val staleGoalKeptThisWeek = MemoryEntry(
            id = "old-goal",
            topic = "旧目标",
            content = "去年立的目标，本周仅点击保留",
            category = "goal",
            createdAt = lastMonth,
            updatedAt = tueAt20,
        )
        val voiceCreatedThisWeek = MemoryEntry(
            id = "new-voice",
            topic = "晚间散步",
            content = "最近习惯晚饭后散步半小时",
            category = "",
            sourceConversationId = "conv-voice-2",
            sourceMessageId = "vm-2-u",
            createdAt = thuAt21 + 60_000L,
            updatedAt = thuAt21 + 60_000L,
            origin = "voice",
        )
        val legacyEntryWithoutCreatedAt = MemoryEntry(
            id = "legacy-mem",
            topic = "老条目",
            content = "兼容旧版无 createdAt 的条目",
            category = "profile",
            createdAt = 0L,
            updatedAt = tueAt20,
        )

        val convs = listOf(
            LinkedConversationRow("conv-voice-1", "周二语音闲聊", tueAt20),
            LinkedConversationRow("conv-voice-2", "周四散步聊天", thuAt21),
        )
        val msgs = listOf(
            // Longer voice session (no memory saved from this one) — would be idx == 0 after sorting by duration!
            ZineMessageRow("vm-1-u1", "conv-voice-1", "user", "今晚随便聊聊日常吧", null, tueAt20),
            ZineMessageRow("vm-1-a1", "conv-voice-1", "assistant", "好呀，今天过得怎么样", DoubaoRealtimeProtocol.MODEL_LABEL, tueAt20 + 60_000L),
            ZineMessageRow("vm-1-u2", "conv-voice-1", "user", "还不错就是有点困了", null, tueAt20 + 6 * 60_000L),
            ZineMessageRow("vm-1-a2", "conv-voice-1", "assistant", "那早点休息吧", DoubaoRealtimeProtocol.MODEL_LABEL, tueAt20 + 7 * 60_000L),
            // Shorter voice session that actually saved a memory
            ZineMessageRow("vm-2-u", "conv-voice-2", "user", "最近习惯晚饭后去公园散步半小时", null, thuAt21),
            ZineMessageRow("vm-2-a", "conv-voice-2", "assistant", "真好的习惯呀", DoubaoRealtimeProtocol.MODEL_LABEL, thuAt21 + 30_000L),
        )

        val memoryState = MemoryState(entries = listOf(staleGoalKeptThisWeek, voiceCreatedThisWeek, legacyEntryWithoutCreatedAt))
        val raw = ZineCompiler.collectWeekData(
            window = window,
            conversations = convs,
            messages = msgs,
            memoryState = memoryState,
            medicationState = MedicationState(),
            rewardState = RewardState(),
            placeName = "杭州",
            zone = zone,
        )

        // Stale goal refreshed via updatedAt must NOT be counted as a new memory this week!
        assertEquals(setOf("new-voice", "legacy-mem"), raw.memories.map { it.id }.toSet())
        // Blank category must NOT be silently coerced to "profile"; LLM prompt uses "general".
        assertEquals("", raw.memories.first { it.id == "new-voice" }.category)
        assertTrue(ZineCompiler.buildUserPrompt(raw, "阿烈", "").contains("\"category\":\"general\""))

        val issue = ZineCompiler.assembleIssue(raw, vol = 1, llmJsonRaw = null, assistantName = "阿烈", coverFile = null)
        assertEquals(2, issue.stats.newMemories)
        assertEquals(2, issue.voiceClips.size)
        // First clip is the longer Tuesday call (no saved memory); second is the Thursday call (saved memory)!
        assertEquals("周二语音闲聊", issue.voiceClips[0].title)
        assertFalse(issue.voiceClips[0].memorySaved)
        assertEquals("周四散步聊天", issue.voiceClips[1].title)
        assertTrue(issue.voiceClips[1].memorySaved)

        // draftProgress also filters by effectiveCreatedAt (excludes stale-keep entry)
        val progress = ZineCompiler.draftProgress(
            today = anchor,
            messages = msgs,
            memoryState = memoryState,
            medicationState = MedicationState(),
            zone = zone,
        )
        assertEquals(2, progress.weekNewMemories)
    }

    @Test
    fun voiceMemoryUsesItsSourceTurnBeforeItsSaveTimeWithinTheSameChat() {
        val window = ZineCompiler.weekWindow(LocalDate.of(2026, 12, 6), zone)
        val start = window.startEpochMs + 3_600_000L
        val second = start + 3_600_000L
        val model = DoubaoRealtimeProtocol.MODEL_LABEL
        val messages = listOf(
            ZineMessageRow("u1", "chat", "user", "first call", null, start),
            ZineMessageRow("other", "elsewhere", "assistant", "text", "text-model", start + 100),
            ZineMessageRow("a1", "chat", "assistant", "first reply", model, start + 1_000),
            ZineMessageRow("u2", "chat", "user", "second call", null, second),
            ZineMessageRow("a2", "chat", "assistant", "second reply", model, second + 1_000),
        )
        val entry = MemoryEntry(content = "fixture", sourceConversationId = "chat",
            sourceMessageId = "u1", origin = "voice", createdAt = second + 2_000)
        fun marked(memory: MemoryEntry) = ZineCompiler.collectWeekData(
            window, emptyList(), messages, MemoryState(entries = listOf(memory)),
            MedicationState(), RewardState(), "fixture", zone,
        ).voiceSessions.filter { it.memorySaved }.map { it.messageIds }

        assertEquals(listOf(setOf("u1", "a1")), marked(entry))
        assertEquals(listOf(setOf("u2", "a2")), marked(entry.copy(sourceMessageId = "")))
        assertTrue(marked(entry.copy(sourceMessageId = "", origin = "model_suggest")).isEmpty())
        assertTrue(marked(entry.copy(sourceMessageId = "u1", origin = "model_chat")).isEmpty())
        assertTrue(marked(entry.copy(sourceMessageId = "unrelated")).isEmpty())
        assertEquals(listOf(setOf("u1", "a1")), marked(entry.copy(origin = "")))
    }

    @Test
    fun stickerCodesAreSanitizedInTopicsVoiceAndStoredIssues() {
        val anchor = LocalDate.of(2026, 12, 6)
        val window = ZineCompiler.weekWindow(anchor, zone)
        val tueAt21 = window.start.plusDays(1).atTime(21, 0).atZone(zone).toInstant().toEpochMilli()

        val convs = listOf(
            LinkedConversationRow("c1", "晚间问候", tueAt21),
            LinkedConversationRow("c2", "纯表情打卡", tueAt21 + 1_000L),
        )
        val msgs = listOf(
            ZineMessageRow("m1", "c1", "user", "今晚散步回来觉得风好舒服 [[sticker:alie_happy]]", null, tueAt21),
            ZineMessageRow("m2", "c1", "user", "[[sticker:alie_sleepy]]", null, tueAt21 + 5_000L),
            ZineMessageRow("m3", "c2", "user", "[[sticker:alie_sleepy]]", null, tueAt21 + 10_000L),
        )
        val raw = ZineCompiler.collectWeekData(
            window = window,
            conversations = convs,
            messages = msgs,
            memoryState = MemoryState(),
            medicationState = MedicationState(),
            rewardState = RewardState(),
            placeName = "长沙市",
            zone = zone,
        )
        val c1 = raw.topics.first { it.conversationId == "c1" }
        assertEquals("今晚散步回来觉得风好舒服", c1.sampleUserQuote)
        assertFalse(c1.sampleUserQuote.contains("sticker"))

        val c2 = raw.topics.first { it.conversationId == "c2" }
        assertEquals("发送了「晚安」表情", c2.sampleUserQuote)
        assertFalse(c2.sampleUserQuote.contains("[[sticker"))

        // Legacy saved issue containing raw sticker code is cleaned on load / display
        val legacyIssue = ZineIssue(
            id = window.id,
            vol = 1,
            monthGroup = window.monthGroup,
            weekStartIso = window.start.toString(),
            weekEndIso = window.end.toString(),
            dateRange = window.dateRange,
            postmarkPlace = "长沙市",
            postmarkDate = window.postmarkDate,
            title = "这周聊着「晚间问候」的日子",
            epigraph = "晚安 [[sticker:alie_sleepy]]",
            topics = listOf(ZineTopic("晚间问候", 33, 100, "周二 12.01", "[[sticker:alie_sleepy]]")),
        )
        val cleaned = ZineCompiler.sanitizeIssueStickers(legacyIssue)
        assertEquals("晚安", cleaned.epigraph)
        assertEquals("发送了「晚安」表情", cleaned.topics.single().quote)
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

    @Test
    fun customAssistantNameFlowsIntoPromptVoiceClipsAndFallbackLetter() {
        val anchor = LocalDate.of(2026, 12, 6)
        val window = ZineCompiler.weekWindow(anchor, zone)
        val wedAt20 = window.start.plusDays(2).atTime(20, 0).atZone(zone).toInstant().toEpochMilli()

        val raw = ZineCompiler.collectWeekData(
            window = window,
            conversations = listOf(LinkedConversationRow("conv-v1", "晚间语音散步", wedAt20)),
            messages = listOf(
                ZineMessageRow("v-u1", "conv-v1", "user", "今晚风挺舒服的", null, wedAt20),
                ZineMessageRow("v-a1", "conv-v1", "assistant", "记得多穿件外套", DoubaoRealtimeProtocol.MODEL_LABEL, wedAt20 + 60_000L),
            ),
            memoryState = MemoryState(),
            medicationState = MedicationState(),
            rewardState = RewardState(),
            placeName = "杭州",
            zone = zone,
        )

        val customName = "小狼"
        val userPrompt = ZineCompiler.buildUserPrompt(raw, assistantName = customName, personaHint = "")
        assertTrue(userPrompt.contains("\"assistant_name\":\"$customName\""))
        assertFalse(userPrompt.contains("阿烈"))

        val issue = ZineCompiler.assembleIssue(
            raw = raw,
            vol = 2,
            llmJsonRaw = null,
            assistantName = customName,
            coverFile = null,
        )
        assertEquals(1, issue.voiceClips.size)
        val lines = issue.voiceClips.single().lines
        assertTrue(lines.any { it.startsWith("$customName：") })
        assertFalse(lines.any { it.startsWith("TA：") || it.contains("阿烈") })
        assertTrue(issue.letter.paragraphs.any { it.contains(customName) })
        assertFalse(issue.letter.paragraphs.any { it.contains("阿烈") })
    }
}
