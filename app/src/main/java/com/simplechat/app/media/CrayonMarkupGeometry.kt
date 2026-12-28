package com.simplechat.app.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 归一化图像坐标点（0f..1f）。 */
data class NormPoint(val x: Float, val y: Float)

/** 单笔红蜡笔轨迹。 */
data class MarkupStroke(val points: List<NormPoint>, val widthFactor: Float = 1f)

/** 归一化 0..1000 整数外接框，直接对齐 Seedream 5.5 `<bbox>ymin xmin ymax xmax</bbox>` 协议。 */
data class NormBBox(val ymin: Int, val xmin: Int, val ymax: Int, val xmax: Int) {
    fun toSeedreamTag(): String = "<bbox>$ymin $xmin $ymax $xmax</bbox>"
}

/** 一次红蜡笔圈改提交结果：含优化后的指令、可选合成标注副本与精确边界框。 */
data class MarkupEditSubmission(
    val prompt: String,
    val annotatedAttachment: Attachment?,
    val bbox: NormBBox?,
    val userPrompt: String = prompt,
)

/** 纯 JVM 可测的红蜡笔坐标换算与提示词构造工具。 */
object CrayonMarkupGeometry {

    fun computeBBox(strokes: List<MarkupStroke>, pad: Float = 0.02f): NormBBox? {
        val all = strokes.flatMap { it.points }
        if (all.isEmpty()) return null
        var minX = 1f
        var minY = 1f
        var maxX = 0f
        var maxY = 0f
        for (p in all) {
            minX = min(minX, p.x.coerceIn(0f, 1f))
            minY = min(minY, p.y.coerceIn(0f, 1f))
            maxX = max(maxX, p.x.coerceIn(0f, 1f))
            maxY = max(maxY, p.y.coerceIn(0f, 1f))
        }
        val xmin = ((minX - pad).coerceIn(0f, 1f) * 1000f).roundToInt()
        val ymin = ((minY - pad).coerceIn(0f, 1f) * 1000f).roundToInt()
        val xmax = ((maxX + pad).coerceIn(0f, 1f) * 1000f).roundToInt().coerceAtLeast((xmin + 20).coerceAtMost(1000))
        val ymax = ((maxY + pad).coerceIn(0f, 1f) * 1000f).roundToInt().coerceAtLeast((ymin + 20).coerceAtMost(1000))
        return NormBBox(ymin = ymin, xmin = xmin, ymax = ymax, xmax = xmax)
    }

    /**
     * 简单单圈 → 仅传 `[原图] + <bbox>`（省参考图费，让模型原生融合光影）；
     * 多处涂圈 → 双传 `[原图, 红圈标注图] + <bbox>` 确保复杂选区指哪改哪且输出中去除红圈。
     */
    fun shouldAttachAnnotatedCopy(strokes: List<MarkupStroke>): Boolean {
        if (strokes.size != 1) return strokes.size > 1
        val points = strokes.single().points
        if (points.size < 3) return false
        val box = computeBBox(strokes, pad = 0f) ?: return false
        val width = (box.xmax - box.xmin) / 1000f
        val height = (box.ymax - box.ymin) / 1000f
        val first = points.first()
        val last = points.last()
        // A closed outline close to its bounding rectangle can use a single cheap box.
        if (kotlin.math.hypot(first.x - last.x, first.y - last.y) > max(width, height) * 0.15f) return true
        var twiceArea = 0f
        for (i in points.indices) {
            val next = points[(i + 1) % points.size]
            twiceArea += points[i].x * next.y - next.x * points[i].y
        }
        return kotlin.math.abs(twiceArea) < width * height * 1.7f
    }

    fun buildPrompt(
        userInstruction: String,
        strokes: List<MarkupStroke>,
        attachAnnotatedImage: Boolean = shouldAttachAnnotatedCopy(strokes),
    ): String {
        val clean = userInstruction.trim()
        val box = computeBBox(strokes) ?: return clean
        val tag = if (strokes.size > 1) {
            strokes.mapNotNull { computeBBox(listOf(it))?.toSeedreamTag() }.distinct().joinToString(" ")
        } else box.toSeedreamTag()
        return if (attachAnnotatedImage) {
            "保持图1的整体主体、构图、画风与未标出区域不变，严格参照图2中红色蜡笔圈出的位置（$tag）执行局部修改，最终成品中不要保留红色圈线：$clean"
        } else {
            "保持图1的整体主体、构图、画风与其余背景不变，仅修改区域 $tag 内的内容并自然融合光影：$clean"
        }
    }

    /** 将屏幕坐标映射到 `ContentScale.Fit` 图片内部的归一化坐标 (0..1, 0..1)。 */
    fun screenToNormalized(
        point: Offset,
        viewport: IntSize,
        imageWidth: Int,
        imageHeight: Int,
    ): NormPoint? {
        if (viewport.width <= 0 || viewport.height <= 0 || imageWidth <= 0 || imageHeight <= 0) return null
        val vw = viewport.width.toFloat()
        val vh = viewport.height.toFloat()
        val iw = imageWidth.toFloat()
        val ih = imageHeight.toFloat()
        val fitScale = min(vw / iw, vh / ih)
        val drawW = iw * fitScale
        val drawH = ih * fitScale
        val left = (vw - drawW) / 2f
        val top = (vh - drawH) / 2f
        if (drawW <= 0f || drawH <= 0f) return null
        if (point.x < left || point.x > left + drawW || point.y < top || point.y > top + drawH) return null
        val nx = ((point.x - left) / drawW).coerceIn(0f, 1f)
        val ny = ((point.y - top) / drawH).coerceIn(0f, 1f)
        return NormPoint(nx, ny)
    }
}

/** Multiple marked areas require the rendered second input referred to in the prompt. */
internal suspend fun prepareMarkupSubmission(
    instruction: String,
    strokes: List<MarkupStroke>,
    renderCopy: suspend () -> Attachment?,
): MarkupEditSubmission? {
    val bbox = CrayonMarkupGeometry.computeBBox(strokes) ?: return null
    val attachCopy = CrayonMarkupGeometry.shouldAttachAnnotatedCopy(strokes)
    val annotated = if (attachCopy) renderCopy() ?: return null else null
    return MarkupEditSubmission(CrayonMarkupGeometry.buildPrompt(instruction, strokes, attachCopy), annotated, bbox, instruction.trim())
}

/** 在后台线程把红蜡笔轨迹合成到原图副本上（供多处复杂圈选双图传参）。 */
internal suspend fun renderAnnotatedAttachment(
    context: Context,
    original: Attachment,
    strokes: List<MarkupStroke>,
): Attachment? = withContext(Dispatchers.IO) {
    runCatching {
        val raw = if (original.isStored) AttachmentFiles.read(context, original.path) ?: return@runCatching null
        else Base64.getDecoder().decode(original.data)
        val maxEdge = 1440
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, options)
        val originalLongest = max(options.outWidth, options.outHeight)
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (originalLongest / options.inSampleSize / 2 >= maxEdge) options.inSampleSize *= 2
        val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, options) ?: return@runCatching null
        try {
            val longest = max(decoded.width, decoded.height)
            val scaled = if (longest > maxEdge) {
                val r = maxEdge.toFloat() / longest
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * r).roundToInt().coerceAtLeast(1),
                    (decoded.height * r).roundToInt().coerceAtLeast(1),
                    true,
                )
            } else {
                decoded.copy(Bitmap.Config.ARGB_8888, true)
            }
            try {
                val mutable = if (scaled.isMutable) scaled else scaled.copy(Bitmap.Config.ARGB_8888, true)
                val canvas = AndroidCanvas(mutable)
                val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    color = AndroidColor.parseColor("#E04632")
                    style = AndroidPaint.Style.STROKE
                    strokeWidth = max(mutable.width, mutable.height) * 0.011f
                    strokeCap = AndroidPaint.Cap.ROUND
                    strokeJoin = AndroidPaint.Join.ROUND
                }
                for (stroke in strokes) {
                    paint.strokeWidth = max(mutable.width, mutable.height) * 0.011f * stroke.widthFactor
                    if (stroke.points.isEmpty()) continue
                    val path = AndroidPath()
                    stroke.points.forEachIndexed { idx, p ->
                        val px = p.x * mutable.width
                        val py = p.y * mutable.height
                        if (idx == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    if (stroke.points.size == 1) {
                        val p = stroke.points.first()
                        canvas.drawCircle(p.x * mutable.width, p.y * mutable.height, paint.strokeWidth * 0.8f, paint)
                    } else {
                        canvas.drawPath(path, paint)
                    }
                }
                val png = decoded.hasAlpha()
                val bytes = ByteArrayOutputStream().use { out ->
                    check(mutable.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 88, out))
                    out.toByteArray()
                }
                if (mutable !== scaled) mutable.recycle()
                Attachment(
                    kind = Attachment.Kind.IMAGE,
                    name = if (png) "markup-annotated.png" else "markup-annotated.jpg",
                    mime = if (png) "image/png" else "image/jpeg",
                    data = Base64.getEncoder().encodeToString(bytes),
                    width = scaled.width,
                    height = scaled.height,
                )
            } finally {
                if (scaled !== decoded) scaled.recycle()
            }
        } finally {
            decoded.recycle()
        }
    }.getOrNull()
}
