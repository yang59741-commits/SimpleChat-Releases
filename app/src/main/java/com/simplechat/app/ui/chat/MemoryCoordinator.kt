package com.simplechat.app.ui.chat

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import com.simplechat.app.R
import com.simplechat.app.data.Res
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.data.userMessage
import com.simplechat.app.memory.DescribedFacts
import com.simplechat.app.memory.MEMORY_EXTRACTION_MAX_TOKENS
import com.simplechat.app.memory.MemoryContext
import com.simplechat.app.memory.MemoryOrigin
import com.simplechat.app.memory.MemoryRules
import com.simplechat.app.memory.MemorySelection
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.MemoryWriteMode
import com.simplechat.app.memory.PostTurnMemoryExtractor
import com.simplechat.app.memory.VoiceMemoryExtractor
import com.simplechat.app.memory.fitMemoryExtractionPrompt
import com.simplechat.app.memory.maintainWarehouse
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.MemoryMutation
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.TokenizerFamily
import com.simplechat.app.net.requestPlainText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 聊天和语音共用的记忆状态。暂停写入、删除会话和切换模式都在此处取消相应提取任务。 */
internal class MemoryCoordinator(private val chat: ChatSession) {
    private val currentConversationId get() = chat.currentConversationId
    private val memoryStore = chat.memoryStore
    private val memoryEngine = chat.memoryEngine

    /** 长期记忆状态镜像（实时跟踪 MemoryStore.flow，供 UI 胶囊、混合模式与上下文预算共用）。 */
    var liveMemoryUndoOperations by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    var liveMemoryIds by mutableStateOf<Set<String>>(emptySet())
        private set
    var currentMemoryEnabled by mutableStateOf(true)
        private set
    var currentMemoryWriteMode by mutableStateOf(MemoryWriteMode.HYBRID)
        private set
    var memoryMutationUndoneIds by mutableStateOf<Set<String>>(emptySet())
        private set
    private var pausedConversationIds by mutableStateOf<Set<String>>(emptySet())
    private val pendingPauseChanges = mutableStateMapOf<String, Boolean>()
    val pauseWriteLock = Mutex()

    fun isMemoryPaused(conversationId: String): Boolean =
        pendingPauseChanges[conversationId] ?: (conversationId in pausedConversationIds)

    var draftConversationMemoryPaused by mutableStateOf(false)
        private set

    val currentConversationMemoryPaused: Boolean
        get() = currentConversationId?.let(::isMemoryPaused) ?: draftConversationMemoryPaused

    private val describedFacts by derivedStateOf {
        chat.configuration.stored.userDescription.takeIf { it.isNotBlank() }?.let(::DescribedFacts)
    }

    // 设置可以在建议入队后修改。展示时也按当前描述筛选，不改动用户已有的记忆。
    private fun excludeDescribedFacts(candidates: List<VoiceMemoryExtractor.Candidate>): List<VoiceMemoryExtractor.Candidate> {
        if (candidates.isEmpty()) return candidates
        val facts = describedFacts ?: return candidates
        return candidates.filterNot(facts::covers)
    }

    private val chatSuggestions = mutableStateMapOf<String, List<VoiceMemoryExtractor.Candidate>>()
    val pendingMemorySuggestions by derivedStateOf { excludeDescribedFacts(chatSuggestions[currentConversationId].orEmpty()) }

    private val extractionJobs = mutableMapOf<Job, Pair<String, Boolean>>()
    private val voiceSuggestions = mutableStateMapOf<String, List<VoiceMemoryExtractor.Candidate>>()
    val voiceMemorySuggestions by derivedStateOf { excludeDescribedFacts(voiceSuggestions[currentConversationId].orEmpty()) }

    var cachedMemoryEnabled by mutableStateOf(false)
        private set
    private data class PreviewCounts(val chars: TokenEstimate.CharacterCounts, val overflowed: Boolean)
    private var previews by mutableStateOf(emptyMap<Boolean, PreviewCounts>())
    fun memoryOverflowed(immersiveRoleplay: Boolean) = previews[immersiveRoleplay]?.overflowed == true
    private var lastMemoryEntriesFingerprint: Any? = null
    // 瞬时反馈，不回放旧事件，也不在事件中携带任何记忆内容。
    private val memoryInserted = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val memoryInsertions = memoryInserted.asSharedFlow()

    val initialMemoryReady = CompletableDeferred<Unit>()
    private var recentDirectoryEnabled by mutableStateOf(true)
    /** 按会话记录最近一轮真实注入的 TurnContext 字符统计，便于按当前模型分词家族估算。 */
    private data class RecordedContext(val immersive: Boolean, val counts: TokenEstimate.CharacterCounts)
    private val lastTurnContextCounts = mutableStateMapOf<String, RecordedContext>()

    fun observe() {
        chat.scope.launch {
            memoryStore.flow.retryWhen { cause, attempt ->
                if (cause is CancellationException || cause !is Exception) return@retryWhen false
                delay(1_000L * (attempt + 1).coerceAtMost(30))
                true
            }.collect(::applyMemoryState)
        }
    }

    fun maintainWarehouse() {
        chat.scope.launch {
            chat.configuration.initialSettingsReady.await()
            memoryEngine.maintainWarehouse(chat.chatApi, chat.openCodeSessionId, snapshotFlow {
                if (chat.conversations.switching || chat.generation.submitting || chat.replies.hasActiveReplies() || chat.compaction.compacting ||
                    !currentMemoryEnabled || currentMemoryWriteMode == MemoryWriteMode.READ_ONLY ||
                    currentConversationMemoryPaused || chat.configuration.settings.mode == ConversationMode.ROLEPLAY
                ) null else currentConversationId.orEmpty() to chat.configuration.stored
            })
        }
    }

    fun forgetConversation(id: String) {
        chatSuggestions.remove(id)
        voiceSuggestions.remove(id)
        extractionJobs.filterValues { it.first == id }.keys.toList().forEach { it.cancel() }
        lastTurnContextCounts.remove(id)
    }

    fun setRecentDirectory(enabled: Boolean) {
        if (recentDirectoryEnabled != enabled) {
            recentDirectoryEnabled = enabled
            lastTurnContextCounts.clear()
        }
    }

    fun recordTurnContext(conversationId: String, turnContext: TurnContext?, immersiveRoleplay: Boolean) {
        // 后台请求可能在用户切换会话或开启沉浸后才完成。按原会话校验，避免旧结果覆盖新模式。
        if (immersiveRoleplay != (chat.branchLabelStore?.isImmersiveRoleplay(conversationId) == true)) return
        if (turnContext != null) {
            lastTurnContextCounts[conversationId] = RecordedContext(immersiveRoleplay, TokenEstimate.countCharacters(turnContext.text))
        } else {
            lastTurnContextCounts.remove(conversationId)
        }
    }

    fun markPaused(conversationId: String) {
        pausedConversationIds = pausedConversationIds + conversationId
    }

    fun clearDraftPause() {
        draftConversationMemoryPaused = false
    }

    private suspend fun applyMemoryState(state: MemoryState) {
        try {
            val nextPreviews = if (!state.enabled || state.entries.isEmpty()) {
                emptyMap()
            } else {
                withContext(Dispatchers.Default) {
                    listOf(false, true).associateWith { immersive ->
                        val preview = memoryPreviewWithShortAliases(state.entries, immersive)
                        PreviewCounts(TokenEstimate.countCharacters(preview.text), preview.overflowed)
                    }
                }
            }
            val nextLiveIds = state.entries.mapTo(HashSet()) { it.id }
            val inserted = lastMemoryEntriesFingerprint != null && nextLiveIds.any { it !in liveMemoryIds }
            val nextWriteMode = state.writeMode
                .takeIf { it in MemoryWriteMode.ALL }
                ?: MemoryWriteMode.HYBRID
            val nextFingerprint = Triple(
                state.enabled,
                state.entries.size,
                state.entries.map { Triple(it.id, it.updatedAt, it.content.length) },
            )
            Snapshot.withMutableSnapshot {
                val previousPaused = pausedConversationIds
                val pauseDiff = (previousPaused - state.pausedConversationIds) +
                    (state.pausedConversationIds - previousPaused)
                liveMemoryUndoOperations = state.undoOperations
                liveMemoryIds = nextLiveIds
                currentMemoryEnabled = state.enabled
                currentMemoryWriteMode = nextWriteMode
                pausedConversationIds = state.pausedConversationIds
                chatSuggestions.clear()
                chatSuggestions.putAll(state.chatSuggestionQueue)
                voiceSuggestions.clear()
                voiceSuggestions.putAll(state.voiceSuggestionQueue)
                chatSuggestions.keys.toList().filterNot { suggestionsAllowed(it, voice = false) }.forEach(chatSuggestions::remove)
                voiceSuggestions.keys.toList().filterNot { suggestionsAllowed(it, voice = true) }.forEach(voiceSuggestions::remove)
                for ((job, queue) in extractionJobs.toMap()) {
                    if (!suggestionsAllowed(queue.first, queue.second)) job.cancel()
                }
                if (lastMemoryEntriesFingerprint != null && lastMemoryEntriesFingerprint != nextFingerprint) {
                    lastTurnContextCounts.clear()
                } else if (pauseDiff.isNotEmpty()) {
                    pauseDiff.forEach(lastTurnContextCounts::remove)
                }
                lastMemoryEntriesFingerprint = nextFingerprint
                cachedMemoryEnabled = state.enabled
                previews = nextPreviews
            }
            if (inserted) memoryInserted.tryEmit(Unit)
        } finally {
            initialMemoryReady.complete(Unit)
        }
    }

    fun toggleCurrentConversationMemoryPaused() {
        val convId = currentConversationId
        if (convId == null) {
            draftConversationMemoryPaused = !draftConversationMemoryPaused
            return
        }
        val nextPaused = !isMemoryPaused(convId)
        pendingPauseChanges[convId] = nextPaused
        lastTurnContextCounts.remove(convId)
        if (nextPaused) {
            chatSuggestions.remove(convId)
            voiceSuggestions.remove(convId)
            extractionJobs.filterValues { it.first == convId }.keys.toList().forEach { it.cancel() }
        }
        chat.scope.launch {
            pauseWriteLock.withLock {
                if (pendingPauseChanges[convId] != nextPaused) return@withLock
                try {
                    memoryStore.setConversationPaused(convId, nextPaused)
                    pausedConversationIds = if (nextPaused) pausedConversationIds + convId else pausedConversationIds - convId
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    chat.banner = error.userMessage()
                } finally {
                    if (pendingPauseChanges[convId] == nextPaused) pendingPauseChanges.remove(convId)
                }
            }
        }
    }

    fun estimateMemoryAndContextRawFor(
        conversationId: String?,
        apiStyle: ApiStyle,
        family: TokenizerFamily,
        immersiveRoleplay: Boolean,
        recentDirectory: Boolean = recentDirectoryEnabled,
    ): Int {
        val recorded = conversationId?.let { lastTurnContextCounts[it] }
            ?.takeIf { it.immersive == immersiveRoleplay }?.counts
        val reminderTokens = if (apiStyle == ApiStyle.ANTHROPIC) REMINDER_ESTIMATE_TOKENS else 0
        if (recorded != null) {
            return recorded.estimate(family) + reminderTokens
        }
        val conversationPaused = if (conversationId != null) {
            isMemoryPaused(conversationId)
        } else {
            draftConversationMemoryPaused
        }
        val memoryActive = cachedMemoryEnabled && !conversationPaused
        val memTokens = if (memoryActive) previews[immersiveRoleplay]?.chars?.estimate(family) ?: 0 else 0
        val dirTokens = if (recentDirectory) RECENT_DIRECTORY_ESTIMATE_TOKENS else 0
        val clockTokens = if (memoryActive) TURN_CLOCK_ESTIMATE_TOKENS else 0
        val datePolicyTokens = if (conversationId != null || memoryActive || recentDirectory) {
            TURN_DATE_POLICY_ESTIMATE_TOKENS
        } else {
            0
        }
        return memTokens + dirTokens + clockTokens + datePolicyTokens + reminderTokens
    }

    fun undoMemoryMutation(mutation: MemoryMutation) {
        chat.scope.launch {
            val ok = memoryEngine.undoMutation(mutation)
            if (ok) {
                if (mutation.operationId.isNotBlank()) {
                    memoryMutationUndoneIds = memoryMutationUndoneIds + mutation.operationId
                }
                chat.bannerController.showTransient(Res.get(R.string.memory_mutation_undone))
            } else {
                chat.banner = Res.get(R.string.memory_op_failed)
            }
        }
    }

    // ── 混合确认模式：回合后隐式记忆建议 ─────────────────────

    private val savingSuggestionQueues = mutableSetOf<Pair<String, Boolean>>()

    private fun allowsSuggestions(mode: String, voice: Boolean): Boolean =
        mode == MemoryWriteMode.HYBRID || (voice && mode == MemoryWriteMode.AUTO)

    private fun suggestionsAllowed(conversationId: String, voice: Boolean): Boolean =
        currentMemoryEnabled && !isMemoryPaused(conversationId) && allowsSuggestions(currentMemoryWriteMode, voice)

    private suspend fun suggestionState(conversationId: String, voice: Boolean): MemoryState? {
        if (!suggestionsAllowed(conversationId, voice)) return null
        val state = try {
            memoryEngine.readAll()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        }
        return state.takeIf {
            it.enabled && conversationId !in it.pausedConversationIds && allowsSuggestions(it.writeMode, voice)
        }
    }

    private fun mergeMemorySuggestions(
        existing: List<VoiceMemoryExtractor.Candidate>,
        incoming: List<VoiceMemoryExtractor.Candidate>,
        maxCount: Int = MAX_PENDING_SUGGESTIONS,
    ): List<VoiceMemoryExtractor.Candidate> {
        if (incoming.isEmpty()) return existing
        val merged = existing.toMutableList()
        for (candidate in incoming) {
            val contentKey = MemoryRules.key(candidate.content)
            val existingIndex = merged.indexOfFirst { prev ->
                MemoryRules.key(prev.content) == contentKey ||
                    (candidate.existingId != null && prev.existingId == candidate.existingId)
            }
            if (existingIndex >= 0) {
                merged[existingIndex] = candidate
            } else {
                merged += candidate
            }
        }
        return if (merged.size > maxCount) merged.takeLast(maxCount) else merged
    }

    suspend fun publishMemorySuggestions(
        conversationId: String,
        incoming: List<VoiceMemoryExtractor.Candidate>,
        voice: Boolean,
    ) {
        if (incoming.isEmpty() || conversationId.isBlank()) return
        val conversation = chat.repository.findConversation(conversationId) ?: return
        if (conversation.mode == ConversationMode.ROLEPLAY.name || suggestionState(conversationId, voice) == null) return
        if (!suggestionsAllowed(conversationId, voice)) return
        val suggestions = excludeDescribedFacts(incoming)
        if (suggestions.isEmpty()) return
        memoryStore.updateSuggestionQueue(conversationId, voice) { mergeMemorySuggestions(it, suggestions) }
    }

    fun dismissPendingMemorySuggestion(candidate: VoiceMemoryExtractor.Candidate) {
        val convId = candidate.sourceConversationId.ifBlank { currentConversationId.orEmpty() }
        if (convId.isBlank()) return
        chat.scope.launch { memoryStore.updateSuggestionQueue(convId, false) { it - candidate } }
    }

    fun dismissAllPendingMemorySuggestions(reviewed: List<VoiceMemoryExtractor.Candidate> = pendingMemorySuggestions) {
        currentConversationId?.let { id -> chat.scope.launch { memoryStore.updateSuggestionQueue(id, false) { it - reviewed.toSet() } } }
    }

    fun savePendingMemorySuggestions(selected: List<VoiceMemoryExtractor.Candidate>) =
        saveMemorySuggestions(selected, pendingMemorySuggestions, voice = false)

    private fun saveMemorySuggestions(
        selected: List<VoiceMemoryExtractor.Candidate>,
        reviewed: List<VoiceMemoryExtractor.Candidate>,
        voice: Boolean,
    ) {
        val convId = currentConversationId ?: return
        val queue = if (voice) voiceSuggestions else chatSuggestions
        val current = queue[convId].orEmpty()
        fun sameSuggestion(original: VoiceMemoryExtractor.Candidate, edited: VoiceMemoryExtractor.Candidate) =
            original.copy(content = edited.content, category = edited.category) == edited
        val batch = selected.filter { item -> item.sourceConversationId == convId && current.any { sameSuggestion(it, item) } }
        if (batch.isEmpty() || !suggestionsAllowed(convId, voice)) return
        val key = convId to voice
        if (!savingSuggestionQueues.add(key)) return
        chat.scope.launch {
            try {
                val result = memoryEngine.saveSuggestedEntries(batch, if (voice) MemoryOrigin.VOICE else MemoryOrigin.MODEL_SUGGEST)
                val processed = reviewed.filter { original ->
                    result.processedCandidates.any { sameSuggestion(original, it) } ||
                        (voice && result.firstError == null && selected.none { sameSuggestion(original, it) })
                }.toSet()
                memoryStore.updateSuggestionQueue(convId, voice) { it - processed }
                if (currentConversationId == convId) {
                    val saved = if (result.savedCount > 0) {
                        Res.get(if (voice) R.string.memory_voice_suggest_saved else R.string.memory_suggest_saved, result.savedCount)
                    } else null
                    chat.bannerController.show(memorySuggestionBannerPayload(saved, result.firstError))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (currentConversationId == convId) chat.banner = error.userMessage()
            } finally {
                savingSuggestionQueues.remove(key)
            }
        }
    }

    private suspend fun requestMemoryExtraction(
        conversationId: String,
        voice: Boolean,
        connection: StoredSettings,
        model: ModelInfo,
        system: String,
        prompt: String,
    ): String? {
        if (!suggestionsAllowed(conversationId, voice)) return null
        val job = requireNotNull(currentCoroutineContext()[Job])
        extractionJobs[job] = conversationId to voice
        return try {
            chat.chatApi.requestPlainText(
                stored = connection, model = model, openCodeSessionId = chat.openCodeSessionId,
                systemPrompt = system, userPrompt = prompt, maxTokens = MEMORY_EXTRACTION_MAX_TOKENS, temperature = 0.1,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } finally {
            extractionJobs.remove(job)
        }
    }

    suspend fun extractPostTurnMemory(
        conversationId: String,
        userMessageId: String,
        userText: String,
        assistantText: String,
        previousUserText: String?,
        connection: StoredSettings,
        model: ModelInfo,
        immersiveRoleplay: Boolean = false,
    ) {
        val kind = connection.activeProfile?.kind
            ?: runCatching { ProviderKind.valueOf(connection.providerId) }.getOrDefault(ProviderKind.DEEPSEEK)
        if (!connection.hasKey && kind != ProviderKind.OPENCODE_GO) return
        val state = suggestionState(conversationId, voice = false) ?: return
        if (!state.autoExtractSuggestions) return
        val prompt = fitMemoryExtractionPrompt(
            state.entries, userText, model, chat.context.effectiveContextCapTokensFor(conversationId), PostTurnMemoryExtractor.SYSTEM_PROMPT,
        ) { entries ->
            PostTurnMemoryExtractor.buildPrompt(
                userText,
                assistantText,
                entries,
                previousUserText,
                immersiveRoleplay = immersiveRoleplay,
                userDescription = connection.userDescription,
            )
        } ?: return
        val raw = requestMemoryExtraction(
            conversationId, voice = false, connection, model, PostTurnMemoryExtractor.SYSTEM_PROMPT, prompt,
        ) ?: return
        val candidates = PostTurnMemoryExtractor.parseCandidates(
            raw = raw,
            existing = state.entries,
            userText = userText,
            previousUserText = previousUserText,
            conversationId = conversationId,
            sourceMessageId = userMessageId,
        )
        if (memoryStore.read().autoExtractSuggestions) publishMemorySuggestions(conversationId, candidates, voice = false)
    }

    fun dismissVoiceMemorySuggestions(reviewed: List<VoiceMemoryExtractor.Candidate> = voiceMemorySuggestions) {
        currentConversationId?.let { id -> chat.scope.launch { memoryStore.updateSuggestionQueue(id, true) { it - reviewed.toSet() } } }
    }

    fun saveVoiceMemorySuggestions(
        selected: List<VoiceMemoryExtractor.Candidate>,
        reviewed: List<VoiceMemoryExtractor.Candidate>,
    ) = saveMemorySuggestions(selected, reviewed, voice = true)

    suspend fun extractVoiceMemory(
        conversationId: String,
        transcript: List<VoiceMemoryExtractor.Turn>,
        connection: StoredSettings,
        model: ModelInfo,
    ) {
        val turns = VoiceMemoryExtractor.extractionTurns(transcript)
        if (!VoiceMemoryExtractor.hasEnoughSignal(turns)) return
        val kind = connection.activeProfile?.kind
            ?: runCatching { ProviderKind.valueOf(connection.providerId) }.getOrDefault(ProviderKind.DEEPSEEK)
        if (!connection.hasKey && kind != ProviderKind.OPENCODE_GO) return
        val state = suggestionState(conversationId, voice = true) ?: return
        val prompt = fitMemoryExtractionPrompt(
            state.entries, turns.last().text, model, chat.context.effectiveContextCapTokensFor(conversationId), VoiceMemoryExtractor.SYSTEM_PROMPT,
        ) { entries -> VoiceMemoryExtractor.buildPrompt(turns, entries, connection.userDescription) } ?: return
        val result = requestMemoryExtraction(
            conversationId, voice = true, connection, model, VoiceMemoryExtractor.SYSTEM_PROMPT, prompt,
        ) ?: return
        val candidates = VoiceMemoryExtractor.parseCandidates(
            raw = result,
            existing = state.entries,
            conversationId = conversationId,
            turns = transcript,
        )
        publishMemorySuggestions(conversationId, candidates, voice = true)
    }
}

/** 单个会话内暂存待确认记忆建议的上限。 */
private const val MAX_PENDING_SUGGESTIONS = 5

private const val RECENT_DIRECTORY_ESTIMATE_TOKENS = 150
private const val TURN_DATE_POLICY_ESTIMATE_TOKENS = 60
private const val TURN_CLOCK_ESTIMATE_TOKENS = 15
private const val REMINDER_ESTIMATE_TOKENS = 40

/** 按实际发送口径（短别名 `M1`/`M2`…）构建长期记忆预览文本，消除冷启统计中 36 字符 UUID 的虚高。 */
internal fun memoryPreviewWithShortAliases(
    entries: List<com.simplechat.app.memory.MemoryEntry>,
    immersiveRoleplay: Boolean = false,
): MemoryContext {
    var aliasIndex = 0
    return MemorySelection.contextWithSources(
        entries = entries,
        query = "",
        aliasOf = { "M${++aliasIndex}" },
        immersive = immersiveRoleplay,
    )
}
