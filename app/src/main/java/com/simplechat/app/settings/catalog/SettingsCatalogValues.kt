package com.simplechat.app.settings.catalog

import android.content.Context
import com.simplechat.app.BuildConfig
import com.simplechat.app.balance.BalanceController
import com.simplechat.app.data.BranchLabelStore
import com.simplechat.app.data.GatewayKeyStrategy
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.auxiliaryConnection
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.embedding.SemanticIndexer
import com.simplechat.app.mcp.McpServerConfig
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.hasSpeechOutput
import com.simplechat.app.media.offline.OfflineAsrModelState
import com.simplechat.app.media.offline.OfflineAsrPrefs
import com.simplechat.app.medication.MedicationNudge
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardSettings
import com.simplechat.app.memory.MemoryRules
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.notes.StickyNoteState
import com.simplechat.app.net.GatewayKeyPool
import com.simplechat.app.net.NetworkPreferences
import com.simplechat.app.settings.catalog.SettingsCatalogRegistry.Keys
import com.simplechat.app.ui.chat.ReasoningLevel
import com.simplechat.app.zine.ZineState
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

internal fun SettingsAssistantContext.immersiveRoleplayEnabled(read: (String) -> Boolean): Boolean =
    activeConversationId?.takeIf { it.isNotBlank() }?.let(read) ?: false

internal class SettingsCatalogValues(
    private val appContext: Context,
    private val branchLabelStore: BranchLabelStore,
    private val gatewayKeyPool: GatewayKeyPool,
    private val balanceController: BalanceController,
    private val semanticIndexer: SemanticIndexer,
) {
    fun readRawAndDisplayForScope(
        desc: SettingDescriptor,
        scope: SettingScope,
        referenceNewValue: String,
        env: SettingsReadEnvironment,
    ): Pair<String, String> {
        val stored = env.stored
        val activeProfile = stored.activeProfile
        return when (desc.key) {
            Keys.API_ACTIVE_PROFILE -> stored.activeProfileId to
                "${activeProfile?.name ?: stored.providerId} (${activeProfile?.let { SettingsCatalogLogic.safeProviderName(it.kind) } ?: stored.providerId})"

            Keys.API_MODEL -> {
                if (scope == SettingScope.CONVERSATION) {
                    val lock = env.convModelLock
                    if (lock == null) {
                        "UNLOCKED" to "跟随全局（${stored.modelId}）"
                    } else {
                        val pName = stored.providerProfiles.firstOrNull { it.id == lock.profileId }?.name ?: lock.profileId
                        "${lock.profileId}::${lock.modelId}" to "$pName · ${lock.modelId}"
                    }
                } else {
                    val pName = activeProfile?.name ?: stored.providerId
                    "${stored.activeProfileId}::${stored.modelId}" to "$pName · ${stored.modelId}"
                }
            }

            Keys.API_CONVERSATION_MODEL_LOCK -> {
                val lock = env.convModelLock
                if (lock != null) {
                    "true::${lock.profileId}::${lock.modelId}" to "已锁定（${lock.modelId}）"
                } else {
                    "false" to "已关闭（跟随全局）"
                }
            }

            Keys.API_STYLE -> stored.apiStyleId to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, stored.apiStyleId)
            Keys.API_OFF_THINKING_AS_LOW -> stored.offThinkingAsLow.toString() to SettingsCatalogLogic.formatBool(stored.offThinkingAsLow)
            Keys.API_MODEL_THINKING_OVERRIDE -> {
                val override = env.effectiveProfile?.thinkingOverrides?.get(env.effectiveModel.id)
                val raw = when (override) {
                    true -> "ON"
                    false -> "OFF"
                    null -> "AUTO"
                }
                raw to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, raw)
            }
            Keys.API_MODEL_CONTEXT_WINDOW_OVERRIDE -> {
                val v = env.effectiveProfile?.contextWindowOverrides?.get(env.effectiveModel.id) ?: 0
                v.toString() to if (v == 0) "自动（${TokenEstimate.format(env.effectiveModel.contextWindow)}）" else TokenEstimate.format(v)
            }
            Keys.API_MODEL_MAX_OUTPUT_OVERRIDE -> {
                val v = env.effectiveProfile?.maxOutputOverrides?.get(env.effectiveModel.id) ?: 0
                v.toString() to if (v == 0) "自动（${TokenEstimate.format(env.effectiveModel.maxOutputTokens)}）" else TokenEstimate.format(v)
            }
            Keys.API_SHOW_IN_MODEL_PICKER -> {
                val show = activeProfile?.showInModelPicker ?: true
                show.toString() to SettingsCatalogLogic.formatBool(show)
            }
            Keys.API_KEY_STRATEGY -> {
                val s = (activeProfile?.keyStrategy ?: GatewayKeyStrategy.PRIORITY_FAILOVER).name
                s to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, s)
            }

            Keys.CHAT_REASONING_LEVEL -> stored.reasoningLevelId to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, stored.reasoningLevelId)
            Keys.CHAT_TEMPERATURE -> SettingsCatalogLogic.formatFloatCompact(stored.temperature).let { it to it }
            Keys.CHAT_TOP_P -> SettingsCatalogLogic.formatFloatCompact(stored.topP).let { it to it }
            Keys.CHAT_MAX_TOKENS -> stored.maxTokens.toString() to SettingsCatalogLogic.formatMaxTokens(stored.maxTokens)
            Keys.CHAT_WEB_SEARCH -> stored.webSearch.toString() to SettingsCatalogLogic.formatBool(stored.webSearch)
            Keys.CHAT_LOCATION_REGION -> stored.locationRegion to stored.locationRegion.ifBlank { "(未设置)" }
            Keys.CHAT_AUTO_COLLAPSE_THINKING -> stored.autoCollapseThinking.toString() to SettingsCatalogLogic.formatBool(stored.autoCollapseThinking)
            Keys.CHAT_CONTEXT_CAP -> {
                if (scope == SettingScope.CONVERSATION) {
                    val ov = env.convContextCap
                    if (ov == null) "FOLLOW" to "跟随全局（${SettingsCatalogLogic.formatContextCap(stored.contextCapTokens)}）"
                    else ov.toString() to SettingsCatalogLogic.formatContextCap(ov)
                } else {
                    stored.contextCapTokens.toString() to SettingsCatalogLogic.formatContextCap(stored.contextCapTokens)
                }
            }
            Keys.CHAT_AUTO_COMPACT -> stored.autoCompact.toString() to SettingsCatalogLogic.formatBool(stored.autoCompact)
            Keys.CHAT_COMPACT_MODEL -> {
                if (stored.compactModelProfileId.isBlank() || stored.compactModelId.isBlank()) {
                    "FOLLOW" to "跟随辅助模型"
                } else {
                    val pName = stored.providerProfiles.firstOrNull { it.id == stored.compactModelProfileId }?.name
                        ?: stored.compactModelProfileId
                    "${stored.compactModelProfileId}::${stored.compactModelId}" to "$pName · ${stored.compactModelId}"
                }
            }
            Keys.CHAT_COMPACTION_MODE -> {
                if (scope == SettingScope.CONVERSATION) {
                    val ov = env.convCompactionMode
                    if (ov == null) "FOLLOW" to "跟随全局（${SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, stored.compactionModeId)}）"
                    else ov to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, ov)
                } else {
                    stored.compactionModeId to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, stored.compactionModeId)
                }
            }
            Keys.CHAT_CONVERSATION_SUMMARIES -> stored.conversationSummaries.toString() to SettingsCatalogLogic.formatBool(stored.conversationSummaries)
            Keys.CHAT_RECENT_DIRECTORY -> stored.recentDirectory.toString() to SettingsCatalogLogic.formatBool(stored.recentDirectory)
            Keys.CHAT_CONVERSATION_TITLE -> (env.conversationTitle.orEmpty()) to (env.conversationTitle?.ifBlank { "(未命名)" } ?: "(未命名)")

            Keys.PROMPT_GLOBAL_SYSTEM -> stored.globalSystemPrompt to previewText(stored.globalSystemPrompt)
            Keys.PROMPT_IMMERSIVE_ROLEPLAY -> if (scope == SettingScope.CONVERSATION) {
                val enabled = env.ctx.immersiveRoleplayEnabled(branchLabelStore::isImmersiveRoleplay)
                enabled.toString() to SettingsCatalogLogic.formatBool(enabled)
            } else "" to "无全局设置"
            Keys.PROMPT_DEFAULT_PREFERENCES -> stored.defaultPreferences to previewText(stored.defaultPreferences)
            Keys.PROMPT_CONVERSATION_SYSTEM -> (env.conversationSystemPrompt.orEmpty()) to previewText(env.conversationSystemPrompt.orEmpty())
            Keys.PROMPT_CONVERSATION_PRESETS -> {
                val names = env.enabledPresetIds.mapNotNull { id -> env.allPresets.firstOrNull { it.id == id }?.name }
                env.enabledPresetIds.joinToString(",") to if (names.isEmpty()) "未挂载预设" else names.joinToString(" → ")
            }

            Keys.MEDIA_SEARCH_PROVIDER -> env.media.searchProvider.name to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, env.media.searchProvider.name)
            Keys.MEDIA_IMAGE_MODEL -> env.media.imageModel to env.media.imageModel
            Keys.MEDIA_IMAGE_ACTIVE_KEY_SLOT -> env.media.imageActiveKeySlot.toString() to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, env.media.imageActiveKeySlot.toString())
            Keys.MEDIA_IMAGE_STUDIO_WATERMARK -> env.imageStudioWatermark.toString() to SettingsCatalogLogic.formatBool(env.imageStudioWatermark)
            Keys.MEDIA_ASR_MODEL -> env.media.asrModel to env.media.asrModel
            Keys.MEDIA_VISION_MODEL -> env.media.visionModel to env.media.visionModel
            Keys.MEDIA_TTS_MODEL -> env.media.ttsModel to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, env.media.ttsModel)
            Keys.MEDIA_TTS_SPEAKER_ID -> env.media.speakerId to env.media.speakerId.ifBlank { "(未设置)" }
            Keys.MEDIA_TTS_SPEECH_RATE -> env.media.speechRate.toString() to SettingsCatalogLogic.formatSignedRate(env.media.speechRate)
            Keys.MEDIA_TTS_LOUDNESS_RATE -> env.media.ttsLoudnessRate.toString() to SettingsCatalogLogic.formatSignedRate(env.media.ttsLoudnessRate)
            Keys.MEDIA_TTS_TONE_MODE -> env.media.ttsToneMode.name to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, env.media.ttsToneMode.name)
            Keys.MEDIA_TTS_FILTER_STAGE_DIRECTIONS -> env.media.ttsFilterStageDirections.toString() to SettingsCatalogLogic.formatBool(env.media.ttsFilterStageDirections)
            Keys.MEDIA_TTS_SILENT_CONDENSE -> env.media.ttsSilentCondense.toString() to SettingsCatalogLogic.formatBool(env.media.ttsSilentCondense)
            Keys.VOICE_SYSTEM_TTS_RESET -> {
                if (stored.ttsVoiceName.isBlank()) "DEFAULT" to "跟随系统默认"
                else "VOICE::${stored.ttsVoiceName}::${stored.ttsVoiceLabel}" to stored.ttsVoiceLabel.ifBlank { stored.ttsVoiceName }
            }
            Keys.VOICE_OFFLINE_ASR_ENABLED -> env.offlinePrefs.enabled.toString() to SettingsCatalogLogic.formatBool(env.offlinePrefs.enabled)
            Keys.VOICE_OFFLINE_ASR_HOLD -> env.offlinePrefs.holdToSpeak.toString() to SettingsCatalogLogic.formatBool(env.offlinePrefs.holdToSpeak)
            Keys.VOICE_OFFLINE_ASR_EMOTION_HINT -> env.offlinePrefs.includeEmotionHint.toString() to SettingsCatalogLogic.formatBool(env.offlinePrefs.includeEmotionHint)

            Keys.NETWORK_ROUTE_SEARCH -> env.network.search to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, env.network.search)
            Keys.NETWORK_ROUTE_CHAT -> env.network.chat to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, env.network.chat)
            Keys.NETWORK_ROUTE_VISION -> env.network.vision to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, env.network.vision)
            Keys.NETWORK_ROUTE_EMBEDDING -> env.network.embedding to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, env.network.embedding)
            Keys.NETWORK_ROUTE_IMAGE -> env.network.image to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, env.network.image)
            Keys.NETWORK_ROUTE_ASR -> env.network.asr to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, env.network.asr)
            Keys.NETWORK_ROUTE_TTS -> env.network.tts to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, env.network.tts)
            Keys.MCP_SERVER_ENABLED -> {
                val targetId = referenceNewValue.substringBefore('=').trim()
                val srv = env.mcp.firstOrNull { it.id == targetId }
                if (srv != null) "${srv.id}=${srv.enabled}" to "${srv.name}：${SettingsCatalogLogic.formatBool(srv.enabled)}"
                else "" to "共 ${env.mcp.size} 个 MCP 服务"
            }

            Keys.MEMORY_AUTO_EXTRACT_SUGGESTIONS -> env.memory.autoExtractSuggestions.toString() to SettingsCatalogLogic.formatBool(env.memory.autoExtractSuggestions)
            Keys.MEMORY_ENABLED -> env.memory.enabled.toString() to SettingsCatalogLogic.formatBool(env.memory.enabled)
            Keys.MEMORY_WRITE_MODE -> env.memory.writeMode to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, env.memory.writeMode)
            Keys.MEMORY_REMINDERS_ENABLED -> env.memory.remindersEnabled.toString() to SettingsCatalogLogic.formatBool(env.memory.remindersEnabled)
            Keys.STICKY_NOTES_REMINDERS_ENABLED -> env.stickyNotes.remindersEnabled.toString() to SettingsCatalogLogic.formatBool(env.stickyNotes.remindersEnabled)
            Keys.MEMORY_BACKGROUND_REMINDER_CLOUD -> env.memory.backgroundReminderCloud.toString() to SettingsCatalogLogic.formatBool(env.memory.backgroundReminderCloud)
            Keys.MEMORY_CONVERSATION_PAUSED -> {
                val paused = env.ctx.activeConversationId != null && env.ctx.activeConversationId in env.memory.pausedConversationIds
                paused.toString() to SettingsCatalogLogic.formatBool(paused)
            }
            Keys.EMBEDDING_ENABLED -> env.media.embeddingEnabled.toString() to SettingsCatalogLogic.formatBool(env.media.embeddingEnabled)
            Keys.EMBEDDING_MODEL -> env.media.embeddingModel to env.media.embeddingModel
            Keys.EMBEDDING_DIMENSIONS -> env.media.embeddingDimensions.toString() to "${env.media.embeddingDimensions} 维"

            Keys.APPEARANCE_THEME_MODE -> stored.themeModeId to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, stored.themeModeId)
            Keys.APPEARANCE_ACCENT_COLOR -> stored.accentColorId to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, stored.accentColorId)
            Keys.APPEARANCE_LANGUAGE -> stored.languageId to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, stored.languageId)
            Keys.APPEARANCE_COLD_START_ANIMATION -> stored.coldStartAnimation.toString() to SettingsCatalogLogic.formatBool(stored.coldStartAnimation)
            Keys.APPEARANCE_FOLLOW_SYSTEM_FONT -> stored.followSystemFont.toString() to SettingsCatalogLogic.formatBool(stored.followSystemFont)
            Keys.APPEARANCE_FONT_SCALE -> {
                val raw = SettingsCatalogLogic.formatFloatCompact(stored.fontScale)
                raw to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, raw)
            }
            Keys.APPEARANCE_ASSISTANT_NAME -> stored.assistantName to stored.assistantName.ifBlank { "(默认：阿烈)" }
            Keys.APPEARANCE_ASSISTANT_STICKERS_ENABLED -> stored.assistantStickersEnabled.toString() to SettingsCatalogLogic.formatBool(stored.assistantStickersEnabled)

            Keys.MEDICATION_ENABLED -> env.medication.enabled.toString() to SettingsCatalogLogic.formatBool(env.medication.enabled)
            Keys.MEDICATION_REMINDER_TIME -> env.medication.reminderTime.format(DateTimeFormatter.ofPattern("HH:mm")).let { it to it }
            Keys.MEDICATION_GATE -> env.medication.gate.name to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, env.medication.gate.name)
            Keys.MEDICATION_GRACE_HOURS -> env.medication.graceHours.toString() to "${env.medication.graceHours} 小时"
            Keys.REWARD_ENABLED -> env.reward.enabled.toString() to SettingsCatalogLogic.formatBool(env.reward.enabled)
            Keys.REWARD_CHARACTER_NOTE -> env.reward.characterNote to previewText(env.reward.characterNote)
            Keys.REWARD_WATERMARK -> env.reward.watermark.toString() to SettingsCatalogLogic.formatBool(env.reward.watermark)

            Keys.ZINE_AUTO_BIND -> env.zine.settings.autoBind.toString() to SettingsCatalogLogic.formatBool(env.zine.settings.autoBind)
            Keys.ZINE_WAIT_FOR_MEDICATION -> env.zine.settings.waitForMedication.toString() to SettingsCatalogLogic.formatBool(env.zine.settings.waitForMedication)
            Keys.ZINE_DELIVERY_TIME -> env.zine.settings.deliveryTime to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, env.zine.settings.deliveryTime)
            Keys.ZINE_ALLOW_BACKGROUND_CLOUD -> env.zine.settings.allowBackgroundCloud.toString() to SettingsCatalogLogic.formatBool(env.zine.settings.allowBackgroundCloud)
            Keys.ZINE_AUTO_COVER -> env.zine.settings.autoCover.toString() to SettingsCatalogLogic.formatBool(env.zine.settings.autoCover)
            Keys.ZINE_PRIVACY_DEFAULT -> env.zine.settings.privacyDefault.toString() to SettingsCatalogLogic.formatBool(env.zine.settings.privacyDefault)
            Keys.ZINE_STAMP_MODE -> env.zine.settings.stampMode.name to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, env.zine.settings.stampMode.name)
            Keys.ZINE_STAMP_TONE -> env.zine.settings.stampTone.name to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, env.zine.settings.stampTone.name)
            Keys.ZINE_SEASON_OVERRIDE -> {
                val raw = env.zine.settings.seasonOverride?.id ?: "AUTO"
                raw to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, raw)
            }
            Keys.ZINE_MODEL_ID -> {
                val m = env.zine.settings.modelId
                if (m.isBlank()) "AUTO" to "跟随辅助模型" else m to m
            }

            Keys.BALANCE_DEEPSEEK_CURRENCY -> stored.deepSeekCurrencyId to SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, stored.deepSeekCurrencyId)
            Keys.BALANCE_AUTO_REFRESH -> env.balanceAutoRefresh.toString() to SettingsCatalogLogic.formatBool(env.balanceAutoRefresh)
            Keys.SYSTEM_LIVE_UPDATES -> stored.liveUpdatesEnabled.toString() to SettingsCatalogLogic.formatBool(stored.liveUpdatesEnabled)
            Keys.SYSTEM_BACKGROUND_VOICE_CALL -> stored.backgroundVoiceCallEnabled.toString() to SettingsCatalogLogic.formatBool(stored.backgroundVoiceCallEnabled)

            else -> "" to quickDisplayFor(
                desc = desc,
                stored = env.stored,
                media = env.media,
                network = env.network,
                memory = env.memory,
                mcp = env.mcp,
                medication = env.medication,
                reward = env.reward,
                zine = env.zine,
                offlinePrefs = env.offlinePrefs,
                offlineState = env.offlineState,
                ctx = env.ctx,
                stickyNotes = env.stickyNotes,
            )
        }
    }

    fun buildSnapshot(desc: SettingDescriptor, env: SettingsReadEnvironment): SettingValueSnapshot {
        val (globalRaw, globalDisplay) = readRawAndDisplayForScope(desc, SettingScope.GLOBAL, "", env)
        val (convRaw, convDisplay, reason) = when (desc.key) {
            Keys.API_MODEL -> {
                val lock = env.convModelLock
                if (lock != null) {
                    val pName = env.stored.providerProfiles.firstOrNull { it.id == lock.profileId }?.name ?: lock.profileId
                    Triple("${lock.profileId}::${lock.modelId}", "$pName · ${lock.modelId}", "当前会话已开启模型锁定，覆盖全局模型")
                } else Triple(null, null, "跟随全局")
            }
            Keys.CHAT_CONTEXT_CAP -> {
                val ov = env.convContextCap
                if (ov != null) Triple(ov.toString(), SettingsCatalogLogic.formatContextCap(ov), "单会话上下文上限覆盖全局")
                else Triple(null, null, "跟随全局")
            }
            Keys.CHAT_COMPACTION_MODE -> {
                val ov = env.convCompactionMode
                if (ov != null) Triple(ov, SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, ov), "单会话压缩风格覆盖全局")
                else Triple(null, null, "跟随全局")
            }
            Keys.CHAT_TEMPERATURE -> {
                val thinkingOn = env.effectiveModel.supportsThinking &&
                    runCatching { ReasoningLevel.valueOf(env.stored.reasoningLevelId) }.getOrDefault(ReasoningLevel.OFF).enabled
                Triple(null, null, if (thinkingOn) "思考开启中，temperature 当前静默不生效" else "关闭思考时生效")
            }
            Keys.CHAT_TOP_P -> {
                val thinkingOn = env.effectiveModel.supportsThinking &&
                    runCatching { ReasoningLevel.valueOf(env.stored.reasoningLevelId) }.getOrDefault(ReasoningLevel.OFF).enabled
                Triple(null, null, if (thinkingOn) "思考开启中，top_p 生效" else "关闭思考时 top_p 不生效")
            }
            Keys.APPEARANCE_FONT_SCALE -> {
                Triple(null, null, if (env.stored.followSystemFont) "字号跟随系统已开启，手动倍率暂不生效" else "手动字号倍率生效中")
            }
            Keys.API_CONVERSATION_MODEL_LOCK,
            Keys.CHAT_CONVERSATION_TITLE,
            Keys.PROMPT_IMMERSIVE_ROLEPLAY,
            Keys.PROMPT_CONVERSATION_SYSTEM,
            Keys.PROMPT_CONVERSATION_PRESETS,
            Keys.MEMORY_CONVERSATION_PAUSED,
            -> {
                val (cRaw, cDisp) = readRawAndDisplayForScope(desc, SettingScope.CONVERSATION, "", env)
                Triple(cRaw, cDisp, "仅作用于当前会话")
            }
            else -> Triple(null, null, "")
        }

        val effectiveRaw = convRaw ?: globalRaw
        val effectiveDisplay = convDisplay ?: globalDisplay

        return SettingValueSnapshot(
            key = desc.key,
            title = desc.titleZh,
            category = desc.category,
            scope = desc.scope,
            riskLevel = desc.riskLevel,
            route = desc.route,
            globalValue = globalRaw,
            globalDisplay = globalDisplay,
            conversationOverride = convRaw,
            conversationOverrideDisplay = convDisplay,
            effectiveValue = effectiveRaw,
            effectiveDisplay = effectiveDisplay,
            effectiveReason = reason,
            couplingNotes = desc.couplingNotesZh,
        )
    }

    fun quickDisplayFor(
        desc: SettingDescriptor,
        stored: StoredSettings,
        media: MediaConfig,
        network: NetworkPreferences,
        memory: MemoryState,
        mcp: List<McpServerConfig>,
        medication: MedicationState,
        reward: RewardSettings,
        zine: ZineState,
        offlinePrefs: OfflineAsrPrefs,
        offlineState: OfflineAsrModelState,
        ctx: SettingsAssistantContext,
        stickyNotes: StickyNoteState = StickyNoteState(),
    ): String {
        val activeProfile = stored.activeProfile
        val convId = ctx.activeConversationId
        return when (desc.key) {
            Keys.API_ACTIVE_PROFILE -> activeProfile?.name ?: stored.providerId
            Keys.API_MODEL -> {
                val lock = convId?.let { branchLabelStore.conversationModels.value[it] }
                if (lock != null) "${lock.modelId}（会话锁定）" else stored.modelId
            }
            Keys.API_CONVERSATION_MODEL_LOCK -> {
                val locked = convId != null && branchLabelStore.conversationModels.value[convId] != null
                SettingsCatalogLogic.formatBool(locked)
            }
            Keys.API_STYLE -> "${SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, stored.apiStyleId)} → ${stored.resolvedApiStyle.name}"
            Keys.API_OFF_THINKING_AS_LOW -> SettingsCatalogLogic.formatBool(stored.offThinkingAsLow)
            Keys.API_MODEL_THINKING_OVERRIDE -> {
                when (activeProfile?.thinkingOverrides?.get(stored.modelId)) {
                    true -> "强制支持"
                    false -> "强制不支持"
                    null -> "跟随能力表"
                }
            }
            Keys.API_MODEL_CONTEXT_WINDOW_OVERRIDE ->
                activeProfile?.contextWindowOverrides?.get(stored.modelId)?.let(TokenEstimate::format) ?: "自动"
            Keys.API_MODEL_MAX_OUTPUT_OVERRIDE ->
                activeProfile?.maxOutputOverrides?.get(stored.modelId)?.let(TokenEstimate::format) ?: "自动"
            Keys.API_SHOW_IN_MODEL_PICKER -> SettingsCatalogLogic.formatBool(activeProfile?.showInModelPicker ?: true)
            Keys.API_KEY_STRATEGY -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, (activeProfile?.keyStrategy ?: GatewayKeyStrategy.PRIORITY_FAILOVER).name)
            Keys.API_DIAG_KEY_POOL -> {
                val enabled = activeProfile?.activeKeys?.size ?: if (stored.hasKey) 1 else 0
                val health = gatewayKeyPool.healthFlow.value[stored.activeProfileId].orEmpty()
                val now = System.currentTimeMillis()
                val cooling = health.values.count { it.isCoolingAt(now) }
                if (enabled == 0) "未配置密钥" else if (cooling > 0) "$enabled 启用 · $cooling 冷却中" else "$enabled 把可用"
            }
            Keys.API_API_KEYS -> if (stored.hasKey) "已配置（${SettingsCatalogLogic.maskSecret(stored.apiKey)}）· 需手动编辑" else "未配置 · 需手动编辑"
            Keys.API_BASE_URL -> SettingsCatalogLogic.sanitizeUrl(stored.baseUrl).ifBlank { "默认地址" } + " · 需手动编辑"
            Keys.API_PROFILE_LIFECYCLE -> "共 ${stored.providerProfiles.size} 个连接 · 需手动管理"
            Keys.API_AUXILIARY_MODEL -> stored.auxiliaryConnection()?.modelId ?: "请配置辅助模型连接"
            Keys.API_MODEL_CURATION -> "需前往模型管理页"

            Keys.CHAT_REASONING_LEVEL -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, stored.reasoningLevelId)
            Keys.CHAT_TEMPERATURE -> SettingsCatalogLogic.formatFloatCompact(stored.temperature)
            Keys.CHAT_TOP_P -> SettingsCatalogLogic.formatFloatCompact(stored.topP)
            Keys.CHAT_MAX_TOKENS -> SettingsCatalogLogic.formatMaxTokens(stored.maxTokens)
            Keys.CHAT_WEB_SEARCH -> SettingsCatalogLogic.formatBool(stored.webSearch)
            Keys.CHAT_LOCATION_REGION -> stored.locationRegion.ifBlank { "未设置" }
            Keys.CHAT_AUTO_COLLAPSE_THINKING -> SettingsCatalogLogic.formatBool(stored.autoCollapseThinking)
            Keys.CHAT_CONTEXT_CAP -> {
                val ov = convId?.let { branchLabelStore.conversationContextCaps.value[it] }
                if (ov != null) "${SettingsCatalogLogic.formatContextCap(ov)}（本会话）"
                else SettingsCatalogLogic.formatContextCap(stored.contextCapTokens)
            }
            Keys.CHAT_AUTO_COMPACT -> SettingsCatalogLogic.formatBool(stored.autoCompact)
            Keys.CHAT_COMPACT_MODEL -> stored.compactModelId.ifBlank { "跟随辅助模型" }
            Keys.CHAT_COMPACTION_MODE -> {
                val ov = convId?.let { branchLabelStore.conversationCompactionModes.value[it] }
                if (ov != null) "${SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, ov)}（本会话）"
                else SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, stored.compactionModeId)
            }
            Keys.CHAT_CONVERSATION_SUMMARIES -> SettingsCatalogLogic.formatBool(stored.conversationSummaries)
            Keys.CHAT_RECENT_DIRECTORY -> SettingsCatalogLogic.formatBool(stored.recentDirectory)
            Keys.CHAT_CONVERSATION_TITLE -> ctx.activeConversationTitle?.ifBlank { "未命名" } ?: "当前会话"
            Keys.CHAT_DIAG_CONTEXT_BUDGET -> "窗口 ${SettingsCatalogLogic.formatContextCap(stored.contextCapTokens)}"

            Keys.PROMPT_GLOBAL_SYSTEM -> previewText(stored.globalSystemPrompt)
            Keys.PROMPT_IMMERSIVE_ROLEPLAY -> SettingsCatalogLogic.formatBool(
                ctx.immersiveRoleplayEnabled(branchLabelStore::isImmersiveRoleplay),
            )
            Keys.PROMPT_DEFAULT_PREFERENCES -> previewText(stored.defaultPreferences)
            Keys.PROMPT_CONVERSATION_SYSTEM -> "会话级提示词"
            Keys.PROMPT_CONVERSATION_PRESETS -> "会话挂载预设"
            Keys.PROMPT_PRESETS_MANAGE -> "前往预设页管理"

            Keys.MEDIA_SEARCH_PROVIDER -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, media.searchProvider.name)
            Keys.MEDIA_IMAGE_MODEL -> media.imageModel
            Keys.MEDIA_IMAGE_ACTIVE_KEY_SLOT -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, media.imageActiveKeySlot.toString())
            Keys.MEDIA_IMAGE_STUDIO_WATERMARK ->
                SettingsCatalogLogic.formatBool(SettingsCatalogExecutor.readStudioWatermark(appContext))
            Keys.MEDIA_ASR_MODEL -> media.asrModel
            Keys.MEDIA_VISION_MODEL -> media.visionModel
            Keys.MEDIA_TTS_MODEL -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, media.ttsModel)
            Keys.MEDIA_TTS_SPEAKER_ID -> media.speakerId.ifBlank { "未设置" }
            Keys.MEDIA_TTS_SPEECH_RATE -> SettingsCatalogLogic.formatSignedRate(media.speechRate)
            Keys.MEDIA_TTS_LOUDNESS_RATE -> SettingsCatalogLogic.formatSignedRate(media.ttsLoudnessRate)
            Keys.MEDIA_TTS_TONE_MODE -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, media.ttsToneMode.name)
            Keys.MEDIA_TTS_FILTER_STAGE_DIRECTIONS -> SettingsCatalogLogic.formatBool(media.ttsFilterStageDirections)
            Keys.MEDIA_TTS_SILENT_CONDENSE -> SettingsCatalogLogic.formatBool(media.ttsSilentCondense)
            Keys.VOICE_SYSTEM_TTS_RESET -> stored.ttsVoiceLabel.ifBlank { "跟随系统默认" }
            Keys.VOICE_OFFLINE_ASR_ENABLED -> if (offlineState is OfflineAsrModelState.Ready) SettingsCatalogLogic.formatBool(offlinePrefs.enabled) else "未下载权重"
            Keys.VOICE_OFFLINE_ASR_HOLD -> SettingsCatalogLogic.formatBool(offlinePrefs.holdToSpeak)
            Keys.VOICE_OFFLINE_ASR_EMOTION_HINT -> SettingsCatalogLogic.formatBool(offlinePrefs.includeEmotionHint)
            Keys.MEDIA_DIAG_SERVICES -> {
                val ready = listOf(media.hasImageApiKey, media.visionApiKey.isNotBlank(), media.hasSpeechOutput, media.hasEmbedding).count { it }
                "$ready/4 项扩展服务就绪"
            }
            Keys.MEDIA_CREDENTIALS_AND_URLS -> "需前往服务页手动填写"
            Keys.MEDIA_IMPORT_CONFIG_JSON -> "需手动选择 JSON 文件"
            Keys.VOICE_OFFLINE_ASR_DOWNLOAD -> when (offlineState) {
                is OfflineAsrModelState.Ready -> "已下载（${offlineState.sizeBytes / (1024 * 1024)} MB）"
                is OfflineAsrModelState.Downloading -> "下载中 ${(offlineState.progress * 100).toInt()}%"
                is OfflineAsrModelState.Error -> "下载失败"
                OfflineAsrModelState.NotDownloaded -> "未下载"
            }

            Keys.NETWORK_ROUTE_SEARCH -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, network.search)
            Keys.NETWORK_ROUTE_CHAT -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, network.chat)
            Keys.NETWORK_ROUTE_VISION -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, network.vision)
            Keys.NETWORK_ROUTE_EMBEDDING -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, network.embedding)
            Keys.NETWORK_ROUTE_IMAGE -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, network.image)
            Keys.NETWORK_ROUTE_ASR -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, network.asr)
            Keys.NETWORK_ROUTE_TTS -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, network.tts)
            Keys.MCP_SERVER_ENABLED, Keys.MCP_DIAG_STATUS -> {
                val enabledCount = mcp.count { it.enabled }
                val toolsCount = mcp.filter { it.enabled && !it.tokenUnavailable }.sumOf { it.tools.size }
                "$enabledCount/${mcp.size} 启用 · $toolsCount 个工具"
            }
            Keys.MCP_SERVER_CREDENTIALS_AND_URL -> "需前往 MCP 页手动配置"

            Keys.MEMORY_AUTO_EXTRACT_SUGGESTIONS -> SettingsCatalogLogic.formatBool(memory.autoExtractSuggestions)
            Keys.MEMORY_ENABLED -> SettingsCatalogLogic.formatBool(memory.enabled)
            Keys.MEMORY_WRITE_MODE -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, memory.writeMode)
            Keys.MEMORY_REMINDERS_ENABLED -> SettingsCatalogLogic.formatBool(memory.remindersEnabled)
            Keys.STICKY_NOTES_REMINDERS_ENABLED -> SettingsCatalogLogic.formatBool(stickyNotes.remindersEnabled)
            Keys.MEMORY_BACKGROUND_REMINDER_CLOUD -> SettingsCatalogLogic.formatBool(memory.backgroundReminderCloud)
            Keys.MEMORY_CONVERSATION_PAUSED -> SettingsCatalogLogic.formatBool(convId != null && convId in memory.pausedConversationIds)
            Keys.EMBEDDING_ENABLED -> SettingsCatalogLogic.formatBool(media.embeddingEnabled)
            Keys.EMBEDDING_MODEL -> media.embeddingModel
            Keys.EMBEDDING_DIMENSIONS -> "${media.embeddingDimensions} 维"
            Keys.MEMORY_DIAG_STATUS -> "${memory.entries.size}/${MemoryRules.MAX_ENTRIES} 条 · 向量 ${semanticIndexer.cachedCount.value}"
            Keys.MEMORY_CLEAR_ALL -> "需前往记忆页手动确认"

            Keys.APPEARANCE_THEME_MODE -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, stored.themeModeId)
            Keys.APPEARANCE_ACCENT_COLOR -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, stored.accentColorId)
            Keys.APPEARANCE_LANGUAGE -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, stored.languageId)
            Keys.APPEARANCE_COLD_START_ANIMATION -> SettingsCatalogLogic.formatBool(stored.coldStartAnimation)
            Keys.APPEARANCE_FOLLOW_SYSTEM_FONT -> SettingsCatalogLogic.formatBool(stored.followSystemFont)
            Keys.APPEARANCE_FONT_SCALE -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, SettingsCatalogLogic.formatFloatCompact(stored.fontScale))
            Keys.APPEARANCE_ASSISTANT_NAME -> stored.assistantName.ifBlank { "阿烈（默认）" }
            Keys.APPEARANCE_ASSISTANT_STICKERS_ENABLED -> SettingsCatalogLogic.formatBool(stored.assistantStickersEnabled)
            Keys.APPEARANCE_ASSISTANT_AVATAR -> if (stored.assistantAvatarVersion > 0L) "已自定义 · 需手动更换" else "内置默认 · 需手动更换"

            Keys.MEDICATION_ENABLED -> SettingsCatalogLogic.formatBool(medication.enabled)
            Keys.MEDICATION_REMINDER_TIME -> medication.reminderTime.format(DateTimeFormatter.ofPattern("HH:mm"))
            Keys.MEDICATION_GATE -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, medication.gate.name)
            Keys.MEDICATION_GRACE_HOURS -> "${medication.graceHours} 小时"
            Keys.REWARD_ENABLED -> SettingsCatalogLogic.formatBool(reward.enabled)
            Keys.REWARD_CHARACTER_NOTE -> previewText(reward.characterNote)
            Keys.REWARD_WATERMARK -> SettingsCatalogLogic.formatBool(reward.watermark)
            Keys.MEDICATION_DIAG_STATUS -> {
                val st = MedicationNudge.status(medication, ZonedDateTime.now())
                if (!medication.enabled) "未开启提醒" else "连胜 ${st.streak} 天 · ${if (st.overdue) "待打卡" else "正常"}"
            }
            Keys.REWARD_VISUAL_REFS_AND_PLACE -> "需前往奖励图设置页"

            Keys.ZINE_AUTO_BIND -> SettingsCatalogLogic.formatBool(zine.settings.autoBind)
            Keys.ZINE_WAIT_FOR_MEDICATION -> SettingsCatalogLogic.formatBool(zine.settings.waitForMedication)
            Keys.ZINE_DELIVERY_TIME -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, zine.settings.deliveryTime)
            Keys.ZINE_ALLOW_BACKGROUND_CLOUD -> SettingsCatalogLogic.formatBool(zine.settings.allowBackgroundCloud)
            Keys.ZINE_AUTO_COVER -> SettingsCatalogLogic.formatBool(zine.settings.autoCover)
            Keys.ZINE_COVER_MODEL -> listOfNotNull(
                media.monetwlCover?.model,
                if (media.seedreamCoverEnabled) {
                    if (media.seedreamCoverAvailable) "豆包 Seedream 5.5" else "豆包 Seedream 5.5（待配置）"
                } else null,
            ).joinToString(" → ").ifEmpty { "未启用" }
            Keys.ZINE_PRIVACY_DEFAULT -> SettingsCatalogLogic.formatBool(zine.settings.privacyDefault)
            Keys.ZINE_STAMP_MODE -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, zine.settings.stampMode.name)
            Keys.ZINE_STAMP_TONE -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, zine.settings.stampTone.name)
            Keys.ZINE_SEASON_OVERRIDE -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, zine.settings.seasonOverride?.id ?: "AUTO")
            Keys.ZINE_MODEL_ID -> zine.settings.modelId.ifBlank { "跟随辅助模型" }
            Keys.ZINE_DIAG_STATUS -> "已装订 ${zine.issues.size} 期"
            Keys.ZINE_CUSTOM_PAW_AND_DELETE -> "需前往周刊设置页"

            Keys.BALANCE_DEEPSEEK_CURRENCY -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, stored.deepSeekCurrencyId)
            Keys.BALANCE_AUTO_REFRESH -> SettingsCatalogLogic.formatBool(balanceController.state.value.autoRefresh)
            Keys.SYSTEM_LIVE_UPDATES -> SettingsCatalogLogic.formatBool(stored.liveUpdatesEnabled)
            Keys.SYSTEM_BACKGROUND_VOICE_CALL -> SettingsCatalogLogic.formatBool(stored.backgroundVoiceCallEnabled)
            Keys.BALANCE_DIAG_STATUS -> "v${BuildConfig.VERSION_NAME}"
            Keys.BALANCE_MONETWL_TOKEN -> if (balanceController.state.value.configured) "已配置 · 需手动编辑" else "未配置"
            Keys.SYSTEM_PERMISSIONS -> "需系统授权"
            Keys.DATA_BACKUP_EXPORT_IMPORT -> "需手动选择文件"
            Keys.DATA_DELETE_ALL -> "高危禁写 · 需手动确认"

            else -> ""
        }
    }

    private fun previewText(value: String): String {
        val clean = value.trim()
        if (clean.isEmpty()) return "(未设置)"
        return if (clean.length <= 36) clean else clean.take(36) + "…"
    }
}
