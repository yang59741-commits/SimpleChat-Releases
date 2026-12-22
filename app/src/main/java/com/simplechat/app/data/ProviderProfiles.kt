package com.simplechat.app.data

import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun StoredSettings.withConnection(profile: ProviderProfile, modelId: String): StoredSettings = copy(
    activeProfileId = profile.id,
    providerId = profile.providerId,
    baseUrl = profile.baseUrl,
    modelId = modelId,
    apiKey = if (profile.hasActiveKey) profile.primaryApiKey else "",
    apiStyleId = profile.apiStyleId,
)

@Serializable
enum class GatewayKeyStrategy {
    PRIORITY_FAILOVER,
    STICKY_FAILOVER,
    ROUND_ROBIN,
}

@Serializable
data class GatewayKeyEntry(
    val id: String,
    val label: String = "",
    val key: String,
    val enabled: Boolean = true,
    val addedAt: Long = 0L,
)

data class GatewayCredentials(
    val profileId: String,
    val keys: List<GatewayKeyEntry>,
    val strategy: GatewayKeyStrategy = GatewayKeyStrategy.PRIORITY_FAILOVER,
    val retryFirstKeyOnly: Boolean = false,
) {
    val activeKeys: List<GatewayKeyEntry>
        get() = keys.filter { it.enabled && it.key.isNotBlank() }

    val primaryKey: String
        get() = activeKeys.firstOrNull()?.key
            ?: keys.firstOrNull { it.key.isNotBlank() }?.key.orEmpty()

    companion object {
        fun single(apiKey: String, profileId: String = "", baseUrl: String = ""): GatewayCredentials {
            val trimmed = apiKey.trim()
            return GatewayCredentials(
                profileId = profileId,
                keys = if (trimmed.isEmpty()) {
                    emptyList()
                } else {
                    listOf(GatewayKeyEntry(id = ProviderProfile.LEGACY_KEY_ID, key = trimmed))
                },
                strategy = GatewayKeyStrategy.PRIORITY_FAILOVER,
                retryFirstKeyOnly = isMaomaoChatConnection("", baseUrl),
            )
        }
    }
}

// 聊天重试和等待动画共用此判断。中转地址不改变模型思考默认值或封面服务的连接选择。
internal fun isMaomaoChatConnection(name: String, baseUrl: String): Boolean =
    ProviderProfile.isMaomaoProfile(name, baseUrl)

@Serializable
enum class ModelVisibilityMode {
    EXCLUDE_HIDDEN,
    ONLY_SELECTED,
}

@Serializable
data class ProviderProfile(
    val id: String,
    val name: String,
    val providerId: String,
    val baseUrl: String,
    val modelId: String,
    val apiKey: String,
    val apiStyleId: String = "AUTO",
    val modelIds: List<String> = emptyList(),
    /**
     * 用户手动覆盖的「是否支持思考」，键为模型 id。
     *
     * 能力表只认识少数模型，其余（自定义端点、OpenCode Go 的非 DeepSeek 模型）默认不支持思考，
     * 滑块会被置灰；这里让用户按模型强制打开（或关闭）。没有记录 = 按能力表。
     */
    val thinkingOverrides: Map<String, Boolean> = emptyMap(),
    /**
     * 关闭思考时是否统一改发 `reasoning_effort = "low"`（且不发送 `thinking.type = "disabled"`）。
     *
     * 适用于猫猫站（Monetwl）等包含无「彻底关闭思考」模式模型的聚合端点。
     * null = 自动判断（猫猫站默认开启，其余服务商默认关闭）。
     */
    val offThinkingAsLow: Boolean? = null,
    /** 拉取 `/models` 时服务端返回的模型上下文窗口元数据（`modelId -> contextWindow`）。 */
    val fetchedContextWindows: Map<String, Int> = emptyMap(),
    /** 拉取 `/models` 时服务端返回的模型最大输出 token 元数据（`modelId -> maxOutputTokens`）。 */
    val fetchedMaxOutputs: Map<String, Int> = emptyMap(),
    /** 用户手动覆盖的模型上下文窗口（`modelId -> contextWindow`），优先级高于拉取元数据与内置目录。 */
    val contextWindowOverrides: Map<String, Int> = emptyMap(),
    /** 用户手动覆盖的模型最大输出 token（`modelId -> maxOutputTokens`）。 */
    val maxOutputOverrides: Map<String, Int> = emptyMap(),
    /** 多密钥池；为空时由 [effectiveKeys] 兼容回落到单槽 [apiKey]。 */
    val apiKeys: List<GatewayKeyEntry> = emptyList(),
    /** 多密钥调度策略。 */
    val keyStrategy: GatewayKeyStrategy = GatewayKeyStrategy.PRIORITY_FAILOVER,
    /** 模型可见性筛选模式：默认排除隐藏，或仅展示已选。 */
    val modelVisibilityMode: ModelVisibilityMode = ModelVisibilityMode.EXCLUDE_HIDDEN,
    /** [ModelVisibilityMode.EXCLUDE_HIDDEN] 模式下被隐藏的模型 ID 集合。 */
    val hiddenModelIds: Set<String> = emptySet(),
    /** [ModelVisibilityMode.ONLY_SELECTED] 模式下允许展示的模型 ID 列表。 */
    val visibleModelIds: List<String> = emptyList(),
    /** 用户手动添加的模型 ID，刷新远程 `/models` 时始终保留。 */
    val customModelIds: List<String> = emptyList(),
    /** 置顶模型 ID 列表，在选择器中按此顺序排在前面。 */
    val pinnedModelIds: List<String> = emptyList(),
    /** 该服务商是否出现在聊天模型选择器中。 */
    val showInModelPicker: Boolean = true,
    /** 本机手动指定的 DeepSeek 余额分组，只存分组标识。 */
    val deepSeekBalanceGroup: String? = null,
) {
    val kind: ProviderKind
        get() = runCatching { ProviderKind.valueOf(providerId) }.getOrDefault(ProviderKind.CUSTOM)
    val effectiveBaseUrl: String get() = baseUrl.ifBlank { kind.defaultBaseUrl }

    val effectiveKeys: List<GatewayKeyEntry>
        get() = when {
            apiKeys.isNotEmpty() -> apiKeys
            apiKey.isNotBlank() -> listOf(GatewayKeyEntry(id = LEGACY_KEY_ID, key = apiKey))
            else -> emptyList()
        }

    val activeKeys: List<GatewayKeyEntry>
        get() = effectiveKeys.filter { it.enabled && it.key.isNotBlank() }

    val primaryApiKey: String
        get() = activeKeys.firstOrNull()?.key
            ?: effectiveKeys.firstOrNull { it.key.isNotBlank() }?.key.orEmpty()

    val hasActiveKey: Boolean get() = activeKeys.isNotEmpty()

    fun credentials(): GatewayCredentials = GatewayCredentials(
        id, effectiveKeys, keyStrategy, retryFirstKeyOnly = isMaomaoChatConnection(name, effectiveBaseUrl),
    )

    val effectiveOffThinkingAsLow: Boolean
        get() = offThinkingAsLow ?: isMaomaoProfile(name = name, baseUrl = effectiveBaseUrl)

    val offReasoningEffort: String?
        get() = if (effectiveOffThinkingAsLow) OFF_THINKING_LOW_EFFORT else null

    /** 把拉取到的元数据与用户的手动覆盖叠加到能力表给出的 [baseModel] 上。 */
    fun applyOverrides(baseModel: ModelInfo): ModelInfo {
        val model = ModelCatalog.forEndpoint(baseModel, effectiveBaseUrl)
        val thinking = thinkingOverrides[model.id] ?: model.supportsThinking
        val manualWindow = contextWindowOverrides[model.id]?.takeIf { it > 0 }
        val fetchedWindow = fetchedContextWindows[model.id]?.takeIf { it > 0 }
        val resolvedWindow = manualWindow ?: fetchedWindow ?: model.contextWindow
        val resolvedKnown = manualWindow != null || fetchedWindow != null || model.isKnownWindow
        val resolvedMaxOutput = maxOutputOverrides[model.id]?.takeIf { it > 0 }
            ?: fetchedMaxOutputs[model.id]?.takeIf { it > 0 }
            ?: model.maxOutputTokens
        return if (
            thinking == model.supportsThinking &&
            resolvedWindow == model.contextWindow &&
            resolvedKnown == model.isKnownWindow &&
            resolvedMaxOutput == model.maxOutputTokens
        ) {
            model
        } else {
            model.copy(
                supportsThinking = thinking,
                contextWindow = resolvedWindow,
                maxOutputTokens = resolvedMaxOutput,
                isKnownWindow = resolvedKnown,
            )
        }
    }

    /** 合并远程/预设目录、用户自定义模型及当前选中模型，去重并应用能力覆盖。 */
    fun catalogModels(): List<ModelInfo> {
        val seen = LinkedHashSet<String>()
        val result = ArrayList<ModelInfo>()
        fun append(model: ModelInfo) {
            if (model.id.isNotBlank() && seen.add(model.id)) {
                result += applyOverrides(model)
            }
        }
        ModelCatalog.merge(kind, modelIds).forEach(::append)
        customModelIds.forEach { rawId ->
            val cleanId = rawId.trim()
            if (cleanId.isNotEmpty() && cleanId !in seen) {
                append(ModelCatalog.find(kind, cleanId))
            }
        }
        val currentId = modelId.trim()
        if (currentId.isNotEmpty() && currentId !in seen) {
            append(ModelCatalog.find(kind, currentId))
        }
        return result
    }

    fun isModelVisible(id: String): Boolean = when (modelVisibilityMode) {
        ModelVisibilityMode.EXCLUDE_HIDDEN -> id !in hiddenModelIds
        ModelVisibilityMode.ONLY_SELECTED -> id in visibleModelIds
    }

    /** 按可见性过滤并按 [pinnedModelIds] 置顶排序；目录非空时保底至少保留一个模型。 */
    fun pickerModels(alwaysIncludeId: String? = null): List<ModelInfo> {
        val catalog = catalogModels()
        if (catalog.isEmpty()) return emptyList()
        val requiredId = alwaysIncludeId?.trim()?.takeIf { it.isNotEmpty() }
        val filtered = catalog.filter { model ->
            isModelVisible(model.id) || (requiredId != null && model.id == requiredId)
        }
        val kept = if (filtered.isNotEmpty()) {
            filtered
        } else {
            val currentId = modelId.trim()
            val fallback = catalog.firstOrNull { it.id == currentId } ?: catalog.first()
            listOf(fallback)
        }
        if (pinnedModelIds.isEmpty()) return kept
        val pinRank = LinkedHashMap<String, Int>(pinnedModelIds.size)
        pinnedModelIds.forEach { rawPinned ->
            val pinnedId = rawPinned.trim()
            if (pinnedId.isNotEmpty() && pinnedId !in pinRank) {
                pinRank[pinnedId] = pinRank.size
            }
        }
        if (pinRank.isEmpty()) return kept
        val pinned = ArrayList<ModelInfo>()
        val unpinned = ArrayList<ModelInfo>(kept.size)
        for (model in kept) {
            if (model.id in pinRank) pinned += model else unpinned += model
        }
        if (pinned.isEmpty()) return kept
        pinned.sortBy { pinRank.getValue(it.id) }
        return pinned + unpinned
    }

    internal fun withPrimaryApiKey(
        rawKey: String,
        nowMs: Long = System.currentTimeMillis(),
        idGenerator: () -> String = { UUID.randomUUID().toString() },
    ): ProviderProfile {
        val trimmed = rawKey.trim()
        val current = effectiveKeys
        if (trimmed.isEmpty()) {
            if (apiKeys.isEmpty()) return copy(apiKey = "")
            val activeIdx = apiKeys.indexOfFirst { it.enabled && it.key.isNotBlank() }
            if (activeIdx < 0) return copy(apiKey = "")
            val remaining = apiKeys.filterIndexed { index, _ -> index != activeIdx }
            val nextActive = remaining.firstOrNull { it.enabled && it.key.isNotBlank() }?.key.orEmpty()
            return copy(apiKey = nextActive, apiKeys = remaining)
        }
        val activeIdx = current.indexOfFirst { it.enabled && it.key.isNotBlank() }
        if (activeIdx >= 0 && current[activeIdx].key == trimmed && apiKeys.isNotEmpty() && apiKey == trimmed) {
            return this
        }
        val existingMatchIdx = current.indexOfFirst { it.key == trimmed }
        val updatedKeys = when {
            existingMatchIdx >= 0 -> {
                val matched = current[existingMatchIdx].copy(enabled = true)
                when {
                    activeIdx < 0 -> listOf(matched) + current.filterIndexed { i, _ -> i != existingMatchIdx }
                    existingMatchIdx == activeIdx -> current.mapIndexed { i, e -> if (i == activeIdx) matched else e }
                    else -> {
                        val withoutMatch = current.filterIndexed { i, _ -> i != existingMatchIdx }
                        val insertAt = if (existingMatchIdx < activeIdx) activeIdx - 1 else activeIdx
                        withoutMatch.mapIndexed { i, e -> if (i == insertAt) matched else e }
                    }
                }
            }
            activeIdx >= 0 -> current.mapIndexed { i, entry ->
                if (i == activeIdx) entry.copy(key = trimmed, enabled = true) else entry
            }
            else -> listOf(
                GatewayKeyEntry(id = idGenerator(), key = trimmed, enabled = true, addedAt = nowMs),
            ) + current
        }
        val syncedPrimary = updatedKeys.firstOrNull { it.enabled && it.key.isNotBlank() }?.key.orEmpty()
        return copy(apiKey = syncedPrimary, apiKeys = updatedKeys)
    }

    internal fun withKeys(
        keys: List<GatewayKeyEntry>,
        strategy: GatewayKeyStrategy? = null,
        idGenerator: () -> String = { UUID.randomUUID().toString() },
    ): ProviderProfile {
        val seenIds = HashSet<String>()
        val seenKeys = HashSet<String>()
        val cleanKeys = ArrayList<GatewayKeyEntry>(keys.size)
        for (entry in keys) {
            val trimmedKey = entry.key.trim()
            if (trimmedKey.isEmpty() || !seenKeys.add(trimmedKey)) continue
            val rawId = entry.id.trim()
            val resolvedId = if (rawId.isNotEmpty() && seenIds.add(rawId)) {
                rawId
            } else {
                var generated = idGenerator()
                while (!seenIds.add(generated)) generated = idGenerator()
                generated
            }
            cleanKeys += entry.copy(
                id = resolvedId,
                label = entry.label.trim(),
                key = trimmedKey,
            )
        }
        val syncedPrimary = cleanKeys.firstOrNull { it.enabled && it.key.isNotBlank() }?.key.orEmpty()
        return copy(
            apiKey = syncedPrimary,
            apiKeys = cleanKeys,
            keyStrategy = strategy ?: keyStrategy,
        )
    }

    internal fun withConnectionUpdate(
        baseUrl: String,
        apiKey: String,
        modelId: String,
        extraApiKeys: List<String>? = null,
        nowMs: Long = System.currentTimeMillis(),
        idGenerator: () -> String = { UUID.randomUUID().toString() },
    ): ProviderProfile {
        val cleanBaseUrl = baseUrl.trim()
        val cleanModelId = modelId.trim()
        val cleanExtraKeys = extraApiKeys.orEmpty()
            .asSequence()
            .map(String::trim)
            .filter { token -> token.isNotEmpty() && token.all { it.code in 33..126 } }
            .distinct()
            .toList()
        val urlChanged = this.baseUrl.trim() != cleanBaseUrl
        val withPrimary = if (apiKey.isNotBlank() || cleanExtraKeys.isEmpty()) {
            withPrimaryApiKey(apiKey, nowMs = nowMs, idGenerator = idGenerator)
        } else {
            this
        }
        val withAllKeys = if (cleanExtraKeys.isEmpty()) {
            withPrimary
        } else {
            val existingKeys = withPrimary.effectiveKeys
            val seenKeys = existingKeys.mapTo(HashSet()) { it.key }
            val additions = cleanExtraKeys
                .filter { seenKeys.add(it) }
                .map { extra ->
                    GatewayKeyEntry(
                        id = idGenerator(),
                        key = extra,
                        enabled = true,
                        addedAt = nowMs,
                    )
                }
            val merged = existingKeys + additions
            val syncedPrimary = merged.firstOrNull { it.enabled && it.key.isNotBlank() }?.key.orEmpty()
            withPrimary.copy(apiKey = syncedPrimary, apiKeys = merged)
        }
        return withAllKeys.copy(
            baseUrl = cleanBaseUrl,
            modelId = cleanModelId,
            modelIds = if (urlChanged) emptyList() else withAllKeys.modelIds,
            fetchedContextWindows = if (urlChanged) emptyMap() else withAllKeys.fetchedContextWindows,
            fetchedMaxOutputs = if (urlChanged) emptyMap() else withAllKeys.fetchedMaxOutputs,
        )
    }

    internal fun withProviderChange(
        providerId: String,
        baseUrl: String,
        modelId: String,
        parkedLabelOverride: String? = null,
    ): ProviderProfile {
        val changed = this.providerId != providerId
        if (!changed) {
            return copy(providerId = providerId, baseUrl = baseUrl, modelId = modelId)
        }
        val oldKind = kind
        val fallbackLabel = parkedLabelOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: runCatching { oldKind.displayName }.getOrDefault(oldKind.name)
        val parkedKeys = effectiveKeys
            .filter { it.key.isNotBlank() }
            .map { entry ->
                entry.copy(
                    label = entry.label.ifBlank { fallbackLabel },
                    enabled = false,
                )
            }
        return copy(
            providerId = providerId,
            baseUrl = baseUrl,
            modelId = modelId,
            apiKey = "",
            apiKeys = parkedKeys,
            apiStyleId = "AUTO",
            modelIds = emptyList(),
            thinkingOverrides = emptyMap(),
            offThinkingAsLow = null,
            fetchedContextWindows = emptyMap(),
            fetchedMaxOutputs = emptyMap(),
            contextWindowOverrides = emptyMap(),
            maxOutputOverrides = emptyMap(),
            modelVisibilityMode = ModelVisibilityMode.EXCLUDE_HIDDEN,
            hiddenModelIds = emptySet(),
            visibleModelIds = emptyList(),
            customModelIds = emptyList(),
            pinnedModelIds = emptyList(),
        )
    }

    internal fun withModelVisibility(
        mode: ModelVisibilityMode,
        hiddenModelIds: Set<String>,
        visibleModelIds: List<String>,
    ): ProviderProfile = copy(
        modelVisibilityMode = mode,
        hiddenModelIds = hiddenModelIds.asSequence().map(String::trim).filter(String::isNotEmpty).toSet(),
        visibleModelIds = visibleModelIds.asSequence().map(String::trim).filter(String::isNotEmpty).distinct().toList(),
    )

    internal fun withToggledModelVisibility(modelId: String, visible: Boolean): ProviderProfile {
        val cleanId = modelId.trim()
        if (cleanId.isEmpty()) return this
        return when (modelVisibilityMode) {
            ModelVisibilityMode.EXCLUDE_HIDDEN -> copy(
                hiddenModelIds = if (visible) hiddenModelIds - cleanId else hiddenModelIds + cleanId,
            )
            ModelVisibilityMode.ONLY_SELECTED -> copy(
                visibleModelIds = if (visible) {
                    if (cleanId in visibleModelIds) visibleModelIds else visibleModelIds + cleanId
                } else {
                    visibleModelIds.filterNot { it == cleanId }
                },
            )
        }
    }

    internal fun withBatchModelsVisible(modelIds: Collection<String>, visible: Boolean): ProviderProfile {
        val cleanIds = modelIds.asSequence().map(String::trim).filter(String::isNotEmpty).distinct().toList()
        if (cleanIds.isEmpty()) return this
        val cleanSet = cleanIds.toSet()
        return when (modelVisibilityMode) {
            ModelVisibilityMode.EXCLUDE_HIDDEN -> copy(
                hiddenModelIds = if (visible) hiddenModelIds - cleanSet else hiddenModelIds + cleanSet,
            )
            ModelVisibilityMode.ONLY_SELECTED -> copy(
                visibleModelIds = if (visible) {
                    (visibleModelIds + cleanIds).distinct()
                } else {
                    visibleModelIds.filterNot { it in cleanSet }
                },
            )
        }
    }

    internal fun withToggledModelPinned(modelId: String): ProviderProfile {
        val cleanId = modelId.trim()
        if (cleanId.isEmpty()) return this
        return copy(
            pinnedModelIds = if (cleanId in pinnedModelIds) {
                pinnedModelIds.filterNot { it == cleanId }
            } else {
                pinnedModelIds + cleanId
            },
        )
    }

    internal fun withAddedCustomModel(modelId: String): ProviderProfile {
        val cleanId = modelId.trim()
        if (cleanId.isEmpty()) return this
        val nextCustom = if (cleanId in customModelIds) customModelIds else customModelIds + cleanId
        return copy(customModelIds = nextCustom).withToggledModelVisibility(cleanId, visible = true)
    }

    internal fun withRemovedCustomModel(modelId: String): ProviderProfile {
        val cleanId = modelId.trim()
        if (cleanId.isEmpty()) return this
        val nextCustom = customModelIds.filterNot { it == cleanId }
        val existsInRemoteOrKnown = cleanId in this.modelIds ||
            (this.modelIds.isEmpty() && ModelCatalog.knownModels(kind).any { it.id == cleanId }) ||
            cleanId == this.modelId.trim()
        return if (existsInRemoteOrKnown) {
            copy(customModelIds = nextCustom)
        } else {
            copy(
                customModelIds = nextCustom,
                hiddenModelIds = hiddenModelIds - cleanId,
                visibleModelIds = visibleModelIds.filterNot { it == cleanId },
                pinnedModelIds = pinnedModelIds.filterNot { it == cleanId },
            )
        }
    }

    companion object {
        const val OFF_THINKING_LOW_EFFORT = "low"
        const val LEGACY_KEY_ID = "legacy"

        private val BATCH_KEY_DELIMITERS = charArrayOf('\n', '\r', ',', '，', ';', '；')

        private val NON_CHAT_MODEL_REGEX = Regex(
            """(?:^|[^a-z0-9])(?:""" +
                """text-to-speech|speech-to-text|dall-e|seed-tts|stable-diffusion|glm-ocr|doc-parser|""" +
                """embeddings?|rerank(?:er)?|whisper|tts|speech|asr|transcribe|bge|""" +
                """flux|midjourney|moderations?|kolors|seedream|sdxl|sd3|realtime|luma|runway|suno|udio|ocr|mineru|""" +
                """(?:dalle|sora|cogview|wanx|kling|vidu|imagen|veo)\d*""" +
                """)(?:$|[^a-z0-9])""",
        )

        fun isLikelyNonChatModel(modelId: String): Boolean {
            val normalized = modelId.trim().lowercase()
            if (normalized.isEmpty()) return false
            return NON_CHAT_MODEL_REGEX.containsMatchIn(normalized)
        }

        fun parseBatchKeys(raw: String): List<String> =
            raw.split(*BATCH_KEY_DELIMITERS)
                .asSequence()
                .map(String::trim)
                .filter { token -> token.isNotEmpty() && token.all { it.code in 33..126 } }
                .distinct()
                .toList()

        internal fun isMaomaoProfile(name: String, baseUrl: String): Boolean {
            if (name.contains("猫猫") || name.contains("monetwl", ignoreCase = true)) return true
            val host = baseUrl.trim().toHttpUrlOrNull()?.host ?: return false
            return host.equals("monetwl.com", ignoreCase = true) ||
                host.endsWith(".monetwl.com", ignoreCase = true)
        }
    }
}

internal data class ProviderProfiles(
    val profiles: List<ProviderProfile>,
    val activeId: String,
) {
    val active: ProviderProfile get() = profiles.first { it.id == activeId }

    fun updateActive(transform: (ProviderProfile) -> ProviderProfile): ProviderProfiles =
        updateProfile(activeId, transform)

    /** 分组跟随查询余额的官方主密钥，切换模型或编辑备用密钥不影响分组。 */
    fun clearChangedBalanceGroups(previous: ProviderProfiles): ProviderProfiles {
        if (profiles.none { it.deepSeekBalanceGroup != null }) return this
        val before = previous.profiles.associateBy { it.id }
        return copy(profiles = profiles.map { profile ->
            val old = before[profile.id]
            if (profile.deepSeekBalanceGroup == null || old === profile) return@map profile
            if (old?.hasOfficialDeepSeekKey() == true && profile.hasOfficialDeepSeekKey() &&
                old.primaryApiKey.trim() == profile.primaryApiKey.trim()
            ) profile else profile.copy(deepSeekBalanceGroup = null)
        })
    }

    fun updateProfile(id: String, transform: (ProviderProfile) -> ProviderProfile): ProviderProfiles {
        require(profiles.any { it.id == id }) { "Unknown provider profile" }
        return copy(profiles = profiles.map { if (it.id == id) transform(it) else it })
    }

    fun select(id: String, modelId: String? = null): ProviderProfiles {
        require(profiles.any { it.id == id }) { "Unknown provider profile" }
        return copy(activeId = id).let { state ->
            if (modelId == null) state else state.updateActive { it.copy(modelId = modelId) }
        }
    }

    fun remove(id: String): ProviderProfiles {
        if (profiles.size <= 1) return this
        val remaining = profiles.filterNot { it.id == id }
        return copy(profiles = remaining, activeId = if (id == activeId) remaining.first().id else activeId)
    }

    companion object {
        fun legacy(settings: StoredSettings): ProviderProfiles = ProviderProfiles(
            profiles = listOf(ProviderProfile(
                id = "legacy", name = settings.providerId, providerId = settings.providerId,
                baseUrl = settings.baseUrl, modelId = settings.modelId, apiKey = settings.apiKey,
                apiStyleId = settings.apiStyleId,
            )),
            activeId = "legacy",
        )
    }
}

/** Only API key fields are encrypted; connection metadata survives a lost Keystore key. */
internal object ProviderProfilesCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun encryptField(
        plain: String,
        previousCipher: String?,
        allowReuseEmpty: Boolean,
        decrypt: (String) -> String,
        encrypt: (String) -> String?,
    ): String {
        if (previousCipher != null) {
            if (plain.isEmpty()) {
                if (allowReuseEmpty && (previousCipher.isEmpty() || decrypt(previousCipher).isEmpty())) {
                    return previousCipher
                }
                return ""
            }
            if (previousCipher.isNotEmpty() && decrypt(previousCipher) == plain) {
                return previousCipher
            }
        }
        if (plain.isEmpty()) return ""
        return checkNotNull(encrypt(plain)) { "Unable to encrypt provider API key" }
    }

    fun encode(
        profiles: List<ProviderProfile>,
        previousEncryptedProfiles: List<ProviderProfile> = emptyList(),
        decrypt: (String) -> String = { it },
        replacedKeyIds: Set<String> = emptySet(),
        encrypt: (String) -> String?,
    ): String =
        json.encodeToString(profiles.map { profile ->
            val previous = previousEncryptedProfiles.firstOrNull { it.id == profile.id }
            val keysReplaced = profile.id in replacedKeyIds
            val encryptedApiKeys = if (profile.apiKeys.isEmpty()) {
                emptyList()
            } else {
                profile.apiKeys.map { entry ->
                    val prevEntryCipher = previous?.apiKeys?.firstOrNull { it.id == entry.id }?.key
                        ?: previous?.takeIf {
                            it.apiKeys.isEmpty() && entry.id == ProviderProfile.LEGACY_KEY_ID
                        }?.apiKey
                    val encryptedEntryKey = encryptField(
                        plain = entry.key,
                        previousCipher = prevEntryCipher,
                        allowReuseEmpty = !keysReplaced,
                        decrypt = decrypt,
                        encrypt = encrypt,
                    )
                    entry.copy(key = encryptedEntryKey)
                }
            }
            val firstActiveIdx = profile.apiKeys.indexOfFirst { it.enabled && it.key.isNotBlank() }
            val plainPrimary = when {
                profile.apiKeys.isEmpty() -> profile.apiKey
                firstActiveIdx >= 0 -> profile.apiKeys[firstActiveIdx].key
                else -> ""
            }
            val encryptedKey = when {
                plainPrimary.isNotEmpty() && previous != null && previous.apiKey.isNotEmpty() &&
                    decrypt(previous.apiKey) == plainPrimary -> previous.apiKey
                plainPrimary.isNotEmpty() && firstActiveIdx >= 0 &&
                    encryptedApiKeys[firstActiveIdx].key.isNotEmpty() -> encryptedApiKeys[firstActiveIdx].key
                else -> encryptField(
                    plain = plainPrimary,
                    previousCipher = previous?.apiKey,
                    allowReuseEmpty = !keysReplaced,
                    decrypt = decrypt,
                    encrypt = encrypt,
                )
            }
            profile.copy(apiKey = encryptedKey, apiKeys = encryptedApiKeys)
        })

    fun encryptedProfiles(encoded: String): List<ProviderProfile> = json.decodeFromString(encoded)

    fun decode(
        encoded: String,
        decrypt: (String) -> String,
        requireKeys: Boolean = false,
    ): List<ProviderProfile> = json.decodeFromString<List<ProviderProfile>>(encoded).map { profile ->
        val key = if (profile.apiKey.isEmpty()) "" else decrypt(profile.apiKey)
        check(!requireKeys || profile.apiKey.isEmpty() || key.isNotEmpty()) {
            "Unable to decrypt provider API key; saved connections were not changed"
        }
        val decodedKeys = if (profile.apiKeys.isEmpty()) {
            emptyList()
        } else {
            profile.apiKeys.map { entry ->
                val entryKey = if (entry.key.isEmpty()) "" else decrypt(entry.key)
                check(!requireKeys || entry.key.isEmpty() || entryKey.isNotEmpty()) {
                    "Unable to decrypt provider API key; saved connections were not changed"
                }
                entry.copy(key = entryKey)
            }
        }
        profile.copy(apiKey = key, apiKeys = decodedKeys)
    }.also { profiles ->
        require(profiles.isNotEmpty() && profiles.map { it.id }.distinct().size == profiles.size) {
            "Invalid provider profiles"
        }
    }
}
