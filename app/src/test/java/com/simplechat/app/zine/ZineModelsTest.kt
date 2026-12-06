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
import com.simplechat.app.ui.chat.AlieSticker
import com.simplechat.app.ui.chat.AlieStickers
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
        val preview = ZineIssue(window.id, 1, "", "", "", "", "", "", "", "")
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

        val previousStickers = AlieStickers.customFlow.value
        AlieStickers.setCustomStickers(
            listOf(
                AlieSticker(id = "custom_hug", label = "抱抱", englishLabel = "hug", customFile = "custom_hug.png"),
            ),
        )
        try {
            val llmJson = """
                {
                  "title": "冬夜台灯与慢下来的一周",
                  "epigraph": "把忙碌轻轻收进折页里，留一点暖光给下周。",
                  "moods": ["#暖灯", "冬日漫步"],
                  "letter_action": "合上笔记本，推开一点窗缝：",
                  "letter_paragraphs": ["这周辛苦啦。", "下周继续慢慢走。"],
                  "letter_sticker": "custom_hug",
                  "cover_caption": "冬夜台灯与热可可",
                  "cover_prompt": "Warm crayon winter desk lamp illustration"
                }
            """.trimIndent()

            val issue = ZineCompiler.assembleIssue(raw, vol = 3, llmJsonRaw = llmJson, assistantName = "Fu", coverFile = "cover-1.jpg")
            assertEquals("冬夜台灯与慢下来的一周", issue.title)
            assertEquals(listOf("暖灯", "冬日漫步"), issue.moods)
            assertEquals("custom_hug", issue.letter.stickerId)
            assertEquals("cover-1.jpg", issue.coverFile)
            assertTrue(issue.sealed)
            assertFalse(issue.capsuleSealed)

            AlieStickers.setCustomStickers(emptyList())
            val offline = ZineCompiler.assembleIssue(raw, vol = 4, llmJsonRaw = null, assistantName = "Fu", coverFile = null)
            assertTrue(offline.title.isNotBlank())
            assertTrue(offline.letter.paragraphs.isNotEmpty())
            assertEquals("", offline.letter.stickerId)
            assertEquals(4, offline.vol)
        } finally {
            AlieStickers.setCustomStickers(previousStickers)
        }
    }

    @Test
    fun weeklyStampRotations_areStablePerWeekAndCoverTheCircle() {
        val monday = LocalDate.of(2026, 11, 30)
        val rotations = weeklyStampRotations(monday)
        assertEquals(rotations, weeklyStampRotations(monday))
        assertFalse(rotations == weeklyStampRotations(monday.plusWeeks(1)))
        assertEquals((0..6).toList(), rotations.map { (it / (360f / 7)).toInt() }.sorted())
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
    fun draftProgress_stampsDaysWithChatMemoryOrMedicationAndRespectsMemoryToggle() {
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
        assertEquals(4, progress.stampedCount)
        assertEquals(1, progress.weekChatTurns)
        assertEquals(1, progress.weekNewMemories)
        assertEquals(1, progress.weekMedDone)

        assertTrue(progress.days[0].stamped && progress.days[0].hasChat)
        assertTrue(progress.days[1].stamped && progress.days[1].hasChat)
        assertTrue(progress.days[2].stamped && progress.days[2].hasMemory && !progress.days[2].hasChat)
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
        assertEquals(3, disabledMemory.stampedCount)
        assertEquals(0, disabledMemory.weekNewMemories)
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
        assertTrue(ZineCompiler.buildUserPrompt(raw, "Fu", "").contains("\"category\":\"general\""))

        val issue = ZineCompiler.assembleIssue(raw, vol = 1, llmJsonRaw = null, assistantName = "Fu", coverFile = null)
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
}
