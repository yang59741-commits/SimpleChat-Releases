package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.GatewayKeyPool
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpeechFlashRouteTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun backgroundAndPlaybackUseOfficialFlashWithLowThinkingAndNeverFallBackToChat() = runBlocking {
        val relay = ProviderProfile("relay", "Relay", "CUSTOM", "https://relay.invalid/v1", "chat-model", "relay-key")
        val official = ProviderProfile(
            "official", "DeepSeek", "DEEPSEEK", "https://api.deepseek.com/anthropic", "deepseek-v4-pro", "official-key",
            apiStyleId = "ANTHROPIC", thinkingOverrides = mapOf("deepseek-flash" to false),
        )
        val settings = StoredSettings(
            providerId = relay.providerId, baseUrl = relay.baseUrl, modelId = relay.modelId, apiKey = relay.apiKey,
            activeProfileId = relay.id, providerProfiles = listOf(relay, official),
        )
        val requests = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            val body = """data: {"choices":[{"index":0,"delta":{"content":"这是精简后的口语。"},"finish_reason":"stop"}]}""" +
                "\n\ndata: [DONE]\n\n"
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body(body.toResponseBody()).build()
        }.build()
        val json = ChatApi.defaultJson()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json, GatewayKeyPool(pause = {}))
        val finished = CompletableDeferred<Unit>()
        val condenser = SilentSpeechCondenser.fromChatApi(
            isSilentCondenseEnabled = { true },
            chatApi = api,
            openCodeSessionId = "test",
            cache = SpeechCondenseCache(folder.newFolder()),
            onCondensed = { id, _ -> if (id == "background") finished.complete(Unit) },
        )
        val now = System.currentTimeMillis()
        val raw = "这是一段需要精简的长回复。".repeat(40)
        val chatModel = ModelCatalog.find(ProviderKind.CUSTOM, relay.modelId)
        condenser.enqueueBackground("background", raw, now, settings)
        withTimeout(5_000) { finished.await() }
        val spoken = condenser.streamForPlayback("manual", raw, now, settings, chatModel).toList()
        assertEquals(listOf("这是精简后的口语。"), spoken)

        val withoutOfficial = settings.copy(providerProfiles = listOf(relay))
        assertEquals(spoken, condenser.streamForPlayback("background", raw, now, withoutOfficial, null).toList())
        val missing = try {
            condenser.streamForPlayback("missing", raw, now, withoutOfficial, chatModel).toList()
            null
        } catch (error: AppTextException) {
            error.text.resId
        }
        assertEquals(R.string.speech_flash_not_configured, missing)
        assertEquals(2, requests.size)
        for (request in requests) {
            assertEquals("https://api.deepseek.com/chat/completions", request.url.toString())
            assertEquals("Bearer official-key", request.header("Authorization"))
            val body = Json.parseToJsonElement(Buffer().also { request.body!!.writeTo(it) }.readUtf8()).jsonObject
            assertEquals("deepseek-flash", body.getValue("model").jsonPrimitive.content)
            assertEquals("enabled", body.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
            assertEquals("low", body.getValue("reasoning_effort").jsonPrimitive.content)
        }
        assertEquals(relay, settings.activeProfile)
    }
}
