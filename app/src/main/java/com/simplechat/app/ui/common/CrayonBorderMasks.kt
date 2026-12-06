package com.simplechat.app.ui.common

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Shader
import android.util.LruCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

internal data class CrayonStroke(
    val width: Float, val step: Float, val amplitude: Float, val frequency: Float, val seed: Int,
) {
    val margin = ceil(width / 2 + abs(amplitude)).toInt() + 1

    fun paint() = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
}

/** 缓存只存纯 alpha / 白色遮罩。主题、透明度和动态颜色均在提交纹理时着色。 */
internal class CrayonInk(private val argb: Int) {
    /** ALPHA_8 遮罩（描边/整框填充）直接以 paint.color 着色，零 PorterDuffColorFilter。 */
    val alphaPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        color = argb
    }

    /** 像素对齐分段填充/投影（顶底盖 + 中段矩形）：关闭滤镜避免边缘插值产生 1px 接缝。 */
    val fillPaint = Paint().apply {
        color = argb
        style = Paint.Style.FILL
        isAntiAlias = false
        isFilterBitmap = false
    }

    /** 仅用于 CrayonBorderEdges 侧边 ARGB_8888 BitmapShader 平铺。 */
    val shaderPaint: Paint by lazy(LazyThreadSafetyMode.NONE) {
        Paint(Paint.FILTER_BITMAP_FLAG).apply {
            color = Color.WHITE
            colorFilter = PorterDuffColorFilter(argb, PorterDuff.Mode.SRC_IN)
        }
    }
}

internal interface CrayonRaster {
    val bytes: Int
}

/** 单通道透明遮罩（1B/px），位图像素与画布像素 1:1 对应。 */
private fun alphaBitmap(width: Int, height: Int) =
    Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ALPHA_8)
        .apply { density = Bitmap.DENSITY_NONE }

/** ARGB_8888 位图，仅保留给需 BitmapShader REPEAT 的轻量侧边瓦片。 */
private fun argbBitmap(width: Int, height: Int) =
    Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        .apply { density = Bitmap.DENSITY_NONE }

internal class CrayonMask(path: Path, width: Float, height: Float, stroke: CrayonStroke) : CrayonRaster {
    private val pad = stroke.margin
    private val image = alphaBitmap(ceil(width).toInt() + 2 * pad, ceil(height).toInt() + 2 * pad)
    override val bytes get() = image.allocationByteCount

    init {
        Canvas(image).apply {
            translate(pad.toFloat(), pad.toFloat())
            drawPath(path.asAndroidPath(), stroke.paint())
        }
    }

    fun draw(canvas: Canvas, x: Float, y: Float, ink: CrayonInk) {
        canvas.drawBitmap(image, x - pad, y - pad, ink.alphaPaint)
    }
}

/**
 * 不规则手绘形状（如 [SketchShape]）的实心 ALPHA_8 遮罩缓存。
 *
 * Skia 对四角不等椭圆圆角无法走快速 RRectOp，反复绘制会触发 `PathStencilCoverOp`；
 * 与 [CrayonMask] 共用同一张 6MB 缓存池，首次光栅化后每次绘制只是一次廉价的 `drawBitmap`。
 */
internal class CrayonFillMask(path: Path, width: Float, height: Float) : CrayonRaster {
    private val pad = 1
    private val image = alphaBitmap(ceil(width).toInt() + 2 * pad, ceil(height).toInt() + 2 * pad)
    override val bytes get() = image.allocationByteCount

    init {
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        Canvas(image).apply {
            translate(pad.toFloat(), pad.toFloat())
            drawPath(path.asAndroidPath(), fillPaint)
        }
    }

    fun draw(canvas: Canvas, x: Float, y: Float, ink: CrayonInk) {
        canvas.drawBitmap(image, x - pad, y - pad, ink.alphaPaint)
    }
}

/**
 * [SketchShape] 的高度无关分段填充/投影遮罩：仅按 `(width, corners)` 缓存顶盖与底盖兩张
 * `ALPHA_8` 位图，中间直画整型像素对齐的 `drawRect`。
 *
 * - 顶盖向下多画 4px 裁切、底盖向上多画 4px 裁切，保证接缝行 100% 满覆盖无抗锯齿衰减；
 * - 绘制坐标取整且使用无插值 [CrayonInk.fillPaint]，深浅色与半透明投影均无 1px 缝隙或重色叠加；
 * - 流式气泡逐行长高时完全命中同一份顶底盖缓存，彻底消除每帧 `PathStencilCoverOp` 与整框大位图。
 */
internal class CrayonFillEdges private constructor(
    val cap: CrayonCapGeometry,
    private val widthPx: Int,
    private val topBand: Int,
    private val bottomBand: Int,
) : CrayonRaster {
    private val pad = 1
    private val topImage = alphaBitmap(widthPx + 2 * pad, topBand + pad)
    private val bottomImage = alphaBitmap(widthPx + 2 * pad, bottomBand + pad)
    override val bytes get() = topImage.allocationByteCount + bottomImage.allocationByteCount

    init {
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val w = widthPx.toFloat()
        val topPath = Path().apply {
            addRoundRect(
                androidx.compose.ui.geometry.RoundRect(
                    left = 0f,
                    top = 0f,
                    right = w,
                    bottom = (topBand + 4).toFloat(),
                    topLeftCornerRadius = cap.tl,
                    topRightCornerRadius = cap.tr,
                    bottomRightCornerRadius = CornerRadius.Zero,
                    bottomLeftCornerRadius = CornerRadius.Zero,
                ),
            )
        }
        Canvas(topImage).apply {
            translate(pad.toFloat(), pad.toFloat())
            drawPath(topPath.asAndroidPath(), fillPaint)
        }

        val bottomPath = Path().apply {
            addRoundRect(
                androidx.compose.ui.geometry.RoundRect(
                    left = 0f,
                    top = -4f,
                    right = w,
                    bottom = bottomBand.toFloat(),
                    topLeftCornerRadius = CornerRadius.Zero,
                    topRightCornerRadius = CornerRadius.Zero,
                    bottomRightCornerRadius = cap.br,
                    bottomLeftCornerRadius = cap.bl,
                ),
            )
        }
        Canvas(bottomImage).apply {
            translate(pad.toFloat(), 0f)
            drawPath(bottomPath.asAndroidPath(), fillPaint)
        }
    }

    fun matches(cap: CrayonCapGeometry): Boolean = this.cap == cap

    fun draw(canvas: Canvas, x: Float, y: Float, height: Float, ink: CrayonInk) {
        val ix = x.roundToInt().toFloat()
        val iy = y.roundToInt().toFloat()
        val hPx = height.roundToInt()
        val paint = ink.fillPaint
        canvas.drawBitmap(topImage, ix - pad, iy - pad, paint)
        val midTop = iy + topBand
        val midBottom = iy + hPx - bottomBand
        if (midBottom > midTop) {
            canvas.drawRect(ix, midTop, ix + widthPx, midBottom, paint)
        }
        canvas.drawBitmap(bottomImage, ix - pad, midBottom, paint)
    }

    companion object {
        fun canSegment(cap: CrayonCapGeometry, height: Float): Boolean {
            val wPx = cap.width.roundToInt()
            val hPx = height.roundToInt()
            if (wPx <= 0 || wPx > 4096 || hPx <= 0) return false
            if (abs(cap.width - wPx) > 0.05f || abs(height - hPx) > 0.05f) return false
            val topBand = ceil(max(cap.tl.y, cap.tr.y)).toInt().coerceAtLeast(1)
            val bottomBand = ceil(max(cap.bl.y, cap.br.y)).toInt().coerceAtLeast(1)
            return hPx > topBand + bottomBand
        }

        fun create(cap: CrayonCapGeometry): CrayonFillEdges? {
            val wPx = cap.width.roundToInt()
            if (wPx <= 0 || wPx > 4096 || abs(cap.width - wPx) > 0.05f) return null
            val topBand = ceil(max(cap.tl.y, cap.tr.y)).toInt().coerceAtLeast(1)
            val bottomBand = ceil(max(cap.bl.y, cap.br.y)).toInt().coerceAtLeast(1)
            return CrayonFillEdges(cap, wPx, topBand, bottomBand)
        }
    }
}

internal object CrayonBorderMasks {
    private const val Budget = 6 * 1024 * 1024
    private val masks = object : LruCache<Any, CrayonRaster>(Budget) {
        override fun sizeOf(key: Any, value: CrayonRaster) = value.bytes
    }
    private data class ShortKey(val outline: Any, val widthPx: Int, val heightPx: Int, val insetPx: Int, val stroke: CrayonStroke)
    private data class FillKey(val outline: Any, val widthPx: Int, val heightPx: Int)
    private data class FillEdgeKey(val cap: CrayonCapGeometry)
    private data class EdgeKey(val cap: CrayonCapGeometry, val chunk: Int, val stroke: CrayonStroke)

    fun small(outline: Any, size: Size, inset: Float, stroke: CrayonStroke, path: () -> Path): CrayonMask? {
        val wPx = ceil(size.width).toInt()
        val hPx = ceil(size.height).toInt()
        val w = wPx.toLong() + 2L * stroke.margin
        val h = hPx.toLong() + 2L * stroke.margin
        if (w > 4096 || h > 4096 || w * h > Budget / 2) return null
        val key = ShortKey(outline, wPx, hPx, inset.roundToInt(), stroke)
        return masks.get(key) as? CrayonMask ?: CrayonMask(path(), size.width, size.height, stroke).also {
            masks.put(key, it)
        }
    }

    fun fill(outline: Any, size: Size, path: () -> Path): CrayonFillMask? {
        val wPx = ceil(size.width).toInt()
        val hPx = ceil(size.height).toInt()
        if (wPx <= 0 || hPx <= 0) return null
        val w = wPx.toLong() + 2L
        val h = hPx.toLong() + 2L
        if (w > 2048 || h > 2048 || w * h > Budget / 3) return null
        val key = FillKey(outline, wPx, hPx)
        return masks.get(key) as? CrayonFillMask ?: CrayonFillMask(path(), size.width, size.height).also {
            masks.put(key, it)
        }
    }

    fun fillEdges(cap: CrayonCapGeometry, height: Float): CrayonFillEdges? {
        if (!CrayonFillEdges.canSegment(cap, height)) return null
        val key = FillEdgeKey(cap)
        return masks.get(key) as? CrayonFillEdges ?: CrayonFillEdges.create(cap)?.also {
            if (it.bytes <= Budget / 3) masks.put(key, it)
        }
    }

    fun edges(cap: CrayonCapGeometry, chunk: Int, stroke: CrayonStroke): CrayonBorderEdges {
        val key = EdgeKey(cap, chunk, stroke)
        return masks.get(key) as? CrayonBorderEdges ?: CrayonBorderEdges(cap, chunk, stroke).also {
            if (it.bytes <= Budget) masks.put(key, it)
        }
    }

    fun clear() {
        masks.evictAll()
    }
}

internal class CrayonBorderEdges(
    val cap: CrayonCapGeometry, private val chunk: Int, private val stroke: CrayonStroke,
) : CrayonRaster {
    private val top = capMask(cap.tl, cap.tr, bottom = false)
    private val bottom = capMask(cap.bl, cap.br, bottom = true)
    private val left = Side(0f, cap.tl.y)
    private val right = Side(cap.width, cap.tr.y)
    override val bytes = top.bytes + bottom.bytes + left.bytes + right.bytes

    private fun capMask(left: CornerRadius, right: CornerRadius, bottom: Boolean): CrayonMask {
        val band = max(left.y, right.y)
        val y = if (bottom) band else 0f
        val sign = if (bottom) -1f else 1f
        val a = y + sign * left.y
        val b = y + sign * right.y
        val source = Path().apply {
            moveTo(0f, a)
            if (left != CornerRadius.Zero) {
                arcTo(Rect(0f, a-left.y, 2*left.x, a+left.y), 180f, sign*90f, false)
            }
            lineTo(cap.width-right.x, y)
            if (right != CornerRadius.Zero) {
                arcTo(Rect(cap.width-2*right.x, b-right.y, cap.width, b+right.y), -sign*90f, sign*90f, false)
            }
        }
        val path = jitterContours(source, stroke.step, stroke.amplitude, stroke.frequency, stroke.seed,
            pinEnds = true).toJitteredPath()
        return CrayonMask(path, cap.width, band, stroke)
    }

    private inner class Side(x: Float, start: Float) {
        private val pad = stroke.margin
        private val image = argbBitmap(2 * pad, chunk)
        val bytes = image.allocationByteCount
        private val tile: BitmapShader

        init {
            // 两个半波镜像接成闭合相位；裁任意长度也能在底盖切点回到同一条中心线。
            val half = chunk / 2f
            val spine = Path().apply { moveTo(0f, 0f); lineTo(0f, half) }
            val points = jitterContours(spine, stroke.step, stroke.amplitude, stroke.frequency, stroke.seed,
                Offset(x, start), pinEnds = true).single().points
            val path = android.graphics.Path().apply {
                moveTo(pad.toFloat(), -1f)
                for (i in points.indices step 2) lineTo(pad + points[i], points[i + 1])
                for (i in points.size - 4 downTo 0 step 2) lineTo(pad + points[i], chunk - points[i + 1])
                lineTo(pad.toFloat(), chunk + 1f)
            }
            Canvas(image).drawPath(path, stroke.paint())
            tile = BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.REPEAT)
        }

        fun draw(canvas: Canvas, x: Float, y: Float, length: Float, ink: CrayonInk) {
            if (length <= 0f) return
            val halfTail = (length % chunk) / 2f
            val split = length - halfTail
            val w = image.width.toFloat()
            val paint = ink.shaderPaint
            paint.shader = tile
            val saved = canvas.save()
            canvas.translate(x - pad, y)
            canvas.drawRect(0f, 0f, w, split, paint)
            if (halfTail > 0f) {
                // 取同一小段瓦片的镜像作为尾端。中缝形态一致，下端正好接住底盖。
                canvas.translate(0f, length)
                canvas.scale(1f, -1f)
                canvas.drawRect(0f, 0f, w, halfTail, paint)
            }
            canvas.restoreToCount(saved)
        }
    }

    fun draw(canvas: Canvas, x: Float, y: Float, height: Float, ink: CrayonInk) {
        top.draw(canvas, x, y, ink)
        bottom.draw(canvas, x, y + height - max(cap.bl.y, cap.br.y), ink)
        left.draw(canvas, x, y + cap.tl.y, height - cap.tl.y - cap.bl.y, ink)
        right.draw(canvas, x + cap.width, y + cap.tr.y, height - cap.tr.y - cap.br.y, ink)
        ink.shaderPaint.shader = null
    }
}
