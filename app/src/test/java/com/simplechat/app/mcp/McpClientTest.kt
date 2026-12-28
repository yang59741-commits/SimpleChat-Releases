package com.simplechat.app.mcp

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class McpClientTest {
    private val server = McpServerConfig("config", "notes", "https://first.test/mcp", connectionVersion = "1")

    private fun client(handler: (Request, JsonObject) -> Response): McpClient {
        val base = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val buffer = Buffer()
            request.body!!.writeTo(buffer)
            handler(request, Json.parseToJsonElement(buffer.readUtf8()).jsonObject)
        }.build()
        return McpClient(base)
    }

    private fun response(req: Request, rpc: JsonObject, result: String = "{}", sid: String? = null, code: Int = 200): Response {
        val payload = """{"jsonrpc":"2.0","id":${rpc["id"]},"result":$result}"""
        return Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
            .apply { if (sid != null) header("Mcp-Session-Id", sid) }
            .body(payload.toResponseBody("application/json".toMediaType())).build()
    }

    private val initialized = """{"protocolVersion":"2025-03-26","capabilities":{"tools":{}}}"""

    @Test
    fun customHeadersAreValidatedEvenWhenConfigBypassesTheSettingsEditor() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = client { req, rpc ->
            requests += req
            when ((rpc.getValue("method") as JsonPrimitive).content) {
                "initialize" -> response(req, rpc, initialized)
                "tools/list" -> response(req, rpc, """{"tools":[]}""")
                else -> response(req, rpc, code = 202)
            }
        }
        for (name in listOf("Host", "CONNECTION", "mcp-Session-ID", "Authorization", "Cookie", "Transfer-Encoding", "Accept")) {
            val error = client.syncTools(server.copy(headers = mapOf(name to "invalid"))).exceptionOrNull()
            assertTrue(name, error is IllegalArgumentException)
        }
        assertTrue(requests.isEmpty())
        client.syncTools(server.copy(headers = mapOf("X-Workspace" to "test"))).getOrThrow()
        assertEquals(listOf("test", "test", "test"), requests.map { it.header("X-Workspace") })
    }

    @Test
    fun `sync follows an opaque pagination cursor and switches from a stateful to stateless endpoint`() = runBlocking {
        val sent = mutableListOf<Pair<String, String?>>()
        val client = client { req, rpc ->
            val method = (rpc.getValue("method") as JsonPrimitive).content
            if (method != "initialize") assertEquals("2025-03-26", req.header("MCP-Protocol-Version"))
            sent += req.url.host to req.header("Mcp-Session-Id")
            when (method) {
                "initialize" -> response(req, rpc, initialized, if (req.url.host == "first.test") "old-session" else null)
                "tools/list" -> {
                    val cursor = rpc.getValue("params").jsonObject["cursor"]
                    if (cursor == null) response(req, rpc, """{"tools":[{"name":"one"}],"nextCursor":"page?+/="}""")
                    else if (cursor == JsonPrimitive("page?+/=")) response(req, rpc, """{"tools":[{"name":"two"}]}""")
                    else response(req, rpc, code = 400)
                }
                else -> response(req, rpc)
            }
        }
        assertEquals(listOf("one", "two"), client.syncTools(server).getOrThrow().map { it.name })
        val moved = server.copy(url = "https://other.test/mcp", connectionVersion = "2")
        client.syncTools(moved).getOrThrow()
        client.callTool(moved, "two", "{}").getOrThrow()
        assertTrue(sent.filter { it.first == "other.test" }.all { it.second == null })
    }

    @Test
    fun `revocation during initialization prevents a first tool call`() = runBlocking {
        val active = AtomicBoolean(true)
        val methods = mutableListOf<String>()
        val client = client { req, rpc ->
            val method = (rpc.getValue("method") as JsonPrimitive).content
            methods += method
            active.set(false)
            response(req, rpc, initialized)
        }
        assertTrue(client.callTool(server, "write", "{}", active::get).isFailure)
        assertEquals(listOf("initialize"), methods)
    }

    @Test
    fun `stopping the coroutine cancels an in-flight HTTP handshake`() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val cancelled = AtomicBoolean(false)
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            entered.countDown()
            try {
                release.await(3, TimeUnit.SECONDS)
                cancelled.set(chain.call().isCanceled())
                response(chain.request(), JsonObject(emptyMap()), initialized)
            } finally {
                finished.countDown()
            }
        }.build()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            McpClient(http).callTool(server, "read", "{}")
        }
        try {
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            job.cancel()
        } finally {
            release.countDown()
        }
        assertTrue(finished.await(3, TimeUnit.SECONDS))
        job.join()
        assertTrue(cancelled.get())
    }

    @Test
    fun `revocation after an expired session prevents a second tool call`() = runBlocking {
        val methods = mutableListOf<String>()
        val active = AtomicBoolean(true)
        val client = client { req, rpc ->
            val method = (rpc.getValue("method") as JsonPrimitive).content
            methods += method
            when (method) {
                "initialize" -> response(req, rpc, initialized, "session")
                "tools/call" -> {
                    active.set(false)
                    response(req, rpc, code = 404)
                }
                else -> response(req, rpc)
            }
        }
        assertTrue(client.callTool(server, "write", "{}", active::get).isFailure)
        assertEquals(listOf("initialize", "notifications/initialized", "tools/call"), methods)
    }
}
