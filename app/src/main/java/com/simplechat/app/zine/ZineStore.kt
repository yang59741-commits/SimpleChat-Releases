package com.simplechat.app.zine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Looper
import android.util.Base64
import android.util.Log
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentImport
import com.simplechat.app.data.PersonalArchive
import com.simplechat.app.db.ZineMessageRow
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardState
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.roundToInt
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

    private fun deleteFileAndEvict(file: File) {
        runCatching { file.delete() }
        evictZineImage(file.name)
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
    ) {
        require(text.isNotBlank() && text.length <= 2000 && note.length <= 160 && color in 0..3)
        val date = java.time.Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
        val week = ZineCompiler.weekWindow(date).id
        val entry = ZineExcerpt(java.util.UUID.randomUUID().toString(), week, text.trim(), note.trim(), color, now, source)
        val state = read()
        val current = state.issues.firstOrNull { it.id == week }
        // 手账允许继续摘录。已定稿的周刊只保留装订时收录的内容。
        persist(if (current != null && !current.isFinalized()) {
            state.copy(issues = state.issues.map { if (it.id == week) it.copy(excerpts = listOf(entry) + it.excerpts) else it })
        } else {
            state.copy(pendingExcerpts = listOf(entry) + state.pendingExcerpts)
        }, synchronous = true)
    }

    @Synchronized
    internal fun removeExcerpt(entry: ZineExcerpt) {
        val state = read()
        val current = state.issues.firstOrNull { it.id == entry.weekId }
        if (current != null && current.isFinalized() && current.excerpts.any { it.id == entry.id }) {
            throw ZineFinalizedException()
        }
        persist(state.copy(
            issues = state.issues.map { issue ->
                if (issue.id == entry.weekId) issue.copy(excerpts = issue.excerpts.filterNot { it.id == entry.id }) else issue
            },
            pendingExcerpts = state.pendingExcerpts.filterNot { it.id == entry.id },
        ), synchronous = true)
    }

    @Synchronized
    fun saveIssue(issue: ZineIssue): ZineIssue {
        ensureLoaded()
        val cur = _flow.value
        val existing = cur.issues.firstOrNull { it.id == issue.id }
        val now = System.currentTimeMillis()
        // 装订可能跨过截止时间。只回收未被引用的候选封面，不能用迟到的结果替换定稿。
        if (existing != null && existing.isFinalized(now)) {
            val pending = cur.pendingCovers[issue.id]
            val next = if (pending == null) cur else cur.copy(pendingCovers = cur.pendingCovers - issue.id)
            val discarded = listOfNotNull(pending, issue.coverFile).distinct().mapNotNull { unusedCoverFile(next, it) }
            if (pending != null) persist(next, discarded, synchronous = true) else deleteFiles(discarded)
            return existing
        }
        val oldCover = existing?.coverFile?.takeIf { coverFile(it)?.isFile == true }
        val keepOldCover = oldCover != null && (issue.autoBound || coverFile(issue.coverFile)?.isFile != true)
        val manualCover = cur.pendingCovers[issue.id]?.takeIf { coverFile(it)?.isFile == true }
        val nextCover = when {
            existing != null && existing.isCoverLocked(now) -> existing.coverAfterCheckIns(issue.days)
            manualCover != null -> manualCover
            keepOldCover -> oldCover
            else -> issue.coverFile
        }
        val clips = cur.clippedPolaroids.filter { it.weekId == issue.id }.sortedByDescending { it.createdAt }.map { it.toPolaroid() }
        val nextMagazine = existing?.magazineForCover(nextCover)
        val saved = issue.copy(
            createdAt = issue.createdAt.takeIf { it > 0L } ?: now,
            firstBoundAt = existing?.firstBoundAt ?: existing?.createdAt ?: issue.firstBoundAt,
            coverLockedByUser = existing?.coverLockedByUser ?: issue.coverLockedByUser,
            coverCaption = if (existing?.isCoverLocked(now) == true) existing.coverCaption else issue.coverCaption,
            excerpts = existing?.excerpts ?: (cur.excerptsFor(issue.id) + issue.excerpts).distinctBy { it.id },
            coverFile = nextCover,
            coverIsArtwork = when {
                nextCover == null -> false
                nextCover == existing?.coverFile -> existing.coverIsArtwork
                nextCover == manualCover -> true
                else -> issue.coverIsArtwork || clips.any { it.imageFile == nextCover }
            },
            magazineCoverFile = nextMagazine,
            magazineCoverIsFull = nextMagazine != null && existing.magazineCoverIsFull,
            magazineDesign = issue.magazineDesign ?: existing?.magazineDesign,
            polaroids = if (clips.isEmpty()) issue.polaroids else
                (clips + issue.polaroids).distinctBy { it.imageFile }.take(6),
            autoBound = issue.autoBound || existing?.autoBound == true,
            capsuleSealed = issue.capsuleSealed || existing?.capsuleSealed == true,
            sealed = issue.sealed && existing?.sealed != false,
        ).keepEditorialFrom(existing, scheduled = issue.autoBound)
        val nextIssues = (cur.issues.filterNot { it.id == saved.id } + saved)
            .sortedWith(compareByDescending<ZineIssue> { it.weekStartIso }.thenByDescending { it.vol })
        val nextState = cur.copy(
            issues = nextIssues, pendingCovers = cur.pendingCovers - issue.id,
            pendingExcerpts = cur.pendingExcerpts.filterNot { it.weekId == issue.id },
        )
        val toDelete = buildList {
            unusedCoverFile(nextState, oldCover)?.let(::add)
            unusedCoverFile(nextState, existing?.magazineCoverFile)?.let(::add)
            unusedCoverFile(nextState, manualCover)?.let(::add)
            if (issue.coverFile != saved.coverFile) unusedCoverFile(nextState, issue.coverFile)?.let(::add)
        }.distinct()
        persist(nextState, toDelete, synchronous = true)
        return saved
    }

    @Synchronized
    internal fun setIssueLocks(issueId: String, fields: Set<ZineEditorialField>, cover: Boolean) {
        val state = read()
        val updated = state.issues.map { issue ->
            if (issue.id != issueId || issue.isFinalized()) issue else issue.copy(
                lockedFields = fields,
                coverLockedByUser = cover,
                pendingCloudRetry = issue.pendingCloudRetry && (issue.editedFields + fields).size < ZineEditorialField.entries.size,
            )
        }
        if (updated != state.issues) persist(state.copy(issues = updated))
    }

    @Synchronized
    internal fun updateWeeklyCost(original: ZineIssue, cost: ZineWeeklyCost) {
        val state = readOrThrow()
        val current = state.issues.firstOrNull { it.id == original.id } ?: return
        if (current.isFinalized() || current.createdAt != original.createdAt || current.weeklyCost != original.weeklyCost) return
        persist(state.copy(issues = state.issues.map {
            if (it.id == original.id) it.copy(weeklyCost = cost) else it
        }))
    }

    @Synchronized
    fun updateEditorial(issueId: String, title: String, epigraph: String, letterText: String) {
        val state = readOrThrow()
        if (title.isBlank()) return
        val current = state.issues.firstOrNull { it.id == issueId } ?: throw IOException("Journal issue no longer exists")
        if (current.isFinalized()) throw ZineFinalizedException()
        persist(state.copy(issues = state.issues.map { issue ->
            if (issue.id != issueId) issue else issue.editText(title, epigraph, letterText)
        }), synchronous = true)
    }

    @Synchronized
    internal fun finishCloudRetry(issueId: String) {
        val state = read()
        persist(state.copy(issues = state.issues.map { if (it.id == issueId) it.copy(pendingCloudRetry = false) else it }))
    }

    @Synchronized
    internal fun applyPolishedEditorial(original: ZineIssue, polished: ZineIssue, scheduled: Boolean): ZineIssue? {
        val state = read()
        val current = state.issues.firstOrNull { it.id == original.id } ?: return null
        if (current.isFinalized() || current.title != original.title ||
            current.epigraph != original.epigraph || current.letter != original.letter
        ) return null
        val edited = current.copy(
            title = polished.title, epigraph = polished.epigraph, moods = polished.moods,
            magazineDesign = polished.magazineDesign ?: current.magazineDesign,
            letter = polished.letter, editorialSource = polished.editorialSource, pendingCloudRetry = false,
        ).keepEditorialFrom(current, scheduled)
        persist(state.copy(issues = state.issues.map { if (it.id == current.id) edited else it }))
        return edited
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
        val next = cur.issues.map { if (it.id == issueId && !it.isFinalized()) it.copy(capsuleSealed = true) else it }
        if (next != cur.issues) persist(cur.copy(issues = next))
    }

    @Synchronized
    internal fun attachMagazineCover(
        issueId: String,
        sourceName: String,
        fileName: String,
        design: String? = null,
        fullCover: Boolean = false,
        replaceExisting: Boolean = false,
    ): Boolean {
        val state = read()
        val issue = state.issues.firstOrNull { it.id == issueId }
        val hasExistingMagazine = issue != null && coverFile(issue.magazineCoverFile)?.isFile == true
        if (issue == null || issue.isFinalized() || issue.coverFile != sourceName || !PersonalArchive.isSafeName(sourceName) ||
            sourceName == fileName || coverFile(fileName)?.isFile != true ||
            (!replaceExisting && hasExistingMagazine)
        ) {
            unusedCoverFile(state, fileName)?.let { deleteFiles(listOf(it)) }
            return false
        }
        val nextDesign = design?.takeIf { it.isNotBlank() }
        val previousMagazine = issue.magazineCoverFile.takeIf { it != fileName }
        val nextState = state.copy(issues = state.issues.map {
            if (it.id == issueId) it.copy(
                magazineCoverFile = fileName,
                magazineCoverIsFull = fullCover,
                magazineDesign = nextDesign ?: it.magazineDesign,
            ) else it
        })
        val toDelete = listOfNotNull(unusedCoverFile(nextState, previousMagazine))
        // 月份书架的杂志封面可补画或重画，内页原画、锁状态与定稿时间均保持不变。
        persist(nextState, toDelete)
        return true
    }

    @Synchronized
    internal fun saveMagazineDesign(issueId: String, design: String) {
        if (design.isBlank()) return
        val state = read()
        val updated = state.issues.map { issue ->
            if (issue.id == issueId && !issue.isFinalized() && issue.magazineDesign != design) issue.copy(magazineDesign = design) else issue
        }
        if (updated != state.issues) persist(state.copy(issues = updated))
    }

    @Synchronized
    internal fun discardUnusedCover(fileName: String) {
        val state = read()
        unusedCoverFile(state, fileName)?.let { deleteFiles(listOf(it)) }
    }

    @Synchronized
    fun updateIssueCover(issueId: String, coverFile: String, caption: String? = null): Boolean {
        ensureLoaded()
        val cur = _flow.value
        val old = cur.issues.firstOrNull { it.id == issueId }
        // 画图期间可能刚好跨过定稿时间，写入前再按当前这期判断。
        if (old == null || old.isCoverLocked()) {
            unusedCoverFile(cur, coverFile)?.let { deleteFiles(listOf(it)) }
            return false
        }
        val next = cur.issues.map {
            if (it.id == issueId) {
                val nextMagazine = it.magazineForCover(coverFile)
                it.copy(
                    coverFile = coverFile,
                    coverIsArtwork = isCoverName(coverFile),
                    magazineCoverFile = nextMagazine,
                    magazineCoverIsFull = nextMagazine != null && it.magazineCoverIsFull,
                    coverCaption = caption?.takeIf { c -> c.isNotBlank() } ?: it.coverCaption,
                )
            } else it
        }
        val nextState = cur.copy(issues = next, pendingCovers = cur.pendingCovers - issueId)
        val toDelete = listOfNotNull(
            unusedCoverFile(nextState, old.coverFile),
            unusedCoverFile(nextState, old.magazineCoverFile),
            unusedCoverFile(nextState, cur.pendingCovers[issueId]),
        ).distinct()
        persist(nextState, toDelete)
        return true
    }

    private fun unusedCoverFile(state: ZineState, name: String?): File? =
        if (name != null && name !in state.pendingCovers.values &&
            state.issues.none { it.coverFile == name || it.magazineCoverFile == name }
        ) {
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
            issue.days.forEach { day ->
                day.photoFile?.let(retained::add)
                day.rewardFile?.let(retained::add)
            }
        }
        return candidates.filterNot(retained::contains).distinct().mapNotNull { clipFile(it) }
    }

    @Synchronized
    fun syncMemoryPinned(memoryId: String, pinned: Boolean) {
        ensureLoaded()
        val cur = _flow.value
        var changed = false
        val next = cur.issues.map { issue ->
            if (issue.isFinalized() || issue.memories.none { it.id == memoryId }) {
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
    ): Boolean {
        ensureLoaded()
        val cur = _flow.value
        if (cur.issues.isEmpty()) return false
        val targetWeekIds = if (day != null) {
            setOf(ZineCompiler.weekWindow(day, zone).id)
        } else {
            val today = LocalDate.now(zone)
            setOf(
                ZineCompiler.weekWindow(today, zone).id,
                ZineCompiler.weekWindow(today.minusWeeks(1), zone).id,
            )
        }
        var changed = false
        val droppedMagazines = mutableListOf<String>()
        val nextIssues = cur.issues.map { issue ->
            if (issue.id !in targetWeekIds) {
                issue
            } else {
                val synced = ZineCompiler.syncIssueWithMedication(
                    issue = issue,
                    medicationState = medicationState,
                    rewardState = rewardState,
                    clippedPolaroids = cur.clippedPolaroids,
                    zone = zone,
                )
                if (synced != issue) {
                    changed = true
                    if (synced.magazineCoverFile == null) issue.magazineCoverFile?.let(droppedMagazines::add)
                    synced
                } else {
                    issue
                }
            }
        }
        if (changed) {
            val next = cur.copy(issues = nextIssues)
            persist(next, droppedMagazines.mapNotNull { unusedCoverFile(next, it) })
        }
        return changed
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
            unusedCoverFile(nextState, target.magazineCoverFile)?.let(::add)
            unusedCoverFile(nextState, cur.pendingCovers[issueId])?.let(::add)
            val clips = removed.map { it.imageFile } + target.polaroids.mapNotNull { it.imageFile } +
                listOfNotNull(target.coverFile) + target.days.flatMap { listOfNotNull(it.photoFile, it.rewardFile) }
            addAll(unusedClipFiles(nextState, clips))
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
        val issues = if (cur.settings.allowBackgroundCloud && !updated.allowBackgroundCloud) {
            cur.issues.map { if (it.pendingCloudRetry) it.copy(pendingCloudRetry = false) else it }
        } else cur.issues
        persist(cur.copy(settings = updated, issues = issues))
        return updated
    }

    /** 把生成的封面图压到长边 1600px 的 JPEG 存进 `filesDir/zine/`。 */
    suspend fun saveCoverImage(weekId: String, image: Attachment): String = withContext(Dispatchers.IO) {
        require(isWeekId(weekId))
        val bytes = Base64.decode(image.data, Base64.DEFAULT)
        val jpegBytes = encodeNormalizedJpeg(bytes, MAX_COVER_EDGE, "undecodable cover image")
        dir.mkdirs()
        writeWeekImage("cover", weekId, jpegBytes)
    }

    private fun encodeNormalizedJpeg(bytes: ByteArray, maxEdge: Int, errorMessage: String): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sample = computeCoverSampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
        val decoded = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: error(errorMessage)
        val orientation = runCatching {
            ByteArrayInputStream(bytes).use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            }
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val matrix = exifMatrix(orientation)
        var current = decoded
        return try {
            if (matrix != null) {
                val oriented = Bitmap.createBitmap(current, 0, 0, current.width, current.height, matrix, true)
                if (oriented !== current) {
                    current.recycle()
                    current = oriented
                }
            }
            val scale = maxEdge.toFloat() / max(current.width, current.height).coerceAtLeast(1)
            if (scale < 1f) {
                val scaled = Bitmap.createScaledBitmap(
                    current,
                    (current.width * scale).roundToInt().coerceAtLeast(1),
                    (current.height * scale).roundToInt().coerceAtLeast(1),
                    true,
                )
                if (scaled !== current) {
                    current.recycle()
                    current = scaled
                }
            }
            val out = ByteArrayOutputStream()
            check(current.compress(Bitmap.CompressFormat.JPEG, 90, out) && out.size() > 0) {
                "failed to compress zine jpeg"
            }
            out.toByteArray()
        } finally {
            if (!current.isRecycled) current.recycle()
        }
    }

    private fun exifMatrix(orientation: Int): Matrix? = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> Matrix().apply { postRotate(90f) }
        ExifInterface.ORIENTATION_ROTATE_180 -> Matrix().apply { postRotate(180f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> Matrix().apply { postRotate(270f) }
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> Matrix().apply { postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> Matrix().apply { postScale(1f, -1f) }
        ExifInterface.ORIENTATION_TRANSPOSE -> Matrix().apply { postRotate(90f); postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_TRANSVERSE -> Matrix().apply { postRotate(270f); postScale(-1f, 1f) }
        else -> null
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
                val curSettings = readOrThrow().settings
                val previous = badgeFile(slot, curSettings)
                updateSettings { s ->
                    when (val season = slot.season) {
                        null -> s.copy(customPawFile = output.name)
                        else -> s.copy(customSeasonStamps = s.customSeasonStamps + (season.id to output.name))
                    }
                }
                if (previous != null && previous.name != output.name) {
                    deleteFileAndEvict(previous)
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
     * 定稿前可补入拍立得，封面未锁定时可同时换图。尚未装订时保留到首次装订。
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
        val jpegBytes = encodeNormalizedJpeg(bytes, MAX_COVER_EDGE, "undecodable clip image")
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
                val currentIssue = cur.issues.firstOrNull { it.id == window.id }
                if (currentIssue?.isFinalized() == true) throw ZineFinalizedException()
                val acceptedCover = coverFileName?.takeUnless { currentIssue?.isCoverLocked() == true }
                val nextPendingCovers = if (acceptedCover != null) {
                    cur.pendingCovers + (window.id to acceptedCover)
                } else cur.pendingCovers
                val nextIssues = if (currentIssue != null) {
                    cur.issues.map { issue ->
                        if (issue.id != window.id) issue
                        else {
                            val mergedPolaroids = (listOf(entry.toPolaroid()) + issue.polaroids)
                                .distinctBy { it.imageFile }
                                .take(6)
                            val nextCover = acceptedCover ?: issue.coverFile
                            val nextMagazine = issue.magazineForCover(nextCover)
                            issue.copy(
                                polaroids = mergedPolaroids,
                                coverFile = nextCover,
                                coverIsArtwork = acceptedCover != null || issue.coverIsArtwork,
                                magazineCoverFile = nextMagazine,
                                magazineCoverIsFull = nextMagazine != null && issue.magazineCoverIsFull,
                                coverCaption = if (acceptedCover != null && caption.isNotBlank()) cleanTitle else issue.coverCaption,
                            )
                        }
                    }
                } else cur.issues
                val nextState = cur.copy(issues = nextIssues, clippedPolaroids = nextClips, pendingCovers = nextPendingCovers)
                val toDelete = buildList {
                    if (coverFileName != null) {
                        unusedCoverFile(nextState, coverFileName)?.let(::add)
                        unusedCoverFile(nextState, cur.pendingCovers[window.id])?.let(::add)
                        unusedCoverFile(nextState, currentIssue?.coverFile)?.let(::add)
                        unusedCoverFile(nextState, currentIssue?.magazineCoverFile)?.let(::add)
                    }
                    val dropped = cur.clippedPolaroids.dropLast((nextClips.size - 1).coerceAtLeast(0))
                    addAll(unusedClipFiles(nextState, dropped.map { it.imageFile }))
                }.distinct()
                persist(nextState, toDelete, synchronous = true)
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
        if (loadFailed) throw IOException("Cannot verify image references while the zine state is unreadable")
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
                val hasCoverRef = issue.coverFile == fileName
                val hasPolaroidRef = issue.polaroids.any { it.imageFile == fileName }
                val hasMedDayRef = issue.days.any { it.rewardFile == fileName || it.photoFile == fileName }
                val isProof = issue.days.any { it.photoFile == fileName }
                val isUnlockedReward = !isProof && issue.days.any { it.done && it.rewardFile == fileName }
                val archivedClip = if (hasPolaroidRef || hasMedDayRef) {
                    writeWeekImage("clip", safeWeekId, bytes).also { createdFiles += File(dir, it) }
                } else {
                    null
                }
                val nextCover = when {
                    !hasCoverRef -> issue.coverFile
                    (isProof || isUnlockedReward) && archivedClip != null -> archivedClip
                    else -> writeWeekImage("cover", safeWeekId, bytes).also { createdFiles += File(dir, it) }
                }
                val nextCoverIsArtwork = when {
                    !hasCoverRef -> issue.coverIsArtwork
                    isProof -> false
                    isUnlockedReward -> true
                    else -> issue.coverIsArtwork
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
                if (nextCover != issue.coverFile || nextCoverIsArtwork != issue.coverIsArtwork ||
                    nextPolaroids != issue.polaroids || nextDays != issue.days
                ) {
                    issue.copy(
                        coverFile = nextCover,
                        coverIsArtwork = nextCoverIsArtwork,
                        polaroids = nextPolaroids,
                        days = nextDays,
                    )
                } else {
                    issue
                }
            }
            // 调用方会在返回后删除外部文件，归档引用必须先落盘。
            persist(cur.copy(issues = nextIssues), synchronous = true)
            true
        } catch (error: Exception) {
            createdFiles.forEach(::deleteFileAndEvict)
            throw error
        }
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

    private fun writeWeekImage(prefix: String, weekId: String, bytes: ByteArray): String {
        dir.mkdirs()
        val tmp = File.createTempFile("$prefix-$weekId-", ".tmp", dir)
        val target = File(dir, tmp.name.removeSuffix(".tmp") + ".jpg")
        try {
            tmp.outputStream().use { stream ->
                stream.write(bytes)
                stream.flush()
                runCatching { stream.fd.sync() }
            }
            if (!target.exists() && tmp.renameTo(target)) return target.name
            val fallback = File.createTempFile("$prefix-$weekId-", ".jpg", dir)
            try {
                if (!tmp.renameTo(fallback)) {
                    fallback.writeBytes(bytes)
                }
                return fallback.name
            } catch (error: Exception) {
                fallback.delete()
                throw error
            } finally {
                tmp.delete()
            }
        } catch (error: Exception) {
            tmp.delete()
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
        private const val MAX_COVER_EDGE = 1600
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
