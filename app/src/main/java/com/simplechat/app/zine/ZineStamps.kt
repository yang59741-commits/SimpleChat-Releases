package com.simplechat.app.zine

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import com.simplechat.app.zine.ZineStampEmblems.drawAttendanceStarEmblem
import com.simplechat.app.zine.ZineStampEmblems.drawAutumnMapleEmblem
import com.simplechat.app.zine.ZineStampEmblems.drawSpringBloomEmblem
import com.simplechat.app.zine.ZineStampEmblems.drawSummerSunEmblem
import com.simplechat.app.zine.ZineStampEmblems.drawWinterSnowEmblem
import com.simplechat.app.zine.ZineStampEmblems.withAlpha
import java.io.File
import java.util.LinkedHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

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
                // Hand-drawn sound wave bars
                val offsets = floatArrayOf(-0.36f, -0.18f, 0f, 0.18f, 0.36f)
                val heights = floatArrayOf(0.22f, 0.42f, 0.56f, 0.38f, 0.20f)
                for (i in offsets.indices) {
                    val x = radius * offsets[i]
                    val halfH = radius * heights[i] * 0.55f
                    canvas.drawLine(x, -halfH, x, halfH, strokePaint)
                }
            }
            ZineEmblemKind.QUOTE -> {
                // Warm editorial double quotation mark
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
            }
            ZineEmblemKind.LETTER -> {
                // The weekly letter seal uses a folded envelope.
                val w = radius * 0.48f
                val h = radius * 0.32f
                canvas.drawRoundRect(-w, -h, w, h, radius * 0.08f, radius * 0.08f, strokePaint)
                canvas.drawLine(-w, -h, 0f, h * 0.2f, strokePaint)
                canvas.drawLine(w, -h, 0f, h * 0.2f, strokePaint)
            }
        }
        canvas.restore()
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
