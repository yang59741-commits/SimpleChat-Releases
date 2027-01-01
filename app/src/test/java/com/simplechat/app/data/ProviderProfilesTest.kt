package com.simplechat.app.data

import org.junit.Assert.*
import org.junit.Test

class ProviderProfilesTest : ProviderProfileFixtures() {
    @Test fun `local chat without a key is available without inventing credentials`() {
        val local = first.copy(baseUrl = "http://127.0.0.1:8765/v1", apiKey = "")
        val settings = StoredSettings(providerProfiles = listOf(first.copy(id = "other"), local))
            .withConnection(local, local.modelId)
        assertTrue(settings.canOmitKey)
        assertTrue(settings.canUseChat)
        assertFalse(settings.hasKey)
        assertTrue(settings.activeCredentials().keys.isEmpty())
        assertTrue(settings.copy(providerProfiles = emptyList()).canUseChat)
        assertFalse(local.copy(baseUrl = "https://gateway.example/v1").canUseChat)
        assertTrue(local.copy(baseUrl = "https://opencode.ai/zen/go/v1", providerId = "OPENCODE_GO").canUseChat)
    }

    @Test fun `disabling every local key does not enable anonymous chat`() {
        val local = first.copy(
            baseUrl = "http://localhost:8765/v1", apiKey = "",
            apiKeys = listOf(GatewayKeyEntry("a", key = "secret", enabled = false)),
        )
        val settings = StoredSettings(providerProfiles = listOf(local)).withConnection(local, local.modelId)
        assertFalse(settings.hasKey)
        assertFalse(settings.canOmitKey)
        assertFalse(settings.canUseChat)
    }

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

    @Test fun `maomao profiles default to low off-thinking effort and honor explicit overrides`() {
        val maomaoProxy = ProviderProfile("m1", "猫猫", "CUSTOM", "https://relay.example.test/v1", "gpt-6.1-sol", "k")
        val maomaoMisc = ProviderProfile("m2", "猫猫的其余杂项模型", "CUSTOM", "https://relay.example.test/v1", "glm-5.3-flash", "k")
        val monetwlDirect = ProviderProfile("m3", "My Relay", "CUSTOM", "https://monetwl.com/v1", "gpt-6.1-sol", "k")
        val deepSeek = ProviderProfile("d1", "CUSTOM", "CUSTOM", "https://api.deepseek.com/v1", "deepseek-flash", "k")

        assertTrue(maomaoProxy.effectiveOffThinkingAsLow)
        assertEquals("low", maomaoProxy.offReasoningEffort)
        assertTrue(maomaoMisc.effectiveOffThinkingAsLow)
        assertEquals("low", maomaoMisc.offReasoningEffort)
        assertTrue(monetwlDirect.effectiveOffThinkingAsLow)
        assertEquals("low", monetwlDirect.offReasoningEffort)
        assertFalse(deepSeek.effectiveOffThinkingAsLow)
        assertNull(deepSeek.offReasoningEffort)

        val maomaoForcedOff = maomaoProxy.copy(offThinkingAsLow = false)
        val deepSeekForcedOn = deepSeek.copy(offThinkingAsLow = true)
        assertFalse(maomaoForcedOff.effectiveOffThinkingAsLow)
        assertNull(maomaoForcedOff.offReasoningEffort)
        assertTrue(deepSeekForcedOn.effectiveOffThinkingAsLow)
        assertEquals("low", deepSeekForcedOn.offReasoningEffort)

        val encoded = ProviderProfilesCodec.encode(listOf(maomaoForcedOff, deepSeekForcedOn)) { "enc:$it" }
        val decoded = ProviderProfilesCodec.decode(encoded, { it.removePrefix("enc:") }, requireKeys = true)
        assertEquals(false, decoded[0].offThinkingAsLow)
        assertEquals(true, decoded[1].offThinkingAsLow)
    }

    @Test fun `profile mutations preserve multi-keys models and park keys on provider change`() {
        val seeded = first.copy(
            providerId = "DEEPSEEK",
            baseUrl = "https://api.deepseek.com",
            apiKey = "sk-1",
            apiKeys = listOf(
                GatewayKeyEntry("k1", "Primary", "sk-1", enabled = true),
                GatewayKeyEntry("k2", "Secondary", "sk-2", enabled = true),
            ),
            modelIds = listOf("deepseek-flash", "deepseek-v4-pro"),
            fetchedContextWindows = mapOf("deepseek-flash" to 1_000_000),
            hiddenModelIds = setOf("deepseek-v4-pro"),
            customModelIds = listOf("custom-m"),
            pinnedModelIds = listOf("deepseek-flash"),
        )

        // setApiKey updates primary slot only, preserving secondary keys and all model state
        val keyUpdated = seeded.withPrimaryApiKey("sk-1-new")
        assertEquals("sk-1-new", keyUpdated.apiKey)
        assertEquals(listOf("sk-1-new", "sk-2"), keyUpdated.apiKeys.map { it.key })
        assertEquals(seeded.modelIds, keyUpdated.modelIds)
        assertEquals(seeded.fetchedContextWindows, keyUpdated.fetchedContextWindows)
        assertEquals(seeded.hiddenModelIds, keyUpdated.hiddenModelIds)
        assertEquals(seeded.customModelIds, keyUpdated.customModelIds)
        assertEquals(seeded.pinnedModelIds, keyUpdated.pinnedModelIds)

        // saveProfileConnection with same URL preserves modelIds, secondary keys, and merges unique extraApiKeys
        val connSameUrl = keyUpdated.withConnectionUpdate(
            baseUrl = "https://api.deepseek.com ",
            apiKey = "sk-1-new",
            modelId = "deepseek-v4-pro",
            extraApiKeys = listOf("sk-2", "sk-3", "sk-4"),
        )
        assertEquals(listOf("sk-1-new", "sk-2", "sk-3", "sk-4"), connSameUrl.apiKeys.map { it.key })
        assertEquals(seeded.modelIds, connSameUrl.modelIds)
        assertEquals(seeded.fetchedContextWindows, connSameUrl.fetchedContextWindows)
        assertEquals(seeded.customModelIds, connSameUrl.customModelIds)

        // saveProfileConnection with changed URL clears modelIds/fetched caches only, preserving curation & keys
        val connNewUrl = connSameUrl.withConnectionUpdate(
            baseUrl = "https://relay.example.com/v1",
            apiKey = "sk-1-new",
            modelId = "gpt-5",
        )
        assertTrue(connNewUrl.modelIds.isEmpty())
        assertTrue(connNewUrl.fetchedContextWindows.isEmpty())
        assertEquals(seeded.customModelIds, connNewUrl.customModelIds)
        assertEquals(seeded.hiddenModelIds, connNewUrl.hiddenModelIds)
        assertEquals(seeded.pinnedModelIds, connNewUrl.pinnedModelIds)
        assertEquals(4, connNewUrl.apiKeys.size)

        // setProvider parks existing keys as disabled (filling blank label) and sets apiKey = ""
        val withBlankLabel = seeded.copy(
            apiKeys = listOf(
                GatewayKeyEntry("k1", "", "sk-1", enabled = true),
                GatewayKeyEntry("k2", "KeepLabel", "sk-2", enabled = true),
            ),
        )
        val switched = withBlankLabel.withProviderChange(
            providerId = "CUSTOM",
            baseUrl = "",
            modelId = "",
            parkedLabelOverride = "DeepSeek",
        )
        assertEquals("", switched.apiKey)
        assertFalse(switched.hasActiveKey)
        assertEquals(2, switched.apiKeys.size)
        assertTrue(switched.apiKeys.none { it.enabled })
        assertEquals("DeepSeek", switched.apiKeys[0].label)
        assertEquals("KeepLabel", switched.apiKeys[1].label)

        // Entering a new key after parking preserves parked keys behind the new active key
        val afterNewKey = switched.withPrimaryApiKey("sk-custom")
        assertEquals("sk-custom", afterNewKey.apiKey)
        assertEquals(listOf("sk-custom", "sk-1", "sk-2"), afterNewKey.apiKeys.map { it.key })
        assertEquals(listOf(true, false, false), afterNewKey.apiKeys.map { it.enabled })

        // Visibility / pin / custom model mutations
        val curated = first.copy(modelIds = listOf("a", "b", "c"))
            .withBatchModelsVisible(listOf("b", "c"), visible = false)
            .withToggledModelVisibility("b", visible = true)
            .withAddedCustomModel("custom-x")
            .withToggledModelPinned("custom-x")
        assertEquals(setOf("c"), curated.hiddenModelIds)
        assertEquals(listOf("custom-x"), curated.customModelIds)
        assertEquals(listOf("custom-x"), curated.pinnedModelIds)
        val removed = curated.withRemovedCustomModel("custom-x")
        assertTrue(removed.customModelIds.isEmpty())
        assertTrue(removed.pinnedModelIds.isEmpty())
    }
}
