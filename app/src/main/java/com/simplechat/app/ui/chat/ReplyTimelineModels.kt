package com.simplechat.app.ui.chat

import androidx.compose.runtime.Immutable

/** 工具步骤的状态。 */
enum class ToolStatus { WIP, DONE, FAILED }

/** 一个可引用的来源。[index] 从 1 开始，与正文角标、来源列表的编号一致。 */
@Immutable
data class SourceRef(
    val index: Int,
    val url: String,
    val title: String,
    val siteName: String,
    val snippet: String?,
    val siteIcon: String?,
    val pageAge: String?,
)

/** 打开 / 阅读过的页面。 */
@Immutable
data class PageRef(
    val url: String,
    val title: String,
    val failed: Boolean,
)

/** 页内查找命中的关键词。 */
@Immutable
data class PatternRef(
    val pattern: String,
    val failed: Boolean,
)

@Immutable
sealed interface TimelineStep {
    /** 跨重组稳定的唯一标识，供 `TimelinePanel` 的 `key(step.key)` 复用状态。 */
    val key: String

    /** 思考片段。相邻思考块合并成一步（共用同一个圆点与竖线）。 */
    @Immutable
    data class Thinking(override val key: String, val text: String, val active: Boolean) : TimelineStep

    /** 工具调用之前的说明文字。 */
    @Immutable
    data class Preamble(override val key: String, val markdown: String) : TimelineStep

    /** 一次搜索（普通搜索按种类聚合，边想边搜只合并相邻调用）。 */
    @Immutable
    data class Search(
        override val key: String,
        val kind: String,
        val queries: List<String>,
        val sources: List<SourceRef>,
        val status: ToolStatus,
        /** Successful pages for each call, including an empty list for a pending, empty or failed call. */
        val sourcesByCall: Map<String, List<SourceRef>> = emptyMap(),
        /** Cumulative search row at the end of each earlier round, in tool-event order. */
        val previousRounds: List<Search> = emptyList(),
        val failureDetail: String? = null,
    ) : TimelineStep {
        val callIds: List<String> get() = sourcesByCall.keys.filter { it.isNotBlank() }
    }

    /** 边想边搜打开的网页。 */
    @Immutable
    data class Open(
        override val key: String,
        val pages: List<PageRef>,
        val active: Boolean = false,
    ) : TimelineStep

    /** 边想边搜的页内查找。 */
    @Immutable
    data class Find(
        override val key: String,
        val patterns: List<PatternRef>,
        val active: Boolean = false,
    ) : TimelineStep

    /** 阅读用户消息里的链接（只展示进行态）。 */
    @Immutable
    data class ReadLink(
        override val key: String,
        val links: List<PageRef>,
    ) : TimelineStep
}

/**
 * 供 [TimelinePanel] 消费的不可变过程态：刻意**不含**持续增长的 [TimelineView.answer]，
 * 让流式正文每 32ms 追加字符时过程面板完全跳过重组。
 */
@Immutable
data class TimelineStepsState(
    val steps: List<TimelineStep>,
    val hasAnswer: Boolean,
    val thinkingMillis: Long? = null,
    val hasPendingSearch: Boolean = steps.any { it is TimelineStep.Search && it.status == ToolStatus.WIP },
    val needsSearchFallback: Boolean = steps.filterIsInstance<TimelineStep.Search>().lastOrNull()?.let {
        it.status == ToolStatus.FAILED || (it.status == ToolStatus.DONE && it.sources.isEmpty())
    } == true,
) {
    val hasSteps: Boolean get() = steps.isNotEmpty()

    fun thinkingSeconds(): Long? = thinkingMillis?.let { ((it + 500) / 1000).coerceAtLeast(1) }
}

data class TimelineView(
    val steps: List<TimelineStep>,
    /** 正文 markdown，引用处已插入 `[ⁿ](url)` 角标。 */
    val answer: String,
    val sources: List<SourceRef>,
    /** 思考总用时（毫秒）；有块缺起止时刻时为 null（那就不显示秒数，不编数）。 */
    val thinkingMillis: Long? = null,
) {
    val hasAnswer: Boolean get() = answer.isNotBlank()

    /** 有没有"过程"可展示（思考或工具）。 */
    val hasSteps: Boolean get() = steps.isNotEmpty()

    // 客户端搜索块排在思考块前面，不能仅根据最后一步判断工具是否仍在执行。
    val hasPendingSearch: Boolean
        get() = steps.any { it is TimelineStep.Search && it.status == ToolStatus.WIP }

    val needsSearchFallback: Boolean
        get() = steps.filterIsInstance<TimelineStep.Search>().lastOrNull()?.let {
            it.status == ToolStatus.FAILED || (it.status == ToolStatus.DONE && it.sources.isEmpty())
        } == true

    /**
     * 思考用时（秒），至少 1 秒。
     *
     * **四舍五入**，与 `ChatViewModel` 里 `thinkingSeconds(ms)` 的取整规则一致 ——
     * 两条通道显示的是同一件事，取整方式不同会让人以为是两个统计口径。
     */
    fun thinkingSeconds(): Long? = thinkingMillis?.let { ((it + 500) / 1000).coerceAtLeast(1) }

    /** 搜索/打开/查找这一轮到底做了什么工具调用。 */
    val hasToolUse: Boolean
        get() = steps.any { it is TimelineStep.Search || it is TimelineStep.Open || it is TimelineStep.Find }

    /** 搜索到的网页（去重），底部汇总用。 */
    val searchResults: List<SourceRef>
        get() = steps.filterIsInstance<TimelineStep.Search>()
            .flatMap { it.sources }
            .distinctBy { it.url }

    fun toStepsState(): TimelineStepsState = TimelineStepsState(
        steps = steps,
        hasAnswer = hasAnswer,
        thinkingMillis = thinkingMillis,
        hasPendingSearch = hasPendingSearch,
        needsSearchFallback = needsSearchFallback,
    )
}

/**
 * 思考块仍在进行中时，消除 `System.currentTimeMillis()` 带来的逐帧毫秒级抖动：
 * - `ThinkingHeader` 已有 `reasoningTimerStartedAt` 独立驱动实时秒表且正文未开始时返回 `null`；
 * - 其余活动态量化到四舍五入后的整秒毫秒值；
 * - 非流式或思考块已收口时保留精确值不变。
 */
internal fun stableTimelineThinkingMillis(
    view: TimelineView,
    streaming: Boolean,
    reasoningTimerStartedAt: Long?,
): Long? {
    if (!streaming) return view.thinkingMillis
    val hasActiveThinking = view.steps.any { it is TimelineStep.Thinking && it.active }
    if (!hasActiveThinking) return view.thinkingMillis
    if (reasoningTimerStartedAt != null && !view.hasAnswer) return null
    return view.thinkingSeconds()?.times(1000L)
}

/** Folding reasoning must not hide search progress or the actual returned source rows. */
internal fun visibleTimelineSteps(
    steps: List<TimelineStep>,
    expanded: Boolean,
    collapseThinkingOnly: Boolean,
): List<TimelineStep> {
    if (collapseThinkingOnly) return steps.filter {
        expanded || (it !is TimelineStep.Thinking && it !is TimelineStep.Preamble)
    }
    return steps
}

internal fun visibleTimelineSteps(
    view: TimelineView,
    expanded: Boolean,
    collapseThinkingOnly: Boolean,
): List<TimelineStep> = visibleTimelineSteps(view.steps, expanded, collapseThinkingOnly)

internal fun visibleTimelineSteps(
    state: TimelineStepsState,
    expanded: Boolean,
    collapseThinkingOnly: Boolean,
): List<TimelineStep> = visibleTimelineSteps(state.steps, expanded, collapseThinkingOnly)
