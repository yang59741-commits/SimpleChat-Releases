package com.simplechat.app.net

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// Only canonical, numeric RFC 1918 addresses. A DNS name must never opt itself into HTTP.
internal fun isLanGatewayHost(host: String): Boolean {
    val parts = host.split('.')
    if (parts.size != 4) return false
    val octets = parts.map {
        val value = it.toIntOrNull() ?: return false
        if (value !in 0..255 || value.toString() != it) return false
        value
    }
    return octets[0] == 10 || (octets[0] == 172 && octets[1] in 16..31) ||
        (octets[0] == 192 && octets[1] == 168)
}

internal val HttpUrl.isLoopbackGateway: Boolean
    get() = host == "localhost" || host == "127.0.0.1"

internal fun isLocalGateway(value: String): Boolean {
    val url = value.trim().toHttpUrlOrNull() ?: return false
    return url.isLoopbackGateway || isLanGatewayHost(url.host)
}

internal fun changesLocalOrigin(oldBase: String, newBase: String): Boolean {
    if (!isLocalGateway(oldBase) && !isLocalGateway(newBase)) return false
    val old = oldBase.trim().toHttpUrlOrNull() ?: return true
    val new = newBase.trim().toHttpUrlOrNull() ?: return true
    return old.scheme != new.scheme || old.host != new.host || old.port != new.port
}

internal fun chatBaseUrl(value: String, allowLanHttp: Boolean): String {
    val url = value.trim().toHttpUrlOrNull()
    if (url == null || url.username.isNotEmpty() || url.password.isNotEmpty() ||
        url.fragment != null || url.query != null ||
        (!url.isHttps && !url.isLoopbackGateway && !isLanGatewayHost(url.host))
    ) throw AppTextException(R.string.chat_gateway_url_invalid)
    if (!url.isHttps && !url.isLoopbackGateway && !allowLanHttp) {
        throw AppTextException(R.string.chat_gateway_lan_disabled)
    }
    return url.toString()
}
