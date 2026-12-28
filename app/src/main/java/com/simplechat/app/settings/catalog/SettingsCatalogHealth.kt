package com.simplechat.app.settings.catalog

import com.simplechat.app.data.AppLanguage
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.GatewayKeyHealthStatus
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ProviderKind
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 零模型离线配置健康体检纯函数。 */
internal fun evaluateSettingsHealth(inputs: SettingsCatalogLogic.HealthInputs): List<SettingHealthItem> {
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
    val profileLabel = activeProfile?.name?.ifBlank { null } ?: SettingsCatalogLogic.safeProviderName(providerKind)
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
        !SettingsCatalogLogic.searchConfiguration(stored, inputs.mediaConfig).hasSearchKeys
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
