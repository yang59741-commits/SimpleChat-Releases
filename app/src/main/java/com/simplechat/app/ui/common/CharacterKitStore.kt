package com.simplechat.app.ui.common

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.simplechat.app.App
import com.simplechat.app.data.Attachment
import java.io.File
import java.util.Base64
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class CharacterKitState(
    val hasReference: Boolean = false,
    val referenceVersion: Long = 0L,
    val slotVersions: Map<CharacterAssetSlot, Long> = emptyMap(),
    val customStylePrompt: String = "",
    val initialized: Boolean = false,
    val overrideVersion: Long = 0L,
) {
    fun hasSlot(slot: CharacterAssetSlot): Boolean = (slotVersions[slot] ?: 0L) > 0L

    fun slotVersion(slot: CharacterAssetSlot): Long = slotVersions[slot] ?: 0L

    val avatarCount: Int get() = CharacterAssetSlot.AvatarSlots.count { hasSlot(it) }
    val splashCount: Int get() = CharacterAssetSlot.SplashSlots.count { hasSlot(it) }
    val drawerCount: Int get() = CharacterAssetSlot.DrawerSlots.count { hasSlot(it) }
    val totalCustomAssets: Int get() = slotVersions.values.count { it > 0L } +
        (if (hasReference) 1 else 0) + (if (overrideVersion > 0L) 1 else 0)

    val splashSignature: String
        get() = CharacterAssetSlot.SplashSlots.joinToString(":") { slotVersion(it).toString() }

    val drawerSignature: String
        get() = CharacterAssetSlot.DrawerSlots.joinToString(":") { slotVersion(it).toString() }
}

private val characterKitBitmapCache = object : LruCache<String, ImageBitmap>(8 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
}

/** 释放角色素材工坊的内存缩略图与原图缓存（供内存回收与重置调用）。 */
fun clearCharacterKitCache() {
    characterKitBitmapCache.evictAll()
}

/**
 * Fu chat 公开版角色素材包本地存储（`filesDir/character_kit/` + SharedPreferences `simplechat_character_kit`）。
 *
 * - 响应式 `StateFlow<CharacterKitState>` 驱动主头像（日/夜）、开屏 6 表情、侧边栏 6 形象与工坊预览实时生效；
 * - 保存或清空 `avatar_day.png` 时同步更新 `filesDir/assistant/avatar.png` 与 `SettingsStore.setAssistantAvatarVersion(...)`；
 * - 所有文件读写与图片编解码都在 IO 线程原子落盘，绝不阻塞主线程。
 */
class CharacterKitStore private constructor(context: Context) {

    private val appContext: Context = context.applicationContext
    val dir: File = File(appContext.filesDir, DIR_NAME)
    private val referenceFile: File = File(dir, REFERENCE_FILE)
    private val appearance = CharacterOverrideFile(dir)
    private val assistantAvatarFile: File = File(appContext.filesDir, "assistant/avatar.png")
    private val prefs by lazy {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private val _state = MutableStateFlow(CharacterKitState())
    val state: StateFlow<CharacterKitState> = _state.asStateFlow()

    init {
        ioScope.launch { refreshFromDisk() }
    }

    fun slotFile(slot: CharacterAssetSlot): File {
        val kitFile = File(dir, slot.fileName)
        if (slot == CharacterAssetSlot.AVATAR_DAY && !kitFile.isFile && assistantAvatarFile.isFile) {
            return assistantAvatarFile
        }
        return kitFile
    }

    fun referenceFileOrNull(): File? = referenceFile.takeIf { it.isFile && it.length() > 0L }

    suspend fun refreshFromDisk() = withContext(Dispatchers.IO) {
        val refVer = referenceFile.takeIf { it.isFile && it.length() > 0L }?.lastModified()?.coerceAtLeast(1L) ?: 0L
        val versions = buildMap {
            for (slot in CharacterAssetSlot.entries) {
                val file = slotFile(slot)
                if (file.isFile && file.length() > 0L) {
                    put(slot, file.lastModified().coerceAtLeast(1L))
                }
            }
        }
        val savedStyle = prefs.getString(KEY_STYLE_PROMPT, "").orEmpty()
        _state.value = CharacterKitState(
            hasReference = refVer > 0L,
            referenceVersion = refVer,
            overrideVersion = appearance.version,
            slotVersions = versions,
            customStylePrompt = savedStyle,
            initialized = true,
        )
    }

    suspend fun setCustomStylePrompt(prompt: String) = withContext(Dispatchers.IO) {
        val cleaned = prompt.trim()
        prefs.edit().putString(KEY_STYLE_PROMPT, cleaned).apply()
        _state.value = _state.value.copy(customStylePrompt = cleaned, initialized = true)
    }

    suspend fun resetStylePrompt() {
        setCustomStylePrompt("")
    }

    suspend fun saveReference(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val decoded = decodeUriBitmap(uri, maxEdge = REFERENCE_MAX_EDGE) ?: return@withContext false
        try {
            val ok = writePngAtomically(referenceFile, decoded)
            if (ok) {
                val ver = System.currentTimeMillis()
                evictPrefix("ref:")
                _state.value = _state.value.copy(
                    hasReference = true,
                    referenceVersion = ver,
                    initialized = true,
                )
            }
            ok
        } finally {
            decoded.recycle()
        }
    }

    suspend fun clearReference() = withContext(Dispatchers.IO) {
        runCatching { referenceFile.delete() }
        evictPrefix("ref:")
        _state.value = _state.value.copy(
            hasReference = false,
            referenceVersion = 0L,
            initialized = true,
        )
    }

    /** 单独保存已确认的方形快照，随后更换绘图参考时不改变当前角色。 */
    suspend fun applyReferenceAsOverride(): Boolean = withContext(Dispatchers.IO) {
        val file = referenceFileOrNull() ?: return@withContext false
        val source = BitmapFactory.decodeFile(file.path) ?: return@withContext false
        try {
            val square = centerCropSquare(source, SLOT_EDGE_PX) ?: return@withContext false
            try {
                if (!writePngAtomically(appearance.file, square)) return@withContext false
                evictPrefix("appearance:")
                val version = appearance.version
                _state.update { it.copy(overrideVersion = max(version, it.overrideVersion + 1L)) }
                true
            } finally {
                if (square !== source) square.recycle()
            }
        } finally {
            source.recycle()
        }
    }

    suspend fun clearOverride(): Boolean = withContext(Dispatchers.IO) {
        if (!appearance.clear()) return@withContext false
        evictPrefix("appearance:")
        _state.update { it.copy(overrideVersion = 0L) }
        true
    }

    suspend fun loadOverrideBitmap(targetPx: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val version = _state.value.overrideVersion
        if (version == 0L) return@withContext null
        val size = targetPx.coerceIn(64, SLOT_EDGE_PX)
        val key = "appearance:$version:$size"
        characterKitBitmapCache.get(key)?.let { return@withContext it }
        decodeSampledFile(appearance.file, size)?.also { characterKitBitmapCache.put(key, it) }
    }

    suspend fun loadReferenceAttachment(): Attachment? = loadAttachment(referenceFile)

    suspend fun loadOverrideAttachment(): Attachment? = loadAttachment(appearance.file)

    private suspend fun loadAttachment(file: File): Attachment? = withContext(Dispatchers.IO) {
        if (!file.isFile) return@withContext null
        runCatching {
            val bytes = file.readBytes()
            if (bytes.isEmpty()) return@runCatching null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            Attachment(
                kind = Attachment.Kind.IMAGE,
                name = file.name,
                mime = "image/png",
                data = Base64.getEncoder().encodeToString(bytes),
                width = bounds.outWidth.coerceAtLeast(0),
                height = bounds.outHeight.coerceAtLeast(0),
            )
        }.getOrNull()
    }

    suspend fun saveSlotFromUri(slot: CharacterAssetSlot, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val decoded = decodeUriBitmap(uri, maxEdge = SLOT_EDGE_PX * 2) ?: return@withContext false
        try {
            saveSlotBitmap(slot, decoded)
        } finally {
            decoded.recycle()
        }
    }

    internal suspend fun prepareTrialBitmap(source: Bitmap): Bitmap = withContext(Dispatchers.Default) {
        val result = checkNotNull(centerCropSquare(source, SLOT_EDGE_PX))
        if (result !== source) source.recycle()
        result
    }

    suspend fun saveSlotBitmap(slot: CharacterAssetSlot, source: Bitmap): Boolean = withContext(Dispatchers.IO) {
        val squared = centerCropSquare(source, SLOT_EDGE_PX) ?: return@withContext false
        try {
            val target = File(dir, slot.fileName)
            val ok = writePngAtomically(target, squared)
            if (!ok) return@withContext false
            val ver = System.currentTimeMillis()
            if (slot == CharacterAssetSlot.AVATAR_DAY) {
                if (!writePngAtomically(assistantAvatarFile, squared)) return@withContext false
                (appContext as? App)?.container?.settingsStore?.setAssistantAvatarVersion(ver)
            }
            if (slot.category == CharacterAssetCategory.DRAWER) {
                ConversationAvatarCache.clear()
            }
            evictPrefix("${slot.id}:")
            val nextMap = _state.value.slotVersions.toMutableMap().apply { put(slot, ver) }
            _state.value = _state.value.copy(slotVersions = nextMap, initialized = true)
            true
        } finally {
            if (squared !== source) squared.recycle()
        }
    }

    /** 与 `AssistantProfileSheet` 保持同步：在快速头像弹窗中保存或恢复默认时更新日间头像槽位。 */
    suspend fun syncDayAvatarFromExternal(bitmap: Bitmap?, cleared: Boolean) = withContext(Dispatchers.IO) {
        val target = File(dir, CharacterAssetSlot.AVATAR_DAY.fileName)
        if (cleared) {
            runCatching { target.delete() }
            evictPrefix("${CharacterAssetSlot.AVATAR_DAY.id}:")
            val nextMap = _state.value.slotVersions.toMutableMap().apply { remove(CharacterAssetSlot.AVATAR_DAY) }
            _state.value = _state.value.copy(slotVersions = nextMap, initialized = true)
        } else if (bitmap != null) {
            val squared = centerCropSquare(bitmap, SLOT_EDGE_PX)
            if (squared != null) {
                try {
                    if (writePngAtomically(target, squared)) {
                        val ver = System.currentTimeMillis()
                        evictPrefix("${CharacterAssetSlot.AVATAR_DAY.id}:")
                        val nextMap = _state.value.slotVersions.toMutableMap().apply {
                            put(CharacterAssetSlot.AVATAR_DAY, ver)
                        }
                        _state.value = _state.value.copy(slotVersions = nextMap, initialized = true)
                    }
                } finally {
                    if (squared !== bitmap) squared.recycle()
                }
            }
        }
    }

    suspend fun clearSlot(slot: CharacterAssetSlot) = withContext(Dispatchers.IO) {
        val target = File(dir, slot.fileName)
        if (target.exists() && !target.delete()) return@withContext false
        if (slot == CharacterAssetSlot.AVATAR_DAY) {
            if (assistantAvatarFile.exists() && !assistantAvatarFile.delete()) return@withContext false
            (appContext as? App)?.container?.settingsStore?.setAssistantAvatarVersion(0L)
        }
        if (slot.category == CharacterAssetCategory.DRAWER) {
            ConversationAvatarCache.clear()
        }
        evictPrefix("${slot.id}:")
        val nextMap = _state.value.slotVersions.toMutableMap().apply { remove(slot) }
        _state.value = _state.value.copy(slotVersions = nextMap, initialized = true)
        true
    }

    suspend fun resetAll() = withContext(Dispatchers.IO) {
        if (!appearance.clear()) return@withContext false
        runCatching { referenceFile.delete() }
        for (slot in CharacterAssetSlot.entries) {
            runCatching { File(dir, slot.fileName).delete() }
        }
        runCatching { assistantAvatarFile.delete() }
        (appContext as? App)?.container?.settingsStore?.setAssistantAvatarVersion(0L)
        prefs.edit().remove(KEY_STYLE_PROMPT).apply()
        ConversationAvatarCache.clear()
        clearCharacterKitCache()
        _state.value = CharacterKitState(initialized = true)
        true
    }

    suspend fun loadReferenceBitmap(targetPx: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val file = referenceFileOrNull() ?: return@withContext null
        val version = _state.value.referenceVersion.takeIf { it > 0L } ?: file.lastModified()
        val key = "ref:$version:$targetPx"
        characterKitBitmapCache.get(key)?.let { return@withContext it }
        decodeSampledFile(file, targetPx)?.also { characterKitBitmapCache.put(key, it) }
    }

    suspend fun loadSlotBitmap(slot: CharacterAssetSlot, targetPx: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val file = slotFile(slot)
        if (!file.isFile || file.length() <= 0L) return@withContext null
        val version = _state.value.slotVersion(slot).takeIf { it > 0L } ?: file.lastModified()
        val key = "${slot.id}:$version:$targetPx"
        characterKitBitmapCache.get(key)?.let { return@withContext it }
        decodeSampledFile(file, targetPx)?.also { characterKitBitmapCache.put(key, it) }
    }

    suspend fun decodeUriBitmap(uri: Uri, maxEdge: Int = 1024): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(appContext.contentResolver, uri)) { decoder, info, _ ->
                    val longest = max(info.size.width, info.size.height)
                    if (longest > maxEdge) {
                        val scale = maxEdge.toFloat() / longest
                        decoder.setTargetSize(
                            (info.size.width * scale).roundToInt().coerceAtLeast(1),
                            (info.size.height * scale).roundToInt().coerceAtLeast(1),
                        )
                    }
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                appContext.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                val longest = max(bounds.outWidth, bounds.outHeight)
                if (longest <= 0) return@runCatching null
                var sample = 1
                while (longest / (sample * 2) >= maxEdge) sample *= 2
                val raw = appContext.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                } ?: return@runCatching null
                val rawLongest = max(raw.width, raw.height)
                if (rawLongest > maxEdge) {
                    val scale = maxEdge.toFloat() / rawLongest
                    val scaled = Bitmap.createScaledBitmap(
                        raw,
                        (raw.width * scale).roundToInt().coerceAtLeast(1),
                        (raw.height * scale).roundToInt().coerceAtLeast(1),
                        true,
                    )
                    if (scaled !== raw) raw.recycle()
                    scaled
                } else {
                    raw
                }
            }
        }.getOrNull()
    }

    fun decodeAttachmentBitmap(attachment: Attachment): Bitmap? = runCatching {
        val bytes = Base64.getDecoder().decode(attachment.data)
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val longest = max(bounds.outWidth, bounds.outHeight)
        if (longest <= 0) return null
        var sample = 1
        while (longest / (sample * 2) >= 1024) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = sample
        })
    }.getOrNull()

    private fun decodeSampledFile(file: File, targetPx: Int): ImageBitmap? = runCatching {
        val safeTarget = targetPx.coerceIn(64, REFERENCE_MAX_EDGE)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val shortSide = min(bounds.outWidth, bounds.outHeight)
        if (shortSide <= 0) return@runCatching null
        var sample = 1
        while (shortSide / (sample * 2) >= safeTarget) sample *= 2
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
            inSampleSize = sample
        })?.asImageBitmap()
    }.getOrNull()

    private fun centerCropSquare(source: Bitmap, targetEdge: Int): Bitmap? {
        val side = min(source.width, source.height)
        if (side <= 0) return null
        val left = (source.width - side) / 2
        val top = (source.height - side) / 2
        val cropped = if (left == 0 && top == 0 && source.width == source.height) {
            source
        } else {
            Bitmap.createBitmap(source, left, top, side, side)
        }
        return if (cropped.width == targetEdge && cropped.height == targetEdge) {
            cropped
        } else {
            val scaled = Bitmap.createScaledBitmap(cropped, targetEdge, targetEdge, true)
            if (cropped !== source && scaled !== cropped) cropped.recycle()
            scaled
        }
    }

    private fun writePngAtomically(target: File, bitmap: Bitmap): Boolean =
        writeCharacterFile(target) { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }

    private fun evictPrefix(prefix: String) {
        val snapshot = characterKitBitmapCache.snapshot().keys
        for (key in snapshot) {
            if (key.startsWith(prefix)) characterKitBitmapCache.remove(key)
        }
    }

    companion object {
        private const val DIR_NAME = "character_kit"
        private const val REFERENCE_FILE = "reference.png"
        private const val PREFS_NAME = "simplechat_character_kit"
        private const val KEY_STYLE_PROMPT = "custom_style_prompt"
        private const val SLOT_EDGE_PX = 512
        private const val REFERENCE_MAX_EDGE = 1280

        @Volatile
        private var instance: CharacterKitStore? = null

        fun get(context: Context): CharacterKitStore =
            instance ?: synchronized(this) {
                instance ?: CharacterKitStore(context).also { instance = it }
            }
    }
}
