package com.simplechat.app.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.theme.LocalChatColors
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class ShortBookmarkPlacement(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val above: Boolean,
    val overhang: Boolean = false,
)

internal fun computeShortBookmarkPlacement(
    hostWidth: Int,
    hostHeight: Int,
    topSafeY: Int,
    bottomSafeY: Int,
    bubbleRect: Rect,
    isUser: Boolean,
    rowWidth: Int,
    rowHeight: Int,
    edgeMargin: Int,
    fabAvoidanceRect: Rect? = null,
): ShortBookmarkPlacement {
    val margin = edgeMargin.coerceAtMost((hostWidth - 1) / 2)
    val top = topSafeY.coerceIn(0, hostHeight - 1)
    val bottom = bottomSafeY.coerceIn(top + 1, hostHeight)
    val width = rowWidth.coerceAtMost(hostWidth - 2 * margin)
    val height = rowHeight.coerceAtMost(bottom - top)
    val roomAbove = bubbleRect.top.roundToInt() - top
    val roomBelow = bottom - bubbleRect.bottom.roundToInt()
    // 顶栏会截断书签时才向下抽出，不为打开操作菜单而滚动聊天记录。
    val above = roomAbove >= height || roomAbove >= roomBelow
    val y = (if (above) bubbleRect.top.roundToInt() - height else bubbleRect.bottom.roundToInt())
        .coerceIn(top, bottom - height)
    val rightmost = hostWidth - margin - width
    var x = (if (isUser) bubbleRect.right.roundToInt() - margin - width else bubbleRect.left.roundToInt() + margin)
        .coerceIn(margin, rightmost)

    if (fabAvoidanceRect != null && y < fabAvoidanceRect.bottom + margin && y + height > fabAvoidanceRect.top - margin) {
        val left = fabAvoidanceRect.left.roundToInt() - margin - width
        val right = fabAvoidanceRect.right.roundToInt() + margin
        if (x > left && x < right) {
            x = listOf(left, right).filter { it in margin..rightmost }.minByOrNull { abs(it - x) } ?: x
        }
    }
    val overhang = x < bubbleRect.left || x + width > bubbleRect.right
    return ShortBookmarkPlacement(x, y, width, height, above, overhang)
}

@Composable
internal fun ShortMessageBookmarks(
    placement: ShortBookmarkPlacement,
    request: MessageBookmarkRequest,
    actions: List<MessageAction>,
    progresses: List<Animatable<Float, AnimationVector1D>>,
    drag: MutableFloatState,
    motionEnabled: Boolean,
    onAction: (MessageAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val outline = LocalChatColors.current.crayonLine
    val hidden = if (placement.above) placement.height.toFloat() else -placement.height.toFloat()
    Row(
        Modifier
            .offset { IntOffset(placement.x, placement.y) }
            .size(with(density) { placement.width.toDp() }, with(density) { placement.height.toDp() })
            .clipToBounds()
            .then(modifier)
            .drawWithContent {
                drawContent()
                // 例如「嗯」比一排书签窄，延长边线托住伸出气泡的纸条。
                if (placement.overhang) {
                    val stroke = 1.6.dp.toPx()
                    val y = if (placement.above) size.height - stroke / 2 else stroke / 2
                    val inset = 5.dp.toPx()
                    drawLine(
                        outline, Offset(inset, y), Offset(size.width - inset, y), stroke,
                        cap = StrokeCap.Round, alpha = (progresses.first().value * 2.5f).coerceAtMost(1f),
                    )
                }
            },
    ) {
        // 右侧消息从右往左抽出，第一项始终最靠近气泡起始端。
        repeat(actions.size) { slot ->
            val index = if (request.isUser) actions.lastIndex - slot else slot
            val action = actions[index]
            val progress = progresses[index]
            BookmarkRibbonTab(
                action = action,
                index = index,
                side = BookmarkSide.RIGHT,
                mode = BookmarkAttachMode.TUCKED_OUTSIDE,
                seed = request.seed + index * 17,
                motionEnabled = motionEnabled,
                verticalAbove = placement.above,
                onClick = { onAction(action) },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .graphicsLayer {
                        val p = progress.value
                        translationY = hidden * (1f - p) + drag.floatValue * p
                        alpha = (p * 2.5f).coerceAtMost(1f)
                    },
            )
        }
    }
}

@Composable
internal fun ShortBookmarkPaper(
    action: MessageAction,
    index: Int,
    above: Boolean,
    pressPull: Dp,
    tint: Color,
    surface: Modifier,
) {
    val tipGap = when (bookmarkRibbonTail(index)) {
        BookmarkRibbonTail.SWALLOWTAIL -> 10.dp
        BookmarkRibbonTail.PENNANT -> 2.dp
        BookmarkRibbonTail.ANGLED_CUT -> 7.dp
    } - pressPull
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 5.dp)
            .padding(top = if (above) tipGap else 0.dp, bottom = if (above) 0.dp else tipGap),
        contentAlignment = Alignment.Center,
    ) {
        // 只旋转纸条。保留原来的手绘纸纹、切口和根部折痕，图标和点击区域始终正立。
        Box(
            Modifier.fillMaxSize().layout { measurable, constraints ->
                val paper = measurable.measure(Constraints.fixed(constraints.maxHeight, constraints.maxWidth))
                layout(paper.height, paper.width) {
                    val shift = (paper.height - paper.width) / 2
                    paper.placeWithLayer(shift, -shift) { rotationZ = if (above) -90f else 90f }
                }
            }.then(surface),
        )
        Icon(
            imageVector = action.icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.offset(y = if (above) 3.dp else (-3).dp).size(19.dp),
        )
    }
}
