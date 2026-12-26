package com.simplechat.app.notes

import com.simplechat.app.data.StoredSettings
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingHealthSeverity
import com.simplechat.app.settings.catalog.SettingsCatalogLogic
import com.simplechat.app.settings.catalog.SettingsCatalogRegistry
import com.simplechat.app.ui.chat.resolveCrossedNotesForBoard
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StickyNoteReminderScheduleTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun epoch(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
        LocalDateTime.of(year, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun xorEncrypt(bytes: ByteArray): ByteArray =
        byteArrayOf(0x73, 0x6E, 0x01) + bytes.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()

    private fun xorDecrypt(bytes: ByteArray): ByteArray? {
        if (bytes.size <= 3 || bytes[0] != 0x73.toByte() || bytes[1] != 0x6E.toByte() || bytes[2] != 0x01.toByte()) {
            return null
        }
        return bytes.copyOfRange(3, bytes.size).map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
    }

    private fun newStore(
        file: File = File(tempFolder.root, "notes/sticky_notes.enc"),
        clock: () -> Long,
    ): StickyNoteStore = StickyNoteStore(
        file = file,
        encryptBytes = ::xorEncrypt,
        decryptBytes = ::xorDecrypt,
        clock = clock,
        zone = zone,
    )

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

    // ── 5. StickyNoteStore atomic reminder operations & zero spurious conflicts ───────

    @Test
    fun onlyLatestDeliveryAcceptsActionsEvenWhenTheAlarmWasLate() = runBlocking {
        var now = epoch(2026, 12, 20, 10)
        val store = newStore(clock = { now })
        val due = epoch(2026, 12, 20, 18)
        val hour = epoch(2026, 12, 20, 17)
        val note = store.createManual("交报告", dueAt = due)
        now = hour + 60_000
        assertNotNull(store.claimReminderDelivery(note.id, hour, now, zone))
        val old = StickyNoteReminderLaunch(note.id, note.content, due, hour, note.updatedAt)
        assertNotNull(old.currentNote(store.read()))
        now = due + 60_000
        val latest = requireNotNull(store.claimReminderDelivery(note.id, due, now, zone))
        assertNull(old.currentNote(store.read()))
        assertFalse(store.applyReminderMarkDone(note.id, hour, now, zone, note.updatedAt))
        assertFalse(store.applyReminderSnooze(note.id, hour, now + 60_000, now, zone, note.updatedAt))
        assertEquals(latest, store.read().notes.single())
        val snooze = now + StickyNoteReminderRules.SNOOZE_DURATION_MS
        assertTrue(store.applyReminderSnooze(note.id, due, snooze, now, zone, latest.updatedAt))
        assertNotNull(store.claimReminderDelivery(note.id, snooze, snooze, zone))
        assertFalse(store.applyReminderMarkDone(note.id, due, snooze, zone, note.updatedAt))
        assertTrue(store.applyReminderMarkDone(note.id, snooze, snooze, zone, note.updatedAt))
    }

    @Test
    fun zoneChangeRevalidatesQueueAndSuppressesPastLeadTimesOnBothEditPaths() = runBlocking {
        val original = TimeZone.getDefault()
        var now = epoch(2026, 12, 18, 10)
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            val store = StickyNoteStore(
                file = File(tempFolder.root, "zones.enc"), encryptBytes = ::xorEncrypt,
                decryptBytes = ::xorDecrypt, clock = { now },
            )
            val due = epoch(2026, 12, 23, 10)
            val manual = store.createManual("开会")
            val proposed = store.createManual("取件")
            val early = store.createManual("体检", dueAt = due)
            val otherDue = epoch(2026, 12, 22, 17, 10)
            val other = store.createManual("寄信", dueAt = otherDue)
            val beforeChange = epoch(2026, 12, 22, 17)
            val lead = requireNotNull(store.claimReminderDelivery(early.id, beforeChange, beforeChange))
            val old = StickyNoteReminderLaunch(lead.id, lead.content, due, beforeChange, lead.updatedAt)
            assertNotNull(old.currentNote(store.read()))
            StickyNoteReminderEvents.emit(old, bringToFront = true)
            TimeZone.setDefault(TimeZone.getTimeZone(zone))
            val delivered = requireNotNull(store.claimReminderDelivery(other.id, otherDue, otherDue))
            val fresh = StickyNoteReminderLaunch(other.id, other.content, otherDue, otherDue, delivered.updatedAt)
            StickyNoteReminderEvents.emit(fresh)
            val pending = StickyNoteReminderEvents.pending.value
            val state = store.read()
            assertEquals(fresh to delivered, StickyNoteReminderEvents.firstCurrent(pending, state))
            assertNull(StickyNoteReminderEvents.firstCurrent(pending, state.copy(remindersEnabled = false)))
            assertNull(StickyNoteReminderEvents.firstCurrent(listOf(old), state))
            StickyNoteReminderEvents.discardStale(store.read())
            assertEquals(listOf(fresh), StickyNoteReminderEvents.pending.value)

            now = epoch(2026, 12, 23, 13)
            val target = epoch(2026, 12, 24, 10)
            store.updateManual(manual.id, manual.content, dueAt = target)
            val edit = PendingNoteProposal(
                action = NoteProposalAction.EDIT, targetNoteId = proposed.id, expectedTargetUpdatedAt = proposed.updatedAt,
                proposedContent = proposed.content, proposedDueAt = target,
            )
            store.queueProposals("chat", listOf(edit))
            assertEquals(NoteConfirmResult.APPLIED, store.confirmProposal("chat", edit.id))
            val edited = store.read().notes.filter { it.id == manual.id || it.id == proposed.id }
            assertEquals(2, edited.size)
            assertTrue(StickyNoteReminderRules.dueNotes(edited, now).isEmpty())
            assertEquals(epoch(2026, 12, 24, 9), StickyNoteReminderRules.nextUpcoming(edited, now)?.triggerAt)
        } finally {
            TimeZone.setDefault(original)
            StickyNoteReminderEvents.clearAll()
        }
    }

    @Test
    fun contentChangeInvalidatesOldReminderButKeepsNextDeadline() = runBlocking {
        var now = epoch(2026, 12, 20, 10)
        val store = newStore(clock = { now })
        val due = epoch(2026, 12, 20, 18)
        val note = store.createManual("交报告", dueAt = due)
        val trigger = due - StickyNoteReminderRules.HOUR_BEFORE_LEAD_MS
        now = trigger
        val delivered = requireNotNull(store.claimReminderDelivery(note.id, trigger, now, zone))
        val launch = StickyNoteReminderLaunch(note.id, note.content, due, trigger, delivered.updatedAt)
        assertEquals(delivered, launch.currentNote(store.read()))

        val edited = requireNotNull(store.updateManual(note.id, "预约体检"))
        assertNull(launch.currentNote(store.read()))
        assertFalse(store.applyReminderSnooze(note.id, trigger, now + 60_000, now, zone, delivered.updatedAt))
        assertFalse(store.applyReminderMarkDone(note.id, trigger, now, zone, delivered.updatedAt))
        assertEquals(edited, store.read().notes.single())
        assertEquals(due, StickyNoteReminderRules.nextUpcoming(listOf(edited), now, zone)?.triggerAt)

        now = due
        val fresh = requireNotNull(store.claimReminderDelivery(note.id, due, now, zone))
        assertTrue(store.applyReminderMarkDone(note.id, due, now, zone, fresh.updatedAt))
        assertEquals(StickyNoteStatus.DONE, store.read().notes.single().status)
    }

    @Test
    fun storeAtomicReminderMethodsPreserveUpdatedAtAndAvoidSpuriousConflicts() = runBlocking {
        var now = epoch(2026, 12, 20, 10, 0)
        val dueAt = epoch(2026, 12, 20, 18, 0)
        val file = File(tempFolder.root, "store/sticky_notes.enc")
        val store = newStore(file = file, clock = { now })

        val created = store.createManual("提交月度总结", dueAt = dueAt)
        val initialUpdatedAt = created.updatedAt

        // Queue a pending EDIT proposal before background reminder fires
        val proposal = PendingNoteProposal(
            id = "prop-1",
            action = NoteProposalAction.EDIT,
            targetNoteId = created.id,
            expectedTargetUpdatedAt = initialUpdatedAt,
            proposedContent = "提交月度总结（附数据图）",
            conversationId = "c1",
        )
        store.queueProposals("c1", listOf(proposal))

        // Background HOUR_BEFORE reminder fires at 17:00 -> sets remindedAt WITHOUT bumping updatedAt!
        val hourBefore = epoch(2026, 12, 20, 17, 0)
        now = hourBefore + 5_000L
        val claimed = store.claimReminderDelivery(created.id, hourBefore, now, zone)
        assertNotNull(claimed)
        assertEquals(now, claimed!!.remindedAt)
        assertEquals(initialUpdatedAt, claimed.updatedAt)

        // Duplicate claim is rejected atomically
        assertNull(store.claimReminderDelivery(created.id, hourBefore, now + 1_000L, zone))

        // Rollback restores previous remindedAt (null) cleanly
        store.rollbackReminderDelivery(created.id, expectedRemindedAt = now, previousRemindedAt = null)
        assertNull(store.read().notes.single().remindedAt)

        // Re-claim succeeds after rollback
        val reclaimed = store.claimReminderDelivery(created.id, hourBefore, now + 2_000L, zone)
        assertNotNull(reclaimed)

        // Snooze +30m preserves dueAt AND does NOT bump updatedAt
        val snoozeUntil = now + 2_000L + StickyNoteReminderRules.SNOOZE_DURATION_MS
        assertTrue(store.applyReminderSnooze(created.id, hourBefore, snoozeUntil, now + 2_000L, zone, initialUpdatedAt))
        val afterSnooze = store.read().notes.single()
        assertEquals(dueAt, afterSnooze.dueAt)
        assertEquals(snoozeUntil, afterSnooze.snoozedUntil)
        assertEquals(initialUpdatedAt, afterSnooze.updatedAt)
        // Duplicate snooze on same trigger is rejected
        assertFalse(store.applyReminderSnooze(created.id, hourBefore, snoozeUntil + 60_000L, now + 3_000L, zone, initialUpdatedAt))

        // Tool cross-off using pre-reminder snapshot MUST NOT fail with read_required!
        // (Verify contentIdentity() equality on mutateFromTool and resolveCrossedNotesForBoard)
        assertEquals(created.contentIdentity(), afterSnooze.contentIdentity())
        assertEquals(
            listOf(afterSnooze.copy(status = StickyNoteStatus.DONE)),
            resolveCrossedNotesForBoard(
                crossedNotes = listOf(created.copy(status = StickyNoteStatus.DONE)),
                notes = listOf(afterSnooze.copy(status = StickyNoteStatus.DONE)),
            ),
        )

        // Pending proposal still applies cleanly without CONFLICT because updatedAt never bumped!
        assertEquals(NoteConfirmResult.APPLIED, store.confirmProposal("c1", "prop-1"))
        val afterConfirm = store.read().notes.single()
        // Content-only edit preserved remindedAt & snoozedUntil!
        assertEquals(reclaimed!!.remindedAt, afterConfirm.remindedAt)
        assertEquals(snoozeUntil, afterConfirm.snoozedUntil)

        // Changing dueAt via updateManual resets remindedAt & snoozedUntil
        val newDueAt = epoch(2026, 12, 21, 18, 0)
        val rescheduled = store.updateManual(created.id, afterConfirm.content, dueAt = newDueAt)!!
        assertNull(rescheduled.remindedAt)
        assertNull(rescheduled.snoozedUntil)

        // Old notification Mark Done action is rejected after dueAt reschedule
        assertFalse(store.applyReminderMarkDone(created.id, hourBefore, now + 10_000L, zone, initialUpdatedAt))

        // Deliver new AT_DUE and Mark Done
        now = newDueAt
        assertNotNull(store.claimReminderDelivery(created.id, newDueAt, now, zone))
        assertTrue(store.applyReminderMarkDone(created.id, newDueAt, now + 5_000L, zone, rescheduled.updatedAt))
        val finished = store.read().notes.single()
        assertEquals(StickyNoteStatus.DONE, finished.status)
        assertEquals(now + 5_000L, finished.remindedAt)
        assertNull(finished.snoozedUntil)
        assertTrue(finished.updatedAt > rescheduled.updatedAt)

        // setRemindersEnabled persists across reload and disables delivery claims
        store.setRemindersEnabled(false)
        val reloaded = newStore(file = file, clock = { now }).read()
        assertFalse(reloaded.remindersEnabled)

        // End-to-end mutateFromTool verification: background reminder delivery/snooze NEVER triggers read_required
        val store2 = newStore(file = File(tempFolder.root, "store/tool_identity.enc"), clock = { now })
        val due2 = now + 3 * 60 * 60_000L
        val original = store2.createManual("准备周会材料", dueAt = due2)
        val trigger2 = due2 - StickyNoteReminderRules.HOUR_BEFORE_LEAD_MS
        assertNotNull(store2.claimReminderDelivery(original.id, trigger2, trigger2 + 1_000L, zone))
        assertTrue(store2.applyReminderSnooze(original.id, trigger2, trigger2 + 31 * 60_000L, trigger2 + 1_000L, zone, original.updatedAt))
        val toolResult = store2.crossOffFromTool(original)
        assertEquals("completed", toolResult.status)
        assertEquals(StickyNoteStatus.DONE, store2.read().notes.single().status)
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

    @Test
    fun updateManualAndConfirmProposalOnOlderNoteSuppressPastLeadMilestonesWhileKeepingFutureOnes() = runBlocking {
        var now = epoch(2026, 12, 15, 10, 0)
        val store = newStore(file = File(tempFolder.root, "store/older_due_update.enc"), clock = { now })

        val manualNote = store.createManual("补开发票")
        val proposalNote = store.createManual("提交报销单")

        // 5 days later at 14:00, set dueAt = today 18:00 (4h from now).
        // Because createdAt was Dec 15, span >= 36h would produce DAY_BEFORE = Dec 19 18:00 (20h ago).
        // That already-past lead milestone must be suppressed so saving does NOT fire an immediate popup,
        // while HOUR_BEFORE (17:00) and AT_DUE (18:00) remain scheduled!
        now = epoch(2026, 12, 20, 14, 0)
        val todaySixPm = epoch(2026, 12, 20, 18, 0)
        val updatedManual = store.updateManual(manualNote.id, manualNote.content, dueAt = todaySixPm)!!
        assertTrue(StickyNoteReminderRules.dueNotes(listOf(updatedManual), now, zone).isEmpty())
        val nextManual = StickyNoteReminderRules.nextUpcoming(listOf(updatedManual), now, zone)
        assertEquals(StickyReminderMilestoneKind.HOUR_BEFORE, nextManual?.milestone?.kind)
        assertEquals(epoch(2026, 12, 20, 17, 0), nextManual?.triggerAt)

        // At 17:30, updating dueAt to 18:05 (35m away) suppresses both DAY_BEFORE and HOUR_BEFORE (17:05),
        // keeping AT_DUE (18:05) as next upcoming!
        now = epoch(2026, 12, 20, 17, 30)
        val sixOhFive = epoch(2026, 12, 20, 18, 5)
        val updatedNear = store.updateManual(manualNote.id, manualNote.content, dueAt = sixOhFive)!!
        assertTrue(StickyNoteReminderRules.dueNotes(listOf(updatedNear), now, zone).isEmpty())
        val nextNear = StickyNoteReminderRules.nextUpcoming(listOf(updatedNear), now, zone)
        assertEquals(StickyReminderMilestoneKind.AT_DUE, nextNear?.milestone?.kind)
        assertEquals(sixOhFive, nextNear?.triggerAt)

        // Same guarantee for confirmProposal(EDIT) adding a dueAt to an older note.
        now = epoch(2026, 12, 20, 14, 0)
        val editProposal = PendingNoteProposal(
            id = "p-old-due",
            action = NoteProposalAction.EDIT,
            targetNoteId = proposalNote.id,
            expectedTargetUpdatedAt = proposalNote.updatedAt,
            proposedContent = proposalNote.content,
            proposedDueAt = todaySixPm,
            conversationId = "c-old",
            createdAt = now,
        )
        store.queueProposals("c-old", listOf(editProposal))
        assertEquals(NoteConfirmResult.APPLIED, store.confirmProposal("c-old", editProposal.id))
        val confirmed = store.read().notes.first { it.id == proposalNote.id }
        assertTrue(StickyNoteReminderRules.dueNotes(listOf(confirmed), now, zone).isEmpty())
        val nextConfirmed = StickyNoteReminderRules.nextUpcoming(listOf(confirmed), now, zone)
        assertEquals(StickyReminderMilestoneKind.HOUR_BEFORE, nextConfirmed?.milestone?.kind)
        assertEquals(epoch(2026, 12, 20, 17, 0), nextConfirmed?.triggerAt)
    }
}
