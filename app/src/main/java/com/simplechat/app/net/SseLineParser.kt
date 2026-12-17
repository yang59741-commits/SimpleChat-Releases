package com.simplechat.app.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * SSE 行解析器。
 *
 * 刻意做成**纯函数、无 IO**：SSE 是整条链路里最容易出边界问题的一环
 * （心跳、注释、分片、脏数据、`[DONE]`、流中错误对象），
 * 抽出来才能用单测穷举，而不是靠联调碰运气。见 `SseLineParserTest`。
 */
internal class SseLineParser(private val json: Json) {

    private val gatewayRequestId by lazy { java.util.UUID.randomUUID().toString() }
    private val sourceIndexes = mutableMapOf<String, Int>()
    private val receivedSources = linkedMapOf<String, WebSource>()
    private val toolIndexesById = mutableMapOf<String, Int>()
    private val seenToolIndexes = mutableSetOf<Int>()
    private val sourcesByTool = mutableMapOf<String, LinkedHashSet<String>>()

    var requestCacheUsage = StreamEvent.RequestCacheUsage()
        private set
    var malformedTail = false
        private set

    sealed interface Result {
        /** 解析出若干事件。 */
        data class Events(val events: List<StreamEvent>, val finishReason: String? = null) : Result

        /** 收到 `[DONE]`，流正常结束。 */
        data object Done : Result

        /** 空行、心跳注释、未知字段 —— 忽略。 */
        data object Ignore : Result
    }

    fun parse(line: String): Result {
        // 空行
        if (line.isEmpty()) return Result.Ignore
        // SSE 注释/心跳，例如 ": keep-alive"
        if (line.startsWith(":")) return Result.Ignore
        // 只处理 data 字段；event: / id: / retry: 本项目不使用
        if (!line.startsWith(DATA_PREFIX)) return Result.Ignore

        val data = line.substring(DATA_PREFIX.length).trim()
        if (data.isEmpty()) return Result.Ignore
        if (data == DONE) return Result.Done

        return parseEvent("", data)
    }

    internal fun parseEvent(event: String, data: String): Result {
        if (data.trim() == DONE) return Result.Done
        if (data.isBlank()) return Result.Ignore
        val element = try { json.parseToJsonElement(data) } catch (_: kotlinx.serialization.SerializationException) {
            malformedTail = true
            return Result.Events(emptyList())
        }
        malformedTail = false
        val root = element as? JsonObject
        val choice = (root?.get("choices") as? kotlinx.serialization.json.JsonArray)?.firstOrNull() as? JsonObject
        val finishReason = (choice?.get("finish_reason") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        return Result.Events(decode(element, event), finishReason)
    }

    private fun gatewayToolId(obj: JsonObject?): String {
        val id = (obj?.get("tool_call_id") as? JsonPrimitive)?.contentOrNull ?: "sse-search"
        return "$gatewayRequestId/$id"
    }

    private fun gatewayResult(id: String, failed: Boolean = false): ReplyBlock.SearchResult {
        val sources = sourcesByTool[id].orEmpty().map(receivedSources::getValue)
        return ReplyBlock.SearchResult(id, "web_search", sources, failed,
            GatewaySourceOrder(gatewayRequestId, sources.map { sourceIndexes.getValue(it.url) }))
    }

    /** 解析一段 JSON 负载。脏数据静默丢弃，绝不因为一行坏数据中断整条流。 */
    private fun decode(element: kotlinx.serialization.json.JsonElement, event: String): List<StreamEvent> {
        val eventType = event.ifBlank { ((element as? JsonObject)?.get("type") as? JsonPrimitive)?.contentOrNull.orEmpty() }
        if (eventType == "content") {
            val value = element as? JsonPrimitive ?: (element as? JsonObject)?.let { it["content"] ?: it["text"] } as? JsonPrimitive
            return value?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { listOf(StreamEvent.Content(it)) }.orEmpty()
        }
        if (eventType == "sources") {
            val obj = element as? JsonObject
            val raw = obj?.get("sources") ?: element ?: return emptyList()
            val id = gatewayToolId(obj)
            val sources = sourcesByTool.getOrPut(id) { linkedSetOf() }
            val batch = runCatching { json.decodeFromJsonElement<List<WebSource>>(raw) }.getOrNull()
            for (source in batch.orEmpty()) {
                val url = source.url.toHttpUrlOrNull() ?: continue
                if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty()) continue
                sourceIndexes.getOrPut(source.url) { sourceIndexes.size + 1 }
                receivedSources[source.url] = receivedSources[source.url]?.fillMissingFrom(source) ?: source
                sources += source.url
            }
            return listOf(
                StreamEvent.BlockStart(0, ReplyBlock.ToolUse(id, "web_search", "web_search", "search")),
                StreamEvent.BlockStart(1, gatewayResult(id)),
            )
        }
        val obj = element as? JsonObject ?: return emptyList()

        // 必须先判错误对象：ChatChunkDto 开了 ignoreUnknownKeys，
        // 会把 {"error":{...}} 成功解析成一个空 choices 的 chunk，
        // 从而让错误被静默吞掉。
        extractErrorMessage(obj)?.let { return listOf(streamError(obj, it)) }

        if (eventType == "status") {
            val status = (obj["status"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val id = gatewayToolId(obj)
            val query = (obj["query"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val tool = StreamEvent.BlockStart(0, ReplyBlock.ToolUse(id, "web_search", "web_search", "search", listOf(query)))
            return when (status) {
                "searching", "search", "web_search" -> listOf(tool)
                "completed", "failed", "empty" -> listOf(tool,
                    StreamEvent.BlockStart(1, gatewayResult(id, failed = status == "failed")))
                else -> emptyList()
            }
        }

        val chunk = runCatching {
            json.decodeFromJsonElement(ChatChunkDto.serializer(), obj)
        }.getOrNull() ?: return emptyList()

        val events = mutableListOf<StreamEvent>()

        chunk.choices.firstOrNull()?.delta?.let { delta ->
            delta.reasoningContent
                ?.takeIf { it.isNotEmpty() }
                ?.let { events += StreamEvent.Reasoning(it) }
            delta.content
                ?.takeIf { it.isNotEmpty() }
                ?.let { events += StreamEvent.Content(it) }
            // Some relays omit the index even when they return several tool calls in one chunk.
            delta.toolCalls.mapNotNullTo(seenToolIndexes) { it.index }
            for (call in delta.toolCalls) {
                val id = call.id?.takeIf { it.isNotBlank() }
                val index = when {
                    call.index != null -> call.index
                    id != null -> toolIndexesById[id] ?: (0..15).firstOrNull { it !in seenToolIndexes }
                    seenToolIndexes.size <= 1 -> seenToolIndexes.firstOrNull() ?: 0
                    else -> null
                }
                if (index == null || index !in 0..15) {
                    events += StreamEvent.Error("无法确定工具调用分片的归属，请重试。", retryable = true)
                    break
                }
                seenToolIndexes += index
                if (id != null) toolIndexesById[id] = index
                events += StreamEvent.ToolCallDelta(call.copy(index = index))
            }
        }

        chunk.usage?.let {
            val hits = it.cacheHitTokens ?: it.promptDetails?.cachedTokens
            requestCacheUsage = StreamEvent.RequestCacheUsage(
                it.promptTokens ?: requestCacheUsage.promptTokens,
                hits ?: requestCacheUsage.cacheHitTokens,
            )
            events += StreamEvent.Usage(
                promptTokens = it.promptTokens ?: 0,
                completionTokens = it.completionTokens,
                cacheHitTokens = hits,
            )
        }

        return events
    }

    private fun extractErrorMessage(obj: JsonObject): String? =
        (obj["error"] as? JsonObject)
            ?.get("message")
            ?.let { it as? JsonPrimitive }
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }

    /** 从非 2xx 响应体里提取可读错误信息。 */
    fun parseErrorMessage(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val obj = runCatching { json.parseToJsonElement(raw) }.getOrNull() as? JsonObject
        return obj?.let { extractErrorMessage(it) } ?: raw.take(MAX_RAW_ERROR_LENGTH)
    }

    private companion object {
        const val DATA_PREFIX = "data:"
        const val DONE = "[DONE]"
        const val MAX_RAW_ERROR_LENGTH = 300
    }
}

/** SSE fields are framed by blank lines; UTF-8 byte fragmentation is handled by Okio. */
internal class SseEventReader(private val parser: SseLineParser) {
    private var event = ""
    private val data = mutableListOf<String>()

    fun accept(line: String?): SseLineParser.Result {
        if (line == null || line.isEmpty()) {
            val result = parser.parseEvent(event, data.joinToString("\n"))
            event = ""
            data.clear()
            return result
        }
        if (line.startsWith(":")) return SseLineParser.Result.Ignore
        val field = line.substringBefore(':')
        val value = line.substringAfter(':', "").removePrefix(" ")
        when (field) {
            "event" -> event = value
            "data" -> data += value
        }
        return SseLineParser.Result.Ignore
    }
}

/** Fill omissions without changing an already assigned citation or replacing its first evidence. */
internal fun WebSource.fillMissingFrom(other: WebSource): WebSource = copy(
    title = title?.takeUnless { it.isBlank() || it == url } ?: other.title ?: title,
    siteName = siteName?.takeUnless { it.isBlank() } ?: other.siteName,
    siteIcon = siteIcon?.takeUnless { it.isBlank() } ?: other.siteIcon,
    snippet = snippet?.takeUnless { it.isBlank() } ?: other.snippet,
    pageAge = pageAge?.takeUnless { it.isBlank() } ?: other.pageAge,
    imageUrl = imageUrl?.takeUnless { it.isBlank() } ?: other.imageUrl,
)
