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
        val maomaoProxy = ProviderProfile("m1", "猫猫", "CUSTOM", "https://relay.example.test/v1", "example-chat", "k")
        val maomaoMisc = ProviderProfile("m2", "猫猫 · 示例", "CUSTOM", "https://relay.example.test/v1", "example-reasoner", "k")
        val monetwlDirect = ProviderProfile("m3", "My Relay", "CUSTOM", "https://monetwl.com/v1", "example-chat", "k")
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
}
