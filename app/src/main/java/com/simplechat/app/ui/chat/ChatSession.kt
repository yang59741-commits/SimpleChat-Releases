package com.simplechat.app.ui.chat

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.data.SettingsStore
import com.simplechat.app.data.userMessage
import com.simplechat.app.media.ImageGenerationController
import com.simplechat.app.media.MediaApi
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.net.ChatApi
import com.simplechat.app.notes.StickyNoteStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/**
 * 随 [ChatViewModel] 存在的消息列表、回复所有权和协作对象。页面切换只替换活跃路径，
 * 后台会话仍由同一个 [ReplyRegistry] 完成写入。各订阅共用传入的作用域。
 */
internal class ChatSession(
    val scope: CoroutineScope,
    val chatApi: ChatApi,
    val settingsStore: SettingsStore,
    val repository: ChatRepository,
    val openCodeSessionId: String,
    val mediaConfigStore: MediaConfigStore,
    val memoryEngine: com.simplechat.app.memory.MemoryEngine,
    val imageGenerationController: ImageGenerationController,
    val medicationStore: MedicationStore,
    val mediaApi: MediaApi,
    val backgroundTasks: com.simplechat.app.system.BackgroundTaskCoordinator?,
    val branchLabelStore: com.simplechat.app.data.BranchLabelStore?,
    val mcpStore: com.simplechat.app.mcp.McpStore?,
    val mcpClient: com.simplechat.app.mcp.McpClient?,
    val tokenLedgerStore: com.simplechat.app.balance.TokenLedgerStore?,
    val visualVaultStore: com.simplechat.app.media.VisualVaultStore?,
    val weatherNoteProvider: (suspend () -> String?)?,
    val memoryStore: MemoryStore,
    val speechCondenser: com.simplechat.app.media.SilentSpeechCondenser?,
    val stickyNoteStore: StickyNoteStore?,
    val stickerLoader: (suspend (String, Boolean) -> Attachment)?,
    val characterLoader: (suspend () -> Attachment?)?,
    val adventureStore: com.simplechat.app.adventure.AdventureStore? = null,
) {
    val messages = mutableStateListOf<UiMessage>()
    val drafts = ChatDraftController(scope, repository.draftStore) { banner = it.userMessage() }

    /** 本轮是否允许调用已配置的 Remote MCP 工具（显式按需授权）。 */
    var mcpToolsEnabled by mutableStateOf(false)
        private set

    /** 当前已启用且同步到工具的 Remote MCP 工具总数。 */
    var mcpAvailableToolCount by mutableIntStateOf(0)
        private set

    /** 当前已启用的 Remote MCP 工具定义（用于上下文统计中的工具 Schema 估算）。 */
    var enabledMcpTools by mutableStateOf<List<com.simplechat.app.mcp.McpToolSpec>>(emptyList())
        private set

    private var bannerState by mutableStateOf<String?>(null)
    var bannerIsTransient by mutableStateOf(false)
        private set
    val bannerController = ChatBannerController(
        scope = scope,
        onChanged = { bannerState = it },
        onModeChanged = { mode -> bannerIsTransient = mode == ChatBannerDismissMode.TRANSIENT },
    )

    var banner: String?
        get() = bannerState
        set(value) = bannerController.setPersistent(value)
    var failedReply by mutableStateOf<FailedReply?>(null)

    val replyWriteLock = kotlinx.coroutines.sync.Mutex()
    val replies = ReplyRegistry(replyWriteLock)
    val statsPath: List<UiMessage> get() = replies.statsPath(currentConversationId, messages)
    val isStreaming: Boolean by derivedStateOf {
        replies.isStreaming(currentConversationId) ||
            (generation.submitting && messages.lastOrNull()?.streaming == true)
    }

    var chatVisible = false
        private set
    private var storedDraftIds by mutableStateOf(emptySet<String>())
    private var unseenIds by mutableStateOf(emptySet<String>())

    val conversations = ConversationController(this)
    val adventure = AdventureController(this)
    val branches = ChatBranchController(this)
    val configuration = ChatSettingsController(this)
    val context = ChatContextManager(this)
    val metrics = ChatContextMetrics(this)
    val compaction = ChatCompactionController(this)
    val memory = MemoryCoordinator(this)
    val notes = ChatNoteController(this)
    val images = ChatImageController(this)
    val generation = GenerationCoordinator(this)
    val summaries = ConversationSummariesController(this)
    val medication = ChatMedication(medicationStore)
    val voice = ChatVoiceCalls(this)

    val currentConversationId: String? get() = conversations.currentConversationId

    // 先完成所有状态的构造。Main.immediate 上的订阅可能在 launch 返回前就同步发出首个值。
    init {
        medication.observe(scope)
        observeMcpTools()
        context.observeOverrides()
        memory.observe()
        notes.observe()
        observeConversationRemoval()
        conversations.restoreDraftTitle()
        observeActivity()
        configuration.observeSettings()
        memory.maintainWarehouse()
        metrics.observe()
        configuration.observePresets()
        images.observe()
    }

    private fun observeMcpTools() {
        mcpStore?.let { store ->
            scope.launch {
                store.servers.collect {
                    val tools = store.enabledWithTools().flatMap { it.tools }
                    enabledMcpTools = tools
                    val count = tools.size
                    mcpAvailableToolCount = count
                    if (count == 0) mcpToolsEnabled = false
                }
            }
        }
    }

    fun toggleMcpTools() {
        if (mcpAvailableToolCount <= 0) {
            mcpToolsEnabled = false
            return
        }
        mcpToolsEnabled = !mcpToolsEnabled
    }

    fun resetMcpTools() {
        mcpToolsEnabled = false
    }

    private fun observeConversationRemoval() {
        scope.launch {
            var knownConversationIds: Set<String>? = null
            repository.observeConversationIds()
                .map { it.toHashSet() }
                .distinctUntilChanged()
                .collect { liveIds ->
                    val previous = knownConversationIds
                    if (previous != null) {
                        val deleted = previous - liveIds
                        if (deleted.isNotEmpty()) {
                            deleted.forEach { id ->
                                memory.forgetConversation(id)
                                context.forgetConversation(id)
                                metrics.forgetConversation(id)
                                notes.forgetConversation(id)
                            }
                            notes.syncNoteDeleteUndoBatch()
                        }
                    }
                    knownConversationIds = liveIds
                }
        }
    }

    private fun observeActivity() {
        scope.launch {
            repository.observeUnseenReplyIds().collect { unseenIds = it.toSet() }
        }
        scope.launch {
            repository.observeDraftConversationIds().collect { storedDraftIds = it.toSet() }
        }
    }

    fun markSeen(id: String) {
        scope.launch { replyWriteLock.withLock { repository.setReplyUnseen(id, false) } }
    }

    fun setChatVisible(visible: Boolean) {
        chatVisible = visible
        if (visible) currentConversationId?.let(::markSeen)
    }

    fun conversationActivity(id: String): ConversationActivity {
        val hasDraft = drafts.hasDraft(id) ?: (id in storedDraftIds)
        return when {
            replies.isStreaming(id) -> ConversationActivity.STREAMING
            id in unseenIds -> ConversationActivity.FINISHED_UNSEEN
            hasDraft -> ConversationActivity.HAS_DRAFT
            else -> ConversationActivity.IDLE
        }
    }

    /** 只替换目标那一条，其余列表项保持引用不变 —— 避免整列表重组。 */
    inline fun patch(id: String, transform: (UiMessage) -> UiMessage): UiMessage? {
        val index = messages.indexOfLast { it.id == id }
        if (index < 0) return null
        val previous = messages[index]
        val updated = transform(previous)
        if (updated !== previous) messages[index] = updated
        return updated
    }
}
