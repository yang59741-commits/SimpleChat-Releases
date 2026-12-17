package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class MonetwlCoverRoute(val profileId: String, val name: String, val baseUrl: String)

/** Only persisted inside the encrypted media settings, never in a zine or its backup. */
@Serializable
data class MonetwlCoverConfig(
    val apiKey: String,
    val model: String,
    val profileId: String,
    val baseUrl: String,
) {
    init {
        mediaRequire(isValidKey(apiKey), R.string.media_err_key_format)
    }

    internal fun isSupportedModel(): Boolean = isSupportedModel(model)

    override fun toString(): String = "MonetwlCoverConfig(model=$model)"

    // The image key is separate from the chat keys. Never send it to a replacement endpoint.
    internal fun matches(stored: StoredSettings): Boolean =
        routes(stored).any { it.profileId == profileId && it.baseUrl == baseUrl }

    companion object {
        const val DEFAULT_MODEL = "gpt-image-2.6-sunburst-official"

        internal fun routes(stored: StoredSettings): List<MonetwlCoverRoute> =
            stored.providerProfiles.mapNotNull { profile ->
                val url = profile.effectiveBaseUrl.trim().toHttpUrlOrNull() ?: return@mapNotNull null
                if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
                    url.query != null || url.fragment != null ||
                    url.host.equals("api.anthropic.com", ignoreCase = true)
                ) return@mapNotNull null
                val path = url.encodedPath.trimEnd('/')
                    .removeSuffix("/chat/completions")
                    .removeSuffix("/messages")
                    .removeSuffix("/models")
                    .trimEnd('/')
                    .ifEmpty { "/v1" }
                val normalized = url.newBuilder().encodedPath(path).build().toString().trimEnd('/')
                if (!ProviderProfile.isMaomaoProfile(profile.name, normalized)) return@mapNotNull null
                MonetwlCoverRoute(profile.id, profile.name, normalized)
            }.sortedBy { ProviderProfile.isMaomaoProfile("", it.baseUrl) }

        // These groups share the GPT Images request format. A key may only list a subset.
        private val supported = listOf(
            DEFAULT_MODEL,
            "gpt-image-2.6-flare-official",
            "gpt-image-2.6-sunburst-azure",
            "gpt-image-2.6-flare-azure",
            "gpt-image-2.5-sunburst-official",
            "gpt-image-2.5-flare-official",
            "gpt-image-2.5-sunburst-azure",
            "gpt-image-2.5-flare-azure",
            "gpt-image-2-official",
        )

        internal fun isValidKey(value: String) =
            value.startsWith("sk-") && value.length > 3 && value.all { it.code in 33..126 }

        internal fun isSupportedModel(model: String): Boolean = model in supported

        internal fun supportedModels(ids: List<String>): List<String> = supported.filter { it in ids }
    }
}
