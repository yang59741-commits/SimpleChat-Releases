package com.simplechat.app.ui.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * 聊天流的滚动助手。
 *
 * ## 前提：列表是**顶部为原点**（对齐官方）
 *
 * `MessageList` 用 `reverseLayout = false`：最旧一条在下标 0（视觉顶部），
 * 最新的在最后。**这是为流式服务的** —— 锚点钉在条目的**顶边**，于是流式消息
 * （永远是最后一条）在自己的**底边**长高，也就是长在视口**下方**：
 * 屏上已显示内容纹丝不动，一行业务代码都不需要。
 *
 * 反过来用 `reverseLayout = true`（锚点钉底边）：同一条消息在底边继续长，
 * 就把已显示内容整体往上顶（实测 0.5s 滑走 861px，手拦不住）。
 *
 * 落点"点进对话就是底部"由 `ChatScreen` 的
 * `LazyListState(initialFirstVisibleItemIndex = Int.MAX_VALUE)` 解决 ——
 * 下标给到末尾之外，LazyList 自动夹到最后一条。**是布局参数，不是一次滚动**，
 * 首帧就在底部，不需要重试、不需要等高度量出来。
 */

/** 回到底部。给一个超大 delta，`ScrollableState` 会自动夹到内容末尾。 */
suspend fun LazyListState.scrollToBottom() {
    scrollBy(1_000_000_000f)
}

/**
 * 是否已贴底。
 *
 * 顶部为原点，"贴底"= **不能再往前滚**（已在内容末尾）。O(1)，
 * 不依赖任何一条的高度、也不需要减总高。
 */
fun LazyListState.isAtBottom(): Boolean = !canScrollForward

/** The last row may become taller than the viewport in this very measure.
 * LazyColumn clamps an offset beyond its trailing edge to the actual bottom, including contentPadding.
 * Half the Int range leaves room for the lazy layout's viewport and padding arithmetic.
 */
internal fun LazyListState.requestBottomForMeasure(lastIndex: Int) {
    if (lastIndex >= 0) requestScrollToItem(lastIndex, Int.MAX_VALUE / 2)
}

/** 同 [isAtBottom]，状态化版本，供 UI 订阅（回到底部按钮的显隐）。 */
@Composable
fun rememberIsAtBottom(state: LazyListState): State<Boolean> = remember(state) {
    derivedStateOf { state.isAtBottom() }
}

/** 顶栏收起会减小列表的顶部留白，不能用同一个“是否贴底”信号来回切换。 */
@Composable
internal fun rememberReadingHistory(listState: LazyListState, detached: Boolean): Boolean {
    if (!detached || (listState.isAtBottom() && !listState.isScrollInProgress)) return false

    var reading by remember(listState) { mutableStateOf(false) }
    LaunchedEffect(listState) {
        // 条目 offset 不含顶部留白。按完整视口判定，确保收起顶栏后仍有内容在下方。
        // 一次阅读期间只触发一次，回到底部停稳或恢复跟随后再展开。
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return@snapshotFlow false
            last.index < info.totalItemsCount - 1 ||
                last.offset + last.size + info.afterContentPadding > info.viewportSize.height
        }.first { it }
        reading = true
    }
    return reading
}

/** 停手后滚动条多久淡出。 */
private const val ScrollBarFadeDelayMs = 700L

/** 滑块宽度、最短长度。 */
private val ScrollBarWidth = 3.dp
private val ScrollBarMinThumb = 28.dp

/**
 * 安卓原生那种**细滚动条**：滚动时出现、停手后淡出。
 *
 * Compose 没给 `LazyColumn` 自带滚动条，这里照原生观感做一个：细、圆头、半透明，
 * 只在滚动时可见。
 *
 * ⚠️ 位置与长度按**条目比例**估算 —— Compose 只暴露条目数，不暴露内容总高度。
 * 聊天流里条目高度差异极大（一条几行 vs 一条几十万字），所以它只是
 * "我大概在读哪一段"的提示，不是精确比例尺。
 *
 * ⚠️ **滚动状态一律在绘制期读，组合期一个都不碰。** `layoutInfo` /
 * `firstVisibleItemIndex` 滚一帧变一次，落在组合里就是**每帧重组**；再叠上
 * `BoxWithConstraints`（`SubcomposeLayout`，每次测量都要子组合一次）与
 * `offset(Dp)`（每帧重新布局），这根 3dp 的小条就成了拖垮滚动的那根稻草。
 * 现在整条滑块只是一段绘制：**不重组、不测量、不布局**，每帧至多重画一个圆角矩形。
 */
@Composable
fun VerticalScrollBar(
    state: LazyListState,
    modifier: Modifier = Modifier,
) {
    var scrolling by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress }.collect { inProgress ->
            if (inProgress) {
                scrolling = true
            } else {
                delay(ScrollBarFadeDelayMs)
                scrolling = false
            }
        }
    }
    val fade by animateFloatAsState(
        targetValue = if (scrolling) 1f else 0f,
        animationSpec = tween(200),
        label = "scrollBarAlpha",
    )
    val thumbColor = LocalChatColors.current.processText

    Box(
        modifier = modifier
            .padding(horizontal = 3.dp)
            .width(ScrollBarWidth)
            .drawWithCache {
                val radius = size.width / 2
                val minThumb = ScrollBarMinThumb.toPx()
                onDrawBehind {
                    /*
                     * 这里的快照读（`fade`、`state.layoutInfo`）都落在**绘制阶段**：
                     * 只让这一层重画，不触发重组与重新布局。
                     */
                    if (fade <= 0.01f) return@onDrawBehind
                    val info = state.layoutInfo
                    val total = info.totalItemsCount
                    if (total <= 0) return@onDrawBehind

                    val visibleCount = info.visibleItemsInfo.size.coerceAtLeast(1)
                    val thumbFraction = (visibleCount.toFloat() / total).coerceIn(0.06f, 1f)
                    // 顶部为原点：下标 0 在视觉**顶部**，进度正着算
                    val startFraction = (state.firstVisibleItemIndex.toFloat() / total)
                        .coerceIn(0f, 1f - thumbFraction)

                    val track = size.height
                    val thumbHeight = (track * thumbFraction).coerceAtLeast(minThumb)
                    val top = (track * startFraction).coerceIn(0f, track - thumbHeight)

                    drawRoundRect(
                        color = thumbColor,
                        topLeft = Offset(0f, top),
                        size = Size(size.width, thumbHeight),
                        cornerRadius = CornerRadius(radius),
                        alpha = 0.38f * fade,
                    )
                }
            },
    )
}
