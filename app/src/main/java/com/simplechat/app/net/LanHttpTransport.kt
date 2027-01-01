package com.simplechat.app.net

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Dispatchers
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.AsyncTimeout
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import okio.sink
import okio.source
import org.apache.hc.core5.http.HttpException
import org.apache.hc.core5.http.config.Http1Config
import org.apache.hc.core5.http.impl.io.DefaultBHttpClientConnection
import org.apache.hc.core5.http.io.entity.EntityTemplate
import org.apache.hc.core5.http.message.BasicClassicHttpRequest
import org.apache.hc.core5.io.CloseMode

private val http1 = Http1Config.custom().setMaxLineLength(8192).setMaxHeaderCount(100).build()

// Cancellation can come from Android's main thread, independently of the blocked IO job.
internal fun Socket.cancelLanExchange() {
    Dispatchers.IO.dispatch(EmptyCoroutineContext) {
        try {
            close()
        } catch (_: IOException) {
            // The response owner also closes this socket.
        }
    }
}

/** Only for an opted-in gateway. Terminate the interceptor chain before follow-ups or retries. */
internal fun lanChatClient(base: OkHttpClient): OkHttpClient = base.newBuilder().addInterceptor { chain ->
    val request = chain.request()
    val url = request.url
    if (url.scheme != "http" || !isLanGatewayHost(url.host) ||
        url.username.isNotEmpty() || url.password.isNotEmpty()
    ) throw IOException("Invalid LAN gateway")
    val call = chain.call()
    val socket = chain.socketFactory.createSocket()
    call.addEventListener(object : EventListener() {
        override fun canceled(call: Call) = socket.cancelLanExchange()
    })
    try {
        if (call.isCanceled()) throw IOException("Canceled")
        socket.connect(InetSocketAddress(url.host, url.port), chain.connectTimeoutMillis())
        socket.soTimeout = chain.readTimeoutMillis()
        lanHttpExchange(socket, request, chain.writeTimeoutMillis(), onBodySent = {
            chain.eventListener.requestBodyEnd(call, it)
        })
    } catch (error: Throwable) {
        socket.close()
        throw error
    }
}.build()

/** The caller validates the destination and owns the socket until the response takes over. */
internal fun lanHttpExchange(
    socket: Socket,
    request: Request,
    writeTimeoutMs: Int,
    beforeSend: () -> Unit = {},
    onBodySent: (Long) -> Unit = {},
): Response = try {
    val connection = DefaultBHttpClientConnection(http1)
    connection.bind(socket)
    val url = request.url
    val path = url.encodedPath + (url.encodedQuery?.let { "?" + it } ?: "")
    val message = BasicClassicHttpRequest(request.method, path)
    request.headers.forEach { (name, value) -> message.addHeader(name, value) }
    val host = if (':' in url.host) "[" + url.host + "]" else url.host
    message.setHeader("Host", host + ":" + url.port)
    message.setHeader("Connection", "close")
    message.removeHeaders("Content-Length")
    message.removeHeaders("Transfer-Encoding")
    val writeTimeout = object : AsyncTimeout() {
        override fun timedOut() = socket.cancelLanExchange()
    }.apply { timeout(writeTimeoutMs.toLong(), TimeUnit.MILLISECONDS) }
    request.body?.let { body ->
        val length = body.contentLength()
        if (length >= 0) message.setHeader("Content-Length", length.toString())
        else message.setHeader("Transfer-Encoding", "chunked")
        if (request.header("Content-Type") == null) {
            body.contentType()?.let { message.setHeader("Content-Type", it.toString()) }
        }
        message.entity = EntityTemplate(length, null) { output ->
            val sink = writeTimeout.sink(output.sink()).buffer()
            body.writeTo(sink)
            sink.flush()
        }
    }
    beforeSend()
    writeTimeout.withTimeout { connection.sendRequestHeader(message) }
    connection.sendRequestEntity(message)
    writeTimeout.withTimeout { connection.flush() }
    message.entity?.let { onBodySent(it.contentLength) }
    var received = connection.receiveResponseHeader()
    while (received.code in 100..199 && received.code != 101) received = connection.receiveResponseHeader()
    if (request.method != "HEAD" && received.code >= 200 && received.code != 204 && received.code != 304) {
        connection.receiveResponseEntity(received)
    }
    val entity = received.entity
    val source = object : ForwardingSource(entity?.content?.source() ?: Buffer()) {
        // Apache's entity close can drain an unfinished SSE stream. Never reuse this connection.
        override fun close() = connection.close(CloseMode.IMMEDIATE)
    }
    val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
        .code(received.code).message(received.reasonPhrase.orEmpty())
        .body(source.buffer().asResponseBody(entity?.contentType?.toMediaTypeOrNull(), entity?.contentLength ?: 0))
    received.headers.forEach { response.addHeader(it.name, it.value) }
    response.build()
} catch (error: HttpException) {
    throw IOException("Invalid LAN HTTP exchange", error)
}
