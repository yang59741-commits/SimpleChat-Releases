package com.simplechat.app.mcp

import com.simplechat.app.net.cancelLanExchange
import com.simplechat.app.net.lanHttpExchange
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Request
import okhttp3.Response

internal object LanPermission

/** One opt-in MCP origin, one DNS lookup, one bounded HTTP/1.1 exchange; redirects are returned to the caller. */
internal object LanMcpTransport {
    internal fun privateAddress(address: InetAddress): Boolean =
        !address.isMulticastAddress && (address.isSiteLocalAddress || address.isLinkLocalAddress ||
            (address.address.size == 16 && (address.address[0].toInt() and 0xfe) == 0xfc))

    suspend fun <T> exchange(request: Request, active: () -> Boolean, parse: (Response) -> T): T {
        val url = request.url
        require(request.tag(LanPermission::class.java) != null && url.scheme == "http" && McpProtocol.isLanAddress(url.toString()))
        return suspendCancellableCoroutine { continuation ->
            val socket = Socket()
            continuation.invokeOnCancellation { socket.cancelLanExchange() }
            CoroutineScope(continuation.context).launch(Dispatchers.IO) {
                val result = runCatching {
                    socket.use {
                        val addresses = InetAddress.getAllByName(url.host)
                        require(addresses.isNotEmpty() && addresses.all(::privateAddress)) { "MCP endpoint is outside the local network" }
                        check(active() && continuation.isActive) { "MCP tool authorization expired" }
                        socket.connect(InetSocketAddress(addresses.first(), url.port), 25_000)
                        socket.soTimeout = 25_000
                        lanHttpExchange(socket, request, 25_000, beforeSend = {
                            check(active() && continuation.isActive)
                        }).use(parse)
                    }
                }
                continuation.resumeWith(result)
            }
        }
    }
}
