package com.simplechat.app.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

internal object MediaImagePayloads {
    private const val REFERENCE_MAX_EDGE = 1536
    private const val REFERENCE_COMPRESS_THRESHOLD_BYTES = 700 * 1024

    fun imageDataUri(image: Attachment): String {
        mediaRequire(image.isImage && !image.isStored && image.data.isNotBlank(), R.string.media_err_image_unloaded)
        MediaApi.decodeAudioOrImage(image.data, MediaApi.MAX_IMAGE)
        return image.toDataUrl()
    }

    /**
     * 上传参考图前做端侧缩放与体积保护：
     * - 不透明大图缩到长边 ≤1536px 压 JPEG，降低移动网超时与流量开销；
     * - 含真实透明通道的 PNG/WebP 保留 PNG Alpha（服务透明贴纸与局部编辑）；
     * - 在纯 JVM 单测环境或小图上自动原样跳过，不破坏合成字节测试。
     */
    internal fun compressReferenceForUpload(image: Attachment, preserveAlpha: Boolean = false): Attachment {
        if (!image.isImage || image.isStored || image.data.isBlank()) return image
        val raw = runCatching { Base64.getDecoder().decode(image.data) }.getOrNull() ?: return image
        val needsResize = max(image.width, image.height) > REFERENCE_MAX_EDGE || raw.size > REFERENCE_COMPRESS_THRESHOLD_BYTES
        if (!needsResize) return image
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
            val longestEdge = max(bounds.outWidth, bounds.outHeight)
            val options = BitmapFactory.Options()
            var sample = 1
            while (longestEdge / sample / 2 >= REFERENCE_MAX_EDGE) sample *= 2
            options.inSampleSize = sample
            val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, options) ?: return image
            try {
                val longest = max(decoded.width, decoded.height)
                val scaled = if (longest > REFERENCE_MAX_EDGE) {
                    val ratio = REFERENCE_MAX_EDGE.toFloat() / longest
                    Bitmap.createScaledBitmap(
                        decoded,
                        (decoded.width * ratio).roundToInt().coerceAtLeast(1),
                        (decoded.height * ratio).roundToInt().coerceAtLeast(1),
                        true,
                    )
                } else {
                    decoded
                }
                try {
                    val keepAlpha = (preserveAlpha && scaled.hasAlpha()) || hasTransparentPixels(scaled)
                    val out = ByteArrayOutputStream()
                    val mime = if (keepAlpha) {
                        scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
                        "image/png"
                    } else {
                        scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)
                        "image/jpeg"
                    }
                    val bytes = out.toByteArray()
                    if (bytes.isEmpty() || (bytes.size >= raw.size && longestEdge <= REFERENCE_MAX_EDGE)) {
                        image
                    } else {
                        image.copy(
                            mime = mime,
                            data = Base64.getEncoder().encodeToString(bytes),
                            width = scaled.width,
                            height = scaled.height,
                        )
                    }
                } finally {
                    if (scaled !== decoded) scaled.recycle()
                }
            } finally {
                decoded.recycle()
            }
        }.getOrDefault(image)
    }

    internal fun hasTransparentPixels(bitmap: Bitmap): Boolean {
        if (!bitmap.hasAlpha()) return false
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return false
        val row = IntArray(w)
        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            if (row.any { (it ushr 24) < 255 }) return true
        }
        return false
    }

    internal fun supportsTransparentOutput(model: String): Boolean =
        model.substringBeforeLastVersion() !in setOf("doubao-seedream-5-0-lite", "doubao-seedream-4-5", "doubao-seedream-4-0")

    internal fun supportsTransparentOutput(config: MediaConfig): Boolean = when (config.imageProtocol) {
        ImageProtocol.SILICONFLOW, ImageProtocol.QWEN -> false
        ImageProtocol.SEEDREAM -> supportsTransparentOutput(config.imageModel)
        ImageProtocol.OPENAI -> true
    }

    internal fun requiresSingleTransparentReference(model: String): Boolean =
        model.substringBeforeLastVersion() in setOf("doubao-seedream-5-0-pro", "doubao-seedream-5-0-flash")

    internal fun validateTransparentInput(config: MediaConfig, options: ImageOptions, references: List<Attachment>): Boolean {
        if (!options.transparent) return false
        return when {
            // The single-PNG requirement only applies on the official Ark service.
            config.isArkImageEndpoint && requiresSingleTransparentReference(config.imageModel) -> {
                mediaRequire(references.singleOrNull()?.mime.equals("image/png", ignoreCase = true),
                    R.string.media_err_transparent_reference)
                true
            }
            !supportsTransparentOutput(config) -> mediaError(R.string.media_err_transparent_model)
            else -> false
        }
    }

    /**
     * 一张参考图发字符串（与旧请求逐字节一致），多张发数组。
     *
     * 严格遵循 Seedream 5.5 兼容约束：仅透传支持的字段（`background="transparent"` 按需下发），
     * 绝不向 `doubao-seedream-5-5*` 附加 `stream` / `sequential_image_generation` / `web_search`。
     */
    internal fun imageBody(
        config: MediaConfig,
        prompt: String,
        references: List<Attachment>,
        options: ImageOptions,
    ): JsonObject {
        mediaRequire(references.size <= MediaApi.MAX_REFERENCES, R.string.media_err_too_many_references)
        var totalRefBytes = 0L
        val uris = references.map { ref ->
            val uri = imageDataUri(ref)
            totalRefBytes += (ref.data.length.toLong() * 3L) / 4L
            mediaRequire(totalRefBytes <= MediaApi.MAX_TOTAL_REFERENCE_BYTES, R.string.media_err_payload_too_big)
            uri
        }
        return imageGenerationBody(config.imageProtocol, config.imageModel, prompt, uris, options)
    }
}
