package com.simplechat.app.medication

import androidx.compose.runtime.Immutable
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZonedDateTime

/**
 * 每日事宜打卡的纯逻辑：几点提醒、打卡算哪一天、连续了几天、有没有逾期、激励统计。
 *
 * 不碰 Android API，便于单测（见 `MedicationScheduleTest`）。
 */
object MedicationSchedule {

    /** 默认每日提醒时间：22:12。用户可以在打卡页改（存在 [MedicationStore]）。 */
    val REMINDER_TIME: LocalTime = LocalTime.of(22, 12)

    /**
     * 提醒时间早于它（比如设成 01:00）时，那次提醒属于**前一天**的打卡 —— 实际时刻落在次日。
     * 只用来给「提醒时间」归日；此刻该打哪一天的卡看 [currentDose]。
     */
    val DAY_BOUNDARY: LocalTime = LocalTime.of(4, 0)

    /** 默认的最晚补打卡时限（小时）：过了打卡时间这么久还没打卡，这一次就不能再补了。 */
    const val DEFAULT_GRACE_HOURS = 12

    /** 时限的上下限。上限 24：再长就和第二天那次重叠了。 */
    const val MIN_GRACE_HOURS = 1
    const val MAX_GRACE_HOURS = 24

    /** 设置里可选的时限（小时）。 */
    val GRACE_OPTIONS: List<Int> = listOf(1, 2, 3, 4, 6, 8, 10, 12, 16, 20, 24)

    /** 连续天数的里程碑。达到时打卡页和聊天里都会庆祝一下。 */
    val MILESTONES: List<Int> = listOf(3, 7, 14, 21, 30, 60, 100, 180, 365)

    /** [now] 之后（严格晚于）最近的一次提醒时刻。按 [now] 的时区计算，夏令时由 java.time 处理。 */
    fun nextTrigger(now: ZonedDateTime, time: LocalTime = REMINDER_TIME): ZonedDateTime {
        val today = ZonedDateTime.of(now.toLocalDate(), time, now.zone)
        return if (today.isAfter(now)) today else ZonedDateTime.of(now.toLocalDate().plusDays(1), time, now.zone)
    }

    /**
     * 某个**提醒时刻**属于哪一天的打卡（早于 [DAY_BOUNDARY] 的提醒算前一天）。
     * 只用于把提醒时刻映射回天；此刻该打哪一天的卡不要用它，看 [currentDose]。
     */
    fun doseDay(reminder: ZonedDateTime): LocalDate =
        if (reminder.toLocalTime().isBefore(DAY_BOUNDARY)) reminder.toLocalDate().minusDays(1) else reminder.toLocalDate()

    /**
     * [day] 这一天的打卡，提醒落在哪一刻（也是它开放打卡的那一刻）。
     *
     * 提醒时间早于分界点（比如设成 01:00）时，它属于**前一天**的打卡 —— 实际时刻在 [day] 的次日。
     */
    fun reminderAt(day: LocalDate, now: ZonedDateTime, time: LocalTime = REMINDER_TIME): ZonedDateTime {
        val date = if (time.isBefore(DAY_BOUNDARY)) day.plusDays(1) else day
        return ZonedDateTime.of(date, time, now.zone)
    }

    /**
     * [now] 这一刻的「当前打卡窗口」。
     *
     * - 最近一次到点的那次还没过 [graceHours] 时限：就是它，[Dose.open] 为 true；
     * - 过了时限：那次作废，「当前」换成下一次 —— 还没到点，[Dose.open] 为 false，打卡被锁住。
     *
     * 22:12 提醒、时限 12 小时：22:12 开放 → 次日 10:12 关闭 → 10:13 起显示「22:12 开放」。
     * 窗口不会越过下一次的开放时刻（时限最多 [MAX_GRACE_HOURS]），所以任一时刻只有一次是「当前」。
     */
    fun currentDose(
        now: ZonedDateTime,
        time: LocalTime = REMINDER_TIME,
        graceHours: Int = DEFAULT_GRACE_HOURS,
    ): Dose {
        val grace = graceHours.coerceIn(MIN_GRACE_HOURS, MAX_GRACE_HOURS).toLong()
        // 最近一次已经到点的窗口：从今天往前找，最多回退两三天
        var day = now.toLocalDate()
        while (reminderAt(day, now, time).isAfter(now)) day = day.minusDays(1)
        val opens = reminderAt(day, now, time)
        val closes = opens.plusHours(grace)
        if (!now.isAfter(closes)) return Dose(day, opens, closes, open = true)
        val next = day.plusDays(1)
        val nextOpens = reminderAt(next, now, time)
        return Dose(next, nextOpens, nextOpens.plusHours(grace), open = false)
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
    ): Boolean {
        val dose = currentDose(now, time, graceHours)
        return dose.open && dose.day !in days
    }

    /**
     * 连续打卡天数。
     *
     * 今天还没打卡时，从昨天往前数 —— 晚上十点前打开页面不该看到"连续 0 天"。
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

/**
 * 当前打卡窗口：哪一天的、什么时候开放打卡、最晚什么时候、**此刻能不能打**（见 [MedicationSchedule.currentDose]）。
 *
 * 每天的打卡只在 `[opensAt, closesAt]` 里开放：到点才开，过了 [closesAt]（提醒时间 + 补打卡时限）
 * 就不能再补，这一天算漏打卡。
 *
 * @property open 此刻在窗口内（可以打卡 / 已经打过）。false 表示这一次还没到点，打卡被锁住。
 */
@Immutable
data class Dose(
    val day: LocalDate,
    val opensAt: ZonedDateTime,
    val closesAt: ZonedDateTime,
    val open: Boolean,
)

@Immutable
data class MonthProgress(val done: Int, val expected: Int) {
    /** 0..100；还没有应打天数时为 null。 */
    val percent: Int? get() = if (expected <= 0) null else (done.coerceAtMost(expected) * 100 / expected)
}
