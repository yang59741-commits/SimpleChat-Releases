package com.simplechat.app.net.anthropic

import com.simplechat.app.net.ApiStyle
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * DeepSeek **Anthropic 兼容** Messages API 的请求 DTO（`POST /anthropic/v1/messages`）。
 *
 * 官方 Chat Demo 的全部扩展能力（联网搜索、链接阅读、服务端标题、时间地点提醒、
 * 引用角标）都只在这个协议上提供，OpenAI 兼容的 `/chat/completions` 拿不到。
 * 因此本项目**双通道并存**：DeepSeek 官方端点可选择走这条，其余端点照旧。
 *
 * 协议要点（与官方 demo 逐字对齐）：
 * - 鉴权既能 `x-api-key` 也能 `Authorization: Bearer`，本项目统一用 Bearer（与 OpenAI 通道一致，
 *   少一个分支；官方 demo 自己也注明两种都收）。
 * - `thinking.type` 决定是否开启深度思考；扩展模式下 `thinking` 与 `tools` 可以同时出现。
 * - `safety_check.level = high` 是**进入扩展模式**的开关，不传就拿不到搜索块。
 * - `latest_reminder` 是一个只有本协议才有的角色，位于它所修饰的那条 user 之前。
 * - 流以 `message_stop` 结束，**不发** `[DONE]`。
 */
@Serializable
data class AnthropicRequest(
    val model: String,
    /** 系统提示词。协议要求必填且非空，空值由调用方兜底。 */
    val system: String,
    val messages: List<AnthropicMessageParam>,
    val thinking: AnthropicThinking,
    @SerialName("safety_check") val safetyCheck: AnthropicSafetyCheck = AnthropicSafetyCheck(),
    val tools: List<AnthropicTool> = emptyList(),
    /** 只在"这个会话还没有标题"时传，服务端在 `message_delta` 里回一个标题。 */
    val title: AnthropicTitle? = null,
    /**
     * 输出上限。
     *
     * Anthropic 原版把它列为必填，但 DeepSeek 的兼容端点**不传也收**
     * （官方 Chat Demo 就完全没传，交给服务端按思考开关给 8K / 64K 默认值）。
     * 因此这里可空：用户在参数面板里填了才发。
     */
    @SerialName("max_tokens") val maxTokens: Int? = null,
    val stream: Boolean = true,
    /**
     * 是否在发出 JSON 时附加显式 Anthropic Prompt Caching 断点（`cache_control: {"type":"ephemeral"}`）。
     *
     * 默认 false（DeepSeek 兼容端点自带自动前缀 KV 缓存且偏好字符串形态的 `system`）；
     * 针对原生 Claude / Anthropic 兼容端点开启后，自动在系统提示词块与历史稳定前缀处打断点。
     */
    @Transient val promptCaching: Boolean = false,
    @Transient val cacheableSystem: String = system,
    @Transient val nativeClaude: Boolean = false,
    @Transient val disableToolCalls: Boolean = false,
) {
    /** 编码为实际发往服务端的 JSON 字符串（启用 Prompt Caching 时注入显式断点）。 */
    fun toWireJson(json: Json, nativeClaude: Boolean = this.nativeClaude): String {
        val fields = json.encodeToJsonElement(serializer(), this).jsonObject.toMutableMap()
        val defaultLimit = if (thinking.type == "enabled") {
            DEFAULT_NATIVE_MAX_TOKENS_THINKING
        } else {
            DEFAULT_NATIVE_MAX_TOKENS
        }
        if (nativeClaude) {
            fields.remove("safety_check")
            fields.remove("title")
            if (system.isEmpty()) fields.remove("system")
            val limit = maxTokens?.takeIf { it > 0 } ?: defaultLimit
            fields["max_tokens"] = JsonPrimitive(limit)
            fields["stream"] = JsonPrimitive(stream)
            val mode = nativeThinking(model, thinking.type == "enabled", limit)
            if (mode == null) fields.remove("thinking") else fields["thinking"] = mode
            val allowed = tools.mapNotNull { tool ->
                when (tool) {
                    AnthropicTool.ReadUrl -> null
                    AnthropicTool.WebSearch -> AnthropicTool.NativeWebSearch
                    else -> tool
                }
            }
            if (allowed.isEmpty()) fields.remove("tools")
            else fields["tools"] = json.encodeToJsonElement(allowed)
        } else if (promptCaching && (maxTokens == null || maxTokens <= 0)) {
            fields["max_tokens"] = JsonPrimitive(defaultLimit)
        }
        if (disableToolCalls) {
            fields.remove("tools")
            fields.remove("tool_choice")
        }
        if (promptCaching) AnthropicPromptCaching.applyBreakpoints(this, json, fields)
        return JsonObject(fields).toString()
    }

    companion object {
        const val DEFAULT_NATIVE_MAX_TOKENS_THINKING = 16_384
        const val DEFAULT_NATIVE_MAX_TOKENS = 8_192

        fun requiresOutputLimit(style: ApiStyle, baseUrl: String, model: String): Boolean =
            style == ApiStyle.ANTHROPIC && (!isDeepSeekAnthropicEndpoint(baseUrl) || AnthropicPromptCaching.shouldEnable(baseUrl, model))
    }
}

/** Older models require an explicit budget; recent Claude models use adaptive thinking. */
private fun nativeThinking(model: String, enabled: Boolean, maxTokens: Int): JsonObject? {
    val mode = when {
        !enabled && model.startsWith("claude-sonnet-5-5") -> "between_tools"
        !enabled && (model == "claude-opus-5" || model.startsWith("claude-sonnet-5") ||
            model.startsWith("claude-haiku-5-5")) -> "disabled"
        !enabled -> return null
        model.startsWith("claude-3-7-sonnet") || legacyClaudeFour.containsMatchIn(model) -> {
            if (maxTokens <= 1024) return null
            val budget = if (maxTokens > 4096) {
                (maxTokens - 4096).coerceIn(2048, 10_240)
            } else {
                minOf(2048, maxTokens - 1)
            }
            return buildJsonObject {
                put("type", "enabled")
                put("budget_tokens", budget)
            }
        }
        model.startsWith("claude-3") -> return null
        else -> "adaptive"
    }
    return buildJsonObject { put("type", mode) }
}

private val legacyClaudeFour = Regex("""^claude-(?:opus|sonnet|haiku)-4(?:$|-[0-5](?:-|$)|-[0-9]{8}$)""")

/**
 * Anthropic 显式 Prompt Caching 断点装配器（纯函数，有单测）。
 *
 * 规则：
 * 1. 系统提示词长度达到阈值（默认 >= 1024 字符）时，将 `system` 编码为结构化文本块并附加
 *    `cache_control: {"type": "ephemeral"}`；若内含动态尾段（如临时工具说明），则将其拆成独立未缓存尾块。
 * 2. 多轮对话（历史消息 >= 2 条）时，在最后一条当前轮提问之前的**最后一条稳定历史消息**的末块上
 *    再打一个 `cache_control: {"type": "ephemeral"}` 断点，大幅降低重复输入成本。
 */
internal object AnthropicPromptCaching {

    const val MIN_SYSTEM_CHARS_FOR_CACHE = 1024

    fun shouldEnable(baseUrl: String, model: String): Boolean {
        val host = baseUrl.trim().toHttpUrlOrNull()?.host?.lowercase().orEmpty()
        if (host == "api.deepseek.com" || host.endsWith(".deepseek.com")) return false
        return host == "api.anthropic.com" ||
            host.endsWith(".anthropic.com") ||
            model.contains("claude", ignoreCase = true)
    }

    fun applyBreakpoints(request: AnthropicRequest, json: Json, mutated: MutableMap<String, JsonElement>) {

        // 1. 系统提示词断点（Anthropic 缓存前缀顺序为 tools -> system -> messages；
        // 当存在静态 tools 定义且 tools + cacheableSystem 合计达到阈值时，短人设也能在首轮命中系统缓存）
        val prefix = request.cacheableSystem
        val toolsArray = mutated["tools"] as? JsonArray
        val toolsChars = toolsArray?.takeIf { it.isNotEmpty() }?.toString()?.length ?: 0
        if (prefix.isNotBlank() &&
            request.system.startsWith(prefix) &&
            (prefix.length >= MIN_SYSTEM_CHARS_FOR_CACHE || (toolsChars > 0 && prefix.length + toolsChars >= MIN_SYSTEM_CHARS_FOR_CACHE))
        ) {
            mutated["system"] = buildJsonArray {
                addJsonObject {
                    put("type", "text")
                    put("text", prefix)
                    putJsonObject("cache_control") { put("type", "ephemeral") }
                }
                val tail = request.system.removePrefix(prefix)
                if (tail.isNotBlank()) addJsonObject {
                    put("type", "text")
                    put("text", tail)
                }
            }
        }

        // 2. 静态工具定义断点：在最后一个 tool 对象上打缓存断点（system + tools + history = 3 <= 4）
        if (toolsArray != null && toolsArray.isNotEmpty()) {
            val lastTool = toolsArray.last() as? JsonObject
            if (lastTool != null && "cache_control" !in lastTool) {
                val cacheControl = buildJsonObject { put("type", "ephemeral") }
                mutated["tools"] = JsonArray(
                    toolsArray.mapIndexed { idx, elem ->
                        if (idx == toolsArray.lastIndex) JsonObject(lastTool + ("cache_control" to cacheControl))
                        else elem
                    },
                )
            }
        }

        // 3. 稳定历史前缀断点：跳过 latest_reminder，在最后一条 user 之前优先挑最后一条 assistant（无则挑稳定 user）
        val lastUserIdx = request.messages.indexOfLast { it.role == AnthropicMessageParam.RoleUser }
        val breakpointIdx = if (lastUserIdx > 0) {
            val priorRange = (lastUserIdx - 1) downTo 0
            priorRange.firstOrNull { request.messages[it].role == AnthropicMessageParam.RoleAssistant }
                ?: priorRange.firstOrNull { request.messages[it].role == AnthropicMessageParam.RoleUser }
        } else null

        if (breakpointIdx != null) {
            val updatedMessages = request.messages.mapIndexed { idx, msg ->
                if (idx != breakpointIdx) {
                    json.encodeToJsonElement(AnthropicMessageParam.serializer(), msg)
                } else {
                    buildJsonObject {
                        put("role", msg.role)
                        put("content", withEphemeralBreakpoint(msg.content))
                    }
                }
            }
            mutated["messages"] = JsonArray(updatedMessages)
        }

    }

    private fun withEphemeralBreakpoint(content: JsonElement): JsonElement {
        val cacheControl = buildJsonObject { put("type", "ephemeral") }
        return when (content) {
            is JsonPrimitive -> buildJsonArray {
                addJsonObject {
                    put("type", "text")
                    put("text", content.content)
                    put("cache_control", cacheControl)
                }
            }
            is JsonArray -> {
                if (content.isEmpty()) return content
                val lastIdx = content.indexOfLast { block ->
                    (block as? JsonObject)?.get("type")?.let { it as? JsonPrimitive }?.content in
                        setOf("text", "image", "document", "tool_use", "tool_result")
                }
                if (lastIdx < 0) return content
                JsonArray(
                    content.mapIndexed { idx, elem ->
                        if (idx == lastIdx && elem is JsonObject) {
                            JsonObject(elem + ("cache_control" to cacheControl))
                        } else elem
                    },
                )
            }
            else -> content
        }
    }
}

/**
 * 一条消息。`content` 用 [JsonElement] 承载：
 * 纯文本时是字符串，带图片 / 带思考与工具块时是 block 数组。
 */
@Serializable
data class AnthropicMessageParam(
    /** `user` / `assistant` / `latest_reminder` */
    val role: String,
    val content: JsonElement,
) {
    companion object {
        const val RoleUser = "user"
        const val RoleAssistant = "assistant"
        /** 扩展角色：位于它所修饰的那条 user 之前，需要服务端支持。 */
        const val RoleReminder = "latest_reminder"
    }
}

@Serializable
data class AnthropicThinking(val type: String) {
    companion object {
        val Enabled = AnthropicThinking("enabled")
        val Disabled = AnthropicThinking("disabled")
    }
}

/** 安全审核档位。`high` 即扩展模式 —— 不传这个就拿不到搜索工具。 */
@Serializable
data class AnthropicSafetyCheck(val level: String = "high")

@Serializable
data class AnthropicTool(
    val type: String? = null,
    val name: String,
    val description: String? = null,
    @SerialName("input_schema") val inputSchema: JsonElement? = null,
    @SerialName("max_uses") val maxUses: Int? = null,
) {
    companion object {
        /** 联网搜索（含边想边搜与图搜）。 */
        val NativeWebSearch = AnthropicTool("web_search_20250305", "web_search", maxUses = 3)

        val WebSearch = AnthropicTool("deepseek_web_search", "deepseek_web_search")

        /** 阅读本轮用户消息里的链接。与搜索工具**独立**声明。 */
        val ReadUrl = AnthropicTool("deepseek_read_url", "deepseek_read_url")
    }
}

@Serializable
data class AnthropicTitle(val enabled: Boolean = true)
