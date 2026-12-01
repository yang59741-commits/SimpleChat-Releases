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

/** 缓存只存白色遮罩。主题、透明度和动态颜色均在提交纹理时着色。 */
internal class CrayonInk(argb: Int) {
    val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        color = Color.WHITE
        colorFilter = PorterDuffColorFilter(argb, PorterDuff.Mode.SRC_IN)
    }
}

internal interface CrayonRaster {
    val bytes: Int
}

/** 位图像素和画布像素一一对应，避免 Bitmap 的 density 自动缩放。 */
private fun bitmap(width: Int, height: Int) =
    Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        .apply { density = Bitmap.DENSITY_NONE }

internal class CrayonMask(path: Path, width: Float, height: Float, stroke: CrayonStroke) : CrayonRaster {
    private val pad = stroke.margin
    private val image = bitmap(ceil(width).toInt() + 2 * pad, ceil(height).toInt() + 2 * pad)
    override val bytes get() = image.allocationByteCount

    init {
        Canvas(image).apply {
            translate(pad.toFloat(), pad.toFloat())
            drawPath(path.asAndroidPath(), stroke.paint())
        }
    }

    fun draw(canvas: Canvas, x: Float, y: Float, ink: CrayonInk) {
        ink.paint.shader = null
        canvas.drawBitmap(image, x - pad, y - pad, ink.paint)
    }
}

internal object CrayonBorderMasks {
    private const val Budget = 6 * 1024 * 1024
    private val masks = object : LruCache<Any, CrayonRaster>(Budget) {
        override fun sizeOf(key: Any, value: CrayonRaster) = value.bytes
    }
    private data class ShortKey(val outline: Any, val widthPx: Int, val heightPx: Int, val insetPx: Int, val stroke: CrayonStroke)
    private data class EdgeKey(val cap: CrayonCapGeometry, val chunk: Int, val stroke: CrayonStroke)

    fun small(outline: Any, size: Size, inset: Float, stroke: CrayonStroke, path: () -> Path): CrayonMask? {
        val wPx = ceil(size.width).toInt()
        val hPx = ceil(size.height).toInt()
        val w = wPx.toLong() + 2L * stroke.margin
        val h = hPx.toLong() + 2L * stroke.margin
        if (w > 4096 || h > 4096 || w * h * 4 > Budget / 2) return null
        val key = ShortKey(outline, wPx, hPx, inset.roundToInt(), stroke)
        return masks.get(key) as? CrayonMask ?: CrayonMask(path(), size.width, size.height, stroke).also {
            masks.put(key, it)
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
        private val image = bitmap(2 * pad, chunk)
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
            ink.paint.shader = tile
            val saved = canvas.save()
            canvas.translate(x - pad, y)
            canvas.drawRect(0f, 0f, w, split, ink.paint)
            if (halfTail > 0f) {
                // 取同一小段瓦片的镜像作为尾端。中缝形态一致，下端正好接住底盖。
                canvas.translate(0f, length)
                canvas.scale(1f, -1f)
                canvas.drawRect(0f, 0f, w, halfTail, ink.paint)
            }
            canvas.restoreToCount(saved)
        }
    }

    fun draw(canvas: Canvas, x: Float, y: Float, height: Float, ink: CrayonInk) {
        top.draw(canvas, x, y, ink)
        bottom.draw(canvas, x, y + height - max(cap.bl.y, cap.br.y), ink)
        left.draw(canvas, x, y + cap.tl.y, height - cap.tl.y - cap.bl.y, ink)
        right.draw(canvas, x + cap.width, y + cap.tr.y, height - cap.tr.y - cap.br.y, ink)
        ink.paint.shader = null
    }
}
