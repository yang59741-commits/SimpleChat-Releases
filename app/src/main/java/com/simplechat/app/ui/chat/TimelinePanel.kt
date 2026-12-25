package com.simplechat.app.ui.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.FoldAnimMs
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.lensWobble
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.textShimmer
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.ProcessTextStyle
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 扩展通道的过程面板：**思考 + 工具调用**混在一条时间线上。
 *
 * 与 [ProcessPanel] 的分工很清楚：
 *
 * | | OpenAI 通道 | 扩展通道 |
 * |---|---|---|
 * | 回复形态 | 思考一段 + 正文一段 | 思考 / 搜索 / 浏览 / 正文**交错** |
 * | 面板 | [ProcessPanel]（思考栏） | 这里（时间线） |
 *
 * 普通过程在流式期间展开，正文出现后按设置收起。
 * 联网思考只折叠思考正文，流式期间也可手动展开；搜索进度和来源始终可见。
 *
 * 接收不可变且不含正文文本的 [TimelineStepsState]，流式正文每 32ms 追加字符时可整体跳过重组。
 *
 * [onOpenSources] 在用户点搜索行时调用：打开来源列表（`SourceSheet`）。
 */
@Composable
fun TimelinePanel(
    state: TimelineStepsState,
    streaming: Boolean,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenSources: (List<SourceRef>) -> Unit,
    modifier: Modifier = Modifier,
    collapseThinkingOnly: Boolean = false,
    reasoningTimerStartedAt: Long? = null,
) {
    val colors = LocalChatColors.current
    val motion = rememberMotionEnabled()
    val animatingSearches = remember { mutableStateMapOf<String, Boolean>() }
    val hasAnimatingSearch = animatingSearches.values.any { it }
    val running = streaming && (!state.hasAnswer || state.hasPendingSearch)
    val hasThinking = state.steps.any { it is TimelineStep.Thinking }
    val thinkingRunning = streaming && state.steps.any { it is TimelineStep.Thinking && it.active }
    val settled = !streaming || state.hasAnswer
    // 没有标题（这一轮没思考过、或 LiveSearch 自己正在展示进度）时不折叠，直接展示步骤
    val header = if (collapseThinkingOnly && hasThinking) {
        thinkingLabel(
            running = thinkingRunning,
            seconds = state.thinkingSeconds(),
        )
    } else {
        timelineHeader(state, streaming, motion)
    }
    val showHeader = header != null
    val collapsedPeek = if (collapseThinkingOnly && streaming && !expanded) {
        state.steps.lastOrNull { it is TimelineStep.Thinking && it.active } as? TimelineStep.Thinking
    } else null

    Column(
        modifier = modifier
            .fillMaxWidth()
            // 流式期间、搜索纸条仍在播动画或关闭系统动画时禁用尺寸动画：避免追不上增量或裁切纸条
            .then(
                if (running || hasAnimatingSearch || !motion) Modifier
                else Modifier.animateContentSize(tween(FoldAnimMs, easing = MotionEasing)),
            ),
    ) {
        if (state.hasSteps && showHeader) {
            // 与 OpenAI 通道**同一个**组件、同一套措辞（见 ThinkingHeader）
            ThinkingHeader(
                label = header.orEmpty(),
                expanded = expanded,
                enabled = !running || collapseThinkingOnly || state.steps.all { it is TimelineStep.Thinking },
                onToggle = onToggleExpand,
                running = thinkingRunning,
                settled = settled,
                reasoningTimerStartedAt = reasoningTimerStartedAt,
            )
            Spacer(Modifier.size(if (collapsedPeek != null) 6.dp else 8.dp))
            // 只折叠思考的模式下，思考正文藏起来了 —— 标题下面露一行在想什么（demo `.peek`）
            if (collapsedPeek != null) {
                PeekLine(collapsedPeek.text)
                Spacer(Modifier.size(8.dp))
            }
        }

        val showSteps = collapseThinkingOnly || running || hasAnimatingSearch || expanded || !showHeader
        // A live reply can finish on a tool result. Mount its search row even if
        // automatic folding and that first result arrive in the same composition.
        if (showSteps || (motion && LocalReplyWasStreaming.current)) {
            val steps = if (showSteps) {
                visibleTimelineSteps(state, expanded, collapseThinkingOnly)
            } else {
                state.steps.filterIsInstance<TimelineStep.Search>()
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                steps.forEach { step ->
                    key(step.key) {
                        when (step) {
                            is TimelineStep.Thinking -> ThinkingStep(
                                step = step,
                                peek = step.active && streaming && !expanded,
                            )
                            is TimelineStep.Preamble -> Text(
                                text = step.markdown,
                                style = ProcessTextStyle,
                                color = colors.processText,
                            )
                            is TimelineStep.Search -> SearchStep(
                                step = step,
                                streaming = streaming,
                                hasAnswer = state.hasAnswer,
                                showSummary = showSteps,
                                onOpenSources = onOpenSources,
                                onAnimatingChange = { animating ->
                                    if (animating) {
                                        animatingSearches[step.key] = true
                                    } else {
                                        animatingSearches.remove(step.key)
                                    }
                                },
                            )
                            is TimelineStep.Open -> OpenStepRow(step, onOpenSources)
                            is TimelineStep.Find -> FindStepRow(step)
                            is TimelineStep.ReadLink -> ReadLinkStepRow(step)
                        }
                    }
                }
                if (showHeader && expanded && steps.any { it is TimelineStep.Thinking } &&
                    (!running || collapseThinkingOnly || steps.all { it is TimelineStep.Thinking })) {
                    CollapseReasoningAction(onToggleExpand)
                }
            }
        }
    }
}

/** 兼容直接传 [TimelineView] 的调用方：派生不含正文的 [TimelineStepsState]。 */
@Composable
fun TimelinePanel(
    view: TimelineView,
    streaming: Boolean,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenSources: (List<SourceRef>) -> Unit,
    modifier: Modifier = Modifier,
    collapseThinkingOnly: Boolean = false,
    reasoningTimerStartedAt: Long? = null,
) {
    val state = remember(
        view.steps,
        view.hasAnswer,
        view.thinkingMillis,
        view.hasPendingSearch,
        view.needsSearchFallback,
    ) {
        view.toStepsState()
    }
    TimelinePanel(
        state = state,
        streaming = streaming,
        expanded = expanded,
        onToggleExpand = onToggleExpand,
        onOpenSources = onOpenSources,
        modifier = modifier,
        collapseThinkingOnly = collapseThinkingOnly,
        reasoningTimerStartedAt = reasoningTimerStartedAt,
    )
}

/**
 * 纯搜索且没有思考步骤时，[LiveSearch]（或静态 WIP 搜索行）自己就在展示「正在搜索 <关键词>」，
 * 不必在正上方再叠一行「正在联网搜索…」。思考发生过、或搜索失败/空结果走降级时照常显示标题。
 */
internal fun shouldSuppressSearchHeader(
    state: TimelineStepsState,
    streaming: Boolean,
    motionEnabled: Boolean,
): Boolean {
    if (!streaming || state.hasAnswer || state.needsSearchFallback) return false
    if (state.steps.any { it is TimelineStep.Thinking }) return false
    if (state.hasPendingSearch) return true
    val last = state.steps.lastOrNull()
    return motionEnabled && last is TimelineStep.Search && last.status == ToolStatus.DONE && last.sources.isNotEmpty()
}

/**
 * 折叠区标题。
 *
 * 三种状态各有自己的话：进行中要说"正在做什么"，被中断要说"停了"，
 * 有正文就说思考用时 —— 后者才是用户折叠过程之后真正想知道的量。
 */
@Composable
private fun timelineHeader(
    state: TimelineStepsState,
    streaming: Boolean,
    motionEnabled: Boolean,
): String? {
    if (shouldSuppressSearchHeader(state, streaming, motionEnabled)) return null
    if (streaming && state.hasPendingSearch) return stringResource(R.string.search_in_progress)
    if (streaming && !state.hasAnswer && state.needsSearchFallback) {
        return stringResource(R.string.search_fallback_answer)
    }
    if (state.hasAnswer) {
        val seconds = state.thinkingSeconds()
        /*
         * 有正文了：只有**真的思考过**才写「已思考（用时 N 秒）」。
         *
         * 这一轮可能压根没开思考（只有搜索），以前这里会退回"正在思考" ——
         * 于是正文都写完了，标题还挂着"正在思考"，纯属谎报。
         * 没思考过就返回 null：不显示标题，让下面的搜索/浏览行自己说话。
         */
        return seconds?.let { stringResource(R.string.thinking_done_seconds, it) }
    }
    if (!streaming) return stringResource(R.string.thinking_stopped)
    val last = state.steps.lastOrNull()
    /*
     * 思考块已经收口（服务端发过 content_block_stop）但正文还没开始 ——
     * 这时候不该再写"正在思考"，那是谎报。改成"已思考（用时 N 秒）"，
     * 与定稿后的文案一致，只是后面还会继续出现正文。
     */
    if (last is TimelineStep.Thinking && !last.active) {
        val seconds = state.thinkingSeconds()
        return if (seconds != null) {
            stringResource(R.string.thinking_done_seconds, seconds)
        } else {
            stringResource(R.string.thinking_done)
        }
    }
    return when (last) {
        is TimelineStep.Search -> when (last.status) {
            ToolStatus.WIP -> stringResource(R.string.search_in_progress)
            ToolStatus.FAILED -> stringResource(R.string.search_fallback_answer)
            ToolStatus.DONE -> if (last.sources.isEmpty()) {
                stringResource(R.string.search_fallback_answer)
            } else {
                stringResource(R.string.search_preparing_answer)
            }
        }

        is TimelineStep.Open -> stringResource(R.string.search_browsing)
        is TimelineStep.Find -> stringResource(R.string.search_browsing)
        is TimelineStep.ReadLink -> stringResource(R.string.search_reading)
        else -> stringResource(R.string.thinking_running)
    }
}

/** 思考片段：左侧圆点 + 竖线，小号正文。 */
@Composable
private fun ThinkingStep(step: TimelineStep.Thinking, peek: Boolean = false) {
    val colors = LocalChatColors.current
    if (peek) {
        // 还在想、面板没被手动展开：只露一行（demo `.peek`），不把几千字思考全摊开
        PeekLine(step.text)
        return
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val x = if (layoutDirection == LayoutDirection.Ltr) 8.dp.toPx() else size.width - 8.dp.toPx()
                drawCircle(
                    color = if (step.active) colors.processBar else colors.processText.copy(alpha = 0.5f),
                    radius = 3.5.dp.toPx(),
                    center = Offset(x, 9.5.dp.toPx()),
                )
                val top = 17.dp.toPx()
                val height = size.height - top - 4.dp.toPx()
                if (height > 0f) drawRoundRect(
                    color = colors.processBar.copy(alpha = 0.45f),
                    topLeft = Offset(x - 1.dp.toPx(), top),
                    size = Size(2.dp.toPx(), height),
                    cornerRadius = CornerRadius(1.dp.toPx()),
                )
            }
            .padding(start = 26.dp),
    ) {
        remember(step.text) { textChunks(step.text) }.forEach { chunk ->
            Text(chunk, style = ProcessTextStyle, color = colors.processText)
        }
    }
}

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

/**
 * 正文下方「参考来源（N篇网页）」的展示门槛：
 * 搜索尚在进行中，或流式期间正文尚未开始时隐藏，避免在 [LiveSearch] 播动画时提前剧透总数。
 */
internal fun shouldShowSourcesStrip(timeline: TimelineView?, streaming: Boolean): Boolean =
    timeline != null &&
        timeline.sources.isNotEmpty() &&
        !timeline.hasPendingSearch &&
        (timeline.hasAnswer || !streaming)

/** 搜索行：「已阅读 N 个网页」/「搜索到 N 个网页」+ 站点缩略。 */
@Composable
private fun SearchStep(
    step: TimelineStep.Search,
    streaming: Boolean,
    hasAnswer: Boolean,
    showSummary: Boolean,
    onOpenSources: (List<SourceRef>) -> Unit,
    onAnimatingChange: (Boolean) -> Unit = {},
) {
    /*
     * demo `.srch` 的有界状态机（SEARCHING → REVEALING → GATHERING → SUMMARY）：
     * - 历史消息、关闭系统动画或滚回已播步骤直接展示摘要；
     * - 实时流中首次挂载即 DONE（即使首段正文同帧到达）或搜索成功与回复结束同帧到达，都完整播完纸条再收拢；
     * - 纸条按站点去重且最多 4 张，多轮搜索优先展示全新站点，再用旧站点新页面补足剩余名额；
     * - 首轮收拢后同帧到达新一轮工具调用与结果时自动补播新轮纸条，不丢失全量来源与引用编号；
     * - 计数随已揭晓纸条数按比例单调推进，与纸条弹出严格同步。
     */
    val motion = rememberMotionEnabled()
    val memory = LocalSearchPlaybackMemory.current
    val scopePrefix = LocalSearchPlaybackScope.current
    val slipObserver = LocalSearchSlipObserver.current
    val latestSlipObserver by rememberUpdatedState(slipObserver)
    val memoryKey = remember(scopePrefix, step.key) {
        if (scopePrefix.isEmpty()) step.key else "$scopePrefix:${step.key}"
    }

    // 通过 rememberSaveable 保留已播记录，配合列表级 SearchPlaybackMemory 覆盖 LazyColumn / SaveableStateHolder 滚回场景
    var savedCallIds by rememberSaveable(memoryKey) { mutableStateOf<List<String>>(emptyList()) }
    var savedUrls by rememberSaveable(memoryKey) { mutableStateOf<List<String>>(emptyList()) }
    var savedSiteKeys by rememberSaveable(memoryKey) { mutableStateOf<List<String>>(emptyList()) }

    val frame = SearchPlaybackFrame(
        step = step,
        streaming = streaming,
        hasAnswer = hasAnswer,
        motion = motion,
        replyWasStreaming = LocalReplyWasStreaming.current || streaming,
    )

    val playback = remember(memoryKey) {
        val fromSaveable = SearchPlayedRecord(
            callIds = savedCallIds.toSet(),
            urls = savedUrls.toSet(),
            siteKeys = savedSiteKeys.toSet(),
        )
        val fromMemory = memory?.get(memoryKey) ?: SearchPlayedRecord()
        SearchStepPlayback(
            initialFrame = frame,
            initialPlayed = fromSaveable.merge(fromMemory),
            onPersistPlayed = { record ->
                savedCallIds = ArrayList(record.callIds)
                savedUrls = ArrayList(record.urls)
                savedSiteKeys = ArrayList(record.siteKeys)
                memory?.record(memoryKey, record)
            },
            onSlipRevealed = { source ->
                latestSlipObserver?.invoke(step.key, source)
            },
        )
    }

    SideEffect {
        playback.onFrame(frame)
    }

    val activeFrame by playback.activeFrame.collectAsState()
    val slips = playback.slipsFor(activeFrame.step)
    val phase = playback.phase
    val revealedSlips = playback.revealedSlips.coerceIn(0, slips.size)
    val roundGeneration = playback.roundGeneration
    val displayedCount = remember(memoryKey) {
        Animatable(if (phase == SearchAnimPhase.SUMMARY) step.sources.size.toFloat() else 0f)
    }

    val isAnimating = phase != SearchAnimPhase.SUMMARY
    val latestOnAnimatingChange by rememberUpdatedState(onAnimatingChange)
    DisposableEffect(memoryKey, isAnimating) {
        latestOnAnimatingChange(isAnimating)
        onDispose {
            if (isAnimating) latestOnAnimatingChange(false)
        }
    }
    DisposableEffect(memoryKey) {
        onDispose {
            playback.markDisposedIfSettling()
        }
    }

    LaunchedEffect(playback) {
        playback.run()
    }

    LaunchedEffect(playback, motion) {
        var counterJob: Job? = null
        try {
            snapshotFlow {
                playback.targetFoundCount(activeFrame.step) to playback.played.urls.size
            }
                .distinctUntilChanged()
                .collect { (target, baseCount) ->
                    counterJob?.cancel()
                    if (target <= 0) {
                        displayedCount.snapTo(baseCount.toFloat())
                    } else if (!motion) {
                        displayedCount.snapTo(target.toFloat())
                    } else {
                        counterJob = launch {
                            displayedCount.animateTo(
                                targetValue = target.toFloat(),
                                animationSpec = tween(CounterStepAnimMs, easing = FastOutSlowInEasing),
                            )
                        }
                    }
                }
        } finally {
            counterJob?.cancel()
        }
    }

    if (phase == SearchAnimPhase.SUMMARY) {
        if (showSummary) SearchSummaryRow(activeFrame.step, onOpenSources)
    } else {
        LiveSearch(
            step = activeFrame.step,
            slips = slips,
            revealedSlips = revealedSlips,
            roundGeneration = roundGeneration,
            countState = displayedCount.asState(),
            phase = phase,
            motion = motion,
        )
    }
}

/** demo `.slip` 的 `border-radius: 9px 11px 8px 12px`。 */
private val SlipShape = SketchShape(9.dp to 9.dp, 11.dp to 11.dp, 8.dp to 8.dp, 12.dp to 12.dp)
private val SlipTilts = floatArrayOf(-4f, 3f, -2f, 5f, -3f)
private val SlipEasing = CubicBezierEasing(0.3f, 1.6f, 0.5f, 1f)
private val SkeletonSlipWidths = listOf(56.dp, 72.dp, 62.dp)
private const val SkeletonPulseLoopMs = 1200

@OptIn(ExperimentalLayoutApi::class)
/** 搜索进行中：按阶段展示「正在搜索 / 找到相关网页 / 整理结果」+ 关键词；下方为骨架占位或真实小纸条与同步计数。 */
@Composable
private fun LiveSearch(
    step: TimelineStep.Search,
    slips: List<SourceRef>,
    revealedSlips: Int,
    roundGeneration: Int,
    countState: State<Float>,
    phase: SearchAnimPhase,
    motion: Boolean,
) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    val query = step.queries.filter { it.isNotBlank() }.distinct().takeLast(2).joinToString(" · ")
    val visibleSlips = slips.take(revealedSlips)
    val searching = phase == SearchAnimPhase.SEARCHING
    val gathering = phase == SearchAnimPhase.GATHERING
    val statusLabel = when (phase) {
        SearchAnimPhase.SEARCHING -> R.string.search_running_label
        SearchAnimPhase.REVEALING -> R.string.search_revealing_label
        SearchAnimPhase.GATHERING, SearchAnimPhase.SUMMARY -> R.string.search_gathering
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = AppIcons.Search,
                contentDescription = null,
                tint = primary,
                modifier = Modifier.size(15.dp).lensWobble(active = searching),
            )
            Text(
                text = stringResource(statusLabel),
                style = ProcessTextStyle,
                color = colors.processText,
                modifier = Modifier.textShimmer(color = primary, active = searching || gathering),
            )
            if (query.isNotBlank()) Text(
                text = query,
                style = ProcessTextStyle.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        // 预留 26dp 最小高度，骨架与真实纸条等高，避免首张纸条冒出时整行高度跳动
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 23.dp)
                .heightIn(min = 26.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            when {
                visibleSlips.isNotEmpty() -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            visibleSlips.forEachIndexed { k, source ->
                                key(roundGeneration, source.url) {
                                    SearchSlip(
                                        source = source,
                                        k = k,
                                        gathering = gathering,
                                    )
                                }
                            }
                        }
                        FoundCounter(
                            countState = countState,
                            totalSources = step.sources.size,
                        )
                    }
                }
                searching -> {
                    SearchSkeletonSlips(motion = motion)
                }
            }
        }
    }
}

/** 搜索等待结果期间的轻量纸条骨架占位：3 张微倾手绘小卡错相呼吸，只在图层阶段读相位，不触发重组。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchSkeletonSlips(motion: Boolean) {
    val colors = LocalChatColors.current
    val pulsePhase = if (motion) {
        rememberInfiniteTransition(label = "searchSkeleton").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(SkeletonPulseLoopMs, easing = LinearEasing)),
            label = "pulse",
        )
    } else null

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SkeletonSlipWidths.forEachIndexed { k, width ->
            val tilt = SlipTilts[k % SlipTilts.size]
            Row(
                modifier = Modifier
                    .width(width)
                    .height(22.dp)
                    .graphicsLayer {
                        rotationZ = tilt
                        alpha = if (pulsePhase == null) {
                            0.42f
                        } else {
                            val shifted = ((pulsePhase.value - k * 0.18f) % 1f + 1f) % 1f
                            val wave = 0.5f - 0.5f * cos(shifted * 2f * PI.toFloat())
                            0.28f + 0.44f * wave
                        }
                    }
                    .background(colors.card.copy(alpha = 0.85f), SlipShape)
                    .padding(start = 3.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .background(colors.processBar.copy(alpha = 0.55f), CircleShape),
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(7.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.processBar.copy(alpha = 0.45f)),
                )
            }
        }
    }
}

/** 一张小纸条：站点色圆标 + 站点名，带一点歪斜和 2dp 硬投影。弹进来、收拢走都在图层里做（有界小块）。 */
@Composable
private fun SearchSlip(
    source: SourceRef,
    k: Int,
    gathering: Boolean,
) {
    val colors = LocalChatColors.current
    val motion = rememberMotionEnabled()
    val enter = remember { Animatable(if (motion) 0f else 1f) }
    val gather = remember { Animatable(if (gathering && !motion) 1f else 0f) }
    var placedOffset by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(motion) {
        if (!motion) {
            enter.snapTo(1f)
        } else if (enter.value < 1f) {
            enter.animateTo(1f, tween(SlipEnterAnimMs, easing = SlipEasing))
        }
    }
    LaunchedEffect(gathering, motion) {
        if (!gathering) {
            // 多轮搜索切回 WIP 时复位收拢进度，防止纸条卡在 alpha = 0 不可见
            if (gather.value != 0f) {
                if (motion) {
                    gather.animateTo(0f, tween(160, easing = FastOutSlowInEasing))
                } else {
                    gather.snapTo(0f)
                }
            }
            return@LaunchedEffect
        }
        if (!motion) {
            gather.snapTo(1f)
            return@LaunchedEffect
        }
        if (gather.value == 0f) delay(k * GatherStaggerMs)
        gather.animateTo(1f, tween(GatherAnimMs, easing = FastOutLinearInEasing))
    }

    val site = resolvedSiteLabel(source)
    val tilt = SlipTilts[k % SlipTilts.size]
    Row(
        modifier = Modifier
            // onPlaced 写在 graphicsLayer 外侧：量到的是 FlowRow 原始布局坐标，不受平移层反馈影响
            .onPlaced { coordinates -> placedOffset = coordinates.positionInParent() }
            .graphicsLayer {
                val e = enter.value
                val g = gather.value
                val (gx, gy) = slipGatherOffset(placedOffset.x, placedOffset.y, g)
                translationX = gx
                translationY = -10f * (1f - e) * density + gy
                val s = (0.5f + 0.5f * e) * (1f - 0.65f * g)
                scaleX = s
                scaleY = s
                rotationZ = tilt - 16f * (1f - e) - 10f * g
                alpha = e.coerceIn(0f, 1f) * (1f - g)
            }
            .hardShadow(SlipShape, offsetX = 2.dp, offsetY = 2.dp)
            .background(colors.card, SlipShape)
            .padding(start = 3.dp, end = 9.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .background(SiteColors[Math.floorMod(site.hashCode(), SiteColors.size)], CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = site.take(1).uppercase().ifEmpty { "·" },
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.5.sp, lineHeight = 10.5.sp, fontWeight = FontWeight.Bold,
                ),
                color = PaperInk,
            )
        }
        Text(
            text = site,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
            color = colors.processText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 120.dp),
        )
    }
}

/** demo `.cnt`：「已找到 **N** 个网页」，数字用主题色加粗；仅在此作用域读 [countState] 避免牵连父级重组。 */
@Composable
private fun FoundCounter(
    countState: State<Float>,
    totalSources: Int,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    val count = if (totalSources <= 0) {
        0
    } else {
        countState.value.roundToInt().coerceIn(1, totalSources)
    }
    val text = stringResource(R.string.search_found_count, count)
    val number = count.toString()
    val at = text.indexOf(number)
    Text(
        text = buildAnnotatedString {
            if (at < 0) {
                append(text)
            } else {
                append(text.substring(0, at))
                withStyle(SpanStyle(color = primary, fontWeight = FontWeight.Bold)) { append(number) }
                append(text.substring(at + number.length))
            }
        },
        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
        color = colors.processText,
        modifier = modifier,
    )
}

/** 搜完之后（以及历史消息里）的那一行：「已阅读 N 个网页」/「搜索到 N 个网页」+ 站点缩略。 */
@Composable
private fun SearchSummaryRow(step: TimelineStep.Search, onOpenSources: (List<SourceRef>) -> Unit) {
    val colors = LocalChatColors.current
    val clickable = step.status != ToolStatus.WIP && step.sources.isNotEmpty()
    ToolRow(
        icon = AppIcons.Search,
        active = step.status == ToolStatus.WIP,
        failed = step.status == ToolStatus.FAILED,
        onClick = if (clickable) ({ onOpenSources(step.sources) }) else null,
    ) {
        when {
            step.status == ToolStatus.WIP -> {
                val query = step.queries.filter { it.isNotBlank() }.distinct().takeLast(3).joinToString(" · ")
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = stringResource(R.string.search_in_progress),
                        style = ProcessTextStyle,
                        color = colors.processText,
                    )
                    if (query.isNotBlank()) Text(
                        text = query,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.processText.copy(alpha = 0.7f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            step.status == ToolStatus.FAILED -> Text(
                text = step.failureDetail ?: stringResource(R.string.search_failed),
                style = ProcessTextStyle,
                color = colors.processText,
            )
            step.sources.isEmpty() -> Text(
                text = stringResource(
                    if (isDeepSearchKind(step.kind)) R.string.search_no_content
                    else R.string.search_message_no_content,
                ),
                style = ProcessTextStyle,
                color = colors.processText,
            )
            else -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = searchSummary(step),
                    style = ProcessTextStyle,
                    color = colors.processText,
                )
                SiteDots(step.sources)
            }
        }
    }
}

@Composable
private fun searchSummary(step: TimelineStep.Search): String {
    val count = step.sources.size
    return if (isDeepSearchKind(step.kind)) {
        stringResource(if (count == 1) R.string.search_found_one else R.string.search_found_many, count)
    } else {
        stringResource(if (count == 1) R.string.search_read_one else R.string.search_read_many, count)
    }
}

/** 站点缩略：最多 5 个不同站点的圆点，用域名首字母代替图标（拉图标要网络，不值当）。 */
@Composable
private fun SiteDots(sources: List<SourceRef>) {
    val colors = LocalChatColors.current
    val distinct = remember(sources) { distinctSiteDots(sources, MaxSiteDots) }
    Row(horizontalArrangement = Arrangement.spacedBy((-4).dp)) {
        distinct.forEach { source ->
            key(source.url) {
                val site = resolvedSiteLabel(source)
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(SiteColors[Math.floorMod(site.hashCode(), SiteColors.size)])
                        .border(1.dp, colors.card, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = site.firstOrNull()?.uppercase() ?: "·",
                        style = MaterialTheme.typography.labelSmall,
                        color = PaperInk,
                    )
                }
            }
        }
    }
}

@Composable
private fun OpenStepRow(step: TimelineStep.Open, onOpenSources: (List<SourceRef>) -> Unit) {
    val colors = LocalChatColors.current
    val allFailed = step.pages.isNotEmpty() && step.pages.all { it.failed }
    ToolRow(icon = AppIcons.Globe, active = step.active, failed = allFailed) {
        if (allFailed) {
            Text(
                text = stringResource(R.string.search_open_failed),
                style = ProcessTextStyle,
                color = colors.processText,
            )
            return@ToolRow
        }
        val scroll = rememberScrollState()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.preferHorizontalScroll { scroll.canScrollBackward || scroll.canScrollForward }
                .horizontalScroll(scroll),
        ) {
            Text(
                text = stringResource(
                    if (step.pages.size == 1) R.string.search_open_one else R.string.search_open_many,
                    step.pages.size,
                ),
                style = ProcessTextStyle,
                color = colors.processText,
            )
            step.pages.take(MaxToolChips).forEachIndexed { index, page ->
                key(index, page.url) { PageChip(page) }
            }
            if (step.pages.size > MaxToolChips) {
                Text(
                    text = stringResource(R.string.chat_more_pages, step.pages.size - MaxToolChips),
                    modifier = Modifier.clickable {
                        onOpenSources(step.pages.mapIndexed { index, page ->
                            SourceRef(index + 1, page.url, page.title, "", null, null, null)
                        })
                    }.padding(6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun FindStepRow(step: TimelineStep.Find) {
    val colors = LocalChatColors.current
    val allFailed = step.patterns.isNotEmpty() && step.patterns.all { it.failed }
    ToolRow(icon = AppIcons.Globe, active = step.active, failed = allFailed) {
        if (allFailed) {
            Text(
                text = stringResource(R.string.search_find_failed),
                style = ProcessTextStyle,
                color = colors.processText,
            )
            return@ToolRow
        }
        val scroll = rememberLazyListState()
        LazyRow(
            state = scroll,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.preferHorizontalScroll { scroll.canScrollBackward || scroll.canScrollForward },
        ) {
            item {
                Text(
                    text = stringResource(R.string.search_find_keyword),
                    style = ProcessTextStyle,
                    color = colors.processText,
                )
            }
            itemsIndexed(step.patterns, key = { index, pattern -> "$index:${pattern.pattern}" }) { _, pattern ->
                Chip(
                    text = pattern.pattern,
                    failed = pattern.failed,
                    leadingCheck = !pattern.failed,
                )
            }
        }
    }
}

@Composable
private fun ReadLinkStepRow(step: TimelineStep.ReadLink) {
    val colors = LocalChatColors.current
    ToolRow(icon = AppIcons.MessageSquare, active = true) {
        val scroll = rememberLazyListState()
        LazyRow(
            state = scroll,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.preferHorizontalScroll { scroll.canScrollBackward || scroll.canScrollForward },
        ) {
            item {
                Text(
                    text = stringResource(R.string.search_reading),
                    style = ProcessTextStyle,
                    color = colors.processText,
                )
            }
            itemsIndexed(step.links, key = { index, page -> "$index:${page.url}" }) { _, page ->
                PageChip(page)
            }
        }
    }
}

/** 工具行外壳：左侧图标 + 可换行内容；[onClick] 非空时整行可点。 */
@Composable
private fun ToolRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    failed: Boolean = false,
    onClick: (() -> Unit)? = null,
    active: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick) else Modifier)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (active) {
            // 进行中：demo `.lens` —— 主题色放大镜在原地晃着找
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(15.dp).lensWobble(),
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (failed) colors.danger else colors.processText,
                modifier = Modifier.size(15.dp),
            )
        }
        Box(modifier = Modifier.weight(1f)) { content() }
    }
}

@Composable
private fun PageChip(page: PageRef) {
    val uri = LocalUriHandler.current
    val openUrl = if (page.failed) null else normalizeWebSourceUrl(page.url)
    Chip(
        text = page.title,
        failed = page.failed,
        onClick = if (openUrl == null) null else ({ runCatching { uri.openUri(openUrl) } }),
    )
}

@Composable
private fun Chip(
    text: String,
    failed: Boolean = false,
    leadingCheck: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(colors.card)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (leadingCheck) {
            Icon(
                imageVector = if (failed) AppIcons.Close else AppIcons.Check,
                contentDescription = null,
                tint = if (failed) colors.danger else colors.processText,
                modifier = Modifier.size(12.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = if (failed) colors.danger else colors.processText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 正文下方可展开的参考来源，与正文角标共用编号。 */
@Composable
fun SourcesStrip(
    sources: List<SourceRef>,
    onOpenSources: (List<SourceRef>) -> Unit,
    modifier: Modifier = Modifier,
    onFoldToggle: () -> Unit = {},
) {
    ReferenceSources(
        sources = sources,
        onOpenSources = onOpenSources,
        modifier = modifier,
        onFoldToggle = onFoldToggle,
        onOpenAll = onOpenSources,
    )
}
