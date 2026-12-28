package com.simplechat.app.stickers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.media.MediaApi
import java.io.ByteArrayOutputStream
import java.util.Base64

internal fun generatedStickerPng(
    context: Context,
    image: Attachment,
    edge: Int,
    formatOpaque: (Bitmap) -> Bitmap,
): ByteArray {
    require(image.isImage) { "Expected a sticker image" }
    val bytes = if (image.isStored) {
        requireNotNull(AttachmentFiles.resolveFile(context, image)) { "Sticker image missing" }.readBytes()
    } else {
        Base64.getMimeDecoder().decode(image.data)
    }
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    require(options.outWidth > 0 && options.outHeight > 0) { "Invalid sticker image" }
    options.inSampleSize = Integer.highestOneBit(maxOf(options.outWidth, options.outHeight) / edge).coerceAtLeast(1)
    options.inJustDecodeBounds = false
    val source = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
    try {
        val result = if (MediaApi.hasTransparentPixels(source)) fitTransparentSticker(source, edge) else formatOpaque(source)
        try {
            return ByteArrayOutputStream().use { output ->
                check(result.compress(Bitmap.CompressFormat.PNG, 100, output)) { "Sticker encoding failed" }
                output.toByteArray()
            }
        } finally {
            if (result !== source) result.recycle()
        }
    } finally {
        source.recycle()
    }
}

/** 模型生成的白边是原图的一部分。等比例放到透明画布，保留非方形主体的完整轮廓。 */
private fun fitTransparentSticker(source: Bitmap, edge: Int): Bitmap {
    if (source.width == edge && source.height == edge) return source
    val scale = edge.toFloat() / maxOf(source.width, source.height)
    val left = (edge - source.width * scale) / 2
    val top = (edge - source.height * scale) / 2
    val target = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
    Canvas(target).drawBitmap(source, null, RectF(left, top, edge - left, edge - top), Paint(Paint.FILTER_BITMAP_FLAG))
    return target
}
