package com.simplechat.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "simplechat_settings",
)

/** 语言档位（[AppLanguage] 的枚举名）。抽到文件级，供 [readStoredLanguageSync] 共用。 */
internal val LANGUAGE_KEY = stringPreferencesKey("language_id")

/**
 * 同步读语言档位 —— 只为 `attachBaseContext`：那时一切异步入口都还没起来。
 * 优先读极小单键 SharedPreferences 镜像，避免每次冷启阻塞解析整份大 protobuf；
 * 镜像尚不存在时回退 DataStore `runBlocking` 并回填镜像。
 */
internal fun readStoredLanguageSync(context: Context): AppLanguage {
    LocaleHelper.readMirroredLanguage(context)?.let { return it }
    return runCatching {
        runBlocking {
            AppLanguage.fromId(context.settingsDataStore.data.first()[LANGUAGE_KEY])
        }
    }.getOrDefault(AppLanguage.SYSTEM).also { resolved ->
        LocaleHelper.mirrorLanguage(context, resolved.name)
    }
}

internal val DefaultSettings = StoredSettings()

internal object SettingsKeys {
    val PROFILES = stringPreferencesKey("provider_profiles_v1")
    val ACTIVE_PROFILE = stringPreferencesKey("active_provider_profile")
    val PROVIDER = stringPreferencesKey("provider_id")
    val BASE_URL = stringPreferencesKey("base_url")
    val MODEL = stringPreferencesKey("model_id")

    /** API Key 的**密文**（base64）。 */
    val API_KEY_ENC = stringPreferencesKey("api_key_enc")

    /** 历史遗留的明文槽位，只读一次用于迁移，之后不再写入。 */
    val API_KEY = stringPreferencesKey("api_key")
    val REASONING = stringPreferencesKey("reasoning_level")
    val TEMPERATURE = floatPreferencesKey("temperature")
    val TOP_P = floatPreferencesKey("top_p")
    val MAX_TOKENS = intPreferencesKey("max_tokens")
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val COLD_START_ANIMATION = booleanPreferencesKey("cold_start_animation")
    val ACCENT_COLOR = stringPreferencesKey("accent_color")
    val FONT_SCALE = floatPreferencesKey("font_scale")
    val FOLLOW_SYSTEM_FONT = booleanPreferencesKey("follow_system_font")
    val AUTO_COLLAPSE_THINKING = booleanPreferencesKey("auto_collapse_thinking")
    val CONVERSATION_SUMMARIES = booleanPreferencesKey("conversation_summaries")
    val RECENT_DIRECTORY = booleanPreferencesKey("recent_directory")
    val CONTEXT_CAP = intPreferencesKey("context_cap_tokens")
    val CONTEXT_CAP_V2 = intPreferencesKey("context_cap_tokens_v2")
    val AUTO_COMPACT = booleanPreferencesKey("auto_compact")
    val TOKEN_CALIBRATIONS = stringPreferencesKey("token_calibrations_v1")
    val AUXILIARY_PROFILE_ID = stringPreferencesKey("auxiliary_profile_id")
    val AUXILIARY_MODEL_ID = stringPreferencesKey("auxiliary_model_id")
    val COMPACT_MODEL_PROFILE_ID = stringPreferencesKey("compact_model_profile_id")
    val COMPACT_MODEL_ID = stringPreferencesKey("compact_model_id")
    val COMPACTION_MODE = stringPreferencesKey("compaction_mode")
    val DEFAULT_MODE = stringPreferencesKey("default_mode")
    val DEFAULT_PREFERENCES = stringPreferencesKey("default_preferences")
    val ASSISTANT_NAME = stringPreferencesKey("assistant_name")
    val USER_DESCRIPTION = stringPreferencesKey("user_description")
    val ASSISTANT_STICKERS = booleanPreferencesKey("assistant_stickers_enabled")
    val RECENT_STICKERS = stringPreferencesKey("recent_stickers")
    val GLOBAL_SYSTEM_PROMPT = stringPreferencesKey("global_system_prompt")
    val ASSISTANT_AVATAR_VERSION = longPreferencesKey("assistant_avatar_version")
    val API_STYLE = stringPreferencesKey("api_style")
    val DEEPSEEK_CURRENCY = stringPreferencesKey("deepseek_balance_currency")
    val WEB_SEARCH = booleanPreferencesKey("web_search")
    val LOCATION = stringPreferencesKey("location_region")

    /** 朗读音色：机器标识；空 = 系统默认。 */
    val TTS_VOICE = stringPreferencesKey("tts_voice_name")

    /** 朗读音色的人类可读名字（仅用于显示）。 */
    val TTS_VOICE_LABEL = stringPreferencesKey("tts_voice_label")
    val LIVE_UPDATES = booleanPreferencesKey("live_updates_enabled")
    val BACKGROUND_VOICE_CALL = booleanPreferencesKey("background_voice_call_enabled")

}

internal class SettingsPreferences(context: Context, private val preferences: DataStore<Preferences>) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val publishMutex = Mutex()
    private val launchAppearance = appContext.getSharedPreferences("launch_appearance", Context.MODE_PRIVATE)
    fun launchThemeModeId(): String = launchAppearance.getString("theme", null) ?: DefaultSettings.themeModeId

    @Volatile
    private var lastDecodedPrefs: Preferences? = null

    @Volatile
    private var latest: StoredSettings? = null

    private val state = MutableStateFlow<StoredSettings?>(null)

    init {
        scope.launch {
            preferences.data.conflate().collect {
                publishMutex.withLock {
                    publishLocked(preferences.data.first())
                }
            }
        }
    }

    val flow: Flow<StoredSettings> = state.filterNotNull()

    fun currentOrNull(): StoredSettings? = latest

    fun currentOrDefault(): StoredSettings = latest ?: DefaultSettings

    private fun publishLocked(prefs: Preferences): StoredSettings {
        val cachedPrefs = lastDecodedPrefs
        val cachedSettings = latest
        if (cachedPrefs != null && cachedSettings != null && cachedPrefs == prefs) {
            return cachedSettings
        }
        val decoded = mapPrefs(prefs)
        lastDecodedPrefs = prefs
        if (cachedSettings?.themeModeId != decoded.themeModeId && launchThemeModeId() != decoded.themeModeId) {
            launchAppearance.edit().putString("theme", decoded.themeModeId).apply()
        }
        latest = decoded
        state.value = decoded
        return decoded
    }

    suspend fun editPrefs(transform: (MutablePreferences) -> Unit): Preferences =
        withContext(Dispatchers.IO) {
            publishMutex.withLock {
                val updated = preferences.edit(transform)
                publishLocked(updated)
                updated
            }
        }

    private fun mapPrefs(prefs: Preferences): StoredSettings {
        val profiles = readProfiles(prefs)
        val active = profiles.active
        return StoredSettings(
            providerProfiles = profiles.profiles,
            activeProfileId = profiles.activeId,
            providerId = active.providerId,
            baseUrl = active.baseUrl,
            modelId = active.modelId,
            apiKey = active.activeKeys.firstOrNull()?.key.orEmpty(),
            reasoningLevelId = prefs[SettingsKeys.REASONING] ?: DefaultSettings.reasoningLevelId,
            temperature = prefs[SettingsKeys.TEMPERATURE] ?: DefaultSettings.temperature,
            topP = prefs[SettingsKeys.TOP_P] ?: DefaultSettings.topP,
            maxTokens = prefs[SettingsKeys.MAX_TOKENS] ?: DefaultSettings.maxTokens,
            themeModeId = prefs[SettingsKeys.THEME_MODE] ?: DefaultSettings.themeModeId,
            coldStartAnimation = prefs[SettingsKeys.COLD_START_ANIMATION] ?: DefaultSettings.coldStartAnimation,
            splashBirthday = prefs.splashBirthday,
            accentColorId = prefs[SettingsKeys.ACCENT_COLOR] ?: DefaultSettings.accentColorId,
            fontScale = prefs[SettingsKeys.FONT_SCALE] ?: DefaultSettings.fontScale,
            followSystemFont = prefs[SettingsKeys.FOLLOW_SYSTEM_FONT] ?: DefaultSettings.followSystemFont,
            autoCollapseThinking = prefs[SettingsKeys.AUTO_COLLAPSE_THINKING] ?: DefaultSettings.autoCollapseThinking,
            conversationSummaries = prefs[SettingsKeys.CONVERSATION_SUMMARIES] ?: DefaultSettings.conversationSummaries,
            recentDirectory = prefs[SettingsKeys.RECENT_DIRECTORY] ?: DefaultSettings.recentDirectory,
            contextCapTokens = prefs[SettingsKeys.CONTEXT_CAP_V2]?.let(ContextBudget::snapCap)
                ?: prefs[SettingsKeys.CONTEXT_CAP]?.let(ContextBudget::migrateLegacyCap)
                ?: DefaultSettings.contextCapTokens,
            autoCompact = prefs[SettingsKeys.AUTO_COMPACT] ?: DefaultSettings.autoCompact,
            tokenCalibrations = TokenCalibration.decodeMap(prefs[SettingsKeys.TOKEN_CALIBRATIONS]),
            compactModelProfileId = prefs[SettingsKeys.COMPACT_MODEL_PROFILE_ID].orEmpty(),
            compactModelId = prefs[SettingsKeys.COMPACT_MODEL_ID].orEmpty(),
            auxiliaryProfileId = prefs[SettingsKeys.AUXILIARY_PROFILE_ID].orEmpty(),
            auxiliaryModelId = prefs[SettingsKeys.AUXILIARY_MODEL_ID].orEmpty(),
            compactionModeId = prefs[SettingsKeys.COMPACTION_MODE]
                ?.takeIf { it in BranchLabelStore.VALID_COMPACTION_MODES }
                ?: DefaultSettings.compactionModeId,
            defaultModeId = prefs[SettingsKeys.DEFAULT_MODE] ?: DefaultSettings.defaultModeId,
            languageId = prefs[LANGUAGE_KEY] ?: DefaultSettings.languageId,
            deepSeekCurrencyId = prefs[SettingsKeys.DEEPSEEK_CURRENCY] ?: DefaultSettings.deepSeekCurrencyId,
            apiStyleId = active.apiStyleId,
            webSearch = prefs[SettingsKeys.WEB_SEARCH] ?: DefaultSettings.webSearch,
            locationRegion = prefs[SettingsKeys.LOCATION] ?: DefaultSettings.locationRegion,
            ttsVoiceName = prefs[SettingsKeys.TTS_VOICE] ?: DefaultSettings.ttsVoiceName,
            ttsVoiceLabel = prefs[SettingsKeys.TTS_VOICE_LABEL] ?: DefaultSettings.ttsVoiceLabel,
            defaultPreferences = prefs[SettingsKeys.DEFAULT_PREFERENCES].orEmpty(),
            assistantName = prefs[SettingsKeys.ASSISTANT_NAME].orEmpty(),
            userDescription = prefs[SettingsKeys.USER_DESCRIPTION].orEmpty(),
            assistantAvatarVersion = prefs[SettingsKeys.ASSISTANT_AVATAR_VERSION] ?: 0L,
            globalSystemPrompt = prefs[SettingsKeys.GLOBAL_SYSTEM_PROMPT].orEmpty(),
            assistantStickersEnabled = prefs[SettingsKeys.ASSISTANT_STICKERS] ?: DefaultSettings.assistantStickersEnabled,
            recentStickerIds = prefs[SettingsKeys.RECENT_STICKERS]?.split(',').orEmpty(),
            liveUpdatesEnabled = prefs[SettingsKeys.LIVE_UPDATES] ?: DefaultSettings.liveUpdatesEnabled,
            backgroundVoiceCallEnabled = prefs[SettingsKeys.BACKGROUND_VOICE_CALL] ?: DefaultSettings.backgroundVoiceCallEnabled,
        )
    }

    internal suspend fun restorePersonalPreferences(input: BackupPersonalAssets): Int {
        var restored = 0
        var restoredLanguage: String? = null
        editPrefs { prefs ->
            fun <T : Any> fill(key: Preferences.Key<T>, value: T, default: T) {
                if (key !in prefs && value != default) {
                    prefs[key] = value
                    restored++
                }
            }
            fill(SettingsKeys.ASSISTANT_NAME, input.assistantName.trim().take(24), "")
            fill(SettingsKeys.USER_DESCRIPTION, input.userDescription.trim(), "")
            fill(SettingsKeys.GLOBAL_SYSTEM_PROMPT, input.globalSystemPrompt.trim(), "")
            fill(SettingsKeys.DEFAULT_PREFERENCES, input.defaultPreferences.trim(), "")
            if (input.themeMode in com.simplechat.app.settings.ThemeMode.entries.map { it.name }) fill(SettingsKeys.THEME_MODE, input.themeMode, DefaultSettings.themeModeId)
            if (input.accentColor in com.simplechat.app.settings.AccentColor.entries.map { it.name }) fill(SettingsKeys.ACCENT_COLOR, input.accentColor, DefaultSettings.accentColorId)
            if (input.fontScale.isFinite() && input.fontScale in 0.5f..2f) fill(SettingsKeys.FONT_SCALE, input.fontScale, DefaultSettings.fontScale)
            fill(SettingsKeys.FOLLOW_SYSTEM_FONT, input.followSystemFont, DefaultSettings.followSystemFont)
            fill(SettingsKeys.COLD_START_ANIMATION, input.coldStartAnimation, DefaultSettings.coldStartAnimation)
            fill(SettingsKeys.LOCATION, normalizeRegion(input.region), "")
            if (SettingsKeys.TTS_VOICE !in prefs && input.voice.isNotBlank()) {
                prefs[SettingsKeys.TTS_VOICE] = input.voice
                prefs[SettingsKeys.TTS_VOICE_LABEL] = input.voiceLabel
                restored++
            }
            if (LANGUAGE_KEY !in prefs && input.language != DefaultSettings.languageId && AppLanguage.entries.any { it.name == input.language }) {
                prefs[LANGUAGE_KEY] = input.language
                restoredLanguage = input.language
                restored++
            }
        }
        restoredLanguage?.let {
            LocaleHelper.onLanguageChanged(AppLanguage.fromId(it))
            LocaleHelper.mirrorLanguage(appContext, it)
        }
        return restored
    }

}

internal fun writeProfiles(prefs: MutablePreferences, state: ProviderProfiles, replacedKeyIds: Set<String> = emptySet()) {
    val previous = prefs[SettingsKeys.PROFILES]?.let(ProviderProfilesCodec::encryptedProfiles)
        ?: readProfiles(prefs).profiles.map { profile ->
            profile.copy(apiKey = prefs[SettingsKeys.API_KEY_ENC] ?: "")
        }.filter { prefs[SettingsKeys.API_KEY_ENC] != null }
    val encoded = ProviderProfilesCodec.encode(state.profiles, previous, SecretBox::decrypt,
        replacedKeyIds, SecretBox::encrypt)
    prefs[SettingsKeys.PROFILES] = encoded
    prefs[SettingsKeys.ACTIVE_PROFILE] = state.activeId
    prefs.remove(SettingsKeys.PROVIDER)
    prefs.remove(SettingsKeys.BASE_URL)
    prefs.remove(SettingsKeys.MODEL)
    prefs.remove(SettingsKeys.API_STYLE)
    prefs.remove(SettingsKeys.API_KEY)
    prefs.remove(SettingsKeys.API_KEY_ENC)
}

internal fun readProfiles(prefs: Preferences, requireKeys: Boolean = false): ProviderProfiles {
    val encoded = prefs[SettingsKeys.PROFILES]
    if (encoded != null) {
        val profiles = ProviderProfilesCodec.decode(encoded, SecretBox::decrypt, requireKeys)
        val activeId = prefs[SettingsKeys.ACTIVE_PROFILE]?.takeIf { id -> profiles.any { it.id == id } }
            ?: profiles.first().id
        return ProviderProfiles(profiles, activeId)
    }
    val defaults = DefaultSettings
    val key = readApiKey(prefs)
    check(!requireKeys || prefs[SettingsKeys.API_KEY_ENC].isNullOrEmpty() || key.isNotEmpty()) {
        "Unable to decrypt existing API key; saved settings were not changed"
    }
    return ProviderProfiles.legacy(defaults.copy(
        providerId = prefs[SettingsKeys.PROVIDER] ?: defaults.providerId,
        baseUrl = prefs[SettingsKeys.BASE_URL] ?: defaults.baseUrl,
        modelId = prefs[SettingsKeys.MODEL] ?: defaults.modelId,
        apiKey = key,
        apiStyleId = prefs[SettingsKeys.API_STYLE] ?: defaults.apiStyleId,
    ))
}

/** 读 API Key：优先密文，其次兼容老版本的明文。 */
private fun readApiKey(prefs: Preferences): String {
    prefs[SettingsKeys.API_KEY_ENC]?.takeIf { it.isNotBlank() }?.let { return SecretBox.decrypt(it) }
    return prefs[SettingsKeys.API_KEY].orEmpty()
}
