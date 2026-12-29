package com.simplechat.app.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.VerticalAlignmentLine
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

// 对齐线由输入栏随本帧测量结果上交。键盘或多行输入改变高度时不再回读上一帧的屏幕坐标。
private val PillLeft = VerticalAlignmentLine(::minOf)
private val PillRight = VerticalAlignmentLine(::maxOf)
private val PillTop = HorizontalAlignmentLine(::minOf)
private val PanelPresent = HorizontalAlignmentLine(::minOf)

// 贴在输入框外沿，连同输入框自身的高度动画一同测量。
internal fun Modifier.readingInputRail(compact: Boolean) = layout { measurable, constraints ->
    val pill = measurable.measure(constraints)
    val lines: Map<AlignmentLine, Int> = if (!compact) {
        mapOf(PillLeft to 0, PillRight to pill.width, PillTop to 0)
    } else emptyMap()
    layout(pill.width, pill.height, lines) { pill.place(0, 0) }
}

internal fun Modifier.readingPanelBounds() = layout { measurable, constraints ->
    val panel = measurable.measure(constraints)
    // 面板状态已关闭时仍要等退出动画实际让出空间。
    val lines: Map<AlignmentLine, Int> = if (panel.height > 0) mapOf(PanelPresent to 0) else emptyMap()
    layout(panel.width, panel.height, lines) { panel.place(0, 0) }
}

internal fun readingBookmarkSpace(
    hostWidthDp: Float,
    headerClearanceDp: Float,
    clearsBubble: Boolean,
): ReadingBookmarkMode = when {
    hostWidthDp < ReadingBookmarkMinHostWidthDp || !clearsBubble -> ReadingBookmarkMode.MINI
    headerClearanceDp < ReadingBookmarkCompactRequiredClearanceDp -> ReadingBookmarkMode.MINI
    headerClearanceDp < ReadingBookmarkFullRequiredClearanceDp -> ReadingBookmarkMode.COMPACT
    else -> ReadingBookmarkMode.FULL
}

/** 输入框覆盖书签底端，纸条从输入框背后伸出。 */
@Composable
internal fun ReadingBookmarkLayout(
    bookmark: ReadingBookmarkState?,
    bounds: ChatScreenBounds,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(
        modifier = modifier,
        content = {
            Box { content() }
            if (bookmark != null && bookmark.mode.abovePill) {
                ReadingPositionBookmark(
                    mode = bookmark.mode,
                    onResume = bookmark.onResume,
                    onHitBoundsPositioned = { coords ->
                        bounds.readingResumeCoords[0] = coords
                        bounds.readingResumeBoundsHolder.rectInRoot = coords.boundsInRoot()
                    },
                    onHitBoundsCleared = {
                        bounds.readingResumeCoords[0] = null
                        bounds.readingResumeBoundsHolder.rectInRoot = Rect.Zero
                    },
                    interactive = !bookmark.animating,
                    gripProvider = bookmark.gripProvider,
                    retractProvider = bookmark.retractProvider,
                )
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val composer = measurables.first().measure(constraints.copy(minHeight = 0))
        val composerTop = height - composer.height
        var x = 0
        var y = 0
        val paw = if (bookmark == null) null else {
            val top = composer[PillTop]
            // 只检查爪爪之外的内容，避免联想或附件收起后因迷你爪自身的高度一直无法恢复竖签。
            val miniHeight = if (bookmark.mode == ReadingBookmarkMode.MINI) MiniBookmarkHeight.roundToPx() else 0
            val space = when {
                composer[PanelPresent] != AlignmentLine.Unspecified -> ReadingBookmarkMode.HIDDEN
                top == AlignmentLine.Unspecified -> ReadingBookmarkMode.HIDDEN
                !isStatsChipUnobstructed(miniHeight.toFloat(), top.toFloat(), 4.dp.toPx()) -> ReadingBookmarkMode.MINI
                else -> {
                    val left = composer[PillLeft].toFloat()
                    val right = composer[PillRight].toFloat()
                    val rtl = layoutDirection == LayoutDirection.Rtl
                    val minCenter = MessageSidePadding.toPx() +
                        (width - 2 * MessageSidePadding.toPx()) * AssistantBubbleWidthFraction +
                        ReadingBookmarkHitWidthDp.dp.toPx() / 2f
                    val halfWidth = (right - left) / 2f
                    val center = computeReadingBookmarkStripCenterX(
                        left, right, width.toFloat(), if (rtl) -halfWidth else halfWidth,
                        ReadingBookmarkPillEndInset.toPx(), ReadingBookmarkPawWidthDp.dp.toPx() / 2f,
                        ReadingBookmarkMinHostEdgeMarginDp.dp.toPx(),
                    )
                    x = center.roundToInt()
                    y = composerTop + top
                    readingBookmarkSpace(
                        hostWidthDp = width / density,
                        headerClearanceDp = (y - bounds.topBarHeight) / density,
                        clearsBubble = (if (rtl) width - x else x) >= minCenter.roundToInt(),
                    )
                }
            }
            bookmark.onSpaceChanged(space)
            if (bookmark.mode.abovePill && bookmark.mode.fits(space)) {
                val rise = bookmark.mode.heightDp.dp.roundToPx() + ReadingBookmarkRiseMargin.roundToPx()
                val pawWidth = (ReadingBookmarkPawWidthDp + 10f).dp.roundToPx()
                x -= pawWidth / 2
                y -= rise
                measurables.last().measure(Constraints.fixed(pawWidth, rise + ReadingBookmarkPillOverlap.roundToPx()))
            } else null
        }
        layout(width, height) {
            paw?.place(x, y)
            composer.place(0, composerTop)
        }
    }
}
