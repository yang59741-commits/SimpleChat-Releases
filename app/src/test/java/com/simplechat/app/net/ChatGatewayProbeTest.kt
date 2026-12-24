package com.simplechat.app.net

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatGatewayProbeTest {
    @Test fun blankGatewayUsesOnlyTheConfiguredProviderDefault() {
        val settings = StoredSettings(providerId = "OPENCODE_GO", baseUrl = "")
        assertEquals(ProviderKind.OPENCODE_GO.defaultBaseUrl, settings.chatGatewayProbeUrl())
        val custom = settings.copy(providerId = "CUSTOM")
        val failure = runCatching { chatGatewayProbeRequest(custom.chatGatewayProbeUrl()) }.exceptionOrNull()
        assertEquals(R.string.net_test_gateway_missing_url, (failure as AppTextException).text.resId)
    }

    @Test fun probeUsesTheActiveGatewayWithoutItsChatCredentials() {
        val profile = ProviderProfile("id", "test", "CUSTOM", "https://gateway.test/v1", "model", "fixture-key")
        val settings = StoredSettings(providerProfiles = listOf(profile), activeProfileId = profile.id)
        val request = chatGatewayProbeRequest(settings.chatGatewayProbeUrl())
        assertEquals(profile.baseUrl, request.url.toString())
        assertEquals("HEAD", request.method)
        assertNull(request.header("Authorization"))
        assertNull(request.header("x-api-key"))
        assertNull(request.body)
    }
}
