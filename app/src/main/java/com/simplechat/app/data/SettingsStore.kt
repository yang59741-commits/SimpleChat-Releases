package com.simplechat.app.data

import android.content.Context
import com.simplechat.app.balance.withDeepSeekBalanceSharing
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.changesLocalOrigin
import com.simplechat.app.net.chatBaseUrl
import com.simplechat.app.net.isLocalGateway
import androidx.datastore.core.DataStore
import java.util.UUID
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * 配置存储（DataStore Preferences）。
 *
 * **API Key 不落明文**：加解密走 [SecretBox]（Android Keystore 里的
 * 不可导出 AES-256 密钥 + AES-GCM），DataStore 里只存密文。
 * 密钥失效时显示未设置；未编辑的密文保留，重新填写密钥可恢复该连接。
 */
class SettingsStore(context: Context, private val preferences: DataStore<Preferences> = context.applicationContext.settingsDataStore) {

    private val appContext = context.applicationContext
    private val storage = SettingsPreferences(appContext, preferences)

    val flow: Flow<StoredSettings> get() = storage.flow

    fun launchThemeModeId(): String = storage.launchThemeModeId()
    fun currentOrNull(): StoredSettings? = storage.currentOrNull()
    fun currentOrDefault(): StoredSettings = storage.currentOrDefault()

    fun resolvedAssistantName(context: Context): String =
        currentOrDefault().resolvedAssistantName(context)

    fun resolvedAssistantNameFlow(context: Context): Flow<String> =
        flow.map { it.resolvedAssistantName(context) }.distinctUntilChanged()

    suspend fun addProfile(name: String, kind: ProviderKind): String {
        val id = UUID.randomUUID().toString()
        editProfiles { state ->
            state.copy(profiles = state.profiles + ProviderProfile(
                id, name.trim().ifBlank { kind.name }, kind.name,
                kind.defaultBaseUrl, kind.defaultModel, "",
            ), activeId = id)
        }
        return id
    }

    /** Commit once so a failed key encryption never activates a half-configured connection. */
    internal suspend fun createQuickProfile(
        kind: ProviderKind,
        baseUrl: String,
        apiKey: String,
        modelId: String,
        models: List<com.simplechat.app.net.RemoteModelInfo> = emptyList(),
    ) {
        val url = chatBaseUrl(baseUrl, NetworkRouting.flow.first().allowLanHttp).trimEnd('/')
        val key = apiKey.trim()
        val model = modelId.trim()
        require((key.isNotEmpty() || isLocalGateway(url)) && key.all { it.code in 33..126 })
        require(model.isNotEmpty() && model.none { it.isISOControl() })
        val name = kind.displayName
        storage.editPrefs { prefs ->
            val state = readProfiles(prefs, requireKeys = true)
            val pristine = state == ProviderProfiles.legacy(DefaultSettings)
            val existing = if (pristine) emptyList() else state.profiles
            val id = if (pristine) state.activeId else UUID.randomUUID().toString()
            val title = generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name $it" }
                .first { candidate -> existing.none { it.name == candidate } }
            val profile = ProviderProfile(
                id, title, kind.name, url, model, key,
                modelIds = models.map { it.id }.distinct(),
                fetchedContextWindows = models.mapNotNull { m -> m.contextWindow?.takeIf { it > 0 }?.let { m.id to it } }.toMap(),
                fetchedMaxOutputs = models.mapNotNull { m -> m.maxOutputTokens?.takeIf { it > 0 }?.let { m.id to it } }.toMap(),
            )
            writeProfiles(prefs, ProviderProfiles(existing + profile, id))
        }
    }

    suspend fun selectProfile(id: String, modelId: String? = null) {
        editProfiles { it.select(id, modelId) }
    }

    suspend fun renameProfile(id: String, name: String) {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "Connection name cannot be empty" }
        editProfiles { state -> state.copy(profiles = state.profiles.map {
            if (it.id == id) it.copy(name = trimmed) else it
        }) }
    }

    suspend fun removeProfile(id: String) {
        editProfiles { it.remove(id) }
    }

    suspend fun setDeepSeekBalanceShared(currentId: String, otherId: String, shared: Boolean) {
        editProfiles { state ->
            state.copy(profiles = state.profiles.withDeepSeekBalanceSharing(currentId, otherId, shared))
        }
    }

    suspend fun setProfileModels(
        id: String,
        modelIds: List<String>,
        fetchedWindows: Map<String, Int> = emptyMap(),
        fetchedMaxOutputs: Map<String, Int> = emptyMap(),
    ) {
        val cleanIds = modelIds.asSequence().map(String::trim).filter(String::isNotEmpty).distinct().toList()
        val cleanIdSet = cleanIds.toHashSet()
        val cleanWindows = fetchedWindows.filter { (k, v) -> k.isNotBlank() && v > 0 }
        val cleanMaxOutputs = fetchedMaxOutputs.filter { (k, v) -> k.isNotBlank() && v > 0 }
        editProfiles { state -> state.copy(profiles = state.profiles.map {
            if (it.id != id) it
            else it.copy(
                modelIds = cleanIds,
                fetchedContextWindows = if (cleanWindows.isNotEmpty()) {
                    it.fetchedContextWindows.filterKeys { k -> k in cleanIdSet || k in it.customModelIds } + cleanWindows
                } else {
                    it.fetchedContextWindows
                },
                fetchedMaxOutputs = if (cleanMaxOutputs.isNotEmpty()) {
                    it.fetchedMaxOutputs.filterKeys { k -> k in cleanIdSet || k in it.customModelIds } + cleanMaxOutputs
                } else {
                    it.fetchedMaxOutputs
                },
            )
        }) }
    }

    suspend fun updateProfileKeys(
        profileId: String,
        keys: List<GatewayKeyEntry>,
        strategy: GatewayKeyStrategy? = null,
    ) {
        editProfiles(replacedKeyIds = setOf(profileId)) { state ->
            state.copy(profiles = state.profiles.map {
                if (it.id == profileId) it.withKeys(keys, strategy) else it
            })
        }
    }

    suspend fun setProfileKeyStrategy(profileId: String, strategy: GatewayKeyStrategy) {
        editProfiles { state ->
            state.copy(profiles = state.profiles.map {
                if (it.id == profileId) it.copy(keyStrategy = strategy) else it
            })
        }
    }

    suspend fun setProfileShowInPicker(profileId: String, show: Boolean) {
        editProfiles { state ->
            state.copy(profiles = state.profiles.map {
                if (it.id == profileId) it.copy(showInModelPicker = show) else it
            })
        }
    }

    suspend fun setProfileModelVisibility(
        profileId: String,
        mode: ModelVisibilityMode,
        hiddenModelIds: Set<String>,
        visibleModelIds: List<String>,
    ) {
        editProfiles { state ->
            state.copy(profiles = state.profiles.map {
                if (it.id == profileId) it.withModelVisibility(mode, hiddenModelIds, visibleModelIds) else it
            })
        }
    }

    suspend fun toggleModelVisibility(profileId: String, modelId: String, visible: Boolean) {
        if (modelId.isBlank()) return
        editProfiles { state ->
            state.copy(profiles = state.profiles.map {
                if (it.id == profileId) it.withToggledModelVisibility(modelId, visible) else it
            })
        }
    }

    suspend fun toggleModelPinned(profileId: String, modelId: String) {
        if (modelId.isBlank()) return
        editProfiles { state ->
            state.copy(profiles = state.profiles.map {
                if (it.id == profileId) it.withToggledModelPinned(modelId) else it
            })
        }
    }

    suspend fun addCustomModel(profileId: String, modelId: String) {
        if (modelId.isBlank()) return
        editProfiles { state ->
            state.copy(profiles = state.profiles.map {
                if (it.id == profileId) it.withAddedCustomModel(modelId) else it
            })
        }
    }

    suspend fun removeCustomModel(profileId: String, modelId: String) {
        if (modelId.isBlank()) return
        editProfiles { state ->
            state.copy(profiles = state.profiles.map {
                if (it.id == profileId) it.withRemovedCustomModel(modelId) else it
            })
        }
    }

    suspend fun batchSetModelsVisible(profileId: String, modelIds: Collection<String>, visible: Boolean) {
        if (modelIds.none { it.isNotBlank() }) return
        editProfiles { state ->
            state.copy(profiles = state.profiles.map {
                if (it.id == profileId) it.withBatchModelsVisible(modelIds, visible) else it
            })
        }
    }

    /** 手动覆盖某个模型是否支持思考；[enabled] 为 null 即清除覆盖、回到能力表。 */
    suspend fun setModelThinking(profileId: String, modelId: String, enabled: Boolean?) {
        editProfiles { state -> state.copy(profiles = state.profiles.map {
            if (it.id != profileId) it
            else it.copy(thinkingOverrides = if (enabled == null) it.thinkingOverrides - modelId
                else it.thinkingOverrides + (modelId to enabled))
        }) }
    }

    /** 手动覆盖某个模型的上下文窗口；[window] 为 null 或 ≤ 0 即清除覆盖。 */
    suspend fun setModelContextWindow(profileId: String, modelId: String, window: Int?) {
        val cleanWindow = window?.takeIf { it > 0 }
        editProfiles { state -> state.copy(profiles = state.profiles.map {
            if (it.id != profileId) it
            else it.copy(contextWindowOverrides = if (cleanWindow == null) it.contextWindowOverrides - modelId
                else it.contextWindowOverrides + (modelId to cleanWindow))
        }) }
    }

    /** 手动覆盖某个模型的最大输出 token；[maxOutput] 为 null 或 ≤ 0 即清除覆盖。 */
    suspend fun setModelMaxOutput(profileId: String, modelId: String, maxOutput: Int?) {
        val cleanMaxOutput = maxOutput?.takeIf { it > 0 }
        editProfiles { state -> state.copy(profiles = state.profiles.map {
            if (it.id != profileId) it
            else it.copy(maxOutputOverrides = if (cleanMaxOutput == null) it.maxOutputOverrides - modelId
                else it.maxOutputOverrides + (modelId to cleanMaxOutput))
        }) }
    }

    /** 设置某个服务商在关闭思考时是否统一改发 `reasoning_effort = "low"`。 */
    suspend fun setProfileOffThinkingAsLow(profileId: String, enabled: Boolean?) {
        editProfiles { state -> state.copy(profiles = state.profiles.map {
            if (it.id != profileId) it else it.copy(offThinkingAsLow = enabled)
        }) }
    }

    suspend fun setProvider(kind: ProviderKind) {
        storage.editPrefs { prefs ->
            val state = readProfiles(prefs)
            val changed = state.active.providerId != kind.name
            val next = state.updateActive {
                it.withProviderChange(
                    providerId = kind.name,
                    baseUrl = kind.defaultBaseUrl,
                    modelId = kind.defaultModel.ifBlank { it.modelId },
                )
            }
            writeProfiles(prefs, next.clearChangedBalanceGroups(state), if (changed) setOf(state.activeId) else emptySet())
        }
    }

    suspend fun setProvider(providerId: String, baseUrl: String, modelId: String) {
        storage.editPrefs { prefs ->
            val state = readProfiles(prefs)
            val changed = state.active.providerId != providerId
            val next = state.updateActive {
                it.withProviderChange(providerId = providerId, baseUrl = baseUrl, modelId = modelId)
            }
            writeProfiles(prefs, next.clearChangedBalanceGroups(state), if (changed) setOf(state.activeId) else emptySet())
        }
    }

    suspend fun setBaseUrl(baseUrl: String) {
        val trimmed = baseUrl.trim()
        if (trimmed.isNotEmpty()) chatBaseUrl(trimmed, NetworkRouting.flow.first().allowLanHttp)
        storage.editPrefs { prefs ->
            val state = readProfiles(prefs)
            val active = state.active
            val reset = changesLocalOrigin(active.effectiveBaseUrl, trimmed.ifBlank { active.kind.defaultBaseUrl })
            val next = state.updateActive {
                if (it.baseUrl.trim() == trimmed) {
                    it.copy(baseUrl = trimmed)
                } else {
                    it.copy(
                        baseUrl = trimmed,
                        apiKey = if (reset) "" else it.apiKey,
                        apiKeys = if (reset) emptyList() else it.apiKeys,
                        modelIds = emptyList(),
                        fetchedContextWindows = emptyMap(),
                        fetchedMaxOutputs = emptyMap(),
                    )
                }
            }
            writeProfiles(prefs, next.clearChangedBalanceGroups(state), if (reset) setOf(state.activeId) else emptySet())
        }
    }

    suspend fun setModel(modelId: String) {
        editProfiles { state -> state.updateActive { it.copy(modelId = modelId) } }
    }

    internal suspend fun restoreProfileModel(profileId: String, modelId: String, previousActiveProfileId: String?) {
        editProfiles { state ->
            val restored = state.updateProfile(profileId) { it.copy(modelId = modelId) }
            if (previousActiveProfileId == null) restored else restored.select(previousActiveProfileId)
        }
    }

    suspend fun setApiKey(apiKey: String) {
        editProfiles(replaceActiveKey = true) { state ->
            state.updateActive { it.withPrimaryApiKey(apiKey) }
        }
    }

    suspend fun saveProfileConnection(
        profileId: String,
        baseUrl: String,
        apiKey: String,
        modelId: String,
        extraApiKeys: List<String>? = null,
    ) {
        if (baseUrl.isNotBlank()) chatBaseUrl(baseUrl, NetworkRouting.flow.first().allowLanHttp)
        editProfiles(replacedKeyIds = setOf(profileId)) { state ->
            state.copy(profiles = state.profiles.map {
                if (it.id == profileId) {
                    val reset = changesLocalOrigin(it.effectiveBaseUrl, baseUrl.ifBlank { it.kind.defaultBaseUrl })
                    val target = if (reset) it.copy(apiKey = "", apiKeys = emptyList()) else it
                    target.withConnectionUpdate(
                        baseUrl = baseUrl,
                        apiKey = apiKey,
                        modelId = modelId,
                        extraApiKeys = extraApiKeys,
                    )
                } else it
            })
        }
    }

    /** Converts legacy connection settings atomically; encryption failure leaves old values intact. */
    suspend fun migrateLegacyApiKey() {
        val alreadyMigrated = withContext(Dispatchers.IO) {
            preferences.data.first()[SettingsKeys.PROFILES] != null
        }
        if (alreadyMigrated) return
        storage.editPrefs { prefs ->
            if (prefs[SettingsKeys.PROFILES] == null) writeProfiles(prefs, readProfiles(prefs, requireKeys = true))
        }
    }

    private suspend fun editProfiles(
        replaceActiveKey: Boolean = false,
        replacedKeyIds: Set<String> = emptySet(),
        transform: (ProviderProfiles) -> ProviderProfiles,
    ) {
        storage.editPrefs { prefs ->
            val state = readProfiles(prefs)
            writeProfiles(prefs, transform(state).clearChangedBalanceGroups(state),
                replacedKeyIds + if (replaceActiveKey) setOf(state.activeId) else emptySet())
        }
    }

    suspend fun setReasoningLevel(levelId: String) {
        storage.editPrefs { it[SettingsKeys.REASONING] = levelId }
    }

    suspend fun setTemperature(value: Float) {
        storage.editPrefs { it[SettingsKeys.TEMPERATURE] = value }
    }

    suspend fun setTopP(value: Float) {
        storage.editPrefs { it[SettingsKeys.TOP_P] = value }
    }

    suspend fun setMaxTokens(value: Int) {
        storage.editPrefs { it[SettingsKeys.MAX_TOKENS] = value }
    }

    suspend fun setColdStartAnimation(enabled: Boolean) {
        storage.editPrefs { it[SettingsKeys.COLD_START_ANIMATION] = enabled }
    }

    suspend fun setSplashBirthday(value: SplashBirthday?) {
        storage.editPrefs { it.setSplashBirthday(value) }
    }

    internal suspend fun restorePersonalPreferences(input: BackupPersonalAssets): Int =
        storage.restorePersonalPreferences(input)

    suspend fun setThemeMode(modeId: String) {
        storage.editPrefs { it[SettingsKeys.THEME_MODE] = modeId }
    }

    suspend fun setAccentColor(colorId: String) {
        storage.editPrefs { it[SettingsKeys.ACCENT_COLOR] = colorId }
    }

    suspend fun setFontScale(scale: Float) {
        storage.editPrefs { it[SettingsKeys.FONT_SCALE] = scale }
    }

    suspend fun setFollowSystemFont(follow: Boolean) {
        storage.editPrefs { it[SettingsKeys.FOLLOW_SYSTEM_FONT] = follow }
    }

    suspend fun setAutoCollapseThinking(enabled: Boolean) {
        storage.editPrefs { it[SettingsKeys.AUTO_COLLAPSE_THINKING] = enabled }
    }

    suspend fun setConversationSummaries(enabled: Boolean) {
        storage.editPrefs { it[SettingsKeys.CONVERSATION_SUMMARIES] = enabled }
    }

    suspend fun setContextCap(tokens: Int) {
        storage.editPrefs { it[SettingsKeys.CONTEXT_CAP_V2] = ContextBudget.snapCap(tokens) }
    }

    /** 持久化单个模型（或连接+模型键）的 token 估算校准系数。 */
    suspend fun setTokenCalibration(key: String, factor: Float) {
        val cleanKey = key.trim()
        if (cleanKey.isEmpty() || !factor.isFinite() || factor <= 0f) return
        storage.editPrefs { prefs ->
            val next = LinkedHashMap(TokenCalibration.decodeMap(prefs[SettingsKeys.TOKEN_CALIBRATIONS]))
            next.remove(cleanKey)
            next[cleanKey] = factor.coerceIn(TokenCalibration.MIN_FACTOR, TokenCalibration.MAX_FACTOR)
            prefs[SettingsKeys.TOKEN_CALIBRATIONS] = TokenCalibration.encodeMap(next)
        }
    }

    suspend fun setAuxiliaryModel(profileId: String, modelId: String) {
        storage.editPrefs { prefs ->
            prefs[SettingsKeys.AUXILIARY_PROFILE_ID] = profileId
            prefs[SettingsKeys.AUXILIARY_MODEL_ID] = modelId
        }
    }

    /** 设置专用压缩模型；任一参数为空白则清除、回到跟随辅助模型。 */
    suspend fun setCompactModel(profileId: String, modelId: String) {
        val cleanProfile = profileId.trim()
        val cleanModel = modelId.trim()
        storage.editPrefs { prefs ->
            if (cleanProfile.isEmpty() || cleanModel.isEmpty()) {
                prefs.remove(SettingsKeys.COMPACT_MODEL_PROFILE_ID)
                prefs.remove(SettingsKeys.COMPACT_MODEL_ID)
            } else {
                prefs[SettingsKeys.COMPACT_MODEL_PROFILE_ID] = cleanProfile
                prefs[SettingsKeys.COMPACT_MODEL_ID] = cleanModel
            }
        }
    }

    /** 设置全局压缩摘要风格（`AUTO` / `GENERAL` / `LITERARY`）。 */
    suspend fun setCompactionMode(modeId: String) {
        val normalized = modeId.trim().uppercase()
            .takeIf { it in BranchLabelStore.VALID_COMPACTION_MODES } ?: "AUTO"
        storage.editPrefs { it[SettingsKeys.COMPACTION_MODE] = normalized }
    }

    suspend fun setRecentDirectory(enabled: Boolean) {
        storage.editPrefs { it[SettingsKeys.RECENT_DIRECTORY] = enabled }
    }

    suspend fun setAutoCompact(enabled: Boolean) {
        storage.editPrefs { it[SettingsKeys.AUTO_COMPACT] = enabled }
    }

    suspend fun setDefaultMode(modeId: String) {
        storage.editPrefs { it[SettingsKeys.DEFAULT_MODE] = modeId }
    }

    suspend fun setDefaultPreferences(value: String) {
        val trimmed = value.trim()
        storage.editPrefs { prefs ->
            if (trimmed.isEmpty()) {
                prefs.remove(SettingsKeys.DEFAULT_PREFERENCES)
            } else {
                prefs[SettingsKeys.DEFAULT_PREFERENCES] = trimmed
            }
        }
    }

    suspend fun setLanguage(languageId: String) {
        LocaleHelper.onLanguageChanged(AppLanguage.fromId(languageId))
        storage.editPrefs { it[LANGUAGE_KEY] = languageId }
        LocaleHelper.mirrorLanguage(appContext, languageId)
    }

    suspend fun setDeepSeekCurrency(modeId: String) {
        storage.editPrefs { it[SettingsKeys.DEEPSEEK_CURRENCY] = modeId }
    }

    suspend fun setApiStyle(styleId: String, profileId: String? = null) {
        editProfiles { state -> state.updateProfile(profileId ?: state.activeId) { it.copy(apiStyleId = styleId) } }
    }

    suspend fun setWebSearch(enabled: Boolean) {
        storage.editPrefs { it[SettingsKeys.WEB_SEARCH] = enabled }
    }

    suspend fun setUserDescription(value: String) {
        val description = value.trim()
        storage.editPrefs { prefs ->
            if (description.isEmpty()) prefs.remove(SettingsKeys.USER_DESCRIPTION)
            else prefs[SettingsKeys.USER_DESCRIPTION] = description
        }
    }

    /** 助手名字；空白即恢复默认名。 */
    suspend fun setAssistantName(name: String) {
        val trimmed = name.trim().take(24)
        storage.editPrefs { prefs ->
            if (trimmed.isEmpty()) prefs.remove(SettingsKeys.ASSISTANT_NAME) else prefs[SettingsKeys.ASSISTANT_NAME] = trimmed
        }
    }

    suspend fun setAssistantStickersEnabled(enabled: Boolean) {
        storage.editPrefs { it[SettingsKeys.ASSISTANT_STICKERS] = enabled }
    }

    suspend fun rememberSticker(id: String) {
        storage.editPrefs { prefs ->
            val previous = prefs[SettingsKeys.RECENT_STICKERS]?.split(',').orEmpty()
            prefs[SettingsKeys.RECENT_STICKERS] = (listOf(id) + previous.filterNot { it == id }).take(12).joinToString(",")
        }
    }

    suspend fun setGlobalSystemPrompt(value: String) {
        val prompt = value.trim()
        storage.editPrefs { prefs ->
            if (prompt.isEmpty()) prefs.remove(SettingsKeys.GLOBAL_SYSTEM_PROMPT) else prefs[SettingsKeys.GLOBAL_SYSTEM_PROMPT] = prompt
        }
    }

    /** 助手头像版本：0 = 内置默认；自选头像写好文件后传一个新的正数。 */
    suspend fun setAssistantAvatarVersion(version: Long) {
        storage.editPrefs { prefs ->
            if (version <= 0L) prefs.remove(SettingsKeys.ASSISTANT_AVATAR_VERSION) else prefs[SettingsKeys.ASSISTANT_AVATAR_VERSION] = version
        }
    }

    suspend fun setLocationRegion(region: String) {
        // 存**洗过**的值：逗号会把时间地点提醒的五个字段挤成六段（见 normalizeRegion）
        storage.editPrefs { it[SettingsKeys.LOCATION] = normalizeRegion(region) }
    }

    /** 朗读音色：名字用来精确选中，标签用来在设置页显示（见 [StoredSettings.ttsVoiceName]）。 */
    suspend fun setTtsVoice(name: String, label: String) {
        storage.editPrefs { prefs ->
            if (name.isBlank()) {
                prefs.remove(SettingsKeys.TTS_VOICE)
                prefs.remove(SettingsKeys.TTS_VOICE_LABEL)
            } else {
                prefs[SettingsKeys.TTS_VOICE] = name
                prefs[SettingsKeys.TTS_VOICE_LABEL] = label
            }
        }
    }

    suspend fun setLiveUpdatesEnabled(enabled: Boolean) {
        storage.editPrefs { it[SettingsKeys.LIVE_UPDATES] = enabled }
    }

    suspend fun setBackgroundVoiceCallEnabled(enabled: Boolean) {
        storage.editPrefs { it[SettingsKeys.BACKGROUND_VOICE_CALL] = enabled }
    }

    /** 清空全部配置（「删除所有数据」时一并调用）。 */
    suspend fun clear() {
        storage.editPrefs { it.clear() }
        LocaleHelper.clearMirroredLanguage(appContext)
    }
}
