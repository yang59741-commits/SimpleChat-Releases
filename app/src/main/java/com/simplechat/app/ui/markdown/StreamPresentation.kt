package com.simplechat.app.ui.markdown

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Trace
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.ceil
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

internal fun frameBudgetMs(refreshRate: Float?): Long =
    if (refreshRate != null && refreshRate.isFinite() && refreshRate > 0f) {
        (1_000f / refreshRate).toLong().coerceAtLeast(1L)
    } else {
        16L
    }

/**
 * 自适应冷却的上限。
 *
 * 只有"文档大到渲染一次要几百毫秒"才会碰到（几万字 + 表格 + 代码块）。
 * 那时宁可一秒只更新两次，也比每一帧都超时、整屏卡死要好。
 */
private const val MaxCooldownMs = 2_000L

/** Cool down only when the measured work exceeds the frame budget. */
internal fun adaptiveCooldownMs(frameCostMs: Long, budgetMs: Long): Long {
    val over = frameCostMs - budgetMs
    return if (over <= 0L) 0L else (over * 2).coerceAtMost(MaxCooldownMs)
}

/** 匀速出字的节拍（毫秒）与每拍追赶比例。 */
private const val RevealTickMs = 32L
private const val RevealRatio = 0.3f

internal val LocalStreamPresentation = staticCompositionLocalOf { false }

internal fun nextReveal(shown: String, target: String): String {
    if (target.length <= shown.length || !target.startsWith(shown)) return target
    val backlog = target.length - shown.length
    var end = shown.length + ceil(backlog * RevealRatio).toInt().coerceIn(1, backlog)
    if (end < target.length && target[end - 1].isHighSurrogate() && target[end].isLowSurrogate()) end++
    return if (end == target.length) target else target.substring(0, end)
}

/** Only the frame coroutine observes new packets. Publishing and anchoring precede the same layout. */
@Composable
internal fun <T> rememberStreamPresentation(
    source: androidx.compose.runtime.State<T>,
    advance: (T, T) -> T,
    isUrgent: (T, T) -> Boolean = { _, _ -> false },
    beforeLayout: (() -> Unit)? = null,
): T {
    var shown by remember(source) { mutableStateOf(Snapshot.withoutReadObservation { source.value }) }
    val onBatch by rememberUpdatedState(beforeLayout)
    val latestIsUrgent by rememberUpdatedState(isUrgent)
    val view = LocalView.current
    val window = (view.parent as? DialogWindowProvider)?.window ?: LocalActivity.current?.window
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(source, window, lifecycle, view) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Both the Window listener and the reveal coroutine run on the main thread.
            var workMs = 0L
            val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
                val nanos = metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) +
                    metrics.getMetric(FrameMetrics.DRAW_DURATION) +
                    metrics.getMetric(FrameMetrics.SYNC_DURATION) +
                    metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION)
                workMs = nanos.coerceAtLeast(0L) / 1_000_000
            }
            window?.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper()))
            var tracing = false
            val cookie = System.identityHashCode(source)
            try {
                while (isActive) {
                    if (source.value == shown) snapshotFlow { source.value }.first { it != shown }
                    val frameTime = withFrameNanos { frame ->
                        val target = source.value
                        if (shown != target) {
                            if (!tracing && Build.VERSION.SDK_INT >= 29 && Trace.isEnabled()) {
                                Trace.beginAsyncSection("SimpleChat.streamReveal", cookie)
                                tracing = true
                            }
                            Trace.beginSection("SimpleChat.streamBatch")
                            try {
                                shown = advance(shown, target)
                                onBatch?.invoke()
                            } finally {
                                Trace.endSection()
                            }
                        }
                        frame
                    }
                    val elapsedMs = ((System.nanoTime() - frameTime) / 1_000_000).coerceAtLeast(0)
                    val budgetMs = frameBudgetMs(view.display?.refreshRate)
                    val cooldownMs = (RevealTickMs + adaptiveCooldownMs(workMs, budgetMs) - elapsedMs).coerceAtLeast(0)
                    if (cooldownMs > 0L) {
                        withTimeoutOrNull(cooldownMs) {
                            snapshotFlow { source.value }.first { latestIsUrgent(shown, it) }
                        }
                    }
                }
            } finally {
                if (tracing && Build.VERSION.SDK_INT >= 29) Trace.endAsyncSection("SimpleChat.streamReveal", cookie)
                window?.removeOnFrameMetricsAvailableListener(listener)
            }
        }
    }
    return shown
}
