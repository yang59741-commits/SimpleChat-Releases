package com.simplechat.app.settings.catalog

import android.content.Context
import com.simplechat.app.App
import com.simplechat.app.balance.BalanceController
import com.simplechat.app.balance.DeepSeekCurrencyMode
import com.simplechat.app.data.AppLanguage
import com.simplechat.app.data.BranchLabelStore
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.data.GatewayKeyStrategy
import com.simplechat.app.data.SettingsStore
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.embedding.SemanticIndexer
import com.simplechat.app.mcp.McpStore
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.SpeechToneMode
import com.simplechat.app.media.offline.OfflineAsrModelManager
import com.simplechat.app.medication.MedicationGate
import com.simplechat.app.medication.MedicationReminder
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.medication.RewardPrefetch
import com.simplechat.app.medication.RewardStore
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.notes.StickyNoteStore
import com.simplechat.app.net.NetworkPreferences
import com.simplechat.app.net.WebSearchProvider
import com.simplechat.app.settings.catalog.SettingsCatalogRegistry.Keys
import com.simplechat.app.ui.theme.AccentColor
import com.simplechat.app.ui.theme.ThemeMode
import com.simplechat.app.zine.ZineScheduler
import com.simplechat.app.zine.ZineSeasonAnimal
import com.simplechat.app.zine.ZineStampMode
import com.simplechat.app.zine.ZineStampTone
import com.simplechat.app.zine.ZineStore
import java.time.LocalTime
import java.util.Locale

internal class SettingsCatalogWriter(
    private val appContext: Context,
    private val settingsStore: SettingsStore,
    private val memoryStore: MemoryStore,
    private val mcpStore: McpStore,
    private val branchLabelStore: BranchLabelStore,
    private val medicationStore: MedicationStore,
    private val rewardStore: RewardStore,
    private val zineStore: ZineStore,
    private val chatRepository: ChatRepository,
    private val balanceController: BalanceController,
    private val semanticIndexer: SemanticIndexer,
    private val offlineAsrModelManager: OfflineAsrModelManager,
    private val stickyNoteStore: StickyNoteStore? = null,
    private val updateMediaConfig: suspend ((MediaConfig) -> MediaConfig) -> MediaConfig,
    private val updateNetworkPrefs: suspend ((NetworkPreferences) -> NetworkPreferences) -> Unit,
) {
    suspend fun applySingleWrite(
        key: String,
        rawValue: String,
        scope: SettingScope,
        conversationId: String?,
        stored: StoredSettings,
        target: SettingProfileTarget?,
    ) {
        val activeProfileId = stored.activeProfileId
        val convId = conversationId?.takeIf { it.isNotBlank() }

        when (key) {
            Keys.API_ACTIVE_PROFILE -> settingsStore.selectProfile(rawValue)

            Keys.API_MODEL -> {
                if (scope == SettingScope.CONVERSATION) {
                    requireNotNull(convId) { "缺少当前会话 ID" }
                    if (rawValue == "UNLOCKED") {
                        branchLabelStore.clearConversationModelLock(convId)
                    } else {
                        val pid = rawValue.substringBefore("::", activeProfileId)
                        val mid = rawValue.substringAfter("::", rawValue)
                        require(stored.providerProfiles.any { it.id == pid }) { "目标连接已移除" }
                        branchLabelStore.setConversationModelLock(convId, pid, mid)
                    }
                } else {
                    val pid = rawValue.substringBefore("::", activeProfileId)
                    val mid = rawValue.substringAfter("::", rawValue)
                    settingsStore.selectProfile(pid, mid)
                }
            }

            Keys.API_CONVERSATION_MODEL_LOCK -> {
                requireNotNull(convId) { "缺少当前会话 ID" }
                if (rawValue.startsWith("true::")) {
                    val parts = rawValue.split("::", limit = 3)
                    val pid = parts.getOrNull(1).orEmpty().ifBlank { activeProfileId }
                    val mid = parts.getOrNull(2).orEmpty().ifBlank { stored.modelId }
                    require(stored.providerProfiles.any { it.id == pid }) { "原连接已移除" }
                    branchLabelStore.setConversationModelLock(convId, pid, mid)
                } else if (SettingsCatalogLogic.parseBoolean(rawValue) == true) {
                    requireNotNull(target)
                    branchLabelStore.setConversationModelLock(convId, target.profileId, requireNotNull(target.modelId))
                } else {
                    branchLabelStore.clearConversationModelLock(convId)
                }
            }

            Keys.API_STYLE -> settingsStore.setApiStyle(rawValue, requireNotNull(target).profileId)
            Keys.API_OFF_THINKING_AS_LOW -> settingsStore.setProfileOffThinkingAsLow(requireNotNull(target).profileId, rawValue.toBooleanStrictOrNull())
            Keys.API_MODEL_THINKING_OVERRIDE -> {
                val enabled = when (rawValue.uppercase(Locale.ROOT)) {
                    "ON" -> true
                    "OFF" -> false
                    else -> null
                }
                requireNotNull(target)
                settingsStore.setModelThinking(target.profileId, requireNotNull(target.modelId), enabled)
            }
            Keys.API_MODEL_CONTEXT_WINDOW_OVERRIDE -> {
                val window = rawValue.toIntOrNull()?.takeIf { it > 0 }
                requireNotNull(target)
                settingsStore.setModelContextWindow(target.profileId, requireNotNull(target.modelId), window)
            }
            Keys.API_MODEL_MAX_OUTPUT_OVERRIDE -> {
                val maxOut = rawValue.toIntOrNull()?.takeIf { it > 0 }
                requireNotNull(target)
                settingsStore.setModelMaxOutput(target.profileId, requireNotNull(target.modelId), maxOut)
            }
            Keys.API_SHOW_IN_MODEL_PICKER -> settingsStore.setProfileShowInPicker(requireNotNull(target).profileId, rawValue.toBoolean())
            Keys.API_KEY_STRATEGY -> settingsStore.setProfileKeyStrategy(requireNotNull(target).profileId, GatewayKeyStrategy.valueOf(rawValue))

            Keys.CHAT_REASONING_LEVEL -> settingsStore.setReasoningLevel(rawValue)
            Keys.CHAT_TEMPERATURE -> settingsStore.setTemperature(rawValue.toFloat())
            Keys.CHAT_TOP_P -> settingsStore.setTopP(rawValue.toFloat())
            Keys.CHAT_MAX_TOKENS -> settingsStore.setMaxTokens(rawValue.toInt())
            Keys.CHAT_WEB_SEARCH -> settingsStore.setWebSearch(rawValue.toBoolean())
            Keys.CHAT_LOCATION_REGION -> settingsStore.setLocationRegion(rawValue)
            Keys.CHAT_AUTO_COLLAPSE_THINKING -> settingsStore.setAutoCollapseThinking(rawValue.toBoolean())
            Keys.CHAT_CONTEXT_CAP -> {
                if (scope == SettingScope.CONVERSATION) {
                    requireNotNull(convId) { "缺少当前会话 ID" }
                    val cap = if (rawValue == "FOLLOW") null else rawValue.toInt()
                    branchLabelStore.setConversationContextCap(convId, cap)
                } else {
                    settingsStore.setContextCap(rawValue.toInt())
                }
            }
            Keys.CHAT_AUTO_COMPACT -> settingsStore.setAutoCompact(rawValue.toBoolean())
            Keys.CHAT_COMPACT_MODEL -> {
                if (rawValue == "FOLLOW" || rawValue.isBlank()) {
                    settingsStore.setCompactModel("", "")
                } else {
                    val pid = rawValue.substringBefore("::")
                    val mid = rawValue.substringAfter("::")
                    settingsStore.setCompactModel(pid, mid)
                }
            }
            Keys.CHAT_COMPACTION_MODE -> {
                if (scope == SettingScope.CONVERSATION) {
                    requireNotNull(convId) { "缺少当前会话 ID" }
                    val mode = if (rawValue == "FOLLOW") null else rawValue
                    branchLabelStore.setConversationCompactionMode(convId, mode)
                } else {
                    settingsStore.setCompactionMode(rawValue)
                }
            }
            Keys.CHAT_CONVERSATION_SUMMARIES -> settingsStore.setConversationSummaries(rawValue.toBoolean())
            Keys.CHAT_RECENT_DIRECTORY -> settingsStore.setRecentDirectory(rawValue.toBoolean())
            Keys.CHAT_CONVERSATION_TITLE -> {
                requireNotNull(convId) { "缺少当前会话 ID" }
                chatRepository.renameConversation(convId, rawValue)
            }

            Keys.PROMPT_GLOBAL_SYSTEM -> settingsStore.setGlobalSystemPrompt(rawValue)
            Keys.PROMPT_IMMERSIVE_ROLEPLAY -> settingsStore.setImmersiveRoleplay(rawValue.toBoolean())
            Keys.PROMPT_DEFAULT_PREFERENCES -> settingsStore.setDefaultPreferences(rawValue)
            Keys.PROMPT_CONVERSATION_SYSTEM -> {
                requireNotNull(convId) { "缺少当前会话 ID" }
                val presetIds = chatRepository.getEnabledPresetIds(convId)
                chatRepository.setConversationSettings(convId, rawValue, presetIds)
            }
            Keys.PROMPT_CONVERSATION_PRESETS -> {
                requireNotNull(convId) { "缺少当前会话 ID" }
                val prompt = chatRepository.findConversation(convId)?.systemPrompt.orEmpty()
                val ids = rawValue.split(',').map(String::trim).filter(String::isNotEmpty)
                chatRepository.setConversationSettings(convId, prompt, ids)
            }

            Keys.MEDIA_SEARCH_PROVIDER -> updateMediaConfig { it.withSearchProvider(WebSearchProvider.valueOf(rawValue)) }
            Keys.MEDIA_IMAGE_MODEL -> updateMediaConfig { it.copy(imageModel = rawValue) }
            Keys.MEDIA_IMAGE_ACTIVE_KEY_SLOT -> updateMediaConfig { it.copy(imageActiveKeySlot = rawValue.toInt()) }
            Keys.MEDIA_IMAGE_STUDIO_WATERMARK ->
                SettingsCatalogExecutor.writeStudioWatermark(appContext, rawValue.toBoolean())
            Keys.MEDIA_ASR_MODEL -> updateMediaConfig { it.copy(asrModel = rawValue) }
            Keys.MEDIA_VISION_MODEL -> updateMediaConfig { it.copy(visionModel = rawValue) }
            Keys.MEDIA_TTS_MODEL -> updateMediaConfig { it.copy(ttsModel = rawValue) }
            Keys.MEDIA_TTS_SPEAKER_ID -> updateMediaConfig { it.copy(speakerId = rawValue) }
            Keys.MEDIA_TTS_SPEECH_RATE -> updateMediaConfig { it.copy(speechRate = rawValue.toInt()) }
            Keys.MEDIA_TTS_LOUDNESS_RATE -> updateMediaConfig { it.copy(ttsLoudnessRate = rawValue.toInt()) }
            Keys.MEDIA_TTS_TONE_MODE -> updateMediaConfig { it.copy(ttsToneMode = SpeechToneMode.valueOf(rawValue)) }
            Keys.MEDIA_TTS_FILTER_STAGE_DIRECTIONS -> updateMediaConfig { it.copy(ttsFilterStageDirections = rawValue.toBoolean()) }
            Keys.MEDIA_TTS_SILENT_CONDENSE -> updateMediaConfig { it.copy(ttsSilentCondense = rawValue.toBoolean()) }
            Keys.VOICE_SYSTEM_TTS_RESET -> {
                if (rawValue.startsWith("VOICE::")) {
                    val parts = rawValue.split("::", limit = 3)
                    settingsStore.setTtsVoice(parts.getOrNull(1).orEmpty(), parts.getOrNull(2).orEmpty())
                } else {
                    settingsStore.setTtsVoice("", "")
                }
            }
            Keys.VOICE_OFFLINE_ASR_ENABLED -> offlineAsrModelManager.setEnabled(rawValue.toBoolean())
            Keys.VOICE_OFFLINE_ASR_HOLD -> offlineAsrModelManager.setHoldToSpeak(rawValue.toBoolean())
            Keys.VOICE_OFFLINE_ASR_EMOTION_HINT -> offlineAsrModelManager.setIncludeEmotionHint(rawValue.toBoolean())

            Keys.NETWORK_ROUTE_SEARCH -> updateNetworkPrefs { it.copy(search = rawValue) }
            Keys.NETWORK_ROUTE_CHAT -> updateNetworkPrefs { it.copy(chat = rawValue) }
            Keys.NETWORK_ROUTE_VISION -> updateNetworkPrefs { it.copy(vision = rawValue) }
            Keys.NETWORK_ROUTE_EMBEDDING -> updateNetworkPrefs { it.copy(embedding = rawValue) }
            Keys.NETWORK_ROUTE_IMAGE -> updateNetworkPrefs { it.copy(image = rawValue) }
            Keys.NETWORK_ROUTE_ASR -> updateNetworkPrefs { it.copy(asr = rawValue) }
            Keys.NETWORK_ROUTE_TTS -> updateNetworkPrefs { it.copy(tts = rawValue) }

            Keys.MCP_SERVER_ENABLED -> {
                val serverId = rawValue.substringBefore('=').trim()
                val enabled = rawValue.substringAfter('=').trim().toBoolean()
                mcpStore.setEnabled(serverId, enabled)
            }

            Keys.MEMORY_AUTO_EXTRACT_SUGGESTIONS -> memoryStore.setAutoExtractSuggestions(rawValue.toBoolean())
            Keys.MEMORY_ENABLED -> memoryStore.setEnabled(rawValue.toBoolean())
            Keys.MEMORY_WRITE_MODE -> memoryStore.setWriteMode(rawValue)
            Keys.MEMORY_REMINDERS_ENABLED -> memoryStore.setRemindersEnabled(rawValue.toBoolean())
            Keys.STICKY_NOTES_REMINDERS_ENABLED -> stickyNoteStore?.setRemindersEnabled(rawValue.toBoolean())
            Keys.MEMORY_BACKGROUND_REMINDER_CLOUD -> memoryStore.setBackgroundReminderCloud(rawValue.toBoolean())
            Keys.MEMORY_CONVERSATION_PAUSED -> {
                requireNotNull(convId) { "缺少当前会话 ID" }
                memoryStore.setConversationPaused(convId, rawValue.toBoolean())
            }
            Keys.EMBEDDING_ENABLED -> {
                val updated = updateMediaConfig { it.copy(embeddingEnabled = rawValue.toBoolean()) }
                if (updated.hasEmbedding) semanticIndexer.request()
            }
            Keys.EMBEDDING_MODEL -> {
                val updated = updateMediaConfig { it.copy(embeddingModel = rawValue) }
                if (updated.hasEmbedding) semanticIndexer.request()
            }
            Keys.EMBEDDING_DIMENSIONS -> {
                val updated = updateMediaConfig { it.copy(embeddingDimensions = rawValue.toInt()) }
                if (updated.hasEmbedding) semanticIndexer.request()
            }

            Keys.APPEARANCE_THEME_MODE -> settingsStore.setThemeMode(ThemeMode.valueOf(rawValue).name)
            Keys.APPEARANCE_ACCENT_COLOR -> settingsStore.setAccentColor(AccentColor.fromId(rawValue).name)
            Keys.APPEARANCE_LANGUAGE -> settingsStore.setLanguage(AppLanguage.fromId(rawValue).name)
            Keys.APPEARANCE_COLD_START_ANIMATION -> settingsStore.setColdStartAnimation(rawValue.toBoolean())
            Keys.APPEARANCE_FOLLOW_SYSTEM_FONT -> settingsStore.setFollowSystemFont(rawValue.toBoolean())
            Keys.APPEARANCE_FONT_SCALE -> settingsStore.setFontScale(rawValue.toFloat())
            Keys.APPEARANCE_ASSISTANT_NAME -> settingsStore.setAssistantName(rawValue)
            Keys.APPEARANCE_ASSISTANT_STICKERS_ENABLED -> settingsStore.setAssistantStickersEnabled(rawValue.toBoolean())

            Keys.MEDICATION_ENABLED -> {
                val enabled = rawValue.toBoolean()
                if (appContext is App) {
                    MedicationReminder.setEnabled(appContext, enabled)
                } else {
                    medicationStore.setEnabled(enabled)
                }
            }
            Keys.MEDICATION_REMINDER_TIME -> {
                val time = LocalTime.parse(rawValue)
                if (appContext is App) {
                    MedicationReminder.setReminderTime(appContext, time)
                } else {
                    medicationStore.setReminderTime(time)
                }
            }
            Keys.MEDICATION_GATE -> medicationStore.setGate(MedicationGate.valueOf(rawValue))
            Keys.MEDICATION_GRACE_HOURS -> {
                val hours = rawValue.toInt()
                if (appContext is App) {
                    MedicationReminder.setGraceHours(appContext, hours)
                } else {
                    medicationStore.setGraceHours(hours)
                }
            }
            Keys.REWARD_ENABLED -> {
                rewardStore.setEnabled(rawValue.toBoolean())
                if (appContext is App) RewardPrefetch.sync(appContext)
            }
            Keys.REWARD_CHARACTER_NOTE -> rewardStore.setCharacterNote(rawValue)
            Keys.REWARD_WATERMARK -> rewardStore.setWatermark(rawValue.toBoolean())

            Keys.ZINE_AUTO_BIND -> {
                zineStore.updateSettings { it.copy(autoBind = rawValue.toBoolean()) }
                syncZineSchedulerSafely()
            }
            Keys.ZINE_WAIT_FOR_MEDICATION -> {
                zineStore.updateSettings { it.copy(waitForMedication = rawValue.toBoolean()) }
                syncZineSchedulerSafely()
            }
            Keys.ZINE_DELIVERY_TIME -> {
                zineStore.updateSettings { it.copy(deliveryTime = rawValue) }
                syncZineSchedulerSafely()
            }
            Keys.ZINE_ALLOW_BACKGROUND_CLOUD -> {
                zineStore.updateSettings { it.copy(allowBackgroundCloud = rawValue.toBoolean()) }
                syncZineSchedulerSafely()
            }
            Keys.ZINE_AUTO_COVER -> zineStore.updateSettings { it.copy(autoCover = rawValue.toBoolean()) }
            Keys.ZINE_PRIVACY_DEFAULT -> zineStore.updateSettings { it.copy(privacyDefault = rawValue.toBoolean()) }
            Keys.ZINE_STAMP_MODE -> zineStore.updateSettings { it.copy(stampMode = ZineStampMode.valueOf(rawValue)) }
            Keys.ZINE_STAMP_TONE -> zineStore.updateSettings { it.copy(stampTone = ZineStampTone.valueOf(rawValue)) }
            Keys.ZINE_SEASON_OVERRIDE -> {
                val animal = if (rawValue == "AUTO") null else ZineSeasonAnimal.fromId(rawValue)
                zineStore.updateSettings { it.copy(seasonOverride = animal) }
            }
            Keys.ZINE_MODEL_ID -> {
                val model = if (rawValue == "AUTO") "" else rawValue
                zineStore.updateSettings { it.copy(modelId = model) }
            }

            Keys.BALANCE_DEEPSEEK_CURRENCY -> settingsStore.setDeepSeekCurrency(DeepSeekCurrencyMode.fromId(rawValue).name)
            Keys.BALANCE_AUTO_REFRESH -> balanceController.setAutoRefresh(rawValue.toBoolean())
            Keys.SYSTEM_LIVE_UPDATES -> settingsStore.setLiveUpdatesEnabled(rawValue.toBoolean())
            Keys.SYSTEM_BACKGROUND_VOICE_CALL -> settingsStore.setBackgroundVoiceCallEnabled(rawValue.toBoolean())

            else -> error("不支持写入设置项：$key")
        }
    }

    private fun syncZineSchedulerSafely() {
        if (appContext is App) {
            runCatching { ZineScheduler.sync(appContext) }
        }
    }
}
