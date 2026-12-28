package com.simplechat.app.ui.common

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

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
