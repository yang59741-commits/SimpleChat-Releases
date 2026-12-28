package com.simplechat.app.ui.chat

import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.common.asLoadedImage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

// ══════════════════════════════════════════════════════════
//  解码
// ══════════════════════════════════════════════════════════

private object AttachmentImageCache {
    private const val MaxBytes = 24 * 1024 * 1024
    private val cache = object : LruCache<String, ImageBitmap>(MaxBytes) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.width * value.height * 4).coerceAtLeast(1)
    }

    init {
        AttachmentFiles.onFileDeleted = ::evictByPath
    }

    fun keyOf(attachment: Attachment, variant: String): String =
        if (attachment.isStored) {
            "path:${attachment.path}@$variant"
        } else {
            val data = attachment.data
            val head = if (data.length <= 24) data.hashCode() else data.substring(0, 24).hashCode()
            val tail = if (data.length <= 24) head else data.substring(data.length - 24).hashCode()
            "inline:${data.length}:${data.hashCode()}:$head:$tail@$variant"
        }

    fun get(key: String): ImageBitmap? = cache.get(key)

    fun put(key: String, bitmap: ImageBitmap) {
        cache.put(key, bitmap)
    }

    fun evictByPath(path: String) {
        val prefix = "path:$path@"
        val keys = runCatching { cache.snapshot().keys }.getOrNull() ?: return
        for (key in keys) {
            if (key.startsWith(prefix)) cache.remove(key)
        }
    }

    fun clear() {
        runCatching { cache.evictAll() }
    }
}

/** 释放进程级附件图片解码缓存（供 `App.onTrimMemory` 与清理流程调用）。 */
fun clearAttachmentImageCache() {
    AttachmentImageCache.clear()
}

/**
 * 按需解码，**按显示尺寸采样**并命中进程级字节预算 LRU 缓存。
 *
 * 首次组合优先同步读取缓存避免滚出滚回闪烁；未命中时在 IO 线程直接流式降采样落盘文件。
 */
@Composable
fun rememberAttachmentImage(attachment: Attachment, targetPx: Int): ImageBitmap? =
    rememberAttachmentImageState(attachment, targetPx).bitmapOrNull

@Composable
internal fun rememberAttachmentImageState(attachment: Attachment, targetPx: Int): LoadedImage {
    val context = LocalContext.current
    val safeTargetPx = targetPx.coerceAtLeast(1)
    return rememberAttachmentThumbnail(attachment, safeTargetPx.toString(), Dispatchers.IO) {
        val stored = if (attachment.isStored) {
            AttachmentFiles.resolveFile(context, attachment)?.let { decodeSampledFile(it.absolutePath, safeTargetPx) }
        } else null
        stored ?: if (attachment.data.isNotEmpty()) {
            runCatching { Base64.decode(attachment.data, Base64.NO_WRAP) }.getOrNull()
                ?.let { decodeSampledBytes(it, safeTargetPx) }
        } else null
    }
}

/** 图片和胶片条共享同一份内存预算，删除附件时一并失效。 */
@Composable
internal fun rememberAttachmentThumbnail(
    attachment: Attachment,
    variant: String,
    dispatcher: CoroutineDispatcher,
    load: suspend () -> ImageBitmap?,
): LoadedImage {
    val cacheKey = remember(attachment.path, attachment.data, variant) {
        AttachmentImageCache.keyOf(attachment, variant)
    }
    var state by remember(cacheKey) {
        mutableStateOf<LoadedImage>(AttachmentImageCache.get(cacheKey)?.let(LoadedImage::Ready) ?: LoadedImage.Loading)
    }
    if (state == LoadedImage.Loading) {
        LaunchedEffect(cacheKey) {
            state = withContext(dispatcher) {
                AttachmentImageCache.get(cacheKey) ?: load()?.also { AttachmentImageCache.put(cacheKey, it) }
            }.asLoadedImage()
        }
    }
    return state
}

private fun sampleSizeFor(outWidth: Int, outHeight: Int, targetPx: Int): Int {
    val safeTarget = targetPx.coerceAtLeast(1)
    var sample = 1
    var longest = max(outWidth, outHeight)
    while (longest / 2 >= safeTarget) {
        sample *= 2
        longest /= 2
    }
    return sample
}

private fun decodeSampledFile(filePath: String, targetPx: Int): ImageBitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(filePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, targetPx)
    }
    BitmapFactory.decodeFile(filePath, options)?.asImageBitmap()
}.getOrNull()

private fun decodeSampledBytes(bytes: ByteArray, targetPx: Int): ImageBitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, targetPx)
    }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
}.getOrNull()
