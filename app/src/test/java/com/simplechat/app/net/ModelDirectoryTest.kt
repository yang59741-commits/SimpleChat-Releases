package com.simplechat.app.net

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.GatewayCredentials
import com.simplechat.app.net.anthropic.AnthropicApi
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelDirectoryTest {
    private val endpoint = "https://relay.example.test/custom/v1"
    private val pool = GatewayKeyPool()

    private fun api(body: String, status: Int = 200): ChatApi {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("$endpoint/models", request.url.toString())
            assertEquals("GET", request.method)
            assertTrue(chain.call().timeout().timeoutNanos() > 0)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(status).message("fixture").body(body.toResponseBody()).build()
        }.build()
        val json = ChatApi.defaultJson()
        return ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json, pool)
    }

    @Test fun completeChatEndpointFetchesTheSiblingDirectoryAndKeepsUsableIds() = runBlocking {
        val response = """{"data":[{"id":" "},{"id":"one"},{"id":"one"},{"id":"two"}]}"""
        val client = api(response)
        for (url in listOf(endpoint, "$endpoint/chat/completions/", "$endpoint/models")) {
            assertEquals(listOf("one", "two"), client.fetchModels(url, "fixture").getOrThrow())
        }
    }

    @Test fun invalidOrEmptyDirectoriesAreNotSuccessfulConnectionTests() = runBlocking {
        for ((body, expected) in listOf(
            """{"error":{"message":"do-not-echo"}}""" to R.string.api_directory_invalid,
            "invalid response do-not-echo" to R.string.api_directory_invalid,
            """{"data":[]}""" to R.string.api_directory_empty,
            """{"data":[{"id":" "},{"id":"x\ny"}]}""" to R.string.api_directory_empty,
        )) {
            val error = api(body).fetchModelMetadata(endpoint, "fixture").exceptionOrNull() as AppTextException
            assertEquals(expected, error.text.resId)
            assertFalse(error.message.orEmpty().contains("do-not-echo"))
        }
    }

    @Test fun credentialHealthDoesNotExposeAnEchoedServerMessage() = runBlocking {
        val client = api("""{"error":{"message":"secret-from-gateway"}}""", 401)
        val result = client.fetchModelMetadata(endpoint, GatewayCredentials.single("fixture", "test-profile"))
        assertEquals(401, (result.exceptionOrNull() as GatewayHttpException).code)
        val health = pool.healthFlow.value.getValue("test-profile").values.single()
        assertEquals(GatewayKeyHealthStatus.COOLING_AUTH_OR_QUOTA, health.status)
        assertFalse(health.lastError.orEmpty().contains("secret-from-gateway"))
    }
}
