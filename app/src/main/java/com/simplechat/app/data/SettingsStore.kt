package com.simplechat.app.data

import android.content.Context
import com.simplechat.app.balance.withDeepSeekBalanceSharing
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.ProviderKind
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import java.util.UUID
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "simplechat_settings",
)

/** 语言档位（[AppLanguage] 的枚举名）。抽到文件级，供 [readStoredLanguageSync] 共用。 */
private val LANGUAGE_KEY = stringPreferencesKey("language_id")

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

/** 持久化的全局配置。 */
data class StoredSettings(
    val providerId: String = "DEEPSEEK",
    val baseUrl: String = "https://api.deepseek.com",
    val modelId: String = "deepseek-flash",
    val apiKey: String = "",
    val providerProfiles: List<ProviderProfile> = emptyList(),
    val activeProfileId: String = "",
    val reasoningLevelId: String = "OFF",
    val temperature: Float = 1.0f,
    val topP: Float = 1.0f,
    val maxTokens: Int = 0,
    /** 外观：SYSTEM / LIGHT / DARK。 */
    val themeModeId: String = "SYSTEM",
    val coldStartAnimation: Boolean = true,
    val splashBirthday: SplashBirthday? = null,
    /** 主题色：AccentColor.name，见 ui/theme/Theme.kt。 */
    val accentColorId: String = "PERSIMMON",
    /** 字号倍率。 */
    val fontScale: Float = 1.0f,
    /** 字号是否跟随系统辅助功能设置。 */
    val followSystemFont: Boolean = true,
    /** 思考内容是否自动折叠（关闭则默认展开，需手动收起）。 */
    val autoCollapseThinking: Boolean = true,
    /** 是否用 flash 档模型为会话写检索摘要（跨会话检索用同义词也能找到）。 */
    val conversationSummaries: Boolean = true,
    /** 每轮把最近几个其他会话的标题与日期交给模型（默认开启精简 8 条）：让它知道有哪些背景，更常主动查证。 */
    val recentDirectory: Boolean = true,
    /** 上下文工作窗口档位：0 = 自动，-1 = 模型上限，>0 = 手动预设（见 [ContextBudget]）。 */
    val contextCapTokens: Int = ContextBudget.AUTO_CAP,
    /** 估算占用到压缩线后，回复结束时是否自动压缩。 */
    val autoCompact: Boolean = true,
    /** 持久化的 token 估算校准系数（key -> factor，见 [TokenCalibration]）。 */
    val tokenCalibrations: Map<String, Float> = emptyMap(),
    /** 可选的专用压缩模型所属连接 ID（空串 = 使用辅助模型）。 */
    val compactModelProfileId: String = "",
    /** 可选的专用压缩模型 ID（空串 = 使用辅助模型）。 */
    val compactModelId: String = "",
    /** 均为空时只使用官方 DeepSeek Flash，不跟随会话连接。 */
    val auxiliaryProfileId: String = "",
    val auxiliaryModelId: String = "",
    /** 全局压缩摘要风格：`AUTO` / `GENERAL` / `LITERARY`。 */
    val compactionModeId: String = "AUTO",
    /** 新对话默认模式：CREATIVE / ROLEPLAY。 */
    val defaultModeId: String = "CREATIVE",
    /** 界面语言：AppLanguage 的枚举名，见 data/LocaleHelper.kt。 */
    val languageId: String = "SYSTEM",
    /** 余额页里 DeepSeek 的展示币种：DeepSeekCurrencyMode 的枚举名，见 balance/DeepSeekCurrency.kt。 */
    val deepSeekCurrencyId: String = "AUTO",
    /**
     * 协议通道：`AUTO` / `OPENAI` / `ANTHROPIC`。
     *
     * `AUTO` 按端点解析 —— DeepSeek 官方走扩展通道，其余走 OpenAI 兼容（见 `ApiStyle`）。
     */
    val apiStyleId: String = "AUTO",
    /**
     * 智能搜索（联网搜索）开关。
     *
     * 默认**关**：搜索会让这一轮变慢、变贵，而长文创作绝大多数轮次用不上。
     * 与官方 Chat Demo 的默认值一致。
     */
    val webSearch: Boolean = false,
    /**
     * 地区（用于「时间地点提醒」里的地点那一项），自由文本，留空则不填。
     *
     * 不做省/市二级联动：那套 13KB 的数据与三级选择器，收益远小于维护成本，
     * 而提醒里这一项本来就只是给模型一个「用户在哪儿」的粗略印象。
     */
    val locationRegion: String = "",
    /**
     * 朗读音色。
     *
     * - [ttsVoiceName]：系统 TTS 引擎里的 `Voice.name`（机器标识，用来精确选中）。
     *   空串 = 跟随系统默认（按界面语言挑一个本地音色）。
     * - [ttsVoiceLabel]：选中时给用户看的名字（地区 + 是否联网）。**单独存一份**，
     *   因为音色名是 `zh-cn-x-ccc-local` 这种机器 ID，界面不可能现算，而每次进设置页
     *   都去初始化一次 TTS 引擎只为显示一个名字也不划算。
     */
    val ttsVoiceName: String = "",
    val ttsVoiceLabel: String = "",
    val defaultPreferences: String = "",
    /**
     * 助手形象名：统一控制聊天、表情包、手账、视觉设定库、通知与语音通话身份中展示的角色名字。
     * 空串 = 使用内置默认名（字符串资源 `assistant_default_name`）。
     *
     * 详细角色人设与语气由 [globalSystemPrompt] 指定。
     */
    val assistantName: String = "",
    /**
     * 助手头像的版本号：0 = 内置默认头像；> 0 = 用户自选头像（存在 `filesDir/assistant/avatar.png`），
     * 每换一次加一，界面据此重新解码。
     */
    val assistantAvatarVersion: Long = 0L,
    val globalSystemPrompt: String = "",
    /** 沉浸式角色扮演（仅作用于文字聊天）：强化角色一致性与场景延续，隐藏记忆/跨会话引用展示。 */
    val immersiveRoleplay: Boolean = false,
    val assistantStickersEnabled: Boolean = true,
    val recentStickerIds: List<String> = emptyList(),
    /** Android 16 实时活动（超级岛）与流式/生图后台保活。 */
    val liveUpdatesEnabled: Boolean = true,
    /** 豆包实时语音通话在熄屏 / 切应用后保持后台通话。 */
    val backgroundVoiceCallEnabled: Boolean = true,
) {
    val activeProfile: ProviderProfile? get() = providerProfiles.firstOrNull { it.id == activeProfileId }
    val hasKey: Boolean get() = activeProfile?.hasActiveKey ?: apiKey.isNotBlank()
    val offThinkingAsLow: Boolean get() = resolvedApiStyle == ApiStyle.OPENAI && activeProfile?.effectiveOffThinkingAsLow == true
    val offReasoningEffort: String? get() = if (offThinkingAsLow) ProviderProfile.OFF_THINKING_LOW_EFFORT else null

    fun activeCredentials(): GatewayCredentials =
        activeProfile?.credentials() ?: GatewayCredentials.single(apiKey, activeProfileId, baseUrl)

    fun credentialsFor(profileId: String): GatewayCredentials {
        providerProfiles.firstOrNull { it.id == profileId }?.let { return it.credentials() }
        return if (profileId == activeProfileId) GatewayCredentials.single(apiKey, profileId, baseUrl)
        else GatewayCredentials(profileId = profileId, keys = emptyList())
    }

    /** 请求实际使用的协议：扩展通道的服务端工具与 OpenAI 客户端工具分别调度。 */
    val resolvedApiStyle: ApiStyle
        get() = ApiStyle.resolve(
            kind = runCatching { ProviderKind.valueOf(providerId) }.getOrDefault(ProviderKind.DEEPSEEK),
            configuredId = apiStyleId,
            baseUrl = baseUrl,
        )

    /** 不同协议均可开启智能搜索。 */
    val supportsWebSearch: Boolean get() = true

    fun resolvedAssistantName(defaultName: String): String =
        assistantName.trim().ifBlank { defaultName }

    fun resolvedAssistantName(context: Context): String =
        resolvedAssistantName(
            LocaleHelper.localizedContext(context).getString(com.simplechat.app.R.string.assistant_default_name),
        )
}

/**
 * 配置存储（DataStore Preferences）。
 *
 * **API Key 不落明文**：加解密走 [SecretBox]（Android Keystore 里的
 * 不可导出 AES-256 密钥 + AES-GCM），DataStore 里只存密文。
 * 密钥失效时显示未设置；未编辑的密文保留，重新填写密钥可恢复该连接。
 */
class SettingsStore(context: Context, private val preferences: DataStore<Preferences> = context.applicationContext.settingsDataStore) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val publishMutex = Mutex()
    private val launchAppearance = appContext.getSharedPreferences("launch_appearance", Context.MODE_PRIVATE)
    fun launchThemeModeId(): String = launchAppearance.getString("theme", null) ?: Defaults.themeModeId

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

    fun currentOrDefault(): StoredSettings = latest ?: Defaults

    fun resolvedAssistantName(context: Context): String =
        currentOrDefault().resolvedAssistantName(context)

    fun resolvedAssistantNameFlow(context: Context): Flow<String> =
        flow.map { it.resolvedAssistantName(context) }.distinctUntilChanged()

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

    private suspend fun editPrefs(transform: (MutablePreferences) -> Unit): Preferences =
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
            reasoningLevelId = prefs[Keys.REASONING] ?: Defaults.reasoningLevelId,
            temperature = prefs[Keys.TEMPERATURE] ?: Defaults.temperature,
            topP = prefs[Keys.TOP_P] ?: Defaults.topP,
            maxTokens = prefs[Keys.MAX_TOKENS] ?: Defaults.maxTokens,
            themeModeId = prefs[Keys.THEME_MODE] ?: Defaults.themeModeId,
            coldStartAnimation = prefs[Keys.COLD_START_ANIMATION] ?: Defaults.coldStartAnimation,
            splashBirthday = prefs.splashBirthday,
            accentColorId = prefs[Keys.ACCENT_COLOR] ?: Defaults.accentColorId,
            fontScale = prefs[Keys.FONT_SCALE] ?: Defaults.fontScale,
            followSystemFont = prefs[Keys.FOLLOW_SYSTEM_FONT] ?: Defaults.followSystemFont,
            autoCollapseThinking = prefs[Keys.AUTO_COLLAPSE_THINKING] ?: Defaults.autoCollapseThinking,
            conversationSummaries = prefs[Keys.CONVERSATION_SUMMARIES] ?: Defaults.conversationSummaries,
            recentDirectory = prefs[Keys.RECENT_DIRECTORY] ?: Defaults.recentDirectory,
            contextCapTokens = prefs[Keys.CONTEXT_CAP_V2]?.let(ContextBudget::snapCap)
                ?: prefs[Keys.CONTEXT_CAP]?.let(ContextBudget::migrateLegacyCap)
                ?: Defaults.contextCapTokens,
            autoCompact = prefs[Keys.AUTO_COMPACT] ?: Defaults.autoCompact,
            tokenCalibrations = TokenCalibration.decodeMap(prefs[Keys.TOKEN_CALIBRATIONS]),
            compactModelProfileId = prefs[Keys.COMPACT_MODEL_PROFILE_ID].orEmpty(),
            compactModelId = prefs[Keys.COMPACT_MODEL_ID].orEmpty(),
            auxiliaryProfileId = prefs[Keys.AUXILIARY_PROFILE_ID].orEmpty(),
            auxiliaryModelId = prefs[Keys.AUXILIARY_MODEL_ID].orEmpty(),
            compactionModeId = prefs[Keys.COMPACTION_MODE]
                ?.takeIf { it in BranchLabelStore.VALID_COMPACTION_MODES }
                ?: Defaults.compactionModeId,
            defaultModeId = prefs[Keys.DEFAULT_MODE] ?: Defaults.defaultModeId,
            languageId = prefs[LANGUAGE_KEY] ?: Defaults.languageId,
            deepSeekCurrencyId = prefs[Keys.DEEPSEEK_CURRENCY] ?: Defaults.deepSeekCurrencyId,
            apiStyleId = active.apiStyleId,
            webSearch = prefs[Keys.WEB_SEARCH] ?: Defaults.webSearch,
            locationRegion = prefs[Keys.LOCATION] ?: Defaults.locationRegion,
            ttsVoiceName = prefs[Keys.TTS_VOICE] ?: Defaults.ttsVoiceName,
            ttsVoiceLabel = prefs[Keys.TTS_VOICE_LABEL] ?: Defaults.ttsVoiceLabel,
            defaultPreferences = prefs[Keys.DEFAULT_PREFERENCES].orEmpty(),
            assistantName = prefs[Keys.ASSISTANT_NAME].orEmpty(),
            assistantAvatarVersion = prefs[Keys.ASSISTANT_AVATAR_VERSION] ?: 0L,
            globalSystemPrompt = prefs[Keys.GLOBAL_SYSTEM_PROMPT].orEmpty(),
            immersiveRoleplay = prefs[Keys.IMMERSIVE_ROLEPLAY] ?: Defaults.immersiveRoleplay,
            assistantStickersEnabled = prefs[Keys.ASSISTANT_STICKERS] ?: Defaults.assistantStickersEnabled,
            recentStickerIds = prefs[Keys.RECENT_STICKERS]?.split(',').orEmpty(),
            liveUpdatesEnabled = prefs[Keys.LIVE_UPDATES] ?: Defaults.liveUpdatesEnabled,
            backgroundVoiceCallEnabled = prefs[Keys.BACKGROUND_VOICE_CALL] ?: Defaults.backgroundVoiceCallEnabled,
        )
    }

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
        val url = com.simplechat.app.media.MediaApi.secureUrl(baseUrl).trimEnd('/')
        val key = apiKey.trim()
        val model = modelId.trim()
        require(key.isNotEmpty() && key.all { it.code in 33..126 })
        require(model.isNotEmpty() && model.none { it.isISOControl() })
        val name = kind.displayName
        editPrefs { prefs ->
            val state = readProfiles(prefs, requireKeys = true)
            val pristine = state == ProviderProfiles.legacy(Defaults)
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
        editPrefs { prefs ->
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
        editPrefs { prefs ->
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
        editProfiles { state ->
            state.updateActive {
                if (it.baseUrl.trim() == trimmed) {
                    it.copy(baseUrl = trimmed)
                } else {
                    it.copy(
                        baseUrl = trimmed,
                        modelIds = emptyList(),
                        fetchedContextWindows = emptyMap(),
                        fetchedMaxOutputs = emptyMap(),
                    )
                }
            }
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
        editProfiles(replacedKeyIds = setOf(profileId)) { state ->
            state.copy(profiles = state.profiles.map {
                if (it.id == profileId) {
                    it.withConnectionUpdate(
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
            preferences.data.first()[Keys.PROFILES] != null
        }
        if (alreadyMigrated) return
        editPrefs { prefs ->
            if (prefs[Keys.PROFILES] == null) writeProfiles(prefs, readProfiles(prefs, requireKeys = true))
        }
    }

    private suspend fun editProfiles(
        replaceActiveKey: Boolean = false,
        replacedKeyIds: Set<String> = emptySet(),
        transform: (ProviderProfiles) -> ProviderProfiles,
    ) {
        editPrefs { prefs ->
            val state = readProfiles(prefs)
            writeProfiles(prefs, transform(state).clearChangedBalanceGroups(state),
                replacedKeyIds + if (replaceActiveKey) setOf(state.activeId) else emptySet())
        }
    }

    private fun writeProfiles(prefs: MutablePreferences, state: ProviderProfiles, replacedKeyIds: Set<String> = emptySet()) {
        val previous = prefs[Keys.PROFILES]?.let(ProviderProfilesCodec::encryptedProfiles)
            ?: readProfiles(prefs).profiles.map { profile ->
                profile.copy(apiKey = prefs[Keys.API_KEY_ENC] ?: "")
            }.filter { prefs[Keys.API_KEY_ENC] != null }
        val encoded = ProviderProfilesCodec.encode(state.profiles, previous, SecretBox::decrypt,
            replacedKeyIds, SecretBox::encrypt)
        prefs[Keys.PROFILES] = encoded
        prefs[Keys.ACTIVE_PROFILE] = state.activeId
        prefs.remove(Keys.PROVIDER)
        prefs.remove(Keys.BASE_URL)
        prefs.remove(Keys.MODEL)
        prefs.remove(Keys.API_STYLE)
        prefs.remove(Keys.API_KEY)
        prefs.remove(Keys.API_KEY_ENC)
    }

    private fun readProfiles(prefs: Preferences, requireKeys: Boolean = false): ProviderProfiles {
        val encoded = prefs[Keys.PROFILES]
        if (encoded != null) {
            val profiles = ProviderProfilesCodec.decode(encoded, SecretBox::decrypt, requireKeys)
            val activeId = prefs[Keys.ACTIVE_PROFILE]?.takeIf { id -> profiles.any { it.id == id } }
                ?: profiles.first().id
            return ProviderProfiles(profiles, activeId)
        }
        val defaults = Defaults
        val key = readApiKey(prefs)
        check(!requireKeys || prefs[Keys.API_KEY_ENC].isNullOrEmpty() || key.isNotEmpty()) {
            "Unable to decrypt existing API key; saved settings were not changed"
        }
        return ProviderProfiles.legacy(defaults.copy(
            providerId = prefs[Keys.PROVIDER] ?: defaults.providerId,
            baseUrl = prefs[Keys.BASE_URL] ?: defaults.baseUrl,
            modelId = prefs[Keys.MODEL] ?: defaults.modelId,
            apiKey = key,
            apiStyleId = prefs[Keys.API_STYLE] ?: defaults.apiStyleId,
        ))
    }

    suspend fun setReasoningLevel(levelId: String) {
        editPrefs { it[Keys.REASONING] = levelId }
    }

    suspend fun setTemperature(value: Float) {
        editPrefs { it[Keys.TEMPERATURE] = value }
    }

    suspend fun setTopP(value: Float) {
        editPrefs { it[Keys.TOP_P] = value }
    }

    suspend fun setMaxTokens(value: Int) {
        editPrefs { it[Keys.MAX_TOKENS] = value }
    }

    suspend fun setColdStartAnimation(enabled: Boolean) {
        editPrefs { it[Keys.COLD_START_ANIMATION] = enabled }
    }

    suspend fun setSplashBirthday(value: SplashBirthday?) {
        editPrefs { it.setSplashBirthday(value) }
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
            fill(Keys.ASSISTANT_NAME, input.assistantName.trim().take(24), "")
            fill(Keys.GLOBAL_SYSTEM_PROMPT, input.globalSystemPrompt.trim(), "")
            fill(Keys.DEFAULT_PREFERENCES, input.defaultPreferences.trim(), "")
            if (input.themeMode in com.simplechat.app.ui.theme.ThemeMode.entries.map { it.name }) fill(Keys.THEME_MODE, input.themeMode, Defaults.themeModeId)
            if (input.accentColor in com.simplechat.app.ui.theme.AccentColor.entries.map { it.name }) fill(Keys.ACCENT_COLOR, input.accentColor, Defaults.accentColorId)
            if (input.fontScale.isFinite() && input.fontScale in 0.5f..2f) fill(Keys.FONT_SCALE, input.fontScale, Defaults.fontScale)
            fill(Keys.FOLLOW_SYSTEM_FONT, input.followSystemFont, Defaults.followSystemFont)
            fill(Keys.COLD_START_ANIMATION, input.coldStartAnimation, Defaults.coldStartAnimation)
            fill(Keys.LOCATION, normalizeRegion(input.region), "")
            if (Keys.TTS_VOICE !in prefs && input.voice.isNotBlank()) {
                prefs[Keys.TTS_VOICE] = input.voice
                prefs[Keys.TTS_VOICE_LABEL] = input.voiceLabel
                restored++
            }
            if (LANGUAGE_KEY !in prefs && input.language != Defaults.languageId && AppLanguage.entries.any { it.name == input.language }) {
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

    suspend fun setThemeMode(modeId: String) {
        editPrefs { it[Keys.THEME_MODE] = modeId }
    }

    suspend fun setAccentColor(colorId: String) {
        editPrefs { it[Keys.ACCENT_COLOR] = colorId }
    }

    suspend fun setFontScale(scale: Float) {
        editPrefs { it[Keys.FONT_SCALE] = scale }
    }

    suspend fun setFollowSystemFont(follow: Boolean) {
        editPrefs { it[Keys.FOLLOW_SYSTEM_FONT] = follow }
    }

    suspend fun setAutoCollapseThinking(enabled: Boolean) {
        editPrefs { it[Keys.AUTO_COLLAPSE_THINKING] = enabled }
    }

    suspend fun setConversationSummaries(enabled: Boolean) {
        editPrefs { it[Keys.CONVERSATION_SUMMARIES] = enabled }
    }

    suspend fun setContextCap(tokens: Int) {
        editPrefs { it[Keys.CONTEXT_CAP_V2] = ContextBudget.snapCap(tokens) }
    }

    /** 持久化单个模型（或连接+模型键）的 token 估算校准系数。 */
    suspend fun setTokenCalibration(key: String, factor: Float) {
        val cleanKey = key.trim()
        if (cleanKey.isEmpty() || !factor.isFinite() || factor <= 0f) return
        editPrefs { prefs ->
            val next = LinkedHashMap(TokenCalibration.decodeMap(prefs[Keys.TOKEN_CALIBRATIONS]))
            next.remove(cleanKey)
            next[cleanKey] = factor.coerceIn(TokenCalibration.MIN_FACTOR, TokenCalibration.MAX_FACTOR)
            prefs[Keys.TOKEN_CALIBRATIONS] = TokenCalibration.encodeMap(next)
        }
    }

    suspend fun setAuxiliaryModel(profileId: String, modelId: String) {
        editPrefs { prefs ->
            prefs[Keys.AUXILIARY_PROFILE_ID] = profileId
            prefs[Keys.AUXILIARY_MODEL_ID] = modelId
        }
    }

    /** 设置专用压缩模型；任一参数为空白则清除、回到跟随辅助模型。 */
    suspend fun setCompactModel(profileId: String, modelId: String) {
        val cleanProfile = profileId.trim()
        val cleanModel = modelId.trim()
        editPrefs { prefs ->
            if (cleanProfile.isEmpty() || cleanModel.isEmpty()) {
                prefs.remove(Keys.COMPACT_MODEL_PROFILE_ID)
                prefs.remove(Keys.COMPACT_MODEL_ID)
            } else {
                prefs[Keys.COMPACT_MODEL_PROFILE_ID] = cleanProfile
                prefs[Keys.COMPACT_MODEL_ID] = cleanModel
            }
        }
    }

    /** 设置全局压缩摘要风格（`AUTO` / `GENERAL` / `LITERARY`）。 */
    suspend fun setCompactionMode(modeId: String) {
        val normalized = modeId.trim().uppercase()
            .takeIf { it in BranchLabelStore.VALID_COMPACTION_MODES } ?: "AUTO"
        editPrefs { it[Keys.COMPACTION_MODE] = normalized }
    }

    suspend fun setRecentDirectory(enabled: Boolean) {
        editPrefs { it[Keys.RECENT_DIRECTORY] = enabled }
    }

    suspend fun setAutoCompact(enabled: Boolean) {
        editPrefs { it[Keys.AUTO_COMPACT] = enabled }
    }

    suspend fun setDefaultMode(modeId: String) {
        editPrefs { it[Keys.DEFAULT_MODE] = modeId }
    }

    suspend fun setDefaultPreferences(value: String) {
        val trimmed = value.trim()
        editPrefs { prefs ->
            if (trimmed.isEmpty()) {
                prefs.remove(Keys.DEFAULT_PREFERENCES)
            } else {
                prefs[Keys.DEFAULT_PREFERENCES] = trimmed
            }
        }
    }

    suspend fun setLanguage(languageId: String) {
        LocaleHelper.onLanguageChanged(AppLanguage.fromId(languageId))
        editPrefs { it[LANGUAGE_KEY] = languageId }
        LocaleHelper.mirrorLanguage(appContext, languageId)
    }

    suspend fun setDeepSeekCurrency(modeId: String) {
        editPrefs { it[Keys.DEEPSEEK_CURRENCY] = modeId }
    }

    suspend fun setApiStyle(styleId: String, profileId: String? = null) {
        editProfiles { state -> state.updateProfile(profileId ?: state.activeId) { it.copy(apiStyleId = styleId) } }
    }

    suspend fun setWebSearch(enabled: Boolean) {
        editPrefs { it[Keys.WEB_SEARCH] = enabled }
    }

    /** 助手名字；空白即恢复默认名。 */
    suspend fun setAssistantName(name: String) {
        val trimmed = name.trim().take(24)
        editPrefs { prefs ->
            if (trimmed.isEmpty()) prefs.remove(Keys.ASSISTANT_NAME) else prefs[Keys.ASSISTANT_NAME] = trimmed
        }
    }

    suspend fun setAssistantStickersEnabled(enabled: Boolean) {
        editPrefs { it[Keys.ASSISTANT_STICKERS] = enabled }
    }

    suspend fun rememberSticker(id: String) {
        editPrefs { prefs ->
            val previous = prefs[Keys.RECENT_STICKERS]?.split(',').orEmpty()
            prefs[Keys.RECENT_STICKERS] = (listOf(id) + previous.filterNot { it == id }).take(12).joinToString(",")
        }
    }

    suspend fun setGlobalSystemPrompt(value: String) {
        val prompt = value.trim()
        editPrefs { prefs ->
            if (prompt.isEmpty()) prefs.remove(Keys.GLOBAL_SYSTEM_PROMPT) else prefs[Keys.GLOBAL_SYSTEM_PROMPT] = prompt
        }
    }

    suspend fun setImmersiveRoleplay(enabled: Boolean) {
        editPrefs { it[Keys.IMMERSIVE_ROLEPLAY] = enabled }
    }

    /** 助手头像版本：0 = 内置默认；自选头像写好文件后传一个新的正数。 */
    suspend fun setAssistantAvatarVersion(version: Long) {
        editPrefs { prefs ->
            if (version <= 0L) prefs.remove(Keys.ASSISTANT_AVATAR_VERSION) else prefs[Keys.ASSISTANT_AVATAR_VERSION] = version
        }
    }

    suspend fun setLocationRegion(region: String) {
        // 存**洗过**的值：逗号会把时间地点提醒的五个字段挤成六段（见 normalizeRegion）
        editPrefs { it[Keys.LOCATION] = normalizeRegion(region) }
    }

    /** 朗读音色：名字用来精确选中，标签用来在设置页显示（见 [StoredSettings.ttsVoiceName]）。 */
    suspend fun setTtsVoice(name: String, label: String) {
        editPrefs { prefs ->
            if (name.isBlank()) {
                prefs.remove(Keys.TTS_VOICE)
                prefs.remove(Keys.TTS_VOICE_LABEL)
            } else {
                prefs[Keys.TTS_VOICE] = name
                prefs[Keys.TTS_VOICE_LABEL] = label
            }
        }
    }

    suspend fun setLiveUpdatesEnabled(enabled: Boolean) {
        editPrefs { it[Keys.LIVE_UPDATES] = enabled }
    }

    suspend fun setBackgroundVoiceCallEnabled(enabled: Boolean) {
        editPrefs { it[Keys.BACKGROUND_VOICE_CALL] = enabled }
    }

    /** 清空全部配置（「删除所有数据」时一并调用）。 */
    suspend fun clear() {
        editPrefs { it.clear() }
        LocaleHelper.clearMirroredLanguage(appContext)
    }

    /** 读 API Key：优先密文，其次兼容老版本的明文。 */
    private fun readApiKey(prefs: Preferences): String {
        prefs[Keys.API_KEY_ENC]?.takeIf { it.isNotBlank() }?.let { return SecretBox.decrypt(it) }
        return prefs[Keys.API_KEY].orEmpty()
    }

    private companion object {
        val Defaults = StoredSettings()
    }

    private object Keys {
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
        val ASSISTANT_STICKERS = booleanPreferencesKey("assistant_stickers_enabled")
        val RECENT_STICKERS = stringPreferencesKey("recent_stickers")
        val GLOBAL_SYSTEM_PROMPT = stringPreferencesKey("global_system_prompt")
        val IMMERSIVE_ROLEPLAY = booleanPreferencesKey("immersive_roleplay")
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
}
