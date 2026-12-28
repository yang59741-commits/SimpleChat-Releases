package com.simplechat.app.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import com.simplechat.app.ui.common.MessageBodyLines
import kotlin.math.roundToInt

/**
 * 无重组气泡边界容器：在布局阶段写入、仅在长按瞬间读取，
 * 避免滚动期间写入 Snapshot 状态触发重组（与 `HorizontalScrollRegion` 同模式）。
 */
class AnchorBoundsHolder {
    var rectInRoot: Rect = Rect.Zero
    var pressRootY: Float? = null
    internal var coordinates: LayoutCoordinates? = null
    internal val bodyLines = MessageBodyLines()
    internal var bodyAnchor = false

    internal inline fun recordPress(rect: Rect, local: Offset, toRoot: (Offset) -> Offset) {
        rectInRoot = rect
        pressRootY = toRoot(local).y
    }
}

/**
 * 无重组宿主原点容器：挂在 `ChatScreen` 主内容容器上，用于把根坐标折算到宿主局部坐标。
 */
class HostOriginHolder {
    var origin: Offset = Offset.Zero
}

/**
 * 长按消息或贴纸触发的纸片书签请求，交由宿主顶层唯一浮层展示。
 */
data class MessageBookmarkRequest(
    val messageId: String,
    val isUser: Boolean,
    val bubbleRectInRoot: Rect,
    val pressRootY: Float,
    val selectedSticker: AlieSticker? = null,
    val actions: List<MessageAction>,
    val seed: Int,
    /** 可选异步补充动作列表（保留兼容字段，避免调用方改动）。 */
    val resolveActions: (suspend () -> List<MessageAction>)? = null,
    val shortBody: Boolean = false,
)

internal enum class BookmarkSide { LEFT, RIGHT }

internal enum class BookmarkAttachMode { TUCKED_OUTSIDE, INNER_EDGE_OVERLAY }

/** 每条横向纸片书签的外尾剪裁样式（对应手绘稿中的燕尾 / 尖旗 / 斜裁纸条）。 */
internal enum class BookmarkRibbonTail {
    /** 燕尾 V 形缺口 `═══<`。 */
    SWALLOWTAIL,
    /** 尖头旗帜 `═══>`。 */
    PENNANT,
    /** 斜裁手撕纸边 `═══/`。 */
    ANGLED_CUT,
}

internal data class BookmarkPlacement(
    val side: BookmarkSide,
    val mode: BookmarkAttachMode,
    val x: Int,
    val y: Int,
    val maxHeight: Int,
    val clipLeft: Int,
    val clipRight: Int,
    /** Hidden offset before pulling out (signed px relative to x). */
    val tuckedTranslationX: Float,
)

internal fun bookmarkRibbonTail(index: Int): BookmarkRibbonTail =
    BookmarkRibbonTail.entries[Math.floorMod(index, BookmarkRibbonTail.entries.size)]

internal fun computeBookmarkWidthDp(
    hostWidthDp: Float,
    wideLabels: Boolean,
): Float {
    val desired = if (wideLabels) 112f else 106f
    val cap = (hostWidthDp * 0.44f).coerceAtLeast(88f)
    return desired.coerceAtMost(cap)
}

internal fun computeBookmarkTabWidthDp(
    index: Int,
    maxWidthDp: Float,
): Float {
    val variation = RibbonWidthVariations[Math.floorMod(index, RibbonWidthVariations.size)]
    val minWidth = 84f.coerceAtMost(maxWidthDp)
    return (maxWidthDp + variation).coerceIn(minWidth, maxWidthDp)
}

internal fun computeBookmarkStackHeightDp(tabCount: Int, density: Float = 1f): Float {
    if (tabCount <= 0) return 0f
    // 与 Column 逐项取整一致，不能用滚动容器裁切后的高度反推原始高度。
    val tab = (BookmarkTabTouchHeightDp * density).roundToInt()
    val gap = (BookmarkTabSlotGapDp * density).roundToInt()
    return (tabCount * tab + (tabCount - 1) * gap) / density
}

/**
 * 确定性纸片书签排布算法（纯像素计算，支持 JVM 单测）：
 * - AI 气泡优先贴右侧拉出（[BookmarkAttachMode.TUCKED_OUTSIDE]），宽气泡/宽表格/窄屏自动退化至右内缘浮出（[BookmarkAttachMode.INNER_EDGE_OVERLAY]）；
 * - 用户气泡完整左右镜像；
 * - 纵向按长按落点居中并钳制在 `[topSafeY, bottomSafeY]`；
 * - 与底部悬浮按钮（`回到底部` / `继续阅读`）存在包围盒碰撞时自动上移避让。
 */
internal fun computeBookmarkPlacement(
    hostWidth: Int,
    hostHeight: Int,
    topSafeY: Int,
    bottomSafeY: Int,
    bubbleRect: Rect,
    pressY: Float,
    isUser: Boolean,
    bookmarkWidth: Int,
    bookmarkHeight: Int,
    edgeMargin: Int,
    fabAvoidanceRect: Rect? = null,
    fabPaddingPx: Int = edgeMargin,
): BookmarkPlacement {
    val safeHostWidth = hostWidth.coerceAtLeast(1)
    val safeHostHeight = hostHeight.coerceAtLeast(1)
    val clampedTopSafeY = topSafeY.coerceIn(0, safeHostHeight - 1)
    val clampedBottomSafeY = bottomSafeY.coerceIn(clampedTopSafeY + 1, safeHostHeight)
    val safeWidth = bookmarkWidth.coerceAtLeast(1)
    val safeEdge = edgeMargin.coerceAtLeast(0)
    val maxValidX = (safeHostWidth - safeWidth).coerceAtLeast(0)

    val side = if (isUser) BookmarkSide.LEFT else BookmarkSide.RIGHT
    val validBubble = !bubbleRect.isEmpty && bubbleRect.right > bubbleRect.left && bubbleRect.bottom > bubbleRect.top

    val mode: BookmarkAttachMode
    val x: Int
    val clipLeft: Int
    val clipRight: Int
    val tuckedTranslationX: Float

    if (side == BookmarkSide.RIGHT) {
        val availableRight = if (validBubble) safeHostWidth - bubbleRect.right - safeEdge else -1f
        if (validBubble && bubbleRect.right >= 0f && availableRight >= safeWidth) {
            mode = BookmarkAttachMode.TUCKED_OUTSIDE
            x = bubbleRect.right.roundToInt().coerceIn(0, maxValidX)
            clipLeft = x
            clipRight = safeHostWidth
            tuckedTranslationX = -safeWidth.toFloat()
        } else {
            mode = BookmarkAttachMode.INNER_EDGE_OVERLAY
            x = (safeHostWidth - safeWidth - safeEdge).coerceAtLeast(safeEdge).coerceAtMost(maxValidX)
            clipLeft = x
            clipRight = safeHostWidth
            tuckedTranslationX = (safeHostWidth - x).toFloat()
        }
    } else {
        val availableLeft = if (validBubble) bubbleRect.left - safeEdge else -1f
        if (validBubble && bubbleRect.left <= safeHostWidth && availableLeft >= safeWidth) {
            mode = BookmarkAttachMode.TUCKED_OUTSIDE
            x = (bubbleRect.left - safeWidth).roundToInt().coerceIn(0, maxValidX)
            clipLeft = 0
            clipRight = (x + safeWidth).coerceIn(0, safeHostWidth)
            tuckedTranslationX = safeWidth.toFloat()
        } else {
            mode = BookmarkAttachMode.INNER_EDGE_OVERLAY
            x = safeEdge.coerceAtMost((safeHostWidth - safeWidth - safeEdge).coerceAtLeast(0))
            clipLeft = 0
            clipRight = (x + safeWidth).coerceIn(0, safeHostWidth)
            tuckedTranslationX = -(x + safeWidth).toFloat()
        }
    }

    val safeHeight = (clampedBottomSafeY - clampedTopSafeY).coerceAtLeast(1)
    val effectiveHeight = bookmarkHeight.coerceAtLeast(1).coerceAtMost(safeHeight)
    val maxY = (clampedBottomSafeY - effectiveHeight).coerceAtLeast(clampedTopSafeY)
    val rawY = (pressY - effectiveHeight / 2f).roundToInt()
    var y = rawY.coerceIn(clampedTopSafeY, maxY)
    var maxHeight = safeHeight

    if (fabAvoidanceRect != null && !fabAvoidanceRect.isEmpty) {
        val fab = fabAvoidanceRect.inflate(fabPaddingPx.coerceAtLeast(0).toFloat())
        val horizontalOverlap = x < fab.right && (x + safeWidth) > fab.left
        val verticalOverlap = y < fab.bottom && (y + effectiveHeight) > fab.top
        if (horizontalOverlap && verticalOverlap) {
            val above = fab.top.toInt() - clampedTopSafeY
            val below = clampedBottomSafeY - kotlin.math.ceil(fab.bottom).toInt()
            // 横屏或分屏下，单纯把顶部钳到安全区内仍会遮住悬浮钮。给可滚动的纸片栈留一侧。
            if (above >= effectiveHeight || (above >= below && above > 0)) {
                y = clampedTopSafeY + (above - effectiveHeight).coerceAtLeast(0)
                if (above < effectiveHeight) maxHeight = above
            } else if (below > 0) {
                y = clampedBottomSafeY - below
                if (below < effectiveHeight) maxHeight = below
            }
        }
    }

    return BookmarkPlacement(
        side = side,
        mode = mode,
        x = x,
        y = y,
        maxHeight = maxHeight,
        clipLeft = clipLeft,
        clipRight = clipRight,
        tuckedTranslationX = tuckedTranslationX,
    )
}

/**
 * 零重组追踪可长按节点的根坐标边界，并在触摸按下瞬间同步至行级 [target]。
 * 不添加 `Modifier.clip`，严格遵守超长气泡命中测试约定（§31）。
 */
@Composable
internal fun Modifier.trackBookmarkAnchor(
    target: AnchorBoundsHolder?,
    pressListener: Modifier = Modifier,
    fallbackToLayout: Boolean = true,
    bodyAnchor: Boolean = false,
): Modifier {
    if (target == null) return this.then(pressListener)
    val local = remember { AnchorBoundsHolder() }
    return this
        .onGloballyPositioned { coordinates ->
            val rect = coordinates.boundsInRoot()
            local.rectInRoot = rect
            local.coordinates = coordinates
            if (fallbackToLayout) {
                target.rectInRoot = rect
                target.bodyAnchor = bodyAnchor
            }
        }
        .pointerInput(target, local, bodyAnchor) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull() ?: continue
                    if (change.pressed && !change.previousPressed && !local.rectInRoot.isEmpty) {
                        // 可见区域已经裁剪，不能用其顶部加上相对于完整气泡的按压坐标。
                        val coords = local.coordinates?.takeIf { it.isAttached } ?: continue
                        target.bodyAnchor = bodyAnchor
                        target.recordPress(local.rectInRoot, change.position, coords::localToRoot)
                    }
                }
            }
        }
        .then(pressListener)
}

private val RibbonWidthVariations = floatArrayOf(0f, -6f, -3f, -2f)
internal const val BookmarkTabTouchHeightDp = 44f
internal const val BookmarkTabSlotGapDp = 2f
