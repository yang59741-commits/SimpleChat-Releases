package com.simplechat.app.ui.chat

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteStatus
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.ClipboardBinderClipArt
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

internal const val STICKY_NOTE_COLOR_COUNT = 4
internal const val STICKY_NOTE_MAX_CONTENT_LENGTH = 300
internal const val STICKY_NOTE_MAX_LIVE_COUNT = 60
internal const val STICKY_NOTE_RECYCLE_RETENTION_DAYS = 14
internal const val STICKY_NOTE_RECYCLE_RETENTION_MS = STICKY_NOTE_RECYCLE_RETENTION_DAYS * 86_400_000L
internal const val STICKY_NOTE_UPCOMING_WINDOW_MS = 14L * 86_400_000L

private const val BoardAnimInMs = 240
private const val BoardAnimOutMs = 190
private const val BoardDismissThresholdFraction = 0.25f
private const val BoardDismissFlingVelocityPx = 800f

private val ClipboardPadShape = SketchShape(
    topLeft = 9.dp to 11.dp,
    topRight = 8.dp to 9.dp,
    bottomRight = 9.dp to 8.dp,
    bottomLeft = 11.dp to 9.dp,
)

private val BoardBadgeShape = SketchShape(
    topLeft = 7.dp to 8.dp,
    topRight = 8.dp to 7.dp,
    bottomRight = 7.dp to 8.dp,
    bottomLeft = 8.dp to 7.dp,
)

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

/**
 * 聊天页右侧悬挂的手绘斜倾便签夹板浮层（对标草图 2）。
 *
 * - `!visible` 时彻底卸载（不占手势，不与 `MessageIndex` 争夺左滑）；
 * - 讨论计划、模型主动展示、划去或清理时由外部驱动展开；
 * - 无暗色遮罩，保持左侧对话明亮清晰；点空白处、向右拖 >= 25% 或右甩、按返回键即可收起。
 */
@Composable
fun StickyNoteBoardOverlay(
    visible: Boolean,
    notes: List<StickyNote>,
    filter: String = "active",
    onDismiss: () -> Unit,
    onToggleDone: (String) -> Unit,
    onOpenManage: (focusNoteId: String?) -> Unit,
    onAddNote: () -> Unit,
    modifier: Modifier = Modifier,
    handleBack: Boolean = true,
    nowMillis: Long = System.currentTimeMillis(),
    crossedNotes: List<StickyNote> = emptyList(),
    onRestoreDeleted: (String) -> Unit = {},
    onSwipeDismiss: () -> Unit = onDismiss,
    onInteract: () -> Unit = {},
) {
    var mounted by remember { mutableStateOf(visible) }
    if (!visible && !mounted) return

    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val motion = rememberMotionEnabled()
    val scope = rememberCoroutineScope()
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentOnSwipeDismiss by rememberUpdatedState(onSwipeDismiss)
    fun toggleNote(id: String) {
        onInteract()
        onToggleDone(id)
    }

    val openFraction = remember { Animatable(0f) }
    var padWidthPx by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(visible, motion) {
        if (visible) {
            mounted = true
            if (motion) {
                openFraction.animateTo(1f, tween(BoardAnimInMs, easing = MotionEasing))
            } else {
                openFraction.snapTo(1f)
            }
        } else {
            if (motion && openFraction.value > 0f) {
                openFraction.animateTo(0f, tween(BoardAnimOutMs, easing = MotionEasing))
            } else {
                openFraction.snapTo(0f)
            }
            mounted = false
        }
    }

    if (!mounted) return

    BackHandler(enabled = handleBack && visible) {
        currentOnDismiss()
    }

    val sections = remember(notes, filter, nowMillis, crossedNotes) {
        buildStickyBoardSections(
            notes = notes,
            filter = filter,
            nowMillis = nowMillis,
            crossedNotes = crossedNotes,
        )
    }
    var doneExpanded by remember(sections.normalizedFilter, sections.expandDoneByDefault) {
        mutableStateOf(sections.expandDoneByDefault)
    }
    val listState = rememberLazyListState()
    // 新划去的便签位于首行。夹板原先已滚动时也要让这次动画和恢复按钮可见。
    LaunchedEffect(visible, sections.normalizedFilter, sections.crossedNotes.firstOrNull()) {
        if (visible) listState.scrollToItem(0)
    }

    val dragState = rememberDraggableState { delta ->
        if (padWidthPx > 0f) {
            val next = (openFraction.value - delta / padWidthPx).coerceIn(0f, 1f)
            scope.launch { openFraction.snapTo(next) }
        }
    }

    val padPaperColor = if (dark) Color(0xFF362E22) else Color(0xFFFFF7D6)
    val ruledLineColor = colors.crayonLine.copy(alpha = if (dark) 0.14f else 0.13f)
    val dismissDesc = stringResource(R.string.sticky_board_a11y_dismiss)

    BoxWithConstraints(modifier = modifier.fillMaxSize().clipToBounds()) {
        val dims = computeStickyClipboardDimensions(
            screenWidthDp = maxWidth.value,
            screenHeightDp = maxHeight.value,
            fontScale = LocalDensity.current.fontScale,
        )

        Box(
            modifier = Modifier
                .align(AbsoluteAlignment.CenterRight)
                .size(dims.widthDp.dp, dims.heightDp.dp)
                .onSizeChanged { padWidthPx = it.width.toFloat() }
                .semantics {
                    dismiss(label = dismissDesc) {
                        currentOnDismiss()
                        true
                    }
                }
                .graphicsLayer {
                    val f = openFraction.value
                    translationX = (1f - f) * (size.width + 40.dp.toPx()) + f * dims.offsetXDp.dp.toPx()
                    rotationZ = dims.tiltDegrees * f
                    alpha = (f * 2.5f).coerceAtMost(1f)
                }
                .draggable(
                    state = dragState,
                    orientation = Orientation.Horizontal,
                    enabled = visible,
                    onDragStopped = { velocity ->
                        val draggedOut = 1f - openFraction.value
                        if (draggedOut >= BoardDismissThresholdFraction || velocity >= BoardDismissFlingVelocityPx) {
                            currentOnSwipeDismiss()
                        } else {
                            scope.launch {
                                if (motion) {
                                    openFraction.animateTo(1f, tween(180, easing = MotionEasing))
                                } else {
                                    openFraction.snapTo(1f)
                                }
                            }
                        }
                    },
                ),
        ) {
            // ── 奶油黄手绘便签纸板（上方留 12dp 给金属夹环探出）──
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 12.dp)
                    .hardShadow(ClipboardPadShape, offsetX = (-4).dp, offsetY = 5.dp, cacheMask = false)
                    .crayonBorder(
                        shape = ClipboardPadShape,
                        color = colors.crayonLine,
                        width = 1.8.dp,
                        seed = 29,
                    )
                    .clip(ClipboardPadShape)
                    .paper(padPaperColor)
                    .absolutePadding(left = 8.dp, top = 16.dp, bottom = 7.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .absolutePadding(right = dims.contentEndDp.dp),
                ) {
                    if (sections.normalizedFilter == "upcoming") {
                        Text(
                            text = stringResource(R.string.sticky_board_filter_upcoming),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = colors.warningText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .padding(bottom = 4.dp)
                                .background(colors.warning.copy(alpha = 0.16f), BoardBadgeShape)
                                .padding(horizontal = 6.dp, vertical = 1.5.dp),
                        )
                    }

                    // 编号行内容区（条目少时自适应，条目多时平滑内滚）
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth(),
                        state = listState,
                    ) {
                        if (sections.showEmptyState) {
                            item {
                                ClipboardEmptyPadContent(
                                    isUpcomingFilter = sections.normalizedFilter == "upcoming",
                                    ruledLineColor = ruledLineColor,
                                    onAddNote = onAddNote,
                                )
                            }
                        }
                        items(sections.crossedNotes, key = { "crossed_${it.id}" }) { liveNote ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                CrossedStickyNoteContent(
                                    note = liveNote,
                                    boardOpen = openFraction.value >= 0.9f,
                                    onRestore = {
                                        if (liveNote.status == StickyNoteStatus.DELETED) {
                                            onInteract()
                                            onRestoreDeleted(liveNote.id)
                                        } else {
                                            toggleNote(liveNote.id)
                                        }
                                    },
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(1.dp)
                                        .background(ruledLineColor),
                                )
                            }
                        }
                        itemsIndexed(sections.activeNotes, key = { _, note -> "active_${note.id}" }) { index, note ->
                            ClipboardNumberedNoteRow(
                                indexNumber = index + 1,
                                note = note,
                                nowMillis = nowMillis,
                                ruledLineColor = ruledLineColor,
                                onToggleDone = { toggleNote(note.id) },
                                onLongClick = { onOpenManage(note.id) },
                            )
                        }
                        // 仅 1~2 条时补 1 道淡横线，呼应草图手写便签纸横格质感
                        if (
                            sections.activeNotes.size + sections.crossedNotes.size in 1..2 &&
                            sections.doneNotes.isEmpty()
                        ) item {
                            Spacer(Modifier.height(14.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(ruledLineColor),
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                        if (sections.doneNotes.isNotEmpty()) {
                            item(key = "completed_header") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp)
                                        .clip(SketchShapes.Small)
                                        .clickable(role = Role.Button) {
                                            onInteract()
                                            doneExpanded = !doneExpanded
                                        }
                                        .padding(horizontal = 2.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = stringResource(
                                            R.string.sticky_board_completed_section,
                                            sections.doneNotes.size,
                                        ),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Medium,
                                        ),
                                        color = colors.processText,
                                        modifier = Modifier.weight(1f, fill = false),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Icon(
                                        imageVector = if (doneExpanded) AppIcons.ChevronUp else AppIcons.ChevronDown,
                                        contentDescription = null,
                                        tint = colors.processText,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }
                            if (doneExpanded) {
                                items(sections.doneNotes, key = { "done_${it.id}" }) { note ->
                                    ClipboardNumberedNoteRow(
                                        indexNumber = null,
                                        note = note,
                                        nowMillis = nowMillis,
                                        ruledLineColor = ruledLineColor,
                                        onToggleDone = { toggleNote(note.id) },
                                        onLongClick = { onOpenManage(note.id) },
                                    )
                                }
                            }
                        }
                    }
                }

                // ── 克制的底栏入口（管理 / +）────────────────────
                Column(modifier = Modifier.fillMaxWidth().absolutePadding(right = dims.footerEndDp.dp)) {
                    Spacer(Modifier.height(4.dp))
                    DashedDivider(
                        color = colors.crayonLine.copy(alpha = if (dark) 0.22f else 0.18f),
                        width = 1.dp,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.sticky_board_manage),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = colors.sayText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .clip(SketchShapes.Small)
                                .clickable(role = Role.Button) { onOpenManage(null) }
                                .padding(horizontal = 5.dp, vertical = 4.dp),
                        )
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button, onClick = onAddNote),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = AppIcons.Add,
                                contentDescription = stringResource(R.string.sticky_board_new),
                                tint = colors.sayText,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }

            // ── 顶部居中手绘金属夹子（夹住纸页上沿并略微探出）──
            ClipboardBinderClipArt(
                dark = dark,
                inkColor = colors.crayonLine,
                shadowColor = colors.hardShadow,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(end = 6.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ClipboardNumberedNoteRow(
    indexNumber: Int?,
    note: StickyNote,
    nowMillis: Long,
    ruledLineColor: Color,
    onToggleDone: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val isDone = note.status == StickyNoteStatus.DONE
    val overdue = !isDone && isStickyNoteOverdue(note.dueAt, nowMillis)
    val toggleDesc = stringResource(
        if (isDone) R.string.sticky_board_a11y_mark_active else R.string.sticky_board_a11y_mark_done,
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(BoardBadgeShape)
            .semantics { contentDescription = "$toggleDesc: ${note.content}" }
            .combinedClickable(
                role = Role.Checkbox,
                onClick = onToggleDone,
                onLongClick = onLongClick,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 5.dp)
                .alpha(if (isDone) 0.56f else 1f),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (indexNumber != null) {
                Text(
                    text = "$indexNumber.",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 17.sp,
                    ),
                    color = colors.sayText,
                    maxLines = 1,
                    modifier = Modifier.widthIn(min = 16.dp),
                )
            } else {
                Icon(
                    imageVector = AppIcons.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(top = 2.5.dp)
                        .size(12.dp),
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = note.content,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        textDecoration = if (isDone) TextDecoration.LineThrough else TextDecoration.None,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                if (note.dueAt != null || note.locked) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (note.locked) {
                            Icon(
                                imageVector = AppIcons.Lock,
                                contentDescription = stringResource(R.string.sticky_board_locked_badge),
                                tint = colors.sayText.copy(alpha = 0.85f),
                                modifier = Modifier.size(10.dp),
                            )
                        }
                        note.dueAt?.let { dueAt ->
                            val formatted = remember(dueAt, nowMillis) {
                                formatStickyNoteDue(dueAt, nowMillis)
                            }
                            Text(
                                text = if (overdue) {
                                    stringResource(R.string.sticky_board_due_overdue, formatted)
                                } else {
                                    formatted
                                },
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = if (overdue) colors.dangerText else colors.warningText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // 手写便签横格底线
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(ruledLineColor),
        )
    }
}

@Composable
private fun ClipboardEmptyPadContent(
    isUpcomingFilter: Boolean,
    ruledLineColor: Color,
    onAddNote: () -> Unit,
) {
    val colors = LocalChatColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(
                if (isUpcomingFilter) R.string.sticky_board_empty_upcoming else R.string.sticky_board_empty,
            ),
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 17.sp),
            color = colors.processText,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(ruledLineColor),
        )
        Row(
            modifier = Modifier
                .crayonPressable(
                    shape = SketchShapes.Small,
                    background = colors.capsuleSelected,
                    onClick = onAddNote,
                    shadow = false,
                    borderWidth = 1.1.dp,
                    borderColor = MaterialTheme.colorScheme.primary,
                    seed = 59,
                )
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = AppIcons.Add,
                contentDescription = null,
                tint = colors.sayText,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = stringResource(R.string.sticky_board_new),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.sayText,
            )
        }
    }
}

@Composable
internal fun StickyNotePushpinDot(
    pinColor: Color,
    shadowColor: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(10.dp)) {
        val radius = 3.dp.toPx()
        val center = Offset(size.width / 2f, radius + 0.5.dp.toPx())
        val shadowOffset = Offset(1.2.dp.toPx(), 1.5.dp.toPx())
        drawCircle(
            color = shadowColor.copy(alpha = 0.45f),
            radius = radius,
            center = center + shadowOffset,
        )
        drawCircle(
            color = pinColor,
            radius = radius,
            center = center,
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.5f),
            radius = radius * 0.34f,
            center = Offset(center.x - radius * 0.28f, center.y - radius * 0.28f),
        )
    }
}
