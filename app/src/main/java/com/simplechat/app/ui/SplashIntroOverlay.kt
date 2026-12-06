package com.simplechat.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.Shader as AndroidShader
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.ui.common.AssistantProfile
import com.simplechat.app.ui.common.CharacterAssetSlot
import com.simplechat.app.ui.common.CharacterKitStore
import com.simplechat.app.ui.common.DarkAvatarFilterSoft
import com.simplechat.app.ui.common.PaperGrain
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.assistantAvatarBackgroundColor
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 冷启动开机转场（6 枚圆章依次冒出 → 中心压轴主角登场 → 圆形虹膜扩张揭开）。
 *
 * 设计要点：
 * 1. **外圈 6 枚圆章动态读取用户在「角色形象与画风工坊」中配置的开屏表情**：
 *    已配置的槽位直接显示用户角色图；未配置的槽位自动绘制温暖的手账蜡笔矢量装饰徽记（星芒 / 新月 / 小花 / 云朵 / 爱心 / 音符）。
 * 2. **中心压轴主角匹配用户当前头像与昵称**：已设头像时展示用户头像，未设时展示温暖的 `Fu` 手账星芒徽记。
 * 3. **绘制阶段帧驱动 + 单圆 Difference 反向虹膜揭开**：逐帧更新不触发大面积重组，播完即卸载浮层，零闪切。
 */
internal object SplashIntroSpec {
    const val OuterCount = 6
    const val OuterFirstDelayMs = 70f
    const val OuterStaggerMs = 92f
    const val OuterPopDurationMs = 350f
    const val OuterBurstDurationMs = 400f

    const val HeroDelayMs = 730f
    const val HeroPopDurationMs = 400f
    const val HeroBurstDurationMs = 540f

    const val FinaleStartMs = 1240f
    const val OuterExitStaggerMs = 22f
    const val OuterExitDurationMs = 250f
    const val HeroExitDurationMs = 480f
    const val IrisDurationMs = 540f
    const val TotalDurationMs = 1850f

    /** 用户在转场中途轻点屏幕时的快速收尾虹膜时长。 */
    const val SkipDurationMs = 240f

    /** 若自定义头像文件仍在解码，在主角登场前最多额外等候 350ms，防止空圆弹出或中途变脸。 */
    const val HeroHoldPointMs = 720f
    const val MaxProfileWaitMs = 350f

    const val CenterXFraction = 0.50f
    const val CenterYFraction = 0.46f

    @Immutable
    data class NodeVisual(
        val scale: Float,
        val alpha: Float,
        val burstScale: Float = 0f,
        val burstAlpha: Float = 0f,
        val sparkScale: Float = 0f,
        val sparkAlpha: Float = 0f,
    )

    @Immutable
    data class ClockState(
        val elapsedMs: Float = 0f,
        val profileWaitMs: Float = 0f,
        val skipStartElapsedMs: Float = -1f,
        val skipElapsedMs: Float = 0f,
        val finished: Boolean = false,
    )

    fun stepClock(
        current: ClockState,
        rawDeltaMs: Float,
        profileReady: Boolean,
        sinceSkipRequestMs: Float? = null,
    ): ClockState {
        if (current.finished) return current
        val dt = rawDeltaMs.coerceAtLeast(0f)
        if (sinceSkipRequestMs == null) return advanceIntro(current, dt, profileReady)

        // A late tap within a long frame only affects the part of the interval after the tap.
        val atRequest = if (current.skipStartElapsedMs < 0f) {
            advanceIntro(current, (dt - sinceSkipRequestMs).coerceAtLeast(0f), profileReady)
        } else current
        if (TotalDurationMs - atRequest.elapsedMs <= SkipDurationMs) {
            return advanceIntro(current, dt, profileReady)
        }
        return atRequest.copy(
            skipStartElapsedMs = atRequest.elapsedMs,
            skipElapsedMs = sinceSkipRequestMs.coerceAtMost(SkipDurationMs),
            finished = sinceSkipRequestMs >= SkipDurationMs,
        )
    }

    private fun advanceIntro(current: ClockState, dt: Float, profileReady: Boolean): ClockState {
        // 主角即将登场但自定义头像尚未解码完：在 720ms 处短暂驻留（上限 350ms）
        if (!profileReady &&
            current.elapsedMs <= HeroHoldPointMs &&
            current.elapsedMs + dt > HeroHoldPointMs &&
            current.profileWaitMs < MaxProfileWaitMs
        ) {
            val clampedBeforeHold = (HeroHoldPointMs - current.elapsedMs).coerceAtLeast(0f)
            val holdPortion = (dt - clampedBeforeHold).coerceAtLeast(0f)
            val nextWait = (current.profileWaitMs + holdPortion).coerceAtMost(MaxProfileWaitMs)
            val overflow = (current.profileWaitMs + holdPortion - MaxProfileWaitMs).coerceAtLeast(0f)
            val nextElapsed = HeroHoldPointMs + overflow
            return current.copy(
                elapsedMs = nextElapsed.coerceAtMost(TotalDurationMs),
                profileWaitMs = nextWait,
                finished = nextElapsed >= TotalDurationMs,
            )
        }

        val nextElapsed = current.elapsedMs + dt
        return current.copy(
            elapsedMs = nextElapsed.coerceAtMost(TotalDurationMs),
            finished = nextElapsed >= TotalDurationMs,
        )
    }

    fun outerMedallion(index: Int, state: ClockState): NodeVisual {
        val base = outerMedallionAt(index, if (state.skipStartElapsedMs >= 0f) state.skipStartElapsedMs else state.elapsedMs)
        if (state.skipStartElapsedMs >= 0f) {
            val k = (state.skipElapsedMs / SkipDurationMs).coerceIn(0f, 1f)
            val fade = 1f - fastOutSlowIn(k)
            return base.copy(
                scale = base.scale * (1f - 0.35f * k),
                alpha = base.alpha * fade,
                burstAlpha = base.burstAlpha * fade,
                sparkAlpha = base.sparkAlpha * fade,
            )
        }
        return base
    }

    private fun outerMedallionAt(index: Int, ms: Float): NodeVisual {
        val start = OuterFirstDelayMs + index * OuterStaggerMs
        if (ms <= start) return NodeVisual(scale = 0f, alpha = 0f)

        val exitStart = FinaleStartMs + index * OuterExitStaggerMs
        if (ms >= exitStart) {
            val ep = ((ms - exitStart) / OuterExitDurationMs).coerceIn(0f, 1f)
            if (ep >= 1f) return NodeVisual(scale = 0f, alpha = 0f)
            return NodeVisual(
                scale = backInCollapseScale(ep),
                alpha = (1f - (ep / 0.85f)).coerceIn(0f, 1f),
            )
        }

        val popP = ((ms - start) / OuterPopDurationMs).coerceIn(0f, 1f)
        val scale = elasticPopScale(popP, peak = 1.16f)
        val alpha = ((ms - start) / 130f).coerceIn(0f, 1f)

        val burstP = ((ms - start) / OuterBurstDurationMs).coerceIn(0f, 1f)
        val burstScale = 0.72f + 0.62f * fastOutSlowIn(burstP)
        val burstAlpha = if (burstP >= 1f) {
            0f
        } else if (burstP < 0.35f) {
            0.82f * (burstP / 0.35f)
        } else {
            0.82f * (1f - (burstP - 0.35f) / 0.65f)
        }

        val sparkP = ((ms - start - 40f) / 300f).coerceIn(0f, 1f)
        val sparkScale = if (ms <= start + 40f) 0f else elasticPopScale(sparkP, peak = 1.18f)
        val sparkAlpha = if (ms <= start + 40f) 0f else ((ms - start - 40f) / 180f).coerceIn(0f, 0.92f)

        return NodeVisual(
            scale = scale,
            alpha = alpha,
            burstScale = burstScale,
            burstAlpha = burstAlpha,
            sparkScale = sparkScale,
            sparkAlpha = sparkAlpha,
        )
    }

    fun heroMedallion(state: ClockState): NodeVisual {
        val base = heroMedallionAt(if (state.skipStartElapsedMs >= 0f) state.skipStartElapsedMs else state.elapsedMs)
        if (state.skipStartElapsedMs >= 0f) {
            val k = (state.skipElapsedMs / SkipDurationMs).coerceIn(0f, 1f)
            val fade = 1f - fastOutSlowIn(k)
            return base.copy(
                scale = base.scale * (1f + 0.55f * fastOutSlowIn(k)),
                alpha = base.alpha * fade,
                burstAlpha = base.burstAlpha * fade,
            )
        }
        return base
    }

    private fun heroMedallionAt(ms: Float): NodeVisual {
        if (ms <= HeroDelayMs) return NodeVisual(scale = 0f, alpha = 0f)

        if (ms >= FinaleStartMs) {
            val ep = ((ms - FinaleStartMs) / HeroExitDurationMs).coerceIn(0f, 1f)
            if (ep >= 1f) return NodeVisual(scale = 2.3f, alpha = 0f)
            val eased = fastOutSlowIn(ep)
            val fade = (1f - (ms - FinaleStartMs) / 360f).coerceIn(0f, 1f)
            return NodeVisual(
                scale = 1.04f + (2.30f - 1.04f) * eased,
                alpha = fade,
            )
        }

        val popP = ((ms - HeroDelayMs) / HeroPopDurationMs).coerceIn(0f, 1f)
        val scale = elasticPopScale(popP, peak = 1.18f, rest = 1.04f)
        val alpha = ((ms - HeroDelayMs) / 140f).coerceIn(0f, 1f)

        val burstP = ((ms - HeroDelayMs) / HeroBurstDurationMs).coerceIn(0f, 1f)
        val burstScale = 0.55f + 0.93f * fastOutSlowIn(burstP)
        val burstAlpha = if (burstP >= 1f) {
            0f
        } else if (burstP < 0.36f) {
            0.80f * (burstP / 0.36f)
        } else {
            0.80f * (1f - (burstP - 0.36f) / 0.64f)
        }

        return NodeVisual(
            scale = scale,
            alpha = alpha,
            burstScale = burstScale,
            burstAlpha = burstAlpha,
        )
    }

    /** 反向虹膜扩张进度 `0f..1f`（0 = 全屏覆盖，1 = 完全揭开到底角之外）。 */
    fun irisProgress(state: ClockState): Float {
        val skipping = state.skipStartElapsedMs >= 0f
        val elapsed = if (skipping) state.skipStartElapsedMs else state.elapsedMs
        val start = ((elapsed - FinaleStartMs) / IrisDurationMs).coerceIn(0f, 1f)
        if (!skipping) return fastOutSlowIn(start)
        val progress = (state.skipElapsedMs / SkipDurationMs).coerceIn(0f, 1f)
        return fastOutSlowIn(start + (1f - start) * progress)
    }

    internal fun elasticPopScale(p: Float, peak: Float = 1.15f, rest: Float = 1f): Float {
        if (p <= 0f) return 0f
        if (p >= 1f) return rest
        val undershoot = rest * 0.95f
        return when {
            p < 0.58f -> peak * smoothstep(p / 0.58f)
            p < 0.82f -> peak + (undershoot - peak) * smoothstep((p - 0.58f) / 0.24f)
            else -> undershoot + (rest - undershoot) * smoothstep((p - 0.82f) / 0.18f)
        }
    }

    internal fun backInCollapseScale(p: Float): Float {
        if (p <= 0f) return 1f
        if (p >= 1f) return 0f
        return if (p < 0.26f) {
            1f + 0.09f * smoothstep(p / 0.26f)
        } else {
            val t = ((p - 0.26f) / 0.74f).coerceIn(0f, 1f)
            1.09f * (1f - t * t)
        }
    }

    internal fun fastOutSlowIn(p: Float): Float {
        val t = p.coerceIn(0f, 1f)
        val inv = 1f - t
        return 1f - inv * inv * inv
    }

    private fun smoothstep(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }
}

private enum class SplashFallbackMotif {
    SPARKLE,
    CRESCENT,
    FLOWER,
    CLOUD,
    HEART,
    NOTE,
}

@Immutable
private data class OuterMedallionSpec(
    val slot: CharacterAssetSlot,
    val fallbackMotif: SplashFallbackMotif,
    val portraitX: Float,
    val portraitY: Float,
    val landscapeX: Float,
    val landscapeY: Float,
    val baseSizeDp: Float,
    val tiltDeg: Float,
    val bgLight: Color,
    val bgDark: Color,
    val motifFillLight: Color,
    val motifFillDark: Color,
)

private val OuterMedallions = listOf(
    OuterMedallionSpec(
        slot = CharacterAssetSlot.SPLASH_BLISS,
        fallbackMotif = SplashFallbackMotif.SPARKLE,
        portraitX = 0.25f, portraitY = 0.18f,
        landscapeX = 0.18f, landscapeY = 0.22f,
        baseSizeDp = 90f, tiltDeg = -9f,
        bgLight = Color(0xFFF7E9C4), bgDark = Color(0xFF453A23),
        motifFillLight = Color(0xFFE7A949), motifFillDark = Color(0xFFF0BE67),
    ),
    OuterMedallionSpec(
        slot = CharacterAssetSlot.SPLASH_POUT,
        fallbackMotif = SplashFallbackMotif.CRESCENT,
        portraitX = 0.76f, portraitY = 0.21f,
        landscapeX = 0.82f, landscapeY = 0.22f,
        baseSizeDp = 88f, tiltDeg = 8f,
        bgLight = Color(0xFFD6EAF3), bgDark = Color(0xFF253B46),
        motifFillLight = Color(0xFF5D96BE), motifFillDark = Color(0xFF8CC0E3),
    ),
    OuterMedallionSpec(
        slot = CharacterAssetSlot.SPLASH_SHOCK,
        fallbackMotif = SplashFallbackMotif.FLOWER,
        portraitX = 0.19f, portraitY = 0.35f,
        landscapeX = 0.12f, landscapeY = 0.50f,
        baseSizeDp = 86f, tiltDeg = -7f,
        bgLight = Color(0xFFDBEBD4), bgDark = Color(0xFF293E28),
        motifFillLight = Color(0xFF7AA35D), motifFillDark = Color(0xFFA0C784),
    ),
    OuterMedallionSpec(
        slot = CharacterAssetSlot.SPLASH_SLEEPY,
        fallbackMotif = SplashFallbackMotif.CLOUD,
        portraitX = 0.81f, portraitY = 0.57f,
        landscapeX = 0.88f, landscapeY = 0.52f,
        baseSizeDp = 88f, tiltDeg = 9f,
        bgLight = Color(0xFFE8E0F2), bgDark = Color(0xFF3A3148),
        motifFillLight = Color(0xFF9178B8), motifFillDark = Color(0xFFB59FD6),
    ),
    OuterMedallionSpec(
        slot = CharacterAssetSlot.SPLASH_SHY,
        fallbackMotif = SplashFallbackMotif.HEART,
        portraitX = 0.23f, portraitY = 0.72f,
        landscapeX = 0.22f, landscapeY = 0.78f,
        baseSizeDp = 90f, tiltDeg = -6f,
        bgLight = Color(0xFFF7DCD6), bgDark = Color(0xFF492E2B),
        motifFillLight = Color(0xFFE07A68), motifFillDark = Color(0xFFF09B8A),
    ),
    OuterMedallionSpec(
        slot = CharacterAssetSlot.SPLASH_WINK,
        fallbackMotif = SplashFallbackMotif.NOTE,
        portraitX = 0.74f, portraitY = 0.75f,
        landscapeX = 0.78f, landscapeY = 0.78f,
        baseSizeDp = 88f, tiltDeg = 7f,
        bgLight = Color(0xFFFBE1D2), bgDark = Color(0xFF4A3224),
        motifFillLight = Color(0xFFE07A4F), motifFillDark = Color(0xFFEE9A70),
    ),
)

@Composable
fun SplashIntroOverlay(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
    forcePlay: Boolean = false,
) {
    val motionEnabled = rememberMotionEnabled()
    val currentOnFinished by rememberUpdatedState(onFinished)

    if (!forcePlay && !motionEnabled) {
        LaunchedEffect(Unit) { currentOnFinished() }
        return
    }

    val context = LocalContext.current
    val kitStore = remember(context) { CharacterKitStore.get(context) }
    val kitState by kitStore.state.collectAsStateWithLifecycle()
    val profile = rememberAssistantProfile()
    val latestHero by rememberUpdatedState(profile)
    var enteredHero by remember { mutableStateOf<AssistantProfile?>(null) }

    var clockState by remember { mutableStateOf(SplashIntroSpec.ClockState()) }
    var skipRequestedAtMs by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(Unit) {
        var lastFrameMs = -1L
        while (true) {
            val done = withFrameNanos {
                val nowMs = SystemClock.uptimeMillis()
                val rawDeltaMs = if (lastFrameMs < 0L) 0f else (nowMs - lastFrameMs).toFloat()
                lastFrameMs = nowMs
                val next = SplashIntroSpec.stepClock(
                    current = clockState,
                    rawDeltaMs = rawDeltaMs,
                    profileReady = latestHero.ready,
                    sinceSkipRequestMs = skipRequestedAtMs?.let { (nowMs - it).toFloat() },
                )
                if (enteredHero == null && next.elapsedMs > SplashIntroSpec.HeroDelayMs) {
                    enteredHero = latestHero
                }
                clockState = next
                next.finished
            }
            if (done) break
        }
        currentOnFinished()
    }

    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val primary = MaterialTheme.colorScheme.primary
    val onBadge = MaterialTheme.colorScheme.onPrimary
    val density = LocalDensity.current
    val outerTargetPx = with(density) { 120.dp.roundToPx().coerceAtLeast(160) }

    // 异步从 CharacterKitStore 读取用户已配置的 6 枚开屏表情（未配置槽位为 null，自动绘制蜡笔手账矢量徽记）
    val outerBitmaps by produceState<List<ImageBitmap?>>(
        initialValue = List(OuterMedallions.size) { null },
        key1 = kitState.splashSignature,
        key2 = outerTargetPx,
    ) {
        value = if (kitState.splashCount == 0) {
            List(OuterMedallions.size) { null }
        } else {
            withContext(Dispatchers.IO) {
                OuterMedallions.map { spec ->
                    if (kitState.hasSlot(spec.slot)) {
                        kitStore.loadSlotBitmap(spec.slot, outerTargetPx)
                    } else {
                        null
                    }
                }
            }
        }
    }
    val hero = enteredHero ?: latestHero
    val irisOvalPath = remember { Path() }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .splashSkipInput {
                if (skipRequestedAtMs == null) skipRequestedAtMs = SystemClock.uptimeMillis()
            },
    ) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        if (widthPx <= 0f || heightPx <= 0f) return@BoxWithConstraints

        val landscape = maxWidth > maxHeight
        val layoutScale = (min(maxWidth, maxHeight) / 360.dp).coerceIn(0.52f, 1.12f)

        // ── 底层纸面 + 波点纹理 + 反向圆形虹膜挖空 ─────────────────────
        val paperBrush = remember(dark, density.density) {
            PaperGrain.brush(dark, density.density)
        }
        val dotBrush = remember(primary, density.density) {
            val dotStepPx = with(density) { 20.dp.toPx().roundToInt().coerceAtLeast(8) }
            val dotRadiusPx = with(density) { 1.65.dp.toPx() }
            val dotBitmap = makeDotTileBitmap(dotStepPx, dotRadiusPx, primary.copy(alpha = 0.14f))
            ShaderBrush(BitmapShader(dotBitmap, AndroidShader.TileMode.REPEAT, AndroidShader.TileMode.REPEAT))
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val cx = size.width * SplashIntroSpec.CenterXFraction
                    val cy = size.height * SplashIntroSpec.CenterYFraction
                    val maxRadius = hypot(
                        max(cx, size.width - cx),
                        max(cy, size.height - cy),
                    ) * 1.04f
                    val rimStroke = Stroke(width = 3.dp.toPx())

                    onDrawBehind {
                        val irisP = SplashIntroSpec.irisProgress(clockState)
                        if (irisP >= 1f) return@onDrawBehind

                        if (irisP <= 0f) {
                            drawRect(colors.pageBackground)
                            drawRect(paperBrush)
                            drawRect(dotBrush)
                        } else {
                            val radius = maxRadius * irisP
                            // 单圆 Difference 裁剪可走 Skia GPU 解析圆通道，避免 EvenOdd 全屏 SW Path Mask
                            irisOvalPath.rewind()
                            irisOvalPath.addOval(Rect(center = Offset(cx, cy), radius = radius))
                            clipPath(irisOvalPath, clipOp = ClipOp.Difference) {
                                drawRect(colors.pageBackground)
                                drawRect(paperBrush)
                                drawRect(dotBrush)
                            }
                            drawCircle(
                                color = primary.copy(alpha = (1f - irisP) * 0.72f),
                                radius = radius,
                                center = Offset(cx, cy),
                                style = rimStroke,
                            )
                        }
                    }
                },
        )

        // ── 外圈 6 枚圆章（有用户图用用户角色图，未配置则画手账蜡笔装饰徽记）───
        OuterMedallions.forEachIndexed { index, spec ->
            val medSize: Dp = (spec.baseSizeDp * layoutScale).dp
            val medSizePx = with(density) { medSize.toPx() }
            val nx = if (landscape) spec.landscapeX else spec.portraitX
            val ny = if (landscape) spec.landscapeY else spec.portraitY
            val cx = (widthPx * nx - medSizePx / 2f).roundToInt()
            val cy = (heightPx * ny - medSizePx / 2f).roundToInt()
            val medBg = if (dark) spec.bgDark else spec.bgLight
            val motifFill = if (dark) spec.motifFillDark else spec.motifFillLight
            val userBitmap = outerBitmaps.getOrNull(index)

            Box(
                modifier = Modifier
                    .offset { IntOffset(cx, cy) }
                    .size(medSize),
                contentAlignment = Alignment.Center,
            ) {
                // 固定半径虚线圆 + GPU graphicsLayer 缩放，避免每帧不同半径把 Skia SW Path Mask 缓存撑爆
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val v = SplashIntroSpec.outerMedallion(index, clockState)
                            scaleX = v.burstScale
                            scaleY = v.burstScale
                            alpha = if (v.burstAlpha > 0.01f) v.burstAlpha else 0f
                        }
                        .drawWithCache {
                            val burstStroke = Stroke(
                                width = 2.4.dp.toPx(),
                                cap = StrokeCap.Round,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())),
                            )
                            val radius = size.minDimension / 2f
                            onDrawBehind {
                                drawCircle(
                                    color = primary,
                                    radius = radius,
                                    style = burstStroke,
                                )
                            }
                        },
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val v = SplashIntroSpec.outerMedallion(index, clockState)
                            scaleX = v.scale
                            scaleY = v.scale
                            rotationZ = spec.tiltDeg
                            alpha = v.alpha
                        }
                        .hardShadow(CircleShape, offsetX = 3.5.dp, offsetY = 4.5.dp)
                        .background(medBg, CircleShape)
                        .crayonBorder(CircleShape, width = 2.5.dp, seed = 21 + index * 7)
                        .padding(if (userBitmap != null) 2.dp else medSize * 0.14f),
                    contentAlignment = Alignment.Center,
                ) {
                    if (userBitmap != null) {
                        Image(
                            bitmap = userBitmap,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            colorFilter = if (dark) DarkAvatarFilterSoft else null,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape),
                        )
                    } else {
                        SplashFallbackEmblem(
                            motif = spec.fallbackMotif,
                            fillColor = motifFill,
                            inkColor = colors.crayonLine,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                Text(
                    text = "✦",
                    color = primary,
                    fontSize = (15f * layoutScale).sp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 4.dp, y = (-6).dp)
                        .graphicsLayer {
                            val v = SplashIntroSpec.outerMedallion(index, clockState)
                            scaleX = v.sparkScale
                            scaleY = v.sparkScale
                            rotationZ = 12f
                            alpha = v.sparkAlpha
                        },
                )
            }
        }

        // ── 中心压轴主角圆章（有用户头像显示头像，未设显示温暖 Fu 手账星芒徽记）──
        val heroSize: Dp = (146f * layoutScale).dp
        val badgeExtraHeight: Dp = (20f * layoutScale).dp
        val heroSizePx = with(density) { heroSize.toPx() }
        val badgeExtraPx = with(density) { badgeExtraHeight.toPx() }
        val heroPivotY = (heroSizePx / 2f) / (heroSizePx + badgeExtraPx)
        val heroLeft = (widthPx * SplashIntroSpec.CenterXFraction - heroSizePx / 2f).roundToInt()
        val heroTop = (heightPx * SplashIntroSpec.CenterYFraction - heroSizePx / 2f).roundToInt()
        val outerRingPad = (4f * layoutScale).dp
        val innerMatPad = (5f * layoutScale).dp

        // 压轴爆发虚线环：固定半径 + GPU graphicsLayer 缩放
        Box(
            modifier = Modifier
                .offset { IntOffset(heroLeft, heroTop) }
                .size(heroSize)
                .graphicsLayer {
                    val hv = SplashIntroSpec.heroMedallion(clockState)
                    scaleX = hv.burstScale
                    scaleY = hv.burstScale
                    alpha = if (hv.burstAlpha > 0.01f) hv.burstAlpha else 0f
                }
                .drawWithCache {
                    val heroBurstStroke = Stroke(
                        width = 2.8.dp.toPx(),
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx())),
                    )
                    val radius = size.minDimension / 2f
                    onDrawBehind {
                        drawCircle(
                            color = primary,
                            radius = radius,
                            style = heroBurstStroke,
                        )
                    }
                },
        )

        // 压轴大圆主体 + 底部角色名字铭牌（以大圆圆心为锚点同步缩放与淡出）
        Box(
            modifier = Modifier
                .offset { IntOffset(heroLeft, heroTop) }
                .size(width = heroSize, height = heroSize + badgeExtraHeight)
                .graphicsLayer {
                    val hv = SplashIntroSpec.heroMedallion(clockState)
                    transformOrigin = TransformOrigin(0.5f, heroPivotY)
                    scaleX = hv.scale
                    scaleY = hv.scale
                    alpha = hv.alpha
                },
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(
                modifier = Modifier
                    .size(heroSize)
                    .hardShadow(CircleShape, offsetX = 4.5.dp, offsetY = 6.dp)
                    .background(primary, CircleShape)
                    .padding(outerRingPad)
                    .background(colors.card, CircleShape)
                    .padding(innerMatPad)
                    .background(assistantAvatarBackgroundColor(dark), CircleShape)
                    .crayonBorder(CircleShape, width = 2.5.dp, seed = 77),
                contentAlignment = Alignment.Center,
            ) {
                val heroBitmap = hero.avatar
                if (heroBitmap != null) {
                    Image(
                        bitmap = heroBitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        colorFilter = if (dark) DarkAvatarFilterSoft else null,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape),
                    )
                } else {
                    FuHeroEmblem(
                        primary = primary,
                        inkColor = colors.crayonLine,
                        layoutScale = layoutScale,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            if (hero.name.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .widthIn(max = (176f * layoutScale).dp)
                        .hardShadow(SketchShapes.Chip, offsetX = 2.dp, offsetY = 3.dp)
                        .background(primary, SketchShapes.Chip)
                        .crayonBorder(SketchShapes.Chip, color = colors.crayonLine, width = 1.8.dp, seed = 83)
                        .padding(horizontal = (14f * layoutScale).dp, vertical = (2.5f * layoutScale).dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = hero.name,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontSize = (14f * layoutScale).sp,
                            lineHeight = (16f * layoutScale).sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp,
                        ),
                        color = onBadge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** 未设置自定义头像时的压轴中心「Fu」手账星芒徽记（无动物/私人元素）。 */
@Composable
private fun FuHeroEmblem(
    primary: Color,
    inkColor: Color,
    layoutScale: Float,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val minDim = size.minDimension
            val center = Offset(size.width / 2f, size.height / 2f)
            // 柔和内圈虚线
            drawCircle(
                color = primary.copy(alpha = 0.35f),
                radius = minDim * 0.42f,
                center = center,
                style = Stroke(
                    width = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.5.dp.toPx())),
                ),
            )
            // 右上主星芒
            drawCrayonStar(
                center = Offset(size.width * 0.74f, size.height * 0.27f),
                radius = minDim * 0.115f,
                fillColor = primary,
                strokeColor = inkColor,
                strokeWidth = 1.8.dp.toPx(),
            )
            // 左下小星芒
            drawCrayonStar(
                center = Offset(size.width * 0.25f, size.height * 0.70f),
                radius = minDim * 0.075f,
                fillColor = primary.copy(alpha = 0.75f),
                strokeColor = inkColor.copy(alpha = 0.85f),
                strokeWidth = 1.4.dp.toPx(),
            )
            // 左上暖点
            drawCircle(
                color = primary.copy(alpha = 0.50f),
                radius = minDim * 0.03f,
                center = Offset(size.width * 0.28f, size.height * 0.30f),
            )
        }
        Text(
            text = "Fu",
            style = MaterialTheme.typography.displaySmall.copy(
                fontSize = (42f * layoutScale).sp,
                lineHeight = (44f * layoutScale).sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
            ),
            color = inkColor,
            maxLines = 1,
        )
    }
}

/** 未配置开屏槽位时绘制的手账蜡笔矢量装饰徽记（星芒 / 新月 / 小花 / 云朵 / 爱心 / 音符）。 */
@Composable
private fun SplashFallbackEmblem(
    motif: SplashFallbackMotif,
    fillColor: Color,
    inkColor: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val strokeW = (size.minDimension * 0.055f).coerceIn(1.8.dp.toPx(), 3.2.dp.toPx())
        val stroke = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.minDimension * 0.36f

        when (motif) {
            SplashFallbackMotif.SPARKLE -> {
                drawCrayonStar(
                    center = Offset(cx, cy),
                    radius = r,
                    fillColor = fillColor,
                    strokeColor = inkColor,
                    strokeWidth = strokeW,
                )
                drawCircle(
                    color = inkColor.copy(alpha = 0.7f),
                    radius = strokeW * 0.75f,
                    center = Offset(cx + r * 0.78f, cy - r * 0.65f),
                )
                drawCircle(
                    color = fillColor,
                    radius = strokeW * 0.9f,
                    center = Offset(cx - r * 0.76f, cy + r * 0.62f),
                )
            }

            SplashFallbackMotif.CRESCENT -> {
                val path = Path().apply {
                    moveTo(cx + r * 0.25f, cy - r * 0.92f)
                    cubicTo(
                        cx - r * 1.05f, cy - r * 0.78f,
                        cx - r * 1.02f, cy + r * 0.88f,
                        cx + r * 0.42f, cy + r * 0.90f,
                    )
                    cubicTo(
                        cx - r * 0.24f, cy + r * 0.52f,
                        cx - r * 0.26f, cy - r * 0.52f,
                        cx + r * 0.25f, cy - r * 0.92f,
                    )
                    close()
                }
                drawPath(path, fillColor)
                drawPath(path, inkColor, style = stroke)
                drawCrayonStar(
                    center = Offset(cx + r * 0.54f, cy - r * 0.20f),
                    radius = r * 0.28f,
                    fillColor = fillColor,
                    strokeColor = inkColor,
                    strokeWidth = strokeW * 0.75f,
                )
            }

            SplashFallbackMotif.FLOWER -> {
                val petalDist = r * 0.46f
                val petalR = r * 0.36f
                for (i in 0 until 5) {
                    val angle = (-90.0 + i * 72.0) * PI / 180.0
                    val px = cx + (cos(angle) * petalDist).toFloat()
                    val py = cy + (sin(angle) * petalDist).toFloat()
                    drawCircle(color = fillColor, radius = petalR, center = Offset(px, py))
                    drawCircle(color = inkColor, radius = petalR, center = Offset(px, py), style = stroke)
                }
                drawCircle(color = Color(0xFFFBE5A2), radius = r * 0.32f, center = Offset(cx, cy))
                drawCircle(color = inkColor, radius = r * 0.32f, center = Offset(cx, cy), style = stroke)
            }

            SplashFallbackMotif.CLOUD -> {
                val path = Path().apply {
                    moveTo(cx - r * 0.78f, cy + r * 0.46f)
                    lineTo(cx + r * 0.76f, cy + r * 0.46f)
                    cubicTo(
                        cx + r * 1.15f, cy + r * 0.46f,
                        cx + r * 1.15f, cy - r * 0.18f,
                        cx + r * 0.64f, cy - r * 0.22f,
                    )
                    cubicTo(
                        cx + r * 0.56f, cy - r * 0.86f,
                        cx - r * 0.26f, cy - r * 0.90f,
                        cx - r * 0.42f, cy - r * 0.34f,
                    )
                    cubicTo(
                        cx - r * 1.04f, cy - r * 0.36f,
                        cx - r * 1.16f, cy + r * 0.46f,
                        cx - r * 0.78f, cy + r * 0.46f,
                    )
                    close()
                }
                drawPath(path, fillColor)
                drawPath(path, inkColor, style = stroke)
            }

            SplashFallbackMotif.HEART -> {
                val path = Path().apply {
                    moveTo(cx, cy + r * 0.82f)
                    cubicTo(
                        cx - r * 1.18f, cy + r * 0.12f,
                        cx - r * 1.02f, cy - r * 0.92f,
                        cx, cy - r * 0.30f,
                    )
                    cubicTo(
                        cx + r * 1.02f, cy - r * 0.92f,
                        cx + r * 1.18f, cy + r * 0.12f,
                        cx, cy + r * 0.82f,
                    )
                    close()
                }
                drawPath(path, fillColor)
                drawPath(path, inkColor, style = stroke)
            }

            SplashFallbackMotif.NOTE -> {
                val leftHead = Offset(cx - r * 0.42f, cy + r * 0.52f)
                val rightHead = Offset(cx + r * 0.44f, cy + r * 0.34f)
                val headSize = Size(r * 0.52f, r * 0.40f)
                // 连接双八分音符的符干与顶梁
                val stemPath = Path().apply {
                    moveTo(leftHead.x + headSize.width * 0.40f, leftHead.y)
                    lineTo(leftHead.x + headSize.width * 0.40f, cy - r * 0.58f)
                    lineTo(rightHead.x + headSize.width * 0.40f, cy - r * 0.76f)
                    lineTo(rightHead.x + headSize.width * 0.40f, rightHead.y)
                }
                drawPath(stemPath, inkColor, style = stroke)
                listOf(leftHead, rightHead).forEach { head ->
                    val topLeft = Offset(head.x - headSize.width / 2f, head.y - headSize.height / 2f)
                    drawOval(color = fillColor, topLeft = topLeft, size = headSize)
                    drawOval(color = inkColor, topLeft = topLeft, size = headSize, style = stroke)
                }
            }
        }
    }
}

private fun DrawScope.drawCrayonStar(
    center: Offset,
    radius: Float,
    fillColor: Color,
    strokeColor: Color,
    strokeWidth: Float,
) {
    val inner = radius * 0.30f
    val path = Path().apply {
        moveTo(center.x, center.y - radius)
        quadraticTo(center.x + inner * 0.35f, center.y - inner * 0.35f, center.x + radius, center.y)
        quadraticTo(center.x + inner * 0.35f, center.y + inner * 0.35f, center.x, center.y + radius)
        quadraticTo(center.x - inner * 0.35f, center.y + inner * 0.35f, center.x - radius, center.y)
        quadraticTo(center.x - inner * 0.35f, center.y - inner * 0.35f, center.x, center.y - radius)
        close()
    }
    drawPath(path, fillColor)
    drawPath(
        path = path,
        color = strokeColor,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

private fun makeDotTileBitmap(stepPx: Int, radiusPx: Float, color: Color): Bitmap {
    val bmp = Bitmap.createBitmap(stepPx, stepPx, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bmp)
    val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        this.color = color.toArgb()
        style = AndroidPaint.Style.FILL
    }
    val center = stepPx / 2f
    canvas.drawCircle(center, center, radiusPx, paint)
    return bmp
}
