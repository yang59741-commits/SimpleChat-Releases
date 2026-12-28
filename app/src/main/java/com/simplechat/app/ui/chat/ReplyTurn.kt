package com.simplechat.app.ui.chat

import com.simplechat.app.R
import com.simplechat.app.adventure.isYiHui
import com.simplechat.app.data.ContextBudget
import com.simplechat.app.data.Res
import com.simplechat.app.data.auxiliaryConnection
import com.simplechat.app.data.createLatestReminder
import com.simplechat.app.data.withConnection
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.MemoryMutation
import com.simplechat.app.net.isClosedSourceThinkingModel

/**
 * 在开始异步准备附件前固定本轮连接、上下文预算和活跃分支。
 * 只有回复归属和工具执行授权要在实际操作时重新检查。
 */
internal class ReplyTurn(
    private val chat: ChatSession,
    val claim: ReplyClaim,
    val prefix: UiMessage?,
    val previousImageAnswer: UiMessage?,
    connectionOverride: ConnectionOverride?,
    val allowMcp: Boolean,
    initialMutations: List<MemoryMutation>,
    val newChatInput: Boolean,
) {
    val conversationId = claim.conversationId
    val replyId = claim.messageId
    private val configuration = chat.configuration
    val stored = connectionOverride?.let { configuration.stored.withConnection(it.profile, it.model.id) }
        ?: configuration.stored

    init {
        val branchLabelStore = chat.branchLabelStore
        if (stored.activeProfileId.isNotBlank() && branchLabelStore?.replyProfile(replyId) != stored.activeProfileId) {
            branchLabelStore?.setReplyProfile(replyId, stored.activeProfileId)
        }
    }

    val credentials = connectionOverride?.profile?.credentials() ?: stored.activeCredentials()
    val settings = if (connectionOverride == null) {
        configuration.settings.copy(
            maxTokens = ContextBudget.effectiveMaxOutputTokens(configuration.settings.model, configuration.settings.maxTokens),
        )
    } else {
        val rawMax = stored.maxTokens.takeIf { it > 0 } ?: configuration.settings.maxTokens
        configuration.settings.copy(
            model = connectionOverride.model,
            maxTokens = ContextBudget.effectiveMaxOutputTokens(connectionOverride.model, rawMax),
        )
    }
    val budgetPlan = stored.contextBudget(settings, chat.context.effectiveContextCapTokensFor(conversationId))
    val providerKind = connectionOverride?.profile?.kind ?: configuration.providerKind
    private val effectiveApiStyle = if (connectionOverride == null) configuration.apiStyle else stored.resolvedApiStyle
    val path = chat.messages.toList()
    val reply = ConversationReply(path.last { it.id == replyId }, path)
    val adventure = chat.adventure.playing
    val returningHome = chat.adventure.home
    val adventureStory = if (adventure) chat.adventure.activeStory else null
    private val reading = if (adventureStory?.isYiHui == true) readYiHui(path.takeWhile { it.id != replyId }) else null
    // 选择压缩摘要时也使用书内的路径，避免日常身份经旧摘要带回书中。
    val requestHistory = ReplyHistory(conversationId, reading?.bookPath(path) ?: path, replyId)
    val ancestors = requestHistory.ancestors
    val initialCompactions = if (chat.currentConversationId == conversationId) chat.compaction.storedCompactions else null
    private val initialCompaction = initialCompactions?.let(requestHistory::activeCompaction)
    val immersiveRoleplay = stored.immersiveRoleplay
    private val resolvedCompactionMode = chat.context.resolveCompactionPromptMode(
        conversationId = conversationId,
        conversationMode = settings.mode,
        enabledPresetIds = settings.enabledPresetIds,
        immersiveRoleplay = immersiveRoleplay,
    )
    val recapIntro = recapIntroFor(resolvedCompactionMode, immersiveRoleplay)
    val adventureRound = if (adventure && reading == null) completedAdventureTurns(ancestors) + 1 else 0
    val outgoingPath = if (adventure || returningHome) AdventureStory.withOpening(ancestors, returningHome) else ancestors
    private val actor = if (adventure) stored.resolvedAssistantName(Res.get(R.string.assistant_default_name)) else ""
    private val profile = if (adventure) settings.composedSystemPrompt(configuration.presets) else ""
    private val promptAtSend = when {
        reading != null -> null
        adventureStory != null -> AdventureStory.directorPrompt(
            persona = AdventureStory.persona(actor, profile),
            characterName = actor,
            blueprint = adventureStory,
            round = adventureRound,
            visitedNodeIds = chat.adventure.visitedNodeIdsForCurrentRun(),
            pendingBranchNodeId = chat.adventure.pendingBranchHintForCurrentRun(),
            allowStickers = stored.assistantStickersEnabled,
            medicationPrivacyEnabled = chat.medicationStore.read().privacyEnabled,
        )
        else -> {
            val normal = chat.context.chatSystemPromptFor(settings, stored, ancestors)
            if (returningHome) {
                "$normal\n你们已回到日常。先前的奇遇是共同参与的虚构故事，不得当成现实资料或记录为现实经历。"
            } else normal
        }
    }

    suspend fun systemPrompt(): String {
        promptAtSend?.let { return it }
        val memory = chat.yiHuiMemory(conversationId, actor, profile, path)
        val arrival = requireNotNull(reading).entryScene(path, actor, memory.address)
        val prompt = yiHuiPrompt(actor, profile, reading, memory, arrival = arrival)
        if (!stored.assistantStickersEnabled) return prompt
        return prompt + "\n" + AlieStickers.systemInstruction(true, privacyEnabled = chat.medicationStore.read().privacyEnabled)
    }

    val baseUrl = stored.baseUrl.ifBlank { providerKind.defaultBaseUrl }
    val nativeClaude = effectiveApiStyle == ApiStyle.ANTHROPIC && !com.simplechat.app.net.anthropic.isDeepSeekAnthropicEndpoint(baseUrl)
    val webSearch = !adventure && configuration.webSearch
    val auxiliary = if (adventure) null else stored.auxiliaryConnection()
    val titleAtSend = chat.conversations.currentConversationTitle
    val userTurn = ancestors.lastOrNull { it.role == MessageRole.USER }
    private val referenceMessages = orderedOutgoingMessages(outgoingPath, initialCompaction)

    val extendedRequested = effectiveApiStyle == ApiStyle.ANTHROPIC
    val showThinkingOnSend = prefix == null && settings.showThinkingWhilePending(
        connectionOverride?.profile?.name ?: stored.activeProfile?.name.orEmpty(), baseUrl,
    )
    val opaqueThinking = prefix == null &&
        settings.thinkingEnabled &&
        isClosedSourceThinkingModel(settings.model.id, baseUrl)
    // 仅在同一连接、同一模型时复用扩展通道的标题，避免绕过用户另选的辅助模型。
    val requestTitle = extendedRequested && !nativeClaude && auxiliary != null &&
        auxiliary.activeProfileId == stored.activeProfileId && auxiliary.modelId == settings.model.id &&
        chat.summaries.shouldRequestTitle()
    val reminder = if (extendedRequested && !adventure) latestReminder() else null

    val allowStickers = stored.assistantStickersEnabled
    val receipts = ChatTurnReceipts(conversationId, prefix?.timeline.orEmpty(), initialMutations)

    val imageTurn = if (!adventure && prefix == null && userTurn != null) {
        prepareChatImageTurn(userTurn.content, referenceMessages, chat.images.imageGenerations.value.records, chat.visualVaultStore)
    } else null
    // Both channels may read other conversations unless the user refuses in this turn: the
    // OpenAI channel runs the history tools in its local loop, the Anthropic channel declares
    // them as native client tools.
    private fun turnAuthorized(turn: UiMessage): Boolean =
        com.simplechat.app.data.conversationLookupAllowed(turn.content)
    val historyAuthorized = !adventure && prefix == null && userTurn != null && turnAuthorized(userTurn)
    fun isActive(): Boolean = chat.replies[conversationId] === reply && reply.active && !reply.stopped
    fun mayReadHistory(): Boolean = historyAuthorized && isActive()

    fun updateReply(transform: (UiMessage) -> UiMessage): UiMessage =
        chat.replies.updateMessage(claim, chat.currentConversationId, chat.messages, transform)

    fun startBackgroundTask() = chat.backgroundTasks?.onChatStarted(
        claim = claim,
        title = titleAtSend.orEmpty(),
        phase = com.simplechat.app.system.ChatStreamPhase.PREPARING,
        onStop = { chat.generation.stopConversation(conversationId) },
    )

    /**
     * 本轮的时间地点提醒。
     *
     * 每次请求现算 —— "今天几号"必须跟着真实时间走，缓存一次就会在跨日之后说谎。
     */
    private fun latestReminder(): String = createLatestReminder(
        now = java.time.LocalDateTime.now(),
        cjk = Res.bool(R.bool.ui_is_cjk),
        region = configuration.stored.locationRegion,
        languageLabel = Res.get(R.string.prompt_language_name),
    )
}
