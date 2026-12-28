package com.simplechat.app.settings.catalog

import com.simplechat.app.data.StoredSettings
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.settings.catalog.SettingsCatalogRegistry.Keys
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun requireDescriptor(key: String): SettingDescriptor =
    requireNotNull(SettingsCatalogRegistry.descriptor(key)) { "Missing descriptor: $key" }

/** 设置目录的检索、凭据保护、取值规范化与会话级写入限制。 */
class SettingsCatalogExecutorTest {

    private fun topSearchKeys(query: String, limit: Int = 5): List<String> =
        SettingsCatalogRegistry.all
            .mapNotNull { desc ->
                val score = SettingsCatalogLogic.scoreDescriptor(desc, query)
                if (score <= 0f) null else desc.key to score
            }
            .sortedWith(compareByDescending<Pair<String, Float>> { it.second }.thenBy { it.first })
            .take(limit)
            .map { it.first }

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
