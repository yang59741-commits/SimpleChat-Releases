package com.simplechat.app.memory

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryReminderScheduleTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    @Test
    fun parseIsoDateTime_acceptsDateAndDateTime() {
        val dateOnly = MemoryReminderTime.parseIsoDateTime("2026-12-05", zone, defaultHour = 9)
        val expectedDateOnly = LocalDate.of(2026, 12, 5).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(expectedDateOnly, dateOnly)

        val withTime = MemoryReminderTime.parseIsoDateTime("2026-12-05 14:30", zone)
        val expectedWithTime = LocalDateTime.of(2026, 12, 5, 14, 30).atZone(zone).toInstant().toEpochMilli()
        assertEquals(expectedWithTime, withTime)

        assertNull(MemoryReminderTime.parseIsoDateTime("next friday", zone))
    }

    @Test
    fun nextUpcomingAndDueEntries_filterCompletedReminders() {
        val now = LocalDateTime.of(2026, 12, 5, 10, 0).atZone(zone).toInstant().toEpochMilli()
        val dueEntry = MemoryEntry(id = "e1", topic = "体检", content = "周六体检", remindAt = now - 60_000L)
        val alreadyReminded = MemoryEntry(id = "e2", topic = "交作业", content = "已完成", remindAt = now - 60_000L, remindedAt = now - 10_000L)
        val futureLater = MemoryEntry(id = "e3", topic = "复诊", content = "下周复诊", remindAt = now + 7_200_000L)
        val futureSoon = MemoryEntry(id = "e4", topic = "面试", content = "下午面试", remindAt = now + 3_600_000L)

        val list = listOf(dueEntry, alreadyReminded, futureLater, futureSoon)
        val due = MemoryReminderTime.dueEntries(list, now)
        assertEquals(listOf("e1"), due.map { it.id })

        val next = MemoryReminderTime.nextUpcoming(list, now)
        assertEquals("e4", next?.id)
        assertFalse(MemoryReminderTime.isPendingReminder(alreadyReminded))
        assertTrue(MemoryReminderTime.isPendingReminder(futureSoon))
    }

    @Test
    fun consolidationMerge_preservesPendingReminder() {
        val future = System.currentTimeMillis() + 86_400_000L
        val keep = MemoryEntry(id = "m1", topic = "考试", category = "goal", content = "准备下周考试")
        val drop = MemoryEntry(id = "m2", topic = "考试时间", category = "goal", content = "周五上午考试", remindAt = future)
        val raw = """{"ops":[{"op":"merge","keep_id":"m1","drop_ids":["m2"],"topic":"考试计划","category":"goal","content":"周五上午参加考试并提前准备","reason":"合并同话题"}]}"""
        val plan = MemoryConsolidation.parseAndPlan(raw, listOf(keep, drop))
        assertNotNull(plan)
        assertEquals(1, plan!!.resultingEntries.size)
        assertEquals(future, plan.resultingEntries.single().remindAt)
    }

    @Test
    fun memoryToolSession_acceptsOptionalRemindAt() = runBlocking {
        var stored = MemoryState(enabled = true)
        val session = MemoryToolSession(
            conversationId = "c1",
            messageId = "u1",
            userText = "记住我 2026-12-10 上午九点要去复查眼睛",
            read = { stored },
            save = { req, snap ->
                val (next, res) = MemoryRules.saveFromTool(stored, req, snap)
                stored = next
                res
            },
            reportError = {},
            nowMs = { LocalDate.of(2026, 12, 9).atStartOfDay(zone).toInstant().toEpochMilli() },
        )
        session.execute("read_memories", "{}")
        val res = session.execute(
            "save_memory",
            """{"content":"2026-12-10 上午九点复查眼睛","topic":"复查眼睛","category":"goal","evidence":"2026-12-10 上午九点要去复查眼睛","remind_at":"2026-12-10 09:00"}""",
        )
        assertTrue(res.contains("\"saved\""))
        assertNotNull(stored.entries.single().remindAt)
    }

    @Test
    fun blockedDeliveryIsStillDueAfterSeveralDaysAndSuccessConsumesItOnce() {
        val target = MemoryEntry(id = "x", content = "fixture", remindAt = 100L)
        val initial = MemoryState(entries = listOf(target))
        val now = 5L * 24 * 60 * 60 * 1000
        val (blocked, delivered) = MemoryReminderTime.deliver(initial, target, now) { false }
        assertFalse(delivered)
        assertEquals(listOf(target), MemoryReminderTime.dueEntries(blocked.entries, now))
        val (posted, success) = MemoryReminderTime.deliver(blocked, target, now) { true }
        assertTrue(success)
        assertEquals(now, posted.entries.single().remindedAt)
        assertTrue(MemoryReminderTime.dueEntries(posted.entries, now).isEmpty())
        MemoryReminderTime.deliver(posted, target, now) { error("Duplicate delivery") }
    }

    @Test
    fun deletedDisabledOrEditedEntryCannotPostAnOldGreeting() {
        val original = MemoryEntry(id = "x", content = "old", remindAt = 20)
        val edited = original.copy(content = "new")
        val states = listOf(MemoryState(), MemoryState(enabled = false, entries = listOf(original)),
            MemoryState(entries = listOf(edited)), MemoryState(entries = listOf(original.copy(remindAt = 80))))
        for (state in states) {
            val result = MemoryReminderTime.deliver(state, original, now = 30) { error("Unexpected notification") }
            assertEquals(state, result.first)
        }
    }

    @Test
    fun oldNotificationActionsDoNotChangeARescheduledReminder() {
        val delivered = MemoryEntry(id = "fixture", content = "fixture", remindAt = 1_000, remindedAt = 2_000)
        val rescheduled = delivered.copy(remindAt = 4_000, remindedAt = null)
        for (snooze in listOf(true, false)) {
            assertEquals(rescheduled, MemoryReminderTime.applyAction(rescheduled, 1_000L, snooze, 3_000L))
        }
        assertNull(MemoryReminderTime.applyAction(delivered, 1_000L, false, 3_000L).remindAt)
        val snoozed = MemoryReminderTime.applyAction(delivered, 1_000L, true, 3_000L)
        assertTrue(MemoryReminderTime.isPendingReminder(snoozed))
        assertTrue(snoozed.remindAt!! > 3_000L)
        assertEquals("Aa".hashCode(), "BB".hashCode())
        assertFalse(MemoryReminderScheduler.notificationTag("Aa", 100L) == MemoryReminderScheduler.notificationTag("BB", 100L))
    }

    @Test
    fun consolidationCannotDropPendingItemsOrMergeDistinctReminderDates() {
        val first = MemoryEntry(id = "a", content = "prepare", remindAt = 100)
        val second = MemoryEntry(id = "b", content = "attend", remindAt = 200)
        val entries = listOf(first, second)
        val raw = """{"ops":[{"op":"merge","keep_id":"a","drop_ids":["b"],"content":"prepare and attend"},{"op":"drop","id":"b"}]}"""
        assertEquals(entries, MemoryConsolidation.parseAndPlan(raw, entries)!!.resultingEntries)
    }

    @Test
    fun changingOnlyTheReminderDateUpdatesTheSameMemoryAndResetsDelivery() {
        val old = MemoryEntry(id = "a", content = "annual appointment", topic = "visit", category = "goal",
            remindAt = 100, remindedAt = 105)
        val request = MemoryWrite(old.content, old.topic, old.category, "fixture", "conversation", "message", old.id, 200L)
        val (updated, result) = MemoryRules.saveFromTool(MemoryState(entries = listOf(old)), request, listOf(old))
        assertEquals("updated", result.status)
        assertEquals(200L, updated.entries.single().remindAt)
        assertNull(updated.entries.single().remindedAt)
    }

    @Test
    fun buildCheckInPrompt_usesCustomAssistantName() {
        val entry = MemoryEntry(
            id = "m-checkin",
            topic = "复诊",
            content = "明天上午十点复查眼睛",
        )
        val prompt = MemoryReminderTime.buildCheckInPrompt(
            entry = entry,
            assistantName = "小狼",
            personaHint = "语气温柔简短",
        )
        assertTrue(prompt.contains("你是小狼"))
        assertTrue(prompt.contains("复诊"))
        assertTrue(prompt.contains("明天上午十点复查眼睛"))
        assertTrue(prompt.contains("语气温柔简短"))
        assertFalse(prompt.contains("阿烈"))
    }
}
