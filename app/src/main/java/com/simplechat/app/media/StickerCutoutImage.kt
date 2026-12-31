package com.simplechat.app.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.simplechat.app.data.ApiImage
import com.simplechat.app.data.Attachment
import java.io.ByteArrayOutputStream
import java.util.Base64

/** 未声明透明输出能力的兼容模型使用纯底，避免把不支持的透明参数送到付费接口。 */
internal fun MediaConfig.stickerExtractionOptions(): ImageOptions {
    val transparent = when (imageProtocol) {
        ImageProtocol.SEEDREAM -> MediaImagePayloads.supportsTransparentOutput(this) &&
            !MediaApi.requiresSingleTransparentReference(imageModel)
        ImageProtocol.OPENAI -> imageModel.startsWith("gpt-image-1")
        ImageProtocol.QWEN, ImageProtocol.SILICONFLOW -> false
    }
    return ImageOptions(size = "2048x2048", watermark = false, transparent = transparent)
}

internal fun stickerExtractionPrompt(transparent: Boolean): String {
    val background = if (transparent) "纯透明背景" else "主体四周完整留出纯白背景，轮廓清晰，不要阴影或透明棋盘格"
    return "完整保留图1中的主体角色或核心物件与表情动作，抠出干净完整的手账贴纸主体，$background，不要任何多余背景或文字水印，构图居中完整不裁边。"
}

/** 只接收刚完成的绘图结果，保留原生透明图及无法识别的原件。 */
internal fun cutOutGeneratedSticker(image: Attachment): Attachment {
    if (image.isStored || !image.isImage) return image
    val bytes = Base64.getDecoder().decode(image.data)
    when (ApiImage.detect(bytes)) {
        ApiImage.Format.JPEG, ApiImage.Format.PNG, ApiImage.Format.WEBP -> Unit
        else -> return image
    }
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    if (options.outWidth <= 0 || options.outHeight <= 0) return image
    // 常规 1K、2K 保留原尺寸。更大的画布先采样，限制位图与蒙版同时驻留的内存。
    var sample = 1
    while (options.outWidth.toLong() / sample * (options.outHeight / sample) > 4_630_000) sample *= 2
    options.inJustDecodeBounds = false
    options.inSampleSize = sample
    options.inMutable = true
    options.inPreferredConfig = Bitmap.Config.ARGB_8888
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return image
    try {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        if (!cutOutStickerBackground(pixels, width, height)) return image
        bitmap.setHasAlpha(true)
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        val png = ByteArrayOutputStream().use { output ->
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) return image
            output.toByteArray()
        }
        return image.copy(
            name = image.name.substringBeforeLast('.') + ".png",
            mime = "image/png",
            data = Base64.getEncoder().encodeToString(png),
            width = width,
            height = height,
            byteCount = png.size,
        )
    } finally {
        bitmap.recycle()
    }
}
