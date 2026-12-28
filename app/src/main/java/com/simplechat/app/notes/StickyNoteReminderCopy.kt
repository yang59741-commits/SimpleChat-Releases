package com.simplechat.app.notes

import android.content.Context
import com.simplechat.app.R
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.system.LiveUpdatePlanner
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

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
