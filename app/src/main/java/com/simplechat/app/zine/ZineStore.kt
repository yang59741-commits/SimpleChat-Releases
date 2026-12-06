package com.simplechat.app.zine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Looper
import android.util.Base64
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentImport
import com.simplechat.app.data.PersonalArchive
import com.simplechat.app.db.ZineMessageRow
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt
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
internal data class ZineDiskBundle(
    val settings: ZineSettings = ZineSettings(),
    val issues: List<ZineIssue> = emptyList(),
    val dismissedBannerIssueId: String? = null,
    val clippedPolaroids: List<ClippedZinePolaroid> = emptyList(),
    val pendingCovers: Map<String, String> = emptyMap(),
    val draftSnapshot: ZineDraftSnapshot? = null,
)

/**
 * 每周手账周刊本地存储：`filesDir/zine/zine_state.json` + 封面与自定义徽章图片文件。
 *
 * 与 `MedicationStore` / `RewardStore` 同样坚持本地优先，不建 Room 新表、不触发数据库迁移。
 */
class ZineStore internal constructor(filesDir: File) {
    constructor(context: Context) : this(context.applicationContext.filesDir)

    val dir: File = File(filesDir, "zine")
    private val stateFile: File = File(dir, "zine_state.json")

    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    @Volatile
    private var loaded = false
    @Volatile
    private var pendingWriteJob: Job? = null

    private val _flow = MutableStateFlow(ZineState())
    val flow: StateFlow<ZineState> = _flow.asStateFlow()

    /** 内存缓存本周消息快照：切走再切回时间胶囊周刊时当日印章保持已盖状态，不会先空后补盖。 */
    @Volatile
    private var weekMessagesCache: Pair<String, List<ZineMessageRow>>? = null

    init {
        persistScope.launch(Dispatchers.IO) { ensureLoaded() }
    }

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            _flow.value = loadFromDisk()
            loaded = true
        }
    }

    fun read(): ZineState {
        ensureLoaded()
        return _flow.value
    }

    internal fun cachedWeekMessages(weekId: String): List<ZineMessageRow>? =
        weekMessagesCache?.takeIf { it.first == weekId }?.second

    internal fun cacheWeekMessages(weekId: String, messages: List<ZineMessageRow>) {
        weekMessagesCache = weekId to messages
    }

    @Synchronized
    internal fun updateDraftSnapshot(snapshot: ZineDraftSnapshot) {
        val current = read()
        if (current.draftSnapshot == snapshot) return
        persist(current.copy(draftSnapshot = snapshot))
    }

    internal fun coverFile(name: String?): File? = name?.takeIf(::isCoverName)?.let { imageFile(dir, it) }

    internal fun pawFile(name: String?): File? = name?.takeIf(::isPawName)?.let { imageFile(dir, it) }

    internal fun seasonStampFile(name: String?): File? = name?.takeIf(::isSeasonStampName)?.let { imageFile(dir, it) }

    internal fun seasonStampFile(settings: ZineSettings, animal: ZineSeasonAnimal): File? =
        seasonStampFile(settings.customSeasonStamps[animal.id])

    internal fun badgeFile(slot: ZineBadgeSlot, settings: ZineSettings): File? = when (val season = slot.season) {
        null -> pawFile(settings.customPawFile)
        else -> seasonStampFile(settings, season)
    }

    internal fun clipFile(name: String?): File? = name?.takeIf(::isClipName)?.let { imageFile(dir, it) }

    private fun cleanedSeasonStamps(raw: Map<String, String>): Map<String, String> =
        raw.filter { (key, fileName) ->
            ZineSeasonAnimal.entries.any { it.id == key } &&
                fileName.startsWith("custom-stamp-$key-") &&
                seasonStampFile(fileName)?.isFile == true
        }

    @Synchronized
    private fun loadFromDisk(): ZineState {
        if (!stateFile.isFile) return ZineState()
        val bundle = runCatching {
            json.decodeFromString(ZineDiskBundle.serializer(), stateFile.readText(Charsets.UTF_8))
        }.getOrDefault(ZineDiskBundle())
        val cleanedSettings = bundle.settings.copy(
            customPawFile = bundle.settings.customPawFile?.takeIf { pawFile(it)?.isFile == true },
            customSeasonStamps = cleanedSeasonStamps(bundle.settings.customSeasonStamps),
        )
        val sortedIssues = bundle.issues
            .distinctBy { it.id }
            .sortedWith(compareByDescending<ZineIssue> { it.weekStartIso }.thenByDescending { it.vol })
        val validClips = bundle.clippedPolaroids.filter { clipFile(it.imageFile)?.isFile == true }
        val validPendingCovers = bundle.pendingCovers.filterValues { coverFile(it)?.isFile == true }
        return ZineState(
            settings = cleanedSettings,
            issues = sortedIssues,
            dismissedBannerIssueId = bundle.dismissedBannerIssueId,
            clippedPolaroids = validClips,
            pendingCovers = validPendingCovers,
            draftSnapshot = bundle.draftSnapshot,
        )
    }

    @Synchronized
    private fun persist(state: ZineState, filesToDelete: List<File> = emptyList()) {
        loaded = true
        _flow.value = state
        if (isMainThread()) {
            pendingWriteJob = persistScope.launch {
                writeStateToDisk(state, filesToDelete)
            }
        } else {
            val previous = pendingWriteJob
            if (previous?.isActive == true) {
                runBlocking { previous.join() }
            }
            writeStateToDisk(state, filesToDelete)
        }
    }

    private fun writeStateToDisk(state: ZineState, filesToDelete: List<File>) {
        dir.mkdirs()
        val bundle = ZineDiskBundle(
            settings = state.settings,
            issues = state.issues,
            dismissedBannerIssueId = state.dismissedBannerIssueId,
            clippedPolaroids = state.clippedPolaroids,
            pendingCovers = state.pendingCovers,
            draftSnapshot = state.draftSnapshot,
        )
        val payload = json.encodeToString(bundle)
        val tmp = File(dir, "zine_state.json.tmp")
        tmp.writeText(payload, Charsets.UTF_8)
        if (!tmp.renameTo(stateFile)) {
            stateFile.writeText(payload, Charsets.UTF_8)
            tmp.delete()
        }
        filesToDelete.forEach { runCatching { it.delete() } }
    }

    private fun deleteFiles(files: List<File>) {
        if (files.isEmpty()) return
        if (isMainThread()) {
            pendingWriteJob = persistScope.launch {
                files.forEach { runCatching { it.delete() } }
            }
        } else {
            val previous = pendingWriteJob
            if (previous?.isActive == true) {
                runBlocking { previous.join() }
            }
            files.forEach { runCatching { it.delete() } }
        }
    }

    private fun isMainThread(): Boolean = try {
        Looper.getMainLooper()?.thread === Thread.currentThread()
    } catch (_: Throwable) {
        false
    }

    @Synchronized
    fun nextVolumeNumber(weekId: String): Int {
        ensureLoaded()
        val current = _flow.value.issues
        current.firstOrNull { it.id == weekId }?.let { return it.vol }
        return (current.maxOfOrNull { it.vol } ?: 0) + 1
    }

    @Synchronized
    fun saveIssue(issue: ZineIssue) {
        ensureLoaded()
        val cur = _flow.value
        val existing = cur.issues.firstOrNull { it.id == issue.id }
        val oldCover = existing?.coverFile?.takeIf { coverFile(it)?.isFile == true }
        val keepOldCover = oldCover != null && (issue.autoBound || coverFile(issue.coverFile)?.isFile != true)
        val manualCover = cur.pendingCovers[issue.id]?.takeIf { coverFile(it)?.isFile == true }
        val clips = cur.clippedPolaroids.filter { it.weekId == issue.id }.sortedByDescending { it.createdAt }.map { it.toPolaroid() }
        val saved = issue.copy(
            coverFile = manualCover ?: if (keepOldCover) oldCover else issue.coverFile,
            polaroids = if (clips.isEmpty()) issue.polaroids else
                (clips + issue.polaroids).distinctBy { it.imageFile }.take(6),
            autoBound = issue.autoBound || existing?.autoBound == true,
            capsuleSealed = issue.capsuleSealed || existing?.capsuleSealed == true,
            sealed = issue.sealed && existing?.sealed != false,
        )
        val nextIssues = (cur.issues.filterNot { it.id == saved.id } + saved)
            .sortedWith(compareByDescending<ZineIssue> { it.weekStartIso }.thenByDescending { it.vol })
        val nextState = cur.copy(issues = nextIssues)
        val toDelete = buildList {
            unusedCoverFile(nextState, oldCover)?.let(::add)
            if (issue.coverFile != saved.coverFile) unusedCoverFile(nextState, issue.coverFile)?.let(::add)
        }.distinct()
        persist(nextState, toDelete)
    }

    @Synchronized
    fun unsealIssue(issueId: String) {
        ensureLoaded()
        val cur = _flow.value
        val next = cur.issues.map { if (it.id == issueId) it.copy(sealed = false) else it }
        if (next != cur.issues) persist(cur.copy(issues = next))
    }

    @Synchronized
    fun sealCapsule(issueId: String) {
        ensureLoaded()
        val cur = _flow.value
        val next = cur.issues.map { if (it.id == issueId) it.copy(capsuleSealed = true) else it }
        if (next != cur.issues) persist(cur.copy(issues = next))
    }

    @Synchronized
    fun updateIssueCover(issueId: String, coverFile: String, caption: String? = null) {
        ensureLoaded()
        val cur = _flow.value
        val old = cur.issues.firstOrNull { it.id == issueId }
        if (old == null) {
            unusedCoverFile(cur, coverFile)?.let { deleteFiles(listOf(it)) }
            return
        }
        val next = cur.issues.map {
            if (it.id == issueId) {
                it.copy(
                    coverFile = coverFile,
                    coverCaption = caption?.takeIf { c -> c.isNotBlank() } ?: it.coverCaption,
                )
            } else it
        }
        val nextState = cur.copy(issues = next, pendingCovers = cur.pendingCovers - issueId)
        val toDelete = listOfNotNull(
            unusedCoverFile(nextState, old.coverFile),
            unusedCoverFile(nextState, cur.pendingCovers[issueId]),
        ).distinct()
        persist(nextState, toDelete)
    }

    private fun unusedCoverFile(state: ZineState, name: String?): File? =
        if (name != null && name !in state.pendingCovers.values && state.issues.none { it.coverFile == name }) {
            coverFile(name)
        } else {
            null
        }

    private fun unusedClipFiles(state: ZineState, candidates: List<String>): List<File> {
        if (candidates.isEmpty()) return emptyList()
        val retained = state.clippedPolaroids.mapTo(HashSet()) { it.imageFile }
        state.issues.forEach { issue ->
            issue.coverFile?.let(retained::add)
            issue.polaroids.mapNotNullTo(retained) { it.imageFile }
        }
        return candidates.filterNot(retained::contains).distinct().mapNotNull { clipFile(it) }
    }

    @Synchronized
    fun syncMemoryPinned(memoryId: String, pinned: Boolean) {
        ensureLoaded()
        val cur = _flow.value
        var changed = false
        val next = cur.issues.map { issue ->
            if (issue.memories.none { it.id == memoryId }) {
                issue
            } else {
                changed = true
                issue.copy(
                    memories = issue.memories.map { if (it.id == memoryId) it.copy(pinned = pinned) else it },
                )
            }
        }
        if (changed) persist(cur.copy(issues = next))
    }

    @Synchronized
    fun deleteIssue(issueId: String) {
        ensureLoaded()
        val cur = _flow.value
        val target = cur.issues.firstOrNull { it.id == issueId } ?: return
        val removed = cur.clippedPolaroids.filter { it.weekId == issueId }
        val nextState = cur.copy(
            issues = cur.issues.filterNot { it.id == issueId },
            clippedPolaroids = cur.clippedPolaroids.filterNot { it.weekId == issueId },
            pendingCovers = cur.pendingCovers - issueId,
        )
        val toDelete = buildList {
            unusedCoverFile(nextState, target.coverFile)?.let(::add)
            unusedCoverFile(nextState, cur.pendingCovers[issueId])?.let(::add)
            addAll(unusedClipFiles(nextState, removed.map { it.imageFile } + target.polaroids.mapNotNull { it.imageFile } + listOfNotNull(target.coverFile)))
        }.distinct()
        persist(nextState, toDelete)
    }

    @Synchronized
    fun dismissArrivalBanner(issueId: String) {
        ensureLoaded()
        val cur = _flow.value
        persist(cur.copy(dismissedBannerIssueId = issueId))
    }

    @Synchronized
    fun updateSettings(transform: (ZineSettings) -> ZineSettings): ZineSettings {
        ensureLoaded()
        val cur = _flow.value
        val updated = transform(cur.settings)
        persist(cur.copy(settings = updated))
        return updated
    }

    /** 把生成的封面图压到长边 1600px 的 JPEG 存进 `filesDir/zine/`。 */
    suspend fun saveCoverImage(weekId: String, image: Attachment): String = withContext(Dispatchers.IO) {
        require(isWeekId(weekId))
        val bytes = Base64.decode(image.data, Base64.DEFAULT)
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("undecodable cover image")
        val scale = MAX_COVER_EDGE.toFloat() / max(decoded.width, decoded.height)
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).roundToInt().coerceAtLeast(1),
                (decoded.height * scale).roundToInt().coerceAtLeast(1),
                true,
            ).also { decoded.recycle() }
        } else {
            decoded
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 90, out)
        scaled.recycle()
        dir.mkdirs()
        writeWeekImage("cover", weekId, out.toByteArray())
    }

    private fun centerCropSquareBitmap(decoded: Bitmap, maxEdge: Int = 384): Bitmap {
        val edge = minOf(decoded.width, decoded.height).coerceAtLeast(1)
        val left = (decoded.width - edge) / 2
        val top = (decoded.height - edge) / 2
        val cropped = Bitmap.createBitmap(decoded, left, top, edge, edge)
        if (cropped !== decoded) decoded.recycle()
        val targetSize = minOf(maxEdge, edge)
        return if (edge > targetSize) {
            Bitmap.createScaledBitmap(cropped, targetSize, targetSize, true).also { cropped.recycle() }
        } else {
            cropped
        }
    }

    private fun decodeAttachmentBitmap(context: Context, image: Attachment): Bitmap {
        val inline = com.simplechat.app.data.AttachmentFiles.materialize(context, image)
        val bytes = Base64.decode(inline.data, Base64.DEFAULT)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("undecodable badge image")
    }

    private fun saveBadgeBitmap(slot: ZineBadgeSlot, decoded: Bitmap): String {
        val scaled = centerCropSquareBitmap(decoded, maxEdge = 384)
        dir.mkdirs()
        val prefix = when (val season = slot.season) {
            null -> "custom-paw-"
            else -> "custom-stamp-${season.id}-"
        }
        val output = File.createTempFile(prefix, ".png", dir)
        try {
            output.outputStream().use { stream -> check(scaled.compress(Bitmap.CompressFormat.PNG, 100, stream)) }
            synchronized(this@ZineStore) {
                val curSettings = read().settings
                val previous = badgeFile(slot, curSettings)
                updateSettings { s ->
                    when (val season = slot.season) {
                        null -> s.copy(customPawFile = output.name)
                        else -> s.copy(customSeasonStamps = s.customSeasonStamps + (season.id to output.name))
                    }
                }
                if (previous != null && previous.name != output.name) {
                    runCatching { previous.delete() }
                }
            }
            ZineStamps.clearStampCache()
            return output.name
        } catch (error: Exception) {
            output.delete()
            throw error
        } finally {
            scaled.recycle()
        }
    }

    /** 导入用户自定义满勤主徽章图片（保留 PNG 透明通道或 JPEG 居中裁剪成 384×384 方形）。 */
    suspend fun importCustomPaw(context: Context, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val decoded = AttachmentImport.decodeImage(context, uri, maxSide = 768)
            saveBadgeBitmap(ZineBadgeSlot.ATTENDANCE, decoded)
        }
    }

    /** 保存 AI 生成或内存附件为满勤主徽章图片。 */
    suspend fun saveCustomPawFromAttachment(context: Context, image: Attachment): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val decoded = decodeAttachmentBitmap(context, image)
            saveBadgeBitmap(ZineBadgeSlot.ATTENDANCE, decoded)
        }
    }

    /** 导入用户自定义的四季手账徽章图片（居中裁切缩放至 ≤384×384 PNG）。 */
    suspend fun importSeasonStamp(context: Context, animal: ZineSeasonAnimal, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val decoded = AttachmentImport.decodeImage(context, uri, maxSide = 768)
            saveBadgeBitmap(ZineBadgeSlot.fromAnimal(animal), decoded)
        }
    }

    /** 保存 AI 生成或内存附件为对应四季手账徽章图片。 */
    suspend fun saveSeasonStampFromAttachment(
        context: Context,
        animal: ZineSeasonAnimal,
        image: Attachment,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val decoded = decodeAttachmentBitmap(context, image)
            saveBadgeBitmap(ZineBadgeSlot.fromAnimal(animal), decoded)
        }
    }

    /** 导入指定槽位（满勤主徽章或四季徽章）的本地图片。 */
    suspend fun importBadge(context: Context, slot: ZineBadgeSlot, uri: Uri): Result<String> =
        when (val season = slot.season) {
            null -> importCustomPaw(context, uri)
            else -> importSeasonStamp(context, season, uri)
        }

    /** 将 AI 生成的附件直接应用到指定徽章槽位。 */
    suspend fun saveBadgeFromAttachment(context: Context, slot: ZineBadgeSlot, image: Attachment): Result<String> =
        when (val season = slot.season) {
            null -> saveCustomPawFromAttachment(context, image)
            else -> saveSeasonStampFromAttachment(context, season, image)
        }

    @Synchronized
    fun resetCustomPaw() {
        ensureLoaded()
        val cur = _flow.value
        val previous = pawFile(cur.settings.customPawFile)
        persist(cur.copy(settings = cur.settings.copy(customPawFile = null)), listOfNotNull(previous))
        ZineStamps.clearStampCache()
    }

    @Synchronized
    fun resetSeasonStamp(animal: ZineSeasonAnimal) {
        ensureLoaded()
        val cur = _flow.value
        val previous = seasonStampFile(cur.settings, animal)
        val nextMap = cur.settings.customSeasonStamps - animal.id
        persist(cur.copy(settings = cur.settings.copy(customSeasonStamps = nextMap)), listOfNotNull(previous))
        ZineStamps.clearStampCache()
    }

    @Synchronized
    fun resetBadge(slot: ZineBadgeSlot) {
        when (val season = slot.season) {
            null -> resetCustomPaw()
            else -> resetSeasonStamp(season)
        }
    }

    @Synchronized
    fun updateCustomBadgePrompt(prompt: String): ZineSettings =
        updateSettings { it.copy(customBadgePrompt = prompt.trim()) }

    @Synchronized
    fun resetCustomBadgePrompt(): ZineSettings =
        updateSettings { it.copy(customBadgePrompt = "") }

    /**
     * 一键将任意生成图夹进本周周刊拍立得墙（并可选同时设为本周周刊封面）。
     *
     * 若本周周刊已经装订，立即补入该期拍立得并可实时换封面；尚未装订则存入待装订池，周日装订时自动排入。
     */
    suspend fun clipImageToWeek(
        context: Context,
        image: Attachment,
        caption: String,
        weather: String = "",
        setAsCover: Boolean = false,
        anchor: java.time.LocalDate = java.time.LocalDate.now(),
    ): ClippedZinePolaroid = withContext(Dispatchers.IO) {
        val inline = com.simplechat.app.data.AttachmentFiles.materialize(context, image)
        val window = ZineCompiler.weekWindow(anchor)
        val bytes = Base64.decode(inline.data, Base64.DEFAULT)
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("undecodable clip image")
        val scale = MAX_COVER_EDGE.toFloat() / max(decoded.width, decoded.height).coerceAtLeast(1)
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).roundToInt().coerceAtLeast(1),
                (decoded.height * scale).roundToInt().coerceAtLeast(1),
                true,
            ).also { decoded.recycle() }
        } else decoded
        val jpegBytes = ByteArrayOutputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 90, out)
            out.toByteArray()
        }
        scaled.recycle()
        dir.mkdirs()
        val now = System.currentTimeMillis()
        val clipFileName = writeWeekImage("clip", window.id, jpegBytes)
        var coverFileName: String? = null
        try {
            if (setAsCover) coverFileName = writeWeekImage("cover", window.id, jpegBytes)
            val weekdays = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
            val wd = weekdays[(anchor.dayOfWeek.value - 1).coerceIn(0, 6)]
            val md = "%02d.%02d".format(anchor.monthValue, anchor.dayOfMonth)
            val cleanTitle = caption.trim().take(24).ifBlank { "$md 手账画作" }
            val entry = ClippedZinePolaroid(
                weekId = window.id,
                day = wd,
                date = md,
                title = cleanTitle,
                weather = weather.trim(),
                imageFile = clipFileName,
                createdAt = now,
            )
            synchronized(this@ZineStore) {
                ensureLoaded()
                val cur = _flow.value
                val nextClips = (cur.clippedPolaroids + entry).takeLast(36)
                val nextPendingCovers = if (coverFileName != null) {
                    cur.pendingCovers + (window.id to coverFileName)
                } else cur.pendingCovers
                val hasCurrentIssue = cur.issues.any { it.id == window.id }
                val nextIssues = if (hasCurrentIssue) {
                    cur.issues.map { issue ->
                        if (issue.id != window.id) issue
                        else {
                            val mergedPolaroids = (listOf(entry.toPolaroid()) + issue.polaroids)
                                .distinctBy { it.imageFile }
                                .take(6)
                            issue.copy(
                                polaroids = mergedPolaroids,
                                coverFile = coverFileName ?: issue.coverFile,
                                coverCaption = if (coverFileName != null && caption.isNotBlank()) cleanTitle else issue.coverCaption,
                            )
                        }
                    }
                } else cur.issues
                val nextState = cur.copy(issues = nextIssues, clippedPolaroids = nextClips, pendingCovers = nextPendingCovers)
                val toDelete = buildList {
                    if (coverFileName != null) {
                        unusedCoverFile(nextState, cur.pendingCovers[window.id])?.let(::add)
                        unusedCoverFile(nextState, cur.issues.firstOrNull { it.id == window.id }?.coverFile)?.let(::add)
                    }
                    val dropped = cur.clippedPolaroids.dropLast((nextClips.size - 1).coerceAtLeast(0))
                    addAll(unusedClipFiles(nextState, dropped.map { it.imageFile }))
                }.distinct()
                persist(nextState, toDelete)
            }
            entry
        } catch (error: Exception) {
            synchronized(this@ZineStore) {
                ensureLoaded()
                val state = _flow.value
                val toDelete = buildList {
                    addAll(unusedClipFiles(state, listOf(clipFileName)))
                    unusedCoverFile(state, coverFileName)?.let(::add)
                }.distinct()
                deleteFiles(toDelete)
            }
            throw error
        }
    }

    /**
     * 在外部目录（如 `medication/`、`medication/reward/`）删除照片前调用：
     * 若历史周刊的封面或拍立得引用了 [fileName]，先将 [sourceFile] 拷贝归档到 `zine/`
     * 并改写期刊引用为独立的 `cover-*` / `clip-*` 文件名，确保旧周刊与备份永不丢图。
     */
    @Synchronized
    fun preserveExternalImage(fileName: String, sourceFile: File): Boolean {
        ensureLoaded()
        if (fileName.isBlank() || !sourceFile.isFile) return false
        val cur = _flow.value
        val referenced = cur.issues.any { issue ->
            issue.coverFile == fileName ||
                issue.polaroids.any { it.imageFile == fileName } ||
                issue.days.any { it.rewardFile == fileName || it.photoFile == fileName }
        }
        if (!referenced) return false
        val bytes = sourceFile.readBytes()
        if (bytes.isEmpty()) return false
        dir.mkdirs()
        val createdFiles = mutableListOf<File>()
        return try {
            val nextIssues = cur.issues.map { issue ->
                val safeWeekId = issue.id.takeIf(::isWeekId) ?: "2026-W01"
                val nextCover = if (issue.coverFile == fileName) {
                    writeWeekImage("cover", safeWeekId, bytes).also { createdFiles += File(dir, it) }
                } else {
                    issue.coverFile
                }
                val hasPolaroidRef = issue.polaroids.any { it.imageFile == fileName }
                val hasMedDayRef = issue.days.any { it.rewardFile == fileName || it.photoFile == fileName }
                val archivedClip = if (hasPolaroidRef || hasMedDayRef) {
                    writeWeekImage("clip", safeWeekId, bytes).also { createdFiles += File(dir, it) }
                } else {
                    null
                }
                val nextPolaroids = if (hasPolaroidRef && archivedClip != null) {
                    issue.polaroids.map { polaroid ->
                        if (polaroid.imageFile == fileName) polaroid.copy(imageFile = archivedClip) else polaroid
                    }
                } else {
                    issue.polaroids
                }
                val nextDays = if (hasMedDayRef && archivedClip != null) {
                    issue.days.map { day ->
                        day.copy(
                            rewardFile = if (day.rewardFile == fileName) archivedClip else day.rewardFile,
                            photoFile = if (day.photoFile == fileName) archivedClip else day.photoFile,
                        )
                    }
                } else {
                    issue.days
                }
                if (nextCover != issue.coverFile || nextPolaroids != issue.polaroids || nextDays != issue.days) {
                    issue.copy(coverFile = nextCover, polaroids = nextPolaroids, days = nextDays)
                } else {
                    issue
                }
            }
            persist(cur.copy(issues = nextIssues))
            true
        } catch (error: Exception) {
            createdFiles.forEach { runCatching { it.delete() } }
            throw error
        }
    }

    private fun writeWeekImage(prefix: String, weekId: String, bytes: ByteArray): String {
        val output = File.createTempFile("$prefix-$weekId-", ".jpg", dir)
        try {
            output.writeBytes(bytes)
            return output.name
        } catch (error: Exception) {
            output.delete()
            throw error
        }
    }

    /** 备份恢复：补进本机没有的期数（同一周以本机为准），若本机为空则同步恢复设置。 */
    @Synchronized
    fun restore(
        incomingIssues: List<ZineIssue>,
        incomingSettings: ZineSettings?,
        incomingClips: List<ClippedZinePolaroid> = emptyList(),
        incomingPendingCovers: Map<String, String> = emptyMap(),
    ) {
        ensureLoaded()
        val cur = _flow.value
        val localIds = cur.issues.map { it.id }.toSet()
        val added = incomingIssues.filter { it.id !in localIds }
        val localClipIds = cur.clippedPolaroids.mapTo(HashSet()) { it.id }
        val addedClips = incomingClips.filter { isWeekId(it.weekId) && clipFile(it.imageFile)?.isFile == true && localClipIds.add(it.id) }
        val addedCovers = incomingPendingCovers.filter { (id, name) ->
            isWeekId(id) && id !in localIds && id !in cur.pendingCovers && coverFile(name)?.isFile == true
        }
        val settings = if (cur.issues.isEmpty() && cur.settings == ZineSettings() && incomingSettings != null) {
            incomingSettings.copy(
                customPawFile = incomingSettings.customPawFile?.takeIf { pawFile(it)?.isFile == true },
                customSeasonStamps = cleanedSeasonStamps(incomingSettings.customSeasonStamps),
                allowBackgroundCloud = cur.settings.allowBackgroundCloud,
            )
        } else {
            cur.settings
        }
        if (added.isEmpty() && addedClips.isEmpty() && addedCovers.isEmpty() && settings == cur.settings) return
        val merged = (cur.issues + added)
            .distinctBy { it.id }
            .sortedWith(compareByDescending<ZineIssue> { it.weekStartIso }.thenByDescending { it.vol })
        persist(cur.copy(settings = settings, issues = merged, clippedPolaroids = cur.clippedPolaroids + addedClips,
            pendingCovers = cur.pendingCovers + addedCovers))
    }

    internal companion object {
        private const val MAX_COVER_EDGE = 1600
        private val WEEK_ID = Regex("""[0-9]{4}-W[0-9]{2}""")
        private val COVER_NAME = Regex("""cover-[0-9]{4}-W[0-9]{2}--?[0-9]+\.jpg""")
        private val PAW_NAME = Regex("""custom-paw-[-0-9]+\.png""")
        private val SEASON_STAMP_NAME = Regex("""custom-stamp-(?:dog|tiger|bear|wolf)-[-0-9]+\.png""")
        private val CLIP_NAME = Regex("""clip-[0-9]{4}-W[0-9]{2}--?[0-9]+\.jpg""")

        fun isWeekId(id: String): Boolean = WEEK_ID.matches(id)
        fun isCoverName(name: String): Boolean = COVER_NAME.matches(name)
        fun isPawName(name: String): Boolean = PAW_NAME.matches(name)
        fun isSeasonStampName(name: String): Boolean = SEASON_STAMP_NAME.matches(name)
        fun isClipName(name: String): Boolean = CLIP_NAME.matches(name)

        fun imageFile(directory: File, name: String): File? {
            if (!PersonalArchive.isSafeName(name) ||
                name.substringAfterLast('.').lowercase() !in setOf("jpg", "jpeg", "png", "webp")) return null
            val file = File(directory.canonicalFile, name)
            return file.takeIf { it.canonicalFile == file }
        }
    }
}
