package com.simplechat.app.data

import org.junit.Assert.*
import org.junit.Test

class ProviderModelCatalogTest : ProviderProfileFixtures() {
    @Test fun `applyOverrides applies manual window over fetched window and marks isKnownWindow`() {
        val unknown = com.simplechat.app.net.ModelInfo(id = "custom-model")
        val withFetched = first.copy(
            fetchedContextWindows = mapOf("custom-model" to 131_072),
            thinkingOverrides = mapOf("custom-model" to true),
            maxOutputOverrides = mapOf("custom-model" to 32_768),
        )
        val appliedFetched = withFetched.applyOverrides(unknown)
        assertEquals(131_072, appliedFetched.contextWindow)
        assertEquals(32_768, appliedFetched.maxOutputTokens)
        assertTrue(appliedFetched.supportsThinking)
        assertTrue(appliedFetched.isKnownWindow)

        // 手动覆写优先级高于拉取元数据
        val withManual = withFetched.copy(
            contextWindowOverrides = mapOf("custom-model" to 256_000),
        )
        val appliedManual = withManual.applyOverrides(unknown)
        assertEquals(256_000, appliedManual.contextWindow)
        assertTrue(appliedManual.isKnownWindow)

        // 非法 <= 0 的覆写会被忽略
        val withInvalid = first.copy(
            fetchedContextWindows = mapOf("custom-model" to 0),
            contextWindowOverrides = mapOf("custom-model" to -100),
            maxOutputOverrides = mapOf("custom-model" to 0),
        )
        val appliedInvalid = withInvalid.applyOverrides(unknown)
        assertEquals(unknown, appliedInvalid)
        assertFalse(appliedInvalid.isKnownWindow)
    }

    @Test fun `legacy serialized profile JSON without window override maps decodes cleanly`() {
        val legacyJson = """
            [{"id":"p1","name":"Legacy","providerId":"CUSTOM","baseUrl":"https://old/v1","modelId":"m1","apiKey":"enc:secret","apiStyleId":"AUTO","modelIds":["m1"],"thinkingOverrides":{}}]
        """.trimIndent()
        val decoded = ProviderProfilesCodec.decode(legacyJson, { it.removePrefix("enc:") }, requireKeys = true)
        assertEquals(1, decoded.size)
        val profile = decoded.single()
        assertEquals("secret", profile.apiKey)
        assertTrue(profile.fetchedContextWindows.isEmpty())
        assertTrue(profile.fetchedMaxOutputs.isEmpty())
        assertTrue(profile.contextWindowOverrides.isEmpty())
        assertTrue(profile.maxOutputOverrides.isEmpty())

        // 新字段持久化往返
        val updated = profile.copy(
            fetchedContextWindows = mapOf("m1" to 128_000),
            fetchedMaxOutputs = mapOf("m1" to 64_000),
            contextWindowOverrides = mapOf("m1" to 200_000),
            maxOutputOverrides = mapOf("m1" to 32_768),
        )
        val reEncoded = ProviderProfilesCodec.encode(listOf(updated)) { "enc:$it" }
        val reDecoded = ProviderProfilesCodec.decode(reEncoded, { it.removePrefix("enc:") }, requireKeys = true)
        assertEquals(updated, reDecoded.single())
    }

    @Test fun `applyOverrides resolves maxOutput precedence manual over fetched over catalog`() {
        val catalogModel = com.simplechat.app.net.ModelInfo(
            id = "claude-sonnet-4-6",
            contextWindow = 200_000,
            maxOutputTokens = 16_384,
            isKnownWindow = true,
        )

        // 仅拉取元数据：覆盖目录默认值
        val withFetchedOnly = first.copy(
            fetchedMaxOutputs = mapOf("claude-sonnet-4-6" to 64_000),
        )
        assertEquals(64_000, withFetchedOnly.applyOverrides(catalogModel).maxOutputTokens)

        // 手动覆写 > 拉取元数据 > 目录默认值
        val withBoth = withFetchedOnly.copy(
            maxOutputOverrides = mapOf("claude-sonnet-4-6" to 32_768),
        )
        assertEquals(32_768, withBoth.applyOverrides(catalogModel).maxOutputTokens)

        // 非法 <= 0 的手动覆写回落到 fetchedMaxOutputs
        val withInvalidManual = withFetchedOnly.copy(
            maxOutputOverrides = mapOf("claude-sonnet-4-6" to 0),
        )
        assertEquals(64_000, withInvalidManual.applyOverrides(catalogModel).maxOutputTokens)

        // 两者均非法 <= 0 时回落到目录默认值
        val withAllInvalid = first.copy(
            fetchedMaxOutputs = mapOf("claude-sonnet-4-6" to -1),
            maxOutputOverrides = mapOf("claude-sonnet-4-6" to 0),
        )
        assertEquals(catalogModel, withAllInvalid.applyOverrides(catalogModel))
    }

    @Test fun `ModelEntryDto parses Claude max_input_tokens and max_tokens`() {
        val json = com.simplechat.app.net.ChatApi.defaultJson()
        val claudeJson = """
            {
              "data": [
                {"id": "claude-sonnet-4-6", "max_input_tokens": 200000, "max_tokens": 64000},
                {"id": "claude-priority", "context_window": 128000, "max_input_tokens": 200000, "max_output_tokens": 32768, "max_tokens": 64000},
                {"id": "claude-zero-fallback", "context_length": 0, "max_input_tokens": 1000000, "max_output_tokens": 0, "max_tokens": 64000}
              ]
            }
        """.trimIndent()
        val parsed = json.decodeFromString(com.simplechat.app.net.ModelListDto.serializer(), claudeJson)
        assertEquals(3, parsed.data.size)

        assertEquals(200_000, parsed.data[0].maxInputTokens)
        assertEquals(200_000, parsed.data[0].resolvedContextWindow)
        assertEquals(64_000, parsed.data[0].resolvedMaxOutputTokens)

        assertEquals(128_000, parsed.data[1].resolvedContextWindow)
        assertEquals(32_768, parsed.data[1].resolvedMaxOutputTokens)

        assertEquals(1_000_000, parsed.data[2].resolvedContextWindow)
        assertEquals(64_000, parsed.data[2].resolvedMaxOutputTokens)
    }

    @Test fun `catalogModels and pickerModels support both visibility modes pinning fallback and custom models`() {
        val profile = first.copy(
            modelId = "m-current",
            modelIds = listOf("m-1", "m-2", "m-3", "m-2"),
            customModelIds = listOf("m-custom", "m-1"),
            thinkingOverrides = mapOf("m-custom" to true),
        )
        assertEquals(listOf("m-1", "m-2", "m-3", "m-custom", "m-current"), profile.catalogModels().map { it.id })
        assertTrue(profile.catalogModels().first { it.id == "m-custom" }.supportsThinking)

        // EXCLUDE_HIDDEN + pinned ordering
        val excludeHidden = profile.copy(
            modelVisibilityMode = ModelVisibilityMode.EXCLUDE_HIDDEN,
            hiddenModelIds = setOf("m-2", "m-current"),
            pinnedModelIds = listOf("m-custom", "m-3", "m-2"), // m-2 is hidden so must stay hidden
        )
        assertTrue(excludeHidden.isModelVisible("m-1"))
        assertFalse(excludeHidden.isModelVisible("m-2"))
        assertEquals(listOf("m-custom", "m-3", "m-1"), excludeHidden.pickerModels().map { it.id })
        // alwaysIncludeId resurrects hidden active/locked model safely
        assertEquals(
            listOf("m-custom", "m-3", "m-2", "m-1"),
            excludeHidden.pickerModels(alwaysIncludeId = "m-2").map { it.id },
        )

        // ONLY_SELECTED + pinned ordering
        val onlySelected = profile.copy(
            modelVisibilityMode = ModelVisibilityMode.ONLY_SELECTED,
            visibleModelIds = listOf("m-1", "m-custom"),
            pinnedModelIds = listOf("m-custom"),
        )
        assertTrue(onlySelected.isModelVisible("m-custom"))
        assertFalse(onlySelected.isModelVisible("m-3"))
        assertEquals(listOf("m-custom", "m-1"), onlySelected.pickerModels().map { it.id })
        assertEquals(
            listOf("m-custom", "m-1", "m-3"),
            onlySelected.pickerModels(alwaysIncludeId = "m-3").map { it.id },
        )

        // Empty-selection fallback keeps modelId if in catalog, else first catalog model
        val allHidden = profile.copy(
            modelVisibilityMode = ModelVisibilityMode.ONLY_SELECTED,
            visibleModelIds = emptyList(),
        )
        assertEquals(listOf("m-current"), allHidden.pickerModels().map { it.id })

        val allHiddenNoCurrent = profile.copy(
            modelId = "",
            modelVisibilityMode = ModelVisibilityMode.ONLY_SELECTED,
            visibleModelIds = emptyList(),
        )
        assertEquals(listOf("m-1"), allHiddenNoCurrent.pickerModels().map { it.id })

        // Empty catalog stays empty
        val emptyCatalog = first.copy(modelId = "", modelIds = emptyList(), customModelIds = emptyList())
        assertTrue(emptyCatalog.pickerModels().isEmpty())

        // customModelIds survive remote modelIds refresh
        val afterRefresh = profile.copy(modelIds = listOf("remote-new"))
        assertEquals(listOf("remote-new", "m-custom", "m-1", "m-current"), afterRefresh.catalogModels().map { it.id })
    }

    @Test fun `isLikelyNonChatModel accurately identifies non-chat models with zero false positives on chat models`() {
        val nonChat = listOf(
            "text-embedding-3-small",
            "text-embedding-3-large",
            "qwen3.7-text-embedding",
            "jina-embeddings-v3",
            "BAAI/bge-m3",
            "bge-large-zh-v1.5",
            "BAAI/bge-reranker-v2-m3",
            "rerank-3.5",
            "whisper-1",
            "openai/whisper-large-v3-turbo",
            "tts-1",
            "tts-1-hd",
            "gpt-4o-mini-tts",
            "text-to-speech-1",
            "speech-to-text-v2",
            "fish-speech-1.5",
            "gpt-4o-transcribe",
            "qwen-audio-3.0-asr-flash",
            "dall-e-3",
            "dalle-3",
            "dalle3",
            "black-forest-labs/FLUX.1-pro",
            "midjourney-v6",
            "omni-moderation-latest",
            "sora",
            "sora-2",
            "cogview-4",
            "Kwai-Kolors/Kolors",
            "doubao-seedream-5-5-261028",
            "seed-tts-2.0-standard",
            "wanx-v1",
            "wanx2.1-t2i-turbo",
            "kling-v2-master",
            "vidu-2.0",
            "imagen-3.0-generate-002",
            "stable-diffusion-xl",
            "sdxl-turbo",
            "sd3.5-large",
            "gpt-4o-realtime-preview",
            "veo-3",
            "veo2",
            "luma-ray-2",
            "runway-gen3",
            "suno-v4",
            "udio-v1.5",
            "glm-ocr",
            "mistral-ocr-latest",
            "mineru-2.5",
            "doc-parser-v1",
        )
        nonChat.forEach { id ->
            assertTrue("Expected non-chat: $id", ProviderProfile.isLikelyNonChatModel(id))
        }

        val chatModels = listOf(
            "gpt-4o",
            "gpt-4o-mini",
            "gpt-4o-audio-preview",
            "gpt-4.1",
            "gpt-4.1-mini",
            "gpt-5",
            "gpt-5-mini",
            "gpt-5-codex",
            "gpt-6-astra",
            "gpt-6.1-sol",
            "claude-opus-4-6",
            "claude-sonnet-4-6",
            "claude-3-7-sonnet",
            "claude-3-5-haiku",
            "anthropic/claude-opus-4.5",
            "gemini-2.5-pro",
            "gemini-2.5-flash",
            "gemini-3-pro",
            "gemini-2.0-flash",
            "deepseek-chat",
            "deepseek-reasoner",
            "deepseek-flash",
            "deepseek-v4-pro",
            "deepseek-r1",
            "qwen3.7-plus",
            "qwen3.8-max",
            "qwen-omni-turbo",
            "kimi-k2.5",
            "kimi-k3",
            "glm-4-plus",
            "glm-4.5",
            "glm-5.3-flash",
            "o1",
            "o1-mini",
            "o3",
            "o3-mini",
            "o4-mini",
            "grok-4.6",
            "minimax-m3",
            "mimo-v2-omni",
            "studio-chat-7b",
            "lumina-chat",
            "video-llava",
            "",
            "   ",
        ) + com.simplechat.app.net.ModelCatalog.knownModels(com.simplechat.app.net.ProviderKind.DEEPSEEK).map { it.id } +
            com.simplechat.app.net.ModelCatalog.knownModels(com.simplechat.app.net.ProviderKind.OPENCODE_GO).map { it.id }

        chatModels.forEach { id ->
            assertFalse("False positive on chat model: $id", ProviderProfile.isLikelyNonChatModel(id))
        }
    }
}
