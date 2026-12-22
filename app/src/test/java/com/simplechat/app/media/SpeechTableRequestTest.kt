package com.simplechat.app.media

import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeechTableRequestTest {
    private val messagesEndpoint = "https://api.deepseek.com/anthropic/v1/messages"
    private val gateway = "https://gateway.example.test/v1"
    private fun selected(url: String) = StoredSettings(
        auxiliaryProfileId = "selected", auxiliaryModelId = "deepseek-flash",
        providerProfiles = listOf(ProviderProfile("selected", "Endpoint", "DEEPSEEK", url, "deepseek-pro", "test")),
    )
    private val messagesSettings = selected(messagesEndpoint)
    private val gatewaySettings = selected(gateway)

    private val start = """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":"ten "}}"""
    private val delta = """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"units"}}"""
    private val messageStop = """{"type":"message_stop"}"""
    private val openAiContent = """{"choices":[{"delta":{"content":"ten units"}}]}"""
    private val error = """{"error":{"message":"stream interrupted"}}"""

    private suspend fun request(stored: StoredSettings, expectedUrl: String, vararg frames: String): String? {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals(expectedUrl, chain.request().url.toString())
            val body = frames.joinToString("") { "data: $it\n\n" }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody("text/event-stream".toMediaType())).build()
        }.build()
        val json = ChatApi.defaultJson()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
        return FlashSpeechTableSummarizer.requestSummary(stored, api, "session", "summarize", "table")
    }

    @Test fun onlyOfficialDeepSeekReceivesTablesByDefault() = runBlocking {
        assertNull(request(StoredSettings(baseUrl = gateway, apiKey = "test"), "no request"))
        val official = StoredSettings(baseUrl = messagesEndpoint, apiKey = "test")
        assertEquals("ten units", request(official, "https://api.deepseek.com/chat/completions", openAiContent, "[DONE]"))
    }

    @Test fun `automatic Messages and OpenAI routes read complete text from the configured endpoint`() = runBlocking {
        val endTurn = """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}"""
        assertEquals("ten units", request(messagesSettings, messagesEndpoint, start, delta, endTurn, messageStop))
        assertEquals("ten units", request(gatewaySettings, "$gateway/chat/completions", openAiContent, "[DONE]"))
    }

    @Test fun `discard partial text after a stream error bare Messages EOF or token limit`() = runBlocking {
        val openAiUrl = "$gateway/chat/completions"
        assertNull(request(gatewaySettings, openAiUrl, openAiContent, error, "[DONE]"))
        assertNull(request(gatewaySettings, openAiUrl, openAiContent,
            """{"choices":[{"delta":{},"finish_reason":"length"}]}""", "[DONE]"))
        assertNull(request(messagesSettings, messagesEndpoint, start, delta))
        assertNull(request(messagesSettings, messagesEndpoint, start, error, messageStop))
        assertNull(request(messagesSettings, messagesEndpoint, start,
            """{"type":"message_delta","delta":{"stop_reason":"max_tokens"}}""", messageStop))
    }
}
