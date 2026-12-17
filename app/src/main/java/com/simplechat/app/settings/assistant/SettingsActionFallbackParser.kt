package com.simplechat.app.settings.assistant

import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingChangeRequest
import com.simplechat.app.settings.catalog.SettingsAssistantContext
import com.simplechat.app.settings.catalog.SettingsCatalogEngine
import com.simplechat.app.settings.catalog.SettingsChangeProposal
import com.simplechat.app.settings.catalog.SettingsNavigationAction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 非 Tool Calling 降级模式的解析结果。
 *
 * 所有提案均已通过 [SettingsCatalogEngine.buildProposal] 校验与 L3 拦截，
 * 所有跳转动作均已通过 [AppSettingRoute.fromWireName] 强枚举白名单过滤。
 */
data class SettingsFallbackParseResult(
    val cleanText: String,
    val proposals: List<SettingsChangeProposal> = emptyList(),
    val navActions: List<SettingsNavigationAction> = emptyList(),
    val hadActionBlock: Boolean = false,
    val parseError: Boolean = false,
)

/**
 * 不支持原生 Function Calling 的第三方中转/小模型的结构化降级协议解析器。
 *
 * 约定模型在自然语言答复末尾（可选）附加一个 `simplechat-settings-action` 围栏代码块：
 * ```simplechat-settings-action
 * {
 *   "summary": "省钱日常模式",
 *   "proposals": [
 *     {"key": "web_search", "value": "true", "scope": "global", "reason": "开启联网搜索"}
 *   ],
 *   "navigate": [
 *     {"route": "api_keys", "label": "前往配置 API 密钥池"}
 *   ]
 * }
 * ```
 *
 * 解析层绝不放宽任何安全约束：仍强制走 [SettingsCatalogEngine.buildProposal] 与
 * [AppSettingRoute.fromWireName]，畸形 JSON 优雅退化为纯文本零崩溃。
 */
object SettingsActionFallbackParser {

    const val FALLBACK_FENCE_TAG = "simplechat-settings-action"

    private const val MAX_PROPOSALS = 2
    private const val MAX_CHANGES_PER_PROPOSAL = 8
    private const val MAX_NAV_ACTIONS = 4
    private const val MAX_SUMMARY_CHARS = 160
    private const val MAX_REASON_CHARS = 140
    private const val MAX_NAV_LABEL_CHARS = 40

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val closedFenceRegex = Regex(
        pattern = """(?im)^[ \t]*```[ \t]*simplechat-settings-action[ \t]*\r?\n([\s\S]*?)^[ \t]*```[ \t]*(?:\r?\n|$)""",
    )

    private val openFenceStartRegex = Regex(
        pattern = """(?im)^[ \t]*```[ \t]*simplechat-settings-action[ \t]*(?:\r?\n|$)""",
    )

    private val extraBlankLinesRegex = Regex("""\n{3,}""")

    val FALLBACK_ACTION_PROTOCOL_PROMPT: String = buildString {
        appendLine("【纯文本兼容协议（当前模型不支持原生工具调用）】")
        appendLine("请直接基于上方提供的「脱敏诊断与设置目录」用清晰自然语言作答。")
        appendLine("若需要向用户提交「待确认设置修改提案」或附带「设置页直达跳转按钮」，请在回复最后附加且仅附加一个如下围栏代码块（严格合法 JSON，不要注释）：")
        appendLine("```$FALLBACK_FENCE_TAG")
        appendLine("{")
        appendLine("  \"summary\": \"一句话提案标题\",")
        appendLine("  \"proposals\": [")
        appendLine("    {\"key\": \"setting_key\", \"value\": \"目标新值字符串\", \"scope\": \"global\", \"reason\": \"简短原因\"}")
        appendLine("  ],")
        appendLine("  \"navigate\": [")
        appendLine("    {\"route\": \"允许的路由wireName\", \"label\": \"按钮文案\", \"highlight_key\": \"可选key\"}")
        appendLine("  ]")
        appendLine("}")
        appendLine("```")
        appendLine("规则：")
        appendLine("1. 若只需问答无需改动或跳转，请直接用自然语言回答，不要输出该代码块。")
        appendLine("2. proposals 中的设置不会自动生效，需用户点击卡片确认；切勿声称已修改完成。")
        appendLine("3. 严禁修改 L3 高危项（API Key/密钥池/Base URL/MCP URL/清空数据等），改用 navigate 引导前往对应设置页。")
        appendLine("4. route 必须从允许路由列表选择，不得编造；只使用上方目录中存在的 setting key。")
    }.trim()

    /**
     * 流式渲染时的文本清洗：隐藏已闭合或正在输出中的 `simplechat-settings-action` 围栏块，
     * 避免原始协议 JSON 在气泡中闪烁。
     */
    fun stripActionBlocksForDisplay(rawText: String, streaming: Boolean = false): String {
        if (rawText.isEmpty()) return ""
        var cleaned = closedFenceRegex.replace(rawText, "\n")
        if (streaming) {
            val openMatch = openFenceStartRegex.find(cleaned)
            if (openMatch != null) {
                cleaned = cleaned.substring(0, openMatch.range.first)
            } else {
                // 避免行尾正在逐字输出 ```simplechat-settings-action 时露出一半围栏头
                val lastFenceIdx = cleaned.lastIndexOf("```")
                if (lastFenceIdx >= 0) {
                    val tail = cleaned.substring(lastFenceIdx + 3)
                    if ('\n' !in tail && '\r' !in tail) {
                        val normalized = tail.trim().lowercase()
                        if (normalized.isNotEmpty() && FALLBACK_FENCE_TAG.startsWith(normalized)) {
                            cleaned = cleaned.substring(0, lastFenceIdx)
                        }
                    }
                }
            }
        }
        return normalizeCleanText(cleaned)
    }

    /**
     * 完整解析降级回复：剥离协议围栏，提取并严格校验提案与导航跳转动作。
     */
    suspend fun parse(
        rawText: String,
        engine: SettingsCatalogEngine,
        ctx: SettingsAssistantContext = SettingsAssistantContext(),
    ): SettingsFallbackParseResult {
        if (rawText.isBlank()) {
            return SettingsFallbackParseResult(cleanText = "")
        }

        val payloads = mutableListOf<String>()
        var stripped = closedFenceRegex.replace(rawText) { match ->
            payloads += match.groupValues[1].trim()
            "\n"
        }

        // 兜底处理流被截断导致末尾围栏未闭合的情况
        val unclosedMatch = openFenceStartRegex.find(stripped)
        if (unclosedMatch != null) {
            val tailPayload = stripped.substring(unclosedMatch.range.last + 1).trim()
            if (tailPayload.isNotEmpty()) payloads += tailPayload
            stripped = stripped.substring(0, unclosedMatch.range.first)
        }

        if (payloads.isEmpty()) {
            return SettingsFallbackParseResult(
                cleanText = rawText.trim(),
                hadActionBlock = false,
                parseError = false,
            )
        }

        val proposals = mutableListOf<SettingsChangeProposal>()
        val navActions = mutableListOf<SettingsNavigationAction>()
        val seenNavKeys = LinkedHashSet<Pair<AppSettingRoute, String?>>()
        var parseError = false

        for (payload in payloads) {
            if (payload.isBlank()) {
                parseError = true
                continue
            }
            val root = runCatching { json.parseToJsonElement(payload) as? JsonObject }.getOrNull()
            if (root == null) {
                parseError = true
                continue
            }

            if (proposals.size < MAX_PROPOSALS) {
                parseProposalsFromRoot(root, engine, ctx, remainingSlots = MAX_PROPOSALS - proposals.size)
                    .forEach { proposals += it }
            }

            val navArray = (root["navigate"] ?: root["nav"] ?: root["navigation"]) as? JsonArray
            if (navArray != null) {
                for (elem in navArray) {
                    if (navActions.size >= MAX_NAV_ACTIONS) break
                    val obj = elem as? JsonObject ?: continue
                    val rawRoute = (obj["route"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
                    val route = AppSettingRoute.fromWireName(rawRoute) ?: continue
                    val highlightKey = (obj["highlight_key"] as? JsonPrimitive)?.takeIf { it.isString }
                        ?.content?.trim()?.takeIf { it.isNotEmpty() && engine.descriptor(it) != null }
                    val label = (obj["label"] as? JsonPrimitive)?.takeIf { it.isString }
                        ?.content?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_NAV_LABEL_CHARS)
                        ?: route.labelZh
                    if (seenNavKeys.add(route to highlightKey)) {
                        navActions += SettingsNavigationAction(
                            route = route,
                            label = label,
                            highlightKey = highlightKey,
                        )
                    }
                }
            }
        }

        val prose = normalizeCleanText(stripped)
        val cleanText = when {
            prose.isNotBlank() -> prose
            proposals.isNotEmpty() || navActions.isNotEmpty() -> ""
            else -> rawText.trim()
        }

        return SettingsFallbackParseResult(
            cleanText = cleanText,
            proposals = proposals,
            navActions = navActions,
            hadActionBlock = true,
            parseError = parseError,
        )
    }

    private suspend fun parseProposalsFromRoot(
        root: JsonObject,
        engine: SettingsCatalogEngine,
        ctx: SettingsAssistantContext,
        remainingSlots: Int,
    ): List<SettingsChangeProposal> {
        if (remainingSlots <= 0) return emptyList()
        val topSummary = (root["summary"] as? JsonPrimitive)?.takeIf { it.isString }
            ?.content?.trim().orEmpty().take(MAX_SUMMARY_CHARS)
        val arr = (root["proposals"] ?: root["changes"]) as? JsonArray ?: return emptyList()
        if (arr.isEmpty()) return emptyList()

        // 兼容嵌套写法：proposals: [{"summary":"...", "changes":[...]}]
        val isNestedProposalObjects = arr.all { elem ->
            val obj = elem as? JsonObject
            obj != null && "key" !in obj && obj["changes"] is JsonArray
        }

        val built = mutableListOf<SettingsChangeProposal>()
        if (isNestedProposalObjects) {
            for (elem in arr) {
                if (built.size >= remainingSlots) break
                val obj = elem as? JsonObject ?: continue
                val subSummary = (obj["summary"] as? JsonPrimitive)?.takeIf { it.isString }
                    ?.content?.trim().orEmpty().take(MAX_SUMMARY_CHARS)
                    .ifBlank { topSummary.ifBlank { "设置修改提案" } }
                val subChanges = obj["changes"] as? JsonArray ?: continue
                val requests = extractChangeRequests(subChanges)
                if (requests.isEmpty()) continue
                val proposal = engine.buildProposal(requests, subSummary, ctx)
                if (proposal.items.isNotEmpty() || proposal.rejected.isNotEmpty()) {
                    built += proposal
                }
            }
        } else {
            val requests = extractChangeRequests(arr)
            if (requests.isNotEmpty()) {
                val summary = topSummary.ifBlank { "设置修改提案" }
                val proposal = engine.buildProposal(requests, summary, ctx)
                if (proposal.items.isNotEmpty() || proposal.rejected.isNotEmpty()) {
                    built += proposal
                }
            }
        }
        return built
    }

    private fun extractChangeRequests(array: JsonArray): List<SettingChangeRequest> {
        val requests = mutableListOf<SettingChangeRequest>()
        for (elem in array) {
            if (requests.size >= MAX_CHANGES_PER_PROPOSAL) break
            val obj = elem as? JsonObject ?: continue
            val key = (obj["key"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            if (key.isEmpty()) continue
            val rawValueElem = obj["value"]
            val rawValue = when {
                rawValueElem == null || rawValueElem is JsonNull -> ""
                rawValueElem is JsonPrimitive -> rawValueElem.content
                else -> continue
            }
            val scopeRaw = (obj["scope"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            val scope = SettingsToolSession.parseScope(scopeRaw)
            val reason = (obj["reason"] as? JsonPrimitive)?.takeIf { it.isString }
                ?.content?.trim().orEmpty().take(MAX_REASON_CHARS)
            requests += SettingChangeRequest(
                key = key,
                rawValue = rawValue,
                scope = scope,
                reason = reason,
            )
        }
        return requests
    }

    private fun normalizeCleanText(text: String): String =
        extraBlankLinesRegex.replace(text.replace("\r\n", "\n"), "\n\n").trim()
}
