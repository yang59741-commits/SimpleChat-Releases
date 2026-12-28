package com.simplechat.app.ui.chat

import com.simplechat.app.net.Citation
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.WebSource

internal object ReplyTimelineFixtures {
    fun text(value: String, vararg citations: Citation) =
        ReplyBlock.Text(value, citations.toList())

    fun searchUse(id: String = "t1", queries: List<String> = listOf("天气"), kind: String = "search") =
        ReplyBlock.ToolUse(id, "deepseek_web_search", kind, "search", queries)

    fun searchResult(
        id: String = "t1",
        urls: List<String> = listOf("https://a/1"),
        failed: Boolean = false,
        kind: String = "search",
    ) = ReplyBlock.SearchResult(
        toolUseId = id,
        kind = kind,
        results = if (failed) emptyList() else urls.map { WebSource(it, "标题 $it", "站点") },
        failed = failed,
    )
}
