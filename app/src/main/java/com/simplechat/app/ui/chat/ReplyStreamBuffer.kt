package com.simplechat.app.ui.chat

import com.simplechat.app.net.ChatStreamProgress
import com.simplechat.app.net.ChatStreamStage
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.StreamEvent
import com.simplechat.app.system.ChatStreamPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 两种协议共用的增量缓冲、计时和用量统计。一轮一份，消息发布始终经过原回复所有者。 */
internal class ReplyStreamBuffer(
    private val reply: ConversationReply,
    private val prefix: UiMessage?,
    private val receipts: ChatTurnReceipts,
    extended: Boolean,
    private val requestTitle: Boolean,
    private val thinkingEnabled: Boolean,
    private val showThinkingOnSend: Boolean,
    private val opaqueThinking: Boolean,
    private val allowStickers: Boolean,
    private val updateReply: ((UiMessage) -> UiMessage) -> UiMessage,
    private val onPhase: (ChatStreamPhase, Int?) -> Unit,
    private val onKeyRotated: () -> Unit,
) {
    private val startedAt = System.currentTimeMillis()
    private var lastCheckpointAt = startedAt
    private var openAiStopReason: String? = null
    private var firstTokenAt: Long? = null
    private var contentChars = 0
    private var toolStart: Long? = null
    private var toolWaitMs = 0L

    private val priorThinking = prefix?.let { prior ->
        totalThinkingMillis(prior.timeline, streaming = false) ?: prior.reasoningSeconds?.times(1000)
    }
    private val priorEnd = prefix?.timeline?.filterIsInstance<ReplyBlock.Thinking>()?.lastOrNull()?.endedAt
    private val reasoningClock = ReplyReasoningClock(priorThinking, priorEnd ?: startedAt)
    val progress = ChatStreamProgress()

    private val reasonBuf = StringBuilder()
    private val contentBuf = StringBuilder()

    private val prefixLength = prefix?.content?.length ?: 0
    // A tag may span multiple SSE chunks. Filtering must always see the unmodified prefix.
    private val unfilteredOpenAi = if (!allowStickers && !extended) StringBuilder(prefix?.content.orEmpty()) else null

    /*
     * 扩展通道的块累加器。
     *
     * OpenAI 通道的回复没有"结构"（只有正文 + 思考两股流），所以这里为 null，
     * 走原来的 StringBuilder 路径。两条通道只在**收事件**时分叉，
     * 落盘、节流、性能统计全部共用，避免为了一个功能复制一整套流式调度。
     */
    private val accumulator = if (extended) ReplyAccumulator() else null

    init {
        if (accumulator != null && prefix != null) accumulator.seed(prefix.replyContentBlocks())
    }

    private var timeline: List<ReplyBlock> = prefix?.timeline.orEmpty()

    private val openAiSearchTimeline = OpenAiSearchTimeline(prefix)
    private val seenAnthropicSearchUrls = prefix?.timeline.orEmpty()
        .filterIsInstance<ReplyBlock.SearchResult>()
        .flatMap { it.results }
        .mapTo(mutableSetOf()) { it.url }

    private var dirty = false

    var requestStarted = false
        private set
    var failure: String? = null
    var failureCode: Int? = null
        private set
    var serverTitle: String? = null
        private set

    /*
     * 校准：发送当时的**原始**估算，对上首轮合并完整的 `RequestCacheUsage.promptTokens`。
     *
     * 交由 [TurnCalibrationSampler] 控制状态机：避免 Anthropic `message_start` 缺 `cache_read`
     * 导致提前校准、避免多轮工具续传污染、允许空网络重试并在旧 mock 流结束后兜底。
     * 续写（有 prefix）或包含加密签名 `web_fetch_tool_result` 时跳过采样。
     */
    private val requestUsages = mutableListOf<StreamEvent.RequestCacheUsage>()
    val calibrationSampler = TurnCalibrationSampler(enabled = prefix == null)
    var calibrationAllowed = prefix == null
    private var fallbackPromptTokens = 0
    private var totalCompletionTokens = 0

    fun markRequestStarted() {
        requestStarted = true
    }

    fun markReceiptsChanged() {
        dirty = true
    }

    private fun noteUsage(event: StreamEvent.Usage) {
        if (event.promptTokens > 0) fallbackPromptTokens += event.promptTokens
        if (event.completionTokens > 0) totalCompletionTokens += event.completionTokens
        calibrationSampler.onUsage(event)
    }

    fun consume(event: StreamEvent) {
        when (event) {
            is StreamEvent.Usage -> noteUsage(event)
            is StreamEvent.RequestCacheUsage -> {
                requestUsages.add(event)
                calibrationSampler.onRequestCacheUsage(event)
            }
            StreamEvent.Done -> Unit
            StreamEvent.KeyRotated -> onKeyRotated()
            is StreamEvent.Error -> {
                failure = progress.failureText(event.message, event.code)
                failureCode = event.code
            }
            else -> if (accumulator != null) consumeBlocks(event, accumulator) else consumeDeltas(event)
        }
    }

    private fun consumeBlocks(event: StreamEvent, accumulator: ReplyAccumulator) {
        when (event) {
            is StreamEvent.BlockStart -> {
                if (event.block is ReplyBlock.Text && event.block.text.isNotEmpty()) noteBody(event.block.text)
                if (event.block is ReplyBlock.Thinking) {
                    if (event.block.thinking.isNotBlank()) reasoningClock.pause(System.currentTimeMillis())
                    noteThinking()
                }
                if (event.block is ReplyBlock.ToolUse) {
                    reasoningClock.pause(System.currentTimeMillis())
                    onPhase(ChatStreamPhase.SEARCHING, null)
                }
                if (event.block is ReplyBlock.SearchResult) {
                    event.block.results.forEach { seenAnthropicSearchUrls += it.url }
                    onPhase(ChatStreamPhase.SEARCHING, seenAnthropicSearchUrls.size)
                }
                accumulator.consume(event, System.currentTimeMillis())
                if (event.block is ReplyBlock.ToolUse ||
                    event.block is ReplyBlock.SearchResult ||
                    event.block is ReplyBlock.FetchResult
                ) {
                    calibrationSampler.onToolActivity()
                    publishReply()
                    dirty = false
                } else {
                    dirty = true
                }
            }

            is StreamEvent.TextDelta -> {
                calibrationSampler.onStreamContent()
                if (event.text.isNotEmpty()) {
                    noteBody(event.text)
                    contentChars += event.text.length
                }
                accumulator.consume(event, System.currentTimeMillis())
                markStreamDirty(hasVisibleDelta = event.text.isNotEmpty())
            }

            is StreamEvent.ThinkingDelta -> {
                calibrationSampler.onStreamContent()
                if (event.text.isNotBlank()) reasoningClock.pause(System.currentTimeMillis())
                accumulator.consume(event, System.currentTimeMillis())
                markStreamDirty(hasVisibleDelta = event.text.isNotEmpty())
            }

            is StreamEvent.Title -> if (requestTitle) serverTitle = event.text

            is StreamEvent.CitationDelta, is StreamEvent.SignatureDelta,
            is StreamEvent.BlockStop, is StreamEvent.Stopped -> {
                if (event is StreamEvent.Stopped) calibrationSampler.onStreamContent()
                accumulator.consume(event, System.currentTimeMillis())
                dirty = true
            }

            else -> Unit
        }
    }

    private fun consumeDeltas(event: StreamEvent) {
        when (event) {
            is StreamEvent.Reasoning -> {
                calibrationSampler.onStreamContent()
                // 部分网关忽略关闭思考的开关，此时不展示或保存仍然发来的推理内容。
                if (!thinkingEnabled) return
                if (reasoningClock.start(System.currentTimeMillis())) noteThinking()
                reasonBuf.append(event.text)
                markStreamDirty(hasVisibleDelta = event.text.isNotEmpty())
            }

            is StreamEvent.Content -> {
                calibrationSampler.onStreamContent()
                noteBody(event.text)
                contentBuf.append(event.text)
                openAiSearchTimeline.appendContent(event.text)
                contentChars += event.text.length
                markStreamDirty(hasVisibleDelta = event.text.isNotEmpty())
            }

            is StreamEvent.Stopped -> {
                calibrationSampler.onStreamContent()
                openAiStopReason = event.reason
            }
            is StreamEvent.HistoryStatus -> {
                if (event.stage != "done") {
                    calibrationSampler.onToolActivity()
                    onPhase(ChatStreamPhase.HISTORY_LOOKUP, null)
                }
                updateReply {
                    it.copy(historyLookupStatus = event.stage.takeUnless { stage -> stage == "done" })
                }
                noteToolWait(event.stage != "done")
            }

            is StreamEvent.BlockStart -> {
                if (event.block is ReplyBlock.ToolUse || event.block is ReplyBlock.SearchResult) {
                    calibrationSampler.onToolActivity()
                    if (event.block is ReplyBlock.ToolUse && event.block.action == "search") {
                        reasoningClock.pause(System.currentTimeMillis())
                    }
                    val sourceCount = openAiSearchTimeline.recordSearchBlock(event.block)
                    onPhase(ChatStreamPhase.SEARCHING, sourceCount)
                    publishReply()
                    dirty = false
                }
            }

            // 其余块级事件属于 Anthropic 通道。
            else -> Unit
        }
    }

    private fun withSearchTimeline(message: UiMessage, streaming: Boolean): UiMessage {
        if (!openAiSearchTimeline.hasSearchBlocks && receipts.isEmpty) return message
        val blocks = openAiSearchTimeline.buildBlocks(
            reasoning = message.reasoning,
            startedAt = reasoningClock.startedAt,
            endedAt = reasoningClock.endedAt,
            allowStickers = allowStickers,
            streaming = streaming,
            prefixLength = prefixLength,
        )
        timeline = receipts.withReferences(blocks)
        return message.copy(timeline = timeline)
    }

    private fun publishReply(streaming: Boolean = true): UiMessage {
        if (accumulator != null) {
            val raw = accumulator.answer
            val blocks = accumulator.blocks
            val answer: String
            if (!allowStickers && AlieStickers.mayContainSticker(raw, streaming)) {
                val texts = blocks.filterIsInstance<ReplyBlock.Text>().map { it.text }
                val filtered = AlieStickers.withoutStickersInBlocks(texts, streaming, prefixLength)
                var index = 0
                timeline = receipts.withReferences(blocks.map { if (it is ReplyBlock.Text) it.copy(text = filtered[index++]) else it })
                answer = filtered.joinToString("")
            } else {
                timeline = receipts.withReferences(blocks)
                answer = raw
            }
            val now = System.currentTimeMillis()
            val hasVisibleThinking = blocks.any { it is ReplyBlock.Thinking && it.thinking.isNotBlank() }
            val activeBlock = streaming && blocks.any {
                it is ReplyBlock.Thinking && it.endedAt == null && (it.thinking.isNotBlank() || opaqueThinking)
            }
            val activeStart = when {
                activeBlock -> accumulator.thinkingMillis(now)?.let { now - it }
                streaming && showThinkingOnSend && !hasVisibleThinking && answer.isBlank() -> reasoningClock.activeStart
                else -> null
            }
            val opaqueSettledSeconds = if (!hasVisibleThinking && activeStart == null && opaqueThinking && answer.isNotBlank()) {
                (accumulator.thinkingMillis(now) ?: reasoningClock.duration(now))?.let(::thinkingSeconds)
            } else null
            return updateReply {
                it.copy(
                    content = answer,
                    reasoningDone = activeStart == null,
                    reasoningTimerStartedAt = activeStart,
                    reasoning = accumulator.thinking.ifEmpty { null },
                    reasoningSeconds = opaqueSettledSeconds ?: it.reasoningSeconds,
                    timeline = timeline,
                )
            }
        }

        val reasonDelta = reasonBuf.toString()
        val contentDelta = contentBuf.toString()
        reasonBuf.clear()
        contentBuf.clear()
        unfilteredOpenAi?.append(contentDelta)
        return updateReply { current ->
            val activeStart = if (streaming) reasoningClock.activeStart else null
            val settledMs = if (activeStart == null) reasoningClock.endedAt?.let(reasoningClock::duration) else null
            val hasRealReason = reasonDelta.isNotEmpty() || !current.reasoning.isNullOrBlank()
            val updated = current.copy(
                reasoning = if (reasonDelta.isEmpty()) current.reasoning else current.reasoning.orEmpty() + reasonDelta,
                content = when {
                    contentDelta.isEmpty() && (streaming || unfilteredOpenAi == null) -> current.content
                    unfilteredOpenAi == null -> current.content + contentDelta
                    else -> AlieStickers.withoutStickers(unfilteredOpenAi.toString(), streaming, prefixLength)
                },
                reasoningTimerStartedAt = activeStart,
                reasoningDone = activeStart == null && (settledMs != null || firstTokenAt != null || current.reasoningDone || !streaming),
                reasoningSeconds = if (hasRealReason || (opaqueThinking && firstTokenAt != null)) {
                    settledMs?.let(::thinkingSeconds) ?: current.reasoningSeconds
                } else {
                    current.reasoningSeconds
                },
            )
            withSearchTimeline(updated, streaming)
        }
    }

    private fun noteBody(text: String) {
        if (showThinkingOnSend && firstTokenAt == null && text.isBlank()) return
        val now = System.currentTimeMillis()
        if (firstTokenAt == null) firstTokenAt = now
        reasoningClock.pause(now)
        onPhase(ChatStreamPhase.RESPONDING, null)
    }

    private fun noteThinking() {
        onPhase(ChatStreamPhase.THINKING, null)
    }

    private fun startPendingThinking(now: Long) {
        if (!showThinkingOnSend || firstTokenAt != null || !reasoningClock.start(now)) return
        updateReply { it.copy(reasoningTimerStartedAt = reasoningClock.activeStart, reasoningDone = false) }
        noteThinking()
    }

    fun noteToolWait(toolActive: Boolean) {
        val stamp = System.currentTimeMillis()
        if (toolActive) {
            if (toolStart == null) toolStart = stamp
            reasoningClock.pause(stamp)
            return
        }
        val start = toolStart ?: return
        toolStart = null
        val firstToken = firstTokenAt
        if (firstToken != null) {
            toolWaitMs += (stamp - maxOf(start, firstToken)).coerceAtLeast(0L)
        } else if (showThinkingOnSend && reasonBuf.isEmpty() &&
            reply.message.reasoning.isNullOrBlank() && accumulator?.thinking.isNullOrBlank()
        ) {
            startPendingThinking(stamp)
        }
    }

    private var firstDeltaPublished = false
    private fun markStreamDirty(hasVisibleDelta: Boolean = false) {
        if (hasVisibleDelta && !firstDeltaPublished && !reply.stopped && (prefix == null || requestStarted)) {
            firstDeltaPublished = true
            publishReply()
            dirty = false
        } else {
            dirty = true
        }
    }

    /** 与 collect 共用主线程。每轮独立节流，首个有效增量在 markStreamDirty 立即发布。 */
    fun startFlushing(
        scope: CoroutineScope,
        checkpoint: suspend (UiMessage, List<ReplyBlock>) -> Unit,
    ): Job {
        startPendingThinking(startedAt)
        return scope.launch {
            var publishedStage: ChatStreamStage? = null
            while (isActive && !reply.stopped) {
                delay(STREAM_THROTTLE_MS)
                val stage = progress.stage
                if (stage != publishedStage && !reply.stopped) {
                    updateReply { it.copy(streamStage = stage) }
                    publishedStage = stage
                }
                if (!dirty || reply.stopped || (prefix != null && !requestStarted)) continue

                val published = publishReply()
                dirty = false

                // §4.4：流中每约 1.5s 落一次盘，崩溃不丢内容
                val now = System.currentTimeMillis()
                if (now - lastCheckpointAt >= CHECKPOINT_INTERVAL_MS) {
                    lastCheckpointAt = now
                    val blocks = timeline
                    withContext(NonCancellable) { checkpoint(published, blocks) }
                }
            }
        }
    }

    fun finish(now: Long): UiMessage {
        accumulator?.settle(now)
        reasoningClock.pause(now)
        return publishReply(streaming = false)
    }

    fun timing(finalReply: UiMessage, status: MessageStatus, finishedAt: Long): ReplyTiming {
        val firstTokenAt = firstTokenAt
        val toolStart = toolStart
        val wait = if (toolStart != null && firstTokenAt != null) {
            toolWaitMs + (finishedAt - maxOf(toolStart, firstTokenAt)).coerceAtLeast(0L)
        } else toolWaitMs
        val seconds = (finishedAt - (firstTokenAt ?: startedAt) - wait).coerceAtLeast(1) / 1000f
        // 粗估：中文约 1 token ≈ 1.6 字符，仅用于性能仪表展示
        val tps = if (contentChars > 0 && finishedAt > (firstTokenAt ?: startedAt))
            (totalCompletionTokens.takeIf { it > 0 }?.toFloat() ?: (contentChars / 1.6f)) / seconds else null
        val hasRealReasoning = !finalReply.reasoning.isNullOrBlank() ||
            timeline.any { it is ReplyBlock.Thinking && it.thinking.isNotBlank() }
        val keepOpaqueThinking = opaqueThinking && !hasRealReasoning &&
            (finalReply.content.isNotBlank() || status == MessageStatus.DONE)
        val thinkingMs = accumulator?.thinkingMillis(finishedAt)?.takeIf { hasRealReasoning || keepOpaqueThinking }
            ?: if (hasRealReasoning || keepOpaqueThinking) reasoningClock.duration(finishedAt) else null

        val stopReason = accumulator?.stopReason ?: openAiStopReason
        return ReplyTiming(firstTokenAt?.minus(startedAt), tps, thinkingMs, stopReason)
    }

    fun finalTimeline(content: String) = receipts.withReferences(timeline, citedOnlyFromText = content)

    fun cacheUsage() = requestUsages.turnCacheUsage()

    fun usage(): ReplyUsage {
        val recordedPromptTokens = requestUsages.mapNotNull { it.promptTokens }.sum()
            .takeIf { it > 0 } ?: fallbackPromptTokens.takeIf { it > 0 }
        val recordedCompletionTokens = totalCompletionTokens.takeIf { it > 0 }
        val recordedCacheRead = requestUsages.mapNotNull { it.cacheHitTokens }.sum()
        val recordedCacheWrite = requestUsages.mapNotNull { it.cacheWriteTokens }.sum()
        return ReplyUsage(
            recordedPromptTokens, recordedCompletionTokens, recordedCacheRead, recordedCacheWrite,
            requestUsages.filter { it.cacheHitTokens != null || it.cacheWriteTokens != null }
                .mapNotNull { it.promptTokens }.takeIf { it.isNotEmpty() }?.sum(),
        )
    }
}

internal data class ReplyTiming(
    val ttftMs: Long?,
    val tps: Float?,
    val thinkingMs: Long?,
    val stopReason: String?,
)

internal data class ReplyUsage(
    val promptTokens: Int?,
    val completionTokens: Int?,
    val cacheReadTokens: Int,
    val cacheWriteTokens: Int,
    val cacheMeasuredInputTokens: Int?,
)

/**
 * 流式增量的提交间隔（毫秒）：对齐渲染层 32ms 节拍（首字/首个思考块由 `markStreamDirty`
 * 立即提交零额外延迟，后续增量 32ms 批量合并），减少一半无效 `SnapshotStateList` 写入与重组。
 */
private const val STREAM_THROTTLE_MS = 32L

private const val CHECKPOINT_INTERVAL_MS = 1_500L

/**
 * 思考耗时 → 展示用秒数。
 *
 * 四舍五入，再兜底到 1：直接截断会把 0.9 秒的思考显示成「0 秒」，
 * 看着像计时坏了。
 *
 * `internal` 是为了能单测 —— 取整边界是最容易写错、又最不容易被发现的地方。
 */
internal fun thinkingSeconds(ms: Long): Long = ((ms + 500) / 1000).coerceAtLeast(1)
