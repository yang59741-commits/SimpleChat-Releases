package com.simplechat.app.ui.common

import android.content.Context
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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.simplechat.app.App
import com.simplechat.app.R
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
 * 均未自定义时显示温暖中性的蜡笔手账首字/星芒圆章，不含任何私人内置图片。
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

/** 先写临时文件再改名，写到一半被杀也不会留下半张图。 */
private suspend fun writeAvatar(context: Context, bitmap: Bitmap): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val file = avatarFile(context)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "avatar.tmp")
        tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        if (!tmp.renameTo(file)) {
            file.delete()
            check(tmp.renameTo(file))
        }
        true
    }.getOrDefault(false)
}

/**
 * 当前的助手名字与头像。[avatar] 为 null 表示未配置自定义头像（渲染中性手账星芒/首字圆章）或正在解码。
 *
 * @property bundledAvatar true 表示当前未配置自定义主头像（处于默认中性占位状态）。
 * @property ready 配置已从 DataStore 与角色素材库读出，且（若设置了自定义头像）已完成当前版本的首次解码尝试。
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
        clearCharacterKitCache()
    }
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
    output.asImageBitmap()
}.getOrNull()

/**
 * 侧边栏会话行用的自定义头像集（来自用户在「角色形象与画风工坊」中上传或绘制的 1..6 枚侧边栏形象）。
 *
 * 未配置时返回空列表，由侧边栏渲染干净的蜡笔手账柔和色块圆章。
 */
@Composable
fun rememberConversationAvatars(size: Dp = 34.dp): List<ImageBitmap> {
    val context = LocalContext.current
    val kitStore = remember(context) { CharacterKitStore.get(context) }
    val kitState by kitStore.state.collectAsStateWithLifecycle()
    val targetPx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(32) }
    val signature = kitState.drawerSignature
    if (kitState.drawerCount == 0) return emptyList()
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

/** 公开版不再内置私人角色头像，返回 null（由中性手账占位徽记渲染）。 */
@Composable
internal fun rememberBundledAssistantAvatar(): ImageBitmap? = null

@Composable
fun rememberAssistantProfile(): AssistantProfile {
    LocalAssistantProfile.current?.let { return it }
    val context = LocalContext.current
    val store = remember { (context.applicationContext as App).container.settingsStore }
    val stored by store.flow.collectAsStateWithLifecycle(initialValue = null)
    return rememberAssistantProfile(stored)
}

@Composable
internal fun ProvideAssistantProfile(stored: StoredSettings?, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalAssistantProfile provides rememberAssistantProfile(stored),
        content = content,
    )
}

@Composable
private fun rememberAssistantProfile(stored: StoredSettings?): AssistantProfile {
    val context = LocalContext.current
    val kitStore = remember(context) { CharacterKitStore.get(context) }
    val kitState by kitStore.state.collectAsStateWithLifecycle()
    val night = rememberIsNightAvatarTime()
    val defaultName = stringResource(R.string.assistant_default_name)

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
    val ready = stored != null && kitState.initialized && (activeKey == "none" || matchedCustom != null)
    val avatar = when {
        stored == null -> null
        activeKey == "none" -> null
        matchedCustom != null -> matchedCustom.bitmap
        else -> loadedCustom?.bitmap
    }
    return AssistantProfile(
        name = stored?.assistantName?.ifBlank { null } ?: defaultName,
        avatar = avatar,
        bundledAvatar = avatar == null,
        ready = ready,
    )
}

/**
 * 头像内底色：
 * - 浅色沿用暖米纸色 `#F3EFE7`；
 * - 深色用中暖褐 `#56493D`，让深浅主题下自定义头像与中性徽记轮廓都清晰柔和。
 */
internal fun assistantAvatarBackgroundColor(dark: Boolean): Color =
    if (dark) Color(0xFF56493D) else Color(0xFFF3EFE7)

internal fun assistantPlaceholderBackgroundColor(dark: Boolean, night: Boolean): Color = when {
    dark && night -> Color(0xFF3E354B)
    dark -> Color(0xFF524438)
    night -> Color(0xFFEDE6F5)
    else -> Color(0xFFF6ECDC)
}

@Composable
private fun avatarBackground(hasAvatar: Boolean): Color {
    val dark = LocalIsDarkTheme.current
    if (hasAvatar) return assistantAvatarBackgroundColor(dark)
    val night = rememberIsNightAvatarTime()
    return assistantPlaceholderBackgroundColor(dark, night)
}

/** 深色模式下对主头像 / 自定义头像的轻度暖暗调光：压掉高光刺眼感，融入暖褐夜间手账。 */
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

/** 深色模式下对侧边栏自带浅底小头像的柔和压暗：拉低成暖旧纸色，不抢会话列表文字。 */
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
 * 圆形头像：硬投影 + 蜡笔描边。
 * 未配置自定义图片时，绘制精致温暖的蜡笔手账中性首字/星芒圆章（自动适配日/夜与深浅主题）。
 * 给了 [onClick] 就带按下压一下的反馈。
 *
 * @param darkMuted 深色模式下是否用更柔和的压暗档（适合侧边栏自带不透明浅底的小头像）。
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
) {
    val bg = avatarBackground(hasAvatar = avatar != null)
    val dark = LocalIsDarkTheme.current
    val base = modifier.size(size)
    val skipClip = preClipped && borderWidth <= 0.dp && onClick == null && avatar != null
    val decorated = if (onClick != null) {
        base.crayonPressable(CircleShape, bg, onClick, borderWidth = borderWidth, seed = 11)
    } else if (skipClip) {
        // 抽屉自定义头像已预裁为圆形透明底，直接绘制位图避免路径模板裁切
        base
    } else if (borderWidth <= 0.dp) {
        base.background(bg, CircleShape)
    } else {
        base.hardShadow(CircleShape).background(bg, CircleShape).crayonBorder(CircleShape, width = borderWidth, seed = 11)
    }
    val label = if (contentDescription == null) Modifier else Modifier.semantics {
        this.contentDescription = contentDescription
    }
    Box(decorated.then(label), contentAlignment = Alignment.Center) {
        if (avatar != null) {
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
        } else {
            NeutralJournalAvatarEmblem(
                avatarSize = size,
                nameHint = contentDescription,
            )
        }
    }
}

/**
 * 无自定义头像时的蜡笔手账中性徽记：
 * - 小尺寸（<= 28dp）：绘制一枚清晰干练的四角手账星芒；
 * - 中大尺寸（> 28dp）：柔和虚线内环 + 日间星芒/夜间新月点缀 + 居中首字（默认为 `Fu`）。
 */
@Composable
private fun NeutralJournalAvatarEmblem(
    avatarSize: Dp,
    nameHint: String?,
) {
    val dark = LocalIsDarkTheme.current
    val night = rememberIsNightAvatarTime()
    val primary = MaterialTheme.colorScheme.primary
    val inkColor = if (dark) Color(0xFFEDE3D3) else Color(0xFF3A2E2A)
    val ringColor = primary.copy(alpha = if (dark) 0.42f else 0.34f)
    val monogram = remember(nameHint) { extractAvatarMonogram(nameHint) }
    val compact = avatarSize <= 28.dp

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val minDim = size.minDimension
            val center = Offset(size.width / 2f, size.height / 2f)

            if (compact) {
                drawFourPointStar(
                    center = center,
                    radius = minDim * 0.32f,
                    fillColor = primary,
                    strokeColor = inkColor,
                    strokeWidth = (minDim * 0.06f).coerceAtLeast(1.1f),
                )
                return@Canvas
            }

            // 细腻手账虚线内圈
            val dash = (minDim * 0.065f).coerceIn(2.5f, 8f)
            val gap = (minDim * 0.055f).coerceIn(2f, 7f)
            drawCircle(
                color = ringColor,
                radius = minDim * 0.41f,
                center = center,
                style = Stroke(
                    width = (minDim * 0.024f).coerceIn(1.2f, 2.8f),
                    cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, gap)),
                ),
            )

            // 右上角日间暖星 / 夜间新月轻点缀
            val accentCenter = Offset(size.width * 0.72f, size.height * 0.28f)
            val accentR = minDim * 0.115f
            if (night) {
                drawTinyCrescent(
                    center = accentCenter,
                    radius = accentR,
                    color = primary,
                )
            } else {
                drawFourPointStar(
                    center = accentCenter,
                    radius = accentR,
                    fillColor = primary,
                    strokeColor = inkColor.copy(alpha = 0.75f),
                    strokeWidth = (minDim * 0.018f).coerceIn(1f, 2f),
                )
            }

            // 左下角极小手账圆点
            drawCircle(
                color = primary.copy(alpha = 0.55f),
                radius = (minDim * 0.028f).coerceIn(1.4f, 3.6f),
                center = Offset(size.width * 0.27f, size.height * 0.73f),
            )
        }

        if (!compact) {
            if (monogram != null) {
                val fontSp = (avatarSize.value * if (monogram.length >= 2) 0.32f else 0.38f).coerceIn(12f, 48f).sp
                Text(
                    text = monogram,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = fontSp,
                        lineHeight = fontSp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = inkColor,
                    maxLines = 1,
                )
            } else {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val minDim = size.minDimension
                    drawFourPointStar(
                        center = Offset(size.width / 2f, size.height / 2f),
                        radius = minDim * 0.24f,
                        fillColor = primary,
                        strokeColor = inkColor,
                        strokeWidth = (minDim * 0.032f).coerceIn(1.4f, 3.2f),
                    )
                }
            }
        }
    }
}

private fun extractAvatarMonogram(nameHint: String?): String? {
    val trimmed = nameHint?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    if (trimmed.equals("Fu", ignoreCase = true) || trimmed.startsWith("Fu ", ignoreCase = true)) {
        return "Fu"
    }
    val first = trimmed.firstOrNull { it.isLetterOrDigit() } ?: return null
    return first.uppercase()
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFourPointStar(
    center: Offset,
    radius: Float,
    fillColor: Color,
    strokeColor: Color,
    strokeWidth: Float,
) {
    val inner = radius * 0.28f
    val path = Path().apply {
        moveTo(center.x, center.y - radius)
        quadraticTo(center.x + inner * 0.35f, center.y - inner * 0.35f, center.x + radius, center.y)
        quadraticTo(center.x + inner * 0.35f, center.y + inner * 0.35f, center.x, center.y + radius)
        quadraticTo(center.x - inner * 0.35f, center.y + inner * 0.35f, center.x - radius, center.y)
        quadraticTo(center.x - inner * 0.35f, center.y - inner * 0.35f, center.x, center.y - radius)
        close()
    }
    drawPath(path = path, color = fillColor)
    drawPath(
        path = path,
        color = strokeColor,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTinyCrescent(
    center: Offset,
    radius: Float,
    color: Color,
) {
    val path = Path().apply {
        moveTo(center.x + radius * 0.15f, center.y - radius)
        cubicTo(
            center.x - radius * 0.95f, center.y - radius * 0.85f,
            center.x - radius * 0.95f, center.y + radius * 0.85f,
            center.x + radius * 0.25f, center.y + radius,
        )
        cubicTo(
            center.x - radius * 0.25f, center.y + radius * 0.65f,
            center.x - radius * 0.25f, center.y - radius * 0.65f,
            center.x + radius * 0.15f, center.y - radius,
        )
        close()
    }
    drawPath(path = path, color = color)
}

/**
 * 角色名片（点聊天顶栏头像弹出）：大头像、名字、标签、信息行、角色形象与画风工坊入口与全局提示词。
 *
 * @param rows 名片下半截的信息行（模型、消息数……），由调用方按当前对话给。
 * @param onOpenCharacterStudio 打开「角色形象与画风工坊」的回调；留空时自动尝试使用 [LocalOpenCharacterStudio]。
 */
@Composable
fun AssistantCardSheet(
    profile: AssistantProfile,
    tags: List<String>,
    rows: List<Pair<String, String>>,
    onEditProfile: () -> Unit,
    onDismiss: () -> Unit,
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
    CrayonSheet(onDismiss = { if (!saving) onDismiss() }) {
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
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                    Spacer(Modifier.weight(1f).padding(horizontal = 8.dp))
                    Text(
                        text = value,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                    )
                }
            }
            DashedDivider()
            stored?.let { settings ->
                com.simplechat.app.ui.chat.StickerPreference(settings.assistantStickersEnabled) { enabled ->
                    scope.launch { store.setAssistantStickersEnabled(enabled) }
                }
                DashedDivider()
            }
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
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = promptLabel }
                        .background(colors.fieldBackground, SketchShapes.Small)
                        .crayonBorder(SketchShapes.Small, width = 1.6.dp)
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
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .crayonPressable(
                            shape = SketchShapes.CardNeat,
                            background = colors.capsuleSelected,
                            onClick = {
                                if (!saving) {
                                    onDismiss()
                                    openStudio()
                                }
                            },
                            shadow = false,
                            borderWidth = 1.4.dp,
                            borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
                            seed = 29,
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = AppIcons.Palette,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(19.dp),
                    )
                    Text(
                        text = stringResource(R.string.fu_studio_entry_with_hint),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = AppIcons.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetButton(stringResource(R.string.assistant_edit_profile), onClick = onEditProfile,
                modifier = Modifier.weight(1f), enabled = !saving)
            SheetButton(stringResource(R.string.action_close), onClick = onDismiss,
                modifier = Modifier.weight(1f), enabled = !saving)
            SheetButton(
                text = stringResource(R.string.action_save),
                primary = true,
                modifier = Modifier.weight(1f),
                enabled = stored != null && prompt != stored?.globalSystemPrompt && !saving,
                onClick = {
                    saving = true
                    scope.launch {
                        try {
                            store.setGlobalSystemPrompt(prompt)
                            Toast.makeText(context, R.string.assistant_global_prompt_saved, Toast.LENGTH_SHORT).show()
                            onDismiss()
                        } catch (_: IOException) {
                            Toast.makeText(context, R.string.assistant_global_prompt_save_failed, Toast.LENGTH_SHORT).show()
                        } finally {
                            saving = false
                        }
                    }
                },
            )
        }
    }
}

/**
 * 改助手的名字和主头像。点「保存」才落盘（同步到 CharacterKitStore 的日间主头像槽位）；中途关掉什么都不变。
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
    val current = rememberAssistantProfile()
    val defaultName = stringResource(R.string.assistant_default_name)
    val stored by store.flow.collectAsStateWithLifecycle(initialValue = null)
    val openStudio = onOpenCharacterStudio ?: LocalOpenCharacterStudio.current

    // 名字框里放用户自己起的名字；没起过就留空、灰字提示默认名
    var name by remember(stored == null) { mutableStateOf(stored?.assistantName.orEmpty()) }
    var picked by remember { mutableStateOf<Bitmap?>(null) }
    var resetToDefault by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val failedText = stringResource(R.string.assistant_avatar_failed)

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val bitmap = decodeAvatar(context, uri)
                if (bitmap != null) {
                    picked = bitmap
                    resetToDefault = false
                } else {
                    Toast.makeText(context, failedText, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val preview: ImageBitmap? = remember(picked, resetToDefault, current.avatar) {
        when {
            picked != null -> picked!!.asImageBitmap()
            resetToDefault -> null
            else -> current.avatar
        }
    }
    val hasCustom = picked != null || (!resetToDefault && ((stored?.assistantAvatarVersion ?: 0L) > 0L || current.avatar != null))

    CrayonSheet(onDismiss = onDismiss) {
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
                size = 76.dp,
                contentDescription = name.ifBlank { defaultName },
                onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            )
            Spacer(Modifier.size(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                SheetButton(
                    text = stringResource(R.string.assistant_avatar_change),
                    onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (hasCustom) {
                    SheetButton(
                        text = stringResource(R.string.assistant_avatar_reset),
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
                .crayonBorder(SketchShapes.Small, width = 1.6.dp)
                .padding(horizontal = 12.dp, vertical = 11.dp),
        ) {
            BasicTextField(
                value = name,
                onValueChange = { name = it.take(24) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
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
        if (openStudio != null) {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .crayonPressable(
                        shape = SketchShapes.CardNeat,
                        background = colors.capsuleSelected,
                        onClick = {
                            if (!saving) {
                                onDismiss()
                                openStudio()
                            }
                        },
                        shadow = false,
                        borderWidth = 1.3.dp,
                        borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                        seed = 37,
                    )
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Palette,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.fu_studio_entry_with_hint),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    imageVector = AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SheetButton(stringResource(R.string.action_cancel), onClick = onDismiss, modifier = Modifier.weight(1f))
            SheetButton(
                text = stringResource(R.string.action_save),
                primary = true,
                modifier = Modifier.weight(1f),
                onClick = {
                    if (saving) return@SheetButton
                    saving = true
                    scope.launch {
                        val bitmap = picked
                        when {
                            bitmap != null -> {
                                if (writeAvatar(context, bitmap)) {
                                    store.setAssistantAvatarVersion(System.currentTimeMillis())
                                    kitStore.syncDayAvatarFromExternal(bitmap = bitmap, cleared = false)
                                } else {
                                    Toast.makeText(context, failedText, Toast.LENGTH_SHORT).show()
                                }
                            }
                            resetToDefault -> {
                                withContext(Dispatchers.IO) { avatarFile(context).delete() }
                                store.setAssistantAvatarVersion(0L)
                                kitStore.syncDayAvatarFromExternal(bitmap = null, cleared = true)
                            }
                        }
                        store.setAssistantName(name)
                        onDismiss()
                    }
                },
            )
        }
    }
}
