package com.simplechat.app.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.rememberMotionEnabled
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
                                translationX = lerpBookmarkFloat(placement.tuckedTranslationX, dragOffsetPx.floatValue, p)
                                alpha = (p * 2.5f).coerceAtMost(1f)
                            },
                    )
                }
            }
        }
    }
}

private const val BookmarkOpenAnimMs = 210
private const val BookmarkCloseAnimMs = 150
private const val BookmarkTabStaggerMs = 25L
private val BookmarkOpenEasing = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)
private val BookmarkEdgeMargin = 8.dp
private val BookmarkShadowBleed = 8.dp
private val BookmarkSwipeDismissThreshold = 36.dp
