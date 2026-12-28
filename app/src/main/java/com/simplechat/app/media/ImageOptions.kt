package com.simplechat.app.media

import com.simplechat.app.data.Attachment
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Seedream 5.5 兼容的安全 2K 画幅预设（像素总数均 ≥ 3,686,400 且为 64 倍数）。
 */
@Serializable
enum class ImageAspectPreset(
    val apiLabel: String,
    val seedreamSize: String,
    val ratio: Float,
) {
    AUTO("auto", "2K", 1f),
    SQUARE_1_1("1:1", "2048x2048", 1f),
    PORTRAIT_3_4("3:4", "1728x2304", 3f / 4f),
    WALLPAPER_9_16("9:16", "1440x2560", 9f / 16f),
    LANDSCAPE_4_3("4:3", "2304x1728", 4f / 3f),
    LANDSCAPE_16_9("16:9", "2560x1440", 16f / 9f),
    ;

    companion object {
        fun fromLabel(raw: String?): ImageAspectPreset {
            val normalized = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.apiLabel == normalized } ?: AUTO
        }
    }
}

/**
 * 生图请求的可选项。默认值与既有行为一致：2K、带 AI 水印、普通底色。
 *
 * @property size `2K` 这类档位，或 `宽x高` 的像素值（如竖屏壁纸 `1440x2560`）。
 * @property watermark 是否保留 AI 生成水印。
 * @property transparent 为 true 时请求原生透明底 RGBA PNG（Seedream 5.5 `background: "transparent"`）。
 * @property aspectRatio 语义画幅标签（`""` / `"1:1"` / `"3:4"` / `"9:16"` / `"4:3"` / `"16:9"`）。
 */
@Serializable
data class ImageOptions(
    val size: String = "2K",
    val watermark: Boolean = true,
    val transparent: Boolean = false,
    val aspectRatio: String = "",
) {
    val preset: ImageAspectPreset
        get() = if (aspectRatio.isNotBlank()) ImageAspectPreset.fromLabel(aspectRatio)
        else ImageAspectPreset.entries.firstOrNull { it != ImageAspectPreset.AUTO && it.seedreamSize.equals(size, ignoreCase = true) }
            ?: ImageAspectPreset.AUTO

    val effectiveSize: String
        get() = if (size.isNotBlank() && size != "2K") size
        else if (aspectRatio.isNotBlank()) ImageAspectPreset.fromLabel(aspectRatio).seedreamSize
        else "2K"

    val placeholderAspectRatio: Float
        get() {
            val parts = effectiveSize.lowercase().split('x')
            if (parts.size == 2) {
                val w = parts[0].toFloatOrNull()
                val h = parts[1].toFloatOrNull()
                if (w != null && h != null && h > 0f) return (w / h).coerceIn(0.45f, 2.2f)
            }
            return preset.ratio
        }

    companion object {
        fun fromPreset(
            preset: ImageAspectPreset,
            watermark: Boolean = true,
            transparent: Boolean = false,
        ): ImageOptions = ImageOptions(
            size = preset.seedreamSize,
            watermark = watermark,
            transparent = transparent,
            aspectRatio = if (preset == ImageAspectPreset.AUTO) "" else preset.apiLabel,
        )

        /** Only the official Ark endpoint is covered by its public price list. */
        fun pricingModel(config: MediaConfig): String = if (config.isArkImageEndpoint) config.imageModel else ""

        /** Estimated single-image price in fen, or -1 when the model has no known rate. */
        fun estimatedCostFen(referenceCount: Int, options: ImageOptions = ImageOptions(),
            model: String = "doubao-seedream-5-5", output: Attachment? = null): Int {
            val refs = referenceCount.coerceIn(0, MediaApi.MAX_REFERENCES)
            val size = options.effectiveSize.lowercase()
            val pixels = if (output != null && output.width > 0 && output.height > 0) {
                output.width.toLong() * output.height
            } else when (size) {
                "1k" -> 1024L * 1024
                "1.5k" -> 1536L * 1536
                "2k" -> 2048L * 2048
                else -> {
                    val width = size.substringBefore('x', "").toIntOrNull() ?: return -1
                    val height = size.substringAfter('x', "").toIntOrNull() ?: return -1
                    if (width <= 0 || height <= 0) return -1
                    width.toLong() * height
                }
            }
            return when (model.substringBeforeLastVersion()) {
                "doubao-seedream-5-5" -> when {
                    pixels <= 2_610_000 -> 13
                    pixels <= 4_630_000 -> 23
                    pixels <= 8_300_000 -> 52
                    else -> return -1
                } + refs * 5
                "doubao-seedream-5-0-pro" -> (if (pixels <= 2_610_000) 30 else 60) + (refs - 1).coerceAtLeast(0) * 2
                "doubao-seedream-5-0-flash" -> 12
                "doubao-seedream-5-0-lite" -> 22
                "doubao-seedream-4-5" -> 25
                "doubao-seedream-4-0" -> 20
                else -> -1
            }
        }
    }
}

internal val MediaConfig.isArkImageEndpoint: Boolean
    get() {
        val url = imageBaseUrl.toHttpUrlOrNull() ?: return false
        return url.isHttps && url.port == 443 && url.host == "ark.cn-beijing.volces.com"
    }

internal fun String.substringBeforeLastVersion(): String = trim().replace(Regex("-[0-9]{6}$"), "")
