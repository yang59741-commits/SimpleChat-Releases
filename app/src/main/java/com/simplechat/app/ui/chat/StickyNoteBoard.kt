package com.simplechat.app.ui.chat

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.launch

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

internal val BoardBadgeShape = SketchShape(
    topLeft = 7.dp to 8.dp,
    topRight = 8.dp to 7.dp,
    bottomRight = 7.dp to 8.dp,
    bottomLeft = 8.dp to 7.dp,
)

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
                                .weight(1f)
                                .clickable(role = Role.Button) { onOpenManage(null) }
                                .height(48.dp).wrapContentHeight()
                                .padding(start = 3.dp),
                        )
                        Box(
                            modifier = Modifier
                                .size(48.dp)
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
