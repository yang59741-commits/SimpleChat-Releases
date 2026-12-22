package com.simplechat.app.zine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import com.simplechat.app.R
import com.simplechat.app.balance.BalanceSnapshots
import com.simplechat.app.balance.TokenLedgerStore
import com.simplechat.app.balance.deepSeekBalanceAliases
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.data.SettingsStore
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.data.auxiliaryConnection
import com.simplechat.app.data.auxiliaryModel
import com.simplechat.app.media.ImageOptions
import com.simplechat.app.media.MediaApi
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.media.generateMagazineCover
import com.simplechat.app.media.magazineCoverChannels
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.medication.RewardState
import com.simplechat.app.medication.RewardStore
import com.simplechat.app.medication.RewardStyle
import com.simplechat.app.medication.RewardStyles
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.notes.StickyNoteStore
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.requestPlainText
import com.simplechat.app.ui.common.CharacterKitStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class ZineGenStage { IDLE, COLLECT, SUMMARIZE, COVER, BIND, DONE, ERROR }

internal fun ZineSettings.allowsAutoCover(scheduled: Boolean): Boolean = autoCover && allowsCloud(scheduled)

internal data class ZineEditorialInput(val raw: ZineCompiler.WeekRawData, val modelJson: String? = null) {
    fun withMemoryPermission(enabled: Boolean): ZineEditorialInput =
        if (enabled || raw.newMemoryCount == 0) this else ZineEditorialInput(raw.copy(memories = emptyList(), newMemoryCount = 0))
}

internal fun ZineIssue.redrawPrompt(memoryEnabled: Boolean, privateCheckIns: Boolean = false): String =
    if (memoryEnabled) coverForRequest(privateCheckIns, coverPrompt.ifBlank { title })
    else ZineCompiler.seasonalCoverPrompt(ZineSeasonAnimal.fromId(seasonAnimal))

private fun ZineIssue.coverForRequest(privateCheckIns: Boolean, prompt: String = coverPrompt): String =
    if (privateCheckIns && prompt.checkInText() != prompt) ZineCompiler.seasonalCoverPrompt(ZineSeasonAnimal.fromId(seasonAnimal))
    else prompt

private inline fun <T> optionalZineInput(block: () -> T): T? = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

internal suspend fun readZineMemory(read: suspend () -> MemoryState): MemoryState =
    optionalZineInput { read() } ?: MemoryState(enabled = false)

data class ZineGenProgress(
    val stage: ZineGenStage = ZineGenStage.IDLE,
    val detail: String = "",
    val resultIssueId: String? = null,
    val errorMessage: String? = null,
    val usedModelLabel: String = "",
    val coverRedrawingIssueId: String? = null,
) {
    val isRunning: Boolean
        get() = stage in setOf(ZineGenStage.COLLECT, ZineGenStage.SUMMARIZE, ZineGenStage.COVER, ZineGenStage.BIND)
}

/**
 * 每周手账周刊 4 步生成流水线：
 * 1. 整理本周 4 域本地记录（对话、记忆、打卡与天气、语音通话）
 * 2. 单次低成本文本模型调用生成周刊结构 JSON（离线 / 无密钥自动优雅回落本地编排）
 * 3. 可选绘制 4:3 周刊封面（复用奖励图角色与画风参考图；未配置或失败回落到本周奖励图/明信片风格）
 * 4. 装订成册并标记「待拆封」
 */
class ZineGenerator internal constructor(
    private val context: Context,
    private val zineStore: ZineStore,
    private val database: AppDatabase,
    private val memoryStore: MemoryStore,
    private val medicationStore: MedicationStore,
    private val rewardStore: RewardStore,
    private val settingsStore: SettingsStore,
    private val mediaConfigStore: MediaConfigStore,
    private val chatApi: ChatApi,
    private val openCodeSessionId: String,
    private val scope: CoroutineScope,
    private val mediaApi: MediaApi = MediaApi(),
    private val onImageGenerated: suspend (model: String, referenceCount: Int, estimatedCostFen: Int) -> Unit = { _, _, _ -> },
    private val stickyNoteStore: StickyNoteStore? = null,
    private val balanceSnapshots: BalanceSnapshots? = null,
    private val tokenLedgerStore: TokenLedgerStore? = null,
) {
    private val appContext = context.applicationContext

    internal val magazineCovers = ZineMagazineCovers(
        scope = scope,
        store = zineStore,
        config = {
            val media = mediaConfigStore.flow.first()
            if (media.hasMagazineCoverChannel) media.magazineCoverChannels(settingsStore.flow.first()) else null
        },
        loadArtwork = { name ->
            val file = ZinePosterRenderer.resolveImageFile(name, zineStore, rewardStore, medicationStore, allowProof = false)
            file?.let(::loadNormalizedCoverArtwork)
        },
        loadLayoutReference = { assetPath ->
            runCatching { appContext.assets.open(assetPath).use { it.readBytes() } }.getOrNull()
        },
        generate = { config, prompt, sourceBytes, sourceMime, layoutRef, canFallback ->
            mediaApi.generateMagazineCover(config, prompt, sourceBytes, sourceMime, layoutRef, canFallback) { model, refs, cost ->
                optionalZineInput { onImageGenerated(model, refs, cost) }
            }
        },
    )

    private val _progress = MutableStateFlow(ZineGenProgress())
    val progress: StateFlow<ZineGenProgress> = _progress.asStateFlow()

    private val generationLock = Mutex()
    private var manualJob: Job? = null

    private suspend fun readMemory() = readZineMemory(memoryStore::read)

    fun resetProgress() {
        _progress.update { current ->
            if (current.isRunning) current else ZineGenProgress(coverRedrawingIssueId = current.coverRedrawingIssueId)
        }
    }

    /**
     * 启动一次周刊装订任务。已在运行中时直接返回当前 Job，避免重复花钱。
     */
    fun generate(anchor: LocalDate = LocalDate.now()): Job {
        manualJob?.takeIf { it.isActive }?.let { return it }
        return scope.launch {
            generationLock.withLock { runGeneration(anchor, scheduled = false) }
        }.also { manualJob = it }
    }

    fun polishIssue(issueId: String): Job {
        manualJob?.takeIf { it.isActive }?.let { return it }
        return scope.launch {
            generationLock.withLock {
                val issue = withContext(Dispatchers.IO) { zineStore.read().issues.find { it.id == issueId } } ?: return@withLock
                if (issue.lockedFields.size == ZineEditorialField.entries.size) return@withLock
                runGeneration(LocalDate.parse(issue.weekStartIso), scheduled = false, polish = issue)
            }
        }.also { manualJob = it }
    }

    internal suspend fun generateScheduled(sunday: LocalDate, onBound: () -> Unit = {}): Boolean {
        val (completed, pendingMagazineIssueId) = generationLock.withLock {
            val weekId = ZineCompiler.weekWindow(sunday).id
            val state = withContext(Dispatchers.IO) { zineStore.read() }
            if (!state.needsScheduledIssue(weekId)) return@withLock true to null
            val draft = state.issues.find { it.id == weekId && it.autoBound && it.pendingCloudRetry }
            val magazineIssueId = runGeneration(sunday, scheduled = true, polish = draft)
            val done = withContext(Dispatchers.IO) { !zineStore.read().needsScheduledIssue(weekId) }
            done to magazineIssueId
        }
        if (completed) onBound()
        if (pendingMagazineIssueId != null) {
            withTimeoutOrNull(MAGAZINE_TIMEOUT_MS) {
                magazineCovers.draw(pendingMagazineIssueId, scheduled = true)
            }
        }
        return completed
    }

    /** 仅重画某一期的封面插画（支持封面页「换一张画风」按钮）。 */
    fun redrawCover(issueId: String, onDone: (Boolean, String?) -> Unit = { _, _ -> }) {
        var claimed = false
        _progress.update { current ->
            if (current.coverRedrawingIssueId != null) {
                claimed = false
                current
            } else {
                claimed = true
                current.copy(coverRedrawingIssueId = issueId)
            }
        }
        if (!claimed) return
        val textCtx = LocaleHelper.localizedContext(appContext)
        fun blockedMessage(current: ZineIssue?) = textCtx.getString(when {
            current == null || !current.isCoverLocked() -> R.string.zine_cover_redraw_failed
            current.isFinalized() -> R.string.zine_issue_finalized
            else -> R.string.zine_cover_manual_hint
        })
        scope.launch {
            try {
                val issue = withContext(Dispatchers.IO) { zineStore.read().issues.firstOrNull { it.id == issueId } }
                    ?: return@launch
                if (issue.isCoverLocked()) {
                    onDone(false, blockedMessage(issue))
                    return@launch
                }
                val mediaConfig = withContext(Dispatchers.IO) { mediaConfigStore.flow.first() }
                if (!mediaConfig.hasImageApiKey) {
                    onDone(false, textCtx.getString(R.string.zine_cover_need_image_key))
                    return@launch
                }
                val rewardState = withContext(Dispatchers.IO) { rewardStore.read() }
                val style = pickCoverStyle(rewardState)
                val refs = loadCoverReferences(rewardState, style)
                if (refs.isEmpty()) {
                    onDone(false, textCtx.getString(R.string.zine_cover_need_reference))
                    return@launch
                }
                val options = ImageOptions(aspectRatio = "4:3", watermark = rewardState.settings.watermark)
                val memoryEnabled = readMemory().enabled
                val privateCheckIns = withContext(Dispatchers.IO) { medicationStore.read().privacyEnabled }
                val latest = withContext(Dispatchers.IO) { zineStore.read().issues.find { it.id == issueId } }
                if (latest == null || latest.isCoverLocked()) {
                    onDone(false, blockedMessage(latest))
                    return@launch
                }
                val generated = mediaApi.generateImage(
                    config = mediaConfig,
                    prompt = buildCoverPrompt(
                        latest.redrawPrompt(memoryEnabled, privateCheckIns),
                        rewardState,
                        style,
                        privateCheckIns,
                        hasFallbackCharacterRef = rewardState.settings.characterRefs.isEmpty() && style?.ref == null,
                    ),
                    references = refs,
                    options = options,
                )
                optionalZineInput {
                    val cost = ImageOptions.estimatedCostFen(refs.size, options, ImageOptions.pricingModel(mediaConfig), generated)
                    onImageGenerated(mediaConfig.imageModel, refs.size, cost)
                }
                val fileName = zineStore.saveCoverImage(issue.id, generated)
                val updated = withContext(Dispatchers.IO) { zineStore.updateIssueCover(issue.id, fileName) }
                if (updated) {
                    magazineCovers.onCoverChanged(issue.id, scheduled = false)
                    onDone(true, null)
                } else {
                    val current = withContext(Dispatchers.IO) { zineStore.read().issues.find { it.id == issueId } }
                    onDone(false, blockedMessage(current))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onDone(false, e.message)
            } finally {
                _progress.update { current ->
                    if (current.coverRedrawingIssueId == issueId) current.copy(coverRedrawingIssueId = null) else current
                }
            }
        }
    }

    private suspend fun runGeneration(anchor: LocalDate, scheduled: Boolean, polish: ZineIssue? = null): String? {
        val textCtx = LocaleHelper.localizedContext(appContext)
        try {
            val zone = ZoneId.systemDefault()
            val window = ZineCompiler.weekWindow(anchor, zone)
            val targetId = polish?.id ?: window.id
            fun ZineState.finalized() = issues.any { it.id == targetId && it.isFinalized() }
            val initial = withContext(Dispatchers.IO) { zineStore.read() }
            check(!initial.finalized()) { textCtx.getString(R.string.zine_issue_finalized) }
            val zineSettings = initial.settings

            // Step 1: Collect 4-domain local data
            _progress.update {
                ZineGenProgress(
                    stage = ZineGenStage.COLLECT,
                    detail = textCtx.getString(R.string.zine_gen_step1_desc),
                    coverRedrawingIssueId = it.coverRedrawingIssueId,
                )
            }
            val stored = withContext(Dispatchers.IO) { settingsStore.flow.first() }
            val mediaConfig = withContext(Dispatchers.IO) { mediaConfigStore.flow.first() }
            val assistantName = stored.resolvedAssistantName(appContext)
            val messages = withContext(Dispatchers.IO) {
                database.messageDao().zineMessagesBetween(window.startEpochMs, window.endEpochMs)
            }
            val memoryState = readMemory()
            val conversations = withContext(Dispatchers.IO) {
                val ids = messages.mapTo(mutableSetOf()) { it.conversationId }
                if (memoryState.enabled) {
                    memoryState.entries.filter { it.updatedAt in window.startEpochMs..window.endEpochMs }
                        .mapTo(ids) { it.sourceConversationId }
                    ids.remove("")
                }
                ids.chunked(500).flatMap { database.conversationDao().linkedHeaders(it) }
            }
            val medicationState = withContext(Dispatchers.IO) { medicationStore.read() }
            val rewardState = withContext(Dispatchers.IO) { rewardStore.read() }
            val stickyNotes = withContext(Dispatchers.IO) {
                optionalZineInput { stickyNoteStore?.read()?.notes.orEmpty() }.orEmpty()
            }
            // 只有手动装订确认页告知便签的发送范围。后台装订和仅润色均保留本地板。
            val sendStickyBoard = !scheduled && polish == null
            val placeName = rewardState.settings.place?.name?.takeIf { it.isNotBlank() }
                ?: stored.locationRegion.trim().ifBlank { textCtx.getString(R.string.zine_postmark_default_place) }

            val zineSnapshot = withContext(Dispatchers.IO) { zineStore.read() }
            val rawData = withContext(Dispatchers.Default) {
                ZineCompiler.collectWeekData(
                    window = window,
                    conversations = conversations,
                    messages = messages,
                    memoryState = memoryState,
                    medicationState = medicationState,
                    rewardState = rewardState,
                    placeName = placeName,
                    zone = zone,
                    clippedPolaroids = zineSnapshot.clippedPolaroids,
                    stickyNotes = stickyNotes,
                )
            }

            // Step 2: Single low-cost LLM call (graceful local fallback when offline/unconfigured)
            val textLocked = zineSnapshot.issues.find { it.id == window.id }?.lockedFields?.size == ZineEditorialField.entries.size
            val connection = stored.auxiliaryConnection()
            val chosenModel = if (!textLocked && withContext(Dispatchers.IO) { zineStore.read().settings.allowsCloud(scheduled) } &&
                connection != null
            ) {
                resolveZineModel(connection, zineSettings.modelId)
            } else null
            val modelLabel = chosenModel?.id ?: textCtx.getString(R.string.zine_model_local_fallback)
            _progress.update {
                ZineGenProgress(
                    stage = ZineGenStage.SUMMARIZE,
                    detail = textCtx.getString(R.string.zine_gen_step2_desc),
                    usedModelLabel = modelLabel,
                    coverRedrawingIssueId = it.coverRedrawingIssueId,
                )
            }
            var input = ZineEditorialInput(rawData)
            suspend fun refreshMemoryPermission() {
                if (input.raw.newMemoryCount > 0) input = input.withMemoryPermission(readMemory().enabled)
            }
            var retryable = false
            val llmRaw = if (chosenModel != null && connection != null) {
                try {
                    kotlinx.coroutines.withTimeout(LLM_TIMEOUT_MS) {
                        refreshMemoryPermission()
                        val privateCheckIns = withContext(Dispatchers.IO) { medicationStore.read().privacyEnabled }
                        val latest = withContext(Dispatchers.IO) { zineStore.read() }
                        if (latest.finalized() || !latest.settings.allowsCloud(scheduled)) return@withTimeout null
                        chatApi.requestPlainText(
                            stored = connection,
                            model = chosenModel,
                            openCodeSessionId = openCodeSessionId,
                            systemPrompt = ZineCompiler.systemPrompt(privateCheckIns, designMagazine = false),
                            userPrompt = ZineCompiler.buildUserPrompt(
                                raw = input.raw,
                                assistantName = assistantName,
                                personaHint = stored.globalSystemPrompt,
                                privateCheckIns = privateCheckIns,
                                includeStickyBoard = sendStickyBoard,
                            ),
                            maxTokens = 1400,
                            temperature = 0.6,
                            onError = { retryable = it.retryable },
                        )
                    }
                } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    retryable = true
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    retryable = generateSequence<Throwable>(e) { it.cause }.any {
                        it is java.net.SocketException || it is java.net.SocketTimeoutException || it is java.net.UnknownHostException
                    }
                    null
                }
            } else {
                null
            }

            input = input.copy(modelJson = llmRaw)
            val vol = withContext(Dispatchers.IO) { zineStore.nextVolumeNumber(window.id) }
            fun assemble(cover: String? = null) = ZineCompiler.assembleIssue(
                raw = input.raw,
                vol = vol,
                llmJsonRaw = input.modelJson,
                assistantName = assistantName,
                coverFile = cover,
                allowStickyBoardComment = sendStickyBoard,
            )

            // Step 3: Optional 4:3 cover image generation (respect manual clipped cover first!)
            if (polish != null) refreshMemoryPermission()
            val currentZine = withContext(Dispatchers.IO) { zineStore.read() }
            check(!currentZine.finalized()) { textCtx.getString(R.string.zine_issue_finalized) }
            if (polish != null) {
                if (!currentZine.settings.allowsCloud(scheduled)) return null
                val editorial = assemble()
                if (editorial.editorialSource != ZineEditorialSource.AI) {
                    if (scheduled && !retryable) withContext(Dispatchers.IO) { zineStore.finishCloudRetry(polish.id) }
                    error(textCtx.getString(R.string.zine_polish_unavailable))
                }
                val applied = checkNotNull(withContext(Dispatchers.IO) { zineStore.applyPolishedEditorial(polish, editorial, scheduled) }) {
                    textCtx.getString(if (polish.isFinalized()) R.string.zine_issue_finalized else R.string.zine_polish_edited)
                }
                _progress.update {
                    ZineGenProgress(
                        stage = ZineGenStage.DONE,
                        resultIssueId = polish.id,
                        usedModelLabel = modelLabel,
                        coverRedrawingIssueId = it.coverRedrawingIssueId,
                    )
                }
                if (scheduled) ZineScheduler.showArrivalNotification(appContext, applied)
                val needsMagazine = applied.magazineCoverFile == null && applied.magazineSource() != null
                if (needsMagazine && !scheduled) {
                    magazineCovers.onCoverChanged(applied.id, scheduled = false)
                }
                return if (needsMagazine && scheduled) applied.id else null
            }
            val existing = currentZine.issues.firstOrNull { it.id == window.id }
            val pendingManualCover = currentZine.pendingCovers[window.id]
                ?.takeIf { zineStore.coverFile(it)?.isFile == true }
            val coverLocked = existing?.isCoverLocked() == true
            var coverFile = when {
                coverLocked -> existing.coverFile
                pendingManualCover != null -> pendingManualCover
                scheduled && zineStore.coverFile(existing?.coverFile)?.isFile == true -> existing?.coverFile
                else -> null
            }
            if (!coverLocked && coverFile == null && currentZine.settings.allowsAutoCover(scheduled) &&
                zineSettings.autoCover && mediaConfig.hasImageApiKey
            ) {
                _progress.update {
                    it.copy(
                        stage = ZineGenStage.COVER,
                        detail = textCtx.getString(R.string.zine_gen_step3_desc),
                    )
                }
                coverFile = optionalZineInput {
                    val style = pickCoverStyle(rewardState)
                    val refs = loadCoverReferences(rewardState, style)
                    if (refs.isEmpty()) {
                        _progress.update {
                            it.copy(
                                stage = ZineGenStage.COVER,
                                detail = textCtx.getString(R.string.zine_gen_step3_fallback),
                            )
                        }
                        null
                    } else {
                        val generated = withTimeoutOrNull(COVER_TIMEOUT_MS) {
                            refreshMemoryPermission()
                            val privateCheckIns = withContext(Dispatchers.IO) { medicationStore.read().privacyEnabled }
                            val latest = withContext(Dispatchers.IO) { zineStore.read() }
                            if (!latest.settings.allowsAutoCover(scheduled) ||
                                latest.issues.any { it.id == window.id && it.isCoverLocked() }
                            ) {
                                return@withTimeoutOrNull null
                            }
                            val usedMemories = input.raw.memories.isNotEmpty()
                            val options = ImageOptions(aspectRatio = "4:3", watermark = rewardState.settings.watermark)
                            val image = mediaApi.generateImage(
                                config = mediaConfig,
                                prompt = buildCoverPrompt(
                                    assemble().coverForRequest(privateCheckIns),
                                    rewardState,
                                    style,
                                    privateCheckIns,
                                    hasFallbackCharacterRef = rewardState.settings.characterRefs.isEmpty() && style?.ref == null,
                                ),
                                references = refs,
                                options = options,
                            )
                            optionalZineInput {
                                val cost = ImageOptions.estimatedCostFen(refs.size, options, ImageOptions.pricingModel(mediaConfig), image)
                                onImageGenerated(mediaConfig.imageModel, refs.size, cost)
                            }
                            refreshMemoryPermission()
                            image.takeUnless { usedMemories && input.raw.memories.isEmpty() }
                        }
                        generated?.let { zineStore.saveCoverImage(window.id, it) }
                    }
                }
            } else if (!coverLocked) {
                _progress.update {
                    it.copy(
                        stage = ZineGenStage.COVER,
                        detail = textCtx.getString(R.string.zine_gen_step3_fallback),
                    )
                }
            }

            // Step 4: Bind & save issue
            _progress.update {
                it.copy(
                    stage = ZineGenStage.BIND,
                    detail = textCtx.getString(R.string.zine_gen_step4_desc),
                )
            }
            val finalIssue = withContext(Dispatchers.IO) {
                refreshMemoryPermission()
                if (!zineStore.read().settings.allowsCloud(scheduled)) input = input.copy(modelJson = null)
                val weeklyCost = optionalZineInput {
                    ZineWeeklyCostCollector.loadForWeek(
                        weekStartIso = window.start.toString(),
                        balanceSnapshots = balanceSnapshots,
                        tokenLedgerStore = tokenLedgerStore,
                        database = database,
                        deepSeekAliases = stored.deepSeekBalanceAliases(),
                        snapshot = existing?.weeklyCost,
                        zone = zone,
                    ).takeIf(ZineWeeklyCost::hasAnyData)
                } ?: existing?.weeklyCost
                val issue = assemble(coverFile).copy(
                    coverIsArtwork = coverFile?.let(ZineStore::isCoverName) == true,
                    autoBound = scheduled,
                    pendingCloudRetry = scheduled && retryable && zineStore.read().settings.allowBackgroundCloud,
                    weeklyCost = weeklyCost,
                )
                zineStore.saveIssue(issue)
            }
            // 任务跨过定稿时间时，存储层会保留原刊，不能把它当作这次新装订的结果。
            check(!finalIssue.isFinalized()) { textCtx.getString(R.string.zine_issue_finalized) }

            _progress.update {
                ZineGenProgress(
                    stage = ZineGenStage.DONE,
                    detail = textCtx.getString(R.string.zine_gen_done_desc, finalIssue.vol),
                    resultIssueId = finalIssue.id,
                    usedModelLabel = if (finalIssue.editorialSource == ZineEditorialSource.AI) modelLabel else textCtx.getString(R.string.zine_model_local_fallback),
                    coverRedrawingIssueId = it.coverRedrawingIssueId,
                )
            }

            if (scheduled && !finalIssue.pendingCloudRetry) {
                ZineScheduler.showArrivalNotification(appContext, finalIssue)
            }
            val needsMagazine = finalIssue.coverFile != existing?.coverFile &&
                finalIssue.magazineCoverFile == null &&
                finalIssue.magazineSource() != null
            if (needsMagazine && !scheduled) {
                magazineCovers.onCoverChanged(finalIssue.id, scheduled = false)
            }
            return if (needsMagazine && scheduled) finalIssue.id else null
        } catch (e: CancellationException) {
            _progress.update { ZineGenProgress(coverRedrawingIssueId = it.coverRedrawingIssueId) }
            throw e
        } catch (e: Exception) {
            _progress.update {
                ZineGenProgress(
                    stage = ZineGenStage.ERROR,
                    errorMessage = e.message ?: textCtx.getString(R.string.zine_gen_failed),
                    coverRedrawingIssueId = it.coverRedrawingIssueId,
                )
            }
            return null
        }
    }

    private fun loadNormalizedCoverArtwork(file: File): Pair<ByteArray, String>? {
        if (!file.isFile) return null
        val size = file.length()
        if (size <= 0L || size > MediaApi.MAX_IMAGE.toLong()) return null
        val raw = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (raw.isEmpty()) return null
        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(raw)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        val longest = max(bounds.outWidth, bounds.outHeight)
        if (longest <= 0) return null
        // 只上传重新编码的像素，避免将原图的 EXIF 定位和设备信息一并传出。
        var sample = 1
        while (longest / (sample * 2) >= MAGAZINE_ARTWORK_MAX_EDGE) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        var oriented: Bitmap? = null
        var scaled: Bitmap? = null
        var flattened: Bitmap? = null
        return try {
            val matrix = exifOrientationMatrix(orientation)
            val upright = if (matrix != null) {
                Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also { oriented = it }
            } else {
                decoded
            }
            val edge = max(upright.width, upright.height)
            val resized = if (edge > MAGAZINE_ARTWORK_MAX_EDGE) {
                val ratio = MAGAZINE_ARTWORK_MAX_EDGE.toFloat() / edge
                Bitmap.createScaledBitmap(
                    upright,
                    (upright.width * ratio).roundToInt().coerceAtLeast(1),
                    (upright.height * ratio).roundToInt().coerceAtLeast(1),
                    true,
                ).also { scaled = it }
            } else {
                upright
            }
            val solid = if (resized.hasAlpha()) {
                Bitmap.createBitmap(resized.width, resized.height, Bitmap.Config.ARGB_8888).also {
                    flattened = it
                    Canvas(it).apply {
                        drawColor(Color.WHITE)
                        drawBitmap(resized, 0f, 0f, null)
                    }
                }
            } else {
                resized
            }
            val out = ByteArrayOutputStream()
            if (!solid.compress(Bitmap.CompressFormat.JPEG, 92, out) || out.size() <= 0) return null
            out.toByteArray() to "image/jpeg"
        } finally {
            flattened?.recycle()
            scaled?.recycle()
            oriented?.recycle()
            decoded.recycle()
        }
    }

    private fun exifOrientationMatrix(orientation: Int): Matrix? = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> Matrix().apply { postRotate(90f) }
        ExifInterface.ORIENTATION_ROTATE_180 -> Matrix().apply { postRotate(180f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> Matrix().apply { postRotate(270f) }
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> Matrix().apply { postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> Matrix().apply { postScale(1f, -1f) }
        ExifInterface.ORIENTATION_TRANSPOSE -> Matrix().apply { postRotate(90f); postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_TRANSVERSE -> Matrix().apply { postRotate(270f); postScale(-1f, 1f) }
        else -> null
    }

    private fun pickCoverStyle(rewardState: RewardState): RewardStyle? {
        val candidates = if (rewardState.settings.characterRefs.isEmpty()) {
            rewardState.settings.styles.filter { it.ref != null }
        } else {
            rewardState.settings.styles
        }
        return RewardStyles.pick(candidates, Random.Default)
    }

    private suspend fun loadCoverReferences(
        rewardState: RewardState,
        style: RewardStyle? = pickCoverStyle(rewardState),
    ): List<Attachment> {
        val rewardRefs = withContext(Dispatchers.IO) {
            if (rewardState.settings.characterRefs.isNotEmpty() || style?.ref != null) {
                rewardStore.references(rewardState.settings, style)
            } else {
                emptyList()
            }
        }
        if (rewardRefs.isNotEmpty()) return rewardRefs
        // 统一形象是本地显示快照。清除绘图参考后，不能把旧快照自动上传。
        return CharacterKitStore.get(appContext).loadReferenceAttachment()
            ?.let(::listOf)
            .orEmpty()
    }

    private fun buildCoverPrompt(
        basePrompt: String,
        rewardState: RewardState,
        style: RewardStyle?,
        privateCheckIns: Boolean = false,
        hasFallbackCharacterRef: Boolean = false,
    ): String {
        val parts = mutableListOf<String>()
        val charCount = rewardState.settings.characterRefs.size
        if (charCount > 0) {
            val idxDesc = if (charCount == 1) "Image 1" else "Images 1 to $charCount"
            parts += "Featuring the companion character from $idxDesc."
        } else if (hasFallbackCharacterRef) {
            parts += "Featuring the companion character from Image 1."
        }
        val charNote = rewardState.settings.characterNote.trim().let {
            if (privateCheckIns) it.checkInText() else it
        }
        if (charNote.isNotBlank()) parts += "Character: $charNote."
        parts += basePrompt.trim()
        if (style == null) parts += "Warm pastel crayon storybook journal cover art, soft handmade paper texture."
        else {
            if (style.ref != null) parts += "Use Image ${charCount + 1} solely for brushwork, line, texture and shading. Preserve the character's identity and inherent colours."
            style.note.trim().let { if (privateCheckIns) it.checkInText() else it }
                .takeIf { it.isNotBlank() }?.let { parts += "Render in this style: $it." }
        }
        parts += "Horizontal 4:3 composition, zero text, zero letters, zero numbers."
        return parts.joinToString(" ")
    }

    companion object {
        private const val LLM_TIMEOUT_MS = 35_000L
        private const val COVER_TIMEOUT_MS = 90_000L
        private const val MAGAZINE_TIMEOUT_MS = 120_000L
        private const val MAGAZINE_ARTWORK_MAX_EDGE = 1536

        internal fun editorialModels(connection: StoredSettings, selectedId: String): List<ModelInfo> =
            connection.activeProfile?.pickerModels(alwaysIncludeId = selectedId.ifBlank { connection.modelId })
                ?: ModelCatalog.knownModels(ProviderKind.valueOf(connection.providerId))

        internal fun resolveZineModel(connection: StoredSettings, configuredModelId: String): ModelInfo {
            // An override belongs to the auxiliary connection. A model from a previous
            // provider may no longer exist after switching connections.
            if (configuredModelId.isNotBlank()) {
                editorialModels(connection, configuredModelId).find { it.id == configuredModelId }?.let { return it }
            }
            return connection.auxiliaryModel()
        }
    }
}
