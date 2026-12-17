package com.simplechat.app.balance

import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.hasOfficialDeepSeekKey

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
