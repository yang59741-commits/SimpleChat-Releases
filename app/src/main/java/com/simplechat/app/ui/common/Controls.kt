package com.simplechat.app.ui.common

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlin.math.roundToInt

// ══════════════════════════════════════════════════════════
//  布局刻度
// ══════════════════════════════════════════════════════════

/**
 * 全局间距刻度。
 *
 * 只有一个目的：**别让 12 / 14 / 16 混着用**。此前抽屉里搜索框内缩 16dp、
 * 会话行内缩 8dp，两个色块左右对不齐，一眼就能看出来。
 */
object Space {
    /** 屏幕左右安全内边距。所有页面的一级内容都从这里开始。 */
    val Screen = 16.dp

    /** 手账页面在宽屏上的内容区最大宽度。 */
    internal val ContentMaxWidth = 640.dp

    /** 卡片 / 浮层 / 面板的内部内边距。 */
    val Card = 16.dp

    /** 行内元素之间（图标与文字、相邻按钮）。 */
    val Inline = 12.dp

    /** 组内元素的纵向间距。 */
    val Gap = 8.dp

    /** 分组之间的纵向间距。 */
    val Section = 24.dp
}

// ══════════════════════════════════════════════════════════
//  圆角规格：只有四档
// ══════════════════════════════════════════════════════════

/** 胶囊形（全圆角）。**所有**输入框、搜索框、带文字 / 带箭头的按钮一律用它。 */
val PillShape = RoundedCornerShape(percent = 50)

/**
 * 胶囊形搜索 / 输入条的**粗细**（内边距的纵向值）。
 *
 * 抽屉的搜索框与全屏搜索页的搜索框共用 —— 之前一处 10dp、一处 12dp，
 * 两条并排看明显一个粗一个细。**以搜索页那条为准**，横向内边距各留各的
 * （抽屉要与分组标题对齐，见 `HistoryDrawer.DrawerTextInset`）。
 */
val FieldThickness = 12.dp

/** 列表行、小卡片。 */
val SoftShape = RoundedCornerShape(14.dp)

/** 大卡片与浮层菜单。 */
val MenuShape = RoundedCornerShape(18.dp)

/** 多行容器（输入栏、输入面板）。 */
val ContainerShape = RoundedCornerShape(24.dp)

/** 消息气泡：靠近发出侧的一角收紧，给内容一个方向感。 */
val BubbleShapeOut = RoundedCornerShape(18.dp, 18.dp, 6.dp, 18.dp)
val BubbleShapeIn = RoundedCornerShape(18.dp, 18.dp, 18.dp, 6.dp)

// ══════════════════════════════════════════════════════════
//  滑块
// ══════════════════════════════════════════════════════════

/**
 * 自定义滑块。
 *
 * 与 Material3 `Slider` 的区别（都是实测反馈出来的）：
 * - 指示器是**正圆**，按下时**放大**（触感反馈）；
 * - **点击轨道可直接跳转**，而不是只能拖动 —— Material 的 Slider 在
 *   离散档位下点轨道只走一格，甚至没反应；
 * - 刻度线画在轨道上下两侧，一眼能看出有几档；
 * - 有刻度时**每过一档轻震一下**（系统的 SEGMENT_TICK），手指挡着刻度也知道走了几档；
 * - 读屏能念出当前值，上下滑动（或音量键）一次调一档。
 *
 * @param intervals 档位间隔数；0 表示连续无刻度。实际取值由调用方自行吸附，
 *   **按四舍五入吸附**（`roundToInt`）—— 过档触感按同一规则算档位，两边对得上。
 */
@Composable
fun AppSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    intervals: Int = 0,
    enabled: Boolean = true,
    /** 手势结束时回调一次。用于"拖动时只预览、松手才落盘"。 */
    onValueChangeFinished: (() -> Unit)? = null,
    /**
     * 每个刻度的文案。传了就画在轨道下方，**中心与刻度严格对齐**。
     *
     * 不要在调用方用 `Row + weight(1f)` 自己排 —— 那样标签中心在
     * `(i+0.5)/n`，而刻度在 `i/n`，天然错半个格。
     */
    tickLabels: List<String>? = null,
    /** 高亮第几个刻度文案。 */
    selectedTick: Int = -1,
    /** 读屏念的当前值。不传就用选中的刻度文案；再没有，读屏按百分比念。 */
    valueLabel: String? = null,
) {
    val colors = LocalChatColors.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current

    var pressed by remember { mutableStateOf(false) }
    var width by remember { mutableFloatStateOf(0f) }
    // pointerInput 的 block 只在 key 变化时重建，直接闭包捕获会拿到旧 lambda。
    // onValueChange 尤其要紧：调用方常在里面 copy 一份当前状态（思考面板就是 settings.copy），
    // 拿着第一次触摸时的旧 lambda，第二次拖动会把期间改过的别的字段（比如刚选的模型）写回旧值
    val valueCallback by rememberUpdatedState(onValueChange)
    val finishedCallback by rememberUpdatedState(onValueChangeFinished)
    val currentValue by rememberUpdatedState(value)

    val thumbIdle = with(density) { 10.dp.toPx() }
    val thumbActive = with(density) { 12.dp.toPx() }
    val trackThin = with(density) { 4.dp.toPx() }
    val trackThick = with(density) { 5.dp.toPx() }
    val shadowOffset = with(density) { Offset(1.5.dp.toPx(), 2.dp.toPx()) }
    val tickHeight = with(density) { 7.dp.toPx() }
    val edge = with(density) { 16.dp.toPx() }

    val activeColor = MaterialTheme.colorScheme.primary
    val idleColor = colors.outline
    val thumbFill = colors.card
    // 手账风：滑块是一枚描了蜡笔边、带硬投影的小纸片
    val thumbLine = colors.softLine
    val thumbShadow = colors.hardShadow
    val tickColor = colors.processText

    val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)

    /** 第几档（与调用方同样四舍五入）；连续滑块恒为 0。 */
    fun stepOf(f: Float): Int = if (intervals > 0) (f * intervals).roundToInt() else 0

    /** 把 x 处的值发给调用方，返回它在轨道上的比例；还没量出宽度时返回 null。 */
    fun emitAt(x: Float): Float? {
        if (width <= 0f) return null
        val usable = (width - edge * 2f).coerceAtLeast(1f)
        val f = ((x - edge) / usable).coerceIn(0f, 1f)
        valueCallback(valueRange.start + f * span)
        return f
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .onSizeChanged { width = it.width.toFloat() }
                // 读屏：没有这层语义，TalkBack 既念不出当前值也调不动 —— 字体大小这一项尤其不该这样。
                // steps = 档位间隔数 - 1，读屏上下滑一次正好走一档
                .semantics {
                    if (!enabled) disabled()
                    (valueLabel ?: tickLabels?.getOrNull(selectedTick))?.let { stateDescription = it }
                    if (enabled) {
                        setProgress { target ->
                            valueCallback(target.coerceIn(valueRange.start, valueRange.endInclusive))
                            finishedCallback?.invoke()
                            true
                        }
                    }
                }
                .progressSemantics(value, valueRange, steps = (intervals - 1).coerceAtLeast(0))
                .pointerInput(enabled, valueRange, width, intervals) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        pressed = true
                        // 过档触感：从按下前所在的档算起，吸附后的档位一变就轻震一下 ——
                        // 点在当前档上不震，点到别的档、拖过一档各震一次
                        var step = stepOf(((currentValue - valueRange.start) / span).coerceIn(0f, 1f))
                        fun track(x: Float) {
                            val f = emitAt(x) ?: return
                            val next = stepOf(f)
                            if (intervals > 0 && next != step) {
                                step = next
                                haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            }
                        }
                        track(down.position.x)
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            track(change.position.x)
                            change.consume()
                        }
                        pressed = false
                        finishedCallback?.invoke()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxWidth().height(44.dp)) {
            val cy = size.height / 2f
            val startX = edge
            val endX = size.width - edge
            val radius = if (pressed) thumbActive else thumbIdle
            val thumbX = startX + (endX - startX) * fraction
            val lineWidth = if (pressed) trackThick else trackThin

            // 刻度：先画，被轨道覆盖中段，两端露出来当"齿"
            if (intervals > 0) {
                repeat(intervals + 1) { index ->
                    val tx = startX + (endX - startX) * (index.toFloat() / intervals)
                    drawLine(
                        color = tickColor,
                        start = Offset(tx, cy - tickHeight / 2f),
                        end = Offset(tx, cy + tickHeight / 2f),
                        strokeWidth = trackThin,
                        cap = StrokeCap.Round,
                    )
                }
            }

            drawLine(
                color = idleColor,
                start = Offset(startX, cy),
                end = Offset(endX, cy),
                strokeWidth = lineWidth,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = if (enabled) activeColor else idleColor,
                start = Offset(startX, cy),
                end = Offset(thumbX, cy),
                strokeWidth = lineWidth,
                cap = StrokeCap.Round,
            )

            val thumbStroke = SoftLineWidth.toPx()
            drawCircle(color = thumbShadow, radius = radius, center = Offset(thumbX, cy) + shadowOffset)
            drawCircle(color = thumbFill, radius = radius, center = Offset(thumbX, cy))
            drawCircle(
                color = if (enabled) thumbLine else idleColor,
                radius = radius - thumbStroke / 2f,
                center = Offset(thumbX, cy),
                style = Stroke(width = thumbStroke),
            )
            if (enabled) {
                drawCircle(color = activeColor, radius = radius * 0.36f, center = Offset(thumbX, cy))
            }
            }
        }

        if (tickLabels != null) {
            Spacer(Modifier.height(6.dp))
            SliderTickLabels(
                labels = tickLabels,
                selectedIndex = selectedTick,
                edgePx = edge,
                selectedColor = activeColor,
                normalColor = tickColor,
            )
        }
    }
}

/**
 * 刻度文案：逐个按**刻度的实际横坐标**居中，而不是用 `Row + weight` 平分。
 *
 * 后者的标签中心在 `(i+0.5)/n`，刻度在 `i/n` —— 会稳定错开半格，
 * 看上去就是"high / max 没对上刻度"。
 */
@Composable
private fun SliderTickLabels(
    labels: List<String>,
    selectedIndex: Int,
    edgePx: Float,
    selectedColor: Color,
    normalColor: Color,
) {
    var totalWidth by remember { mutableIntStateOf(0) }
    val labelWidths = remember { mutableStateMapOf<Int, Int>() }
    val lastIndex = (labels.size - 1).coerceAtLeast(1)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { totalWidth = it.width },
    ) {
        labels.forEachIndexed { index, text ->
            val labelWidth = labelWidths[index] ?: 0
            val tickX = edgePx +
                (totalWidth - edgePx * 2f) * (index.toFloat() / lastIndex)

            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = if (index == selectedIndex) selectedColor else normalColor,
                maxLines = 1,
                modifier = Modifier
                    // 让文案的中心落在刻度上
                    .offset { IntOffset((tickX - labelWidth / 2f).roundToInt().coerceIn(0, (totalWidth - labelWidth).coerceAtLeast(0)), 0) }
                    .onSizeChanged { labelWidths[index] = it.width },
            )
        }
    }
}

// ══════════════════════════════════════════════════════════
//  进度环
// ══════════════════════════════════════════════════════════

/**
 * 环形进度。用于「上下文占用」这类**常驻**的少量信息。
 *
 * 比线性进度条省横向空间：一个环 + 4 个字符就能说清"1M 里用了 12k"，
 * 而输入栏第二行本来就很挤。
 */
@Composable
fun ProgressRing(
    progress: Float,
    color: Color,
    modifier: Modifier = Modifier,
    trackColor: Color = Color.Unspecified,
    size: Dp = 18.dp,
    strokeWidth: Dp = 2.dp,
) {
    val colors = LocalChatColors.current
    val resolvedTrack = if (trackColor == Color.Unspecified) colors.outline else trackColor
    val sweep = (progress.coerceIn(0f, 1f)) * 360f

    Canvas(modifier = modifier.size(size)) {
        val stroke = strokeWidth.toPx()
        val inset = stroke / 2f
        // 显式走 DrawScope.size —— 外层还有个同名参数 size: Dp，直接写会歧义
        val arcSize = Size(this.size.width - stroke, this.size.height - stroke)

        drawArc(
            color = resolvedTrack,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        if (sweep > 0f) {
            drawArc(
                color = color,
                // 从 12 点方向顺时针
                startAngle = -90f,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
    }
}

// ══════════════════════════════════════════════════════════
//  开关
// ══════════════════════════════════════════════════════════

/**
 * 紧凑胶囊开关 —— **全应用唯一的开关**。
 *
 * 不用 Material3 `Switch`：它默认 52×32dp，在设置列表和输入面板里比行标题还抢眼，
 * 而且深色下描边偏粗、滑块带一圈投影。这里 38×22dp，轨道胶囊形、滑块正圆 ——
 * 与「图标按钮是圆、带字按钮是胶囊」的规则保持一致。
 *
 * ⚠️ 想改开关大小**只改这里**。此前设置页和输入面板各写了一个 M3 `Switch`，
 * 于是同一个列表里出现了两种大小（52dp 与 40dp），一眼就看出不齐。
 *
 * 用 `toggleable` 而不是 `clickable`：读屏才会念"开关，已选中"，而不是"按钮"。
 *
 * [onCheckedChange] 传 `null` = 只负责显示，点击交给外层整行（见设置页的开关行）：
 * 点击区是一整行而不是右边一小块，读屏也只念一次「开关」。
 */
@Composable
fun AppSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val haptic = LocalHapticFeedback.current
    // demo `.sw`：40×23 的轨道、17dp 的米白滑块
    val trackWidth = 40.dp
    val trackHeight = 23.dp
    val thumbSize = 17.dp
    val padding = 3.dp

    val thumbOffsetState = animateDpAsState(
        targetValue = if (checked) trackWidth - thumbSize - padding else padding,
        animationSpec = tween(SwitchThumbMs, easing = MotionEasing),
        label = "switchThumb",
    )

    val trackColor = when {
        !enabled -> colors.divider
        checked -> MaterialTheme.colorScheme.primary
        // 关闭态的轨道用描边色而不是另一种灰：深色下才和卡片分得开
        else -> colors.outline
    }

    Box(
        modifier = modifier
            .then(
                if (onCheckedChange != null) {
                    Modifier.toggleable(
                        value = checked,
                        enabled = enabled,
                        role = Role.Switch,
                        onValueChange = { on ->
                            haptic.performToggle(on)
                            onCheckedChange(on)
                        },
                    ).minimumInteractiveComponentSize()
                } else {
                    Modifier
                },
            )
            .size(trackWidth, trackHeight)
            .clip(PillShape)
            .background(trackColor),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset { IntOffset(thumbOffsetState.value.roundToPx(), 0) }
                .size(thumbSize)
                // `box-shadow: 0 1px 2px rgba(0,0,0,.2)` 的硬版本：往下错 1dp 的一圈浅影
                .hardShadow(CircleShape, color = Color.Black.copy(alpha = 0.16f), offsetX = 0.dp, offsetY = 1.dp)
                .background(
                    when {
                        !enabled -> colors.placeholder
                        dark -> if (checked) colors.pageBackground else colors.crayonLine
                        else -> colors.card
                    },
                    CircleShape,
                ),
        )
    }
}

/** 滑块滑动时长。够看出"滑过去"，又不至于点完还等它。 */
private const val SwitchThumbMs = 160

/**
 * 开关拨动的触感：开、关各一种（系统的 TOGGLE_ON / TOGGLE_OFF）。
 * 这两种是 Android 14 才加的，更早的系统不认识，就不震 —— 功能不受影响。
 *
 * 只在**用户拨动的那一下**调用，别挂在 `checked` 的变化上：设置是异步读进来的，
 * 读到值的那一刻开关也会"变"一次，那时震就成了无缘无故的震动。
 * 整行可点的开关（[AppSwitch] 传 `onCheckedChange = null` 的那种）由外层自己调。
 */
fun HapticFeedback.performToggle(on: Boolean) =
    performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
