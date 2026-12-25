package com.simplechat.app.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R

internal val ViewerPaper = Color(0xFF211B18)
internal val ViewerInk = Color(0xFFFFF3DF)
internal val ViewerFineInk = Color(0xFFDED0BE)

/** Shared frame for images and their context-specific actions. The page owns its image decoding. */
@Composable
internal fun JournalImageViewer(
    title: String,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    count: String? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    zoomState: MutableFloatState = rememberSaveable { mutableFloatStateOf(1f) },
    content: @Composable ViewerImageScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val zoomed = zoomState.floatValue > 1.02f
        ApplyDialogSystemBars(dark = true)
        var chromeVisible by rememberSaveable { mutableStateOf(true) }
        val imageScope = remember(zoomState) { ViewerImageScope(zoomState, { chromeVisible = !chromeVisible }) }
        CompositionLocalProvider(LocalContentColor provides ViewerInk) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ViewerPaper)
                    .windowInsetsPadding(WindowInsets.safeDrawing),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (chromeVisible) Row(
                    modifier = Modifier.widthIn(max = Space.ContentMaxWidth).fillMaxWidth().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconCircleButton(
                        icon = AppIcons.Close,
                        contentDescription = stringResource(R.string.action_close),
                        onClick = onDismiss,
                        size = 48.dp,
                        iconSize = 22.dp,
                        tint = ViewerInk,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() },
                        )
                        if (subtitle != null) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = ViewerFineInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (count != null) {
                        Text(count, style = MaterialTheme.typography.labelMedium, color = ViewerFineInk)
                    }
                    IconCircleButton(
                        icon = AppIcons.ImageZoom,
                        contentDescription = stringResource(
                            if (zoomed) R.string.v3_viewer_fit else R.string.v3_viewer_zoom,
                        ),
                        onClick = { zoomState.floatValue = if (zoomed) 1f else 2.2f },
                        size = 48.dp,
                        iconSize = 22.dp,
                        tint = ViewerInk,
                    )
                }
                ViewerStage(
                    zoomed = zoomed,
                    onDismiss = onDismiss,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    imageScope.content()
                }
                if (chromeVisible && footer != null) {
                    CompositionLocalProvider(LocalContentColor provides ViewerFineInk) {
                        val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
                        Column(
                            modifier = Modifier.widthIn(max = Space.ContentMaxWidth).fillMaxWidth()
                                .heightIn(max = windowHeight * 0.33f)
                                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            content = footer,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 全屏悬浮看图框架：图片通屏铺满，顶栏与底栏以渐变条浮在画面上方，
 * 单击画面平滑显隐工具栏，下拉关闭，双指捏合 / 双击缩放，长按可透视原图。
 */
@Composable
internal fun FloatingImageViewer(
    onDismiss: () -> Unit,
    chromeVisible: Boolean,
    onToggleChrome: () -> Unit,
    zoomState: MutableFloatState = rememberSaveable { mutableFloatStateOf(1f) },
    topBar: (@Composable () -> Unit)? = null,
    bottomBar: (@Composable () -> Unit)? = null,
    overlay: (@Composable BoxScope.() -> Unit)? = null,
    content: @Composable ViewerImageScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val zoomed = zoomState.floatValue > 1.02f
        val motion = rememberMotionEnabled()
        val latestToggleChrome by rememberUpdatedState(onToggleChrome)
        val imageScope = remember(zoomState) {
            ViewerImageScope(
                zoom = zoomState,
                toggleChrome = { latestToggleChrome() },
                floatingChrome = true,
            )
        }
        val chromeEnter = remember(motion) { if (motion) fadeIn(tween(160)) else EnterTransition.None }
        val chromeExit = remember(motion) { if (motion) fadeOut(tween(160)) else ExitTransition.None }
        ApplyDialogSystemBars(dark = true)
        CompositionLocalProvider(LocalContentColor provides ViewerInk) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ViewerPaper),
            ) {
                ViewerStage(
                    zoomed = zoomed,
                    onDismiss = onDismiss,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    imageScope.content()
                }
                if (topBar != null) {
                    AnimatedVisibility(
                        visible = chromeVisible,
                        enter = chromeEnter,
                        exit = chromeExit,
                        modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
                    ) {
                        topBar()
                    }
                }
                if (bottomBar != null) {
                    AnimatedVisibility(
                        visible = chromeVisible,
                        enter = chromeEnter,
                        exit = chromeExit,
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                    ) {
                        bottomBar()
                    }
                }
                overlay?.invoke(this)
            }
        }
    }
}

@Composable
private fun ViewerStage(
    zoomed: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    var pull by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val motion = rememberMotionEnabled()
    val latestDismiss by rememberUpdatedState(onDismiss)
    val drag = rememberDraggableState { delta -> pull = (pull + delta).coerceAtLeast(0f) }
    LaunchedEffect(zoomed) {
        if (zoomed && pull != 0f) pull = 0f
    }
    Box(
        modifier = modifier
            .clipToBounds()
            .draggable(
                state = drag,
                orientation = Orientation.Vertical,
                enabled = !zoomed,
                onDragStopped = { velocity ->
                    if (pull > with(density) { 96.dp.toPx() } ||
                        (pull > with(density) { 24.dp.toPx() } && velocity > with(density) { 900.dp.toPx() })
                    ) {
                        latestDismiss()
                    } else if (motion) {
                        animate(pull, 0f, animationSpec = tween(150)) { value, _ -> pull = value }
                    } else {
                        pull = 0f
                    }
                },
            )
            .graphicsLayer { translationY = pull },
        contentAlignment = Alignment.Center,
        content = content,
    )
}

internal sealed interface LoadedImage {
    data object Loading : LoadedImage
    data class Ready(val bitmap: ImageBitmap) : LoadedImage
    data object Missing : LoadedImage

    val bitmapOrNull: ImageBitmap? get() = (this as? Ready)?.bitmap
}

internal fun ImageBitmap?.asLoadedImage(): LoadedImage = this?.let(LoadedImage::Ready) ?: LoadedImage.Missing

internal class ViewerImageScope(
    private val zoom: MutableFloatState,
    private val toggleChrome: () -> Unit,
    private val floatingChrome: Boolean = false,
) {
    @Composable
    fun Picture(
        image: LoadedImage,
        description: String,
        original: ImageBitmap? = null,
        missingAction: (@Composable () -> Unit)? = null,
    ) {
        when (image) {
            LoadedImage.Loading -> CircularProgressIndicator(color = ViewerInk)
            LoadedImage.Missing -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.viewer_image_missing), color = ViewerFineInk)
                missingAction?.invoke()
            }
            is LoadedImage.Ready -> ZoomableViewerSurface(
                bitmap = image.bitmap,
                contentDescription = description,
                zoomState = zoom,
                originalBitmap = original,
                onSingleTap = toggleChrome,
                floatingChrome = floatingChrome,
            )
        }
    }
}

/** Translation needed to keep a point of the image under the same finger during a zoom. */
internal fun anchoredZoomPan(pan: Offset, anchor: Offset, viewport: IntSize, ratio: Float): Offset {
    val fromCenter = anchor - Offset(viewport.width / 2f, viewport.height / 2f)
    return fromCenter + (pan - fromCenter) * ratio
}

/**
 * 共享可缩放看图画布：
 * - 真双指捏合缩放（1x–4x）、放大后拖拽平移、双击 1x ⇄ 2.2x 切换；
 * - 1x 态不吞单指水平滑移，与 `HorizontalPager` 翻页零手势冲突；
 * - 传入 [originalBitmap] 时，**长按画面任意处瞬时透视修改前原图**（带「原图」小邮戳与轻震），松手立即恢复。
 */
@Composable
private fun ZoomableViewerSurface(
    bitmap: ImageBitmap,
    contentDescription: String,
    zoomState: MutableFloatState,
    originalBitmap: ImageBitmap? = null,
    onSingleTap: (() -> Unit)? = null,
    floatingChrome: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var zoomAnimation by remember { mutableStateOf<Job?>(null) }
    val latestTap by rememberUpdatedState(onSingleTap)
    var scale by zoomState
    var pan by remember { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var peekingOriginal by remember { mutableStateOf(false) }

    LaunchedEffect(scale <= 1.02f) {
        if (scale <= 1.02f) pan = Offset.Zero
    }

    fun clampPan(candidate: Offset, targetScale: Float): Offset {
        if (targetScale <= 1.02f || viewport.width <= 0 || viewport.height <= 0) return Offset.Zero
        val fit = minOf(viewport.width.toFloat() / bitmap.width, viewport.height.toFloat() / bitmap.height)
        val maxX = ((bitmap.width * fit * targetScale - viewport.width) / 2f).coerceAtLeast(0f)
        val maxY = ((bitmap.height * fit * targetScale - viewport.height) / 2f).coerceAtLeast(0f)
        return Offset(candidate.x.coerceIn(-maxX, maxX), candidate.y.coerceIn(-maxY, maxY))
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { viewport = it }
            .pointerInput(originalBitmap, bitmap, zoomState) {
                detectTapGestures(
                    onTap = { latestTap?.invoke() },
                    onDoubleTap = { point ->
                        val from = scale
                        val target = if (from > 1.15f) 1f else 2.2f
                        val start = pan
                        zoomAnimation?.cancel()
                        zoomAnimation = scope.launch {
                            animate(from, target, animationSpec = tween(190)) { value, _ ->
                                scale = value
                                pan = clampPan(anchoredZoomPan(start, point, viewport, value / from), value)
                            }
                        }
                    },
                    onLongPress = if (originalBitmap != null) {
                        {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            peekingOriginal = true
                        }
                    } else null,
                    onPress = {
                        tryAwaitRelease()
                        if (peekingOriginal) peekingOriginal = false
                    },
                )
            }
            .pointerInput(bitmap, zoomState) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    zoomAnimation?.cancel()
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) {
                            if (peekingOriginal) peekingOriginal = false
                            break
                        }
                        if (pressed.size >= 2) {
                            if (peekingOriginal) peekingOriginal = false
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val centroidSize = event.calculateCentroidSize(useCurrent = false)
                            if (centroidSize > 0f || zoomChange != 1f || panChange != Offset.Zero) {
                                val nextScale = (scale * zoomChange).coerceIn(1f, 4f)
                                val anchor = event.calculateCentroid(useCurrent = false)
                                val anchored = anchoredZoomPan(pan, anchor, viewport, nextScale / scale)
                                pan = clampPan(anchored + panChange, nextScale)
                                scale = nextScale
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } else if (scale > 1.02f && !peekingOriginal) {
                            val panChange = event.calculatePan()
                            if (panChange != Offset.Zero) {
                                pan = clampPan(pan + panChange, scale)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val shown = if (peekingOriginal && originalBitmap != null) originalBitmap else bitmap
        Image(
            bitmap = shown,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = pan.x
                    translationY = pan.y
                }
                .transparencyGrid(shown.asAndroidBitmap().hasAlpha(), shown.width.toFloat() / shown.height),
        )
        if (peekingOriginal && originalBitmap != null) {
            val stampPadding = if (floatingChrome) {
                Modifier.statusBarsPadding().padding(top = 64.dp, start = 16.dp)
            } else {
                Modifier.padding(16.dp)
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .then(stampPadding)
                    .background(Color(0xD8211B18), SketchShapes.Chip)
                    .crayonBorder(SketchShapes.Chip, ViewerInk.copy(alpha = 0.7f), width = 1.dp, seed = 5)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(
                    text = stringResource(R.string.viewer_original_stamp),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = ViewerInk,
                )
            }
        }
    }
}
