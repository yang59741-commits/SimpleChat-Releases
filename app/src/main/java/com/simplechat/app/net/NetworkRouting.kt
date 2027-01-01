package com.simplechat.app.net

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.simplechat.app.R
import com.simplechat.app.data.AppText
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.AppTextIOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ProxySelector
import javax.net.SocketFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Dns
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
data class NetworkPreferences(
    val chat: String = "DIRECT",
    val vision: String = "DIRECT",
    val embedding: String = "DIRECT",
    val image: String = "DIRECT",
    val asr: String = "DIRECT",
    val tts: String = "DIRECT",
    val search: String = "DIRECT",
    val allowLanHttp: Boolean = false,
) {
    internal fun modeFor(service: String): String = when (service) {
        "chat" -> chat
        "vision" -> vision
        "embedding" -> embedding
        "image" -> image
        "asr" -> asr
        "tts" -> tts
        "search" -> search
        else -> throw AppTextException(AppText.of(R.string.err_route_unknown_service, service))
    }.also {
        if (it != "DIRECT" && it != "SYSTEM") {
            throw AppTextException(AppText.of(R.string.err_route_unknown_mode, it))
        }
    }

    internal fun validate() {
        listOf("chat", "vision", "embedding", "image", "asr", "tts", "search").forEach(::modeFor)
    }
}

/** DIRECT binds both sockets and DNS to a validated physical network, bypassing VPNs. */
object NetworkRouting {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val current = MutableStateFlow(NetworkPreferences())
    private val saveMutex = Mutex()
    private val loadLock = Any()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var appContext: Context? = null
    @Volatile private var loaded: Boolean = false
    @Volatile private var userSaved: Boolean = false
    @Volatile private var connectivity: ConnectivityManager? = null
    @Volatile private var storage: SharedPreferences? = null
    private data class Route(
        val network: Network?,
        val pool: ConnectionPool = ConnectionPool(),
        val sockets: SocketFactory = network?.socketFactory ?: SocketFactory.getDefault(),
        val dns: Dns = if (network == null) Dns.SYSTEM else object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = network.getAllByName(hostname).toList()
        },
    )
    private val routes = mutableMapOf<String, Route>()

    @Synchronized
    private fun route(mode: String, network: Network?): Route {
        val previous = routes[mode]
        if (previous != null && previous.network == network) return previous
        previous?.pool?.evictAll()
        return Route(network).also { routes[mode] = it }
    }

    val flow: Flow<NetworkPreferences> = flow {
        if (appContext != null && !loaded) {
            withContext(Dispatchers.IO) { ensureLoaded() }
        }
        emitAll(current)
    }

    @Synchronized
    fun initialize(context: Context) {
        val app = context.applicationContext
        connectivity = app.getSystemService(ConnectivityManager::class.java)
            ?: throw AppTextException(AppText.of(R.string.err_route_system_unavailable))
        synchronized(loadLock) {
            appContext = app
            loaded = false
            userSaved = false
            storage = null
        }
        ioScope.launch {
            runCatching { ensureLoaded() }
        }
    }

    private fun ensureLoaded() {
        val app = appContext ?: return
        if (loaded) return
        synchronized(loadLock) {
            if (loaded) return
            val preferences = app.getSharedPreferences("network_routing", Context.MODE_PRIVATE)
            val parsed = try {
                preferences.getString("preferences", null)?.let { json.decodeFromString<NetworkPreferences>(it).also(NetworkPreferences::validate) }
                    ?: NetworkPreferences()
            } catch (_: IllegalArgumentException) {
                NetworkPreferences()
            }
            storage = preferences
            if (!userSaved) {
                current.value = parsed
            }
            loaded = true
        }
    }

    suspend fun save(prefs: NetworkPreferences) {
        prefs.validate()
        saveMutex.withLock {
            withContext(Dispatchers.IO) {
                ensureLoaded()
                val preferences = storage
                    ?: throw AppTextException(AppText.of(R.string.err_route_not_initialized))
                if (!preferences.edit().putString("preferences", json.encodeToString(prefs)).commit()) {
                    throw AppTextIOException(AppText.of(R.string.err_route_save_failed))
                }
                synchronized(loadLock) {
                    userSaved = true
                    current.value = prefs
                }
            }
        }
    }

    fun client(base: OkHttpClient, service: String): OkHttpClient {
        ensureLoaded()
        return buildClient(base, current.value.modeFor(service))
    }

    internal fun chatClient(base: OkHttpClient, request: Request): OkHttpClient {
        val url = request.url
        if (!url.isHttps && (url.username.isNotEmpty() || url.password.isNotEmpty())) {
            throw AppTextIOException(AppText.of(R.string.chat_gateway_url_invalid))
        }
        // Local servers work offline and must never send keys or chat data via a system proxy.
        if (url.isLoopbackGateway || (url.isHttps && isLanGatewayHost(url.host))) {
            return base.newBuilder().proxy(Proxy.NO_PROXY).followRedirects(false).build()
        }
        if (url.isHttps) return client(base, "chat")
        ensureLoaded()
        if (!isLanGatewayHost(url.host)) throw AppTextIOException(AppText.of(R.string.chat_gateway_url_invalid))
        if (!current.value.allowLanHttp) throw AppTextIOException(AppText.of(R.string.chat_gateway_lan_disabled))
        return lanChatClient(base)
    }

    internal fun webPageClient(base: OkHttpClient, system: Boolean): OkHttpClient =
        buildClient(base, if (system) "SYSTEM" else "DIRECT")

    // 更新源不受聊天服务的用户路由设置影响。仅国内源可以在系统路由失败时尝试物理网络。
    internal fun updateClient(base: OkHttpClient, direct: Boolean = false): OkHttpClient =
        buildClient(base, if (direct) "DIRECT" else "SYSTEM")

    private fun buildClient(base: OkHttpClient, mode: String): OkHttpClient {
        val builder = base.newBuilder()
        if (mode == "SYSTEM") {
            // Keep mode-specific pools; a changed default network must not reuse old VPN sockets.
            val route = route(mode, connectivity?.activeNetwork)
            return builder.socketFactory(SocketFactory.getDefault())
                .dns(Dns.SYSTEM)
                .connectionPool(route.pool)
                .proxy(null)
                .proxySelector(ProxySelector.getDefault() ?: base.proxySelector)
                .build()
        }
        builder.proxy(Proxy.NO_PROXY)
        val manager = connectivity
        // Pure JVM consumers do not initialize Android services. The app always initializes first.
        if (manager == null) {
            return builder.socketFactory(SocketFactory.getDefault()).dns(Dns.SYSTEM)
                .connectionPool(route(mode, null).pool).build()
        }
        val active = manager.activeNetwork
        val network = manager.allNetworks.mapNotNull { candidate ->
            val capabilities = manager.getNetworkCapabilities(candidate) ?: return@mapNotNull null
            if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            ) return@mapNotNull null
            val priority = when {
                candidate == active -> 3
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 2
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 1
                else -> 0
            }
            candidate to priority + if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) 10 else 0
        }.maxByOrNull { it.second }?.first
            ?: throw AppTextIOException(AppText.of(R.string.err_route_no_physical_network))
        val route = route(mode, network)
        return builder.socketFactory(route.sockets)
            .dns(route.dns)
            .connectionPool(route.pool)
            .build()
    }
}
