package com.simplechat.app.ui.chat

import androidx.compose.runtime.Immutable
import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ModelInfo

/** Model picker data deliberately excludes connection credentials. */
@Immutable
data class ProviderModelGroup(
    val profileId: String,
    val name: String,
    val models: List<ModelInfo>,
)

internal fun providerModelGroup(profile: ProviderProfile): ProviderModelGroup = ProviderModelGroup(
    profileId = profile.id,
    name = profile.name,
    models = ModelCatalog.merge(profile.kind, profile.modelIds).let { models ->
        if (profile.modelId.isBlank() || models.any { it.id == profile.modelId }) models
        else models + ModelCatalog.find(profile.kind, profile.modelId)
    }.map(profile::applyOverrides),
)
