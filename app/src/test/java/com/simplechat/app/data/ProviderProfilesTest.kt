package com.simplechat.app.data

import org.junit.Assert.*
import org.junit.Test

class ProviderProfilesTest {
    private val first = ProviderProfile("one", "First", "CUSTOM", "https://first/v1", "shared-model", "first-key")
    private val second = ProviderProfile("two", "Second", "CUSTOM", "https://second", "shared-model", "second-key", "ANTHROPIC")

    @Test fun `legacy connection preserves every existing connection field`() {
        val state = ProviderProfiles.legacy(StoredSettings(
            providerId = "CUSTOM", baseUrl = "https://old/v1", modelId = "old-model",
            apiKey = "old-key", apiStyleId = "OPENAI", reasoningLevelId = "MAX",
        ))
        assertEquals(1, state.profiles.size)
        assertEquals("CUSTOM", state.active.providerId)
        assertEquals("https://old/v1", state.active.baseUrl)
        assertEquals("old-model", state.active.modelId)
        assertEquals("old-key", state.active.apiKey)
        assertEquals("OPENAI", state.active.apiStyleId)
    }

    @Test fun `two custom providers keep independent connection credentials protocol and model cache across restart`() {
        val profiles = listOf(first.copy(modelIds = listOf("shared-model", "a")), second)
        val encoded = ProviderProfilesCodec.encode(profiles) { "encrypted:" + it.reversed() }
        assertFalse(encoded.contains("first-key"))
        assertFalse(encoded.contains("second-key"))
        val restarted = ProviderProfilesCodec.decode(encoded, { it.removePrefix("encrypted:").reversed() }, true)
        assertEquals(profiles, restarted)
        val state = ProviderProfiles(restarted, "one").select("two", "other-model")
        assertEquals("https://second", state.active.effectiveBaseUrl)
        assertEquals("second-key", state.active.apiKey)
        assertEquals("ANTHROPIC", state.active.apiStyleId)
        assertEquals(first.copy(modelIds = listOf("shared-model", "a")), state.profiles.first())
        assertEquals("other-model", state.active.modelId)
    }

    @Test fun `identical model ids remain bound to their selected connection`() {
        val state = ProviderProfiles(listOf(first, second), first.id)
        assertEquals("first-key", state.active.apiKey)
        assertEquals("second-key", state.select(second.id).active.apiKey)
        assertEquals(state, state.select(second.id).select(first.id))
    }

    @Test fun `removing active connection selects remaining connection and last connection cannot be removed`() {
        val state = ProviderProfiles(listOf(first, second), second.id).remove(second.id)
        assertEquals(first, state.active)
        assertEquals(state, state.remove(first.id))
    }

    @Test fun `changing active connection leaves inactive profile untouched`() {
        val state = ProviderProfiles(listOf(first, second), first.id)
            .updateActive { it.copy(baseUrl = "https://new", apiKey = "new-key", apiStyleId = "OPENAI") }
        assertEquals(second, state.profiles.last())
        assertEquals("new-key", state.active.apiKey)
    }

    @Test fun `encryption failure throws instead of serializing missing credential`() {
        assertThrows(IllegalStateException::class.java) {
            ProviderProfilesCodec.encode(listOf(first, second)) { null }
        }
    }

    @Test fun `failed decryption permits display but blocks overwriting saved credentials`() {
        val encoded = ProviderProfilesCodec.encode(listOf(first)) { "ciphertext" }
        assertEquals("", ProviderProfilesCodec.decode(encoded, { "" }).single().apiKey)
        assertThrows(IllegalStateException::class.java) {
            ProviderProfilesCodec.decode(encoded, { "" }, requireKeys = true)
        }
    }

    @Test fun `editing metadata preserves inaccessible ciphertext without blocking other connections`() {
        val encrypted = listOf(first.copy(apiKey = "unreadable-cipher"), second.copy(apiKey = "other-cipher"))
        val displayed = encrypted.map { it.copy(apiKey = "") }
        val encoded = ProviderProfilesCodec.encode(
            displayed.map { it.copy(name = "Renamed") }, encrypted, { "" },
        ) { error("Unchanged keys must not be encrypted again") }
        val saved = ProviderProfilesCodec.encryptedProfiles(encoded)
        assertEquals(listOf("unreadable-cipher", "other-cipher"), saved.map { it.apiKey })
        assertTrue(saved.all { it.name == "Renamed" })
    }

    @Test fun `explicit replacement recovers inaccessible key and preserves other connection`() {
        val encrypted = listOf(first.copy(apiKey = "lost-cipher"), second.copy(apiKey = "other-cipher"))
        val edited = listOf(first.copy(apiKey = "replacement"), second.copy(apiKey = ""))
        val encoded = ProviderProfilesCodec.encode(edited, encrypted, { "" }, setOf(first.id)) { "new:$it" }
        assertEquals(listOf("new:replacement", "other-cipher"),
            ProviderProfilesCodec.encryptedProfiles(encoded).map { it.apiKey })
        val cleared = ProviderProfilesCodec.encode(
            edited.map { it.copy(apiKey = "") }, encrypted, { "" }, setOf(first.id),
        ) { error("Empty replacement does not need encryption") }
        assertEquals(listOf("", "other-cipher"),
            ProviderProfilesCodec.encryptedProfiles(cleared).map { it.apiKey })
    }

    @Test fun `low effort follows the resolved protocol and preserves the profile preference`() {
        val profile = first.copy(offThinkingAsLow = true)
        val auto = StoredSettings(providerId = "DEEPSEEK", baseUrl = "https://api.deepseek.com",
            providerProfiles = listOf(profile), activeProfileId = profile.id, apiStyleId = "AUTO")
        assertFalse(auto.offThinkingAsLow)
        assertNull(auto.offReasoningEffort)

        val compatible = auto.copy(apiStyleId = "OPENAI")
        assertTrue(compatible.offThinkingAsLow)
        assertEquals("low", compatible.offReasoningEffort)
        assertNull(compatible.copy(apiStyleId = "ANTHROPIC").offReasoningEffort)
    }

    @Test fun `monetwl profiles default to low off-thinking effort and honor explicit overrides`() {
        val monetwlRelay = ProviderProfile("m1", "Monetwl Relay", "CUSTOM", "https://relay.example.com/v1", "gpt-6.1-sol", "k")
        val monetwlMisc = ProviderProfile("m2", "Monetwl Extra Models", "CUSTOM", "https://relay.example.com/v1", "glm-5.3-flash", "k")
        val monetwlDirect = ProviderProfile("m3", "My Relay", "CUSTOM", "https://monetwl.com/v1", "gpt-6.1-sol", "k")
        val deepSeek = ProviderProfile("d1", "CUSTOM", "CUSTOM", "https://api.deepseek.com/v1", "deepseek-flash", "k")

        assertTrue(monetwlRelay.effectiveOffThinkingAsLow)
        assertEquals("low", monetwlRelay.offReasoningEffort)
        assertTrue(monetwlMisc.effectiveOffThinkingAsLow)
        assertEquals("low", monetwlMisc.offReasoningEffort)
        assertTrue(monetwlDirect.effectiveOffThinkingAsLow)
        assertEquals("low", monetwlDirect.offReasoningEffort)
        assertFalse(deepSeek.effectiveOffThinkingAsLow)
        assertNull(deepSeek.offReasoningEffort)

        val monetwlForcedOff = monetwlRelay.copy(offThinkingAsLow = false)
        val deepSeekForcedOn = deepSeek.copy(offThinkingAsLow = true)
        assertFalse(monetwlForcedOff.effectiveOffThinkingAsLow)
        assertNull(monetwlForcedOff.offReasoningEffort)
        assertTrue(deepSeekForcedOn.effectiveOffThinkingAsLow)
        assertEquals("low", deepSeekForcedOn.offReasoningEffort)

        val encoded = ProviderProfilesCodec.encode(listOf(monetwlForcedOff, deepSeekForcedOn)) { "enc:$it" }
        val decoded = ProviderProfilesCodec.decode(encoded, { it.removePrefix("enc:") }, requireKeys = true)
        assertEquals(false, decoded[0].offThinkingAsLow)
        assertEquals(true, decoded[1].offThinkingAsLow)
    }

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
}
