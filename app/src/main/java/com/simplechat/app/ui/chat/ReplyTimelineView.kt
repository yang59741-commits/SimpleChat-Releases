package com.simplechat.app.ui.chat

import androidx.compose.runtime.Immutable
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.WebSource
import com.simplechat.app.ui.markdown.MarkdownScanCache
import java.text.Normalizer
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 把一条回复的**内容块序列**推导成界面要的东西：过程时间线 + 带引用角标的正文 + 来源表。
 *
 * 这是官方 Chat Demo `services/chat/view.ts` 的等价物，纯计算、不改动内容块
 * （块要原样回传，见 `AnthropicRequestBuilder`）。抽出成纯函数是为了能单测：
 * 这里的错法都很隐蔽 —— 角标编号错位、搜索步骤顺序颠倒、正文被吞进过程区。
 *
 * ### 为什么"正文"是**最后**那批文本块
 * 服务端把"工具调用之前的说明"也发成文本块。只有**最后一个非文本块之后**的文本
 * 才是真正的回答；之前的那些是过程性说明（"我先查一下"），要放进折叠区。
 */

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

/** 工具的 kind 分类。 */
internal fun isDeepSearchKind(kind: String): Boolean =
    kind == "deep_search" || kind == "deep_image_search"

internal fun isImageSearchKind(kind: String): Boolean =
    kind == "image_search" || kind == "deep_image_search"

/**
 * 把原始块拆成「前缀过程块 + 尾部连续文本块」。
 *
 * 正文流式生成期间每 32ms 只会增长尾部文本块，前缀块保持结构相等，
 * 拆开后就能把过程步骤和来源表缓存下来，不在每帧重跑 URI/Regex 解析。
 */
internal fun splitTimelineBlocks(blocks: List<ReplyBlock>): Pair<List<ReplyBlock>, List<ReplyBlock.Text>> {
    var tailStart = blocks.size
    while (tailStart > 0 && blocks[tailStart - 1] is ReplyBlock.Text) {
        tailStart--
    }
    val hasVisibleTail = (tailStart until blocks.size).any { i ->
        val textBlock = blocks[i] as ReplyBlock.Text
        textBlock.text.isNotBlank() || textBlock.citations.isNotEmpty()
    }
    if (tailStart < blocks.size && hasVisibleTail) {
        val prefix = if (tailStart == 0) emptyList() else blocks.subList(0, tailStart)
        val tail = ArrayList<ReplyBlock.Text>(blocks.size - tailStart)
        for (i in tailStart until blocks.size) {
            tail += blocks[i] as ReplyBlock.Text
        }
        return prefix to tail
    }
    // Anthropic 客户端工具（如保存记忆）后的纯思考收尾：末尾仅有 Thinking（及可选空回执载体块），
    // 没有新的正文块时，保留紧邻其前的非空正文块作为可见回答，避免被吞进折叠的 Preamble。
    var thinkingStart = tailStart
    while (thinkingStart > 0 &&
        (blocks[thinkingStart - 1] is ReplyBlock.Thinking || isReceiptCarrierBlock(blocks[thinkingStart - 1]))
    ) {
        thinkingStart--
    }
    val hasTrailingThinking = (thinkingStart until tailStart).any { blocks[it] is ReplyBlock.Thinking }
    if (hasTrailingThinking) {
        var answerStart = thinkingStart
        while (answerStart > 0 && blocks[answerStart - 1] is ReplyBlock.Text) {
            answerStart--
        }
        val hasVisibleAnswer = (answerStart until thinkingStart).any { i ->
            val textBlock = blocks[i] as ReplyBlock.Text
            textBlock.text.isNotBlank() || textBlock.citations.isNotEmpty()
        }
        if (answerStart < thinkingStart && hasVisibleAnswer) {
            val prefix = ArrayList<ReplyBlock>(blocks.size - (thinkingStart - answerStart))
            for (i in 0 until answerStart) prefix += blocks[i]
            for (i in thinkingStart until blocks.size) prefix += blocks[i]
            val tail = ArrayList<ReplyBlock.Text>(thinkingStart - answerStart)
            for (i in answerStart until thinkingStart) tail += blocks[i] as ReplyBlock.Text
            return prefix to tail
        }
    }
    if (tailStart == blocks.size) return blocks to emptyList()
    val prefix = if (tailStart == 0) emptyList() else blocks.subList(0, tailStart)
    val tail = ArrayList<ReplyBlock.Text>(blocks.size - tailStart)
    for (i in tailStart until blocks.size) {
        tail += blocks[i] as ReplyBlock.Text
    }
    return prefix to tail
}

/** 前缀过程块的缓存计算结果；[withTailText] 只处理尾部正文拼接与引用登记。 */
internal class TimelinePrefix internal constructor(
    val steps: List<TimelineStep>,
    val thinkingMillis: Long?,
    private val unflushedPending: List<ReplyBlock.Text>,
    private val registry: SourceRegistry,
) {
    val sources: List<SourceRef> = registry.list.toList()

    fun withTailText(tail: List<ReplyBlock.Text>): TimelineView {
        val combined = when {
            unflushedPending.isEmpty() -> tail
            tail.isEmpty() -> unflushedPending
            else -> unflushedPending + tail
        }
        if (combined.isEmpty()) {
            return TimelineView(
                steps = steps,
                answer = "",
                sources = sources,
                thinkingMillis = thinkingMillis,
            )
        }
        if (combined.none { it.citations.isNotEmpty() }) {
            val answer = if (combined.size == 1) {
                combined[0].text
            } else {
                buildString { combined.forEach { append(it.text) } }
            }
            return TimelineView(
                steps = steps,
                answer = answer,
                sources = sources,
                thinkingMillis = thinkingMillis,
            )
        }
        val working = registry.copy()
        val answer = joinText(combined, working, withMarkers = true)
        return TimelineView(
            steps = steps,
            answer = answer,
            sources = working.list,
            thinkingMillis = thinkingMillis,
        )
    }
}

/** 仅根据前缀块推导过程步骤与基础来源表，供流式正文期间复用。 */
internal fun buildTimelinePrefix(prefixBlocks: List<ReplyBlock>, streaming: Boolean): TimelinePrefix {
    val results = mutableMapOf<String, ReplyBlock>()
    prefixBlocks.forEach { block ->
        val id = when (block) {
            is ReplyBlock.SearchResult -> block.toolUseId
            is ReplyBlock.FetchResult -> block.toolUseId
            else -> return@forEach
        }
        val previous = results[id]
        if (block is ReplyBlock.SearchResult && previous is ReplyBlock.SearchResult &&
            block.results.isEmpty() && !block.failed && previous.results.isNotEmpty()
        ) return@forEach
        results[id] = block
    }

    // A gateway may return B before A or append to A after B. Restore its receipt order
    // once per request; local tools and native providers retain their existing block ordering.
    val gatewaySources = results.values.filterIsInstance<ReplyBlock.SearchResult>()
        .filter { it.gatewayOrder != null }
        .groupBy { it.gatewayOrder!!.requestId }
        .mapValues { (_, blocks) ->
            blocks.flatMap { it.gatewayOrder!!.indexes.zip(it.results) }.sortedBy { it.first }
        }.toMutableMap()
    val registry = SourceRegistry()
    // 第一遍：按"搜索结果 → 打开的网页"的**出现顺序**编号，与正文引用无关
    val toolIds = prefixBlocks.filterIsInstance<ReplyBlock.ToolUse>().mapTo(HashSet()) { it.id }
    prefixBlocks.forEach { block ->
        val result = when (block) {
            is ReplyBlock.ToolUse -> results[block.id]
            is ReplyBlock.SearchResult -> if (block.toolUseId !in toolIds) results[block.toolUseId] else null
            is ReplyBlock.FetchResult -> if (block.toolUseId !in toolIds) results[block.toolUseId] else null
            else -> null
        }
        when (result) {
            is ReplyBlock.SearchResult -> {
                val order = result.gatewayOrder
                if (order == null) result.results.forEach { registry.add(it) }
                else gatewaySources.remove(order.requestId)?.forEach { (_, source) -> registry.add(source) }
            }
            is ReplyBlock.FetchResult -> if (!result.failed && result.url.isNotBlank()) {
                registry.add(WebSource(url = result.url, title = result.title, pageAge = result.publishedAt))
            }
            else -> Unit
        }
    }

    val steps = mutableListOf<TimelineStep>()
    var pending = mutableListOf<ReplyBlock.Text>()
    val usedKeys = HashSet<String>()
    var thinkingSeq = 0
    var preambleSeq = 0
    var searchSeq = 0
    var openSeq = 0
    var findSeq = 0
    var readLinkSeq = 0

    fun uniqueKey(base: String): String {
        if (usedKeys.add(base)) return base
        var n = 2
        while (!usedKeys.add("$base-$n")) n++
        return "$base-$n"
    }

    // 用**下标**而不是对象去定位可合并的步骤：data class 的相等性会误合并同文步骤
    var thinkingIndex: Int? = null
    val searchIndexByKind = mutableMapOf<String, Int>()
    val returnedSearchIds = mutableSetOf<String>()

    fun flushPreamble() {
        if (pending.isEmpty()) return
        val markdown = AlieStickers.preambleText(joinText(pending, registry, withMarkers = false), streaming)
        if (markdown.isNotBlank()) {
            steps += TimelineStep.Preamble(key = uniqueKey("text-${preambleSeq++}"), markdown = markdown)
        }
        pending = mutableListOf()
    }

    prefixBlocks.forEach { block ->
        when (block) {
            is ReplyBlock.Text -> {
                thinkingIndex = null
                pending += block
            }

            is ReplyBlock.Thinking -> {
                val active = streaming && block.endedAt == null
                val at = thinkingIndex
                if (at != null) {
                    val current = steps[at] as TimelineStep.Thinking
                    steps[at] = current.copy(text = current.text + block.thinking, active = active)
                } else if (block.thinking.isNotBlank()) {
                    flushPreamble()
                    steps += TimelineStep.Thinking(
                        key = uniqueKey("thinking-${thinkingSeq++}"),
                        text = block.thinking,
                        active = active,
                    )
                    thinkingIndex = steps.lastIndex
                }
            }

            is ReplyBlock.ToolUse -> {
                thinkingIndex = null
                val result = results[block.id]
                val status = statusOf(result, streaming)
                when (block.action) {
                    "search" -> {
                        flushPreamble()
                        val sources = (result as? ReplyBlock.SearchResult)
                            ?.results
                            ?.map(registry::refFor)?.distinctBy { it.index }
                            .orEmpty()
                        val deep = isDeepSearchKind(block.kind)
                        val callSources = block.id to if (status == ToolStatus.DONE) sources else emptyList()
                        // 普通搜索按种类聚合；边想边搜只合并相邻的同种调用
                        val at = if (deep) {
                            steps.lastOrNull()
                                ?.takeIf { it is TimelineStep.Search && it.kind == block.kind }
                                ?.let { steps.lastIndex }
                        } else {
                            searchIndexByKind[block.kind]
                        }
                        if (at != null) {
                            val current = steps[at] as TimelineStep.Search
                            // Calls announced before the preceding results belong to one parallel batch.
                            val startsNextRound = block.id !in current.sourcesByCall &&
                                current.sourcesByCall.keys.all { it in returnedSearchIds }
                            val previousRounds = if (startsNextRound) {
                                current.previousRounds + current.copy(previousRounds = emptyList())
                            } else {
                                current.previousRounds
                            }
                            steps[at] = current.copy(
                                queries = current.queries + block.queries,
                                failureDetail = (result as? ReplyBlock.SearchResult)?.failureDetail ?: current.failureDetail,
                                sources = (current.sources + sources).distinctBy { it.url }.sortedBy { it.index },
                                status = mergeStatus(current.status, status),
                                sourcesByCall = current.sourcesByCall + callSources,
                                previousRounds = previousRounds,
                            )
                        } else {
                            val key = if (deep) {
                                uniqueKey("deep-search-${block.id.ifBlank { (searchSeq++).toString() }}")
                            } else {
                                uniqueKey("search-${block.kind.ifBlank { (searchSeq++).toString() }}")
                            }
                            steps += TimelineStep.Search(
                                failureDetail = (result as? ReplyBlock.SearchResult)?.failureDetail,
                                key = key,
                                kind = block.kind,
                                queries = block.queries,
                                sources = sources,
                                status = status,
                                sourcesByCall = mapOf(callSources),
                            )
                            if (!deep) searchIndexByKind[block.kind] = steps.lastIndex
                        }
                    }

                    "open_page", "read_link" -> {
                        val fetched = result as? ReplyBlock.FetchResult
                        val url = block.url.ifBlank { fetched?.url.orEmpty() }
                        val page = PageRef(
                            url = url,
                            title = fetched?.title?.takeIf { it.isNotBlank() } ?: url,
                            failed = status == ToolStatus.FAILED,
                        )
                        if (block.action == "read_link") {
                            // 读链接只展示进行态：结果仍留着回传，但成功后界面上不占位
                            if (status == ToolStatus.WIP) {
                                val last = steps.lastOrNull() as? TimelineStep.ReadLink
                                if (last != null) {
                                    steps[steps.lastIndex] = last.copy(links = last.links + page)
                                } else {
                                    val key = uniqueKey("readlink-${block.id.ifBlank { (readLinkSeq++).toString() }}")
                                    steps += TimelineStep.ReadLink(key = key, links = listOf(page))
                                }
                            }
                        } else {
                            flushPreamble()
                            val isActive = status == ToolStatus.WIP
                            val last = steps.lastOrNull() as? TimelineStep.Open
                            if (last != null) {
                                steps[steps.lastIndex] = last.copy(
                                    pages = last.pages + page,
                                    active = last.active || isActive,
                                )
                            } else {
                                val key = uniqueKey("open-${block.id.ifBlank { (openSeq++).toString() }}")
                                steps += TimelineStep.Open(key = key, pages = listOf(page), active = isActive)
                            }
                        }
                    }

                    "find_in_page" -> {
                        flushPreamble()
                        val item = PatternRef(block.pattern, status == ToolStatus.FAILED)
                        val isActive = status == ToolStatus.WIP
                        val last = steps.lastOrNull() as? TimelineStep.Find
                        if (last != null) {
                            steps[steps.lastIndex] = last.copy(
                                patterns = last.patterns + item,
                                active = last.active || isActive,
                            )
                        } else {
                            val key = uniqueKey("find-${block.id.ifBlank { (findSeq++).toString() }}")
                            steps += TimelineStep.Find(key = key, patterns = listOf(item), active = isActive)
                        }
                    }
                }
            }

            // 结果块本身不产生步骤：它挂在对应的调用块上
            is ReplyBlock.SearchResult -> returnedSearchIds += block.toolUseId
            is ReplyBlock.FetchResult -> Unit
        }
    }

    return TimelinePrefix(
        steps = steps,
        thinkingMillis = totalThinkingMillis(prefixBlocks, streaming),
        unflushedPending = pending,
        registry = registry,
    )
}

/**
 * 推导整个视图。
 *
 * [streaming] 只影响"进行态"的判定：流还没结束时，缺少结果的工具块算 `WIP`，
 * 结束后一律算 `FAILED`（服务端没给结果就是失败了，不能永远转圈）。
 */
internal fun buildTimelineView(blocks: List<ReplyBlock>, streaming: Boolean): TimelineView {
    val (prefixBlocks, tailText) = splitTimelineBlocks(blocks)
    return buildTimelinePrefix(prefixBlocks, streaming).withTailText(tailText)
}

/**
 * 思考总用时（毫秒）。各思考块用时之和；有块缺少起止时刻时返回 null
 * —— 那样只能显示「已深度思考」而不能给秒数，给一个编的数是骗人。
 */
internal fun totalThinkingMillis(blocks: List<ReplyBlock>, streaming: Boolean): Long? {
    val thinking = blocks.filterIsInstance<ReplyBlock.Thinking>()
    if (thinking.isEmpty()) return null
    var total = 0L
    thinking.forEach { block ->
        val start = block.startedAt ?: return null
        total += (block.endedAt ?: if (streaming) System.currentTimeMillis() else start) - start
    }
    return total.coerceAtLeast(0)
}

/** 把若干文本块拼成一段 markdown，引用处插入角标。 */
private fun joinText(
    blocks: List<ReplyBlock.Text>,
    registry: SourceRegistry,
    withMarkers: Boolean,
): String {
    val out = StringBuilder()
    blocks.forEach { block ->
        val indexes = block.citations.mapNotNull { registry.addCitation(it.url, it.title) }.distinct()
        if (!withMarkers || indexes.isEmpty()) {
            out.append(block.text)
        } else {
            // 引用挂在**块尾**，但块尾常带换行 —— 角标要插在换行之前；表格行要插在收尾 `|` 之前避免破坏表格
            val trimmed = block.text.trimEnd()
            val trailing = block.text.substring(trimmed.length)
            out.append(trimmed)
            val lineStart = out.lastIndexOf("\n") + 1
            val lastLine = out.substring(lineStart).trimStart()
            val marks = indexes.joinToString("") { citationMark(it) }
            when {
                lineStart > 0 && '|' in lastLine && TableDivider.matches(lastLine) -> {
                    // A badge in the delimiter row turns the whole table into prose. Cite its header instead.
                    var end = lineStart - 1
                    while (end > 0 && out[end - 1] in " \t\r") end--
                    if (end > 0 && out[end - 1] == '|') end--
                    out.insert(end, marks)
                }
                lastLine.startsWith("|") && lastLine.endsWith("|") -> out.insert(out.length - 1, marks)
                else -> out.append(marks)
            }
            out.append(trailing)
        }
    }
    return out.toString()
}

private val TableDivider = Regex("""\|?\s*:?-+:?\s*(?:\|\s*:?-+:?\s*)*\|?""")

/**
 * 正文里的引用角标：`[ⁿ](#cite-N)`。
 *
 * 先写成**页内锚点**而不是真实 URL，因为 markdown 的链接目标遇到 `)`、空格、中文
 * 会被截断，一次搜索就能把整段正文的排版搞乱。真正的 URL 在渲染前由
 * [resolveCitationLinks] 核验编号并换成可点击的下标按钮。
 */
internal fun citationMark(index: Int): String = "[${superscript(index)}](#cite-$index)"

private fun List<ReplyBlock>.startsWebSourceNumbering(): Boolean = any { block ->
    when (block) {
        is ReplyBlock.SearchResult, is ReplyBlock.FetchResult, is ReplyBlock.ToolUse -> true
        is ReplyBlock.Text -> block.citations.isNotEmpty()
        is ReplyBlock.Thinking -> false
    }
}

internal fun needsPreviousWebSources(answer: String, blocks: List<ReplyBlock>, streaming: Boolean): Boolean =
    !streaming && !blocks.startsWebSourceNumbering() &&
        ("#cite-" in answer || NumericWebCitation.containsMatchIn(answer))

/** Numbering restarts on each search. Even an unsuccessful search ends the previous set. */
internal fun previousWebSourceBlocks(messages: List<UiMessage>, beforeIndex: Int): List<ReplyBlock> {
    for (index in minOf(beforeIndex, messages.size) - 1 downTo 0) {
        val message = messages[index]
        if (message.role == MessageRole.ASSISTANT && message.timeline.startsWebSourceNumbering()) {
            return message.timeline
        }
    }
    return emptyList()
}

/** Only actual returned sources can become citation buttons. Keep code and authored links intact. */
internal fun resolveCitationLinks(markdown: String, sources: List<SourceRef>): String {
    if (sources.isEmpty()) return markdown
    val hasCiteAnchor = "#cite-" in markdown
    val hasBracket = '[' in markdown || '【' in markdown
    if (!hasCiteAnchor && !hasBracket) return markdown
    val numericMatches = if (hasBracket) NumericWebCitation.findAll(markdown).toList() else emptyList()
    if (!hasCiteAnchor && numericMatches.isEmpty()) return markdown
    val byIndex = sources.mapNotNull { source -> normalizeWebSourceUrl(source.url)?.let { source.index to it } }.toMap()
    if (byIndex.isEmpty()) return markdown
    fun badge(index: Int): String? = byIndex[index]?.let {
        "[\u202F$index\u202F](${escapeHref(it)})"
    }
    if (!hasCiteAnchor && numericMatches.none { match ->
            val rawBody = (match.groups[1] ?: match.groups[2] ?: match.groups[3] ?: match.groups[4])!!.value
            val cleaned = CitationPrefix.replaceFirst(Normalizer.normalize(rawBody, Normalizer.Form.NFKC).trim(), "").trim()
            val parts = cleaned.split(CitationSeparator)
            parts.isNotEmpty() && parts.all { it.trim().toIntOrNull()?.let(byIndex::containsKey) == true }
        }
    ) return markdown

    val context = MarkdownScanCache.get(markdown)
    val formulas = context.mathSourceRanges()
    val gfm = context.protectionData()
    val defined = if (gfm.linkDefinitions.isEmpty()) emptySet() else buildSet {
        for (def in gfm.linkDefinitions) {
            val label = def.label
            if (label != null && formulas.none { def.range.first in it }) add(label)
        }
    }
    val protected = ArrayList<IntRange>(formulas.size + gfm.baseProtectedRanges.size + gfm.fullRefLinks.size)
    protected.addAll(formulas)
    protected.addAll(gfm.baseProtectedRanges)
    if (defined.isNotEmpty()) {
        for ((range, label) in gfm.fullRefLinks) {
            if (label in defined) protected.add(range)
        }
    }
    val replacements = mutableListOf<Triple<Int, Int, String>>()
    if (hasCiteAnchor) {
        for (linkRange in gfm.inlineLinks) {
            if (formulas.any { linkRange.first in it }) continue
            val value = markdown.substring(linkRange.first, linkRange.last + 1)
            val match = CitationAnchor.matchEntire(value) ?: continue
            match.groupValues[1].toIntOrNull()?.let { index ->
                badge(index)?.let { replacements += Triple(linkRange.first, linkRange.last + 1, it) }
            }
        }
    }
    // Respect numeric Markdown reference definitions, even when the author used a shortcut link.
    // Models cite as [1], [1, 3], [1; 3], [[1]], [citation:1], [来源：1], 【1】 or 【1、3】;
    // numbers must still resolve to real returned sources.
    numericMatches.forEach { match ->
        if (protected.any { match.range.first in it }) return@forEach
        val halfWidth = match.groups[1] != null || match.groups[3] != null
        val rawBody = (match.groups[1] ?: match.groups[2] ?: match.groups[3] ?: match.groups[4])!!.value
        if (halfWidth) {
            // [1] may be a markdown shortcut reference when the author defined it, and \[1] is escaped.
            if (rawBody.trim().lowercase(Locale.ROOT) in defined) return@forEach
            val next = markdown.getOrNull(match.range.last + 1)
            if (next == '(') return@forEach
            var slash = match.range.first - 1
            while (slash >= 0 && markdown[slash] == '\\') slash--
            if ((match.range.first - 1 - slash) % 2 == 1) return@forEach
        }
        val cleaned = CitationPrefix.replaceFirst(Normalizer.normalize(rawBody, Normalizer.Form.NFKC).trim(), "").trim()
        val indexes = cleaned.split(CitationSeparator).map { it.trim().toIntOrNull() ?: return@forEach }
        // All-or-nothing: a list that mixes real and unknown numbers is prose, not a citation.
        val badges = indexes.distinct().map { badge(it) ?: return@forEach }
        replacements += Triple(match.range.first, match.range.last + 1, badges.joinToString(""))
    }
    if (replacements.isEmpty()) return markdown
    return buildString {
        var start = 0
        replacements.sortedBy { it.first }.forEach { (from, until, value) ->
            append(markdown, start, from)
            append(value)
            start = until
        }
        append(markdown, start, markdown.length)
    }
}

private val CitationAnchor = Regex("""\[[^\]]*]\(#cite-(\d+)\)""")
private const val CitationGap = """[\t\p{Zs}]*"""
private const val CitationNumbers = """[0-9０-９]+(?:$CitationGap[,，、;；]$CitationGap[0-9０-９]+)*"""
private const val CitationBody = """$CitationGap((?:(?:citation|cite|来源|网页|参考)$CitationGap[:：=]?$CitationGap)?$CitationNumbers)$CitationGap"""
internal val NumericWebCitation = Regex(
    """\[\[$CitationBody]]|【【$CitationBody】】|\[$CitationBody]|【$CitationBody】""",
    RegexOption.IGNORE_CASE,
)
private val CitationPrefix = Regex("""^(?:citation|cite|来源|网页|参考)\s*[:：=]?\s*""", RegexOption.IGNORE_CASE)
private val CitationSeparator = Regex("""\s*[,，、;；]\s*""")

private fun escapeHref(url: String): String {
    // The authority may contain an IPv6 literal. Only the path, query and fragment need Markdown escaping.
    val path = url.indexOf('/', url.indexOf("://") + 3)
    return url.substring(0, path) + url.substring(path)
        .replace("(", "%28")
        .replace(")", "%29")
        .replace("|", "%7C")
        .replace("<", "%3C")
        .replace(">", "%3E")
        .replace("[", "%5B")
        .replace("]", "%5D")
        .replace("\"", "%22")
        .replace("\\", "%5C")
}

/** 上标数字，任意位。不用 `[1]` 是因为它会和 markdown 链接语法打架。 */
internal fun superscript(value: Int): String =
    value.toString().map { digit -> "⁰¹²³⁴⁵⁶⁷⁸⁹"[digit - '0'] }.joinToString("")

private fun statusOf(result: Any?, streaming: Boolean): ToolStatus = when {
    result == null -> if (streaming) ToolStatus.WIP else ToolStatus.FAILED
    result is ReplyBlock.SearchResult -> if (result.failed) ToolStatus.FAILED else ToolStatus.DONE
    result is ReplyBlock.FetchResult -> if (result.failed) ToolStatus.FAILED else ToolStatus.DONE
    else -> ToolStatus.DONE
}

private fun mergeStatus(a: ToolStatus, b: ToolStatus): ToolStatus = when {
    a == ToolStatus.WIP || b == ToolStatus.WIP -> ToolStatus.WIP
    a == ToolStatus.FAILED && b == ToolStatus.FAILED -> ToolStatus.FAILED
    else -> ToolStatus.DONE
}

/** 来源登记：同一 URL 只编号一次，编号按首次出现顺序。 */
internal class SourceRegistry private constructor(
    val list: MutableList<SourceRef>,
    private val indexByUrl: MutableMap<String, Int>,
    private val firstUrlByNormalized: MutableMap<String, String>,
    private val explicitSiteName: MutableList<Boolean>,
) {
    constructor() : this(
        list = mutableListOf(),
        indexByUrl = mutableMapOf(),
        firstUrlByNormalized = mutableMapOf(),
        explicitSiteName = mutableListOf(),
    )

    fun copy(): SourceRegistry = SourceRegistry(
        list = list.toMutableList(),
        indexByUrl = indexByUrl.toMutableMap(),
        firstUrlByNormalized = firstUrlByNormalized.toMutableMap(),
        explicitSiteName = explicitSiteName.toMutableList(),
    )

    fun add(source: WebSource): Int {
        indexByUrl[source.url]?.let { at ->
            // 同一网页可能先被打开、或先返回不完整元数据；后到的补齐，不覆盖已有信息
            val existing = list[at]
            val incomingTitle = source.title?.trim()?.takeIf { it.isNotEmpty() }
            val nextTitle = if (existing.title != existing.url || incomingTitle == null) existing.title else incomingTitle
            val incomingSite = source.siteName?.trim()?.takeIf { it.isNotEmpty() }
            val nextSite = if (explicitSiteName[at] || incomingSite == null) {
                existing.siteName
            } else {
                explicitSiteName[at] = true
                incomingSite
            }
            val nextSnippet = existing.snippet ?: source.snippet?.trim()?.takeIf { it.isNotEmpty() }
            val nextIcon = existing.siteIcon ?: source.siteIcon?.trim()?.takeIf { it.isNotEmpty() }
            val nextAge = existing.pageAge ?: source.pageAge
            if (nextTitle != existing.title || nextSite != existing.siteName ||
                nextSnippet != existing.snippet || nextIcon != existing.siteIcon || nextAge != existing.pageAge
            ) {
                list[at] = existing.copy(
                    title = nextTitle,
                    siteName = nextSite,
                    snippet = nextSnippet,
                    siteIcon = nextIcon,
                    pageAge = nextAge,
                )
            }
            return existing.index
        }
        val explicitSite = source.siteName?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedSite = explicitSite ?: siteNameOf(source.url)
        val ref = SourceRef(
            index = list.size + 1,
            url = source.url,
            title = source.title?.trim()?.takeIf { it.isNotEmpty() } ?: source.url,
            siteName = resolvedSite,
            snippet = source.snippet?.trim()?.takeIf { it.isNotEmpty() },
            siteIcon = source.siteIcon?.trim()?.takeIf { it.isNotEmpty() },
            pageAge = source.pageAge,
        )
        indexByUrl[source.url] = list.size
        explicitSiteName += (explicitSite != null)
        normalizeWebSourceUrl(source.url)?.let { firstUrlByNormalized.putIfAbsent(it, source.url) }
        list += ref
        return ref.index
    }

    /** 只带 url 与标题的引用（正文角标只要这两项）。 */
    fun addCitation(url: String, title: String?): Int? {
        val normalized = normalizeWebSourceUrl(url) ?: return null
        // Tool-returned indices are part of the model's [N] protocol; keep them even when URLs are equivalent.
        val registered = if (url in indexByUrl) url else firstUrlByNormalized[normalized] ?: url
        return add(WebSource(url = registered, title = title))
    }

    fun refFor(source: WebSource): SourceRef {
        add(source)
        return list[indexByUrl.getValue(source.url)]
    }
}

/** 轻量线程安全 LRU，纯 JVM 可单测，避免流式/重绘反复做 URI 与 HttpUrl 解析。 */
internal class BoundedLruCache<K, V>(private val maxEntries: Int = 512) {
    private val map = object : LinkedHashMap<K, V>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun getOrPut(key: K, compute: (K) -> V): V {
        if (map.containsKey(key)) {
            @Suppress("UNCHECKED_CAST")
            return map[key] as V
        }
        val value = compute(key)
        map[key] = value
        return value
    }
}

private val SiteNameCache = BoundedLruCache<String, String>(512)

/** 站点名兜底：注册域名去掉 `www.`。 */
internal fun siteNameOf(url: String): String = SiteNameCache.getOrPut(url) {
    runCatching {
        java.net.URI(url).host.orEmpty().removePrefix("www.")
    }.getOrDefault("").ifBlank {
        url.trim().toHttpUrlOrNull()?.host.orEmpty().removePrefix("www.")
    }
}
