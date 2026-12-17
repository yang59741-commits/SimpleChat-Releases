package com.simplechat.app.ui.chat

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import com.simplechat.app.R
import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.media.ChatImageRoute
import com.simplechat.app.media.chatImageRoute
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind

@StringRes
internal fun ModelInfo.imageTagRes(provider: ProviderKind): Int? = when (chatImageRoute(provider, this)) {
    ChatImageRoute.GATEWAY -> R.string.model_tag_direct_images
    ChatImageRoute.NATIVE -> R.string.model_tag_vision
    ChatImageRoute.DESCRIBE -> null
}

/** Model picker data deliberately excludes connection credentials. */
@Immutable
data class ProviderModelGroup(
    val profileId: String,
    val kind: ProviderKind,
    val name: String,
    val models: List<ModelInfo>,
    val pinnedIds: Set<String> = emptySet(),
)

internal fun providerModelGroup(
    profile: ProviderProfile,
    alwaysIncludeModelId: String? = profile.modelId,
): ProviderModelGroup {
    val requiredId = alwaysIncludeModelId?.trim()?.takeIf { it.isNotEmpty() }
    val base = profile.pickerModels(alwaysIncludeId = requiredId)
    val models = if (requiredId == null || base.any { it.id == requiredId }) {
        base
    } else {
        base + profile.applyOverrides(ModelCatalog.find(profile.kind, requiredId))
    }
    return ProviderModelGroup(
        profileId = profile.id,
        kind = profile.kind,
        name = profile.name,
        models = models,
        pinnedIds = profile.pinnedModelIds.toSet(),
    )
}

internal fun pickerModelGroups(
    profiles: List<ProviderProfile>,
    activeProfileId: String,
    lockedProfileId: String? = null,
    lockedModelId: String? = null,
): List<ProviderModelGroup> = profiles
    .filter { it.showInModelPicker || it.id == activeProfileId || it.id == lockedProfileId }
    .map { profile ->
        val alwaysInclude = when (profile.id) {
            lockedProfileId -> lockedModelId?.takeIf { it.isNotBlank() } ?: profile.modelId
            activeProfileId -> profile.modelId
            else -> null
        }
        providerModelGroup(profile, alwaysIncludeModelId = alwaysInclude)
    }
