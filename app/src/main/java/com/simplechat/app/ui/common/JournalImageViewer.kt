package com.simplechat.app.ui.common

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.simplechat.app.R

private val ViewerPaper = Color(0xFF211B18)
private val ViewerInk = Color(0xFFFFF3DF)
private val ViewerFineInk = Color(0xFFDED0BE)

/** Shared frame for images and their context-specific actions. The page owns its image decoding. */
@Composable
internal fun JournalImageViewer(
    title: String,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    count: String? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    zoomState: MutableFloatState = rememberSaveable { mutableFloatStateOf(1f) },
    content: @Composable BoxScope.(Float) -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val zoomed = zoomState.floatValue > 1.02f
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

        CompositionLocalProvider(LocalContentColor provides ViewerInk) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ViewerPaper)
                    .windowInsetsPadding(WindowInsets.safeDrawing),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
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
                Box(
                    modifier = Modifier.weight(1f).widthIn(max = Space.ContentMaxWidth).fillMaxWidth().clipToBounds(),
                    contentAlignment = Alignment.Center,
                ) {
                    content(zoomState.floatValue)
                }
                if (footer != null) {
                    CompositionLocalProvider(LocalContentColor provides ViewerFineInk) {
                        Column(
                            modifier = Modifier.widthIn(max = Space.ContentMaxWidth).fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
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
 * 共享可缩放看图画布：
 * - 真双指捏合缩放（1x–4x）、放大后拖拽平移、双击 1x ⇄ 2.2x 切换；
 * - 1x 态不吞单指水平滑移，与 `HorizontalPager` 翻页零手势冲突；
 * - 传入 [originalBitmap] 时，**长按画面任意处瞬时透视修改前原图**（带「原图」小邮戳与轻震），松手立即恢复。
 */
@Composable
internal fun ZoomableViewerSurface(
    bitmap: ImageBitmap,
    contentDescription: String,
    zoomState: MutableFloatState,
    originalBitmap: ImageBitmap? = null,
    onSingleTap: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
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
            .pointerInput(originalBitmap, onSingleTap, zoomState) {
                detectTapGestures(
                    onTap = { if (scale <= 1.02f) onSingleTap?.invoke() },
                    onDoubleTap = {
                        if (scale > 1.15f) {
                            scale = 1f
                            pan = Offset.Zero
                        } else {
                            scale = 2.2f
                            pan = Offset.Zero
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
                                scale = nextScale
                                pan = clampPan(pan + panChange, nextScale)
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
                },
        )
        if (peekingOriginal && originalBitmap != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(16.dp)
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
