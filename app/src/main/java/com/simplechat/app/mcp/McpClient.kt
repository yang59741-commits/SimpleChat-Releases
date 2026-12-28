package com.simplechat.app.mcp

import com.simplechat.app.BuildConfig
import com.simplechat.app.net.NetworkRouting
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * 轻量级 Remote MCP（Streamable HTTP）客户端。
 *
 * 直接复用应用现有 [OkHttpClient] 与 [NetworkRouting]，零额外依赖：
 * - `initialize` → 捕获 `Mcp-Session-Id` → `notifications/initialized`；
 * - `tools/list` 同步服务端工具清单；
 * - `tools/call` 执行工具调用，遇到 404 会话过期自动重新握手一次。
 */
class McpClient(private val httpClient: OkHttpClient) {

    private data class Session(val connectionVersion: String, val url: String, val sessionId: String?, val version: String)
    private val sessions = ConcurrentHashMap<String, Session>()
    private val nextRpcId = AtomicInteger(1)

    private fun client(): OkHttpClient =
        NetworkRouting.client(httpClient, "chat")
            .newBuilder()
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()

    suspend fun syncTools(server: McpServerConfig): Result<List<McpToolSpec>> = resultOf {
        validate(server)
        val session = handshake(server) { true }
        val tools = mutableListOf<McpToolSpec>()
        val cursors = mutableSetOf<String>()
        var cursor: String? = null
        do {
            val id = nextRpcId.getAndIncrement()
            val page = postJsonRpc(server, session, McpProtocol.encodeToolsList(id, cursor), id) { true }
            tools += McpProtocol.parseToolsList(page).take(McpProtocol.MAX_TOOLS_PER_SERVER - tools.size)
            cursor = (page["nextCursor"] as? JsonPrimitive)?.contentOrNull
            if (cursor != null) {
                check(cursors.add(cursor)) { "MCP repeated a pagination cursor" }
                check(cursors.size <= McpProtocol.MAX_TOOLS_PER_SERVER) { "Too many MCP tool pages" }
            }
        } while (cursor != null && tools.size < McpProtocol.MAX_TOOLS_PER_SERVER)
        tools
    }

    suspend fun callTool(
        server: McpServerConfig,
        toolName: String,
        argumentsJson: String,
        active: () -> Boolean = { true },
    ): Result<String> = resultOf {
        validate(server)
        check(toolName !in server.disabledTools) { "MCP tool disabled" }
        val cached = sessions[server.id]?.takeIf { it.connectionVersion == server.connectionVersion && it.url == server.url }
        val session = cached ?: handshake(server, active)
        val id = nextRpcId.getAndIncrement()
        val payload = McpProtocol.encodeToolsCall(id, toolName, argumentsJson)
        val result = try {
            postJsonRpc(server, session, payload, id, active)
        } catch (_: SessionExpiredException) {
            sessions.remove(server.id, session)
            postJsonRpc(server, handshake(server, active), payload, id, active)
        }
        McpProtocol.parseToolCallText(result)
    }

    private fun validate(server: McpServerConfig) {
        require(McpProtocol.isValidServerUrl(server.url, server.allowLanHttp)) { "Unsupported MCP URL" }
        check(!server.tokenUnavailable) { "MCP credential unavailable" }
    }

    private suspend fun <T> resultOf(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private suspend fun handshake(server: McpServerConfig, active: () -> Boolean): Session {
        val id = nextRpcId.getAndIncrement()
        val request = buildRequest(server, null, McpProtocol.encodeInitialize(id, BuildConfig.VERSION_NAME))
        val session = exchange(request, active) { response ->
            val result = rpcResult(response, id)
            val version = (result["protocolVersion"] as? JsonPrimitive)?.contentOrNull
            check(version != null && version in McpProtocol.supportedVersions) {
                "Unsupported MCP protocol version"
            }
            Session(server.connectionVersion, server.url, response.header(McpProtocol.HEADER_SESSION_ID), requireNotNull(version))
        }
        val notification = buildRequest(server, session.sessionId, McpProtocol.encodeInitializedNotification(), session.version)
        exchange(notification, active) { response -> check(response.isSuccessful) { "HTTP ${response.code}" } }
        sessions[server.id] = session
        return session
    }

    private suspend fun postJsonRpc(
        server: McpServerConfig,
        session: Session,
        payload: String,
        id: Int,
        active: () -> Boolean,
    ) = exchange(buildRequest(server, session.sessionId, payload, session.version), active) { response ->
        if (response.code == 404 && session.sessionId != null) throw SessionExpiredException()
        rpcResult(response, id)
    }

    private fun rpcResult(response: Response, id: Int): JsonObject {
        check(response.isSuccessful) { "HTTP ${response.code}" }
        val body = readBounded(response.body.byteStream())
        return when (val parsed = McpProtocol.parseStreamableResponse(response.header("Content-Type"), body, id)) {
            is McpProtocol.RpcOutcome.Success -> parsed.result
            is McpProtocol.RpcOutcome.Failure -> error(parsed.message)
        }
    }

    private suspend fun <T> exchange(request: Request, active: () -> Boolean, parse: (Response) -> T): T {
        currentCoroutineContext().ensureActive()
        check(active()) { "MCP tool authorization expired" }
        if (request.tag(LanPermission::class.java) != null) return LanMcpTransport.exchange(request, active, parse)
        val call = client().newCall(request)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWith(Result.failure(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching { response.use(parse) })
                }
            })
        }
    }

    private fun buildRequest(server: McpServerConfig, sessionId: String?, payload: String, version: String? = null): Request {
        val builder = Request.Builder()
            .url(server.url)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
        if (server.allowLanHttp && server.url.startsWith("http://", ignoreCase = true) && McpProtocol.isLanAddress(server.url)) {
            builder.tag(LanPermission::class.java, LanPermission)
        }
        server.headers.forEach { (key, value) ->
            require(McpProtocol.validCustomHeader(key, value)) { "Invalid custom MCP header" }
            builder.header(key, value)
        }
        if (version != null) builder.header("MCP-Protocol-Version", version)
        if (server.apiToken.isNotBlank()) {
            builder.header("Authorization", "Bearer ${server.apiToken}")
        }
        if (!sessionId.isNullOrBlank()) {
            builder.header(McpProtocol.HEADER_SESSION_ID, sessionId)
        }
        return builder.build()
    }

    private fun readBounded(stream: java.io.InputStream?, maxBytes: Int = MAX_RESPONSE_BYTES): String {
        if (stream == null) return ""
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        stream.use { input ->
            while (total < maxBytes) {
                val read = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                if (read <= 0) break
                out.write(buf, 0, read)
                total += read
            }
        }
        return out.toByteArray().decodeToString()
    }

    private class SessionExpiredException : RuntimeException()

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        const val TIMEOUT_SECONDS = 25L
        const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
    }
}
