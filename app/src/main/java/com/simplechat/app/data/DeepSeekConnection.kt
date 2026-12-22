package com.simplechat.app.data

import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun ProviderProfile.hasOfficialDeepSeekKey(): Boolean {
    if (!hasActiveKey) return false
    val url = effectiveBaseUrl.trim().toHttpUrlOrNull() ?: return false
    // 预设名称可以保留在自定义网关上，复用密钥前必须检查实际地址。
    return url.isHttps && url.host == "api.deepseek.com" && url.port == 443 &&
        url.username.isEmpty() && url.password.isEmpty()
}

/** 只在一个官方连接内选择密钥，避免失败时切到另一个计费账号。 */
internal fun StoredSettings.officialDeepSeekProfile(): ProviderProfile? =
    activeProfile?.takeIf(ProviderProfile::hasOfficialDeepSeekKey)
        ?: providerProfiles.firstOrNull(ProviderProfile::hasOfficialDeepSeekKey)
        ?: if (providerProfiles.isEmpty()) ProviderProfiles.legacy(this).active.takeIf(ProviderProfile::hasOfficialDeepSeekKey) else null

internal fun StoredSettings.deepSeekSearchKeys(): List<String> {
    val profile = officialDeepSeekProfile() ?: return emptyList()
    return profile.activeKeys.map { it.key.trim() }.distinct()
}

/** 只使用用户指定的辅助连接。连接失效时不把任务内容发往其他服务商。 */
internal fun StoredSettings.auxiliaryConnection(): StoredSettings? {
    if (auxiliaryProfileId.isNotEmpty() || auxiliaryModelId.isNotEmpty()) {
        val profile = providerProfiles.firstOrNull { it.id == auxiliaryProfileId } ?: return null
        if (auxiliaryModelId.isBlank() || profile.effectiveBaseUrl.isBlank() ||
            (!profile.hasActiveKey && profile.kind != ProviderKind.OPENCODE_GO)
        ) return null
        return withConnection(profile, auxiliaryModelId)
    }
    val profile = officialDeepSeekProfile() ?: return null
    return withConnection(profile, ProviderKind.DEEPSEEK.defaultModel).copy(
        providerId = ProviderKind.DEEPSEEK.name,
        baseUrl = ProviderKind.DEEPSEEK.defaultBaseUrl,
        apiStyleId = ApiStyle.OPENAI.name,
    )
}

internal fun StoredSettings.auxiliaryModel(): ModelInfo {
    // 默认任务独立决定思考档位，不继承聊天模型的能力覆盖。
    if (auxiliaryProfileId.isEmpty()) return ModelCatalog.find(ProviderKind.DEEPSEEK, modelId)
    val profile = requireNotNull(activeProfile)
    return profile.applyOverrides(ModelCatalog.find(profile.kind, modelId))
}
