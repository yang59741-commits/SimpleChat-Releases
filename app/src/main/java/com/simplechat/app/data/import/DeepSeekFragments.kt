package com.simplechat.app.data.import

import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.WebSource
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

import com.simplechat.app.data.import.DeepSeekHistory.ParsedMessage

internal object DeepSeekFragments {
    fun parsedMessage(message: JsonObject): ParsedMessage? {
        val number = message.long("id") ?: return null
        val request = StringBuilder()
        val response = StringBuilder()
        val template = StringBuilder()
        val thinks = ArrayList<Pair<String, Long>>()
        val images = ArrayList<String>()
        val missingFiles = ArrayList<String>()
        val fragments = message.arrOrEmpty("fragments")
        // Most imported messages have no tools and only need the ordinary content/reasoning fields.
        val timeline = if (fragments.any { it.str("type") in toolFragmentTypes }) ArrayList<ReplyBlock>() else null
        for ((index, fragment) in fragments.withIndex()) {
            timeline?.let { appendTimelineFragment(it, fragment, "archive-$number-$index") }
            when (fragment.str("type")) {
                "REQUEST" -> request.append(fragment.str("content").orEmpty())
                "RESPONSE" -> response.append(fragment.str("content").orEmpty())
                "TEMPLATE_RESPONSE" -> template.append(fragment.str("content").orEmpty())
                "THINK" -> thinks += fragment.str("content").orEmpty() to fragment.longOrZero("elapsed_secs")
                "FILE" -> fragment.arrOrEmpty("files").forEach { entry ->
                    if (entry.str("is_image") == "true") {
                        entry.str("export_path")?.let { images += it }
                    } else {
                        entry.str("file_name")?.takeIf(String::isNotBlank)?.let { missingFiles += it }
                    }
                }
            }
        }
        return ParsedMessage(
            number = number,
            parentNumber = message.long("parent_id"),
            role = message.str("role"),
            status = message.str("status"),
            insertedAt = message.str("inserted_at"),
            request = request.toString(),
            response = response.toString(),
            template = template.toString(),
            thinks = thinks,
            imagePaths = images,
            missingFiles = missingFiles,
            timeline = timeline.orEmpty(),
        )
    }

    private val toolFragmentTypes = setOf("TOOL_SEARCH", "TOOL_OPEN", "TOOL_FIND", "READ_LINK")

    private fun appendTimelineFragment(blocks: MutableList<ReplyBlock>, fragment: JsonObject, id: String) {
        val status = fragment.str("status")
        val failed = status == "FAILED" || status == "WIP"
        when (fragment.str("type")) {
            "THINK" -> blocks += ReplyBlock.Thinking(fragment.str("content").orEmpty())
            "RESPONSE", "TEMPLATE_RESPONSE" -> blocks += ReplyBlock.Text(fragment.str("content").orEmpty())
            "TOOL_SEARCH" -> {
                val kind = if (fragment.long("stage_id") != null) "deep_search" else "search"
                val queries = (fragment["queries"] as? JsonArray).orEmpty()
                    .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                blocks += ReplyBlock.ToolUse(id, "deepseek_web_search", kind, "search", queries = queries)
                val sources = fragment.arrOrEmpty("results").mapNotNull { result ->
                    val url = result.str("url")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                    WebSource(url, title = result.str("title"), siteName = result.str("site_name"),
                        siteIcon = result.str("site_icon"), snippet = result.str("snippet"), pageAge = result.str("published_at"))
                }
                blocks += ReplyBlock.SearchResult(id, kind, sources, failed)
            }
            "TOOL_OPEN" -> {
                val url = fragment.str("url").orEmpty()
                blocks += ReplyBlock.ToolUse(id, "deepseek_web_search", "deep_search", "open_page", url = url)
                blocks += ReplyBlock.FetchResult(id, "deep_search", url, fragment.str("title"),
                    publishedAt = fragment.str("published_at"), failed = failed)
            }
            "TOOL_FIND" -> {
                blocks += ReplyBlock.ToolUse(id, "deepseek_web_search", "deep_search", "find_in_page",
                    pattern = fragment.str("pattern").orEmpty())
                blocks += ReplyBlock.SearchResult(id, "deep_search", failed = failed || status == "NO_RESULT")
            }
            "READ_LINK" -> fragment.arrOrEmpty("results").forEachIndexed { index, result ->
                val linkId = "$id-$index"
                val url = result.str("url").orEmpty()
                blocks += ReplyBlock.ToolUse(linkId, "deepseek_read_url", "read_link", "read_link", url = url)
                blocks += ReplyBlock.FetchResult(linkId, "read_link", url, result.str("title"),
                    signature = result.str("signature"))
            }
        }
    }

    fun JsonObject.arrOrEmpty(key: String): List<JsonObject> =
        (this[key] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

    fun JsonObject.str(key: String): String? =
        runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

    fun JsonObject.long(key: String): Long? =
        runCatching { this[key]?.jsonPrimitive?.longOrNull }.getOrNull()

    private fun JsonObject.longOrZero(key: String): Long = long(key) ?: 0L

}
