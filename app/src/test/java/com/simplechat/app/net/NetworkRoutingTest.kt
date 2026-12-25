package com.simplechat.app.net

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertSame
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import okhttp3.OkHttpClient
import java.net.Proxy
import org.junit.Test

class NetworkRoutingTest {
    @Test fun `update routing defaults to system even with direct chat and can retry direct`() {
        val base = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()
        val system = NetworkRouting.updateClient(base)
        val direct = NetworkRouting.updateClient(base, direct = true)
        assertNull(system.proxy)
        assertEquals(Proxy.NO_PROXY, direct.proxy)
        assertNotSame(system.connectionPool, direct.connectionPool)
        assertSame(NetworkRouting.client(base, "chat").connectionPool, direct.connectionPool)
    }

    @Test fun `uninitialized direct routing reuses isolated pool and preserves base configuration`() {
        val base = OkHttpClient.Builder().callTimeout(java.time.Duration.ofSeconds(17)).build()
        val first = NetworkRouting.client(base, "chat")
        val second = NetworkRouting.client(base, "vision")
        assertNotSame(base.connectionPool, first.connectionPool)
        assertSame(first.connectionPool, second.connectionPool)
        assertEquals(Proxy.NO_PROXY, first.proxy)
        assertEquals(base.callTimeoutMillis, first.callTimeoutMillis)
    }

    @Test fun `all services default to direct`() {
        val preferences = NetworkPreferences()
        listOf("chat", "vision", "embedding", "image", "asr", "tts", "search").forEach {
            assertEquals("DIRECT", preferences.modeFor(it))
        }
    }

    @Test fun `routing is chosen independently per service`() {
        val preferences = NetworkPreferences(chat = "SYSTEM", embedding = "SYSTEM", image = "SYSTEM", tts = "SYSTEM")
        assertEquals("SYSTEM", preferences.modeFor("chat"))
        assertEquals("DIRECT", preferences.modeFor("search"))
        assertEquals("SYSTEM", NetworkPreferences(search = "SYSTEM").modeFor("search"))
        assertEquals("DIRECT", NetworkPreferences(search = "SYSTEM").modeFor("chat"))
        assertEquals("DIRECT", preferences.modeFor("vision"))
        assertEquals("SYSTEM", preferences.modeFor("embedding"))
        assertEquals("SYSTEM", preferences.modeFor("image"))
        assertEquals("DIRECT", preferences.modeFor("asr"))
        assertEquals("SYSTEM", preferences.modeFor("tts"))
        preferences.validate()
    }

    @Test fun `preferences round trip and missing services retain direct defaults`() {
        val preferences = NetworkPreferences(vision = "SYSTEM", asr = "SYSTEM")
        assertEquals(preferences, Json.decodeFromString<NetworkPreferences>(Json.encodeToString(preferences)))
        assertEquals(NetworkPreferences(chat = "SYSTEM"),
            Json.decodeFromString<NetworkPreferences>("""{"chat":"SYSTEM"}"""))
    }

    @Test fun `unknown modes and services are rejected`() {
        listOf("VPN", "system").forEach { mode ->
            val error = assertThrows(IllegalArgumentException::class.java) {
                NetworkPreferences(tts = mode).validate()
            } as AppTextException
            assertEquals(R.string.err_route_unknown_mode, error.text.resId)
            assertEquals(listOf(mode), error.text.args)
        }
        val error = assertThrows(IllegalArgumentException::class.java) {
            NetworkPreferences().modeFor("unknown")
        } as AppTextException
        assertEquals(R.string.err_route_unknown_service, error.text.resId)
        assertEquals(listOf("unknown"), error.text.args)
    }
}
