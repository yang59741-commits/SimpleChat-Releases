package com.simplechat.app.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun ProviderProfile.hasOfficialDeepSeekKey(): Boolean {
    if (!hasActiveKey) return false
    val url = effectiveBaseUrl.trim().toHttpUrlOrNull() ?: return false
    // 预设名称可以保留在自定义网关上，复用密钥前必须检查实际地址。
    return url.isHttps && url.host == "api.deepseek.com" && url.port == 443 &&
        url.username.isEmpty() && url.password.isEmpty()
}

/** 只在一个官方连接内选择密钥，避免失败时切到另一个计费账号。 */
internal fun StoredSettings.deepSeekSearchKeys(): List<String> {
    val profile = activeProfile?.takeIf(ProviderProfile::hasOfficialDeepSeekKey)
        ?: providerProfiles.firstOrNull(ProviderProfile::hasOfficialDeepSeekKey)
        ?: if (providerProfiles.isEmpty()) ProviderProfiles.legacy(this).active.takeIf(ProviderProfile::hasOfficialDeepSeekKey) else null
    if (profile == null) return emptyList()
    return profile.activeKeys.map { it.key.trim() }.distinct()
}
