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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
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
 * 助手形象：聊天页顶栏中间的头像 + 名字（demo 的 `.who`）。
 *
 * 名字存在 DataStore；头像是用户挑的一张图，裁成正方形存到 filesDir/assistant/avatar.png，
 * DataStore 里只记一个版本号（保存时的时间戳）—— 版本号一变，各处的头像就重新读文件。
 * 都没设过时用内置的狼和「阿烈」。
 */

/** 头像存成多大的正方形。顶栏 76dp、名片 86dp，xxxhdpi 下 344px，512 够用。 */
private const val AvatarPx = 512

private fun avatarFile(context: Context) = File(context.filesDir, "assistant/avatar.png")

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
    val version: Long,
    val bitmap: ImageBitmap?,
)

private val ConversationAvatarRes = intArrayOf(
    R.drawable.assistant_avatar_1,
    R.drawable.assistant_avatar_2,
    R.drawable.assistant_avatar_3,
    R.drawable.assistant_avatar_4,
    R.drawable.assistant_avatar_5,
    R.drawable.assistant_avatar_6,
)

/**
 * 侧边栏会话行内置头像的进程级预裁圆缓存：
 * 后台按目标像素降采样解码并一次裁成圆形位图，避免每次开抽屉主线程同步解码 6 张 384×384 大图，
 * 同时去掉列表每行的 `clip(CircleShape)` 路径模板绘制。
 */
internal object ConversationAvatarCache {
    @Volatile
    private var cachedSizePx: Int = 0

    @Volatile
    private var cached: List<ImageBitmap>? = null

    fun get(targetPx: Int): List<ImageBitmap>? =
        if (cachedSizePx == targetPx) cached else null

    fun loadOrGet(resources: Resources, targetPx: Int): List<ImageBitmap> {
        get(targetPx)?.let { return it }
        val decoded = ConversationAvatarRes.map { resId ->
            decodeCircularDrawable(resources, resId, targetPx)
        }
        synchronized(this) {
            cachedSizePx = targetPx
            cached = decoded
        }
        return decoded
    }

    fun clear() {
        synchronized(this) {
            cachedSizePx = 0
            cached = null
        }
    }
}

private fun decodeCircularDrawable(resources: Resources, resId: Int, targetPx: Int): ImageBitmap {
    val edge = targetPx.coerceAtLeast(32)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeResource(resources, resId, bounds)
    var sample = 1
    val shortSide = min(bounds.outWidth, bounds.outHeight)
    while (shortSide / (sample * 2) >= edge) sample *= 2
    val raw = BitmapFactory.decodeResource(resources, resId, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888).asImageBitmap()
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

/**
 * 侧边栏会话行用的一组内置头像（六张不同表情）。
 *
 * 用 [pickConversationAvatar] 按会话 id 取：同一个对话永远是同一张，不会因为重组或重启而变脸。
 */
@Composable
fun rememberConversationAvatars(size: Dp = 34.dp): List<ImageBitmap> {
    val context = LocalContext.current
    val targetPx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(32) }
    val cached = ConversationAvatarCache.get(targetPx)
    val loaded by produceState(initialValue = cached.orEmpty(), key1 = targetPx) {
        if (value.isEmpty()) {
            value = withContext(Dispatchers.IO) {
                ConversationAvatarCache.loadOrGet(context.resources, targetPx)
            }
        }
    }
    return cached ?: loaded
}

/** 会话 id → 头像下标。按 id 的哈希取，稳定且各张大致均匀。 */
fun conversationAvatarIndex(conversationId: String, count: Int): Int =
    if (count <= 0) 0 else Math.floorMod(conversationId.hashCode(), count)

fun pickConversationAvatar(avatars: List<ImageBitmap>, conversationId: String): ImageBitmap? =
    avatars.getOrNull(conversationAvatarIndex(conversationId, avatars.size))

/** 夜晚内置头像时段：本地时间 22:00 ~ 次日 06:00（前闭后开）。 */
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
private fun rememberIsNightAvatarTime(): Boolean {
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

@Composable
internal fun rememberBundledAssistantAvatar(): ImageBitmap {
    val night = rememberIsNightAvatarTime()
    return ImageBitmap.imageResource(
        if (night) R.drawable.assistant_avatar_night else R.drawable.assistant_avatar_default,
    )
}

@Composable
fun rememberAssistantProfile(): AssistantProfile {
    val context = LocalContext.current
    val store = remember { (context.applicationContext as App).container.settingsStore }
    val stored by store.flow.collectAsStateWithLifecycle(initialValue = null)
    val defaultName = stringResource(R.string.assistant_default_name)
    val bundled = rememberBundledAssistantAvatar()
    val version = stored?.assistantAvatarVersion ?: 0L
    val loadedCustom by produceState<CustomAvatarResult?>(initialValue = null, key1 = version) {
        value = if (version > 0L) {
            val decoded = withContext(Dispatchers.IO) {
                runCatching {
                    val file = avatarFile(context)
                    if (file.isFile) BitmapFactory.decodeFile(file.path)?.asImageBitmap() else null
                }.getOrNull()
            }
            CustomAvatarResult(version = version, bitmap = decoded)
        } else {
            CustomAvatarResult(version = 0L, bitmap = null)
        }
    }
    val matchedCustom = loadedCustom?.takeIf { it.version == version }
    val ready = stored != null && (version <= 0L || matchedCustom != null)
    val avatar = when {
        stored == null -> null
        version <= 0L -> bundled
        matchedCustom == null -> loadedCustom?.takeIf { it.version > 0L }?.bitmap
        else -> matchedCustom.bitmap ?: bundled
    }
    return AssistantProfile(
        name = stored?.assistantName?.ifBlank { null } ?: defaultName,
        avatar = avatar,
        bundledAvatar = stored != null && (version <= 0L || (matchedCustom != null && matchedCustom.bitmap == null)),
        ready = ready,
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
        }
    }
}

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
) {
    val colors = LocalChatColors.current
    val context = LocalContext.current
    val store = remember { (context.applicationContext as App).container.settingsStore }
    val stored by store.flow.collectAsStateWithLifecycle(initialValue = null)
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
 * 改助手的名字和头像。点「保存」才落盘；中途关掉什么都不变。
 */
@Composable
fun AssistantProfileSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    val scope = rememberCoroutineScope()
    val store = remember { (context.applicationContext as App).container.settingsStore }
    val current = rememberAssistantProfile()
    val defaultName = stringResource(R.string.assistant_default_name)
    val bundled = rememberBundledAssistantAvatar()
    val stored by store.flow.collectAsStateWithLifecycle(initialValue = null)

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

    val preview: ImageBitmap? = remember(picked, resetToDefault, current.avatar, bundled) {
        when {
            picked != null -> picked!!.asImageBitmap()
            resetToDefault -> bundled
            else -> current.avatar
        }
    }
    val hasCustom = picked != null || (!resetToDefault && (stored?.assistantAvatarVersion ?: 0L) > 0L)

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
                contentDescription = stringResource(R.string.assistant_avatar_change),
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
                                } else {
                                    Toast.makeText(context, failedText, Toast.LENGTH_SHORT).show()
                                }
                            }
                            resetToDefault -> {
                                withContext(Dispatchers.IO) { avatarFile(context).delete() }
                                store.setAssistantAvatarVersion(0L)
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
