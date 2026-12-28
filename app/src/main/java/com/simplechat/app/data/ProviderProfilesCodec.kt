package com.simplechat.app.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Only API key fields are encrypted; connection metadata survives a lost Keystore key. */
internal object ProviderProfilesCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun encryptField(
        plain: String,
        previousCipher: String?,
        allowReuseEmpty: Boolean,
        decrypt: (String) -> String,
        encrypt: (String) -> String?,
    ): String {
        if (previousCipher != null) {
            if (plain.isEmpty()) {
                if (allowReuseEmpty && (previousCipher.isEmpty() || decrypt(previousCipher).isEmpty())) {
                    return previousCipher
                }
                return ""
            }
            if (previousCipher.isNotEmpty() && decrypt(previousCipher) == plain) {
                return previousCipher
            }
        }
        if (plain.isEmpty()) return ""
        return checkNotNull(encrypt(plain)) { "Unable to encrypt provider API key" }
    }

    fun encode(
        profiles: List<ProviderProfile>,
        previousEncryptedProfiles: List<ProviderProfile> = emptyList(),
        decrypt: (String) -> String = { it },
        replacedKeyIds: Set<String> = emptySet(),
        encrypt: (String) -> String?,
    ): String =
        json.encodeToString(profiles.map { profile ->
            val previous = previousEncryptedProfiles.firstOrNull { it.id == profile.id }
            val keysReplaced = profile.id in replacedKeyIds
            val encryptedApiKeys = if (profile.apiKeys.isEmpty()) {
                emptyList()
            } else {
                profile.apiKeys.map { entry ->
                    val prevEntryCipher = previous?.apiKeys?.firstOrNull { it.id == entry.id }?.key
                        ?: previous?.takeIf {
                            it.apiKeys.isEmpty() && entry.id == ProviderProfile.LEGACY_KEY_ID
                        }?.apiKey
                    val encryptedEntryKey = encryptField(
                        plain = entry.key,
                        previousCipher = prevEntryCipher,
                        allowReuseEmpty = !keysReplaced,
                        decrypt = decrypt,
                        encrypt = encrypt,
                    )
                    entry.copy(key = encryptedEntryKey)
                }
            }
            val firstActiveIdx = profile.apiKeys.indexOfFirst { it.enabled && it.key.isNotBlank() }
            val plainPrimary = when {
                profile.apiKeys.isEmpty() -> profile.apiKey
                firstActiveIdx >= 0 -> profile.apiKeys[firstActiveIdx].key
                else -> ""
            }
            val encryptedKey = when {
                plainPrimary.isNotEmpty() && previous != null && previous.apiKey.isNotEmpty() &&
                    decrypt(previous.apiKey) == plainPrimary -> previous.apiKey
                plainPrimary.isNotEmpty() && firstActiveIdx >= 0 &&
                    encryptedApiKeys[firstActiveIdx].key.isNotEmpty() -> encryptedApiKeys[firstActiveIdx].key
                else -> encryptField(
                    plain = plainPrimary,
                    previousCipher = previous?.apiKey,
                    allowReuseEmpty = !keysReplaced,
                    decrypt = decrypt,
                    encrypt = encrypt,
                )
            }
            profile.copy(apiKey = encryptedKey, apiKeys = encryptedApiKeys)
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
        val decodedKeys = if (profile.apiKeys.isEmpty()) {
            emptyList()
        } else {
            profile.apiKeys.map { entry ->
                val entryKey = if (entry.key.isEmpty()) "" else decrypt(entry.key)
                check(!requireKeys || entry.key.isEmpty() || entryKey.isNotEmpty()) {
                    "Unable to decrypt provider API key; saved connections were not changed"
                }
                entry.copy(key = entryKey)
            }
        }
        profile.copy(apiKey = key, apiKeys = decodedKeys)
    }.also { profiles ->
        require(profiles.isNotEmpty() && profiles.map { it.id }.distinct().size == profiles.size) {
            "Invalid provider profiles"
        }
    }
}
