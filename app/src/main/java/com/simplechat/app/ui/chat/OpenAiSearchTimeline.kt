package com.simplechat.app.ui.chat

import com.simplechat.app.chat.isReceiptCarrierBlock
import com.simplechat.app.net.ReplyBlock

/**
 * OpenAI 通道搜索时间线组装器：
 * 把工具调用前输出的说明文字记录为置于 [ReplyBlock.ToolUse] 之前的 [ReplyBlock.Text]（供
 * `splitTimelineBlocks` 归入 `TimelineStep.Preamble`），仅把工具调用之后的正文放在末尾，
 * 避免 Turn-0 开场白在搜索尚未完成时就提前触发 `timeline.hasAnswer = true`。
 */
internal class OpenAiSearchTimeline(prefix: UiMessage? = null) {
    private val prefixNonReceipt = prefix?.timeline.orEmpty().filterNot(::isReceiptCarrierBlock)
    private val prefixSearchEnd = prefixNonReceipt.indexOfLast { it is ReplyBlock.ToolUse || it is ReplyBlock.SearchResult }
    private val searchBlocks: MutableList<ReplyBlock> = if (prefixSearchEnd < 0) {
        mutableListOf()
    } else {
        prefixNonReceipt.subList(0, prefixSearchEnd + 1)
            .filter { it is ReplyBlock.ToolUse || it is ReplyBlock.SearchResult || it is ReplyBlock.Text }
            .toMutableList()
    }
    private val postToolText = StringBuilder(
        when {
            prefix == null -> ""
            prefixSearchEnd < 0 -> prefix.content
            else -> prefixNonReceipt.drop(prefixSearchEnd + 1)
                .filterIsInstance<ReplyBlock.Text>()
                .joinToString("") { it.text }
                .ifEmpty { if (searchBlocks.none { it is ReplyBlock.Text }) prefix.content else "" }
        },
    )

    val hasSearchBlocks: Boolean get() = searchBlocks.isNotEmpty()

    fun appendContent(delta: String) {
        if (delta.isNotEmpty()) postToolText.append(delta)
    }

    fun recordSearchBlock(block: ReplyBlock): Int? {
        if (block !is ReplyBlock.ToolUse && block !is ReplyBlock.SearchResult) return null
        val at = searchBlocks.indexOfFirst { existing ->
            when (block) {
                is ReplyBlock.ToolUse -> existing is ReplyBlock.ToolUse && existing.id == block.id
                is ReplyBlock.SearchResult -> existing is ReplyBlock.SearchResult && existing.toolUseId == block.toolUseId
            }
        }
        if ((block is ReplyBlock.ToolUse && at < 0) || (block is ReplyBlock.SearchResult && searchBlocks.isEmpty())) {
            val preamble = postToolText.toString()
            if (preamble.isNotEmpty()) {
                if (preamble.isNotBlank()) searchBlocks += ReplyBlock.Text(preamble)
                postToolText.clear()
            }
        }
        if (at < 0) {
            searchBlocks += block
        } else {
            val previous = searchBlocks[at]
            searchBlocks[at] = when (block) {
                is ReplyBlock.ToolUse -> if (previous is ReplyBlock.ToolUse && block.queries.all { it.isBlank() }) {
                    block.copy(queries = previous.queries)
                } else block
                // A completion status after sources must not erase the source list.
                is ReplyBlock.SearchResult -> if (previous is ReplyBlock.SearchResult &&
                    previous.results.isNotEmpty() && block.results.isEmpty() && !block.failed) previous else block
            }
        }
        return if (block is ReplyBlock.SearchResult) {
            searchBlocks.asSequence()
                .filterIsInstance<ReplyBlock.SearchResult>()
                .flatMap { it.results.asSequence() }
                .map { it.url }
                .distinct()
                .count()
        } else null
    }

    fun buildBlocks(
        reasoning: String?,
        startedAt: Long?,
        endedAt: Long?,
        allowStickers: Boolean = true,
        streaming: Boolean = true,
        prefixLength: Int = 0,
    ): List<ReplyBlock> {
        if (searchBlocks.isEmpty()) return emptyList()
        val tail = postToolText.toString()
        val raw = buildList {
            addAll(searchBlocks)
            if (!reasoning.isNullOrBlank()) {
                add(ReplyBlock.Thinking(thinking = reasoning, startedAt = startedAt, endedAt = endedAt))
            }
            if (tail.isNotEmpty()) {
                add(ReplyBlock.Text(tail))
            }
        }
        if (!allowStickers && raw.any { it is ReplyBlock.Text && AlieStickers.mayContainSticker(it.text, streaming) }) {
            val texts = raw.filterIsInstance<ReplyBlock.Text>().map { it.text }
            val filtered = AlieStickers.withoutStickersInBlocks(texts, streaming, prefixLength)
            var index = 0
            return raw.map { if (it is ReplyBlock.Text) it.copy(text = filtered[index++]) else it }
        }
        return raw
    }
}
