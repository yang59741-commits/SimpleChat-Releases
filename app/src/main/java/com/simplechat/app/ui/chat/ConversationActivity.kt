package com.simplechat.app.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class ConversationActivity { IDLE, STREAMING, FINISHED_UNSEEN, HAS_DRAFT }

/** An in-flight reply owns its text even while another conversation is on screen. */
internal class ConversationReply(
    message: UiMessage,
    val pathAtSend: List<UiMessage>,
) {
    var message by mutableStateOf(message)
    /**
     * True only while the turn is still streaming. Cleared as soon as the UI message settles
     * or the user stops the turn, so UI controls unlock before background DB finalization finishes.
     */
    var active by mutableStateOf(true)
    var job: Job? = null
    var stopped = false
    var imageToolId: String? = null
}

internal class ReplyClaim(val conversationId: String, val messageId: String) {
    var reply: ConversationReply? = null
        internal set
    val released = CompletableDeferred<Unit>()
    var savingStoppedReply = false
        internal set
}

internal class ReplyRegistry(private val writeLock: Mutex = Mutex()) {
    private val owners = mutableMapOf<String, ReplyClaim>()
    private val entries = mutableStateMapOf<String, ReplyClaim>()

    operator fun get(conversationId: String?): ConversationReply? =
        conversationId?.let { entries[it]?.reply }

    fun isStreaming(conversationId: String?): Boolean = this[conversationId]?.active == true

    fun hasActiveReplies(): Boolean = entries.values.any { it.reply?.active == true }

    fun statsPath(conversationId: String?, fallback: List<UiMessage>): List<UiMessage> =
        this[conversationId]?.takeIf { it.active }?.pathAtSend ?: fallback

    fun claim(conversationId: String, messageId: String): ReplyClaim {
        owners[messageId]?.let(::removeClaim)
        return ReplyClaim(conversationId, messageId).also { owners[messageId] = it }
    }

    fun begin(claim: ReplyClaim, reply: ConversationReply) {
        check(owns(claim))
        claim.reply = reply
        entries[claim.conversationId] = claim
    }

    suspend fun awaitFinalization(messageId: String) { owners[messageId]?.released?.await() }

    fun owns(claim: ReplyClaim): Boolean = owners[claim.messageId] === claim && !claim.savingStoppedReply

    suspend fun writeIfOwned(claim: ReplyClaim, write: suspend () -> Unit): Boolean = writeLock.withLock {
        if (!owns(claim)) return@withLock false
        write()
        true
    }

    /** Includes settled replies awaiting persistence even after another message starts in this chat. */
    fun pendingReplies(conversationId: String): Map<String, ConversationReply> = buildMap {
        for (claim in owners.values) {
            if (claim.conversationId == conversationId) claim.reply?.let { put(claim.messageId, it) }
        }
    }

    fun updateMessage(
        claim: ReplyClaim,
        currentConversationId: String?,
        messages: MutableList<UiMessage>,
        transform: (UiMessage) -> UiMessage,
    ): UiMessage {
        val reply = checkNotNull(claim.reply)
        if (!owns(claim)) return reply.message
        val index = if (currentConversationId == claim.conversationId) {
            messages.indexOfLast { it.id == claim.messageId }
        } else -1
        val previous = messages.getOrNull(index) ?: reply.message
        val updated = transform(previous)
        reply.message = updated
        if (index >= 0 && previous !== updated) messages[index] = updated
        return updated
    }

    fun settle(
        claim: ReplyClaim,
        currentConversationId: String?,
        messages: MutableList<UiMessage>,
        transform: (UiMessage) -> UiMessage,
    ): UiMessage {
        val settled = updateMessage(claim, currentConversationId, messages, transform)
        checkNotNull(claim.reply).active = false
        return settled
    }

    fun release(claim: ReplyClaim) {
        // The stop writer keeps the snapshot available to navigation until its database write returns.
        if (!claim.savingStoppedReply) removeClaim(claim)
    }

    private fun removeClaim(claim: ReplyClaim) {
        claim.reply?.active = false
        if (owners[claim.messageId] === claim) owners.remove(claim.messageId)
        if (entries[claim.conversationId] === claim) entries.remove(claim.conversationId)
        claim.released.complete(Unit)
    }

    fun stop(
        conversationId: String,
        currentConversationId: String?,
        messages: MutableList<UiMessage>,
        scope: CoroutineScope,
        graceMs: Long = STOP_FINALIZE_GRACE_MS,
        onStopImage: (String) -> Unit = {},
        onHungFinalize: suspend (UiMessage) -> Unit = {},
    ): Boolean {
        val claim = entries[conversationId] ?: return false
        val reply = checkNotNull(claim.reply)
        if (reply.stopped) return true
        if (!reply.active) return false

        reply.stopped = true
        settle(claim, currentConversationId, messages) {
            it.copy(status = MessageStatus.STOPPED, historyLookupStatus = null, memoryToolStatus = null, mcpToolStatus = null)
        }
        reply.imageToolId?.let(onStopImage)
        val job = reply.job
        job?.cancel()
        if (graceMs < 0L && job != null && !job.isCompleted) return true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                if (job != null && !job.isCompleted) withTimeoutOrNull(graceMs) { job.join() }
                writeIfOwned(claim) {
                    // Cancellation can publish the final buffered text during the grace period.
                    val stopped = reply.message.copy(status = MessageStatus.STOPPED, historyLookupStatus = null, memoryToolStatus = null, mcpToolStatus = null)
                    updateMessage(claim, currentConversationId, messages) { stopped }
                    claim.savingStoppedReply = true
                    try {
                        onHungFinalize(stopped)
                    } finally {
                        removeClaim(claim)
                    }
                }
            }
        }
        return true
    }

    companion object {
        const val STOP_FINALIZE_GRACE_MS = 300L
    }
}

internal fun canSelectChatModel(
    isStreaming: Boolean,
    compacting: Boolean,
    submitting: Boolean,
    selectingModel: Boolean,
): Boolean = !isStreaming && !compacting && !submitting && !selectingModel


