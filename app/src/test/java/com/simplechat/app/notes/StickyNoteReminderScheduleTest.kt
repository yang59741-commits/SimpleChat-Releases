package com.simplechat.app.notes

import com.simplechat.app.data.StoredSettings
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingHealthSeverity
import com.simplechat.app.settings.catalog.SettingsCatalogLogic
import com.simplechat.app.settings.catalog.SettingsCatalogRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StickyNoteReminderScheduleTest : StickyNoteReminderFixture() {

    // ── 1. All 6 proximity urgency tiers & exact boundary checks ──────────────────────

    @Test
    fun urgencyForClassifiesAllSixProximityTiersAccurately() {
        val dueAt = epoch(2026, 12, 20, 18, 0)
        val minute = 60_000L
        val hour = 60L * minute

        // EARLY: remainingMs > 6h
        assertEquals(StickyDeadlineUrgency.EARLY, StickyNoteReminderRules.urgencyFor(dueAt, dueAt - 6 * hour - 1))
        assertEquals(StickyDeadlineUrgency.EARLY, StickyNoteReminderRules.urgencyFor(dueAt, dueAt - 24 * hour))

        // APPROACHING: 20m < remainingMs <= 6h
        assertEquals(StickyDeadlineUrgency.APPROACHING, StickyNoteReminderRules.urgencyFor(dueAt, dueAt - 6 * hour))
        assertEquals(StickyDeadlineUrgency.APPROACHING, StickyNoteReminderRules.urgencyFor(dueAt, dueAt - 60 * minute))
        assertEquals(StickyDeadlineUrgency.APPROACHING, StickyNoteReminderRules.urgencyFor(dueAt, dueAt - 20 * minute - 1))

        // IMMINENT: 0 < remainingMs <= 20m
        assertEquals(StickyDeadlineUrgency.IMMINENT, StickyNoteReminderRules.urgencyFor(dueAt, dueAt - 20 * minute))
        assertEquals(StickyDeadlineUrgency.IMMINENT, StickyNoteReminderRules.urgencyFor(dueAt, dueAt - 5 * minute))
        assertEquals(StickyDeadlineUrgency.IMMINENT, StickyNoteReminderRules.urgencyFor(dueAt, dueAt - 1))

        // DUE_NOW: -15m <= remainingMs <= 0
        assertEquals(StickyDeadlineUrgency.DUE_NOW, StickyNoteReminderRules.urgencyFor(dueAt, dueAt))
        assertEquals(StickyDeadlineUrgency.DUE_NOW, StickyNoteReminderRules.urgencyFor(dueAt, dueAt + 10 * minute))
        assertEquals(StickyDeadlineUrgency.DUE_NOW, StickyNoteReminderRules.urgencyFor(dueAt, dueAt + 15 * minute))

        // RECENTLY_OVERDUE: -3h <= remainingMs < -15m
        assertEquals(StickyDeadlineUrgency.RECENTLY_OVERDUE, StickyNoteReminderRules.urgencyFor(dueAt, dueAt + 15 * minute + 1))
        assertEquals(StickyDeadlineUrgency.RECENTLY_OVERDUE, StickyNoteReminderRules.urgencyFor(dueAt, dueAt + 90 * minute))
        assertEquals(StickyDeadlineUrgency.RECENTLY_OVERDUE, StickyNoteReminderRules.urgencyFor(dueAt, dueAt + 3 * hour))

        // LONG_OVERDUE: remainingMs < -3h
        assertEquals(StickyDeadlineUrgency.LONG_OVERDUE, StickyNoteReminderRules.urgencyFor(dueAt, dueAt + 3 * hour + 1))
        assertEquals(StickyDeadlineUrgency.LONG_OVERDUE, StickyNoteReminderRules.urgencyFor(dueAt, dueAt + 20 * hour))
    }

    // ── 2. Multi-stage milestones + daytime clamping + collapse rule ──────────────────

    @Test
    fun milestonesIncludeDayBeforeHourBeforeAndAtDueWithDaytimeClamping() {
        // Long span (created Dec 17 10:00, due Dec 20 15:00 -> span 77h >= 36h):
        // DAY_BEFORE = Dec 19 15:00 (already within [09:00, 21:00])
        val normal = StickyNote(
            id = "n-normal",
            content = "提交方案",
            createdAt = epoch(2026, 12, 17, 10, 0),
            updatedAt = epoch(2026, 12, 17, 10, 0),
            dueAt = epoch(2026, 12, 20, 15, 0),
        )
        val normalMs = StickyNoteReminderRules.milestonesFor(normal, zone)
        assertEquals(
            listOf(
                StickyReminderMilestone(StickyReminderMilestoneKind.DAY_BEFORE, epoch(2026, 12, 19, 15, 0)),
                StickyReminderMilestone(StickyReminderMilestoneKind.HOUR_BEFORE, epoch(2026, 12, 20, 14, 0)),
                StickyReminderMilestone(StickyReminderMilestoneKind.AT_DUE, epoch(2026, 12, 20, 15, 0)),
            ),
            normalMs,
        )

        // Early-morning due (Dec 20 03:00): dueAt - 24h = Dec 19 03:00 -> clamped to Dec 19 09:00!
        val earlyMorningDue = StickyNote(
            id = "n-early",
            content = "凌晨航班值机",
            createdAt = epoch(2026, 12, 18, 8, 0),
            updatedAt = epoch(2026, 12, 18, 8, 0),
            dueAt = epoch(2026, 12, 20, 3, 0),
        )
        val earlyMs = StickyNoteReminderRules.milestonesFor(earlyMorningDue, zone)
        assertEquals(epoch(2026, 12, 19, 9, 0), earlyMs.first { it.kind == StickyReminderMilestoneKind.DAY_BEFORE }.triggerAt)

        // Late-night due (Dec 20 23:30): dueAt - 24h = Dec 19 23:30 -> clamped to Dec 19 21:00!
        val lateNightDue = StickyNote(
            id = "n-late",
            content = "午夜前提交",
            createdAt = epoch(2026, 12, 18, 10, 0),
            updatedAt = epoch(2026, 12, 18, 10, 0),
            dueAt = epoch(2026, 12, 20, 23, 30),
        )
        val lateMs = StickyNoteReminderRules.milestonesFor(lateNightDue, zone)
        assertEquals(epoch(2026, 12, 19, 21, 0), lateMs.first { it.kind == StickyReminderMilestoneKind.DAY_BEFORE }.triggerAt)

        // Medium span (created 10:00, due 13:00 -> span 3h >= 2h, < 36h): HOUR_BEFORE + AT_DUE only
        val medium = StickyNote(
            id = "n-medium",
            content = "下午开会",
            createdAt = epoch(2026, 12, 20, 10, 0),
            updatedAt = epoch(2026, 12, 20, 10, 0),
            dueAt = epoch(2026, 12, 20, 13, 0),
        )
        assertEquals(
            listOf(StickyReminderMilestoneKind.HOUR_BEFORE, StickyReminderMilestoneKind.AT_DUE),
            StickyNoteReminderRules.milestonesFor(medium, zone).map { it.kind },
        )

        // Short span (created 17:00, due 18:00 -> span 1h < 2h): AT_DUE only
        val shortNote = StickyNote(
            id = "n-short",
            content = "一小时后取快递",
            createdAt = epoch(2026, 12, 20, 17, 0),
            updatedAt = epoch(2026, 12, 20, 17, 0),
            dueAt = epoch(2026, 12, 20, 18, 0),
        )
        assertEquals(
            listOf(StickyReminderMilestoneKind.AT_DUE),
            StickyNoteReminderRules.milestonesFor(shortNote, zone).map { it.kind },
        )
    }

    @Test
    fun collapseRuleDeliversOnlyLatestDueMilestoneWhenMultipleMissed() {
        val note = StickyNote(
            id = "n-collapse",
            content = "交电费",
            createdAt = epoch(2026, 12, 17, 10, 0),
            updatedAt = epoch(2026, 12, 17, 10, 0),
            dueAt = epoch(2026, 12, 20, 15, 0),
        )
        // Phone was off from Dec 19 14:00 until Dec 20 15:10 (missed DAY_BEFORE, HOUR_BEFORE, AND AT_DUE)
        val now = epoch(2026, 12, 20, 15, 10)
        val due = StickyNoteReminderRules.dueNotes(listOf(note), now, zone)
        assertEquals(1, due.size)
        assertEquals(StickyReminderMilestoneKind.AT_DUE, due.single().milestone.kind)
        assertEquals(epoch(2026, 12, 20, 15, 0), due.single().triggerAt)

        // After claiming delivery at now, NO milestone remains pending!
        val delivered = note.copy(remindedAt = now)
        assertTrue(StickyNoteReminderRules.dueNotes(listOf(delivered), now, zone).isEmpty())
        assertNull(StickyNoteReminderRules.nextUpcoming(listOf(delivered), now, zone))

        // If phone woke at Dec 20 14:10 (missed DAY_BEFORE and HOUR_BEFORE, before AT_DUE):
        // Collapse picks HOUR_BEFORE only, and nextUpcoming stays AT_DUE!
        val beforeDueNow = epoch(2026, 12, 20, 14, 10)
        val dueBefore = StickyNoteReminderRules.dueNotes(listOf(note), beforeDueNow, zone)
        assertEquals(1, dueBefore.size)
        assertEquals(StickyReminderMilestoneKind.HOUR_BEFORE, dueBefore.single().milestone.kind)

        val afterHourBefore = note.copy(remindedAt = beforeDueNow)
        assertTrue(StickyNoteReminderRules.dueNotes(listOf(afterHourBefore), beforeDueNow, zone).isEmpty())
        val next = StickyNoteReminderRules.nextUpcoming(listOf(afterHourBefore), beforeDueNow, zone)
        assertEquals(StickyReminderMilestoneKind.AT_DUE, next?.milestone?.kind)
        assertEquals(epoch(2026, 12, 20, 15, 0), next?.triggerAt)
    }

    @Test
    fun missedWindowSkipsAncientOverdueNotesAndNonActiveNotes() {
        val now = epoch(2026, 12, 20, 18, 0)
        val ancient = StickyNote(
            id = "ancient",
            content = "三天前截止的旧便签",
            createdAt = epoch(2026, 12, 10, 9, 0),
            updatedAt = epoch(2026, 12, 10, 9, 0),
            dueAt = now - StickyNoteReminderRules.MISSED_WINDOW_MS - 1_000L,
        )
        val withinWindow = StickyNote(
            id = "recent",
            content = "半小时前截止",
            createdAt = epoch(2026, 12, 19, 9, 0),
            updatedAt = epoch(2026, 12, 19, 9, 0),
            dueAt = now - 30 * 60_000L,
        )
        val done = withinWindow.copy(id = "done", status = StickyNoteStatus.DONE)
        val deleted = withinWindow.copy(id = "deleted", status = StickyNoteStatus.DELETED)

        val due = StickyNoteReminderRules.dueNotes(listOf(ancient, withinWindow, done, deleted), now, zone)
        assertEquals(listOf("recent"), due.map { it.note.id })
        assertFalse(StickyNoteReminderRules.isPending(ancient, now, zone))
        assertTrue(StickyNoteReminderRules.isPending(withinWindow, now, zone))
    }

    // ── 3. Snooze rules (before due vs near due vs past due) ──────────────────────────

    @Test
    fun snoozeHandlesBeforeDueNearDueAndPastDueCleanly() {
        val created = epoch(2026, 12, 20, 10, 0)
        val dueAt = epoch(2026, 12, 20, 18, 0)

        // Case 1: HOUR_BEFORE (17:00) fired at 17:00, user snoozed to 17:30 (30m before dueAt > 15m)
        // -> Both SNOOZE (17:30) and AT_DUE (18:00) remain active!
        val snoozedEarly = StickyNote(
            id = "s1",
            content = "发邮件",
            createdAt = created,
            updatedAt = created,
            dueAt = dueAt,
            remindedAt = epoch(2026, 12, 20, 17, 0),
            snoozedUntil = epoch(2026, 12, 20, 17, 30),
        )
        val pending1 = StickyNoteReminderRules.pendingMilestones(snoozedEarly, epoch(2026, 12, 20, 17, 5), zone)
        assertEquals(
            listOf(StickyReminderMilestoneKind.SNOOZE, StickyReminderMilestoneKind.AT_DUE),
            pending1.map { it.kind },
        )

        // Case 2: User snoozed at 17:20 to 17:50 (only 10m before dueAt <= 15m)
        // -> AT_DUE is suppressed even AFTER 17:50 fires!
        val snoozedNearDue = snoozedEarly.copy(snoozedUntil = epoch(2026, 12, 20, 17, 50))
        val pending2 = StickyNoteReminderRules.pendingMilestones(snoozedNearDue, epoch(2026, 12, 20, 17, 25), zone)
        assertEquals(listOf(StickyReminderMilestoneKind.SNOOZE), pending2.map { it.kind })

        val afterSnoozeFired = snoozedNearDue.copy(remindedAt = epoch(2026, 12, 20, 17, 50))
        assertTrue(StickyNoteReminderRules.pendingMilestones(afterSnoozeFired, epoch(2026, 12, 20, 17, 51), zone).isEmpty())

        // Case 3: AT_DUE (18:00) fired, user snoozed to 18:30 (>= dueAt) -> supersedes AT_DUE, preserves dueAt
        val snoozedPastDue = StickyNote(
            id = "s3",
            content = "发邮件",
            createdAt = created,
            updatedAt = created,
            dueAt = dueAt,
            remindedAt = epoch(2026, 12, 20, 18, 0),
            snoozedUntil = epoch(2026, 12, 20, 18, 30),
        )
        assertEquals(epoch(2026, 12, 20, 18, 30), StickyNoteReminderRules.effectiveTriggerAt(snoozedPastDue))
        val next3 = StickyNoteReminderRules.nextUpcoming(listOf(snoozedPastDue), epoch(2026, 12, 20, 18, 5), zone)
        assertEquals(StickyReminderMilestoneKind.SNOOZE, next3?.milestone?.kind)
        assertEquals(epoch(2026, 12, 20, 18, 30), next3?.triggerAt)
    }

    // ── 4. Humanized duration, variant determinism, chip <= 10 chars, tags ────────────

    @Test
    fun humanizedDurationFormattingAvoidsRoboticRawSecondsOrIso() {
        val minute = 60_000L
        val hour = 60L * minute

        assertEquals("不到 1 分钟", StickyNoteReminderCopy.formatRelativeDuration(25_000L, isCjk = true))
        assertEquals("under a minute", StickyNoteReminderCopy.formatRelativeDuration(25_000L, isCjk = false))

        assertEquals("25 分钟", StickyNoteReminderCopy.formatRelativeDuration(25 * minute, isCjk = true))
        assertEquals("25 minutes", StickyNoteReminderCopy.formatRelativeDuration(25 * minute, isCjk = false))
        assertEquals("1 minute", StickyNoteReminderCopy.formatRelativeDuration(65_000L, isCjk = false))

        assertEquals("约 1 小时", StickyNoteReminderCopy.formatRelativeDuration(60 * minute, isCjk = true))
        assertEquals("about an hour", StickyNoteReminderCopy.formatRelativeDuration(60 * minute, isCjk = false))

        assertEquals("约 1 个半小时", StickyNoteReminderCopy.formatRelativeDuration(90 * minute, isCjk = true))
        assertEquals("about 1.5 hours", StickyNoteReminderCopy.formatRelativeDuration(90 * minute, isCjk = false))

        assertEquals("约 5 小时", StickyNoteReminderCopy.formatRelativeDuration(5 * hour, isCjk = true))
        assertEquals("about 5 hours", StickyNoteReminderCopy.formatRelativeDuration(5 * hour, isCjk = false))

        assertEquals("约 1 天", StickyNoteReminderCopy.formatRelativeDuration(24 * hour, isCjk = true))
        assertEquals("about a day", StickyNoteReminderCopy.formatRelativeDuration(24 * hour, isCjk = false))

        assertEquals("1 天多", StickyNoteReminderCopy.formatRelativeDuration(34 * hour, isCjk = true))
        assertEquals("over a day", StickyNoteReminderCopy.formatRelativeDuration(34 * hour, isCjk = false))

        assertEquals("约 3 天", StickyNoteReminderCopy.formatRelativeDuration(72 * hour, isCjk = true))
        assertEquals("about 3 days", StickyNoteReminderCopy.formatRelativeDuration(72 * hour, isCjk = false))
    }

    @Test
    fun shortChipTextAdaptsByProximityAndAlwaysFitsWithinTenChars() {
        val dueAt = epoch(2026, 12, 20, 18, 0)
        val minute = 60_000L
        val hour = 60L * minute

        val sampleNowPoints = listOf(
            dueAt - 72 * hour, // multi-day early
            dueAt - 24 * hour, // tomorrow early
            dueAt - 8 * hour,  // same-day early
            dueAt - 3 * hour,  // approaching hours
            dueAt - 60 * minute,
            dueAt - 35 * minute, // approaching minutes
            dueAt - 15 * minute, // imminent minutes
            dueAt - 30_000L,   // imminent < 2 min
            dueAt,             // due now
            dueAt + 10 * minute, // due now grace
            dueAt + 45 * minute, // recently overdue
            dueAt + 5 * hour,  // long overdue
        )

        for (nowMs in sampleNowPoints) {
            val zhChip = StickyNoteReminderCopy.shortChipText(dueAt, nowMs, isCjk = true, zone = zone)
            val enChip = StickyNoteReminderCopy.shortChipText(dueAt, nowMs, isCjk = false, zone = zone)
            assertTrue("ZH chip '$zhChip' must be non-blank and <= 10 chars", zhChip.isNotBlank() && zhChip.length <= 10)
            assertTrue("EN chip '$enChip' must be non-blank and <= 10 chars", enChip.isNotBlank() && enChip.length <= 10)
        }

        // Spot-check natural proximity-adaptive wording
        assertEquals("明天截止", StickyNoteReminderCopy.shortChipText(dueAt, dueAt - 24 * hour, isCjk = true, zone = zone))
        assertEquals("剩约1小时", StickyNoteReminderCopy.shortChipText(dueAt, dueAt - 60 * minute, isCjk = true, zone = zone))
        assertEquals("剩15分", StickyNoteReminderCopy.shortChipText(dueAt, dueAt - 15 * minute, isCjk = true, zone = zone))
        assertEquals("马上截止", StickyNoteReminderCopy.shortChipText(dueAt, dueAt - 30_000L, isCjk = true, zone = zone))
        assertEquals("到点啦", StickyNoteReminderCopy.shortChipText(dueAt, dueAt, isCjk = true, zone = zone))
        assertEquals("刚过点", StickyNoteReminderCopy.shortChipText(dueAt, dueAt + 45 * minute, isCjk = true, zone = zone))
        assertEquals("已过点", StickyNoteReminderCopy.shortChipText(dueAt, dueAt + 5 * hour, isCjk = true, zone = zone))

        assertEquals("1h left", StickyNoteReminderCopy.shortChipText(dueAt, dueAt - 60 * minute, isCjk = false, zone = zone))
        assertEquals("15m left", StickyNoteReminderCopy.shortChipText(dueAt, dueAt - 15 * minute, isCjk = false, zone = zone))
        assertEquals("Almost due", StickyNoteReminderCopy.shortChipText(dueAt, dueAt - 30_000L, isCjk = false, zone = zone))
        assertEquals("Due now", StickyNoteReminderCopy.shortChipText(dueAt, dueAt, isCjk = false, zone = zone))
        assertEquals("Just past", StickyNoteReminderCopy.shortChipText(dueAt, dueAt + 45 * minute, isCjk = false, zone = zone))
        assertEquals("Overdue", StickyNoteReminderCopy.shortChipText(dueAt, dueAt + 5 * hour, isCjk = false, zone = zone))
    }

    @Test
    fun variantIndexIsDeterministicAndTagsNeverCollideOnHashMatches() {
        val now = epoch(2026, 12, 20, 12, 0)
        val idx1 = StickyNoteReminderCopy.variantIndex("note-abc", StickyDeadlineUrgency.APPROACHING, now, poolSize = 4, zone = zone)
        val idx2 = StickyNoteReminderCopy.variantIndex("note-abc", StickyDeadlineUrgency.APPROACHING, now + 60_000L, poolSize = 4, zone = zone)
        assertEquals(idx1, idx2)
        assertTrue(idx1 in 0 until 4)

        assertEquals("Aa".hashCode(), "BB".hashCode())
        assertFalse(
            StickyNoteReminderRules.notificationTag("Aa", 1_000L) ==
                StickyNoteReminderRules.notificationTag("BB", 1_000L),
        )
    }

    @Test
    fun settingsCatalogExposesStickyNotesRemindersAndIncludesInHealthCheck() {
        val desc = SettingsCatalogRegistry.descriptor(SettingsCatalogRegistry.Keys.STICKY_NOTES_REMINDERS_ENABLED)
        assertNotNull(desc)
        assertTrue(desc!!.isWritable)
        assertEquals(AppSettingRoute.STICKY_NOTES, desc.route)
        assertEquals(desc.route, AppSettingRoute.fromWireName("sticky_notes"))

        val health = SettingsCatalogLogic.evaluateHealthItems(
            SettingsCatalogLogic.HealthInputs(
                stored = StoredSettings(
                    providerId = "DEEPSEEK",
                    baseUrl = "https://api.deepseek.com",
                    modelId = "deepseek-flash",
                    apiKey = "sk-test-valid-key-1234",
                    liveUpdatesEnabled = false,
                ),
                mediaConfig = MediaConfig(),
                memoryState = MemoryState(remindersEnabled = false),
                mcpServers = emptyList(),
                medicationState = MedicationState(enabled = false),
                keyHealth = emptyMap(),
                notificationsAllowed = false,
                stickyNotesState = StickyNoteState(remindersEnabled = true),
            ),
        )
        val notifyIssue = health.firstOrNull { it.id == "notification_permission_missing" }
        assertEquals(SettingHealthSeverity.WARNING, notifyIssue?.severity)

        val noIssueWhenDisabled = SettingsCatalogLogic.evaluateHealthItems(
            SettingsCatalogLogic.HealthInputs(
                stored = StoredSettings(
                    providerId = "DEEPSEEK",
                    baseUrl = "https://api.deepseek.com",
                    modelId = "deepseek-flash",
                    apiKey = "sk-test-valid-key-1234",
                    liveUpdatesEnabled = false,
                ),
                mediaConfig = MediaConfig(),
                memoryState = MemoryState(remindersEnabled = false),
                mcpServers = emptyList(),
                medicationState = MedicationState(enabled = false),
                keyHealth = emptyMap(),
                notificationsAllowed = false,
                stickyNotesState = StickyNoteState(remindersEnabled = false),
            ),
        )
        assertNull(noIssueWhenDisabled.firstOrNull { it.id == "notification_permission_missing" })
    }

    @Test
    fun createdAtAfterDueAtProducesNoSpuriousImmediateReminder() {
        // e.g. date-only "2026-12-20" parsed as 09:00 while note is confirmed at 14:00.
        val createdAt = epoch(2026, 12, 20, 14, 0)
        val pastDue = epoch(2026, 12, 20, 9, 0)
        val createdAfterDue = StickyNote(
            id = "past-create",
            content = "今天提交报告",
            createdAt = createdAt,
            updatedAt = createdAt,
            dueAt = pastDue,
        )
        assertTrue(StickyNoteReminderRules.milestonesFor(createdAfterDue, zone).isEmpty())
        assertTrue(StickyNoteReminderRules.dueNotes(listOf(createdAfterDue), createdAt, zone).isEmpty())
        assertNull(StickyNoteReminderRules.nextUpcoming(listOf(createdAfterDue), createdAt, zone))
        assertFalse(StickyNoteReminderRules.isPending(createdAfterDue, createdAt, zone))

        // Exact equality (dueAt == createdAt) still keeps AT_DUE intact.
        val atExactCreate = createdAfterDue.copy(id = "exact-create", dueAt = createdAt)
        assertEquals(
            listOf(StickyReminderMilestoneKind.AT_DUE),
            StickyNoteReminderRules.milestonesFor(atExactCreate, zone).map { it.kind },
        )
    }
}
