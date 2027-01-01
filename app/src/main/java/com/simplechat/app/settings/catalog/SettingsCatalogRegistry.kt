package com.simplechat.app.settings.catalog

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Fu chat 设置目录。
 *
 * 统一驱动：
 * 1. 「更多」设置页本地离线搜索与帮助说明；
 * 2. 模型首轮渐进披露的紧凑分类索引与按需拉取的完整 Schema；
 * 3. 提案校验器、作用域标示、耦合提示与强校验 Deep Link 路由；
 * 4. `SettingsCatalogCoverageTest` 字段覆盖率门禁（新增配置字段未登记即单测报错）。
 *
 * 安全红线：所有 API 密钥 / 密钥池 / Base URL / Profile 增删 / MCP 地址与令牌 /
 * JSON 导入 / 清库与备份 / 228MB 离线模型下载 / 系统权限 / 相册二进制素材一律归入
 * [SettingRiskLevel.L3_FORBIDDEN] 且仅声明 [SettingValueSpec.ActionOnly]，物理不开放写能力。
 */
object SettingsCatalogRegistry {

    object Keys {
        // ── 模型、接口与通道 (MODELS_API) ──
        const val API_ACTIVE_PROFILE = "api.active_profile"
        const val API_AUXILIARY_MODEL = "api.auxiliary_model"
        const val API_MODEL = "api.model"
        const val API_CONVERSATION_MODEL_LOCK = "api.conversation_model_lock"
        const val API_STYLE = "api.style"
        const val API_OFF_THINKING_AS_LOW = "api.off_thinking_as_low"
        const val API_MODEL_THINKING_OVERRIDE = "api.model_thinking_override"
        const val API_MODEL_CONTEXT_WINDOW_OVERRIDE = "api.model_context_window_override"
        const val API_MODEL_MAX_OUTPUT_OVERRIDE = "api.model_max_output_override"
        const val API_SHOW_IN_MODEL_PICKER = "api.show_in_model_picker"
        const val API_KEY_STRATEGY = "api.key_strategy"
        const val API_DIAG_KEY_POOL = "api.diag_key_pool"
        const val API_API_KEYS = "api.api_keys"
        const val API_BASE_URL = "api.base_url"
        const val API_PROFILE_LIFECYCLE = "api.profile_lifecycle"
        const val API_MODEL_CURATION = "api.model_curation"

        // ── 思考、采样与上下文 (CHAT_SAMPLING) ──
        const val CHAT_REASONING_LEVEL = "chat.reasoning_level"
        const val CHAT_TEMPERATURE = "chat.temperature"
        const val CHAT_TOP_P = "chat.top_p"
        const val CHAT_MAX_TOKENS = "chat.max_tokens"
        const val CHAT_WEB_SEARCH = "chat.web_search"
        const val CHAT_LOCATION_REGION = "chat.location_region"
        const val CHAT_AUTO_COLLAPSE_THINKING = "chat.auto_collapse_thinking"
        const val CHAT_CONTEXT_CAP = "chat.context_cap"
        const val CHAT_AUTO_COMPACT = "chat.auto_compact"
        const val CHAT_COMPACT_MODEL = "chat.compact_model"
        const val CHAT_COMPACTION_MODE = "chat.compaction_mode"
        const val CHAT_CONVERSATION_SUMMARIES = "chat.conversation_summaries"
        const val CHAT_RECENT_DIRECTORY = "chat.recent_directory"
        const val CHAT_CONVERSATION_TITLE = "chat.conversation_title"
        const val CHAT_DIAG_CONTEXT_BUDGET = "chat.diag_context_budget"

        // ── 提示词与预设 (PROMPTS_PRESETS) ──
        const val PROMPT_GLOBAL_SYSTEM = "prompt.global_system"
        const val PROMPT_IMMERSIVE_ROLEPLAY = "prompt.immersive_roleplay"
        const val PROMPT_DEFAULT_PREFERENCES = "prompt.default_preferences"
        const val PROMPT_CONVERSATION_SYSTEM = "prompt.conversation_system"
        const val PROMPT_CONVERSATION_PRESETS = "prompt.conversation_presets"
        const val PROMPT_PRESETS_MANAGE = "prompt.presets_manage"

        // ── 语音、生图与多模态 (SERVICES_MEDIA) ──
        const val MEDIA_SEARCH_PROVIDER = "media.search_provider"
        const val MEDIA_IMAGE_MODEL = "media.image_model"
        const val MEDIA_IMAGE_ACTIVE_KEY_SLOT = "media.image_active_key_slot"
        const val MEDIA_IMAGE_STUDIO_WATERMARK = "media.image_studio_watermark"
        const val MEDIA_ASR_MODEL = "media.asr_model"
        const val MEDIA_VISION_MODEL = "media.vision_model"
        const val MEDIA_TTS_MODEL = "media.tts_model"
        const val MEDIA_TTS_SPEAKER_ID = "media.tts_speaker_id"
        const val MEDIA_TTS_SPEECH_RATE = "media.tts_speech_rate"
        const val MEDIA_TTS_LOUDNESS_RATE = "media.tts_loudness_rate"
        const val MEDIA_TTS_TONE_MODE = "media.tts_tone_mode"
        const val MEDIA_TTS_FILTER_STAGE_DIRECTIONS = "media.tts_filter_stage_directions"
        const val MEDIA_TTS_SILENT_CONDENSE = "media.tts_silent_condense"
        const val VOICE_SYSTEM_TTS_RESET = "voice.system_tts_reset"
        const val VOICE_OFFLINE_ASR_ENABLED = "voice.offline_asr_enabled"
        const val VOICE_OFFLINE_ASR_HOLD = "voice.offline_asr_hold"
        const val VOICE_OFFLINE_ASR_EMOTION_HINT = "voice.offline_asr_emotion_hint"
        const val MEDIA_DIAG_SERVICES = "media.diag_services"
        const val MEDIA_CREDENTIALS_AND_URLS = "media.credentials_and_urls"
        const val MEDIA_IMPORT_CONFIG_JSON = "media.import_config_json"
        const val VOICE_OFFLINE_ASR_DOWNLOAD = "voice.offline_asr_download"

        // ── 网络路由与 MCP (NETWORK_MCP) ──
        const val NETWORK_ROUTE_SEARCH = "network.route_search"
        const val NETWORK_ROUTE_CHAT = "network.route_chat"
        const val NETWORK_ROUTE_VISION = "network.route_vision"
        const val NETWORK_ROUTE_EMBEDDING = "network.route_embedding"
        const val NETWORK_ROUTE_IMAGE = "network.route_image"
        const val NETWORK_ROUTE_ASR = "network.route_asr"
        const val NETWORK_ROUTE_TTS = "network.route_tts"
        const val MCP_SERVER_ENABLED = "mcp.server_enabled"
        const val MCP_DIAG_STATUS = "mcp.diag_status"
        const val MCP_SERVER_CREDENTIALS_AND_URL = "mcp.server_credentials_and_url"

        // ── 长期记忆与语义检索 (MEMORY) ──
        const val MEMORY_AUTO_EXTRACT_SUGGESTIONS = "memory.auto_extract_suggestions"
        const val MEMORY_ENABLED = "memory.enabled"
        const val MEMORY_WRITE_MODE = "memory.write_mode"
        const val MEMORY_REMINDERS_ENABLED = "memory.reminders_enabled"
        const val STICKY_NOTES_REMINDERS_ENABLED = "sticky_notes.reminders_enabled"
        const val MEMORY_BACKGROUND_REMINDER_CLOUD = "memory.background_reminder_cloud"
        const val MEMORY_CONVERSATION_PAUSED = "memory.conversation_paused"
        const val EMBEDDING_ENABLED = "embedding.enabled"
        const val EMBEDDING_MODEL = "embedding.model"
        const val EMBEDDING_DIMENSIONS = "embedding.dimensions"
        const val MEMORY_DIAG_STATUS = "memory.diag_status"
        const val MEMORY_CLEAR_ALL = "memory.clear_all"

        // ── 外观、语言与助手形象 (APPEARANCE) ──
        const val APPEARANCE_COLD_START_ANIMATION = "appearance.cold_start_animation"
        const val APPEARANCE_BIRTHDAY = "appearance.birthday"
        const val APPEARANCE_THEME_MODE = "appearance.theme_mode"
        const val APPEARANCE_ACCENT_COLOR = "appearance.accent_color"
        const val APPEARANCE_LANGUAGE = "appearance.language"
        const val APPEARANCE_FOLLOW_SYSTEM_FONT = "appearance.follow_system_font"
        const val APPEARANCE_FONT_SCALE = "appearance.font_scale"
        const val APPEARANCE_ASSISTANT_NAME = "appearance.assistant_name"
        const val APPEARANCE_USER_DESCRIPTION = "appearance.user_description"
        const val APPEARANCE_ASSISTANT_STICKERS_ENABLED = "appearance.assistant_stickers_enabled"
        const val CHARACTER_STUDIO = "appearance.character_studio"
        const val APPEARANCE_ASSISTANT_AVATAR = "appearance.assistant_avatar"

        // ── 每日打卡与奖励图 (MEDICATION_REWARD) ──
        const val DAILY_GOAL = "checkin.daily_goal"
        const val MEDICATION_ENABLED = "medication.enabled"
        const val MEDICATION_REMINDER_TIME = "medication.reminder_time"
        const val MEDICATION_GATE = "medication.gate"
        const val MEDICATION_GRACE_HOURS = "medication.grace_hours"
        const val REWARD_ENABLED = "reward.enabled"
        const val REWARD_CHARACTER_NOTE = "reward.character_note"
        const val REWARD_WATERMARK = "reward.watermark"
        const val MEDICATION_DIAG_STATUS = "medication.diag_status"
        const val REWARD_VISUAL_REFS_AND_PLACE = "reward.visual_refs_and_place"

        // ── 每周手账周刊 (ZINE) ──
        const val ZINE_AUTO_BIND = "zine.auto_bind"
        const val ZINE_WAIT_FOR_MEDICATION = "zine.wait_for_medication"
        const val ZINE_DELIVERY_TIME = "zine.delivery_time"
        const val ZINE_ALLOW_BACKGROUND_CLOUD = "zine.allow_background_cloud"
        const val ZINE_AUTO_COVER = "zine.auto_cover"
        const val ZINE_COVER_MODEL = "zine.cover_model"
        const val ZINE_PRIVACY_DEFAULT = "zine.privacy_default"
        const val ZINE_STAMP_MODE = "zine.stamp_mode"
        const val ZINE_STAMP_TONE = "zine.stamp_tone"
        const val ZINE_SEASON_OVERRIDE = "zine.season_override"
        const val ZINE_MODEL_ID = "zine.model_id"
        const val ZINE_DIAG_STATUS = "zine.diag_status"
        const val ZINE_CUSTOM_PAW_AND_DELETE = "zine.custom_paw_and_delete"

        // ── 余额、通知与数据管理 (BALANCE_DATA) ──
        const val BALANCE_DEEPSEEK_CURRENCY = "balance.deepseek_currency"
        const val BALANCE_AUTO_REFRESH = "balance.auto_refresh"
        const val SYSTEM_LIVE_UPDATES = "system.live_updates"
        const val SYSTEM_BACKGROUND_VOICE_CALL = "system.background_voice_call"
        const val BALANCE_DIAG_STATUS = "balance.diag_status"
        const val BALANCE_MONETWL_TOKEN = "balance.monetwl_token"
        const val SYSTEM_PERMISSIONS = "system.permissions"
        const val DATA_BACKUP_EXPORT_IMPORT = "data.backup_export_import"
        const val DATA_DELETE_ALL = "data.delete_all"
    }

    val all: List<SettingDescriptor> = buildList {
        addAll(modelsApiDescriptors())
        addAll(chatSamplingDescriptors())
        addAll(promptsPresetsDescriptors())
        addAll(servicesMediaDescriptors())
        addAll(networkMcpDescriptors())
        addAll(memoryDescriptors())
        addAll(appearanceDescriptors())
        addAll(medicationRewardDescriptors())
        addAll(zineDescriptors())
        addAll(balanceDataDescriptors())
    }

    private val byKeyMap: Map<String, SettingDescriptor> = all.associateBy { it.key }
    private val byCategoryMap: Map<SettingCategory, List<SettingDescriptor>> = all.groupBy { it.category }

    /**
     * 核心持久化数据类字段到设置目录 Key 的显式映射表（格式：`SimpleClassName.fieldName -> catalogKey`）。
     * 供 `SettingsCatalogCoverageTest` 在 JVM 单测期做全量反射覆盖门禁，杜绝新增字段遗忘同步给设置助手。
     */
    val fieldBindings: Map<String, String> = mapOf(
        // StoredSettings
        "StoredSettings.providerId" to Keys.API_BASE_URL,
        "StoredSettings.baseUrl" to Keys.API_BASE_URL,
        "StoredSettings.modelId" to Keys.API_MODEL,
        "StoredSettings.apiKey" to Keys.API_API_KEYS,
        "StoredSettings.providerProfiles" to Keys.API_PROFILE_LIFECYCLE,
        "StoredSettings.auxiliaryProfileId" to Keys.API_AUXILIARY_MODEL,
        "StoredSettings.auxiliaryModelId" to Keys.API_AUXILIARY_MODEL,
        "StoredSettings.activeProfileId" to Keys.API_ACTIVE_PROFILE,
        "StoredSettings.reasoningLevelId" to Keys.CHAT_REASONING_LEVEL,
        "StoredSettings.temperature" to Keys.CHAT_TEMPERATURE,
        "StoredSettings.topP" to Keys.CHAT_TOP_P,
        "StoredSettings.maxTokens" to Keys.CHAT_MAX_TOKENS,
        "StoredSettings.coldStartAnimation" to Keys.APPEARANCE_COLD_START_ANIMATION,
        "StoredSettings.splashBirthday" to Keys.APPEARANCE_BIRTHDAY,
        "StoredSettings.themeModeId" to Keys.APPEARANCE_THEME_MODE,
        "StoredSettings.accentColorId" to Keys.APPEARANCE_ACCENT_COLOR,
        "StoredSettings.fontScale" to Keys.APPEARANCE_FONT_SCALE,
        "StoredSettings.followSystemFont" to Keys.APPEARANCE_FOLLOW_SYSTEM_FONT,
        "StoredSettings.autoCollapseThinking" to Keys.CHAT_AUTO_COLLAPSE_THINKING,
        "StoredSettings.conversationSummaries" to Keys.CHAT_CONVERSATION_SUMMARIES,
        "StoredSettings.recentDirectory" to Keys.CHAT_RECENT_DIRECTORY,
        "StoredSettings.contextCapTokens" to Keys.CHAT_CONTEXT_CAP,
        "StoredSettings.autoCompact" to Keys.CHAT_AUTO_COMPACT,
        "StoredSettings.compactModelProfileId" to Keys.CHAT_COMPACT_MODEL,
        "StoredSettings.compactModelId" to Keys.CHAT_COMPACT_MODEL,
        "StoredSettings.compactionModeId" to Keys.CHAT_COMPACTION_MODE,
        "StoredSettings.languageId" to Keys.APPEARANCE_LANGUAGE,
        "StoredSettings.deepSeekCurrencyId" to Keys.BALANCE_DEEPSEEK_CURRENCY,
        "StoredSettings.apiStyleId" to Keys.API_STYLE,
        "StoredSettings.webSearch" to Keys.CHAT_WEB_SEARCH,
        "StoredSettings.locationRegion" to Keys.CHAT_LOCATION_REGION,
        "StoredSettings.ttsVoiceName" to Keys.VOICE_SYSTEM_TTS_RESET,
        "StoredSettings.ttsVoiceLabel" to Keys.VOICE_SYSTEM_TTS_RESET,
        "StoredSettings.defaultPreferences" to Keys.PROMPT_DEFAULT_PREFERENCES,
        "StoredSettings.assistantName" to Keys.APPEARANCE_ASSISTANT_NAME,
        "StoredSettings.userDescription" to Keys.APPEARANCE_USER_DESCRIPTION,
        "StoredSettings.assistantAvatarVersion" to Keys.APPEARANCE_ASSISTANT_AVATAR,
        "StoredSettings.globalSystemPrompt" to Keys.PROMPT_GLOBAL_SYSTEM,
        "StoredSettings.assistantStickersEnabled" to Keys.APPEARANCE_ASSISTANT_STICKERS_ENABLED,
        "StoredSettings.liveUpdatesEnabled" to Keys.SYSTEM_LIVE_UPDATES,
        "StoredSettings.backgroundVoiceCallEnabled" to Keys.SYSTEM_BACKGROUND_VOICE_CALL,

        // ProviderProfile
        "ProviderProfile.deepSeekBalanceGroup" to Keys.BALANCE_DIAG_STATUS,
        "ProviderProfile.id" to Keys.API_PROFILE_LIFECYCLE,
        "ProviderProfile.name" to Keys.API_PROFILE_LIFECYCLE,
        "ProviderProfile.providerId" to Keys.API_BASE_URL,
        "ProviderProfile.baseUrl" to Keys.API_BASE_URL,
        "ProviderProfile.modelId" to Keys.API_MODEL,
        "ProviderProfile.apiKey" to Keys.API_API_KEYS,
        "ProviderProfile.apiKeys" to Keys.API_API_KEYS,
        "ProviderProfile.keyStrategy" to Keys.API_KEY_STRATEGY,
        "ProviderProfile.apiStyleId" to Keys.API_STYLE,
        "ProviderProfile.thinkingOverrides" to Keys.API_MODEL_THINKING_OVERRIDE,
        "ProviderProfile.offThinkingAsLow" to Keys.API_OFF_THINKING_AS_LOW,
        "ProviderProfile.contextWindowOverrides" to Keys.API_MODEL_CONTEXT_WINDOW_OVERRIDE,
        "ProviderProfile.maxOutputOverrides" to Keys.API_MODEL_MAX_OUTPUT_OVERRIDE,
        "ProviderProfile.modelVisibilityMode" to Keys.API_MODEL_CURATION,
        "ProviderProfile.hiddenModelIds" to Keys.API_MODEL_CURATION,
        "ProviderProfile.visibleModelIds" to Keys.API_MODEL_CURATION,
        "ProviderProfile.customModelIds" to Keys.API_MODEL_CURATION,
        "ProviderProfile.pinnedModelIds" to Keys.API_MODEL_CURATION,
        "ProviderProfile.showInModelPicker" to Keys.API_SHOW_IN_MODEL_PICKER,

        // MediaConfig
        "MediaConfig.imageBaseUrl" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.imageApiKey" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.imageApiKey2" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.imageActiveKeySlot" to Keys.MEDIA_IMAGE_ACTIVE_KEY_SLOT,
        "MediaConfig.imageModel" to Keys.MEDIA_IMAGE_MODEL,
        "MediaConfig.stickerDrawing" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.rewardDrawing" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.seedreamMagazineCover" to Keys.ZINE_COVER_MODEL,
        "MediaConfig.monetwlCover" to Keys.ZINE_COVER_MODEL,
        "MediaConfig.asrBaseUrl" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.asrApiKey" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.asrModel" to Keys.MEDIA_ASR_MODEL,
        "MediaConfig.visionBaseUrl" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.visionApiKey" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.visionModel" to Keys.MEDIA_VISION_MODEL,
        "MediaConfig.embeddingEnabled" to Keys.EMBEDDING_ENABLED,
        "MediaConfig.embeddingBaseUrl" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.embeddingApiKey" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.embeddingModel" to Keys.EMBEDDING_MODEL,
        "MediaConfig.embeddingDimensions" to Keys.EMBEDDING_DIMENSIONS,
        "MediaConfig.speechApiKey" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.ttsBaseUrl" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.ttsApiKey" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.ttsVoice" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.ttsCompatibleModel" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.speakerId" to Keys.MEDIA_TTS_SPEAKER_ID,
        "MediaConfig.ttsModel" to Keys.MEDIA_TTS_MODEL,
        "MediaConfig.speechRate" to Keys.MEDIA_TTS_SPEECH_RATE,
        "MediaConfig.ttsLoudnessRate" to Keys.MEDIA_TTS_LOUDNESS_RATE,
        "MediaConfig.ttsToneMode" to Keys.MEDIA_TTS_TONE_MODE,
        "MediaConfig.ttsFilterStageDirections" to Keys.MEDIA_TTS_FILTER_STAGE_DIRECTIONS,
        "MediaConfig.ttsSilentCondense" to Keys.MEDIA_TTS_SILENT_CONDENSE,
        "MediaConfig.chatBaseUrl" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.chatApiKey" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.chatModel" to Keys.API_MODEL,
        "MediaConfig.searchApiKey" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.searchProvider" to Keys.MEDIA_SEARCH_PROVIDER,
        "MediaConfig.searchApiKeys" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.otherSearchApiKeys" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.chatApiKeys" to Keys.MEDIA_CREDENTIALS_AND_URLS,

        // MemoryState
        "MemoryState.autoExtractSuggestions" to Keys.MEMORY_AUTO_EXTRACT_SUGGESTIONS,
        "MemoryState.enabled" to Keys.MEMORY_ENABLED,
        "MemoryState.entries" to Keys.MEMORY_DIAG_STATUS,
        "MemoryState.writeMode" to Keys.MEMORY_WRITE_MODE,
        "MemoryState.remindersEnabled" to Keys.MEMORY_REMINDERS_ENABLED,
        "MemoryState.backgroundReminderCloud" to Keys.MEMORY_BACKGROUND_REMINDER_CLOUD,
        "MemoryState.pausedConversationIds" to Keys.MEMORY_CONVERSATION_PAUSED,

        // NetworkPreferences
        "NetworkPreferences.search" to Keys.NETWORK_ROUTE_SEARCH,
        "NetworkPreferences.chat" to Keys.NETWORK_ROUTE_CHAT,
        "NetworkPreferences.allowLanHttp" to Keys.API_BASE_URL,
        "NetworkPreferences.vision" to Keys.NETWORK_ROUTE_VISION,
        "NetworkPreferences.embedding" to Keys.NETWORK_ROUTE_EMBEDDING,
        "NetworkPreferences.image" to Keys.NETWORK_ROUTE_IMAGE,
        "NetworkPreferences.asr" to Keys.NETWORK_ROUTE_ASR,
        "NetworkPreferences.tts" to Keys.NETWORK_ROUTE_TTS,

        // MedicationState
        "MedicationState.projectName" to Keys.DAILY_GOAL,
        "MedicationState.anytime" to Keys.DAILY_GOAL,
        "MedicationState.enabled" to Keys.MEDICATION_ENABLED,
        "MedicationState.reminderTime" to Keys.MEDICATION_REMINDER_TIME,
        "MedicationState.gate" to Keys.MEDICATION_GATE,
        "MedicationState.graceHours" to Keys.MEDICATION_GRACE_HOURS,

        // RewardSettings
        "RewardSettings.enabled" to Keys.REWARD_ENABLED,
        "RewardSettings.characterRefs" to Keys.REWARD_VISUAL_REFS_AND_PLACE,
        "RewardSettings.characterNote" to Keys.REWARD_CHARACTER_NOTE,
        "RewardSettings.styles" to Keys.REWARD_VISUAL_REFS_AND_PLACE,
        "RewardSettings.watermark" to Keys.REWARD_WATERMARK,
        "RewardSettings.place" to Keys.REWARD_VISUAL_REFS_AND_PLACE,

        // ZineSettings
        "ZineSettings.autoBind" to Keys.ZINE_AUTO_BIND,
        "ZineSettings.waitForMedication" to Keys.ZINE_WAIT_FOR_MEDICATION,
        "ZineSettings.deliveryTime" to Keys.ZINE_DELIVERY_TIME,
        "ZineSettings.autoCover" to Keys.ZINE_AUTO_COVER,
        "ZineSettings.privacyDefault" to Keys.ZINE_PRIVACY_DEFAULT,
        "ZineSettings.stampMode" to Keys.ZINE_STAMP_MODE,
        "ZineSettings.stampTone" to Keys.ZINE_STAMP_TONE,
        "ZineSettings.seasonOverride" to Keys.ZINE_SEASON_OVERRIDE,
        "ZineSettings.customPawFile" to Keys.ZINE_CUSTOM_PAW_AND_DELETE,
        "ZineSettings.customSeasonStamps" to Keys.ZINE_CUSTOM_PAW_AND_DELETE,
        "ZineSettings.customBadgePrompt" to Keys.ZINE_CUSTOM_PAW_AND_DELETE,
        "ZineSettings.modelId" to Keys.ZINE_MODEL_ID,
        "ZineSettings.allowBackgroundCloud" to Keys.ZINE_ALLOW_BACKGROUND_CLOUD,

        // OfflineAsrPrefs
        "OfflineAsrPrefs.enabled" to Keys.VOICE_OFFLINE_ASR_ENABLED,
        "OfflineAsrPrefs.holdToSpeak" to Keys.VOICE_OFFLINE_ASR_HOLD,
        "OfflineAsrPrefs.includeEmotionHint" to Keys.VOICE_OFFLINE_ASR_EMOTION_HINT,
    )

    /** 显式豁免的内部技术/运行时/流水记录字段（不暴露为面向用户的设置项）。 */
    val excludedInternalFields: Map<String, String> = mapOf(
        "StoredSettings.immersiveRoleplaySince" to "发送时按当前会话解析的启用时间，设置目录直接查询会话状态",
        "StoredSettings.tokenCalibrations" to "服务端 usage 自动学习的本地分词校准系数，非用户手调配置",
        "StoredSettings.defaultModeId" to "扮演模式 UI 暂隐，当前保留兼容默认值",
        "StoredSettings.recentStickerIds" to "最近使用贴纸的 LRU 交互缓存",
        "ProviderProfile.modelIds" to "从服务端 /models 拉取的模型列表缓存",
        "ProviderProfile.fetchedContextWindows" to "从服务端 /models 拉取的模型上下文窗口缓存",
        "ProviderProfile.fetchedMaxOutputs" to "从服务端 /models 拉取的模型最大输出缓存",
        "MemoryState.chatSuggestionQueue" to "按会话保存的待审核记忆内容，由记忆库逐条接受或忽略，不是配置项",
        "MemoryState.voiceSuggestionQueue" to "语音通话产生的待审核记忆快照，由记忆库负责审核并清理",
        "MemoryState.archivedGoals" to "用户归档的目标记录，由记忆库恢复或删除，设置提案无权改写",
        "MemoryState.lastError" to "内部错误提示态",
        "MemoryState.undoOperations" to "工具写入撤销收据索引",
        "MemoryState.consolidationUndoEntries" to "记忆整理批量撤销快照",
        "MemoryState.consolidationUndoHistory" to "记忆库近三次可撤回操作历史快照（内部运行时状态）",
        "MemoryState.globalTurnCounter" to "分层记忆活跃度衰减与主动冷迁的单调回合计数（内部运行时状态）",
        "MedicationState.privacyEnabled" to "仅通过本机手势切换，不由设置助手读取或修改",
        "MedicationState.records" to "每日打卡流水数据（非配置项）",
    )

    fun descriptor(key: String): SettingDescriptor? = byKeyMap[key.trim()]

    fun byCategory(category: SettingCategory): List<SettingDescriptor> =
        byCategoryMap[category].orEmpty()

    fun writableDescriptors(): List<SettingDescriptor> =
        all.filter { it.isWritable }

    /**
     * 供模型首轮渐进披露的紧凑目录索引（低 Token 占空，约 600–850 tokens）。
     * 列出 10 大分类及各分类下的 setting keys（带可写/只读/禁写短标记），详情按需用工具查询。
     */
    fun compactCategoryIndexText(): String = buildString {
        appendLine("Fu chat 设置目录索引（共 ${all.size} 项；标记：[L0只读] [L1可逆] [L2影响/费用] [L3禁写仅跳转]）：")
        for (cat in SettingCategory.entries) {
            val items = byCategory(cat)
            append("- ${cat.id} (${cat.titleZh}): ")
            appendLine(
                items.joinToString(", ") { d ->
                    val tag = when (d.riskLevel) {
                        SettingRiskLevel.L0_DIAGNOSTIC -> "L0"
                        SettingRiskLevel.L1_SAFE -> "L1"
                        SettingRiskLevel.L2_IMPACT -> "L2"
                        SettingRiskLevel.L3_FORBIDDEN -> "L3"
                    }
                    "${d.key}[$tag]"
                },
            )
        }
    }.trimEnd()

    /** 将单个描述符序列化为给模型阅读的结构化 JSON（供按需展开）。 */
    fun descriptorDetailJson(descriptor: SettingDescriptor): JsonObject = buildJsonObject {
        put("key", descriptor.key)
        put("category", descriptor.category.id)
        put("title", descriptor.titleZh)
        put("title_en", descriptor.titleEn)
        put("summary", descriptor.summaryZh)
        put("scope", descriptor.scope.name)
        put("supports_conversation_override", descriptor.supportsConversationOverride)
        put("risk_level", descriptor.riskLevel.name)
        put("writable", descriptor.isWritable)
        put("route", descriptor.route.wireName)
        put("route_label", descriptor.route.labelZh)
        if (descriptor.couplingNotesZh.isNotBlank()) put("coupling_notes", descriptor.couplingNotesZh)
        if (descriptor.impactNoteZh.isNotBlank()) put("impact_note", descriptor.impactNoteZh)
        if (descriptor.isConnectivityCritical) put("connectivity_critical", true)
        put("value_spec", valueSpecJson(descriptor.valueSpec))
    }

    private fun valueSpecJson(spec: SettingValueSpec): JsonObject = buildJsonObject {
        when (spec) {
            SettingValueSpec.Bool -> put("type", "boolean")
            is SettingValueSpec.EnumChoice -> {
                put("type", "enum")
                put(
                    "options",
                    buildJsonArray {
                        spec.options.forEach { opt ->
                            add(
                                buildJsonObject {
                                    put("value", opt.value)
                                    put("label", opt.labelZh)
                                },
                            )
                        }
                    },
                )
            }
            is SettingValueSpec.IntRange -> {
                put("type", "int_range")
                put("min", spec.min)
                put("max", spec.max)
                put("step", spec.step)
                if (spec.unit.isNotBlank()) put("unit", spec.unit)
            }
            is SettingValueSpec.FloatRange -> {
                put("type", "float_range")
                put("min", spec.min)
                put("max", spec.max)
                put("step", spec.step)
            }
            is SettingValueSpec.IntSteps -> {
                put("type", "int_steps")
                put(
                    "options",
                    buildJsonArray {
                        spec.values.forEach { opt ->
                            add(
                                buildJsonObject {
                                    put("value", opt.value)
                                    put("label", opt.labelZh)
                                },
                            )
                        }
                    },
                )
            }
            is SettingValueSpec.Text -> {
                put("type", "text")
                put("max_length", spec.maxLength)
                put("allow_blank", spec.allowBlank)
                put("multiline", spec.multiline)
            }
            is SettingValueSpec.DynamicChoice -> {
                put("type", "dynamic_choice")
                put("hint", spec.sourceHint)
            }
            SettingValueSpec.ReadOnly -> put("type", "read_only")
            SettingValueSpec.ActionOnly -> put("type", "action_only_forbidden")
        }
    }
}
