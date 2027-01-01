package com.simplechat.app.data

import com.simplechat.app.net.ApiStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class AuxiliaryConnectionTest {
    private val relay = ProviderProfile(
        "relay", "DeepSeek", "DEEPSEEK", "https://relay.example.test/v1", "chat-main", "relay-key",
        apiStyleId = "ANTHROPIC", thinkingOverrides = mapOf("custom-short" to false),
    )
    private val direct = ProviderProfile(
        "direct", "Official", "CUSTOM", "https://api.deepseek.com/v1", "deepseek-pro", "",
        apiKeys = listOf(
            GatewayKeyEntry("a", key = "inactive", enabled = false),
            GatewayKeyEntry("b", key = "official-key"),
        ),
    )
    private val settings = StoredSettings(providerProfiles = listOf(relay, direct)).withConnection(relay, relay.modelId)

    @Test fun freshInstallAndExistingConnectionsKeepChatAndHelpersSeparate() {
        val initial = StoredSettings()
        assertEquals("https://api.deepseek.com", initial.baseUrl)
        assertEquals("deepseek-flash", initial.modelId)
        assertNull(initial.auxiliaryConnection())

        val helper = requireNotNull(settings.auxiliaryConnection())
        assertEquals("https://api.deepseek.com", helper.baseUrl)
        assertEquals(ApiStyle.OPENAI, helper.resolvedApiStyle)
        assertEquals("deepseek-flash", helper.auxiliaryModel().id)
        assertEquals("official-key", helper.apiKey)
        assertEquals(listOf("official-key"), helper.activeCredentials().activeKeys.map { it.key })
        assertEquals(relay, settings.activeProfile)
        assertEquals("chat-main", settings.modelId)
    }

    @Test fun explicitSelectionUsesItsOwnCredentialsAndProtocolUntilReset() {
        val custom = settings.copy(auxiliaryProfileId = relay.id, auxiliaryModelId = "custom-short")
        val helper = requireNotNull(custom.withConnection(direct, direct.modelId).auxiliaryConnection())
        assertEquals(relay.baseUrl, helper.baseUrl)
        assertEquals(ApiStyle.ANTHROPIC, helper.resolvedApiStyle)
        assertEquals("relay-key", helper.activeCredentials().primaryKey)
        assertEquals("custom-short", helper.auxiliaryModel().id)
        assertFalse(helper.auxiliaryModel().supportsThinking)
        assertEquals(listOf("official-key"), helper.deepSeekSearchKeys())
        assertEquals("direct", custom.copy(auxiliaryProfileId = "", auxiliaryModelId = "").auxiliaryConnection()?.activeProfileId)
    }

    @Test fun explicitLocalHelperDoesNotInheritTheOfficialKey() {
        val local = relay.copy(baseUrl = "http://192.168.1.12:8888/v1", apiKey = "")
        val custom = settings.copy(
            providerProfiles = listOf(local, direct), auxiliaryProfileId = local.id, auxiliaryModelId = "small",
        ).withConnection(direct, direct.modelId)
        val helper = requireNotNull(custom.auxiliaryConnection())
        assertEquals(local.baseUrl, helper.baseUrl)
        assertEquals("", helper.apiKey)
        assertEquals(emptyList<GatewayKeyEntry>(), helper.activeCredentials().keys)
        assertEquals(listOf("official-key"), helper.deepSeekSearchKeys())
    }

    @Test fun missingAndDisabledConnectionsDoNotRerouteTaskContent() {
        val explicit = settings.copy(auxiliaryProfileId = relay.id, auxiliaryModelId = "custom-short")
        assertNull(explicit.copy(providerProfiles = listOf(direct)).auxiliaryConnection())
        assertNull(explicit.copy(providerProfiles = listOf(relay.copy(apiKey = ""), direct)).auxiliaryConnection())
        assertNull(settings.copy(providerProfiles = listOf(relay)).auxiliaryConnection())
        assertNull(settings.copy(providerProfiles = listOf(relay, direct.copy(apiKeys = emptyList()))).auxiliaryConnection())
    }
}
