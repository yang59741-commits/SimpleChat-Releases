package com.simplechat.app.zine

import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardState
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteState
import com.simplechat.app.notes.StickyNoteStatus
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZineStickyBoardDataTest {
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private fun epoch(day: LocalDate, hour: Int = 10, minute: Int = 0): Long =
        day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun collectStickyBoardSnapshot_onlyCompletedInWeekRetainMetadata() {
        val window = ZineCompiler.weekWindow(LocalDate.of(2026, 12, 6), zone) // 2026-11-30 .. 2026-12-06
        val prevWeek = window.start.minusDays(5)
        val mon = window.start
        val wed = window.start.plusDays(2)
        val fri = window.start.plusDays(4)

        val notes = listOf(
            StickyNote(
                id = "created-in-week",
                content = "整理书桌与抽屉",
                status = StickyNoteStatus.DONE,
                colorIndex = -1,
                tiltSeed = 19,
                createdAt = epoch(mon, 9),
                updatedAt = epoch(mon, 9),
            ),
            StickyNote(
                id = "updated-done-in-week",
                content = "寄出冬日明信片",
                status = StickyNoteStatus.DONE,
                locked = true,
                colorIndex = 5,
                createdAt = epoch(prevWeek, 10),
                updatedAt = epoch(wed, 20),
                dueAt = epoch(fri, 18),
            ),
            StickyNote(
                id = "due-in-week",
                content = "预约体检复查",
                status = StickyNoteStatus.ACTIVE,
                createdAt = epoch(prevWeek, 8),
                updatedAt = epoch(prevWeek, 8),
                dueAt = epoch(fri, 14),
            ),
            StickyNote(
                id = "old-live-active",
                content = "长期想看的一套画册",
                status = StickyNoteStatus.ACTIVE,
                createdAt = epoch(prevWeek, 11),
                updatedAt = epoch(prevWeek, 11),
            ),
            StickyNote(
                id = "old-done-outside",
                content = "上周已勾掉的事项",
                status = StickyNoteStatus.DONE,
                createdAt = epoch(prevWeek, 12),
                updatedAt = epoch(prevWeek, 15),
            ),
            StickyNote(
                id = "deleted-in-week",
                content = "回收站里的草稿",
                status = StickyNoteStatus.DELETED,
                createdAt = epoch(wed, 9),
                updatedAt = epoch(wed, 10),
                deletedAt = epoch(wed, 10),
            ),
            StickyNote(
                id = "blank-in-week",
                content = "   ",
                status = StickyNoteStatus.DONE,
                createdAt = epoch(wed, 9),
                updatedAt = epoch(wed, 9),
            ),
        )

        val board = ZineCompiler.collectStickyBoardSnapshot(notes, window.startEpochMs, window.endEpochMs, zone)
        assertEquals(0, board.activeCount)
        assertEquals(2, board.doneCount)
        assertEquals(listOf("updated-done-in-week", "created-in-week"), board.notes.map { it.id })
        assertTrue(board.notes.all { it.done })

        val doneItem = board.notes.first()
        assertTrue(doneItem.locked)
        assertEquals(1, doneItem.colorIndex)
        assertEquals("12/04", doneItem.dueLabel)

        val createdItem = board.notes.last()
        assertEquals(3, createdItem.colorIndex)
        assertEquals("", createdItem.dueLabel)
        assertEquals(19, createdItem.tiltSeed)
    }

    @Test
    fun mondayCatchupDoesNotBackdateNewOrRewrittenNotes() {
        val window = ZineCompiler.weekWindow(LocalDate.of(2026, 12, 6), zone)
        val sunday = StickyNote(
            id = "sunday", content = "周日的便签", status = StickyNoteStatus.DONE, createdAt = window.endEpochMs,
        )
        val monday = window.endEpochMs + 1L
        val notes = listOf(
            sunday,
            sunday.copy(id = "new", content = "周一新增", createdAt = monday, updatedAt = monday),
            sunday.copy(id = "edited", content = "周一改写", updatedAt = monday),
            StickyNote(id = "active", content = "周日未完成", createdAt = window.endEpochMs),
        )
        val board = ZineCompiler.collectStickyBoardSnapshot(notes, window.startEpochMs, window.endEpochMs, zone)
        assertEquals(listOf("sunday"), board.notes.map { it.id })
        assertEquals(1, board.doneCount)
    }

    @Test
    fun localIssueKeepsAllCompletedNotesButOnlyFirstSixCanEnterManualPrompt() {
        val window = ZineCompiler.weekWindow(LocalDate.of(2026, 12, 6), zone)
        val notes = List(60) { index ->
            StickyNote(
                id = "n$index", content = "事项[$index]", status = StickyNoteStatus.DONE,
                createdAt = epoch(window.start, 9), updatedAt = epoch(window.start, 10, index),
            )
        }
        val raw = ZineCompiler.collectWeekData(
            window, emptyList(), emptyList(), MemoryState(), MedicationState(), RewardState(), "杭州", zone,
            stickyNotes = notes,
        )
        val board = raw.stickyBoardSnapshot
        assertEquals(0, board.activeCount)
        assertEquals(60, board.doneCount)
        assertEquals(notes.asReversed().map { it.id }, board.notes.map { it.id })
        assertEquals(board.notes, raw.stickyNotes)

        val active = ZineStickyNoteItem(id = "active", content = "未做事项")
        val listOnly = raw.copy(stickyBoardSnapshot = ZineStickyBoard(), stickyNotes = listOf(active) + board.notes)
        val mixed = raw.copy(stickyBoardSnapshot = board.copy(notes = listOnly.stickyNotes, activeCount = 1))
        for (source in listOf(raw, listOnly, mixed)) {
            val issue = ZineCompiler.assembleIssue(source, 1, null, "阿烈", null)
            val restored = json.decodeFromString(
                ZineIssue.serializer(), json.encodeToString(ZineIssue.serializer(), issue),
            )
            assertEquals(board, restored.stickyBoard)
            val manual = ZineCompiler.buildUserPrompt(source, "阿烈", "")
            val summary = json.parseToJsonElement(manual).jsonObject.getValue("本周便签板").jsonObject
            assertEquals("60", summary.getValue("done_count").jsonPrimitive.content)
            assertEquals("0", summary.getValue("active_count").jsonPrimitive.content)
            assertEquals(
                notes.asReversed().take(6).map { "[已完成] ${it.content}" },
                summary.getValue("notes").jsonArray.map { it.jsonPrimitive.content },
            )
            assertFalse(manual.contains(active.content))
            assertTrue(board.notes.drop(6).none { manual.contains(it.content) })
            val automatic = ZineCompiler.buildUserPrompt(source, "阿烈", "", includeStickyBoard = false)
            assertFalse(automatic.contains("本周便签板"))
            assertTrue(listOnly.stickyNotes.none { automatic.contains(it.content) })
        }
        val activeOnly = listOnly.copy(stickyNotes = listOf(active))
        assertFalse(ZineCompiler.buildUserPrompt(activeOnly, "阿烈", "").contains("本周便签板"))
        val empty = ZineCompiler.assembleIssue(activeOnly, 1, """{"sticky_board_comment":"全都完成了！"}""", "阿烈", null)
        assertTrue(empty.stickyBoard.notes.isEmpty())
        assertEquals(0, empty.stickyBoard.doneCount)
        assertEquals(0, empty.stickyBoard.activeCount)
        assertFalse(empty.stickyBoard.assistantComment.contains("完成"))
    }

    @Test
    fun collectStickyBoardSnapshot_deterministicFallbackCommentsStayCrispAndShort() {
        val window = ZineCompiler.weekWindow(LocalDate.of(2026, 12, 6), zone)
        val mon = window.start

        val cases = listOf(
            emptyList(),
            listOf(StickyNote(id = "d1", content = "买花", status = StickyNoteStatus.DONE, createdAt = epoch(mon), updatedAt = epoch(mon))),
            List(3) { i -> StickyNote(id = "d$i", content = "完成$i", status = StickyNoteStatus.DONE, createdAt = epoch(mon), updatedAt = epoch(mon, 10 + i)) },
            listOf(
                StickyNote(id = "d1", content = "交水费", status = StickyNoteStatus.DONE, createdAt = epoch(mon), updatedAt = epoch(mon)),
                StickyNote(id = "a1", content = "整理照片", status = StickyNoteStatus.ACTIVE, createdAt = epoch(mon), updatedAt = epoch(mon)),
            ),
            listOf(StickyNote(id = "a1", content = "周五开会", status = StickyNoteStatus.ACTIVE, createdAt = epoch(mon), updatedAt = epoch(mon), dueAt = epoch(mon.plusDays(4)))),
            listOf(StickyNote(id = "a2", content = "周末烘培", status = StickyNoteStatus.ACTIVE, createdAt = epoch(mon), updatedAt = epoch(mon))),
        )

        for (notes in cases) {
            val first = ZineCompiler.collectStickyBoardSnapshot(notes, window.startEpochMs, window.endEpochMs, zone)
            val second = ZineCompiler.collectStickyBoardSnapshot(notes, window.startEpochMs, window.endEpochMs, zone)
            assertEquals(first.assistantComment, second.assistantComment)
            assertTrue(
                "Expected 4..10 chars, got '${first.assistantComment}' (${first.assistantComment.length})",
                first.assistantComment.length in 4..10,
            )
            assertEquals(first.assistantComment, first.assistantComment.checkInText())
        }
    }

    @Test
    fun zineIssue_deserializesLegacyJsonWithoutStickyBoardAndPreservesInCheckInCopy() {
        val legacyJson = """
            {
              "id": "2026-W49",
              "vol": 7,
              "monthGroup": "2026 年 12 月",
              "weekStartIso": "2026-11-30",
              "weekEndIso": "2026-12-06",
              "dateRange": "11.30 — 12.06",
              "postmarkPlace": "杭州",
              "postmarkDate": "2026.12.06",
              "title": "旧刊标题",
              "epigraph": "旧刊引言"
            }
        """.trimIndent()

        val decoded = json.decodeFromString(ZineIssue.serializer(), legacyJson)
        assertEquals("2026-W49", decoded.id)
        assertEquals(ZineStickyBoard(), decoded.stickyBoard)
        assertTrue(decoded.stickyBoard.notes.isEmpty())
        assertEquals("", decoded.stickyBoard.assistantComment)

        val populatedBoard = ZineStickyBoard(
            notes = listOf(
                ZineStickyNoteItem(
                    id = "n1",
                    content = "周末去书店",
                    done = true,
                    locked = true,
                    colorIndex = 2,
                    dueLabel = "12/05",
                    tiltSeed = 42,
                ),
            ),
            assistantComment = "这周的小计划都稳稳勾掉啦。",
            activeCount = 0,
            doneCount = 1,
        )
        val withBoard = decoded.copy(stickyBoard = populatedBoard)
        val roundTripped = json.decodeFromString(
            ZineIssue.serializer(),
            json.encodeToString(ZineIssue.serializer(), withBoard),
        )
        assertEquals(populatedBoard, roundTripped.stickyBoard)
        assertEquals(populatedBoard, withBoard.checkInCopy(emptyList()).stickyBoard)

        val date = LocalDate.parse(decoded.weekStartIso)
        val local = listOf(StickyNote(content = "整理签到照片", status = StickyNoteStatus.DONE, createdAt = epoch(date)))
        val legacy = decoded.withLegacyStickyBoard(local, zone)
        val redacted = legacy.copy(stickyBoard = legacy.stickyBoard.copy(assistantComment = "记得保存签到照片"))
            .checkInCopy(emptyList()).stickyBoard
        assertFalse("签到照片" in redacted.notes.single().content)
        assertFalse("签到照片" in redacted.assistantComment)
        assertEquals("整理签到照片", legacy.stickyBoard.notes.single().content)
        assertEquals(populatedBoard, withBoard.withLegacyStickyBoard(local, zone).stickyBoard)
        val boundEmpty = decoded.copy(stickyBoard = ZineStickyBoard(assistantComment = "这周留白"))
        assertTrue(boundEmpty.withLegacyStickyBoard(local, zone).stickyBoard.notes.isEmpty())
    }

    @Test
    fun promptIncludesStickyBoardSummaryOnlyWhenNotesExistAndRespectsPrivacy() {
        val window = ZineCompiler.weekWindow(LocalDate.of(2026, 12, 6), zone)
        val mon = window.start

        val emptyRaw = ZineCompiler.collectWeekData(
            window = window,
            conversations = emptyList(),
            messages = emptyList(),
            memoryState = MemoryState(),
            medicationState = MedicationState(),
            rewardState = RewardState(),
            placeName = "杭州",
            zone = zone,
        )
        val emptyPrompt = ZineCompiler.buildUserPrompt(emptyRaw, "阿烈", "")
        assertFalse(emptyPrompt.contains("本周便签板"))
        assertTrue(ZineCompiler.systemPrompt(privateCheckIns = false).contains("sticky_board_comment"))
        assertTrue(ZineCompiler.systemPrompt(privateCheckIns = true, designMagazine = true).contains("magazine_design"))

        val rawWithNotes = ZineCompiler.collectWeekData(
            window = window,
            conversations = emptyList(),
            messages = emptyList(),
            memoryState = MemoryState(),
            medicationState = MedicationState(),
            rewardState = RewardState(),
            placeName = "杭州",
            zone = zone,
            stickyNotes = listOf(
                StickyNote(
                    id = "s1",
                    content = "保存签到照片并整理桌面",
                    status = StickyNoteStatus.DONE,
                    createdAt = epoch(mon, 10),
                    updatedAt = epoch(mon, 10),
                    dueAt = epoch(mon.plusDays(2), 18),
                ),
                StickyNote(
                    id = "s2",
                    content = "交电费",
                    status = StickyNoteStatus.ACTIVE,
                    createdAt = epoch(mon, 11),
                    updatedAt = epoch(mon.plusDays(1), 15),
                ),
            ),
        )
        assertEquals(listOf("s1"), rawWithNotes.stickyNotes.map { it.id })
        assertEquals(0, rawWithNotes.stickyBoardSnapshot.activeCount)
        assertEquals(1, rawWithNotes.stickyBoardSnapshot.doneCount)

        val prompt = ZineCompiler.buildUserPrompt(rawWithNotes, "阿烈", "")
        assertTrue(prompt.contains("\"本周便签板\""))
        assertTrue(prompt.contains("保存签到照片并整理桌面"))
        assertTrue(prompt.contains("12/02"))
        assertFalse(prompt.contains("交电费"))

        val privatePrompt = ZineCompiler.buildUserPrompt(rawWithNotes, "阿烈", "", privateCheckIns = true)
        assertTrue(privatePrompt.contains("\"本周便签板\""))
        assertFalse(privatePrompt.contains("签到照片"))

        val automatic = ZineCompiler.buildUserPrompt(rawWithNotes, "阿烈", "", includeStickyBoard = false)
        assertFalse(automatic.contains("本周便签板"))
        assertFalse(automatic.contains("交电费"))
        assertFalse(automatic.contains("保存签到照片并整理桌面"))
        val issue = ZineCompiler.assembleIssue(
            rawWithNotes, 1, """{"sticky_board_comment":"模型未读便签的评论"}""", "阿烈", null,
            allowStickyBoardComment = false,
        )
        assertEquals(rawWithNotes.stickyBoardSnapshot, issue.stickyBoard)
        val empty = ZineCompiler.assembleIssue(
            emptyRaw, 1, """{"sticky_board_comment":"凭空完成两件事"}""", "阿烈", null,
        )
        assertEquals(emptyRaw.stickyBoardSnapshot, empty.stickyBoard)
    }

    @Test
    fun assembleIssue_parsesStickyBoardCommentStripsQuotesNewlinesClipsAndFallsBack() {
        val window = ZineCompiler.weekWindow(LocalDate.of(2026, 12, 6), zone)
        val mon = window.start
        val raw = ZineCompiler.collectWeekData(
            window = window,
            conversations = emptyList(),
            messages = emptyList(),
            memoryState = MemoryState(),
            medicationState = MedicationState(),
            rewardState = RewardState(),
            placeName = "北京",
            zone = zone,
            stickyNotes = listOf(
                StickyNote(
                    id = "s1",
                    content = "写完周报",
                    status = StickyNoteStatus.DONE,
                    createdAt = epoch(mon),
                    updatedAt = epoch(mon, 18),
                ),
            ),
        )
        val deterministicFallback = raw.stickyBoardSnapshot.assistantComment

        val quotedAndMultiline = ZineCompiler.assembleIssue(
            raw = raw,
            vol = 1,
            llmJsonRaw = """{"title":"标题","sticky_board_comment":"  “这周节奏很稳，\n继续保持！”  "}""",
            assistantName = "阿烈",
            coverFile = null,
        )
        assertEquals("这周节奏很稳， 继续保持！", quotedAndMultiline.stickyBoard.assistantComment)

        val longComment = "一二三四五六七八九十一二三四五六七八九十一二三四五六七八九十超过二十八字"
        val clipped = ZineCompiler.assembleIssue(
            raw = raw,
            vol = 2,
            llmJsonRaw = """{"title":"标题","sticky_board_comment":"$longComment"}""",
            assistantName = "阿烈",
            coverFile = null,
        )
        assertEquals(28, clipped.stickyBoard.assistantComment.length)
        assertEquals(longComment.take(28), clipped.stickyBoard.assistantComment)

        val blankFallback = ZineCompiler.assembleIssue(
            raw = raw,
            vol = 3,
            llmJsonRaw = """{"title":"标题","sticky_board_comment":"  \"\" \n "}""",
            assistantName = "阿烈",
            coverFile = null,
        )
        assertEquals(deterministicFallback, blankFallback.stickyBoard.assistantComment)

        val missingFallback = ZineCompiler.assembleIssue(
            raw = raw,
            vol = 4,
            llmJsonRaw = null,
            assistantName = "阿烈",
            coverFile = null,
        )
        assertEquals(deterministicFallback, missingFallback.stickyBoard.assistantComment)

        val stickerIssue = missingFallback.copy(
            stickyBoard = missingFallback.stickyBoard.copy(
                assistantComment = "干得漂亮 [[sticker:alie_happy]]",
            ),
        )
        assertEquals("干得漂亮", ZineCompiler.sanitizeIssueStickers(stickerIssue).stickyBoard.assistantComment)
    }

    @Test
    fun journalEntry_stickyNoteDayMatchingWeekSelectionAndSorting() {
        val window = ZineCompiler.weekWindow(LocalDate.of(2026, 12, 6), zone)
        val prevDay = window.start.minusDays(1)
        val mon = window.start
        val wed = window.start.plusDays(2)
        val fri = window.start.plusDays(4)

        val createdWed = StickyNote(
            id = "created-wed",
            content = "周三新建待办",
            status = StickyNoteStatus.ACTIVE,
            createdAt = epoch(wed, 9),
            updatedAt = epoch(wed, 9),
        )
        val updatedWedDone = StickyNote(
            id = "updated-wed-done",
            content = "周三划掉旧计划",
            status = StickyNoteStatus.DONE,
            createdAt = epoch(prevDay, 9),
            updatedAt = epoch(wed, 18),
        )
        val dueWedUrgent = StickyNote(
            id = "due-wed-urgent",
            content = "周三下午截止",
            status = StickyNoteStatus.ACTIVE,
            locked = true,
            createdAt = epoch(mon, 8),
            updatedAt = epoch(mon, 8),
            dueAt = epoch(wed, 15),
        )
        val deletedWed = StickyNote(
            id = "deleted-wed",
            content = "已移入回收站",
            status = StickyNoteStatus.DELETED,
            createdAt = epoch(wed, 10),
            updatedAt = epoch(wed, 12),
            deletedAt = epoch(wed, 12),
        )
        val friOnly = StickyNote(
            id = "fri-only",
            content = "周五安排",
            status = StickyNoteStatus.ACTIVE,
            createdAt = epoch(fri, 10),
            updatedAt = epoch(fri, 10),
        )

        val allNotes = listOf(updatedWedDone, createdWed, dueWedUrgent, deletedWed, friOnly)

        assertTrue(createdWed.matchesJournalDate(wed, zone))
        assertTrue(updatedWedDone.matchesJournalDate(wed, zone))
        assertTrue(dueWedUrgent.matchesJournalDate(wed, zone))
        assertFalse(deletedWed.matchesJournalDate(wed, zone))
        assertFalse(friOnly.matchesJournalDate(wed, zone))

        val state = StickyNoteState(notes = allNotes)
        assertTrue(state.hasDayEntry(wed, zone))
        assertTrue(state.hasDayEntry(fri, zone))
        assertFalse(state.hasDayEntry(window.start.plusDays(1), zone))

        // Active with dueAt first -> other active -> done
        val wedList = stickyNotesForJournalDate(allNotes, wed, zone)
        assertEquals(listOf("due-wed-urgent", "created-wed", "updated-wed-done"), wedList.map { it.id })

        val weekNotes = stickyNotesForJournalWeek(allNotes, window, zone)
        assertEquals(setOf("due-wed-urgent", "created-wed", "updated-wed-done", "fri-only"), weekNotes.map { it.id }.toSet())

        val weekDates = stickyNoteJournalDatesInWeek(allNotes, window, zone)
        assertEquals(setOf(mon, wed, fri), weekDates)
    }
}
