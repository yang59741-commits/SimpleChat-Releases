package com.simplechat.app.medication

import androidx.compose.runtime.Immutable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * 过了提醒时间还没打卡时，聊天怎么配合。
 *
 * - [OFF]：聊天不管每日事宜打卡；
 * - [REMIND]：输入栏上方挂一条提醒，模型回答前先提醒一句；
 * - [STRICT]：在 [REMIND] 的基础上，发消息前先弹窗 —— 拍照打卡后自动发出，
 *   或者明确选「这次先回答」（之后 [MedicationNudge.BYPASS_MS] 内不再拦）。
 */
enum class MedicationGate { OFF, REMIND, STRICT }

/**
 * 某一刻的每日事宜打卡状态快照，聊天这边只看它。
 *
 * @property active 提醒开着、而且聊天联动没关。
 * @property record 今天（[day]）的打卡；没打就是 null。
 * @property projectName 用户自定义的每日事宜名称；为空时表示默认「每日事宜」。
 */
@Immutable
data class MedicationStatus(
    val active: Boolean,
    val gate: MedicationGate,
    val day: LocalDate,
    val overdue: Boolean,
    val streak: Int,
    val reminderTime: LocalTime,
    val record: MedicationRecord?,
    val projectName: String = "",
    val privacyEnabled: Boolean = false,
)

/**
 * 每日事宜打卡与聊天联动的纯逻辑：什么时候拦、给模型附加什么提示。不碰 Android，便于单测。
 */
object MedicationNudge {

    /** 选「这次先回答」之后，多久内不再弹窗（模型那边仍然会提醒）。 */
    const val BYPASS_MS = 15 * 60_000L

    /** 打卡后多久内的第一条回复，让模型顺口夸一句。 */
    const val PRAISE_WINDOW_MS = 30 * 60_000L

    private val TimeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun status(state: MedicationState, now: ZonedDateTime): MedicationStatus {
        val dose = state.currentDose(now)
        val day = dose.day
        val days = state.records.keys
        return MedicationStatus(
            active = state.enabled && state.gate != MedicationGate.OFF,
            gate = state.gate,
            day = day,
            // 到点了、还在补打卡时限内、这一次没打：时限一过这次作废，不再拦聊天
            overdue = dose.isOverdue(now, days, state.reminderTime),
            streak = MedicationSchedule.streak(state.streakDays, day),
            reminderTime = MedicationSchedule.reminderAt(day, now, state.reminderTime).toLocalTime(),
            record = state.records[day],
            projectName = state.visibleGoal,
            privacyEnabled = state.privacyEnabled,
        )
    }

    /** 聊天输入栏上方挂不挂「该打卡了」的提醒条。 */
    fun showBanner(status: MedicationStatus): Boolean = status.active && status.overdue

    /** 这次发送要不要先拦下来，让用户去打卡。 */
    fun shouldHold(status: MedicationStatus, nowMillis: Long, bypassUntil: Long): Boolean =
        status.active && status.overdue && status.gate == MedicationGate.STRICT && nowMillis >= bypassUntil

    /**
     * 附加给模型的系统提示。逾期时要求先提醒；刚打完卡时夸一句（每次打卡只夸一次）。
     *
     * @param praisedAt 已经夸过的那次打卡的时间戳，避免同一次打卡被反复夸。
     */
    fun prompt(status: MedicationStatus, nowMillis: Long, praisedAt: Long?): String? {
        if (!status.active) return null
        if (status.overdue) return overduePrompt(status)
        val record = status.record ?: return null
        if (record.selfReported || record.at == praisedAt || nowMillis - record.at !in 0..PRAISE_WINDOW_MS) return null
        return praisePrompt(status, record)
    }

    /*
     * 两段提示词用英文写指令、明确要求「用用户本轮的语言说」：
     * 指令语言不该决定回答语言 —— 写死中文时，英文提问也常被带成中文提醒。
     * 与「我的默认偏好」（ChatModels.composedSystemPrompt）同一写法。
     */

    private fun overduePrompt(status: MedicationStatus): String {
        val task = if (status.privacyEnabled) "" else status.projectName.trim()
        val opening = if (task.isNotEmpty()) {
            "Today's daily task (\"$task\") check-in is open"
        } else {
            "Today's daily check-in is open"
        }
        val streak = if (status.streak > 0) {
            " Mention that they are on a ${status.streak}-day check-in streak and shouldn't break it."
        } else {
            ""
        }
        val activityRule = if (task.isNotEmpty()) {
            "A missing entry only means the check-in has not been logged yet. Do not suggest repeating the task."
        } else {
            "A missing entry only means the activity has not been logged. Do not guess the activity or suggest repeating it."
        }
        return buildString {
            append("[Daily check-in reminder · added by the app] $opening ")
            append("(scheduled for ${status.reminderTime.format(TimeFormat)}, ${status.day}).\n")
            append("Requirements:\n")
            append("1. Gently remind them that today's photo check-in is still open.$streak ")
            append("$activityRule\n")
            append("2. Then answer the user's message fully as usual; do not refuse, delay or shorten the answer.\n")
            append("3. Do not lecture, do not repeat the reminder within the reply, and do not assume whether they already completed it.\n")
            append("4. Write the reminder in the same language the user is using in this turn.")
        }
    }

    private fun praisePrompt(status: MedicationStatus, record: MedicationRecord): String {
        val time = Instant.ofEpochMilli(record.at).atZone(ZoneId.systemDefault()).format(TimeFormat)
        val task = if (status.privacyEnabled) "" else status.projectName.trim()
        val subject = if (task.isNotEmpty()) {
            "today's daily task (\"$task\") photo check-in"
        } else {
            "today's daily photo check-in"
        }
        val milestone = MedicationSchedule.milestoneReached(status.streak)
            ?.let { " This reaches the $it-day streak milestone, so it can be a little warmer than usual." }
            .orEmpty()
        return "[Daily check-in · added by the app] The user just ($time) completed $subject " +
            "and is now on a ${status.streak}-day check-in streak.$milestone " +
            "Open the reply with one short sentence of acknowledgement, then answer as usual. Do not lecture, and " +
            "do not bring it up again in later replies. Write the acknowledgement in the same language the user " +
            "is using in this turn."
    }
}
