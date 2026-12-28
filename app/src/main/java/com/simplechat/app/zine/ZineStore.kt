package com.simplechat.app.zine

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.util.Log
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.PersonalArchive
import com.simplechat.app.db.ZineMessageRow
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardState
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
    val pendingExcerpts: List<ZineExcerpt> = emptyList(),
)

internal class ZineFinalizedException : IOException("This issue has been finalized")

/**
 * 每周手账周刊本地存储：`filesDir/zine/zine_state.json` + 封面/自定义爪印图片文件。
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

    private val persistErrorHandler = CoroutineExceptionHandler { _, error ->
        runCatching { Log.w(LOG_TAG, "Failed to persist zine state", error) }
    }
    private val persistScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO.limitedParallelism(1) + persistErrorHandler,
    )
    @Volatile
    private var loaded = false
    @Volatile
    private var loadFailed = false
    @Volatile
    private var pendingWriteJob: Job? = null

    private val _flow = MutableStateFlow(ZineState())
    val flow: StateFlow<ZineState> = _flow.asStateFlow()

    /** 内存缓存本周消息快照：切走再切回时间胶囊周刊时当日印章保持已盖状态，不会先空后补盖。 */
    @Volatile
    private var weekMessagesCache: Pair<String, List<ZineMessageRow>>? = null

    private val edits = ZineIssueEdits(this, ::persist, ::deleteFiles)
    private val images = ZineImageFiles(edits)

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

    internal fun readOrThrow(): ZineState {
        ensureLoaded()
        if (loadFailed) throw IOException("Cannot read journal data")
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
        persist(current.copy(draftSnapshot = snapshot), synchronous = true)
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

    private fun ZineIssue.cleanedForLoad(): ZineIssue {
        val issue = withoutSealedRewards()
        val cover = issue.coverFile
        val coverAvailable = cover != null && PersonalArchive.isSafeName(cover) && when {
            isCoverName(cover) -> coverFile(cover)?.isFile == true
            isClipName(cover) -> clipFile(cover)?.isFile == true
            else -> true
        }
        val magazine = magazineForCover(cover)?.takeIf {
            coverAvailable && it != cover && coverFile(it)?.isFile == true
        }
        val full = magazine != null && issue.magazineCoverIsFull
        return if (magazine == issue.magazineCoverFile && full == issue.magazineCoverIsFull) issue
        else issue.copy(magazineCoverFile = magazine, magazineCoverIsFull = full)
    }

    @Synchronized
    // 旧版在未打卡的印章里也保存了预生成图的引用。仅清理这些引用，保留已解锁的历史插图。
    private fun ZineIssue.withoutSealedRewards(): ZineIssue {
        val hidden = days.mapNotNull { day -> day.rewardFile?.takeUnless { day.done } }.toSet()
        if (hidden.isEmpty()) return this
        val photos = polaroids.filterNot { it.isReward && it.imageFile in hidden }
        return copy(
            days = days.map { day ->
                if (day.done || day.rewardFile == null) day else day.copy(
                    rewardFile = null, rewardTitle = "", milestone = false, weather = "", temp = "",
                )
            },
            polaroids = photos,
            coverFile = if (coverFile in hidden) photos.firstOrNull()?.imageFile?.takeUnless { isCoverLocked() } else coverFile,
            coverIsArtwork = coverIsArtwork && coverFile !in hidden,
        )
    }

    private fun loadFromDisk(): ZineState {
        if (!stateFile.isFile) return ZineState()
        val bundle = try {
            json.decodeFromString(ZineDiskBundle.serializer(), stateFile.readText(Charsets.UTF_8))
        } catch (error: Exception) {
            loadFailed = true
            runCatching { Log.w(LOG_TAG, "Failed to read zine_state.json; refusing overwrite", error) }
            return ZineState()
        }
        val cleanedSettings = bundle.settings.copy(
            customPawFile = bundle.settings.customPawFile?.takeIf { pawFile(it)?.isFile == true },
            customSeasonStamps = cleanedSeasonStamps(bundle.settings.customSeasonStamps),
        )
        val sortedIssues = bundle.issues
            .distinctBy { it.id }
            .map { ZineCompiler.sanitizeIssueStickers(it.cleanedForLoad()) }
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
            pendingExcerpts = bundle.pendingExcerpts,
        )
    }

    @Synchronized
    private fun persist(state: ZineState, filesToDelete: List<File> = emptyList(), synchronous: Boolean = false) {
        if (loadFailed) {
            if (synchronous) throw IOException("Cannot overwrite unreadable journal data")
            return
        }
        loaded = true
        if (!synchronous && isMainThread()) {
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
        _flow.value = state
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
            pendingExcerpts = state.pendingExcerpts,
        )
        val payload = json.encodeToString(bundle)
        val tmp = File(dir, "zine_state.json.tmp")
        try {
            tmp.writeText(payload, Charsets.UTF_8)
            try {
                Files.move(tmp.toPath(), stateFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), stateFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (tmp.isFile) tmp.delete()
        }
        filesToDelete.forEach(::deleteFileAndEvict)
    }

    private fun deleteFiles(files: List<File>) {
        if (files.isEmpty()) return
        if (isMainThread()) {
            pendingWriteJob = persistScope.launch {
                files.forEach(::deleteFileAndEvict)
            }
        } else {
            val previous = pendingWriteJob
            if (previous?.isActive == true) {
                runBlocking { previous.join() }
            }
            files.forEach(::deleteFileAndEvict)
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
    internal fun clipExcerpt(
        text: String,
        note: String,
        color: Int,
        now: Long = System.currentTimeMillis(),
        source: ZineExcerptSource? = null,
    ) = edits.clipExcerpt(text, note, color, now, source)

    @Synchronized
    internal fun removeExcerpt(entry: ZineExcerpt) = edits.removeExcerpt(entry)

    @Synchronized
    fun saveIssue(issue: ZineIssue): ZineIssue = edits.saveIssue(issue)

    @Synchronized
    internal fun setIssueLocks(issueId: String, fields: Set<ZineEditorialField>, cover: Boolean) = edits.setIssueLocks(issueId, fields, cover)

    @Synchronized
    internal fun updateWeeklyCost(original: ZineIssue, cost: ZineWeeklyCost) = edits.updateWeeklyCost(original, cost)

    @Synchronized
    fun updateEditorial(issueId: String, title: String, epigraph: String, letterText: String) = edits.updateEditorial(issueId, title, epigraph, letterText)

    @Synchronized
    internal fun finishCloudRetry(issueId: String) = edits.finishCloudRetry(issueId)

    @Synchronized
    internal fun applyPolishedEditorial(original: ZineIssue, polished: ZineIssue, scheduled: Boolean): ZineIssue? = edits.applyPolishedEditorial(original, polished, scheduled)

    @Synchronized
    fun unsealIssue(issueId: String) = edits.unsealIssue(issueId)

    @Synchronized
    fun sealCapsule(issueId: String) = edits.sealCapsule(issueId)

    @Synchronized
    internal fun attachMagazineCover(
        issueId: String,
        sourceName: String,
        fileName: String,
        design: String? = null,
        fullCover: Boolean = false,
        replaceExisting: Boolean = false,
    ): Boolean = edits.attachMagazineCover(issueId, sourceName, fileName, design, fullCover, replaceExisting)

    @Synchronized
    internal fun saveMagazineDesign(issueId: String, design: String) = edits.saveMagazineDesign(issueId, design)

    @Synchronized
    internal fun discardUnusedCover(fileName: String) = edits.discardUnusedCover(fileName)

    @Synchronized
    fun updateIssueCover(issueId: String, coverFile: String, caption: String? = null): Boolean = edits.updateIssueCover(issueId, coverFile, caption)

    @Synchronized
    fun syncMemoryPinned(memoryId: String, pinned: Boolean) = edits.syncMemoryPinned(memoryId, pinned)

    /**
     * 将最新的每日打卡与奖励图同步回已装订的对应周刊：
     * - 指定 [day] 时仅刷新包含该日的期刊；
     * - 未指定时刷新最近 2 周内的已装订期刊，确保补打卡或异步生成的奖励图都能即时补进满勤徽章。
     */
    @Synchronized
    fun syncMedication(
        medicationState: MedicationState,
        rewardState: RewardState,
        day: LocalDate? = null,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean = edits.syncMedication(medicationState, rewardState, day, zone)

    @Synchronized
    fun deleteIssue(issueId: String) = edits.deleteIssue(issueId)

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
        val issues = if (cur.settings.allowBackgroundCloud && !updated.allowBackgroundCloud) {
            cur.issues.map { if (it.pendingCloudRetry) it.copy(pendingCloudRetry = false) else it }
        } else cur.issues
        persist(cur.copy(settings = updated, issues = issues))
        return updated
    }

    /** 把生成的封面图压到长边 1600px 的 JPEG 存进 `filesDir/zine/`。 */
    suspend fun saveCoverImage(weekId: String, image: Attachment): String = images.saveCoverImage(weekId, image)

    /** 导入用户自定义满勤主徽章图片（保留 PNG 透明通道或 JPEG 居中裁剪成 384×384 方形）。 */
    suspend fun importCustomPaw(context: Context, uri: Uri): Result<String> = images.importCustomPaw(context, uri)

    /** 保存 AI 生成或内存附件为满勤主徽章图片。 */
    suspend fun saveCustomPawFromAttachment(context: Context, image: Attachment): Result<String> = images.saveCustomPawFromAttachment(context, image)

    /** 导入用户自定义的四季手账徽章图片（居中裁切缩放至 ≤384×384 PNG）。 */
    suspend fun importSeasonStamp(context: Context, animal: ZineSeasonAnimal, uri: Uri): Result<String> = images.importSeasonStamp(context, animal, uri)

    /** 保存 AI 生成或内存附件为对应四季手账徽章图片。 */
    suspend fun saveSeasonStampFromAttachment(
        context: Context,
        animal: ZineSeasonAnimal,
        image: Attachment,
    ): Result<String> = images.saveSeasonStampFromAttachment(context, animal, image)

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
     * 定稿前可补入拍立得，封面未锁定时可同时换图。尚未装订时保留到首次装订。
     */
    suspend fun clipImageToWeek(
        context: Context,
        image: Attachment,
        caption: String,
        weather: String = "",
        setAsCover: Boolean = false,
        anchor: java.time.LocalDate = java.time.LocalDate.now(),
    ): ClippedZinePolaroid = images.clipImageToWeek(context, image, caption, weather, setAsCover, anchor)

    /**
     * 在外部目录（如 `medication/`、`medication/reward/`）删除照片前调用：
     * 若历史周刊的封面或拍立得引用了 [fileName]，先将 [sourceFile] 拷贝归档到 `zine/`
     * 并改写期刊引用为独立的 `cover-*` / `clip-*` 文件名，确保旧周刊与备份永不丢图。
     */
    @Synchronized
    fun preserveExternalImage(fileName: String, sourceFile: File): Boolean {
        ensureLoaded()
        if (loadFailed) throw IOException("Cannot verify image references while the zine state is unreadable")
        return images.preserveExternalImage(fileName, sourceFile)
    }

    @Synchronized
    internal fun cleanupOrphanFiles(
        minAgeMs: Long = ORPHAN_MIN_AGE_MS,
        nowMs: Long = System.currentTimeMillis(),
    ): Int {
        ensureLoaded()
        if (!loaded || loadFailed || !dir.isDirectory) return 0
        val state = _flow.value
        val referenced = HashSet<String>()
        state.settings.customPawFile?.let(referenced::add)
        referenced.addAll(state.settings.customSeasonStamps.values)
        state.pendingCovers.values.forEach(referenced::add)
        state.clippedPolaroids.forEach { referenced.add(it.imageFile) }
        state.issues.forEach { issue ->
            issue.coverFile?.let(referenced::add)
            issue.magazineCoverFile?.let(referenced::add)
            issue.polaroids.mapNotNullTo(referenced) { it.imageFile }
            issue.days.forEach { day ->
                day.rewardFile?.let(referenced::add)
                day.photoFile?.let(referenced::add)
            }
        }
        val cutoff = nowMs - minAgeMs
        var removed = 0
        for (file in dir.listFiles().orEmpty()) {
            if (!file.isFile) continue
            val name = file.name
            val isSweepable = isCoverName(name) || isClipName(name) || isPawName(name) || isSeasonStampName(name) ||
                (name.endsWith(".tmp") && name != "zine_state.json.tmp") || name.endsWith(".part")
            if (!isSweepable || name in referenced) continue
            if (file.lastModified() > cutoff) continue
            if (runCatching { file.delete() }.getOrDefault(false)) {
                evictZineImage(name)
                removed++
            }
        }
        return removed
    }

    /** 备份恢复：补进本机没有的期数（同一周以本机为准），若本机为空则同步恢复设置。 */
    @Synchronized
    fun restore(
        incomingIssues: List<ZineIssue>,
        incomingSettings: ZineSettings?,
        incomingClips: List<ClippedZinePolaroid> = emptyList(),
        incomingPendingCovers: Map<String, String> = emptyMap(),
        incomingExcerpts: List<ZineExcerpt> = emptyList(),
    ) {
        val cur = readOrThrow()
        val localIds = cur.issues.map { it.id }.toSet()
        val added = incomingIssues.filter { it.id !in localIds }.map { it.cleanedForLoad() }
        val localClipIds = cur.clippedPolaroids.mapTo(HashSet()) { it.id }
        val addedClips = incomingClips.filter { isWeekId(it.weekId) && clipFile(it.imageFile)?.isFile == true && localClipIds.add(it.id) }
        val addedCovers = incomingPendingCovers.filter { (id, name) ->
            isWeekId(id) && id !in localIds && id !in cur.pendingCovers && coverFile(name)?.isFile == true
        }
        val settings = if (cur.issues.isEmpty() && cur.settings == ZineSettings() && incomingSettings != null) {
            incomingSettings.copy(
                // 后台云端处理的同意仅对当前设备有效。
                allowBackgroundCloud = false,
                customPawFile = incomingSettings.customPawFile?.takeIf { pawFile(it)?.isFile == true },
                customSeasonStamps = cleanedSeasonStamps(incomingSettings.customSeasonStamps),
            )
        } else {
            cur.settings
        }
        // 同一周可能在一台设备上已装订，在另一台上还是草稿。每条摘录只留一份。
        val excerpts = (cur.pendingExcerpts + incomingExcerpts + incomingIssues.filter { it.id in localIds }.flatMap { it.excerpts })
            .filter { isWeekId(it.weekId) && it.text.isNotBlank() }
            .distinctBy { it.id }.groupBy { it.weekId }.toMutableMap()
        val merged = (cur.issues + added)
            .distinctBy { it.id }
            .map { issue ->
                val pending = excerpts.remove(issue.id) ?: return@map issue
                // 同时恢复周刊与手账时，未收录的摘录也要与定稿分开。
                if (issue.isFinalized()) {
                    val saved = issue.excerpts.mapTo(hashSetOf()) { it.id }
                    excerpts[issue.id] = pending.filterNot { it.id in saved }
                    return@map issue
                }
                issue.copy(excerpts = (issue.excerpts + pending).distinctBy { it.id }.sortedByDescending { it.createdAt })
            }
            .sortedWith(compareByDescending<ZineIssue> { it.weekStartIso }.thenByDescending { it.vol })
        val restored = cur.copy(settings = settings, issues = merged, clippedPolaroids = cur.clippedPolaroids + addedClips,
            pendingCovers = cur.pendingCovers + addedCovers, pendingExcerpts = excerpts.values.flatten())
        if (restored != cur) persist(restored, synchronous = true)
    }

    internal companion object {
        private const val LOG_TAG = "ZineStore"
        private const val ORPHAN_MIN_AGE_MS = 10L * 60 * 1000L
        private val WEEK_ID = Regex("""[0-9]{4}-W[0-9]{2}""")
        private val COVER_NAME = Regex("""cover-[0-9]{4}-W[0-9]{2}--?[0-9]+\.jpg""")
        private val PAW_NAME = Regex("""custom-paw-[-0-9]+\.png""")
        private val SEASON_STAMP_NAME = Regex("""custom-stamp-(?:dog|tiger|bear|wolf)-[-0-9]+\.png""")
        private val CLIP_NAME = Regex("""clip-[0-9]{4}-W[0-9]{2}--?[0-9]+\.jpg""")

        internal fun computeCoverSampleSize(width: Int, height: Int, maxEdge: Int): Int {
            val target = maxEdge.coerceAtLeast(1)
            val longest = max(width, height)
            if (longest <= 0) return 1
            var sample = 1
            while (longest / (sample * 2) >= target) sample *= 2
            return sample
        }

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
