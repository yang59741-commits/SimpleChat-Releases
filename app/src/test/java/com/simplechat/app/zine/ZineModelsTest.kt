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
import com.simplechat.app.memory.ADVENTURE_MEMORY_TAG
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryState
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

abstract class ZineWeekFixture {
    protected val zone: ZoneId = ZoneId.of("Asia/Shanghai")
}

class ZineModelsTest : ZineWeekFixture() {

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
    fun adventureMessagesAndTaggedMemoriesStayOutOfDailyTopicsAndCounts() {
        val today = LocalDate.of(2026, 11, 29)
        val window = ZineCompiler.weekWindow(today, zone)
        val at = window.startEpochMs + 1_000
        val memories = MemoryState(entries = listOf(
            MemoryEntry("real", "周六去上海", updatedAt = at),
            MemoryEntry("fiction", "${ADVENTURE_MEMORY_TAG}去云端城堡", updatedAt = at + 86_400_000),
        ))
        val raw = ZineCompiler.collectWeekData(
            window = window,
            conversations = listOf(
                LinkedConversationRow("daily", "火车票", at),
                LinkedConversationRow("story", "云端列车", at, fictionalChat = true),
            ),
            messages = listOf(
                ZineMessageRow("m", "daily", "user", "周六去上海", null, at),
                ZineMessageRow("s", "story", "user", "去云端城堡", null, at),
                ZineMessageRow("a", "story", "assistant", "出发", DoubaoRealtimeProtocol.MODEL_LABEL, at),
            ),
            memoryState = memories,
            medicationState = MedicationState(), rewardState = RewardState(), placeName = "", zone = zone,
        )
        assertEquals(1, raw.totalTurns)
        assertEquals("daily", raw.topics.single().conversationId)
        assertTrue(raw.voiceSessions.isEmpty())
        assertEquals(1, raw.newMemoryCount)
        assertEquals("real", raw.memories.single().id)
        val draft = ZineCompiler.draftProgress(today, emptyList(), memories, MedicationState(), zone = zone)
        assertEquals(1, draft.weekNewMemories)
        assertTrue(draft.days.first().hasMemory)
        assertFalse(draft.days[1].hasMemory)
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
