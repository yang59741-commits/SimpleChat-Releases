package com.simplechat.app.ui

import com.simplechat.app.ui.common.MotionDurationMs
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.PI
import kotlin.math.sin

/** 只留坐标，不让键盘收放过程驱动根页面重组。 */
internal class MemoryTarget {
    var center: Offset? = null
    var origin = Offset.Zero
}

internal val LocalMemoryTarget = compositionLocalOf<MemoryTarget?> { null }

@Composable
internal fun MemorySlip(events: Flow<Unit>, target: MemoryTarget, tabs: BottomTabInsetState, modifier: Modifier) {
    if (!rememberMotionEnabled()) return
    val progress = remember { Animatable(1f) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(events, owner, tabs) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                events.collectLatest {
                    progress.snapTo(1f)
                    // 编辑框刚收起时，等底栏归位再投递。若仍在打字就跳过动效。
                    val shown = withTimeoutOrNull(700) { snapshotFlow { tabs.tabsShown }.first { it } }
                    if (shown == true) {
                        delay(MotionDurationMs.toLong())
                        if (!tabs.tabsShown) return@collectLatest
                        progress.snapTo(0f)
                        progress.animateTo(1f, tween(520))
                    }
                }
            } finally {
                progress.snapTo(1f)
            }
        }
    }
    val dark = LocalIsDarkTheme.current
    Canvas(modifier.onGloballyPositioned { target.origin = it.positionInRoot() }) {
        val t = progress.value
        if (t >= 1f || !tabs.tabsShown) return@Canvas
        val end = (target.center ?: return@Canvas) - target.origin
        val bend = sin(t * PI).toFloat()
        val origin = Offset(center.x, end.y - minOf(size.height * .37f, 205.dp.toPx()))
        val position = lerp(origin, end, t) + Offset(bend * 47.dp.toPx(), -bend * 22.dp.toPx())
        val a = ((1f - t) * 5f).coerceIn(0f, 1f)
        val u = 1.dp.toPx() * (1f - .73f * t)
        rotate(-11f + bend * 42f, position) {
            val top = position - Offset(17 * u, 14 * u)
            val paper = if (dark) Color(0xFFFFDB9C) else Color(0xFFFFE391)
            drawRoundRect(Color.Black.copy(alpha = a * .16f), top + Offset(u, 3 * u), Size(34 * u, 28 * u), CornerRadius(3 * u))
            drawRoundRect(paper.copy(alpha = a), top, Size(34 * u, 28 * u), CornerRadius(3 * u))
            for (i in 0..2) {
                val y = (8 + 6 * i) * u
                drawLine(Color(0xFF8D5C43).copy(alpha = a), top + Offset(6 * u, y),
                    top + Offset((if (i == 2) 19 else 27) * u, y), 1.7f * u, StrokeCap.Round)
            }
        }
    }
}

@Composable
internal fun PageTurn(events: Flow<Unit>, modifier: Modifier) {
    if (!rememberMotionEnabled()) return
    val progress = remember { Animatable(1f) }
    LaunchedEffect(events) {
        events.collectLatest {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(315))
        }
    }
    val colors = LocalChatColors.current
    Canvas(modifier) {
        val t = progress.value
        if (t >= 1f) return@Canvas
        val w = size.width
        val h = size.height
        val fold = sin(t * PI).toFloat() * .14f * w
        val edge = w * (1f - t)
        clipRect {
            drawPath(Path().apply {
                lineTo(edge, 0f)
                lineTo(edge - fold, h)
                lineTo(0f, h)
                close()
            }, colors.pageBackground)
            if (fold > 1f) {
                val curl = Path().apply {
                    moveTo(edge, 0f)
                    lineTo(edge + fold, h)
                    lineTo(edge - fold, h)
                    close()
                }
                drawPath(curl, Brush.horizontalGradient(
                    listOf(colors.card, colors.outline, colors.card),
                    startX = edge - fold, endX = edge + fold,
                ))
            }
        }
    }
}
