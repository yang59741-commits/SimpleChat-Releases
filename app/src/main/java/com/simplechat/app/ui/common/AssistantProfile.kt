package com.simplechat.app.ui.common

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/*
 * 助手形象：聊天页顶栏中间的头像 + 名字。
 *
 * 名字存在 DataStore；日间主头像存到 filesDir/assistant/avatar.png（与 CharacterKitStore 的 avatar_day.png 同步），
 * 夜间主头像存到 filesDir/character_kit/avatar_night.png（22:00–06:00 自动切换）。
 * 全局形象优先于各独立槽位。未配置时，使用随应用发布的日夜头像和侧栏图。
 */

/** 全局快捷打开「角色形象与画风工坊」的回调（由 RootScreen 提供，方便从名片 / 头像弹窗直达）。 */
val LocalOpenCharacterStudio = staticCompositionLocalOf<(() -> Unit)?> { null }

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
