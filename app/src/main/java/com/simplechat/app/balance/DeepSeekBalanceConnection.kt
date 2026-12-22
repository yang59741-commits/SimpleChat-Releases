package com.simplechat.app.balance

import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.hasOfficialDeepSeekKey
import java.util.UUID

internal fun StoredSettings.deepSeekBalanceConfiguration(): BalanceConfiguration {
    return deepSeekBalanceConfigurations().firstOrNull() ?: BalanceConfiguration()
}

internal fun StoredSettings.deepSeekBalanceConfigurations(): List<BalanceConfiguration> =
    (listOfNotNull(activeProfile) + providerProfiles).distinctBy { it.id }
        .filter(ProviderProfile::hasOfficialDeepSeekKey)
        .map { connection -> BalanceConfiguration(
            token = connection.primaryApiKey.trim(),
            sourceId = connection.id,
            sourceName = connection.name,
        ) }

internal data class DeepSeekBalanceOption(
    val currentId: String,
    val otherId: String,
    val name: String,
    val shared: Boolean,
)

private data class BalanceSource(val ids: Set<String>, val name: String, val group: String?)

// 余额查询只使用官方连接当前的主密钥。密钥仅在此处比较，不进入周刊、界面或快照键。
private fun List<ProviderProfile>.balanceSources(): List<BalanceSource> =
    filter(ProviderProfile::hasOfficialDeepSeekKey)
        .groupBy { it.primaryApiKey.trim() }.values.map { profiles ->
            BalanceSource(
                ids = profiles.mapTo(linkedSetOf()) { it.id },
                name = profiles.first().name,
                group = profiles.firstNotNullOfOrNull { it.deepSeekBalanceGroup },
            )
        }

internal fun StoredSettings.deepSeekBalanceAliases(): Map<String, String> = buildMap {
    // 自动识别相同主密钥。不同密钥只有用户明确关联时才合并，不能凭相同余额猜测。
    val sources = providerProfiles.balanceSources()
    for (account in sources.groupBy { it.group ?: it.ids.first() }.values) {
        val ids = account.flatMap { it.ids }
        val representative = ids.min()
        for (id in ids) if (id != representative) put(id, representative)
    }
}

internal fun StoredSettings.deepSeekBalanceOptions(): List<DeepSeekBalanceOption> {
    val currentId = deepSeekBalanceConfiguration().sourceId ?: return emptyList()
    val sources = providerProfiles.balanceSources()
    val current = sources.firstOrNull { currentId in it.ids } ?: return emptyList()
    return sources.filterNot { it === current }.map { other ->
        DeepSeekBalanceOption(currentId, other.ids.first(), other.name, current.group != null && current.group == other.group)
    }
}

internal fun List<ProviderProfile>.withDeepSeekBalanceSharing(
    currentId: String,
    otherId: String,
    shared: Boolean,
): List<ProviderProfile> {
    val sources = balanceSources()
    val current = sources.firstOrNull { currentId in it.ids } ?: return this
    val other = sources.firstOrNull { otherId in it.ids } ?: return this
    if (current === other || shared == (current.group != null && current.group == other.group)) return this

    val group = if (shared) current.group ?: other.group ?: UUID.randomUUID().toString() else null
    val joined = listOfNotNull(current.group, other.group)
    return map { profile ->
        when {
            profile.id in other.ids -> profile.copy(deepSeekBalanceGroup = group)
            shared && (profile.id in current.ids || profile.deepSeekBalanceGroup in joined) ->
                profile.copy(deepSeekBalanceGroup = group)
            else -> profile
        }
    }
}
