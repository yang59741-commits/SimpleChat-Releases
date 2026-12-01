package com.simplechat.app.balance

import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    private fun profile(id: String, baseUrl: String): ProviderProfile = ProviderProfile(
        id = id,
        name = "Profile $id",
        providerId = "DEEPSEEK",
        baseUrl = baseUrl,
        modelId = "deepseek-chat",
        apiKey = "test-$id",
    )
}
