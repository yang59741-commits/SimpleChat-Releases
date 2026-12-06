package com.simplechat.app.net

import java.net.ProtocolException
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** OkHttp strips Authorization across origins, but custom credentials and installation IDs survive. */
internal fun OkHttpClient.withChatRedirectPolicy(request: Request, protectAll: Boolean = false): OkHttpClient {
    if (!protectAll && request.header("x-api-key") == null && request.header("x-opencode-session") == null) return this
    return newBuilder().addNetworkInterceptor { chain ->
        requireSameChatOrigin(chain.request().url, request.url)
        chain.proceed(chain.request())
    }.build()
}

internal fun requireSameChatOrigin(destination: HttpUrl, origin: HttpUrl) {
    if (destination.scheme != origin.scheme || destination.host != origin.host || destination.port != origin.port) {
        throw CrossOriginRedirect()
    }
}

internal class CrossOriginRedirect : ProtocolException("Cross-origin chat redirect refused")
