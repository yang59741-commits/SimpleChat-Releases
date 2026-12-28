package com.simplechat.app.ui.chat

import com.simplechat.app.memory.CompanionIdentity
import com.simplechat.app.memory.CompanionMoments
import com.simplechat.app.memory.CompanionRecall
import com.simplechat.app.memory.CompanionSelection
import com.simplechat.app.memory.CompanionSignals
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.MemoryWriteMode
import com.simplechat.app.memory.RecallQuery
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Actor and permissions are captured for this request, not whichever chat is on screen at finish. */
internal class CompanionTurn(private val chat: ChatSession, private val turn: ReplyTurn) {
    private val id = turn.conversationId
    private val user = turn.userTurn
    private val previous = turn.ancestors.asReversed().firstOrNull { it.role == MessageRole.USER && it.id != user?.id }
    private val lastAnswer = turn.ancestors.lastOrNull { it.role == MessageRole.ASSISTANT }
    private val active = turn.historyAuthorized && !turn.returningHome && turn.settings.mode == ConversationMode.CREATIVE &&
        !chat.memory.isMemoryPaused(id) && user != null && user.status == MessageStatus.DONE &&
        !user.isVoiceImageDescription() && user.content.isNotBlank()
    private val persona = turn.settings.globalSystemPrompt
    private val presets = chat.configuration.presets
        .filter { it.id in turn.settings.enabledPresetIds && it.content.isNotBlank() }.map { it.content }
    private val role by lazy {
        CompanionIdentity.scope(turn.stored.assistantName, persona, presets, turn.settings.systemPrompt)
    }
    private val history = chat.repository.companionHistory
    private var pending: CompanionSelection? = null
    private var used: CompanionSelection? = null
    private var canIndex = false
    var query = user?.content.orEmpty()
        private set

    private suspend fun authorized(): MemoryState? {
        if (!active || chat.memory.isMemoryPaused(id)) return null
        val state = chat.memoryStore.read()
        return state.takeIf { it.enabled && id !in it.pausedConversationIds && !chat.memory.isMemoryPaused(id) }
    }

    suspend fun prepare(): (suspend (Int) -> String)? {
        if (!active || user == null || user.content.length > 512) {
            if (chat.memory.isMemoryPaused(id) || !turn.stored.recentDirectory) history.usage.clear(id)
            return null
        }
        try {
            val state = authorized() ?: run {
                history.usage.clear(id)
                return null
            }
            if (!RecallQuery.eligible(user.content)) return null
            if (previous != null && previous.status == MessageStatus.DONE && !previous.isVoiceImageDescription() &&
                previous.attachments.isEmpty() && user.attachments.isEmpty()
            ) {
                val expanded = RecallQuery.forTurn(user.content, previous.content, user.createdAt - previous.createdAt)
                if (expanded != user.content) {
                    val rows = chat.repository.companionHistory.readableCompactionSources(id, listOf(previous.id))
                    if (rows.singleOrNull()?.content == previous.content) query = expanded
                }
            }
            if (!turn.stored.recentDirectory) {
                history.usage.clear(id)
                return null
            }
            if (user.attachments.isNotEmpty()) return null
            canIndex = state.writeMode != MemoryWriteMode.READ_ONLY && state.autoExtractSuggestions
            val consider = CompanionRecall.mayRecall(user.content, user.createdAt) || CompanionRecall.follows(user.content) ||
                (turn.immersiveRoleplay && CompanionMoments.isIdle(user.content))
            return if (consider) ::context else null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Optional local recall must not prevent sending the original request.
            return null
        }
    }

    private suspend fun context(maxTokens: Int): String {
        val current = user ?: return ""
        val state = authorized() ?: return ""
        if (!turn.mayReadHistory() || !chat.configuration.stored.recentDirectory) return ""
        val ancestors = turn.ancestors.asReversed().asSequence()
            .filter { it.role == MessageRole.ASSISTANT && it.status == MessageStatus.DONE }
            .take(96).map { it.id }.toList().asReversed()
        val now = System.currentTimeMillis()
        val prior = history.usage.snapshot(role, id, now, ancestors)
        val last = lastAnswer?.content.orEmpty().takeLast(512)
        val carry = if (prior.focus != null && CompanionRecall.follows(current.content) && lastAnswer != null &&
            lastAnswer.id == ancestors.lastOrNull() && lastAnswer.attachments.isEmpty() &&
            history.readableCompactionSources(id, listOf(lastAnswer.id)).singleOrNull()?.content == lastAnswer.content
        ) prior else prior.copy(focus = null, depth = 0)
        val safeToBrowse = previous == null || previous.attachments.isEmpty() && previous.content.length <= 200 &&
            CompanionMoments.safe(previous.content) && RecallQuery.eligible(previous.content)
        val draw = if (safeToBrowse) {
            CompanionMoments.draw(current.content, last, turn.immersiveRoleplay, carry, Random.Default)
        } else null
        if (carry.focus == null && draw == null && !CompanionRecall.mayRecall(current.content, current.createdAt)) return ""
        val rows = history.candidates(
            role, current.createdAt, id, state.pausedConversationIds, current.content, query,
            setOfNotNull(carry.focus), reminisce = draw != null,
        )
        val selected = withContext(Dispatchers.Default) {
            CompanionRecall.choose(
                rows, now, id, current.content, query, last, turn.immersiveRoleplay, maxTokens, carry, draw,
                queryAt = current.createdAt,
            )
        }
        if (!turn.mayReadHistory() || !chat.configuration.stored.recentDirectory) return ""
        val latest = authorized() ?: return ""
        if (latest.pausedConversationIds != state.pausedConversationIds) return ""
        pending = selected
        return selected.text
    }

    /** Called only if the final request retained the entire supplement. */
    fun markUsed() { used = pending }

    /** A rejected request, stopped stream or failed save cannot consume a cue. */
    suspend fun commit(settled: UiMessage) {
        if (!active || settled.id != turn.replyId || settled.status != MessageStatus.DONE || settled.content.isBlank()) return
        try {
            if (!chat.configuration.stored.recentDirectory || authorized() == null) {
                history.usage.clear(id)
                return
            }
            history.usage.commit(role, id, settled.id, System.currentTimeMillis(), used)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A failed permission read must not create a reuse hint or disrupt the saved reply.
            history.usage.clear(id)
        }
    }

    suspend fun scopeFor(settled: UiMessage): String? {
        if (!canIndex || user == null || settled.status != MessageStatus.DONE || !chat.configuration.stored.recentDirectory ||
            chat.memory.isMemoryPaused(id) || !chat.memory.currentMemoryEnabled ||
            chat.memory.currentMemoryWriteMode == MemoryWriteMode.READ_ONLY
        ) return null
        return try {
            val state = authorized() ?: return null
            if (state.writeMode == MemoryWriteMode.READ_ONLY || !state.autoExtractSuggestions) return null
            withContext(Dispatchers.Default) {
                CompanionSignals.detect(user.content, settled.content)?.let { role }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Persist the answer even when the optional local index cannot be updated.
            null
        }
    }
}
