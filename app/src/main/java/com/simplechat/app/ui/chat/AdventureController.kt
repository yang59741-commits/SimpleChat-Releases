package com.simplechat.app.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBlueprint
import com.simplechat.app.adventure.AdventureBookProgress
import com.simplechat.app.adventure.AdventureCatalog
import com.simplechat.app.adventure.AdventureChoice
import com.simplechat.app.adventure.AdventureNodeDef
import com.simplechat.app.adventure.AdventureNodeKind
import com.simplechat.app.adventure.AdventureNodeVisit
import com.simplechat.app.adventure.AdventureOption
import com.simplechat.app.adventure.AdventureStore
import com.simplechat.app.adventure.isYiHui
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Res
import com.simplechat.app.data.userMessage
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.memory.MemoryWriteMode
import com.simplechat.app.net.requestPlainText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 切换剧情分支时显示的底部提示。 */
internal data class AdventureBranchBanner(
    val id: Long,
    val text: String,
)

internal class AdventureController(private val chat: ChatSession) {
    private var current by mutableStateOf<ConversationEntity?>(null)
    private var job by mutableStateOf<Job?>(null)
    private var bannerJob: Job? = null
    private val progressWrites = Mutex()
    var turningPage by mutableStateOf(false)
        private set
    var endingPageOpen by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var branchBanner by mutableStateOf<AdventureBranchBanner?>(null)
        private set

    private val store: AdventureStore? get() = chat.adventureStore
    val busy get() = job != null
    private val settling get() = isAdventure && chat.replies[current?.id]?.active == false
    val actionBlocked get() = busy || settling || chat.isStreaming || chat.generation.submitting || chat.conversations.switching
    val fictional get() = current?.fictionalChat == true
    val playing get() = current?.adventureState == "active"
    val returned get() = current?.adventureState == "returned"
    val home get() = current?.adventureState == "home"
    val ended get() = current?.adventureState == "ended"
    val isAdventure get() = playing || returned || ended
    val readOnly get() = fictional && !playing
    val turnCount get() = completedAdventureTurns(chat.messages)
    val memoryAvailable get() = chat.memory.currentMemoryEnabled && !chat.memory.currentConversationMemoryPaused &&
        chat.memory.currentMemoryWriteMode != MemoryWriteMode.READ_ONLY

    val activeStory: AdventureBlueprint
        get() {
            val row = current
            return store?.storyForConversation(row?.id, row?.title)
                ?: AdventureCatalog.resolveForTitle(row?.title, emptyList())
        }

    suspend fun currentChoice(): AdventureChoice? {
        if (!playing || !activeStory.isYiHui) return null
        return chat.yiHuiChoice(readYiHui(chat.messages))
    }

    fun submitPage(text: String, onStored: () -> Unit, onFailure: () -> Unit): Boolean {
        if (!playing || !activeStory.isYiHui) return false
        val anchor = chat.messages.lastOrNull() ?: return false
        val option = readYiHui(chat.messages).pageForInput(text.trim()) ?: return false
        choose(anchor.id, option, onFailure, onStored)
        return true
    }

    fun choose(anchorId: String, option: AdventureOption, onFailure: () -> Unit = {}, onStored: () -> Unit) {
        if (actionBlocked || chat.compaction.compacting || chat.messages.lastOrNull()?.id != anchorId) return onFailure()
        val story = activeStory
        if (!playing || !story.isYiHui) return onFailure()
        val path = chat.messages.toList()
        runAction { id ->
            var stored = false
            turningPage = true
            try {
                if (id == null) return@runAction
                val scene = chat.performYiHuiChoice(id, path, option)
                currentCoroutineContext().ensureActive()
                if (chat.currentConversationId != id || chat.messages.lastOrNull()?.id != anchorId) return@runAction
                val (user, reply) = chat.repository.appendAdventureChoice(id, anchorId, option.text, scene)
                    ?: return@runAction
                stored = true
                if (id == chat.currentConversationId && chat.messages.lastOrNull()?.id == anchorId) {
                    chat.messages.addAll(listOf(user, reply))
                    chat.banner = null
                    onStored()
                }
                onReplySettled(id, reply, 0, story, path + user)
            } finally {
                turningPage = false
                if (!stored) onFailure()
            }
        }
    }

    fun activeProgress(): AdventureBookProgress =
        store?.progressFor(activeStory.id) ?: AdventureBookProgress(storyId = activeStory.id)

    fun activeConversationVisits(): List<AdventureNodeVisit> {
        val convId = current?.id ?: return emptyList()
        val pathIds = chat.messages.mapTo(hashSetOf()) { it.id }
        return activeProgress().visitsFor(convId).filter { it.anchorMessageId in pathIds }
    }

    fun activeEnding(): AdventureNodeDef? {
        val convId = current?.id
        val story = activeStory
        val endingId = store?.endingIdForConversation(convId)
            ?: activeConversationVisits().lastOrNull { it.kind == AdventureNodeKind.ENDING }?.nodeId
        return endingId?.let(story::nodeById)
    }

    fun visitedNodeIdsForCurrentRun(): Set<String> =
        activeConversationVisits().mapTo(linkedSetOf()) { it.nodeId }

    fun pendingBranchHintForCurrentRun(): String? =
        store?.pendingBranchHintFor(current?.id)

    fun select(row: ConversationEntity?) {
        val changed = current?.id != row?.id
        if (changed) {
            error = null
            cancel()
            endingPageOpen = false
            branchBanner = null
        }
        current = row
    }

    // 按主线程收到事件的顺序保存。已落库的回合/分叉切页后仍要写完，取消只阻止后续 UI 更新。
    private suspend fun persistProgress(write: AdventureStore.() -> Unit) {
        val storage = store ?: return
        withContext(NonCancellable) {
            progressWrites.withLock { withContext(Dispatchers.IO) { storage.write() } }
        }
        currentCoroutineContext().ensureActive()
    }

    // 切换完成前核对当前路径。正在请求或结算的回合由 ReplyExecutor 持有，避免抢先结算。
    suspend fun restoreProgress(row: ConversationEntity, path: List<UiMessage>) {
        val storage = store ?: return
        if (!isAdventure || current?.id != row.id || chat.replies[row.id] != null) return
        val story = activeStory
        try {
            val replay = withContext(Dispatchers.Default) { replayAdventure(story, path) }
            val tail = replay.pendingEnding(row, storage.progressFor(story.id).visitsFor(row.id))
            var actual = row
            if (tail != null && chat.repository.finishAdventure(row.id, tail.id, row.updatedAt)) {
                actual = row.copy(adventureState = "ended", adventureEndedAt = row.updatedAt)
                if (current?.id == row.id) current = actual
            }
            persistProgress { repairAdventureProgress(actual, story, replay) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (current?.id == row.id) error = failure.userMessage()
        }
    }

    fun openEndingPage() {
        if (busy || chat.conversations.switching) return
        error = null
        endingPageOpen = true
    }

    fun dismissEndingPage() {
        if (!busy) endingPageOpen = false
    }

    fun cancel() {
        job?.cancel()
    }

    fun clearError() {
        error = null
    }

    private fun showBranchBanner(text: String) {
        bannerJob?.cancel()
        val banner = AdventureBranchBanner(System.currentTimeMillis(), text)
        branchBanner = banner
        bannerJob = chat.scope.launch {
            delay(3_400L)
            if (branchBanner?.id == banner.id) branchBanner = null
        }
    }

    private fun runAction(
        requireConversation: Boolean = true,
        action: suspend (String?) -> Unit,
    ) {
        val id = chat.currentConversationId
        if (requireConversation && id == null) return
        if (actionBlocked) return
        error = null
        val work = chat.scope.launch(start = CoroutineStart.LAZY) {
            try {
                action(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!requireConversation || id == chat.currentConversationId) {
                    error = failure.userMessage()
                }
            } finally {
                job = null
            }
        }
        job = work
        work.start()
    }

    /** 从奇遇书架翻开任意一本脑洞剧本开始游玩。 */
    fun startStory(
        story: AdventureBlueprint,
        onStarted: (conversationId: String) -> Unit = {},
    ) {
        runAction(requireConversation = false) { sourceId ->
            travel(
                sourceId = sourceId,
                story = story,
                returning = false,
                remember = false,
                onConversationReady = onStarted,
            )
        }
    }

    /** 书签和回顾分别使用书架从真实会话状态选出的目标。 */
    fun resumeStory(
        targetId: String?,
        showEnding: Boolean = false,
        onOpened: (conversationId: String) -> Unit = {},
    ) {
        if (targetId == null || busy || chat.conversations.switching) return
        chat.conversations.openConversation(targetId, onOpened = {
            if (showEnding && (ended || returned)) openEndingPage()
            onOpened(targetId)
        })
    }

    fun finish() {
        if (!playing) return
        runAction { id ->
            if (id != null) complete(id)
        }
    }

    private suspend fun complete(
        id: String,
        story: AdventureBlueprint = activeStory,
        endingNode: AdventureNodeDef? = null,
        anchorMessageId: String? = null,
        visits: List<AdventureNodeVisit> = emptyList(),
    ) {
        if (!chat.repository.finishAdventure(id, anchorMessageId)) return
        if (current?.id == id && !returned) current = current?.copy(adventureState = "ended")
        persistProgress {
            markRunCompleted(
                storyId = story.id,
                conversationId = id,
                endingNode = endingNode ?: endingIdForConversation(id)?.let(story::nodeById),
                anchorMessageId = anchorMessageId,
                visits = visits,
            )
        }
        // 《回忆》的末页与选择同时落库，留在正文读完相认，再由玩家翻看纪念票。
        if (chat.currentConversationId == id && !returned && !(story.isYiHui && endingNode != null)) endingPageOpen = true
    }

    /** 只结算已经落库且仍在当前路径末尾的完整回复。 */
    suspend fun onReplySettled(
        conversationId: String,
        reply: UiMessage,
        round: Int,
        story: AdventureBlueprint,
        pathAtSend: List<UiMessage>,
    ) {
        if (!reply.canAdvanceAdventure()) return
        if (!chat.conversations.switching && chat.currentConversationId == conversationId &&
            chat.messages.lastOrNull()?.id != reply.id
        ) return
        if (!chat.repository.isActiveAdventureReply(conversationId, reply.id)) return
        val step = if (story.isYiHui) {
            // 流式回复可能在切换会话后才写完。按发出时的分支结算，不能读取另一局的界面状态。
            withContext(Dispatchers.Default) {
                val path = pathAtSend.takeWhile { it.id != reply.id } + reply
                val reached = readYiHui(path).history.visits.filter { it.anchorMessageId == reply.id }
                val ending = reached.firstOrNull { it.kind == AdventureNodeKind.ENDING }?.nodeId?.let(story::nodeById)
                AdventureStep(ending != null, ending, reached)
            }
        } else {
            val visited = store?.progressFor(story.id)?.visitsFor(conversationId)
                ?.mapTo(hashSetOf()) { it.nodeId }.orEmpty()
            resolveAdventureStep(story, reply, round, visited)
        }
        if (step.finished) {
            complete(
                id = conversationId,
                story = story,
                endingNode = step.ending,
                anchorMessageId = reply.id,
                visits = step.visits,
            )
        } else {
            persistProgress {
                recordNodeVisits(story.id, conversationId, step.visits, consumePendingHint = true)
            }
        }
    }

    /**
     * 右侧树状进度图点击节点：
     * - 静默触发会话分支，只继承该节点（或该新分支父节点）前面最新选择的那条路径并继续；
     * - 不破坏原有已完成分支与结局解锁统计。
     */
    fun branchFromTreeNode(
        targetNode: AdventureNodeDef,
        onSwitched: (newConversationId: String) -> Unit = {},
    ) {
        val story = activeStory
        val progress = activeProgress()
        val currentConvId = current?.id
        val currentVisits = activeConversationVisits()

        // 1. 优先确定分叉锚点：
        //    - 已达成的结局节点是终点，不可在其之后继续聊天分叉（想探其他结局应从核心事件或更早分支重走）；
        //    - 如果点的是尚未走过的分支/核心/结局节点，优先在当前会话已途经的父节点中取最新达到的一个，
        //      再兜底从全历史父节点中取最新一次，静默分叉并附带导向提示；
        //    - 如果点的是已经走过的非结局节点，则直接从该节点的最新访问记录静默分叉（允许重走不同选择）。
        val directVisit = currentVisits.lastOrNull { it.nodeId == targetNode.id }?.let { currentConvId!! to it }
            ?: progress.latestVisitForNode(targetNode.id)
        if (story.isYiHui && directVisit == null) return
        if (targetNode.kind == AdventureNodeKind.ENDING && directVisit != null) return

        val (sourceConvId, anchorVisit, steerTargetNode) = if (directVisit != null) {
            Triple(directVisit.first, directVisit.second, null as AdventureNodeDef?)
        } else {
            val currentParentVisit = targetNode.parentIds
                .mapNotNull { pid -> currentVisits.lastOrNull { it.nodeId == pid }?.let { currentConvId!! to it } }
                .maxByOrNull { it.second.reachedAt }
            val anyParentVisit = currentParentVisit
                ?: targetNode.parentIds
                    .mapNotNull { pid -> progress.latestVisitForNode(pid) }
                    .maxByOrNull { it.second.reachedAt }
                ?: progress.latestVisitForNode(story.openingNode()?.id.orEmpty())
                ?: return
            Triple(anyParentVisit.first, anyParentVisit.second, targetNode)
        }

        // 若已在当前活跃会话的该节点末尾且无新导向目标，无需复制出完全相同的重复分支。
        if (playing && steerTargetNode == null && sourceConvId == currentConvId &&
            anchorVisit.anchorMessageId == chat.messages.lastOrNull()?.id
        ) {
            showBranchBanner(Res.get(R.string.adventure_tree_current))
            return
        }

        forkPath(sourceConvId, anchorVisit.anchorMessageId, steerTargetNode?.id) { nextId ->
            val fromName = com.simplechat.app.ui.adventure.adventureNodeName(anchorVisit.title)
            val msg = if (steerTargetNode != null) {
                val toName = com.simplechat.app.ui.adventure.adventureNodeName(steerTargetNode.title)
                Res.get(R.string.adventure_tree_branch_target, fromName, toName)
            } else {
                Res.get(R.string.adventure_tree_switched, fromName)
            }
            showBranchBanner(msg)
            onSwitched(nextId)
        }
    }

    fun retryReply(target: UiMessage, onSwitched: (String) -> Unit) {
        val id = current?.id ?: return
        if (!playing || actionBlocked || target.parentId.isEmpty()) return
        val path = chat.messages
        if (target.id == path.lastOrNull()?.id) {
            chat.generation.retryMessage(target)
        } else if (path.any { it.id == target.id }) {
            // 重试历史失败点只复制到这条失败回复，保留原局及其后续所有选择。
            forkPath(id, target.id, null) { nextId ->
                onSwitched(nextId)
                chat.messages.lastOrNull()?.let(chat.generation::retryMessage)
            }
        }
    }

    private fun forkPath(
        sourceConvId: String,
        messageId: String,
        hint: String?,
        onSwitched: (String) -> Unit,
    ) {
        val currentConvId = current?.id
        val story = activeStory
        runAction(requireConversation = false) {
            val settled = chat.replies.pendingReplies(sourceConvId)
                .mapValues { it.value.message }
                .filterValues { !it.streaming }
            val forked = chat.memory.pauseWriteLock.withLock {
                chat.repository.forkAdventureBranch(
                    sourceConversationId = sourceConvId,
                    fromMessageId = messageId,
                    settledReplies = settled,
                    title = story.title,
                )
            } ?: throw AppTextException(R.string.adventure_empty)

            val sourceVisits = store?.progressFor(story.id)?.visitsFor(sourceConvId).orEmpty()
            val inherited = sourceVisits.filterNot { it.kind == AdventureNodeKind.ENDING }.mapNotNull { visit ->
                val remapped = forked.oldToNewMessageIds[visit.anchorMessageId] ?: return@mapNotNull null
                visit.copy(anchorMessageId = remapped)
            }

            persistProgress {
                registerSilentBranch(
                    storyId = story.id,
                    newConversationId = forked.conversationId,
                    inheritedVisits = inherited,
                    pendingBranchNodeId = hint,
                )
            }
            if (currentConvId != chat.currentConversationId || chat.conversations.switching) return@runAction
            endingPageOpen = false
            chat.conversations.openConversation(forked.conversationId, onOpened = {
                onSwitched(forked.conversationId)
            })
        }
    }

    fun returnToDaily(
        remember: Boolean,
        onReturned: () -> Unit = {},
    ) {
        if (current?.adventureState == "ended") {
            runAction { id ->
                travel(
                    sourceId = id,
                    story = activeStory,
                    returning = true,
                    remember = remember && memoryAvailable,
                    onConversationReady = { onReturned() },
                )
            }
        }
    }

    /** 根据用户输入的一句话脑洞，调用当前模型生成标准菱形微剧本蓝图。 */
    fun generateBlueprintFromIdea(
        idea: String,
        onResult: (blueprint: AdventureBlueprint?, errorMessage: String?) -> Unit,
    ) {
        generateAdventureBlueprint(chat, idea, onResult)
    }

    private suspend fun travel(
        sourceId: String?,
        story: AdventureBlueprint,
        returning: Boolean,
        remember: Boolean,
        onConversationReady: (String) -> Unit = {},
    ) {
        val config = chat.configuration
        val connection = chat.adventureConnection(sourceId)
        val settings = config.settings
        val lock = sourceId?.let { chat.branchLabelStore?.modelLockFor(it) }
        val paused = chat.memory.currentConversationMemoryPaused ||
            (sourceId != null && sourceId in chat.memoryStore.read().pausedConversationIds)
        val name = connection.resolvedAssistantName(Res.get(R.string.assistant_default_name))
        val profile = settings.composedSystemPrompt(config.presets)
        val persona = AdventureStory.persona(name, profile)
        val path = if (returning) chat.messages.toList() else emptyList()
        val keep = remember && !paused && memoryAvailable
        // Room 的 ended 状态可能先于结局存档到达界面。回程须等本局写入完成。
        val endingTitle = if (returning) progressWrites.withLock { activeEnding()?.title } else null
        val user = when {
            returning -> AdventureStory.transcript(path, story.npcs, yiHui = story.isYiHui)
            story.isYiHui -> "翻开《回忆》，从你正在看书的那一刻开始。"
            else -> Res.get(R.string.adventure_depart_request)
        }
        if (user.isBlank()) throw AppTextException(R.string.adventure_empty)
        val systemPrompt = if (returning) {
            val daily = if (story.isYiHui) {
                "$persona\n你们一起读了《回忆》。伊和荟、兽人恋人与高中往事只属于书中，回到日常后恢复原来的身份和称呼。"
            } else persona
            AdventureStory.homePrompt(daily, keep, story.title, endingTitle, story.npcs)
        } else if (story.isYiHui) {
            yiHuiPrompt(name, profile, null, chat.yiHuiMemory(sourceId, name, profile, path))
        } else {
            AdventureStory.directorPrompt(
                persona = persona,
                characterName = name,
                blueprint = story,
                round = 0,
                allowStickers = connection.assistantStickersEnabled,
                medicationPrivacyEnabled = chat.medicationStore.read().privacyEnabled,
            )
        }
        val raw = chat.chatApi.requestPlainText(
            stored = connection,
            model = settings.model,
            openCodeSessionId = chat.openCodeSessionId,
            systemPrompt = systemPrompt,
            userPrompt = user,
            maxTokens = 768,
            temperature = 0.85,
        ) ?: throw AppTextException(R.string.adventure_retry)
        val result = AdventureStory.readReturn(raw, keep, path) ?: throw AppTextException(R.string.adventure_retry)
        currentCoroutineContext().ensureActive()
        if (sourceId != chat.currentConversationId) return
        // 有可用正文后才建对话。落库后必须完成同一趟回程的关联操作。
        withContext(NonCancellable) {
            val created = chat.repository.createAdventureChatWithOpening(
                provider = connection.providerId,
                model = settings.model.id,
                title = if (returning) story.resolvedHomeTitle() else story.title,
                opening = result.message,
                returningFrom = if (returning) sourceId else null,
                systemPrompt = settings.systemPrompt,
                enabledPresetIds = settings.enabledPresetIds,
            ) { next, openingId ->
                if (paused) chat.memoryStore.setConversationPaused(next, true)
                if (lock != null) chat.branchLabelStore?.setConversationModelLock(next, lock.profileId, lock.modelId)
                if (!returning) {
                    chat.branchLabelStore?.enableImmersiveRoleplay(next, System.currentTimeMillis())
                    store?.registerNewRun(story, next, openingId)
                }
            }
            val next = created.conversationId
            if (paused) chat.memory.markPaused(next)
            val saved = if (returning && sourceId != null && result.memory != null && memoryAvailable) {
                runCatching {
                    chat.memoryStore.saveAdventureMemory(
                        sourceId, requireNotNull(AdventureStory.lastTranscriptMessageId(path)),
                        result.memory, story.title, endingTitle,
                    )
                }.getOrDefault(false).also { if (it) chat.repository.semanticIndexer?.request() }
            } else !keep
            if (sourceId != chat.currentConversationId) return@withContext
            endingPageOpen = false
            chat.conversations.openConversation(next, onOpened = {
                if (!saved) chat.bannerController.showTransient(Res.get(R.string.adventure_memory_not_saved))
                onConversationReady(next)
            })
        }
    }
}
