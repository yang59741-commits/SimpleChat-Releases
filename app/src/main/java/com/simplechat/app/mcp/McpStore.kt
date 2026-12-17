package com.simplechat.app.mcp

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import com.simplechat.app.data.SecretBox
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Remote MCP 服务端配置本地仓库（SharedPreferences + SecretBox 加密 Token）。
 */
class McpStore(context: Context) {

    @Serializable
    private data class StoredServer(
        val id: String,
        val name: String,
        val url: String,
        val encryptedToken: String = "",
        val encryptedHeaders: String = "",
        val allowLanHttp: Boolean = false,
        val disabledTools: Set<String> = emptySet(),
        val enabled: Boolean = true,
        val tools: List<McpToolSpec> = emptyList(),
        val lastSyncedAt: Long = 0L,
    )

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences by lazy {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val lock = Any()

    @Volatile
    private var loaded = false

    @Volatile
    private var pendingWriteJob: Job? = null

    private var storedServers: List<StoredServer> = emptyList()
    private val _servers = MutableStateFlow<List<McpServerConfig>>(emptyList())
    val servers: StateFlow<List<McpServerConfig>> = _servers.asStateFlow()

    init {
        persistScope.launch(Dispatchers.IO) { ensureLoaded() }
    }

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            val stored = readStored()
            storedServers = stored
            _servers.value = stored.map(::toConfig)
            loaded = true
        }
    }

    internal fun backupEndpoints(): List<com.simplechat.app.data.BackupMcpEndpoint> {
        ensureLoaded()
        return synchronized(lock) { storedServers.mapNotNull { item ->
            com.simplechat.app.data.BackupMcpEndpoint.from(item.name, item.url, item.allowLanHttp, item.disabledTools)
        }.distinctBy { it.url } }
    }

    internal fun restoreEndpoints(entries: List<com.simplechat.app.data.BackupMcpEndpoint>): Int {
        ensureLoaded()
        var added = 0
        for (entry in entries) {
            val safe = com.simplechat.app.data.BackupMcpEndpoint.from(entry.name, entry.url, entry.allowLanHttp, entry.disabledTools) ?: continue
            synchronized(lock) {
                val exists = storedServers.any { com.simplechat.app.data.BackupMcpEndpoint.from(it.name, it.url, allowLanHttp = true)?.url == safe.url }
                if (!exists) {
                    upsert(name = safe.name, url = safe.url, apiToken = "", enabled = false,
                        allowLanHttp = safe.allowLanHttp, initialDisabledTools = safe.disabledTools)
                    added++
                }
            }
        }
        return added
    }

    fun enabledWithTools(): List<McpServerConfig> {
        if (!loaded && !isMainThread()) ensureLoaded()
        return _servers.value.filter { it.enabled && !it.tokenUnavailable }.mapNotNull { server ->
            server.copy(tools = server.tools.filter { it.name !in server.disabledTools }).takeIf { it.tools.isNotEmpty() }
        }
    }

    fun isEnabledConfiguration(server: McpServerConfig): Boolean {
        if (!loaded && !isMainThread()) ensureLoaded()
        return _servers.value.any { it.id == server.id && it.enabled && !it.tokenUnavailable &&
            it.connectionVersion == server.connectionVersion }
    }

    fun upsert(
        id: String? = null,
        name: String,
        url: String,
        apiToken: String,
        enabled: Boolean = true,
        allowLanHttp: Boolean = false,
        headers: Map<String, String> = emptyMap(),
        initialDisabledTools: Set<String> = emptySet(),
    ): McpServerConfig {
        val (updated, storedSnapshot) = synchronized(lock) {
            ensureLoaded()
            val list = _servers.value.toMutableList()
            val existingIdx = id?.let { target -> list.indexOfFirst { it.id == target } } ?: -1
            val existing = if (existingIdx >= 0) list[existingIdx] else null
            val sameOrigin = existing != null && McpProtocol.sameOrigin(existing.url, url.trim())
            val token = apiToken.trim()
            val preserveLocked = sameOrigin && existing?.tokenUnavailable == true && token.isEmpty()
            val changed = existing == null || existing.url != url.trim() || existing.apiToken != token || existing.headers != headers || existing.allowLanHttp != allowLanHttp
            val stored = storedServers.firstOrNull { it.id == existing?.id }
            val encrypted = encryptedMcpToken(existing, stored?.encryptedToken.orEmpty(), url.trim(), token, SecretBox::encrypt)
            val nextServer = McpServerConfig(
                id = existing?.id ?: UUID.randomUUID().toString(),
                name = name.trim().ifBlank { url.trim() },
                url = url.trim(),
                apiToken = token,
                tokenUnavailable = preserveLocked,
                headers = headers,
                allowLanHttp = allowLanHttp,
                disabledTools = when {
                    existing == null -> initialDisabledTools
                    sameOrigin -> existing.disabledTools
                    else -> emptySet()
                },
                connectionVersion = if (changed) UUID.randomUUID().toString() else existing!!.connectionVersion,
                enabled = enabled,
                tools = if (changed) emptyList() else existing?.tools.orEmpty(),
                lastSyncedAt = if (changed) 0L else existing?.lastSyncedAt ?: 0L,
            )
            if (existingIdx >= 0) {
                list[existingIdx] = nextServer
            } else {
                list.add(nextServer)
            }
            val headerCipher = when {
                sameOrigin && existing?.headers == headers -> stored?.encryptedHeaders.orEmpty()
                headers.isEmpty() -> ""
                else -> checkNotNull(SecretBox.encrypt(json.encodeToString(headers)))
            }
            nextServer to updateMemoryLocked(list, nextServer.id, encrypted, headerCipher)
        }
        persistStored(storedSnapshot)
        return updated
    }

    fun remove(id: String) {
        val storedSnapshot = synchronized(lock) {
            ensureLoaded()
            updateMemoryLocked(_servers.value.filterNot { it.id == id })
        }
        persistStored(storedSnapshot)
    }

    fun setEnabled(id: String, enabled: Boolean) {
        val storedSnapshot = synchronized(lock) {
            ensureLoaded()
            updateMemoryLocked(_servers.value.map { if (it.id == id) it.copy(enabled = enabled) else it })
        }
        persistStored(storedSnapshot)
    }

    fun setToolEnabled(id: String, tool: String, enabled: Boolean) {
        val snapshot = synchronized(lock) {
            ensureLoaded()
            updateMemoryLocked(_servers.value.map {
                if (it.id != id) it else it.copy(
                    disabledTools = if (enabled) it.disabledTools - tool else it.disabledTools + tool,
                    connectionVersion = UUID.randomUUID().toString(),
                )
            })
        }
        persistStored(snapshot)
    }

    fun updateTools(server: McpServerConfig, tools: List<McpToolSpec>, syncedAt: Long = System.currentTimeMillis()): Boolean {
        val storedSnapshot = synchronized(lock) {
            ensureLoaded()
            val current = _servers.value
            if (current.none { it.id == server.id && it.connectionVersion == server.connectionVersion }) return false
            updateMemoryLocked(current.map {
                if (it.id == server.id) it.copy(tools = tools, lastSyncedAt = syncedAt) else it
            })
        }
        persistStored(storedSnapshot)
        return true
    }

    private fun readStored(): List<StoredServer> {
        val raw = prefs.getString(KEY_SERVERS, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<StoredServer>>(raw) }.getOrDefault(emptyList())
    }

    private fun toConfig(item: StoredServer): McpServerConfig {
        val token = if (item.encryptedToken.isEmpty()) "" else
            SecretBox.decrypt(item.encryptedToken).takeIf { it.isNotEmpty() }
        val headers = if (item.encryptedHeaders.isEmpty()) emptyMap() else SecretBox.decrypt(item.encryptedHeaders)
            ?.let { runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull() }
        return McpServerConfig(
            id = item.id,
            name = item.name,
            url = item.url,
            apiToken = token.orEmpty(),
            tokenUnavailable = token == null || headers == null,
            headers = headers.orEmpty(),
            allowLanHttp = item.allowLanHttp,
            disabledTools = item.disabledTools,
            enabled = item.enabled,
            tools = item.tools,
            lastSyncedAt = item.lastSyncedAt,
            connectionVersion = UUID.randomUUID().toString(),
        )
    }

    private fun updateMemoryLocked(
        list: List<McpServerConfig>,
        changedId: String? = null,
        encryptedToken: String = "",
        encryptedHeaders: String = "",
    ): List<StoredServer> {
        val existing = storedServers.associateBy { it.id }
        val stored = list.map { server ->
            StoredServer(
                id = server.id,
                name = server.name,
                url = server.url,
                encryptedToken = if (server.id == changedId) encryptedToken else existing.getValue(server.id).encryptedToken,
                encryptedHeaders = if (server.id == changedId) encryptedHeaders else existing.getValue(server.id).encryptedHeaders,
                allowLanHttp = server.allowLanHttp,
                disabledTools = server.disabledTools,
                enabled = server.enabled,
                tools = server.tools,
                lastSyncedAt = server.lastSyncedAt,
            )
        }
        storedServers = stored
        _servers.value = list
        return stored
    }

    private fun persistStored(stored: List<StoredServer>) {
        if (isMainThread()) {
            pendingWriteJob = persistScope.launch {
                prefs.edit().putString(KEY_SERVERS, json.encodeToString(stored)).apply()
            }
        } else {
            val previous = pendingWriteJob
            if (previous?.isActive == true) {
                runBlocking { previous.join() }
            }
            prefs.edit().putString(KEY_SERVERS, json.encodeToString(stored)).apply()
        }
    }

    private fun isMainThread(): Boolean = try {
        Looper.getMainLooper()?.thread === Thread.currentThread()
    } catch (_: Throwable) {
        false
    }

    private companion object {
        const val PREFS_NAME = "simplechat_mcp_servers"
        const val KEY_SERVERS = "servers_v1"
    }
}

/** An unreadable existing token stays encrypted until it is replaced or the service origin changes. */
internal fun encryptedMcpToken(
    existing: McpServerConfig?,
    previousCiphertext: String,
    url: String,
    token: String,
    encrypt: (String) -> String?,
): String = when {
    existing != null && McpProtocol.sameOrigin(existing.url, url) && existing.apiToken == token -> previousCiphertext
    token.isEmpty() -> ""
    else -> checkNotNull(encrypt(token)) { "MCP credential could not be encrypted" }
}
