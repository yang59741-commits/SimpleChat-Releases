package com.simplechat.app.balance

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val Context.snapshotPreferences by preferencesDataStore(name = "balance_snapshots")

/** 每次成功查询后的余额快照，按账户分开存；只在本机保存，不含令牌。 */
internal interface BalanceSnapshots {
    fun samples(account: String): Flow<List<BalanceSample>>
    suspend fun record(account: String, sample: BalanceSample)
    suspend fun clear(account: String)
    suspend fun allAccountSamples(): Map<String, List<BalanceSample>> = emptyMap()
}

internal object BalanceAccounts {
    const val MONETWL = "monetwl"

    /** DeepSeek 按「连接 + 币种」分账：换连接或币种互不污染，USD 也不折算进人民币。 */
    fun deepSeek(connectionId: String?, currency: String) = "deepseek:${connectionId.orEmpty()}:$currency"
}

internal class BalanceSnapshotStore(context: Context) : BalanceSnapshots {
    private val preferences = context.applicationContext.snapshotPreferences

    suspend fun backup(): Map<String, String> = preferences.data.first().asMap().entries.mapNotNull { (key, value) ->
        val account = key.name.removePrefix("samples.")
        if (key.name.startsWith("samples.") && value is String) account to value else null
    }.toMap()

    override suspend fun allAccountSamples(): Map<String, List<BalanceSample>> =
        backup().mapValues { (_, raw) -> decodeSamples(raw) }

    suspend fun restore(incoming: Map<String, String>): Int {
        var added = 0
        preferences.edit { prefs ->
            for ((account, raw) in incoming) {
                if (account.isBlank() || account.length > 200) continue
                val existing = decodeSamples(prefs[key(account)])
                val seen = existing.mapTo(mutableSetOf()) { it.at }
                val fresh = decodeSamples(raw).filter { seen.add(it.at) }
                if (fresh.isEmpty()) continue
                val merged = (existing + fresh).sortedBy { it.at }.takeLast(QuotaThresholds.MAX_SAMPLES)
                prefs[key(account)] = encodeSamples(merged)
                val addedTimes = fresh.mapTo(HashSet()) { it.at }
                added += merged.count { it.at in addedTimes }
            }
        }
        return added
    }

    override fun samples(account: String): Flow<List<BalanceSample>> =
        preferences.data.map { decodeSamples(it[key(account)]) }.distinctUntilChanged()

    override suspend fun record(account: String, sample: BalanceSample) {
        preferences.edit { values ->
            val key = key(account)
            values[key] = encodeSamples(appendSample(decodeSamples(values[key]), sample, sample.at))
        }
    }

    override suspend fun clear(account: String) {
        preferences.edit { it.remove(key(account)) }
    }

    private fun key(account: String) = stringPreferencesKey("samples.$account")
}

/** 紧凑文本：`秒:值;秒:值`。损坏的条目直接跳过，不让一条坏数据毁掉整段历史。 */
internal fun encodeSamples(samples: List<BalanceSample>): String =
    samples.joinToString(";") { "${it.at.epochSecond}:${it.value}" }

internal fun decodeSamples(raw: String?): List<BalanceSample> {
    if (raw.isNullOrEmpty()) return emptyList()
    return raw.split(';').mapNotNull { entry ->
        val parts = entry.split(':')
        if (parts.size != 2) return@mapNotNull null
        val seconds = parts[0].toLongOrNull() ?: return@mapNotNull null
        val value = parts[1].toDoubleOrNull()?.takeIf { it.isFinite() } ?: return@mapNotNull null
        BalanceSample(Instant.ofEpochSecond(seconds), value)
    }.sortedBy { it.at }
}
