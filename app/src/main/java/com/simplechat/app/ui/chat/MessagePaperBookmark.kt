package com.simplechat.app.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.CrayonNoise
import com.simplechat.app.ui.common.MessageBodyLines
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.PaperGrain
import com.simplechat.app.ui.common.jitterContours
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.toJitteredPath
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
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

/**
 * 宿主级手绘堆叠纸片书签浮层：
 * - 无暗幕透明外区拦截（保持聊天内容明亮清晰可读）；
 * - 一两行正文从上沿抽出图标书签，其他消息或贴纸在落点高度横向抽出带文字的纸条；
 * - 支持点击外部、滚动、返回键、以及向根边/屏边轻划（>= 36dp）推回收起；
 * - 遵循 `rememberMotionEnabled()` 减弱动态效果设置。
 */
@Composable
internal fun MessagePaperBookmarkOverlay(
    request: MessageBookmarkRequest?,
    onDismiss: () -> Unit,
    topSafeY: () -> Int,
    bottomSafeY: () -> Int,
    hostOrigin: (() -> Offset)? = null,
    fabBoundsInRoot: () -> Rect? = { null },
    immediateDismiss: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val motionEnabled = rememberMotionEnabled()
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    var mounted by remember { mutableStateOf(request != null) }
    var displayed by remember { mutableStateOf(request) }
    val dragOffsetPx = remember { mutableFloatStateOf(0f) }

    val active = request ?: displayed
    val actions by key(active) {
        produceState(initialValue = active?.actions.orEmpty()) {
            val resolver = active?.resolveActions ?: return@produceState
            try {
                value = resolver()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // 补充操作不可用时仍展示请求自带的基础操作。
                value = active.actions
            }
        }
    }
    var actionTaken by remember(active) { mutableStateOf(false) }
    val tabCount = actions.size
    val tabProgresses = remember(active?.messageId, tabCount) {
        List(tabCount) { Animatable(if (request != null && !motionEnabled) 1f else 0f) }
    }

    LaunchedEffect(request, immediateDismiss, motionEnabled, tabCount) {
        if (request != null) {
            displayed = request
            mounted = true
            dragOffsetPx.floatValue = 0f
            if (tabProgresses.isEmpty()) return@LaunchedEffect
            if (motionEnabled) {
                tabProgresses.forEach { it.snapTo(0f) }
                coroutineScope {
                    tabProgresses.forEachIndexed { index, anim ->
                        launch {
                            if (index > 0) delay(index * BookmarkTabStaggerMs)
                            anim.animateTo(1f, tween(BookmarkOpenAnimMs, easing = BookmarkOpenEasing))
                        }
                    }
                }
            } else {
                tabProgresses.forEach { it.snapTo(1f) }
            }
        } else if (mounted) {
            if (immediateDismiss || !motionEnabled) {
                tabProgresses.forEach { it.snapTo(0f) }
            } else {
                coroutineScope {
                    tabProgresses.forEach { anim ->
                        launch {
                            anim.animateTo(0f, tween(BookmarkCloseAnimMs, easing = MotionEasing))
                        }
                    }
                }
            }
            dragOffsetPx.floatValue = 0f
            mounted = false
            displayed = null
        }
    }

    if ((request == null && immediateDismiss) || (!mounted && request == null) || active == null || actions.isEmpty()) {
        return
    }

    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val isEnglish = configuration.locales.let { locales ->
        !locales.isEmpty && locales[0].language != "zh"
    }
    val wideLabels = isEnglish || density.fontScale > 1.15f

    var fallbackOrigin by remember { mutableStateOf(Offset.Zero) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { fallbackOrigin = it.boundsInRoot().topLeft },
    ) {
        val hostWidthPx = constraints.maxWidth.coerceAtLeast(1)
        val hostHeightPx = constraints.maxHeight.coerceAtLeast(1)
        val hostWidthDp = with(density) { hostWidthPx.toDp().value }

        val bookmarkWidthDp = computeBookmarkWidthDp(hostWidthDp, wideLabels)
        val bookmarkWidthPx = with(density) { bookmarkWidthDp.dp.roundToPx() }
        val edgeMarginPx = with(density) { BookmarkEdgeMargin.roundToPx() }
        val shadowBleedPx = with(density) { BookmarkShadowBleed.roundToPx() }
        val swipeDismissPx = with(density) { BookmarkSwipeDismissThreshold.toPx() }

        val stackHeightPx = with(density) { computeBookmarkStackHeightDp(tabCount, this.density).dp.roundToPx() }

        val origin = hostOrigin?.invoke() ?: fallbackOrigin
        val bubbleRectInHost = if (active.bubbleRectInRoot.isEmpty) {
            Rect.Zero
        } else {
            active.bubbleRectInRoot.translate(-origin.x, -origin.y)
        }
        val pressYInHost = active.pressRootY - origin.y
        val fabRectInHost = fabBoundsInRoot()
            ?.takeUnless { it.isEmpty }
            ?.translate(-origin.x, -origin.y)

        // 透明外区点击拦截层：不压暗画面，点击书签外部即刻收起
        if (request != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(active.messageId) {
                        detectTapGestures(onTap = { latestOnDismiss() })
                    },
            )
        }

        val paneLabel = stringResource(R.string.bookmark_menu_description)
        val elasticReversePx = with(density) { 6.dp.toPx() }
        fun menuGestures(tucked: Float, vertical: Boolean) = Modifier
            .semantics { paneTitle = paneLabel }
            .pointerInput(active.messageId, vertical, tucked, swipeDismissPx) {
                val sign = if (tucked >= 0f) 1f else -1f
                val maxPullPx = abs(tucked).coerceAtLeast(swipeDismissPx * 1.5f)
                var totalDrag = 0f
                var dismissed = false
                fun start(@Suppress("UNUSED_PARAMETER") position: Offset) {
                    totalDrag = 0f
                    dismissed = false
                }
                fun move(amount: Float) {
                    if (dismissed) return
                    totalDrag += amount
                    val pull = totalDrag * sign
                    dragOffsetPx.floatValue = if (pull >= 0f) {
                        pull.coerceAtMost(maxPullPx) * sign
                    } else {
                        (pull * 0.2f).coerceAtLeast(-elasticReversePx) * sign
                    }
                    if (pull >= swipeDismissPx) {
                        dismissed = true
                        latestOnDismiss()
                    }
                }
                fun finish() {
                    if (!dismissed) dragOffsetPx.floatValue = 0f
                }
                if (vertical) {
                    detectVerticalDragGestures(::start, ::finish, ::finish) { _, dy -> move(dy) }
                } else {
                    detectHorizontalDragGestures(::start, ::finish, ::finish) { _, dx -> move(dx) }
                }
            }

        fun runAction(action: MessageAction) {
            if (request == null || actionTaken) return
            actionTaken = true
            latestOnDismiss()
            action.onClick()
        }

        if (active.shortBody && !bubbleRectInHost.isEmpty) {
            val row = computeShortBookmarkPlacement(
                hostWidth = hostWidthPx,
                hostHeight = hostHeightPx,
                topSafeY = topSafeY(),
                bottomSafeY = bottomSafeY(),
                bubbleRect = bubbleRectInHost,
                isUser = active.isUser,
                rowWidth = with(density) { 46.dp.roundToPx() * tabCount },
                rowHeight = with(density) { 56.dp.roundToPx() },
                edgeMargin = edgeMarginPx,
                fabAvoidanceRect = fabRectInHost,
            )
            val tucked = row.height.toFloat() * if (row.above) 1f else -1f
            ShortMessageBookmarks(
                placement = row,
                request = active,
                actions = actions,
                progresses = tabProgresses,
                drag = dragOffsetPx,
                motionEnabled = motionEnabled,
                onAction = ::runAction,
                modifier = menuGestures(tucked, vertical = true),
            )
            return@BoxWithConstraints
        }

        val placement = computeBookmarkPlacement(
            hostWidth = hostWidthPx,
            hostHeight = hostHeightPx,
            topSafeY = topSafeY(),
            bottomSafeY = bottomSafeY(),
            bubbleRect = bubbleRectInHost,
            pressY = pressYInHost,
            isUser = active.isUser,
            bookmarkWidth = bookmarkWidthPx,
            bookmarkHeight = stackHeightPx,
            edgeMargin = edgeMarginPx,
            fabAvoidanceRect = fabRectInHost,
            fabPaddingPx = edgeMarginPx,
        )

        // 轻量裁切槽位：仅挂在浮层槽位上，绝不给气泡本身加 clip
        val slotLeft = if (placement.mode == BookmarkAttachMode.INNER_EDGE_OVERLAY && placement.side == BookmarkSide.RIGHT) {
            (placement.clipLeft - shadowBleedPx).coerceAtLeast(0)
        } else {
            placement.clipLeft
        }
        val slotRight = if (placement.mode == BookmarkAttachMode.INNER_EDGE_OVERLAY && placement.side == BookmarkSide.LEFT) {
            (placement.clipRight + shadowBleedPx).coerceAtMost(hostWidthPx)
        } else {
            placement.clipRight
        }
        val slotWidthPx = (slotRight - slotLeft).coerceAtLeast(1)

        Box(
            modifier = Modifier
                .offset { IntOffset(slotLeft, 0) }
                .width(with(density) { slotWidthPx.toDp() })
                .fillMaxHeight()
                .clipToBounds(),
        ) {
            Column(
                modifier = Modifier
                    .offset { IntOffset(placement.x - slotLeft, placement.y) }
                    .width(bookmarkWidthDp.dp)
                    .heightIn(max = with(density) { placement.maxHeight.toDp() })
                    .verticalScroll(rememberScrollState())
                    .then(menuGestures(placement.tuckedTranslationX, vertical = false)),
                verticalArrangement = Arrangement.spacedBy(BookmarkTabSlotGapDp.dp),
                horizontalAlignment = if (placement.side == BookmarkSide.RIGHT) Alignment.Start else Alignment.End,
            ) {
                actions.forEachIndexed { index, action ->
                    val tabWidthDp = computeBookmarkTabWidthDp(index, bookmarkWidthDp)
                    val tabAnim = tabProgresses.getOrNull(index)
                    BookmarkRibbonTab(
                        action = action,
                        index = index,
                        side = placement.side,
                        mode = placement.mode,
                        seed = active.seed + index * 17,
                        motionEnabled = motionEnabled,
                        onClick = { runAction(action) },
                        modifier = Modifier
                            .width(tabWidthDp.dp)
                            .height(BookmarkTabTouchHeightDp.dp)
                            .graphicsLayer {
                                val p = tabAnim?.value ?: 1f
                                translationX = lerpFloat(placement.tuckedTranslationX, dragOffsetPx.floatValue, p)
                                alpha = (p * 2.5f).coerceAtMost(1f)
                            },
                    )
                }
            }
        }
    }
}

/** 单条横向手绘纸片书签形状（供绘制与测试共享）。 */
@Immutable
internal class PaperBookmarkRibbonShape(
    private val anchorEdge: BookmarkSide,
    private val tail: BookmarkRibbonTail,
    private val seed: Int,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(
            buildRibbonTabPath(
                size = size,
                side = anchorEdge,
                tail = tail,
                seed = seed,
                density = density,
                inset = 0f,
                closeRoot = true,
            ),
        )

    override fun equals(other: Any?): Boolean =
        other is PaperBookmarkRibbonShape && anchorEdge == other.anchorEdge && tail == other.tail && seed == other.seed

    override fun hashCode(): Int = (anchorEdge.hashCode() * 31 + tail.hashCode()) * 31 + seed
}

@Composable
internal fun BookmarkRibbonTab(
    action: MessageAction,
    index: Int,
    side: BookmarkSide,
    mode: BookmarkAttachMode,
    seed: Int,
    motionEnabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    verticalAbove: Boolean? = null,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val paperColor = bookmarkRibbonPaperColor(index, dark)
    val borderColor = colors.crayonLine
    val tint = if (action.destructive) colors.danger else MaterialTheme.colorScheme.onSurface
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressPullPx by animateDpAsState(
        targetValue = if (pressed && motionEnabled) 2.dp else 0.dp,
        animationSpec = tween(80),
        label = "bookmarkRibbonPress$index",
    )
    val fill = if (pressed) lerp(paperColor, borderColor, if (dark) 0.14f else 0.08f) else paperColor
    val pullSign = if (side == BookmarkSide.RIGHT) 1 else -1
    val surface = Modifier.bookmarkRibbonSurface(
        side = side,
        mode = mode,
        tail = bookmarkRibbonTail(index),
        seed = seed,
        paperColor = fill,
        borderColor = borderColor,
        shadowColor = colors.hardShadow,
        dark = dark,
    )

    Box(
        modifier = modifier
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClickLabel = action.label,
                onClick = onClick,
            )
            .semantics { contentDescription = action.label },
        contentAlignment = Alignment.Center,
    ) {
        if (verticalAbove != null) {
            ShortBookmarkPaper(action, index, verticalAbove, pressPullPx, tint, surface)
            return@Box
        }
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = BookmarkTabVerticalInset)
                .offset { IntOffset(pressPullPx.roundToPx() * pullSign, 0) }
                .then(surface)
                .padding(
                    start = if (side == BookmarkSide.RIGHT) 10.dp else 14.dp,
                    end = if (side == BookmarkSide.RIGHT) 14.dp else 10.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (side == BookmarkSide.RIGHT) Arrangement.Start else Arrangement.End,
        ) {
            Icon(
                imageVector = action.icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = action.shortLabel,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = 12.5.sp,
                    lineHeight = 15.sp,
                ),
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun bookmarkRibbonPaperColor(index: Int, dark: Boolean): Color =
    when (Math.floorMod(index, 4)) {
        // 温柔杏桃纸（夹手账）
        0 -> if (dark) Color(0xFF42322A) else Color(0xFFFCE8D5)
        // 奶油鹅黄纸（记下来）
        1 -> if (dark) Color(0xFF3F3828) else Color(0xFFFAF0C8)
        // 雾蓝晴空纸（去画图）
        2 -> if (dark) Color(0xFF2B3844) else Color(0xFFDCEBF5)
        // 鼠尾草浅绿纸（看大图 / 第 4 条）
        else -> if (dark) Color(0xFF2C3B2D) else Color(0xFFDFF0DC)
    }

private fun Modifier.bookmarkRibbonSurface(
    side: BookmarkSide,
    mode: BookmarkAttachMode,
    tail: BookmarkRibbonTail,
    seed: Int,
    paperColor: Color,
    borderColor: Color,
    shadowColor: Color,
    dark: Boolean,
): Modifier = drawWithCache {
    val strokePx = BookmarkStrokeWidth.toPx()
    val insetPx = strokePx / 2f + 0.5.dp.toPx()
    val valid = size.width > insetPx * 2f + 16f && size.height > insetPx * 2f + 8f
    if (!valid) {
        return@drawWithCache onDrawWithContent { drawContent() }
    }

    val fillPath = buildRibbonTabPath(
        size = size,
        side = side,
        tail = tail,
        seed = seed,
        density = this,
        inset = 0f,
        closeRoot = true,
    )
    val openRoot = mode == BookmarkAttachMode.TUCKED_OUTSIDE
    val strokeSource = buildRibbonTabPath(
        size = size,
        side = side,
        tail = tail,
        seed = seed,
        density = this,
        inset = insetPx,
        closeRoot = !openRoot,
    )
    val borderPath = jitterContours(
        source = strokeSource,
        step = 3.2.dp.toPx(),
        amplitude = 0.65.dp.toPx(),
        frequency = 1f / 20.dp.toPx(),
        seed = seed,
        pinEnds = openRoot,
    ).toJitteredPath()
    val borderStroke = Stroke(
        width = strokePx,
        cap = StrokeCap.Round,
        join = StrokeJoin.Round,
    )
    val grainBrush = PaperGrain.brush(dark, density)
    val creaseWidthPx = BookmarkCreaseWidth.toPx().coerceAtMost(size.width * 0.28f)
    val creaseBrush = if (openRoot) {
        val creaseInk = shadowColor.copy(alpha = 0.24f)
        if (side == BookmarkSide.RIGHT) {
            Brush.horizontalGradient(
                colors = listOf(creaseInk, Color.Transparent),
                startX = 0f,
                endX = creaseWidthPx,
            )
        } else {
            Brush.horizontalGradient(
                colors = listOf(Color.Transparent, creaseInk),
                startX = size.width - creaseWidthPx,
                endX = size.width,
            )
        }
    } else {
        null
    }
    val creaseLeft = if (side == BookmarkSide.RIGHT) 0f else size.width - creaseWidthPx
    val shadowDx = if (side == BookmarkSide.RIGHT) (-3).dp.toPx() else 3.dp.toPx()
    val shadowDy = 3.dp.toPx()

    onDrawWithContent {
        if (!openRoot) {
            translate(shadowDx, shadowDy) {
                drawPath(fillPath, shadowColor)
            }
        }
        clipPath(fillPath) {
            drawPath(fillPath, paperColor)
            drawRect(brush = grainBrush)
            if (creaseBrush != null) {
                drawRect(
                    brush = creaseBrush,
                    topLeft = Offset(creaseLeft, 0f),
                    size = Size(creaseWidthPx, size.height),
                )
            }
        }
        drawContent()
        drawPath(borderPath, borderColor, style = borderStroke)
    }
}

private fun buildRibbonTabPath(
    size: Size,
    side: BookmarkSide,
    tail: BookmarkRibbonTail,
    seed: Int,
    density: Density,
    inset: Float,
    closeRoot: Boolean,
): Path = with(density) {
    val w = size.width
    val h = size.height
    if (w <= inset * 2f + 16f || h <= inset * 2f + 8f) return Path()

    val topY = inset
    val bottomY = h - inset
    val midY = (topY + bottomY) / 2f
    val innerW = w - inset * 2f
    val tailLen = 11.dp.toPx().coerceAtMost(innerW * 0.22f)
    val waveAmp = 0.85.dp.toPx()
    val scale = density.density.coerceAtLeast(0.5f)
    val horizSteps = (innerW / 8.dp.toPx()).roundToInt().coerceIn(4, 18)

    fun edgeWave(t: Float, xPx: Float, rowSeed: Int): Float {
        // 两端收平，保证与根边及旗尾尖角干净衔接
        val taper = (minOf(t, 1f - t) / 0.18f).coerceIn(0f, 1f)
        val smooth = taper * taper * (3f - 2f * taper)
        return CrayonNoise.sample((xPx / scale) * 0.055f, rowSeed * 0.7f, seed + rowSeed) * waveAmp * smooth
    }

    Path().apply {
        if (side == BookmarkSide.RIGHT) {
            val rootX = if (closeRoot) inset else 0f
            val outerX = w - inset
            val topEndX = when (tail) {
                BookmarkRibbonTail.SWALLOWTAIL -> outerX
                BookmarkRibbonTail.PENNANT -> outerX - tailLen
                BookmarkRibbonTail.ANGLED_CUT -> outerX
            }
            val bottomEndX = when (tail) {
                BookmarkRibbonTail.SWALLOWTAIL -> outerX
                BookmarkRibbonTail.PENNANT -> outerX - tailLen
                BookmarkRibbonTail.ANGLED_CUT -> outerX - tailLen * 0.65f
            }

            moveTo(rootX, topY)
            for (i in 1..horizSteps) {
                val t = i.toFloat() / horizSteps
                val x = lerpFloat(rootX, topEndX, t)
                lineTo(x, topY + edgeWave(t, x, 1))
            }

            when (tail) {
                BookmarkRibbonTail.SWALLOWTAIL -> {
                    lineTo(outerX - tailLen * 0.85f, midY)
                    lineTo(bottomEndX, bottomY)
                }
                BookmarkRibbonTail.PENNANT -> {
                    lineTo(outerX, midY)
                    lineTo(bottomEndX, bottomY)
                }
                BookmarkRibbonTail.ANGLED_CUT -> {
                    for (j in 1..4) {
                        val u = j / 4f
                        val y = lerpFloat(topY, bottomY, u)
                        val baseX = lerpFloat(topEndX, bottomEndX, u)
                        val jitter = if (j < 4) CrayonNoise.sample(u * 3.1f, 2.3f, seed + 29) * 1.4.dp.toPx() else 0f
                        lineTo((baseX + jitter).coerceIn(rootX + 8f, outerX), y)
                    }
                }
            }

            for (i in 1..horizSteps) {
                val t = i.toFloat() / horizSteps
                val x = lerpFloat(bottomEndX, rootX, t)
                lineTo(x, bottomY + edgeWave(t, x, 2))
            }
            if (closeRoot) close()
        } else {
            val rootX = if (closeRoot) w - inset else w
            val outerX = inset
            val topEndX = when (tail) {
                BookmarkRibbonTail.SWALLOWTAIL -> outerX
                BookmarkRibbonTail.PENNANT -> outerX + tailLen
                BookmarkRibbonTail.ANGLED_CUT -> outerX
            }
            val bottomEndX = when (tail) {
                BookmarkRibbonTail.SWALLOWTAIL -> outerX
                BookmarkRibbonTail.PENNANT -> outerX + tailLen
                BookmarkRibbonTail.ANGLED_CUT -> outerX + tailLen * 0.65f
            }

            moveTo(rootX, topY)
            for (i in 1..horizSteps) {
                val t = i.toFloat() / horizSteps
                val x = lerpFloat(rootX, topEndX, t)
                lineTo(x, topY + edgeWave(t, x, 1))
            }

            when (tail) {
                BookmarkRibbonTail.SWALLOWTAIL -> {
                    lineTo(outerX + tailLen * 0.85f, midY)
                    lineTo(bottomEndX, bottomY)
                }
                BookmarkRibbonTail.PENNANT -> {
                    lineTo(outerX, midY)
                    lineTo(bottomEndX, bottomY)
                }
                BookmarkRibbonTail.ANGLED_CUT -> {
                    for (j in 1..4) {
                        val u = j / 4f
                        val y = lerpFloat(topY, bottomY, u)
                        val baseX = lerpFloat(topEndX, bottomEndX, u)
                        val jitter = if (j < 4) CrayonNoise.sample(u * 3.1f, 2.3f, seed + 29) * 1.4.dp.toPx() else 0f
                        lineTo((baseX - jitter).coerceIn(outerX, rootX - 8f), y)
                    }
                }
            }

            for (i in 1..horizSteps) {
                val t = i.toFloat() / horizSteps
                val x = lerpFloat(bottomEndX, rootX, t)
                lineTo(x, bottomY + edgeWave(t, x, 2))
            }
            if (closeRoot) close()
        }
    }
}

private fun lerpFloat(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

private val RibbonWidthVariations = floatArrayOf(0f, -6f, -3f, -2f)
private const val BookmarkOpenAnimMs = 210
private const val BookmarkCloseAnimMs = 150
private const val BookmarkTabStaggerMs = 25L
private val BookmarkOpenEasing = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)
private const val BookmarkTabTouchHeightDp = 44f
private const val BookmarkTabSlotGapDp = 2f
private val BookmarkTabVerticalInset = 2.dp
private val BookmarkEdgeMargin = 8.dp
private val BookmarkShadowBleed = 8.dp
private val BookmarkStrokeWidth = 1.6.dp
private val BookmarkCreaseWidth = 8.dp
private val BookmarkSwipeDismissThreshold = 36.dp
