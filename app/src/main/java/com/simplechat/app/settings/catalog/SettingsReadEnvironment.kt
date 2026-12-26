package com.simplechat.app.settings.catalog

import com.simplechat.app.data.ConversationModelLock
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.withConnection
import com.simplechat.app.mcp.McpServerConfig
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.offline.OfflineAsrModelState
import com.simplechat.app.media.offline.OfflineAsrPrefs
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardSettings
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.notes.StickyNoteState
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.NetworkPreferences
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.settings.catalog.SettingsCatalogRegistry.Keys
import com.simplechat.app.ui.chat.Preset
import com.simplechat.app.zine.ZineState

internal data class SettingsReadEnvironment(
    val ctx: SettingsAssistantContext,
    val stored: StoredSettings,
    val media: MediaConfig,
    val network: NetworkPreferences,
    val memory: MemoryState,
    val mcp: List<McpServerConfig>,
    val medication: MedicationState,
    val reward: RewardSettings,
    val zine: ZineState,
    val offlinePrefs: OfflineAsrPrefs,
    val offlineState: OfflineAsrModelState,
    val imageStudioWatermark: Boolean,
    val balanceAutoRefresh: Boolean,
    val notificationsAllowed: Boolean,
    val convModelLock: ConversationModelLock?,
    val convContextCap: Int?,
    val convCompactionMode: String?,
    val conversationTitle: String?,
    val conversationSystemPrompt: String?,
    val enabledPresetIds: List<String>,
    val allPresets: List<Preset>,
    val stickyNotes: StickyNoteState = StickyNoteState(),
) {
    private val lockedProfile = convModelLock?.let { lock -> stored.providerProfiles.firstOrNull { it.id == lock.profileId } }
    val effectiveProfile = lockedProfile ?: stored.activeProfile
    private val effectiveModelId = if (lockedProfile != null) requireNotNull(convModelLock).modelId else stored.modelId
    val effectiveModel: ModelInfo = run {
        val kind = effectiveProfile?.kind ?: runCatching { ProviderKind.valueOf(stored.providerId) }.getOrDefault(ProviderKind.DEEPSEEK)
        val model = ModelCatalog.find(kind, effectiveModelId)
        effectiveProfile?.applyOverrides(model) ?: model
    }

    fun profileTarget(key: String, scope: SettingScope, value: String): SettingProfileTarget? = when (key) {
        Keys.API_MODEL -> if (scope == SettingScope.GLOBAL) SettingProfileTarget(value.substringBefore("::", stored.activeProfileId)) else null
        Keys.API_CONVERSATION_MODEL_LOCK ->
            if (value.toBoolean()) SettingProfileTarget(stored.activeProfileId, stored.modelId) else null
        Keys.API_STYLE, Keys.API_OFF_THINKING_AS_LOW, Keys.API_SHOW_IN_MODEL_PICKER, Keys.API_KEY_STRATEGY ->
            SettingProfileTarget(stored.activeProfileId)
        Keys.API_MODEL_THINKING_OVERRIDE, Keys.API_MODEL_CONTEXT_WINDOW_OVERRIDE, Keys.API_MODEL_MAX_OUTPUT_OVERRIDE ->
            SettingProfileTarget(effectiveProfile?.id ?: stored.activeProfileId, effectiveModelId)
        else -> null
    }

    fun forTarget(target: SettingProfileTarget): SettingsReadEnvironment {
        val profile = stored.providerProfiles.firstOrNull { it.id == target.profileId } ?: error("目标连接已移除")
        return copy(stored = stored.withConnection(profile, target.modelId ?: profile.modelId), convModelLock = null)
    }

    // 提案中的下一项应看到前面已选定的连接和模型，才能正确判断原值及是否需要修改。
    fun afterRoutingChange(key: String, scope: SettingScope, value: String): SettingsReadEnvironment = when (key) {
        Keys.API_ACTIVE_PROFILE -> {
            val profile = stored.providerProfiles.first { it.id == value }
            copy(stored = stored.withConnection(profile, profile.modelId))
        }
        Keys.API_MODEL -> {
            val profile = stored.providerProfiles.first { it.id == value.substringBefore("::") }
            val model = value.substringAfter("::")
            if (scope == SettingScope.CONVERSATION) copy(convModelLock = ConversationModelLock(profile.id, model))
            else copy(stored = stored.withConnection(profile, model))
        }
        Keys.API_CONVERSATION_MODEL_LOCK -> copy(
            convModelLock = if (value.toBoolean()) ConversationModelLock(stored.activeProfileId, stored.modelId) else null,
        )
        else -> this
    }
}
