package com.simplechat.app.ui.chat

import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBlueprint
import com.simplechat.app.adventure.AdventureCatalog
import com.simplechat.app.data.Res
import com.simplechat.app.data.userMessage
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.requestPlainText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun generateAdventureBlueprint(
    chat: ChatSession,
    idea: String,
    onResult: (blueprint: AdventureBlueprint?, errorMessage: String?) -> Unit,
) {
    val cleanIdea = idea.trim()
    if (cleanIdea.isEmpty()) {
        onResult(null, Res.get(R.string.adventure_editor_idea_hint))
        return
    }
    chat.scope.launch {
        try {
            val config = chat.configuration
            config.initialSettingsReady.await()
            config.modelSelectionJob?.join()
            val connection = config.stored
            if (!connection.hasKey && config.providerKind != ProviderKind.OPENCODE_GO) {
                onResult(null, Res.get(R.string.error_no_api_key))
                return@launch
            }
            val raw = chat.chatApi.requestPlainText(
                stored = connection,
                model = config.settings.model,
                openCodeSessionId = chat.openCodeSessionId,
                systemPrompt = AdventureCatalog.aiGeneratorSystemPrompt(),
                userPrompt = "我的脑洞想法：$cleanIdea",
                maxTokens = 1600,
                temperature = 0.85,
            )
            val parsed = raw?.let(AdventureCatalog::parseAiGenerated)
            if (parsed == null) {
                onResult(null, Res.get(R.string.adventure_import_failed))
            } else {
                onResult(parsed, null)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            onResult(null, failure.userMessage())
        }
    }
}
