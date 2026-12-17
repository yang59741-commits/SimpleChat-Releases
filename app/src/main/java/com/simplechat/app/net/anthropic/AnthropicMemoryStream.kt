package com.simplechat.app.net.anthropic

import com.simplechat.app.net.HistoryToolRunner
import com.simplechat.app.net.MemoryTools
import com.simplechat.app.net.SearchChatStream
import com.simplechat.app.net.StreamEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.*

/** Native client tools continue the same Messages turn alongside the server's search tools. */
internal class AnthropicMemoryStream(
    private val tools: MemoryTools?,
    private val resumeServerSearch: Boolean = false,
    private val terminalText: () -> String = { com.simplechat.app.data.Res.get(com.simplechat.app.R.string.net_tools_finished) },
    private val complete: (AnthropicRequest, (String) -> Boolean) -> Flow<StreamEvent>,
) {
    fun stream(request: AnthropicRequest): Flow<StreamEvent> = flow {
        val declared = tools?.definitions.orEmpty().associateBy {
            (it.function["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        }
        var next = if (tools == null) {
            request
        } else {
            val cacheableToolsPolicy = tools.cacheablePolicy.trim()
            val dynamicToolsPolicy = tools.dynamicPolicy.trim()
            val existingPrefix = if (request.system.startsWith(request.cacheableSystem)) request.cacheableSystem else request.system
            val existingDynamicTail = request.system.removePrefix(existingPrefix)
            val nextCacheableSystem = listOf(existingPrefix, cacheableToolsPolicy)
                .filter { it.isNotBlank() }
                .joinToString("\n\n")
            val nextSystem = buildString {
                append(nextCacheableSystem)
                if (existingDynamicTail.isNotEmpty()) {
                    if (existingPrefix.isEmpty() && isNotEmpty()) append("\n\n")
                    append(existingDynamicTail)
                }
                if (dynamicToolsPolicy.isNotEmpty()) {
                    if (isNotEmpty()) append("\n\n")
                    append(dynamicToolsPolicy)
                }
            }
            request.copy(
                system = nextSystem,
                cacheableSystem = nextCacheableSystem,
                tools = request.tools + declared.map { (name, tool) -> AnthropicTool(
                    name = name,
                    description = (tool.function["description"] as? JsonPrimitive)?.contentOrNull,
                    inputSchema = tool.function["parameters"],
                ) },
            )
        }
        var offset = 0
        var pauseTurns = 0
        var clientToolTurns = 0
        while (true) {
            val receipt = NativeTurn()
            var failed = false
            complete(next, receipt::receive).collect { event ->
                when (event) {
                    StreamEvent.Done -> Unit
                    is StreamEvent.Error -> { failed = true; emit(event) }
                    // Intermediate tool stops must not make the UI treat the whole reply as finished.
                    is StreamEvent.Stopped -> if (event.reason != "tool_use" &&
                        !(resumeServerSearch && event.reason == "pause_turn")) emit(event)
                    else -> emit(event.offset(offset))
                }
            }
            if (failed) { emit(StreamEvent.Done); return@flow }
            val paused = resumeServerSearch && receipt.stopReason == "pause_turn"
            if (!paused && !receipt.hasClientTools && receipt.stopReason != "tool_use") {
                if (!receipt.isOrdinaryComplete) {
                    emit(StreamEvent.Error("回复流未完整结束，请重试。", retryable = true))
                }
                emit(StreamEvent.Done)
                return@flow
            }
            val validContinuation = if (paused) !receipt.hasClientTools && receipt.blocks.isNotEmpty()
                else tools != null && receipt.hasClientTools && receipt.stopReason == "tool_use"
            if (!receipt.isComplete || !validContinuation) {
                emit(StreamEvent.Error("工具调用未完整结束，未执行操作。", retryable = true))
                emit(StreamEvent.Done)
                return@flow
            }
            if (paused) {
                if (pauseTurns >= MAX_PAUSE_TURNS) {
                    emit(StreamEvent.Error("服务端搜索续传轮数已达上限，模型未完成回答。", retryable = true))
                    emit(StreamEvent.Done)
                    return@flow
                }
                val assistant = AnthropicMessageParam("assistant", JsonArray(receipt.blocks.values.toList()))
                offset += (receipt.blocks.keys.maxOrNull() ?: -1) + 1
                pauseTurns++
                next = next.copy(messages = next.messages + assistant, title = null)
                continue
            }
            if (clientToolTurns >= SearchChatStream.MAX_TOOL_TURNS) {
                emit(StreamEvent.Content(terminalText()))
                emit(StreamEvent.Done)
                return@flow
            }
            val assistant = AnthropicMessageParam("assistant", JsonArray(receipt.blocks.values.toList()))
            offset += (receipt.blocks.keys.maxOrNull() ?: -1) + 1
            val clientTools = checkNotNull(tools)
            val toolBlocks = receipt.blocks.values.filter { (it["type"] as? JsonPrimitive)?.contentOrNull == "tool_use" }
            val readOnlyIndices = toolBlocks.indices.filter { idx ->
                val name = (toolBlocks[idx]["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                name in declared && (name in READ_ONLY_CLIENT_TOOLS || clientTools.isReadOnly(name))
            }
            val prefetched = hashMapOf<Int, String>()
            val names = toolBlocks.map { (it["name"] as? JsonPrimitive)?.contentOrNull }
            val wrapUp = clientToolTurns == SearchChatStream.MAX_TOOL_TURNS - 1
            clientTools.onToolBatchStart()
            val results = try {
                if (readOnlyIndices.size > 1 && readOnlyIndices.size == toolBlocks.size &&
                    HistoryToolRunner.READ_NAME !in names && names.count { it == "read_memories" } <= 1) {
                    coroutineScope {
                        val jobs = linkedMapOf<Int, Deferred<String>>()
                        readOnlyIndices.forEach { idx ->
                            val block = toolBlocks[idx]
                            val name = (block["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                            jobs[idx] = async {
                                currentCoroutineContext().ensureActive()
                                try { clientTools.execute(name, block.getValue("input").toString()) }
                                catch (cancelled: CancellationException) { throw cancelled }
                                catch (_: Exception) { "{\"status\":\"error\",\"reason\":\"工具操作失败，不得声称操作成功\"}" }
                            }
                        }
                        jobs.forEach { (idx, job) -> prefetched[idx] = job.await() }
                    }
                }
                toolBlocks.mapIndexed { idx, block ->
                    currentCoroutineContext().ensureActive()
                    val name = (block["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val rawResult = prefetched[idx] ?: if (name !in declared) "{\"status\":\"rejected\",\"reason\":\"本轮未提供此工具\"}"
                    else try { clientTools.execute(name, block.getValue("input").toString()) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { "{\"status\":\"error\",\"reason\":\"工具操作失败，不得声称操作成功\"}" }
                    val finalResult = if (wrapUp && idx == toolBlocks.lastIndex) SearchChatStream.withWrapUpNotice(rawResult) else rawResult
                    buildJsonObject {
                        put("type", "tool_result")
                        put("tool_use_id", block.getValue("id"))
                        put("content", finalResult)
                    }
                }
            } finally {
                clientTools.onToolBatchEnd()
            }
            clientToolTurns++
            next = next.copy(
                messages = next.messages + listOf(assistant, AnthropicMessageParam("user", JsonArray(results))),
                title = null,
                tools = if (wrapUp) emptyList() else next.tools,
                disableToolCalls = wrapUp,
            )
        }
    }

    internal companion object {
        const val MAX_PAUSE_TURNS = 2
        private val READ_ONLY_CLIENT_TOOLS = setOf(HistoryToolRunner.SEARCH_NAME, HistoryToolRunner.READ_NAME, "read_memories")
    }
}

private fun StreamEvent.offset(by: Int): StreamEvent = when (this) {
    is StreamEvent.BlockStart -> copy(index = index + by)
    is StreamEvent.TextDelta -> copy(index = index + by)
    is StreamEvent.ThinkingDelta -> copy(index = index + by)
    is StreamEvent.SignatureDelta -> copy(index = index + by)
    is StreamEvent.CitationDelta -> copy(index = index + by)
    is StreamEvent.BlockStop -> copy(index = index + by)
    else -> this
}

internal const val MAX_TOOL_INPUT_CHARS = 16_384

/** Retains native wire blocks, including fields the display parser intentionally ignores. */
internal class NativeTurn {
    val blocks = sortedMapOf<Int, JsonObject>()
    private val inputs = mutableMapOf<Int, StringBuilder>()
    private val textBuffers = mutableMapOf<Int, StringBuilder>()
    private val thinkingBuffers = mutableMapOf<Int, StringBuilder>()
    private val signatureBuffers = mutableMapOf<Int, StringBuilder>()
    private val open = mutableSetOf<Int>()
    private var valid = true
    private var stopped = false
    private var sawDoneSentinel = false
    var stopReason: String? = null
        private set
    val hasClientTools get() = blocks.values.any { (it["type"] as? JsonPrimitive)?.contentOrNull == "tool_use" }
    private val hasTextOrThinking get() = blocks.values.any { block ->
        when ((block["type"] as? JsonPrimitive)?.contentOrNull) {
            "text" -> (block["text"] as? JsonPrimitive)?.contentOrNull?.isNotEmpty() == true
            "thinking" -> (block["thinking"] as? JsonPrimitive)?.contentOrNull?.isNotEmpty() == true
            else -> false
        }
    }
    val isComplete get(): Boolean {
        val calls = blocks.values.filter { (it["type"] as? JsonPrimitive)?.contentOrNull == "tool_use" }
        return stopped && valid && open.isEmpty() && calls.size <= 16 && calls.all { block ->
            listOf("id", "name").all { field ->
                (block[field] as? JsonPrimitive)?.let { it.isString && it.content.isNotBlank() } == true
            } && block["input"] is JsonObject
        } && calls.map { it["id"] }.distinct().size == calls.size
    }
    val isOrdinaryComplete get(): Boolean =
        isComplete || (sawDoneSentinel && valid && open.isEmpty() && !hasClientTools && stopReason != "tool_use" && hasTextOrThinking)

    fun receive(line: String): Boolean {
        try { receiveFrame(line) } catch (_: IllegalArgumentException) { valid = false }
        return !valid || stopped || sawDoneSentinel || stopReason != null || blocks.isNotEmpty()
    }

    private fun receiveFrame(line: String) {
        if (!line.startsWith("data:")) return
        val raw = line.removePrefix("data:").trim()
        if (raw.isEmpty()) return
        if (raw == "[DONE]") {
            sawDoneSentinel = true
            return // A gateway sentinel cannot authorize a side effect.
        }
        val obj = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        if (obj == null) { valid = false; return }
        val type = (obj["type"] as? JsonPrimitive)?.contentOrNull
        if (type == "message_stop") { stopped = true; return }
        if (type == "message_delta") {
            (obj["delta"] as? JsonObject)?.get("stop_reason")?.let { it as? JsonPrimitive }
                ?.contentOrNull?.takeIf { it.isNotBlank() }?.let { stopReason = it }
            return
        }
        val index = (obj["index"] as? JsonPrimitive)?.intOrNull ?: return
        if (index !in 0..255) { valid = false; return }
        when (type) {
            "content_block_start" -> {
                val block = obj["content_block"] as? JsonObject
                if (block == null || blocks.put(index, block) != null) {
                    valid = false
                } else {
                    (block["text"] as? JsonPrimitive)?.contentOrNull?.let { textBuffers[index] = StringBuilder(it) }
                    (block["thinking"] as? JsonPrimitive)?.contentOrNull?.let { thinkingBuffers[index] = StringBuilder(it) }
                    (block["signature"] as? JsonPrimitive)?.contentOrNull?.let { signatureBuffers[index] = StringBuilder(it) }
                }
                open += index
            }
            "content_block_delta" -> {
                if (index !in open) { valid = false; return }
                val block = blocks[index] ?: run { valid = false; return }
                val delta = obj["delta"] as? JsonObject ?: run { valid = false; return }
                when ((delta["type"] as? JsonPrimitive)?.contentOrNull) {
                    "input_json_delta" -> {
                        val input = inputs.getOrPut(index) { StringBuilder() }
                        val part = (delta["partial_json"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                        if (part.length > MAX_TOOL_INPUT_CHARS - input.length) valid = false
                        else input.append(part)
                    }
                    "text_delta" -> {
                        val part = (delta["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                        textBuffers.getOrPut(index) {
                            StringBuilder((block["text"] as? JsonPrimitive)?.contentOrNull.orEmpty())
                        }.append(part)
                    }
                    "thinking_delta" -> {
                        val part = (delta["thinking"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                        thinkingBuffers.getOrPut(index) {
                            StringBuilder((block["thinking"] as? JsonPrimitive)?.contentOrNull.orEmpty())
                        }.append(part)
                    }
                    "signature_delta" -> {
                        val part = (delta["signature"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                        signatureBuffers.getOrPut(index) {
                            StringBuilder((block["signature"] as? JsonPrimitive)?.contentOrNull.orEmpty())
                        }.append(part)
                    }
                    "citations_delta" -> delta["citation"]?.let { citation ->
                        blocks[index] = JsonObject(block + ("citations" to JsonArray(
                            (block["citations"] as? JsonArray).orEmpty() + citation,
                        )))
                    }
                }
            }
            "content_block_stop" -> {
                if (!open.remove(index)) valid = false
                var block = blocks[index]
                val textBuf = textBuffers.remove(index)
                val thinkingBuf = thinkingBuffers.remove(index)
                val signatureBuf = signatureBuffers.remove(index)
                if (block != null && (textBuf != null || thinkingBuf != null || signatureBuf != null)) {
                    val updated = block.toMutableMap()
                    textBuf?.let { updated["text"] = JsonPrimitive(it.toString()) }
                    thinkingBuf?.let { updated["thinking"] = JsonPrimitive(it.toString()) }
                    signatureBuf?.let { updated["signature"] = JsonPrimitive(it.toString()) }
                    block = JsonObject(updated)
                    blocks[index] = block
                }
                inputs.remove(index)?.let { input ->
                    val rawInput = input.toString()
                    val parsed = if (rawInput.isBlank()) {
                        (block?.get("input") as? JsonObject) ?: JsonObject(emptyMap())
                    } else {
                        runCatching { Json.parseToJsonElement(rawInput) as? JsonObject }.getOrNull()
                    }
                    if (parsed == null || block == null) valid = false
                    else blocks[index] = JsonObject(block + ("input" to parsed))
                }
            }
        }
    }
}
