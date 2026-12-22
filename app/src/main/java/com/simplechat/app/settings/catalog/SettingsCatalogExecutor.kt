package com.simplechat.app.settings.catalog

import android.content.Context
import android.os.Build
import com.simplechat.app.App
import com.simplechat.app.AppContainer
import com.simplechat.app.BuildConfig
import com.simplechat.app.R
import com.simplechat.app.balance.BalanceController
import com.simplechat.app.balance.BalanceMonitor
import com.simplechat.app.balance.DeepSeekBalance
import com.simplechat.app.balance.DeepSeekCurrencyMode
import com.simplechat.app.balance.TokenLedgerStore
import com.simplechat.app.balance.TokenLedgerWindow
import com.simplechat.app.data.AppLanguage
import com.simplechat.app.data.BranchLabelStore
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.data.ContextBudget
import com.simplechat.app.data.ConversationModelLock
import com.simplechat.app.data.GatewayKeyStrategy
import com.simplechat.app.data.SettingsStore
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.auxiliaryConnection
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.data.withConnection
import com.simplechat.app.embedding.SemanticIndexer
import com.simplechat.app.mcp.McpServerConfig
import com.simplechat.app.mcp.McpStore
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.media.SpeechToneMode
import com.simplechat.app.media.offline.OfflineAsrModelManager
import com.simplechat.app.media.offline.OfflineAsrModelState
import com.simplechat.app.media.offline.OfflineAsrPrefs
import com.simplechat.app.medication.MedicationGate
import com.simplechat.app.medication.MedicationNudge
import com.simplechat.app.medication.MedicationReminder
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.medication.RewardSettings
import com.simplechat.app.medication.RewardStore
import com.simplechat.app.memory.MemoryReminderTime
import com.simplechat.app.memory.MemoryRules
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.net.GatewayKeyHealthStatus
import com.simplechat.app.net.GatewayKeyPool
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.NetworkPreferences
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.WebSearchProvider
import com.simplechat.app.net.anthropic.AnthropicRequest
import com.simplechat.app.settings.catalog.SettingsCatalogRegistry.Keys
import com.simplechat.app.system.LiveUpdates
import com.simplechat.app.ui.chat.Preset
import com.simplechat.app.ui.chat.ReasoningLevel
import com.simplechat.app.ui.theme.AccentColor
import com.simplechat.app.ui.theme.ThemeMode
import com.simplechat.app.zine.ZineScheduler
import com.simplechat.app.zine.ZineSeasonAnimal
import com.simplechat.app.zine.ZineStampMode
import com.simplechat.app.zine.ZineStampTone
import com.simplechat.app.zine.ZineState
import com.simplechat.app.zine.ZineStore
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 设置目录、脱敏诊断、提案校验与事务执行引擎实现。
 *
 * 严格遵循单写入口与副作用收敛原则：
 * - 所有写入只经各领域 Store / Reminder / Scheduler 官方方法；
 * - 应用前自动拍摄 [SettingsUndoSnapshot]，支持原地一键撤销与断连回退；
 * - 任何路径绝不返回明文 API Key / Token / URL 查询串。
 */
class SettingsCatalogExecutor(
    context: Context,
    private val settingsStore: SettingsStore,
    private val mediaConfigStore: MediaConfigStore,
    private val memoryStore: MemoryStore,
    private val mcpStore: McpStore,
    private val branchLabelStore: BranchLabelStore,
    private val medicationStore: MedicationStore,
    private val rewardStore: RewardStore,
    private val zineStore: ZineStore,
    private val chatRepository: ChatRepository,
    private val gatewayKeyPool: GatewayKeyPool,
    private val balanceController: BalanceController,
    private val deepSeekBalance: BalanceMonitor<DeepSeekBalance>,
    private val tokenLedgerStore: TokenLedgerStore,
    private val semanticIndexer: SemanticIndexer,
    private val offlineAsrModelManager: OfflineAsrModelManager,
) : SettingsCatalogEngine {

    constructor(context: Context, container: AppContainer) : this(
        context = context,
        settingsStore = container.settingsStore,
        mediaConfigStore = container.mediaConfigStore,
        memoryStore = container.memoryStore,
        mcpStore = container.mcpStore,
        branchLabelStore = container.branchLabelStore,
        medicationStore = container.medicationStore,
        rewardStore = container.rewardStore,
        zineStore = container.zineStore,
        chatRepository = container.chatRepository,
        gatewayKeyPool = container.gatewayKeyPool,
        balanceController = container.balanceController,
        deepSeekBalance = container.deepSeekBalance,
        tokenLedgerStore = container.tokenLedgerStore,
        semanticIndexer = container.semanticIndexer,
        offlineAsrModelManager = container.offlineAsrModelManager,
    )

    private val appContext = context.applicationContext
    private val warmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var latestMediaConfig: MediaConfig? = null

    @Volatile
    private var latestNetworkPrefs: NetworkPreferences? = null

    @Volatile
    private var latestConnectivityUndo: SettingsUndoSnapshot? = null

    init {
        warmScope.launch {
            runCatching { mediaConfigStore.flow.collect { latestMediaConfig = it } }
        }
        warmScope.launch {
            runCatching { NetworkRouting.flow.collect { latestNetworkPrefs = it } }
        }
    }

    override val medicationPrivacyEnabled: Boolean get() = medicationStore.read().privacyEnabled

    override fun allDescriptors(): List<SettingDescriptor> =
        if (medicationPrivacyEnabled) SettingsCatalogRegistry.all.filterNot { it.concernsMedication }
        else SettingsCatalogRegistry.all

    override fun descriptor(key: String): SettingDescriptor? = SettingsCatalogRegistry.descriptor(key)
        ?.takeUnless { it.concernsMedication && medicationPrivacyEnabled }

    override fun containsCredential(text: String): Boolean = SettingsCatalogLogic.containsCredential(text)

    override fun lastConnectivityUndo(): SettingsUndoSnapshot? = latestConnectivityUndo

    override fun clearLastConnectivityUndo() {
        latestConnectivityUndo = null
    }

    override fun search(
        query: String,
        category: SettingCategory?,
        limit: Int,
        ctx: SettingsAssistantContext,
    ): List<SettingCatalogSearchHit> {
        val candidates = allDescriptors().let { all ->
            if (category == null) all else all.filter { it.category == category }
        }
        val stored = settingsStore.currentOrDefault()
        val media = latestMediaConfig ?: MediaConfig()
        val network = latestNetworkPrefs ?: NetworkPreferences()
        val memory = memoryStore.cachedStateOrNull() ?: MemoryState()
        val mcp = mcpStore.servers.value
        val medication = runCatching { medicationStore.read() }.getOrDefault(MedicationState())
        val reward = runCatching { rewardStore.read().settings }.getOrDefault(RewardSettings())
        val zine = zineStore.flow.value
        val offlinePrefs = offlineAsrModelManager.preferences.value
        val offlineState = offlineAsrModelManager.state.value

        val scored = candidates.mapNotNull { desc ->
            val score = SettingsCatalogLogic.scoreDescriptor(desc, query)
            if (score <= 0f) null else desc to score
        }.sortedWith(compareByDescending<Pair<SettingDescriptor, Float>> { it.second }.thenBy { it.first.key })
            .take(limit.coerceIn(1, 30))

        return scored.map { (desc, score) ->
            val display = quickDisplayFor(
                desc = desc,
                stored = stored,
                media = media,
                network = network,
                memory = memory,
                mcp = mcp,
                medication = medication,
                reward = reward,
                zine = zine,
                offlinePrefs = offlinePrefs,
                offlineState = offlineState,
                ctx = ctx,
            )
            SettingCatalogSearchHit(descriptor = desc, currentDisplay = display, score = score)
        }
    }

    override suspend fun readSnapshots(
        keys: List<String>?,
        categories: List<SettingCategory>?,
        ctx: SettingsAssistantContext,
    ): List<SettingValueSnapshot> = withContext(Dispatchers.IO) {
        val targetDescriptors = when {
            !keys.isNullOrEmpty() -> keys.mapNotNull(SettingsCatalogRegistry::descriptor).distinctBy { it.key }
            !categories.isNullOrEmpty() -> categories.flatMap(SettingsCatalogRegistry::byCategory).distinctBy { it.key }
            else -> SettingsCatalogRegistry.all
        }
        val env = loadReadEnvironment(ctx)
        targetDescriptors.filterNot { env.medication.privacyEnabled && it.concernsMedication }
            .map { desc -> buildSnapshot(desc, env) }
    }

    override suspend fun readDiagnosticsJson(ctx: SettingsAssistantContext): String = withContext(Dispatchers.IO) {
        val env = loadReadEnvironment(ctx)
        val stored = env.stored
        val activeKind = runCatching { ProviderKind.valueOf(stored.providerId) }.getOrDefault(ProviderKind.DEEPSEEK)
        val activeProfile = stored.activeProfile
        val effectiveProfile = env.effectiveProfile
        val effectiveModel = env.effectiveModel
        val nowMs = System.currentTimeMillis()
        val keyHealthMap = gatewayKeyPool.healthFlow.value[effectiveProfile?.id ?: stored.activeProfileId].orEmpty()

        val activeThinking = effectiveModel.supportsThinking &&
            runCatching { ReasoningLevel.valueOf(stored.reasoningLevelId) }.getOrDefault(ReasoningLevel.OFF).enabled
        val requiresOutputLimit = AnthropicRequest.requiresOutputLimit(
            stored.resolvedApiStyle,
            stored.baseUrl.ifBlank { activeKind.defaultBaseUrl },
            effectiveModel.id,
        )
        val effectiveCap = env.convContextCap ?: stored.contextCapTokens
        val budgetPlan = ContextBudget.plan(
            model = effectiveModel,
            cap = effectiveCap,
            thinkingEnabled = activeThinking,
            userMaxTokens = stored.maxTokens.takeIf { it > 0 },
            requiresOutputLimit = requiresOutputLimit,
        )

        val recentSince = TokenLedgerWindow.DAYS_7.sinceEpochMs(nowMs)
        val ledger7d = runCatching { tokenLedgerStore.readSince(recentSince) }.getOrDefault(emptyList())
        val images7d = runCatching { tokenLedgerStore.readImagesSince(recentSince) }.getOrDefault(emptyList())
        val search = SettingsCatalogLogic.searchConfiguration(stored, env.media)
        val pendingMemReminders = env.memory.entries.count { MemoryReminderTime.isPendingReminder(it) }
        val healthItems = runHealthCheck(ctx)

        buildJsonObject {
            put(
                "app",
                buildJsonObject {
                    put("version_name", BuildConfig.VERSION_NAME)
                    put("version_code", BuildConfig.VERSION_CODE)
                    put("package", BuildConfig.APPLICATION_ID)
                    put("android_sdk", Build.VERSION.SDK_INT)
                    put("notifications_allowed", env.notificationsAllowed)
                    put("live_updates_supported", LiveUpdates.supportsPromotedLiveUpdates())
                    put("live_updates_promoted_allowed", runCatching { LiveUpdates.canPostPromoted(appContext) }.getOrDefault(false))
                    put("exact_alarm_allowed", runCatching { MedicationReminder.canScheduleExact(appContext) }.getOrDefault(false))
                },
            )
            put(
                "active_connection",
                buildJsonObject {
                    put("global_profile_id", stored.activeProfileId)
                    put("global_profile_name", activeProfile?.name?.ifBlank { null } ?: SettingsCatalogLogic.safeProviderName(activeKind))
                    put("provider_kind", stored.providerId)
                    put("base_url_sanitized", SettingsCatalogLogic.sanitizeUrl(stored.baseUrl.ifBlank { activeKind.defaultBaseUrl }))
                    put("has_api_key", stored.hasKey)
                    put("configured_api_style", stored.apiStyleId)
                    put("resolved_api_style", stored.resolvedApiStyle.name)
                    put("off_thinking_as_low", stored.offThinkingAsLow)
                    put("global_model_id", stored.modelId)
                    put("conversation_model_locked", env.convModelLock != null)
                    if (env.convModelLock != null) {
                        put("locked_profile_id", env.convModelLock.profileId)
                        put("locked_model_id", env.convModelLock.modelId)
                    }
                    put("effective_model_id", effectiveModel.id)
                    put("effective_model_supports_thinking", effectiveModel.supportsThinking)
                    put("effective_model_supports_vision", effectiveModel.supportsVision)
                    put("effective_model_window", effectiveModel.contextWindow)
                    put("effective_model_known_window", effectiveModel.isKnownWindow)
                    put("effective_model_max_output", effectiveModel.maxOutputTokens)
                    put(
                        "profiles",
                        buildJsonArray {
                            stored.providerProfiles.forEach { p ->
                                add(
                                    buildJsonObject {
                                        put("id", p.id)
                                        put("name", p.name)
                                        put("provider", p.providerId)
                                        put("has_active_key", p.hasActiveKey)
                                        put("enabled_key_count", p.activeKeys.size)
                                        put("key_strategy", p.keyStrategy.name)
                                        put("default_model", p.modelId)
                                        put("show_in_picker", p.showInModelPicker)
                                        put("sample_picker_models", buildJsonArray {
                                            p.pickerModels(alwaysIncludeId = p.modelId).take(12).forEach { m ->
                                                add(kotlinx.serialization.json.JsonPrimitive(m.id))
                                            }
                                        })
                                    },
                                )
                            }
                        },
                    )
                },
            )
            put(
                "key_pool_health",
                buildJsonArray {
                    (effectiveProfile?.effectiveKeys.orEmpty()).forEach { entry ->
                        val h = keyHealthMap[entry.id]
                        add(
                            buildJsonObject {
                                put("label", entry.label.ifBlank { entry.id.take(8) })
                                put("masked_key", SettingsCatalogLogic.maskSecret(entry.key))
                                put("enabled", entry.enabled)
                                put("status", h?.status?.name ?: GatewayKeyHealthStatus.HEALTHY.name)
                                if (h != null && h.isCoolingAt(nowMs)) {
                                    put("cooldown_remaining_sec", ((h.cooldownUntilEpochMs - nowMs) / 1000L).coerceAtLeast(1L))
                                }
                                put("success_count", h?.successCount ?: 0)
                                put("fail_count", h?.failCount ?: 0)
                            },
                        )
                    }
                },
            )
            put(
                "context_budget",
                buildJsonObject {
                    put("global_context_cap", stored.contextCapTokens)
                    put("conversation_context_cap_override", env.convContextCap?.toString() ?: "follow_global")
                    put("effective_window", budgetPlan.effectiveWindow)
                    put("input_ceiling", budgetPlan.inputCeiling)
                    put("output_reserve", budgetPlan.outputReserve)
                    put("soft_compact_threshold", budgetPlan.softCompactThreshold)
                    put("hard_guard_threshold", budgetPlan.hardGuardThreshold)
                    put("pricing_cliff_warning", budgetPlan.pricingCliffWarning)
                    put("auto_compact", stored.autoCompact)
                    put("global_compaction_mode", stored.compactionModeId)
                    put("conversation_compaction_mode_override", env.convCompactionMode ?: "follow_global")
                    put("thinking_enabled", activeThinking)
                    put("reasoning_level", stored.reasoningLevelId)
                    put("temperature", stored.temperature)
                    put("top_p", stored.topP)
                    put("web_search", stored.webSearch)
                },
            )
            put(
                "services_and_media",
                buildJsonObject {
                    put("search_provider", env.media.searchProvider.name)
                    put("search_key_slots_configured", search.preferredKeyCount)
                    put("search_alternate_provider", env.media.searchProvider.alternate.name)
                    put("search_alternate_key_slots_configured", search.alternateKeyCount)
                    put("deepseek_search_configured", search.officialDeepSeekConfigured)
                    put("image_configured", env.media.hasImageApiKey)
                    put("image_model", env.media.imageModel)
                    put("image_active_key_slot", env.media.imageActiveKeySlot)
                    put("asr_configured", env.media.asrBaseUrl.isNotBlank() && env.media.asrApiKey.isNotBlank())
                    put("asr_model", env.media.asrModel)
                    put("vision_configured", env.media.visionBaseUrl.isNotBlank() && env.media.visionApiKey.isNotBlank())
                    put("vision_model", env.media.visionModel)
                    put("tts_configured", env.media.speechApiKey.isNotBlank())
                    put("tts_model", env.media.ttsModel)
                    put("embedding_enabled", env.media.embeddingEnabled)
                    put("embedding_ready", env.media.hasEmbedding)
                    put("embedding_model", env.media.embeddingModel)
                    put("embedding_dimensions", env.media.embeddingDimensions)
                    put("embedding_cached_vectors", semanticIndexer.cachedCount.value)
                    put("offline_asr_state", env.offlineState::class.simpleName ?: "Unknown")
                    put("offline_asr_enabled", env.offlinePrefs.enabled)
                },
            )
            put(
                "network_routing",
                buildJsonObject {
                    put("chat", env.network.chat)
                    put("vision", env.network.vision)
                    put("embedding", env.network.embedding)
                    put("image", env.network.image)
                    put("asr", env.network.asr)
                    put("tts", env.network.tts)
                },
            )
            put(
                "mcp",
                buildJsonObject {
                    put("server_count", env.mcp.size)
                    put("enabled_server_count", env.mcp.count { it.enabled })
                    put("enabled_tool_count", env.mcp.filter { it.enabled && !it.tokenUnavailable }.sumOf { it.tools.size })
                    put(
                        "servers",
                        buildJsonArray {
                            env.mcp.forEach { s ->
                                add(
                                    buildJsonObject {
                                        put("id", s.id)
                                        put("name", s.name)
                                        put("enabled", s.enabled)
                                        put("tool_count", s.tools.size)
                                        put("token_unavailable", s.tokenUnavailable)
                                    },
                                )
                            }
                        },
                    )
                },
            )
            put(
                "memory",
                buildJsonObject {
                    put("enabled", env.memory.enabled)
                    put("write_mode", env.memory.writeMode)
                    put("entry_count", env.memory.entries.size)
                    put("max_entries", MemoryRules.MAX_ENTRIES)
                    put("reminders_enabled", env.memory.remindersEnabled)
                    put("pending_reminders", pendingMemReminders)
                    put("background_reminder_cloud", env.memory.backgroundReminderCloud)
                    put("conversation_paused", ctx.activeConversationId != null && ctx.activeConversationId in env.memory.pausedConversationIds)
                },
            )
            put(
                if (env.medication.privacyEnabled) "zine" else "medication_and_zine",
                buildJsonObject {
                    if (!env.medication.privacyEnabled) {
                        val medStatus = MedicationNudge.status(env.medication, ZonedDateTime.now())
                        put("medication_enabled", env.medication.enabled)
                        put("medication_reminder_time", env.medication.reminderTime.format(DateTimeFormatter.ofPattern("HH:mm")))
                        put("medication_gate", env.medication.gate.name)
                        put("medication_grace_hours", env.medication.graceHours)
                        put("medication_overdue", medStatus.overdue)
                        put("medication_streak", medStatus.streak)
                        put("reward_enabled", env.reward.enabled)
                    }
                    put("zine_auto_bind", env.zine.settings.autoBind)
                    put("zine_delivery_time", env.zine.settings.deliveryTime)
                    put("zine_allow_background_cloud", env.zine.settings.allowBackgroundCloud)
                    put("zine_issue_count", env.zine.issues.size)
                },
            )
            put(
                "balance_and_ledger_7d",
                buildJsonObject {
                    val mState = balanceController.state.value
                    val dState = deepSeekBalance.state.value
                    put("monetwl_configured", mState.configured)
                    mState.balance?.let { put("monetwl_yuan", it.yuan.toPlainString()) }
                    mState.error?.let { put("monetwl_error", it.name) }
                    put("deepseek_configured", dState.configured)
                    dState.balance?.let { bal ->
                        put("deepseek_available", bal.available)
                        put(
                            "deepseek_balances",
                            buildJsonArray {
                                bal.balances.forEach { b ->
                                    add(buildJsonObject {
                                        put("currency", b.currency)
                                        put("total", b.total.toPlainString())
                                    })
                                }
                            },
                        )
                    }
                    dState.error?.let { put("deepseek_error", it.name) }
                    put("auto_refresh", mState.autoRefresh)
                    put("ledger_7d_turns", ledger7d.size)
                    put("ledger_7d_prompt_tokens", ledger7d.sumOf { it.promptTokens.toLong() })
                    put("ledger_7d_completion_tokens", ledger7d.sumOf { it.completionTokens.toLong() })
                    put("ledger_7d_image_count", images7d.size)
                },
            )
            put(
                "health_check",
                buildJsonArray {
                    healthItems.forEach { h ->
                        add(
                            buildJsonObject {
                                put("id", h.id)
                                put("severity", h.severity.name)
                                put("title", h.title)
                                put("detail", h.detail)
                                put("route", h.route.wireName)
                            },
                        )
                    }
                },
            )
            if (ctx.activeConversationId != null) {
                put(
                    "active_conversation",
                    buildJsonObject {
                        put("id", ctx.activeConversationId)
                        put("title", env.conversationTitle ?: ctx.activeConversationTitle.orEmpty())
                        put("enabled_preset_ids", buildJsonArray {
                            env.enabledPresetIds.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                        })
                        put("available_presets", buildJsonArray {
                            env.allPresets.forEach { p ->
                                add(buildJsonObject {
                                    put("id", p.id)
                                    put("name", p.name)
                                })
                            }
                        })
                    },
                )
            }
        }.toString()
    }

    override suspend fun runHealthCheck(ctx: SettingsAssistantContext): List<SettingHealthItem> =
        withContext(Dispatchers.IO) {
            val env = loadReadEnvironment(ctx)
            val keyHealth = gatewayKeyPool.healthFlow.value[env.stored.activeProfileId].orEmpty()
            SettingsCatalogLogic.evaluateHealthItems(
                SettingsCatalogLogic.HealthInputs(
                    stored = env.stored,
                    mediaConfig = env.media,
                    memoryState = env.memory,
                    mcpServers = env.mcp,
                    medicationState = env.medication,
                    keyHealth = keyHealth,
                    notificationsAllowed = env.notificationsAllowed,
                ),
            )
        }

    override suspend fun buildProposal(
        requests: List<SettingChangeRequest>,
        summary: String,
        ctx: SettingsAssistantContext,
    ): SettingsChangeProposal = withContext(Dispatchers.IO) {
        var env = loadReadEnvironment(ctx)
        val proposalItems = mutableListOf<SettingProposalItem>()
        val rejected = mutableListOf<SettingRejectedItem>()

        // 同一 (key, scope) 去重，保留最后一条
        val deduped = LinkedHashMap<String, SettingChangeRequest>()
        for (req in requests) {
            val cleanKey = req.key.trim()
            val scopeKey = "${cleanKey}::${req.scope?.name.orEmpty()}"
            deduped[scopeKey] = req.copy(key = cleanKey)
        }

        for (req in deduped.values.sortedBy { writeOrder(it.key) }) {
            val desc = SettingsCatalogRegistry.descriptor(req.key)
            if (env.medication.privacyEnabled && desc?.concernsMedication == true) {
                rejected += SettingRejectedItem(key = "", reason = appContext.getString(R.string.private_setting_unavailable))
                continue
            }
            if (desc == null) {
                rejected += SettingRejectedItem(
                    key = req.key,
                    reason = "未找到名为「${req.key}」的设置项，请先通过目录检索确认准确 key。",
                    suggestedRoute = AppSettingRoute.SETTINGS_ROOT,
                )
                continue
            }
            if (desc.riskLevel == SettingRiskLevel.L3_FORBIDDEN || desc.valueSpec is SettingValueSpec.ActionOnly) {
                rejected += SettingRejectedItem(
                    key = desc.key,
                    reason = "「${desc.titleZh}」属于高危安全项（L3），永不允许模型自动修改，请前往「${desc.route.labelZh}」手动操作。",
                    suggestedRoute = desc.route,
                )
                continue
            }
            if (desc.riskLevel == SettingRiskLevel.L0_DIAGNOSTIC || desc.valueSpec is SettingValueSpec.ReadOnly) {
                rejected += SettingRejectedItem(
                    key = desc.key,
                    reason = "「${desc.titleZh}」是只读诊断项，不可修改。",
                    suggestedRoute = desc.route,
                )
                continue
            }
            if (containsCredential(req.rawValue) || containsCredential(req.reason)) {
                rejected += SettingRejectedItem(
                    key = desc.key,
                    reason = "检测到疑似 API 密钥或令牌，已按安全红线拦截；密钥请在设置页手动安全填写。",
                    suggestedRoute = AppSettingRoute.API_KEYS,
                )
                continue
            }

            // 作用域判定
            if (req.scope == SettingScope.CONVERSATION && !desc.supportsConversationOverride && desc.scope != SettingScope.CONVERSATION) {
                rejected += SettingRejectedItem(
                    key = desc.key,
                    reason = "「${desc.titleZh}」只支持全局设置，无法仅修改当前会话。",
                    suggestedRoute = desc.route,
                )
                continue
            }
            val resolvedScope = when {
                req.scope == SettingScope.CONVERSATION && (desc.supportsConversationOverride || desc.scope == SettingScope.CONVERSATION) ->
                    SettingScope.CONVERSATION
                desc.scope == SettingScope.CONVERSATION -> SettingScope.CONVERSATION
                else -> SettingScope.GLOBAL
            }
            if (resolvedScope == SettingScope.CONVERSATION && ctx.activeConversationId.isNullOrBlank()) {
                rejected += SettingRejectedItem(
                    key = desc.key,
                    reason = "「${desc.titleZh}」需要作用于已保存的当前会话，请先打开一个会话或改为全局设置。",
                    suggestedRoute = desc.route,
                )
                continue
            }

            // 校验并规范化新值
            val validated = validateForEnvironment(desc, req.rawValue, resolvedScope, env)
            when (validated) {
                is SettingsCatalogLogic.ValueValidation.Invalid -> {
                    rejected += SettingRejectedItem(
                        key = desc.key,
                        reason = validated.reason,
                        suggestedRoute = desc.route,
                    )
                }
                is SettingsCatalogLogic.ValueValidation.Valid -> {
                    val (oldRaw, oldDisplay) = readRawAndDisplayForScope(desc, resolvedScope, validated.normalizedRaw, env)
                    if (SettingsCatalogLogic.isNoOpChange(desc.key, oldRaw, validated.normalizedRaw)) {
                        rejected += SettingRejectedItem(
                            key = desc.key,
                            reason = "「${desc.titleZh}」当前已是「$oldDisplay」，无需重复修改。",
                            suggestedRoute = desc.route,
                        )
                    } else {
                        val target = env.profileTarget(desc.key, resolvedScope, validated.normalizedRaw)
                        val title = if (target != null && desc.key != Keys.API_MODEL) {
                            val profileName = env.stored.providerProfiles.first { it.id == target.profileId }.name
                            listOfNotNull(desc.titleZh, profileName, target.modelId).joinToString(" · ")
                        } else desc.titleZh
                        proposalItems += SettingProposalItem(
                            id = UUID.randomUUID().toString(),
                            key = desc.key,
                            title = title,
                            scope = resolvedScope,
                            riskLevel = desc.riskLevel,
                            route = desc.route,
                            oldValueRaw = oldRaw,
                            oldValueDisplay = oldDisplay,
                            newValueRaw = validated.normalizedRaw,
                            newValueDisplay = validated.display,
                            reason = req.reason.trim().ifBlank { desc.summaryZh },
                            impactNote = desc.impactNoteZh,
                            isConnectivityCritical = desc.isConnectivityCritical,
                            defaultSelected = true,
                            profileTarget = target,
                        )
                        env = env.afterRoutingChange(desc.key, resolvedScope, validated.normalizedRaw)
                    }
                }
            }
        }

        val (enrichedItems, warnings) = SettingsCatalogLogic.attachCouplingWarnings(
            items = proposalItems,
            stored = env.stored,
            mediaConfig = env.media,
            activeModel = env.effectiveModel,
            conversationModelLocked = env.convModelLock != null,
            hasSearchKeys = SettingsCatalogLogic.searchConfiguration(env.stored, env.media).hasSearchKeys,
        )

        SettingsChangeProposal(
            id = UUID.randomUUID().toString(),
            summary = summary.trim().ifBlank {
                if (enrichedItems.isEmpty()) "设置修改提案（无有效可写项）"
                else "建议调整 ${enrichedItems.size} 项设置"
            },
            items = enrichedItems,
            rejected = rejected,
            warnings = warnings,
            conversationId = ctx.activeConversationId,
        )
    }

    override suspend fun applyProposal(
        proposal: SettingsChangeProposal,
        selectedItemIds: Set<String>,
    ): SettingsProposalApplyResult = withContext(Dispatchers.IO) {
        val chosen = proposal.items.filter { it.id in selectedItemIds }
        if (chosen.isEmpty()) {
            return@withContext SettingsProposalApplyResult(appliedCount = 0, skippedReasons = listOf("未勾选任何变更项。"))
        }

        val ctx = SettingsAssistantContext(activeConversationId = proposal.conversationId)
        val envBefore = loadReadEnvironment(ctx)
        val rollbackEntries = mutableListOf<SettingRollbackEntry>()
        val skipped = mutableListOf<String>()
        var appliedCount = 0
        var hasConnectivityChange = false

        for (item in chosen.sortedBy { writeOrder(it.key) }) {
            val desc = SettingsCatalogRegistry.descriptor(item.key)
            if (desc == null || !desc.isWritable) {
                skipped += "${item.title}：安全拦截（不可写项）"
                continue
            }
            if (containsCredential(item.newValueRaw)) {
                skipped += "${item.title}：安全拦截（含疑似密钥内容）"
                continue
            }
            try {
                val stored = settingsStore.flow.first()
                val live = envBefore.copy(stored = stored, convModelLock = proposal.conversationId?.let(branchLabelStore::modelLockFor))
                val target = item.profileTarget ?: live.profileTarget(item.key, item.scope, item.newValueRaw)
                val before = if (target == null) live else live.forTarget(target)
                val lockingConversation = item.key == Keys.API_CONVERSATION_MODEL_LOCK
                val (prevRaw, prevDisplay) = readRawAndDisplayForScope(desc, item.scope, item.newValueRaw, if (lockingConversation) live else before)
                applySingleWrite(
                    key = desc.key,
                    rawValue = item.newValueRaw,
                    scope = item.scope,
                    conversationId = proposal.conversationId,
                    stored = stored,
                    target = target,
                )
                rollbackEntries += SettingRollbackEntry(
                    key = desc.key,
                    scope = item.scope,
                    conversationId = proposal.conversationId,
                    previousRawValue = if (item.key == Keys.API_OFF_THINKING_AS_LOW) {
                        before.stored.activeProfile?.offThinkingAsLow?.toString() ?: "AUTO"
                    } else prevRaw,
                    title = item.title,
                    previousDisplay = prevDisplay,
                    profileTarget = if (lockingConversation) null else target,
                    previousActiveProfileId = stored.activeProfileId.takeIf {
                        item.key == Keys.API_MODEL && item.scope == SettingScope.GLOBAL && it != target?.profileId
                    },
                )
                appliedCount++
                if (desc.isConnectivityCritical) hasConnectivityChange = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                skipped += "${item.title}：写入失败（${error.message ?: "未知错误"}）"
            }
        }

        val undoSnapshot = if (rollbackEntries.isNotEmpty()) {
            SettingsUndoSnapshot(
                id = UUID.randomUUID().toString(),
                summary = proposal.summary,
                entries = rollbackEntries,
                isConnectivityCritical = hasConnectivityChange,
            )
        } else null

        if (undoSnapshot != null && hasConnectivityChange) {
            latestConnectivityUndo = undoSnapshot
        }

        SettingsProposalApplyResult(
            appliedCount = appliedCount,
            skippedReasons = skipped,
            undoSnapshot = undoSnapshot,
        )
    }

    override suspend fun undo(snapshot: SettingsUndoSnapshot): Boolean = withContext(Dispatchers.IO) {
        if (snapshot.entries.isEmpty()) return@withContext false
        var allSucceeded = true
        for (entry in snapshot.entries.asReversed()) {
            val desc = SettingsCatalogRegistry.descriptor(entry.key)
            if (desc == null || !desc.isWritable) {
                allSucceeded = false
                continue
            }
            try {
                val target = entry.profileTarget
                val stored = settingsStore.flow.first()
                if (target != null) require(stored.providerProfiles.any { it.id == target.profileId }) { "原连接已移除" }
                if (entry.key == Keys.API_MODEL && entry.scope == SettingScope.GLOBAL && target != null) {
                    settingsStore.restoreProfileModel(target.profileId, entry.previousRawValue.substringAfter("::"), entry.previousActiveProfileId)
                } else {
                    applySingleWrite(entry.key, entry.previousRawValue, entry.scope, entry.conversationId, stored, target)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                allSucceeded = false
            }
        }
        if (allSucceeded && latestConnectivityUndo?.id == snapshot.id) {
            latestConnectivityUndo = null
        }
        allSucceeded
    }

    // ═══════════════════════════════════════════════════════
    //  内部读取与写入适配层
    // ═══════════════════════════════════════════════════════

    private fun writeOrder(key: String): Int = when (key) {
        Keys.API_ACTIVE_PROFILE -> 0
        Keys.API_MODEL -> 1
        Keys.API_CONVERSATION_MODEL_LOCK -> 2
        else -> 3
    }

    private data class ReadEnvironment(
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

        fun forTarget(target: SettingProfileTarget): ReadEnvironment {
            val profile = stored.providerProfiles.firstOrNull { it.id == target.profileId } ?: error("目标连接已移除")
            return copy(stored = stored.withConnection(profile, target.modelId ?: profile.modelId), convModelLock = null)
        }

        // 提案中的下一项应看到前面已选定的连接和模型，才能正确判断原值及是否需要修改。
        fun afterRoutingChange(key: String, scope: SettingScope, value: String): ReadEnvironment = when (key) {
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

    private suspend fun loadReadEnvironment(ctx: SettingsAssistantContext): ReadEnvironment {
        val stored = runCatching { settingsStore.flow.first() }.getOrElse { settingsStore.currentOrDefault() }
        val media = runCatching { mediaConfigStore.flow.first() }.getOrElse { latestMediaConfig ?: MediaConfig() }
            .also { latestMediaConfig = it }
        val network = runCatching { NetworkRouting.flow.first() }.getOrElse { latestNetworkPrefs ?: NetworkPreferences() }
            .also { latestNetworkPrefs = it }
        val memory = runCatching { memoryStore.read() }.getOrElse { memoryStore.cachedStateOrNull() ?: MemoryState() }
        val mcp = mcpStore.servers.value
        val medication = runCatching { medicationStore.read() }.getOrDefault(MedicationState())
        val reward = runCatching { rewardStore.read().settings }.getOrDefault(RewardSettings())
        val zine = runCatching { zineStore.read() }.getOrElse { zineStore.flow.value }
        val offlinePrefs = offlineAsrModelManager.preferences.value
        val offlineState = offlineAsrModelManager.state.value
        val studioWatermark = runCatching {
            appContext.getSharedPreferences(IMAGE_STUDIO_PREFS, Context.MODE_PRIVATE)
                .getBoolean(IMAGE_STUDIO_WATERMARK_KEY, true)
        }.getOrDefault(true)
        val balanceAutoRefresh = balanceController.state.value.autoRefresh
        val notificationsAllowed = runCatching { MedicationReminder.canPostNotifications(appContext) }.getOrDefault(true)

        val convId = ctx.activeConversationId?.takeIf { it.isNotBlank() }
        val convModelLock = convId?.let { branchLabelStore.modelLockFor(it) }
        val convContextCap = convId?.let { branchLabelStore.contextCapFor(it) }
        val convCompactionMode = convId?.let { branchLabelStore.compactionModeFor(it) }
        val convEntity = convId?.let { runCatching { chatRepository.findConversation(it) }.getOrNull() }
        val enabledPresets = convId?.let { runCatching { chatRepository.getEnabledPresetIds(it) }.getOrDefault(emptyList()) }
            .orEmpty()
        val allPresets = runCatching { chatRepository.observePresets().first() }.getOrDefault(emptyList())

        return ReadEnvironment(
            ctx = ctx,
            stored = stored,
            media = media,
            network = network,
            memory = memory,
            mcp = mcp,
            medication = medication,
            reward = reward,
            zine = zine,
            offlinePrefs = offlinePrefs,
            offlineState = offlineState,
            imageStudioWatermark = studioWatermark,
            balanceAutoRefresh = balanceAutoRefresh,
            notificationsAllowed = notificationsAllowed,
            convModelLock = convModelLock,
            convContextCap = convContextCap,
            convCompactionMode = convCompactionMode,
            conversationTitle = convEntity?.title ?: ctx.activeConversationTitle,
            conversationSystemPrompt = convEntity?.systemPrompt,
            enabledPresetIds = enabledPresets,
            allPresets = allPresets,
        )
    }

    private fun validateForEnvironment(
        desc: SettingDescriptor,
        rawValue: String,
        scope: SettingScope,
        env: ReadEnvironment,
    ): SettingsCatalogLogic.ValueValidation {
        // 先跑通用 L3 / L0 / 凭据拦截
        if (desc.riskLevel == SettingRiskLevel.L3_FORBIDDEN || desc.riskLevel == SettingRiskLevel.L0_DIAGNOSTIC || containsCredential(rawValue)) {
            return SettingsCatalogLogic.validateStaticValue(desc, rawValue)
        }

        return when (desc.key) {
            Keys.API_ACTIVE_PROFILE -> {
                val target = rawValue.trim()
                val profile = env.stored.providerProfiles.firstOrNull {
                    it.id == target || it.name.equals(target, ignoreCase = true)
                } ?: return SettingsCatalogLogic.ValueValidation.Invalid(
                    "未找到名为「$target」的已配置连接；已有连接：${env.stored.providerProfiles.joinToString("、") { "${it.name}(${it.id})" }}。",
                )
                SettingsCatalogLogic.ValueValidation.Valid(profile.id, "${profile.name} (${SettingsCatalogLogic.safeProviderName(profile.kind)})")
            }

            Keys.API_MODEL -> {
                val target = rawValue.trim()
                if (target.isEmpty() || target.length > 120 || target.any { it.isWhitespace() }) {
                    return SettingsCatalogLogic.ValueValidation.Invalid("模型 ID 不能为空且不能包含空白字符。")
                }
                val explicitProfileId = target.substringBefore("::", missingDelimiterValue = "").trim()
                val modelPart = if ("::" in target) target.substringAfter("::").trim() else target
                if (modelPart.isEmpty()) {
                    return SettingsCatalogLogic.ValueValidation.Invalid("请提供有效的模型 ID。")
                }
                val profile = if (explicitProfileId.isNotEmpty()) {
                    env.stored.providerProfiles.firstOrNull {
                        it.id == explicitProfileId || it.name.equals(explicitProfileId, ignoreCase = true)
                    } ?: return SettingsCatalogLogic.ValueValidation.Invalid("未找到指定连接「$explicitProfileId」。")
                } else {
                    env.stored.activeProfile
                }
                if (profile != null) {
                    val match = profile.catalogModels().firstOrNull { it.id.equals(modelPart, ignoreCase = true) }
                    if (match != null || explicitProfileId.isNotEmpty()) {
                        val modelId = match?.id ?: modelPart
                        return SettingsCatalogLogic.ValueValidation.Valid("${profile.id}::$modelId", "${profile.name} · $modelId")
                    }
                }
                // 跨连接精确匹配
                val crossMatch = env.stored.providerProfiles.mapNotNull { p ->
                    p.catalogModels().firstOrNull { it.id.equals(modelPart, ignoreCase = true) }?.let { p to it }
                }
                if (crossMatch.size == 1) {
                    val (p, m) = crossMatch.first()
                    return SettingsCatalogLogic.ValueValidation.Valid("${p.id}::${m.id}", "${p.name} · ${m.id}")
                }
                val fallbackProfile = profile
                    ?: return SettingsCatalogLogic.ValueValidation.Invalid("当前没有活跃的服务商连接。")
                SettingsCatalogLogic.ValueValidation.Valid(
                    "${fallbackProfile.id}::$modelPart",
                    "${fallbackProfile.name} · $modelPart",
                )
            }

            Keys.CHAT_CONTEXT_CAP -> {
                val trimmed = rawValue.trim()
                if (scope == SettingScope.CONVERSATION &&
                    trimmed.lowercase(Locale.ROOT) in setOf("follow", "follow_global", "跟随全局", "null", "clear", "重置")
                ) {
                    SettingsCatalogLogic.ValueValidation.Valid("FOLLOW", "跟随全局设置")
                } else {
                    SettingsCatalogLogic.validateStaticValue(desc, rawValue)
                }
            }

            Keys.CHAT_COMPACTION_MODE -> {
                val trimmed = rawValue.trim()
                if (scope == SettingScope.CONVERSATION &&
                    trimmed.lowercase(Locale.ROOT) in setOf("follow", "follow_global", "跟随全局", "null", "clear", "重置")
                ) {
                    SettingsCatalogLogic.ValueValidation.Valid("FOLLOW", "跟随全局设置")
                } else {
                    SettingsCatalogLogic.validateStaticValue(desc, rawValue)
                }
            }

            Keys.CHAT_COMPACT_MODEL -> {
                val trimmed = rawValue.trim()
                if (trimmed.isEmpty() || trimmed.lowercase(Locale.ROOT) in setOf("follow", "auto", "跟随当前", "跟随当前会话模型", "跟随辅助模型", "默认")) {
                    return SettingsCatalogLogic.ValueValidation.Valid("FOLLOW", "跟随辅助模型")
                }
                val pid = if ("::" in trimmed) trimmed.substringBefore("::").trim() else env.stored.activeProfileId
                val mid = if ("::" in trimmed) trimmed.substringAfter("::").trim() else trimmed
                val profile = env.stored.providerProfiles.firstOrNull {
                    it.id == pid || it.name.equals(pid, ignoreCase = true)
                } ?: return SettingsCatalogLogic.ValueValidation.Invalid("未找到压缩模型所属连接「$pid」。")
                if (mid.isEmpty() || mid.any { it.isWhitespace() }) {
                    return SettingsCatalogLogic.ValueValidation.Invalid("压缩模型 ID 无效。")
                }
                SettingsCatalogLogic.ValueValidation.Valid("${profile.id}::$mid", "${profile.name} · $mid")
            }

            Keys.PROMPT_CONVERSATION_PRESETS -> {
                val trimmed = rawValue.trim()
                if (trimmed.isEmpty() || trimmed.lowercase(Locale.ROOT) in setOf("none", "clear", "清空", "无")) {
                    return SettingsCatalogLogic.ValueValidation.Valid("", "不挂载任何预设")
                }
                val tokens = trimmed.split(',', '，', '\n').map(String::trim).filter(String::isNotEmpty)
                val resolved = mutableListOf<Preset>()
                for (tok in tokens) {
                    val found = env.allPresets.firstOrNull {
                        it.id.equals(tok, ignoreCase = true) || it.name.equals(tok, ignoreCase = true)
                    } ?: return SettingsCatalogLogic.ValueValidation.Invalid(
                        "未找到预设「$tok」；当前可用预设：${env.allPresets.joinToString("、") { it.name }.ifEmpty { "暂无" }}。",
                    )
                    if (resolved.none { it.id == found.id }) resolved += found
                }
                SettingsCatalogLogic.ValueValidation.Valid(
                    resolved.joinToString(",") { it.id },
                    resolved.joinToString(" → ") { it.name },
                )
            }

            Keys.MCP_SERVER_ENABLED -> {
                val trimmed = rawValue.trim()
                val sep = when {
                    '=' in trimmed -> '='
                    ':' in trimmed -> ':'
                    else -> return SettingsCatalogLogic.ValueValidation.Invalid("请使用「serverId=true/false」或「服务名=true/false」格式。")
                }
                val target = trimmed.substringBefore(sep).trim()
                val boolRaw = trimmed.substringAfter(sep).trim()
                val enabled = SettingsCatalogLogic.parseBoolean(boolRaw)
                    ?: return SettingsCatalogLogic.ValueValidation.Invalid("MCP 开关值无效，须为 true/false。")
                val server = env.mcp.firstOrNull {
                    it.id == target || it.name.equals(target, ignoreCase = true)
                } ?: return SettingsCatalogLogic.ValueValidation.Invalid(
                    "未找到已配置的 MCP 服务「$target」（不可通过助手新建 MCP 地址，请前往 MCP 页手动添加）。",
                )
                SettingsCatalogLogic.ValueValidation.Valid(
                    "${server.id}=$enabled",
                    "${server.name}：${SettingsCatalogLogic.formatBool(enabled)}",
                )
            }

            Keys.VOICE_OFFLINE_ASR_ENABLED -> {
                val res = SettingsCatalogLogic.validateStaticValue(desc, rawValue)
                if (res is SettingsCatalogLogic.ValueValidation.Valid && res.normalizedRaw == "true" &&
                    env.offlineState !is OfflineAsrModelState.Ready
                ) {
                    SettingsCatalogLogic.ValueValidation.Invalid("离线 SenseVoice 模型（约 228MB）尚未下载完成，请先前往「朗读与离线语音」页手动下载。")
                } else res
            }

            Keys.MEDIA_IMAGE_MODEL -> {
                val trimmed = rawValue.trim()
                if (trimmed.isEmpty() || trimmed.length > 120 || trimmed.any { it.isWhitespace() }) {
                    SettingsCatalogLogic.ValueValidation.Invalid("生图模型 ID 不能为空且不能包含空格。")
                } else {
                    SettingsCatalogLogic.ValueValidation.Valid(trimmed, trimmed)
                }
            }

            Keys.ZINE_MODEL_ID -> {
                val trimmed = rawValue.trim()
                if (trimmed.isEmpty() || trimmed.lowercase(Locale.ROOT) in setOf("auto", "自动", "默认")) {
                    SettingsCatalogLogic.ValueValidation.Valid("AUTO", "跟随辅助模型")
                } else if (trimmed.length > 120 || trimmed.any { it.isWhitespace() }) {
                    SettingsCatalogLogic.ValueValidation.Invalid("周刊模型 ID 不能包含空白字符且不超过 120 字。")
                } else {
                    SettingsCatalogLogic.ValueValidation.Valid(trimmed, trimmed)
                }
            }

            else -> SettingsCatalogLogic.validateStaticValue(desc, rawValue)
        }
    }

    private fun readRawAndDisplayForScope(
        desc: SettingDescriptor,
        scope: SettingScope,
        referenceNewValue: String,
        env: ReadEnvironment,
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
            )
        }
    }

    private fun buildSnapshot(desc: SettingDescriptor, env: ReadEnvironment): SettingValueSnapshot {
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

    private fun quickDisplayFor(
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
            Keys.PROMPT_DEFAULT_PREFERENCES -> previewText(stored.defaultPreferences)
            Keys.PROMPT_CONVERSATION_SYSTEM -> "会话级提示词"
            Keys.PROMPT_CONVERSATION_PRESETS -> "会话挂载预设"
            Keys.PROMPT_PRESETS_MANAGE -> "前往预设页管理"

            Keys.MEDIA_SEARCH_PROVIDER -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, media.searchProvider.name)
            Keys.MEDIA_IMAGE_MODEL -> media.imageModel
            Keys.MEDIA_IMAGE_ACTIVE_KEY_SLOT -> SettingsCatalogLogic.formatOptionLabel(desc.valueSpec, media.imageActiveKeySlot.toString())
            Keys.MEDIA_IMAGE_STUDIO_WATERMARK -> {
                val wm = runCatching {
                    appContext.getSharedPreferences(IMAGE_STUDIO_PREFS, Context.MODE_PRIVATE)
                        .getBoolean(IMAGE_STUDIO_WATERMARK_KEY, true)
                }.getOrDefault(true)
                SettingsCatalogLogic.formatBool(wm)
            }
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
                val ready = listOf(media.hasImageApiKey, media.visionApiKey.isNotBlank(), media.speechApiKey.isNotBlank(), media.hasEmbedding).count { it }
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

    private suspend fun applySingleWrite(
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
            Keys.MEDIA_IMAGE_STUDIO_WATERMARK -> {
                appContext.getSharedPreferences(IMAGE_STUDIO_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(IMAGE_STUDIO_WATERMARK_KEY, rawValue.toBoolean())
                    .apply()
            }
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
                medicationStore.setGraceHours(rawValue.toInt())
                syncZineSchedulerSafely()
            }
            Keys.REWARD_ENABLED -> rewardStore.setEnabled(rawValue.toBoolean())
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

    private suspend fun updateMediaConfig(transform: (MediaConfig) -> MediaConfig): MediaConfig {
        val current = mediaConfigStore.flow.first()
        val updated = transform(current)
        mediaConfigStore.save(updated, chatProfileId = null)
        latestMediaConfig = updated
        return updated
    }

    private suspend fun updateNetworkPrefs(transform: (NetworkPreferences) -> NetworkPreferences) {
        val current = NetworkRouting.flow.first()
        val updated = transform(current)
        NetworkRouting.save(updated)
        latestNetworkPrefs = updated
    }

    private fun syncZineSchedulerSafely() {
        if (appContext is App) {
            runCatching { ZineScheduler.sync(appContext) }
        }
    }

    private fun previewText(value: String): String {
        val clean = value.trim()
        if (clean.isEmpty()) return "(未设置)"
        return if (clean.length <= 36) clean else clean.take(36) + "…"
    }

    companion object {
        private const val IMAGE_STUDIO_PREFS = "image_studio_prefs"
        private const val IMAGE_STUDIO_WATERMARK_KEY = "watermark"
    }
}
