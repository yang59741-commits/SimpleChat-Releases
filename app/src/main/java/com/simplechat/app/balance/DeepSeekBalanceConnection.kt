package com.simplechat.app.balance

import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun StoredSettings.deepSeekBalanceConfiguration(): BalanceConfiguration {
    val connection = activeProfile?.takeIf(ProviderProfile::supportsOfficialBalance)
        ?: providerProfiles.firstOrNull(ProviderProfile::supportsOfficialBalance)
        ?: return BalanceConfiguration()
    return BalanceConfiguration(
        token = connection.apiKey.trim(),
        sourceId = connection.id,
        sourceName = connection.name,
    )
}

private fun ProviderProfile.supportsOfficialBalance(): Boolean {
    if (apiKey.isBlank()) return false
    val url = effectiveBaseUrl.trim().toHttpUrlOrNull() ?: return false
    // The credential must belong to the official origin before it can be reused for billing.
    return url.isHttps && url.host == "api.deepseek.com" && url.port == 443 &&
        url.username.isEmpty() && url.password.isEmpty()
}
