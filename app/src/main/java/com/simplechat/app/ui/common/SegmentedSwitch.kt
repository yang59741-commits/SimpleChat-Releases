package com.simplechat.app.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private const val RevealDurationMs = 280
private val RevealEasing = Easing { t ->
    val inv = 1f - t
    1f - inv * inv
}
private val RevealAnimSpec = tween<Float>(durationMillis = RevealDurationMs, easing = RevealEasing)

/**
 * 分段切换条：无外框底片，只保留选中格的蜡笔来回涂色与各格文字、图标。
 *
 * 点按切换时涂色落在新的一格并沿切换方向在 280ms 内涂满；左右拖动时整块涂色跟手移动，
 * 松手后用弹簧吸附到最近一格，不再重播涂色。系统关闭动画时直接显示涂满状态。
 *
 * @param options 选项列表
 * @param selected 当前选中项
 * @param label 选项文案
 * @param icon 选项图标（可为空）
 */
@Composable
fun <T> SegmentedSwitch(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    icon: (T) -> ImageVector? = { null },
    height: Dp = 38.dp,
    enabled: Boolean = true,
    labelAutoSize: TextAutoSize? = null,
) {
    require(options.isNotEmpty()) { "SegmentedSwitch 至少需要一个选项" }

    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val primary = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val scope = rememberCoroutineScope()
    val motionEnabled = rememberMotionEnabled()
    val currentMotionEnabled by rememberUpdatedState(motionEnabled)

    val indicator = remember { Animatable(0f) }
    val reveal = remember { Animatable(1f) }
    var revealReverse by remember { mutableStateOf(false) }

    var trackWidthPx by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf(false) }
    var positioned by remember { mutableStateOf(false) }

    val segmentWidthPx = if (trackWidthPx > 0) trackWidthPx.toFloat() / options.size else 0f
    val selectedIndex = options.indexOf(selected).coerceAtLeast(0)
    val currentSelectedIndex by rememberUpdatedState(selectedIndex)
    val currentOptions by rememberUpdatedState(options)
    val currentOnSelect by rememberUpdatedState(onSelect)

    var previousIndex by remember { mutableIntStateOf(selectedIndex) }
    var settling by remember { mutableStateOf(false) }

    val scribbleRadius = segmentScribbleRadius(height)

    // 松手后由调用方实际接受的选项决定落点，拒绝或延迟更新时也不会留下错误的高亮。
    LaunchedEffect(selectedIndex, segmentWidthPx, dragging, settling) {
        if (segmentWidthPx <= 0f || dragging) return@LaunchedEffect
        val target = selectedIndex * segmentWidthPx
        val changed = positioned && selectedIndex != previousIndex
        val back = (selectedIndex < previousIndex) != rtl
        previousIndex = selectedIndex
        if (settling) {
            reveal.snapTo(1f)
            snapIndicator(indicator, target, currentMotionEnabled)
            settling = false
            return@LaunchedEffect
        }
        indicator.snapTo(target)
        positioned = true
        if (changed && currentMotionEnabled) {
            revealReverse = back
            reveal.snapTo(0f)
            reveal.animateTo(1f, RevealAnimSpec)
        } else {
            reveal.snapTo(1f)
        }
    }

    // 不做裁剪（不加 .clip），让选中格四周 4dp 的蜡笔出界余量自然透气。
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .onSizeChanged { trackWidthPx = it.width }
            // 拖动挂在**父级**：子级的 selectable 先拿到事件且不会消费 down，
            // 越过 touch slop 后由这里消费 → selectable 自动取消。
            .pointerInput(segmentWidthPx, options.size, enabled, rtl) {
                if (segmentWidthPx <= 0f || !enabled) return@pointerInput
                var dragOffset = 0f
                try {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            dragging = true
                            settling = false
                            dragOffset = indicator.value
                            scope.launch {
                                indicator.stop()
                                reveal.snapTo(1f)
                            }
                        },
                        onDragCancel = {
                            dragging = false
                            settling = true
                        },
                        onDragEnd = {
                            dragging = false
                            settling = true
                            val maxIndex = currentOptions.lastIndex
                            val target = (dragOffset / segmentWidthPx)
                                .roundToInt()
                                .coerceIn(0, maxIndex)
                            if (target != currentSelectedIndex) {
                                currentOnSelect(currentOptions[target])
                            }
                        },
                        onHorizontalDrag = { change, delta ->
                            change.consume()
                            val maxOffset = currentOptions.lastIndex * segmentWidthPx
                            val logicalDelta = if (rtl) -delta else delta
                            dragOffset = (dragOffset + logicalDelta).coerceIn(0f, maxOffset)
                            val nextOffset = dragOffset
                            scope.launch { indicator.snapTo(nextOffset) }
                        },
                    )
                } finally {
                    if (dragging) {
                        dragging = false
                        settling = true
                    }
                }
            },
    ) {
        // ── 选中格蜡笔涂色 ─────────────────────────────（不可用时不画：没有"选中"可言）
        if (segmentWidthPx > 0f && enabled) {
            CrayonSegmentFill(
                color = primary,
                isDark = isDark,
                cornerRadius = scribbleRadius,
                segmentIndex = selectedIndex,
                progress = { reveal.value },
                reverse = { revealReverse },
                modifier = Modifier
                    .offset {
                        val x = if (positioned) indicator.value else selectedIndex * segmentWidthPx
                        IntOffset(x.roundToInt(), 0)
                    }
                    .width(with(density) { segmentWidthPx.toDp() })
                    .fillMaxHeight()
                    .padding(5.dp),
            )
        }

        // ── 选项行 ─────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                val textColor = when {
                    !enabled -> colors.placeholder
                    isSelected -> onSurface
                    else -> colors.processText
                }
                val iconColor = when {
                    !enabled -> colors.placeholder
                    isSelected -> colors.sayText
                    else -> colors.processText
                }
                val fontWeight = if (enabled && isSelected) FontWeight.Bold else FontWeight.Medium
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .selectable(
                            selected = isSelected,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = enabled,
                            role = Role.Tab,
                            onClick = {
                                settling = false
                                onSelect(option)
                            },
                        )
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    icon(option)?.let {
                        Icon(
                            imageVector = it,
                            contentDescription = null,
                            tint = iconColor,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        text = label(option),
                        autoSize = labelAutoSize,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = fontWeight,
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private suspend fun snapIndicator(
    indicator: Animatable<Float, *>,
    target: Float,
    motionEnabled: Boolean,
) {
    if (!motionEnabled) {
        indicator.snapTo(target)
        return
    }
    indicator.animateTo(
        targetValue = target,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
    )
}

/** 分段控件下方的说明文字。 */
@Composable
fun SegmentCaption(text: String, modifier: Modifier = Modifier) {
    val colors = LocalChatColors.current
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = colors.processText,
        modifier = modifier,
    )
}
