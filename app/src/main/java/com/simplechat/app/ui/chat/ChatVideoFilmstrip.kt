package com.simplechat.app.ui.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Base64
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// 每段取中点，避开刚起播和收尾处的黑屏。媒体元数据是毫秒，解码器接受微秒。
internal fun filmstripTimesUs(durationMs: Long): LongArray {
    if (durationMs <= 0 || durationMs > Long.MAX_VALUE / 1000) return longArrayOf()
    val durationUs = durationMs * 1000
    return longArrayOf(durationUs / 6, durationUs / 2, durationUs - durationUs / 6)
}

private const val Scale = 3
private const val CellWidth = 96
private const val CellHeight = 48
private const val RepresentativeFrame = -1L

/** 只在本机制作一张缩略图。媒体缺失、容器损坏或系统无法解码时，消息泡显示录像带。 */
internal suspend fun decodeChatFilmstrip(file: File?, inline: String): Bitmap? {
    if (file == null && inline.isEmpty()) return null
    return try {
        val decoder = MediaMetadataRetriever()
        try {
            if (file != null) {
                file.inputStream().use { decoder.setDataSource(it.fd) }
            } else {
                decoder.setDataSource(InlineVideo(Base64.decode(inline, Base64.DEFAULT)))
            }
            val duration = decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            val times = filmstripTimesUs(duration ?: 0L)
            val strip = Bitmap.createBitmap(312 * Scale, 69 * Scale, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(strip).apply { scale(Scale.toFloat(), Scale.toFloat()) }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            drawFilmBorder(canvas, paint)
            var hasFrame = false
            // 流式 WebM 可能没有时长。无法按时间定位时，请系统自行选一帧。
            for ((index, time) in (times + RepresentativeFrame).withIndex()) {
                if (time == RepresentativeFrame && hasFrame) break
                currentCoroutineContext().ensureActive()
                // 不能只取关键帧，短视频的三个位置可能共用同一个关键帧。
                val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    val limit = CellWidth * Scale
                    decoder.getScaledFrameAtTime(time, MediaMetadataRetriever.OPTION_CLOSEST, limit, limit)
                } else {
                    decoder.getFrameAtTime(time, MediaMetadataRetriever.OPTION_CLOSEST)
                } ?: continue
                try {
                    // 先用首张可用画面铺满，再按时间覆盖后面的格子，个别取帧失败也不会留空。
                    val source = centerCrop(frame)
                    val start = if (hasFrame) index else 0
                    for (cell in start until 3) {
                        val left = 8f + cell * 100f
                        val dest = RectF(left, 10.5f, left + CellWidth, 10.5f + CellHeight)
                        canvas.drawBitmap(frame, source, dest, paint)
                    }
                    hasFrame = true
                } finally {
                    frame.recycle()
                }
            }
            strip.takeIf { hasFrame }
        } finally {
            decoder.release()
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        // 部分系统解码器对不支持的文件在 setDataSource 或 getFrameAtTime 直接抛异常。
        null
    }
}

private fun centerCrop(frame: Bitmap): Rect {
    val width = minOf(frame.width, frame.height * CellWidth / CellHeight)
    val height = minOf(frame.height, frame.width * CellHeight / CellWidth).coerceAtLeast(1)
    val x = (frame.width - width) / 2
    val y = (frame.height - height) / 2
    return Rect(x, y, x + width, y + height)
}

private fun drawFilmBorder(canvas: Canvas, paint: Paint) {
    paint.color = 0xFF292B34.toInt()
    canvas.drawRoundRect(1f, 1f, 311f, 68f, 3.5f, 3.5f, paint)
    paint.color = 0xFFEDE6CF.toInt()
    repeat(28) { hole ->
        val x = 4.5f + hole * 11
        canvas.drawRoundRect(x, 3.5f, x + 6, 8f, 1f, 1f, paint)
        canvas.drawRoundRect(x, 61f, x + 6, 65.5f, 1f, 1f, paint)
    }
}

/** 内联备份可直接随机读取，不在缓存目录留下视频副本。 */
private class InlineVideo(private val data: ByteArray) : MediaDataSource() {
    override fun getSize(): Long = data.size.toLong()
    override fun close() = Unit

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (position < 0 || position >= data.size) return -1
        val start = position.toInt()
        val count = minOf(size, data.size - start)
        data.copyInto(buffer, offset, start, start + count)
        return count
    }
}
