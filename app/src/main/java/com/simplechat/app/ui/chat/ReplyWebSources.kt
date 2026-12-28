package com.simplechat.app.ui.chat

import com.simplechat.app.markdown.MarkdownScanCache
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.WebSource
import java.text.Normalizer
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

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
