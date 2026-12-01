package com.simplechat.app.ui.markdown

import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import android.webkit.WebView
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal data class MermaidPreviewKey(val code: String, val dark: Boolean, val widthPx: Int, val density: Float)

internal data class MermaidSnapshot(val heightCssPx: Int, val bitmap: ImageBitmap, val bytes: Int)

internal object MermaidSnapshots : LruCache<MermaidPreviewKey, MermaidSnapshot>(20 * 1024 * 1024) {
    override fun sizeOf(key: MermaidPreviewKey, value: MermaidSnapshot) = value.bytes
}

/** The JS height callback confirms layout. Chromium's visual callback confirms the SVG can be drawn. */
internal suspend fun WebView.captureMermaidPreview(size: IntSize, heightCssPx: Int): MermaidSnapshot? =
    suspendCancellableCoroutine { continuation ->
        postVisualStateCallback(0L, object : WebView.VisualStateCallback() {
            override fun onComplete(requestId: Long) {
                postOnAnimation {
                    if (!continuation.isActive) return@postOnAnimation
                    if (!isAttachedToWindow || width != size.width || height != size.height) {
                        continuation.resume(null)
                        return@postOnAnimation
                    }
                    val pixels = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    draw(Canvas(pixels))
                    continuation.resume(MermaidSnapshot(heightCssPx, pixels.asImageBitmap(), pixels.allocationByteCount))
                }
            }
        })
    }
