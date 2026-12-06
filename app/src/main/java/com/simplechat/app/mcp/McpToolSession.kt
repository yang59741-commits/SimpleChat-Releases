package com.simplechat.app.mcp

import com.simplechat.app.net.MemoryTools
import com.simplechat.app.net.ToolDto
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 将已启用的 Remote MCP 工具包装成 [MemoryTools]，
 * 从而零改造无缝接入 OpenAI（[com.simplechat.app.net.SearchChatStream]）与
 * Anthropic（[com.simplechat.app.net.anthropic.AnthropicMemoryStream]）双通道工具循环。
 */
internal class McpToolSession(
    servers: List<McpServerConfig>,
    private val client: McpClient,
    private val isActive: () -> Boolean = { true },
    private val isServerActive: (McpServerConfig) -> Boolean = { true },
    private val onToolStatus: (String?) -> Unit = {},
) : MemoryTools {

    private data class Binding(
        val server: McpServerConfig,
        val rawName: String,
        val exposedName: String,
        val spec: McpToolSpec,
    )

    private val bindings: Map<String, Binding>
    override val definitions: List<ToolDto>
    override val policy: String

    init {
        val ordered = LinkedHashMap<String, Binding>()
        val defs = mutableListOf<ToolDto>()
        servers.filter { it.enabled && it.tools.isNotEmpty() }.forEachIndexed { serverIndex, server ->
            server.tools.forEach { spec ->
                var exposed = McpProtocol.namespacedToolName(serverIndex + 1, spec.name)
                var suffix = 2
                while (exposed in ordered) {
                    exposed = "${exposed.take(58)}_$suffix"
                    suffix++
                }
                val binding = Binding(server, spec.name, exposed, spec)
                ordered[exposed] = binding
                val desc = buildString {
                    append("[MCP: ").append(server.name).append("] ")
                    append(spec.description.ifBlank { spec.name })
                }
                defs += ToolDto(
                    function = buildJsonObject {
                        put("name", exposed)
                        put("description", desc)
                        put("parameters", McpProtocol.parseInputSchema(spec.inputSchemaJson))
                    },
                )
            }
        }
        bindings = ordered
        definitions = defs
        policy = if (defs.isEmpty()) {
            ""
        } else {
            val serverNames = servers.filter { it.enabled && it.tools.isNotEmpty() }.joinToString(", ") { it.name }
            "Remote MCP tools enabled for this turn (servers: $serverNames). " +
                "Call an MCP tool only when it directly helps answer the user's request, " +
                "and report tool errors honestly without fabricating results."
        }
    }

    override suspend fun execute(name: String, arguments: String): String {
        if (!isActive()) {
            return """{"status":"rejected","reason":"本轮生成已结束，MCP 工具未执行。"}"""
        }
        val binding = bindings[name]
            ?: return """{"status":"rejected","reason":"本轮未提供此 MCP 工具"}"""
        onToolStatus("${binding.server.name} · ${binding.rawName}")
        return try {
            client.callTool(binding.server, binding.rawName, arguments) {
                isActive() && isServerActive(binding.server)
            }.fold(
                onSuccess = { it },
                onFailure = { err ->
                    buildJsonObject {
                        put("status", "error")
                        put("reason", err.message.orEmpty().ifBlank { "MCP tool call failed" })
                    }.toString()
                },
            )
        } finally {
            onToolStatus(null)
        }
    }
}
