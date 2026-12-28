package com.simplechat.app.settings.catalog

import android.content.Context
import android.os.Build
import com.simplechat.app.BuildConfig
import com.simplechat.app.balance.BalanceController
import com.simplechat.app.balance.BalanceMonitor
import com.simplechat.app.balance.DeepSeekBalance
import com.simplechat.app.balance.TokenLedgerStore
import com.simplechat.app.balance.TokenLedgerWindow
import com.simplechat.app.data.ContextBudget
import com.simplechat.app.embedding.SemanticIndexer
import com.simplechat.app.media.hasSpeechOutput
import com.simplechat.app.medication.MedicationNudge
import com.simplechat.app.medication.MedicationReminder
import com.simplechat.app.memory.MemoryReminderTime
import com.simplechat.app.memory.MemoryRules
import com.simplechat.app.memory.isAdventureMemory
import com.simplechat.app.notes.StickyNoteReminderRules
import com.simplechat.app.notes.StickyNoteStatus
import com.simplechat.app.net.GatewayKeyHealthStatus
import com.simplechat.app.net.GatewayKeyPool
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.anthropic.AnthropicRequest
import com.simplechat.app.system.LiveUpdates
import com.simplechat.app.ui.chat.ReasoningLevel
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class SettingsCatalogDiagnostics(
    private val appContext: Context,
    private val gatewayKeyPool: GatewayKeyPool,
    private val balanceController: BalanceController,
    private val deepSeekBalance: BalanceMonitor<DeepSeekBalance>,
    private val tokenLedgerStore: TokenLedgerStore,
    private val semanticIndexer: SemanticIndexer,
    private val loadReadEnvironment: suspend (SettingsAssistantContext) -> SettingsReadEnvironment,
) {
    suspend fun readDiagnosticsJson(ctx: SettingsAssistantContext): String = withContext(Dispatchers.IO) {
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
                    put("tts_configured", env.media.hasSpeechOutput)
                    put("tts_model", if (env.media.useCompatibleTts) env.media.ttsCompatibleModel else env.media.ttsModel)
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
                    val adventures = env.memory.entries.count { it.isAdventureMemory }
                    put("entry_count", env.memory.entries.size - adventures)
                    put("max_entries", MemoryRules.MAX_ENTRIES)
                    put("adventure_entry_count", adventures)
                    put("max_adventure_entries", MemoryRules.MAX_ADVENTURE_ENTRIES)
                    put("reminders_enabled", env.memory.remindersEnabled)
                    put("pending_reminders", pendingMemReminders)
                    put("background_reminder_cloud", env.memory.backgroundReminderCloud)
                    put("conversation_paused", ctx.activeConversationId != null && ctx.activeConversationId in env.memory.pausedConversationIds)
                },
            )
            put(
                "sticky_notes",
                buildJsonObject {
                    val activeNotes = env.stickyNotes.notes.filter { it.status == StickyNoteStatus.ACTIVE }
                    val pendingStickyReminders = activeNotes.count { StickyNoteReminderRules.isPending(it, nowMs) }
                    put("reminders_enabled", env.stickyNotes.remindersEnabled)
                    put("active_count", activeNotes.size)
                    put("pending_reminders", pendingStickyReminders)
                },
            )
            put(
                if (env.medication.privacyEnabled) "zine" else "medication_and_zine",
                buildJsonObject {
                    if (!env.medication.privacyEnabled) {
                        val medStatus = MedicationNudge.status(env.medication, ZonedDateTime.now())
                        put("medication_enabled", env.medication.enabled)
                        put("medication_anytime", env.medication.anytime)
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

    suspend fun runHealthCheck(ctx: SettingsAssistantContext): List<SettingHealthItem> =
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
                    stickyNotesState = env.stickyNotes,
                ),
            )
        }
}
