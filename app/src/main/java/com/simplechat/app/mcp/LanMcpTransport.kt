package com.simplechat.app.mcp

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.buffer
import okio.source
import org.apache.hc.core5.http.ContentType
import org.apache.hc.core5.http.config.Http1Config
import org.apache.hc.core5.http.impl.io.DefaultBHttpClientConnection
import org.apache.hc.core5.http.io.entity.ByteArrayEntity
import org.apache.hc.core5.http.message.BasicClassicHttpRequest

internal object LanPermission

/** One opt-in MCP origin, one DNS lookup, one bounded HTTP/1.1 exchange; redirects are returned to the caller. */
internal object LanMcpTransport {
    private val http1 = Http1Config.custom().setMaxLineLength(8192).setMaxHeaderCount(100).build()

    internal fun privateAddress(address: InetAddress): Boolean =
        !address.isMulticastAddress && (address.isSiteLocalAddress || address.isLinkLocalAddress ||
            (address.address.size == 16 && (address.address[0].toInt() and 0xfe) == 0xfc))

    suspend fun <T> exchange(request: Request, active: () -> Boolean, parse: (Response) -> T): T {
        val url = request.url
        require(request.tag(LanPermission::class.java) != null && url.scheme == "http" && McpProtocol.isLanAddress(url.toString()))
        return suspendCancellableCoroutine { continuation ->
            val socket = Socket()
            // 取消可能来自主线程。关闭必须独立于已取消的 Job，才能打断正在阻塞的读写。
            continuation.invokeOnCancellation {
                Dispatchers.IO.dispatch(EmptyCoroutineContext) {
                    try {
                        socket.close()
                    } catch (_: IOException) {
                        // 正常退出和取消会竞争关闭同一 socket，工作线程仍会在 use 中释放它。
                    }
                }
            }
            CoroutineScope(continuation.context).launch(Dispatchers.IO) {
                val result = runCatching {
                    socket.use {
                        val addresses = InetAddress.getAllByName(url.host)
                        require(addresses.isNotEmpty() && addresses.all(::privateAddress)) { "MCP endpoint is outside the local network" }
                        check(active() && continuation.isActive) { "MCP tool authorization expired" }
                        socket.connect(InetSocketAddress(addresses.first(), url.port), 25_000)
                        socket.soTimeout = 25_000
                        DefaultBHttpClientConnection(http1).use { connection ->
                            connection.bind(socket)
                            val path = url.encodedPath + (url.encodedQuery?.let { "?" + it } ?: "")
                            val post = BasicClassicHttpRequest("POST", path)
                            val host = if (':' in url.host) "[" + url.host + "]" else url.host
                            post.setHeader("Host", host + ":" + url.port)
                            post.setHeader("Connection", "close")
                            request.headers.forEach { (name, value) -> post.setHeader(name, value) }
                            val buffer = Buffer()
                            requireNotNull(request.body).writeTo(buffer)
                            post.entity = ByteArrayEntity(buffer.readByteArray(), ContentType.APPLICATION_JSON)
                            post.setHeader("Content-Length", post.entity.contentLength.toString())
                            check(active() && continuation.isActive)
                            connection.sendRequestHeader(post)
                            connection.sendRequestEntity(post)
                            connection.flush()
                            connection.receiveResponseHeader().use { received ->
                                if (received.code !in listOf(204, 304)) connection.receiveResponseEntity(received)
                                val entity = received.entity
                                val body = entity?.content?.source()?.buffer() ?: Buffer()
                                val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                                    .code(received.code).message(received.reasonPhrase.orEmpty())
                                    .body(body.asResponseBody(entity?.contentType?.toMediaTypeOrNull(), entity?.contentLength ?: 0))
                                received.headers.forEach { response.addHeader(it.name, it.value) }
                                response.build().use(parse)
                            }
                        }
                    }
                }
                continuation.resumeWith(result)
            }
        }
    }
}
