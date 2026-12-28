package com.simplechat.app.ui.common

import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas as AndroidCanvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint as AndroidPaint
import android.graphics.Shader as AndroidShader
import android.net.Uri
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import java.io.File
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 头像存成多大的正方形。顶栏 76dp、名片 86dp，xxxhdpi 下 344px，512 够用。 */
internal const val AvatarPx = 512

internal fun avatarFile(context: Context) = File(context.filesDir, "assistant/avatar.png")

/** 读一张用户挑的图并裁成居中正方形；读不出来返回 null。 */
internal suspend fun decodeAvatar(context: Context, uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val source: Bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // ImageDecoder 会按 EXIF 转正方向，顺手按短边缩到 2 倍目标尺寸以内，省内存
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                val shortSide = min(info.size.width, info.size.height)
                if (shortSide > AvatarPx * 2) {
                    val scale = AvatarPx * 2f / shortSide
                    decoder.setTargetSize(
                        (info.size.width * scale).toInt().coerceAtLeast(1),
                        (info.size.height * scale).toInt().coerceAtLeast(1),
                    )
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (min(bounds.outWidth, bounds.outHeight) / (sample * 2) >= AvatarPx) sample *= 2
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return@runCatching null
        }
        val side = min(source.width, source.height)
        if (side <= 0) return@runCatching null
        val square = Bitmap.createBitmap(source, (source.width - side) / 2, (source.height - side) / 2, side, side)
        Bitmap.createScaledBitmap(square, AvatarPx, AvatarPx, true)
    }.getOrNull()
}
private val ConversationAvatarRes = intArrayOf(
    R.drawable.assistant_avatar_1,
    R.drawable.assistant_avatar_2,
    R.drawable.assistant_avatar_3,
    R.drawable.assistant_avatar_4,
    R.drawable.assistant_avatar_5,
    R.drawable.assistant_avatar_6,
    R.drawable.assistant_avatar_7,
    R.drawable.assistant_avatar_8,
    R.drawable.assistant_avatar_9,
    R.drawable.assistant_avatar_10,
    R.drawable.assistant_avatar_11,
    R.drawable.assistant_avatar_12,
    R.drawable.assistant_avatar_13,
    R.drawable.assistant_avatar_14,
    R.drawable.assistant_avatar_15,
    R.drawable.assistant_avatar_16,
    R.drawable.assistant_avatar_17,
    R.drawable.assistant_avatar_18,
)

/**
 * 侧边栏会话行自定义头像的进程级预裁圆缓存：
 * 后台按目标像素降采样解码 `CharacterKitStore` 中用户已配置的侧边栏头像集并一次裁成圆形位图，
 * 避免每次开抽屉主线程同步解码，同时去掉列表每行的 `clip(CircleShape)` 路径模板绘制。
 */
internal object ConversationAvatarCache {
    @Volatile
    private var cachedSignature: String = ""

    @Volatile
    private var cachedSizePx: Int = 0

    @Volatile
    private var cached: List<ImageBitmap>? = null

    fun get(signature: String, targetPx: Int): List<ImageBitmap>? =
        if (cachedSizePx == targetPx && cachedSignature == signature) cached else null

    fun loadOrGet(context: Context, signature: String, targetPx: Int): List<ImageBitmap> {
        get(signature, targetPx)?.let { return it }
        val kitStore = CharacterKitStore.get(context)
        val decoded = CharacterAssetSlot.DrawerSlots.mapNotNull { slot ->
            val file = kitStore.slotFile(slot)
            if (file.isFile && file.length() > 0L) decodeCircularFile(file, targetPx) else null
        }.ifEmpty {
            ConversationAvatarRes.map { decodeCircularDrawable(context.resources, it, targetPx) }
        }
        synchronized(this) {
            cachedSignature = signature
            cachedSizePx = targetPx
            cached = decoded
        }
        return decoded
    }

    fun clear() {
        synchronized(this) {
            cachedSignature = ""
            cachedSizePx = 0
            cached = null
        }
        BundledAssistantAvatarCache.clear()
        clearCharacterKitCache()
    }
}

internal val BundledAvatarMaxDisplaySize = 86.dp

/** 内置日/夜主头像与画室画家头像按目标显示尺寸异步降采样并缓存，避免首帧主线程同步全尺寸解码 512×512 webp。 */
internal object BundledAssistantAvatarCache {
    @Volatile private var cachedSizePx: Int = 0
    @Volatile private var dayAvatar: ImageBitmap? = null
    @Volatile private var nightAvatar: ImageBitmap? = null
    @Volatile private var painterAvatar: ImageBitmap? = null

    fun get(night: Boolean, targetPx: Int): ImageBitmap? {
        if (cachedSizePx != targetPx) return null
        return if (night) nightAvatar else dayAvatar
    }

    fun getPainter(targetPx: Int): ImageBitmap? {
        if (cachedSizePx != targetPx) return null
        return painterAvatar
    }

    fun loadOrGet(resources: Resources, night: Boolean, targetPx: Int): ImageBitmap? {
        get(night, targetPx)?.let { return it }
        val resId = if (night) R.drawable.assistant_avatar_night else R.drawable.assistant_avatar_default
        val decoded = decodeSampledResource(resources, resId, targetPx) ?: return null
        synchronized(this) {
            if (cachedSizePx != targetPx) {
                cachedSizePx = targetPx
                dayAvatar = null
                nightAvatar = null
                painterAvatar = null
            }
            if (night) nightAvatar = decoded else dayAvatar = decoded
        }
        return decoded
    }

    fun loadOrGetPainter(resources: Resources, targetPx: Int): ImageBitmap? {
        getPainter(targetPx)?.let { return it }
        val decoded = decodeSampledResource(resources, R.drawable.assistant_avatar_painter, targetPx) ?: return null
        synchronized(this) {
            if (cachedSizePx != targetPx) {
                cachedSizePx = targetPx
                dayAvatar = null
                nightAvatar = null
                painterAvatar = null
            }
            painterAvatar = decoded
        }
        return decoded
    }

    fun clear() {
        synchronized(this) {
            cachedSizePx = 0
            dayAvatar = null
            nightAvatar = null
            painterAvatar = null
        }
    }
}

internal fun decodeSampledResource(resources: Resources, resId: Int, targetPx: Int): ImageBitmap? = runCatching {
    val safeTarget = targetPx.coerceIn(128, AvatarPx)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeResource(resources, resId, bounds)
    var sample = 1
    val shortSide = min(bounds.outWidth, bounds.outHeight)
    while (shortSide > 0 && shortSide / (sample * 2) >= safeTarget * 7 / 8) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    BitmapFactory.decodeResource(resources, resId, options)?.asImageBitmap()
}.getOrNull()

private fun decodeCircularDrawable(resources: Resources, resId: Int, targetPx: Int): ImageBitmap {
    val edge = targetPx.coerceAtLeast(32)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeResource(resources, resId, bounds)
    var sample = 1
    val shortSide = min(bounds.outWidth, bounds.outHeight)
    while (shortSide / (sample * 2) >= edge) sample *= 2
    val raw = BitmapFactory.decodeResource(resources, resId, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888).asImageBitmap()
    return cropCircularAvatar(raw, edge)
}

private fun decodeCircularFile(file: File, targetPx: Int): ImageBitmap? = runCatching {
    val edge = targetPx.coerceAtLeast(32)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    val shortSide = min(bounds.outWidth, bounds.outHeight)
    if (shortSide <= 0) return null
    var sample = 1
    while (shortSide / (sample * 2) >= edge) sample *= 2
    val raw = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return null
    cropCircularAvatar(raw, edge)
}.getOrNull()

private fun cropCircularAvatar(raw: Bitmap, edge: Int): ImageBitmap {
    val output = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(output)
    val scale = edge.toFloat() / min(raw.width, raw.height).coerceAtLeast(1)
    val dx = (edge - raw.width * scale) / 2f
    val dy = (edge - raw.height * scale) / 2f
    val shader = BitmapShader(raw, AndroidShader.TileMode.CLAMP, AndroidShader.TileMode.CLAMP).apply {
        setLocalMatrix(Matrix().apply {
            setScale(scale, scale)
            postTranslate(dx, dy)
        })
    }
    val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG).apply {
        this.shader = shader
    }
    val r = edge / 2f
    canvas.drawCircle(r, r, r, paint)
    raw.recycle()
    return output.asImageBitmap()
}
