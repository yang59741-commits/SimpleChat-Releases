package com.simplechat.app.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.simplechat.app.R
import com.simplechat.app.data.AppText
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.ContextBudget
import com.simplechat.app.data.Res
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.userMessage
import com.simplechat.app.data.withConnection
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun partialModelFetchHint(requestCount: Int, failures: List<String>) = AppText.of(
    R.string.models_fetch_partial, requestCount - failures.size, failures.size, failures.joinToString("\n"),
)

/** 全局连接与会话锁在这里合并。对话级提示词和预设保存前先固定目标会话。 */
internal class ChatSettingsController(private val chat: ChatSession) {
    private val currentConversationId get() = chat.currentConversationId
    private val repository = chat.repository
    private val settingsStore = chat.settingsStore
    private val branchLabelStore = chat.branchLabelStore

    /** 当前会话是否启用「记住本会话模型」锁定。 */
    var conversationModelLocked by mutableStateOf(false)
        private set

    var presets by mutableStateOf<List<Preset>>(emptyList())
        private set

    var settings by mutableStateOf(
        ConversationSettings(
            model = ModelCatalog.find(ProviderKind.DEEPSEEK, ProviderKind.DEEPSEEK.defaultModel),
        ),
    )
        private set

    var models by mutableStateOf(ModelCatalog.knownModels(ProviderKind.DEEPSEEK))
        private set

    var modelGroups by mutableStateOf<List<ProviderModelGroup>>(emptyList())
        private set
    var activeProfileId by mutableStateOf("")
        private set
    var offThinkingAsLow by mutableStateOf(false)
        private set
    var selectingModel by mutableStateOf(false)
        private set
    var modelSelectionJob: Job? = null
        private set

    val canSelectModel: Boolean
        get() = canSelectChatModel(
            isStreaming = chat.isStreaming,
            compacting = chat.compaction.compacting,
            submitting = chat.generation.submitting || chat.generation.sendJob?.isActive == true,
            selectingModel = selectingModel,
        )

    /**
     * 用户选择的朗读音色（空 = 系统默认）。
     *
     * 单独开一个状态而不是把整个 `StoredSettings` 暴露出去：界面只需要这一个值，
     * 而 `stored` 里带着 API Key 等敏感字段。设置里换音色 → 流回来 → 朗读立即生效。
     */
    var ttsVoiceName by mutableStateOf("")
        private set

    /**
     * 实际生效的协议通道。
     *
     * 由「配置的档位 + 端点」共同决定（见 `ApiStyle.resolve`）：
     * `AUTO` 时 DeepSeek 官方走扩展通道（能拿到搜索 / 引用 / 服务端标题），
     * 其余端点走 OpenAI 兼容。
     */
    var apiStyle by mutableStateOf(ApiStyle.ANTHROPIC)
        private set

    fun originalFilePolicy() = OriginalFilePolicy(stored.baseUrl.ifBlank { providerKind.defaultBaseUrl })

    fun originalFileError(attachments: List<Attachment>): String? =
        originalFileProblem(attachments, stored.baseUrl.ifBlank { providerKind.defaultBaseUrl })
            ?.let { Res.get(it) }

    /**
     * 当前通道能不能联网搜索 —— 它决定**要不要显示**那个开关。
     *
     * 具体搜索入口由 prepareReplyWebSearch 根据本轮指令、通道和专用密钥决定。
     */
    val supportsWebSearch: Boolean get() = true

    /** 智能搜索开关：本轮启用当前通道对应的搜索服务。 */
    var webSearch by mutableStateOf(false)
        private set

    /**
     * 思考内容是否在**正文开始时自动收起**（全局显示设置）。
     *
     * 语义定案见 `TODO.md`：开着 → 正文一出现就收成一行「已深度思考 · N 秒」；
     * 关掉 → 全文保持展开，想收自己点。**只影响定稿后的初态与自动收起**，
     * 流式期间的尾巴模式（只看最后几行）与它无关。
     */
    var autoCollapseThinking by mutableStateOf(true)
        private set

    /** 切换智能搜索（输入栏那个开关）。立即落库，下次启动保持。 */
    fun toggleWebSearch() {
        // 通道不支持时不该有入口；这里再挡一道，避免其它路径把它打开
        if (!supportsWebSearch) return
        val next = !webSearch
        webSearch = next
        chat.scope.launch { settingsStore.setWebSearch(next) }
    }

    var refreshingModels by mutableStateOf(false)
        private set

    var modelHint by mutableStateOf<String?>(null)
        private set

    /** 会话级设置（补充提示词 / 预设勾选）的防抖落库任务。 */
    private var settingsPersistJob: Job? = null

    var globalSettings = StoredSettings()
        private set
    var stored by mutableStateOf(globalSettings)
        private set
    fun speechSettingsFor(message: UiMessage): StoredSettings? {
        // 无效的会话锁不能退回全局服务商。没有锁时，换模型重写的回复沿用原连接。
        val connection = settingsForConversation(currentConversationId) ?: return null
        if (conversationModelLocked) return connection
        val profileId = branchLabelStore?.replyProfile(message.id) ?: return connection
        if (profileId == connection.activeProfileId) return connection
        val profile = connection.providerProfiles.firstOrNull { it.id == profileId } ?: return null
        return connection.withConnection(profile, message.model ?: profile.modelId)
    }

    val initialSettingsReady = CompletableDeferred<Unit>()

    var assistantStickersEnabled by mutableStateOf(true)
        private set

    val immersiveRoleplay get() = stored.immersiveRoleplay

    val providerKind: ProviderKind
        get() = runCatching { ProviderKind.valueOf(stored.providerId) }
            .getOrDefault(ProviderKind.DEEPSEEK)

    /** 切换模式不重新套用模型或采样设置，进行中的请求仍持有发送时的快照。 */
    fun refreshImmersiveRoleplay() {
        val since = currentConversationId?.let { branchLabelStore?.immersiveRoleplaySince(it) }
        if (since != stored.immersiveRoleplaySince) stored = stored.copy(immersiveRoleplaySince = since)
    }

    fun observeSettings() {
        branchLabelStore?.let { store ->
            chat.scope.launch {
                // 导入备份也可能为当前已打开的会话恢复沉浸模式。
                store.immersiveRoleplayChanges.collect { refreshImmersiveRoleplay() }
            }
        }
        var lastAppliedSettings = settingsStore.currentOrNull()?.also { initial ->
            applyStored(initial)
            initialSettingsReady.complete(Unit)
        }
        chat.scope.launch {
            settingsStore.flow.collect { value ->
                if (value != lastAppliedSettings) {
                    lastAppliedSettings = value
                    applyStored(value)
                }
                initialSettingsReady.complete(Unit)
            }
        }
    }

    fun observePresets() {
        chat.scope.launch {
            repository.observePresets().collect { presets = it }
        }
    }

    fun defaultsForConversation(id: String?): StoredSettings {
        val since = id?.let { branchLabelStore?.immersiveRoleplaySince(it) }
        return if (since == null) globalSettings else globalSettings.copy(immersiveRoleplaySince = since)
    }

    fun settingsForConversation(id: String?): StoredSettings? {
        val base = defaultsForConversation(id)
        val lock = id?.let { branchLabelStore?.modelLockFor(it) } ?: return base
        val profile = base.providerProfiles.firstOrNull { it.id == lock.profileId } ?: return null
        return base.withConnection(profile, lock.modelId)
    }

    private fun applyStored(global: StoredSettings) {
        val previousCompactModel = globalSettings.compactModelProfileId to globalSettings.compactModelId
        globalSettings = global
        chat.context.restoreCalibration(global.tokenCalibrations)
        if (previousCompactModel != (global.compactModelProfileId to global.compactModelId)) {
            chat.compaction.clearCooldowns()
        }
        val lock = currentConversationId?.let { branchLabelStore?.modelLockFor(it) }
        conversationModelLocked = lock != null
        val value = settingsForConversation(currentConversationId) ?: defaultsForConversation(currentConversationId)
        stored = value
        val kind = runCatching { ProviderKind.valueOf(value.providerId) }
            .getOrDefault(ProviderKind.DEEPSEEK)
        if (activeProfileId != value.activeProfileId) {
            modelHint = null
        }
        activeProfileId = value.activeProfileId
        offThinkingAsLow = value.offThinkingAsLow
        modelGroups = pickerModelGroups(
            profiles = value.providerProfiles,
            activeProfileId = activeProfileId,
            lockedProfileId = lock?.profileId,
            lockedModelId = lock?.modelId,
        )
        models = modelGroups.firstOrNull { it.profileId == activeProfileId }?.models
            ?: ModelCatalog.knownModels(kind)
        apiStyle = ApiStyle.resolve(kind, value.apiStyleId, value.baseUrl)
        webSearch = value.webSearch
        assistantStickersEnabled = value.assistantStickersEnabled
        chat.memory.setRecentDirectory(value.recentDirectory)
        chat.context.applyLimits(value, global)
        autoCollapseThinking = value.autoCollapseThinking
        ttsVoiceName = value.ttsVoiceName
        val resolvedModel = ModelCatalog.find(kind, value.modelId).let { found ->
            value.activeProfile?.applyOverrides(found) ?: found
        }
        settings = settings.copy(
            model = resolvedModel,
            reasoningLevel = runCatching { ReasoningLevel.valueOf(value.reasoningLevelId) }
                .getOrDefault(ReasoningLevel.OFF),
            temperature = value.temperature,
            topP = value.topP,
            maxTokens = ContextBudget.effectiveMaxOutputTokens(
                resolvedModel,
                value.maxTokens.takeIf { it > 0 },
            ),
            defaultPreferences = value.defaultPreferences,
            globalSystemPrompt = value.globalSystemPrompt,
        )
    }

    fun applyConversationLock() = applyStored(globalSettings)

    fun restoreConversation(mode: ConversationMode, prompt: String, presetIds: List<String>) {
        settings = settings.copy(mode = mode, systemPrompt = prompt, enabledPresetIds = presetIds)
    }

    fun clearConversationPrompt() {
        settings = settings.copy(systemPrompt = "")
    }

    /** 设置助手在外部变更了单会话锁模型、标题、补充提示词或预设后，即时同步当前会话态。 */
    fun refreshAfterExternalSettingsMutation() {
        applyStored(settingsStore.currentOrNull() ?: globalSettings)
        val convId = currentConversationId ?: return
        chat.scope.launch {
            val refreshed = withContext(Dispatchers.IO) {
                val conv = repository.findConversation(convId)
                val presets = repository.getEnabledPresetIds(convId)
                conv to presets
            }
            if (currentConversationId != convId) return@launch
            val (conv, presets) = refreshed
            if (conv != null) {
                chat.conversations.syncTitle(conv.title)
                settings = settings.copy(
                    systemPrompt = conv.systemPrompt.orEmpty(),
                    enabledPresetIds = presets,
                )
            }
        }
    }

    fun selectModel(profileId: String, model: ModelInfo) {
        if (!canSelectModel) return
        selectingModel = true
        modelSelectionJob = chat.scope.launch {
            try {
                val convId = currentConversationId
                if (convId != null && conversationModelLocked) {
                    branchLabelStore?.setConversationModelLock(convId, profileId, model.id)
                    applyStored(globalSettings)
                } else {
                    settingsStore.selectProfile(profileId, model.id)
                    applyStored(settingsStore.flow.first())
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                chat.banner = error.userMessage()
            } finally {
                selectingModel = false
            }
        }
    }

    /** 开关「记住本会话模型」：开启后下次重进本会话自动切回锁定的服务商与模型。 */
    fun toggleConversationModelLock() {
        val convId = currentConversationId ?: return
        val store = branchLabelStore ?: return
        if (conversationModelLocked) {
            store.clearConversationModelLock(convId)
            applyStored(globalSettings)
        } else {
            val profileId = activeProfileId.ifBlank { stored.activeProfileId }
            val modelId = settings.model.id
            if (profileId.isNotBlank() && modelId.isNotBlank()) {
                store.setConversationModelLock(convId, profileId, modelId)
                applyStored(globalSettings)
            }
        }
    }

    /** 手动声明当前模型是否支持思考（能力表不认识的模型默认不支持，滑块会置灰）。 */
    fun setCurrentModelThinking(enabled: Boolean) {
        val profileId = activeProfileId
        val modelId = settings.model.id
        if (profileId.isBlank() || modelId.isBlank()) return
        chat.scope.launch {
            try {
                settingsStore.setModelThinking(profileId, modelId, enabled)
                applyStored(settingsStore.flow.first())
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                chat.banner = error.userMessage()
            }
        }
    }

    /** 手动覆写当前模型的上下文窗口；`window == null` 清除覆写、恢复元数据或内置目录。 */
    fun setCurrentModelWindowOverride(window: Int?) {
        val profileId = activeProfileId
        val modelId = settings.model.id
        if (profileId.isBlank() || modelId.isBlank()) return
        chat.scope.launch {
            try {
                settingsStore.setModelContextWindow(profileId, modelId, window)
                applyStored(settingsStore.flow.first())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                chat.banner = error.userMessage()
            }
        }
    }

    /** 手动覆写当前模型的最大输出 token；`maxOutput == null` 清除覆写。 */
    fun setCurrentModelMaxOutputOverride(maxOutput: Int?) {
        val profileId = activeProfileId
        val modelId = settings.model.id
        if (profileId.isBlank() || modelId.isBlank()) return
        chat.scope.launch {
            try {
                settingsStore.setModelMaxOutput(profileId, modelId, maxOutput)
                applyStored(settingsStore.flow.first())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                chat.banner = error.userMessage()
            }
        }
    }

    fun updateSettings(next: ConversationSettings) {
        val previous = settings
        val effectiveMax = ContextBudget.effectiveMaxOutputTokens(next.model, next.maxTokens)
        val normalizedNext = next.copy(
            maxTokens = effectiveMax,
            defaultPreferences = previous.defaultPreferences,
            globalSystemPrompt = previous.globalSystemPrompt,
        )
        settings = normalizedNext
        val lockedId = currentConversationId.takeIf { conversationModelLocked }
        if (lockedId != null && normalizedNext.model.id != previous.model.id) {
            branchLabelStore?.setConversationModelLock(lockedId, activeProfileId, normalizedNext.model.id)
            applyStored(globalSettings)
        }
        chat.scope.launch {
            if (lockedId == null && normalizedNext.model.id != previous.model.id) {
                settingsStore.setModel(normalizedNext.model.id)
            }
            if (normalizedNext.reasoningLevel != previous.reasoningLevel) {
                settingsStore.setReasoningLevel(normalizedNext.reasoningLevel.name)
            }
            if (normalizedNext.temperature != previous.temperature) settingsStore.setTemperature(normalizedNext.temperature)
            if (normalizedNext.topP != previous.topP) settingsStore.setTopP(normalizedNext.topP)
            if (next.maxTokens != previous.maxTokens) settingsStore.setMaxTokens(effectiveMax ?: 0)
        }

        /*
         * 会话级的项（补充提示词 / 预设勾选）要落到**这个会话**上。
         *
         * 补充提示词是逐字输入的，不能每敲一个字写一次库 —— 做成防抖：
         * 停手 400ms 后写一次最新的。
         *
         * 值在**进入协程前**就取好：中途切了会话的话，`settings` 已经变成
         * 另一个会话的内容，那时再读就会把 A 的设置写进 B。
         */
        val conversationId = currentConversationId
        if (conversationId != null &&
            (next.systemPrompt != previous.systemPrompt ||
                next.enabledPresetIds != previous.enabledPresetIds)
        ) {
            val prompt = next.systemPrompt
            val presetIds = next.enabledPresetIds
            settingsPersistJob?.cancel()
            settingsPersistJob = chat.scope.launch {
                delay(SETTINGS_PERSIST_DEBOUNCE_MS)
                repository.setConversationSettings(conversationId, prompt, presetIds)
            }
        }
    }

    fun refreshModels() {
        if (refreshingModels) return
        refreshingModels = true
        modelHint = null
        val profiles = stored.providerProfiles
        chat.scope.launch {
            try {
                var count = 0
                val failures = mutableListOf<String>()
                val requests = profiles.filter {
                    it.effectiveBaseUrl.isNotBlank() && (it.hasActiveKey || !it.kind.modelListNeedsAuth)
                }.map { profile ->
                    profile to async {
                        chat.chatApi.fetchModelMetadata(profile.effectiveBaseUrl, profile.credentials(),
                            ApiStyle.resolve(profile.kind, profile.apiStyleId, profile.effectiveBaseUrl))
                    }
                }
                for ((profile, request) in requests) {
                    request.await()
                        .onSuccess { list ->
                            val ids = list.map { it.id }
                            val windows = list.mapNotNull { m -> m.contextWindow?.takeIf { it > 0 }?.let { m.id to it } }.toMap()
                            val maxOutputs = list.mapNotNull { m -> m.maxOutputTokens?.takeIf { it > 0 }?.let { m.id to it } }.toMap()
                            val current = settingsStore.flow.first().providerProfiles.firstOrNull { it.id == profile.id }
                            if (current?.baseUrl == profile.baseUrl && current.effectiveKeys == profile.effectiveKeys &&
                                current.apiStyleId == profile.apiStyleId && current.providerId == profile.providerId
                            ) {
                                settingsStore.setProfileModels(profile.id, ids, windows, maxOutputs)
                                count += ids.size
                            } else {
                                failures += "${profile.name} · ${Res.get(R.string.service_connection_changed)}"
                            }
                        }
                        .onFailure { error -> failures += "${profile.name}: ${error.userMessage()}" }
                }
                modelHint = when {
                    requests.isEmpty() -> Res.get(R.string.service_directory_missing)
                    failures.isEmpty() -> Res.get(R.string.models_fetched, count)
                    else -> partialModelFetchHint(requests.size, failures).resolve()
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                modelHint = Res.get(R.string.models_fetch_failed, error.userMessage())
            } finally {
                refreshingModels = false
            }
        }
    }
}

/**
 * 会话级设置的落库防抖。
 *
 * 补充提示词是**逐字输入**的，改一次写一次库没必要；
 * 停手 400ms 再写，既跟得上手感也不会把主线程拖住。
 */
private const val SETTINGS_PERSIST_DEBOUNCE_MS = 400L
