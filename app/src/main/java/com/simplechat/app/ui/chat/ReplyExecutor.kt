package com.simplechat.app.ui.chat

import com.simplechat.app.chat.localReferences
import com.simplechat.app.chat.thinkingSeconds
import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBubbleParser
import com.simplechat.app.data.Res
import com.simplechat.app.data.auxiliaryModel
import com.simplechat.app.data.userMessage
import com.simplechat.app.memory.MemoryWriteMode
import com.simplechat.app.memory.PostTurnMemoryExtractor
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.notes.PostTurnStickyNoteExtractor
import com.simplechat.app.notes.StickyNoteContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 一次回复的生命周期。先登记所有权，再发请求；停止和正常结束都须等待最后一次检查点，
 * 且只有仍持有 [ReplyClaim] 的任务能写入终稿和发布提案。
 */
internal class ReplyExecutor(private val chat: ChatSession, private val turn: ReplyTurn) {
    private val conversationId = turn.conversationId
    private val replyId = turn.replyId
    private val claim = turn.claim
    private val reply = turn.reply
    private val settings = turn.settings
    private val stored = turn.stored
    private val auxiliary = turn.auxiliary
    private val prefix = turn.prefix
    private val userTurn = turn.userTurn
    private val titleAtSend = turn.titleAtSend

    private val currentConversationId get() = chat.currentConversationId
    private val repository = chat.repository
    private val replies = chat.replies
    private val backgroundTasks = chat.backgroundTasks

    fun start() {
        chat.images.clearPendingSticker(conversationId)
        replies.begin(claim, reply)
        if (prefix == null) turn.startBackgroundTask()
        turn.updateReply {
            it.copy(
                collapseSearchThinking = settings.thinkingEnabled && turn.webSearch && (turn.extendedRequested || prefix == null),
                streamStage = null,
            )
        }
        reply.job = chat.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                collectReply(this)
            } finally {
                backgroundTasks?.onChatFinished(claim, titleAtSend.orEmpty(), succeeded = false, stopped = reply.stopped)
                replies.release(claim)
            }
        }
    }

    private suspend fun collectReply(scope: CoroutineScope) {
        val stream = ReplyStreamBuffer(
            reply = reply,
            prefix = prefix,
            receipts = turn.receipts,
            extended = turn.extendedRequested,
            requestTitle = turn.requestTitle,
            thinkingEnabled = settings.thinkingEnabled,
            showThinkingOnSend = turn.showThinkingOnSend,
            opaqueThinking = turn.opaqueThinking,
            allowStickers = turn.allowStickers,
            updateReply = turn::updateReply,
            onPhase = { phase, count -> backgroundTasks?.updateChatPhase(claim, phase, searchSourceCount = count) },
            onKeyRotated = {
                if (currentConversationId == conversationId) {
                    chat.bannerController.showTransient(Res.get(R.string.chat_key_rotated))
                }
            },
        )
        val flusher = stream.startFlushing(scope) { published, blocks ->
            replies.writeIfOwned(claim) {
                runCatching { repository.checkpoint(replyId, published.content, published.reasoning.orEmpty(), blocks) }
            }
        }
        val tools = ReplyToolSession(chat, turn, stream)
        val finalReply: UiMessage
        try {
            val inputs = tools.prepare()
            ReplyRequest(chat, turn, stream, inputs).send()
        } catch (t: Throwable) {
            if (t is CancellationException) reply.stopped = true
            else stream.failure = t.userMessage()
        } finally {
            flusher.cancel()
            val now = System.currentTimeMillis()
            finalReply = if (prefix != null && !stream.requestStarted && !reply.stopped) {
                replies.settle(claim, currentConversationId, chat.messages) { prefix }
            } else {
                stream.finish(now)
            }
        }
        // 本地拒绝的续写没有改过已存消息和用量。
        if (prefix != null && !stream.requestStarted && !reply.stopped) {
            if (stream.failure != null && currentConversationId == conversationId) chat.banner = stream.failure
            return
        }
        finishReply(finalReply, stream, flusher, tools)
    }

    private suspend fun finishReply(
        finalReply: UiMessage,
        stream: ReplyStreamBuffer,
        flusher: Job,
        tools: ReplyToolSession,
    ) {
        val finishedAt = System.currentTimeMillis()
        val failure = stream.failure ?: if (turn.adventure && !reply.stopped &&
            !AdventureBubbleParser.hasVisibleContent(finalReply.content)
        ) Res.get(R.string.adventure_retry) else null
        // 保留服务端已发内容与原始 stopReason，不能因终止原因丢掉正文。
        val status = when {
            reply.stopped -> MessageStatus.STOPPED
            failure != null -> MessageStatus.ERROR
            else -> MessageStatus.DONE
        }
        if (status == MessageStatus.ERROR && currentConversationId == conversationId) {
            failure?.let { showFailure(it, stream.failureCode) }
        }
        if (status == MessageStatus.DONE) {
            stream.cacheUsage()?.let { chat.metrics.recordUsage(replyId, it) }
        }
        val (ttft, tps, thinkingMs, stopReason) = stream.timing(finalReply, status, finishedAt)
        val finalTimeline = stream.finalTimeline(finalReply.content)
        val settled = replies.settle(claim, currentConversationId, chat.messages) {
            it.copy(
                status = status,
                streamStage = null,
                historyLookupStatus = null,
                memoryToolStatus = null,
                mcpToolStatus = null,
                errorMessage = failure,
                ttftMs = ttft,
                tps = tps,
                reasoningDone = true,
                reasoningTimerStartedAt = null,
                reasoningSeconds = thinkingMs?.let { thinkingSeconds(it) },
                timeline = finalTimeline,
                stopReason = stopReason,
            )
        }

        val usage = stream.usage()
        recordUsage(usage, status, finishedAt)
        // 终写一次：即使进程被杀，内容也已落库
        var replySaved = false
        val finalized = withContext(NonCancellable) {
            // 已开始的 checkpoint 不受取消影响，等它写完再定稿，避免旧内容覆盖终稿。
            flusher.join()
            replies.writeIfOwned(claim) {
                replySaved = chat.generation.persistReply(
                    conversationId = conversationId,
                    message = settled,
                    thinkingMs = thinkingMs,
                    tokensIn = usage.promptTokens,
                    tokensOut = usage.completionTokens,
                    companionScope = tools.companionScopeFor(settled),
                )
                // 输入区只为已保存的最新回复提供确认，取消或已被下一轮替代的回复不再弹出。
                if (replySaved && status == MessageStatus.DONE && replies[conversationId] === reply) {
                    tools.turnSticker?.let { chat.images.offerImage(replyId, it) }
                }
                // 奇遇须等 afterSave 写完节点、结局再由外层 finally 释放，期间仍可编辑下一条草稿。
                if (!turn.adventure) replies.release(claim)
            }
        }
        val hadTurnMutations = turn.receipts.hasMutations
        if (!finalized) return
        afterSave(tools, stream.serverTitle, replySaved, settled, finalReply, hadTurnMutations)
    }

    private fun showFailure(reason: String, failureCode: Int?) {
        val recovery = when {
            failureCode in listOf(401, 403) || listOf("余额", "quota", "balance", "密钥").any { reason.contains(it, true) } -> ReplyRecovery.KEYS
            failureCode == 429 || reason.contains("冷却") -> ReplyRecovery.RESET
            listOf("context", "上下文", "token limit").any { reason.contains(it, true) } -> ReplyRecovery.COMPACT
            listOf("network", "timeout", "网络", "连接", "超时").any { reason.contains(it, true) } -> ReplyRecovery.SYSTEM_ROUTE
            else -> ReplyRecovery.RETRY
        }
        chat.failedReply = FailedReply(conversationId, replyId, stored.activeProfileId, reason, recovery)
        chat.banner = reason
    }

    private fun recordUsage(usage: ReplyUsage, status: MessageStatus, finishedAt: Long) {
        if (status == MessageStatus.ERROR || (usage.promptTokens == null && usage.completionTokens == null)) return
        chat.tokenLedgerStore?.append(
            com.simplechat.app.balance.TokenLedgerEntry(
                messageId = replyId,
                conversationId = conversationId,
                model = settings.model.id,
                promptTokens = usage.promptTokens ?: 0,
                completionTokens = usage.completionTokens ?: 0,
                cacheReadTokens = usage.cacheReadTokens,
                cacheWriteTokens = usage.cacheWriteTokens,
                createdAt = finishedAt,
                cacheMeasuredInputTokens = usage.cacheMeasuredInputTokens,
            ),
        )
    }

    private suspend fun afterSave(
        tools: ReplyToolSession,
        serverTitle: String?,
        replySaved: Boolean,
        settled: UiMessage,
        finalReply: UiMessage,
        hadTurnMutations: Boolean,
    ) {
        val status = settled.status
        if (tools.followPlanDiscussion && replySaved && status == MessageStatus.DONE) {
            chat.notes.revealForPlanDiscussion(conversationId, replyId, settled.content)
        }
        val suggestions = tools.suggestions
        if (replySaved && status == MessageStatus.DONE && suggestions.isNotEmpty()) {
            chat.memory.publishMemorySuggestions(conversationId, suggestions, voice = false)
        }
        val noteProposals = tools.noteProposals
        val stickyNoteStore = chat.stickyNoteStore
        if (replySaved && status == MessageStatus.DONE && noteProposals.isNotEmpty() && stickyNoteStore != null) {
            if (!tools.turnStartedPaused && !chat.memory.isMemoryPaused(conversationId) && settings.mode != ConversationMode.ROLEPLAY) {
                val sources = noteProposals.map { it.messageId } + replyId
                try {
                    stickyNoteStore.queueProposals(conversationId, noteProposals) {
                        chat.notes.canProposeFor(conversationId, sources)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (currentConversationId == conversationId) chat.bannerController.showTransient(error.userMessage())
                }
            }
        }

        /*
         * 服务端给了标题就用它 —— 比另发一次请求让模型起名更省、更准，
         * 而且这是官方 Chat Demo 的做法（`title.enabled` 的返回值）。
         */
        val title = serverTitle?.trim()
        backgroundTasks?.onChatFinished(
            claim = claim,
            title = title?.takeIf { it.isNotEmpty() } ?: titleAtSend.orEmpty(),
            succeeded = replySaved && status == MessageStatus.DONE,
            stopped = reply.stopped,
        )
        if (!replySaved) return
        if (turn.adventure) {
            try {
                chat.adventure.onReplySettled(
                    conversationId = conversationId,
                    reply = settled,
                    round = turn.adventureRound,
                    story = requireNotNull(turn.adventureStory),
                    pathAtSend = turn.path,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (currentConversationId == conversationId) chat.banner = failure.userMessage()
            }
            return
        }
        if (!title.isNullOrEmpty()) {
            withContext(NonCancellable) {
                runCatching {
                    if (repository.findConversation(conversationId)?.title == titleAtSend) {
                        repository.renameConversation(conversationId, title)
                    }
                }
            }
        }
        if (status != MessageStatus.DONE) return
        tools.commitCompanion(settled)
        if (title.isNullOrEmpty() && auxiliary != null) {
            chat.summaries.maybeGenerateTitle(
                conversationId, turn.path, finalReply, titleAtSend, auxiliary.auxiliaryModel(), auxiliary,
            )
        }
        chat.generation.enqueueBackgroundSpeechCondense(settled, stored)
        recordTurnMemory(tools, finalReply, settled.timeline, hadTurnMutations, suggestions.isEmpty())
        maybeExtractPostTurnStickyNotes(tools, finalReply)
        chat.summaries.onReply(conversationId)
        chat.compaction.maybeAutoCompact(conversationId)
    }

    private fun maybeExtractPostTurnStickyNotes(
        tools: ReplyToolSession,
        finalReply: UiMessage,
    ) {
        val stickyNoteStore = chat.stickyNoteStore ?: return
        val turnUser = userTurn ?: return
        val aux = auxiliary ?: return
        if (tools.noteProposals.isNotEmpty() || turnUser.isVoiceImageDescription()) return
        val allowed = StickyNoteContext.isAllowedForTurn(
            memoryPaused = tools.turnStartedPaused || chat.memory.isMemoryPaused(conversationId),
            roleplay = settings.mode == ConversationMode.ROLEPLAY,
            isContinuation = prefix != null,
        )
        if (!allowed) return
        chat.scope.launch {
            val sources = listOf(turnUser.id, replyId)
            PostTurnStickyNoteExtractor.extractAndQueue(
                store = stickyNoteStore,
                chatApi = chat.chatApi,
                connection = aux,
                model = aux.auxiliaryModel(),
                openCodeSessionId = chat.openCodeSessionId,
                conversationId = conversationId,
                userMessageId = turnUser.id,
                userText = turnUser.content,
                assistantText = finalReply.content,
                previousUserText = tools.previousUserTextForPostTurn,
                previousAssistantText = tools.previousAssistantTextForPostTurn,
                contextCapTokens = chat.context.effectiveContextCapTokensFor(conversationId),
                immersiveRoleplay = turn.immersiveRoleplay || turn.returningHome,
                canCommit = { chat.notes.canProposeFor(conversationId, sources) },
            )
        }
    }

    private fun recordTurnMemory(
        tools: ReplyToolSession,
        finalReply: UiMessage,
        finalTimeline: List<ReplyBlock>,
        hadTurnMutations: Boolean,
        noSuggestions: Boolean,
    ) {
        if (prefix == null &&
            userTurn != null &&
            !tools.turnStartedPaused &&
            !chat.memory.isMemoryPaused(conversationId) &&
            settings.mode != ConversationMode.ROLEPLAY &&
            chat.memory.currentMemoryEnabled
        ) {
            val citedMemoryIds = localReferences(finalTimeline)
                .asSequence()
                .filter { it.kind == "memory" && it.id.isNotBlank() }
                .map { it.id }
                .toSet()
            val engagedIds = tools.engagedMemoryIds
            val semanticScoresSnapshot = tools.turnSemanticScores
            val turnUserText = userTurn.content
            chat.scope.launch {
                chat.memoryEngine.recordTurnUsage(
                    conversationId = conversationId,
                    userText = turnUserText,
                    citedMemoryIds = citedMemoryIds,
                    recalledOrUpdatedIds = engagedIds,
                    semanticScores = semanticScoresSnapshot,
                )
            }
        }
        if (prefix == null &&
            userTurn != null &&
            auxiliary != null &&
            !hadTurnMutations &&
            noSuggestions &&
            !tools.turnStartedPaused && !chat.memory.isMemoryPaused(conversationId) &&
            settings.mode != ConversationMode.ROLEPLAY &&
            chat.memory.currentMemoryEnabled &&
            chat.memory.currentMemoryWriteMode == MemoryWriteMode.HYBRID &&
            PostTurnMemoryExtractor.shouldConsider(userTurn.content)
        ) {
            chat.scope.launch {
                chat.memory.extractPostTurnMemory(
                    conversationId = conversationId,
                    userMessageId = userTurn.id,
                    userText = userTurn.content,
                    assistantText = finalReply.content,
                    previousUserText = tools.previousUserTextForPostTurn,
                    connection = auxiliary,
                    model = auxiliary.auxiliaryModel(),
                    immersiveRoleplay = turn.immersiveRoleplay || turn.returningHome,
                )
            }
        }
    }
}
