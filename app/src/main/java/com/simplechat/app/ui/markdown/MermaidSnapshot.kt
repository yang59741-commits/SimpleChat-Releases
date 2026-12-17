package com.simplechat.app.ui.markdown

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import android.webkit.WebView
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal fun Color.cssHex(): String = "#%06x".format(java.util.Locale.ROOT, toArgb() and 0x00ffffff)

internal data class MermaidPalette(val paper: String, val ink: String, val accent: String, val fill: String)
internal data class MermaidPreviewKey(val code: String, val dark: Boolean, val widthPx: Int, val density: Float, val palette: MermaidPalette)
internal data class MermaidSnapshot(val heightCssPx: Int, val bitmap: ImageBitmap, val bytes: Int, val clipped: Boolean, val svg: String)

internal object MermaidSnapshots : LruCache<MermaidPreviewKey, MermaidSnapshot>(20 * 1024 * 1024) {
    override fun sizeOf(key: MermaidPreviewKey, value: MermaidSnapshot) = value.bytes + value.svg.length * 2
    fun svg(code: String, dark: Boolean, palette: MermaidPalette): String? =
        snapshot().entries.firstOrNull { (key, value) ->
            key.code == code && key.dark == dark && key.palette == palette && value.svg.isNotEmpty()
        }?.value?.svg
}

/** The JS height callback confirms layout. Chromium's visual callback confirms the SVG can be drawn. */
internal suspend fun WebView.captureMermaidPreview(size: IntSize, heightCssPx: Int): MermaidSnapshot? {
    val metadata = previewJavascript("diagramMetadata()")?.let { Json.parseToJsonElement(it) as? kotlinx.serialization.json.JsonObject } ?: return null
    val clipped = metadata["clipped"]?.jsonPrimitive?.booleanOrNull ?: false
    val svg = metadata["svg"]?.jsonPrimitive?.content.orEmpty()
    return suspendCancellableCoroutine { continuation ->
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
                    continuation.resume(MermaidSnapshot(heightCssPx, pixels.asImageBitmap(), pixels.allocationByteCount, clipped, svg))
                }
            }
        })
    }
}
