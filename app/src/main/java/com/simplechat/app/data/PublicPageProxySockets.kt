package com.simplechat.app.data

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import javax.net.SocketFactory

/** OkHttp connects its raw socket to an address supplied by the public-only DNS resolver.
 * Preserve that address through system proxies while TLS still verifies the original hostname. */
internal class PublicPageProxySockets(private val proxy: Proxy) : SocketFactory() {
    override fun createSocket(): Socket = when (proxy.type()) {
        Proxy.Type.SOCKS -> Socket(proxy)
        Proxy.Type.HTTP -> object : Socket(Proxy.NO_PROXY) {
            override fun connect(endpoint: SocketAddress, timeout: Int) {
                val target = (endpoint as InetSocketAddress).address ?: throw IOException("Unresolved destination")
                val host = checkNotNull(target.hostAddress)
                val authority = (if (':' in host) "[$host]" else host) + ":" + endpoint.port
                super.connect(proxy.address(), timeout)
                soTimeout = timeout
                getOutputStream().apply {
                    write("CONNECT $authority HTTP/1.1\r\nHost: $authority\r\n\r\n".toByteArray(Charsets.US_ASCII))
                    flush()
                }
                val input = getInputStream()
                val headers = StringBuilder()
                while (headers.length < 8192) {
                    val byte = input.read()
                    if (byte == -1) break
                    headers.append(byte.toChar())
                    if (headers.endsWith("\r\n\r\n")) break
                }
                if (!headers.endsWith("\r\n\r\n") || !Regex("""HTTP/1\.[01] 200(?: .*)?""").matches(headers.toString().substringBefore("\r\n"))) {
                    throw IOException("The system proxy declined the connection")
                }
            }
        }
        else -> throw IOException("Unsupported system proxy")
    }

    // OkHttp uses the no-argument factory then connects to its validated Route.socketAddress.
    override fun createSocket(host: String, port: Int): Socket = throw IOException("A validated numeric destination is required")
    override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket = throw IOException("A validated numeric destination is required")
    override fun createSocket(host: InetAddress, port: Int): Socket = createSocket().apply { connect(InetSocketAddress(host, port)) }
    override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = createSocket().apply {
        bind(InetSocketAddress(local, localPort))
        connect(InetSocketAddress(host, port))
    }
}
