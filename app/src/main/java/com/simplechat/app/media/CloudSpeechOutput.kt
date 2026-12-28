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

internal const val TTS_SEGMENT_TIMEOUT_MS = 60_000L
