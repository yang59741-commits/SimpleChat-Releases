package com.simplechat.app.settings.catalog

import com.simplechat.app.data.GatewayKeyEntry
import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.mcp.McpServerConfig
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.TtsModelExpressive
import com.simplechat.app.media.TtsModelStandard
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.net.GatewayKeyHealthStatus
import com.simplechat.app.net.GatewayKeyRuntimeHealth
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.settings.catalog.SettingsCatalogRegistry.Keys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsCatalogDiagnosticsTest {

    private fun proposalItem(
        key: String,
        newRaw: String,
        scope: SettingScope = SettingScope.GLOBAL,
    ): SettingProposalItem {
        val desc = requireDescriptor(key)
        return SettingProposalItem(
            id = "item-$key",
            key = desc.key,
            title = desc.titleZh,
            scope = scope,
            riskLevel = desc.riskLevel,
            route = desc.route,
            oldValueRaw = "",
            oldValueDisplay = "",
            newValueRaw = newRaw,
            newValueDisplay = newRaw,
            reason = "test",
        )
    }

    @Test
    fun couplingWarningsFlagShadowedSettingsAndClearWhenCoBatched() {
        val thinkingModel = ModelInfo(id = "deepseek-v4-pro", supportsThinking = true, contextWindow = 1_000_000, isKnownWindow = true)

        // 1. 全局切模型被单会话锁模型遮蔽；同批关闭锁模型后警告消失
        val (lockedItems, lockedWarns) = SettingsCatalogLogic.attachCouplingWarnings(
            items = listOf(proposalItem(Keys.API_MODEL, "p1::deepseek-flash", scope = SettingScope.GLOBAL)),
            stored = StoredSettings(),
            mediaConfig = MediaConfig(),
            activeModel = thinkingModel,
            conversationModelLocked = true,
            hasSearchKeys = true,
        )
        assertTrue("会话锁模型时改全局模型应触发遮蔽警告", lockedItems.single().warningNote.contains("锁定"))
        assertTrue(lockedWarns.isNotEmpty())

        val (unlockedItems, _) = SettingsCatalogLogic.attachCouplingWarnings(
            items = listOf(
                proposalItem(Keys.API_MODEL, "p1::deepseek-flash", scope = SettingScope.GLOBAL),
                proposalItem(Keys.API_CONVERSATION_MODEL_LOCK, "false", scope = SettingScope.CONVERSATION),
            ),
            stored = StoredSettings(),
            mediaConfig = MediaConfig(),
            activeModel = thinkingModel,
            conversationModelLocked = true,
            hasSearchKeys = true,
        )
        assertTrue("同批关闭模型锁定后不应误报遮蔽警告", unlockedItems.first().warningNote.isEmpty())

        // 2. 思考开启时调 temperature 发出静默忽略警告；同批关闭思考后清除
        val (tempWarnItems, _) = SettingsCatalogLogic.attachCouplingWarnings(
            items = listOf(proposalItem(Keys.CHAT_TEMPERATURE, "0.7")),
            stored = StoredSettings(reasoningLevelId = "HIGH"),
            mediaConfig = MediaConfig(),
            activeModel = thinkingModel,
            conversationModelLocked = false,
            hasSearchKeys = true,
        )
        assertTrue("思考开启时调 temperature 应警告静默忽略", tempWarnItems.single().warningNote.contains("忽略"))

        val (tempCleanItems, _) = SettingsCatalogLogic.attachCouplingWarnings(
            items = listOf(
                proposalItem(Keys.CHAT_TEMPERATURE, "0.7"),
                proposalItem(Keys.CHAT_REASONING_LEVEL, "OFF"),
            ),
            stored = StoredSettings(reasoningLevelId = "HIGH"),
            mediaConfig = MediaConfig(),
            activeModel = thinkingModel,
            conversationModelLocked = false,
            hasSearchKeys = true,
        )
        assertTrue("同批关闭思考后不应误报 temperature 警告", tempCleanItems.first().warningNote.isEmpty())

        // 3. 思考关闭时调 top_p 应告警
        val (topPWarnItems, _) = SettingsCatalogLogic.attachCouplingWarnings(
            items = listOf(proposalItem(Keys.CHAT_TOP_P, "0.97")),
            stored = StoredSettings(reasoningLevelId = "OFF"),
            mediaConfig = MediaConfig(),
            activeModel = thinkingModel,
            conversationModelLocked = false,
            hasSearchKeys = true,
        )
        assertTrue("未开思考时改 top_p 应告警", topPWarnItems.single().warningNote.contains("top_p"))

        // 4. 字号跟随系统开启时改手动字号应告警；同批关闭跟随后清除
        val (fontWarnItems, _) = SettingsCatalogLogic.attachCouplingWarnings(
            items = listOf(proposalItem(Keys.APPEARANCE_FONT_SCALE, "1.2")),
            stored = StoredSettings(followSystemFont = true),
            mediaConfig = MediaConfig(),
            activeModel = thinkingModel,
            conversationModelLocked = false,
            hasSearchKeys = true,
        )
        assertTrue(fontWarnItems.single().warningNote.contains("跟随系统"))

        val (fontCleanItems, _) = SettingsCatalogLogic.attachCouplingWarnings(
            items = listOf(
                proposalItem(Keys.APPEARANCE_FONT_SCALE, "1.2"),
                proposalItem(Keys.APPEARANCE_FOLLOW_SYSTEM_FONT, "false"),
            ),
            stored = StoredSettings(followSystemFont = true),
            mediaConfig = MediaConfig(),
            activeModel = thinkingModel,
            conversationModelLocked = false,
            hasSearchKeys = true,
        )
        assertTrue(fontCleanItems.first().warningNote.isEmpty())

        // 5. OpenAI 通道开联网搜索但无搜索密钥应告警
        val (searchWarnItems, _) = SettingsCatalogLogic.attachCouplingWarnings(
            items = listOf(proposalItem(Keys.CHAT_WEB_SEARCH, "true")),
            stored = StoredSettings(providerId = "CUSTOM", baseUrl = "https://relay.example.com/v1", apiStyleId = "OPENAI"),
            mediaConfig = MediaConfig(),
            activeModel = thinkingModel,
            conversationModelLocked = false,
            hasSearchKeys = false,
        )
        assertTrue(searchWarnItems.single().warningNote.contains("Tavily"))

        // 6. 标准版 TTS 改语气模式应告警；同批切换表现力版后清除
        val (ttsWarnItems, _) = SettingsCatalogLogic.attachCouplingWarnings(
            items = listOf(proposalItem(Keys.MEDIA_TTS_TONE_MODE, "WARM")),
            stored = StoredSettings(),
            mediaConfig = MediaConfig(ttsModel = TtsModelStandard),
            activeModel = thinkingModel,
            conversationModelLocked = false,
            hasSearchKeys = true,
        )
        assertTrue(ttsWarnItems.single().warningNote.contains(TtsModelExpressive))

        val (ttsCleanItems, _) = SettingsCatalogLogic.attachCouplingWarnings(
            items = listOf(
                proposalItem(Keys.MEDIA_TTS_TONE_MODE, "WARM"),
                proposalItem(Keys.MEDIA_TTS_MODEL, TtsModelExpressive),
            ),
            stored = StoredSettings(),
            mediaConfig = MediaConfig(ttsModel = TtsModelStandard),
            activeModel = thinkingModel,
            conversationModelLocked = false,
            hasSearchKeys = true,
        )
        assertTrue(ttsCleanItems.first().warningNote.isEmpty())
    }

    @Test
    fun webSearchDiagnosticsRespectIndependentProvidersAndOfficialFallback() {
        val relay = ProviderProfile(
            id = "relay", name = "Relay", providerId = "DEEPSEEK",
            baseUrl = "https://relay.example.com/v1", modelId = "deepseek-flash", apiKey = "test-relay",
        )
        val official = relay.copy(id = "official", baseUrl = "https://api.deepseek.com/v1", apiKey = "test-official")
        val stored = StoredSettings(
            providerId = relay.providerId, baseUrl = relay.baseUrl, modelId = relay.modelId, apiKey = relay.apiKey,
            providerProfiles = listOf(relay), activeProfileId = relay.id, apiStyleId = "OPENAI", webSearch = true,
        )
        val inputs = SettingsCatalogLogic.HealthInputs(
            stored = stored, mediaConfig = MediaConfig(), memoryState = MemoryState(), mcpServers = emptyList(),
            medicationState = MedicationState(), keyHealth = emptyMap(), notificationsAllowed = true,
        )
        fun missingKey(input: SettingsCatalogLogic.HealthInputs) =
            SettingsCatalogLogic.evaluateHealthItems(input).any { it.id == "web_search_missing_key" }

        assertTrue(missingKey(inputs))
        val fallback = MediaConfig(otherSearchApiKeys = listOf("test-backup"))
        assertFalse(missingKey(inputs.copy(mediaConfig = fallback)))
        val withAlternate = SettingsCatalogLogic.searchConfiguration(stored, fallback)
        assertEquals(0, withAlternate.preferredKeyCount)
        assertEquals(1, withAlternate.alternateKeyCount)
        assertFalse(withAlternate.officialDeepSeekConfigured)
        assertTrue(withAlternate.hasSearchKeys)

        val withOfficial = stored.copy(providerProfiles = listOf(relay, official))
        assertFalse(missingKey(inputs.copy(stored = withOfficial)))
        val status = SettingsCatalogLogic.searchConfiguration(withOfficial, MediaConfig())
        assertEquals(0, status.preferredKeyCount)
        assertEquals(0, status.alternateKeyCount)
        assertTrue(status.officialDeepSeekConfigured)
        val (items, _) = SettingsCatalogLogic.attachCouplingWarnings(
            items = listOf(proposalItem(Keys.CHAT_WEB_SEARCH, "true")),
            stored = withOfficial.copy(webSearch = false),
            mediaConfig = MediaConfig(),
            activeModel = ModelInfo(id = relay.modelId, supportsThinking = true, contextWindow = 128_000, isKnownWindow = true),
            conversationModelLocked = false,
            hasSearchKeys = status.hasSearchKeys,
        )
        assertTrue(items.single().warningNote.isEmpty())
    }

    @Test
    fun offlineHealthCheckDetectsBrokenStatesWithoutLeakingSecretsAndReportsHealthyConfig() {
        val nowMs = 1_700_000_000_000L

        // 1. 缺主 Key + 非法 URL + 通知权限缺失 + MCP 缺工具 + OpenAI 联网缺搜索 Key
        val secretKey = "sk-super-secret-plaintext-key-9999"
        val coolingProfile = ProviderProfile(
            id = "p-broken",
            name = "测试中转",
            providerId = "CUSTOM",
            baseUrl = "ftp://invalid-gateway",
            modelId = "custom-unknown-model",
            apiKey = "",
            apiStyleId = "OPENAI",
            apiKeys = listOf(
                GatewayKeyEntry(id = "k1", label = "主槽", key = secretKey, enabled = true),
            ),
        )
        val brokenItems = SettingsCatalogLogic.evaluateHealthItems(
            SettingsCatalogLogic.HealthInputs(
                stored = StoredSettings(
                    providerId = "CUSTOM",
                    baseUrl = "ftp://invalid-gateway",
                    modelId = "custom-unknown-model",
                    apiKey = secretKey,
                    providerProfiles = listOf(coolingProfile),
                    activeProfileId = coolingProfile.id,
                    apiStyleId = "OPENAI",
                    webSearch = true,
                    liveUpdatesEnabled = true,
                ),
                mediaConfig = MediaConfig(embeddingEnabled = true),
                memoryState = MemoryState(),
                mcpServers = listOf(
                    McpServerConfig(id = "m1", name = "工具箱", url = "https://mcp.example.com", enabled = true, tools = emptyList()),
                ),
                medicationState = MedicationState(),
                keyHealth = mapOf(
                    "k1" to GatewayKeyRuntimeHealth(
                        keyId = "k1",
                        status = GatewayKeyHealthStatus.COOLING_AUTH_OR_QUOTA,
                        cooldownUntilEpochMs = nowMs + 60_000L,
                    ),
                ),
                notificationsAllowed = false,
                nowEpochMs = nowMs,
            ),
        )
        val brokenById = brokenItems.associateBy { it.id }
        assertEquals(SettingHealthSeverity.ERROR, brokenById["invalid_base_url"]?.severity)
        assertEquals(SettingHealthSeverity.ERROR, brokenById["key_pool_cooling"]?.severity)
        assertEquals(SettingHealthSeverity.WARNING, brokenById["web_search_missing_key"]?.severity)
        assertEquals(SettingHealthSeverity.WARNING, brokenById["mcp_needs_sync"]?.severity)
        assertEquals(SettingHealthSeverity.WARNING, brokenById["notification_permission_missing"]?.severity)
        assertEquals(SettingHealthSeverity.INFO, brokenById["embedding_incomplete"]?.severity)
        assertEquals(SettingHealthSeverity.INFO, brokenById["unknown_model_window"]?.severity)
        assertTrue(
            "体检文案绝不能泄露任何明文密钥",
            brokenItems.none { it.title.contains(secretKey) || it.detail.contains(secretKey) },
        )

        // 2. 冷启动无 Key 场景
        val coldStartItems = SettingsCatalogLogic.evaluateHealthItems(
            SettingsCatalogLogic.HealthInputs(
                stored = StoredSettings(apiKey = ""),
                mediaConfig = MediaConfig(embeddingEnabled = false),
                memoryState = MemoryState(),
                mcpServers = emptyList(),
                medicationState = MedicationState(),
                keyHealth = emptyMap(),
                notificationsAllowed = true,
                nowEpochMs = nowMs,
            ),
        )
        val missingKey = coldStartItems.firstOrNull { it.id == "missing_api_key" }
        assertEquals(SettingHealthSeverity.ERROR, missingKey?.severity)
        assertEquals(AppSettingRoute.API_KEYS, missingKey?.route)

        // 3. 完全健康配置 -> 首位返回 OK
        val healthyProfile = ProviderProfile(
            id = "p-ok",
            name = "DeepSeek 官方",
            providerId = "DEEPSEEK",
            baseUrl = "https://api.deepseek.com",
            modelId = "deepseek-flash",
            apiKey = secretKey,
        )
        val healthyItems = SettingsCatalogLogic.evaluateHealthItems(
            SettingsCatalogLogic.HealthInputs(
                stored = StoredSettings(
                    providerId = "DEEPSEEK",
                    baseUrl = "https://api.deepseek.com",
                    modelId = "deepseek-flash",
                    apiKey = secretKey,
                    providerProfiles = listOf(healthyProfile),
                    activeProfileId = healthyProfile.id,
                    webSearch = false,
                ),
                mediaConfig = MediaConfig(embeddingEnabled = false),
                memoryState = MemoryState(),
                mcpServers = emptyList(),
                medicationState = MedicationState(),
                keyHealth = emptyMap(),
                notificationsAllowed = true,
                nowEpochMs = nowMs,
            ),
        )
        assertTrue(healthyItems.none { it.id == "health_ok" })
        assertTrue(healthyItems.none { it.severity == SettingHealthSeverity.ERROR || it.severity == SettingHealthSeverity.WARNING })
    }
}
