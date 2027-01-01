package com.simplechat.app.net

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import com.simplechat.app.data.AppTextIOException
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Test

class ChatGatewayProbeTest {
    @Test fun onlyLoopbackAndExplicitPrivateAddressesMayUseHttp() {
        for (host in listOf("localhost", "127.0.0.1")) {
            val url = "http://$host:8765/v1"
            assertEquals(url, chatGatewayProbeRequest(url).url.toString())
        }
        for (host in listOf("10.0.0.1", "172.16.0.1", "172.31.255.254", "192.168.1.1")) {
            val url = "http://$host:8765/v1"
            assertThrows(AppTextException::class.java) { chatGatewayProbeRequest(url) }
            assertEquals(url, chatGatewayProbeRequest(url, true).url.toString())
        }
        for (host in listOf("localhost.example", "127.0.0.1.example", "8.8.8.8", "172.15.0.1",
            "172.32.0.1", "10.1.1.999", "010.0.0.1", "192.168.1.1.example", "user@localhost")) {
            assertThrows(AppTextException::class.java) { chatBaseUrl("http://$host/v1", true) }
        }
        for (suffix in listOf("?token=x", "#fragment")) {
            assertThrows(AppTextException::class.java) { chatBaseUrl("http://localhost/v1$suffix", true) }
        }
    }

    @Test fun transportRechecksConsentEvenForPreviouslySavedUrls() {
        val base = OkHttpClient()
        for (host in listOf("192.168.1.12", "external.example")) {
            val request = Request.Builder().url("http://$host/v1/models").build()
            assertThrows(AppTextIOException::class.java) { NetworkRouting.chatClient(base, request) }
        }
    }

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
