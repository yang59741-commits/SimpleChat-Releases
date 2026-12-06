package com.simplechat.app.media

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.Res
import com.simplechat.app.ui.chat.SpeechBlock
import com.simplechat.app.ui.chat.fallbackTableForSpeech
import com.simplechat.app.ui.chat.planSpeechBlocks
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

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
    private val tableSummarizer: SpeechTableSummarizer = LocalFallbackTableSummarizer,
) {
    constructor(context: Context) : this(
        context = context.applicationContext,
        store = (context.applicationContext as? App)?.container?.mediaConfigStore
            ?: MediaConfigStore(context.applicationContext),
        api = (context.applicationContext as? App)?.container?.mediaApi ?: MediaApi(),
        cache = (context.applicationContext as? App)?.container?.speechCache
            ?: CloudSpeechCache.default(context.applicationContext),
        tableSummarizer = (context.applicationContext as? App)?.container?.speechTableSummarizer
            ?: LocalFallbackTableSummarizer,
    )

    private val playback = CloudPlayback(context.applicationContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    var speakingId: String? by mutableStateOf(null)
        private set
    /** 当前消息正在等待云端合成音频（尚未出声，或段间等待慢网返回）。 */
    var loadingId: String? by mutableStateOf(null)
        private set
    var error: String? by mutableStateOf(null)
        private set

    fun toggle(id: String, raw: String) {
        if (speakingId == id) { stop(); return }
        speak(id, raw, forceRefresh = false)
    }

    /** 丢弃本条消息对应的本地朗读缓存，重新向云端合成并播放（用于偶发语气偏离时重抽）。 */
    fun regenerate(id: String, raw: String) {
        speak(id, raw, forceRefresh = true)
    }

    private fun speak(id: String, raw: String, forceRefresh: Boolean) {
        stop()
        error = null
        speakingId = id
        loadingId = id
        job = scope.launch {
            try {
                val initialConfig = store.flow.first()
                val blocks = withContext(Dispatchers.Default) {
                    planSpeechBlocks(
                        raw,
                        filterStageDirections = initialConfig.ttsFilterStageDirections,
                        normalizeProsody = true,
                        messageId = id,
                    )
                }
                if (blocks.isEmpty()) {
                    error = Res.get(R.string.tts_empty)
                    return@launch
                }
                if (initialConfig.speechApiKey.isBlank() || initialConfig.speakerId.isBlank() || initialConfig.ttsModel.isBlank()) {
                    error = Res.get(R.string.tts_cloud_need_config)
                    return@launch
                }

                var activeConfig = initialConfig
                var sessionStarted = false

                val playedAny = playSpeechBlocks(
                    blocks = blocks,
                    forceRefresh = forceRefresh,
                    tableSummarizer = { table, refresh ->
                        withContext(Dispatchers.Default) { tableSummarizer.summarize(table, refresh) }
                    },
                    invalidateAudioCache = { parts ->
                        for (part in parts) cache.invalidate(initialConfig, part)
                    },
                    loadSegment = { part, skipCache ->
                        val requested = activeConfig
                        val segment = loadSpeechSegment(cache, requested, part, skipCache) { config, text ->
                            api.synthesizeForPlayback(config, text)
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
                            playback.startSession {
                                scope.launch { if (speakingId == id) stop() }
                            }
                        }
                    },
                    playAudio = ::playAwaitingCompletion,
                )
                if (!playedAny) {
                    error = Res.get(R.string.tts_empty)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                error = Res.get(R.string.tts_cloud_failed)
            } finally {
                // A replacement playback owns the player once this job is cancelled.
                if (speakingId == id && currentCoroutineContext().isActive) {
                    playback.stop()
                    loadingId = null
                    speakingId = null
                }
            }
        }
    }

    private suspend fun playAwaitingCompletion(bytes: ByteArray): Boolean {
        val finished = CompletableDeferred<Boolean>()
        playback.play(bytes) { finished.complete(it) }
        return finished.await()
    }

    fun stop() {
        job?.cancel()
        job = null
        playback.stop()
        loadingId = null
        speakingId = null
    }

    fun consumeError() { error = null }
    fun release() { stop(); scope.cancel() }
}

/**
 * 块级朗读流水线（纯协程协调，可直接在 JVM 单测验证）：
 * - 正文块立即可切段开播，无需等待后续表格块概括完成；
 * - 临近表格块（剩余 ≤ [TABLE_WARMUP_LOOKAHEAD_PARTS] 段）时后台并行调用 [tableSummarizer]；
 * - 始终提前预取下一段音频（含跨正文/表格边界），消除段间空白。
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
    playAudio: suspend (ByteArray) -> Boolean,
): Boolean {
    if (blocks.isEmpty()) return false

    val proseParts = buildMap<Int, List<String>> {
        blocks.forEachIndexed { index, block ->
            if (block is SpeechBlock.Prose) {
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
        if (blocks.size > 1 && blocks[0] is SpeechBlock.Prose) {
            warmupUpcomingTable(
                currentBlock = 0,
                currentPart = -1,
                currentBlockSize = proseParts[0]?.size ?: 0,
            )
        }

        var nextDeferred: Deferred<PrefetchedSpeechSegment?>? = prefetchNextAsync(afterBlock = 0, afterPart = -1)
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

            if (!playedAny) {
                onBeforeFirstPlay()
                playedAny = true
            }

            // 临近下一个表格块时提前在后台并行概括，同时预取下一段音频，跨块也保持无停顿衔接。
            warmupUpcomingTable(cursor.blockIndex, cursor.partIndex, cursor.blockSize)
            nextDeferred = prefetchNextAsync(cursor.blockIndex, cursor.partIndex)

            if (currentSeg.fromCache) {
                if (playAudio(currentSeg.audio)) continue
                invalidateCorruptSegment(currentSeg.usedConfig, cursor.text)
                onLoadingChanged(true)
                val repaired = try {
                    loadSegment(cursor.text, true)
                } finally {
                    onLoadingChanged(false)
                }
                ensureActive()
                check(playAudio(repaired.audio))
            } else {
                check(playAudio(currentSeg.audio))
            }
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
 * - 长文本（超过 [maxChars]）的首段压短到 [firstMaxChars]（约 120 字）以内，加快首句开播；
 *   后续段控制在 [maxChars]（200 字）以内，既配合单步预取消除段间空白，也让 Seed-TTS 2.0
 *   在长回复中的语速与停顿节奏更稳定，减少单段过长带来的后半段语速发紧；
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

internal const val FIRST_SPEECH_PART_CHARS = 120
internal const val MAX_SPEECH_PART_CHARS = 200
internal const val TABLE_WARMUP_LOOKAHEAD_PARTS = 2
