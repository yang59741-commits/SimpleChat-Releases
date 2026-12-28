package com.simplechat.app.ui.chat

import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteStatus
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.ceil

internal enum class StickyManageTab { ACTIVE, DONE, BIN }

private const val MILLIS_PER_DAY = 86_400_000L

internal fun countLiveStickyNotes(notes: List<StickyNote>): Int =
    notes.count { it.status != StickyNoteStatus.DELETED }

internal fun countUnlockedDoneStickyNotes(notes: List<StickyNote>): Int =
    notes.count { it.status == StickyNoteStatus.DONE && !it.locked }

internal fun filterNotesForManageTab(
    notes: List<StickyNote>,
    tab: StickyManageTab,
    nowMillis: Long = System.currentTimeMillis(),
): List<StickyNote> = when (tab) {
    StickyManageTab.ACTIVE -> sortActiveStickyNotes(
        notes.filter { it.status == StickyNoteStatus.ACTIVE },
        nowMillis = nowMillis,
    )
    StickyManageTab.DONE -> notes
        .filter { it.status == StickyNoteStatus.DONE }
        .sortedWith(
            compareByDescending<StickyNote> { it.updatedAt }
                .thenByDescending { it.createdAt }
                .thenBy { it.id },
        )
    StickyManageTab.BIN -> notes
        .filter { it.status == StickyNoteStatus.DELETED }
        .sortedWith(
            compareByDescending<StickyNote> { it.deletedAt ?: 0L }
                .thenByDescending { it.updatedAt }
                .thenBy { it.id },
        )
}

/**
 * 计算回收站便签距离自动清理的剩余天数（向上取整，范围 `[0, retentionDays]`）。
 */
internal fun recycleBinRemainingDays(
    deletedAt: Long?,
    nowMillis: Long = System.currentTimeMillis(),
    retentionDays: Int = STICKY_NOTE_RECYCLE_RETENTION_DAYS,
): Int {
    if (retentionDays <= 0) return 0
    if (deletedAt == null) return retentionDays
    val expiresAt = deletedAt + retentionDays * MILLIS_PER_DAY
    val remainingMs = (expiresAt - nowMillis).coerceAtLeast(0L)
    if (remainingMs == 0L) return 0
    return ceil(remainingMs.toDouble() / MILLIS_PER_DAY.toDouble())
        .toInt()
        .coerceIn(1, retentionDays)
}

/**
 * 截止时间快捷预设：
 * - 今天（`daysFromToday == 0`）：若当前早于 18:00 则取今天 18:00，否则取今天 23:59；
 * - 未来几天（`daysFromToday > 0`）：取目标日期 18:00。
 */
internal fun dueDatePresetMillis(
    daysFromToday: Long,
    nowMillis: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): Long {
    val nowZoned = Instant.ofEpochMilli(nowMillis).atZone(zone)
    val baseDate = nowZoned.toLocalDate().plusDays(daysFromToday.coerceAtLeast(0L))
    val targetTime = if (daysFromToday <= 0L && !nowZoned.toLocalTime().isBefore(LocalTime.of(18, 0))) {
        LocalTime.of(23, 59)
    } else {
        LocalTime.of(18, 0)
    }
    return baseDate.atTime(targetTime).atZone(zone).toInstant().toEpochMilli()
}
