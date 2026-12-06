package com.simplechat.app.zine

import android.content.Context
import com.simplechat.app.R
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.data.SettingsStore
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.media.FlashSpeechTableSummarizer
import com.simplechat.app.media.ImageOptions
import com.simplechat.app.media.MediaApi
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.medication.RewardStore
import com.simplechat.app.medication.RewardStyles
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.requestPlainText
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class ZineGenStage { IDLE, COLLECT, SUMMARIZE, COVER, BIND, DONE, ERROR }

internal data class ZineEditorialInput(val raw: ZineCompiler.WeekRawData, val modelJson: String? = null) {
    fun withMemoryPermission(enabled: Boolean): ZineEditorialInput =
        if (enabled || raw.memories.isEmpty()) this else ZineEditorialInput(raw.copy(memories = emptyList()))
}

internal fun ZineIssue.redrawPrompt(memoryEnabled: Boolean): String =
    if (memoryEnabled) coverPrompt.ifBlank { title }
    else ZineCompiler.seasonalCoverPrompt(ZineSeasonAnimal.fromId(seasonAnimal))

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
 * 1. 整理本周 4 域本地记录（对话、记忆、每日打卡与天气、语音通话）
 * 2. 单次低成本文本模型调用生成周刊结构 JSON（离线 / 无密钥自动优雅回落本地编排）
 * 3. 可选绘制 4:3 周刊封面（复用奖励图角色与画风参考图；未配置或失败回落到本周奖励图/明信片风格）
 * 4. 装订成册并标记「待拆封」
 */
class ZineGenerator(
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
) {
    private val appContext = context.applicationContext

    private val _progress = MutableStateFlow(ZineGenProgress())
    val progress: StateFlow<ZineGenProgress> = _progress.asStateFlow()

    private val generationLock = Mutex()
    private var manualJob: Job? = null

    private suspend fun readMemory() = readZineMemory(memoryStore::read)

    fun resetProgress() {
        if (!_progress.value.isRunning) {
            _progress.value = ZineGenProgress(coverRedrawingIssueId = _progress.value.coverRedrawingIssueId)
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

    internal suspend fun generateScheduled(sunday: LocalDate): Boolean = generationLock.withLock {
        val weekId = ZineCompiler.weekWindow(sunday).id
        val state = zineStore.read()
        if (!state.needsScheduledIssue(weekId)) return@withLock true
        runGeneration(sunday, scheduled = true)
        zineStore.read().issues.any { it.id == weekId && it.autoBound }
    }

    /** 仅重画某一期的封面插画（支持封面页「换一张画风」按钮）。 */
    fun redrawCover(issueId: String, onDone: (Boolean, String?) -> Unit = { _, _ -> }) {
        if (_progress.value.coverRedrawingIssueId != null) return
        val issue = zineStore.read().issues.firstOrNull { it.id == issueId } ?: return
        _progress.value = _progress.value.copy(coverRedrawingIssueId = issueId)
        scope.launch {
            try {
                val mediaConfig = withContext(Dispatchers.IO) { mediaConfigStore.flow.first() }
                if (!mediaConfig.hasImageApiKey) {
                    onDone(false, LocaleHelper.localizedContext(appContext).getString(R.string.zine_cover_need_image_key))
                    return@launch
                }
                val rewardState = withContext(Dispatchers.IO) { rewardStore.read() }
                val style = RewardStyles.pick(rewardState.settings.styles, Random.Default)
                val refs = withContext(Dispatchers.IO) {
                    if (rewardState.settings.characterRefs.isNotEmpty() || style?.ref != null) {
                        rewardStore.references(rewardState.settings, style)
                    } else {
                        emptyList()
                    }
                }
                val options = ImageOptions(size = "2K", watermark = rewardState.settings.watermark)
                val generated = mediaApi.generateImage(
                    config = mediaConfig,
                    prompt = buildCoverPrompt(issue.redrawPrompt(readMemory().enabled), rewardState),
                    references = refs,
                    options = options,
                )
                optionalZineInput {
                    val cost = ImageOptions.estimatedCostFen(refs.size, options, ImageOptions.pricingModel(mediaConfig), generated)
                    onImageGenerated(mediaConfig.imageModel, refs.size, cost)
                }
                val fileName = zineStore.saveCoverImage(issue.id, generated)
                zineStore.updateIssueCover(issue.id, fileName)
                onDone(true, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onDone(false, e.message)
            } finally {
                _progress.value = _progress.value.copy(coverRedrawingIssueId = null)
            }
        }
    }

    private suspend fun runGeneration(anchor: LocalDate, scheduled: Boolean) {
        val textCtx = LocaleHelper.localizedContext(appContext)
        try {
            val zineSettings = zineStore.read().settings
            val zone = ZoneId.systemDefault()
            val window = ZineCompiler.weekWindow(anchor, zone)

            // Step 1: Collect 4-domain local data
            _progress.value = ZineGenProgress(
                stage = ZineGenStage.COLLECT,
                detail = textCtx.getString(R.string.zine_gen_step1_desc),
            )
            val stored = withContext(Dispatchers.IO) { settingsStore.flow.first() }
            val mediaConfig = withContext(Dispatchers.IO) { mediaConfigStore.flow.first() }
            val assistantName = stored.assistantName.trim().ifBlank {
                textCtx.getString(R.string.assistant_default_name)
            }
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
            val placeName = rewardState.settings.place?.name?.takeIf { it.isNotBlank() }
                ?: stored.locationRegion.trim().ifBlank { textCtx.getString(R.string.zine_postmark_default_place) }

            val zineSnapshot = zineStore.read()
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
                )
            }

            // Step 2: Single low-cost LLM call (graceful local fallback when offline/unconfigured)
            val chosenModel = if (zineStore.read().settings.allowsCloud(scheduled) &&
                (stored.hasKey || stored.providerId == ProviderKind.OPENCODE_GO.name)
            ) {
                resolveZineModel(stored, zineSettings.modelId)
            } else null
            val modelLabel = chosenModel?.id ?: textCtx.getString(R.string.zine_model_local_fallback)
            _progress.value = ZineGenProgress(
                stage = ZineGenStage.SUMMARIZE,
                detail = textCtx.getString(R.string.zine_gen_step2_desc),
                usedModelLabel = modelLabel,
            )
            var input = ZineEditorialInput(rawData)
            suspend fun refreshMemoryPermission() {
                if (input.raw.memories.isNotEmpty()) input = input.withMemoryPermission(readMemory().enabled)
            }
            val llmRaw = if (chosenModel != null) {
                optionalZineInput {
                    withTimeoutOrNull(LLM_TIMEOUT_MS) {
                        refreshMemoryPermission()
                        if (!zineStore.read().settings.allowsCloud(scheduled)) return@withTimeoutOrNull null
                        chatApi.requestPlainText(
                            stored = stored,
                            model = chosenModel,
                            openCodeSessionId = openCodeSessionId,
                            systemPrompt = ZineCompiler.SYSTEM_PROMPT,
                            userPrompt = ZineCompiler.buildUserPrompt(
                                raw = input.raw,
                                assistantName = assistantName,
                                personaHint = stored.globalSystemPrompt,
                            ),
                            maxTokens = 1400,
                            temperature = 0.6,
                        )
                    }
                }
            } else {
                null
            }

            input = input.copy(modelJson = llmRaw)
            val vol = zineStore.nextVolumeNumber(window.id)
            fun assemble(cover: String? = null) = ZineCompiler.assembleIssue(
                raw = input.raw,
                vol = vol,
                llmJsonRaw = input.modelJson,
                assistantName = assistantName,
                coverFile = cover,
            )

            // Step 3: Optional 4:3 cover image generation (respect manual clipped cover first!)
            val currentZine = zineStore.read()
            val existing = currentZine.issues.firstOrNull { it.id == window.id }
            val pendingManualCover = currentZine.pendingCovers[window.id]
                ?.takeIf { zineStore.coverFile(it)?.isFile == true }
            var coverFile: String? = pendingManualCover ?: if (scheduled && zineStore.coverFile(existing?.coverFile)?.isFile == true) {
                existing?.coverFile
            } else null
            if (coverFile == null && zineStore.read().settings.allowsCloud(scheduled) &&
                zineSettings.autoCover && mediaConfig.hasImageApiKey
            ) {
                _progress.value = _progress.value.copy(
                    stage = ZineGenStage.COVER,
                    detail = textCtx.getString(R.string.zine_gen_step3_desc),
                )
                coverFile = optionalZineInput {
                    val style = RewardStyles.pick(rewardState.settings.styles, Random.Default)
                    val refs = withContext(Dispatchers.IO) {
                        if (rewardState.settings.characterRefs.isNotEmpty() || style?.ref != null) {
                            rewardStore.references(rewardState.settings, style)
                        } else {
                            emptyList()
                        }
                    }
                    val generated = withTimeoutOrNull(COVER_TIMEOUT_MS) {
                        refreshMemoryPermission()
                        if (!zineStore.read().settings.allowsCloud(scheduled)) return@withTimeoutOrNull null
                        val usedMemories = input.raw.memories.isNotEmpty()
                        val options = ImageOptions(size = "2K", watermark = rewardState.settings.watermark)
                        val image = mediaApi.generateImage(
                            config = mediaConfig,
                            prompt = buildCoverPrompt(assemble().coverPrompt, rewardState),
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
            } else {
                _progress.value = _progress.value.copy(
                    stage = ZineGenStage.COVER,
                    detail = textCtx.getString(R.string.zine_gen_step3_fallback),
                )
            }

            // Step 4: Bind & save issue
            _progress.value = _progress.value.copy(
                stage = ZineGenStage.BIND,
                detail = textCtx.getString(R.string.zine_gen_step4_desc),
            )
            val finalIssue = withContext(Dispatchers.IO) {
                refreshMemoryPermission()
                assemble(coverFile).copy(autoBound = scheduled).also { zineStore.saveIssue(it) }
            }

            _progress.value = ZineGenProgress(
                stage = ZineGenStage.DONE,
                detail = textCtx.getString(R.string.zine_gen_done_desc, finalIssue.vol),
                resultIssueId = finalIssue.id,
                usedModelLabel = if (input.modelJson != null) modelLabel else textCtx.getString(R.string.zine_model_local_fallback),
            )

            if (scheduled) {
                ZineScheduler.showArrivalNotification(appContext, finalIssue)
            }
        } catch (e: CancellationException) {
            _progress.value = ZineGenProgress()
            throw e
        } catch (e: Exception) {
            _progress.value = ZineGenProgress(
                stage = ZineGenStage.ERROR,
                errorMessage = e.message ?: textCtx.getString(R.string.zine_gen_failed),
            )
        }
    }

    private fun buildCoverPrompt(basePrompt: String, rewardState: com.simplechat.app.medication.RewardState): String {
        val parts = mutableListOf<String>()
        val charCount = rewardState.settings.characterRefs.size
        if (charCount > 0) {
            val idxDesc = if (charCount == 1) "Image 1" else "Images 1 to $charCount"
            parts += "Featuring the companion character from $idxDesc."
            if (rewardState.settings.characterNote.isNotBlank()) {
                parts += rewardState.settings.characterNote.trim()
            }
        }
        parts += basePrompt.trim()
        parts += "Warm pastel crayon storybook journal cover art, horizontal 4:3 composition, soft handmade paper texture, zero text, zero letters, zero numbers."
        return parts.joinToString(" ")
    }

    companion object {
        private const val LLM_TIMEOUT_MS = 35_000L
        private const val COVER_TIMEOUT_MS = 90_000L

        internal fun resolveZineModel(stored: StoredSettings, configuredModelId: String): ModelInfo? {
            val providerKind = runCatching { ProviderKind.valueOf(stored.providerId) }
                .getOrDefault(ProviderKind.DEEPSEEK)
            val profile = stored.activeProfile
            if (configuredModelId.isNotBlank()) {
                val found = ModelCatalog.find(providerKind, configuredModelId)
                return profile?.applyOverrides(found) ?: found
            }
            return FlashSpeechTableSummarizer.selectFlashModel(stored, providerKind)
        }
    }
}
