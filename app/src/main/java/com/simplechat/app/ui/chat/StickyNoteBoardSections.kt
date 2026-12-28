package com.simplechat.app.ui.chat

import androidx.compose.ui.graphics.Color
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal const val STICKY_NOTE_COLOR_COUNT = 4
internal const val STICKY_NOTE_MAX_CONTENT_LENGTH = 300
internal const val STICKY_NOTE_MAX_LIVE_COUNT = 60
internal const val STICKY_NOTE_RECYCLE_RETENTION_DAYS = 14
internal const val STICKY_NOTE_RECYCLE_RETENTION_MS = STICKY_NOTE_RECYCLE_RETENTION_DAYS * 86_400_000L
internal const val STICKY_NOTE_UPCOMING_WINDOW_MS = 14L * 86_400_000L

private val DueFmtSameYear: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
private val DueFmtFull: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

internal data class StickyNotePaperStyle(
    val colorIndex: Int,
    val background: Color,
    val pinColor: Color,
)

/**
 * 4 档手账粉彩便签纸色（奶油黄 / 杏桃粉 / 鼠尾草绿 / 云朵蓝），日夜分别校准。
 * 防御性取模 `Math.floorMod(colorIndex, 4)`，兼容任意存储序号。
 */
internal fun stickyNotePaperStyle(colorIndex: Int, dark: Boolean): StickyNotePaperStyle {
    val idx = Math.floorMod(colorIndex, STICKY_NOTE_COLOR_COUNT)
    return when (idx) {
        0 -> StickyNotePaperStyle(
            colorIndex = 0,
            background = if (dark) Color(0xFF3D3422) else Color(0xFFFFF3C4),
            pinColor = if (dark) Color(0xFFEA8861) else Color(0xFFD96B43),
        )
        1 -> StickyNotePaperStyle(
            colorIndex = 1,
            background = if (dark) Color(0xFF3E2D27) else Color(0xFFFDE2D2),
            pinColor = if (dark) Color(0xFFE57C6B) else Color(0xFFC85B4A),
        )
        2 -> StickyNotePaperStyle(
            colorIndex = 2,
            background = if (dark) Color(0xFF283729) else Color(0xFFDFF0DC),
            pinColor = if (dark) Color(0xFF83B287) else Color(0xFF568259),
        )
        else -> StickyNotePaperStyle(
            colorIndex = 3,
            background = if (dark) Color(0xFF253340) else Color(0xFFDCEBF7),
            pinColor = if (dark) Color(0xFF7CAFD8) else Color(0xFF4B7DA8),
        )
    }
}

/** 稳定的手贴轻微倾角（[-1.3°, +1.3°]），重组与滚动都不抖动。 */
internal fun stickyNoteTiltDegrees(note: StickyNote): Float {
    val rawSeed = if (note.tiltSeed != 0) note.tiltSeed else note.id.hashCode()
    val bucket = Math.floorMod(rawSeed, 5) - 2
    return bucket * 0.65f
}

internal fun isStickyNoteOverdue(dueAt: Long?, nowMillis: Long = System.currentTimeMillis()): Boolean =
    dueAt != null && dueAt < nowMillis

internal fun isStickyNoteUpcoming(dueAt: Long?, nowMillis: Long = System.currentTimeMillis()): Boolean =
    dueAt != null && dueAt <= nowMillis + STICKY_NOTE_UPCOMING_WINDOW_MS

internal fun formatStickyNoteDue(
    dueAt: Long,
    nowMillis: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val target = Instant.ofEpochMilli(dueAt).atZone(zone)
    val currentYear = Instant.ofEpochMilli(nowMillis).atZone(zone).year
    val fmt = if (target.year == currentYear) DueFmtSameYear else DueFmtFull
    return target.format(fmt)
}

internal data class StickyBoardDisplaySections(
    val activeNotes: List<StickyNote>,
    val doneNotes: List<StickyNote>,
    val normalizedFilter: String,
    val crossedNotes: List<StickyNote> = emptyList(),
) {
    val showEmptyState: Boolean
        get() = crossedNotes.isEmpty() && activeNotes.isEmpty() && doneNotes.isEmpty()
    val expandDoneByDefault: Boolean
        get() = normalizedFilter == "all" || (activeNotes.isEmpty() && crossedNotes.isEmpty() && doneNotes.isNotEmpty())
}

/**
 * 侧边便签夹板的纯筛选与排序函数：
 * - 绝不展示未在 `crossedNotes` 里的 `DELETED`（回收站）条目；
 * - 保留仍在 `notes` 中且未被恢复/修改的 `crossedNotes`（去重保序，跨筛选可见，并从 `doneNotes` 去重）；
 * - 进行中便签优先排列「已过期 / 14 天内近期截止」（按 `dueAt ASC`），再按 `updatedAt DESC`；
 * - `filter == "upcoming"` 仅展示带近期/已过期截止时间的进行中便签；
 * - `filter == "active"` / `"all"` 展示所有进行中便签，并在底部提供可折叠的已完成分组。
 */
internal fun buildStickyBoardSections(
    notes: List<StickyNote>,
    filter: String = "active",
    nowMillis: Long = System.currentTimeMillis(),
    crossedNotes: List<StickyNote> = emptyList(),
): StickyBoardDisplaySections {
    val normalized = when (filter.trim().lowercase()) {
        "upcoming" -> "upcoming"
        "all" -> "all"
        else -> "active"
    }
    val visibleCrossed = resolveCrossedNotesForBoard(crossedNotes = crossedNotes, notes = notes)
    val crossedIds = visibleCrossed.mapTo(HashSet()) { it.id }
    val activeSorted = sortActiveStickyNotes(
        notes.filter { it.status == StickyNoteStatus.ACTIVE },
        nowMillis = nowMillis,
    )
    if (normalized == "upcoming") {
        return StickyBoardDisplaySections(
            activeNotes = activeSorted.filter { isStickyNoteUpcoming(it.dueAt, nowMillis) },
            doneNotes = emptyList(),
            normalizedFilter = normalized,
            crossedNotes = visibleCrossed,
        )
    }
    val doneSorted = notes
        .filter { it.status == StickyNoteStatus.DONE && it.id !in crossedIds }
        .sortedWith(
            compareByDescending<StickyNote> { it.updatedAt }
                .thenByDescending { it.createdAt }
                .thenBy { it.id },
        )
    return StickyBoardDisplaySections(
        activeNotes = activeSorted,
        doneNotes = doneSorted,
        normalizedFilter = normalized,
        crossedNotes = visibleCrossed,
    )
}

internal fun sortActiveStickyNotes(
    activeNotes: List<StickyNote>,
    nowMillis: Long = System.currentTimeMillis(),
): List<StickyNote> {
    val upcomingCutoff = nowMillis + STICKY_NOTE_UPCOMING_WINDOW_MS
    return activeNotes.sortedWith(
        compareBy<StickyNote> { note ->
            when {
                note.dueAt != null && note.dueAt <= upcomingCutoff -> 0
                note.dueAt != null -> 1
                else -> 2
            }
        }
            .thenBy { note -> note.dueAt ?: Long.MAX_VALUE }
            .thenByDescending { it.updatedAt }
            .thenByDescending { it.createdAt }
            .thenBy { it.id },
    )
}

internal fun resolveCrossedNotesForBoard(
    crossedNotes: List<StickyNote>,
    notes: List<StickyNote>,
): List<StickyNote> {
    if (crossedNotes.isEmpty()) return emptyList()
    val liveById = notes.associateBy { it.id }
    val seen = HashSet<String>()
    return crossedNotes.mapNotNull { crossed ->
        val live = liveById[crossed.id] ?: return@mapNotNull null
        live.takeIf { it.contentIdentity() == crossed.contentIdentity() && it.status != StickyNoteStatus.ACTIVE && seen.add(it.id) }
    }
}
