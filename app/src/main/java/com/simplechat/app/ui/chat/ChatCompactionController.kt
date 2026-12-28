package com.simplechat.app.ui.chat

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.simplechat.app.R
import com.simplechat.app.data.ContextBudget
import com.simplechat.app.data.Res
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.userMessage
import com.simplechat.app.db.CompactionEntity
import com.simplechat.app.db.MessageTree
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.StreamEvent
import com.simplechat.app.net.TokenizerFamily
import com.simplechat.app.net.anthropic.isNativeClaudeEndpoint
import com.simplechat.app.net.streamPlainText
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** 手动、发前和后台压缩共用批次提交逻辑。切换会话只取消手动预览。 */
internal class ChatCompactionController(private val chat: ChatSession) {
    private val currentConversationId get() = chat.currentConversationId
    private val messages = chat.messages
    private val repository = chat.repository
    private val replies = chat.replies
    private val settings get() = chat.configuration.settings
    private val stored get() = chat.configuration.stored
    private val globalSettings get() = chat.configuration.globalSettings
    private val switching get() = chat.conversations.switching

    /** 当前会话全部压缩摘要记录（按 updatedAt 升序）；`active` 取当前活跃路径最深的一条。 */
    var storedCompactions by mutableStateOf<List<CompactionEntity>>(emptyList())
        private set
    val active: CompactionEntity? by derivedStateOf {
        MessageTree.selectActiveCompaction(
            compactions = storedCompactions,
            conversationId = currentConversationId,
            pathMessageIds = chat.statsPath.map { it.id },
        )
    }

    /** 正在运行后台/手动压缩的会话 ID；仅在与当前会话一致时显示压缩态。 */
    var compactingConversationId by mutableStateOf<String?>(null)
        private set
    /** 正在运行发前 Tier-3 同步硬保护压缩的会话 ID。 */
    var preSendCompactingConversationId by mutableStateOf<String?>(null)
        private set

    val compacting: Boolean
        get() = currentConversationId != null &&
            (compactingConversationId == currentConversationId ||
                preSendCompactingConversationId == currentConversationId)

    /** 压缩过程中的流式预览，让用户看到"它在写什么"（仅归属当前会话时展示）。 */
    private var rawCompactPreview by mutableStateOf("")
    val compactPreview: String
        get() = if (compactingConversationId != null && compactingConversationId == currentConversationId) {
            rawCompactPreview
        } else {
            ""
        }

    private var compactJob: Job? = null
    var compactionEditJob: Job? = null
        private set
    private var compactJobIsAuto = false
    private var compactGeneration = 0

    private val autoCompactBlocked = mutableMapOf<String, CompactionRetry>()

    fun autoCompactCoolingDown(id: String, path: List<UiMessage>) =
        autoCompactBlocked[id]?.applies(path, android.os.SystemClock.elapsedRealtime()) == true

    private fun deferAutoCompact(id: String, retryable: Boolean = true, anchor: String? = null) {
        val backoff = if (retryable) 60_000L else 300_000L
        autoCompactBlocked[id] = CompactionRetry(anchor, android.os.SystemClock.elapsedRealtime() + backoff)
    }

    fun clearCooldown(id: String) {
        autoCompactBlocked.remove(id)
    }

    fun clearCooldowns() {
        autoCompactBlocked.clear()
    }

    fun replaceRecords(records: List<CompactionEntity>) {
        storedCompactions = records
    }

    suspend fun awaitCurrentJob() {
        if (compactingConversationId != null && compactingConversationId == currentConversationId) {
            compactJob?.join()
        }
    }

    fun beginPreSend(id: String) {
        preSendCompactingConversationId = id
    }

    fun endPreSend(id: String) {
        if (preSendCompactingConversationId == id) preSendCompactingConversationId = null
    }

    private fun compactSystemPromptFor(mode: CompactionPromptMode, budget: CompactionSummaryBudget): String {
        val style = if (mode == CompactionPromptMode.GENERAL) R.string.prompt_compact_system_general
            else R.string.prompt_compact_system
        return Res.get(style) + "\n\n" +
            Res.get(R.string.prompt_compact_rules, budget.targetTokens, budget.targetCjkChars)
    }

    private suspend fun executeCompaction(
        prepared: PreparedCompaction,
        auto: Boolean,
        publishPreview: Boolean,
    ): CompactionEntity? {
        val compactKind = prepared.compactConnection.activeProfile?.kind
            ?: runCatching { ProviderKind.valueOf(prepared.compactConnection.providerId) }
                .getOrDefault(ProviderKind.DEEPSEEK)
        if (auto && !prepared.compactConnection.hasKey && compactKind != ProviderKind.OPENCODE_GO) {
            return null
        }

        val compactFamily = TokenizerFamily.forModel(prepared.compactModel.id)
        val maxTotalChars = ContextBudget.maxCompactionTranscriptChars(
            compactModel = prepared.compactModel,
            cjkTokensPerChar = compactFamily.cjkTokensPerChar,
        )
        val compactMaxOutput = requireNotNull(ContextBudget.compactionPlan(prepared.compactModel).requestMaxTokens)
        val recapIntro = recapIntroFor(prepared.mode, prepared.immersiveRoleplay)

        val previousSummary = prepared.existingOnBranch?.summary?.takeIf { it.isNotBlank() }
        val existingHeader = Res.get(R.string.prompt_compact_existing)
        val newHeader = Res.get(R.string.prompt_compact_new)
        val userPrefix = Res.get(R.string.prompt_user_prefix)
        val aiPrefix = Res.get(R.string.prompt_ai_prefix)
        val hasImageMarker = Res.get(R.string.prompt_has_image)

        val existing = prepared.existingOnBranch
        val scope = repository.compactionScopeFor(prepared.conversationId, prepared.activePathIds, existing?.scopeMessageId)
        // Keep an inherited clear effective on future forks before the new coverage anchor.
        val localRecord = existing?.takeIf { it.scopeMessageId == scope && it.summary.isNotBlank() }
        val targetId = localRecord?.id ?: UUID.randomUUID().toString()
        val createdAt = localRecord?.createdAt ?: System.currentTimeMillis()
        val protocol = resolveCompactionProtocol(prepared.compactConnection, compactKind)
        val candidates = prepared.toSummarize
        val refine = candidates.isEmpty()
        val windows = CompactionWindows(
            candidates, existingHeader, newHeader, userPrefix, aiPrefix, hasImageMarker,
            maxTotalChars.coerceAtMost(CompactionOverview.SECTION_CHARS), AlieStickers::compactionText,
        )
        val checkpoints = CompactionCheckpoints(
            candidates, prepared.activePathIds, existing, prepared.mode, prepared.chatFamily, recapIntro,
        )
        var lastCommitted: CompactionEntity? = null

        fun stopWithError(reason: String, retryable: Boolean = true): CompactionEntity? {
            if (currentConversationId == prepared.conversationId) {
                chat.banner = Res.get(R.string.compact_failed_detail, reason)
            }
            if (auto) deferAutoCompact(prepared.conversationId, retryable, prepared.activePathIds.lastOrNull())
            return lastCommitted
        }

        // 手动重新压缩即使没有可合并的新消息，也可单独精简旧摘要一次。
        do {
            val window = withContext(Dispatchers.Default) {
                if (refine) {
                    ContextCompactionPolicy.nextCompactionBatch(
                        previousSummary, emptyList(), existingHeader, newHeader, userPrefix, aiPrefix, hasImageMarker,
                        maxTotalChars = maxTotalChars,
                    )?.let { CompactionWindow(it, 0, true) }
                } else {
                    // Each new section is independent of the prior overview. Do not pay to
                    // summarize that overview again or displace a turn from a small window.
                    windows.next(null)
                }
            } ?: return stopWithError(Res.get(R.string.compact_input_too_large), retryable = false)
            val batch = window.batch
            val budget = compactionSummaryBudget(
                prepared.mode, batch, previousSummary.takeIf { refine }, compactFamily, compactMaxOutput,
            )

            val collected = StringBuilder()
            var failure: String? = null
            var stoppedNormally = false
            var streamCompleted = false
            var retryable = true
            try {
                chat.chatApi.streamPlainText(
                    stored = prepared.compactConnection,
                    model = prepared.compactModel,
                    openCodeSessionId = chat.openCodeSessionId,
                    systemPrompt = compactSystemPromptFor(prepared.mode, budget),
                    userPrompt = batch.transcript,
                    maxTokens = budget.maxTokens,
                    temperature = 0.3,
                    protocol = protocol,
                    requireTerminalEvent = true,
                ).collect { event ->
                    val chunk = when (event) {
                        is StreamEvent.Content -> event.text
                        is StreamEvent.TextDelta -> event.text
                        is StreamEvent.BlockStart -> (event.block as? ReplyBlock.Text)?.text
                        else -> null
                    }
                    if (chunk != null) {
                        collected.append(chunk)
                        if (publishPreview && compactingConversationId == prepared.conversationId) {
                            rawCompactPreview = collected.toString()
                        }
                    }
                    when (event) {
                        is StreamEvent.Error -> { failure = event.message; retryable = event.retryable }
                        is StreamEvent.Stopped -> {
                            if (ContextCompactionPolicy.isCompactionStopIncomplete(event.reason)) {
                                failure = Res.get(R.string.compact_incomplete_error, event.reason.orEmpty())
                            } else if (!event.reason.isNullOrBlank()) {
                                stoppedNormally = true
                            }
                        }
                        StreamEvent.Done -> streamCompleted = true
                        else -> Unit
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Exception) {
                failure = t.userMessage()
            }

            if (failure == null && (!streamCompleted || (protocol == ApiStyle.ANTHROPIC && !stoppedNormally))) {
                failure = Res.get(R.string.compact_missing_stop)
            }

            val batchSummary = collected.toString().trim()
            if (failure != null || batchSummary.isEmpty()) {
                return stopWithError(failure ?: Res.get(R.string.error_no_content), retryable)
            }

            val result = withContext(Dispatchers.Default) { checkpoints.add(window, batchSummary) } ?: continue
            if (!result.savesTokens) {
                // The next complete turn may amortize the first recap's header.
                if (result.overview.isNotEmpty() && windows.hasNext) continue
                if (currentConversationId == prepared.conversationId) chat.banner = Res.get(R.string.compact_no_saving)
                if (auto) deferAutoCompact(prepared.conversationId, anchor = prepared.activePathIds.lastOrNull())
                return lastCommitted
            }

            val entity = CompactionEntity(
                id = targetId,
                conversationId = prepared.conversationId,
                throughMessageId = result.through,
                scopeMessageId = scope,
                summary = result.overview,
                segments = result.segments,
                createdAt = createdAt,
                updatedAt = System.currentTimeMillis(),
            )
            if (!repository.commitCompaction(entity, lastCommitted ?: existing, prepared.activePathIds)) {
                // A newer edit or a different live branch owns the summary now.
                val live = repository.getCompactions(prepared.conversationId)
                if (currentConversationId == prepared.conversationId) storedCompactions = live
                return MessageTree.selectActiveCompaction(live, prepared.conversationId, prepared.activePathIds)
            }
            if (currentConversationId == prepared.conversationId) {
                storedCompactions = storedCompactions.filterNot { it.id == entity.id } + entity
            }
            checkpoints.committed(result)
            lastCommitted = entity
        } while (windows.hasNext)

        autoCompactBlocked.remove(prepared.conversationId)
        return lastCommitted
    }

    suspend fun performCompaction(
        conversationId: String,
        path: List<UiMessage>,
        compactions: List<CompactionEntity>,
        connection: StoredSettings,
        conversationSettings: ConversationSettings,
        auto: Boolean,
        forceHardGuard: Boolean = false,
        publishPreview: Boolean = true,
    ): CompactionEntity? {
        val (prepared, skipReason) = chat.context.prepareCompactionPlan(
            conversationId = conversationId,
            path = path,
            compactions = compactions,
            connection = connection,
            conversationSettings = conversationSettings,
            auto = auto,
            forceHardGuard = forceHardGuard,
        )
        if (prepared == null) {
            if (!auto && skipReason == CompactionSkipReason.TOO_FEW_MESSAGES && currentConversationId == conversationId) {
                chat.banner = Res.get(R.string.compact_too_few)
            }
            return null
        }
        return executeCompaction(prepared, auto = auto, publishPreview = publishPreview)
    }

    /**
     * 压缩上下文：把较早的对话交给模型总结成结构化「前情提要 / 上下文摘要」。
     *
     * 三件事刻意分开：
     * - **不删本地消息** —— 压缩只影响发给 API 的消息序列
     * - **动态保留近期完整消息** —— 按空间占比保留最近几轮原文（至少 2 轮）
     * - **摘要可读可改** —— AI 记错细节时用户能直接修正（见 [updateCompactionSummary]）
     */
    fun compactContext(auto: Boolean = false) {
        if (compacting || chat.isStreaming || switching) return
        val conversationId = currentConversationId ?: return
        if (auto && compactJob?.isActive == true) return

        if (compactJob?.isActive == true) {
            cancelCompaction()
        }

        val token = ++compactGeneration
        compactingConversationId = conversationId
        compactJobIsAuto = auto
        rawCompactPreview = ""
        if (!auto) chat.banner = null
        val previousEdit = compactionEditJob

        val launched = chat.scope.launch {
            try {
                previousEdit?.join()
                if (currentConversationId != conversationId || switching) return@launch
                performCompaction(
                    conversationId = conversationId,
                    path = messages.toList(),
                    compactions = storedCompactions,
                    connection = stored,
                    conversationSettings = settings,
                    auto = auto,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (currentConversationId == conversationId) {
                    chat.banner = Res.get(R.string.compact_failed_detail, error.userMessage())
                }
                if (auto) deferAutoCompact(conversationId)
            } finally {
                if (compactGeneration == token) {
                    compactJob = null
                    compactingConversationId = null
                    compactJobIsAuto = false
                    rawCompactPreview = ""
                }
            }
        }
        if (compactGeneration == token) {
            compactJob = launched.takeIf { !it.isCompleted }
            if (launched.isCompleted) {
                compactingConversationId = null
                compactJobIsAuto = false
                rawCompactPreview = ""
            }
        }
    }

    fun clearCompaction() = updateCompactionSummary("")

    fun updateCompactionSummary(text: String) {
        val conversationId = currentConversationId ?: return
        if (active == null) return
        val pathIds = messages.map { it.id }
        val previousEdit = compactionEditJob
        val runningCompaction = compactJob.takeIf { compactingConversationId == conversationId }
        val preparingTurn = replies[conversationId]?.job.takeIf { preSendCompactingConversationId == conversationId }
        compactionEditJob = chat.scope.launch {
            try {
                previousEdit?.join()
                runningCompaction?.join()
                preparingTurn?.join()
                val existing = MessageTree.selectActiveCompaction(
                    repository.getCompactions(conversationId), conversationId, pathIds,
                ) ?: return@launch
                val scope = repository.compactionScopeFor(conversationId, pathIds, existing.scopeMessageId)
                val now = System.currentTimeMillis()
                val local = existing.scopeMessageId == scope
                val summary = text.trim()
                val updated = existing.copy(
                    id = if (local) existing.id else UUID.randomUUID().toString(),
                    scopeMessageId = scope,
                    throughMessageId = if (summary.isEmpty()) scope else existing.throughMessageId,
                    summary = summary,
                    segments = emptyList(),
                    createdAt = if (local) existing.createdAt else now,
                    updatedAt = now,
                )
                if (!repository.commitCompaction(updated, existing, pathIds)) return@launch
                if (currentConversationId == conversationId) {
                    storedCompactions = storedCompactions.filterNot { it.id == updated.id } + updated
                }
                autoCompactBlocked.remove(conversationId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (currentConversationId == conversationId) chat.banner = error.userMessage()
            }
        }
    }

    fun cancelCompaction() {
        compactGeneration++
        compactJob?.cancel()
        compactJob = null
        compactingConversationId = null
        compactJobIsAuto = false
        rawCompactPreview = ""
    }

    /** 切换会话时仅取消前台手动压缩预览，不中断正在后台完成的自动压缩。 */
    fun cancelManualCompaction() {
        if (!compactJobIsAuto) {
            cancelCompaction()
        }
    }

    /**
     * 回复落地后，估算占用达到可用输入上限的 78% 时在后台静默压缩较早历史。
     *
     * 支持切走会话后的后台自动压缩：即使用户已打开其他对话，仍会从数据库读取该会话的
     * 最新活跃路径与压缩记录，安静完成压缩而不干扰前台界面。
     *
     * 自动失败按当前路径短暂退避，手动压缩成功或调整配置后解除。
     */
    fun maybeAutoCompact(conversationId: String) {
        if (!globalSettings.autoCompact) return
        if (conversationId == currentConversationId && autoCompactCoolingDown(conversationId, messages)) return
        if (replies.isStreaming(conversationId)) return
        if (compactJob?.isActive == true) return

        if (currentConversationId == conversationId && !switching) {
            if (chat.context.resolveCompactionTarget(stored) == null) return
            val stats = chat.metrics.contextStats
            if (!ContextBudget.shouldCompact(stats.usedTokens, stats.windowTokens)) return
            compactContext(auto = true)
            return
        }

        val connection = chat.configuration.settingsForConversation(conversationId)
            ?: chat.configuration.defaultsForConversation(conversationId)
        val kind = runCatching { ProviderKind.valueOf(connection.providerId) }
            .getOrDefault(ProviderKind.DEEPSEEK)
        val model = ModelCatalog.find(kind, connection.modelId).let { found ->
            connection.activeProfile?.applyOverrides(found) ?: found
        }
        if (chat.context.resolveCompactionTarget(connection) == null) return

        val token = ++compactGeneration
        val launched = chat.scope.launch {
            try {
                val path = repository.loadActivePath(conversationId)
                if (autoCompactCoolingDown(conversationId, path)) return@launch
                if (replies.isStreaming(conversationId)) return@launch
                val compactions = repository.getCompactions(conversationId)
                val conversation = repository.findConversation(conversationId)
                val enabledPresetIds = if (conversation != null) {
                    repository.getEnabledPresetIds(conversationId)
                } else emptyList()
                val convSettings = ConversationSettings(
                    mode = conversation?.mode?.toConversationModeSafe() ?: ConversationMode.CREATIVE,
                    systemPrompt = conversation?.systemPrompt.orEmpty(),
                    enabledPresetIds = enabledPresetIds,
                    model = model,
                    reasoningLevel = runCatching { ReasoningLevel.valueOf(connection.reasoningLevelId) }
                        .getOrDefault(ReasoningLevel.OFF),
                    temperature = connection.temperature,
                    topP = connection.topP,
                    maxTokens = ContextBudget.effectiveMaxOutputTokens(
                        model,
                        connection.maxTokens.takeIf { it > 0 },
                    ),
                    defaultPreferences = connection.defaultPreferences,
                    globalSystemPrompt = connection.globalSystemPrompt,
                )
                if (!chat.metrics.shouldCompactInBackground(
                        conversationId, path, compactions, connection, convSettings, kind,
                    )
                ) return@launch
                compactingConversationId = conversationId
                compactJobIsAuto = true
                rawCompactPreview = ""

                performCompaction(
                    conversationId = conversationId,
                    auto = true,
                    path = path,
                    compactions = compactions,
                    connection = connection,
                    conversationSettings = convSettings,
                    publishPreview = true,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (currentConversationId == conversationId) {
                    chat.banner = Res.get(R.string.compact_failed_detail, error.userMessage())
                }
                deferAutoCompact(conversationId)
            } finally {
                if (compactGeneration == token) {
                    compactJob = null
                    compactingConversationId = null
                    compactJobIsAuto = false
                    rawCompactPreview = ""
                }
            }
        }
        if (compactGeneration == token) {
            compactJob = launched.takeIf { !it.isCompleted }
            if (launched.isCompleted) {
                compactingConversationId = null
                compactJobIsAuto = false
                rawCompactPreview = ""
            }
        }
    }
}

/**
 * 解析压缩请求实际使用的协议：
 * - 显式指定 `ANTHROPIC` / `OPENAI` 时严格尊重（兼容仅开放 Anthropic Messages 的自定义代理）；
 * - `AUTO` 时原生 Claude 端点走 `ANTHROPIC`，DeepSeek 维持历史 `OPENAI` 补全路径，其余交由 [StoredSettings.resolvedApiStyle]。
 */
internal fun resolveCompactionProtocol(connection: StoredSettings, providerKind: ProviderKind): ApiStyle =
    when (connection.apiStyleId.trim().uppercase(Locale.ROOT)) {
        "ANTHROPIC" -> ApiStyle.ANTHROPIC
        "OPENAI" -> ApiStyle.OPENAI
        else -> when {
            isNativeClaudeEndpoint(connection.baseUrl) -> ApiStyle.ANTHROPIC
            providerKind == ProviderKind.DEEPSEEK -> ApiStyle.OPENAI
            else -> connection.resolvedApiStyle
        }
    }
