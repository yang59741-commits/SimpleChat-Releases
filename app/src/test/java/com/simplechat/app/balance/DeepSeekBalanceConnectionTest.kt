package com.simplechat.app.balance

import com.simplechat.app.data.GatewayKeyEntry
import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.ProviderProfiles
import com.simplechat.app.data.StoredSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepSeekBalanceConnectionTest {
    @Test
    fun `only official HTTPS connections can supply balance credentials`() {
        val unrelated = listOf(
            "https://monetwl.com/v1",
            "https://api.deepseek.com.example.test/v1",
            "https://example.test/api.deepseek.com",
            "https://api.deepseek.com@example.test",
            "https://user@api.deepseek.com/v1",
            "http://api.deepseek.com/v1",
            "https://api.deepseek.com:8443",
        )
        for (url in unrelated) {
            val connection = profile("proxy", url)
            val result = StoredSettings(providerProfiles = listOf(connection), activeProfileId = "proxy")
                .deepSeekBalanceConfiguration()
            assertEquals(url, "", result.token)
            assertNull(result.sourceId)
        }
    }

    @Test
    fun `active official profile wins and a configured official profile remains visible from other providers`() {
        val first = profile("first", "")
        val second = profile("second", "https://api.deepseek.com/v1/")
        val relay = profile("relay", "https://monetwl.com/v1")
        val missingKey = profile("missing", "https://api.deepseek.com").copy(apiKey = "")
        val settings = StoredSettings(providerProfiles = listOf(missingKey, first, second, relay))
        assertEquals("test-second", settings.copy(activeProfileId = second.id).deepSeekBalanceConfiguration().token)
        val fallback = settings.copy(activeProfileId = relay.id).deepSeekBalanceConfiguration()
        assertEquals(first.id, fallback.sourceId)
        assertEquals(first.name, fallback.sourceName)
        assertEquals("test-first", fallback.token)
    }

    @Test
    fun `same primary key has a stable representative and one option per other key`() {
        val a = profile("a", "")
        val b = profile("b", "https://api.deepseek.com/v1").copy(apiKey = "  test-a  ")
        val c = profile("c", "")
        val relay = profile("relay", "https://relay.example.test").copy(apiKey = a.apiKey)
        val blank = profile("blank", "").copy(apiKey = " ")
        val settings = StoredSettings(providerProfiles = listOf(b, a, c, relay, blank))
        for (active in listOf(a, b, c)) {
            val selected = settings.copy(activeProfileId = active.id)
            assertEquals(mapOf("b" to "a"), selected.deepSeekBalanceAliases())
            val option = selected.deepSeekBalanceOptions().single()
            assertFalse(option.shared)
            if (active == c) assertTrue(option.otherId in setOf("a", "b"))
            else assertEquals(c.id, option.otherId)
        }
    }

    @Test
    fun `sharing only a backup key leaves the accounts independent`() {
        fun pooled(id: String) = profile(id, "").copy(
            apiKeys = listOf(GatewayKeyEntry("first", key = "test-$id"), GatewayKeyEntry("backup", key = "common")),
        )
        val settings = StoredSettings(providerProfiles = listOf(pooled("a"), pooled("b")), activeProfileId = "a")
        assertTrue(settings.deepSeekBalanceAliases().isEmpty())
        assertFalse(settings.deepSeekBalanceOptions().single().shared)
    }

    @Test
    fun `manual sharing can be reversed without changing other accounts`() {
        val profiles = listOf(profile("a", ""), profile("b", ""), profile("c", ""))
        val linked = profiles.withDeepSeekBalanceSharing("a", "b", shared = true)
        val settings = StoredSettings(providerProfiles = linked, activeProfileId = "b")
        assertEquals(mapOf("b" to "a"), settings.deepSeekBalanceAliases())
        val options = settings.deepSeekBalanceOptions()
        assertTrue(options.single { it.otherId == "a" }.shared)
        assertFalse(options.single { it.otherId == "c" }.shared)

        val separate = linked.withDeepSeekBalanceSharing("b", "a", shared = false)
        val restored = settings.copy(providerProfiles = separate)
        assertTrue(restored.deepSeekBalanceAliases().isEmpty())
        assertTrue(restored.deepSeekBalanceOptions().none { it.shared })
        assertEquals(profiles.last(), separate.single { it.id == "c" })
    }

    @Test
    fun `manual sharing follows the official balance credential rather than the profile name`() {
        val profiles = listOf(profile("a", ""), profile("b", "")).withDeepSeekBalanceSharing("a", "b", true)
        val previous = ProviderProfiles(profiles, "a")
        fun aliasesAfter(change: (ProviderProfile) -> ProviderProfile): Map<String, String> {
            val next = previous.updateActive(change).clearChangedBalanceGroups(previous)
            return StoredSettings(providerProfiles = next.profiles).deepSeekBalanceAliases()
        }
        assertEquals(mapOf("b" to "a"), aliasesAfter { it.copy(name = "Renamed", modelId = "deepseek-flash") })
        assertTrue(aliasesAfter { it.copy(apiKey = "replacement") }.isEmpty())
        assertTrue(aliasesAfter { it.copy(baseUrl = "https://relay.example.test") }.isEmpty())
        assertTrue(aliasesAfter { it.copy(apiKeys = listOf(GatewayKeyEntry("first", key = it.apiKey, enabled = false))) }.isEmpty())
    }

    private fun profile(id: String, baseUrl: String): ProviderProfile = ProviderProfile(
        id = id,
        name = "Profile $id",
        providerId = "DEEPSEEK",
        baseUrl = baseUrl,
        modelId = "deepseek-chat",
        apiKey = "test-$id",
    )
}
