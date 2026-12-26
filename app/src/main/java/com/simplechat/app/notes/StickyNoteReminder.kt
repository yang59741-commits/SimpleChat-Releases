package com.simplechat.app.notes

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.simplechat.app.App
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.medication.MedicationReminder
import com.simplechat.app.system.LiveUpdatePlanner
import com.simplechat.app.system.LiveUpdates
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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

/** 已根据当前临近度解析好的温和提醒文案与灵动岛胶囊短语。 */
data class StickyReminderPromptCopy(
    val urgency: StickyDeadlineUrgency,
    val headline: String,
    val message: String,
    val chipText: String,
    val relativeDuration: String,
)

/**
 * 依据靠近截止时间的远近生成自然、非机器化的温和文案、人性化时长与灵动岛短胶囊。
 */
object StickyNoteReminderCopy {

    private val FMT_SAME_YEAR: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
    private val FMT_FULL: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    /** 稳定确定性的文案池索引：同一条便签在同一档位和同一天内保持一致，跨便签/跨天自然轮换。 */
    fun variantIndex(
        noteId: String,
        urgency: StickyDeadlineUrgency,
        nowMs: Long,
        poolSize: Int,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Int {
        if (poolSize <= 1) return 0
        val dayBucket = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().toEpochDay().toInt()
        val seed = noteId.hashCode() xor (urgency.ordinal * 31) xor dayBucket
        return Math.floorMod(seed, poolSize)
    }

    /** 人性化相对时长（口语自然表达，绝不输出冰冷秒数或 ISO 时间戳）。 */
    fun formatRelativeDuration(absDeltaMs: Long, isCjk: Boolean): String {
        val delta = absDeltaMs.coerceAtLeast(0L)
        return when {
            delta < 60_000L -> if (isCjk) "不到 1 分钟" else "under a minute"
            delta < 55L * 60_000L -> {
                val mins = ((delta + 30_000L) / 60_000L).coerceAtLeast(1L)
                if (isCjk) "$mins 分钟" else if (mins == 1L) "1 minute" else "$mins minutes"
            }
            delta < 75L * 60_000L -> if (isCjk) "约 1 小时" else "about an hour"
            delta < 3L * 60 * 60_000L -> {
                val halfHours = ((delta + 15L * 60_000L) / (30L * 60_000L)).toInt()
                when (halfHours) {
                    3 -> if (isCjk) "约 1 个半小时" else "about 1.5 hours"
                    4 -> if (isCjk) "约 2 小时" else "about 2 hours"
                    5 -> if (isCjk) "约 2 个半小时" else "about 2.5 hours"
                    else -> if (isCjk) "约 3 小时" else "about 3 hours"
                }
            }
            delta < 23L * 60 * 60_000L -> {
                val hours = ((delta + 30L * 60_000L) / (60L * 60_000L)).coerceAtLeast(3L)
                if (isCjk) "约 $hours 小时" else "about $hours hours"
            }
            delta < 30L * 60 * 60_000L -> if (isCjk) "约 1 天" else "about a day"
            delta < 42L * 60 * 60_000L -> if (isCjk) "1 天多" else "over a day"
            else -> {
                val days = ((delta + 12L * 60 * 60_000L) / (24L * 60 * 60_000L)).coerceAtLeast(2L)
                if (isCjk) "约 $days 天" else "about $days days"
            }
        }
    }

    /** 随临近度自适应的 Android 16 灵动岛 / 超级岛短胶囊文本（严格保证 `<= 10` 字符）。 */
    fun shortChipText(
        dueAt: Long,
        nowMs: Long,
        isCjk: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val remainingMs = dueAt - nowMs
        val urgency = StickyNoteReminderRules.urgencyFor(dueAt, nowMs)
        val raw = when (urgency) {
            StickyDeadlineUrgency.EARLY -> {
                val dueDate = Instant.ofEpochMilli(dueAt).atZone(zone).toLocalDate()
                val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
                when {
                    dueDate == today -> if (isCjk) "今天截止" else "Due today"
                    dueDate == today.plusDays(1) -> if (isCjk) "明天截止" else "Due tmrw"
                    else -> if (isCjk) "快要截止" else "Due soon"
                }
            }
            StickyDeadlineUrgency.APPROACHING -> {
                if (remainingMs >= 50L * 60_000L) {
                    val hours = ((remainingMs + 30L * 60_000L) / (60L * 60_000L)).coerceAtLeast(1L)
                    if (isCjk) "剩约${hours}小时" else "${hours}h left"
                } else {
                    val mins = ((remainingMs + 30_000L) / 60_000L).coerceIn(21L, 49L)
                    if (isCjk) "剩${mins}分" else "${mins}m left"
                }
            }
            StickyDeadlineUrgency.IMMINENT -> {
                if (remainingMs >= 2L * 60_000L) {
                    val mins = ((remainingMs + 30_000L) / 60_000L).coerceIn(2L, 20L)
                    if (isCjk) "剩${mins}分" else "${mins}m left"
                } else {
                    if (isCjk) "马上截止" else "Almost due"
                }
            }
            StickyDeadlineUrgency.DUE_NOW -> if (isCjk) "到点啦" else "Due now"
            StickyDeadlineUrgency.RECENTLY_OVERDUE -> if (isCjk) "刚过点" else "Just past"
            StickyDeadlineUrgency.LONG_OVERDUE -> if (isCjk) "已过点" else "Overdue"
        }
        return LiveUpdatePlanner.sanitizeChipText(raw, maxChars = 10)
    }

    internal fun formatDueDateTime(
        dueAt: Long,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val target = Instant.ofEpochMilli(dueAt).atZone(zone)
        val currentYear = Instant.ofEpochMilli(nowMs).atZone(zone).year
        return target.format(if (target.year == currentYear) FMT_SAME_YEAR else FMT_FULL)
    }

    /** 结合当前应用语言与临近度解析完整文案，供系统通知、灵动岛与 App 内弹窗共用。 */
    fun resolve(
        context: Context,
        noteId: String,
        dueAt: Long,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): StickyReminderPromptCopy {
        val textCtx = LocaleHelper.localizedContext(context)
        val locale = textCtx.resources.configuration.locales[0] ?: java.util.Locale.getDefault()
        val isCjk = runCatching { textCtx.resources.getBoolean(R.bool.ui_is_cjk) }
            .getOrElse { locale.language == "zh" }
        val urgency = StickyNoteReminderRules.urgencyFor(dueAt, nowMs)
        val duration = formatRelativeDuration(abs(dueAt - nowMs), isCjk)

        val (titlesRes, messagesRes) = when (urgency) {
            StickyDeadlineUrgency.EARLY ->
                R.array.sticky_reminder_early_titles to R.array.sticky_reminder_early_messages
            StickyDeadlineUrgency.APPROACHING ->
                R.array.sticky_reminder_approaching_titles to R.array.sticky_reminder_approaching_messages
            StickyDeadlineUrgency.IMMINENT ->
                R.array.sticky_reminder_imminent_titles to R.array.sticky_reminder_imminent_messages
            StickyDeadlineUrgency.DUE_NOW ->
                R.array.sticky_reminder_due_now_titles to R.array.sticky_reminder_due_now_messages
            StickyDeadlineUrgency.RECENTLY_OVERDUE ->
                R.array.sticky_reminder_recently_overdue_titles to R.array.sticky_reminder_recently_overdue_messages
            StickyDeadlineUrgency.LONG_OVERDUE ->
                R.array.sticky_reminder_long_overdue_titles to R.array.sticky_reminder_long_overdue_messages
        }
        val titles = textCtx.resources.getStringArray(titlesRes)
        val messages = textCtx.resources.getStringArray(messagesRes)
        val idx = variantIndex(noteId, urgency, nowMs, minOf(titles.size, messages.size), zone)
        val headline = titles[idx]
        val template = messages[idx]
        val message = if ("%1\$s" in template) String.format(locale, template, duration) else template
        val chip = shortChipText(dueAt, nowMs, isCjk, zone)

        return StickyReminderPromptCopy(
            urgency = urgency,
            headline = headline,
            message = message,
            chipText = chip,
            relativeDuration = duration,
        )
    }
}

/** 从便签提醒通知或前台事件唤醒 App 内截止弹窗的数据载荷。 */
data class StickyNoteReminderLaunch(
    val noteId: String,
    val content: String,
    val dueAt: Long,
    val triggerAt: Long,
    val noteUpdatedAt: Long,
) {
    fun currentNote(state: StickyNoteState): StickyNote? {
        if (!state.remindersEnabled) return null
        return state.notes.firstOrNull {
            it.id == noteId && it.dueAt == dueAt &&
                StickyNoteReminderRules.matchesDeliveredTrigger(it, triggerAt, noteUpdatedAt)
        }
    }
}

/** 进程内前台弹窗事件总线：App 在前台时到点的便签提醒直接弹出手账风弹窗。 */
object StickyNoteReminderEvents {
    private val _pending = MutableStateFlow<List<StickyNoteReminderLaunch>>(emptyList())
    val pending: StateFlow<List<StickyNoteReminderLaunch>> = _pending.asStateFlow()

    internal fun firstCurrent(
        events: List<StickyNoteReminderLaunch>,
        state: StickyNoteState,
    ): Pair<StickyNoteReminderLaunch, StickyNote>? = events.firstNotNullOfOrNull { event ->
        event.currentNote(state)?.let { event to it }
    }

    fun emit(launch: StickyNoteReminderLaunch, bringToFront: Boolean = false) {
        _pending.update { list ->
            val others = list.filterNot { it.noteId == launch.noteId }
            if (bringToFront) listOf(launch) + others else others + launch
        }
    }

    fun discardStale(state: StickyNoteState) {
        _pending.update { list -> list.filter { it.currentNote(state) != null } }
    }

    fun dismiss(noteId: String, triggerAt: Long? = null) {
        _pending.update { list ->
            list.filterNot { item ->
                item.noteId == noteId && (triggerAt == null || item.triggerAt == triggerAt)
            }
        }
    }

    fun dismissForNote(noteId: String) = dismiss(noteId, triggerAt = null)

    fun clearAll() {
        _pending.value = emptyList()
    }
}

/**
 * 便签截止提醒调度器、弹窗通知构建器与 Android 16+ 灵动岛（超级岛）实时活动集成。
 */
object StickyNoteReminderScheduler {

    internal const val ACTION_DUE = "com.simplechat.app.notes.REMINDER_DUE"
    internal const val ACTION_MARK_DONE = "com.simplechat.app.notes.REMINDER_MARK_DONE"
    internal const val ACTION_SNOOZE = "com.simplechat.app.notes.REMINDER_SNOOZE"
    internal const val ACTION_DISMISS = "com.simplechat.app.notes.REMINDER_DISMISS"

    internal const val EXTRA_NOTE_ID = "sticky_note_id"
    internal const val EXTRA_TRIGGER_AT = "sticky_note_trigger_at"
    internal const val EXTRA_NOTE_UPDATED_AT = "com.simplechat.app.extra.STICKY_NOTE_UPDATED_AT"

    private const val EXTRA_LAUNCH_NOTE_ID = "com.simplechat.app.extra.STICKY_NOTE_REMINDER_ID"
    private const val EXTRA_LAUNCH_CONTENT = "com.simplechat.app.extra.STICKY_NOTE_REMINDER_CONTENT"
    private const val EXTRA_LAUNCH_DUE_AT = "com.simplechat.app.extra.STICKY_NOTE_REMINDER_DUE_AT"
    private const val EXTRA_LAUNCH_TRIGGER_AT = "com.simplechat.app.extra.STICKY_NOTE_REMINDER_TRIGGER_AT"

    const val CHANNEL_ID = "sticky_note_deadline"
    private const val ALARM_REQUEST_CODE = 2601
    private const val NOTIFICATION_ID = 2610
    private const val ACCENT_COLOR = 0xFFE07A4F.toInt()
    private const val PROMOTED_TIMEOUT_MS = 6L * 60 * 60 * 1000L

    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scheduling = Mutex()

    @Volatile
    private var appInForeground: Boolean = false

    @Volatile
    private var channelLocale: String? = null

    fun setAppForeground(foreground: Boolean) {
        appInForeground = foreground
    }

    fun init(context: Context) {
        ensureChannel(context)
        syncAsync(context)
    }

    fun syncAsync(context: Context) {
        val app = context.applicationContext
        syncScope.launch {
            runCatching { sync(app) }
        }
    }

    suspend fun sync(context: Context) = scheduling.withLock { syncLocked(context) }

    private suspend fun syncLocked(context: Context) {
        val app = context.applicationContext
        val alarm = app.getSystemService(AlarmManager::class.java) ?: return
        val container = (app as? App)?.container ?: return
        val store = container.stickyNoteStore
        var state = runCatching { store.read() }.getOrNull() ?: return

        if (!state.remindersEnabled) {
            alarm.cancel(alarmIntent(app))
            StickyNoteReminderEvents.clearAll()
            return
        }

        val zone = ZoneId.systemDefault()
        StickyNoteReminderEvents.discardStale(state)
        val canPostSystem = canNotify(app)
        val foreground = appInForeground

        if (!canPostSystem && !foreground) {
            alarm.cancel(alarmIntent(app))
            return
        }

        val now = System.currentTimeMillis()
        val dueList = StickyNoteReminderRules.dueNotes(state.notes, now, zone)
        if (dueList.isNotEmpty()) {
            val liveUpdatesEnabled = runCatching {
                container.settingsStore.currentOrNull()?.liveUpdatesEnabled
                    ?: container.settingsStore.flow.first().liveUpdatesEnabled
            }.getOrDefault(true)
            for (item in dueList) {
                val previousRemindedAt = item.note.remindedAt
                val deliveryNow = System.currentTimeMillis()
                val claimed = store.claimReminderDelivery(
                    noteId = item.note.id,
                    expectedTriggerAt = item.triggerAt,
                    nowMs = deliveryNow,
                    zone = zone,
                ) ?: continue
                val dueAt = claimed.dueAt ?: item.triggerAt
                val launch = StickyNoteReminderLaunch(
                    noteId = claimed.id,
                    content = claimed.content,
                    dueAt = dueAt,
                    triggerAt = item.triggerAt,
                    noteUpdatedAt = claimed.updatedAt,
                )
                var delivered = false
                if (canNotify(app)) {
                    if (showNotification(app, claimed, item.triggerAt, deliveryNow, liveUpdatesEnabled, zone)) {
                        delivered = true
                    }
                }
                if (appInForeground) {
                    StickyNoteReminderEvents.emit(launch)
                    delivered = true
                }
                // 认领与实际投递之间用户可能已经编辑了便签，写入时还撤不掉尚未发出的提醒。
                if (delivered && launch.currentNote(store.flow.value) == null) {
                    StickyNoteReminderEvents.dismiss(claimed.id, item.triggerAt)
                    dismissNotification(app, claimed.id, item.triggerAt)
                } else if (!delivered) {
                    runCatching {
                        store.rollbackReminderDelivery(
                            noteId = claimed.id,
                            expectedRemindedAt = deliveryNow,
                            previousRemindedAt = previousRemindedAt,
                        )
                    }
                }
            }
            state = runCatching { store.read() }.getOrNull() ?: return
        }

        val next = StickyNoteReminderRules.nextUpcoming(state.notes, System.currentTimeMillis(), zone)
        if (!state.remindersEnabled || next == null) {
            alarm.cancel(alarmIntent(app))
            return
        }

        val intent = alarmIntent(app)
        if (MedicationReminder.canScheduleExact(app)) {
            try {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.triggerAt, intent)
            } catch (_: SecurityException) {
                alarm.setWindow(AlarmManager.RTC_WAKEUP, next.triggerAt, 10 * 60_000L, intent)
            }
        } else {
            alarm.setWindow(AlarmManager.RTC_WAKEUP, next.triggerAt, 10 * 60_000L, intent)
        }
    }

    internal fun canNotify(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return manager.areNotificationsEnabled() && MedicationReminder.canPostNotifications(context) &&
            manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    internal fun showNotification(
        context: Context,
        note: StickyNote,
        triggerAt: Long,
        nowMs: Long = System.currentTimeMillis(),
        liveUpdatesEnabled: Boolean = true,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        ensureChannel(context)
        if (!canNotify(context)) return false
        val dueAt = note.dueAt ?: return false
        val text = LocaleHelper.localizedContext(context)
        val copy = StickyNoteReminderCopy.resolve(context, note.id, dueAt, nowMs, zone)
        val formattedDue = StickyNoteReminderCopy.formatDueDateTime(dueAt, nowMs, zone)
        val dueLine = text.getString(
            if (dueAt < nowMs) R.string.sticky_board_due_overdue else R.string.sticky_board_due_label,
            formattedDue,
        )
        val expandedBody = "${note.content}\n\n${copy.message}\n$dueLine"

        val identity = Uri.Builder()
            .scheme("simplechat")
            .authority("sticky-note-reminder")
            .appendPath(note.id)
            .appendPath(triggerAt.toString())
            .appendPath(note.updatedAt.toString())
            .build()

        val openIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent(context, MainActivity::class.java)
                .setData(identity)
                .putExtra(EXTRA_LAUNCH_NOTE_ID, note.id)
                .putExtra(EXTRA_LAUNCH_CONTENT, note.content)
                .putExtra(EXTRA_LAUNCH_DUE_AT, dueAt)
                .putExtra(EXTRA_LAUNCH_TRIGGER_AT, triggerAt)
                .putExtra(EXTRA_NOTE_UPDATED_AT, note.updatedAt)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        fun actionIntent(action: String) = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID,
            Intent(context, StickyNoteReminderReceiver::class.java)
                .setData(identity)
                .setAction(action)
                .putExtra(EXTRA_NOTE_ID, note.id)
                .putExtra(EXTRA_TRIGGER_AT, triggerAt)
                .putExtra(EXTRA_NOTE_UPDATED_AT, note.updatedAt),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val smallIconRes = LiveUpdates.drawableForBadge(LiveUpdatePlanner.badgeForStickyNoteReminder())
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(smallIconRes)
            .setColor(ACCENT_COLOR)
            .setContentTitle(copy.headline)
            .setContentText(note.content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expandedBody))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .addAction(0, text.getString(R.string.sticky_reminder_action_done), actionIntent(ACTION_MARK_DONE))
            .addAction(0, text.getString(R.string.sticky_reminder_action_snooze), actionIntent(ACTION_SNOOZE))

        // Android 16+ 灵动岛 / 超级岛实时活动晋升（严禁 setColorized / BigPictureStyle / RemoteViews）。
        if (LiveUpdates.shouldPromoteStickyNoteReminder(context, liveUpdatesEnabled)) {
            builder
                .setOngoing(true)
                .setRequestPromotedOngoing(true)
                .setShortCriticalText(copy.chipText)
                .setTimeoutAfter(PROMOTED_TIMEOUT_MS)
                .addAction(0, text.getString(R.string.sticky_reminder_action_dismiss), actionIntent(ACTION_DISMISS))
        }

        return try {
            NotificationManagerCompat.from(context)
                .notify(StickyNoteReminderRules.notificationTag(note.id, triggerAt), NOTIFICATION_ID, builder.build())
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun dismissNotification(context: Context, noteId: String, triggerAt: Long) {
        NotificationManagerCompat.from(context)
            .cancel(StickyNoteReminderRules.notificationTag(noteId, triggerAt), NOTIFICATION_ID)
    }

    fun dismissAllForNote(context: Context, noteId: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val prefix = "sticky_note:$noteId:"
        runCatching {
            manager.activeNotifications
                .filter { it.id == NOTIFICATION_ID && it.tag?.startsWith(prefix) == true }
                .forEach { manager.cancel(it.tag, it.id) }
        }
    }

    fun consumeLaunch(intent: Intent?): StickyNoteReminderLaunch? {
        val id = intent?.getStringExtra(EXTRA_LAUNCH_NOTE_ID)?.takeIf { it.isNotBlank() } ?: return null
        val content = intent.getStringExtra(EXTRA_LAUNCH_CONTENT).orEmpty()
        val dueAt = intent.getLongExtra(EXTRA_LAUNCH_DUE_AT, 0L)
        val triggerAt = intent.getLongExtra(EXTRA_LAUNCH_TRIGGER_AT, dueAt)
        val updatedAt = intent.getLongExtra(EXTRA_NOTE_UPDATED_AT, Long.MIN_VALUE)
        intent.removeExtra(EXTRA_LAUNCH_NOTE_ID)
        intent.removeExtra(EXTRA_LAUNCH_CONTENT)
        intent.removeExtra(EXTRA_LAUNCH_DUE_AT)
        intent.removeExtra(EXTRA_LAUNCH_TRIGGER_AT)
        intent.removeExtra(EXTRA_NOTE_UPDATED_AT)
        if (dueAt <= 0L || updatedAt == Long.MIN_VALUE) return null
        return StickyNoteReminderLaunch(
            noteId = id,
            content = content,
            dueAt = dueAt,
            triggerAt = triggerAt,
            noteUpdatedAt = updatedAt,
        )
    }

    @Synchronized
    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val text = LocaleHelper.localizedContext(context)
        val locale = text.resources.configuration.locales.toLanguageTags()
        if (channelLocale == locale && manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            text.getString(R.string.sticky_reminder_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = text.getString(R.string.sticky_reminder_channel_desc)
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
        channelLocale = locale
    }

    private fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        ALARM_REQUEST_CODE,
        Intent(context, StickyNoteReminderReceiver::class.java)
            .setAction(ACTION_DUE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

/**
 * 便签截止提醒广播接收器：
 * - 零网络请求，直接在 `goAsync()` + IO 协程内完成认领、弹窗通知与下一次排程；
 * - 处理到点触发、通知内「已完成 / 30分钟后 / 收起」操作及开机/改时/改时区/升级/通知权限变更事件。
 */
class StickyNoteReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    StickyNoteReminderScheduler.ACTION_MARK_DONE,
                    StickyNoteReminderScheduler.ACTION_SNOOZE -> {
                        val id = intent.getStringExtra(StickyNoteReminderScheduler.EXTRA_NOTE_ID) ?: return@launch
                        if (!intent.hasExtra(StickyNoteReminderScheduler.EXTRA_TRIGGER_AT)) return@launch
                        if (!intent.hasExtra(StickyNoteReminderScheduler.EXTRA_NOTE_UPDATED_AT)) return@launch
                        val triggerAt = intent.getLongExtra(StickyNoteReminderScheduler.EXTRA_TRIGGER_AT, 0L)
                        val updatedAt = intent.getLongExtra(StickyNoteReminderScheduler.EXTRA_NOTE_UPDATED_AT, 0L)
                        val store = (app as? App)?.container?.stickyNoteStore ?: return@launch
                        val applied = try {
                            if (intent.action == StickyNoteReminderScheduler.ACTION_MARK_DONE) {
                                store.applyReminderMarkDone(id, triggerAt, expectedUpdatedAt = updatedAt)
                            } else {
                                val now = System.currentTimeMillis()
                                store.applyReminderSnooze(
                                    id, triggerAt, now + StickyNoteReminderRules.SNOOZE_DURATION_MS, now,
                                    expectedUpdatedAt = updatedAt,
                                )
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            android.util.Log.w("StickyNoteReminder", "Could not save reminder action", error)
                            showActionFeedback(app, R.string.sticky_reminder_save_failed)
                            return@launch
                        }
                        StickyNoteReminderScheduler.dismissNotification(app, id, triggerAt)
                        StickyNoteReminderEvents.dismiss(id, triggerAt)
                        if (!applied) showActionFeedback(app, R.string.sticky_reminder_outdated)
                        StickyNoteReminderScheduler.sync(app)
                    }

                    StickyNoteReminderScheduler.ACTION_DISMISS -> {
                        val id = intent.getStringExtra(StickyNoteReminderScheduler.EXTRA_NOTE_ID) ?: return@launch
                        if (!intent.hasExtra(StickyNoteReminderScheduler.EXTRA_TRIGGER_AT)) return@launch
                        val triggerAt = intent.getLongExtra(StickyNoteReminderScheduler.EXTRA_TRIGGER_AT, 0L)
                        StickyNoteReminderScheduler.dismissNotification(app, id, triggerAt)
                        StickyNoteReminderEvents.dismiss(id, triggerAt)
                    }

                    StickyNoteReminderScheduler.ACTION_DUE,
                    Intent.ACTION_BOOT_COMPLETED,
                    Intent.ACTION_TIME_CHANGED,
                    Intent.ACTION_TIMEZONE_CHANGED,
                    Intent.ACTION_MY_PACKAGE_REPLACED,
                    NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED,
                    NotificationManager.ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED,
                    -> {
                        StickyNoteReminderScheduler.sync(app)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("StickyNoteReminder", "Could not process sticky note reminder event", error)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun showActionFeedback(context: Context, message: Int) = withContext(Dispatchers.Main) {
        val text = LocaleHelper.localizedContext(context).getString(message)
        android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
    }
}
