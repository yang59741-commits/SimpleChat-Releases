package com.simplechat.app.data

import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Serializable
data class ProviderProfile(
    val id: String,
    val name: String,
    val providerId: String,
    val baseUrl: String,
    val modelId: String,
    val apiKey: String,
    val apiStyleId: String = "AUTO",
    val modelIds: List<String> = emptyList(),
    /**
     * 用户手动覆盖的「是否支持思考」，键为模型 id。
     *
     * 能力表只认识少数模型，其余（自定义端点、OpenCode Go 的非 DeepSeek 模型）默认不支持思考，
     * 滑块会被置灰；这里让用户按模型强制打开（或关闭）。没有记录 = 按能力表。
     */
    val thinkingOverrides: Map<String, Boolean> = emptyMap(),
    /**
     * 关闭思考时是否统一改发 `reasoning_effort = "low"`（且不发送 `thinking.type = "disabled"`）。
     *
     * 适用于猫猫站（Monetwl）等包含无「彻底关闭思考」模式模型的聚合端点。
     * null = 自动判断（猫猫站默认开启，其余服务商默认关闭）。
     */
    val offThinkingAsLow: Boolean? = null,
) {
    val kind: ProviderKind
        get() = runCatching { ProviderKind.valueOf(providerId) }.getOrDefault(ProviderKind.CUSTOM)
    val effectiveBaseUrl: String get() = baseUrl.ifBlank { kind.defaultBaseUrl }

    val effectiveOffThinkingAsLow: Boolean
        get() = offThinkingAsLow ?: isMaomaoProfile(name = name, baseUrl = effectiveBaseUrl)

    val offReasoningEffort: String?
        get() = if (effectiveOffThinkingAsLow) OFF_THINKING_LOW_EFFORT else null

    /** 把用户的手动覆盖叠加到能力表给出的 [model] 上。 */
    fun applyOverrides(model: ModelInfo): ModelInfo =
        thinkingOverrides[model.id]?.let { model.copy(supportsThinking = it) } ?: model

    companion object {
        const val OFF_THINKING_LOW_EFFORT = "low"

        internal fun isMaomaoProfile(name: String, baseUrl: String): Boolean {
            if (name.contains("猫猫") || name.contains("monetwl", ignoreCase = true)) return true
            val host = baseUrl.trim().toHttpUrlOrNull()?.host ?: return false
            return host.equals("monetwl.com", ignoreCase = true) ||
                host.endsWith(".monetwl.com", ignoreCase = true)
        }
    }
}

internal data class ProviderProfiles(
    val profiles: List<ProviderProfile>,
    val activeId: String,
) {
    val active: ProviderProfile get() = profiles.first { it.id == activeId }

    fun updateActive(transform: (ProviderProfile) -> ProviderProfile): ProviderProfiles =
        copy(profiles = profiles.map { if (it.id == activeId) transform(it) else it })

    fun select(id: String, modelId: String? = null): ProviderProfiles {
        require(profiles.any { it.id == id }) { "Unknown provider profile" }
        return copy(activeId = id).let { state ->
            if (modelId == null) state else state.updateActive { it.copy(modelId = modelId) }
        }
    }

    fun remove(id: String): ProviderProfiles {
        if (profiles.size <= 1) return this
        val remaining = profiles.filterNot { it.id == id }
        return copy(profiles = remaining, activeId = if (id == activeId) remaining.first().id else activeId)
    }

    companion object {
        fun legacy(settings: StoredSettings): ProviderProfiles = ProviderProfiles(
            profiles = listOf(ProviderProfile(
                id = "legacy", name = settings.providerId, providerId = settings.providerId,
                baseUrl = settings.baseUrl, modelId = settings.modelId, apiKey = settings.apiKey,
                apiStyleId = settings.apiStyleId,
            )),
            activeId = "legacy",
        )
    }
}

/** Only the API key field is encrypted; connection metadata survives a lost Keystore key. */
internal object ProviderProfilesCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(
        profiles: List<ProviderProfile>,
        previousEncryptedProfiles: List<ProviderProfile> = emptyList(),
        decrypt: (String) -> String = { it },
        replacedKeyIds: Set<String> = emptySet(),
        encrypt: (String) -> String?,
    ): String =
        json.encodeToString(profiles.map { profile ->
            val previous = previousEncryptedProfiles.firstOrNull { it.id == profile.id }
            val encryptedKey = when {
                previous != null && profile.id !in replacedKeyIds &&
                    profile.apiKey == (if (previous.apiKey.isEmpty()) "" else decrypt(previous.apiKey)) -> previous.apiKey
                profile.apiKey.isEmpty() -> ""
                else -> checkNotNull(encrypt(profile.apiKey)) { "Unable to encrypt provider API key" }
            }
            profile.copy(apiKey = encryptedKey)
        })

    fun encryptedProfiles(encoded: String): List<ProviderProfile> = json.decodeFromString(encoded)

    fun decode(
        encoded: String,
        decrypt: (String) -> String,
        requireKeys: Boolean = false,
    ): List<ProviderProfile> = json.decodeFromString<List<ProviderProfile>>(encoded).map { profile ->
        val key = if (profile.apiKey.isEmpty()) "" else decrypt(profile.apiKey)
        check(!requireKeys || profile.apiKey.isEmpty() || key.isNotEmpty()) {
            "Unable to decrypt provider API key; saved connections were not changed"
        }
        profile.copy(apiKey = key)
    }.also { profiles ->
        require(profiles.isNotEmpty() && profiles.map { it.id }.distinct().size == profiles.size) {
            "Invalid provider profiles"
        }
    }
}
