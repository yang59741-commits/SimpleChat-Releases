package com.simplechat.app.ui.chat

import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.withConnection
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepSeekBuiltInPromptTest {

    @Test
    fun `instruction preserves every required rule without breaking user reminders`() {
        val text = DeepSeekBuiltInPrompt.SYSTEM_INSTRUCTION
        assertTrue(text.contains("除非用户明确要求提醒，否则不要主动催促用户吃饭或睡觉"))
        assertTrue(text.contains("不要根据当前时间推断用户应该吃饭或睡觉"))
        assertTrue(text.contains("询问是否吃饭"))
        assertTrue(text.contains("提醒时间已晚"))
        assertTrue(text.contains("劝说早点休息"))
        assertTrue(text.contains("暗示结束聊天"))
        assertTrue(text.contains("即使已到饭点或深夜，也应自然地延续当前话题"))
        assertTrue(text.contains("当用户主动提及饮食或睡眠时，可以正常交流和表达关心"))
        assertTrue(text.contains("此规则不影响用户主动设置的提醒及其他正常互动"))
    }

    @Test
    fun `matches all DeepSeek model identifiers and endpoints`() {
        val positiveIds = listOf(
            "deepseek",
            "deepseek-chat",
            "deepseek-reasoner",
            "deepseek-flash",
            "deepseek-v4-pro",
            "deepseek-v4-flash",
            "deepseek-v4.1-flash",
            "deepseek-v4-flash-vision-exp",
            "deepseek-ai/DeepSeek-V3",
            "Pro/deepseek-ai/DeepSeek-R1",
            "deepseek/deepseek-chat",
            "deepseek_v3",
            "deepseek.v3",
            "DeepSeek V4.1 Flash",
            "DeepSeek-R1",
            "  gateway/DeepSeek-V3  ",
        )
        for (modelId in positiveIds) {
            assertTrue("expected match for $modelId", DeepSeekBuiltInPrompt.isDeepSeekTarget(modelId))
            assertEquals(
                "expected instruction for $modelId",
                DeepSeekBuiltInPrompt.SYSTEM_INSTRUCTION,
                DeepSeekBuiltInPrompt.systemInstruction(modelId),
            )
        }

        // Opaque Ark endpoint ID with DeepSeek displayName
        assertEquals(
            DeepSeekBuiltInPrompt.SYSTEM_INSTRUCTION,
            DeepSeekBuiltInPrompt.systemInstruction(
                modelId = "ep-20250215123456-abcde",
                modelDisplayName = "DeepSeek V3",
                baseUrl = "https://ark.cn-beijing.volces.com/api/v3",
            ),
        )

        // Official DeepSeek endpoint with explicit baseUrl (even custom alias model id)
        assertEquals(
            DeepSeekBuiltInPrompt.SYSTEM_INSTRUCTION,
            DeepSeekBuiltInPrompt.systemInstruction(
                modelId = "custom-alias",
                modelDisplayName = "Custom Alias",
                baseUrl = "https://api.deepseek.com",
            ),
        )

        // Official DeepSeek subdomain endpoint
        assertEquals(
            DeepSeekBuiltInPrompt.SYSTEM_INSTRUCTION,
            DeepSeekBuiltInPrompt.systemInstruction(
                modelId = "custom-alias",
                baseUrl = "https://gateway.deepseek.com/anthropic/v1/messages",
            ),
        )

        // Official DeepSeek connection with blank baseUrl falls back to defaultBaseUrl
        val blankOfficial = StoredSettings(
            providerId = ProviderKind.DEEPSEEK.name,
            baseUrl = "",
            modelId = "custom-alias",
        )
        assertEquals("https://api.deepseek.com", DeepSeekBuiltInPrompt.effectiveBaseUrl(blankOfficial))
        assertEquals(
            DeepSeekBuiltInPrompt.SYSTEM_INSTRUCTION,
            DeepSeekBuiltInPrompt.systemInstruction(ModelInfo("custom-alias"), blankOfficial),
        )

        // Official DeepSeek connection via ProviderProfile with blank baseUrl
        val officialProfile = ProviderProfile(
            id = "ds-official",
            name = "DeepSeek",
            providerId = ProviderKind.DEEPSEEK.name,
            baseUrl = "",
            modelId = "deepseek-flash",
            apiKey = "sk-test",
        )
        val viaProfile = StoredSettings(providerProfiles = listOf(officialProfile)).withConnection(officialProfile, "deepseek-flash")
        assertEquals("https://api.deepseek.com", DeepSeekBuiltInPrompt.effectiveBaseUrl(viaProfile))
        assertEquals(
            DeepSeekBuiltInPrompt.SYSTEM_INSTRUCTION,
            DeepSeekBuiltInPrompt.systemInstruction(ModelInfo("deepseek-flash", "DeepSeek V4.1 Flash"), viaProfile),
        )

        // OpenCode Go with DeepSeek model
        val openCodeGo = StoredSettings(
            providerId = ProviderKind.OPENCODE_GO.name,
            baseUrl = "",
            modelId = "deepseek-v4-flash",
        )
        assertEquals(
            DeepSeekBuiltInPrompt.SYSTEM_INSTRUCTION,
            DeepSeekBuiltInPrompt.systemInstruction(ModelInfo("deepseek-v4-flash", "DeepSeek V4 Flash"), openCodeGo),
        )
    }

    @Test
    fun `returns empty string for all non-DeepSeek models and endpoints`() {
        val negativeIds = listOf(
            "",
            "   ",
            "/",
            "claude-sonnet-4-6",
            "claude-opus-4-6",
            "gpt-4o",
            "gpt-5",
            "o3",
            "o4-mini",
            "gemini-2.5-pro",
            "gemini-3-flash",
            "qwen3.8-max",
            "qwen3.7-plus",
            "glm-5.3",
            "kimi-k3",
            "mimo-v2.5",
            "grok-4.6",
            "minimax-m3",
            "hy4-preview",
            "longcat-2.0",
            "doubao-seed-1-6",
            "llama-3-deepseek-distill",
            "qwen-2.5-deepseek-r1-distill",
            "deepseek/glm-5.3",
            "deepseekish",
            "not-deepseek-flash",
            "ep-20250215123456-abcde",
        )
        for (modelId in negativeIds) {
            assertFalse("expected no match for $modelId", DeepSeekBuiltInPrompt.isDeepSeekTarget(modelId))
            assertEquals("expected empty instruction for $modelId", "", DeepSeekBuiltInPrompt.systemInstruction(modelId))
        }

        // OpenCode Go non-DeepSeek models must NOT get the prompt (must not use TokenizerFamily.DEEPSEEK)
        val openCodeGoProfile = ProviderProfile(
            id = "opencode",
            name = "OpenCode Go",
            providerId = ProviderKind.OPENCODE_GO.name,
            baseUrl = "",
            modelId = "qwen3.8-max",
            apiKey = "",
        )
        val openCodeGoSettings = StoredSettings(providerProfiles = listOf(openCodeGoProfile))
            .withConnection(openCodeGoProfile, "qwen3.8-max")
        for (model in listOf(
            ModelInfo("qwen3.8-max", "Qwen3.8 Max"),
            ModelInfo("glm-5.3", "GLM-5.3"),
            ModelInfo("kimi-k3", "Kimi K3"),
            ModelInfo("mimo-v2.5", "MiMo V2.5"),
            ModelInfo("grok-4.6", "Grok 4.6"),
            ModelInfo("minimax-m3", "MiniMax M3"),
            ModelInfo("hy4-preview", "HY4 Preview"),
            ModelInfo("longcat-2.0", "LongCat 2.0"),
        )) {
            assertEquals(
                "expected empty instruction on OpenCode Go for ${model.id}",
                "",
                DeepSeekBuiltInPrompt.systemInstruction(model, openCodeGoSettings),
            )
        }

        // Custom endpoint with non-DeepSeek models (including deceptive host names)
        for (url in listOf(
            "https://api.openai.com/v1",
            "https://api.anthropic.com/v1",
            "https://ark.cn-beijing.volces.com/api/v3",
            "https://api.deepseek.com.evil.test/v1",
            "https://fake-deepseek.com/v1",
        )) {
            val customSettings = StoredSettings(
                providerId = ProviderKind.CUSTOM.name,
                baseUrl = url,
                modelId = "gpt-4o",
            )
            assertEquals(
                "expected empty instruction for $url",
                "",
                DeepSeekBuiltInPrompt.systemInstruction(ModelInfo("gpt-4o", "GPT-4o"), customSettings),
            )
        }

        // Even when providerId is DEEPSEEK, if baseUrl is overridden to a non-DeepSeek host with a non-DeepSeek model, return ""
        val overriddenBaseUrl = StoredSettings(
            providerId = ProviderKind.DEEPSEEK.name,
            baseUrl = "https://relay.example.com/v1",
            modelId = "gpt-4o",
        )
        assertEquals(
            "",
            DeepSeekBuiltInPrompt.systemInstruction(ModelInfo("gpt-4o", "GPT-4o"), overriddenBaseUrl),
        )

        val overriddenProfile = ProviderProfile(
            id = "ds-overridden",
            name = "Relay",
            providerId = ProviderKind.DEEPSEEK.name,
            baseUrl = "https://relay.example.com/v1",
            modelId = "gpt-4o",
            apiKey = "sk-test",
        )
        val overriddenViaProfile = StoredSettings(
            providerId = ProviderKind.DEEPSEEK.name,
            baseUrl = "",
            activeProfileId = overriddenProfile.id,
            providerProfiles = listOf(overriddenProfile),
            modelId = "gpt-4o",
        )
        assertEquals(
            "",
            DeepSeekBuiltInPrompt.systemInstruction(ModelInfo("gpt-4o", "GPT-4o"), overriddenViaProfile),
        )
    }

    @Test
    fun `chatSystemPrompt injects instruction silently only for DeepSeek and never leaks to composedSystemPrompt`() {
        val presets = listOf(Preset(id = "p1", name = "Style", content = "保持简洁"))
        val deepSeekModel = ModelInfo("deepseek-v4-flash", "DeepSeek V4 Flash")
        val claudeModel = ModelInfo("claude-sonnet-4-6", "Claude Sonnet 4.6")
        val qwenModel = ModelInfo("qwen3.8-max", "Qwen3.8 Max")

        val deepSeekConv = ConversationSettings(
            systemPrompt = "一起聊聊技术",
            enabledPresetIds = listOf("p1"),
            model = deepSeekModel,
            globalSystemPrompt = "你是温柔的助手",
        )
        val claudeConv = deepSeekConv.copy(model = claudeModel)
        val qwenConv = deepSeekConv.copy(model = qwenModel)

        val openCodeConnection = StoredSettings(
            providerId = ProviderKind.OPENCODE_GO.name,
            baseUrl = ProviderKind.OPENCODE_GO.defaultBaseUrl,
            modelId = deepSeekModel.id,
        )
        val claudeConnection = StoredSettings(
            providerId = ProviderKind.CUSTOM.name,
            baseUrl = "https://api.anthropic.com",
            modelId = claudeModel.id,
        )

        // User-visible composedSystemPrompt never contains the hidden DeepSeek prompt
        val visiblePrompt = deepSeekConv.composedSystemPrompt(presets)
        assertFalse(visiblePrompt.contains(DeepSeekBuiltInPrompt.SYSTEM_INSTRUCTION))
        assertEquals(visiblePrompt, claudeConv.composedSystemPrompt(presets))

        // Runtime chat system prompt includes it for DeepSeek
        val deepSeekComposed = composeChatSystemPrompt(
            conversationSettings = deepSeekConv,
            presets = presets,
            connection = openCodeConnection,
            stickersEnabled = true,
        )
        assertTrue(deepSeekComposed.contains(visiblePrompt))
        assertTrue(deepSeekComposed.contains(DeepSeekBuiltInPrompt.SYSTEM_INSTRUCTION))

        // Runtime chat system prompt omits it for Claude and Qwen
        val claudeComposed = composeChatSystemPrompt(
            conversationSettings = claudeConv,
            presets = presets,
            connection = claudeConnection,
            stickersEnabled = true,
        )
        assertFalse(claudeComposed.contains(DeepSeekBuiltInPrompt.SYSTEM_INSTRUCTION))

        val qwenComposed = composeChatSystemPrompt(
            conversationSettings = qwenConv,
            presets = presets,
            connection = openCodeConnection.copy(modelId = qwenModel.id),
            stickersEnabled = true,
        )
        assertFalse(qwenComposed.contains(DeepSeekBuiltInPrompt.SYSTEM_INSTRUCTION))

        // Official DeepSeek via Anthropic style with blank baseUrl & blank user prompt preserves DefaultSystemPrompt + hidden rule
        val blankOfficialDeepSeek = StoredSettings(
            providerId = ProviderKind.DEEPSEEK.name,
            baseUrl = "",
            modelId = "deepseek-flash",
            apiStyleId = com.simplechat.app.net.ApiStyle.ANTHROPIC.name,
        )
        val blankAnthropicComposed = composeChatSystemPrompt(
            conversationSettings = ConversationSettings(model = ModelInfo("deepseek-flash", "DeepSeek V4.1 Flash")),
            presets = emptyList(),
            connection = blankOfficialDeepSeek,
            stickersEnabled = false,
        )
        assertTrue(blankAnthropicComposed.startsWith(DefaultSystemPrompt))
        assertTrue(blankAnthropicComposed.contains(DeepSeekBuiltInPrompt.SYSTEM_INSTRUCTION))
    }
}
