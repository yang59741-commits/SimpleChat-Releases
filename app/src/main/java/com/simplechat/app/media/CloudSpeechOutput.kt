package com.simplechat.app.media

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.simplechat.app.App
import com.simplechat.app.BuildConfig
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.AppTextIOException
import com.simplechat.app.data.Res
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.ui.chat.SpeechBlock
import com.simplechat.app.ui.chat.SpeechWords
import com.simplechat.app.ui.chat.fallbackTableForSpeech
import com.simplechat.app.ui.chat.planSpeechBlocks
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/** 供调试器检查流式分段。正式包的续播直接使用内部游标。 */
internal fun visibleSpeechPosition(
    position: Pair<Int, Int>?,
    showProgress: Boolean = BuildConfig.DEBUG,
): Pair<Int, Int>? = position.takeIf { showProgress }

internal class PreparedSpeechSegment(
    val audio: ByteArray,
    val fromCache: Boolean,
    val usedConfig: MediaConfig,
)

private data class SegmentCursor(
    val blockIndex: Int,
    val partIndex: Int,
    val blockSize: Int,
    val text: String,
)

private class PrefetchedSpeechSegment(
    val cursor: SegmentCursor,
    val audioResult: Result<PreparedSpeechSegment>,
)

private class PrefetchedStreamSegment(
    val partIndex: Int,
    val text: String,
    val audioResult: Result<PreparedSpeechSegment>,
)

internal val MediaConfig.hasSpeechOutput: Boolean
    get() = if (useCompatibleTts) {
        ttsApiKey.isNotBlank() && ttsVoice.isNotBlank() && ttsCompatibleModel.isNotBlank()
    } else {
        speechApiKey.isNotBlank() && speakerId.isNotBlank() && ttsModel.isNotBlank()
    }

internal fun resolveSpeechModel(stored: StoredSettings): ModelInfo {
    val providerKind = runCatching { ProviderKind.valueOf(stored.providerId) }
        .getOrDefault(ProviderKind.DEEPSEEK)
    val modelId = stored.modelId.ifBlank { providerKind.defaultModel }
    val base = ModelCatalog.find(providerKind, modelId)
    return stored.activeProfile?.applyOverrides(base)
        ?: ModelCatalog.forEndpoint(base, stored.baseUrl)
}

internal suspend fun loadSpeechSegment(
    cache: CloudSpeechCache,
    config: MediaConfig,
    text: String,
    skipCache: Boolean,
    synthesize: suspend (MediaConfig, String) -> SynthesizedSpeech,
): PreparedSpeechSegment {
    if (!skipCache) {
        cache.get(config, text)?.let { return PreparedSpeechSegment(it, fromCache = true, usedConfig = config) }
    }
    val fresh = synthesize(config, text)
    withContext(NonCancellable) { cache.put(fresh.config, text, fresh.audio) }
    return PreparedSpeechSegment(fresh.audio, fromCache = false, usedConfig = fresh.config)
}

class CloudSpeechOutputController internal constructor(
    context: Context,
    private val store: MediaConfigStore,
    private val api: MediaApi,
    private val cache: CloudSpeechCache,
    private val tableSummarizer: (StoredSettings) -> SpeechTableSummarizer = { LocalFallbackTableSummarizer },
    private val condenser: SilentSpeechCondenser? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttsTimeoutMillis: Long = TTS_SEGMENT_TIMEOUT_MS,
) {
    constructor(context: Context) : this(
        context = context.applicationContext,
        store = (context.applicationContext as? App)?.container?.mediaConfigStore
            ?: MediaConfigStore(context.applicationContext),
        api = (context.applicationContext as? App)?.container?.mediaApi ?: MediaApi(),
        cache = (context.applicationContext as? App)?.container?.speechCache
            ?: CloudSpeechCache.default(context.applicationContext),
        tableSummarizer = { stored ->
            (context.applicationContext as? App)?.container?.speechTableSummarizer(stored)
                ?: LocalFallbackTableSummarizer
        },
        condenser = (context.applicationContext as? App)?.container?.speechCondenser,
    )

    private val playback = CloudPlayback(context.applicationContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private val summaries = (context.applicationContext as? App)?.container?.speechTableSummaryCache
    private var resumeGate: CompletableDeferred<Unit>? = null
    var paused by mutableStateOf(false)
        private set
    var needsConfiguration by mutableStateOf(false)
        private set
    private var cursor = SpeechCursor()
    val position: Pair<Int, Int>?
        get() = if (speakingId != null) visibleSpeechPosition(cursor.block to cursor.part) else null

    var speakingId: String? by mutableStateOf(null)
        private set
    /** 当前消息正在等待云端合成音频（尚未出声，或段间等待慢网返回）。 */
    var loadingId: String? by mutableStateOf(null)
        private set
    var error: String? by mutableStateOf(null)
        private set

    suspend fun hasCachedAudio(
        id: String,
        raw: String,
        createdAt: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!isSpeechEligible(createdAt, clock())) return false
        val config = try {
            store.flow.first()
        } catch (_: AppTextException) {
            // Key material is unavailable; opening a text menu must still work.
            return false
        }
        if (config.ttsSilentCondense && withContext(Dispatchers.Default) { shouldCondenseForSpeech(raw) }) {
            val segments = condenser?.cachedSegments(id, raw) ?: return false
            return segments.any { cache.contains(config, it) }
        }
        val words = SpeechWords.localized()
        val blocks = withContext(Dispatchers.Default) {
            planSpeechBlocks(raw, config.ttsFilterStageDirections, true, id, words)
        }
        for ((index, block) in blocks.withIndex()) {
            val text = when (block) {
                is SpeechBlock.Prose -> block.text
                is SpeechBlock.Table -> summaries?.get(block) ?: fallbackTableForSpeech(block.table)
            }
            val first = if (index == 0) FIRST_SPEECH_PART_CHARS else MAX_SPEECH_PART_CHARS
            if (speechParts(text, maxChars = MAX_SPEECH_PART_CHARS, firstMaxChars = first).any { cache.contains(config, it) }) return true
        }
        return false
    }

    fun togglePause() {
        if (speakingId == null) return
        paused = !paused
        playback.setPaused(paused)
        if (paused) {
            resumeGate = CompletableDeferred()
        } else {
            resumeGate?.complete(Unit)
            resumeGate = null
        }
    }

    internal fun pauseForNote(): SpeechCursor {
        if (!paused) togglePause()
        val elapsed = playback.currentPositionMs()
        return cursor.copy(offsetMs = if (elapsed > 0) elapsed else cursor.offsetMs)
    }

    internal fun resumeFrom(
        id: String,
        raw: String,
        createdAt: Long,
        stored: StoredSettings?,
        startAt: SpeechCursor,
        onReady: () -> Unit,
    ) {
        if (speakingId == id && paused) {
            togglePause()
            onReady()
        } else {
            speak(id, raw, createdAt, stored, model = null, forceRefresh = false, startAt = startAt, onReady = onReady)
        }
    }

    fun toggle(
        id: String,
        raw: String,
        createdAt: Long = System.currentTimeMillis(),
        stored: StoredSettings? = null,
        model: ModelInfo? = null,
    ) {
        if (speakingId == id) { stop(); return }
        speak(id, raw, createdAt, stored, model, forceRefresh = false)
    }

    /** 丢弃本条消息对应的本地朗读缓存，重新向云端合成并播放（用于偶发语气偏离时重抽）。 */
    fun regenerate(
        id: String,
        raw: String,
        createdAt: Long = System.currentTimeMillis(),
        stored: StoredSettings? = null,
        model: ModelInfo? = null,
    ) {
        speak(id, raw, createdAt, stored, model, forceRefresh = true)
    }

    private fun speak(
        id: String,
        raw: String,
        createdAt: Long,
        stored: StoredSettings?,
        model: ModelInfo?,
        forceRefresh: Boolean,
        startAt: SpeechCursor = SpeechCursor(),
        onReady: () -> Unit = {},
    ) {
        stop()
        error = null
        if (!isSpeechEligible(createdAt, clock())) {
            error = Res.get(R.string.tts_expired)
            return
        }
        cursor = startAt
        speakingId = id
        loadingId = id
        job = scope.launch {
            try {
                val initialConfig = store.flow.first()
                var activeConfig = initialConfig
                var sessionStarted = false
                val activeCondenser = condenser
                val tables = stored?.let(tableSummarizer) ?: LocalFallbackTableSummarizer

                executeSpeechPlayback(
                    raw = raw,
                    startAt = startAt,
                    createdAt = createdAt,
                    now = clock(),
                    initialConfig = initialConfig,
                    forceRefresh = forceRefresh,
                    streamCondensed = activeCondenser?.let { silentCondenser ->
                        { refresh ->
                            silentCondenser.streamForPlayback(
                                messageId = id,
                                raw = raw,
                                createdAt = createdAt,
                                stored = stored,
                                model = model,
                                forceRefresh = refresh,
                            )
                        }
                    },
                    planBlocks = { text, filterStageDirections ->
                        withContext(Dispatchers.Default) {
                            planSpeechBlocks(
                                text,
                                filterStageDirections = filterStageDirections,
                                normalizeProsody = true,
                                messageId = id,
                                words = SpeechWords.localized(),
                            )
                        }
                    },
                    tableSummarizer = { table, refresh ->
                        withContext(Dispatchers.Default) { tables.summarize(table, refresh) }
                    },
                    invalidateAudioCache = { parts ->
                        for (part in parts) {
                            cache.invalidate(initialConfig, part)
                            if (activeConfig != initialConfig) cache.invalidate(activeConfig, part)
                        }
                    },
                    loadSegment = { part, skipCache ->
                        val requested = activeConfig
                        val segment = loadSpeechSegment(cache, requested, part, skipCache) { config, text ->
                            withTimeoutOrNull(ttsTimeoutMillis) {
                                api.synthesizeForPlayback(config, text)
                            } ?: throw AppTextException(R.string.tts_cloud_failed)
                        }
                        if (segment.usedConfig != requested) activeConfig = segment.usedConfig
                        segment
                    },
                    invalidateCorruptSegment = { usedConfig, part -> cache.invalidate(usedConfig, part) },
                    onLoadingChanged = { loading ->
                        if (loading) {
                            loadingId = id
                        } else if (loadingId == id) {
                            loadingId = null
                        }
                    },
                    onBeforeFirstPlay = {
                        if (!sessionStarted) {
                            sessionStarted = true
                            onReady()
                            playback.startSession {
                                scope.launch { if (speakingId == id) stop() }
                            }
                        }
                    },
                    beforeSegment = { block, part ->
                        cursor = if (block == startAt.block && part == startAt.part) startAt
                            else SpeechCursor(block, part)
                        resumeGate?.await()
                    },
                    playAudio = { bytes ->
                        val playing = cursor
                        val played = if (playing.offsetMs > 0) playback.playSegmentFrom(bytes, playing.offsetMs)
                        else playback.playSegment(bytes)
                        // 等待下一段合成时中断，也应从下一段开始。
                        if (played && cursor === playing) cursor = SpeechCursor(playing.block, playing.part + 1)
                        played
                    },
                    prepareNextAudio = playback::prepareNext,
                )
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: AppTextException) {
                needsConfiguration = failure.text.resId == R.string.tts_cloud_need_config
                error = failure.text.resolve()
            } catch (failure: AppTextIOException) {
                error = failure.text.resolve()
            } catch (_: Exception) {
                error = Res.get(R.string.tts_cloud_failed)
            } finally {
                // A replacement playback owns the player once this job is cancelled.
                if (speakingId == id && currentCoroutineContext().isActive) {
                    playback.stop()
                    paused = false
                    cursor = SpeechCursor()
                    resumeGate = null
                    loadingId = null
                    speakingId = null
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        resumeGate = null
        paused = false
        needsConfiguration = false
        cursor = SpeechCursor()
        job = null
        playback.stop()
        loadingId = null
        speakingId = null
    }

    fun consumeError() { error = null; needsConfiguration = false }
    fun release() { stop(); scope.cancel() }
}

/**
 * 朗读总调度（纯协程，可直接在 JVM 单测验证）：
 * - 超过 24 小时的消息直接以 [R.string.tts_expired] 拒绝，绝不触发精简或 TTS 合成；
 * - 开启静默口语精简且原文（不含括号）≥ 300 字时走流式精简流水线，
 *   精简超时/失败立即中止并传播错误，绝不降级回退到原文朗读；
 * - 其余短消息或关闭静默精简时直接走原文块级流水线（单段上限 300 字）。
 */
internal suspend fun executeSpeechPlayback(
    raw: String,
    createdAt: Long,
    now: Long = System.currentTimeMillis(),
    initialConfig: MediaConfig,
    forceRefresh: Boolean,
    streamCondensed: (suspend (forceRefresh: Boolean) -> Flow<String>)? = null,
    planBlocks: suspend (raw: String, filterStageDirections: Boolean) -> List<SpeechBlock> = { text, filter ->
        planSpeechBlocks(text, filterStageDirections = filter, normalizeProsody = true)
    },
    tableSummarizer: SpeechTableSummarizer = LocalFallbackTableSummarizer,
    invalidateAudioCache: suspend (List<String>) -> Unit = {},
    loadSegment: suspend (part: String, skipCache: Boolean) -> PreparedSpeechSegment,
    invalidateCorruptSegment: suspend (MediaConfig, String) -> Unit = { _, _ -> },
    onLoadingChanged: (Boolean) -> Unit = {},
    onBeforeFirstPlay: () -> Unit = {},
    beforeSegment: suspend (blockIndex: Int, partIndex: Int) -> Unit = { _, _ -> },
    playAudio: suspend (ByteArray) -> Boolean,
    prepareNextAudio: (suspend (ByteArray) -> Boolean)? = null,
    startAt: SpeechCursor = SpeechCursor(),
) {
    if (!isSpeechEligible(createdAt, now)) {
        throw AppTextException(R.string.tts_expired)
    }
    val useSilentCondense = initialConfig.ttsSilentCondense &&
        streamCondensed != null &&
        withContext(Dispatchers.Default) { shouldCondenseForSpeech(raw) }

    val playedAny = if (useSilentCondense) {
        if (!initialConfig.hasSpeechOutput) {
            throw AppTextException(R.string.tts_cloud_need_config)
        }
        val segmentFlow = streamCondensed(forceRefresh)
        playStreamingSpeechSegments(
            segments = segmentFlow,
            firstPart = startAt.part,
            forceRefresh = forceRefresh,
            invalidateAudioCache = { part -> invalidateAudioCache(listOf(part)) },
            loadSegment = loadSegment,
            invalidateCorruptSegment = invalidateCorruptSegment,
            onLoadingChanged = onLoadingChanged,
            onBeforeFirstPlay = onBeforeFirstPlay,
            beforeSegment = { partIndex -> beforeSegment(0, partIndex) },
            playAudio = playAudio,
            prepareNextAudio = prepareNextAudio,
        )
    } else {
        val blocks = planBlocks(raw, initialConfig.ttsFilterStageDirections)
        if (blocks.isEmpty()) {
            throw AppTextException(R.string.tts_empty)
        }
        if (!initialConfig.hasSpeechOutput) {
            throw AppTextException(R.string.tts_cloud_need_config)
        }
        playSpeechBlocks(
            blocks = blocks,
            startAt = startAt,
            forceRefresh = forceRefresh,
            tableSummarizer = tableSummarizer,
            invalidateAudioCache = invalidateAudioCache,
            loadSegment = loadSegment,
            invalidateCorruptSegment = invalidateCorruptSegment,
            onLoadingChanged = onLoadingChanged,
            onBeforeFirstPlay = onBeforeFirstPlay,
            beforeSegment = beforeSegment,
            playAudio = playAudio,
            prepareNextAudio = prepareNextAudio,
        )
    }
    if (!playedAny) {
        throw AppTextException(R.string.tts_empty)
    }
}

/**
 * 流式精简朗读流水线（纯协程协调，可直接在 JVM 单测验证）：
 * - 后台异步全速收集 [segments] 到无界通道，避免播放阻塞上游精简流；
 * - 首段文本一到达立刻启动 TTS 合成并开播，同时后续段落仍在并行精简；
 * - 播放当前段期间并发预取下一段音频并调用 [prepareNextAudio] 预备播放器，实现段间无缝衔接；
 * - 精简流抛出任何异常（含超时/失败）立即中止并原样传播，绝不降级朗读原文。
 */
internal suspend fun playStreamingSpeechSegments(
    segments: Flow<String>,
    forceRefresh: Boolean,
    invalidateAudioCache: suspend (String) -> Unit,
    loadSegment: suspend (part: String, skipCache: Boolean) -> PreparedSpeechSegment,
    invalidateCorruptSegment: suspend (MediaConfig, String) -> Unit,
    onLoadingChanged: (Boolean) -> Unit,
    onBeforeFirstPlay: () -> Unit,
    beforeSegment: suspend (partIndex: Int) -> Unit = {},
    playAudio: suspend (ByteArray) -> Boolean,
    prepareNextAudio: (suspend (ByteArray) -> Boolean)? = null,
    firstPart: Int = 0,
): Boolean {
    var playedAny = false
    coroutineScope {
        val channel = Channel<String>(Channel.UNLIMITED)
        launch {
            try {
                var index = 0
                segments.collect { rawSegment ->
                    val trimmed = rawSegment.trim()
                    if (trimmed.isEmpty() || !hasSpeakableContent(trimmed)) return@collect
                    val pieces = if (trimmed.length > MAX_SPEECH_PART_CHARS) {
                        speechParts(
                            text = trimmed,
                            maxChars = MAX_SPEECH_PART_CHARS,
                            firstMaxChars = FIRST_SPEECH_PART_CHARS,
                        )
                    } else {
                        listOf(trimmed)
                    }
                    for (piece in pieces) {
                        if (index++ >= firstPart) channel.send(piece)
                    }
                }
                channel.close()
            } catch (error: Throwable) {
                channel.close(error)
                throw error
            }
        }

        fun prefetchNextAsync(partIndex: Int): Deferred<PrefetchedStreamSegment?> = async {
            val received = channel.receiveCatching()
            if (received.isClosed) {
                received.exceptionOrNull()?.let { throw it }
                return@async null
            }
            val text = received.getOrThrow()
            if (forceRefresh) {
                invalidateAudioCache(text)
            }
            val outcome = try {
                Result.success(loadSegment(text, forceRefresh))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                Result.failure(failure)
            }
            PrefetchedStreamSegment(partIndex, text, outcome)
        }

        var nextDeferred: Deferred<PrefetchedStreamSegment?>? = prefetchNextAsync(partIndex = firstPart)
        while (nextDeferred != null) {
            ensureActive()
            val pending = nextDeferred
            if (!pending.isCompleted) onLoadingChanged(true)
            val prefetched = pending.await()
            if (prefetched == null) {
                onLoadingChanged(false)
                break
            }

            val currentSeg = try {
                prefetched.audioResult.getOrElse { failure ->
                    if (!playedAny) throw failure
                    ensureActive()
                    onLoadingChanged(true)
                    loadSegment(prefetched.text, forceRefresh)
                }
            } finally {
                onLoadingChanged(false)
            }
            ensureActive()

            beforeSegment(prefetched.partIndex)
            if (!playedAny) {
                onBeforeFirstPlay()
                playedAny = true
            }

            val upcoming = prefetchNextAsync(partIndex = prefetched.partIndex + 1)
            nextDeferred = upcoming

            playSegmentWithPreprepare(
                segment = currentSeg,
                text = prefetched.text,
                awaitNextAudio = { upcoming.await()?.audioResult?.getOrNull()?.audio },
                invalidateCorruptSegment = invalidateCorruptSegment,
                loadSegment = loadSegment,
                onLoadingChanged = onLoadingChanged,
                playAudio = playAudio,
                prepareNextAudio = prepareNextAudio,
            )
        }
    }
    return playedAny
}

private suspend fun CoroutineScope.playSegmentWithPreprepare(
    segment: PreparedSpeechSegment,
    text: String,
    awaitNextAudio: suspend () -> ByteArray?,
    invalidateCorruptSegment: suspend (MediaConfig, String) -> Unit,
    loadSegment: suspend (part: String, skipCache: Boolean) -> PreparedSpeechSegment,
    onLoadingChanged: (Boolean) -> Unit,
    playAudio: suspend (ByteArray) -> Boolean,
    prepareNextAudio: (suspend (ByteArray) -> Boolean)?,
) {
    suspend fun playOne(bytes: ByteArray): Boolean {
        val preprepareJob = if (prepareNextAudio != null) {
            launch {
                val nextAudio = awaitNextAudio() ?: return@launch
                prepareNextAudio(nextAudio)
            }
        } else null
        return try {
            playAudio(bytes)
        } finally {
            preprepareJob?.cancel()
        }
    }

    if (segment.fromCache) {
        if (playOne(segment.audio)) return
        invalidateCorruptSegment(segment.usedConfig, text)
        onLoadingChanged(true)
        val repaired = try {
            loadSegment(text, true)
        } finally {
            onLoadingChanged(false)
        }
        currentCoroutineContext().ensureActive()
        check(playOne(repaired.audio))
    } else {
        check(playOne(segment.audio))
    }
}

/**
 * 块级朗读流水线（纯协程协调，可直接在 JVM 单测验证）：
 * - 正文块立即可切段开播，无需等待后续表格块概括完成；
 * - 临近表格块（剩余 ≤ [TABLE_WARMUP_LOOKAHEAD_PARTS] 段）时后台并行调用 [tableSummarizer]；
 * - 始终提前预取并预备下一段音频（含跨正文/表格边界），消除段间空白。
 */
internal suspend fun playSpeechBlocks(
    blocks: List<SpeechBlock>,
    forceRefresh: Boolean,
    tableSummarizer: SpeechTableSummarizer,
    invalidateAudioCache: suspend (List<String>) -> Unit,
    loadSegment: suspend (part: String, skipCache: Boolean) -> PreparedSpeechSegment,
    invalidateCorruptSegment: suspend (MediaConfig, String) -> Unit,
    onLoadingChanged: (Boolean) -> Unit,
    onBeforeFirstPlay: () -> Unit,
    beforeSegment: suspend (blockIndex: Int, partIndex: Int) -> Unit = { _, _ -> },
    playAudio: suspend (ByteArray) -> Boolean,
    prepareNextAudio: (suspend (ByteArray) -> Boolean)? = null,
    startAt: SpeechCursor = SpeechCursor(),
): Boolean {
    if (startAt.block !in blocks.indices) return false

    val proseParts = buildMap<Int, List<String>> {
        blocks.forEachIndexed { index, block ->
            if (index >= startAt.block && block is SpeechBlock.Prose) {
                put(
                    index,
                    speechParts(
                        text = block.text,
                        maxChars = MAX_SPEECH_PART_CHARS,
                        firstMaxChars = if (index == 0) FIRST_SPEECH_PART_CHARS else MAX_SPEECH_PART_CHARS,
                    ),
                )
            }
        }
    }
    if (blocks.all { it is SpeechBlock.Prose } && proseParts.values.all { it.isEmpty() }) {
        return false
    }
    if (forceRefresh) {
        proseParts.values.forEach { invalidateAudioCache(it) }
    }

    var playedAny = false
    coroutineScope {
        val tablePartsJobs = mutableMapOf<Int, Deferred<List<String>>>()

        fun ensureTablePrepared(blockIndex: Int): Deferred<List<String>> =
            tablePartsJobs.getOrPut(blockIndex) {
                val tableBlock = blocks[blockIndex] as SpeechBlock.Table
                async {
                    val summary = try {
                        tableSummarizer.summarize(tableBlock, forceRefresh = forceRefresh)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        fallbackTableForSpeech(tableBlock.table)
                    }.trim()
                    val parts = if (summary.isEmpty()) emptyList() else speechParts(
                        text = summary,
                        maxChars = MAX_SPEECH_PART_CHARS,
                        firstMaxChars = if (blockIndex == 0) FIRST_SPEECH_PART_CHARS else MAX_SPEECH_PART_CHARS,
                    )
                    if (forceRefresh && parts.isNotEmpty()) {
                        invalidateAudioCache(parts)
                    }
                    parts
                }
            }

        fun warmupUpcomingTable(currentBlock: Int, currentPart: Int, currentBlockSize: Int) {
            val remaining = (currentBlockSize - 1) - currentPart
            if (remaining > TABLE_WARMUP_LOOKAHEAD_PARTS) return
            val nextBlock = currentBlock + 1
            if (nextBlock in blocks.indices && blocks[nextBlock] is SpeechBlock.Table) {
                ensureTablePrepared(nextBlock)
            }
        }

        suspend fun partsOfBlock(blockIndex: Int): List<String> = when (blocks[blockIndex]) {
            is SpeechBlock.Prose -> proseParts[blockIndex].orEmpty()
            is SpeechBlock.Table -> ensureTablePrepared(blockIndex).await()
        }

        suspend fun nextCursor(afterBlock: Int, afterPart: Int): SegmentCursor? {
            var blockIdx = afterBlock
            var partIdx = afterPart + 1
            while (blockIdx < blocks.size) {
                val parts = partsOfBlock(blockIdx)
                if (partIdx < parts.size) {
                    return SegmentCursor(blockIdx, partIdx, parts.size, parts[partIdx])
                }
                blockIdx++
                partIdx = 0
            }
            return null
        }

        fun prefetchNextAsync(afterBlock: Int, afterPart: Int): Deferred<PrefetchedSpeechSegment?> = async {
            val cursor = nextCursor(afterBlock, afterPart) ?: return@async null
            val outcome = try {
                Result.success(loadSegment(cursor.text, forceRefresh))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                Result.failure(failure)
            }
            PrefetchedSpeechSegment(cursor, outcome)
        }

        // 首块是短正文且紧接表格时，在播放首块前就并行启动表格口语化摘要，消除表前等待。
        if (blocks[startAt.block] is SpeechBlock.Prose) {
            warmupUpcomingTable(
                currentBlock = startAt.block,
                currentPart = startAt.part - 1,
                currentBlockSize = proseParts[startAt.block]?.size ?: 0,
            )
        }

        var nextDeferred: Deferred<PrefetchedSpeechSegment?>? =
            prefetchNextAsync(afterBlock = startAt.block, afterPart = startAt.part - 1)
        while (nextDeferred != null) {
            ensureActive()
            val pending = nextDeferred
            if (!pending.isCompleted) onLoadingChanged(true)
            val prefetched = pending.await()
            if (prefetched == null) {
                onLoadingChanged(false)
                break
            }

            val cursor = prefetched.cursor
            val currentSeg = try {
                prefetched.audioResult.getOrElse { failure ->
                    if (!playedAny) throw failure
                    // Prefetch failed while the previous segment was playing; retry once on demand.
                    ensureActive()
                    onLoadingChanged(true)
                    loadSegment(cursor.text, forceRefresh)
                }
            } finally {
                onLoadingChanged(false)
            }
            ensureActive()

            beforeSegment(cursor.blockIndex, cursor.partIndex)
            if (!playedAny) {
                onBeforeFirstPlay()
                playedAny = true
            }

            // 临近下一个表格块时提前在后台并行概括，同时预取并预备下一段音频，跨块也保持无停顿衔接。
            warmupUpcomingTable(cursor.blockIndex, cursor.partIndex, cursor.blockSize)
            val upcoming = prefetchNextAsync(cursor.blockIndex, cursor.partIndex)
            nextDeferred = upcoming

            playSegmentWithPreprepare(
                segment = currentSeg,
                text = cursor.text,
                awaitNextAudio = { upcoming.await()?.audioResult?.getOrNull()?.audio },
                invalidateCorruptSegment = invalidateCorruptSegment,
                loadSegment = loadSegment,
                onLoadingChanged = onLoadingChanged,
                playAudio = playAudio,
                prepareNextAudio = prepareNextAudio,
            )
        }
    }
    return playedAny
}

@Composable
fun rememberCloudSpeechOutput(): CloudSpeechOutputController {
    val context = LocalContext.current
    val controller = remember { CloudSpeechOutputController(context.applicationContext) }
    // 不在 ON_STOP 时强行截断：长回复往往念数分钟，自动息屏/锁屏不应掐断朗读；
    // 来电或其它媒体抢占焦点由 CloudPlayback 的 AudioFocus 回调自动停播，离开聊天页则由下方 onDispose 释放。
    DisposableEffect(controller) {
        onDispose { controller.release() }
    }
    return controller
}

/**
 * 朗读分段：
 * - 单段上限统一为 300 字（[FIRST_SPEECH_PART_CHARS] 与 [MAX_SPEECH_PART_CHARS] 均为 300），
 *   300 字以内的回复或口语精简段落绝不二次切分，减少额外请求并配合预备播放器实现段间零停顿衔接；
 * - 句末标点后自动吸附连续句末符号与右引号/右括号（如 `？！」`、`。”`），绝不把孤立右引号劈到下一段；
 * - 英文句点 `.` 排除小数/版本号（如 `3.14`、`1.1.36`）与缩写，避免把数字拆碎；
 * - 自动跳过不含任何可读文字/字母/数字的纯标点残片，防止云端因空音频报错中断整篇朗读。
 */
internal fun speechParts(
    text: String,
    maxChars: Int = MAX_SPEECH_PART_CHARS,
    firstMaxChars: Int = FIRST_SPEECH_PART_CHARS,
): List<String> {
    val parts = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
        while (start < text.length && text[start].isWhitespace()) start++
        if (start >= text.length) break

        val currentMax = if (parts.isEmpty() && text.length - start > maxChars) {
            minOf(maxChars, firstMaxChars)
        } else {
            maxChars
        }
        var end = minOf(start + currentMax, text.length)
        if (end < text.length) {
            val minIndex = start + (currentMax * 2) / 5
            end = findParagraphBreak(text, minIndex, end)
                ?: findSentenceBreak(text, minIndex, end)
                ?: findClauseBreak(text, minIndex, end)
                ?: safeHardCut(text, start, end)
        }
        val piece = text.substring(start, end).trim()
        if (hasSpeakableContent(piece)) {
            parts += piece
        }
        start = end
    }
    return parts
}

private val SentenceEndRepeats = charArrayOf('。', '！', '？', '!', '?', '.')
private val TrailingClosers = charArrayOf('”', '’', '」', '』', '》', '】', '）', ')', ']', '"', '\'')

private fun findParagraphBreak(text: String, minIndex: Int, limit: Int): Int? {
    for (i in (limit - 1) downTo minIndex) {
        if (text[i] == '\n') return i + 1
    }
    return null
}

internal fun findSentenceBreak(text: String, minIndex: Int, limit: Int): Int? {
    for (i in (limit - 1) downTo minIndex) {
        if (!isSentenceTerminator(text, i)) continue
        var cut = i + 1
        while (cut < text.length && text[cut] in SentenceEndRepeats) cut++
        while (cut < text.length && text[cut] in TrailingClosers) cut++
        if (cut <= limit) return cut
    }
    return null
}

private fun isSentenceTerminator(text: String, index: Int): Boolean = when (text[index]) {
    '。', '！', '？', '!', '?' -> true
    '.' -> {
        val prev = text.getOrNull(index - 1)
        val next = text.getOrNull(index + 1)
        val decimal = prev?.isDigit() == true && next?.isDigit() == true
        val identifier = next != null && (next in 'a'..'z' || next in 'A'..'Z' || next == '.')
        !decimal && !identifier
    }
    else -> false
}

private fun findClauseBreak(text: String, minIndex: Int, limit: Int): Int? {
    for (i in (limit - 1) downTo minIndex) {
        val ch = text[i]
        if (ch !in charArrayOf('；', ';', '，', ',', '、', ' ')) continue
        if (ch == ',' && text.getOrNull(i - 1)?.isDigit() == true && text.getOrNull(i + 1)?.isDigit() == true) continue
        var cut = i + 1
        if (ch != ' ') {
            while (cut < text.length && text[cut] in TrailingClosers) cut++
        }
        if (cut <= limit) return cut
    }
    return null
}

private fun safeHardCut(text: String, start: Int, limit: Int): Int {
    var cut = minOf(limit, text.length)
    while (cut < text.length && cut > start + 1 && (text[cut] in TrailingClosers || text[cut] in SentenceEndRepeats)) {
        cut--
    }
    if (cut > start + 1 && text[cut - 1].isHighSurrogate()) cut--
    // 若剩余尾部只剩无文字的右引号/标点（如全段无标点长句末尾接 `。”`），回退两字让尾部带可读字词一起合成。
    if (cut < text.length && !hasSpeakableContent(text.substring(cut))) {
        var back = cut
        var movedChars = 0
        while (back > start + 2 && movedChars < 2) {
            back--
            if (text[back].isLowSurrogate() && back > start + 2) back--
            if (Character.isLetterOrDigit(text.codePointAt(back))) movedChars++
        }
        if (movedChars > 0) cut = back
    }
    val minAdvance = if (text[start].isHighSurrogate() && start + 2 <= text.length) start + 2 else start + 1
    return maxOf(minAdvance, cut)
}

internal fun hasSpeakableContent(text: String): Boolean {
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        if (Character.isLetterOrDigit(cp)) return true
        i += Character.charCount(cp)
    }
    return false
}

internal const val FIRST_SPEECH_PART_CHARS = 300
internal const val MAX_SPEECH_PART_CHARS = 300
internal const val TABLE_WARMUP_LOOKAHEAD_PARTS = 2
internal const val TTS_SEGMENT_TIMEOUT_MS = 60_000L
