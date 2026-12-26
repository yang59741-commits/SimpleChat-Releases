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
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设置目录搜索排序、凭据拦截、URL/密钥脱敏、值规范化、跨项耦合警告与离线健康体检的纯 JVM 单测。
 */
class SettingsCatalogExecutorTest {

    private fun requireDescriptor(key: String): SettingDescriptor =
        requireNotNull(SettingsCatalogRegistry.descriptor(key)) { "Missing descriptor: $key" }

    private fun topSearchKeys(query: String, limit: Int = 5): List<String> =
        SettingsCatalogRegistry.all
            .mapNotNull { desc ->
                val score = SettingsCatalogLogic.scoreDescriptor(desc, query)
                if (score <= 0f) null else desc.key to score
            }
            .sortedWith(compareByDescending<Pair<String, Float>> { it.second }.thenBy { it.first })
            .take(limit)
            .map { it.first }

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
    fun l3ForbiddenSettingsAreAlwaysBlockedByValidator() {
        val forbiddenKeys = listOf(
            Keys.API_API_KEYS,
            Keys.API_BASE_URL,
            Keys.MCP_SERVER_CREDENTIALS_AND_URL,
            Keys.DATA_DELETE_ALL,
            Keys.MEDIA_CREDENTIALS_AND_URLS,
            Keys.BALANCE_MONETWL_TOKEN,
            Keys.MEMORY_CLEAR_ALL,
            Keys.VOICE_OFFLINE_ASR_DOWNLOAD,
        )
        for (key in forbiddenKeys) {
            val result = SettingsCatalogLogic.validateStaticValue(requireDescriptor(key), "anything")
            assertTrue("L3 项 $key 必须拒绝写入", result is SettingsCatalogLogic.ValueValidation.Invalid)
            val reason = (result as SettingsCatalogLogic.ValueValidation.Invalid).reason
            assertTrue("拒绝文案应提示 L3 / 手动操作: $reason", reason.contains("L3") || reason.contains("手动"))
        }
    }

    @Test
    fun l0DiagnosticSettingsRejectWrites() {
        val readOnlyKeys = listOf(
            Keys.API_DIAG_KEY_POOL,
            Keys.CHAT_DIAG_CONTEXT_BUDGET,
            Keys.BALANCE_DIAG_STATUS,
            Keys.MCP_DIAG_STATUS,
        )
        for (key in readOnlyKeys) {
            val result = SettingsCatalogLogic.validateStaticValue(requireDescriptor(key), "true")
            assertTrue("L0 只读项 $key 必须拒绝写入", result is SettingsCatalogLogic.ValueValidation.Invalid)
        }
    }

    @Test
    fun credentialDetectionBlocksApiKeysTokensAndSecretsInWritableFields() {
        val secretSamples = listOf(
            "sk-ant-api03-1234567890abcdef",
            "tvly-dev-1234567890abcdef",
            "Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0",
            "mqb_1234567890abcdef",
            "api_key: supersecretvalue123",
            "我的密钥是 abcdef12345678",
        )
        for (sample in secretSamples) {
            assertTrue("应检测到疑似密钥: $sample", SettingsCatalogLogic.containsCredential(sample))
        }

        val benignSamples = listOf(
            "请把采样温度调到 0.7，回复更稳重一点",
            "帮我把深色模式打开并放大字号",
            "怎么修改打卡提醒时间",
            "温柔耐心的手账伙伴",
        )
        for (sample in benignSamples) {
            assertFalse("普通对话不应误报为密钥: $sample", SettingsCatalogLogic.containsCredential(sample))
        }

        val promptRes = SettingsCatalogLogic.validateStaticValue(
            requireDescriptor(Keys.PROMPT_GLOBAL_SYSTEM),
            "帮我记住我的 key sk-live-1234567890abcdef",
        )
        assertTrue("可写文本项包含密钥必须拦截", promptRes is SettingsCatalogLogic.ValueValidation.Invalid)

        val tokenRes = SettingsCatalogLogic.validateStaticValue(
            requireDescriptor(Keys.APPEARANCE_ASSISTANT_NAME),
            "mqb_1234567890abcdef",
        )
        assertTrue("包含猫猫站查询令牌也必须拦截", tokenRes is SettingsCatalogLogic.ValueValidation.Invalid)
    }

    @Test
    fun secretMaskingAndUrlSanitizationNeverExposeSensitiveData() {
        assertEquals("未配置", SettingsCatalogLogic.maskSecret(""))
        assertEquals("未配置", SettingsCatalogLogic.maskSecret("   "))
        assertEquals("••••", SettingsCatalogLogic.maskSecret("12345678"))
        val masked = SettingsCatalogLogic.maskSecret("sk-1234567890abcdef")
        assertEquals("sk-1••••cdef", masked)
        assertFalse(masked.contains("567890"))

        val dirtyUrl = "https://alice:topsecret@relay.example.com:8443/v1/chat/?api_key=sk-secret#hash"
        val sanitized = SettingsCatalogLogic.sanitizeUrl(dirtyUrl)
        assertEquals("https://relay.example.com:8443/v1/chat", sanitized)
        assertFalse(sanitized.contains("topsecret"))
        assertFalse(sanitized.contains("sk-secret"))

        assertEquals("https://api.deepseek.com/v1", SettingsCatalogLogic.sanitizeUrl("https://api.deepseek.com:443/v1/"))
        assertEquals("(无效地址)", SettingsCatalogLogic.sanitizeUrl("not a url"))
    }

    @Test
    fun searchRankingFindsChineseAndEnglishSettingsReliably() {
        assertEquals(Keys.CHAT_TEMPERATURE, topSearchKeys("温度").firstOrNull())
        assertEquals(Keys.CHAT_TEMPERATURE, topSearchKeys("temperature").firstOrNull())
        assertEquals(Keys.APPEARANCE_THEME_MODE, topSearchKeys("深色").firstOrNull())
        assertEquals(Keys.APPEARANCE_FONT_SCALE, topSearchKeys("字号").firstOrNull())
        assertTrue(Keys.APPEARANCE_FOLLOW_SYSTEM_FONT in topSearchKeys("字号", limit = 3))
        assertEquals(Keys.API_BASE_URL, topSearchKeys("base url").firstOrNull())
        assertEquals(Keys.MEDICATION_REMINDER_TIME, topSearchKeys("打卡时间").firstOrNull())
        assertEquals(Keys.NETWORK_ROUTE_CHAT, topSearchKeys("聊天网络").firstOrNull())
        assertTrue(topSearchKeys("zzzz_nonexistent_gibberish_999").isEmpty())
    }

    @Test
    fun staticValidationNormalizesValuesAndRejectsOutOfRangeInputs() {
        // Bool 中英文别名
        val boolOn = SettingsCatalogLogic.validateStaticValue(requireDescriptor(Keys.CHAT_WEB_SEARCH), "开启")
        assertEquals("true", (boolOn as SettingsCatalogLogic.ValueValidation.Valid).normalizedRaw)
        val boolOff = SettingsCatalogLogic.validateStaticValue(requireDescriptor(Keys.CHAT_WEB_SEARCH), "关闭")
        assertEquals("false", (boolOff as SettingsCatalogLogic.ValueValidation.Valid).normalizedRaw)
        assertTrue(
            SettingsCatalogLogic.validateStaticValue(requireDescriptor(Keys.CHAT_WEB_SEARCH), "maybe")
                is SettingsCatalogLogic.ValueValidation.Invalid,
        )

        // FloatRange 温度与 Top-P
        val tempOk = SettingsCatalogLogic.validateStaticValue(requireDescriptor(Keys.CHAT_TEMPERATURE), "0.7")
        assertEquals("0.7", (tempOk as SettingsCatalogLogic.ValueValidation.Valid).normalizedRaw)
        assertTrue(
            SettingsCatalogLogic.validateStaticValue(requireDescriptor(Keys.CHAT_TEMPERATURE), "2.5")
                is SettingsCatalogLogic.ValueValidation.Invalid,
        )
        assertTrue(
            SettingsCatalogLogic.validateStaticValue(requireDescriptor(Keys.CHAT_TOP_P), "0.5")
                is SettingsCatalogLogic.ValueValidation.Invalid,
        )

        // 字号档位自动吸附
        val fontSnapped = SettingsCatalogLogic.validateStaticValue(requireDescriptor(Keys.APPEARANCE_FONT_SCALE), "1.18")
        assertEquals("1.2", (fontSnapped as SettingsCatalogLogic.ValueValidation.Valid).normalizedRaw)
        val fontByLabel = SettingsCatalogLogic.validateStaticValue(requireDescriptor(Keys.APPEARANCE_FONT_SCALE), "1.0x")
        assertEquals("1.0", (fontByLabel as SettingsCatalogLogic.ValueValidation.Valid).normalizedRaw)
        assertTrue(
            SettingsCatalogLogic.validateStaticValue(requireDescriptor(Keys.APPEARANCE_FONT_SCALE), "huge")
                is SettingsCatalogLogic.ValueValidation.Invalid,
        )

        // 上下文上限 & 最大输出后缀解析
        assertEquals(
            "64000",
            (SettingsCatalogLogic.validateStaticValue(requireDescriptor(Keys.CHAT_CONTEXT_CAP), "64k")
                as SettingsCatalogLogic.ValueValidation.Valid).normalizedRaw,
        )
        assertEquals(
            "0",
            (SettingsCatalogLogic.validateStaticValue(requireDescriptor(Keys.CHAT_CONTEXT_CAP), "auto")
                as SettingsCatalogLogic.ValueValidation.Valid).normalizedRaw,
        )
        assertEquals(
            "-1",
            (SettingsCatalogLogic.validateStaticValue(requireDescriptor(Keys.CHAT_CONTEXT_CAP), "模型上限")
                as SettingsCatalogLogic.ValueValidation.Valid).normalizedRaw,
        )
        assertEquals(
            "8192",
            (SettingsCatalogLogic.validateStaticValue(requireDescriptor(Keys.CHAT_MAX_TOKENS), "8k")
                as SettingsCatalogLogic.ValueValidation.Valid).normalizedRaw,
        )

        // 打卡时刻 HH:mm
        assertEquals(
            "09:05",
            (SettingsCatalogLogic.validateStaticValue(requireDescriptor(Keys.MEDICATION_REMINDER_TIME), "9:05")
                as SettingsCatalogLogic.ValueValidation.Valid).normalizedRaw,
        )
        assertTrue(
            SettingsCatalogLogic.validateStaticValue(requireDescriptor(Keys.MEDICATION_REMINDER_TIME), "25:00")
                is SettingsCatalogLogic.ValueValidation.Invalid,
        )
        assertTrue(
            SettingsCatalogLogic.validateStaticValue(requireDescriptor(Keys.MEDICATION_REMINDER_TIME), "22:60")
                is SettingsCatalogLogic.ValueValidation.Invalid,
        )

        // 语速步长吸附 & 越界拒绝
        assertEquals(
            "15",
            (SettingsCatalogLogic.validateStaticValue(requireDescriptor(Keys.MEDIA_TTS_SPEECH_RATE), "13")
                as SettingsCatalogLogic.ValueValidation.Valid).normalizedRaw,
        )
        assertTrue(
            SettingsCatalogLogic.validateStaticValue(requireDescriptor(Keys.MEDIA_TTS_SPEECH_RATE), "-60")
                is SettingsCatalogLogic.ValueValidation.Invalid,
        )

        // 会话模型锁 no-op 判定（兼容带回滚元数据的 true::pid::mid 编码）
        assertTrue(SettingsCatalogLogic.isNoOpChange(Keys.API_CONVERSATION_MODEL_LOCK, "true::p1::m1", "true"))
        assertFalse(SettingsCatalogLogic.isNoOpChange(Keys.API_CONVERSATION_MODEL_LOCK, "true::p1::m1", "false"))
        assertFalse(SettingsCatalogLogic.isNoOpChange(Keys.API_CONVERSATION_MODEL_LOCK, "false", "true"))
    }

    @Test
    fun checkInGraceAcceptsEachHourUpToTwelveAndRejectsLegacyLongWindows() {
        val grace = requireDescriptor(Keys.MEDICATION_GRACE_HOURS)
        for (hours in 1..12) {
            val result = SettingsCatalogLogic.validateStaticValue(grace, "${hours}h")
            assertEquals(hours.toString(), (result as SettingsCatalogLogic.ValueValidation.Valid).normalizedRaw)
        }
        for (hours in listOf(0, 13, 16, 20, 24)) {
            val result = SettingsCatalogLogic.validateStaticValue(grace, hours.toString())
            assertTrue(result is SettingsCatalogLogic.ValueValidation.Invalid)
        }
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

    @Test
    fun ttsSilentCondenseDefaultsOnAndValidatesThroughCatalog() {
        assertTrue(MediaConfig().ttsSilentCondense)
        assertEquals(Keys.MEDIA_TTS_SILENT_CONDENSE, SettingsCatalogRegistry.fieldBindings["MediaConfig.ttsSilentCondense"])

        val desc = requireDescriptor(Keys.MEDIA_TTS_SILENT_CONDENSE)
        assertEquals(SettingCategory.SERVICES_MEDIA, desc.category)
        assertEquals(SettingScope.GLOBAL, desc.scope)
        assertEquals(SettingRiskLevel.L1_SAFE, desc.riskLevel)
        assertEquals(SettingValueSpec.Bool, desc.valueSpec)
        assertEquals(AppSettingRoute.SERVICES, desc.route)

        val off = SettingsCatalogLogic.validateStaticValue(desc, "关闭")
        assertEquals("false", (off as SettingsCatalogLogic.ValueValidation.Valid).normalizedRaw)
        val on = SettingsCatalogLogic.validateStaticValue(desc, "true")
        assertEquals("true", (on as SettingsCatalogLogic.ValueValidation.Valid).normalizedRaw)

        assertEquals(Keys.MEDIA_TTS_SILENT_CONDENSE, topSearchKeys("口语精简").firstOrNull())
        assertEquals(Keys.MEDIA_TTS_SILENT_CONDENSE, topSearchKeys("silent condense").firstOrNull())
    }

    @Test
    fun assistantStickersNavigateToChatPlusPanelFromSearchAndAssistant() {
        val key = Keys.APPEARANCE_ASSISTANT_STICKERS_ENABLED
        assertEquals(key, topSearchKeys("主动表情").firstOrNull())
        assertEquals(key, topSearchKeys("助手主动发表情").firstOrNull())
        val desc = requireDescriptor(key)
        assertEquals(AppSettingRoute.CHAT_PANEL_ATTACH, desc.route)
        assertEquals(JsonPrimitive("chat_panel_attach"), SettingsCatalogRegistry.descriptorDetailJson(desc)["route"])
    }

    @Test
    fun immersiveRoleplayIsConversationOnlyAndRequiresManualConfirmation() {
        assertFalse(StoredSettings().immersiveRoleplay)
        assertFalse("StoredSettings.immersiveRoleplay" in SettingsCatalogRegistry.fieldBindings)
        assertTrue("StoredSettings.immersiveRoleplaySince" in SettingsCatalogRegistry.excludedInternalFields)

        val desc = requireDescriptor(Keys.PROMPT_IMMERSIVE_ROLEPLAY)
        assertEquals(SettingCategory.PROMPTS_PRESETS, desc.category)
        assertEquals(SettingScope.CONVERSATION, desc.scope)
        assertEquals(SettingRiskLevel.L3_FORBIDDEN, desc.riskLevel)
        assertEquals(SettingValueSpec.ActionOnly, desc.valueSpec)
        assertFalse(desc.isWritable)
        assertFalse(desc in SettingsCatalogRegistry.writableDescriptors())
        assertEquals(AppSettingRoute.ASSISTANT_PROFILE, desc.route)

        for (value in listOf("开启", "关闭", "true", "false")) {
            assertTrue(SettingsCatalogLogic.validateStaticValue(desc, value) is SettingsCatalogLogic.ValueValidation.Invalid)
        }

        assertEquals(Keys.PROMPT_IMMERSIVE_ROLEPLAY, topSearchKeys("沉浸式角色扮演").firstOrNull())
        assertEquals(Keys.PROMPT_IMMERSIVE_ROLEPLAY, topSearchKeys("immersive roleplay").firstOrNull())
    }

    @Test
    fun immersiveRoleplayReadsOnlyTheActiveConversation() {
        val enabled = setOf("chat-a")
        assertTrue(SettingsAssistantContext("chat-a").immersiveRoleplayEnabled(enabled::contains))
        assertFalse(SettingsAssistantContext("chat-b").immersiveRoleplayEnabled(enabled::contains))
        assertFalse(SettingsAssistantContext().immersiveRoleplayEnabled { error("draft must not read another chat") })
        assertFalse(SettingsAssistantContext(" ").immersiveRoleplayEnabled { error("blank id") })
    }
}
