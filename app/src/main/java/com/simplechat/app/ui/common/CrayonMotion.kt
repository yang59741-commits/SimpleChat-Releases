package com.simplechat.app.ui.common

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * demo（design/muse-chat-demo/style.css）里那一套「手账」小动效的 Compose 版：
 * 搜索放大镜晃动（lens）、翻会话记录（rummage）、新消息浮上来（rise）、
 * 引用跳转后气泡闪一圈（hlf）、生图的蜡笔排线（hatch）/ 斜向揭开（reveal）/
 * 三颗小星（twinkle）/ 失败的皱纸（crumple）。
 *
 * 与 ProcessAnimations.kt 同一套约定：时间只在绘制 / 图层阶段读，不触发重组；
 * 系统关了动画（[rememberMotionEnabled] = false）就退回静态画面，
 * 对应 demo 的 `prefers-reduced-motion`。
 *
 * ⚠️ 图层（graphicsLayer）只挂在**有界的小节点**上（图标、生图方块）。
 * 气泡高度不设上限，按 §31 不能长期挂图层：[riseIn] 只在 280ms 的入场期间挂，
 * 播完就整个摘掉；[highlightRing] 只用 drawBehind，不产生图层。
 */

// ───────────────────────── 关键帧 ─────────────────────────

/**
 * CSS `@keyframes` 的简化版：[times] 升序 0..1，[values] 与之等长，
 * 相邻两帧之间按 ease-in-out（smoothstep）过渡。
 */
internal fun keyframeValue(p: Float, times: FloatArray, values: FloatArray): Float {
    if (p <= times[0]) return values[0]
    for (i in 1 until times.size) {
        if (p <= times[i]) {
            val span = (times[i] - times[i - 1]).coerceAtLeast(1e-4f)
            val t = ((p - times[i - 1]) / span).coerceIn(0f, 1f)
            val e = t * t * (3f - 2f * t)
            return values[i - 1] + (values[i] - values[i - 1]) * e
        }
    }
    return values.last()
}

// ───────────────────────── lens：搜索放大镜 ─────────────────────────

private val LensTimes = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
private val LensX = floatArrayOf(0f, 3f, 0f, -3f, 0f)
private val LensY = floatArrayOf(0f, -2f, -4f, -2f, 0f)
private val LensRotation = floatArrayOf(0f, 8f, 0f, -8f, 0f)

/** demo `.lens`：放大镜在一小块地方来回晃着"找"，1.5s 一圈。 */
@Composable
fun Modifier.lensWobble(active: Boolean = true): Modifier {
    val motion = rememberMotionEnabled()
    if (!active || !motion) return this
    val phase = rememberLoopPhase(1500)
    return graphicsLayer {
        val p = phase.value
        translationX = keyframeValue(p, LensTimes, LensX) * density
        translationY = keyframeValue(p, LensTimes, LensY) * density
        rotationZ = keyframeValue(p, LensTimes, LensRotation)
    }
}

// ───────────────────────── rummage：翻会话记录 ─────────────────────────

private val RummageTimes = floatArrayOf(0f, 0.3f, 0.6f, 1f)
private val RummageRotation = floatArrayOf(0f, -12f, 9f, 0f)
private val RummageY = floatArrayOf(0f, -1f, 0f, 0f)

/** demo `.hist .ic`：会话图标左右翻找，1.2s 一圈。 */
@Composable
fun Modifier.rummage(active: Boolean = true): Modifier {
    val motion = rememberMotionEnabled()
    if (!active || !motion) return this
    val phase = rememberLoopPhase(1200)
    return graphicsLayer {
        val p = phase.value
        rotationZ = keyframeValue(p, RummageTimes, RummageRotation)
        translationY = keyframeValue(p, RummageTimes, RummageY) * density
    }
}

// ───────────────────────── rise：新消息浮上来 ─────────────────────────

/**
 * demo `@keyframes rise`：从下方 8dp、透明，0.28s 浮到原位。
 *
 * [play] 由调用方在**第一次组合时**定下来（只有新到的消息才播）。
 * 图层只在播放的 280ms 里存在，播完整个摘掉 —— 消息气泡高度不设上限（§31）。
 */
@Composable
fun Modifier.riseIn(play: Boolean): Modifier {
    val motion = rememberMotionEnabled()
    var done by remember { mutableStateOf(!play) }
    if (done || !motion) return this
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        try {
            progress.animateTo(1f, tween(280, easing = FastOutSlowInEasing))
        } finally {
            done = true
        }
    }
    return this
        .offset { IntOffset(0, ((1f - progress.value) * 8.dp.toPx()).roundToInt()) }
        .graphicsLayer {
            compositingStrategy = CompositingStrategy.ModulateAlpha
            alpha = progress.value
        }
}

// ───────────────────────── hlf：引用跳转后闪一圈 ─────────────────────────

private val HighlightTimes = floatArrayOf(0f, 0.25f, 0.40f, 0.55f, 1f)
private val HighlightAlpha = floatArrayOf(1f, 1f, 0f, 1f, 0f)

/**
 * demo `.bub.hl`：从引用卡片跳过来时，被引用的气泡外面亮两下 4dp 的橙圈（1.8s）。
 *
 * 只用 drawBehind 画在气泡**背后**（气泡底色盖住内侧那一半，露出外面 4dp），不产生图层。
 * 关了动画时圈常亮 1.8s 再消失。
 */
@Composable
fun Modifier.highlightRing(shape: Shape, active: Boolean): Modifier {
    val highlight = MaterialTheme.colorScheme.primary
    val motion = rememberMotionEnabled()
    val progress = remember { Animatable(1f) }
    var running by remember { mutableStateOf(false) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        running = true
        try {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(1800, easing = LinearEasing))
        } finally {
            running = false
        }
    }
    if (!running) return this
    return drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val stroke = Stroke(8.dp.toPx())
        onDrawBehind {
            val a = if (motion) keyframeValue(progress.value, HighlightTimes, HighlightAlpha) else 1f
            if (a <= 0.01f) return@onDrawBehind
            drawOutline(outline, highlight.copy(alpha = 0.5f * a), style = stroke)
        }
    }
}

// ───────────────────────── 计时小字 ─────────────────────────

/**
 * 从第一次组合起已经过了几秒，仅在整秒变化时刷新。
 *
 * 起点用 rememberSaveable：消息滚出屏幕再滚回来（LazyColumn 会存档条目状态）不会从 0 重数。
 */
@Composable
fun rememberElapsedSeconds(tickMs: Long = 250L, startedAt: Long? = null): Int {
    val start = startedAt ?: rememberSaveable { System.currentTimeMillis() }
    var seconds by remember(start) {
        mutableIntStateOf(((System.currentTimeMillis() - start).coerceAtLeast(0L) / 1000L).toInt())
    }
    LaunchedEffect(start, tickMs) {
        while (true) {
            val elapsedMs = (System.currentTimeMillis() - start).coerceAtLeast(0L)
            val wholeSec = (elapsedMs / 1000L).toInt()
            if (seconds != wholeSec) seconds = wholeSec
            val toNextSecondMs = 1000L - (elapsedMs % 1000L)
            val waitMs = if (tickMs > 1000L) maxOf(toNextSecondMs, tickMs - (elapsedMs % tickMs)) else toNextSecondMs
            delay(waitMs.coerceAtLeast(16L))
        }
    }
    return seconds
}

// ───────────────────────── hatch：生图中的蜡笔排线 ─────────────────────────

private val HatchColors = listOf(Color(0xFFE98A5B), Color(0xFF8FBCD4), Color(0xFFF0C96A), Color(0xFFB9A3D6))
private const val HatchLoopMs = 3400
private const val HatchLines = 14

/**
 * demo `.hatch`：14 根斜向蜡笔线一根接一根画出来（每根晚 0.11s），
 * 画到 30% 停住、78% 起淡掉，3.4s 一轮。坐标照 demo 的 100×100 viewBox。
 * 关了动画时是画满的静态排线。调用方负责裁切（线会画出边界）。
 */
@Composable
fun CrayonHatch(modifier: Modifier = Modifier) {
    val motion = rememberMotionEnabled()
    val phase = if (motion) rememberLoopPhase(HatchLoopMs) else null
    Canvas(modifier) {
        val sx = size.width / 100f
        val sy = size.height / 100f
        val strokeWidth = 4.2f * min(sx, sy)
        for (k in 0 until HatchLines) {
            val x1 = -40f + k * 11f
            val y1 = 108f
            val x2 = x1 + 46f
            val y2 = -8f
            var drawn = 1f
            var alpha = 1f
            if (phase != null) {
                var p = (phase.value - k * 110f / HatchLoopMs) % 1f
                if (p < 0f) p += 1f
                val d = (p / 0.30f).coerceIn(0f, 1f)
                drawn = d * d * (3f - 2f * d)
                alpha = if (p <= 0.78f) 1f else (1f - (p - 0.78f) / 0.22f).coerceIn(0f, 1f)
            }
            if (drawn <= 0f || alpha <= 0f) continue
            drawLine(
                color = HatchColors[k % HatchColors.size].copy(alpha = 0.55f * alpha),
                start = Offset(x1 * sx, y1 * sy),
                end = Offset((x1 + (x2 - x1) * drawn) * sx, (y1 + (y2 - y1) * drawn) * sy),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
        }
    }
}

// ───────────────────────── reveal + twinkle：图出来了 ─────────────────────────

private val RevealEasing = CubicBezierEasing(0.45f, 0.05f, 0.25f, 1f)
private const val RevealMs = 1250
private val BlurTimes = floatArrayOf(0f, 0.6f, 1f)
private val BlurValues = floatArrayOf(9f, 2f, 0f)

/** 从左上角斜着长出来的三角形：腿长 [fraction] × (宽 + 高)，到 1 时盖满整块。 */
private class DiagonalRevealShape(private val fraction: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        if (fraction >= 1f) return Outline.Rectangle(size.toRect())
        val leg = fraction * (size.width + size.height) * 1.02f
        return Outline.Generic(Path().apply {
            moveTo(0f, 0f)
            lineTo(leg, 0f)
            lineTo(0f, leg)
            close()
        })
    }

    private fun Size.toRect() = androidx.compose.ui.geometry.Rect(Offset.Zero, this)
}

/**
 * demo `.img.reveal`：刚生成的图从左上角斜着揭开（1.25s），同时由糊到清、由灰到艳；
 * 盖在上面的排线在 1.1s 处淡掉，右下角再亮三颗小星。
 *
 * [play] = 这张图是**刚才**生成出来的（调用方在第一次组合时定下来）；
 * 历史里的图、关了动画时直接显示，什么也不播。内容必须是有界的小块（生图方块）。
 */
@Composable
fun CrayonReveal(
    play: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val motion = rememberMotionEnabled()
    val animate = remember { play } && motion
    var finished by remember { mutableStateOf(!animate) }
    // 时间轴按秒：0..1.25 揭开，星星一直播到 2.3s
    val clock = remember { Animatable(0f) }
    LaunchedEffect(animate) {
        if (!animate) return@LaunchedEffect
        try {
            clock.animateTo(2.3f, tween(2300, easing = LinearEasing))
        } finally {
            finished = true
        }
    }
    // 树形结构保持不变（只换修饰符）：播完时内容不会被重建，图片不会重新解码、闪一下
    Box(modifier) {
        Box(
            if (finished) Modifier else Modifier.graphicsLayer {
                val raw = (clock.value * 1000f / RevealMs).coerceIn(0f, 1f)
                val p = RevealEasing.transform(raw)
                clip = true
                shape = DiagonalRevealShape(p)
                if (Build.VERSION.SDK_INT >= 31) {
                    val blur = keyframeValue(raw, BlurTimes, BlurValues) * density
                    val saturation = 0.5f + 0.5f * p
                    val matrix = ColorMatrix().apply { setSaturation(saturation) }
                    val color = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix))
                    renderEffect = if (blur > 0.3f) {
                        RenderEffect.createChainEffect(
                            RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP),
                            color,
                        ).asComposeRenderEffect()
                    } else if (raw < 1f) {
                        color.asComposeRenderEffect()
                    } else {
                        null
                    }
                }
            },
            content = content,
        )
        if (finished) return@Box
        // 排线在 1.1s 处淡掉（0.25s）
        CrayonHatch(
            Modifier
                .matchParentSize()
                .graphicsLayer {
                    clip = true
                    alpha = (1f - (clock.value - 1.1f) / 0.25f).coerceIn(0f, 1f) *
                        (1f - (clock.value / 1.25f)).coerceIn(0.35f, 1f)
                },
        )
        Sparkle("✦", 16, 1.05f, clock, Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 14.dp))
        Sparkle("✦", 11, 1.20f, clock, Modifier.align(Alignment.BottomEnd).padding(end = 30.dp, bottom = 34.dp))
        Sparkle("✧", 12, 1.32f, clock, Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 44.dp))
    }
}

private val SparkleColor = Color(0xFFFFE9A8)
private val SparkleTimes = floatArrayOf(0f, 0.5f, 1f)
private val SparkleScale = floatArrayOf(0f, 1.25f, 0.4f)
private val SparkleRotation = floatArrayOf(0f, 90f, 180f)
private val SparkleAlpha = floatArrayOf(0f, 1f, 0f)

/** demo `.spk` 的 twinkle：0.9s 里放大、转半圈、熄掉，带一圈暖光。 */
@Composable
private fun Sparkle(glyph: String, sizeSp: Int, delaySeconds: Float, clock: Animatable<Float, *>, modifier: Modifier) {
    Text(
        text = glyph,
        style = TextStyle(
            fontSize = sizeSp.sp,
            lineHeight = sizeSp.sp,
            color = SparkleColor,
            shadow = Shadow(color = SparkleColor, blurRadius = 10f),
        ),
        modifier = modifier.graphicsLayer {
            val p = ((clock.value - delaySeconds) / 0.9f).coerceIn(0f, 1f)
            val s = keyframeValue(p, SparkleTimes, SparkleScale)
            scaleX = s
            scaleY = s
            rotationZ = keyframeValue(p, SparkleTimes, SparkleRotation)
            alpha = if (clock.value < delaySeconds) 0f else keyframeValue(p, SparkleTimes, SparkleAlpha)
        },
    )
}

// ───────────────────────── crumple：生图失败的皱纸 ─────────────────────────

private const val CreasePathData =
    "M0 22L38 40 61 8 100 30M12 100L30 62 70 74 100 52M38 40L30 62M61 8L70 74M0 70L30 62"

private val CreasePath: Path by lazy { PathParser().parsePathString(CreasePathData).toPath() }

/** demo `.img.fail` 上的折痕（100×100 坐标拉伸到整块）。 */
fun Modifier.paperCreases(color: Color): Modifier = drawWithCache {
    val path = Path().apply {
        addPath(CreasePath)
        transform(Matrix().apply { scale(size.width / 100f, size.height / 100f) })
    }
    val stroke = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    onDrawBehind {
        drawPath(path = path, color = color, style = stroke)
    }
}

private val CrumpleEasing = CubicBezierEasing(0.3f, 1.5f, 0.5f, 1f)

/** demo `@keyframes crumple`：从 0.85 倍、左倾 3° 弹回原样（0.45s）。只在 [play] 时播。 */
@Composable
fun Modifier.crumpleIn(play: Boolean): Modifier {
    val motion = rememberMotionEnabled()
    val animate = remember { play } && motion
    if (!animate) return this
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(450, easing = CrumpleEasing)) }
    return graphicsLayer {
        val p = progress.value
        val s = 0.85f + 0.15f * p
        scaleX = s
        scaleY = s
        rotationZ = -3f * (1f - p)
    }
}

/** 仅未收藏 → 收藏时弹一下，重新进入页面或滚回已经收藏的图时不重播。 */
@Composable
internal fun Modifier.favoritePop(favorite: Boolean): Modifier {
    if (!rememberMotionEnabled()) return this
    val pop = remember { Animatable(0f) }
    var previous by remember { mutableStateOf(favorite) }
    LaunchedEffect(favorite) {
        val justAdded = favorite && !previous
        previous = favorite
        pop.snapTo(0f)
        if (justAdded) {
            pop.animateTo(1f, tween(105))
            pop.animateTo(0f, tween(170))
        }
    }
    return graphicsLayer {
        scaleX = 1f + pop.value * .27f
        scaleY = scaleX
        rotationZ = -13f * pop.value
    }
}
