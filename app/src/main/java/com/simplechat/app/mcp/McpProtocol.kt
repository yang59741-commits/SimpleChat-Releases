package com.simplechat.app.mcp

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 单个远端 MCP 工具的同步元数据。 */
@Serializable
data class McpToolSpec(
    val name: String,
    val description: String = "",
    val inputSchemaJson: String = """{"type":"object","properties":{}}""",
)

/** 单个 Remote MCP（Streamable HTTP）服务端配置。 */
@Serializable
data class McpServerConfig(
    val id: String,
    val name: String,
    val url: String,
    val apiToken: String = "",
    val enabled: Boolean = true,
    val tools: List<McpToolSpec> = emptyList(),
    val lastSyncedAt: Long = 0L,
    val connectionVersion: String = "",
    val tokenUnavailable: Boolean = false,
    val allowLanHttp: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
    val disabledTools: Set<String> = emptySet(),
)

/**
 * MCP Streamable HTTP（JSON-RPC 2.0）协议编解码与校验工具（纯函数，有单测）。
 *
 * 兼容 2025-03-26 Streamable HTTP 规范：
 * - 统一向单个端点 POST JSON-RPC 2.0 载荷；
 * - 响应既支持直接 `application/json`，也支持 `text/event-stream`（SSE `data:` 帧）；
 * - 公网地址强制 HTTPS；仅允许明确配置的本机回环地址使用 HTTP。
 */
internal object McpProtocol {

    const val PROTOCOL_VERSION = "2025-11-25"
    val supportedVersions = setOf(PROTOCOL_VERSION, "2025-06-18", "2025-03-26", "2024-11-05")
    private val managedHeaders = setOf("authorization", "host", "connection", "content-length", "content-type", "accept", "transfer-encoding", "mcp-session-id", "mcp-protocol-version", "proxy-authorization", "cookie")

    private val headerName = Regex("[A-Za-z0-9-]+")

    fun validCustomHeader(name: String, value: String): Boolean =
        name.matches(headerName) && name.lowercase() !in managedHeaders &&
            value.isNotBlank() && value.all { it.code in 32..126 }

    fun parseHeaders(raw: String): Map<String, String>? {
        val result = linkedMapOf<String, String>()
        for (line in raw.lineSequence().filter { it.isNotBlank() }) {
            val name = line.substringBefore(':').trim()
            val value = line.substringAfter(':', "").trim()
            if (!validCustomHeader(name, value) || result.keys.any { it.equals(name, ignoreCase = true) }) return null
            result[name] = value
        }
        return result
    }
    const val HEADER_SESSION_ID = "Mcp-Session-Id"
    const val MAX_TOOL_RESULT_CHARS = 16_000
    const val MAX_TOOLS_PER_SERVER = 40

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    sealed interface RpcOutcome {
        data class Success(val result: JsonObject) : RpcOutcome
        data class Failure(val message: String) : RpcOutcome
    }

    fun isValidServerUrl(raw: String, allowLanHttp: Boolean = false): Boolean {
        val parsed = raw.trim().toHttpUrlOrNull() ?: return false
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
        return parsed.scheme == "https" ||
            (parsed.scheme == "http" && (parsed.host in setOf("localhost", "127.0.0.1") || (allowLanHttp && isLanAddress(raw))))
    }

    fun sameOrigin(left: String, right: String): Boolean {
        val a = left.toHttpUrlOrNull() ?: return false
        val b = right.toHttpUrlOrNull() ?: return false
        return a.scheme == b.scheme && a.host == b.host && a.port == b.port
    }

    fun isLanAddress(url: String): Boolean {
        val host = url.toHttpUrlOrNull()?.host ?: return false
        if (host.endsWith(".local")) return true
        if (':' in host) return host.startsWith("fc") || host.startsWith("fd") ||
            (host.substringBefore(':').toIntOrNull(16) ?: -1) in 0xfe80..0xfebf
        val octets = host.split('.').map { it.toIntOrNull() ?: return false }
        return octets.size == 4 && (octets[0] == 10 ||
            (octets[0] == 192 && octets[1] == 168) ||
            (octets[0] == 172 && octets[1] in 16..31) ||
            (octets[0] == 169 && octets[1] == 254))
    }

    fun encodeInitialize(id: Int = 1, clientVersion: String = "1.1.47"): String =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", "initialize")
            putJsonObject("params") {
                put("protocolVersion", PROTOCOL_VERSION)
                putJsonObject("capabilities") {}
                putJsonObject("clientInfo") {
                    put("name", "SimpleChat")
                    put("version", clientVersion)
                }
            }
        }.toString()

    fun encodeInitializedNotification(): String =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", "notifications/initialized")
        }.toString()

    fun encodeToolsList(id: Int = 2, cursor: String? = null): String =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", "tools/list")
            putJsonObject("params") { cursor?.let { put("cursor", it) } }
        }.toString()

    fun encodeToolsCall(id: Int, toolName: String, argumentsJson: String): String {
        val argsObj = runCatching { json.parseToJsonElement(argumentsJson) as? JsonObject }.getOrNull()
            ?: buildJsonObject {}
        return buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", "tools/call")
            putJsonObject("params") {
                put("name", toolName)
                put("arguments", argsObj)
            }
        }.toString()
    }

    /**
     * 解析 Streamable HTTP 响应体：兼容 `application/json` 单体/数组与 `text/event-stream` SSE 事件流。
     */
    fun parseStreamableResponse(
        contentType: String?,
        rawBody: String,
        expectedId: Int? = null,
    ): RpcOutcome {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return RpcOutcome.Failure("Empty MCP response")

        val isSse = contentType?.contains("text/event-stream", ignoreCase = true) == true ||
            trimmed.startsWith("event:") ||
            trimmed.startsWith("data:")

        val messages = if (isSse) {
            extractSseJsonObjects(trimmed)
        } else {
            extractJsonObjects(trimmed)
        }
        if (messages.isEmpty()) {
            return RpcOutcome.Failure("Invalid MCP JSON-RPC payload")
        }

        val matched = if (expectedId != null) {
            messages.lastOrNull { (it["id"] as? JsonPrimitive)?.intOrNull == expectedId && ("result" in it || "error" in it) }
                ?: return RpcOutcome.Failure("Missing response for request $expectedId")
        } else messages.lastOrNull { "result" in it || "error" in it }
            ?: return RpcOutcome.Failure("Missing MCP response")

        val errorObj = matched["error"] as? JsonObject
        if (errorObj != null) {
            val code = (errorObj["code"] as? JsonPrimitive)?.intOrNull
            val msg = (errorObj["message"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val detail = if (code != null) "MCP error $code: $msg" else msg.ifBlank { "MCP error" }
            return RpcOutcome.Failure(detail)
        }

        val resultObj = matched["result"] as? JsonObject
            ?: return RpcOutcome.Failure("MCP response missing result")
        return RpcOutcome.Success(resultObj)
    }

    fun parseToolsList(result: JsonObject): List<McpToolSpec> {
        val arr = result["tools"] as? JsonArray ?: error("MCP response missing tools")
        return arr.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val name = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (name.isEmpty()) return@mapNotNull null
            val description = (obj["description"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            val schema = (obj["inputSchema"] as? JsonObject) ?: defaultObjectSchema()
            McpToolSpec(
                name = name,
                description = description.take(400),
                inputSchemaJson = schema.toString(),
            )
        }.take(MAX_TOOLS_PER_SERVER)
    }

    fun parseToolCallText(result: JsonObject): String {
        val isError = (result["isError"] as? JsonPrimitive)?.contentOrNull?.equals("true", ignoreCase = true) == true
        val contentArr = result["content"] as? JsonArray
        val text = if (contentArr != null && contentArr.isNotEmpty()) {
            contentArr.mapNotNull { item ->
                val obj = item as? JsonObject ?: return@mapNotNull null
                when ((obj["type"] as? JsonPrimitive)?.contentOrNull) {
                    "text" -> (obj["text"] as? JsonPrimitive)?.contentOrNull
                    "resource" -> {
                        val res = obj["resource"] as? JsonObject
                        (res?.get("text") as? JsonPrimitive)?.contentOrNull
                            ?: (res?.get("uri") as? JsonPrimitive)?.contentOrNull?.let { "[resource: $it]" }
                    }
                    "image" -> "[image content]"
                    else -> obj.toString()
                }
            }.joinToString("\n").trim()
        } else {
            result.toString()
        }
        val clipped = text.ifBlank { if (isError) "Tool returned an error" else "ok" }
            .take(MAX_TOOL_RESULT_CHARS)
        return buildJsonObject {
            put("status", if (isError) "error" else "ok")
            put("content", clipped)
        }.toString()
    }

    /** 构造对 OpenAI / Anthropic 双方都合法、全局不重名的函数名（最长 64 字符）。 */
    fun namespacedToolName(serverIndex: Int, rawToolName: String): String {
        val clean = rawToolName
            .replace(NON_IDENT_REGEX, "_")
            .trim('_')
            .ifBlank { "tool" }
        val prefix = "mcp_s${serverIndex}_"
        val maxTail = (64 - prefix.length).coerceAtLeast(8)
        return prefix + clean.take(maxTail)
    }

    fun parseInputSchema(schemaJson: String): JsonObject =
        runCatching { json.parseToJsonElement(schemaJson).jsonObject }.getOrElse { defaultObjectSchema() }

    private fun defaultObjectSchema(): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {}
    }

    private fun extractJsonObjects(raw: String): List<JsonObject> {
        val elem: JsonElement = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return emptyList()
        return when (elem) {
            is JsonObject -> listOf(elem)
            is JsonArray -> elem.mapNotNull { it as? JsonObject }
            else -> emptyList()
        }
    }

    private fun extractSseJsonObjects(raw: String): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        val dataBuf = StringBuilder()
        fun flush() {
            val payload = dataBuf.toString().trim()
            dataBuf.clear()
            if (payload.isEmpty() || payload == "[DONE]") return
            out += extractJsonObjects(payload)
        }
        raw.replace("\r\n", "\n").split('\n').forEach { line ->
            when {
                line.isEmpty() -> flush()
                line.startsWith(":") -> Unit
                line.startsWith("data:") -> {
                    if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                    dataBuf.append(line.removePrefix("data:").trimStart())
                }
            }
        }
        flush()
        return out
    }

    private val NON_IDENT_REGEX = Regex("""[^a-zA-Z0-9_-]+""")
}
