package com.simplechat.app.net

import com.simplechat.app.net.anthropic.AnthropicApi
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Provider 层回归测试。
 *
 * 重点是 [ProviderKind.OPENCODE_GO] 的 `x-opencode-session` 头 ——
 * 缺了它 OpenCode Go 会直接返回 400，且错误信息只在响应体里，
 * 属于「一漏就整个服务商不可用」的致命问题（已实测确认）。
 */
class ProviderTest {

    @Test
    fun `OpenCode Go 必须携带 x-opencode-session`() {
        val headers = ProviderKind.OPENCODE_GO.headersFor("session-abc")
        assertEquals("session-abc", headers["x-opencode-session"])
    }

    @Test
    fun `DeepSeek 不携带额外请求头`() {
        assertTrue(ProviderKind.DEEPSEEK.headersFor("session-abc").isEmpty())
    }

    @Test
    fun `自定义服务商不携带额外请求头`() {
        assertTrue(ProviderKind.CUSTOM.headersFor("session-abc").isEmpty())
    }

    // ── 地址拼接 ──────────────────────────────────────────

    @Test
    fun `DeepSeek 地址拼接`() {
        assertEquals(
            "https://api.deepseek.com/chat/completions",
            chatCompletionsUrl("https://api.deepseek.com"),
        )
        assertEquals(
            "https://api.deepseek.com/chat/completions",
            chatCompletionsUrl("https://api.deepseek.com/"),
        )
        assertEquals(
            "https://api.deepseek.com/chat/completions",
            chatCompletionsUrl("  https://api.deepseek.com  "),
        )
    }

    @Test
    fun `OpenCode Go 地址拼接保留 v1 前缀`() {
        assertEquals(
            "https://opencode.ai/zen/go/v1/chat/completions",
            chatCompletionsUrl("https://opencode.ai/zen/go/v1"),
        )
    }

    @Test
    fun `已是完整路径时不重复拼接`() {
        val full = "https://example.com/v1/chat/completions"
        assertEquals(full, chatCompletionsUrl(full))
    }

    @Test
    fun `models 地址拼接`() {
        assertEquals(
            "https://opencode.ai/zen/go/v1/models",
            modelsUrl("https://opencode.ai/zen/go/v1"),
        )
        assertEquals(
            "https://api.deepseek.com/models",
            modelsUrl("https://api.deepseek.com/"),
        )
    }

    // ── 分词器家族 ────────────────────────────────────────

    @Test
    fun `TokenizerFamily 按模型 ID 准确归类`() {
        assertEquals(TokenizerFamily.CLAUDE, TokenizerFamily.forModel("claude-opus-4-6"))
        assertEquals(TokenizerFamily.CLAUDE, TokenizerFamily.forModel("anthropic/Claude-3-5-Sonnet"))
        assertEquals(TokenizerFamily.OPENAI, TokenizerFamily.forModel("gpt-5"))
        assertEquals(TokenizerFamily.OPENAI, TokenizerFamily.forModel("gpt4o"))
        assertEquals(TokenizerFamily.OPENAI, TokenizerFamily.forModel("gpt5-mini"))
        assertEquals(TokenizerFamily.OPENAI, TokenizerFamily.forModel("o1"))
        assertEquals(TokenizerFamily.OPENAI, TokenizerFamily.forModel("o3-mini"))
        assertEquals(TokenizerFamily.OPENAI, TokenizerFamily.forModel("openai/o4-mini-2025-04-16"))
        assertEquals(TokenizerFamily.OPENAI, TokenizerFamily.forModel("chatgpt-4o-latest"))
        assertEquals(TokenizerFamily.OPENAI, TokenizerFamily.forModel("grok-4.6"))
        assertEquals(TokenizerFamily.GEMINI, TokenizerFamily.forModel("gemini-2.5-pro"))
        assertEquals(TokenizerFamily.DEEPSEEK, TokenizerFamily.forModel("deepseek-flash"))
        assertEquals(TokenizerFamily.DEEPSEEK, TokenizerFamily.forModel("qwen3.8-max"))
        assertEquals(TokenizerFamily.DEEPSEEK, TokenizerFamily.forModel("glm-5.3"))
        assertEquals(TokenizerFamily.DEEPSEEK, TokenizerFamily.forModel("kimi-k3"))
        assertEquals(TokenizerFamily.DEEPSEEK, TokenizerFamily.forModel("mimo-v2-omni"))
        assertEquals(TokenizerFamily.DEEPSEEK, TokenizerFamily.forModel("minimax-m3"))
        assertEquals(TokenizerFamily.DEEPSEEK, TokenizerFamily.forModel("hunyuan-turbo"))
        assertEquals(TokenizerFamily.DEEPSEEK, TokenizerFamily.forModel("hy3-preview"))
        assertEquals(TokenizerFamily.DEEPSEEK, TokenizerFamily.forModel("hy4-preview"))
        assertEquals(TokenizerFamily.DEEPSEEK, TokenizerFamily.forModel("longcat-2.0"))
        assertEquals(TokenizerFamily.DEFAULT, TokenizerFamily.forModel("unknown-model"))
        assertEquals(TokenizerFamily.DEFAULT, TokenizerFamily.forModel("llama-3.3-70b"))
    }

    // ── 模型能力表 ────────────────────────────────────────

    @Test
    fun `DeepSeek 官方仅两个模型且能力与已知窗口标记正确`() {
        val models = ModelCatalog.knownModels(ProviderKind.DEEPSEEK)
        assertEquals(listOf("deepseek-flash", "deepseek-v4-pro"), models.map { it.id })
        assertTrue(models.first { it.id == "deepseek-flash" }.supportsVision)
        assertTrue(!models.first { it.id == "deepseek-v4-pro" }.supportsVision)
        assertTrue(models.all { it.supportsThinking && it.isKnownWindow && it.maxOutputTokens == 64_000 })
        assertTrue(ModelCatalog.knownModels(ProviderKind.OPENCODE_GO).all { it.isKnownWindow && it.maxOutputTokens > 0 })
    }

    @Test
    fun `未知模型回落到保守 64K 默认能力且 isKnownWindow 为 false`() {
        val info = ModelCatalog.find(ProviderKind.CUSTOM, "some-unknown-model")
        assertEquals("some-unknown-model", info.id)
        assertEquals(64_000, ModelInfo.DEFAULT_CONTEXT_WINDOW)
        assertEquals(16_384, ModelInfo.DEFAULT_MAX_OUTPUT_TOKENS)
        assertEquals(ModelInfo.DEFAULT_CONTEXT_WINDOW, info.contextWindow)
        assertEquals(ModelInfo.DEFAULT_MAX_OUTPUT_TOKENS, info.maxOutputTokens)
        assertFalse(info.isKnownWindow)
        assertFalse(info.supportsVision)
        assertFalse(info.supportsThinking)
    }

    @Test
    fun `自定义服务商保留精确已知模型能力但不展示预设目录`() {
        assertTrue(ModelCatalog.knownModels(ProviderKind.CUSTOM).isEmpty())
        assertTrue(ModelCatalog.merge(ProviderKind.CUSTOM, emptyList()).isEmpty())
        listOf("deepseek-flash", "deepseek-v4-pro").forEach { id ->
            val custom = ModelCatalog.find(ProviderKind.CUSTOM, id)
            assertEquals(ModelCatalog.find(ProviderKind.DEEPSEEK, id), custom)
            assertTrue(custom.supportsThinking)
            assertTrue(custom.isKnownWindow)
            assertEquals(1_000_000, custom.contextWindow)
        }
        assertTrue(ModelCatalog.find(ProviderKind.CUSTOM, "deepseek-flash").supportsVision)
        val vendor = ModelCatalog.find(ProviderKind.CUSTOM, "deepseek-v4-flash")
        assertEquals(ModelCatalog.find(ProviderKind.OPENCODE_GO, vendor.id), vendor)
        assertTrue(vendor.supportsThinking)
    }

    @Test
    fun `自定义服务商识别主流官方模型及其版本后缀但不误匹配自定义后缀`() {
        // Claude exact + versioned + 1M
        val claude46 = ModelCatalog.find(ProviderKind.CUSTOM, "claude-opus-4-6")
        assertEquals(200_000, claude46.contextWindow)
        assertEquals(64_000, claude46.maxOutputTokens)
        assertTrue(claude46.supportsVision && claude46.supportsThinking && claude46.isKnownWindow)

        val claudeDated = ModelCatalog.find(ProviderKind.CUSTOM, "claude-sonnet-4-5-20250929")
        assertEquals("claude-sonnet-4-5-20250929", claudeDated.id)
        assertEquals(200_000, claudeDated.contextWindow)
        assertEquals(64_000, claudeDated.maxOutputTokens)
        assertTrue(claudeDated.supportsThinking && claudeDated.isKnownWindow)

        val claude1m = ModelCatalog.find(ProviderKind.CUSTOM, "claude-sonnet-4-6-1m")
        assertEquals(1_000_000, claude1m.contextWindow)
        assertTrue(claude1m.isKnownWindow)

        val claude35 = ModelCatalog.find(ProviderKind.CUSTOM, "claude-3-5-sonnet-20241022")
        assertEquals(200_000, claude35.contextWindow)
        assertEquals(8_192, claude35.maxOutputTokens)
        assertFalse(claude35.supportsThinking)
        assertTrue(claude35.isKnownWindow)

        // OpenAI exact + dated
        val gpt41 = ModelCatalog.find(ProviderKind.CUSTOM, "gpt-4.1-2025-04-14")
        assertEquals(1_047_576, gpt41.contextWindow)
        assertFalse(gpt41.supportsThinking)
        assertTrue(gpt41.isKnownWindow)

        val gpt5 = ModelCatalog.find(ProviderKind.CUSTOM, "gpt-5-mini-2025-08-07")
        assertEquals(400_000, gpt5.contextWindow)
        assertEquals(64_000, gpt5.maxOutputTokens)
        assertTrue(gpt5.supportsThinking && gpt5.isKnownWindow)

        val gpt4o = ModelCatalog.find(ProviderKind.CUSTOM, "gpt-4o-2024-11-20")
        assertEquals(128_000, gpt4o.contextWindow)
        assertEquals(16_384, gpt4o.maxOutputTokens)
        assertTrue(gpt4o.isKnownWindow)

        val o3 = ModelCatalog.find(ProviderKind.CUSTOM, "o3-2025-04-16")
        assertEquals(200_000, o3.contextWindow)
        assertEquals(64_000, o3.maxOutputTokens)
        assertTrue(o3.supportsThinking && o3.isKnownWindow)

        // Gemini exact + preview
        val gemini = ModelCatalog.find(ProviderKind.CUSTOM, "gemini-2.5-pro-preview-05-06")
        assertEquals(1_048_576, gemini.contextWindow)
        assertEquals(65_536, gemini.maxOutputTokens)
        assertTrue(gemini.supportsVision && gemini.supportsThinking && gemini.isKnownWindow)

        val gemini20 = ModelCatalog.find(ProviderKind.CUSTOM, "gemini-2.0-flash-exp")
        assertEquals(1_048_576, gemini20.contextWindow)
        assertFalse(gemini20.supportsThinking)
        assertTrue(gemini20.isKnownWindow)

        // DeepSeek official OpenAI IDs
        val dsChat = ModelCatalog.find(ProviderKind.CUSTOM, "deepseek-chat")
        assertEquals(128_000, dsChat.contextWindow)
        assertEquals(8_192, dsChat.maxOutputTokens)
        assertFalse(dsChat.supportsThinking)
        assertTrue(dsChat.isKnownWindow)

        val dsReasoner = ModelCatalog.find(ProviderKind.CUSTOM, "deepseek-reasoner")
        assertEquals(128_000, dsReasoner.contextWindow)
        assertEquals(64_000, dsReasoner.maxOutputTokens)
        assertTrue(dsReasoner.supportsThinking && dsReasoner.isKnownWindow)

        // CRITICAL: 不误匹配未知/自定义后缀模型
        val customDs = ModelCatalog.find(ProviderKind.CUSTOM, "deepseek-flash-custom")
        assertFalse(customDs.isKnownWindow)
        assertFalse(customDs.supportsThinking)
        assertEquals(ModelInfo.DEFAULT_CONTEXT_WINDOW, customDs.contextWindow)
    }

    @Test
    fun `自定义远程目录与直接查找使用相同精确能力`() {
        val ids = listOf("deepseek-flash", "deepseek-v4-pro", "deepseek-v4-flash", "unknown-model", "deepseek-flash-custom")
        val merged = ModelCatalog.merge(ProviderKind.CUSTOM, ids)
        assertEquals(ids, merged.map { it.id })
        assertEquals(ids.map { ModelCatalog.find(ProviderKind.CUSTOM, it) }, merged)
        assertTrue(merged.take(3).all { it.supportsThinking && it.isKnownWindow })
        assertTrue(merged.drop(3).all { !it.supportsThinking && !it.supportsVision && !it.isKnownWindow })
    }

    @Test
    fun `远程模型列表与能力表合并时保留已知能力`() {
        val merged = ModelCatalog.merge(
            ProviderKind.OPENCODE_GO,
            listOf("deepseek-v4-flash", "brand-new-model"),
        )
        assertEquals(2, merged.size)
        assertTrue(merged.first { it.id == "deepseek-v4-flash" }.supportsThinking)
        assertEquals(1_000_000, merged.first { it.id == "deepseek-v4-flash" }.contextWindow)
        assertEquals("brand-new-model", merged[1].id)
        assertFalse(merged[1].supportsVision)
        assertFalse(merged[1].isKnownWindow)
    }

    @Test
    fun `远程列表为空时回落到已知目录`() {
        val merged = ModelCatalog.merge(ProviderKind.DEEPSEEK, emptyList())
        assertEquals(2, merged.size)
    }

    @Test
    fun `fetchModelMetadata 解析多种窗口字段且 fetchModels 保持兼容委托`() = runBlocking {
        val body = """
            {
              "data": [
                {"id": "m-context-length", "context_length": 131072, "max_output_tokens": 32768},
                {"id": "m-max-context", "context_length": 0, "max_context_length": 200000, "max_tokens": 16384},
                {"id": "m-window", "context_window": 262144},
                {"id": "m-minimal"}
              ]
            }
        """.trimIndent()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val json = ChatApi.defaultJson()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)

        val metadata = api.fetchModelMetadata("https://relay.example.test/v1", "k").getOrThrow()
        assertEquals(
            listOf(
                RemoteModelInfo("m-context-length", 131_072, 32_768),
                RemoteModelInfo("m-max-context", 200_000, 16_384),
                RemoteModelInfo("m-window", 262_144, null),
                RemoteModelInfo("m-minimal", null, null),
            ),
            metadata,
        )
        assertNull(metadata.last().contextWindow)
        assertEquals(
            listOf("m-context-length", "m-max-context", "m-window", "m-minimal"),
            api.fetchModels("https://relay.example.test/v1", "k").getOrThrow(),
        )
    }

    @Test
    fun `闭源模型识别覆盖主流闭源家族与官方端点并排除开源模型`() {
        val closedModels = listOf(
            "gpt-5",
            "gpt-5-mini",
            "gpt-5.6-sol",
            "gpt-6-astra",
            "gpt-6.1-sol",
            "o3",
            "o4-mini",
            "openai/gpt-5",
            "claude-opus-4-6",
            "claude-sonnet-5",
            "gemini-2.5-pro",
            "gemini-3-pro",
            "grok-4.6",
        )
        for (id in closedModels) {
            assertTrue("期望识别为闭源模型: $id", isClosedSourceThinkingModel(id))
        }
        assertTrue(isClosedSourceThinkingModel("custom-alias", "https://api.openai.com/v1"))
        assertTrue(isClosedSourceThinkingModel("custom-alias", "https://api.anthropic.com/v1"))
        assertTrue(isClosedSourceThinkingModel("custom-alias", "https://generativelanguage.googleapis.com/v1beta/openai"))

        val openModels = listOf(
            "deepseek-flash",
            "deepseek-v4-pro",
            "deepseek-reasoner",
            "qwen3.8-max",
            "glm-5.3",
            "kimi-k3",
            "mimo-v2.5",
            "minimax-m3",
            "hy4-preview",
            "longcat-2.0",
        )
        for (id in openModels) {
            assertFalse("开源模型不应归入闭源无思维链模式: $id", isClosedSourceThinkingModel(id, "https://relay.example.test/v1"))
        }
    }
}
