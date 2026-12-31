package com.simplechat.app.ui.chat

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.ConversationDirectory
import com.simplechat.app.data.Res
import com.simplechat.app.media.ImageOptions
import com.simplechat.app.media.drawingTarget
import com.simplechat.app.media.forStickerDrawing
import com.simplechat.app.media.isDeepSeekModel
import com.simplechat.app.memory.MemoryContext
import com.simplechat.app.memory.VoiceMemoryExtractor
import com.simplechat.app.net.HistoryToolRunner
import com.simplechat.app.net.MemoryTools
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.StreamEvent
import com.simplechat.app.net.WebSearchApi
import com.simplechat.app.net.combineClientTools
import com.simplechat.app.notes.PendingNoteProposal
import com.simplechat.app.notes.StickyNoteContext
import com.simplechat.app.notes.StickyNoteContextPayload
import com.simplechat.app.notes.StickyNoteToolSession
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** 本轮可用的工具和待确认结果。构造工具与实际调用时分别检查会话授权。 */
internal class ReplyToolSession(
    private val chat: ChatSession,
    private val turn: ReplyTurn,
    private val stream: ReplyStreamBuffer,
) {
    private val conversationId = turn.conversationId
    private val replyId = turn.replyId
    private val prefix = turn.prefix
    private val userTurn = turn.userTurn
    private val receipts = turn.receipts
    private val interaction = CompanionTurn(chat, turn)
    suspend fun companionScopeFor(settled: UiMessage): String? = interaction.scopeFor(settled)
    fun markCompanionUsed() = interaction.markUsed()
    suspend fun commitCompanion(settled: UiMessage) = interaction.commit(settled)

    private val stickyNoteStore = chat.stickyNoteStore
    private val repository = chat.repository
    private val memoryEngine = chat.memoryEngine

    private val refAliases = receipts.aliases
    private val stickyNoteRoleplay = turn.settings.mode == ConversationMode.ROLEPLAY
    private val stickyNoteContinuation = prefix != null

    val previousUserTextForPostTurn: String?
    val previousAssistantTextForPostTurn: String?

    init {
        val beforeUser = turn.ancestors.takeWhile { it.id != userTurn?.id }
        val previousUser = beforeUser.lastOrNull { it.role == MessageRole.USER }
        val visual = previousUser?.isVoiceImageDescription() == true
        previousUserTextForPostTurn = if (visual) null else previousUser?.content
        previousAssistantTextForPostTurn = beforeUser.lastOrNull()?.takeIf {
            !visual && it.role == MessageRole.ASSISTANT
        }?.content
    }

    val turnStartedPaused = chat.memory.isMemoryPaused(conversationId)
    private val turnSuggestions = mutableListOf<VoiceMemoryExtractor.Candidate>()
    private val turnNoteProposals = mutableListOf<PendingNoteProposal>()
    var turnSticker: com.simplechat.app.media.PendingImageProposal? = null
        private set
    private val recalledOrUpdatedMemoryIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    var turnSemanticScores: Map<String, Float> = emptyMap()
        private set
    var followPlanDiscussion = false
        private set
    val suggestions get() = synchronized(turnSuggestions) { turnSuggestions.toList() }
    val noteProposals get() = synchronized(turnNoteProposals) { turnNoteProposals.toList() }
    val engagedMemoryIds get() = synchronized(recalledOrUpdatedMemoryIds) { recalledOrUpdatedMemoryIds.toSet() }

    suspend fun prepare(): ReplyInputs {
        if (turn.adventure) {
            val current = turn.requestHistory.currentAttachmentTurn(continuing = prefix != null)
            current?.let { originalFileProblem(it.attachments, turn.baseUrl) }?.let { throw AppTextException(it) }
            return ReplyInputs(turn.systemPrompt(), current?.id, null, null, null, null, ReplyWebSearch())
        }
        // 冷启动时界面的暂停列表可能还没加载完。读不到时不附带便签或其他会话目录。
        val pausedIds = if (turnStartedPaused || chat.memory.isMemoryPaused(conversationId) || userTurn == null) {
            null
        } else try {
            chat.memoryStore.read().pausedConversationIds
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        val pausedAtStart = if (stickyNoteStore == null || chat.memory.isMemoryPaused(conversationId)) {
            true
        } else pausedIds?.contains(conversationId)
        // 只处理刚提交的对话；在检索记忆或请求模型前即可展开，历史消息和重试不重播。
        followPlanDiscussion = turn.newChatInput && StickyNoteContext.isAllowedForTurn(
            pausedAtStart, stickyNoteRoleplay, stickyNoteContinuation,
        )
        if (followPlanDiscussion && userTurn != null && turn.isActive()) {
            chat.notes.revealForPlanDiscussion(conversationId, replyId, userTurn.content)
        }

        // 换模型重答也要校验实际连接，避免不兼容的原件先触发识图或自动压缩。
        val currentUser = turn.requestHistory.currentAttachmentTurn(continuing = prefix != null)
        val currentUserId = currentUser?.id
        if (currentUser != null) {
            originalFileProblem(currentUser.attachments, turn.baseUrl)?.let {
                throw AppTextException(it)
            }
        }
        val companion = interaction.prepare()
        val memory = userTurn?.takeUnless { turnStartedPaused }?.let { user ->
            memoryEngine.contextWithSources(
                query = interaction.query,
                aliasOf = { refAliases.memoryAlias(it.id) },
                conversationId = conversationId,
                birthday = turn.stored.splashBirthday,
                immersive = turn.immersiveRoleplay,
            ).also(receipts::recordMemory)
        }
        val system = turn.systemPrompt().withSystemMemory(memory?.systemMemory.orEmpty())
        turnSemanticScores = memory?.semanticScores.orEmpty()
        val guardedMemoryTools = memoryTools(memory)
        val (stickyNoteContext, stickyNoteTools) = stickyNoteTools(pausedAtStart)
        // 本地搜索块与服务端从 0 开始的流式块分开编号。
        var localIndex = -1
        val web = prepareReplyWebSearch(
            enabled = turn.webSearch,
            continuing = prefix != null,
            extended = turn.extendedRequested,
            // 兼容网关也可用 Messages 协议承载 DeepSeek，它不提供 Claude 的原生搜索工具。
            nativeClaude = turn.nativeClaude && !isDeepSeekModel(turn.settings.model.id),
            userText = userTurn?.content.orEmpty(),
            readConfig = { chat.mediaConfigStore.flow.first() },
            search = { config, query -> WebSearchApi().searchWithFallback(config, turn.stored, query) },
            onBlock = { block ->
                stream.noteToolWait(block is ReplyBlock.ToolUse)
                stream.consume(StreamEvent.BlockStart(localIndex--, block))
            },
        )
        val directory = if (pausedIds != null && conversationId !in pausedIds && directoryAllowed()) {
            try {
                repository.recentConversationSnapshot(conversationId, interaction.query) {
                    it !in pausedIds && !chat.memory.isMemoryPaused(it)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ConversationDirectory.Snapshot()
            }
        } else ConversationDirectory.Snapshot()
        // 两条协议共用模型看到的编号。后续暂停或关闭目录只撤销访问，不重排编号。
        val historyDirectory = {
            if (directoryAllowed()) directory.idsByAlias.filterValues { !chat.memory.isMemoryPaused(it) }
            else emptyMap()
        }
        val turnContext = userTurn?.let { user ->
            val rawMemoryText = memory?.text.orEmpty()
            val memoryText = if ((prefix != null || guardedMemoryTools == null) && memory?.overflowed == true) {
                stripMemoryOverflowReadHint(rawMemoryText)
            } else {
                rawMemoryText
            }
            val clockLine = if (
                guardedMemoryTools != null ||
                stickyNoteTools != null ||
                (prefix == null && chat.memory.currentMemoryEnabled && !turnStartedPaused && !chat.memory.isMemoryPaused(conversationId))
            ) {
                localClockContext()
            } else null
            val text = listOfNotNull(
                memoryText,
                clockLine,
                stickyNoteContext.text.takeIf { it.isNotBlank() },
                directory.text,
                chat.medication.medicationPrompt(chat.currentConversationId),
                if (turn.historyAuthorized) HistoryToolRunner.datePolicy(java.time.LocalDate.now()) else null,
                web.context,
            ).filter { it.isNotBlank() }.joinToString("\n\n")
            if (text.isEmpty()) null else TurnContext(user.id, text)
        }
        chat.memory.recordTurnContext(conversationId, turnContext, turn.immersiveRoleplay)
        val imageTools = imageTools()
        val historySearch: (suspend (com.simplechat.app.net.HistoryQuery) -> String)? = if (turn.historyAuthorized) { query ->
            check(turn.mayReadHistory())
            repository.searchLinkedConversations(conversationId, query.query, query.since, query.until, turn.immersiveRoleplay)
        } else null
        val historyRead: (suspend (com.simplechat.app.net.HistoryReadQuery) -> String)? = if (turn.historyAuthorized) { req ->
            check(turn.mayReadHistory())
            repository.readLinkedConversation(
                currentConversationId = conversationId,
                conversationId = req.conversationId,
                query = req.query,
                aroundMessageId = req.aroundMessageId,
                beforeMessageId = req.beforeMessageId,
                aliasOf = { refAliases.messageAlias(it.id) },
                view = req.view,
                immersive = turn.immersiveRoleplay,
            ).also { raw ->
                receipts.recordHistory(raw)
                stream.markReceiptsChanged()
            }
        } else null
        // The Anthropic channel has no outer loop of ours: history runs as native client tools.
        val historyTools = if (turn.extendedRequested) {
            HistoryToolRunner(
                historySearch, historyRead, { receipts.memorySources },
                immersive = turn.immersiveRoleplay, directory = historyDirectory,
            ).asClientTools { stage ->
                if (stage != "done") {
                    chat.backgroundTasks?.updateChatPhase(turn.claim, com.simplechat.app.system.ChatStreamPhase.HISTORY_LOOKUP)
                }
                turn.updateReply { it.copy(historyLookupStatus = stage.takeUnless { s -> s == "done" }) }
                stream.noteToolWait(stage != "done")
            }
        } else null
        val mcpTools = mcpTools()
        val memoryTools = combineClientTools(guardedMemoryTools, stickyNoteTools, imageTools, historyTools, mcpTools, web.clientTool)?.let { delegate ->
            object : MemoryTools by delegate {
                override suspend fun execute(name: String, arguments: String): String {
                    stream.calibrationSampler.onToolActivity()
                    return delegate.execute(name, arguments)
                }

                override fun onToolBatchStart() {
                    stream.calibrationSampler.onToolActivity()
                    delegate.onToolBatchStart()
                }
            }
        }
        return ReplyInputs(web.systemPrompt(system), currentUserId, turnContext, memoryTools, historySearch, historyRead, web,
            companion, ::markCompanionUsed, historyDirectory)
    }

    private fun directoryAllowed(): Boolean =
        turn.stored.recentDirectory && turn.mayReadHistory() && chat.configuration.stored.recentDirectory &&
            !chat.memory.isMemoryPaused(conversationId)

    private suspend fun memoryTools(memory: MemoryContext?): MemoryTools? {
        val aliasResolver: (String) -> String? = { raw ->
            val token = raw.trim()
            if (token.isEmpty()) null
            else memory?.aliases?.entries?.firstOrNull { it.value.equals(token, ignoreCase = true) }?.key
                ?: receipts.resolveMemoryAlias(token)
        }
        val preseededSnapshot: List<com.simplechat.app.memory.MemoryEntry>? = when {
            memory == null || memory.overflowed -> null
            memory.snapshotEntries.isNotEmpty() -> memory.snapshotEntries
            memory.totalCount == 0 && runCatching { memoryEngine.readAll().entries.isEmpty() }.getOrDefault(false) -> emptyList()
            else -> null
        }
        val turnMemory = if (prefix == null && userTurn != null && !turnStartedPaused && !chat.memory.isMemoryPaused(conversationId)) {
            memoryEngine.toolsForTurn(
                conversationId = conversationId,
                userMessageId = userTurn.id,
                userText = userTurn.content,
                previousUserText = previousUserTextForPostTurn,
                previousAssistantText = previousAssistantTextForPostTurn,
                aliasOf = { refAliases.memoryAlias(it.id) },
                onMutation = { mutation ->
                    receipts.recordMutation(mutation)
                    stream.markReceiptsChanged()
                },
                roleplay = turn.settings.mode == ConversationMode.ROLEPLAY,
                immersive = turn.immersiveRoleplay,
                userDescription = turn.stored.userDescription,
                preseededSnapshot = preseededSnapshot,
                aliasResolver = aliasResolver,
                onStatus = { rawLabel ->
                    val localized = when (rawLabel) {
                        null -> null
                        "正在查阅记忆…" -> Res.get(R.string.memory_tool_reading)
                        "正在更新记忆…", "正在整理记忆建议…" -> Res.get(R.string.memory_tool_saving)
                        "正在删除记忆…" -> Res.get(R.string.memory_tool_deleting)
                        "正在恢复记忆…" -> if (runCatching { Res.bool(R.bool.ui_is_cjk) }.getOrDefault(true)) {
                            "正在恢复记忆…"
                        } else {
                            "Restoring memory…"
                        }
                        else -> rawLabel
                    }
                    turn.updateReply { it.copy(memoryToolStatus = localized) }
                    stream.noteToolWait(localized != null)
                },
                onSuggestion = { candidate ->
                    synchronized(turnSuggestions) { turnSuggestions += candidate }
                },
                onActiveMemoryEngaged = { ids ->
                    recalledOrUpdatedMemoryIds.addAll(ids)
                },
            )
        } else null
        return turnMemory?.let { delegate ->
            object : MemoryTools by delegate {
                override suspend fun execute(name: String, arguments: String): String {
                    if (!turn.isActive() || chat.memory.isMemoryPaused(conversationId)) return "{\"status\":\"rejected\",\"reason\":\"本轮记忆操作已停止。\"}"
                    val result = delegate.execute(name, arguments)
                    if (receipts.recordMemoryResult(name, result)) stream.markReceiptsChanged()
                    return result
                }
            }
        }
    }

    private suspend fun stickyNoteTools(pausedAtStart: Boolean?): Pair<StickyNoteContextPayload, MemoryTools?> {
        val stickyNotePaused = if (chat.memory.isMemoryPaused(conversationId)) true else pausedAtStart
        val stickyNoteContext = if (
            stickyNoteStore != null &&
            userTurn != null &&
            StickyNoteContext.isAllowedForTurn(
                memoryPaused = stickyNotePaused,
                roleplay = stickyNoteRoleplay,
                isContinuation = stickyNoteContinuation,
            )
        ) {
            val notesSnapshot = try {
                stickyNoteStore.read().notes
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            StickyNoteContext.buildForTurn(
                notes = notesSnapshot,
                memoryPaused = stickyNotePaused,
                roleplay = stickyNoteRoleplay,
                isContinuation = stickyNoteContinuation,
            )
        } else {
            StickyNoteContextPayload()
        }
        val stickyNoteTools = if (stickyNoteStore != null && userTurn != null) {
            StickyNoteToolSession.createForTurn(
                conversationId = conversationId,
                messageId = userTurn.id,
                store = stickyNoteStore,
                memoryPaused = stickyNotePaused,
                roleplay = stickyNoteRoleplay,
                isContinuation = stickyNoteContinuation,
                immersive = turn.immersiveRoleplay,
                preseededContext = stickyNoteContext,
                onProposal = { proposal ->
                    synchronized(turnNoteProposals) { turnNoteProposals += proposal }
                    chat.scope.launch {
                        if (turn.isActive()) chat.notes.revealNoteBoard(conversationId, replyId)
                    }
                },
                onDeleted = { deletedNote, batchId ->
                    chat.scope.launch {
                        chat.notes.recordStickyNoteDeleteUndo(conversationId, batchId, deletedNote)
                        chat.notes.revealNoteBoard(conversationId, replyId, crossed = deletedNote)
                    }
                },
                onCrossedOff = { completed ->
                    chat.scope.launch { chat.notes.revealNoteBoard(conversationId, replyId, crossed = completed) }
                },
                onShowBoard = { filter ->
                    chat.scope.launch {
                        if (turn.isActive()) chat.notes.revealNoteBoard(conversationId, replyId, filter)
                    }
                },
                onStatus = { rawLabel ->
                    val localized = localizeStickyNoteToolStatus(rawLabel)
                    turn.updateReply { it.copy(memoryToolStatus = localized) }
                    stream.noteToolWait(localized != null)
                },
            )?.let { delegate ->
                object : MemoryTools by delegate {
                    override suspend fun execute(name: String, arguments: String): String {
                        if (!turn.isActive() || chat.memory.isMemoryPaused(conversationId)) {
                            return "{\"status\":\"rejected\",\"reason\":\"本轮便签操作已停止。\"}"
                        }
                        return delegate.execute(name, arguments)
                    }
                }
            }
        } else null
        return stickyNoteContext to stickyNoteTools
    }

    private suspend fun imageTools(): MemoryTools? {
        val imageTurn = turn.imageTurn
        val stickerLoader = chat.stickerLoader
        val imageGenerationController = chat.imageGenerationController
        if (imageTurn == null) {
            if (prefix != null || !turn.allowStickers || userTurn == null || stickerLoader == null ||
                !com.simplechat.app.media.maySuggestChatSticker(userTurn.content)
            ) return null
            return com.simplechat.app.media.ChatStickerSuggestion { label, action ->
                if (turn.isActive()) {
                    val sticker = chat.mediaConfigStore.flow.first().forStickerDrawing()
                    val offer = com.simplechat.app.media.prepareSuggestedSticker(
                        label, action, Triple(conversationId, userTurn.id, replyId),
                        ImageOptions.pricingModel(sticker), stickerLoader, chat.characterLoader, chat.visualVaultStore,
                        imageModel = sticker.imageModel, userRequest = userTurn.content,
                    )
                    if (turn.isActive()) turnSticker = offer.copy(stickerTarget = sticker.drawingTarget)
                }
            }
        }
        val imageService = chat.mediaConfigStore.flow.first()
        val sticker = imageService.forStickerDrawing()
        return com.simplechat.app.media.ChatImageTools.enhanced(
            userText = requireNotNull(userTurn).content,
            slots = imageTurn.slots,
            stickerLoader = stickerLoader,
            characterLoader = chat.characterLoader,
            hasRecentImage = imageTurn.hasRecentImage,
            weatherNoteProvider = chat.weatherNoteProvider,
            proposalContext = Triple(conversationId, userTurn.id, replyId),
            pricingModel = ImageOptions.pricingModel(imageService),
            stickerPricingModel = ImageOptions.pricingModel(sticker),
            imageModel = sticker.imageModel,
            generate = { request ->
                chat.backgroundTasks?.updateChatPhase(turn.claim, com.simplechat.app.system.ChatStreamPhase.IMAGE_TOOL)
                imageGenerationController.awaitReady()
                if (!turn.isActive()) throw kotlinx.coroutines.CancellationException("Image request stopped")
                val id = imageGenerationController.submit(
                    prompt = request.userPrompt,
                    effectivePrompt = request.prompt,
                    references = request.references,
                    sourceConversationId = conversationId,
                    sourceMessageId = userTurn.id,
                    resultMessageId = replyId,
                    managedReply = false,
                    options = request.options,
                    anchorImage = request.anchorImage,
                    sketchNote = request.sketchNote,
                    vaultLabels = request.vaultLabels,
                )
                turn.reply.imageToolId = id
                try { imageGenerationController.await(id) }
                finally { turn.reply.imageToolId = null }
            },
            onPendingProposal = { proposal ->
                if (turn.isActive()) {
                    if (proposal.isChatSticker) {
                        turnSticker = proposal.copy(stickerTarget = sticker.drawingTarget)
                    } else {
                        chat.images.offerImage(replyId, proposal)
                        turn.updateReply { it.copy(pendingImageProposal = proposal) }
                    }
                }
            },
            onDirectionProposal = { proposal ->
                chat.images.offerDirection(replyId, proposal)
                turn.updateReply { it.copy(imageDirectionProposal = proposal) }
            },
        )
    }

    private fun mcpTools(): MemoryTools? {
        val mcpStore = chat.mcpStore
        val mcpClient = chat.mcpClient
        val enabledMcpServers = if (turn.allowMcp && prefix == null && mcpStore != null && mcpClient != null) {
            mcpStore.enabledWithTools()
        } else emptyList()
        return if (enabledMcpServers.isEmpty() || mcpStore == null || mcpClient == null) null else {
            com.simplechat.app.mcp.McpToolSession(
                servers = enabledMcpServers,
                client = mcpClient,
                isActive = turn::isActive,
                isServerActive = mcpStore::isEnabledConfiguration,
                onToolStatus = { label ->
                    turn.updateReply {
                        it.copy(mcpToolStatus = label)
                    }
                    stream.noteToolWait(label != null)
                    if (label != null) chat.backgroundTasks?.updateChatPhase(turn.claim, com.simplechat.app.system.ChatStreamPhase.MCP_TOOL, detail = label)
                },
            )
        }
    }

    private fun localizeStickyNoteToolStatus(rawLabel: String?): String? {
        if (rawLabel == null) return null
        val isCjk = runCatching { Res.bool(R.bool.ui_is_cjk) }.getOrDefault(true)
        if (isCjk) return rawLabel
        return when (rawLabel) {
            "正在查看便签板…" -> "Checking sticky notes…"
            "正在整理便签建议…" -> "Drafting sticky note suggestion…"
            "正在删除便签…" -> "Deleting sticky note…"
            "正在打开便签板…" -> "Opening sticky note board…"
            else -> rawLabel
        }
    }
}

internal class ReplyInputs(
    val system: String,
    val currentUserId: String?,
    val turnContext: TurnContext?,
    val memoryTools: MemoryTools?,
    val historySearch: (suspend (com.simplechat.app.net.HistoryQuery) -> String)?,
    val historyRead: (suspend (com.simplechat.app.net.HistoryReadQuery) -> String)?,
    val web: ReplyWebSearch,
    val companion: (suspend (Int) -> String)? = null,
    val markCompanionUsed: () -> Unit = {},
    val historyDirectory: () -> Map<String, String> = { emptyMap() },
)

private val LocalClockFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)

private fun localClockContext(now: LocalDateTime = LocalDateTime.now()): String {
    val weekday = when (now.dayOfWeek) {
        DayOfWeek.MONDAY -> "星期一"
        DayOfWeek.TUESDAY -> "星期二"
        DayOfWeek.WEDNESDAY -> "星期三"
        DayOfWeek.THURSDAY -> "星期四"
        DayOfWeek.FRIDAY -> "星期五"
        DayOfWeek.SATURDAY -> "星期六"
        DayOfWeek.SUNDAY -> "星期日"
    }
    val formatted = now.format(LocalClockFormatter)
    return "当前本地时间：$formatted（$weekday）"
}

private fun stripMemoryOverflowReadHint(memoryText: String): String = memoryText
    .lineSequence()
    .filterNot { it.startsWith("另有 ") && it.contains("read_memories") }
    .joinToString("\n")
    .trimEnd()
