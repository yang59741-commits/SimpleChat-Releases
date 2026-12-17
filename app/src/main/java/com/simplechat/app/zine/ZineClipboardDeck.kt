package com.simplechat.app.zine

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.rememberMotionEnabled
import kotlinx.coroutines.launch
import kotlin.math.sin

@Composable
internal fun ZineClipboardDeck(
    desk: ZineClipboardLayout,
    modifier: Modifier = Modifier,
    board: @Composable (index: Int, front: Boolean) -> Unit,
) {
    val count = desk.notes.size
    var top by rememberSaveable { mutableIntStateOf(0) }
    var drag by remember { mutableFloatStateOf(0f) }
    var settling by remember { mutableStateOf(false) }
    val motion = rememberMotionEnabled()
    val scope = rememberCoroutineScope()
    val widthPx = with(LocalDensity.current) { desk.cardWidth.toPx() }
    val last = top == count - 1

    fun moveTo(target: Int, restack: Boolean = false) {
        if (settling) return
        if (restack) {
            top = 0
            drag = 1f
        }
        val end = (target - top).toFloat()
        if (!motion || drag == end) {
            drag = 0f
            top = target
            return
        }
        settling = true
        scope.launch {
            try {
                animate(drag, end, animationSpec = tween(if (target == top && !restack) 180 else 380)) { value, _ ->
                    drag = value
                }
                top = target
            } finally {
                drag = 0f
                settling = false
            }
        }
    }

    val advance = { moveTo(if (last) 0 else top + 1, restack = last) }
    val swipe = rememberDraggableState { dx ->
        val min = if (top > 0) -1f else 0f
        val max = if (last) 0f else 1f
        drag = (drag - dx / widthPx).coerceIn(min, max)
    }
    val action = stringResource(if (last) R.string.zine_sticky_restack else R.string.zine_sticky_next)
    val turn = if (count == 1) Modifier else Modifier
        .draggable(
            state = swipe,
            orientation = Orientation.Horizontal,
            enabled = !settling,
            onDragStopped = { velocity ->
                moveTo(releasedClipboard(top, count, drag, -velocity / widthPx))
            },
        )
        .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            role = Role.Button,
            onClickLabel = action,
            enabled = !settling,
            onClick = advance,
        )

    // 向右拖时，把刚拿走的那一块从左边带回来。其余板子不重新排位。
    val first by remember { derivedStateOf { if (drag < 0f) top - 1 else top } }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().height(desk.stageHeight).then(turn),
            contentAlignment = Alignment.Center,
        ) {
            for (i in visibleClipboards(first, count).reversed()) {
                key(i) {
                    val pose = desk.poseAt(i)
                    val front = i == top
                    Box(
                        Modifier
                            .size(desk.cardWidth, desk.cardHeight)
                            .then(if (front) Modifier else Modifier.clearAndSetSemantics {})
                            .graphicsLayer {
                                val away = (top + drag - i).coerceIn(0f, 1f)
                                val lift = sin(Math.PI * away).toFloat()
                                translationX = pose.shiftX.toPx() - away * (desk.deckWidth + 32.dp).toPx()
                                translationY = pose.shiftY.toPx() - lift * 23.dp.toPx()
                                rotationZ = pose.tilt - 12f * away
                                scaleX = 1f + .045f * lift
                                scaleY = scaleX
                                alpha = ((1f - away) * 5f).coerceAtMost(1f)
                            },
                    ) {
                        board(i, front)
                    }
                }
            }
        }
        if (count > 1) {
            ZineClipboardControls(
                index = top,
                count = count,
                enabled = !settling,
                onPrevious = { moveTo(top - 1) },
                onAdvance = advance,
            )
        }
    }
}
