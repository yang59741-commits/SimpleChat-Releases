package com.simplechat.app.balance

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.simplechat.app.data.SecretBox
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private val Context.balancePreferences by preferencesDataStore(name = "monetwl_balance")

internal data class BalanceConfiguration(
    val token: String = "",
    val autoRefresh: Boolean = true,
    val unreadableToken: Boolean = false,
    val sourceId: String? = null,
    val sourceName: String? = null,
)

internal interface BalanceSettingsSource {
    val flow: Flow<BalanceConfiguration>
    suspend fun saveToken(token: String)
    suspend fun removeToken()
    suspend fun setAutoRefresh(enabled: Boolean)
}

internal class MonetwlBalanceStore(context: Context) : BalanceSettingsSource {
    private val preferences = context.applicationContext.balancePreferences

    @Volatile
    private var cachedToken: Pair<String, String>? = null

    val autoRefresh: Flow<Boolean> = preferences.data
        .map { it[AUTO_REFRESH] ?: true }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    override val flow: Flow<BalanceConfiguration> = preferences.data.map { values ->
        val encrypted = values[TOKEN].orEmpty()
        val token = if (encrypted.isEmpty()) {
            ""
        } else {
            val cached = cachedToken
            if (cached != null && cached.first == encrypted) {
                cached.second
            } else {
                SecretBox.decrypt(encrypted).also { plain ->
                    if (plain.isNotEmpty()) cachedToken = encrypted to plain
                }
            }
        }
        BalanceConfiguration(
            token = token,
            autoRefresh = values[AUTO_REFRESH] ?: true,
            unreadableToken = encrypted.isNotEmpty() && token.isEmpty(),
        )
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    override suspend fun saveToken(token: String) = withContext(Dispatchers.IO) {
        preferences.edit { values ->
            val previous = values[TOKEN]
            if (previous != null) {
                val prevPlain = cachedToken?.takeIf { it.first == previous }?.second ?: SecretBox.decrypt(previous)
                if (prevPlain == token) return@edit
            }
            val encrypted = SecretBox.encrypt(token)
                ?: throw IOException("Unable to encrypt balance query token")
            values[TOKEN] = encrypted
            if (token.isNotEmpty()) cachedToken = encrypted to token
        }
        Unit
    }

    override suspend fun removeToken() {
        cachedToken = null
        preferences.edit { it.remove(TOKEN) }
    }

    override suspend fun setAutoRefresh(enabled: Boolean) {
        preferences.edit { it[AUTO_REFRESH] = enabled }
    }

    private companion object {
        val TOKEN = stringPreferencesKey("query_token_encrypted")
        val AUTO_REFRESH = booleanPreferencesKey("auto_refresh")
    }
}
