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

    @Test fun `maomao profiles default to low off-thinking effort and honor explicit overrides`() {
        val maomaoProxy = ProviderProfile("m1", "猫猫", "CUSTOM", "https://397164.xyz:8443/sec/v1", "gpt-6.1-sol", "k")
        val maomaoMisc = ProviderProfile("m2", "猫猫的其余杂项模型", "CUSTOM", "https://397164.xyz:8443/sec/v1", "glm-5.3-flash", "k")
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

    @Test fun `legacy single-apiKey JSON decodes into effectiveKeys activeKeys credentials and default curation fields`() {
        val legacyJson = """
            [{"id":"p1","name":"Legacy","providerId":"CUSTOM","baseUrl":"https://old/v1","modelId":"m1","apiKey":"enc:sk-legacy","apiStyleId":"AUTO","modelIds":["m1","m2"]}]
        """.trimIndent()
        val profile = ProviderProfilesCodec.decode(legacyJson, { it.removePrefix("enc:") }, requireKeys = true).single()
        assertEquals("sk-legacy", profile.apiKey)
        assertTrue(profile.apiKeys.isEmpty())
        assertEquals(GatewayKeyStrategy.PRIORITY_FAILOVER, profile.keyStrategy)
        assertEquals(ModelVisibilityMode.EXCLUDE_HIDDEN, profile.modelVisibilityMode)
        assertTrue(profile.hiddenModelIds.isEmpty())
        assertTrue(profile.visibleModelIds.isEmpty())
        assertTrue(profile.customModelIds.isEmpty())
        assertTrue(profile.pinnedModelIds.isEmpty())
        assertTrue(profile.showInModelPicker)

        assertEquals(
            listOf(GatewayKeyEntry(id = ProviderProfile.LEGACY_KEY_ID, key = "sk-legacy")),
            profile.effectiveKeys,
        )
        assertEquals(profile.effectiveKeys, profile.activeKeys)
        assertEquals("sk-legacy", profile.primaryApiKey)
        assertTrue(profile.hasActiveKey)

        val creds = profile.credentials()
        assertEquals("p1", creds.profileId)
        assertEquals(GatewayKeyStrategy.PRIORITY_FAILOVER, creds.strategy)
        assertEquals(listOf("sk-legacy"), creds.activeKeys.map { it.key })
        assertEquals("sk-legacy", creds.primaryKey)

        val stored = StoredSettings(providerProfiles = listOf(profile), activeProfileId = profile.id)
        assertTrue(stored.hasKey)
        assertEquals(creds, stored.activeCredentials())
        assertEquals(creds, stored.credentialsFor("p1"))
        assertTrue(stored.credentialsFor("missing").activeKeys.isEmpty())
    }

    @Test fun `GatewayCredentials single and StoredSettings withConnection handle active and disabled pools`() {
        val single = GatewayCredentials.single("  sk-single  ", profileId = "p0")
        assertEquals("p0", single.profileId)
        assertEquals("sk-single", single.primaryKey)
        assertEquals(1, single.activeKeys.size)
        assertEquals(ProviderProfile.LEGACY_KEY_ID, single.activeKeys.single().id)
        assertTrue(GatewayCredentials.single("   ").keys.isEmpty())

        val multi = first.copy(
            apiKey = "",
            apiKeys = listOf(
                GatewayKeyEntry("k1", "Disabled", "sk-disabled", enabled = false),
                GatewayKeyEntry("k2", "Active", "sk-active", enabled = true),
            ),
            keyStrategy = GatewayKeyStrategy.ROUND_ROBIN,
        )
        assertEquals("sk-active", multi.primaryApiKey)
        assertTrue(multi.hasActiveKey)

        val allDisabled = second.copy(
            apiKey = "",
            apiKeys = listOf(GatewayKeyEntry("k1", "Old", "sk-parked", enabled = false)),
        )
        assertFalse(allDisabled.hasActiveKey)
        assertEquals("sk-parked", allDisabled.primaryApiKey)
        assertEquals("sk-parked", allDisabled.credentials().primaryKey)
        assertTrue(allDisabled.credentials().activeKeys.isEmpty())

        val settings = StoredSettings(providerProfiles = listOf(multi, allDisabled), activeProfileId = multi.id)
        val connectedActive = settings.withConnection(multi, "gpt-5")
        assertEquals("sk-active", connectedActive.apiKey)
        assertTrue(connectedActive.hasKey)
        assertEquals(GatewayKeyStrategy.ROUND_ROBIN, connectedActive.activeCredentials().strategy)

        val connectedDisabled = settings.withConnection(allDisabled, "gpt-5")
        assertEquals("", connectedDisabled.apiKey)
        assertFalse(connectedDisabled.hasKey)
        assertTrue(connectedDisabled.activeCredentials().activeKeys.isEmpty())
    }

    @Test fun `multi-key codec encrypts every entry reuses unchanged ciphertexts and enforces requireKeys`() {
        val multi = first.copy(
            apiKey = "",
            apiKeys = listOf(
                GatewayKeyEntry("k1", "Main", "sk-alpha", enabled = true, addedAt = 100L),
                GatewayKeyEntry("k2", "Backup", "sk-beta", enabled = true, addedAt = 200L),
                GatewayKeyEntry("k3", "Parked", "sk-gamma", enabled = false, addedAt = 300L),
            ),
            keyStrategy = GatewayKeyStrategy.STICKY_FAILOVER,
        )
        var encryptCalls = 0
        val encoded = ProviderProfilesCodec.encode(listOf(multi, second)) { plain ->
            encryptCalls++
            "enc:${plain.reversed()}"
        }
        assertFalse(encoded.contains("sk-alpha"))
        assertFalse(encoded.contains("sk-beta"))
        assertFalse(encoded.contains("sk-gamma"))
        assertFalse(encoded.contains("second-key"))
        // 3 keys in multi + 1 key in second (primary apiKey reuses k1 ciphertext without double-encrypting)
        assertEquals(4, encryptCalls)

        val decoded = ProviderProfilesCodec.decode(
            encoded,
            decrypt = { it.removePrefix("enc:").reversed() },
            requireKeys = true,
        )
        assertEquals("sk-alpha", decoded[0].apiKey)
        assertEquals(multi.apiKeys, decoded[0].apiKeys)
        assertEquals(GatewayKeyStrategy.STICKY_FAILOVER, decoded[0].keyStrategy)
        assertEquals(second, decoded[1])

        // Metadata edit reuses all ciphertexts with ZERO encrypt calls
        val previousEncrypted = ProviderProfilesCodec.encryptedProfiles(encoded)
        val metadataEdited = listOf(
            decoded[0].copy(name = "Renamed", keyStrategy = GatewayKeyStrategy.ROUND_ROBIN, showInModelPicker = false),
            decoded[1],
        )
        val reEncodedMeta = ProviderProfilesCodec.encode(
            profiles = metadataEdited,
            previousEncryptedProfiles = previousEncrypted,
            decrypt = { it.removePrefix("enc:").reversed() },
        ) { error("Metadata edits must reuse unchanged ciphertexts") }
        val savedMeta = ProviderProfilesCodec.encryptedProfiles(reEncodedMeta)
        assertEquals(previousEncrypted[0].apiKey, savedMeta[0].apiKey)
        assertEquals(previousEncrypted[0].apiKeys.map { it.key }, savedMeta[0].apiKeys.map { it.key })
        assertEquals("Renamed", savedMeta[0].name)
        assertFalse(savedMeta[0].showInModelPicker)

        // Replacing one key in the pool only encrypts the changed/added entries and reuses unchanged ones
        val encryptedPlaintexts = mutableListOf<String>()
        val updatedPool = decoded[0].copy(
            apiKeys = listOf(
                decoded[0].apiKeys[0], // unchanged k1
                decoded[0].apiKeys[1].copy(key = "sk-beta-new"), // changed k2
                GatewayKeyEntry("k4", "New", "sk-delta", enabled = true, addedAt = 400L), // added k4
            ),
        )
        val reEncodedPool = ProviderProfilesCodec.encode(
            profiles = listOf(updatedPool, decoded[1]),
            previousEncryptedProfiles = previousEncrypted,
            decrypt = { it.removePrefix("enc:").reversed() },
            replacedKeyIds = setOf(first.id),
        ) { plain ->
            encryptedPlaintexts += plain
            "enc2:$plain"
        }
        assertEquals(listOf("sk-beta-new", "sk-delta"), encryptedPlaintexts)
        val savedPool = ProviderProfilesCodec.encryptedProfiles(reEncodedPool)
        assertEquals(previousEncrypted[0].apiKeys[0].key, savedPool[0].apiKeys[0].key)
        assertEquals("enc2:sk-beta-new", savedPool[0].apiKeys[1].key)
        assertEquals("enc2:sk-delta", savedPool[0].apiKeys[2].key)
        assertEquals(previousEncrypted[1].apiKey, savedPool[1].apiKey)

        // requireKeys guard rejects when any entry ciphertext fails to decrypt
        assertThrows(IllegalStateException::class.java) {
            ProviderProfilesCodec.decode(
                encoded,
                decrypt = { cipher -> if (cipher == previousEncrypted[0].apiKeys[2].key) "" else cipher.removePrefix("enc:").reversed() },
                requireKeys = true,
            )
        }

        // Metadata edit when Keystore fails preserves unreadable ciphertexts in both apiKey and apiKeys
        val unreadableDecoded = ProviderProfilesCodec.decode(encoded, decrypt = { "" }, requireKeys = false)
        assertEquals("", unreadableDecoded[0].apiKey)
        assertTrue(unreadableDecoded[0].apiKeys.all { it.key.isEmpty() })
        val preserved = ProviderProfilesCodec.encode(
            profiles = unreadableDecoded.map { it.copy(name = "StillRenamed") },
            previousEncryptedProfiles = previousEncrypted,
            decrypt = { "" },
        ) { error("Unreadable ciphertexts must be preserved on metadata edit") }
        val preservedProfiles = ProviderProfilesCodec.encryptedProfiles(preserved)
        assertEquals(previousEncrypted[0].apiKey, preservedProfiles[0].apiKey)
        assertEquals(previousEncrypted[0].apiKeys.map { it.key }, preservedProfiles[0].apiKeys.map { it.key })

        // Parked/all-disabled keys encode profile.apiKey as "" while keeping disabled keys encrypted
        val parked = decoded[0].copy(
            apiKey = "",
            apiKeys = decoded[0].apiKeys.map { it.copy(enabled = false) },
        )
        val encodedParked = ProviderProfilesCodec.encode(
            profiles = listOf(parked),
            previousEncryptedProfiles = previousEncrypted,
            decrypt = { it.removePrefix("enc:").reversed() },
            replacedKeyIds = setOf(parked.id),
        ) { error("All parked keys already match previous ciphertexts") }
        val decodedParked = ProviderProfilesCodec.decode(
            encodedParked,
            decrypt = { it.removePrefix("enc:").reversed() },
            requireKeys = true,
        ).single()
        assertEquals("", decodedParked.apiKey)
        assertEquals(listOf("sk-alpha", "sk-beta", "sk-gamma"), decodedParked.apiKeys.map { it.key })
        assertTrue(decodedParked.apiKeys.none { it.enabled })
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

    @Test fun `parseBatchKeys splits delimiters trims drops invalid and deduplicates preserving order`() {
        val raw = """
            sk-one, sk-two，sk-three; sk-four；sk-two
              sk-five
            # 注释包含空格与中文
            sk with space
            中文密钥
            sk-one
        """.trimIndent()
        assertEquals(
            listOf("sk-one", "sk-two", "sk-three", "sk-four", "sk-five"),
            ProviderProfile.parseBatchKeys(raw),
        )
        assertTrue(ProviderProfile.parseBatchKeys("  \n,，;；  ").isEmpty())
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

    @Test fun `MediaConfig decodes optional chatApiKeys and stays backward compatible`() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val legacy = json.decodeFromString<com.simplechat.app.media.MediaConfig>("""{"chatApiKey":"sk-main"}""")
        assertEquals(listOf("sk-main"), legacy.allChatApiKeys())
        assertTrue(legacy.chatApiKeys.isEmpty())

        val multi = json.decodeFromString<com.simplechat.app.media.MediaConfig>(
            """{"chatApiKey":" sk-1 ","chatApiKeys":["sk-2","sk-1"," sk-3 "]}""",
        )
        assertEquals(listOf("sk-1", "sk-2", "sk-3"), multi.allChatApiKeys())
    }
}
