package com.simplechat.app.net

import com.simplechat.app.net.WebSearchSession.SearchOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

/** Bounded local tool turns; ordinary chat remains one stream and history callbacks require permission. */
internal class SearchChatStream(
    private val search: (suspend (String) -> List<WebSource>)?,
    private val complete: (ChatRequestDto) -> Flow<StreamEvent>,
    private val historySearch: (suspend (HistoryQuery) -> String)? = null,
    private val historyRead: (suspend (HistoryReadQuery) -> String)? = null,
    private val memoryTools: MemoryTools? = null,
    private val terminalText: () -> String = { com.simplechat.app.data.Res.get(com.simplechat.app.R.string.net_tools_finished) },
    /** 不经检索也可直接阅读的会话（本轮记忆条目的来源会话）。 */
    private val historyReadable: () -> Collection<String> = { emptyList() },
    private val immersiveHistory: Boolean = false,
    private val historyDirectory: () -> Map<String, String> = { emptyMap() },
) {
    fun stream(request: ChatRequestDto): Flow<StreamEvent> = flow {
        val history = HistoryToolRunner(
            historySearch, historyRead, historyReadable, immersive = immersiveHistory, directory = historyDirectory,
        )
        val web = search?.let(::WebSearchSession)
        val messages = request.messages.toMutableList()
        val policy = listOf(
            if (web != null) WebSearchSession.SEARCH_POLICY else "",
            history.policy(),
            memoryTools?.policy.orEmpty(),
        ).map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")
        if (policy.isNotEmpty()) {
            val leadingSystems = mutableListOf<String>()
            while (messages.isNotEmpty() && messages.first().role == "system") {
                val removed = messages.removeAt(0)
                val existing = extractSystemText(removed.content).trim()
                if (existing.isNotEmpty()) leadingSystems += existing
            }
            val merged = (leadingSystems + policy).joinToString("\n\n")
            messages.add(0, OutMessageDto("system", MessageContent.text(merged)))
        }
        var blockIndex = 0
        // Keep the tool schema byte-identical across every turn so DeepSeek / OpenAI
        // prefix KV cache stays warm across tool rounds (and avoids DeepSeek DSML drift).
        val tools = buildList {
            if (web != null) add(WebSearchSession.SEARCH_TOOL)
            addAll(history.definitions(alwaysRead = true))
            addAll(memoryTools?.definitions.orEmpty())
        }
        val declaredNames = tools.mapNotNull { it.function["name"]?.jsonPrimitive?.content }.toSet()
        val memoryNames = memoryTools?.definitions.orEmpty()
            .mapNotNull { it.function["name"]?.jsonPrimitive?.content }.toSet()

        for (turn in 0..MAX_TOOL_TURNS) {
            val calls = sortedMapOf<Int, PendingCall>()
            val text = StringBuilder()
            val reasoning = StringBuilder()
            var failed = false
            var stopReason: String? = null
            complete(
                request.copy(
                    messages = messages.toList(),
                    tools = tools.takeIf { it.isNotEmpty() && turn < MAX_TOOL_TURNS },
                    toolChoice = when {
                        tools.isEmpty() -> null
                        turn == MAX_TOOL_TURNS -> null
                        else -> "auto"
                    },
                ),
            )
                .collect { event ->
                    when (event) {
                        is StreamEvent.ToolCallDelta -> {
                            val delta = event.delta
                            val index = delta.index?.takeIf { it in 0..15 }
                                ?: throw com.simplechat.app.data.AppTextException(com.simplechat.app.R.string.net_tool_count_limit)
                            val call = calls.getOrPut(index) { PendingCall() }
                            delta.id?.takeIf { it.isNotEmpty() }?.let {
                                if (call.id.isEmpty()) call.id.append(it)
                                else if (call.id.toString() != it) call.id.append(it)
                            }
                            delta.function?.name?.takeIf { it.isNotEmpty() }?.let {
                                if (call.name.isEmpty()) call.name.append(it)
                                else if (call.name.toString() != it) call.name.append(it)
                            }
                            delta.function?.arguments?.let { call.arguments.append(it) }
                            delta.extraContent?.let { call.extraContent = it }
                            if (call.arguments.length > 16384 || call.id.length > 256 || call.name.length > 256)
                                throw com.simplechat.app.data.AppTextException(com.simplechat.app.R.string.net_tool_data_limit)
                        }
                        is StreamEvent.Content -> { text.append(event.text); emit(event) }
                        is StreamEvent.Reasoning -> { reasoning.append(event.text); emit(event) }
                        StreamEvent.Done -> Unit
                        is StreamEvent.Stopped -> stopReason = event.reason
                        is StreamEvent.Error -> { failed = true; emit(event) }
                        else -> emit(event)
                    }
                }
            if (failed || calls.isEmpty()) {
                if (!failed && stopReason == "tool_calls") {
                    emit(StreamEvent.Error("工具调用未完整结束，请重试。", retryable = true))
                } else if (!failed && stopReason != null) emit(StreamEvent.Stopped(stopReason))
                emit(StreamEvent.Done)
                return@flow
            }
            val hasMemoryCalls = calls.values.any { pending -> pending.name.toString() in memoryNames }
            if (tools.isEmpty() || (stopReason != null && stopReason != "tool_calls") ||
                (hasMemoryCalls && (stopReason != "tool_calls" || calls.values.any { it.id.isBlank() } ||
                    calls.values.map { it.id.toString() }.distinct().size != calls.size))) {
                emit(StreamEvent.Error("工具调用未完整结束，请重试。", retryable = true))
                emit(StreamEvent.Done)
                return@flow
            }
            if (turn == MAX_TOOL_TURNS) {
                if (text.isBlank()) emit(StreamEvent.Content(terminalText()))
                emit(StreamEvent.Done)
                return@flow
            }
            val toolCalls = calls.map { (index, call) ->
                ToolCallDto(
                    id = call.id.toString().ifBlank { "tool-$turn-$index" },
                    function = FunctionCallDto(call.name.toString(), call.arguments.toString().ifBlank { "{}" }),
                    extraContent = call.extraContent,
                )
            }
            messages += OutMessageDto(
                role = "assistant", content = MessageContent.text(text.toString()), toolCalls = toolCalls,
                // Echo non-empty reasoning across tool turns (and keep empty string when DeepSeek thinking is enabled).
                reasoningContent = reasoning.toString().takeIf { it.isNotEmpty() || request.thinking == ThinkingDto.Enabled },
            )
            val wrapUp = turn == MAX_TOOL_TURNS - 1
            web?.beginBatch()
            val planned = toolCalls.map { call ->
                val name = call.function.name
                when {
                    name !in declaredNames -> PlannedCall.Ready(call, "本轮未提供此工具。")
                    name in memoryNames -> {
                        val normalizedArgs = call.function.arguments
                        val args = runCatching { Json.parseToJsonElement(normalizedArgs) as? JsonObject }.getOrNull()
                        if (args == null) PlannedCall.Ready(call, MEMORY_INVALID_ARGUMENTS)
                        else PlannedCall.Memory(
                            call,
                            readOnly = name in READ_ONLY_TOOLS || memoryTools?.isReadOnly(name) == true,
                            arguments = normalizedArgs,
                        )
                    }
                    name in HistoryToolRunner.NAMES -> PlannedCall.History(call)
                    name != "web_search" || web == null -> PlannedCall.Ready(call, "未提供此工具。")
                    else -> when (val query = web.plan(parseQuery(call.function), call.id)) {
                        is WebSearchSession.Rejected -> PlannedCall.Ready(call, query.reason)
                        is WebSearchSession.Query -> {
                            emit(StreamEvent.BlockStart(blockIndex++, query.tool))
                            PlannedCall.WebSearch(call, query)
                        }
                    }
                }
            }

            suspend fun handleWebSearchResult(item: PlannedCall.WebSearch, outcome: SearchOutcome): String =
                item.query.finish(outcome) { emit(StreamEvent.BlockStart(blockIndex++, it)) }

            // History searches grant access for later reads, and memory reads can expose their
            // source conversations. Only independent calls can run ahead of earlier ones; in mixed
            // batches, independent web searches still run concurrently while client tools stay sequential.
            val parallelReadOnly = planned.count { it !is PlannedCall.Ready } > 1 && planned.all { it.isReadOnly } &&
                planned.none { it is PlannedCall.History && it.call.function.name == HistoryToolRunner.READ_NAME } &&
                planned.count { it is PlannedCall.Memory } <= 1
            val parallelMixedWeb = !parallelReadOnly &&
                planned.any { it is PlannedCall.WebSearch } &&
                planned.count { it !is PlannedCall.Ready } > 1
            val webPayloads = hashMapOf<Int, String>()
            val textResults = hashMapOf<Int, String>()

            memoryTools?.onToolBatchStart()
            try {
                if (parallelReadOnly) {
                    val hasHistory = planned.any { it is PlannedCall.History }
                    if (hasHistory) {
                        val stage = if (planned.any { it is PlannedCall.History && it.call.function.name == HistoryToolRunner.READ_NAME }) "reading" else "searching"
                        emit(StreamEvent.HistoryStatus(stage))
                    }
                    try {
                        coroutineScope {
                            val webCompletions = Channel<Pair<Int, SearchOutcome>>(Channel.UNLIMITED)
                            var pendingWeb = 0
                            val textJobs = linkedMapOf<Int, Deferred<String>>()
                            planned.forEachIndexed { idx, item ->
                                when (item) {
                                    is PlannedCall.WebSearch -> {
                                        pendingWeb++
                                        launch {
                                            try {
                                                webCompletions.send(idx to item.query.runSearch())
                                            } catch (t: Throwable) {
                                                webCompletions.close(t)
                                                throw t
                                            }
                                        }
                                    }
                                    is PlannedCall.History -> textJobs[idx] = async {
                                        history.execute(item.call.function.name, item.call.function.arguments) {}
                                    }
                                    is PlannedCall.Memory -> if (item.readOnly) {
                                        textJobs[idx] = async {
                                            currentCoroutineContext().ensureActive()
                                            try { memoryTools!!.execute(item.call.function.name, item.arguments) }
                                            catch (cancelled: CancellationException) { throw cancelled }
                                            catch (_: Exception) { MEMORY_FAILED }
                                        }
                                    }
                                    is PlannedCall.Ready -> Unit
                                }
                            }
                            repeat(pendingWeb) {
                                val (idx, outcome) = webCompletions.receive()
                                webPayloads[idx] = handleWebSearchResult(planned[idx] as PlannedCall.WebSearch, outcome)
                            }
                            webCompletions.close()
                            textJobs.forEach { (idx, job) -> textResults[idx] = job.await() }
                        }
                    } finally {
                        if (hasHistory) emit(StreamEvent.HistoryStatus("done"))
                    }
                } else if (parallelMixedWeb) {
                    coroutineScope {
                        val signals = Channel<BatchSignal>(Channel.UNLIMITED)
                        var pendingWeb = 0
                        val hasNonWeb = planned.any { it is PlannedCall.Memory || it is PlannedCall.History }
                        planned.forEachIndexed { idx, item ->
                            if (item is PlannedCall.WebSearch) {
                                pendingWeb++
                                launch {
                                    try {
                                        signals.send(BatchSignal.WebDone(idx, item.query.runSearch()))
                                    } catch (t: Throwable) {
                                        signals.close(t)
                                        throw t
                                    }
                                }
                            }
                        }
                        if (hasNonWeb) {
                            launch {
                                try {
                                    planned.forEachIndexed { idx, item ->
                                        when (item) {
                                            is PlannedCall.Memory -> {
                                                currentCoroutineContext().ensureActive()
                                                textResults[idx] = try {
                                                    memoryTools!!.execute(item.call.function.name, item.arguments)
                                                } catch (cancelled: CancellationException) {
                                                    throw cancelled
                                                } catch (_: Exception) {
                                                    MEMORY_FAILED
                                                }
                                            }
                                            is PlannedCall.History -> {
                                                textResults[idx] = history.execute(item.call.function.name, item.call.function.arguments) { stage ->
                                                    signals.trySend(BatchSignal.Status(stage))
                                                }
                                            }
                                            is PlannedCall.WebSearch, is PlannedCall.Ready -> Unit
                                        }
                                    }
                                    signals.send(BatchSignal.NonWebFinished)
                                } catch (t: Throwable) {
                                    signals.close(t)
                                    throw t
                                }
                            }
                        }
                        var remaining = pendingWeb + if (hasNonWeb) 1 else 0
                        while (remaining > 0) {
                            when (val signal = signals.receive()) {
                                is BatchSignal.WebDone -> {
                                    remaining--
                                    webPayloads[signal.idx] = handleWebSearchResult(planned[signal.idx] as PlannedCall.WebSearch, signal.outcome)
                                }
                                is BatchSignal.Status -> emit(StreamEvent.HistoryStatus(signal.stage))
                                BatchSignal.NonWebFinished -> remaining--
                            }
                        }
                        signals.close()
                    }
                }

                planned.forEachIndexed { idx, item ->
                    val rawResult = when (item) {
                        is PlannedCall.Ready -> item.text
                        is PlannedCall.Memory -> textResults[idx] ?: run {
                            currentCoroutineContext().ensureActive()
                            try { memoryTools!!.execute(item.call.function.name, item.arguments) }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { MEMORY_FAILED }
                        }
                        is PlannedCall.History -> textResults[idx] ?: history.execute(item.call.function.name, item.call.function.arguments) {
                            emit(StreamEvent.HistoryStatus(it))
                        }
                        is PlannedCall.WebSearch -> webPayloads[idx] ?: handleWebSearchResult(item, item.query.runSearch())
                    }
                    val finalResult = if (wrapUp && idx == planned.lastIndex) withWrapUpNotice(rawResult) else rawResult
                    messages += OutMessageDto("tool", MessageContent.text(finalResult), toolCallId = item.call.id)
                }
            } finally {
                memoryTools?.onToolBatchEnd()
            }
        }
    }

    private sealed interface PlannedCall {
        val call: ToolCallDto
        val isReadOnly: Boolean get() = false
        data class Ready(override val call: ToolCallDto, val text: String) : PlannedCall {
            override val isReadOnly: Boolean get() = true
        }
        data class Memory(override val call: ToolCallDto, val readOnly: Boolean, val arguments: String) : PlannedCall {
            override val isReadOnly: Boolean get() = readOnly
        }
        data class History(override val call: ToolCallDto) : PlannedCall {
            override val isReadOnly: Boolean get() = true
        }
        data class WebSearch(override val call: ToolCallDto, val query: WebSearchSession.Query) : PlannedCall {
            override val isReadOnly: Boolean get() = true
        }
    }

    private sealed interface BatchSignal {
        data class WebDone(val idx: Int, val outcome: SearchOutcome) : BatchSignal
        data class Status(val stage: String) : BatchSignal
        data object NonWebFinished : BatchSignal
    }

    private class PendingCall {
        val id = StringBuilder()
        val name = StringBuilder()
        val arguments = StringBuilder()
        var extraContent: JsonObject? = null
    }

    companion object {
        internal const val MAX_TOOL_TURNS = 6
        internal const val MAX_SEARCHES = WebSearchSession.MAX_SEARCHES
        internal const val MAX_SEARCHES_PER_ROUND = WebSearchSession.MAX_SEARCHES_PER_ROUND
        internal const val MAX_TOTAL_SOURCES = WebSearchSession.MAX_TOTAL_SOURCES
        private val READ_ONLY_TOOLS = setOf("web_search", HistoryToolRunner.SEARCH_NAME, HistoryToolRunner.READ_NAME, "read_memories")
        internal const val WRAP_UP_NOTICE = "本轮工具调用轮次已达上限，请直接根据已获取的资料整理并输出最终回答，不要再调用工具。"
        internal const val NO_RESULTS = WebSearchSession.NO_RESULTS

        internal fun withWrapUpNotice(result: String): String {
            val obj = runCatching { Json.parseToJsonElement(result) as? JsonObject }.getOrNull()
            return if (obj != null) JsonObject(obj + ("wrap_up" to JsonPrimitive(WRAP_UP_NOTICE))).toString()
            else "$result\n$WRAP_UP_NOTICE"
        }
        private const val MEMORY_INVALID_ARGUMENTS = "{\"status\":\"rejected\",\"reason\":\"工具参数必须是完整 JSON 对象，未执行操作。\"}"
        private const val MEMORY_FAILED = "{\"status\":\"error\",\"reason\":\"工具操作失败，请勿声称操作成功。\"}"

        internal fun normalizeSearchQuery(query: String) = WebSearchSession.normalizeSearchQuery(query)
        internal fun parseQuery(call: FunctionCallDto) = WebSearchSession.parseQuery(call)

        private fun extractSystemText(content: JsonElement): String = when (content) {
            is JsonPrimitive -> content.content
            is JsonArray -> content.mapNotNull { elem ->
                (elem as? JsonObject)?.get("text")?.let { it as? JsonPrimitive }?.content
            }.joinToString("\n\n")
            else -> content.toString()
        }
    }
}
