package com.simplechat.app.ui.chat

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.math.roundToInt

// ───────────────────────── 搜索动画状态机与纯函数助手 ─────────────────────────

internal const val MaxSearchSlips = 4
internal const val MaxSiteDots = 5
internal const val MaxToolChips = 5
internal const val SlipFirstRevealDelayMs = 30L
internal const val SlipRevealStaggerMs = 85L
internal const val SlipEnterAnimMs = 240
internal const val SearchHoldBeforeGatherMs = 240L
internal const val CounterStepAnimMs = 120
internal const val GatherAnimMs = 220
internal const val GatherStaggerMs = 20L

internal enum class SearchAnimPhase {
    SEARCHING,
    REVEALING,
    GATHERING,
    SUMMARY,
}

internal data class SearchAnimInput(
    val status: ToolStatus,
    val totalSources: Int,
    val slipCount: Int,
    val streaming: Boolean,
    val hasAnswer: Boolean,
)

/**
 * 触发阶段迁移的最小状态键：刻意不含 `hasAnswer` 与 `slipCount`，
 * 避免正文开始吐字或短回复提前收口打断正在播放的纸条揭晓/收拢，也避免局部结果到达取消 `SEARCHING`；
 * 保留 `hasUnplayedBatch` 以支持首轮收拢后、同帧到达的后续搜索轮次自动补播。
 */
internal data class SearchPhaseTrigger(
    val status: ToolStatus,
    val hasSlips: Boolean,
    val hasUnplayedBatch: Boolean = true,
)

internal fun searchPhaseTrigger(
    input: SearchAnimInput,
    hasUnplayedBatch: Boolean = true,
): SearchPhaseTrigger {
    val effectiveStatus = if (input.status == ToolStatus.WIP && !input.streaming) {
        ToolStatus.FAILED
    } else {
        input.status
    }
    return SearchPhaseTrigger(
        status = effectiveStatus,
        hasSlips = effectiveStatus != ToolStatus.WIP && input.slipCount > 0,
        hasUnplayedBatch = effectiveStatus != ToolStatus.WIP && hasUnplayedBatch,
    )
}

internal fun resolvedSiteLabel(source: SourceRef): String =
    source.siteName.trim()
        .ifBlank { siteNameOf(source.url) }
        .ifBlank { source.url.substringAfter("://").substringBefore('/').removePrefix("www.") }

internal fun siteDedupKey(source: SourceRef): String =
    resolvedSiteLabel(source).ifBlank { source.url }.lowercase(Locale.ROOT)

/** 按站点去重并截断到 [maxSlips]（默认 4），避免同域名多页重复刷出纸条或随 N 线性拉长动画。 */
internal fun distinctSearchSlips(
    sources: List<SourceRef>,
    maxSlips: Int = MaxSearchSlips,
): List<SourceRef> {
    if (sources.isEmpty() || maxSlips <= 0) return emptyList()
    val seen = HashSet<String>(maxSlips * 2)
    val out = ArrayList<SourceRef>(min(sources.size, maxSlips))
    for (source in sources) {
        if (seen.add(siteDedupKey(source))) {
            out += source
            if (out.size >= maxSlips) break
        }
    }
    return out
}

/**
 * 选出本轮要展示的纸条：
 * 1. 先筛出本轮新增 URL（不在 [previousRoundUrls] 中）；
 * 2. 若提供了上一轮已展示的站点集合 [previousRoundSiteKeys]，**严格优先全新站点**，
 *    仅在 [includeOldSiteBackfill] 为 true（如本轮已 `DONE`）时才用旧站点的新页面补足剩余名额；
 *    这样在多轮 `WIP` 增量返回或单批返回中，旧站点新页绝不会挤掉首次出现的新站点；
 * 3. 若本轮无任何新页面，仅在 [fallbackToAll] 为 true 时退回全量去重，避免空白。
 */
internal fun selectRoundSearchSlips(
    sources: List<SourceRef>,
    previousRoundUrls: Set<String>,
    previousRoundSiteKeys: Set<String> = emptySet(),
    maxSlips: Int = MaxSearchSlips,
    includeOldSiteBackfill: Boolean = true,
    fallbackToAll: Boolean = true,
): List<SourceRef> {
    if (sources.isEmpty() || maxSlips <= 0) return emptyList()
    if (previousRoundUrls.isEmpty() && previousRoundSiteKeys.isEmpty()) {
        return distinctSearchSlips(sources, maxSlips)
    }
    val fresh = sources.filter { it.url !in previousRoundUrls }
    if (fresh.isEmpty()) {
        return if (fallbackToAll) distinctSearchSlips(sources, maxSlips) else emptyList()
    }
    if (previousRoundSiteKeys.isEmpty()) {
        return distinctSearchSlips(fresh, maxSlips)
    }
    val brandNewSites = ArrayList<SourceRef>(fresh.size)
    val oldSiteNewPages = ArrayList<SourceRef>(fresh.size)
    for (source in fresh) {
        if (siteDedupKey(source) !in previousRoundSiteKeys) {
            brandNewSites += source
        } else {
            oldSiteNewPages += source
        }
    }
    val candidates = if (includeOldSiteBackfill) {
        brandNewSites + oldSiteNewPages
    } else {
        brandNewSites
    }
    if (candidates.isNotEmpty()) return distinctSearchSlips(candidates, maxSlips)
    return if (fallbackToAll) distinctSearchSlips(sources, maxSlips) else emptyList()
}

/** 摘要行里的站点圆点同样按站点去重。 */
internal fun distinctSiteDots(
    sources: List<SourceRef>,
    maxDots: Int = MaxSiteDots,
): List<SourceRef> = distinctSearchSlips(sources, maxDots)

/** 单张纸条的出场间隔（毫秒）：首张更快出现，随后紧凑错落，总时长严格有界（≤ 285ms）。 */
internal fun slipRevealDelayMs(revealedSoFar: Int): Long =
    if (revealedSoFar <= 0) SlipFirstRevealDelayMs else SlipRevealStaggerMs

/** 展示 [slipCount] 张纸条的完整揭晓总时长（毫秒），与原始结果总数 N 解耦。 */
internal fun totalRevealDurationMs(slipCount: Int): Long {
    val count = slipCount.coerceIn(0, MaxSearchSlips)
    if (count == 0) return 0L
    var sum = 0L
    for (i in 0 until count) {
        sum += slipRevealDelayMs(i)
    }
    return sum
}

/** 收拢阶段总时长（毫秒）：含最后一张纸条的错峰起跑与动画本体。 */
internal fun gatherPhaseDurationMs(slipCount: Int): Long {
    val count = slipCount.coerceIn(0, MaxSearchSlips)
    if (count == 0) return 0L
    return GatherAnimMs.toLong() + GatherStaggerMs * (count - 1)
}

/**
 * 将「已找到 N 个网页」的显示数字与已揭晓纸条数严格同步：
 * 0 张纸条时为 0；全部纸条揭晓后等于 [totalSources]；多轮时从 [baseCount] 单调推进到 [totalSources]。
 */
internal fun syncedFoundCount(
    revealedSlips: Int,
    slipCount: Int,
    totalSources: Int,
    baseCount: Int = 0,
): Int {
    if (totalSources <= 0 || revealedSlips <= 0) return 0
    if (slipCount <= 0 || revealedSlips >= slipCount) return totalSources
    val floor = baseCount.coerceIn(0, totalSources)
    val delta = (totalSources - floor).coerceAtLeast(0)
    if (delta == 0) return totalSources
    val scaled = floor + ((delta.toFloat() * revealedSlips) / slipCount).roundToInt()
    val minExpected = (floor + revealedSlips).coerceAtMost(totalSources)
    return scaled.coerceIn(minExpected, totalSources)
}

/**
 * 计算纸条在收拢进度 [gatherProgress]（0..1）时的平移量：
 * 始终朝容器左上角 `(0, 0)` 收拢，换行后的第 2/3 行垂直/斜向回收到位，绝不飞出气泡左边界。
 */
internal fun slipGatherOffset(
    posX: Float,
    posY: Float,
    gatherProgress: Float,
): Pair<Float, Float> {
    val g = gatherProgress.coerceIn(0f, 1f)
    return (-posX * g) to (-posY * g)
}

/** 记录已播完的搜索轮次（工具调用 ID、URL、站点键），供滚回不重播与跨轮增量去重共用。 */
internal data class SearchPlayedRecord(
    val callIds: Set<String> = emptySet(),
    val urls: Set<String> = emptySet(),
    val siteKeys: Set<String> = emptySet(),
) {
    val isEmpty: Boolean get() = callIds.isEmpty() && urls.isEmpty() && siteKeys.isEmpty()

    fun merge(other: SearchPlayedRecord): SearchPlayedRecord = SearchPlayedRecord(
        callIds = callIds + other.callIds,
        urls = urls + other.urls,
        siteKeys = siteKeys + other.siteKeys,
    )

    fun withCompleted(step: TimelineStep.Search): SearchPlayedRecord = SearchPlayedRecord(
        callIds = callIds + step.callIds,
        urls = urls + step.sources.map { it.url },
        siteKeys = siteKeys + step.sources.map(::siteDedupKey),
    )

    fun sourcesForRound(step: TimelineStep.Search): List<SourceRef> {
        if (step.sourcesByCall.isEmpty()) return step.sources.filter { it.url !in urls }
        val eligibleUrls = buildSet {
            for ((id, sources) in step.sourcesByCall) {
                val newCall = id.isNotBlank() && id !in callIds
                for (source in sources) {
                    if (newCall || source.url !in urls) add(source.url)
                }
            }
        }
        // Keep the registry's citation order even when parallel calls completed out of order.
        return step.sources.filter { it.url in eligibleUrls }
    }
}

/** 列表级已播搜索记录：跨越 LazyColumn 滚出/滚回销毁重建，防止已播步骤在滚回时重播。 */
internal class SearchPlaybackMemory {
    private val records = mutableMapOf<String, SearchPlayedRecord>()

    fun get(scopeKey: String): SearchPlayedRecord = records[scopeKey] ?: SearchPlayedRecord()

    fun record(scopeKey: String, value: SearchPlayedRecord) {
        if (!value.isEmpty) records[scopeKey] = value
    }

    fun clear() {
        records.clear()
    }
}

internal val LocalSearchPlaybackMemory = compositionLocalOf<SearchPlaybackMemory?> { null }
internal val LocalSearchPlaybackScope = compositionLocalOf { "" }
internal val LocalSearchSlipObserver = compositionLocalOf<((String, SourceRef) -> Unit)?> { null }

/**
 * 首次挂载时的初始阶段判定：
 * - 历史消息或关闭系统动画时直接显示摘要；
 * - 实时流中首次挂载即 `DONE` 且有未播过的来源批次（即使首段正文同帧到达）：进入 `REVEALING` 逐张弹出；
 * - 滚回已播步骤（`hasUnplayedBatch == false`）：直接 `SUMMARY`，不重播。
 */
internal fun initialSearchAnimPhase(
    input: SearchAnimInput,
    playable: Boolean,
    hasUnplayedBatch: Boolean = true,
    replyWasStreaming: Boolean = input.streaming,
): SearchAnimPhase {
    if (!playable || !replyWasStreaming) return SearchAnimPhase.SUMMARY
    return when (input.status) {
        ToolStatus.WIP -> if (input.streaming) SearchAnimPhase.SEARCHING else SearchAnimPhase.SUMMARY
        ToolStatus.FAILED -> SearchAnimPhase.SUMMARY
        ToolStatus.DONE -> if (input.totalSources > 0 && input.slipCount > 0 && hasUnplayedBatch) {
            SearchAnimPhase.REVEALING
        } else {
            SearchAnimPhase.SUMMARY
        }
    }
}

/**
 * 纯状态迁移判定：输入变化时下一步应落到哪个阶段（供单测与状态机共用）。
 * - 实时流中新一轮搜索回到 [ToolStatus.WIP] 时干净复位到 `SEARCHING`；
 * - 已经见过“正在搜索”（`SEARCHING`）或在播（`REVEALING` / `GATHERING`）的实时搜索，
 *   即使成功结果与回复结束（`streaming = false`）同帧到达，也继续播完；
 * - 首轮收拢进入 `SUMMARY` 后，若同帧直接到达新工具调用/新来源批次（`hasUnplayedBatch = true`），
 *   自动重新进入 `REVEALING` 弹出本轮新纸条；
 * - `FAILED` 或 `0` 结果立刻定格 `SUMMARY`。
 */
internal fun nextPhaseOnTrigger(
    currentPhase: SearchAnimPhase,
    input: SearchAnimInput,
    playable: Boolean,
    hasUnplayedBatch: Boolean = currentPhase != SearchAnimPhase.SUMMARY,
): SearchAnimPhase {
    if (!playable) return SearchAnimPhase.SUMMARY
    if (!input.streaming) {
        return when (currentPhase) {
            SearchAnimPhase.SEARCHING,
            SearchAnimPhase.REVEALING,
            -> if (input.status == ToolStatus.DONE && input.totalSources > 0 && input.slipCount > 0) {
                SearchAnimPhase.REVEALING
            } else {
                SearchAnimPhase.SUMMARY
            }
            SearchAnimPhase.GATHERING -> if (input.status == ToolStatus.DONE && input.totalSources > 0 && input.slipCount > 0) {
                SearchAnimPhase.GATHERING
            } else {
                SearchAnimPhase.SUMMARY
            }
            SearchAnimPhase.SUMMARY -> if (input.status == ToolStatus.DONE && input.totalSources > 0 && input.slipCount > 0 && hasUnplayedBatch) {
                SearchAnimPhase.REVEALING
            } else {
                SearchAnimPhase.SUMMARY
            }
        }
    }
    return when (input.status) {
        ToolStatus.WIP -> SearchAnimPhase.SEARCHING
        ToolStatus.FAILED -> SearchAnimPhase.SUMMARY
        ToolStatus.DONE -> when {
            input.totalSources == 0 || input.slipCount == 0 -> SearchAnimPhase.SUMMARY
            currentPhase == SearchAnimPhase.SUMMARY -> if (hasUnplayedBatch) SearchAnimPhase.REVEALING else SearchAnimPhase.SUMMARY
            currentPhase == SearchAnimPhase.GATHERING -> SearchAnimPhase.GATHERING
            else -> SearchAnimPhase.REVEALING
        }
    }
}

/** 驱动 [SearchStep] 与可控回放测试共用的一帧输入。 */
internal data class SearchPlaybackFrame(
    val step: TimelineStep.Search,
    val streaming: Boolean,
    val hasAnswer: Boolean,
    val motion: Boolean = true,
    val replyWasStreaming: Boolean = streaming,
)

/**
 * 生产 UI 与可控回放回归测试共用的搜索纸条状态机控制器。
 * 通过 `MutableStateFlow` 驱动协程迁移，同时把渲染态写入 Compose `mutableStateOf`，
 * 既可在真实 Compose 中无缝驱动重组，也能在纯 JVM 单测里注入虚拟时钟逐帧回放并记录实际弹出的站点顺序。
 */
internal class SearchStepPlayback(
    initialFrame: SearchPlaybackFrame,
    initialPlayed: SearchPlayedRecord = SearchPlayedRecord(),
    private val onPersistPlayed: (SearchPlayedRecord) -> Unit = {},
    private val onSlipRevealed: ((SourceRef) -> Unit)? = null,
) {
    private var everStreamed = initialFrame.replyWasStreaming || initialFrame.streaming
    private var latestFrame = initialFrame
    private val frameFlow = MutableStateFlow(frameForPlayback(initialFrame, initialPlayed))
    val activeFrame: StateFlow<SearchPlaybackFrame> get() = frameFlow

    private val playedFlow = MutableStateFlow(initialPlayed)

    var played: SearchPlayedRecord by mutableStateOf(initialPlayed)
        private set
    var roundGeneration: Int by mutableIntStateOf(0)
        private set
    var phase: SearchAnimPhase by mutableStateOf(initialPhase(frameFlow.value, initialPlayed))
        private set
    var revealedSlips: Int by mutableIntStateOf(0)
        private set

    fun onFrame(frame: SearchPlaybackFrame) {
        if (frame == latestFrame) return
        everStreamed = everStreamed || frame.replyWasStreaming || frame.streaming
        latestFrame = frame
        val active = frameForPlayback(frame, played)
        if (phase == SearchAnimPhase.SUMMARY) {
            phase = initialPhase(active, played)
            if (phase != SearchAnimPhase.SUMMARY) roundGeneration++
        }
        frameFlow.value = active
    }

    private fun frameForPlayback(frame: SearchPlaybackFrame, completed: SearchPlayedRecord): SearchPlaybackFrame {
        if (!everStreamed || !frame.motion) return frame
        // Select the earliest unplayed round from tool-event order, even when
        // Compose has coalesced the end of one call and the start of another.
        val round = frame.step.previousRounds.firstOrNull { prior ->
            prior.sourcesByCall.any { (id, pages) ->
                if (id.isBlank()) pages.any { it.url !in completed.urls }
                else id !in completed.callIds && pages.isNotEmpty()
            }
        } ?: return frame
        return frame.copy(step = round)
    }

    fun slipsFor(
        step: TimelineStep.Search,
        baseline: SearchPlayedRecord = played,
    ): List<SourceRef> = selectRoundSearchSlips(
        sources = baseline.sourcesForRound(step),
        previousRoundUrls = baseline.urls,
        previousRoundSiteKeys = baseline.siteKeys,
        includeOldSiteBackfill = step.status != ToolStatus.WIP,
        fallbackToAll = step.status != ToolStatus.WIP,
    )

    private fun currentSlips(): List<SourceRef> = slipsFor(frameFlow.value.step)

    fun visibleSlips(): List<SourceRef> =
        if (phase == SearchAnimPhase.SUMMARY) emptyList() else currentSlips().take(revealedSlips)

    fun targetFoundCount(step: TimelineStep.Search = frameFlow.value.step): Int {
        val count = slipsFor(step).size
        return syncedFoundCount(revealedSlips, count, step.sources.size, played.urls.size)
    }

    fun markDisposedIfSettling() {
        if (phase == SearchAnimPhase.GATHERING) {
            commitPlayed(played.withCompleted(frameFlow.value.step))
        }
    }

    private fun animInputOf(frame: SearchPlaybackFrame, baseline: SearchPlayedRecord) = SearchAnimInput(
        status = frame.step.status,
        totalSources = frame.step.sources.size,
        slipCount = slipsFor(frame.step, baseline).size,
        streaming = frame.streaming,
        hasAnswer = frame.hasAnswer,
    )

    private fun initialPhase(frame: SearchPlaybackFrame, baseline: SearchPlayedRecord) = initialSearchAnimPhase(
        input = animInputOf(frame, baseline),
        playable = frame.motion,
        replyWasStreaming = everStreamed,
    )

    private fun commitPlayed(value: SearchPlayedRecord) {
        if (value == played) return
        played = value
        playedFlow.value = value
        onPersistPlayed(value)
    }

    private fun finishRound(completed: TimelineStep.Search) {
        val settled = played.withCompleted(completed)
        val upcoming = frameForPlayback(latestFrame, settled)
        revealedSlips = 0
        phase = initialPhase(upcoming, settled)
        if (phase != SearchAnimPhase.SUMMARY) roundGeneration++
        commitPlayed(settled)
        frameFlow.value = upcoming
    }

    private data class PlaybackTrigger(
        val playable: Boolean,
        val phaseTrigger: SearchPhaseTrigger,
        val played: SearchPlayedRecord,
    )

    suspend fun run(delayMs: suspend (Long) -> Unit = { delay(it) }) {
        combine(frameFlow, playedFlow) { frame, baseline ->
            val input = animInputOf(frame, baseline)
            PlaybackTrigger(
                playable = everStreamed && frame.motion,
                phaseTrigger = searchPhaseTrigger(input, hasUnplayedBatch = input.slipCount > 0),
                played = baseline,
            )
        }.distinctUntilChanged().collectLatest { trigger ->
            val frame = frameFlow.value
            if (!trigger.playable) {
                revealedSlips = 0
                phase = SearchAnimPhase.SUMMARY
                if (!frame.motion && frame.step.status != ToolStatus.WIP) {
                    commitPlayed(played.withCompleted(frame.step))
                }
                return@collectLatest
            }

            val input = animInputOf(frame, played)
            val next = nextPhaseOnTrigger(phase, input, playable = true, hasUnplayedBatch = input.slipCount > 0)
            if (next == SearchAnimPhase.SUMMARY) {
                finishRound(frame.step)
                return@collectLatest
            }

            if (phase == SearchAnimPhase.SUMMARY) roundGeneration++
            phase = next
            if (next == SearchAnimPhase.SEARCHING || next == SearchAnimPhase.REVEALING) {
                revealSlips(searching = next == SearchAnimPhase.SEARCHING, delayMs = delayMs)
            }
            val completed = frameFlow.value.step
            val count = revealedSlips
            phase = SearchAnimPhase.GATHERING
            delayMs(gatherPhaseDurationMs(count))
            finishRound(if (count == MaxSearchSlips) frameFlow.value.step else completed)
        }
    }

    private suspend fun revealSlips(searching: Boolean, delayMs: suspend (Long) -> Unit) {
        while (true) {
            val count = currentSlips().size
            if (revealedSlips > count) revealedSlips = count
            val index = revealedSlips
            if (index < count) {
                delayMs(slipRevealDelayMs(index))
                currentSlips().getOrNull(index)?.let { source ->
                    revealedSlips = index + 1
                    onSlipRevealed?.invoke(source)
                }
            } else if (searching) {
                frameFlow.first { slipsFor(it.step).size != count }
            } else if (index == MaxSearchSlips) {
                delayMs(SearchHoldBeforeGatherMs)
                return
            } else if (!awaitGrowthOrHold(SearchHoldBeforeGatherMs, index, delayMs)) {
                return
            }
        }
    }

    private suspend fun awaitGrowthOrHold(
        holdMs: Long,
        currentRevealed: Int,
        delayMs: suspend (Long) -> Unit,
    ): Boolean = coroutineScope {
        val grew = CompletableDeferred<Boolean>()
        val watcher = launch {
            frameFlow.first { slipsFor(it.step).size > currentRevealed }
            grew.complete(true)
        }
        val timer = launch {
            delayMs(holdMs)
            grew.complete(false)
        }
        try {
            grew.await()
        } finally {
            watcher.cancel()
            timer.cancel()
        }
    }
}
