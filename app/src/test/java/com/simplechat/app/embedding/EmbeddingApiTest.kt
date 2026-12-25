package com.simplechat.app.embedding

import com.simplechat.app.media.MediaConfig
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddingApiTest {
    @Test fun onlyBailianHostsAndACompleteCompatibleModePathSelectTheNativeQueryApi() {
        assertTrue(EmbeddingApi.isBailianCompatibleEndpoint("https://dashscope.aliyuncs.com/compatible-mode/v1"))
        assertFalse(EmbeddingApi.isBailianCompatibleEndpoint("https://dashscope.aliyuncs.com.example/compatible-mode/v1"))
        assertFalse(EmbeddingApi.isBailianCompatibleEndpoint("https://dashscope.aliyuncs.com/compatible-mode-other/v1"))
    }

    @Test fun relayQueriesAndDocumentsReuseTheSameFullEndpointWithoutAddingAliyunParameters() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("fixture")
                .body("""{"data":[{"index":0,"embedding":[1.0,0.0]}]}""".toResponseBody()).build()
        }.build()
        val api = EmbeddingApi(client)
        val url = "https://relay.test/providers/aliyuncs.com/compatible-mode/v1/embeddings"
        val config = MediaConfig(
            embeddingBaseUrl = url, embeddingApiKey = "fixture", embeddingModel = "test-embed", embeddingDimensions = 0,
        )
        api.embedQuery(config, "query")
        api.embedDocuments(config, listOf("document"))
        assertEquals(2, requests.size)
        for (request in requests) {
            assertEquals(url, request.url.toString())
            val body = Json.parseToJsonElement(Buffer().also { request.body!!.writeTo(it) }.readUtf8()).jsonObject
            assertFalse("parameters" in body || "dimensions" in body)
            assertTrue("input" in body)
        }
    }
}
