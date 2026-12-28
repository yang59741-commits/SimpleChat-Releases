package com.simplechat.app.data

import org.junit.Assert.*
import org.junit.Test

class ProviderKeyPoolTest : ProviderProfileFixtures() {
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
