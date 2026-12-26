package com.simplechat.app.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.Res
import com.simplechat.app.data.derivedTitle
import com.simplechat.app.data.userMessage
import com.simplechat.app.db.CompactionEntity
import com.simplechat.app.db.DraftEntity
import com.simplechat.app.media.ImageGenerationStatus
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.ui.chat.ChatViewModel.MessageJump
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 管理活跃路径、导航世代和未落库的对话。文字、生图和通话使用同一把草稿锁。 */
internal class ConversationController(private val chat: ChatSession) {
    private val messages = chat.messages
    private val repository = chat.repository
    private val drafts = chat.drafts
    private val replies = chat.replies
    private val draftContextCapOverride get() = chat.context.draftContextCapOverride
    private val draftCompactionModeOverride get() = chat.context.draftCompactionModeOverride
    private val draftConversationMemoryPaused get() = chat.memory.draftConversationMemoryPaused

    private val newPage = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val newPages = newPage.asSharedFlow()

    private val activeConversation = CurrentImageChatTracker()

    /** 当前会话 id；为空表示尚未落库的新对话。 */
    val currentConversationId: String? get() = activeConversation.currentConversationId

    /** 当前会话是否为画室生图聊天（`ConversationEntity.imageChat == true`）。 */
    val currentConversationIsImageChat: Boolean get() = activeConversation.isImageChat

    /**
     * 当前会话标题（库里的值）。
     *
     * 顶栏**必须**用它，而不是从首条用户消息推导 —— 否则用户在抽屉里
     * 重命名之后，顶栏还显示旧标题，两边对不上。
     */
    var currentConversationTitle by mutableStateOf<String?>(null)
        private set

    /**
     * 「新对话」的**待用标题** —— 用户在发出第一条消息之前就起好的名。
     *
     * 那一刻会话行还不存在，库里没有地方写；这个名字与草稿同一个处境（§35），
     * 一起记在 `drafts` 表的 [DraftEntity.NewConversation] 行里，进程被杀也不丢。
     * [ensureConversation] 建会话时一并用上。
     */
    private var pendingTitle: String? = null

    /**
     * 活跃路径的**修订号**：每当路径被整段重建（换版本 / 编辑 / 删除 / 分叉）就 +1。
     *
     * 界面用它来分辨"这次列表变化是**新内容**还是**换了条分支**" ——
     * 前者要跟到底部，后者要停在原处。用 `messages.size` 分辨不出来
     * （换版本时条数常常一样）。
     */
    var pathRevision by mutableIntStateOf(0)
        private set

    /**
     * 是否正在切换会话（已切走、新会话的内容还在读）。
     *
     * 界面用它决定何时做交叉溶解与"落到最新一条" —— 这两件事都必须
     * 等新内容就位再做，否则溶的是旧内容、滚的是旧列表。
     */
    var switching by mutableStateOf(false)
        private set

    var messageJump by mutableStateOf<MessageJump?>(null)
        private set
    var studioJump by mutableStateOf<MessageJump?>(null)
        private set

    fun requestStudioJump(conversationId: String, messageId: String) {
        studioJump = MessageJump(conversationId, messageId)
    }

    fun finishStudioJump(target: MessageJump) {
        if (studioJump === target) studioJump = null
    }

    /** 供后台预热代码块语法高亮参考当前界面主题，由 ChatScreen 同步。 */
    @Volatile
    var isDarkTheme: Boolean = false

    fun finishMessageJump(target: MessageJump) {
        if (messageJump === target) messageJump = null
    }

    private var pendingNavigation: Job? = null
    private var pendingStudioOpenId: String? = null
    val hasPendingNavigation: Boolean get() = pendingStudioOpenId != null || pendingNavigation?.isActive == true

    /** 离开画室时只撤销尚未选中目标的画册跳转，已打开的普通聊天保持原样。 */
    fun cancelPendingStudioOpen() {
        if (pendingStudioOpenId == null) return
        pendingStudioOpenId = null
        pendingNavigation?.cancel()
    }

    fun markCurrentConversationImageChat(conversationId: String) {
        activeConversation.markImageChat(conversationId)
    }

    /** 会话切换任务；`send()` 会等它完成，避免把消息插进半成品列表。 */
    var switchJob: Job? = null
        private set

    /**
     * 会话标题的观察任务。
     *
     * 标题**只有库里的那一列是真相** —— 顶栏、抽屉、对话设置里的名称框
     * 都从它读。这里订阅当前会话那一行，三种改名方式（抽屉重命名 /
     * AI 起名 / 名称框）都从库流回来，不可能各说各话。
     *
     * 早先 `currentConversationTitle` 是个只在切会话时同步一次的内存副本：
     * 从抽屉改名后**顶栏停在旧标题上**，而且只有顶栏看得出来，
     * 越看越像"抽屉写错了"。
     */
    private var titleObserverJob: Job? = null

    /** 会话切换的世代号，用于丢弃过期的加载结果。 */
    var switchGeneration = 0
        private set

    private var coldStartAwaited = false

    /** A call and the first typed message can both materialize the same initially empty chat. */
    private class DraftConversation {
        val lock = Mutex()
        var id: String? = null
    }

    private var draftConversation by mutableStateOf(DraftConversation())
    val immersiveTargetKey: Any get() = currentConversationId ?: draftConversation

    /** 仅在名片弹窗确认后调用。空白对话也要有自己的 ID，避免开关遗留到下一份草稿。 */
    fun enableImmersiveRoleplay(targetKey: Any) {
        val store = chat.branchLabelStore ?: return
        chat.scope.launch {
            if (switching || targetKey != immersiveTargetKey || chat.configuration.immersiveRoleplay) return@launch
            try {
                val since = System.currentTimeMillis()
                val id = currentConversationId ?: ensureConversation()
                store.enableImmersiveRoleplay(id, since)
                if (id == currentConversationId) chat.configuration.refreshImmersiveRoleplay()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                chat.bannerController.showTransient(error.userMessage())
            }
        }
    }

    fun restoreDraftTitle() {
        chat.scope.launch {
            val stored = repository.findDraftTitle(DraftEntity.NewConversation)
            pendingTitle = stored
            if (currentConversationId == null && currentConversationTitle == null) {
                currentConversationTitle = stored
            }
        }
    }

    fun syncTitle(title: String?) {
        currentConversationTitle = title
    }

    fun requestMessageJump(conversationId: String, messageId: String) {
        messageJump = MessageJump(conversationId, messageId)
    }

    /**
     * 订阅某个会话的标题。
     *
     * 这是标题**唯一的写入者**：三种改名方式都只写库，界面侧一律由这里回流。
     * 切换会话时重订（旧的取消），所以回调里再核对一次 `currentConversationId`
     * 防止快切时旧会话的标题盖上来。
     */
    private fun observeTitle(conversationId: String) {
        titleObserverJob?.cancel()
        titleObserverJob = chat.scope.launch {
            repository.observeConversation(conversationId).collect { entity ->
                if (currentConversationId == conversationId) {
                    currentConversationTitle = entity?.title
                    activeConversation.onObserved(conversationId, entity)
                }
            }
        }
    }

    /**
     * 重命名当前会话（对话设置里的名称框用）。
     *
     * 只写库，**不在这里改 `currentConversationTitle`** —— 写了会变成
     * 第二个真相，而 [observeTitle] 那边马上会把库里的值送回来。
     * 名称框自身有防抖，这里按"每次调用都落库"理解即可。
     *
     * ⚠️ **会话还没建时例外**：那一刻库里没有行可写，内存里这份就是唯一的真相
     * （§35 同一个处境）。名字先当**待用标题**记下并落库，[ensureConversation]
     * 建会话时一并用上 —— 于是"发第一条消息之前起好名"就成立了。
     */
    fun renameCurrentConversation(title: String) {
        val conversationId = currentConversationId
        if (conversationId == null) {
            val clean = title.trim().takeIf { it.isNotBlank() }
            pendingTitle = clean
            currentConversationTitle = clean
            drafts.saveNewTitle(clean)
            return
        }
        chat.scope.launch { repository.renameConversation(conversationId, title) }
    }

    /** 并行读取同一会话的路径与附属数据，最后在一份 Compose 快照中切换。 */
    private suspend fun loadConversation(
        id: String,
        messageId: String?,
        activeReplyIds: List<String>,
        existingConversation: com.simplechat.app.db.ConversationEntity,
    ): OpenConversationBundle = withContext(Dispatchers.IO) {
        repository.resolveDanglingStreams(id, activeReplyIds)
        if (messageId != null) repository.revealMessage(id, messageId)
        coroutineScope {
            val pathDeferred = async { repository.loadActivePath(id) }
            val convDeferred = async { repository.findConversation(id) ?: existingConversation }
            val presetsDeferred = async { repository.getEnabledPresetIds(id) }
            val compactionsDeferred = async { repository.getCompactions(id) }
            OpenConversationBundle(
                path = pathDeferred.await(),
                conversation = convDeferred.await(),
                enabledPresetIds = presetsDeferred.await(),
                compactions = compactionsDeferred.await(),
            )
        }
    }

    /** 旧加载结果不得覆盖后发的切换。只有当前世代可以结束 switching。 */
    fun openConversation(
        id: String,
        messageId: String? = null,
        onOpened: (() -> Unit)? = null,
        fromStudio: Boolean = false,
    ) = afterSubmission(studioTarget = id.takeIf { fromStudio }) {
        studioJump = null
        val alreadyHere = id == currentConversationId
        if (alreadyHere && ((switching && messageId == null && switchJob?.isActive == true) ||
                (!switching && (messageId == null || messages.any { it.id == messageId })))
        ) {
            pendingStudioOpenId = null
            messageJump = messageId?.let { MessageJump(id, it) }
            chat.markSeen(id)
            if (onOpened != null) {
                val opening = switchJob
                if (!switching || opening == null) onOpened()
                else chat.scope.launch {
                    opening.join()
                    if (!opening.isCancelled && switchJob === opening && currentConversationId == id) onOpened()
                }
            }
            return@afterSubmission
        }
        val priorSwitch = switchJob
        switchJob = chat.scope.launch {
            val existingConversation = repository.findConversation(id)
            if (fromStudio) {
                if (pendingStudioOpenId != id) return@launch
                pendingStudioOpenId = null
            }
            if (existingConversation == null) {
                chat.banner = Res.get(R.string.memory_source_deleted)
                priorSwitch?.join()
                return@launch
            }
            priorSwitch?.cancel()
            val generation = ++switchGeneration

            messageJump = messageId?.let { MessageJump(id, it) }
            chat.markSeen(id)
            val sameConversation = id == currentConversationId
            if (!switching && sameConversation && (messageId == null || messages.any { it.id == messageId })) {
                activeConversation.select(id, existingConversation.imageChat)
                onOpened?.invoke()
                return@launch
            }
            chat.compaction.cancelManualCompaction()
            // 离开的会话补一次摘要（最后几条往往没攒够门槛）
            if (!sameConversation) {
                chat.banner = null
                currentConversationId?.let(chat.summaries::onLeave)
            }
            val freezeSnapshot = if (!sameConversation && !switching) chat.metrics.contextStats else null
            Snapshot.withMutableSnapshot {
                if (freezeSnapshot != null) chat.metrics.freeze(freezeSnapshot)
                switching = true
                activeConversation.select(id, existingConversation.imageChat)
                chat.notes.selectConversation(id, changed = !sameConversation)
                if (!sameConversation) {
                    chat.resetMcpTools()
                    chat.context.reloadOverrides()
                    chat.configuration.applyConversationLock()
                }
                currentConversationTitle = existingConversation.title
            }
            // 标题立刻开始观察；先用刚查到的标题占位避免闪空
            observeTitle(id)

            try {
                // 仅当打开生图会话或当前进程存在活跃生图任务时才等待图库加载，避免冷启阻塞普通文字会话。
                if (existingConversation.imageChat == true || chat.imageGenerationController.hasActiveJobs()) {
                    try { chat.imageGenerationController.awaitReady() }
                    catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (error: Exception) { chat.banner = error.userMessage() }
                }
                val imageState = chat.images.imageGenerations.value
                val pendingReplies = replies.pendingReplies(id)
                val activeReplyIds = (imageState.records + imageState.pendingRequests).filter {
                    it.managedReply && it.status == ImageGenerationStatus.RUNNING
                }.map { it.resultMessageId } + pendingReplies.keys
                val hadActiveCompactionEdit = chat.compaction.compactionEditJob?.isActive == true
                val bundle = loadConversation(id, messageId, activeReplyIds, existingConversation)
                val loaded = bundle.path
                val conversation = bundle.conversation
                val enabledPresetIds = bundle.enabledPresetIds

                if (generation != switchGeneration) return@launch

                // 贴底或跳转打开前，先在后台解析首屏/目标附近的助手正文与代码块高亮，避免首次测量卡住主线程。
                warmChatMarkdown(
                    markdownWarmCandidates(loaded, messageId),
                    warmCodeDark = isDarkTheme,
                    immersiveRoleplaySince = chat.configuration.stored.immersiveRoleplaySince,
                )

                if (generation != switchGeneration) return@launch
                // 冷启首帧等待设置（校准系数 / 上限）与长期记忆就绪（仅首轮等待一次，避免存储异常时反复卡顿）。
                val awaitedColdStart = !coldStartAwaited
                if (!coldStartAwaited) {
                    withTimeoutOrNull(1_500L) {
                        chat.configuration.initialSettingsReady.await()
                        chat.memory.initialMemoryReady.await()
                    }
                    coldStartAwaited = true
                }
                if (generation != switchGeneration) return@launch
                // 预热与冷启等待期间后台自动压缩可能刚落库，仅在存在压缩任务或经历冷启等待时重读压缩记录。
                val activeCompactionEdit = chat.compaction.compactionEditJob
                val needReloadCompactions = hadActiveCompactionEdit ||
                    activeCompactionEdit?.isActive == true ||
                    chat.compaction.compactingConversationId == id ||
                    chat.compaction.preSendCompactingConversationId == id ||
                    awaitedColdStart
                activeCompactionEdit?.join()
                val loadedCompactions = if (needReloadCompactions) {
                    repository.getCompactions(id)
                } else {
                    bundle.compactions
                }
                if (generation != switchGeneration) return@launch

                val decorated = chat.images.decorateImageMessages(loaded.map { row ->
                    pendingReplies[row.id]?.message ?: row
                })
                val nextMode = conversation.mode.toConversationModeSafe()
                val nextSystemPrompt = conversation.systemPrompt.orEmpty()

                /*
                 * ⚠️ **列表、压缩记录、会话设置与 `switching` 退出放在同一个 Compose 快照事务中原子提交**，
                 * 确保界面不会观测到"新消息 + 旧压缩"或"新设置 + 旧消息"的混合中间帧。
                 */
                Snapshot.withMutableSnapshot {
                    messages.clear()
                    messages.addAll(decorated)
                    if (sameConversation) pathRevision++
                    chat.compaction.replaceRecords(loadedCompactions)
                    // 顺手填一次，避免标题晚一帧才出来；**真相仍是 observeTitle 那条流**
                    currentConversationTitle = conversation.title
                    activeConversation.select(id, conversation.imageChat)
                    chat.configuration.restoreConversation(nextMode, nextSystemPrompt, enabledPresetIds)
                    chat.branches.clear()
                    switching = false
                    chat.metrics.unfreeze()
                }
                onOpened?.invoke()
            } finally {
                if (generation == switchGeneration) {
                    switching = false
                    chat.metrics.unfreeze()
                }
            }
        }
    }

    /** Finish the short Room transaction that claims the reply ID before leaving its page. */
    private fun afterSubmission(studioTarget: String? = null, navigate: () -> Unit) {
        pendingNavigation?.cancel()
        pendingStudioOpenId = studioTarget
        val preparing = chat.images.firstStudioSubmission ?: chat.generation.sendJob
        if (preparing?.isActive != true) {
            navigate()
            return
        }
        chat.compaction.cancelManualCompaction()
        pendingNavigation = chat.scope.launch { preparing.join(); navigate() }
    }

    fun newConversation() = afterSubmission(navigate = ::startNewConversation)

    fun startNewConversation() {
        draftConversation = DraftConversation()
        chat.context.clearDraftOverrides()
        chat.memory.clearDraftPause()
        messageJump = null
        studioJump = null
        switchGeneration++
        chat.compaction.cancelManualCompaction()
        switchJob?.cancel()
        titleObserverJob?.cancel()
        currentConversationId?.let(chat.summaries::onLeave)
        activeConversation.startNew()
        chat.notes.selectConversation(null, changed = true)
        // 「新对话」的待用标题还在（与草稿一样，不因为点了新建就被吞掉）
        currentConversationTitle = pendingTitle
        chat.compaction.replaceRecords(emptyList())
        chat.branches.clear()
        chat.resetMcpTools()
        chat.configuration.applyConversationLock()
        messages.clear()
        chat.banner = null
        switching = false
        chat.metrics.unfreeze()
        chat.metrics.clearEditingMessage()
        chat.configuration.clearConversationPrompt()
        newPage.tryEmit(Unit)
    }

    suspend fun ensureConversation(fromStudio: Boolean = false, onCreated: (String) -> Unit = {}): String {
        val previousId = currentConversationId
        if (previousId != null) {
            if (repository.findConversation(previousId) != null) return previousId
            draftConversation = DraftConversation()
        }
        // 画室有独立的提示词和参考图。首图建会话时，保留新聊天尚未发送的标题、正文和附件。
        val keepChatDraft = fromStudio && previousId == null
        return materializeDraft(
            draft = draftConversation,
            previousId = previousId,
            preferences = chat.configuration.settings,
            provider = chat.configuration.providerKind,
            title = if (keepChatDraft) null else pendingTitle,
            moveComposer = !keepChatDraft,
            contextCapOverride = draftContextCapOverride,
            compactionModeOverride = draftCompactionModeOverride,
            memoryPaused = draftConversationMemoryPaused,
            onCreated = onCreated,
        )
    }

    private suspend fun materializeDraft(
        draft: DraftConversation,
        previousId: String?,
        preferences: ConversationSettings,
        provider: ProviderKind,
        title: String?,
        moveComposer: Boolean = true,
        contextCapOverride: Int? = draftContextCapOverride,
        compactionModeOverride: CompactionPromptMode? = draftCompactionModeOverride,
        memoryPaused: Boolean = draftConversationMemoryPaused,
        onCreated: (String) -> Unit = {},
    ): String = draft.lock.withLock {
        draft.id?.let { return@withLock it }
        val id = repository.createConversation(
            mode = preferences.mode,
            provider = provider.name,
            model = preferences.model.id,
            systemPrompt = preferences.systemPrompt,
            enabledPresetIds = preferences.enabledPresetIds,
            title = title ?: Res.get(R.string.conversation_default_title),
            pauseMemory = if (memoryPaused) { newId -> chat.memoryStore.setConversationPaused(newId, true) } else null,
        )
        draft.id = id
        chat.context.saveDraftOverrides(id, contextCapOverride, compactionModeOverride)
        if (memoryPaused) chat.memory.markPaused(id)
        onCreated(id)
        if (title != null) chat.summaries.markTitleProvided(id)
        if (draft === draftConversation && currentConversationId == previousId) {
            messages.clear()
            chat.compaction.replaceRecords(emptyList())
            if (moveComposer) drafts.move(previousId.orEmpty(), id)
            chat.context.consumeDraftOverrides(contextCapOverride, compactionModeOverride)
            if (draftConversationMemoryPaused == memoryPaused) chat.memory.clearDraftPause()
            if (title != null && pendingTitle == title) {
                pendingTitle = null
                drafts.saveNewTitle(null)
            }
            activeConversation.materialize(id)
            chat.configuration.refreshImmersiveRoleplay()
            chat.notes.syncNoteDeleteUndoBatch()
            observeTitle(id)
            currentConversationTitle = title ?: Res.get(R.string.conversation_default_title)
        }
        id
    }

    /**
     * 从库里重新读一遍活跃路径。
     *
     * 树的增删改一律走这里，而不是在内存列表上原地修补 ——
     * 切换版本会**整段替换下游**（旧分支的子树让位给新分支的），
     * 原地修补要处理的组合太多，读一遍反而又快又不会错。
     */
    suspend fun reloadPath(conversationId: String) {
        val pending = replies.pendingReplies(conversationId)
        val path = repository.loadActivePath(conversationId)
        if (currentConversationId != conversationId) return
        messages.clear()
        messages.addAll(chat.images.decorateImageMessages(path.map { pending[it.id]?.message ?: it }))
        pathRevision++
    }

    /** 导出当前会话为 JSON；尚未落库的新对话返回 null。 */
    suspend fun exportCurrentConversation(): String? =
        currentConversationId?.let { repository.exportConversation(it) }

    /** 导出当前会话为 **Markdown 文稿**；尚未落库的新对话返回 null。 */
    suspend fun exportCurrentConversationMarkdown(): String? =
        currentConversationId?.let { repository.exportConversationMarkdown(it) }

    suspend fun exportCurrentConversationText(): String? =
        currentConversationId?.let { repository.exportConversationText(it) }

    // ── 未发送的输入草稿 ──────────────────────────────────

    fun composerFor(key: String): ChatComposer = drafts.composerFor(key)

    fun insertSharedContentIntoNewChat(text: String, attachments: List<Attachment>) = afterSubmission {
        startNewConversation()
        insertSharedContent(composerFor(DraftEntity.NewConversation), text, attachments)
    }

    fun insertSharedContent(target: ChatComposer, text: String, attachments: List<Attachment>) =
        drafts.insertSharedContent(target, text, attachments)

    fun flushComposer(composer: ChatComposer, removed: List<Attachment> = emptyList()) =
        drafts.flush(composer, removed)

    /**
     * 供顶栏标题使用。
     *
     * 优先用库里的标题（用户可能重命名过）；尚未落库的新对话才从首条用户消息推导。
     */
    fun conversationTitle(): String {
        currentConversationTitle?.let { return it }
        val first = messages.firstOrNull { it.role == MessageRole.USER }?.content?.trim()
        if (first.isNullOrEmpty()) return Res.get(R.string.conversation_default_title)
        return derivedTitle(first, Res.get(R.string.conversation_default_title))
    }

    suspend fun awaitVoiceNavigation() {
        pendingNavigation?.takeIf { it.isActive }?.let { navigation ->
            navigation.join()
            if (navigation.isCancelled) throw CancellationException("Voice call navigation changed")
        }
        val generation = switchGeneration
        switchJob?.join()
        if (generation != switchGeneration) throw CancellationException("Voice call conversation changed")
    }

    /** 通话可能在用户切到另一个会话后才写首条消息，沿用接通时的草稿和标题。 */
    fun voiceConversationResolver(
        originId: String?,
        preferences: ConversationSettings,
        provider: ProviderKind,
        draftPaused: Boolean,
    ): suspend () -> String {
        val draft = draftConversation
        val title = pendingTitle
        return {
            originId ?: materializeDraft(
                draft = draft,
                previousId = null,
                preferences = preferences,
                provider = provider,
                title = title,
                memoryPaused = draftPaused,
            )
        }
    }
}

/**
 * 同步追踪当前会话 ID 与「是否为画室生图聊天」（`imageChat == true`）。
 *
 * 建会话后首图落库时立刻由 [markImageChat] 置位，消除点击返回与 Room Flow 回流之间的竞态；
 * 且首轮落库前的旧快照（`imageChat == null`）不会把已确认的生图标记冲回 `false`。
 */
internal class CurrentImageChatTracker {
    var currentConversationId by mutableStateOf<String?>(null)
        private set
    var isImageChat by mutableStateOf(false)
        private set

    fun select(conversationId: String, imageChat: Boolean?) {
        currentConversationId = conversationId
        isImageChat = imageChat == true
    }

    fun startNew() {
        currentConversationId = null
        isImageChat = false
    }

    fun materialize(conversationId: String) {
        currentConversationId = conversationId
        isImageChat = false
    }

    fun markImageChat(conversationId: String) {
        if (currentConversationId == conversationId) {
            isImageChat = true
        }
    }

    fun onObserved(conversationId: String, entity: com.simplechat.app.db.ConversationEntity?) {
        if (currentConversationId != conversationId) return
        isImageChat = when {
            entity == null -> false
            entity.imageChat != null -> entity.imageChat
            else -> isImageChat
        }
    }
}

private data class OpenConversationBundle(
    val path: List<UiMessage>,
    val conversation: com.simplechat.app.db.ConversationEntity,
    val enabledPresetIds: List<String>,
    val compactions: List<CompactionEntity>,
)

internal fun String.toConversationModeSafe(): ConversationMode =
    runCatching { ConversationMode.valueOf(this) }.getOrDefault(ConversationMode.CREATIVE)
