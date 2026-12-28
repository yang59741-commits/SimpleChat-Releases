package com.simplechat.app.settings.assistant

import com.simplechat.app.balance.TokenLedgerStore
import com.simplechat.app.data.SettingsStore
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.auxiliaryConnection
import com.simplechat.app.data.auxiliaryModel
import com.simplechat.app.data.userMessage
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingsAssistantContext
import com.simplechat.app.settings.catalog.SettingsCatalogEngine
import com.simplechat.app.settings.catalog.SettingsChangeProposal
import com.simplechat.app.settings.catalog.SettingsNavigationAction
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 独立隔离的「设置助手」状态机与流式编排控制器。
 *
 * 架构边界：
 * - 纯内存多轮会话态（[state]），**绝不写入 Room `conversations`/`messages`**，
 *   从源头避免污染聊天历史、上下文压缩、长期记忆提取、跨会话检索/向量索引与每周周刊；
 * - 仅在产生真实模型 Token 消耗时按 `conversationId = "__settings_assistant__"` 记入 [TokenLedgerStore]；
 * - 互斥关闭 `webSearch`、历史检索、长期记忆工具、Remote MCP 与外部附件，切断间接提示词注入链路；
 * - 支持 OpenAI 兼容与 Anthropic 兼容双协议，并对不支持原生 Function Calling 的中转/小模型提供
 *   HTTP 400 自动缓存与同轮无缝 `streamPlainText` + [SettingsActionFallbackParser] 降级。
 */
class SettingsAssistantController internal constructor(
    private val engine: SettingsCatalogEngine,
    chatApi: ChatApi,
    private val readStoredSettings: suspend () -> StoredSettings,
    storedSettingsFlow: Flow<StoredSettings>?,
    openCodeSessionId: String,
    tokenLedgerStore: TokenLedgerStore?,
    private val scope: CoroutineScope,
    nowMs: () -> Long,
) {
    constructor(
        engine: SettingsCatalogEngine,
        chatApi: ChatApi,
        settingsStore: SettingsStore,
        openCodeSessionId: String,
        tokenLedgerStore: TokenLedgerStore? = null,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ) : this(
        engine = engine,
        chatApi = chatApi,
        readStoredSettings = { settingsStore.currentOrNull() ?: settingsStore.flow.first() },
        storedSettingsFlow = settingsStore.flow,
        openCodeSessionId = openCodeSessionId,
        tokenLedgerStore = tokenLedgerStore,
        scope = scope,
        nowMs = System::currentTimeMillis,
    )

    private val _state = MutableStateFlow(SettingsAssistantUiState())
    val state: StateFlow<SettingsAssistantUiState> = _state.asStateFlow()

    @Volatile
    private var currentContext: SettingsAssistantContext = SettingsAssistantContext()

    @Volatile private var englishUi = java.util.Locale.getDefault().language != "zh"
    private fun uiText(zh: String, en: String) = if (englishUi) en else zh

    private val prompts = SettingsAssistantPrompts(engine, state)
    private val modelTurn = SettingsAssistantModelTurn(
        engine, chatApi, openCodeSessionId, tokenLedgerStore, nowMs, _state, prompts, ::uiText,
    )
    private val actionLock = Mutex()
    private var streamJob: Job? = null
    private var refreshJob: Job? = null

    init {
        storedSettingsFlow?.let { flow ->
            scope.launch {
                flow.collect { stored ->
                    applyStoredConnectionMeta(stored)
                }
            }
        }
    }

    /** 检查输入是否包含疑似敏感凭据，供 UI 实时阻断提示。 */
    fun containsCredential(text: String): Boolean = engine.containsCredential(text)

    /** 打开设置助手时调用：无需 API Key 即刻刷新离线体检、本地搜索与当前连接态。 */
    fun open(ctx: SettingsAssistantContext = currentContext) {
        dismissPrefilledError()
        refreshContext(ctx)
    }

    /** 刷新关联的当前会话上下文及离线状态快照。 */
    fun refreshContext(ctx: SettingsAssistantContext) {
        currentContext = ctx
        _state.update {
            it.copy(
                activeConversationTitle = ctx.activeConversationTitle?.takeIf { t -> t.isNotBlank() },
                lastConnectivityUndo = engine.lastConnectivityUndo(),
            )
        }
        refreshLocalState(ctx)
    }

    /** 零模型刷新离线健康体检、连接元信息与当前本地搜索结果。 */
    fun refreshLocalState(ctx: SettingsAssistantContext = currentContext) {
        currentContext = ctx
        refreshJob?.cancel()
        refreshJob = scope.launch {
            refreshLocalStateSuspend(ctx)
        }
    }

    /** 离线本地实时检索设置目录（无需 API Key / 联网）。 */
    fun updateLocalSearch(query: String) {
        val hits = if (query.isBlank()) {
            emptyList()
        } else {
            runCatching { engine.search(query = query.trim(), limit = LOCAL_SEARCH_LIMIT, ctx = currentContext) }
                .getOrDefault(emptyList())
        }
        _state.update {
            it.copy(
                localSearchQuery = query,
                localSearchHits = hits,
            )
        }
    }

    /** 从聊天报错 Banner 联动带入脱敏错误上下文进入排查态。 */
    fun prefillTroubleshoot(
        errorMessage: String,
        ctx: SettingsAssistantContext = currentContext,
        autoAsk: Boolean = false,
    ) {
        val cleaned = errorMessage.takeUnless(engine::containsCredential)
            ?.trim()?.take(MAX_ERROR_BANNER_CHARS)?.takeIf { it.isNotEmpty() }
        _state.update {
            it.copy(
                activeConversationTitle = ctx.activeConversationTitle?.takeIf { t -> t.isNotBlank() },
                prefilledErrorBanner = cleaned,
                lastConnectivityUndo = engine.lastConnectivityUndo(),
            )
        }
        refreshLocalState(ctx)
        if (autoAsk && cleaned != null && !_state.value.streaming) {
            sendMessage(uiText(
                "刚刚聊天报错了，请帮我排查当前配置原因并给出修复建议。",
                "My last chat failed. Please check my settings and suggest a fix.",
            ), ctx)
        }
    }

    fun dismissPrefilledError() {
        _state.update { it.copy(prefilledErrorBanner = null) }
    }

    /** 发送一条设置助手消息（隔离会话，绝不落库）。 */
    fun sendMessage(
        text: String,
        ctx: SettingsAssistantContext = currentContext,
    ) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        if (_state.value.streaming || streamJob?.isActive == true) return

        // 安全红线：疑似密钥/令牌绝不发往模型，也不在消息泡中回显明文
        if (engine.containsCredential(trimmed)) {
            val warningMsg = SettingsAssistantMessage(
                id = newId("cred"),
                role = SettingsAssistantRole.SYSTEM_NOTE,
                text = uiText("检测到疑似 API 密钥或认证令牌，已本地拦截且未发送给模型。密钥和网关地址请点击下方按钮前往对应页面安全填写。", "This message appears to contain a credential. Use the settings page below to enter the key or gateway address."),
                navActions = listOf(
                    SettingsNavigationAction(AppSettingRoute.API_KEYS, uiText(AppSettingRoute.API_KEYS.labelZh, AppSettingRoute.API_KEYS.labelEn)),
                    SettingsNavigationAction(AppSettingRoute.SERVICES, uiText(AppSettingRoute.SERVICES.labelZh, AppSettingRoute.SERVICES.labelEn)),
                ),
            )
            _state.update { it.copy(messages = (it.messages + warningMsg).takeLast(MAX_UI_MESSAGES)) }
            return
        }

        currentContext = ctx
        val turnContext = ctx.copy(lastErrorMessage = _state.value.prefilledErrorBanner)
        _state.update {
            it.copy(
                activeConversationTitle = ctx.activeConversationTitle?.takeIf { t -> t.isNotBlank() },
                prefilledErrorBanner = null,
            )
        }

        val userMsg = SettingsAssistantMessage(
            id = newId("user"),
            role = SettingsAssistantRole.USER,
            text = trimmed,
        )
        val replyId = newId("asst")

        val priorHistory = prompts.buildHistoryPairs(_state.value.messages)

        streamJob = scope.launch {
            try {
                val stored = runCatching { readStoredSettings() }.getOrElse { StoredSettings() }
                applyStoredConnectionMeta(stored)
                val connection = stored.auxiliaryConnection()
                if (connection == null) {
                    val offlineReply = prompts.buildOfflineReply(replyId, trimmed, turnContext, ::uiText)
                    _state.update {
                        it.copy(
                            messages = (it.messages + userMsg + offlineReply).takeLast(MAX_UI_MESSAGES),
                            streaming = false,
                        )
                    }
                    refreshLocalStateSuspend(ctx)
                    return@launch
                }

                val placeholder = SettingsAssistantMessage(
                    id = replyId,
                    role = SettingsAssistantRole.ASSISTANT,
                    text = "",
                    streaming = true,
                    statusHint = uiText("正在分析设置问题…", "Checking settings…"),
                )
                _state.update {
                    it.copy(
                        messages = (it.messages + userMsg + placeholder).takeLast(MAX_UI_MESSAGES),
                        streaming = true,
                    )
                }

                modelTurn.executeModelTurn(
                    replyId = replyId,
                    userText = trimmed,
                    priorHistory = priorHistory,
                    stored = connection,
                    providerKind = resolveProviderKind(connection.providerId),
                    ctx = turnContext,
                )
            } catch (cancelled: CancellationException) {
                modelTurn.patchMessage(replyId) {
                    it.copy(streaming = false, statusHint = null)
                }
                throw cancelled
            } catch (error: Exception) {
                val msg = safeErrorText(error)
                modelTurn.patchMessage(replyId) {
                    it.copy(
                        streaming = false,
                        statusHint = null,
                        errorMessage = msg,
                    )
                }
            } finally {
                _state.update { it.copy(streaming = false) }
                streamJob = null
            }
        }
    }

    /** 中断当前设置助手流式生成。 */
    fun stopStreaming() {
        val activeJob = streamJob
        streamJob = null
        activeJob?.cancel()
        _state.update { current ->
            current.copy(
                streaming = false,
                messages = current.messages.map { msg ->
                    if (msg.streaming) msg.copy(streaming = false, statusHint = null) else msg
                },
            )
        }
    }

    /** 清空设置助手内存会话（不影响主聊天或已保存的断连回退快照）。 */
    fun clearConversation() {
        stopStreaming()
        _state.update {
            it.copy(
                messages = emptyList(),
                proposalStatuses = emptyMap(),
                proposalUndoSnapshots = emptyMap(),
                proposalFeedback = emptyMap(),
                prefilledErrorBanner = null,
                lastConnectivityUndo = engine.lastConnectivityUndo(),
            )
        }
    }

    /** 用户确认应用提案中勾选的条目（Proposal-Only 唯一写入口）。 */
    fun offerRecipe(index: Int, label: String) {
        val values = when (index) {
            0 -> listOf("chat.web_search" to "false", "zine.allow_background_cloud" to "false")
            1 -> listOf("chat.auto_compact" to "true", "chat.compaction_mode" to "LITERARY")
            2 -> listOf("system.live_updates" to "false", "system.background_voice_call" to "false", "memory.reminders_enabled" to "false")
            else -> return
        }
        scope.launch {
            actionLock.withLock {
                val proposal = engine.buildProposal(values.map { (key, value) ->
                    com.simplechat.app.settings.catalog.SettingChangeRequest(key, value)
                }, label, currentContext)
                val reply = SettingsAssistantMessage(id = newId("recipe"), role = SettingsAssistantRole.ASSISTANT,
                    text = label, proposals = listOf(proposal))
                _state.update { it.copy(messages = (it.messages + reply).takeLast(MAX_UI_MESSAGES)) }
            }
        }
    }

    fun applyProposal(proposalId: String, selectedItemIds: Set<String>) {
        scope.launch {
            actionLock.withLock {
                val current = _state.value
                val status = current.proposalStatuses[proposalId] ?: ProposalCardStatus.PENDING
                if (status != ProposalCardStatus.PENDING) return@withLock
                val proposal = findProposal(current.messages, proposalId) ?: return@withLock
                val validSelected = proposal.items.map { it.id }.filter { it in selectedItemIds }.toSet()
                if (validSelected.isEmpty()) {
                    _state.update {
                        it.copy(proposalFeedback = it.proposalFeedback + (proposalId to uiText("请先勾选至少一项设置再应用。", "Select at least one change to apply.")))
                    }
                    return@withLock
                }

                _state.update {
                    it.copy(
                        proposalStatuses = it.proposalStatuses + (proposalId to ProposalCardStatus.APPLYING),
                        proposalFeedback = it.proposalFeedback - proposalId,
                    )
                }
                val result = try {
                    engine.applyProposal(proposal, validSelected)
                } catch (cancelled: CancellationException) {
                    _state.update {
                        it.copy(proposalStatuses = it.proposalStatuses + (proposalId to ProposalCardStatus.PENDING))
                    }
                    throw cancelled
                } catch (error: Exception) {
                    _state.update {
                        it.copy(
                            proposalStatuses = it.proposalStatuses + (proposalId to ProposalCardStatus.PENDING),
                            proposalFeedback = it.proposalFeedback + (proposalId to uiText("应用失败：${safeErrorText(error)}", "Could not apply changes: ${safeErrorText(error)}")),
                        )
                    }
                    return@withLock
                }

                if (result.appliedCount > 0) {
                    val note = buildString {
                        append(uiText("已应用 ${result.appliedCount} 项设置", "Applied ${result.appliedCount} settings"))
                        if (result.skippedReasons.isNotEmpty()) {
                            append(uiText("（跳过 ${result.skippedReasons.size} 项：${result.skippedReasons.first()}）", " (Skipped ${result.skippedReasons.size}: ${result.skippedReasons.first()})"))
                        }
                    }
                    _state.update { st ->
                        st.copy(
                            proposalStatuses = st.proposalStatuses + (proposalId to ProposalCardStatus.APPLIED),
                            proposalUndoSnapshots = result.undoSnapshot?.let { snap ->
                                st.proposalUndoSnapshots + (proposalId to snap)
                            } ?: st.proposalUndoSnapshots,
                            proposalFeedback = st.proposalFeedback + (proposalId to note),
                            lastConnectivityUndo = engine.lastConnectivityUndo(),
                        )
                    }
                    refreshLocalStateSuspend(currentContext)
                } else {
                    val reason = result.skippedReasons.joinToString(uiText("；", "; ")).ifBlank { uiText("未应用任何更改。", "No changes applied.") }
                    _state.update { st ->
                        st.copy(
                            proposalStatuses = st.proposalStatuses + (proposalId to ProposalCardStatus.PENDING),
                            proposalFeedback = st.proposalFeedback + (proposalId to reason),
                        )
                    }
                }
            }
        }
    }

    /** 取消待确认提案（不执行任何修改）。 */
    fun dismissProposal(proposalId: String) {
        _state.update { current ->
            val status = current.proposalStatuses[proposalId] ?: ProposalCardStatus.PENDING
            if (status != ProposalCardStatus.PENDING) current
            else current.copy(
                proposalStatuses = current.proposalStatuses + (proposalId to ProposalCardStatus.DISMISSED),
                proposalFeedback = current.proposalFeedback - proposalId,
            )
        }
    }

    /** 原地一键撤销某张已应用提案卡片的全部设置变更（离线可用）。 */
    fun undoProposal(proposalId: String) {
        scope.launch {
            actionLock.withLock {
                val current = _state.value
                if (current.proposalStatuses[proposalId] != ProposalCardStatus.APPLIED) return@withLock
                val snapshot = current.proposalUndoSnapshots[proposalId] ?: return@withLock
                val ok = try {
                    engine.undo(snapshot)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                if (ok) {
                    if (engine.lastConnectivityUndo()?.id == snapshot.id) {
                        engine.clearLastConnectivityUndo()
                    }
                    _state.update { st ->
                        st.copy(
                            proposalStatuses = st.proposalStatuses + (proposalId to ProposalCardStatus.UNDONE),
                            proposalUndoSnapshots = st.proposalUndoSnapshots - proposalId,
                            proposalFeedback = st.proposalFeedback + (proposalId to uiText("已撤销本次设置变更", "Settings changes undone")),
                            lastConnectivityUndo = engine.lastConnectivityUndo(),
                        )
                    }
                    refreshLocalStateSuspend(currentContext)
                } else {
                    _state.update { st ->
                        st.copy(
                            proposalFeedback = st.proposalFeedback + (proposalId to uiText("撤销失败，请前往对应设置页手动调整。", "Could not undo the changes. Open the settings page to adjust them.")),
                        )
                    }
                }
            }
        }
    }

    /** 断连/换模型报错后，一键回退最近一次关键连通性变更（无需调用模型）。 */
    fun undoLastConnectivityChange() {
        scope.launch {
            actionLock.withLock {
                val snapshot = engine.lastConnectivityUndo() ?: _state.value.lastConnectivityUndo ?: return@withLock
                val ok = try {
                    engine.undo(snapshot)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                if (ok) {
                    engine.clearLastConnectivityUndo()
                    _state.update { st ->
                        val matchingProposalId = st.proposalUndoSnapshots.entries
                            .firstOrNull { it.value.id == snapshot.id }?.key
                        st.copy(
                            proposalStatuses = matchingProposalId?.let { id ->
                                st.proposalStatuses + (id to ProposalCardStatus.UNDONE)
                            } ?: st.proposalStatuses,
                            proposalUndoSnapshots = matchingProposalId?.let { id ->
                                st.proposalUndoSnapshots - id
                            } ?: st.proposalUndoSnapshots,
                            proposalFeedback = matchingProposalId?.let { id ->
                                st.proposalFeedback + (id to uiText("已回退上次设置变更", "Reverted the last settings change"))
                            } ?: st.proposalFeedback,
                            lastConnectivityUndo = engine.lastConnectivityUndo(),
                        )
                    }
                    refreshLocalStateSuspend(currentContext)
                }
            }
        }
    }

    internal fun clearUnsupportedToolsCache() = modelTurn.clearUnsupportedToolsCache()

    private suspend fun refreshLocalStateSuspend(ctx: SettingsAssistantContext) {
        val stored = runCatching { readStoredSettings() }.getOrNull()
        if (stored != null) {
            applyStoredConnectionMeta(stored)
        }
        val health = runCatching { engine.runHealthCheck(ctx) }.getOrDefault(emptyList())
        val query = _state.value.localSearchQuery
        val hits = if (query.isBlank()) {
            emptyList()
        } else {
            runCatching { engine.search(query = query.trim(), limit = LOCAL_SEARCH_LIMIT, ctx = ctx) }
                .getOrDefault(emptyList())
        }
        _state.update {
            it.copy(
                healthItems = health,
                localSearchHits = hits,
                lastConnectivityUndo = engine.lastConnectivityUndo(),
            )
        }
    }

    private fun applyStoredConnectionMeta(stored: StoredSettings) {
        englishUi = when (com.simplechat.app.data.AppLanguage.fromId(stored.languageId)) {
            com.simplechat.app.data.AppLanguage.EN -> true
            com.simplechat.app.data.AppLanguage.ZH -> false
            com.simplechat.app.data.AppLanguage.SYSTEM -> java.util.Locale.getDefault().language != "zh"
        }
        val model = stored.auxiliaryConnection()?.auxiliaryModel()
        val label = model?.let { it.displayName.ifBlank { it.id } }.orEmpty()
        _state.update {
            it.copy(
                hasApiKey = model != null,
                activeModelLabel = label,
                lastConnectivityUndo = engine.lastConnectivityUndo(),
            )
        }
    }

    private fun findProposal(
        messages: List<SettingsAssistantMessage>,
        proposalId: String,
    ): SettingsChangeProposal? =
        messages.asSequence().flatMap { it.proposals.asSequence() }.firstOrNull { it.id == proposalId }

    private fun resolveProviderKind(providerId: String): ProviderKind =
        runCatching { ProviderKind.valueOf(providerId) }.getOrDefault(ProviderKind.DEEPSEEK)

    private fun safeErrorText(error: Throwable): String =
        error.message?.takeIf { it.isNotBlank() }
            ?: runCatching { error.userMessage() }.getOrElse { uiText("请求失败，请稍后重试。", "Request failed. Try again later.") }

    private fun newId(prefix: String): String = "$prefix-${UUID.randomUUID().toString().take(8)}"

    companion object {
        const val LEDGER_CONVERSATION_ID = "__settings_assistant__"

        private const val MAX_UI_MESSAGES = 40
        private const val LOCAL_SEARCH_LIMIT = 10
        private const val MAX_ERROR_BANNER_CHARS = 240

        /**
         * 判断错误是否属于上游模型/中转不支持原生 Tool Calling（供 400 自动降级使用）。
         * 普通鉴权、余额、上下文超限或网络错误绝不误触发降级。
         */
        internal fun isUnsupportedToolsError(code: Int?, message: String): Boolean {
            if (code != null && code !in setOf(400, 404, 422, 501)) return false
            val lower = message.lowercase(Locale.ROOT)
            val mentionsTool = "tool" in lower || "function" in lower || "工具" in lower || "函数调用" in lower
            if (!mentionsTool) return false
            val mentionsUnsupported = "not support" in lower ||
                "unsupported" in lower ||
                "doesn't support" in lower ||
                "does not support" in lower ||
                "not allowed" in lower ||
                "not available" in lower ||
                "unknown field" in lower ||
                "unrecognized" in lower ||
                "invalid parameter" in lower ||
                "invalid_request" in lower ||
                "cannot use" in lower ||
                "不支持" in lower ||
                "未支持" in lower ||
                "不可用" in lower
            return mentionsUnsupported
        }
    }
}
