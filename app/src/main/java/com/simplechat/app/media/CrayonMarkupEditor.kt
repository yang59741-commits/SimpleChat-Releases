package com.simplechat.app.media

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
import com.simplechat.app.ui.chat.rememberAttachmentImage
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import kotlin.math.min
import kotlinx.coroutines.launch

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
