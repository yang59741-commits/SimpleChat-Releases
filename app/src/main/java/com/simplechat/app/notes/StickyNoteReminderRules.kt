package com.simplechat.app.notes

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** 便签截止提醒的多阶段里程碑类型（不新增持久化字段，纯由 `createdAt / dueAt / remindedAt / snoozedUntil` 推导）。 */
enum class StickyReminderMilestoneKind {
    DAY_BEFORE,
    HOUR_BEFORE,
    AT_DUE,
    SNOOZE,
}

/** 单条便签的一个提醒触发点。 */
data class StickyReminderMilestone(
    val kind: StickyReminderMilestoneKind,
    val triggerAt: Long,
)

/** 一条待投递或即将到来的便签提醒快照。 */
data class StickyDueReminder(
    val note: StickyNote,
    val milestone: StickyReminderMilestone,
) {
    val triggerAt: Long get() = milestone.triggerAt
}

/** 展示时刻距离截止时间的 6 档临近度，用于驱动温和手账风文案与灵动岛短胶囊。 */
enum class StickyDeadlineUrgency {
    /** 剩余 > 6 小时：提前轻提醒 */
    EARLY,
    /** 剩余 20 分钟 .. 6 小时：临近温和催促 */
    APPROACHING,
    /** 剩余 0 .. 20 分钟：最后几分钟轻倒数 */
    IMMINENT,
    /** 到点后 0 .. 15 分钟内：准点陪伴确认 */
    DUE_NOW,
    /** 逾期 15 分钟 .. 3 小时：刚过点无压力提醒 */
    RECENTLY_OVERDUE,
    /** 逾期 > 3 小时：体贴无负担的重新安排建议 */
    LONG_OVERDUE,
}

/**
 * 便签截止提醒的纯 JVM 调度与里程碑规则（零 Android 依赖，供单测直接覆盖）。
 */
object StickyNoteReminderRules {

    const val MISSED_WINDOW_MS = 24L * 60 * 60 * 1000L
    const val SNOOZE_DURATION_MS = 30L * 60 * 1000L

    const val DAY_BEFORE_MIN_SPAN_MS = 36L * 60 * 60 * 1000L
    const val DAY_BEFORE_LEAD_MS = 24L * 60 * 60 * 1000L
    const val DAY_BEFORE_MIN_AFTER_CREATE_MS = 2L * 60 * 60 * 1000L
    const val DAY_BEFORE_MIN_BEFORE_DUE_MS = 6L * 60 * 60 * 1000L

    const val HOUR_BEFORE_MIN_SPAN_MS = 2L * 60 * 60 * 1000L
    const val HOUR_BEFORE_LEAD_MS = 60L * 60 * 1000L
    const val HOUR_BEFORE_MIN_AFTER_CREATE_MS = 15L * 60 * 1000L

    const val SNOOZE_SUPPRESS_WINDOW_MS = 15L * 60 * 1000L

    const val DAYTIME_START_HOUR = 9
    const val DAYTIME_END_HOUR = 21

    const val URGENCY_EARLY_MS = 6L * 60 * 60 * 1000L
    const val URGENCY_APPROACHING_MS = 20L * 60 * 1000L
    const val URGENCY_DUE_NOW_GRACE_MS = 15L * 60 * 1000L
    const val URGENCY_RECENTLY_OVERDUE_MS = 3L * 60 * 60 * 1000L

    /** 便签最终有效主触发时间：若延后时间晚于截止时间则取延后时间，否则取截止时间。 */
    fun effectiveTriggerAt(note: StickyNote): Long? =
        if (note.dueAt == null) null else note.snoozedUntil?.takeIf { it > note.dueAt } ?: note.dueAt

    /** 根据当前时间相对 `dueAt` 的距离判定 6 档临近度。 */
    fun urgencyFor(dueAt: Long, nowMs: Long): StickyDeadlineUrgency {
        val remainingMs = dueAt - nowMs
        return when {
            remainingMs > URGENCY_EARLY_MS -> StickyDeadlineUrgency.EARLY
            remainingMs > URGENCY_APPROACHING_MS -> StickyDeadlineUrgency.APPROACHING
            remainingMs > 0L -> StickyDeadlineUrgency.IMMINENT
            remainingMs >= -URGENCY_DUE_NOW_GRACE_MS -> StickyDeadlineUrgency.DUE_NOW
            remainingMs >= -URGENCY_RECENTLY_OVERDUE_MS -> StickyDeadlineUrgency.RECENTLY_OVERDUE
            else -> StickyDeadlineUrgency.LONG_OVERDUE
        }
    }

    /** 将「提前一天」提醒钳制在舒适白天时段 `[09:00, 21:00]`，避免深夜打扰。 */
    fun clampToDaytime(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val zoned = Instant.ofEpochMilli(epochMs).atZone(zone)
        val localTime = zoned.toLocalTime()
        val earliest = LocalTime.of(DAYTIME_START_HOUR, 0)
        val latest = LocalTime.of(DAYTIME_END_HOUR, 0)
        val clamped = when {
            localTime.isBefore(earliest) -> earliest
            localTime.isAfter(latest) -> latest
            else -> return epochMs
        }
        return zoned.toLocalDate().atTime(clamped).atZone(zone).toInstant().toEpochMilli()
    }

    /** 仅基于 `createdAt / dueAt` 计算基础里程碑（不含 snooze 覆盖），用于校验已投递通知的合法性。 */
    internal fun baseMilestonesFor(
        note: StickyNote,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<StickyReminderMilestone> {
        if (note.status != StickyNoteStatus.ACTIVE) return emptyList()
        val dueAt = note.dueAt ?: return emptyList()
        if (dueAt < note.createdAt) return emptyList()
        val span = dueAt - note.createdAt
        val result = mutableListOf<StickyReminderMilestone>()

        if (span >= DAY_BEFORE_MIN_SPAN_MS) {
            val candidate = clampToDaytime(dueAt - DAY_BEFORE_LEAD_MS, zone)
            if (candidate >= note.createdAt + DAY_BEFORE_MIN_AFTER_CREATE_MS &&
                candidate <= dueAt - DAY_BEFORE_MIN_BEFORE_DUE_MS
            ) {
                result += StickyReminderMilestone(StickyReminderMilestoneKind.DAY_BEFORE, candidate)
            }
        }

        if (span >= HOUR_BEFORE_MIN_SPAN_MS) {
            val candidate = dueAt - HOUR_BEFORE_LEAD_MS
            if (candidate >= note.createdAt + HOUR_BEFORE_MIN_AFTER_CREATE_MS) {
                result += StickyReminderMilestone(StickyReminderMilestoneKind.HOUR_BEFORE, candidate)
            }
        }

        result += StickyReminderMilestone(StickyReminderMilestoneKind.AT_DUE, dueAt)
        return result.sortedWith(compareBy<StickyReminderMilestone> { it.triggerAt }.thenBy { it.kind.ordinal })
    }

    /**
     * 计算单条活跃便签当前适用的全部多阶段触发点（含 `DAY_BEFORE` / `HOUR_BEFORE` / `AT_DUE` / `SNOOZE`）。
     *
     * - `snoozedUntil >= dueAt` 时取代 `AT_DUE`；
     * - `snoozedUntil < dueAt` 时在 `snoozedUntil` 提醒，并仅在距 `dueAt` 仍 > 15 分钟时保留 `AT_DUE`；
     * - 同样避免与已被推迟覆盖的 `DAY_BEFORE` / `HOUR_BEFORE` 在 15 分钟内重复打扰。
     */
    fun milestonesFor(
        note: StickyNote,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<StickyReminderMilestone> {
        if (note.status != StickyNoteStatus.ACTIVE) return emptyList()
        val dueAt = note.dueAt ?: return emptyList()
        val snoozed = note.snoozedUntil
        val result = mutableListOf<StickyReminderMilestone>()

        for (base in baseMilestonesFor(note, zone)) {
            val keep = when (base.kind) {
                StickyReminderMilestoneKind.AT_DUE ->
                    snoozed == null || (snoozed < dueAt && dueAt - snoozed > SNOOZE_SUPPRESS_WINDOW_MS)
                StickyReminderMilestoneKind.DAY_BEFORE,
                StickyReminderMilestoneKind.HOUR_BEFORE,
                -> snoozed == null || snoozed < base.triggerAt - SNOOZE_SUPPRESS_WINDOW_MS
                StickyReminderMilestoneKind.SNOOZE -> true
            }
            if (keep) result += base
        }

        if (snoozed != null && snoozed > (note.remindedAt ?: Long.MIN_VALUE)) {
            result += StickyReminderMilestone(StickyReminderMilestoneKind.SNOOZE, snoozed)
        }

        return result.sortedWith(compareBy<StickyReminderMilestone> { it.triggerAt }.thenBy { it.kind.ordinal })
    }

    /** 单个里程碑是否仍处于待触达状态（未提醒过且位于 24h 补发窗口内）。 */
    fun isPendingMilestone(note: StickyNote, triggerAt: Long, nowMs: Long): Boolean {
        if (note.status != StickyNoteStatus.ACTIVE || note.dueAt == null) return false
        val last = note.remindedAt
        if (last != null && last >= triggerAt) return false
        return triggerAt >= nowMs - MISSED_WINDOW_MS
    }

    /** 返回该便签全部尚未触达且在 24h 窗口内的里程碑（按时间升序）。 */
    fun pendingMilestones(
        note: StickyNote,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<StickyReminderMilestone> =
        milestonesFor(note, zone).filter { isPendingMilestone(note, it.triggerAt, nowMs) }

    /** 该便签是否仍有至少一个待触达里程碑。 */
    fun isPending(
        note: StickyNote,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean = pendingMilestones(note, nowMs, zone).isNotEmpty()

    /**
     * 折叠规则：若同一便签有多个里程碑同时 `<= nowMs`（如关机/Doze 跨越了提前一小时与截止时刻），
     * 仅返回最晚的那个已到点里程碑，避免用户被连弹多条通知。
     */
    fun latestDueMilestone(
        note: StickyNote,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): StickyReminderMilestone? =
        pendingMilestones(note, nowMs, zone)
            .filter { it.triggerAt <= nowMs }
            .maxWithOrNull(compareBy<StickyReminderMilestone> { it.triggerAt }.thenBy { it.kind.ordinal })

    /** 所有当前已到点、待投递的便签（每条便签折叠为最新已到点里程碑），按 `trigger ASC, updatedAt DESC, id ASC`。 */
    fun dueNotes(
        notes: List<StickyNote>,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<StickyDueReminder> =
        notes.mapNotNull { note ->
            latestDueMilestone(note, nowMs, zone)?.let { StickyDueReminder(note, it) }
        }.sortedWith(
            compareBy<StickyDueReminder> { it.triggerAt }
                .thenByDescending { it.note.updatedAt }
                .thenBy { it.note.id },
        )

    /** 距离此刻最近的下一条未来待触达提醒（供 AlarmManager 精确排程）。 */
    fun nextUpcoming(
        notes: List<StickyNote>,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): StickyDueReminder? =
        notes.mapNotNull { note ->
            pendingMilestones(note, nowMs, zone)
                .firstOrNull { it.triggerAt > nowMs }
                ?.let { StickyDueReminder(note, it) }
        }.minWithOrNull(
            compareBy<StickyDueReminder> { it.triggerAt }
                .thenByDescending { it.note.updatedAt }
                .thenBy { it.note.id },
        )

    /**
     * 修改既有便签的 `dueAt` 时计算初始 `remindedAt`：
     * - 若所有里程碑均晚于 `nowMs`，保持 `null`；
     * - 若因便签 `createdAt` 较早或新设时间已过导致存在 `triggerAt <= nowMs` 的历史里程碑，
     *   写入 `nowMs` 抑制这些保存前就已过期的里程碑，避免用户刚保存便签就被立刻弹窗打扰，
     *   同时完全保留 `triggerAt > nowMs` 的未来里程碑。
     */
    internal fun initialRemindedAtForDueChange(
        noteWithNewDue: StickyNote,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Long? {
        if (noteWithNewDue.dueAt == null) return null
        val normalized = noteWithNewDue.copy(remindedAt = null, snoozedUntil = null)
        val hasPastMilestone = baseMilestonesFor(normalized, zone).any { it.triggerAt <= nowMs }
        return if (hasPastMilestone) nowMs else null
    }

    /** 校验通知或弹窗动作携带的 `expectedTriggerAt` 是否对应当前便签已投递的有效提醒（防旧通知误操作）。 */
    fun matchesDeliveredTrigger(
        note: StickyNote,
        expectedTriggerAt: Long,
        expectedUpdatedAt: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        if (note.updatedAt != expectedUpdatedAt || note.status != StickyNoteStatus.ACTIVE || note.dueAt == null) return false
        val remindedAt = note.remindedAt ?: return false
        // 投递可能延迟。用实际投递时刻重算当时折叠后的最后一个触发点，排除旧阶段。
        return latestDueMilestone(note.copy(remindedAt = null), remindedAt, zone)?.triggerAt == expectedTriggerAt
    }

    fun notificationTag(noteId: String, triggerAt: Long): String = "sticky_note:$noteId:$triggerAt"
}
