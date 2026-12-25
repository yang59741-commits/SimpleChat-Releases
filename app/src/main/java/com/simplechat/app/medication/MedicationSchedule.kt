package com.simplechat.app.medication

import androidx.compose.runtime.Immutable
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 每日事宜打卡的纯逻辑：几点提醒、打卡算哪一天、连续了几天、有没有逾期、激励统计。
 *
 * 不碰 Android API，便于单测（见 `MedicationScheduleTest`）。
 */
object MedicationSchedule {

    /** 跳过目标设置时使用的打卡起点，提醒仍默认关闭。 */
    val REMINDER_TIME: LocalTime = LocalTime.of(9, 0)

    /** 同一时刻结束前一天的打卡、开启全天打卡并允许准备当天奖励图。 */
    val DAY_BOUNDARY: LocalTime = LocalTime.of(3, 0)

    /** 默认的最晚补打卡时限（小时）：过了打卡时间这么久还没打卡，这一次就不能再补了。 */
    const val DEFAULT_GRACE_HOURS = 12

    /** 定时打卡的延迟上限，全天模式直接按打卡日换日。 */
    const val MIN_GRACE_HOURS = 1
    const val MAX_GRACE_HOURS = 12

    /** 设置里可选的时限（小时）。 */
    val GRACE_OPTIONS: List<Int> = (MIN_GRACE_HOURS..MAX_GRACE_HOURS).toList()

    /** 连续天数的里程碑。达到时打卡页和聊天里都会庆祝一下。 */
    val MILESTONES: List<Int> = listOf(3, 7, 14, 21, 30, 60, 100, 180, 365)

    /** [now] 之后（严格晚于）最近的一次提醒时刻。按 [now] 的时区计算，夏令时由 java.time 处理。 */
    fun nextTrigger(now: ZonedDateTime, time: LocalTime = REMINDER_TIME): ZonedDateTime {
        val date = now.toLocalDate()
        val today = triggerOn(date, time, now.zone)
        return if (today.isAfter(now)) today else triggerOn(date.plusDays(1), time, now.zone)
    }

    private fun triggerOn(date: LocalDate, time: LocalTime, zone: ZoneId): ZonedDateTime {
        val requested = date.atTime(time)
        val actual = requested.atZone(zone)
        // 夏令时跳过 02:00–02:59 时，默认顺延会把 02:30 移到截止后的 03:30。
        // 只在顺延会跨过换日点时反向平移同样的时差，仍给前一天留出打卡时间。
        if (time < DAY_BOUNDARY && !actual.isBefore(preparationAt(date, zone))) {
            return actual.minus(Duration.between(requested, actual.toLocalDateTime()))
        }
        return actual
    }

    fun preparationAt(day: LocalDate, zone: ZoneId): ZonedDateTime = day.atTime(DAY_BOUNDARY).atZone(zone)

    /** 凌晨分界点前完成的任务仍属于上一打卡日。 */
    fun doseDay(reminder: ZonedDateTime): LocalDate {
        val date = reminder.toLocalDate()
        return if (reminder.isBefore(preparationAt(date, reminder.zone))) date.minusDays(1) else date
    }

    /**
     * [day] 这一天的提醒时刻。只有定时模式同时用它作为开放时刻。
     *
     * 提醒时间早于分界点（比如设成 01:00）时，它属于**前一天**的打卡 —— 实际时刻在 [day] 的次日。
     */
    fun reminderAt(day: LocalDate, now: ZonedDateTime, time: LocalTime = REMINDER_TIME): ZonedDateTime {
        val date = if (time.isBefore(DAY_BOUNDARY)) day.plusDays(1) else day
        return triggerOn(date, time, now.zone)
    }

    internal fun closesAt(
        day: LocalDate,
        now: ZonedDateTime,
        time: LocalTime,
        graceHours: Int,
        anytime: Boolean = false,
    ): ZonedDateTime {
        val cutoff = preparationAt(day.plusDays(1), now.zone)
        if (anytime) return cutoff
        val hours = graceHours.coerceIn(MIN_GRACE_HOURS, MAX_GRACE_HOURS)
        return minOf(reminderAt(day, now, time).plusHours(hours.toLong()), cutoff)
    }

    /** 例如 22:30 开始，最后一档实际为 4 小时 30 分。再往后的档位截止时间相同，不重复展示。 */
    internal fun lastGraceOption(day: LocalDate, now: ZonedDateTime, time: LocalTime): Int {
        val start = reminderAt(day, now, time)
        val minutes = Duration.between(start, preparationAt(day.plusDays(1), now.zone)).toMinutes().toInt()
        return ((minutes + 59) / 60).coerceIn(MIN_GRACE_HOURS, MAX_GRACE_HOURS)
    }

    /** 页面在换日前保留本次的完成或错过状态，避免提前为下一天作画。 */
    internal fun doseForDay(
        day: LocalDate,
        now: ZonedDateTime,
        time: LocalTime,
        graceHours: Int,
        anytime: Boolean,
    ): Dose {
        val opens = if (anytime) preparationAt(day, now.zone) else reminderAt(day, now, time)
        val closes = closesAt(day, now, time, graceHours, anytime)
        // 普通时限沿用包含截止瞬间的规则，换日时刻则只属于新一天。
        val expired = now.isAfter(closes) || !now.isBefore(preparationAt(day.plusDays(1), now.zone))
        return Dose(day, opens, closes, open = !now.isBefore(opens) && !expired, expired = expired)
    }

    /** 仍可打卡或即将开放的那一次。超时后切换到下一次，聊天联动和连续天数立即更新。 */
    fun currentDose(
        now: ZonedDateTime,
        time: LocalTime = REMINDER_TIME,
        graceHours: Int = DEFAULT_GRACE_HOURS,
        anytime: Boolean = false,
    ): Dose {
        val day = doseDay(now)
        val dose = doseForDay(day, now, time, graceHours, anytime)
        return if (dose.expired) doseForDay(day.plusDays(1), now, time, graceHours, anytime) else dose
    }

    /**
     * 到了提醒时间、还没过补打卡时限，而且这一次还没打卡。
     *
     * 逾期一直持续到打卡或者 [graceHours] 时限结束 —— 时限一过这一次算漏打卡，不再拦着用户
     * （连续天数会断，这是激励层面的后果，不是聊天层面的）。
     */
    fun isOverdue(
        now: ZonedDateTime,
        days: Set<LocalDate>,
        time: LocalTime = REMINDER_TIME,
        graceHours: Int = DEFAULT_GRACE_HOURS,
        anytime: Boolean = false,
    ): Boolean {
        return currentDose(now, time, graceHours, anytime).isOverdue(now, days, time)
    }

    /**
     * 连续打卡天数。
     *
     * 今天还没打卡时，从昨天往前数，避免在今日打卡窗口开启前中断连续天数。
     */
    fun streak(days: Set<LocalDate>, today: LocalDate): Int {
        var cursor = if (today in days) today else today.minusDays(1)
        var count = 0
        while (cursor in days) {
            count++
            cursor = cursor.minusDays(1)
        }
        return count
    }

    /** 历史最长连续天数。 */
    fun bestStreak(days: Set<LocalDate>): Int {
        var best = 0
        for (day in days) {
            // 只从一段的起点开始数，整体 O(n)
            if (day.minusDays(1) in days) continue
            var length = 0
            var cursor = day
            while (cursor in days) {
                length++
                cursor = cursor.plusDays(1)
            }
            if (length > best) best = length
        }
        return best
    }

    /** 恰好在 [streak] 这天达成的里程碑；没有就是 null。 */
    fun milestoneReached(streak: Int): Int? = streak.takeIf { it in MILESTONES }

    /** 下一个还没达到的里程碑；全部达成后返回 null。 */
    fun nextMilestone(streak: Int): Int? = MILESTONES.firstOrNull { it > streak }

    /** 打卡页按当前连续天数占下一里程碑目标的比例绘制，达到全部目标时填满。 */
    fun milestoneProgress(streak: Int): Float {
        val next = nextMilestone(streak) ?: return 1f
        return streak.toFloat() / next
    }

    /**
     * 某个月的完成情况：打了几天 / 应该打几天。
     *
     * 「应该打」的范围从**第一次打卡**那天算起（之前还没开始用，不能算缺勤），到 [today] 为止；
     * 今天还没打卡时不算进分母 —— 今晚还有机会，不该提前扣分。
     */
    fun monthProgress(days: Set<LocalDate>, month: YearMonth, today: LocalDate): MonthProgress {
        val first = days.minOrNull() ?: return MonthProgress(0, 0)
        val start = maxOf(month.atDay(1), first)
        val lastDay = if (today in days) today else today.minusDays(1)
        val end = minOf(month.atEndOfMonth(), lastDay)
        if (end.isBefore(start)) return MonthProgress(0, 0)
        val expected = (end.toEpochDay() - start.toEpochDay() + 1).toInt()
        val done = days.count { !it.isBefore(start) && !it.isAfter(end) }
        return MonthProgress(done, expected)
    }
}

internal fun MedicationState.currentDose(now: ZonedDateTime) =
    MedicationSchedule.currentDose(now, reminderTime, graceHours, anytime)

internal fun MedicationState.todayDose(now: ZonedDateTime) =
    MedicationSchedule.doseForDay(MedicationSchedule.doseDay(now), now, reminderTime, graceHours, anytime)

/** 全天可以提前完成，提醒和聊天联动仍等到设定的时刻。 */
internal fun Dose.isOverdue(now: ZonedDateTime, days: Set<LocalDate>, time: LocalTime): Boolean =
    open && day !in days && !now.isBefore(MedicationSchedule.reminderAt(day, now, time))

/** [open] 表示现在可以打卡，[expired] 表示这一天已经不能再补。 */
@Immutable
data class Dose(
    val day: LocalDate,
    val opensAt: ZonedDateTime,
    val closesAt: ZonedDateTime,
    val open: Boolean,
    val expired: Boolean = false,
)

@Immutable
data class MonthProgress(val done: Int, val expected: Int) {
    /** 0..100；还没有应打天数时为 null。 */
    val percent: Int? get() = if (expected <= 0) null else (done.coerceAtMost(expected) * 100 / expected)
}
