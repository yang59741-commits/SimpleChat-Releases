package com.simplechat.app.zine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.simplechat.app.App
import com.simplechat.app.medication.LocalMedicationPrivacy
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.common.asLoadedImage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val ZineImageCacheBytes = 16 * 1024 * 1024 // 16 MB

private val ZineImageCache: LruCache<String, ImageBitmap>? by lazy {
    runCatching {
        object : LruCache<String, ImageBitmap>(ZineImageCacheBytes) {
            override fun sizeOf(key: String, value: ImageBitmap): Int =
                value.asAndroidBitmap().allocationByteCount.coerceAtLeast(1)
        }
    }.getOrNull()
}

/** 释放周刊封面与拍立得内存缓存（供 `App.onTrimMemory` 调用）。 */
fun clearZineImageCache() {
    runCatching { ZineImageCache?.evictAll() }
}

/** 按文件名清理所有档位和隐私状态下的周刊图片缓存（在纯 JVM 单测环境安全无操作）。 */
internal fun evictZineImage(fileName: String) {
    if (fileName.isBlank()) return
    runCatching {
        val cache = ZineImageCache ?: return
        val prefix = "$fileName@"
        cache.snapshot().keys.forEach { key ->
            if (key.startsWith(prefix)) cache.remove(key)
        }
    }
}

internal fun bucketMaxEdge(maxEdge: Int): Int = when {
    maxEdge <= 480 -> 480
    maxEdge <= 1200 -> 1200
    else -> 1920
}

internal fun computeSampleSize(outWidth: Int, outHeight: Int, maxEdge: Int): Int {
    if (outWidth <= 0 || outHeight <= 0) return 0
    val longest = maxOf(outWidth, outHeight)
    val target = maxEdge.coerceAtLeast(1)
    var sample = 1
    while (sample <= Int.MAX_VALUE / 2 && longest / (sample * 2) >= target) {
        sample *= 2
    }
    return sample
}

/** 从 zineDir / rewardDir / medicationPhotoDir 中异步安全解码并缓存为 `ImageBitmap`（带采样防 OOM）。 */
@Composable
internal fun rememberZineImage(fileName: String?, maxEdge: Int = 960): ImageBitmap? =
    rememberZineImageState(fileName, maxEdge).bitmapOrNull

@Composable
internal fun rememberZineImageState(fileName: String?, maxEdge: Int = 960): LoadedImage {
    val context = LocalContext.current
    val privateCheckIns = LocalMedicationPrivacy.current
    val bucket = bucketMaxEdge(maxEdge)
    val cacheKey = if (!fileName.isNullOrBlank()) "$fileName@$bucket@$privateCheckIns" else null
    val cached = remember(cacheKey) { cacheKey?.let { runCatching { ZineImageCache?.get(it) }.getOrNull() } }
    var image by remember(cacheKey) {
        mutableStateOf<LoadedImage>(
            when {
                cacheKey == null -> LoadedImage.Missing
                cached != null -> LoadedImage.Ready(cached)
                else -> LoadedImage.Loading
            },
        )
    }
    LaunchedEffect(cacheKey) {
        if (fileName.isNullOrBlank() || cacheKey == null) {
            image = LoadedImage.Missing
            return@LaunchedEffect
        }
        val hit = runCatching { ZineImageCache?.get(cacheKey) }.getOrNull()
        if (hit != null) {
            image = LoadedImage.Ready(hit)
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) {
            val container = (context.applicationContext as App).container
            val file = ZinePosterRenderer.resolveImageFile(
                name = fileName,
                zineStore = container.zineStore,
                rewardStore = container.rewardStore,
                medicationStore = container.medicationStore,
                allowProof = !privateCheckIns,
            ) ?: return@withContext null
            decodeSampledFile(file, bucket)?.apply { prepareToDraw() }?.asImageBitmap()
        }
        if (decoded != null) {
            val bytes = decoded.asAndroidBitmap().allocationByteCount
            if (bytes <= ZineImageCacheBytes / 2) {
                runCatching { ZineImageCache?.put(cacheKey, decoded) }
            }
        }
        image = decoded.asLoadedImage()
    }
    return image
}

/** 从 zineDir / rewardDir / medicationPhotoDir 中异步安全解码本地图片（复用进程级 `LruCache<String, ImageBitmap>`）。 */
@Composable
internal fun rememberZineImageBitmap(fileName: String?, maxEdge: Int = 960): Bitmap? =
    rememberZineImage(fileName, maxEdge)?.asAndroidBitmap()

internal fun decodeSampledFile(file: File, maxEdge: Int): Bitmap? {
    if (!file.isFile) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    val sample = computeSampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
    if (sample <= 0) return null
    return runCatching {
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()
}
