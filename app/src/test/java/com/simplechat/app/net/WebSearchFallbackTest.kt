package com.simplechat.app.net

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.GatewayKeyEntry
import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.deepSeekSearchKeys
import com.simplechat.app.media.MediaConfig
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class WebSearchFallbackTest {
    private val official = StoredSettings(apiKey = "official", baseUrl = "https://api.deepseek.com/v1")
    private val deepSeek = """{"results":[
        {"title":"Bad","url":"http://unsafe.test","summary":"no"},
        {"title":"First","url":"https://news.test/a","summary":"Long","snippet":"Short",
         "site_name":"News","date":"2026-01-01T00:00:00Z"},
        {"title":"Duplicate","url":"https://news.test/a","snippet":"extra"},
        {"title":"Second","url":"https://news.test/b","snippet":"Short"}
    ]}"""

    // Intercept before DNS so a broken route cannot make a real request.
    private class Stub(vararg replies: Pair<Int, String>) {
        val requests = mutableListOf<Request>()
        val api = WebSearchApi(OkHttpClient.Builder().addInterceptor { chain ->
            val index = requests.size
            requests += chain.request()
            val (code, body) = replies.getOrNull(index) ?: throw IOException("Unexpected search")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("Test").body(body.toResponseBody()).build()
        }.build())

        fun routes() = requests.map { it.url.host to it.header("Authorization") }
    }

    private fun profile(id: String, url: String) =
        ProviderProfile(id, id, "DEEPSEEK", url, "test-model", "test-$id")

    @Test fun missingExternalKeysUseOnlyTheOfficialProfileAndBoundedQuery() = runBlocking {
        val relay = profile("relay", "https://gateway.test")
        val saved = profile("saved", "https://api.deepseek.com/v1")
        val settings = official.copy(
            providerProfiles = listOf(relay, saved), activeProfileId = relay.id,
            baseUrl = relay.baseUrl, apiKey = relay.apiKey,
        )
        val stub = Stub(200 to deepSeek)
        val keyword = "新".repeat(127) + "🌙"
        val sources = stub.api.searchWithFallback(MediaConfig(), settings, "  " + keyword + " extra")
        val request = stub.requests.single()
        assertEquals("POST", request.method)
        assertEquals("https://api.deepseek.com/v1/tools/search", request.url.toString())
        assertEquals("Bearer test-saved", request.header("Authorization"))
        val body = Json.parseToJsonElement(Buffer().also { request.body!!.writeTo(it) }.readUtf8()).jsonObject
        assertEquals(setOf("query", "count"), body.keys)
        assertEquals(keyword, body.getValue("query").jsonPrimitive.content)
        assertEquals(WebSearchApi.REQUEST_RESULTS, body.getValue("count").jsonPrimitive.int)
        assertEquals(listOf("Long", "Short"), sources.map { it.snippet })
        assertEquals("News", sources.first().siteName)
        assertEquals("2026-01-01T00:00:00Z", sources.first().pageAge)
    }

    @Test fun routeTestIdentifiesTheAnsweringProviderWithoutASecondQuery() = runBlocking {
        val sources = Stub(200 to """{"results":[]}""", 200 to deepSeek)
        val first = sources.api.searchWithSource(
            MediaConfig(searchProvider = WebSearchProvider.BOCHA, otherSearchApiKeys = listOf("working-route-test")),
            official, "SimpleChat",
        )
        assertEquals(WebSearchProvider.TAVILY, first.first)
        assertTrue(first.second.isEmpty())
        val last = sources.api.searchWithSource(MediaConfig(), official, "SimpleChat")
        assertEquals(DeepSeekSearch, last.first)
        assertEquals(2, last.second.size)
        assertEquals(listOf("api.tavily.com", "api.deepseek.com"), sources.requests.map { it.url.host })
    }

    @Test fun bothServicesRejectAndCoolingKeysDoNotGetRetriedForTheNextQuery() = runBlocking {
        val settings = MediaConfig(searchApiKey = "rejected-t", otherSearchApiKeys = listOf("rejected-b"))
        val stub = Stub(401 to "", 200 to """{"code":403}""", 200 to deepSeek, 200 to deepSeek)
        for (query in listOf("a", "b")) {
            assertEquals(2, stub.api.searchWithFallback(settings, official, query).size)
        }
        assertEquals(listOf(
            "api.tavily.com" to "Bearer rejected-t",
            "api.bocha.cn" to "Bearer rejected-b",
            "api.deepseek.com" to "Bearer official",
            "api.deepseek.com" to "Bearer official",
        ), stub.routes())
    }

    @Test fun preferredBochaTriesTheSecondSlotThenTavilyWithoutChargingDeepSeek() = runBlocking {
        val config = MediaConfig(
            searchProvider = WebSearchProvider.BOCHA,
            searchApiKey = "bad-one", searchApiKeys = listOf("bad-two"),
            otherSearchApiKeys = listOf("working-t"),
        )
        val tavily = """{"results":[{"title":"OK","url":"https://ok.test","content":"answer"}]}"""
        val stub = Stub(402 to "", 403 to "", 200 to tavily)
        assertEquals("answer", stub.api.searchWithFallback(config, official, "one").single().snippet)
        assertEquals(listOf(
            "api.bocha.cn" to "Bearer bad-one", "api.bocha.cn" to "Bearer bad-two",
            "api.tavily.com" to "Bearer working-t",
        ), stub.routes())
    }

    @Test fun emptyResultOrServerFailureDoesNotTriggerAnExtraPaidQuery() = runBlocking {
        val config = MediaConfig(otherSearchApiKeys = listOf("available-b"))
        val stub = Stub(200 to """{"code":200,"data":{"webPages":null}}""", 503 to "private error")
        assertTrue(stub.api.searchWithFallback(config, official, "none").isEmpty())
        val error = runCatching { stub.api.searchWithFallback(config, official, "failure") }.exceptionOrNull()
        assertEquals(R.string.web_err_http, (error as AppTextException).text.resId)
        assertEquals(listOf("api.bocha.cn", "api.bocha.cn"), stub.requests.map { it.url.host })
    }

    @Test fun missingOfficialConnectionNeverForwardsGatewayOrExternalKeys() = runBlocking {
        for (url in listOf("https://api.deepseek.com.fake.test", "http://api.deepseek.com",
            "https://user@api.deepseek.com", "https://api.deepseek.com:8443")) {
            val relay = profile("relay", url)
            val settings = official.copy(providerProfiles = listOf(relay), activeProfileId = relay.id)
            val stub = Stub()
            val error = runCatching { stub.api.searchWithFallback(MediaConfig(), settings, "query") }.exceptionOrNull()
            assertEquals(R.string.web_err_missing_key, (error as AppTextException).text.resId)
            assertTrue(stub.requests.isEmpty())
        }
        assertTrue(official.copy(baseUrl = "https://relay.test").deepSeekSearchKeys().isEmpty())
        val first = profile("a", official.baseUrl)
        val active = profile("b", official.baseUrl)
        val settings = official.copy(providerProfiles = listOf(first, active), activeProfileId = active.id)
        assertEquals(listOf("test-b"), settings.deepSeekSearchKeys())
    }

    @Test fun onlyEnabledOfficialKeysParticipateAndSearchRateLimitsStaySeparate() = runBlocking {
        val saved = profile("main", official.baseUrl).copy(apiKeys = listOf(
            GatewayKeyEntry("disabled", key = "disabled", enabled = false),
            GatewayKeyEntry("old", key = "official-expired"),
            GatewayKeyEntry("next", key = "official-next"),
        ))
        val settings = official.copy(providerProfiles = listOf(saved), activeProfileId = saved.id)
        val disabled = saved.copy(apiKeys = saved.apiKeys.map { it.copy(enabled = false) })
        assertTrue(settings.copy(providerProfiles = listOf(disabled)).deepSeekSearchKeys().isEmpty())
        val stub = Stub(429 to "", 401 to "", 200 to deepSeek)
        val config = MediaConfig(searchApiKey = "limited-t")
        assertEquals(2, stub.api.searchWithFallback(config, settings, "query").size)
        assertEquals(listOf(
            "api.tavily.com" to "Bearer limited-t",
            "api.deepseek.com" to "Bearer official-expired",
            "api.deepseek.com" to "Bearer official-next",
        ), stub.routes())
    }
}
