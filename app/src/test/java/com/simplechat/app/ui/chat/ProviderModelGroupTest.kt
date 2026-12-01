package com.simplechat.app.ui.chat

import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import org.junit.Assert.*
import org.junit.Test

class ProviderModelGroupTest {
    private fun profile(id: String) = ProviderProfile(
        id, "Connection $id", ProviderKind.CUSTOM.name, "https://$id.example/v1",
        "same-model", "secret-$id", modelIds = listOf("same-model"),
    )

    @Test fun `same model id on different connections remains independently selectable`() {
        val groups = listOf(profile("first"), profile("second")).map(::providerModelGroup)
        assertEquals(listOf("first", "second"), groups.map { it.profileId })
        assertEquals(listOf("Connection first", "Connection second"), groups.map { it.name })
        assertEquals(listOf("same-model", "same-model"), groups.map { it.models.single().id })
        assertNotEquals(groups[0], groups[1])
    }

    @Test fun `picker data does not carry credentials or connection addresses`() {
        val group = providerModelGroup(profile("first"))
        val fields = ProviderModelGroup::class.java.declaredFields.map { it.name }.toSet()
        assertFalse(fields.contains("apiKey"))
        assertFalse(fields.contains("baseUrl"))
        assertFalse(group.toString().contains("secret-first"))
        assertFalse(group.toString().contains("https://first.example"))
    }

    @Test fun `remote model list takes precedence over provider presets and preserves order`() {
        val group = providerModelGroup(profile("first").copy(
            providerId = ProviderKind.DEEPSEEK.name,
            modelId = "remote-b",
            modelIds = listOf("remote-b", "remote-a"),
        ))
        assertEquals(listOf("remote-b", "remote-a"), group.models.map { it.id })
    }

    @Test fun `manual thinking override unlocks only the named model`() {
        val base = profile("first").copy(modelIds = listOf("same-model", "other"))
        val group = providerModelGroup(base.copy(thinkingOverrides = mapOf("same-model" to true)))
        assertTrue(group.models.first { it.id == "same-model" }.supportsThinking)
        assertFalse(group.models.first { it.id == "other" }.supportsThinking)
    }

    @Test fun `manual override can also turn thinking off for a known model`() {
        val base = profile("first").copy(
            providerId = ProviderKind.DEEPSEEK.name, modelId = "deepseek-v4-pro",
            modelIds = listOf("deepseek-v4-pro"),
        )
        assertTrue(providerModelGroup(base).models.single().supportsThinking)
        val off = providerModelGroup(base.copy(thinkingOverrides = mapOf("deepseek-v4-pro" to false)))
        assertFalse(off.models.single().supportsThinking)
    }

    @Test fun `unknown remote model keeps conservative capabilities`() {
        val group = providerModelGroup(profile("first"))
        assertEquals(ModelInfo("same-model"), group.models.single())
        assertFalse(group.models.single().supportsThinking)
        assertFalse(group.models.single().supportsVision)
        assertEquals(ModelInfo.DEFAULT_CONTEXT_WINDOW, group.models.single().contextWindow)
    }
}
