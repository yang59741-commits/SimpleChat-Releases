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
    private val tools: MemoryTools,
    private val complete: (AnthropicRequest, (String) -> Unit) -> Flow<StreamEvent>,
) {
    fun stream(request: AnthropicRequest): Flow<StreamEvent> = flow {
        val declared = tools.definitions.associateBy { it.function["name"]?.jsonPrimitive?.content.orEmpty() }
        var next = request.copy(
            system = request.system + "\n\n" + tools.policy,
            tools = request.tools + declared.map { (name, tool) -> AnthropicTool(
                name = name,
                description = tool.function["description"]?.jsonPrimitive?.content,
                inputSchema = tool.function["parameters"],
            ) },
        )
        var offset = 0
        for (turn in 0..SearchChatStream.MAX_TOOL_TURNS) {
            val receipt = NativeTurn()
            var failed = false
            complete(next, receipt::receive).collect { event ->
                when (event) {
                    StreamEvent.Done -> Unit
                    is StreamEvent.Error -> { failed = true; emit(event) }
                    // Intermediate tool stops must not make the UI treat the whole reply as finished.
                    is StreamEvent.Stopped -> if (event.reason != "tool_use") emit(event)
                    else -> emit(event.offset(offset))
                }
            }
            if (failed) { emit(StreamEvent.Done); return@flow }
            if (!receipt.hasClientTools && receipt.stopReason != "tool_use") {
                if (!receipt.isComplete) {
                    emit(StreamEvent.Error("回复流未完整结束，请重试。", retryable = true))
                }
                emit(StreamEvent.Done)
                return@flow
            }
            if (!receipt.hasClientTools || !receipt.isComplete || receipt.stopReason != "tool_use") {
                emit(StreamEvent.Error("工具调用未完整结束，未执行操作。", retryable = true))
                emit(StreamEvent.Done)
                return@flow
            }
            if (turn == SearchChatStream.MAX_TOOL_TURNS) {
                emit(StreamEvent.Error("工具调用轮数已达上限，模型未完成回答。", retryable = true))
                emit(StreamEvent.Done)
                return@flow
            }
            val toolBlocks = receipt.blocks.values.filter { it["type"]?.jsonPrimitive?.content == "tool_use" }
            val readOnlyIndices = toolBlocks.indices.filter { idx ->
                val name = toolBlocks[idx]["name"]?.jsonPrimitive?.content.orEmpty()
                name in declared && name in READ_ONLY_CLIENT_TOOLS
            }
            val prefetched = hashMapOf<Int, String>()
            val names = toolBlocks.map { it["name"]?.jsonPrimitive?.content }
            if (readOnlyIndices.size > 1 && readOnlyIndices.size == toolBlocks.size &&
                HistoryToolRunner.READ_NAME !in names && names.count { it == "read_memories" } <= 1) {
                coroutineScope {
                    val jobs = linkedMapOf<Int, Deferred<String>>()
                    readOnlyIndices.forEach { idx ->
                        val block = toolBlocks[idx]
                        val name = block["name"]?.jsonPrimitive?.content.orEmpty()
                        jobs[idx] = async {
                            currentCoroutineContext().ensureActive()
                            try { tools.execute(name, block.getValue("input").toString()) }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { "{\"status\":\"error\",\"reason\":\"工具操作失败，不得声称操作成功\"}" }
                        }
                    }
                    jobs.forEach { (idx, job) -> prefetched[idx] = job.await() }
                }
            }
            val wrapUp = turn == SearchChatStream.MAX_TOOL_TURNS - 1
            val results = toolBlocks.mapIndexed { idx, block ->
                currentCoroutineContext().ensureActive()
                val name = block["name"]?.jsonPrimitive?.content.orEmpty()
                val rawResult = prefetched[idx] ?: if (name !in declared) "{\"status\":\"rejected\",\"reason\":\"本轮未提供此工具\"}"
                else try { tools.execute(name, block.getValue("input").toString()) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { "{\"status\":\"error\",\"reason\":\"工具操作失败，不得声称操作成功\"}" }
                val finalResult = if (wrapUp && idx == toolBlocks.lastIndex) SearchChatStream.withWrapUpNotice(rawResult) else rawResult
                buildJsonObject {
                    put("type", "tool_result")
                    put("tool_use_id", block.getValue("id"))
                    put("content", finalResult)
                }
            }
            next = next.copy(messages = next.messages + listOf(
                AnthropicMessageParam("assistant", JsonArray(receipt.blocks.values.toList())),
                AnthropicMessageParam("user", JsonArray(results)),
            ), title = null)
            offset += (receipt.blocks.keys.maxOrNull() ?: -1) + 1
        }
    }

    private companion object {
        val READ_ONLY_CLIENT_TOOLS = setOf(HistoryToolRunner.SEARCH_NAME, HistoryToolRunner.READ_NAME, "read_memories")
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

/** Retains native wire blocks, including fields the display parser intentionally ignores. */
internal class NativeTurn {
    val blocks = sortedMapOf<Int, JsonObject>()
    private val inputs = mutableMapOf<Int, StringBuilder>()
    private val open = mutableSetOf<Int>()
    private var valid = true
    private var stopped = false
    var stopReason: String? = null
        private set
    val hasClientTools get() = blocks.values.any { it["type"]?.jsonPrimitive?.content == "tool_use" }
    val isComplete get(): Boolean {
        val calls = blocks.values.filter { it["type"]?.jsonPrimitive?.content == "tool_use" }
        return stopped && valid && open.isEmpty() && calls.size <= 16 && calls.all { block ->
            listOf("id", "name").all { field ->
                (block[field] as? JsonPrimitive)?.let { it.isString && it.content.isNotBlank() } == true
            } && block["input"] is JsonObject
        } && calls.map { it["id"] }.distinct().size == calls.size
    }

    fun receive(line: String) {
        try { receiveFrame(line) } catch (_: IllegalArgumentException) { valid = false }
    }

    private fun receiveFrame(line: String) {
        if (!line.startsWith("data:")) return
        val raw = line.removePrefix("data:").trim()
        if (raw == "[DONE]") return // A gateway sentinel cannot authorize a side effect.
        val obj = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
        if (obj == null) { valid = false; return }
        val type = obj["type"]?.jsonPrimitive?.content
        if (type == "message_stop") { stopped = true; return }
        if (type == "message_delta") {
            obj["delta"]?.jsonObject?.get("stop_reason")?.jsonPrimitive?.contentOrNull?.let { stopReason = it }
            return
        }
        val index = obj["index"]?.jsonPrimitive?.intOrNull ?: return
        if (index !in 0..255) { valid = false; return }
        when (type) {
            "content_block_start" -> {
                val block = obj["content_block"] as? JsonObject
                if (block == null || blocks.put(index, block) != null) valid = false
                open += index
            }
            "content_block_delta" -> {
                val block = blocks[index] ?: run { valid = false; return }
                val delta = obj["delta"] as? JsonObject ?: run { valid = false; return }
                when (delta["type"]?.jsonPrimitive?.content) {
                    "input_json_delta" -> {
                        val input = inputs.getOrPut(index) { StringBuilder() }
                        val part = delta["partial_json"]?.jsonPrimitive?.content.orEmpty()
                        if (input.length + part.length > 16384) valid = false
                        else input.append(part)
                    }
                    "text_delta", "thinking_delta", "signature_delta" -> {
                        val field = when (delta["type"]?.jsonPrimitive?.content) {
                            "text_delta" -> "text"; "thinking_delta" -> "thinking"; else -> "signature"
                        }
                        blocks[index] = JsonObject(block + (field to JsonPrimitive(
                            block[field]?.jsonPrimitive?.content.orEmpty() + delta[field]?.jsonPrimitive?.content.orEmpty(),
                        )))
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
                inputs.remove(index)?.let { input ->
                    val parsed = runCatching { Json.parseToJsonElement(input.toString()) as? JsonObject }.getOrNull()
                    val block = blocks[index]
                    if (parsed == null || block == null) valid = false
                    else blocks[index] = JsonObject(block + ("input" to parsed))
                }
            }
        }
    }
}
