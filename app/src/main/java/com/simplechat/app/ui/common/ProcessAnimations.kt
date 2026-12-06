package com.simplechat.app.ui.common

import android.animation.ValueAnimator
import android.database.ContentObserver
import android.content.ContentResolver
import android.provider.Settings
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * 过程动画合集：思考（鲸尾 + 流光字）、搜索（点阵地球）、等待首字（5×5 点阵呼吸）、
 * 生图占位（极光 + 扫光）、语音（声波条）。
 *
 * 全部是**自绘矢量 / Canvas**，不带任何位图或第三方素材：
 * - 鲸尾与流光字是对 DeepSeek Harness 官方「思考中」的**仿制**（节奏、配色参数照官方，
 *   形状是自己画的，官方的 APNG 素材没有收进来）；
 * - 其余四个来自 `draft/anim-gallery.html` 里选定的 B1 / C4 / D1 / D2。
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

private val TwoPi = (2 * PI).toFloat()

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

/** 官方鲸尾一圈：60 帧 × 50ms。 */
internal const val WhaleLoopMs = 3000

/**
 * 鲸尾的颤动量，−1..1，周期 1（[p] 是一圈内的进度）。
 *
 * 官方那条 3 秒的动画大部分时间几乎不动，只在约 0.2 和 0.55~0.75 两处轻轻一抖，
 * 尾尖位移不到 1px（28px 图上）。这里用两个错相的正弦叠出同样"两次轻颤"的节奏。
 */
internal fun whaleFlutter(p: Float): Float =
    0.6f * sin(TwoPi * p) + 0.4f * sin(2 * TwoPi * p + 1f)

/*
 * 鲸尾轮廓，16×16 画布。自己画的：一条从底部升起的尾柄，上端分叉成两片尾叶，开口不封底。
 * 每段 6 个数：两个控制点 + 终点。起点 (6.2, 14)。
 */
private const val TailStartX = 6.2f
private const val TailStartY = 14f
private val TailCurves = floatArrayOf(
    6.4f, 11.5f, 6.9f, 10.0f, 7.2f, 8.8f,
    6.4f, 7.2f, 4.2f, 6.4f, 3.2f, 4.2f,
    2.8f, 3.2f, 2.9f, 2.2f, 3.3f, 1.5f,
    4.4f, 2.6f, 6.4f, 2.8f, 7.8f, 4.4f,
    8.6f, 4.8f, 9.6f, 4.4f, 11.0f, 4.6f,
    12.6f, 4.9f, 13.8f, 5.4f, 14.8f, 5.8f,
    14.2f, 7.2f, 12.8f, 8.4f, 11.0f, 8.9f,
    9.8f, 9.2f, 9.0f, 9.4f, 8.9f, 10.2f,
    8.9f, 11.4f, 9.2f, 12.6f, 9.0f, 14.0f,
)

/**
 * 把 [bend]（−1..1）作用到尾巴上：越靠上位移越大（离底部 14 的距离按 1.5 次方），
 * 尾柄根部不动，尾尖向右偏 / 向上抬一点。
 */
internal fun whaleWarpX(x: Float, y: Float, bend: Float): Float =
    x + bend * 1.1f * ((14f - y).coerceAtLeast(0f) / 13f).pow(1.5f)

internal fun whaleWarpY(y: Float, bend: Float): Float =
    y - bend * 0.6f * ((14f - y).coerceAtLeast(0f) / 13f).pow(1.5f)

private fun Path.setWhalePath(unit: Float, bend: Float) {
    reset()
    fun px(x: Float, y: Float) = whaleWarpX(x, y, bend) * unit
    fun py(y: Float) = whaleWarpY(y, bend) * unit
    moveTo(px(TailStartX, TailStartY), py(TailStartY))
    var i = 0
    while (i < TailCurves.size) {
        val x1 = TailCurves[i]; val y1 = TailCurves[i + 1]
        val x2 = TailCurves[i + 2]; val y2 = TailCurves[i + 3]
        val x3 = TailCurves[i + 4]; val y3 = TailCurves[i + 5]
        cubicTo(px(x1, y1), py(y1), px(x2, y2), py(y2), px(x3, y3), py(y3))
        i += 6
    }
}

@Composable
fun WhaleTail(
    color: Color,
    modifier: Modifier = Modifier,
    animated: Boolean = true,
    size: Dp = 16.dp,
) {
    val motion = rememberMotionEnabled()
    val phase = if (animated && motion) rememberLoopPhase(WhaleLoopMs) else null
    Spacer(
        modifier.size(size).drawWithCache {
            val path = Path()
            val unit = min(this.size.width, this.size.height) / 16f
            val stroke = Stroke(
                width = 1.1f * unit,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            )
            onDrawBehind {
                path.setWhalePath(unit, if (phase != null) whaleFlutter(phase.value) else 0f)
                drawPath(path = path, color = color, style = stroke)
            }
        },
    )
}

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

/** 地球一圈的秒数：自转 1 圈，扫描线来回 3 次，正好首尾相接。 */
private const val GlobeLoopSeconds = 4f * PI.toFloat()
private const val GlobeDots = 110

/** 斐波那契球面取点：均匀铺满一个单位球，一次算好反复用。 */
private val GlobePoints: FloatArray by lazy {
    val out = FloatArray(GlobeDots * 3)
    for (i in 0 until GlobeDots) {
        val y = 1f - 2f * (i + 0.5f) / GlobeDots
        val r = sqrt(1f - y * y)
        val a = i * 2.39996f
        out[i * 3] = cos(a) * r
        out[i * 3 + 1] = y
        out[i * 3 + 2] = sin(a) * r
    }
    out
}

/** 扫描线对某一点的"打亮"程度：点离扫描线越近越亮，高斯形，0..1。 */
internal fun globeGlow(x: Float, scan: Float): Float {
    val d = (x - scan) / 0.16f
    return exp(-d * d)
}

private fun DrawScope.drawGlobe(seconds: Float, brand: Color, dim: Color) {
    val s = min(size.width, size.height)
    val radius = s * 0.4f
    val cx = size.width / 2f
    val cy = size.height / 2f
    val scan = sin(seconds * 1.5f)
    val baseR = max(0.8.dp.toPx(), s * 0.034f)
    val ax = 0.4f
    val ay = seconds * 0.5f
    val cax = cos(ax); val sax = sin(ax)
    val cay = cos(ay); val say = sin(ay)
    for (i in 0 until GlobeDots) {
        val x0 = GlobePoints[i * 3]
        var y = GlobePoints[i * 3 + 1]
        var z = GlobePoints[i * 3 + 2]
        // 先绕 x 轴倾一下，再绕 y 轴自转
        val y1 = y * cax - z * sax
        val z1 = y * sax + z * cax
        y = y1
        val x = x0 * cay + z1 * say
        z = -x0 * say + z1 * cay
        val depth = (z + 1f) / 2f
        val glow = globeGlow(x, scan)
        val alpha = (0.12f + 0.35f * depth + glow * 0.8f).coerceIn(0f, 1f)
        drawCircle(
            color = (if (glow > 0.3f) brand else dim).copy(alpha = alpha),
            radius = baseR * (0.7f + 0.3f * depth + glow * 0.8f),
            center = Offset(cx + x * radius, cy + y * radius),
        )
    }
}

/**
 * 联网搜索中的点阵地球：缓缓自转，一条亮经线来回扫过。
 * 被扫到的点用 [brand] 点亮，其余用 [dim]；静态时停在一个固定角度。
 */
@Composable
fun DottedGlobe(
    brand: Color,
    dim: Color,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    animated: Boolean = true,
) {
    val motion = rememberMotionEnabled()
    if (animated && motion) {
        val phase = rememberLoopPhase((GlobeLoopSeconds * 1000).toInt())
        Canvas(modifier.size(size)) { drawGlobe(phase.value * GlobeLoopSeconds, brand, dim) }
    } else {
        Canvas(modifier.size(size)) { drawGlobe(0.6f, brand, dim) }
    }
}

// ───────────────────────── C4. 5×5 点阵呼吸 ─────────────────────────

internal const val DotGridSide = 5
private const val DotGridLoopMs = 3140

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

private fun DrawScope.drawDotGrid(color: Color, phase: Float) {
    val cell = min(size.width, size.height) / DotGridSide
    val ox = (size.width - cell * DotGridSide) / 2f
    val oy = (size.height - cell * DotGridSide) / 2f
    for (r in 0 until DotGridSide) for (c in 0 until DotGridSide) {
        val v = dotGridLevel(r, c, phase)
        drawCircle(
            color = color.copy(alpha = 0.12f + 0.88f * v),
            // 格子里留 ~30% 的空，再按亮度 0.7↔1.2 倍缩放
            radius = cell * 0.35f * (0.7f + 0.5f * v),
            center = Offset(ox + (c + 0.5f) * cell, oy + (r + 0.5f) * cell),
        )
    }
}

/** 等首字时的 5×5 点阵：整体由中心向外一圈圈亮起、熄灭。静态时每颗点半亮。 */
@Composable
fun DotGridBreath(
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 30.dp,
    animated: Boolean = true,
) {
    val motion = rememberMotionEnabled()
    if (animated && motion) {
        val phase = rememberLoopPhase(DotGridLoopMs)
        Canvas(modifier.size(size)) { drawDotGrid(color, phase.value) }
    } else {
        // 静态：相位 0 时中心环刚好亮起，是一张好看的定格
        Canvas(modifier.size(size)) { drawDotGrid(color, 0f) }
    }
}

// ───────────────────────── C5. 泡咖啡（茶托 + 矮茶杯 + 热气线条）─────────────────────────

internal const val CoffeeSteamCount = 3
private const val CoffeeSteamLoopMs = 2200

/** 单缕热气在当前循环进度下的状态（纯数学，便于单测验证无缝循环与范围）。 */
internal data class CoffeeSteamFrame(
    val alpha: Float,
    val rise: Float,
    val segStart: Float,
    val segEnd: Float,
)

private fun smoothstep01(value: Float): Float {
    val t = value.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/**
 * 第 [index] 缕热气在周期进度 [phase]（0..1）时的显隐、上升进度与起止段。
 * 三缕热气按 1/3 周期错峰：每缕从杯口淡入上浮并随 S 弯舒展，顶端柔和消散，首尾无缝衔接。
 */
internal fun coffeeSteamFrame(index: Int, phase: Float): CoffeeSteamFrame {
    val stagger = 1f / CoffeeSteamCount
    var t = (phase - index * stagger) % 1f
    if (t < 0f) t += 1f
    val fadeIn = smoothstep01(t / 0.28f)
    val fadeOut = 1f - smoothstep01((t - 0.62f) / 0.38f)
    val segEnd = 0.30f + 0.70f * smoothstep01(t / 0.45f)
    val segStart = 0.55f * smoothstep01((t - 0.40f) / 0.60f)
    return CoffeeSteamFrame(
        alpha = fadeIn * fadeOut,
        rise = t,
        segStart = segStart,
        segEnd = segEnd,
    )
}

private val CoffeeWispX = floatArrayOf(11.6f, 16.5f, 21.4f)
private val CoffeeWispBaseY = floatArrayOf(12.8f, 12.5f, 12.8f)
private val CoffeeWispHeight = floatArrayOf(7.4f, 8.4f, 7.4f)
private val CoffeeWispAmp = floatArrayOf(1.35f, 1.45f, 1.35f)
private val CoffeeWispSeed = floatArrayOf(0f, 2.1f, 4.2f)
private const val CoffeeSteamSteps = 16

private fun buildCoffeeCupPath(ox: Float, oy: Float, unit: Float): Path {
    fun x(vx: Float) = ox + vx * unit
    fun y(vy: Float) = oy + vy * unit
    return Path().apply {
        // 1. 茶托（一道轻盈的浅弧线）
        moveTo(x(4.5f), y(27.6f))
        cubicTo(x(10.5f), y(29.9f), x(22.5f), y(29.9f), x(28.5f), y(27.6f))
        // 2. 矮茶杯（平口、矮圆杯身、右侧小杯耳）
        moveTo(x(7.8f), y(15.4f))
        lineTo(x(25.2f), y(15.4f))
        moveTo(x(7.8f), y(15.4f))
        cubicTo(x(7.8f), y(22.0f), x(11.0f), y(24.8f), x(16.5f), y(24.8f))
        cubicTo(x(22.0f), y(24.8f), x(25.2f), y(22.0f), x(25.2f), y(15.4f))
        moveTo(x(25.2f), y(17.0f))
        cubicTo(x(30.8f), y(16.8f), x(30.6f), y(22.2f), x(24.3f), y(22.1f))
    }
}

private fun DrawScope.drawCoffeeBrewing(
    cupPath: Path,
    steamPath: Path,
    cupStroke: Stroke,
    steamStroke: Stroke,
    ox: Float,
    oy: Float,
    unit: Float,
    cupColor: Color,
    steamColor: Color,
    phase: Float,
) {
    drawPath(cupPath, cupColor, style = cupStroke)

    // 3. 三缕热气（纯线条 S 弯缓缓上升并淡出）
    for (idx in 0 until CoffeeSteamCount) {
        val frame = coffeeSteamFrame(idx, phase)
        if (frame.alpha <= 0.02f || frame.segEnd <= frame.segStart + 0.02f) continue
        steamPath.reset()
        val yShift = -2.8f * frame.rise
        for (k in 0..CoffeeSteamSteps) {
            val u = frame.segStart + (frame.segEnd - frame.segStart) * (k / CoffeeSteamSteps.toFloat())
            val py = CoffeeWispBaseY[idx] + yShift - u * CoffeeWispHeight[idx]
            val px = CoffeeWispX[idx] +
                CoffeeWispAmp[idx] * (0.60f + 0.40f * u) *
                sin(TwoPi * (u * 1.05f - frame.rise * 0.65f) + CoffeeWispSeed[idx])
            if (k == 0) steamPath.moveTo(ox + px * unit, oy + py * unit)
            else steamPath.lineTo(ox + px * unit, oy + py * unit)
        }
        drawPath(
            path = steamPath,
            color = steamColor.copy(alpha = steamColor.alpha * frame.alpha * 0.88f),
            style = steamStroke,
        )
    }
}

/**
 * 等首字时的极简线条泡咖啡动画：茶托 + 矮茶杯 + 三缕缓缓升腾的热气。
 * 系统关了动画时停在一帧热气舒展的静态线条。
 */
@Composable
fun CoffeeBrewing(
    cupColor: Color,
    steamColor: Color = cupColor,
    modifier: Modifier = Modifier,
    width: Dp = 34.dp,
    height: Dp = 32.dp,
    animated: Boolean = true,
) {
    val motion = rememberMotionEnabled()
    val phase = if (animated && motion) rememberLoopPhase(CoffeeSteamLoopMs) else null
    Spacer(
        modifier.size(width = width, height = height).drawWithCache {
            // 34×32 虚拟坐标系，横向居中，留出描边余量不裁边
            val unit = min(size.width / 34f, size.height / 32f)
            val ox = (size.width - 34f * unit) / 2f
            val oy = (size.height - 32f * unit) / 2f
            val cupPath = buildCoffeeCupPath(ox, oy, unit)
            val steamPath = Path()
            val cupStroke = Stroke(width = 1.95f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val steamStroke = Stroke(width = 1.55f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
            onDrawBehind {
                drawCoffeeBrewing(
                    cupPath = cupPath,
                    steamPath = steamPath,
                    cupStroke = cupStroke,
                    steamStroke = steamStroke,
                    ox = ox,
                    oy = oy,
                    unit = unit,
                    cupColor = cupColor,
                    steamColor = steamColor,
                    phase = phase?.value ?: 0.18f,
                )
            }
        },
    )
}

// ───────────────────────── D1. 生图占位：极光 + 扫光 ─────────────────────────

private val AuroraPurple = Color(0xFFC04DFE)
private const val AuroraDriftMs = 3000
private const val AuroraSweepMs = 1600

/**
 * 生成图片时的占位底：一团品牌色、一团紫色的极光缓慢漂移，
 * 再叠一道白色扫光从左掠到右。图出来后由结果原位替换（见 `GeneratingTile`）。
 */
@Composable
fun AuroraPlaceholder(
    brand: Color,
    base: Color,
    shape: Shape,
    modifier: Modifier = Modifier,
    animated: Boolean = true,
) {
    val sweepAlpha = if (LocalIsDarkTheme.current) 0.22f else 0.5f
    val motion = rememberMotionEnabled()
    val animatedActive = animated && motion
    val driftState: State<Float>?
    val sweepState: State<Float>?
    if (animatedActive) {
        val transition = rememberInfiniteTransition(label = "aurora")
        driftState = transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                tween(AuroraDriftMs, easing = FastOutSlowInEasing),
                RepeatMode.Reverse,
            ),
            label = "drift",
        )
        sweepState = transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(AuroraSweepMs, easing = FastOutSlowInEasing)),
            label = "sweep",
        )
    } else {
        driftState = null
        sweepState = null
    }
    Spacer(
        modifier
            .clip(shape)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val bigW = w * 2f
                val bigH = h * 2f
                fun glowBrush(fx: Float, fy: Float, color: Color): Brush {
                    val fx0 = fx * bigW
                    val fy0 = fy * bigH
                    val far = hypot(max(fx0, bigW - fx0), max(fy0, bigH - fy0))
                    return Brush.radialGradient(
                        0f to color,
                        1f to Color.Transparent,
                        center = Offset.Zero,
                        radius = max(1f, far * 0.55f),
                    )
                }
                val glow1 = glowBrush(0.2f, 0.3f, brand.copy(alpha = 0.55f))
                val glow2 = glowBrush(0.8f, 0.7f, AuroraPurple.copy(alpha = 0.45f))
                val dx = 0.9659f
                val dy = 0.2588f
                val half = (w * dx + h * dy) / 2f
                val sweepBrush = if (animatedActive && w > 0f && h > 0f) {
                    Brush.linearGradient(
                        0f to Color.Transparent,
                        0.4f to Color.Transparent,
                        0.5f to Color.White.copy(alpha = sweepAlpha),
                        0.6f to Color.Transparent,
                        1f to Color.Transparent,
                        start = Offset(-dx * half, h / 2f - dy * half),
                        end = Offset(dx * half, h / 2f + dy * half),
                    )
                } else null
                onDrawBehind {
                    drawRect(base)
                    val drift = driftState?.value ?: 0.5f
                    val cx1 = 0.2f * bigW - drift * w
                    val cy1 = 0.3f * bigH - drift * h
                    translate(left = cx1, top = cy1) {
                        drawRect(brush = glow1, topLeft = Offset(-cx1, -cy1), size = size)
                    }
                    val cx2 = 0.8f * bigW - drift * w
                    val cy2 = 0.7f * bigH - drift * h
                    translate(left = cx2, top = cy2) {
                        drawRect(brush = glow2, topLeft = Offset(-cx2, -cy2), size = size)
                    }
                    val sweep = sweepState?.value
                    if (sweep != null && sweepBrush != null) {
                        val cx = (-0.5f + 2f * sweep) * w
                        translate(left = cx, top = 0f) {
                            drawRect(brush = sweepBrush, topLeft = Offset(-cx, 0f), size = size)
                        }
                    }
                }
            },
    )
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

// ───────────────────────── E. 流式羽毛笔写字光标 ─────────────────────────

internal const val QuillLoopMs = 1050

/** 羽毛笔在当前循环进度下的姿态（纯数学，便于单测验证无缝循环与范围）。 */
internal data class QuillWritingFrame(
    val angleDeg: Float,
    val dx: Float,
    val dy: Float,
    val inkAlpha: Float,
)

private val QuillStaticFrame = QuillWritingFrame(
    angleDeg = 0f,
    dx = 0f,
    dy = 0f,
    inkAlpha = 0.85f,
)

/**
 * 羽毛笔在周期进度 [phase]（0..1）下的手腕轻摆、落笔微移与笔尖墨点脉冲。
 * 用一倍频 + 二倍频正弦叠出自然的书写节奏，首尾无缝衔接。
 */
internal fun quillWritingFrame(phase: Float): QuillWritingFrame {
    val theta = TwoPi * phase
    val angleDeg = 7.5f * sin(theta) + 2.5f * sin(2f * theta + 0.6f)
    val dx = 1.15f * sin(theta - 0.35f) + 0.35f * cos(2f * theta)
    val dy = -0.85f * sin(2f * theta) - 0.25f * cos(theta)
    val inkAlpha = (0.58f + 0.42f * (0.5f - 0.5f * sin(2f * theta))).coerceIn(0f, 1f)
    return QuillWritingFrame(
        angleDeg = angleDeg,
        dx = dx,
        dy = dy,
        inkAlpha = inkAlpha,
    )
}

private fun buildQuillVanePath(ox: Float, oy: Float, unit: Float): Path {
    fun x(vx: Float) = ox + vx * unit
    fun y(vy: Float) = oy + vy * unit
    return Path().apply {
        // 从羽领（笔杆中下部）出发，沿左上方轮廓扫向右上羽尖，保留一道经典羽裂缺口
        moveTo(x(6.9f), y(13.1f))
        cubicTo(x(6.1f), y(10.8f), x(6.4f), y(8.9f), x(7.0f), y(7.6f))
        cubicTo(x(7.4f), y(6.9f), x(7.9f), y(6.6f), x(8.3f), y(6.3f))
        lineTo(x(9.7f), y(8.0f))
        lineTo(x(9.2f), y(5.3f))
        cubicTo(x(10.4f), y(3.6f), x(12.2f), y(2.1f), x(14.5f), y(1.1f))
        cubicTo(x(15.8f), y(0.5f), x(16.9f), y(0.2f), x(17.6f), y(0.2f))
        // 从羽尖沿右下方轮廓折返，保留对称的小缺口后收拢回羽领
        cubicTo(x(17.5f), y(2.2f), x(16.8f), y(4.8f), x(15.7f), y(6.8f))
        cubicTo(x(15.1f), y(8.0f), x(14.5f), y(9.1f), x(13.8f), y(10.0f))
        lineTo(x(11.6f), y(9.4f))
        lineTo(x(12.3f), y(11.3f))
        cubicTo(x(11.4f), y(12.2f), x(10.4f), y(12.8f), x(9.3f), y(13.1f))
        cubicTo(x(8.4f), y(13.3f), x(7.5f), y(13.3f), x(6.9f), y(13.1f))
        close()
    }
}

private fun buildQuillShaftPath(ox: Float, oy: Float, unit: Float): Path {
    fun x(vx: Float) = ox + vx * unit
    fun y(vy: Float) = oy + vy * unit
    return Path().apply {
        // 笔尖到羽轴主干，微弧向上伸入羽片内部
        moveTo(x(3.2f), y(17.6f))
        cubicTo(x(6.2f), y(14.0f), x(10.6f), y(8.8f), x(15.6f), y(2.7f))
    }
}

/**
 * 流式逐字输出时的手绘羽毛笔写字光标：纯矢量缓存路径 + 绘制阶段驱动，零重组。
 *
 * 笔尖落在左下基线附近，羽尖向右上轻摆；支持由外层传入共享 [phaseState] 以在跨段落时保持连贯笔势。
 * 系统关闭动画或 [animated] 为 false 时停在静止执笔姿态。
 */
@Composable
fun QuillWritingCursor(
    nibColor: Color,
    featherColor: Color = nibColor,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
    animated: Boolean = true,
    phaseState: State<Float>? = null,
) {
    val motion = rememberMotionEnabled()
    val phase = when {
        !animated || !motion -> null
        phaseState != null -> phaseState
        else -> rememberLoopPhase(QuillLoopMs)
    }
    Spacer(
        modifier
            .size(size)
            .graphicsLayer { clip = false }
            .drawWithCache {
                val unit = min(this.size.width, this.size.height) / 20f
                val ox = ((this.size.width - 20f * unit) * 0.25f).coerceAtLeast(0f)
                val oy = (this.size.height - 20f * unit) / 2f
                val vanePath = buildQuillVanePath(ox, oy, unit)
                val shaftPath = buildQuillShaftPath(ox, oy, unit)
                val vaneStroke = Stroke(
                    width = 1.35f * unit,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                )
                val shaftStroke = Stroke(
                    width = 1.60f * unit,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                )
                val nibPivot = Offset(ox + 3.2f * unit, oy + 17.6f * unit)
                val inkBase = Offset(ox + 2.4f * unit, oy + 18.2f * unit)
                val inkRadius = 0.85f * unit
                onDrawBehind {
                    val frame = if (phase != null) quillWritingFrame(phase.value) else QuillStaticFrame
                    drawCircle(
                        color = nibColor.copy(alpha = nibColor.alpha * frame.inkAlpha),
                        radius = inkRadius,
                        center = Offset(inkBase.x + frame.dx * unit * 0.45f, inkBase.y),
                    )
                    translate(left = frame.dx * unit, top = frame.dy * unit) {
                        rotate(degrees = frame.angleDeg, pivot = nibPivot) {
                            drawPath(
                                path = vanePath,
                                color = featherColor.copy(alpha = featherColor.alpha * 0.22f),
                            )
                            drawPath(
                                path = vanePath,
                                color = featherColor.copy(alpha = featherColor.alpha * 0.90f),
                                style = vaneStroke,
                            )
                            drawPath(
                                path = shaftPath,
                                color = nibColor,
                                style = shaftStroke,
                            )
                        }
                    }
                }
            },
    )
}
