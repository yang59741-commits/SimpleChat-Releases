package com.simplechat.app.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.ui.chat.rememberAttachmentImage
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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

private val MarkupPaper = Color(0xFF211B18)
private val MarkupInk = Color(0xFFFFF3DF)
private val MarkupFineInk = Color(0xFFDED0BE)
private val RedCrayon = Color(0xFFE04632)

private val RedCrayonStrokeColor = RedCrayon.copy(alpha = 0.92f)

/**
 * 圈改涂鸦画布增量 Path 缓存：
 * - 已完成笔画按当前图框几何缓存 `Path`（null 表示单点圆），撤销/清空/增笔只做增量更新；
 * - 正在拖拽的当前笔画复用单条 `Path` 增量追加顶点，消除每帧 `toList()` 拷贝与全历史 `Path` 重建。
 */
private class MarkupPathCache {
    val activePoints = ArrayList<NormPoint>()
    var activeVersion by mutableIntStateOf(0)

    private var cachedLeft = Float.NaN
    private var cachedTop = Float.NaN
    private var cachedDrawW = Float.NaN
    private var cachedDrawH = Float.NaN

    private val completedSources = ArrayList<MarkupStroke>()
    val completedPaths = ArrayList<Path?>()

    val activePath = Path()
    private var activePathCount = 0

    private var cachedStrokePx = Float.NaN
    private var cachedStroke = Stroke(width = 1f, cap = StrokeCap.Round, join = StrokeJoin.Round)

    fun resetActive() {
        if (activePoints.isEmpty()) return
        activePoints.clear()
        activePath.reset()
        activePathCount = 0
        activeVersion++
    }

    fun addActivePoint(pt: NormPoint) {
        activePoints.add(pt)
        activeVersion++
    }

    fun finishActive(): List<NormPoint> {
        val snapshot = ArrayList(activePoints)
        activePoints.clear()
        activePath.reset()
        activePathCount = 0
        activeVersion++
        return snapshot
    }

    fun strokeFor(strokePx: Float): Stroke {
        if (strokePx != cachedStrokePx) {
            cachedStrokePx = strokePx
            cachedStroke = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
        return cachedStroke
    }

    fun syncGeometry(left: Float, top: Float, drawW: Float, drawH: Float, strokes: List<MarkupStroke>) {
        val geometryChanged = left != cachedLeft || top != cachedTop || drawW != cachedDrawW || drawH != cachedDrawH
        if (geometryChanged) {
            cachedLeft = left
            cachedTop = top
            cachedDrawW = drawW
            cachedDrawH = drawH
            completedSources.clear()
            completedPaths.clear()
            activePath.reset()
            activePathCount = 0
        }

        // 保留前缀一致的已完成笔画 Path，仅对新增或变更的尾部重建
        var shared = 0
        val minSize = min(completedSources.size, strokes.size)
        while (shared < minSize && completedSources[shared] === strokes[shared]) {
            shared++
        }
        while (completedSources.size > shared) {
            completedSources.removeAt(completedSources.lastIndex)
            completedPaths.removeAt(completedPaths.lastIndex)
        }
        for (i in shared until strokes.size) {
            val stroke = strokes[i]
            completedSources.add(stroke)
            completedPaths.add(buildPath(stroke.points, left, top, drawW, drawH))
        }

        // 正在画的一笔只增量追加新落点
        if (activePoints.size < activePathCount) {
            activePath.reset()
            activePathCount = 0
        }
        if (activePoints.size >= 2 && activePathCount < activePoints.size) {
            for (i in activePathCount until activePoints.size) {
                val p = activePoints[i]
                val x = left + p.x * drawW
                val y = top + p.y * drawH
                if (i == 0) activePath.moveTo(x, y) else activePath.lineTo(x, y)
            }
            activePathCount = activePoints.size
        }
    }

    private fun buildPath(points: List<NormPoint>, left: Float, top: Float, drawW: Float, drawH: Float): Path? {
        if (points.size < 2) return null
        return Path().apply {
            for (i in points.indices) {
                val p = points[i]
                val x = left + p.x * drawW
                val y = top + p.y * drawH
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
        }
    }
}

/**
 * 竖屏极简「1 支红蜡笔」圈改全屏弹窗：
 * - 单指画红蜡笔圈，双指正常捏合缩放/平移；
 * - 顶栏仅留关闭、撤销一笔、清空；
 * - 底栏 1 行修改指令 + 按圈修改提交。
 */
@Composable
internal fun CrayonMarkupEditorDialog(
    image: Attachment,
    onDismiss: () -> Unit,
    canSubmit: Boolean = true,
    onSubmit: (MarkupEditSubmission) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bitmap = rememberAttachmentImage(image, 1280)
    val strokes = remember { mutableStateListOf<MarkupStroke>() }
    val redo = remember { mutableStateListOf<MarkupStroke>() }
    var widthIndex by remember { mutableIntStateOf(1) }
    val penWidth = when (widthIndex) { 0 -> 0.55f; 1 -> 1f; else -> 1.8f }
    var confirmClose by remember { mutableStateOf(false) }
    val pathCache = remember { MarkupPathCache() }
    var instruction by remember { mutableStateOf("") }
    var warning by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }

    val exportFailedText = stringResource(R.string.studio_markup_failed)
    val needStrokeText = stringResource(R.string.markup_need_stroke)

    fun close() {
        if (!submitting) {
            if (strokes.isNotEmpty() || instruction.isNotBlank()) confirmClose = true else onDismiss()
        }
    }
    if (confirmClose) com.simplechat.app.ui.common.AppConfirmDialog(
        title = stringResource(R.string.studio_markup_discard), confirmText = stringResource(R.string.services_discard_confirm),
        onDismiss = { confirmClose = false }, onConfirm = { confirmClose = false; onDismiss() }, destructive = true,
    )
    Dialog(
        onDismissRequest = ::close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val view = LocalView.current
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = false
                    isAppearanceLightNavigationBars = false
                }
            }
        }
        CompositionLocalProvider(LocalContentColor provides MarkupInk) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MarkupPaper)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .imePadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // 顶栏：关闭 + 标题 + 撤销 + 清空
                Row(
                    modifier = Modifier
                        .widthIn(max = Space.ContentMaxWidth)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    IconCircleButton(
                        icon = AppIcons.Close,
                        contentDescription = stringResource(R.string.action_close),
                        onClick = ::close,
                        size = 44.dp,
                        tint = MarkupInk,
                    )
                    Text(
                        text = stringResource(R.string.markup_title),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.weight(1f),
                    )
                    Row(Modifier.weight(2f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    MarkupTopPill(stringResource(when (widthIndex) { 0 -> R.string.studio_pen_thin; 1 -> R.string.studio_pen_normal; else -> R.string.studio_pen_thick }), !submitting) { widthIndex = (widthIndex + 1) % 3 }
                    MarkupTopPill(stringResource(R.string.studio_markup_reset), !submitting && scale > 1f) { scale = 1f; pan = Offset.Zero }
                    if (redo.isNotEmpty()) MarkupTopPill(stringResource(R.string.studio_markup_redo), !submitting) { strokes += redo.removeAt(redo.lastIndex) }
                    if (strokes.isNotEmpty()) {
                        MarkupTopPill(
                            text = stringResource(R.string.markup_undo),
                            enabled = !submitting,
                            onClick = { redo += strokes.removeAt(strokes.lastIndex) },
                        )
                        MarkupTopPill(
                            text = stringResource(R.string.markup_clear),
                            enabled = !submitting,
                            onClick = { redo.addAll(strokes.asReversed()); strokes.clear(); scale = 1f; pan = Offset.Zero },
                        )
                    }
                }

                }

                // 中央画布：单指画红蜡笔，双指缩放平移
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .widthIn(max = Space.ContentMaxWidth)
                        .fillMaxWidth()
                        .clipToBounds()
                        .onSizeChanged { viewport = it }
                        .pointerInput(bitmap, viewport, submitting, penWidth) {
                            if (submitting) return@pointerInput
                            awaitEachGesture {
                                val firstDown = awaitFirstDown(requireUnconsumed = false)
                                var multiTouch = false
                                pathCache.resetActive()

                                fun mapPoint(screenPos: Offset): NormPoint? {
                                    val bmp = bitmap ?: return null
                                    val cx = viewport.width / 2f
                                    val cy = viewport.height / 2f
                                    val unscaled = Offset(
                                        (screenPos.x - cx - pan.x) / scale + cx,
                                        (screenPos.y - cy - pan.y) / scale + cy,
                                    )
                                    return CrayonMarkupGeometry.screenToNormalized(unscaled, viewport, bmp.width, bmp.height)
                                }

                                mapPoint(firstDown.position)?.let(pathCache::addActivePoint)
                                warning = null

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) break
                                    if (pressed.size >= 2) {
                                        if (!multiTouch) {
                                            multiTouch = true
                                            pathCache.resetActive()
                                        }
                                        val zoomChange = event.calculateZoom()
                                        val panChange = event.calculatePan()
                                        val centroidSize = event.calculateCentroidSize(useCurrent = false)
                                        if (centroidSize > 0f || zoomChange != 1f || panChange != Offset.Zero) {
                                            val nextScale = (scale * zoomChange).coerceIn(1f, 3.5f)
                                            scale = nextScale
                                            pan = if (nextScale <= 1.02f) {
                                                Offset.Zero
                                            } else {
                                                val maxX = viewport.width * (nextScale - 1f) / 2f
                                                val maxY = viewport.height * (nextScale - 1f) / 2f
                                                Offset(
                                                    (pan.x + panChange.x).coerceIn(-maxX, maxX),
                                                    (pan.y + panChange.y).coerceIn(-maxY, maxY),
                                                )
                                            }
                                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                                        }
                                    } else if (!multiTouch) {
                                        val change = pressed.first()
                                        if (change.positionChanged()) {
                                            mapPoint(change.position)?.let(pathCache::addActivePoint)
                                            change.consume()
                                        }
                                    }
                                }
                                if (!multiTouch && pathCache.activePoints.isNotEmpty()) {
                                    redo.clear()
                                    strokes += MarkupStroke(pathCache.finishActive(), penWidth)
                                } else {
                                    pathCache.resetActive()
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (bitmap != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                    translationX = pan.x
                                    translationY = pan.y
                                },
                        ) {
                            Image(
                                bitmap = bitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                            Canvas(Modifier.fillMaxSize()) {
                                // 订阅当前笔的增量版本与已完成列表变化，仅触发 Canvas 重绘而不重组弹窗
                                @Suppress("UNUSED_VARIABLE")
                                val tick = pathCache.activeVersion
                                val vw = size.width
                                val vh = size.height
                                val iw = bitmap.width.toFloat()
                                val ih = bitmap.height.toFloat()
                                if (vw <= 0f || vh <= 0f || iw <= 0f || ih <= 0f) return@Canvas
                                val fit = min(vw / iw, vh / ih)
                                val drawW = iw * fit
                                val drawH = ih * fit
                                val left = (vw - drawW) / 2f
                                val top = (vh - drawH) / 2f
                                val strokePx = 4.5.dp.toPx() / scale.coerceAtLeast(1f)
                                val strokeStyle = pathCache.strokeFor(strokePx * penWidth)

                                pathCache.syncGeometry(left, top, drawW, drawH, strokes)

                                for (i in strokes.indices) {
                                    val cached = pathCache.completedPaths[i]
                                    if (cached != null) {
                                        drawPath(path = cached, color = RedCrayonStrokeColor, style = pathCache.strokeFor(strokePx * strokes[i].widthFactor))
                                    } else {
                                        val pts = strokes[i].points
                                        if (pts.size == 1) {
                                            val p = pts[0]
                                            drawCircle(
                                                color = RedCrayon,
                                                radius = strokePx * strokes[i].widthFactor * 0.9f,
                                                center = Offset(left + p.x * drawW, top + p.y * drawH),
                                            )
                                        }
                                    }
                                }
                                val active = pathCache.activePoints
                                if (active.size == 1) {
                                    val p = active[0]
                                    drawCircle(
                                        color = RedCrayon,
                                        radius = strokePx * penWidth * 0.9f,
                                        center = Offset(left + p.x * drawW, top + p.y * drawH),
                                    )
                                } else if (active.size >= 2) {
                                    drawPath(path = pathCache.activePath, color = RedCrayonStrokeColor, style = strokeStyle)
                                }
                            }
                        }
                    }
                }

                // 底栏：极简提示 + 1 行指令输入框 + 提交按钮
                Column(
                    modifier = Modifier
                        .widthIn(max = Space.ContentMaxWidth)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = warning ?: stringResource(R.string.markup_hint),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (warning != null) Color(0xFFFFB3A5) else MarkupFineInk,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(Color(0xFF312824), SketchShapes.Chip)
                                .crayonBorder(SketchShapes.Chip, MarkupInk.copy(alpha = 0.35f), width = 1.dp, seed = 11)
                                .padding(horizontal = 12.dp, vertical = 11.dp),
                        ) {
                            BasicTextField(
                                value = instruction,
                                onValueChange = { if (!submitting) instruction = it },
                                minLines = 2, maxLines = 3,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MarkupInk),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier.fillMaxWidth(),
                                decorationBox = { inner ->
                                    if (instruction.isEmpty()) {
                                        Text(
                                            stringResource(R.string.markup_prompt_hint),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MarkupFineInk.copy(alpha = 0.6f),
                                        )
                                    }
                                    inner()
                                },
                            )
                        }
                        CapsuleButton(
                            text = stringResource(R.string.markup_submit),
                            enabled = canSubmit && !submitting && instruction.isNotBlank(),
                            onClick = {
                                if (strokes.isEmpty()) {
                                    warning = needStrokeText
                                    return@CapsuleButton
                                }
                                submitting = true
                                val snapshotStrokes = strokes.toList()
                                val snapshotInstruction = instruction
                                scope.launch {
                                    val submission = prepareMarkupSubmission(snapshotInstruction, snapshotStrokes) {
                                        renderAnnotatedAttachment(context, image, snapshotStrokes)
                                    }
                                    submitting = false
                                    if (submission == null) warning = exportFailedText
                                    else onSubmit(submission)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkupTopPill(text: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .crayonPressable(
                shape = SketchShapes.Chip,
                background = MarkupInk.copy(alpha = 0.12f),
                onClick = onClick,
                shadow = false,
                borderWidth = 1.dp,
                borderColor = MarkupInk.copy(alpha = 0.45f),
                enabled = enabled,
            )
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = MarkupInk)
    }
}
