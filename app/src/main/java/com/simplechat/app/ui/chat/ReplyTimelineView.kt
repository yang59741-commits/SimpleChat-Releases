package com.simplechat.app.ui.chat

import com.simplechat.app.chat.isReceiptCarrierBlock
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.WebSource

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
