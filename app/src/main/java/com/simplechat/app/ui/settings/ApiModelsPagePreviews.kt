package com.simplechat.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.ModelVisibilityMode
import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode

private fun sampleModelsStored(): StoredSettings {
    val modelIds = listOf(
        "gpt-6.1-sol",
        "gpt-5.6-terra",
        "gpt-6-sol",
        "codex-auto-review",
        "gpt-6-astra",
        "gpt-6.2-sol",
        "gpt-5.4-mini",
        "gpt-5.4-nano",
    )
    val profile = ProviderProfile(
        id = "preview-maomao",
        name = "猫猫",
        providerId = ProviderKind.DEEPSEEK.name,
        baseUrl = "https://api.example.com",
        apiKey = "",
        modelId = "gpt-6.2-sol",
        modelIds = modelIds,
        modelVisibilityMode = ModelVisibilityMode.EXCLUDE_HIDDEN,
        hiddenModelIds = setOf(
            "gpt-6.1-sol",
            "gpt-5.6-terra",
            "gpt-6-sol",
            "codex-auto-review",
            "gpt-6-astra",
            "gpt-5.4-nano",
        ),
    )
    return StoredSettings(
        providerId = ProviderKind.DEEPSEEK.name,
        modelId = "gpt-6.2-sol",
        providerProfiles = listOf(profile),
        activeProfileId = profile.id,
    )
}

@Preview(name = "Model manager · day", locale = "zh", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewApiModelsPageDay() {
    SimpleChatTheme(themeMode = ThemeMode.LIGHT) {
        PreviewApiModelsHost()
    }
}

@Preview(name = "Model manager · night", locale = "zh", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewApiModelsPageNight() {
    SimpleChatTheme(themeMode = ThemeMode.DARK) {
        PreviewApiModelsHost()
    }
}

@Composable
private fun PreviewApiModelsHost() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .paper(),
    ) {
        SettingsTopBar(
            title = stringResource(R.string.api_models_title),
            onBack = {},
        )
        ApiModelsPage(
            stored = sampleModelsStored(),
            provider = ProviderKind.DEEPSEEK,
            fetching = false,
            fetchMessage = null,
            onFetchModels = {},
            onSetVisibilityMode = { _, _, _ -> },
            onToggleVisible = { _, _ -> },
            onBatchSetVisible = { _, _ -> },
            onTogglePinned = {},
            onAddCustomModel = {},
            onRemoveCustomModel = {},
            onSetModelThinking = { _, _ -> },
            onSetModelWindow = { _, _ -> },
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = Space.Screen),
        )
    }
}
