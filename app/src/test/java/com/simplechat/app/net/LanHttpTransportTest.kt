package com.simplechat.app.net

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import org.junit.Assert.*
import org.junit.Test

class LanHttpTransportTest {
    // Exercise the numeric LAN host policy without depending on a physical LAN interface in CI.
    private val loopback = object : SocketFactory() {
        override fun createSocket() = object : Socket() {
            override fun connect(endpoint: SocketAddress, timeout: Int) {
                super.connect(InetSocketAddress("127.0.0.1", (endpoint as InetSocketAddress).port), timeout)
            }
        }
        override fun createSocket(host: String, port: Int): Socket = error("unexpected DNS")
        override fun createSocket(host: InetAddress, port: Int): Socket = error("unexpected DNS")
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket = error("unexpected DNS")
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = error("unexpected DNS")
    }

    @Test fun modelListingHeadAndRedirectsStayOnTheOptedInOrigin() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/models") { exchange ->
            exchange.use {
                if (it.requestMethod == "HEAD") {
                    it.responseHeaders.add("Location", "/v1/models")
                    it.sendResponseHeaders(307, -1)
                } else {
                    val data = it.requestURI.rawQuery.toByteArray()
                    it.sendResponseHeaders(200, data.size.toLong())
                    it.responseBody.write(data)
                }
            }
        }
        server.start()
        try {
            val client = lanChatClient(OkHttpClient.Builder().socketFactory(loopback).build())
            val request = Request.Builder().url("http://192.168.1.2:${server.address.port}/v1/models?limit=1").build()
            client.newCall(request).execute().use { assertEquals("limit=1", it.body.string()) }
            client.newCall(request.newBuilder().head().build()).execute().use {
                assertEquals(307, it.code)
                assertEquals("", it.body.string())
            }
            val external = request.newBuilder().url(request.url.newBuilder().host("example.org").build()).build()
            assertThrows(IOException::class.java) { client.newCall(external).execute().close() }
        } finally {
            server.stop(0)
        }
    }

    @Test fun chunkedUploadReportsProgressAndCancellationInterruptsOpenSseBody() {
        val release = CountDownLatch(1)
        val sent = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange ->
            exchange.use {
                val data = it.requestBody.readBytes()
                it.sendResponseHeaders(if (sent.await(3, TimeUnit.SECONDS)) 200 else 500, 0)
                it.responseBody.write(data)
                it.responseBody.flush()
                release.await(10, TimeUnit.SECONDS)
            }
        }
        server.start()
        try {
            val client = lanChatClient(OkHttpClient.Builder().socketFactory(loopback)
                .eventListener(object : EventListener() {
                    override fun requestBodyEnd(call: Call, byteCount: Long) = sent.countDown()
                }).readTimeout(5, TimeUnit.SECONDS).build())
            val body = object : RequestBody() {
                override fun contentType() = "text/plain".toMediaType()
                override fun writeTo(sink: BufferedSink) {
                    sink.writeUtf8("data: ").flush()
                    sink.writeUtf8("hello\n")
                }
            }
            val call = client.newCall(Request.Builder()
                .url("http://10.0.0.2:${server.address.port}/v1/chat/completions").post(body).build())
            call.execute().use {
                assertEquals(200, it.code)
                assertEquals("data: hello", it.body.source().readUtf8LineStrict())
                call.cancel()
                assertThrows(java.net.SocketException::class.java) { it.body.source().readByte() }
            }
        } finally {
            release.countDown()
            server.stop(0)
        }
    }
}
