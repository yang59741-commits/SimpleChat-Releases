package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.ui.chat.SpeechBlock
import com.simplechat.app.ui.chat.fallbackTableForSpeech
import com.simplechat.app.ui.chat.planSpeechBlocks
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow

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

internal const val TABLE_WARMUP_LOOKAHEAD_PARTS = 2
