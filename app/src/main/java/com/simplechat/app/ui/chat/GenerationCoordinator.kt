package com.simplechat.app.ui.chat

import com.simplechat.app.chat.localReferences
import com.simplechat.app.chat.memoryMutations
import com.simplechat.app.chat.referencedLocalSources
import com.simplechat.app.chat.withoutAssistantCitations
import com.simplechat.app.chat.withoutLocalReceipts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.Res
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.userMessage
import com.simplechat.app.data.withConnection
import com.simplechat.app.media.VisionDescriptions
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.MemoryMutation
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.prefixCompletionBaseUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 统一发送、重试、换模型、编辑与续写。提交期间先取得回复 ID，再把所有权交给单轮 [ReplyExecutor]。
 * [sendJob] 只覆盖这段短提交，切换会话无需等待整个网络流。
 */
internal class GenerationCoordinator(private val chat: ChatSession) {
    private val currentConversationId get() = chat.currentConversationId
    private val messages = chat.messages
    private val replies = chat.replies
    private val repository = chat.repository
    private val branchLabelStore = chat.branchLabelStore
    private val speechCondenser = chat.speechCondenser
    private val settings get() = chat.configuration.settings
    private val stored get() = chat.configuration.stored
    private val globalSettings get() = chat.configuration.globalSettings
    private val providerKind get() = chat.configuration.providerKind
    private val selectingModel get() = chat.configuration.selectingModel
    private val isStreaming get() = chat.isStreaming
    private val compacting get() = chat.compaction.compacting

    var submitting by mutableStateOf(false)
        private set
    val isSubmittingChatInput: Boolean get() = submitting && !isStreaming
    private var submitGeneration = 0

    var sendJob: Job? = null
        private set

    fun retryFailure(failure: FailedReply) {
        if (failure.conversationId != currentConversationId) return
        val message = messages.find { it.id == failure.replyId && it.status == MessageStatus.ERROR } ?: return
        retryMessage(message)
    }

    private inner class SubmissionScope(private val allowMcp: Boolean) {
        var pending: ReplyClaim? = null
            private set

        private fun claim(conversationId: String, replyId: String): ReplyClaim =
            replies.claim(conversationId, replyId).also { pending = it }

        suspend fun beginReply(conversationId: String, parentId: String, model: String): ReplyClaim {
            currentCoroutineContext().ensureActive()
            // A cancellation after Room commits must still leave the new ID available for cleanup.
            val next = withContext(NonCancellable) {
                claim(conversationId, repository.beginAssistantMessage(conversationId, parentId, model))
            }
            currentCoroutineContext().ensureActive()
            return next
        }

        suspend fun reopenReply(conversationId: String, replyId: String, prepare: suspend () -> Unit = {}): ReplyClaim {
            val next = chat.replyWriteLock.withLock {
                currentCoroutineContext().ensureActive()
                val owner = claim(conversationId, replyId)
                withContext(NonCancellable) { prepare() }
                owner
            }
            currentCoroutineContext().ensureActive()
            return next
        }

        fun stream(
            claim: ReplyClaim,
            prefix: UiMessage? = null,
            previousImageAnswer: UiMessage? = null,
            connectionOverride: ConnectionOverride? = null,
            initialMutations: List<MemoryMutation> = emptyList(),
            newChatInput: Boolean = false,
        ) {
            val turn = ReplyTurn(
                chat, claim, prefix, previousImageAnswer, connectionOverride, allowMcp, initialMutations, newChatInput,
            )
            ReplyExecutor(chat, turn).start()
            if (allowMcp) chat.resetMcpTools()
            pending = null
        }
    }

    private fun submitMessage(
        requiresKey: Boolean,
        startNewChat: Boolean = false,
        onFailure: ((String) -> Unit)? = null,
        block: suspend SubmissionScope.() -> Unit,
    ) {
        if ((!startNewChat && (isStreaming || compacting)) || submitting || sendJob?.isActive == true) {
            onFailure?.invoke(Res.get(R.string.share_send_busy))
            return
        }
        val token = ++submitGeneration
        submitting = true
        val scope = SubmissionScope(allowMcp = !startNewChat && chat.mcpToolsEnabled)
        val launched = chat.scope.launch {
            try {
                chat.configuration.modelSelectionJob?.join()
                chat.conversations.switchJob?.join()
                chat.compaction.compactionEditJob?.join()
                if (startNewChat) chat.conversations.startNewConversation()
                if (chat.adventure.isAdventure) {
                    // 上一条可能刚停止流式展示，此时尚未写完终稿和剧情，等待后重新检查是否已经结束。
                    replies[currentConversationId]?.takeUnless { it.active }?.let {
                        replies.awaitFinalization(it.message.id)
                    }
                }
                if (chat.adventure.busy) throw AppTextException(R.string.share_send_busy)
                if (chat.adventure.readOnly) {
                    throw AppTextException(R.string.adventure_read_only)
                }
                val lock = currentConversationId?.let { branchLabelStore?.modelLockFor(it) }
                if (requiresKey && lock != null && globalSettings.providerProfiles.none { it.id == lock.profileId }) {
                    throw AppTextException(R.string.chat_reply_connection_missing)
                }
                if (requiresKey && !stored.hasKey && providerKind != ProviderKind.OPENCODE_GO) {
                    val error = Res.get(R.string.error_no_api_key)
                    chat.banner = error
                    onFailure?.invoke(error)
                    return@launch
                }
                // 本会话有正在进行的压缩：先等它落库，所有发送/重试/重生成/编辑/续写都能直接带上最新摘要
                if (!startNewChat) chat.compaction.awaitCurrentJob()
                if (chat.adventure.currentChoice() != null) throw AppTextException(R.string.adventure_choice_required)
                chat.banner = null
                scope.block()
            } catch (cancelled: CancellationException) {
                onFailure?.invoke(Res.get(R.string.share_send_interrupted))
                throw cancelled
            } catch (error: Exception) {
                val message = error.userMessage()
                chat.banner = message
                onFailure?.invoke(message)
            } finally {
                val orphan = scope.pending
                if (orphan != null && replies.owns(orphan) && currentConversationId == orphan.conversationId) {
                    chat.patch(orphan.messageId) {
                        if (it.streaming) {
                            it.copy(
                                status = MessageStatus.STOPPED,
                                historyLookupStatus = null,
                                memoryToolStatus = null,
                            )
                        } else it
                    }
                }
                if (submitGeneration == token) {
                    sendJob = null
                    submitting = false
                }
                if (orphan != null) {
                    withContext(NonCancellable) {
                        try {
                            replies.writeIfOwned(orphan) { repository.stopDanglingReply(orphan.messageId) }
                        } catch (error: Exception) {
                            if (currentConversationId == orphan.conversationId) chat.banner = error.userMessage()
                        } finally {
                            replies.release(orphan)
                        }
                    }
                }
            }
        }
        if (submitGeneration == token) {
            sendJob = launched.takeIf { !it.isCompleted }
            if (launched.isCompleted) submitting = false
        }
    }

    fun send(
        prompt: String,
        attachments: List<Attachment> = emptyList(),
        onStored: () -> Unit = {},
    ) = sendMessage(prompt, attachments, onStored)

    fun sendAdventure(prompt: String, onStored: () -> Unit, onFailure: () -> Unit) {
        if (!chat.adventure.playing || chat.conversations.switching) return onFailure()
        if (chat.adventure.submitPage(prompt, onStored, onFailure)) return
        var stored = false
        sendMessage(prompt, emptyList(), onStored = {
            stored = true
            onStored()
        }, onFailure = { if (!stored) onFailure() })
    }

    private fun sendMessage(
        prompt: String,
        attachments: List<Attachment>,
        onStored: () -> Unit,
        startNewChat: Boolean = false,
        onFailure: ((String) -> Unit)? = null,
        fromExternalShare: Boolean = false,
    ) {
        val text = prompt.trim()
        // 允许「只有附件、没有文字」—— 丢一张图进来说"看看这个"是最自然的用法
        if (text.isEmpty() && attachments.isEmpty()) return

        submitMessage(requiresKey = true, startNewChat = startNewChat, onFailure = onFailure) {
            val conversationId = chat.conversations.ensureConversation()
            val user = repository.appendUserMessage(conversationId, text, attachments)
            onStored()
            // 首条用户消息会触发库里自动命名，顶栏同步一次
            chat.conversations.syncTitle(repository.findConversation(conversationId)?.title)
            messages += user

            // 回复挂在**刚发的这条**下面
            val claim = beginReply(
                conversationId = conversationId,
                parentId = user.id,
                // 记下这条是谁写的 —— 事后换模型时，历史才分得清
                model = settings.model.id,
            )
            messages += UiMessage(
                id = claim.messageId,
                role = MessageRole.ASSISTANT,
                content = "",
                reasoning = "",
                status = MessageStatus.STREAMING,
                parentId = user.id,
                /*
                 * 这条内存对象是**手工构造**的，不走 `MessageEntity.toUi()`，
                 * 所以字段要一个个搬 —— 漏掉一个，它就会在整段流式期间缺失。
                 * （`model` 就漏过一次：库里写了、界面上看不到。）
                 *
                 * 重新生成那条路径没这个问题：它走 `chat.conversations.reloadPath` 从库读回来。
                 */
                model = settings.model.id,
                createdAt = System.currentTimeMillis(),
            )

            stream(claim, newChatInput = !fromExternalShare)
        }
    }

    /** 从外部「分享接入」或「划词即问」直接发起提问；可选先切入干净的新对话，避免污染当前会话。 */
    fun sendFromShare(
        prompt: String,
        attachments: List<Attachment>,
        startNewChat: Boolean,
        onStored: () -> Unit,
        onFailure: (String) -> Unit,
    ) {
        var stored = false
        sendMessage(prompt, attachments, onStored = {
            stored = true
            onStored()
        }, startNewChat = startNewChat, fromExternalShare = true, onFailure = { error ->
            if (!stored) onFailure(error)
        })
    }

    private fun replyConnection(target: UiMessage, profileId: String?): ConnectionOverride? {
        if (profileId == null) return null
        val profile = globalSettings.providerProfiles.firstOrNull { it.id == profileId }
            ?: throw AppTextException(R.string.chat_reply_connection_missing)
        if (!profile.hasActiveKey && profile.kind != ProviderKind.OPENCODE_GO) {
            throw AppTextException(R.string.error_no_api_key)
        }
        return ConnectionOverride(profile, profile.applyOverrides(ModelCatalog.find(profile.kind, target.model ?: profile.modelId)))
    }

    /** 原地重试失败的回复，保留旧回执，不新增版本。 */
    fun retryMessage(target: UiMessage) {
        if (isStreaming || selectingModel || target.role != MessageRole.ASSISTANT) return
        val conversationId = currentConversationId ?: return

        val profileId = branchLabelStore?.replyProfile(target.id)
        submitMessage(requiresKey = profileId == null) {
            val latestTarget = messages.firstOrNull { it.id == target.id } ?: return@submitMessage
            if (conversationId != currentConversationId) return@submitMessage
            if (chat.adventure.isAdventure && messages.lastOrNull()?.id != latestTarget.id) return@submitMessage
            val carriedMutations = memoryMutations(latestTarget.timeline)
            val connection = replyConnection(latestTarget, profileId)
            val claim = reopenReply(conversationId, latestTarget.id) {
                repository.resetForRetry(latestTarget.id, connection?.model?.id ?: settings.model.id)
                if (carriedMutations.isNotEmpty()) {
                    repository.checkpoint(
                        id = latestTarget.id,
                        content = "",
                        reasoning = "",
                        timeline = listOf(ReplyBlock.Text("", memoryMutations = carriedMutations)),
                    )
                }
            }
            speechCondenser?.invalidate(latestTarget.id)
            chat.conversations.reloadPath(conversationId)
            stream(claim, connectionOverride = connection, initialMutations = carriedMutations)
        }
    }

    /**
     * 重新生成**指定**的 AI 回复。
     *
     * 关键：新回复加在**同一个 slot** 上成为新版本，旧版本保留可回退，
     * 且其下游消息完全不受影响（设计文档 §4.1）。
     * 早先的实现按 `loadActiveMessages().size` 算了个新 slot，
     * 于是旧回复没被替换、新回复排到了队尾 —— 表现就是"一个接一个"。
     */
    fun regenerate(target: UiMessage) {
        if (isStreaming || selectingModel || target.role != MessageRole.ASSISTANT) return
        if (target.parentId.isEmpty() && (chat.adventure.isAdventure || chat.adventure.home)) return
        val conversationId = currentConversationId ?: return
        val index = messages.indexOfFirst { it.id == target.id }
        if (index < 0) return

        submitMessage(requiresKey = true) {
            if (conversationId != currentConversationId || messages.none { it.id == target.id }) return@submitMessage
            // 挂在**被重新生成那条的父亲**下 → 成为它的兄弟，旧回答留着
            val claim = beginReply(
                conversationId = conversationId,
                parentId = target.parentId,
                model = settings.model.id,
            )
            chat.conversations.reloadPath(conversationId)
            val previousAnswer = target.takeIf { it.model != settings.model.id && it.status == MessageStatus.DONE && it.content.isNotBlank() }
            stream(claim, previousImageAnswer = previousAnswer)
        }
    }

    /**
     * 换个模型重写指定 AI 回复：不修改全局当前模型，直接在原提问下生成新版本兄弟，
     * 便于通过 `‹ 1/2 ›` 直观对比不同模型的回答。
     */
    fun regenerateWithModel(target: UiMessage, profileId: String, model: ModelInfo) {
        if (isStreaming || selectingModel || target.role != MessageRole.ASSISTANT) return
        if (target.parentId.isEmpty() && (chat.adventure.isAdventure || chat.adventure.home)) return
        val conversationId = currentConversationId ?: return
        if (messages.none { it.id == target.id }) return
        val profile = stored.providerProfiles.firstOrNull { it.id == profileId } ?: return
        if (!profile.hasActiveKey && profile.kind != ProviderKind.OPENCODE_GO) {
            chat.banner = Res.get(R.string.error_no_api_key)
            return
        }

        submitMessage(requiresKey = false) {
            if (conversationId != currentConversationId || messages.none { it.id == target.id }) return@submitMessage
            val claim = beginReply(
                conversationId = conversationId,
                parentId = target.parentId,
                model = model.id,
            )
            branchLabelStore?.setReplyProfile(claim.messageId, profile.id)
            chat.conversations.reloadPath(conversationId)
            val previousAnswer = target.takeIf {
                it.model != model.id && it.status == MessageStatus.DONE && it.content.isNotBlank()
            }
            stream(
                claim = claim,
                previousImageAnswer = previousAnswer,
                connectionOverride = ConnectionOverride(profile, model),
            )
        }
    }

    /**
     * 继续生成（续写）。
     *
     * 语义是「接着这条写下去」，不是"重新生成一段" —— 所以：
     * - **不新增版本**，就写在这一条里（与 [regenerate] 相反）；
     * - 已有内容一个字不动，新内容接在后面；
     * - 请求把这条 assistant 作为**末尾前缀**发出去，服务端据此续写。
     *
     * 准入规则见 [canContinueReply]：只有活跃路径的最后一条、被停止或被上限截断的
     * 回复才允许续写。OpenAI 兼容协议另需支持助手前缀的端点。
     */
    fun canContinue(message: UiMessage): Boolean {
        if (message.streaming) return false
        val profileId = branchLabelStore?.replyProfile(message.id)
        val connection = if (profileId == null) stored else {
            val profile = globalSettings.providerProfiles.firstOrNull { it.id == profileId } ?: return false
            stored.withConnection(profile, message.model ?: profile.modelId)
        }
        val openAi = connection.resolvedApiStyle == ApiStyle.OPENAI
        val baseUrl = connection.baseUrl.ifBlank { connection.activeProfile?.effectiveBaseUrl ?: providerKind.defaultBaseUrl }
        if (openAi && prefixCompletionBaseUrl(baseUrl) == null && message.content.isBlank()) return false
        return canContinueReply(message, message.id == messages.lastOrNull()?.id, openAi)
    }

    fun continueMessage(target: UiMessage) {
        if (isStreaming || selectingModel || submitting || compacting) return
        val conversationId = currentConversationId ?: return
        if (!canContinue(target)) return

        val profileId = branchLabelStore?.replyProfile(target.id)
        submitMessage(requiresKey = profileId == null) {
            val connection = replyConnection(target, profileId)
            // A stopped stream can still be flushing its final text and usage to Room.
            replies.awaitFinalization(target.id)
            val prefix = messages.lastOrNull()?.takeIf { it.id == target.id && canContinue(it) }
                ?: return@submitMessage
            val claim = reopenReply(conversationId, target.id)
            speechCondenser?.invalidate(target.id)
            stream(claim, prefix = prefix, connectionOverride = connection)
        }
    }

    /**
     * 编辑一条消息。
     *
     * 新版本挂在**原消息的父亲**下，成为它的**兄弟**：
     * 旧的那条连同它**整棵子树**原样留着，切回去就能看到。
     *
     * - [resend] = false：只换文字，新兄弟没有子树 → 路径在此结束
     * - [resend] = true：换文字后在新兄弟下再生成一条回复
     *
     * **两种角色都不删任何东西。** 这正是换成树模型换来的东西。
     */
    fun editMessage(
        target: UiMessage,
        newText: String,
        resend: Boolean,
        attachments: List<Attachment>? = null,
        onStored: () -> Unit = {},
    ) {
        val text = newText.trim()
        val kept = VisionDescriptions.afterEdit(target.attachments, attachments ?: target.attachments)
        if (text.isEmpty() && kept.isEmpty()) return
        val conversationId = currentConversationId ?: return

        submitMessage(requiresKey = resend) {
            if (currentConversationId != conversationId || messages.none { it.id == target.id }) return@submitMessage
            val fresh = repository.addActiveVariant(
                conversationId = conversationId,
                parentId = target.parentId,
                role = target.role,
                content = text,
                /*
                 * 附件跟着走。改文案不该把图弄丢 —— 那是最容易让人骂街的一种丢失：
                 * 用户只想改个错别字，回头发现图没了，而且旧版本也翻不回来。
                 */
                attachments = kept,
                // 仅改文字时保留思考内容；重发时旧思考已与新回复无关
                reasoning = target.reasoning.takeIf { !resend && target.role == MessageRole.ASSISTANT },
            )

            onStored()
            val claim = if (resend) {
                // 回复挂在**新的**这条下面
                beginReply(
                    conversationId = conversationId,
                    parentId = fresh.id,
                    model = settings.model.id,
                )
            } else {
                null
            }

            chat.conversations.reloadPath(conversationId)
            if (target.role == MessageRole.ASSISTANT) {
                speechCondenser?.invalidate(target.id)
                if (resend) enqueueBackgroundSpeechCondense(fresh, stored)
            }
            if (claim != null) stream(claim, newChatInput = target.role == MessageRole.USER)
            else repository.touchConversation(conversationId)
        }
    }

    fun stop() {
        val id = currentConversationId
        if (id == null) {
            sendJob?.cancel()
        } else {
            stopConversation(id)
        }
    }

    fun stopConversation(id: String) {
        if (id == currentConversationId) sendJob?.cancel()
        replies.stop(
            conversationId = id,
            currentConversationId = currentConversationId,
            messages = messages,
            scope = chat.scope,
            onStopImage = chat.imageGenerationController::stop,
            onHungFinalize = { stopped ->
                persistReply(id, pruneUnreferencedLocalReceipts(stopped).copy(memoryToolStatus = null))
            },
        )
        chat.backgroundTasks?.onChatStopped(id)
    }

    suspend fun persistReply(
        conversationId: String,
        message: UiMessage,
        thinkingMs: Long? = message.reasoningSeconds?.times(1000),
        tokensIn: Int? = null,
        tokensOut: Int? = null,
        companionScope: String? = null,
    ): Boolean {
        return try {
            repository.finishMessage(
                id = message.id,
                conversationId = conversationId,
                unseen = message.status == MessageStatus.DONE && (!chat.chatVisible || currentConversationId != conversationId),
                content = message.content,
                reasoning = message.reasoning,
                status = message.status,
                errorMessage = message.errorMessage,
                ttftMs = message.ttftMs,
                tps = message.tps,
                thinkingMs = thinkingMs,
                timeline = message.timeline,
                stopReason = message.stopReason,
                tokensIn = tokensIn,
                tokensOut = tokensOut,
                companionScope = companionScope,
            )
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (currentConversationId == conversationId) chat.banner = error.userMessage()
            false
        }
    }

    fun enqueueBackgroundSpeechCondense(
        message: UiMessage,
        connection: StoredSettings,
    ) {
        val condenser = speechCondenser ?: return
        if (message.role != MessageRole.ASSISTANT || message.status != MessageStatus.DONE) return
        condenser.enqueueBackground(
            messageId = message.id,
            raw = { message.withoutAssistantCitations(message.visibleStickerText()) },
            createdAt = message.createdAt,
            stored = connection,
        )
    }
}

internal data class ConnectionOverride(
    val profile: com.simplechat.app.data.ProviderProfile,
    val model: ModelInfo,
)

private fun pruneUnreferencedLocalReceipts(message: UiMessage): UiMessage {
    val allRefs = localReferences(message.timeline)
    if (allRefs.isEmpty()) return message
    val cited = referencedLocalSources(message.content, allRefs)
    if (cited.size == allRefs.size) return message
    val mutations = memoryMutations(message.timeline)
    val contentBlocks = withoutLocalReceipts(message.timeline)
    val nextTimeline = if (cited.isEmpty() && mutations.isEmpty()) {
        contentBlocks
    } else {
        contentBlocks + ReplyBlock.Text("", localReferences = cited, memoryMutations = mutations)
    }
    return message.copy(timeline = nextTimeline)
}
