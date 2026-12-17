package com.simplechat.app.settings.assistant

import androidx.compose.runtime.Immutable
import com.simplechat.app.settings.catalog.SettingCatalogSearchHit
import com.simplechat.app.settings.catalog.SettingHealthItem
import com.simplechat.app.settings.catalog.SettingsChangeProposal
import com.simplechat.app.settings.catalog.SettingsNavigationAction
import com.simplechat.app.settings.catalog.SettingsUndoSnapshot

enum class SettingsAssistantRole {
    USER,
    ASSISTANT,
    SYSTEM_NOTE,
}

enum class ProposalCardStatus {
    PENDING,
    APPLYING,
    APPLIED,
    UNDONE,
    DISMISSED,
}

@Immutable
data class SettingsAssistantMessage(
    val id: String,
    val role: SettingsAssistantRole,
    val text: String,
    val streaming: Boolean = false,
    val statusHint: String? = null,
    val proposals: List<SettingsChangeProposal> = emptyList(),
    val navActions: List<SettingsNavigationAction> = emptyList(),
    val usedFallbackMode: Boolean = false,
    val errorMessage: String? = null,
)

@Immutable
data class SettingsAssistantUiState(
    val messages: List<SettingsAssistantMessage> = emptyList(),
    val streaming: Boolean = false,
    val hasApiKey: Boolean = false,
    val activeModelLabel: String = "",
    val activeConversationTitle: String? = null,
    val healthItems: List<SettingHealthItem> = emptyList(),
    val localSearchQuery: String = "",
    val localSearchHits: List<SettingCatalogSearchHit> = emptyList(),
    val proposalStatuses: Map<String, ProposalCardStatus> = emptyMap(),
    val proposalUndoSnapshots: Map<String, SettingsUndoSnapshot> = emptyMap(),
    val proposalFeedback: Map<String, String> = emptyMap(),
    val lastConnectivityUndo: SettingsUndoSnapshot? = null,
    val prefilledErrorBanner: String? = null,
)

/**
 * 聊天输入框中的设置助手触发解析器。
 *
 * 只拦截明确的斜杠指令（`/setting`、`/settings`、`/设置`、`/help`）或精准的 `help setting`
 * 前缀，避免误拦截日常自然语言聊天。
 */
object SettingsTriggerParser {

    enum class TriggerKind {
        SLASH_SETTING,
        HELP_SETTING,
    }

    @Immutable
    data class TriggerMatch(
        val kind: TriggerKind,
        val initialPrompt: String? = null,
    )

    private val slashBannerPrefixes = listOf(
        "/",
        "/s", "/se", "/set", "/sett", "/setti", "/settin", "/setting", "/settings",
        "/h", "/he", "/hel", "/help",
        "/设", "/设置", "/帮", "/帮助",
    )

    private val slashCommandRegex = Regex(
        pattern = "^/(?:settings?|help(?:\\s+settings?)?|设置|帮助)(?:\\s+(.*))?$",
        options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    private val helpSettingRegex = Regex(
        pattern = "^help\\s+settings?(?:\\s+(.*))?$",
        options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    /** 判断是否应在聊天输入框上方展示轻量斜杠提示浮层。 */
    fun shouldShowSlashBanner(input: String): Boolean {
        val trimmed = input.trimStart()
        if (trimmed.isEmpty() || '\n' in trimmed) return false
        val lower = trimmed.lowercase()
        if (lower.startsWith("/")) {
            val token = lower.substringBefore(' ')
            return token in slashBannerPrefixes || slashCommandRegex.matches(trimmed)
        }
        return lower == "help setting" || lower == "help settings" ||
            lower.startsWith("help setting ") || lower.startsWith("help settings ")
    }

    /** 发送时精准匹配：命中则返回触发结果并拦截，不落入普通聊天记录。 */
    fun matchSubmitTrigger(input: String): TriggerMatch? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        slashCommandRegex.matchEntire(trimmed)?.let { match ->
            val rest = match.groupValues.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
            return TriggerMatch(TriggerKind.SLASH_SETTING, initialPrompt = rest)
        }
        helpSettingRegex.matchEntire(trimmed)?.let { match ->
            val rest = match.groupValues.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
            return TriggerMatch(TriggerKind.HELP_SETTING, initialPrompt = rest)
        }
        return null
    }
}
