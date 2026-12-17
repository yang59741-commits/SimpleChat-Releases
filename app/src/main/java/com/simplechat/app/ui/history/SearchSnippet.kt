package com.simplechat.app.ui.history

import com.simplechat.app.ui.chat.AlieStickers

private val SearchWhitespace = Regex("\\s+")

internal fun searchTerms(query: String): List<String> =
    if (query.isBlank()) emptyList() else query.trim().split(SearchWhitespace).distinctBy { it.lowercase() }

/**
 * 从消息正文里取一段**围绕关键词**的窗口，给搜索结果行用。
 *
 * 为什么是「围绕关键词取」而不是「取开头 N 个字」：
 * 整条消息可能几千字，全显示会撑爆结果行；而只取开头的话，
 * 关键词在中后段时结果行里根本看不见它 —— 用户会以为搜错了。
 *
 * 抽成纯函数是为了能单测：中文按字符切、大小写不敏感、
 * 关键词恰好在开头/结尾，这几个都是很容易写错的地方。
 */
internal fun snippetAround(
    content: String,
    query: String,
    /** 关键词两侧各保留多少个字符。 */
    radius: Int = 24,
): String {
    // 换行会把结果行撑成两行，先压平
    val flat = content.replace(SearchWhitespace, " ").trim()
    if (query.isBlank()) return flat.take(radius * 2)

    val (at, length) = searchTerms(query).mapNotNull { term ->
        val position = flat.indexOf(term, ignoreCase = true)
        if (position < 0) null else position to term.length
    }.minByOrNull { it.first } ?: return flat.take(radius * 2)

    val start = (at - radius).coerceAtLeast(0)
    val end = (at + length + radius).coerceAtMost(flat.length)

    return buildString {
        if (start > 0) append('…')
        append(flat, start, end)
        if (end < flat.length) append('…')
    }
}

private val SnippetMarkdownLink = Regex("""\[([^\]\n]+)]\([^)\n]+\)""")
private val SnippetMarkdownLinePrefix = Regex("""(?m)^\s{0,3}(?:#{1,6}\s+|>\s+|[-*+]\s+)""")
private val SnippetMarkdownFence = Regex("""(?m)^\s*```[\w+-]*\s*$""")
private val SnippetMarkdownEmphasis = Regex("""\*\*|__|~~|`""")

/**
 * 去掉搜索预览片段中常见的 Markdown 语法符号（加粗、行内代码、链接地址、标题井号等），
 * 让结果行像自然文本而非源码。
 */
internal fun stripMarkdownForSnippet(text: String): String = text
    .replace(SnippetMarkdownLink, "$1")
    .replace(SnippetMarkdownFence, "")
    .replace(SnippetMarkdownLinePrefix, "")
    .replace(SnippetMarkdownEmphasis, "")

/**
 * 结果行是否值得显示片段。
 *
 * 只有标题命中时 [com.simplechat.app.db.ConversationSearchHit.snippet] 是 null；
 * 退化成"片段就是标题开头"没有意义，不如不显示。
 */
internal fun snippetForDisplay(
    snippet: String?,
    query: String,
    radius: Int = 24,
): String? {
    if (snippet.isNullOrBlank()) return null
    val raw = AlieStickers.previewText(snippet)
    val cleaned = stripMarkdownForSnippet(raw)
    // 若用户搜的正好是 Markdown 符号本身，清洗后匹配丢失则回落原文，保证命中高亮不丢
    val display = if (searchTerms(query).any {
            !cleaned.contains(it, ignoreCase = true) && raw.contains(it, ignoreCase = true)
        }) {
        raw
    } else {
        cleaned
    }
    return snippetAround(display, query, radius)
}
