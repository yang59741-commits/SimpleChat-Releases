package com.simplechat.app.zine

import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.auxiliaryConnection
import org.junit.Assert.assertEquals
import org.junit.Test

class ZineEditorialModelTest {
    @Test fun officialConnectionAcceptsOnlyAvailableEditorialOverrides() {
        val connection = requireNotNull(StoredSettings(apiKey = "test").auxiliaryConnection())
        assertEquals("deepseek-flash", ZineGenerator.resolveZineModel(connection, "").id)
        assertEquals("deepseek-v4-pro", ZineGenerator.resolveZineModel(connection, "deepseek-v4-pro").id)
        assertEquals("deepseek-flash", ZineGenerator.resolveZineModel(connection, "old-provider-model").id)
    }

    @Test fun explicitConnectionUsesItsSelectedModelAndItsOwnCatalog() {
        val profile = ProviderProfile(
            "other", "Other", "CUSTOM", "https://example.test/v1", "editor", "test",
            modelIds = listOf("editor", "alternate"),
        )
        val settings = StoredSettings(
            auxiliaryProfileId = profile.id,
            auxiliaryModelId = profile.modelId,
            providerId = profile.providerId,
            baseUrl = profile.baseUrl,
            modelId = profile.modelId,
            activeProfileId = profile.id,
            providerProfiles = listOf(profile),
        )
        val connection = requireNotNull(settings.auxiliaryConnection())
        assertEquals("editor", ZineGenerator.resolveZineModel(connection, "").id)
        assertEquals("alternate", ZineGenerator.resolveZineModel(connection, "alternate").id)
        assertEquals("editor", ZineGenerator.resolveZineModel(connection, "old-provider-model").id)
    }
}
