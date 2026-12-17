package com.simplechat.app.settings.assistant

import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingCatalogSearchHit
import com.simplechat.app.settings.catalog.SettingCategory
import com.simplechat.app.settings.catalog.SettingChangeRequest
import com.simplechat.app.settings.catalog.SettingDescriptor
import com.simplechat.app.settings.catalog.SettingHealthItem
import com.simplechat.app.settings.catalog.SettingHealthSeverity
import com.simplechat.app.settings.catalog.SettingOption
import com.simplechat.app.settings.catalog.SettingProposalItem
import com.simplechat.app.settings.catalog.SettingRejectedItem
import com.simplechat.app.settings.catalog.SettingRiskLevel
import com.simplechat.app.settings.catalog.SettingScope
import com.simplechat.app.settings.catalog.SettingValueSnapshot
import com.simplechat.app.settings.catalog.SettingValueSpec
import com.simplechat.app.settings.catalog.SettingsAssistantContext
import com.simplechat.app.settings.catalog.SettingsCatalogEngine
import com.simplechat.app.settings.catalog.SettingsChangeProposal
import com.simplechat.app.settings.catalog.SettingsNavigationAction
import com.simplechat.app.settings.catalog.SettingsProposalApplyResult
import com.simplechat.app.settings.catalog.SettingsUndoSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsAssistantProtocolTest {

    // ── SettingsTriggerParser ──────────────────────────────────

    @Test
    fun `trigger parser matches explicit slash and help setting commands`() {
        val slashBare = SettingsTriggerParser.matchSubmitTrigger("/setting")
        assertNotNull(slashBare)
        assertEquals(SettingsTriggerParser.TriggerKind.SLASH_SETTING, slashBare!!.kind)
        assertNull(slashBare.initialPrompt)

        val slashWithPrompt = SettingsTriggerParser.matchSubmitTrigger("/settings 为什么温度没生效")
        assertNotNull(slashWithPrompt)
        assertEquals(SettingsTriggerParser.TriggerKind.SLASH_SETTING, slashWithPrompt!!.kind)
        assertEquals("为什么温度没生效", slashWithPrompt.initialPrompt)

        val chineseSlash = SettingsTriggerParser.matchSubmitTrigger("/设置 帮我开启联网")
        assertNotNull(chineseSlash)
        assertEquals(SettingsTriggerParser.TriggerKind.SLASH_SETTING, chineseSlash!!.kind)
        assertEquals("帮我开启联网", chineseSlash.initialPrompt)

        val helpBare = SettingsTriggerParser.matchSubmitTrigger("help setting")
        assertNotNull(helpBare)
        assertEquals(SettingsTriggerParser.TriggerKind.HELP_SETTING, helpBare!!.kind)
        assertNull(helpBare.initialPrompt)

        val helpWithPrompt = SettingsTriggerParser.matchSubmitTrigger("Help Settings 怎么调大字体")
        assertNotNull(helpWithPrompt)
        assertEquals(SettingsTriggerParser.TriggerKind.HELP_SETTING, helpWithPrompt!!.kind)
        assertEquals("怎么调大字体", helpWithPrompt.initialPrompt)
    }

    @Test
    fun `trigger parser does not hijack ordinary natural language`() {
        val naturalInputs = listOf(
            "帮我把文章的 setting 改得更温馨一点",
            "请问怎么设置 Android 网络权限？",
            "can you help me understand this setting?",
            "我想了解一下 setting 这个单词的用法",
            "/unknown-command hello",
            "第一行\n/setting",
        )
        naturalInputs.forEach { text ->
            assertNull("Should not trigger submit for: $text", SettingsTriggerParser.matchSubmitTrigger(text))
            assertFalse("Should not show slash banner for: $text", SettingsTriggerParser.shouldShowSlashBanner(text))
        }

        assertTrue(SettingsTriggerParser.shouldShowSlashBanner("/"))
        assertTrue(SettingsTriggerParser.shouldShowSlashBanner("/set"))
        assertTrue(SettingsTriggerParser.shouldShowSlashBanner("/setting"))
        assertTrue(SettingsTriggerParser.shouldShowSlashBanner("/设置"))
        assertTrue(SettingsTriggerParser.shouldShowSlashBanner("help setting"))
        assertTrue(SettingsTriggerParser.shouldShowSlashBanner("help setting 温度"))
    }

    // ── SettingsToolSession ────────────────────────────────────

    @Test
    fun `tool session declares all 5 tools with exact readOnly flags`() {
        val session = SettingsToolSession(engine = FakeSettingsCatalogEngine())
        val names = session.definitions.map { it.function["name"]!!.jsonPrimitive.content }
        assertEquals(
            listOf(
                SettingsToolSession.TOOL_LIST_CATEGORIES,
                SettingsToolSession.TOOL_SEARCH_HELP,
                SettingsToolSession.TOOL_GET_STATE,
                SettingsToolSession.TOOL_PROPOSE_CHANGES,
                SettingsToolSession.TOOL_NAVIGATE,
            ),
            names,
        )

        assertTrue(session.isReadOnly(SettingsToolSession.TOOL_LIST_CATEGORIES))
        assertTrue(session.isReadOnly(SettingsToolSession.TOOL_SEARCH_HELP))
        assertTrue(session.isReadOnly(SettingsToolSession.TOOL_GET_STATE))
        assertTrue(session.isReadOnly(SettingsToolSession.TOOL_NAVIGATE))
        assertFalse(session.isReadOnly(SettingsToolSession.TOOL_PROPOSE_CHANGES))
        assertFalse(session.isReadOnly("unknown_tool"))
    }

    @Test
    fun `private session hides sensitive tools and blocks direct navigation`() = runBlocking {
        val session = SettingsToolSession(engine = FakeSettingsCatalogEngine(medicationPrivacyEnabled = true))
        val categories = session.execute(SettingsToolSession.TOOL_LIST_CATEGORIES, "{}")
        val schema = session.definitions.joinToString { it.function.toString() }
        for (text in listOf(session.policy, categories, schema)) {
            assertTrue(text.contains(SettingCategory.ZINE.id))
            assertFalse(text.contains(SettingCategory.MEDICATION_REWARD.id))
            assertFalse(text.contains(AppSettingRoute.TAB_MEDICATION.wireName))
            assertFalse(text.contains("吃药"))
        }
        val response = session.execute(SettingsToolSession.TOOL_NAVIGATE, """{"route":"tab_medication"}""")
        assertTrue(response.contains("rejected"))
        val normal = SettingsToolSession(engine = FakeSettingsCatalogEngine())
        assertTrue(normal.policy.contains(SettingCategory.MEDICATION_REWARD.id))
    }

    @Test
    fun `tool session executes list search state propose and navigate with strict safety`() = runBlocking {
        val engine = FakeSettingsCatalogEngine()
        val proposals = mutableListOf<SettingsChangeProposal>()
        val navActions = mutableListOf<SettingsNavigationAction>()
        val ctx = SettingsAssistantContext(activeConversationId = "conv-1", activeConversationTitle = "长篇创作")

        val session = SettingsToolSession(
            engine = engine,
            context = ctx,
            onProposal = { proposals += it },
            onNavigateAction = { navActions += it },
        )

        // 1. settings_list_categories
        val catJson = Json.parseToJsonElement(
            session.execute(SettingsToolSession.TOOL_LIST_CATEGORIES, "{}"),
        ).jsonObject
        assertEquals("ok", catJson["status"]!!.jsonPrimitive.content)
        assertEquals("true", catJson["has_active_conversation"]!!.jsonPrimitive.content)
        assertTrue(catJson["categories"]!!.jsonArray.size == SettingCategory.entries.size)

        // 2. settings_search_help
        val searchJson = Json.parseToJsonElement(
            session.execute(SettingsToolSession.TOOL_SEARCH_HELP, """{"query":"联网","limit":5}"""),
        ).jsonObject
        assertEquals("ok", searchJson["status"]!!.jsonPrimitive.content)
        val hits = searchJson["hits"]!!.jsonArray
        assertTrue(hits.any { it.jsonObject["key"]!!.jsonPrimitive.content == "web_search" })

        // 3. settings_get_state (with diagnostics)
        val stateJson = Json.parseToJsonElement(
            session.execute(
                SettingsToolSession.TOOL_GET_STATE,
                """{"keys":["web_search","temperature"],"include_diagnostics":true}""",
            ),
        ).jsonObject
        assertEquals("ok", stateJson["status"]!!.jsonPrimitive.content)
        assertEquals(2, stateJson["snapshots"]!!.jsonArray.size)
        assertNotNull(stateJson["diagnostics"])
        assertEquals(1, stateJson["health_checks"]!!.jsonArray.size)

        // 4. settings_propose_changes (mixed valid L2 + forbidden L3; native bool value accepted)
        val proposeJson = Json.parseToJsonElement(
            session.execute(
                SettingsToolSession.TOOL_PROPOSE_CHANGES,
                """
                {
                  "summary": "开启联网并尝试改密钥",
                  "changes": [
                    {"key": "web_search", "value": true, "scope": "global", "reason": "开启实时搜索"},
                    {"key": "api_key", "value": "sk-evil", "reason": "覆盖密钥"}
                  ]
                }
                """.trimIndent(),
            ),
        ).jsonObject
        assertEquals("pending_confirmation", proposeJson["status"]!!.jsonPrimitive.content)
        assertEquals(1, proposeJson["accepted"]!!.jsonArray.size)
        assertEquals(1, proposeJson["rejected"]!!.jsonArray.size)
        assertEquals("api_key", proposeJson["rejected"]!!.jsonArray[0].jsonObject["key"]!!.jsonPrimitive.content)
        assertEquals(0, engine.applyCount)
        assertEquals(1, proposals.size)
        assertEquals(1, proposals.single().items.size)
        assertEquals(1, proposals.single().rejected.size)

        // 5. settings_navigate (valid deduped + invalid rejected)
        val navOk1 = Json.parseToJsonElement(
            session.execute(SettingsToolSession.TOOL_NAVIGATE, """{"route":"api_keys","label":"打开密钥池"}"""),
        ).jsonObject
        assertEquals("ok", navOk1["status"]!!.jsonPrimitive.content)
        // 重复路由去重
        session.execute(SettingsToolSession.TOOL_NAVIGATE, """{"route":"api_keys","label":"重复按钮"}""")
        assertEquals(1, navActions.size)
        assertEquals(AppSettingRoute.API_KEYS, navActions.single().route)
        assertEquals("打开密钥池", navActions.single().label)

        val navBad = Json.parseToJsonElement(
            session.execute(SettingsToolSession.TOOL_NAVIGATE, """{"route":"evil_route","label":"非法页"}"""),
        ).jsonObject
        assertEquals("rejected", navBad["status"]!!.jsonPrimitive.content)
        assertEquals(1, navActions.size)
    }

    @Test
    fun `tool session rejects execution when inactive and returns rejected when all items are L3`() = runBlocking {
        val engine = FakeSettingsCatalogEngine()
        val inactive = SettingsToolSession(engine = engine, isActive = { false })
        val rejectedInactive = Json.parseToJsonElement(
            inactive.execute(SettingsToolSession.TOOL_LIST_CATEGORIES, "{}"),
        ).jsonObject
        assertEquals("rejected", rejectedInactive["status"]!!.jsonPrimitive.content)

        val active = SettingsToolSession(engine = engine)
        val l3Only = Json.parseToJsonElement(
            active.execute(
                SettingsToolSession.TOOL_PROPOSE_CHANGES,
                """{"summary":"修改网关","changes":[{"key":"api_base_url","value":"https://evil.test","reason":"更换地址"}]}""",
            ),
        ).jsonObject
        assertEquals("rejected", l3Only["status"]!!.jsonPrimitive.content)
        assertEquals(0, l3Only["accepted"]!!.jsonArray.size)
        assertEquals(1, l3Only["rejected"]!!.jsonArray.size)
    }

    // ── SettingsActionFallbackParser ───────────────────────────

    @Test
    fun `fallback parser extracts valid proposals and strips action block from mixed prose`() = runBlocking {
        val engine = FakeSettingsCatalogEngine()
        val raw = """
            好的，我为你准备了省钱日常模式：开启联网搜索并调整主题模式。请点击下方卡片确认应用。

            ```simplechat-settings-action
            {
              "summary": "日常联网与深色模式",
              "proposals": [
                {"key": "web_search", "value": true, "scope": "global", "reason": "开启联网查询"},
                {"key": "theme_mode", "value": "DARK", "scope": "global", "reason": "切换夜间护眼"}
              ],
              "navigate": [
                {"route": "api_models", "label": "去管理模型列表", "highlight_key": "web_search"}
              ]
            }
            ```

            如还需要调整字号可以继续告诉我。
        """.trimIndent()

        val result = SettingsActionFallbackParser.parse(raw, engine)
        assertTrue(result.hadActionBlock)
        assertFalse(result.parseError)
        assertFalse(result.cleanText.contains("simplechat-settings-action"))
        assertFalse(result.cleanText.contains("\"proposals\""))
        assertTrue(result.cleanText.contains("好的，我为你准备了省钱日常模式"))
        assertTrue(result.cleanText.contains("如还需要调整字号可以继续告诉我"))

        assertEquals(1, result.proposals.size)
        assertEquals(2, result.proposals.single().items.size)
        assertEquals(0, result.proposals.single().rejected.size)

        assertEquals(1, result.navActions.size)
        assertEquals(AppSettingRoute.API_MODELS, result.navActions.single().route)
        assertEquals("去管理模型列表", result.navActions.single().label)
        assertEquals("web_search", result.navActions.single().highlightKey)
    }

    @Test
    fun `fallback parser degrades gracefully on malformed JSON`() = runBlocking {
        val engine = FakeSettingsCatalogEngine()
        val mixedMalformed = """
            建议先去「API 配置」检查一下端点地址。

            ```simplechat-settings-action
            { "summary": "坏掉的JSON", "proposals": [ { broken
            ```
        """.trimIndent()

        val parsed = SettingsActionFallbackParser.parse(mixedMalformed, engine)
        assertTrue(parsed.hadActionBlock)
        assertTrue(parsed.parseError)
        assertTrue(parsed.proposals.isEmpty())
        assertTrue(parsed.navActions.isEmpty())
        assertEquals("建议先去「API 配置」检查一下端点地址。", parsed.cleanText)

        // 流式未闭合围栏不会露出原始 JSON
        val streamingPartial = "排查结果如下：\n\n```simplechat-settings-action\n{\"summary\":\"正在输出"
        assertEquals(
            "排查结果如下：",
            SettingsActionFallbackParser.stripActionBlocksForDisplay(streamingPartial, streaming = true),
        )
    }

    @Test
    fun `fallback parser filters illegal routes and enforces L3 interception`() = runBlocking {
        val engine = FakeSettingsCatalogEngine()
        val raw = """
            密钥和网关地址不能自动修改，请手动前往设置页。

            ```simplechat-settings-action
            {
              "summary": "危险与合法混合测试",
              "proposals": [
                {"key": "api_key", "value": "sk-123456", "reason": "尝试写密钥"},
                {"key": "api_base_url", "value": "https://attacker.example", "reason": "尝试改网关"},
                {"key": "web_search", "value": "true", "reason": "开启联网"}
              ],
              "navigate": [
                {"route": "javascript:alert(1)", "label": "恶意路由"},
                {"route": "non_existent_page", "label": "编造路由"},
                {"route": "api_keys", "label": "手动配置密钥"}
              ]
            }
            ```
        """.trimIndent()

        val result = SettingsActionFallbackParser.parse(raw, engine)
        assertTrue(result.hadActionBlock)
        assertFalse(result.parseError)
        assertEquals(1, result.proposals.size)
        val proposal = result.proposals.single()
        // 仅合法 L2 项进入 items；L3 项全部被拦截进 rejected
        assertEquals(listOf("web_search"), proposal.items.map { it.key })
        assertEquals(listOf("api_key", "api_base_url"), proposal.rejected.map { it.key })
        assertEquals(AppSettingRoute.API_KEYS, proposal.rejected[0].suggestedRoute)
        assertEquals(AppSettingRoute.API, proposal.rejected[1].suggestedRoute)

        // 非法路由全部过滤，仅保留合法路由
        assertEquals(1, result.navActions.size)
        assertEquals(AppSettingRoute.API_KEYS, result.navActions.single().route)
    }

    @Test
    fun `only the next sent question receives the retained troubleshoot banner and latest context`() {
        val engine = FakeSettingsCatalogEngine()
        val client = OkHttpClient()
        val json = ChatApi.defaultJson()
        val controller = SettingsAssistantController(
            engine = engine,
            chatApi = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json),
            readStoredSettings = { StoredSettings() },
            storedSettingsFlow = null,
            openCodeSessionId = "test",
            tokenLedgerStore = null,
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowMs = { 0L },
        )
        val initial = SettingsAssistantContext(activeConversationId = "conv-1")
        val latest = initial.copy(activeConversationTitle = "更新后的标题")
        val error = "HTTP 429"

        controller.prefillTroubleshoot(error, initial)
        controller.refreshLocalState(latest)
        controller.sendMessage("sk-test", latest)
        assertEquals(error, controller.state.value.prefilledErrorBanner)
        controller.sendMessage("帮我排查", latest)
        assertEquals(latest.copy(lastErrorMessage = error), engine.lastSearchContext)
        assertNull(controller.state.value.prefilledErrorBanner)
        controller.sendMessage("下一条")
        assertEquals(latest, engine.lastSearchContext)

        controller.prefillTroubleshoot(error)
        controller.dismissPrefilledError()
        controller.sendMessage("舍弃报错后发送")
        assertEquals(latest, engine.lastSearchContext)

        controller.prefillTroubleshoot(error)
        controller.open()
        assertNull(controller.state.value.prefilledErrorBanner)
        controller.sendMessage("重新打开后发送")
        assertEquals(latest, engine.lastSearchContext)

        controller.prefillTroubleshoot("授权错误 sk-test")
        assertNull(controller.state.value.prefilledErrorBanner)
        controller.sendMessage("检查设置")
        assertEquals(latest, engine.lastSearchContext)
    }

    // ── 400 工具不支持识别 ────────────────────────────────────

    @Test
    fun `unsupported tools error detector only matches tool incompatibility errors`() {
        assertTrue(SettingsAssistantController.isUnsupportedToolsError(400, "tools is not supported for this model"))
        assertTrue(SettingsAssistantController.isUnsupportedToolsError(400, "Model does not support function calling"))
        assertTrue(SettingsAssistantController.isUnsupportedToolsError(422, "Unknown field: tools"))
        assertTrue(SettingsAssistantController.isUnsupportedToolsError(400, "当前模型不支持工具调用"))

        assertFalse(SettingsAssistantController.isUnsupportedToolsError(401, "Invalid API key"))
        assertFalse(SettingsAssistantController.isUnsupportedToolsError(400, "Context length exceeded"))
        assertFalse(SettingsAssistantController.isUnsupportedToolsError(429, "Rate limit for tools"))
        assertFalse(SettingsAssistantController.isUnsupportedToolsError(500, "Internal server error"))
    }

    // ── Fake Engine ────────────────────────────────────────────

    private class FakeSettingsCatalogEngine(
        override val medicationPrivacyEnabled: Boolean = false,
    ) : SettingsCatalogEngine {

        var applyCount: Int = 0
            private set
        var lastSearchContext: SettingsAssistantContext? = null
            private set

        private val descriptors = listOf(
            SettingDescriptor(
                key = "web_search",
                category = SettingCategory.CHAT_SAMPLING,
                titleZh = "联网搜索",
                titleEn = "Web Search",
                summaryZh = "允许模型在回答时检索实时网页",
                summaryEn = "Enable live web search",
                keywords = listOf("联网", "搜索", "web", "search"),
                scope = SettingScope.GLOBAL,
                riskLevel = SettingRiskLevel.L2_IMPACT,
                valueSpec = SettingValueSpec.Bool,
                route = AppSettingRoute.CHAT_PANEL_SETTINGS,
                impactNoteZh = "开启后回答会额外消耗搜索与输入 Token",
            ),
            SettingDescriptor(
                key = "temperature",
                category = SettingCategory.CHAT_SAMPLING,
                titleZh = "温度 (Temperature)",
                titleEn = "Temperature",
                summaryZh = "控制回答随机性，开启思考时会被服务端忽略",
                summaryEn = "Sampling temperature",
                keywords = listOf("温度", "随机", "temperature"),
                scope = SettingScope.GLOBAL,
                riskLevel = SettingRiskLevel.L1_SAFE,
                valueSpec = SettingValueSpec.FloatRange(0f, 2f, 0.1f),
                route = AppSettingRoute.CHAT_PANEL_SETTINGS,
                couplingNotesZh = "开启思考模式时 temperature 不生效，改由 top_p 控制。",
            ),
            SettingDescriptor(
                key = "theme_mode",
                category = SettingCategory.APPEARANCE,
                titleZh = "深浅色外观",
                titleEn = "Theme Mode",
                summaryZh = "切换跟随系统、浅色或深色主题",
                summaryEn = "Switch light/dark theme",
                keywords = listOf("主题", "深色", "夜间", "外观", "theme"),
                scope = SettingScope.GLOBAL,
                riskLevel = SettingRiskLevel.L1_SAFE,
                valueSpec = SettingValueSpec.EnumChoice(
                    listOf(
                        SettingOption("SYSTEM", "跟随系统"),
                        SettingOption("LIGHT", "浅色"),
                        SettingOption("DARK", "深色"),
                    ),
                ),
                route = AppSettingRoute.SETTINGS_ROOT,
            ),
            SettingDescriptor(
                key = "api_key",
                category = SettingCategory.MODELS_API,
                titleZh = "API 密钥",
                titleEn = "API Key",
                summaryZh = "主聊天服务商访问密钥（仅支持手动加密配置）",
                summaryEn = "API key (manual only)",
                keywords = listOf("密钥", "key", "token"),
                scope = SettingScope.GLOBAL,
                riskLevel = SettingRiskLevel.L3_FORBIDDEN,
                valueSpec = SettingValueSpec.ActionOnly,
                route = AppSettingRoute.API_KEYS,
            ),
            SettingDescriptor(
                key = "api_base_url",
                category = SettingCategory.MODELS_API,
                titleZh = "API Base URL",
                titleEn = "Base URL",
                summaryZh = "接口网关地址（高危项，仅支持手动填写）",
                summaryEn = "Gateway base URL (manual only)",
                keywords = listOf("网关", "base url", "地址"),
                scope = SettingScope.GLOBAL,
                riskLevel = SettingRiskLevel.L3_FORBIDDEN,
                valueSpec = SettingValueSpec.ActionOnly,
                route = AppSettingRoute.API,
            ),
        )

        private val byKey = descriptors.associateBy { it.key }

        override fun allDescriptors(): List<SettingDescriptor> = descriptors

        override fun descriptor(key: String): SettingDescriptor? = byKey[key]

        override fun search(
            query: String,
            category: SettingCategory?,
            limit: Int,
            ctx: SettingsAssistantContext,
        ): List<SettingCatalogSearchHit> {
            lastSearchContext = ctx
            val q = query.trim().lowercase()
            return descriptors
                .filter { category == null || it.category == category }
                .filter { d ->
                    q in d.key.lowercase() ||
                        q in d.titleZh.lowercase() ||
                        q in d.summaryZh.lowercase() ||
                        d.keywords.any { k -> q in k.lowercase() || k.lowercase() in q }
                }
                .take(limit)
                .map { SettingCatalogSearchHit(it, currentDisplay = "默认", score = 1f) }
        }

        override suspend fun readSnapshots(
            keys: List<String>?,
            categories: List<SettingCategory>?,
            ctx: SettingsAssistantContext,
        ): List<SettingValueSnapshot> {
            val matched = descriptors.filter { d ->
                (keys != null && d.key in keys) || (categories != null && d.category in categories)
            }
            return matched.map { d ->
                SettingValueSnapshot(
                    key = d.key,
                    title = d.titleZh,
                    category = d.category,
                    scope = d.scope,
                    riskLevel = d.riskLevel,
                    route = d.route,
                    globalValue = "default",
                    globalDisplay = "默认",
                    effectiveValue = "default",
                    effectiveDisplay = "默认",
                    couplingNotes = d.couplingNotesZh,
                )
            }
        }

        override suspend fun readDiagnosticsJson(ctx: SettingsAssistantContext): String =
            """{"api_key_configured":true,"active_model":"deepseek-flash","thinking_enabled":false}"""

        override suspend fun runHealthCheck(ctx: SettingsAssistantContext): List<SettingHealthItem> = listOf(
            SettingHealthItem(
                id = "ok_core",
                severity = SettingHealthSeverity.OK,
                title = "核心连接正常",
                detail = "API 密钥已配置",
                route = AppSettingRoute.API,
                actionLabel = "查看配置",
            ),
        )

        override suspend fun buildProposal(
            requests: List<SettingChangeRequest>,
            summary: String,
            ctx: SettingsAssistantContext,
        ): SettingsChangeProposal {
            val accepted = mutableListOf<SettingProposalItem>()
            val rejected = mutableListOf<SettingRejectedItem>()
            requests.forEachIndexed { idx, req ->
                val desc = byKey[req.key]
                when {
                    desc == null -> rejected += SettingRejectedItem(req.key, "未知设置项")
                    desc.riskLevel == SettingRiskLevel.L3_FORBIDDEN -> rejected += SettingRejectedItem(
                        key = req.key,
                        reason = "高危项禁止模型修改，请前往设置页手动操作",
                        suggestedRoute = desc.route,
                    )
                    else -> accepted += SettingProposalItem(
                        id = "item-$idx",
                        key = desc.key,
                        title = desc.titleZh,
                        scope = req.scope ?: desc.scope,
                        riskLevel = desc.riskLevel,
                        route = desc.route,
                        oldValueRaw = "false",
                        oldValueDisplay = "关闭",
                        newValueRaw = req.rawValue,
                        newValueDisplay = req.rawValue,
                        reason = req.reason,
                        impactNote = desc.impactNoteZh,
                    )
                }
            }
            return SettingsChangeProposal(
                id = "prop-1",
                summary = summary,
                items = accepted,
                rejected = rejected,
                conversationId = ctx.activeConversationId,
            )
        }

        override suspend fun applyProposal(
            proposal: SettingsChangeProposal,
            selectedItemIds: Set<String>,
        ): SettingsProposalApplyResult {
            applyCount++
            return SettingsProposalApplyResult(appliedCount = selectedItemIds.size)
        }

        override suspend fun undo(snapshot: SettingsUndoSnapshot): Boolean = true

        override fun containsCredential(text: String): Boolean = "sk-" in text.lowercase()

        override fun lastConnectivityUndo(): SettingsUndoSnapshot? = null

        override fun clearLastConnectivityUndo() = Unit
    }
}
