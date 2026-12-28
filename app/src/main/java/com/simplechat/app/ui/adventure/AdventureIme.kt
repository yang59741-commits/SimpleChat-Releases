package com.simplechat.app.ui.adventure

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.chat.requestBottomForMeasure
import com.simplechat.app.ui.theme.LocalChatColors
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun rememberAdventureIme(): AdventureIme {
    val insets = WindowInsets.ime
    val source = WindowInsets.imeAnimationSource
    val target = WindowInsets.imeAnimationTarget
    return remember(insets, source, target) { AdventureIme(insets, source, target) }
}

internal class AdventureIme(
    private val insets: WindowInsets,
    private val source: WindowInsets,
    private val target: WindowInsets,
) {
    fun progress(density: Density): Float {
        val current = insets.getBottom(density)
        if (current == 0) return 0f
        // 升起时以目标高度为准，收起时以起点为准。没有动画信息时直接切换。
        val full = target.getBottom(density).takeIf { it > 0 } ?: source.getBottom(density)
        return if (current >= full) 1f else current.toFloat() / full
    }
}

internal fun Modifier.hideBoardWithIme(ime: AdventureIme): Modifier =
    clipToBounds().layout { measurable, constraints ->
        val board = measurable.measure(constraints)
        val visible = (board.height * (1f - ime.progress(this))).roundToInt()
        layout(board.width, visible) { board.placeRelative(0, 0) }
    }

// 只在布局阶段记录高度。键盘运动期间复用同宽的末屏，避免逐帧重排长消息。
internal class AdventureViewport {
    private var width = -1
    private var closedHeight = 0
    var measuredHeight = 0
        private set

    fun measure(width: Int, available: Int, progress: Float, follow: Boolean): Int {
        if (width != this.width || progress == 0f) {
            this.width = width
            closedHeight = available
        }
        measuredHeight = if (follow && progress > 0f && progress < 1f) {
            maxOf(closedHeight, available)
        } else available
        return measuredHeight
    }

    // 短对话仍然靠上，只有超出当前可见范围的部分需要向上平移。
    fun shift(available: Int, contentBottom: Int): Int =
        (minOf(measuredHeight, contentBottom) - available).coerceAtLeast(0)
}

// 与 LazyColumn 头尾额外的内边距相抵，让滚动中的文字延伸到半透明控件下方。
internal val AdventureEdgeOverlap = 32.dp

@Composable
internal fun Modifier.adventureViewport(
    ime: AdventureIme,
    state: LazyListState,
    lastIndex: Int,
    follow: Boolean,
): Modifier {
    val viewport = remember(state) { AdventureViewport() }
    val paper = LocalChatColors.current.pageBackground
    val density = LocalDensity.current
    val overlap = with(density) { AdventureEdgeOverlap.roundToPx() }
    val fadeHeight = overlap + with(density) { 10.dp.toPx() }
    val (topFade, bottomFade) = remember(paper, fadeHeight) {
        val colors = listOf(paper, paper.copy(alpha = 0.88f), paper.copy(alpha = 0.46f), paper.copy(alpha = 0f))
        Brush.verticalGradient(colors, endY = fadeHeight) to
            Brush.verticalGradient(colors.asReversed(), endY = fadeHeight)
    }
    return drawWithContent {
        val top = -overlap * (1f - ime.progress(this))
        val bottom = size.height + overlap
        val band = Size(size.width, fadeHeight)
        clipRect(top = top, bottom = bottom) {
            this@drawWithContent.drawContent()
            if (state.canScrollBackward) translate(top = top) { drawRect(topFade, size = band) }
            if (state.canScrollForward) translate(top = bottom - fadeHeight) { drawRect(bottomFade, size = band) }
        }
    }.layout { measurable, constraints ->
        val available = constraints.maxHeight
        val pin = follow && !Snapshot.withoutReadObservation { state.isScrollInProgress }
        val previous = viewport.measuredHeight
        val height = viewport.measure(constraints.maxWidth, available, ime.progress(this), pin)
        if (pin && height < previous) {
            Snapshot.withoutReadObservation { state.requestBottomForMeasure(lastIndex) }
        }
        val padded = height + 2 * overlap
        val list = measurable.measure(constraints.copy(minHeight = padded, maxHeight = padded))
        layout(list.width, available) {
            val shift = if (height > available) {
                val info = state.layoutInfo
                val tail = info.visibleItemsInfo.lastOrNull()
                val bottom = if (tail?.index == lastIndex) {
                    tail.offset + tail.size + info.beforeContentPadding + info.afterContentPadding - 2 * overlap
                } else height
                viewport.shift(available, bottom)
            } else 0
            list.placeRelativeWithLayer(0, -overlap - shift)
        }
    }
}
