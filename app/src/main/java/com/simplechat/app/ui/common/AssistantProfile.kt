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
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.TourLink
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlin.math.min

/*
 * 助手形象：聊天页顶栏中间的头像 + 名字。
 *
 * 名字存在 DataStore；日间主头像存到 filesDir/assistant/avatar.png（与 CharacterKitStore 的 avatar_day.png 同步），
 * 夜间主头像存到 filesDir/character_kit/avatar_night.png（22:00–06:00 自动切换）。
 * 全局形象优先于各独立槽位。未配置时，使用随应用发布的日夜头像和侧栏图。
 */

/** 头像存成多大的正方形。顶栏 76dp、名片 86dp，xxxhdpi 下 344px，512 够用。 */
private const val AvatarPx = 512

private fun avatarFile(context: Context) = File(context.filesDir, "assistant/avatar.png")

/** 全局快捷打开「角色形象与画风工坊」的回调（由 RootScreen 提供，方便从名片 / 头像弹窗直达）。 */
val LocalOpenCharacterStudio = staticCompositionLocalOf<(() -> Unit)?> { null }

/** 读一张用户挑的图并裁成居中正方形；读不出来返回 null。 */
private suspend fun decodeAvatar(context: Context, uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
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

/**
 * 当前的助手名字与头像。[avatar] 为 null 表示自定义头像还在读，先只画底色。
 *
 * @property bundledAvatar 用的是内置头像（没自定义过）。侧边栏据此决定要不要给每个对话轮换内置头像。
 * @property ready 配置已从 DataStore 读出，且（若设置了自定义头像）已完成当前版本的首次解码尝试。
 */
@Immutable
data class AssistantProfile(
    val name: String,
    val avatar: ImageBitmap?,
    val bundledAvatar: Boolean = false,
    val ready: Boolean = true,
)

private class CustomAvatarResult(
    val key: String,
    val bitmap: ImageBitmap?,
)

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

private val BundledAvatarMaxDisplaySize = 86.dp

/** 内置日/夜主头像与画室画家头像按目标显示尺寸异步降采样并缓存，避免首帧主线程同步全尺寸解码 512×512 webp。 */
private object BundledAssistantAvatarCache {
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

/** 统一形象启用时和只有主头像时，交给侧栏直接使用 profile.avatar，保留圆形裁切。 */
@Composable
fun rememberConversationAvatars(size: Dp = 34.dp): List<ImageBitmap> {
    val context = LocalContext.current
    val kitStore = remember(context) { CharacterKitStore.get(context) }
    val kitState by kitStore.state.collectAsStateWithLifecycle()
    val targetPx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(32) }
    val signature = kitState.drawerSignature
    if (!kitState.initialized || kitState.overrideVersion > 0L) return emptyList()
    if (kitState.drawerCount == 0 && !rememberAssistantProfile().bundledAvatar) return emptyList()
    val cached = ConversationAvatarCache.get(signature, targetPx)
    val loaded by produceState(initialValue = cached.orEmpty(), key1 = signature, key2 = targetPx) {
        val hit = ConversationAvatarCache.get(signature, targetPx)
        value = hit ?: withContext(Dispatchers.IO) {
            ConversationAvatarCache.loadOrGet(context, signature, targetPx)
        }
    }
    return cached ?: loaded
}

/** 混合哈希：避免 UUID / 递增 ID 直接 `hashCode % count` 扎堆撞车。 */
private fun stableAvatarHash(conversationId: String): Int {
    var h = 0x811c9dc5.toInt()
    for (i in conversationId.indices) {
        h = (h xor conversationId[i].code) * 0x01000193
    }
    h = h xor (h ushr 16)
    return h
}

/** 会话 id → 头像下标。按混合哈希取，稳定且各张均匀。 */
fun conversationAvatarIndex(conversationId: String, count: Int): Int =
    if (count <= 0) 0 else Math.floorMod(stableAvatarHash(conversationId), count)

/**
 * 为按展示顺序排列的会话列表分配头像下标：
 * 优先保留每个会话各自的稳定偏好头像，若与近期窗口内前序会话重复则顺延选取未用头像，
 * 确保同一屏内（最多 [count] 条连续会话）各对话头像互不重复。
 */
fun assignConversationAvatarIndices(conversationIds: List<String>, count: Int): Map<String, Int> {
    if (count <= 0 || conversationIds.isEmpty()) return emptyMap()
    val windowLimit = (count - 1).coerceAtLeast(0)
    val recent = ArrayDeque<Int>(windowLimit + 1)
    return buildMap(conversationIds.size) {
        for (id in conversationIds) {
            if (id in this) continue
            val preferred = conversationAvatarIndex(id, count)
            var chosen = preferred
            if (windowLimit > 0 && chosen in recent) {
                for (offset in 1 until count) {
                    val candidate = (preferred + offset) % count
                    if (candidate !in recent) {
                        chosen = candidate
                        break
                    }
                }
            }
            put(id, chosen)
            if (windowLimit > 0) {
                if (recent.size >= windowLimit) recent.removeFirst()
                recent.addLast(chosen)
            }
        }
    }
}

fun pickConversationAvatar(avatars: List<ImageBitmap>, conversationId: String): ImageBitmap? =
    avatars.getOrNull(conversationAvatarIndex(conversationId, avatars.size))

/** 夜晚头像时段：本地时间 22:00 ~ 次日 06:00（前闭后开）。 */
internal const val NightAvatarStartHour = 22
internal const val NightAvatarEndHour = 6

/** 前台等待下次昼夜边界时的最大单次休眠，既能整点准时切换，也方便手动调系统时间后尽快同步。 */
private const val NightAvatarMaxCheckIntervalMs = 60_000L

/** 是否处于夜晚头像时段（22:00 <= t < 次日 06:00）。 */
internal fun isNightAvatarTime(time: LocalTime): Boolean =
    time.hour >= NightAvatarStartHour || time.hour < NightAvatarEndHour

/** 距离下一次昼夜头像切换（06:00 或 22:00）的毫秒数，至少 1 秒避免边界抖动。 */
internal fun millisUntilNextAvatarBoundary(now: ZonedDateTime): Long {
    val next = when {
        now.hour < NightAvatarEndHour ->
            now.toLocalDate().atTime(NightAvatarEndHour, 0).atZone(now.zone)
        now.hour < NightAvatarStartHour ->
            now.toLocalDate().atTime(NightAvatarStartHour, 0).atZone(now.zone)
        else ->
            now.toLocalDate().plusDays(1).atTime(NightAvatarEndHour, 0).atZone(now.zone)
    }
    return Duration.between(now, next).toMillis().coerceAtLeast(1_000L)
}

@Composable
internal fun rememberIsNightAvatarTime(): Boolean {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val night by produceState(initialValue = isNightAvatarTime(LocalTime.now()), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val now = ZonedDateTime.now()
                value = isNightAvatarTime(now.toLocalTime())
                delay(millisUntilNextAvatarBoundary(now).coerceAtMost(NightAvatarMaxCheckIntervalMs))
            }
        }
    }
    return night
}

private val LocalAssistantProfile = compositionLocalOf<AssistantProfile?> { null }
private val LocalBundledAssistantAvatar = compositionLocalOf<ImageBitmap?> { null }

@Composable
internal fun rememberBundledAssistantAvatar(): ImageBitmap? {
    LocalBundledAssistantAvatar.current?.let { return it }
    val night = rememberIsNightAvatarTime()
    val resources = LocalResources.current
    val targetPx = with(LocalDensity.current) { BundledAvatarMaxDisplaySize.roundToPx().coerceIn(128, AvatarPx) }
    val cached = BundledAssistantAvatarCache.get(night, targetPx)
    val loaded by produceState(initialValue = cached, key1 = night, key2 = targetPx, key3 = resources) {
        val hit = BundledAssistantAvatarCache.get(night, targetPx)
        value = hit ?: withContext(Dispatchers.IO) {
            BundledAssistantAvatarCache.loadOrGet(resources, night, targetPx)
        }
    }
    return cached ?: loaded
}

/** 生图画室专用：戴画家帽的小狼头像（与聊天顶栏头像同规格缓存，内存吃紧时一并清理）。 */
@Composable
internal fun rememberPainterAssistantAvatar(): ImageBitmap? {
    rememberCharacterOverride()?.let { return it }
    val resources = LocalResources.current
    val targetPx = with(LocalDensity.current) { BundledAvatarMaxDisplaySize.roundToPx().coerceIn(128, AvatarPx) }
    val cached = BundledAssistantAvatarCache.getPainter(targetPx)
    val loaded by produceState(initialValue = cached, key1 = targetPx, key2 = resources) {
        val hit = BundledAssistantAvatarCache.getPainter(targetPx)
        value = hit ?: withContext(Dispatchers.IO) {
            BundledAssistantAvatarCache.loadOrGetPainter(resources, targetPx)
        }
    }
    return cached ?: loaded
}

@Composable
fun rememberAssistantProfile(): AssistantProfile {
    LocalAssistantProfile.current?.let { return it }
    val context = LocalContext.current
    val store = remember { (context.applicationContext as App).container.settingsStore }
    val stored by store.flow.collectAsStateWithLifecycle(initialValue = null)
    return rememberAssistantProfile(stored, rememberBundledAssistantAvatar())
}

@Composable
internal fun ProvideAssistantProfile(stored: StoredSettings?, content: @Composable () -> Unit) {
    val bundled = rememberBundledAssistantAvatar()
    CompositionLocalProvider(
        LocalAssistantProfile provides rememberAssistantProfile(stored, bundled),
        LocalBundledAssistantAvatar provides bundled,
        content = content,
    )
}

@Composable
private fun rememberAssistantProfile(stored: StoredSettings?, bundled: ImageBitmap?): AssistantProfile {
    val context = LocalContext.current
    val kitStore = remember(context) { CharacterKitStore.get(context) }
    val kitState by kitStore.state.collectAsStateWithLifecycle()
    val night = rememberIsNightAvatarTime()
    val defaultName = stringResource(R.string.assistant_default_name)

    val name = stored?.resolvedAssistantName(defaultName) ?: defaultName
    if (kitState.overrideVersion > 0L) {
        val appearance = rememberCharacterOverride()
        return AssistantProfile(name, appearance, bundledAvatar = false, ready = stored != null && appearance != null)
    }
    val dayVersion = maxOf(stored?.assistantAvatarVersion ?: 0L, kitState.slotVersion(CharacterAssetSlot.AVATAR_DAY))
    val nightVersion = kitState.slotVersion(CharacterAssetSlot.AVATAR_NIGHT)
    val useNightSlot = night && nightVersion > 0L
    val activeKey = when {
        useNightSlot -> "night:$nightVersion"
        dayVersion > 0L -> "day:$dayVersion"
        else -> "none"
    }

    val loadedCustom by produceState<CustomAvatarResult?>(initialValue = null, key1 = activeKey) {
        value = if (activeKey == "none") {
            CustomAvatarResult(key = "none", bitmap = null)
        } else {
            val decoded = withContext(Dispatchers.IO) {
                runCatching {
                    val file = if (useNightSlot) {
                        kitStore.slotFile(CharacterAssetSlot.AVATAR_NIGHT)
                    } else {
                        avatarFile(context).takeIf { it.isFile && it.length() > 0L }
                            ?: kitStore.slotFile(CharacterAssetSlot.AVATAR_DAY)
                    }
                    if (file.isFile && file.length() > 0L) {
                        BitmapFactory.decodeFile(file.path)?.asImageBitmap()
                    } else {
                        null
                    }
                }.getOrNull()
            }
            CustomAvatarResult(key = activeKey, bitmap = decoded)
        }
    }

    val matchedCustom = loadedCustom?.takeIf { it.key == activeKey }
    val useBundled = activeKey == "none" || (matchedCustom != null && matchedCustom.bitmap == null)
    val avatar = when {
        stored == null || !kitState.initialized -> null
        useBundled -> bundled
        else -> loadedCustom?.bitmap
    }
    return AssistantProfile(
        name = name,
        avatar = avatar,
        bundledAvatar = useBundled && avatar != null,
        ready = avatar != null && (useBundled || matchedCustom != null),
    )
}

/**
 * 头像内底色：
 * - 浅色沿用 demo `.wolf` 的 `#F3EFE7` 暖米纸色；
 * - 深色用中暖褐 `#56493D`（不直接用过暗的夜纸或输入框底，让深墨色蜡笔轮廓与耳朵层次依然清晰）。
 */
internal fun assistantAvatarBackgroundColor(dark: Boolean): Color =
    if (dark) Color(0xFF56493D) else Color(0xFFF3EFE7)

@Composable
private fun avatarBackground(): Color =
    assistantAvatarBackgroundColor(LocalIsDarkTheme.current)

/** 深色模式下对主头像 / 自定义头像的轻度暖暗调光：压掉高光白毛的刺眼感，融入暖褐夜间手账。 */
internal val DarkAvatarFilterSoft: ColorFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.91f, 0f, 0f, 0f, 0f,
            0f, 0.88f, 0f, 0f, 0f,
            0f, 0f, 0.83f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

/** 深色模式下对侧边栏内置不透明浅底小头像的柔和压暗：把浅底拉低成暖旧纸色，不抢会话列表文字。 */
private val DarkAvatarFilterMuted: ColorFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.85f, 0f, 0f, 0f, 0f,
            0f, 0.81f, 0f, 0f, 0f,
            0f, 0f, 0.75f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

/**
 * 圆形头像：硬投影 + 蜡笔描边（demo `.ava` / `.card .wolf`）。
 * 给了 [onClick] 就带按下压一下的反馈。
 *
 * @param darkMuted 深色模式下是否用更柔和的压暗档（适合侧边栏自带不透明浅底的内置小头像）。
 */
@Composable
fun AssistantAvatar(
    avatar: ImageBitmap?,
    size: Dp,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    borderWidth: Dp = 2.4.dp,
    onClick: (() -> Unit)? = null,
    darkMuted: Boolean = false,
    preClipped: Boolean = false,
    illustration: (@Composable () -> Unit)? = null,
) {
    val bg = avatarBackground()
    val dark = LocalIsDarkTheme.current
    val base = modifier.size(size)
    val skipClip = preClipped && borderWidth <= 0.dp && onClick == null && avatar != null
    val decorated = if (onClick != null) {
        base.crayonPressable(CircleShape, bg, onClick, borderWidth = borderWidth, seed = 11)
    } else if (skipClip) {
        // 抽屉内置头像已预裁为圆形透明底，直接绘制位图避免路径模板裁切
        base
    } else if (borderWidth <= 0.dp) {
        // 列表里的小头像（demo `.conv .wolf`）：只有底色，不描边、不投影
        base.background(bg, CircleShape)
    } else {
        base.hardShadow(CircleShape).background(bg, CircleShape).crayonBorder(CircleShape, width = borderWidth, seed = 11)
    }
    val label = if (contentDescription == null) Modifier else Modifier.semantics {
        this.contentDescription = contentDescription
    }
    Box(decorated.then(label)) {
        if (illustration != null) {
            Box(Modifier.matchParentSize().clip(CircleShape)) { illustration() }
        } else if (avatar != null) {
            Image(
                bitmap = avatar,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = if (dark) {
                    if (darkMuted) DarkAvatarFilterMuted else DarkAvatarFilterSoft
                } else {
                    null
                },
                modifier = if (skipClip) Modifier.matchParentSize() else Modifier.matchParentSize().clip(CircleShape),
            )
        }
    }
}

private enum class CardDestination { Close, EditProfile, Studio }

/**
 * 角色名片（demo 点头像弹出的 `.card`）：大头像、名字、几个标签、一列「键 · 值」。
 *
 * @param rows 名片下半截的信息行（模型、思考档位……），由调用方按当前对话给。
 */
@Composable
fun AssistantCardSheet(
    profile: AssistantProfile,
    tags: List<String>,
    rows: List<Pair<String, String>>,
    onEditProfile: () -> Unit,
    onDismiss: () -> Unit,
    immersiveRoleplay: Boolean,
    immersiveTargetKey: Any,
    switching: Boolean,
    onEnableImmersiveRoleplay: (Any) -> Unit,
    onOpenCharacterStudio: (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    val context = LocalContext.current
    val store = remember { (context.applicationContext as App).container.settingsStore }
    val stored by store.flow.collectAsStateWithLifecycle(initialValue = null)
    val openStudio = onOpenCharacterStudio ?: LocalOpenCharacterStudio.current
    var editedPrompt by rememberSaveable { mutableStateOf<String?>(null) }
    val prompt = editedPrompt ?: stored?.globalSystemPrompt.orEmpty()
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val promptLabel = stringResource(R.string.assistant_global_prompt)
    var promptFocused by remember { mutableStateOf(false) }
    var pendingDestination by rememberSaveable { mutableStateOf<CardDestination?>(null) }
    val dirty = editedPrompt != null && prompt != stored?.globalSystemPrompt
    fun leave(destination: CardDestination) {
        when (destination) {
            CardDestination.Close -> onDismiss()
            CardDestination.EditProfile -> onEditProfile()
            CardDestination.Studio -> {
                onDismiss()
                openStudio?.invoke()
            }
        }
    }
    fun requestExit(destination: CardDestination) {
        if (saving) return
        if (dirty) pendingDestination = destination else leave(destination)
    }
    fun save(destination: CardDestination) {
        if (saving || stored == null) return
        saving = true
        scope.launch {
            try {
                store.setGlobalSystemPrompt(prompt)
                Toast.makeText(context, R.string.assistant_global_prompt_saved, Toast.LENGTH_SHORT).show()
                leave(destination)
            } catch (_: IOException) {
                Toast.makeText(context, R.string.assistant_global_prompt_save_failed, Toast.LENGTH_SHORT).show()
            } finally {
                saving = false
            }
        }
    }
    CrayonSheet(onDismiss = { requestExit(CardDestination.Close) }, dismissEnabled = !saving, confirmDismiss = dirty) {
        PageGuide(TourChapter.CARD, ready = stored != null && !saving && pendingDestination == null) { link ->
            if (link == TourLink.IDENTITY) requestExit(CardDestination.EditProfile)
        }
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                .padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AssistantAvatar(avatar = profile.avatar, size = 86.dp, contentDescription = profile.name)
            Spacer(Modifier.height(10.dp))
            Text(
                text = profile.name,
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 21.sp),
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (tags.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    tags.forEach { tag ->
                        Text(
                            text = tag,
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp),
                            color = colors.processText,
                            modifier = Modifier
                                .background(colors.fieldBackground, RoundedCornerShape(10.dp))
                                .padding(horizontal = 9.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            rows.forEach { (key, value) ->
                DashedDivider()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = key,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                        color = colors.placeholder,
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = value,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            DashedDivider()
            ImmersiveRoleplayPreference(
                locked = immersiveRoleplay,
                targetKey = immersiveTargetKey,
                switching = switching,
                onEnable = onEnableImmersiveRoleplay,
            )
            DashedDivider()
            Column(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Text(promptLabel, style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.assistant_global_prompt_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.processText,
                    modifier = Modifier.padding(top = 3.dp, bottom = 8.dp),
                )
                BasicTextField(
                    value = prompt,
                    onValueChange = { editedPrompt = it },
                    enabled = stored != null && !saving,
                    minLines = 3,
                    maxLines = 6,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().guideAnchor(GuideTarget.GlobalPrompt).semantics { contentDescription = promptLabel }
                        .onFocusChanged { promptFocused = it.isFocused }
                        .background(colors.fieldBackground, SketchShapes.Small)
                        .crayonBorder(SketchShapes.Small, color = if (promptFocused) colors.softLine else colors.outline, width = 1.2.dp)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    decorationBox = { inner ->
                        Box {
                            if (prompt.isEmpty()) {
                                Text(stringResource(R.string.assistant_global_prompt_placeholder),
                                    style = MaterialTheme.typography.bodyLarge, color = colors.placeholder)
                            }
                            inner()
                        }
                    },
                )
            }
            if (openStudio != null) {
                Spacer(Modifier.height(6.dp))
                DashedDivider()
                CharacterStudioNavRow(
                    enabled = !saving,
                    onClick = { requestExit(CardDestination.Studio) },
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetButton(stringResource(R.string.assistant_edit_profile), onClick = { requestExit(CardDestination.EditProfile) },
                modifier = Modifier.weight(1f).guideAnchor(GuideTarget.EditCard), enabled = !saving)
            SheetButton(stringResource(R.string.action_close), onClick = { requestExit(CardDestination.Close) },
                modifier = Modifier.weight(1f), enabled = !saving)
            SheetButton(
                text = stringResource(R.string.action_save),
                primary = true,
                modifier = Modifier.weight(1f),
                enabled = dirty && stored != null && !saving,
                onClick = { save(CardDestination.Close) },
            )
        }
    }
    pendingDestination?.let { destination ->
        JournalDialog(onDismissRequest = { pendingDestination = null }) {
            Text(stringResource(R.string.assistant_unsaved_prompt), style = MaterialTheme.typography.titleMedium)
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                JournalDialogAction(stringResource(R.string.action_cancel), onClick = { pendingDestination = null })
                JournalDialogAction(stringResource(R.string.services_discard_confirm), destructive = true, onClick = {
                    pendingDestination = null
                    leave(destination)
                })
                JournalDialogAction(stringResource(R.string.action_save), primary = true, onClick = {
                    pendingDestination = null
                    save(destination)
                })
            }
        }
    }
}

/**
 * 改助手的名字和头像。点「保存」才落盘；中途关掉什么都不变。
 */
@Composable
fun AssistantProfileSheet(
    onDismiss: () -> Unit,
    onOpenCharacterStudio: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    val scope = rememberCoroutineScope()
    val store = remember { (context.applicationContext as App).container.settingsStore }
    val kitStore = remember(context) { CharacterKitStore.get(context) }
    val kitState by kitStore.state.collectAsStateWithLifecycle()
    val openStudio = onOpenCharacterStudio ?: LocalOpenCharacterStudio.current
    val defaultName = stringResource(R.string.assistant_default_name)
    val bundled = rememberBundledAssistantAvatar()
    val stored by store.flow.collectAsStateWithLifecycle(initialValue = null)

    // 名字框里放用户自己起的名字；没起过就留空、灰字提示默认名
    var name by remember(stored == null) { mutableStateOf(stored?.assistantName.orEmpty()) }
    var nameFocused by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Bitmap?>(null) }
    var resetToDefault by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val failedText = stringResource(R.string.assistant_avatar_failed)

    var decoding by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            decoding = true
            scope.launch {
                val bitmap = decodeAvatar(context, uri)
                if (bitmap != null) {
                    picked = bitmap
                    resetToDefault = false
                } else {
                    Toast.makeText(context, failedText, Toast.LENGTH_SHORT).show()
                }
                decoding = false
            }
        }
    }

    val dayVersion = maxOf(stored?.assistantAvatarVersion ?: 0L, kitState.slotVersion(CharacterAssetSlot.AVATAR_DAY))
    val dayAvatar by produceState<ImageBitmap?>(null, dayVersion) {
        value = if (dayVersion > 0L) kitStore.loadSlotBitmap(CharacterAssetSlot.AVATAR_DAY, AvatarPx) else null
    }
    val preview = picked?.asImageBitmap() ?: if (resetToDefault) bundled else dayAvatar ?: bundled
    val hasCustom = picked != null || (!resetToDefault && dayVersion > 0L)

    fun saveProfile() {
        if (saving || decoding || stored == null) return
        saving = true
        scope.launch {
            try {
                val bitmap = picked
                when {
                    bitmap != null -> {
                        if (!kitStore.saveSlotBitmap(CharacterAssetSlot.AVATAR_DAY, bitmap)) throw IOException("Avatar write failed")
                    }
                    resetToDefault -> {
                        if (!kitStore.clearSlot(CharacterAssetSlot.AVATAR_DAY)) throw IOException("Avatar reset failed")
                    }
                }
                store.setAssistantName(name)
                onDismiss()
            } catch (_: IOException) {
                Toast.makeText(context, R.string.assistant_profile_save_failed, Toast.LENGTH_SHORT).show()
            } finally {
                saving = false
            }
        }
    }

    CrayonSheet(onDismiss = onDismiss, dismissEnabled = !saving) {
        PageGuide(TourChapter.IDENTITY, ready = stored != null && !saving && !decoding)
        Text(
            text = stringResource(R.string.assistant_profile),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            AssistantAvatar(
                avatar = preview,
                modifier = Modifier.guideAnchor(GuideTarget.ProfilePhoto),
                size = 76.dp,
                contentDescription = stringResource(R.string.assistant_avatar_change),
                onClick = if (saving || decoding) null else ({
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }),
            )
            Spacer(Modifier.size(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                SheetButton(
                    text = stringResource(R.string.assistant_avatar_change),
                    enabled = !saving && !decoding,
                    onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (hasCustom) {
                    SheetButton(
                        text = stringResource(R.string.assistant_avatar_reset),
                        enabled = !saving && !decoding,
                        onClick = {
                            picked = null
                            resetToDefault = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.assistant_name),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            color = colors.placeholder,
            modifier = Modifier.padding(start = 2.dp, bottom = 6.dp),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.fieldBackground, SketchShapes.Small)
                .crayonBorder(SketchShapes.Small, color = if (nameFocused) colors.softLine else colors.outline, width = 1.2.dp)
                .padding(horizontal = 12.dp, vertical = 11.dp),
        ) {
            BasicTextField(
                value = name,
                enabled = stored != null && !saving,
                onValueChange = { name = it.take(24) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { saveProfile() }),
                modifier = Modifier.fillMaxWidth().guideAnchor(GuideTarget.ProfileName)
                    .onFocusChanged { nameFocused = it.isFocused },
                decorationBox = { inner ->
                    Box {
                        if (name.isEmpty()) {
                            Text(
                                text = stringResource(R.string.assistant_name_hint, defaultName),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.placeholder,
                            )
                        }
                        inner()
                    }
                },
            )
        }
        if (kitState.overrideVersion > 0L) {
            Text(
                stringResource(R.string.character_switch_edit_day),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        if (openStudio != null) {
            Spacer(Modifier.height(10.dp))
            DashedDivider()
            CharacterStudioNavRow(
                enabled = !saving && !decoding,
                onClick = {
                    onDismiss()
                    openStudio()
                },
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SheetButton(stringResource(R.string.action_cancel), onClick = { if (!saving) onDismiss() },
                modifier = Modifier.weight(1f), enabled = !saving)
            SheetButton(
                text = stringResource(R.string.action_save),
                primary = true,
                modifier = Modifier.weight(1f).guideAnchor(GuideTarget.ProfileSave),
                enabled = stored != null && !saving && !decoding,
                onClick = { saveProfile() },
            )
        }
    }
}

@Composable
private fun ImmersiveRoleplayPreference(
    locked: Boolean,
    targetKey: Any,
    switching: Boolean,
    onEnable: (Any) -> Unit,
) {
    val colors = LocalChatColors.current
    val canEnable = !locked && !switching
    var pendingTarget by remember(targetKey, canEnable) { mutableStateOf<Any?>(null) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = locked, enabled = canEnable, role = Role.Switch) { checked ->
                if (checked && canEnable) pendingTarget = targetKey
            }
            .padding(horizontal = 3.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = stringResource(R.string.assistant_immersive_roleplay),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(
                    if (locked) R.string.assistant_immersive_roleplay_locked
                    else R.string.assistant_immersive_roleplay_hint,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.processText,
            )
        }
        AppSwitch(checked = locked, enabled = canEnable, onCheckedChange = null)
    }
    pendingTarget?.let { target ->
        AppConfirmDialog(
            title = stringResource(R.string.assistant_immersive_roleplay_confirm_title),
            message = stringResource(R.string.assistant_immersive_roleplay_confirm_message),
            confirmText = stringResource(R.string.assistant_immersive_roleplay_confirm_action),
            icon = AppIcons.Lock,
            onDismiss = { pendingTarget = null },
            onConfirm = {
                if (pendingTarget == target) {
                    pendingTarget = null
                    onEnable(target)
                }
            },
        )
    }
}

@Composable
private fun CharacterStudioNavRow(enabled: Boolean, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = AppIcons.Palette,
            contentDescription = null,
            tint = if (enabled) MaterialTheme.colorScheme.primary else colors.placeholder,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = stringResource(R.string.fu_studio_section),
            style = MaterialTheme.typography.titleSmall,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else colors.placeholder,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
    }
}
