package com.simplechat.app.zine

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalContext
import com.simplechat.app.App
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.io.File
import java.util.LinkedHashMap
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 周报徽章 5 个可定制槽位：1 枚满勤主徽章 + 4 枚四季手账徽章。
 */
enum class ZineBadgeSlot(val season: ZineSeasonAnimal?) {
    ATTENDANCE(null),
    SPRING(ZineSeasonAnimal.DOG),
    SUMMER(ZineSeasonAnimal.TIGER),
    AUTUMN(ZineSeasonAnimal.BEAR),
    WINTER(ZineSeasonAnimal.WOLF);

    companion object {
        fun fromAnimal(animal: ZineSeasonAnimal): ZineBadgeSlot = when (animal) {
            ZineSeasonAnimal.DOG -> SPRING
            ZineSeasonAnimal.TIGER -> SUMMER
            ZineSeasonAnimal.BEAR -> AUTUMN
            ZineSeasonAnimal.WOLF -> WINTER
        }
    }
}

/** 无自定义贴纸时周报语音与封底使用的手账中性矢量装饰徽记类型。 */
enum class ZineEmblemKind {
    VOICE,
    QUOTE,
    LETTER,
}

/**
 * 周报徽章制作画风提示词工具（单色暖棕炭色 #4A3C35 粗颗粒蜡笔/橡胶手账印章风格）。
 */
object ZineBadgePrompts {
    const val DEFAULT_STYLE_PROMPT: String =
        "Monochrome dark warm-brown (#4A3C35) coarse-grain crayon and hand-carved rubber ink stamp texture " +
            "with subtle paper grain speckling, bold clean centered silhouette icon, pure white background, " +
            "no text, no letters, no numbers, no frame clutter, high contrast suitable for journal stamping."

    fun slotMotifPrompt(slot: ZineBadgeSlot): String = when (slot) {
        ZineBadgeSlot.ATTENDANCE ->
            "Motif: a centered five-pointed journal honor star seal with delicate small sparkle accents, bold clean silhouette."
        ZineBadgeSlot.SPRING ->
            "Motif: a tender spring botanical sprout with two rounded leaves and a small five-petal blossom silhouette."
        ZineBadgeSlot.SUMMER ->
            "Motif: a cheerful radiant hand-drawn summer sun with alternating long and short tapered rays."
        ZineBadgeSlot.AUTUMN ->
            "Motif: a crisp stylized five-lobed autumn maple leaf with clear central veins and gently curved stem."
        ZineBadgeSlot.WINTER ->
            "Motif: a crisp six-pointed crystalline winter snowflake star with clean symmetrical geometric tips."
    }

    fun buildGenerationPrompt(
        baseStylePrompt: String,
        slot: ZineBadgeSlot,
        hasReference: Boolean,
    ): String {
        val style = baseStylePrompt.trim().ifBlank { DEFAULT_STYLE_PROMPT }
        val parts = mutableListOf(style)
        if (hasReference) {
            parts += "Reinterpret the key subject or emblem from the provided reference image as a simplified, iconic rubber-stamp silhouette matching this exact monochrome dark warm-brown (#4A3C35) crayon ink stamp style."
        } else {
            parts += slotMotifPrompt(slot)
        }
        parts += "Centered 1:1 square icon with clean generous pure white margins around the stamp silhouette, zero text, zero watermarks."
        return parts.joinToString(" ")
    }
}

/**
 * 四季蜡笔手账矢量印章占位符、自定义徽章与满勤圆章渲染器。
 *
 * 未上传/未绘制自定义徽章时，自动渲染纯矢量手绘蜡笔手账印章占位符；
 * 用户为任一槽位配置自定义图后，立刻优先渲染对应徽章图片。
 */
object ZineStamps {

    private const val STAMP_CACHE_LIMIT = 16
    private val stampCacheLock = Any()
    private val stampImageCache = object : LinkedHashMap<String, ImageBitmap>(STAMP_CACHE_LIMIT, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean =
            size > STAMP_CACHE_LIMIT
    }

    private val MIX_ORDER = listOf(
        ZineSeasonAnimal.DOG,
        ZineSeasonAnimal.TIGER,
        ZineSeasonAnimal.BEAR,
        ZineSeasonAnimal.WOLF,
    )

    private val DAY_TILTS = floatArrayOf(-7f, 4f, -4f, 6f, -5f, 5f, -3f)

    fun dayTilt(dayIndex: Int): Float = DAY_TILTS[Math.floorMod(dayIndex, DAY_TILTS.size)]

    fun pickAnimal(
        mode: ZineStampMode,
        seasonAnimal: ZineSeasonAnimal,
        dayIndex: Int,
        seasonOverride: ZineSeasonAnimal? = null,
    ): ZineSeasonAnimal {
        val base = seasonOverride ?: seasonAnimal
        return if (mode == ZineStampMode.MIX) {
            MIX_ORDER[Math.floorMod(dayIndex + base.ordinal, MIX_ORDER.size)]
        } else {
            base
        }
    }

    fun isBrightTone(tone: ZineStampTone, isDark: Boolean): Boolean = when (tone) {
        ZineStampTone.BRIGHT -> true
        ZineStampTone.VINTAGE -> false
        ZineStampTone.AUTO -> isDark
    }

    fun ringColor(animal: ZineSeasonAnimal, isDark: Boolean): Color = when (animal) {
        ZineSeasonAnimal.DOG -> if (isDark) Color(0xFF8EC28E) else Color(0xFF4F8750)
        ZineSeasonAnimal.TIGER -> if (isDark) Color(0xFFF0A26D) else Color(0xFFC85D2C)
        ZineSeasonAnimal.BEAR -> if (isDark) Color(0xFFD9AE7E) else Color(0xFF8C5A34)
        ZineSeasonAnimal.WOLF -> if (isDark) Color(0xFF8AB9DB) else Color(0xFF3E6F96)
    }

    fun stampInkColor(slot: ZineBadgeSlot, bright: Boolean): Int = when (slot) {
        ZineBadgeSlot.SPRING -> if (bright) 0xFF8EC28E.toInt() else 0xFF4F8750.toInt()
        ZineBadgeSlot.SUMMER -> if (bright) 0xFFF0A26D.toInt() else 0xFFC85D2C.toInt()
        ZineBadgeSlot.AUTUMN -> if (bright) 0xFFD9AE7E.toInt() else 0xFF8C5A34.toInt()
        ZineBadgeSlot.WINTER -> if (bright) 0xFF8AB9DB.toInt() else 0xFF3E6F96.toInt()
        ZineBadgeSlot.ATTENDANCE -> if (bright) 0xFFE6D1BF.toInt() else 0xFF4A3C35.toInt()
    }

    /** 为离屏导出（如长图渲染）独立解码本地自定义徽章位图；调用方负责在绘制后 recycle。 */
    fun decodeFileBitmap(file: File?): Bitmap? = file?.let { decodeSampledFile(it, maxEdge = 384) }

    internal fun getCachedStampImage(key: String): ImageBitmap? = synchronized(stampCacheLock) {
        stampImageCache[key]
    }

    internal fun putCachedStampImage(key: String, image: ImageBitmap) = synchronized(stampCacheLock) {
        stampImageCache[key] = image
    }

    /** 释放 UI 层自定义徽章缩略图缓存（由 `clearZineImageCache()` 与徽章变更时同步调用）。 */
    fun clearStampCache() {
        synchronized(stampCacheLock) {
            stampImageCache.clear()
        }
    }

    /**
     * 在 Android Canvas 上绘制精致的手账蜡笔/橡胶印章矢量占位符：
     * - 手绘感微抖双圈 + 内虚线外框
     * - 柔和橡胶印泥颗粒飞白
     * - 5 种清晰几何徽记：春日花芽 / 夏日晴阳 / 秋日枫叶 / 冬日星雪 / 满勤五角星印
     */
    fun drawPlaceholderStampOnCanvas(
        canvas: AndroidCanvas,
        slot: ZineBadgeSlot,
        cx: Float,
        cy: Float,
        radius: Float,
        bright: Boolean,
        rotDeg: Float = -5f,
        milestone: Boolean = false,
        goldColor: Int = 0xFFD9942A.toInt(),
        colorOverride: Int? = null,
        drawOuterRings: Boolean = true,
    ) {
        if (radius <= 0f) return
        val ink = colorOverride ?: stampInkColor(slot, bright)
        val seed = slot.ordinal * 31 + 17

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(rotDeg)

        if (milestone) {
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (radius * 0.12f).coerceAtLeast(1.8f)
                color = goldColor
            }
            canvas.drawCircle(0f, 0f, radius * 1.05f, haloPaint)
        }

        if (drawOuterRings) {
            // Soft tinted ink-pad ground wash
            val padPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = withAlpha(ink, if (bright) 34 else 24)
            }
            canvas.drawCircle(0f, 0f, radius * 0.93f, padPaint)

            // Hand-jittered outer crayon ring
            val outerStroke = (radius * 0.082f).coerceIn(1.3f, 3.6f)
            val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = ink
                strokeWidth = outerStroke
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            canvas.drawPath(buildJitteredCirclePath(radius * 0.91f, seed), outerPaint)

            // Inner dashed hand-stamp guide ring
            val innerStroke = (radius * 0.042f).coerceIn(0.9f, 2.0f)
            val dashOn = (radius * 0.13f).coerceAtLeast(2.4f)
            val dashOff = (radius * 0.10f).coerceAtLeast(2.0f)
            val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = withAlpha(ink, 175)
                strokeWidth = innerStroke
                strokeCap = Paint.Cap.ROUND
                pathEffect = DashPathEffect(floatArrayOf(dashOn, dashOff), 0f)
            }
            canvas.drawCircle(0f, 0f, radius * 0.74f, innerPaint)

            // Subtle deterministic crayon grain speckles around the rim
            if (radius >= 14f) {
                val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = withAlpha(ink, 115)
                }
                val speckR = (radius * 0.028f).coerceIn(0.6f, 1.5f)
                val dotCount = 12
                for (i in 0 until dotCount) {
                    val angle = (2.0 * PI * i / dotCount) + (seed % 7) * 0.17
                    val radial = radius * (0.80f + ((i * 19 + seed) % 5) * 0.014f)
                    canvas.drawCircle(
                        (cos(angle) * radial).toFloat(),
                        (sin(angle) * radial).toFloat(),
                        speckR,
                        grainPaint,
                    )
                }
            }
        }

        val iconR = if (drawOuterRings) radius * 0.50f else radius * 0.84f
        when (slot) {
            ZineBadgeSlot.SPRING -> drawSpringBloomEmblem(canvas, iconR, ink)
            ZineBadgeSlot.SUMMER -> drawSummerSunEmblem(canvas, iconR, ink)
            ZineBadgeSlot.AUTUMN -> drawAutumnMapleEmblem(canvas, iconR, ink)
            ZineBadgeSlot.WINTER -> drawWinterSnowEmblem(canvas, iconR, ink)
            ZineBadgeSlot.ATTENDANCE -> drawAttendanceStarEmblem(canvas, iconR, ink)
        }

        canvas.restore()
    }

    /**
     * Android Canvas 绘制单个日期印章（优先用户自定义图片，未设置时自动回落至四季手账蜡笔矢量占位符）。
     */
    fun drawCutoutStampOnCanvas(
        canvas: AndroidCanvas,
        bitmap: Bitmap?,
        cx: Float,
        cy: Float,
        radius: Float,
        rotDeg: Float = -5f,
        milestone: Boolean = false,
        goldColor: Int = 0xFFD9942A.toInt(),
        fallbackAnimal: ZineSeasonAnimal = ZineSeasonAnimal.WOLF,
        bright: Boolean = false,
    ) {
        if (bitmap == null) {
            drawPlaceholderStampOnCanvas(
                canvas = canvas,
                slot = ZineBadgeSlot.fromAnimal(fallbackAnimal),
                cx = cx,
                cy = cy,
                radius = radius,
                bright = bright,
                rotDeg = rotDeg,
                milestone = milestone,
                goldColor = goldColor,
                drawOuterRings = true,
            )
            return
        }
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(rotDeg)
        if (milestone) {
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (radius * 0.12f).coerceAtLeast(1.8f)
                color = goldColor
            }
            canvas.drawCircle(0f, 0f, radius * 1.06f, haloPaint)
        }
        val clipR = radius * 0.93f
        canvas.save()
        val clipPath = AndroidPath().apply { addCircle(0f, 0f, clipR, AndroidPath.Direction.CW) }
        canvas.clipPath(clipPath)
        val dst = RectF(-clipR, -clipR, clipR, clipR)
        canvas.drawBitmap(bitmap, null, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        canvas.restore()

        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = withAlpha(stampInkColor(ZineBadgeSlot.fromAnimal(fallbackAnimal), bright), 150)
            strokeWidth = (radius * 0.055f).coerceIn(1.1f, 2.4f)
        }
        canvas.drawCircle(0f, 0f, clipR, ringPaint)
        canvas.restore()
    }

    /** Android Canvas 绘制满勤/时间胶囊双圈弧形文字圆章（支持自定义图或手账矢量徽记占位符）。 */
    fun drawAttendanceStampOnCanvas(
        canvas: AndroidCanvas,
        centerBitmap: Bitmap?,
        isCustomImage: Boolean,
        cx: Float,
        cy: Float,
        radius: Float,
        ringColor: Int,
        topText: String,
        bottomText: String,
        rotDeg: Float = -6f,
        typeface: Typeface = Typeface.SERIF,
        fallbackSlot: ZineBadgeSlot = ZineBadgeSlot.ATTENDANCE,
    ) {
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(rotDeg)

        val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = ringColor
            strokeWidth = (radius * 0.048f).coerceAtLeast(1.8f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(buildJitteredCirclePath(radius * 0.96f, seed = 41), outerPaint)

        val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = withAlpha(ringColor, 180)
            strokeWidth = (radius * 0.026f).coerceAtLeast(1.1f)
            pathEffect = DashPathEffect(floatArrayOf(radius * 0.10f, radius * 0.08f), 0f)
        }
        canvas.drawCircle(0f, 0f, radius * 0.67f, innerPaint)

        // 顶部与底部弧形文字
        val textRadius = radius * 0.80f
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ringColor
            textSize = (radius * 0.195f).coerceAtLeast(9.5f)
            this.typeface = Typeface.create(typeface, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.07f
        }
        drawCurvedText(canvas, topText, textRadius, startDeg = -158f, sweepDeg = 136f, paint = textPaint, bottom = false)
        drawCurvedText(canvas, bottomText, textRadius * 1.07f, startDeg = 152f, sweepDeg = -124f, paint = textPaint, bottom = true)

        // 中央自定义徽章图 / 矢量手账星印或季节占位符
        if (centerBitmap != null) {
            val imgR = radius * 0.56f
            val dst = RectF(-imgR, -imgR, imgR, imgR)
            if (isCustomImage) {
                canvas.save()
                val clipPath = AndroidPath().apply { addCircle(0f, 0f, imgR, AndroidPath.Direction.CW) }
                canvas.clipPath(clipPath)
                canvas.drawBitmap(centerBitmap, null, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                canvas.restore()
            } else {
                canvas.drawBitmap(centerBitmap, null, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            }
        } else {
            drawPlaceholderStampOnCanvas(
                canvas = canvas,
                slot = fallbackSlot,
                cx = 0f,
                cy = 0f,
                radius = radius * 0.56f,
                bright = false,
                rotDeg = 0f,
                colorOverride = ringColor,
                drawOuterRings = false,
            )
        }
        canvas.restore()
    }

    /**
     * 在 Android Canvas 上绘制清爽中性的手账星标/引号小徽记（当用户尚未添加自定义贴纸时用于周报信件与语音卡片）。
     */
    fun drawJournalEmblemOnCanvas(
        canvas: AndroidCanvas,
        kind: ZineEmblemKind,
        cx: Float,
        cy: Float,
        radius: Float,
        accentColor: Int,
        surfaceTint: Int,
    ) {
        if (radius <= 0f) return
        canvas.save()
        canvas.translate(cx, cy)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = surfaceTint
        }
        canvas.drawCircle(0f, 0f, radius * 0.94f, bgPaint)

        val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = withAlpha(accentColor, 185)
            strokeWidth = (radius * 0.07f).coerceIn(1.3f, 2.6f)
            strokeCap = Paint.Cap.ROUND
            pathEffect = DashPathEffect(floatArrayOf(radius * 0.22f, radius * 0.14f), 0f)
        }
        canvas.drawCircle(0f, 0f, radius * 0.88f, dashPaint)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = accentColor
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = accentColor
            strokeWidth = (radius * 0.095f).coerceIn(1.5f, 3.4f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        when (kind) {
            ZineEmblemKind.VOICE -> {
                // Hand-drawn sound wave bars + small corner sparkle
                val offsets = floatArrayOf(-0.36f, -0.18f, 0f, 0.18f, 0.36f)
                val heights = floatArrayOf(0.22f, 0.42f, 0.56f, 0.38f, 0.20f)
                for (i in offsets.indices) {
                    val x = radius * offsets[i]
                    val halfH = radius * heights[i] * 0.55f
                    canvas.drawLine(x, -halfH, x, halfH, strokePaint)
                }
                drawFourPointSparkle(canvas, radius * 0.42f, -radius * 0.42f, radius * 0.16f, fillPaint)
            }
            ZineEmblemKind.QUOTE -> {
                // Warm editorial double quotation mark + tiny star accent
                val qR = radius * 0.15f
                val leftX = -radius * 0.20f
                val rightX = radius * 0.18f
                val topY = -radius * 0.08f
                for (qx in floatArrayOf(leftX, rightX)) {
                    canvas.drawCircle(qx, topY, qR, fillPaint)
                    val tail = AndroidPath().apply {
                        moveTo(qx + qR * 0.65f, topY)
                        quadTo(qx + qR * 0.7f, topY + qR * 2.1f, qx - qR * 0.6f, topY + qR * 2.25f)
                    }
                    canvas.drawPath(tail, strokePaint)
                }
                drawFourPointSparkle(canvas, radius * 0.44f, -radius * 0.42f, radius * 0.15f, fillPaint)
            }
            ZineEmblemKind.LETTER -> {
                // Four-point journal star + subtle crescent dots for weekly letter seal
                drawFourPointSparkle(canvas, 0f, 0f, radius * 0.46f, fillPaint)
                drawFourPointSparkle(canvas, radius * 0.42f, -radius * 0.36f, radius * 0.16f, fillPaint)
                canvas.drawCircle(-radius * 0.38f, radius * 0.34f, radius * 0.075f, fillPaint)
                canvas.drawCircle(-radius * 0.22f, -radius * 0.42f, radius * 0.055f, fillPaint)
            }
        }
        canvas.restore()
    }

    // ── 5 种手账蜡笔矢量徽记路径实现 ────────────────────────────

    /** 春日花芽：柔和弯曲枝梗 + 两片圆润嫩叶 + 顶部五瓣花朵。 */
    private fun drawSpringBloomEmblem(canvas: AndroidCanvas, r: Float, ink: Int) {
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = ink
            strokeWidth = (r * 0.14f).coerceIn(1.2f, 3.4f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = ink
        }
        // Gently curved stem
        val stem = AndroidPath().apply {
            moveTo(0f, r * 0.86f)
            quadTo(-r * 0.08f, r * 0.32f, 0f, -r * 0.10f)
        }
        canvas.drawPath(stem, stroke)

        // Left & right tender sprout leaves
        val leftLeaf = AndroidPath().apply {
            moveTo(-r * 0.02f, r * 0.56f)
            quadTo(-r * 0.72f, r * 0.52f, -r * 0.68f, r * 0.08f)
            quadTo(-r * 0.24f, r * 0.10f, -r * 0.02f, r * 0.56f)
            close()
        }
        val rightLeaf = AndroidPath().apply {
            moveTo(r * 0.02f, r * 0.48f)
            quadTo(r * 0.72f, r * 0.44f, r * 0.68f, 0f)
            quadTo(r * 0.24f, r * 0.02f, r * 0.02f, r * 0.48f)
            close()
        }
        canvas.drawPath(leftLeaf, fill)
        canvas.drawPath(rightLeaf, fill)

        // Five-petal blossom crown
        val flowerCy = -r * 0.36f
        val petalDist = r * 0.27f
        val petalR = r * 0.19f
        for (i in 0 until 5) {
            val a = -PI / 2.0 + i * (2.0 * PI / 5.0)
            canvas.drawCircle(
                (cos(a) * petalDist).toFloat(),
                flowerCy + (sin(a) * petalDist).toFloat(),
                petalR,
                fill,
            )
        }
        val centerCut = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = withAlpha(0xFFFFFFFF.toInt(), 185)
        }
        canvas.drawCircle(0f, flowerCy, r * 0.11f, centerCut)
    }

    /** 夏日晴阳：手绘双环太阳核 + 8 道长短交替光芒。 */
    private fun drawSummerSunEmblem(canvas: AndroidCanvas, r: Float, ink: Int) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = ink
        }
        val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = ink
            strokeWidth = (r * 0.155f).coerceIn(1.3f, 3.8f)
            strokeCap = Paint.Cap.ROUND
        }
        // Central sun disc with crisp cutout ring
        canvas.drawCircle(0f, 0f, r * 0.43f, fill)
        val innerRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = withAlpha(0xFFFFFFFF.toInt(), 165)
            strokeWidth = (r * 0.075f).coerceIn(0.8f, 2.0f)
        }
        canvas.drawCircle(0f, 0f, r * 0.26f, innerRing)

        // 8 alternating long and short rays
        for (i in 0 until 8) {
            val angle = i * (PI / 4.0)
            val startR = r * 0.58f
            val endR = if (i % 2 == 0) r * 0.94f else r * 0.78f
            canvas.drawLine(
                (cos(angle) * startR).toFloat(),
                (sin(angle) * startR).toFloat(),
                (cos(angle) * endR).toFloat(),
                (sin(angle) * endR).toFloat(),
                rayPaint,
            )
        }
    }

    /** 秋日枫叶：经典五裂枫叶剪影 + 清晰中脉与微弯叶柄。 */
    private fun drawAutumnMapleEmblem(canvas: AndroidCanvas, r: Float, ink: Int) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = ink
        }
        val leaf = AndroidPath().apply {
            moveTo(0f, -r * 0.92f)            // top center tip
            lineTo(r * 0.19f, -r * 0.36f)
            lineTo(r * 0.72f, -r * 0.50f)     // upper right lobe
            lineTo(r * 0.48f, -r * 0.06f)
            lineTo(r * 0.86f, r * 0.18f)      // lower right lobe
            lineTo(r * 0.34f, r * 0.36f)
            lineTo(r * 0.40f, r * 0.56f)
            lineTo(0f, r * 0.46f)             // base center
            lineTo(-r * 0.40f, r * 0.56f)
            lineTo(-r * 0.34f, r * 0.36f)
            lineTo(-r * 0.86f, r * 0.18f)     // lower left lobe
            lineTo(-r * 0.48f, -r * 0.06f)
            lineTo(-r * 0.72f, -r * 0.50f)    // upper left lobe
            lineTo(-r * 0.19f, -r * 0.36f)
            close()
        }
        canvas.drawPath(leaf, fill)

        // Curved maple stem
        val stemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = ink
            strokeWidth = (r * 0.13f).coerceIn(1.2f, 3.2f)
            strokeCap = Paint.Cap.ROUND
        }
        val stem = AndroidPath().apply {
            moveTo(0f, r * 0.42f)
            quadTo(r * 0.06f, r * 0.70f, -r * 0.12f, r * 0.92f)
        }
        canvas.drawPath(stem, stemPaint)

        // Delicate bright interior veins
        val veinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = withAlpha(0xFFFFFFFF.toInt(), 160)
            strokeWidth = (r * 0.065f).coerceIn(0.8f, 1.8f)
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(0f, r * 0.34f, 0f, -r * 0.48f, veinPaint)
        canvas.drawLine(0f, r * 0.14f, r * 0.38f, -r * 0.16f, veinPaint)
        canvas.drawLine(0f, r * 0.14f, -r * 0.38f, -r * 0.16f, veinPaint)
    }

    /** 冬日星雪：六角雪花晶体 + 细折枝 + 中心菱星。 */
    private fun drawWinterSnowEmblem(canvas: AndroidCanvas, r: Float, ink: Int) {
        val branchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = ink
            strokeWidth = (r * 0.135f).coerceIn(1.2f, 3.3f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val twigPaint = Paint(branchPaint).apply {
            strokeWidth = (r * 0.105f).coerceIn(1.0f, 2.5f)
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = ink
        }

        for (i in 0 until 6) {
            val angle = -PI / 2.0 + i * (PI / 3.0)
            val cosA = cos(angle).toFloat()
            val sinA = sin(angle).toFloat()
            // Main arm
            canvas.drawLine(0f, 0f, cosA * r * 0.92f, sinA * r * 0.92f, branchPaint)
            // Twin crystalline chevron twigs
            val anchor = r * 0.56f
            val twigLen = r * 0.28f
            for (dir in intArrayOf(-1, 1)) {
                val twigAngle = angle + dir * (PI / 4.2)
                canvas.drawLine(
                    cosA * anchor,
                    sinA * anchor,
                    cosA * anchor + cos(twigAngle).toFloat() * twigLen,
                    sinA * anchor + sin(twigAngle).toFloat() * twigLen,
                    twigPaint,
                )
            }
        }
        // Center crystal hexagon dot
        canvas.drawCircle(0f, 0f, r * 0.21f, fill)
        val centerCut = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = withAlpha(0xFFFFFFFF.toInt(), 180)
        }
        canvas.drawCircle(0f, 0f, r * 0.09f, centerCut)
    }

    /** 满勤主徽章占位符：厚实手账五角星印 + 细星芒与微颗粒点缀。 */
    private fun drawAttendanceStarEmblem(canvas: AndroidCanvas, r: Float, ink: Int) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = ink
        }
        val starPath = AndroidPath()
        val outerR = r * 0.88f
        val innerR = r * 0.39f
        for (i in 0 until 10) {
            val angle = -PI / 2.0 + i * (PI / 5.0)
            val rad = if (i % 2 == 0) outerR else innerR
            val x = (cos(angle) * rad).toFloat()
            val y = (sin(angle) * rad).toFloat()
            if (i == 0) starPath.moveTo(x, y) else starPath.lineTo(x, y)
        }
        starPath.close()
        canvas.drawPath(starPath, fill)

        // Hand-stamp inner sparkle highlight
        val gleam = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = withAlpha(0xFFFFFFFF.toInt(), 170)
        }
        drawFourPointSparkle(canvas, 0f, 0f, r * 0.22f, gleam)

        // Four subtle twinkle accent dots in the star valleys
        val dotR = (r * 0.068f).coerceIn(0.8f, 2.2f)
        for (i in 0 until 5) {
            val angle = -PI / 2.0 + PI / 5.0 + i * (2.0 * PI / 5.0)
            canvas.drawCircle(
                (cos(angle) * r * 0.78f).toFloat(),
                (sin(angle) * r * 0.78f).toFloat(),
                dotR,
                fill,
            )
        }
    }

    private fun drawFourPointSparkle(canvas: AndroidCanvas, cx: Float, cy: Float, r: Float, paint: Paint) {
        val p = AndroidPath().apply {
            moveTo(cx, cy - r)
            quadTo(cx + r * 0.16f, cy - r * 0.16f, cx + r, cy)
            quadTo(cx + r * 0.16f, cy + r * 0.16f, cx, cy + r)
            quadTo(cx - r * 0.16f, cy + r * 0.16f, cx - r, cy)
            quadTo(cx - r * 0.16f, cy - r * 0.16f, cx, cy - r)
            close()
        }
        canvas.drawPath(p, paint)
    }

    private fun buildJitteredCirclePath(radius: Float, seed: Int): AndroidPath {
        val path = AndroidPath()
        val steps = 40
        for (i in 0..steps) {
            val t = 2.0 * PI * i / steps
            val wobble = 1.0 +
                sin(t * 5.0 + seed * 1.3) * 0.022 +
                cos(t * 9.0 - seed * 0.7) * 0.012
            val x = (cos(t) * radius * wobble).toFloat()
            val y = (sin(t) * radius * wobble).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return path
    }

    private fun withAlpha(argb: Int, alpha: Int): Int =
        AndroidColor.argb(
            alpha.coerceIn(0, 255),
            AndroidColor.red(argb),
            AndroidColor.green(argb),
            AndroidColor.blue(argb),
        )

    private fun drawCurvedText(
        canvas: AndroidCanvas,
        text: String,
        radius: Float,
        startDeg: Float,
        sweepDeg: Float,
        paint: Paint,
        bottom: Boolean,
    ) {
        if (text.isBlank()) return
        val rect = RectF(-radius, -radius, radius, radius)
        val path = AndroidPath().apply {
            addArc(rect, startDeg, sweepDeg)
        }
        val vOffset = if (bottom) paint.textSize * 0.18f else paint.textSize * 0.34f
        canvas.drawTextOnPath(text, path, 0f, vOffset, paint)
    }
}

@Composable
internal fun rememberCustomStampImage(file: File?): ImageBitmap? {
    val validFile = file?.takeIf { it.isFile }
    val key = validFile?.let { "${it.path}@${it.lastModified()}" }
    val cached = remember(key) { key?.let { ZineStamps.getCachedStampImage(it) } }
    var image by remember(key) { mutableStateOf(cached) }
    LaunchedEffect(key) {
        if (key == null || validFile == null) {
            image = null
            return@LaunchedEffect
        }
        val hit = ZineStamps.getCachedStampImage(key)
        if (hit != null) {
            image = hit
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) {
            decodeSampledFile(validFile, maxEdge = 384)?.asImageBitmap()
        }
        if (decoded != null) {
            ZineStamps.putCachedStampImage(key, decoded)
        }
        image = decoded
    }
    return image
}

@Composable
internal fun ZineSettings.seasonBadge(animal: ZineSeasonAnimal): File? {
    val name = customStampFile(animal) ?: return null
    val app = LocalContext.current.applicationContext as? App ?: return null
    return app.container.zineStore.seasonStampFile(name)
}

@Composable
fun ZineCutoutStamp(
    animal: ZineSeasonAnimal,
    tone: ZineStampTone,
    size: Dp = 40.dp,
    tiltDeg: Float = -5f,
    milestone: Boolean = false,
    customStampFile: File? = null,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalIsDarkTheme.current
    val bright = ZineStamps.isBrightTone(tone, isDark)
    val gold = if (isDark) Color(0xFFF0B85B) else Color(0xFFD9942A)
    val cardBg = LocalChatColors.current.card
    val ringTint = ZineStamps.ringColor(animal, isDark)
    val customImage = rememberCustomStampImage(customStampFile)
    val slot = ZineBadgeSlot.fromAnimal(animal)

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .rotate(tiltDeg)
                .then(if (milestone) Modifier.border(2.dp, gold, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (customImage != null) {
                Image(
                    bitmap = customImage,
                    contentDescription = animal.id,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(size)
                        .padding(if (milestone) 2.dp else 1.dp)
                        .clip(CircleShape)
                        .border(1.2.dp, ringTint.copy(alpha = 0.65f), CircleShape),
                )
            } else {
                Canvas(
                    modifier = Modifier
                        .size(size)
                        .semantics { contentDescription = animal.id },
                ) {
                    val drawR = min(this.size.width, this.size.height) * (if (milestone) 0.45f else 0.48f)
                    drawIntoCanvas { canvas ->
                        ZineStamps.drawPlaceholderStampOnCanvas(
                            canvas = canvas.nativeCanvas,
                            slot = slot,
                            cx = this.size.width / 2f,
                            cy = this.size.height / 2f,
                            radius = drawR,
                            bright = bright,
                            rotDeg = 0f,
                            milestone = false,
                            drawOuterRings = true,
                        )
                    }
                }
            }
        }
        if (milestone) {
            val badgeSize = (size * 0.39f).coerceIn(10.dp, 15.dp)
            Image(
                painter = painterResource(R.drawable.zine_milestone_star),
                contentDescription = stringResource(R.string.zine_stamp_milestone),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(badgeSize)
                    .background(gold, CircleShape)
                    .border(1.dp, cardBg, CircleShape)
                    .padding(1.dp),
            )
        }
    }
}

/** 徽章定制工坊中用于展示任意槽位（满勤主徽章或四季徽章）当前图样的预览圆章。 */
@Composable
fun ZineBadgePreview(
    slot: ZineBadgeSlot,
    tone: ZineStampTone,
    customFile: File?,
    size: Dp = 56.dp,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalIsDarkTheme.current
    val bright = ZineStamps.isBrightTone(tone, isDark)
    val colors = LocalChatColors.current
    val customImage = rememberCustomStampImage(customFile)
    val ringTint = Color(ZineStamps.stampInkColor(slot, bright))

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(if (customImage != null) colors.card else Color.Transparent)
            .then(
                if (customImage != null) Modifier.border(1.4.dp, ringTint.copy(alpha = 0.7f), CircleShape) else Modifier,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (customImage != null) {
            Image(
                bitmap = customImage,
                contentDescription = slot.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawIntoCanvas { canvas ->
                    ZineStamps.drawPlaceholderStampOnCanvas(
                        canvas = canvas.nativeCanvas,
                        slot = slot,
                        cx = this.size.width / 2f,
                        cy = this.size.height / 2f,
                        radius = min(this.size.width, this.size.height) * 0.48f,
                        bright = bright,
                        rotDeg = if (slot == ZineBadgeSlot.ATTENDANCE) -4f else -5f,
                        drawOuterRings = true,
                    )
                }
            }
        }
    }
}

@Composable
fun ZineAttendanceStamp(
    done: Int,
    total: Int,
    tone: ZineStampTone,
    customPawFile: File?,
    privacyMode: Boolean = false,
    size: Dp = 98.dp,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalIsDarkTheme.current
    val full = done >= total && total > 0
    val ringColor = if (full) {
        if (isDark) Color(0xFFF0B85B) else Color(0xFFD9942A)
    } else {
        MaterialTheme.colorScheme.primary
    }
    val customImage = rememberCustomStampImage(customPawFile)
    val topText = when {
        privacyMode -> stringResource(R.string.zine_badge_arc_privacy, done, total)
        full -> stringResource(R.string.zine_badge_arc_full, done, total)
        else -> stringResource(R.string.zine_badge_arc_progress, done, total)
    }
    val bottomText = if (customImage != null) {
        stringResource(R.string.zine_stamp_custom_label)
    } else {
        stringResource(R.string.zine_badge_default_label)
    }

    Canvas(modifier = modifier.size(size)) {
        drawIntoCanvas { canvas ->
            ZineStamps.drawAttendanceStampOnCanvas(
                canvas = canvas.nativeCanvas,
                centerBitmap = customImage?.asAndroidBitmap(),
                isCustomImage = customImage != null,
                cx = this.size.width / 2f,
                cy = this.size.height / 2f,
                radius = this.size.minDimension * 0.47f,
                ringColor = ringColor.toArgb(),
                topText = topText,
                bottomText = bottomText,
                rotDeg = -6f,
                fallbackSlot = ZineBadgeSlot.ATTENDANCE,
            )
        }
    }
}

/**
 * 封底落款处的时间胶囊印章：未盖章显示虚线轮廓与「点此盖章」胶囊，点击后播放轻压落印与纸面回弹动效。
 */
@Composable
fun ZineCapsuleSeal(
    vol: Int,
    animal: ZineSeasonAnimal,
    tone: ZineStampTone,
    sealed: Boolean,
    onStamp: () -> Unit,
    customStampFile: File? = null,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalIsDarkTheme.current
    val colors = LocalChatColors.current
    val ringColor = ZineStamps.ringColor(animal, isDark)
    val customImage = rememberCustomStampImage(customStampFile)
    val fallbackSlot = ZineBadgeSlot.fromAnimal(animal)

    val pressScale = remember(vol) { Animatable(if (sealed) 1f else 1.28f) }
    val pressAlpha = remember(vol) { Animatable(if (sealed) 1f else 0f) }
    val ringRipple = remember(vol) { Animatable(0f) }
    var previousSealed by remember(vol) { mutableStateOf(sealed) }

    LaunchedEffect(vol, sealed) {
        if (sealed && !previousSealed) {
            previousSealed = true
            pressScale.snapTo(1.32f)
            pressAlpha.snapTo(0.15f)
            ringRipple.snapTo(0.01f)
            pressAlpha.animateTo(1f, tween(160))
            pressScale.animateTo(0.92f, tween(140, easing = FastOutSlowInEasing))
            pressScale.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow))
            ringRipple.animateTo(1f, tween(420))
        } else {
            previousSealed = sealed
            pressScale.snapTo(if (sealed) 1f else 1.28f)
            pressAlpha.snapTo(if (sealed) 1f else 0f)
            ringRipple.snapTo(0f)
        }
    }

    val volLabel = String.format(Locale.US, "VOL.%02d", vol)
    val sealText = stringResource(R.string.zine_capsule_sealed_arc)

    Box(
        modifier = modifier
            .size(88.dp)
            .clickable(
                enabled = !sealed,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onStamp,
            ),
        contentAlignment = Alignment.Center,
    ) {
        // 虚线待盖章轮廓
        if (!sealed) {
            Canvas(modifier = Modifier.size(82.dp).rotate(-4f)) {
                val r = size.minDimension * 0.45f
                drawIntoCanvas { c ->
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        color = ringColor.copy(alpha = 0.62f).toArgb()
                        strokeWidth = 3.2f
                        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
                    }
                    c.nativeCanvas.drawCircle(size.width / 2f, size.height / 2f, r, paint)
                    val inner = Paint(paint).apply {
                        alpha = 110
                        strokeWidth = 2f
                    }
                    c.nativeCanvas.drawCircle(size.width / 2f, size.height / 2f, r * 0.72f, inner)
                }
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .background(colors.card, RoundedCornerShape(999.dp))
                    .border(1.3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(999.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = stringResource(R.string.zine_capsule_tap_stamp),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        // 扩散印泥光环
        if (sealed && ringRipple.value in 0.01f..0.99f) {
            Canvas(modifier = Modifier.size(88.dp)) {
                val progress = ringRipple.value
                val alpha = (1f - progress) * 0.45f
                val rad = size.minDimension * (0.32f + progress * 0.24f)
                drawCircle(
                    color = ringColor.copy(alpha = alpha),
                    radius = rad,
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
        }

        // 真实印痕层
        if (sealed) {
            Canvas(
                modifier = Modifier
                    .size(84.dp)
                    .graphicsLayer {
                        scaleX = pressScale.value
                        scaleY = pressScale.value
                        alpha = pressAlpha.value
                    },
            ) {
                drawIntoCanvas { canvas ->
                    ZineStamps.drawAttendanceStampOnCanvas(
                        canvas = canvas.nativeCanvas,
                        centerBitmap = customImage?.asAndroidBitmap(),
                        isCustomImage = customImage != null,
                        cx = size.width / 2f,
                        cy = size.height / 2f,
                        radius = size.minDimension * 0.46f,
                        ringColor = ringColor.toArgb(),
                        topText = volLabel,
                        bottomText = sealText,
                        rotDeg = -8f,
                        fallbackSlot = fallbackSlot,
                    )
                }
            }
        }
    }
}

/** 无自定义贴纸时，周报语音碎片与周尾寄语的中性手账星标/引号小徽记。 */
@Composable
fun ZineNeutralEmblem(
    kind: ZineEmblemKind,
    size: Dp = 48.dp,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val surfaceTint = LocalChatColors.current.capsuleSelected
    Canvas(modifier = modifier.size(size)) {
        drawIntoCanvas { canvas ->
            ZineStamps.drawJournalEmblemOnCanvas(
                canvas = canvas.nativeCanvas,
                kind = kind,
                cx = this.size.width / 2f,
                cy = this.size.height / 2f,
                radius = min(this.size.width, this.size.height) * 0.48f,
                accentColor = accent.toArgb(),
                surfaceTint = surfaceTint.toArgb(),
            )
        }
    }
}
