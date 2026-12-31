package com.simplechat.app.stickers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.os.Looper
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.data.PersonalArchive
import com.simplechat.app.media.ImageOptions
import com.simplechat.app.media.MediaApi
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.cutOutGeneratedSticker
import com.simplechat.app.media.stickerExtractionOptions
import com.simplechat.app.media.stickerExtractionPrompt
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class CustomStickerRecord(
    val id: String,
    val label: String,
    val file: String,
    val createdAt: Long = System.currentTimeMillis(),
    val sceneHint: String = "",
    /** 仅用于本机贴纸面板，空串表示未分组。不会放进聊天标记或助手的贴纸目录。 */
    val group: String = "",
) {
    fun toAlieSticker(): AlieSticker = AlieSticker(
        id = id,
        label = label,
        englishLabel = label,
        customFile = file,
        sceneHint = sceneHint,
        group = group,
    )
}

typealias CustomSticker = CustomStickerRecord

@Serializable
data class BackupCustomStickers(
    val stickers: List<CustomStickerRecord> = emptyList(),
    val groups: List<String> = emptyList(),
)

@Serializable
private data class CustomStickerBundle(
    val version: Int = 1,
    val stickers: List<CustomStickerRecord> = emptyList(),
    val groups: List<String> = emptyList(),
)

internal const val StickerGroupNameLimit = 20

internal fun validStickerGroup(name: String): Boolean =
    name.isNotBlank() && name.codePointCount(0, name.length) <= StickerGroupNameLimit && name.none(Char::isISOControl)

// 切换语言后也不能与系统标签重名。仅约束新建，已有分组与备份保留原名。
private val reservedStickerGroupNames = setOf(
    "最近", "角色贴纸", "自制", "全部自制", "未分组", "新建分组", "新建分组并移入",
    "recent", "character stickers", "custom", "all custom", "ungrouped", "new group", "move to a new group",
)

internal fun reservedStickerGroup(name: String): Boolean = name.trim().lowercase() in reservedStickerGroupNames

private fun CustomStickerRecord.cleanGroup(): CustomStickerRecord =
    copy(group = group.trim().takeIf(::validStickerGroup).orEmpty())

private fun groupNames(names: List<String>, records: List<CustomStickerRecord>): List<String> =
    (names.map(String::trim) + records.map { it.group }).filter(::validStickerGroup).distinct()

/**
 * 自制手账贴纸库：`filesDir/custom-stickers/stickers.json` + 带手账白边的透明 PNG。
 *
 * 写入或加载后自动注册到 [AlieStickers]，支持用户在表情面板里发、也支持助手在聊天中回发。
 */
class CustomStickerStore(
    filesDir: File,
    private val onImagesChanged: () -> Unit = {},
) {

    constructor(context: Context) : this(context.applicationContext.filesDir)

    val dir: File = File(filesDir, DIR_NAME)
    private val stateFile: File = File(dir, "stickers.json")
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    @Volatile
    private var loaded = false
    private var indexReadFailure: Throwable? = null
    @Volatile
    private var pendingWriteJob: Job? = null
    private val _flow = MutableStateFlow<List<CustomStickerRecord>>(emptyList())
    val flow: StateFlow<List<CustomStickerRecord>> = _flow.asStateFlow()
    // 分组可以为空，不能仅从现有贴纸反推。
    private val _groups = MutableStateFlow<List<String>>(emptyList())
    internal val groups: StateFlow<List<String>> = _groups.asStateFlow()

    init {
        persistScope.launch(Dispatchers.IO) { ensureLoaded() }
    }

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val bundle = loadFromDisk()
            syncToRegistry(bundle.stickers)
            _groups.value = bundle.groups
            _flow.value = bundle.stickers
            loaded = true
        }
    }

    fun read(): List<CustomStickerRecord> {
        ensureLoaded()
        return _flow.value
    }

    /** 聊天生图已完成，仅在本机整理尺寸和边缘，不重复提取主体。 */
    suspend fun saveChatSticker(
        context: Context,
        image: Attachment,
        label: String,
    ): CustomStickerRecord = withContext(Dispatchers.IO) {
        val png = generatedStickerPng(context, image, STICKER_CANVAS_EDGE, ::formatOpaqueStickerBitmap)
        saveProcessedPng(label, png, addOutline = false)
    }

    /** 判断附件图像是否已经带有透明通道（无需再走一次透明重提）。 */
    suspend fun isAlreadyTransparent(context: Context, image: Attachment): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val inline = AttachmentFiles.materialize(context, image)
            val bytes = Base64.getDecoder().decode(inline.data)
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching false
            try { MediaApi.hasTransparentPixels(bmp) } finally { bmp.recycle() }
        }.getOrDefault(false)
    }

    /**
     * 一键铸造透明贴纸：
     * - 已经是透明底 PNG → 直接加柔和手账白边入库（零额外生图费）；
     * - 普通不透明图 → 调表情绘图服务提取主体，兼容纯底输出后在本机抠图。
     */
    suspend fun mintFromAttachment(
        context: Context,
        image: Attachment,
        label: String,
        mediaApi: MediaApi,
        config: MediaConfig,
        onExtracted: suspend (model: String, estimatedCostFen: Int) -> Unit = { _, _ -> },
    ): CustomStickerRecord = withContext(Dispatchers.IO) {
        val inline = AttachmentFiles.materialize(context, image)
        val rawBytes = Base64.getDecoder().decode(inline.data)
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
            ?: error("Unable to decode image for sticker")
        val alreadyTransparent = try {
            MediaApi.hasTransparentPixels(decoded)
        } finally {
            decoded.recycle()
        }
        if (alreadyTransparent) {
            saveProcessedPng(label, rawBytes)
        } else {
            val extractOptions = config.stickerExtractionOptions()
            val extracted = mediaApi.generateImage(
                config = config,
                prompt = stickerExtractionPrompt(extractOptions.transparent),
                references = listOf(inline),
                options = extractOptions,
            )
            val cost = ImageOptions.estimatedCostFen(1, options = extractOptions, model = ImageOptions.pricingModel(config), output = extracted)
            onExtracted(config.imageModel, cost)
            saveExtractedSticker(label, extracted)
        }
    }

    /** 已付费的重提结果若仍没有可靠的透明轮廓，保留画面并用本地圆角装框，不重复请求。 */
    internal fun saveExtractedSticker(label: String, extracted: Attachment): CustomStickerRecord {
        val bytes = Base64.getDecoder().decode(cutOutGeneratedSticker(extracted).data)
        return saveProcessedPng(label, frameSticker(bytes, allowOpaque = true), addOutline = false)
    }

    /**
     * 直接保存绘制或上传的角色贴纸 [Bitmap] 到本地贴纸库，并同步更新内存流与 [AlieStickers]。
     * - 若带透明通道：保留主体透明轮廓并添加柔和手账白边；
     * - 若为不透明图：居中裁切缩放为圆角手账贴纸并包裹手账白边。
     */
    suspend fun addBitmapSticker(
        bitmap: Bitmap,
        label: String,
        sceneHint: String = "",
    ): Result<CustomSticker> = withContext(Dispatchers.IO) {
        runCatching {
            require(bitmap.width > 0 && bitmap.height > 0) { "贴纸图像尺寸无效" }
            val cleanLabel = label.trim().ifBlank { "角色贴纸" }.take(16)
            val cleanHint = sceneHint.trim().take(64)
            val id = buildStickerId()
            val fileName = "$id.png"
            dir.mkdirs()
            val processed = if (MediaApi.hasTransparentPixels(bitmap)) {
                addJournalWhiteOutline(bitmap)
            } else {
                formatOpaqueStickerBitmap(bitmap)
            }
            val finalBytes = try {
                ByteArrayOutputStream().use { out ->
                    check(processed.compress(Bitmap.CompressFormat.PNG, 100, out))
                    out.toByteArray()
                }
            } finally {
                if (processed !== bitmap) processed.recycle()
            }
            File(dir, fileName).writeBytes(finalBytes)
            val record = CustomStickerRecord(
                id = id,
                label = cleanLabel,
                file = fileName,
                sceneHint = cleanHint,
            )
            synchronized(this@CustomStickerStore) {
                ensureLoaded()
                val next = _flow.value.filterNot { it.id == id } + record
                persist(next)
            }
            onImagesChanged()
            record
        }
    }

    private fun frameSticker(bytes: ByteArray, allowOpaque: Boolean): ByteArray {
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("无法读取贴纸图片")
        try {
            val framed = when {
                MediaApi.hasTransparentPixels(decoded) -> addJournalWhiteOutline(decoded)
                allowOpaque -> formatOpaqueStickerBitmap(decoded)
                else -> throw IllegalArgumentException("图片未包含透明背景")
            }
            try {
                return ByteArrayOutputStream().use { out ->
                    check(framed.compress(Bitmap.CompressFormat.PNG, 100, out))
                    out.toByteArray()
                }
            } finally {
                if (framed !== decoded) framed.recycle()
            }
        } finally {
            decoded.recycle()
        }
    }

    /** 纯文件落盘入口（便于本地与 JVM 单元测试直接验证）。 */
    fun saveProcessedPng(
        label: String,
        pngBytes: ByteArray,
        addOutline: Boolean = true,
        idOverride: String? = null,
    ): CustomStickerRecord {
        val cleanLabel = label.trim().ifBlank { "自制贴纸" }.take(16)
        val id = idOverride?.takeIf { SAFE_ID.matches(it) } ?: buildStickerId()
        val fileName = "$id.png"
        dir.mkdirs()
        val finalBytes = if (addOutline) frameSticker(pngBytes, allowOpaque = false) else pngBytes
        val record = CustomStickerRecord(id = id, label = cleanLabel, file = fileName)
        synchronized(this) {
            ensureLoaded()
            indexReadFailure?.let { throw java.io.IOException("Unreadable sticker index", it) }
            val file = File(dir, fileName)
            val fresh = id != idOverride
            if (fresh) check(_flow.value.none { it.id == id } && file.createNewFile()) { "Sticker ID already in use" }
            try {
                file.writeBytes(finalBytes)
                persist(_flow.value.filterNot { it.id == id } + record)
            } catch (error: Throwable) {
                if (fresh) file.delete()
                throw error
            }
        }
        return record
    }

    fun delete(id: String) = synchronized(this) {
        ensureLoaded()
        val current = _flow.value
        val target = current.firstOrNull { it.id == id } ?: return@synchronized
        val next = current.filterNot { it.id == id }
        val toDelete = if (isImageName(target.file) && next.none { it.file == target.file }) {
            listOf(File(dir, target.file))
        } else {
            emptyList()
        }
        persist(next, toDelete)
        onImagesChanged()
    }

    /** 长按贴纸时可在同一次索引写入里完成新建和移入。 */
    @Synchronized
    internal fun createGroup(name: String, stickerId: String? = null) {
        ensureLoaded()
        val group = checkedNewGroupName(name)
        val records = if (stickerId == null) _flow.value else movedSticker(stickerId, group)
        persist(records, groups = _groups.value + group)
    }

    private fun checkedNewGroupName(name: String): String {
        val group = name.trim()
        require(validStickerGroup(group) && !reservedStickerGroup(group) && group !in _groups.value)
        return group
    }

    internal fun renameGroup(oldName: String, newName: String) = updateGroup(oldName, newName)

    internal fun deleteGroup(name: String) = updateGroup(name, null)

    @Synchronized
    private fun updateGroup(name: String, newName: String?) {
        ensureLoaded()
        val old = name.trim()
        val groups = _groups.value.toMutableList()
        val index = groups.indexOf(old)
        require(index >= 0)
        val replacement = newName?.let(::checkedNewGroupName)
        if (replacement == null) groups.removeAt(index) else groups[index] = replacement
        val records = _flow.value.map { sticker ->
            if (sticker.group == old) sticker.copy(group = replacement.orEmpty()) else sticker
        }
        persist(records, groups = groups)
    }

    @Synchronized
    internal fun moveToGroup(id: String, group: String) {
        ensureLoaded()
        require(group.isEmpty() || group in _groups.value)
        persist(movedSticker(id, group))
    }

    private fun movedSticker(id: String, group: String): List<CustomStickerRecord> {
        val records = _flow.value.toMutableList()
        val index = records.indexOfFirst { it.id == id }
        require(index >= 0)
        records[index] = records[index].copy(group = group)
        return records
    }

    @Synchronized
    fun snapshotForBackup(): BackupCustomStickers? {
        ensureLoaded()
        val items = _flow.value.filter { PersonalArchive.isSafeName(it.file) && File(dir, it.file).isFile }
        return if (items.isEmpty() && _groups.value.isEmpty()) null else BackupCustomStickers(items, _groups.value)
    }

    fun restore(incoming: BackupCustomStickers): Int = synchronized(this) {
        ensureLoaded()
        val current = _flow.value
        val existingIds = current.mapTo(HashSet()) { it.id }
        val additions = incoming.stickers.filter { item ->
            SAFE_ID.matches(item.id) &&
                item.label.isNotBlank() &&
                isImageName(item.file) && File(dir, item.file).isFile && existingIds.add(item.id)
        }.map { it.cleanGroup() }
        val merged = groupNames(_groups.value + incoming.groups, additions)
        if (additions.isNotEmpty() || merged != _groups.value) {
            persist(current + additions, groups = merged)
        }
        additions.size
    }

    /** 把不透明图裁成居中正方形圆角手账贴纸，并绕一圈奶油白边（#FFFDF7）与透明留白。 */
    private fun formatOpaqueStickerBitmap(source: Bitmap): Bitmap {
        val canvasSize = STICKER_CANVAS_EDGE
        val pad = 16f
        val borderPx = 11f
        val outerRadius = 80f
        val innerInset = pad + borderPx
        val innerSize = (canvasSize - innerInset * 2f).roundToInt().coerceAtLeast(1)
        val innerRadius = (outerRadius - borderPx).coerceAtLeast(16f)

        val side = min(source.width, source.height).coerceAtLeast(1)
        val cropX = (source.width - side) / 2
        val cropY = (source.height - side) / 2
        val result = Bitmap.createBitmap(canvasSize, canvasSize, Bitmap.Config.ARGB_8888)
        var cropped: Bitmap? = null
        var scaled: Bitmap? = null
        try {
            val square = if (cropX == 0 && cropY == 0 && source.width == side && source.height == side) {
                source
            } else {
                Bitmap.createBitmap(source, cropX, cropY, side, side).also { cropped = it }
            }
            val fg = if (square.width == innerSize && square.height == innerSize) {
                square
            } else {
                Bitmap.createScaledBitmap(square, innerSize, innerSize, true).also { scaled = it }
            }
            val canvas = Canvas(result)
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FFFDF7")
                style = Paint.Style.FILL
            }
            val outerRect = RectF(pad, pad, canvasSize - pad, canvasSize - pad)
            canvas.drawRoundRect(outerRect, outerRadius, outerRadius, borderPaint)

            val innerRect = RectF(innerInset, innerInset, canvasSize - innerInset, canvasSize - innerInset)
            val clipPath = Path().apply {
                addRoundRect(innerRect, innerRadius, innerRadius, Path.Direction.CW)
            }
            canvas.save()
            canvas.clipPath(clipPath)
            val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(fg, innerInset, innerInset, fgPaint)
            canvas.restore()
        } finally {
            scaled?.let { if (it !== source && it !== cropped) it.recycle() }
            cropped?.let { if (it !== source) it.recycle() }
        }
        return result
    }

    /** 给透明主体绕一圈柔和的手账奶油白边（#FFFDF7），再叠回清晰前景。 */
    private fun addJournalWhiteOutline(source: Bitmap): Bitmap {
        val canvasSize = STICKER_CANVAS_EDGE
        val borderPx = 11f
        val innerMax = canvasSize - (borderPx * 2f + 16f)
        val scale = innerMax / max(source.width, source.height).coerceAtLeast(1)
        val dstW = (source.width * scale).roundToInt().coerceAtLeast(1)
        val dstH = (source.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(source, dstW, dstH, true)
        val result = Bitmap.createBitmap(canvasSize, canvasSize, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(result)
            val left = (canvasSize - dstW) / 2f
            val top = (canvasSize - dstH) / 2f
            val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = PorterDuffColorFilter(Color.parseColor("#FFFDF7"), PorterDuff.Mode.SRC_IN)
            }
            val steps = 16
            for (i in 0 until steps) {
                val angle = 2.0 * PI * i / steps
                val dx = (cos(angle) * borderPx).toFloat()
                val dy = (sin(angle) * borderPx).toFloat()
                canvas.drawBitmap(scaled, left + dx, top + dy, outlinePaint)
            }
            val innerRing = borderPx * 0.55f
            for (i in 0 until 8) {
                val angle = 2.0 * PI * i / 8
                canvas.drawBitmap(
                    scaled,
                    left + (cos(angle) * innerRing).toFloat(),
                    top + (sin(angle) * innerRing).toFloat(),
                    outlinePaint,
                )
            }
            val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(scaled, left, top, fgPaint)
        } finally {
            if (scaled !== source) scaled.recycle()
        }
        return result
    }

    private fun buildStickerId(): String {
        val suffix = java.util.UUID.randomUUID().toString().replace("-", "").take(8).lowercase(Locale.US)
        return "custom_$suffix"
    }

    @Synchronized
    private fun loadFromDisk(): CustomStickerBundle {
        if (!stateFile.isFile) return CustomStickerBundle()
        return runCatching {
            val bundle = json.decodeFromString(CustomStickerBundle.serializer(), stateFile.readText(Charsets.UTF_8))
            val records = bundle.stickers
                .filter { SAFE_ID.matches(it.id) && isImageName(it.file) && File(dir, it.file).isFile }
                .distinctBy { it.id }
                .map { it.cleanGroup() }
            bundle.copy(stickers = records, groups = groupNames(bundle.groups, records))
        }.onFailure { indexReadFailure = it }.getOrDefault(CustomStickerBundle())
    }

    @Synchronized
    private fun persist(
        records: List<CustomStickerRecord>,
        filesToDelete: List<File> = emptyList(),
        groups: List<String> = _groups.value,
    ) {
        indexReadFailure?.let { throw java.io.IOException("Unreadable sticker index", it) }
        val bundle = CustomStickerBundle(stickers = records, groups = groups)
        if (isMainThread()) {
            pendingWriteJob = persistScope.launch {
                writeToDisk(bundle, filesToDelete)
            }
        } else {
            val previous = pendingWriteJob
            if (previous?.isActive == true) {
                runBlocking { previous.join() }
            }
            writeToDisk(bundle, filesToDelete)
        }
        // 后台保存只有在图片和索引均写入成功后才可供聊天和自制面板使用。
        // 先同步到 AlieStickers（含 catalogIndex），再广播 StateFlow，保证 UI 观察者立即可读最新分组索引。
        // 空分组只影响标签栏，不改变贴纸的检索词或所属分组。
        if (records != _flow.value) syncToRegistry(records)
        _groups.value = groups
        _flow.value = records
    }

    private fun writeToDisk(bundle: CustomStickerBundle, filesToDelete: List<File>) {
        dir.mkdirs()
        val tmp = File(dir, "stickers.json.tmp")
        val text = json.encodeToString(bundle)
        tmp.writeText(text, Charsets.UTF_8)
        try {
            try {
                Files.move(tmp.toPath(), stateFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), stateFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            tmp.delete()
        }
        filesToDelete.forEach { runCatching { it.delete() } }
    }

    private fun isMainThread(): Boolean = try {
        Looper.getMainLooper()?.thread === Thread.currentThread()
    } catch (_: Throwable) {
        false
    }

    private fun syncToRegistry(records: List<CustomStickerRecord>) {
        AlieStickers.setCustomStickers(records.map { it.toAlieSticker() })
    }

    companion object {
        fun isImageName(name: String): Boolean = PersonalArchive.isSafeName(name) &&
            (name.endsWith(".png", ignoreCase = true) || name.endsWith(".webp", ignoreCase = true))

        const val DIR_NAME = "custom-stickers"
        private const val STICKER_CANVAS_EDGE = 512
        private val SAFE_ID = Regex("custom_[a-z0-9_]{3,24}")
    }
}
