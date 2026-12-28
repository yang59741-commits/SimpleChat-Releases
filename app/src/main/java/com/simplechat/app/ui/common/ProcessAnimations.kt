package com.simplechat.app.ui.common

import android.animation.ValueAnimator
import android.content.ContentResolver
import android.database.ContentObserver
import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/*
 * 手账过程动画：思考涂鸦与流光字、等待回复的咖啡杯、语音声波及流式羽毛笔。
 *
 * 约定：
 * - 时间只在**绘制阶段**读（`State.value` 写在 DrawScope 里），所以动画不触发重组；
 * - 每个动画循环都首尾相接，不会有「跳一下」；
 * - 系统「移除动画」（动画时长缩放 = 0）时一律退回**静态**画面，见 [rememberMotionEnabled]。
 */

// ───────────────────────── 动效开关 ─────────────────────────

/**
 * 系统有没有开动画。
 *
 * 「开发者选项 → 动画程序时长缩放」设为「关闭」或系统「移除动画」时为 false。
 * 此时所有动画组件画一帧静态图，不再跑无限循环（既省电，也照顾对动效敏感的人）。
 */
@Composable
fun rememberMotionEnabled(): Boolean = LocalMotionEnabled.current

internal val LocalMotionEnabled = compositionLocalOf { ProcessMotion.enabled }

internal object ProcessMotion {
    private val updates = CoroutineScope(Dispatchers.IO.limitedParallelism(1))
    var enabled by mutableStateOf(ValueAnimator.areAnimatorsEnabled())
        private set

    /** Called once by Application; the observer and its state share the process lifetime. */
    fun start(resolver: ContentResolver) {
        updates.launch {
            fun refresh() {
                enabled = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
            }
            val observer = object : ContentObserver(null) {
                override fun onChange(selfChange: Boolean) {
                    updates.launch { refresh() }
                }
            }
            resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
            refresh()
        }
    }
}

/** 0→1 无限循环的相位，线性、[durationMs] 一圈。只在绘制阶段读它。 */
@Composable
internal fun rememberLoopPhase(durationMs: Int): State<Float> =
    rememberInfiniteTransition(label = "loop$durationMs").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMs, easing = LinearEasing)),
        label = "phase",
    )

internal val TwoPi = (2 * PI).toFloat()

// ───────────────────────── 配色 ─────────────────────────

/** 思考行的两种颜色：文字 / 鲸尾本色，和扫过去的那道亮光。 */
internal data class ThinkingColors(val label: Color, val shimmer: Color)

/**
 * 思考行配色，取自官方 DSH 的 `label-deep-diving`：
 *
 * | | 文字 | 扫光 |
 * |---|---|---|
 * | 浅色 | 主色 70% + 深蓝黑 | 主色 30% + 深蓝黑（**更深**） |
 * | 深色 | 主色 55% + 灰 | 主色提亮（**更亮**） |
 *
 * 官方用的是固定的 DeepSeek 蓝；这里换成 App 当前**主题色**，
 * 用户选了绿色主题，思考行就是绿的，不会突然冒出一条蓝。
 */
internal fun thinkingColors(primary: Color, dark: Boolean): ThinkingColors =
    if (dark) {
        ThinkingColors(
            label = lerp(Color(0xFFADB2B8), primary, 0.55f),
            shimmer = lerp(primary, Color.White, 0.55f),
        )
    } else {
        ThinkingColors(
            label = lerp(Color(0xFF172554), primary, 0.70f),
            shimmer = lerp(Color(0xFF172554), primary, 0.30f),
        )
    }

@Composable
internal fun rememberThinkingColors(): ThinkingColors {
    val primary = MaterialTheme.colorScheme.primary
    val dark = LocalIsDarkTheme.current
    return remember(primary, dark) { thinkingColors(primary, dark) }
}

// ───────────────────────── A. 鲸尾（官方仿制）─────────────────────────

/**
 * 鲸尾的颤动量，−1..1，周期 1（[p] 是一圈内的进度）。
 *
 * 官方那条 3 秒的动画大部分时间几乎不动，只在约 0.2 和 0.55~0.75 两处轻轻一抖，
 * 尾尖位移不到 1px（28px 图上）。这里用两个错相的正弦叠出同样"两次轻颤"的节奏。
 */
internal fun whaleFlutter(p: Float): Float =
    0.6f * sin(TwoPi * p) + 0.4f * sin(2 * TwoPi * p + 1f)

/**
 * 把 [bend]（−1..1）作用到尾巴上：越靠上位移越大（离底部 14 的距离按 1.5 次方），
 * 尾柄根部不动，尾尖向右偏 / 向上抬一点。
 */
internal fun whaleWarpX(x: Float, y: Float, bend: Float): Float =
    x + bend * 1.1f * ((14f - y).coerceAtLeast(0f) / 13f).pow(1.5f)

internal fun whaleWarpY(y: Float, bend: Float): Float =
    y - bend * 0.6f * ((14f - y).coerceAtLeast(0f) / 13f).pow(1.5f)

// ───────────────────────── 蜡笔涂鸦线（demo `.scribble`）─────────────────────────

/** demo 的涂鸦路径，viewBox 32×14。 */
private const val ScribblePathData = "M1 9c2.6-6 4.6-6 5.6 0s3 5 5-1 4-6 5.6 0 3 5 5 0 3.4-4.6 7.8-2.4"
private const val ScribbleLoopMs = 1300

private val ScribblePath: Path by lazy {
    androidx.compose.ui.graphics.vector.PathParser().parsePathString(ScribblePathData).toPath()
}

/**
 * 「正在思考」前面那根一笔画出来的蜡笔波浪线（demo `@keyframes scrib`）：
 * 前 55% 从左往右画出来，停到 78%，最后 22% 淡掉，然后重来。系统关了动画时是画完的静态线。
 *
 * [deep] = 深度思考：线更粗、换主题色（demo `.thk.deep`）。
 */
@Composable
fun CrayonScribble(
    color: Color,
    modifier: Modifier = Modifier,
    deep: Boolean = false,
    width: Dp = 32.dp,
) {
    val motion = rememberMotionEnabled()
    val phase = if (motion) rememberLoopPhase(ScribbleLoopMs) else null
    Spacer(
        modifier.size(width = width, height = width * 14f / 32f).drawWithCache {
            val scale = size.width / 32f
            val scaled = Path().apply {
                addPath(ScribblePath)
                transform(androidx.compose.ui.graphics.Matrix().apply { scale(scale, scale) })
            }
            val measure = androidx.compose.ui.graphics.PathMeasure().apply { setPath(scaled, false) }
            val segment = Path()
            val stroke = Stroke(
                width = (if (deep) 2.6f else 2.2f) * scale,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            )
            onDrawBehind {
                val p = phase?.value ?: 0.6f
                val drawn = (p / 0.55f).coerceIn(0f, 1f)
                val alpha = if (p <= 0.78f) 1f else ((1f - p) / 0.22f).coerceIn(0f, 1f)
                segment.reset()
                measure.getSegment(0f, measure.length * drawn, segment, true)
                drawPath(segment, color.copy(alpha = color.alpha * alpha), style = stroke)
            }
        },
    )
}

// ───────────────────────── A. 流光字（官方仿制）─────────────────────────

/** 官方扫光一轮 1.5s。 */
internal const val ShimmerLoopMs = 1500

/** 一轮里真正在扫的比例：前 2/3（1s）扫，后 1/3（0.5s）停着。 */
internal const val ShimmerSweepFraction = 2f / 3f

/**
 * 扫光带中心的位置，按"文字宽度的倍数"算：从 −0.5（完全在左边外面）扫到 1.5（完全在右边外面）。
 * [phase] 是一轮内的进度 0..1；停着的那段留在 1.5 之外，什么也看不见。
 */
internal fun shimmerCenter(phase: Float): Float {
    val sweep = (phase / ShimmerSweepFraction).coerceIn(0f, 1f)
    return -0.5f + 2f * sweep
}

/**
 * 给**已经画好的文字**盖一道扫光（官方 TextShimmer 的做法）：
 * 105° 的渐变带，两头透明、中间 40%~60% 实色，只落在有字的像素上（`SrcAtop`）。
 *
 * [active] 为 false 或系统关了动画时不动、不挂任何绘制层。
 */
@Composable
fun Modifier.textShimmer(color: Color, active: Boolean = true): Modifier {
    val motion = rememberMotionEnabled()
    if (!active || !motion) return this
    val phase = rememberLoopPhase(ShimmerLoopMs)
    return this
        // 离屏合成：SrcAtop 只认"这一层里已经有字的地方"
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val w = size.width
            val h = size.height
            // CSS 的 105°：朝右、略微朝下（与水平夹 15°）
            val dx = 0.9659f
            val dy = 0.2588f
            val half = (w * dx + h * dy) / 2f
            val brush = if (w > 0f && h > 0f) {
                Brush.linearGradient(
                    0f to Color.Transparent,
                    0.4f to color,
                    0.6f to color,
                    1f to Color.Transparent,
                    start = Offset(-dx * half, h / 2f - dy * half),
                    end = Offset(dx * half, h / 2f + dy * half),
                )
            } else null
            onDrawWithContent {
                drawContent()
                if (brush == null) return@onDrawWithContent
                val cx = shimmerCenter(phase.value) * w
                translate(left = cx, top = 0f) {
                    drawRect(
                        brush = brush,
                        topLeft = Offset(-cx, 0f),
                        size = size,
                        blendMode = BlendMode.SrcAtop,
                    )
                }
            }
        }
}

// ───────────────────────── B1. 点阵地球 ─────────────────────────

/** 扫描线对某一点的"打亮"程度：点离扫描线越近越亮，高斯形，0..1。 */
internal fun globeGlow(x: Float, scan: Float): Float {
    val d = (x - scan) / 0.16f
    return exp(-d * d)
}

// ───────────────────────── C4. 5×5 点阵呼吸 ─────────────────────────

internal const val DotGridSide = 5

/**
 * 点阵里 ([row], [col]) 这颗点此刻的亮度 0..1。
 *
 * 一圈亮环从中心向外扩，到边缘后从中心再来；[phase] 是一圈内的进度 0..1。
 */
internal fun dotGridLevel(row: Int, col: Int, phase: Float): Float {
    val d = hypot((row - 2).toFloat(), (col - 2).toFloat()) / 2.9f
    val p = (sin(TwoPi * phase) + 1f) / 2f
    return max(0f, 1f - abs(d - p) * 2.2f)
}

// ───────────────────────── D2. 声波条 ─────────────────────────

internal const val VoiceBarCount = 5
private const val VoiceBarLoopMs = 1000
private const val VoiceBarStagger = 0.12f

/**
 * 第 [index] 根条此刻的高度比例 0.2..1。
 * 每根比前一根晚 0.12 个周期，三角波再过一遍 ease-in-out，看起来像一阵波从左传到右。
 */
internal fun voiceBarScale(index: Int, phase: Float): Float {
    var x = (phase - index * VoiceBarStagger) % 1f
    if (x < 0f) x += 1f
    val tri = 1f - abs(2f * x - 1f)
    val eased = tri * tri * (3f - 2f * tri)
    return 0.2f + 0.8f * eased
}

private fun DrawScope.drawVoiceBars(color: Color, phase: Float?) {
    val barW = size.width / (VoiceBarCount * 2 - 1)
    for (i in 0 until VoiceBarCount) {
        val scale = if (phase == null) 0.6f else voiceBarScale(i, phase)
        val bh = size.height * scale
        drawRoundRect(
            color = color,
            topLeft = Offset(i * 2 * barW, (size.height - bh) / 2f),
            size = Size(barW, bh),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(barW / 2f),
        )
    }
}

/** 听 / 说时的 5 根声波条：宽 [barWidth]、间距同宽，错相起伏。静态时是等高的小柱。 */
@Composable
fun VoiceBars(
    color: Color,
    modifier: Modifier = Modifier,
    height: Dp = 16.dp,
    barWidth: Dp = 3.dp,
    animated: Boolean = true,
) {
    val width = barWidth * (VoiceBarCount * 2 - 1)
    val motion = rememberMotionEnabled()
    if (animated && motion) {
        val phase = rememberLoopPhase(VoiceBarLoopMs)
        Canvas(modifier.width(width).height(height)) { drawVoiceBars(color, phase.value) }
    } else {
        Canvas(modifier.width(width).height(height)) { drawVoiceBars(color, null) }
    }
}

/** 声波条 + 文字并排的一行小件，给「正在聆听」这类状态用。 */
@Composable
internal fun VoiceBarsRow(
    color: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        VoiceBars(color)
        Spacer(Modifier.width(8.dp))
        content()
    }
}
