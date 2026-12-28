package com.simplechat.app.mcp

import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

class LanMcpTransportTest {
    @Test fun cancellingFromMainInterruptsABlockedLanRead() = runBlocking {
        val ip = NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
            .first { it is Inet4Address && LanMcpTransport.privateAddress(it) }
        ServerSocket(0, 1, ip).use { listener ->
            listener.soTimeout = 10_000
            val started = CompletableDeferred<Unit>()
            val server = async(Dispatchers.IO) {
                listener.accept().use { socket ->
                    socket.soTimeout = 10_000
                    val input = socket.getInputStream()
                    check(input.read() >= 0)
                    started.complete(Unit)
                    // Never send a response. The client must close the connection on cancellation.
                    input.copyTo(java.io.ByteArrayOutputStream())
                }
            }
            val config = McpServerConfig("cancel", "fixture", "http://${ip.hostAddress}:${listener.localPort}/mcp", allowLanHttp = true)
            val request = async { McpClient(OkHttpClient()).syncTools(config) }
            withTimeout(10_000L) { started.await() }
            withTimeout(5_000L) {
                withContext(Dispatchers.Main) { request.cancelAndJoin() }
                server.await()
            }
            assertTrue(request.isCancelled)
        }
    }

    @Test fun optedInPrivateEndpointNegotiatesVersionAndEnforcesToolSwitch() = runBlocking {
        val ip = NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
            .first { it is Inet4Address && LanMcpTransport.privateAddress(it) }
        ServerSocket(0, 8, ip).use { listener ->
            listener.soTimeout = 10_000
            val server = async(Dispatchers.IO) {
                repeat(3) { n ->
                    listener.accept().use { socket ->
                        socket.soTimeout = 5_000
                        val input = socket.getInputStream().bufferedReader()
                        assertEquals("POST /mcp HTTP/1.1", input.readLine())
                        val headers = generateSequence { input.readLine().takeUnless { it.isEmpty() } }
                            .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                        assertEquals("synthetic", headers["x-test"])
                        if (n > 0) assertEquals("2025-06-18", headers["mcp-protocol-version"])
                        val size = headers.getValue("content-length").toInt()
                        val chars = CharArray(size)
                        var pos = 0
                        while (pos < size) {
                            val count = input.read(chars, pos, size - pos)
                            check(count > 0)
                            pos += count
                        }
                        val rpc = Json.parseToJsonElement(String(chars)).jsonObject
                        val result = when (rpc.getValue("method").jsonPrimitive.content) {
                            "initialize" -> """{"protocolVersion":"2025-06-18","capabilities":{"tools":{}}}"""
                            "tools/list" -> """{"tools":[{"name":"fixture","inputSchema":{"type":"object"}}]}"""
                            else -> "{}"
                        }
                        val body = if (n == 1) "" else """{"jsonrpc":"2.0","id":RPC_ID,"result":RESULT}"""
                            .replace("RPC_ID", rpc.getValue("id").toString()).replace("RESULT", result)
                        val status = if (n == 1) "202 Accepted" else "200 OK"
                        val response = "HTTP/1.1 " + status + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n" + body
                        socket.getOutputStream().write(response.toByteArray())
                    }
                }
            }
            val config = McpServerConfig("fixture", "fixture", "http://" + ip.hostAddress + ":" + listener.localPort + "/mcp",
                allowLanHttp = true, headers = mapOf("X-Test" to "synthetic"))
            val client = McpClient(OkHttpClient())
            assertTrue(client.syncTools(config.copy(allowLanHttp = false)).isFailure)
            assertEquals(listOf("fixture"), client.syncTools(config).getOrThrow().map { it.name })
            assertTrue(client.callTool(config.copy(disabledTools = setOf("fixture")), "fixture", "{}").isFailure)
            server.await()
        }
    }
}
