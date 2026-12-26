package com.simplechat.app.settings.catalog

import com.simplechat.app.data.AppLanguage
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.ContextBudget
import com.simplechat.app.data.SearchTokens
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.data.deepSeekSearchKeys
import com.simplechat.app.mcp.McpServerConfig
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.TtsModelExpressive
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.memory.MemoryRules
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.notes.StickyNoteState
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.GatewayKeyHealthStatus
import com.simplechat.app.net.GatewayKeyRuntimeHealth
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.WebSearchProvider
import com.simplechat.app.settings.catalog.SettingsCatalogRegistry.Keys
import com.simplechat.app.ui.chat.ReasoningLevel
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 纯 Kotlin 的设置搜索、脱敏、值规范化、耦合冲突检测与离线健康体检逻辑（零 Android 依赖，供 JVM 单测直接覆盖）。
 */
internal object SettingsCatalogLogic {

    sealed interface ValueValidation {
        data class Valid(val normalizedRaw: String, val display: String) : ValueValidation
        data class Invalid(val reason: String) : ValueValidation
    }

    data class HealthInputs(
        val stored: StoredSettings,
        val mediaConfig: MediaConfig,
        val memoryState: MemoryState,
        val mcpServers: List<McpServerConfig>,
        val medicationState: MedicationState,
        val keyHealth: Map<String, GatewayKeyRuntimeHealth>,
        val notificationsAllowed: Boolean,
        val nowEpochMs: Long = System.currentTimeMillis(),
        val stickyNotesState: StickyNoteState = StickyNoteState(),
    )

    private val TIME_HH_MM = Regex("""^(\d{1,2}):(\d{2})$""")
    private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val EXTRA_CREDENTIAL_PATTERN = Regex("""(?i)(?<![A-Za-z0-9_])mqb_[A-Za-z0-9_-]{8,}""")

    internal fun safeProviderName(kind: ProviderKind): String =
        runCatching { kind.displayName }.getOrDefault(kind.name)

    /** 密钥掩码：绝不输出完整明文。 */
    fun maskSecret(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "未配置"
        if (trimmed.length <= 8) return "••••"
        return trimmed.take(4) + "••••" + trimmed.takeLast(4)
    }

    /** 脱敏 URL：剥离 userinfo、query 参数与 fragment，仅保留 scheme://host[:port]/path。 */
    fun sanitizeUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val parsed = trimmed.toHttpUrlOrNull() ?: return "(无效地址)"
        val defaultPort = (parsed.scheme == "https" && parsed.port == 443) ||
            (parsed.scheme == "http" && parsed.port == 80)
        val portPart = if (defaultPort) "" else ":${parsed.port}"
        val path = parsed.encodedPath.trimEnd('/')
        return "${parsed.scheme}://${parsed.host}$portPart$path"
    }

    fun containsCredential(text: String): Boolean =
        MemoryRules.containsCredential(text) || EXTRA_CREDENTIAL_PATTERN.containsMatchIn(text)

    /** 判断某条写入请求相对当前值是否属于无变化（兼容带元数据的回滚编码，如会话模型锁）。 */
    fun isNoOpChange(key: String, oldRaw: String, newRaw: String): Boolean {
        if (oldRaw == newRaw) return true
        if (key == Keys.API_CONVERSATION_MODEL_LOCK) {
            val oldLocked = oldRaw == "true" || oldRaw.startsWith("true::")
            val newLocked = newRaw == "true" || newRaw.startsWith("true::")
            return oldLocked == newLocked
        }
        return false
    }

    /** 复用 `SearchTokens` 的中文二元分词 + 英文词匹配评分，用于本地离线搜索与模型目录检索。 */
    fun scoreDescriptor(descriptor: SettingDescriptor, rawQuery: String): Float {
        val query = rawQuery.trim()
        if (query.isEmpty()) return 1f
        val normQuery = SearchTokens.normalize(query)
        val normKey = SearchTokens.normalize(descriptor.key)
        val normTitleZh = SearchTokens.normalize(descriptor.titleZh)
        val normTitleEn = SearchTokens.normalize(descriptor.titleEn)
        val normSummary = SearchTokens.normalize("${descriptor.summaryZh} ${descriptor.summaryEn} ${descriptor.couplingNotesZh}")
        val normKeywords = descriptor.keywords.map(SearchTokens::normalize)
        val normCategory = SearchTokens.normalize("${descriptor.category.id} ${descriptor.category.titleZh} ${descriptor.category.titleEn}")

        var score = 0f

        if (normKey == normQuery || normTitleZh == normQuery || normTitleEn == normQuery) {
            score += 120f
        } else {
            if (normTitleZh.contains(normQuery) || normTitleEn.contains(normQuery)) score += 68f
            if (normKey.contains(normQuery)) score += 52f
            if (normKeywords.any { it == normQuery }) score += 62f
            else if (normKeywords.any { it.contains(normQuery) || (normQuery.length >= 2 && normQuery.contains(it)) }) score += 42f
            if (normSummary.contains(normQuery)) score += 26f
            if (normCategory.contains(normQuery)) score += 18f
        }

        // 基于 SearchTokens 的中文二元组 + 英文整词覆盖打分
        val queryTokens = extractSearchTokens(query)
        if (queryTokens.isNotEmpty()) {
            val titleTokens = extractSearchTokens("${descriptor.titleZh} ${descriptor.titleEn} ${descriptor.key}")
            val keywordTokens = extractSearchTokens(descriptor.keywords.joinToString(" "))
            val bodyTokens = extractSearchTokens("${descriptor.summaryZh} ${descriptor.summaryEn} ${descriptor.couplingNotesZh} ${descriptor.category.titleZh}")

            var matchedTokens = 0
            for (token in queryTokens) {
                val hitTitle = token in titleTokens || titleTokens.any { it.startsWith(token) && token.length >= 2 }
                val hitKeyword = token in keywordTokens || keywordTokens.any { it.startsWith(token) && token.length >= 2 }
                val hitBody = token in bodyTokens || bodyTokens.any { it.startsWith(token) && token.length >= 2 }
                if (hitTitle || hitKeyword || hitBody) {
                    matchedTokens++
                    if (hitTitle) score += 22f
                    if (hitKeyword) score += 16f
                    if (hitBody) score += 8f
                }
            }
            if (matchedTokens == 0 && score == 0f) return 0f
            val coverage = matchedTokens.toFloat() / queryTokens.size.toFloat()
            score += coverage * 24f
        }

        // 同分时略偏向可写项与非 L3 项，但若明确搜密钥/清空则 L3 靠关键词依然稳居第一
        if (score > 0f && descriptor.isWritable) {
            score += 1.5f
        }
        return score
    }

    private fun extractSearchTokens(text: String): Set<String> {
        val indexed = SearchTokens.index(text)
        if (indexed.isBlank()) return emptySet()
        return indexed.split(' ').filterTo(LinkedHashSet()) { it.isNotEmpty() }
    }

    fun parseBoolean(raw: String): Boolean? = when (raw.trim().lowercase(Locale.ROOT)) {
        "true", "1", "yes", "y", "on", "enable", "enabled", "开", "开启", "打开", "启用", "是" -> true
        "false", "0", "no", "n", "off", "disable", "disabled", "关", "关闭", "停用", "否" -> false
        else -> null
    }

    fun parseIntWithSuffix(raw: String): Int? {
        val cleaned = raw.trim().lowercase(Locale.ROOT).replace(",", "").replace("_", "")
        if (cleaned.isEmpty()) return null
        if (cleaned in setOf("auto", "自动", "智能推荐", "default", "默认")) return 0
        if (cleaned in setOf("max", "model_max", "modelmax", "模型上限", "上限", "-1")) return -1
        if (cleaned.endsWith("k")) {
            val base = cleaned.dropLast(1).toDoubleOrNull() ?: return null
            return (base * 1000.0).roundToInt()
        }
        if (cleaned.endsWith("m")) {
            val base = cleaned.dropLast(1).toDoubleOrNull() ?: return null
            return (base * 1_000_000.0).roundToInt()
        }
        return cleaned.toIntOrNull()
    }

    fun formatBool(value: Boolean): String = if (value) "已开启" else "已关闭"

    fun formatContextCap(cap: Int): String = when (cap) {
        ContextBudget.AUTO_CAP -> "智能推荐"
        ContextBudget.MODEL_MAX_CAP -> "模型上限"
        else -> TokenEstimate.format(cap)
    }

    fun formatMaxTokens(maxTokens: Int): String = when {
        maxTokens <= 0 -> "自动"
        maxTokens % 1024 == 0 -> "${maxTokens / 1024}K"
        else -> TokenEstimate.format(maxTokens)
    }

    fun formatFloatCompact(value: Float): String {
        val rounded = (value * 1000f).roundToInt() / 1000f
        return if (rounded == rounded.toInt().toFloat()) {
            String.format(Locale.US, "%.1f", rounded)
        } else {
            rounded.toString().trimEnd('0').trimEnd('.')
        }
    }

    fun formatSignedRate(value: Int): String = when {
        value > 0 -> "+$value"
        value < 0 -> "-${-value}"
        else -> "0"
    }

    fun formatOptionLabel(spec: SettingValueSpec, rawValue: String): String {
        return when (spec) {
            SettingValueSpec.Bool -> parseBoolean(rawValue)?.let(::formatBool) ?: rawValue
            is SettingValueSpec.EnumChoice -> spec.options.firstOrNull {
                it.value.equals(rawValue.trim(), ignoreCase = true)
            }?.labelZh ?: rawValue
            is SettingValueSpec.IntSteps -> {
                val parsed = rawValue.trim().toIntOrNull()
                spec.values.firstOrNull { it.value == parsed }?.labelZh ?: rawValue
            }
            is SettingValueSpec.IntRange -> {
                val parsed = rawValue.trim().toIntOrNull()
                if (parsed == null) rawValue
                else if (spec.unit.isNotBlank()) "$parsed ${spec.unit}"
                else formatSignedRate(parsed)
            }
            is SettingValueSpec.FloatRange -> rawValue.trim().toFloatOrNull()?.let(::formatFloatCompact) ?: rawValue
            else -> rawValue
        }
    }

    /**
     * 静态规格值校验与规范化（处理 Bool / EnumChoice / IntRange / FloatRange / IntSteps / Text，
     * 并对 L3 / L0 与凭据明文执行强拦截）。
     */
    fun validateStaticValue(descriptor: SettingDescriptor, rawValue: String): ValueValidation {
        if (descriptor.riskLevel == SettingRiskLevel.L3_FORBIDDEN || descriptor.valueSpec is SettingValueSpec.ActionOnly) {
            return ValueValidation.Invalid("「${descriptor.titleZh}」属于高危安全项（L3），永不允许模型自动修改，请前往「${descriptor.route.labelZh}」手动操作。")
        }
        if (descriptor.riskLevel == SettingRiskLevel.L0_DIAGNOSTIC || descriptor.valueSpec is SettingValueSpec.ReadOnly) {
            return ValueValidation.Invalid("「${descriptor.titleZh}」为只读诊断项，不支持写入。")
        }
        if (containsCredential(rawValue)) {
            return ValueValidation.Invalid("检测到疑似 API Key、令牌或密码内容，已按安全红线拦截；密钥请在设置页手动填写。")
        }

        // 特殊格式：打卡提醒时刻 HH:mm
        if (descriptor.key == Keys.MEDICATION_REMINDER_TIME) {
            val match = TIME_HH_MM.matchEntire(rawValue.trim())
                ?: return ValueValidation.Invalid("时间格式须为 24 小时制 HH:mm（例如 20:00）。")
            val hour = match.groupValues[1].toIntOrNull() ?: -1
            val minute = match.groupValues[2].toIntOrNull() ?: -1
            if (hour !in 0..23 || minute !in 0..59) {
                return ValueValidation.Invalid("小时须在 0–23，分钟须在 0–59。")
            }
            val formatted = LocalTime.of(hour, minute).format(TIME_FMT)
            return ValueValidation.Valid(formatted, formatted)
        }

        // 特殊格式：字号倍率吸附到 6 档之一
        if (descriptor.key == Keys.APPEARANCE_FONT_SCALE) {
            val spec = descriptor.valueSpec as SettingValueSpec.EnumChoice
            val trimmed = rawValue.trim()
            spec.options.firstOrNull {
                it.value.equals(trimmed, ignoreCase = true) ||
                    it.labelZh.equals(trimmed, ignoreCase = true) ||
                    it.labelEn.equals(trimmed, ignoreCase = true)
            }?.let { return ValueValidation.Valid(it.value, it.labelZh) }
            val numeric = trimmed.removeSuffix("x").removeSuffix("×").toFloatOrNull()
                ?: return ValueValidation.Invalid("字号倍率无效，可选档位：0.85 / 0.925 / 1.0 / 1.1 / 1.2 / 1.3。")
            val nearest = spec.options.minByOrNull { abs((it.value.toFloatOrNull() ?: 1f) - numeric) }
                ?: return ValueValidation.Invalid("字号倍率无效。")
            return ValueValidation.Valid(nearest.value, nearest.labelZh)
        }

        return when (val spec = descriptor.valueSpec) {
            SettingValueSpec.Bool -> {
                val parsed = parseBoolean(rawValue)
                    ?: return ValueValidation.Invalid("「${descriptor.titleZh}」需要布尔值（true/false）。")
                ValueValidation.Valid(parsed.toString(), formatBool(parsed))
            }
            is SettingValueSpec.EnumChoice -> {
                val trimmed = rawValue.trim()
                val matched = spec.options.firstOrNull { opt ->
                    opt.value.equals(trimmed, ignoreCase = true) ||
                        opt.labelZh.equals(trimmed, ignoreCase = true) ||
                        opt.labelEn.equals(trimmed, ignoreCase = true)
                } ?: return ValueValidation.Invalid(
                    "「${descriptor.titleZh}」不支持取值「$trimmed」，可选：${spec.options.joinToString(" / ") { it.value }}。",
                )
                ValueValidation.Valid(matched.value, matched.labelZh)
            }
            is SettingValueSpec.IntRange -> {
                val parsed = parseIntWithSuffix(rawValue)
                    ?: return ValueValidation.Invalid("「${descriptor.titleZh}」需要整数（范围 ${spec.min}..${spec.max}）。")
                if (parsed !in spec.min..spec.max) {
                    return ValueValidation.Invalid("「${descriptor.titleZh}」超出有效范围（${spec.min}..${spec.max}）。")
                }
                val snapped = if (spec.step > 1 && parsed != 0) {
                    ((parsed.toFloat() / spec.step).roundToInt() * spec.step).coerceIn(spec.min, spec.max)
                } else {
                    parsed
                }
                val display = when {
                    descriptor.key == Keys.API_MODEL_CONTEXT_WINDOW_OVERRIDE ||
                        descriptor.key == Keys.API_MODEL_MAX_OUTPUT_OVERRIDE ->
                        if (snapped == 0) "自动（清除覆盖）" else TokenEstimate.format(snapped)
                    spec.unit.isNotBlank() -> "$snapped ${spec.unit}"
                    else -> formatSignedRate(snapped)
                }
                ValueValidation.Valid(snapped.toString(), display)
            }
            is SettingValueSpec.FloatRange -> {
                val parsed = rawValue.trim().toFloatOrNull()
                if (parsed == null || !parsed.isFinite()) {
                    return ValueValidation.Invalid("「${descriptor.titleZh}」需要数字（范围 ${spec.min}..${spec.max}）。")
                }
                if (parsed < spec.min - 1e-4f || parsed > spec.max + 1e-4f) {
                    return ValueValidation.Invalid("「${descriptor.titleZh}」超出有效范围（${spec.min}..${spec.max}）。")
                }
                val clamped = parsed.coerceIn(spec.min, spec.max)
                val rounded = (clamped * 100f).roundToInt() / 100f
                val display = formatFloatCompact(rounded)
                ValueValidation.Valid(display, display)
            }
            is SettingValueSpec.IntSteps -> {
                val trimmed = rawValue.trim()
                val byLabel = spec.values.firstOrNull {
                    it.labelZh.equals(trimmed, ignoreCase = true) ||
                        it.labelEn.equals(trimmed, ignoreCase = true)
                }
                if (byLabel != null) {
                    return ValueValidation.Valid(byLabel.value.toString(), byLabel.labelZh)
                }
                val parsed = parseIntWithSuffix(trimmed)
                    ?: return ValueValidation.Invalid(
                        "「${descriptor.titleZh}」可选档位：${spec.values.joinToString(" / ") { "${it.value}(${it.labelZh})" }}。",
                    )
                // 对 max_tokens / context_cap 兼容 4K=4096 与 4000 写法
                val exact = spec.values.firstOrNull { it.value == parsed }
                    ?: if (descriptor.key == Keys.CHAT_MAX_TOKENS && parsed > 0) {
                        spec.values.filter { it.value > 0 }.minByOrNull { abs(it.value - parsed) }
                            ?.takeIf { abs(it.value - parsed) <= 1024 }
                    } else if (descriptor.key == Keys.CHAT_CONTEXT_CAP && parsed > 0) {
                        val snapped = ContextBudget.snapCap(parsed)
                        spec.values.firstOrNull { it.value == snapped }
                    } else null
                val chosen = exact ?: return ValueValidation.Invalid(
                    "「${descriptor.titleZh}」不支持档位 $parsed，可选：${spec.values.joinToString(" / ") { "${it.value}(${it.labelZh})" }}。",
                )
                ValueValidation.Valid(chosen.value.toString(), chosen.labelZh)
            }
            is SettingValueSpec.Text -> {
                val trimmed = rawValue.trim()
                if (!spec.allowBlank && trimmed.isEmpty()) {
                    return ValueValidation.Invalid("「${descriptor.titleZh}」不能为空。")
                }
                if (trimmed.length > spec.maxLength) {
                    return ValueValidation.Invalid("「${descriptor.titleZh}」长度超出限制（最多 ${spec.maxLength} 字符）。")
                }
                val display = if (trimmed.isEmpty()) "(留空 / 恢复默认)" else trimmed.take(48) + if (trimmed.length > 48) "…" else ""
                ValueValidation.Valid(trimmed, display)
            }
            is SettingValueSpec.DynamicChoice -> ValueValidation.Valid(rawValue.trim(), rawValue.trim())
            SettingValueSpec.ReadOnly, SettingValueSpec.ActionOnly ->
                ValueValidation.Invalid("「${descriptor.titleZh}」不可直接修改。")
        }
    }

    data class SearchConfiguration(
        val preferredKeyCount: Int,
        val alternateKeyCount: Int,
        val officialDeepSeekConfigured: Boolean,
    ) {
        val hasSearchKeys: Boolean get() = preferredKeyCount > 0 || alternateKeyCount > 0 || officialDeepSeekConfigured
    }

    fun searchConfiguration(stored: StoredSettings, media: MediaConfig): SearchConfiguration {
        fun keyCount(provider: WebSearchProvider) = try {
            media.webSearchKeys(provider).size
        } catch (_: AppTextException) {
            // 一家服务的密钥格式无效时，其他搜索来源仍可独立使用。
            0
        }
        return SearchConfiguration(
            preferredKeyCount = keyCount(media.searchProvider),
            alternateKeyCount = keyCount(media.searchProvider.alternate),
            officialDeepSeekConfigured = stored.deepSeekSearchKeys().isNotEmpty(),
        )
    }

    /** 零模型离线配置健康体检纯函数。 */
    fun evaluateHealthItems(inputs: HealthInputs): List<SettingHealthItem> {
        val issues = mutableListOf<SettingHealthItem>()
        val stored = inputs.stored
        val english = when (AppLanguage.fromId(stored.languageId)) {
            AppLanguage.EN -> true
            AppLanguage.ZH -> false
            AppLanguage.SYSTEM -> Locale.getDefault().language != "zh"
        }
        fun text(zh: String, en: String) = if (english) en else zh
        val providerKind = runCatching { ProviderKind.valueOf(stored.providerId) }.getOrDefault(ProviderKind.DEEPSEEK)
        val activeProfile = stored.activeProfile
        val effectiveUrl = stored.baseUrl.ifBlank { providerKind.defaultBaseUrl }.trim()

        // 1. 主 API Key 缺失检查（冷启动最常见痛点）
        val profileLabel = activeProfile?.name?.ifBlank { null } ?: safeProviderName(providerKind)
        if (!stored.hasKey && providerKind != ProviderKind.OPENCODE_GO) {
            issues += SettingHealthItem(
                id = "missing_api_key",
                severity = SettingHealthSeverity.ERROR,
                title = text("尚未配置主聊天 API Key", "Chat API key missing"),
                detail = text("当前连接「$profileLabel」没有可用密钥，无法发起对话与 AI 设置问答。", "No usable key for $profileLabel. Add one to enable chat and the settings assistant."),
                route = AppSettingRoute.API_KEYS,
                actionLabel = text("去配置密钥", "Configure keys"),
            )
        }

        // 2. Base URL 合法性检查
        val parsedUrl = effectiveUrl.toHttpUrlOrNull()
        if (effectiveUrl.isEmpty() || parsedUrl == null || parsedUrl.scheme !in setOf("http", "https")) {
            issues += SettingHealthItem(
                id = "invalid_base_url",
                severity = SettingHealthSeverity.ERROR,
                title = text("当前网关 Base URL 格式异常", "Invalid gateway URL"),
                detail = text("当前连接的 Base URL 为空或不是有效的 HTTP(S) 地址，所有聊天请求都会失败。", "Enter a valid gateway URL for this connection."),
                route = AppSettingRoute.API,
                actionLabel = text("检查接口地址", "Check gateway URL"),
            )
        }

        // 3. GatewayKeyPool 冷却与鉴权异常检查
        val enabledKeys = activeProfile?.activeKeys.orEmpty()
        if (enabledKeys.isNotEmpty() && inputs.keyHealth.isNotEmpty()) {
            val cooling = enabledKeys.mapNotNull { entry ->
                val h = inputs.keyHealth[entry.id]
                if (h != null && h.isCoolingAt(inputs.nowEpochMs)) entry to h else null
            }
            if (cooling.isNotEmpty()) {
                val allCooling = cooling.size >= enabledKeys.size
                val minRemainSec = cooling.minOf { (_, h) ->
                    ((h.cooldownUntilEpochMs - inputs.nowEpochMs) / 1000L).coerceAtLeast(1L)
                }
                val hasAuthIssue = cooling.any { (_, h) -> h.status == GatewayKeyHealthStatus.COOLING_AUTH_OR_QUOTA }
                issues += SettingHealthItem(
                    id = "key_pool_cooling",
                    severity = if (allCooling) SettingHealthSeverity.ERROR else SettingHealthSeverity.WARNING,
                    title = if (allCooling) text("当前连接所有密钥均处于冷却中", "All keys on this connection are cooling down") else text("密钥池有 ${cooling.size}/${enabledKeys.size} 把密钥正在冷却", "${cooling.size} of ${enabledKeys.size} keys are cooling down"),
                    detail = buildString {
                        append(if (hasAuthIssue) text("检测到鉴权或额度错误（401/402），", "Authorization or quota error (401/402). ") else text("检测到速率限制或上游故障（429/5xx），", "Rate limit or upstream error (429/5xx). "))
                        append(text("最快约 ${minRemainSec} 秒后恢复，可在密钥池页查看详情或手动重置冷却。", "Earliest retry in ${minRemainSec}s. View details or reset cooldown in the key pool."))
                    },
                    route = AppSettingRoute.API_KEYS,
                    actionLabel = text("查看密钥池", "View key pool"),
                )
            }
        }

        // 4. 兼容通道的首选、备用和官方搜索均未配置
        if (stored.webSearch && stored.resolvedApiStyle == ApiStyle.OPENAI &&
            !searchConfiguration(stored, inputs.mediaConfig).hasSearchKeys
        ) {
            issues += SettingHealthItem(
                id = "web_search_missing_key",
                severity = SettingHealthSeverity.WARNING,
                title = text("已开启联网搜索，但没有可用的搜索密钥", "Web search is on without a usable search key"),
                detail = text(
                    "请配置 Tavily 或博查（Bocha）密钥，或在 API 设置中配置 DeepSeek 官方连接。官方搜索只发送关键词，单独按量计费。",
                    "Configure a Tavily or Bocha key, or add an official DeepSeek connection in API settings. DeepSeek Search receives only keywords and is billed separately by usage.",
                ),
                route = AppSettingRoute.SERVICES,
                actionLabel = text("去配置搜索密钥", "Configure search keys"),
            )
        }

        // 5. Remote MCP 启用但工具为空或令牌失效
        val enabledMcp = inputs.mcpServers.filter { it.enabled }
        val brokenMcp = enabledMcp.filter { it.tokenUnavailable || it.tools.isEmpty() }
        if (brokenMcp.isNotEmpty()) {
            val names = brokenMcp.joinToString("、") { it.name }
            issues += SettingHealthItem(
                id = "mcp_needs_sync",
                severity = SettingHealthSeverity.WARNING,
                title = text("有 ${brokenMcp.size} 个已启用的 MCP 服务未就绪", "${brokenMcp.size} enabled MCP servers need attention"),
                detail = text("服务「$names」尚未同步工具或加密令牌不可读，请前往 MCP 页重新同步或补填令牌。", "Check tools and access tokens for $names on the MCP page."),
                route = AppSettingRoute.MCP,
                actionLabel = text("检查 MCP", "Check MCP"),
            )
        }

        // 6. Embedding 开启但未配全
        if (inputs.mediaConfig.embeddingEnabled && !inputs.mediaConfig.hasEmbedding) {
            issues += SettingHealthItem(
                id = "embedding_incomplete",
                severity = SettingHealthSeverity.INFO,
                title = text("语义向量检索未配齐密钥/地址", "Semantic search setup is incomplete"),
                detail = text("已开启语义检索开关，但尚未配置完整的 Embedding Base URL 与 API Key，当前自动回落本地全文检索。", "Local full-text search is active until an embedding URL and key are configured."),
                route = AppSettingRoute.SERVICES,
                actionLabel = text("配置向量服务", "Configure embeddings"),
            )
        }

        // 7. 提醒/实时活动开启但系统通知权限未授予
        if (!inputs.notificationsAllowed && (
                stored.liveUpdatesEnabled ||
                    inputs.medicationState.enabled ||
                    inputs.memoryState.remindersEnabled ||
                    inputs.stickyNotesState.remindersEnabled
                )
        ) {
            issues += SettingHealthItem(
                id = "notification_permission_missing",
                severity = SettingHealthSeverity.WARNING,
                title = text("系统通知权限未授予", "Notifications are disabled"),
                detail = text(
                    if (inputs.medicationState.privacyEnabled) "系统通知权限关闭，后台完成通知与定时提醒将无法弹出。"
                    else "已开启超级岛保活、打卡提醒、记忆提醒或便签提醒，但系统通知权限关闭，后台完成通知与定时提醒将无法弹出。",
                    "Enable system notifications for background updates and scheduled reminders.",
                ),
                route = AppSettingRoute.SETTINGS_ROOT,
                actionLabel = text("去开启权限", "Enable notifications"),
            )
        }

        // 8. 当前模型窗口未知提示
        val baseModel = ModelCatalog.find(providerKind, stored.modelId)
        val activeModel = activeProfile?.applyOverrides(baseModel) ?: baseModel
        if (!activeModel.isKnownWindow && stored.hasKey) {
            issues += SettingHealthItem(
                id = "unknown_model_window",
                severity = SettingHealthSeverity.INFO,
                title = text("当前模型上下文窗口未确认", "Model context window is unknown"),
                detail = text("模型「${activeModel.id}」不在内置目录中且未手动覆写窗口，自动档按保守 32K 估算。", "No context limit is configured for ${activeModel.id}. Automatic mode estimates 32K."),
                route = AppSettingRoute.API_MODELS,
                actionLabel = text("设置模型窗口", "Set context window"),
            )
        }

        return issues
    }

    /**
     * 针对完整提案批次计算跨项耦合与遮蔽警告（考虑同一批次内的联动修改，避免误报）。
     */
    fun attachCouplingWarnings(
        items: List<SettingProposalItem>,
        stored: StoredSettings,
        mediaConfig: MediaConfig,
        activeModel: ModelInfo,
        conversationModelLocked: Boolean,
        hasSearchKeys: Boolean,
    ): Pair<List<SettingProposalItem>, List<String>> {
        val byKey = items.associateBy { it.key }
        val batchWarnings = mutableListOf<String>()

        // 推演本批变更应用后的关键联动状态
        val nextReasoning = byKey[Keys.CHAT_REASONING_LEVEL]?.newValueRaw ?: stored.reasoningLevelId
        val nextThinkingOverride = byKey[Keys.API_MODEL_THINKING_OVERRIDE]?.newValueRaw
        val nextSupportsThinking = when (nextThinkingOverride) {
            "ON" -> true
            "OFF" -> false
            else -> activeModel.supportsThinking
        }
        val nextThinkingEnabled = nextSupportsThinking &&
            runCatching { ReasoningLevel.valueOf(nextReasoning) }.getOrDefault(ReasoningLevel.OFF).enabled

        val nextModelLocked = byKey[Keys.API_CONVERSATION_MODEL_LOCK]?.newValueRaw?.let(::parseBoolean)
            ?: conversationModelLocked

        val nextStyleId = byKey[Keys.API_STYLE]?.newValueRaw ?: stored.apiStyleId
        val providerKind = runCatching { ProviderKind.valueOf(stored.providerId) }.getOrDefault(ProviderKind.DEEPSEEK)
        val nextResolvedApiStyle = ApiStyle.resolve(providerKind, nextStyleId, stored.baseUrl)

        val nextFollowSystemFont = byKey[Keys.APPEARANCE_FOLLOW_SYSTEM_FONT]?.newValueRaw?.let(::parseBoolean)
            ?: stored.followSystemFont

        val nextTtsModel = byKey[Keys.MEDIA_TTS_MODEL]?.newValueRaw ?: mediaConfig.ttsModel

        val enriched = items.map { item ->
            val notes = mutableListOf<String>()
            when (item.key) {
                Keys.API_MODEL, Keys.API_ACTIVE_PROFILE -> {
                    if (item.scope == SettingScope.GLOBAL && nextModelLocked) {
                        notes += "当前会话已开启「记住本会话模型」锁定，修改全局连接/模型不会影响当前会话；如需改本会话请改用单会话作用域或先关闭锁模型。"
                    }
                }
                Keys.CHAT_TEMPERATURE -> {
                    if (nextThinkingEnabled) {
                        notes += "当前思考模式处于开启状态（$nextReasoning），temperature 在思考开启时会被服务端静默忽略；如需生效请同时关闭思考。"
                    }
                }
                Keys.CHAT_TOP_P -> {
                    if (!nextThinkingEnabled) {
                        notes += "当前未开启思考模式，top_p 仅在深度思考开启时生效。"
                    }
                }
                Keys.CHAT_REASONING_LEVEL -> {
                    if (item.newValueRaw != "OFF" && !nextSupportsThinking) {
                        notes += "当前模型「${activeModel.id}」在能力表中标记为不支持思考，开启档位可能不会生效，除非同时设置模型思考能力覆盖（api.model_thinking_override = ON）。"
                    }
                }
                Keys.API_OFF_THINKING_AS_LOW -> {
                    if (nextResolvedApiStyle != ApiStyle.OPENAI) {
                        notes += "当前解析协议为 ${nextResolvedApiStyle.name}，此项仅在 OpenAI 兼容通道下生效。"
                    }
                }
                Keys.CHAT_WEB_SEARCH -> {
                    if (item.newValueRaw == "true" && nextResolvedApiStyle == ApiStyle.OPENAI && !hasSearchKeys) {
                        notes += "兼容通道缺少可用的搜索密钥。请在「模型与多模态服务」配置 Tavily 或博查（Bocha），或配置单独按量计费的 DeepSeek 官方连接。"
                    }
                }
                Keys.CHAT_CONTEXT_CAP -> {
                    if (item.newValueRaw == ContextBudget.MODEL_MAX_CAP.toString() &&
                        activeModel.contextWindow > ContextBudget.PRICING_CLIFF_TOKENS
                    ) {
                        notes += "当前模型窗口超过 200K，使用模型上限可能触发长上下文阶梯高价。"
                    }
                }
                Keys.APPEARANCE_FONT_SCALE -> {
                    if (nextFollowSystemFont) {
                        notes += "当前已开启「字号跟随系统设置」，手动字号倍率不会立即生效，建议同时关闭字号跟随系统。"
                    }
                }
                Keys.MEDIA_TTS_TONE_MODE -> {
                    if (nextTtsModel != TtsModelExpressive) {
                        notes += "当前云端朗读模型为 $nextTtsModel，语气风格仅在表现力增强版（$TtsModelExpressive）生效。"
                    }
                }
            }
            val joined = notes.joinToString(" ")
            if (joined.isNotEmpty()) batchWarnings += "${item.title}：$joined"
            item.copy(warningNote = joined)
        }
        return enriched to batchWarnings.distinct()
    }
}
