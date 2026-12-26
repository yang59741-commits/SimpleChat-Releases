package com.simplechat.app.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Res
import com.simplechat.app.data.userMessage
import com.simplechat.app.notes.NoteBoardRevealEvent
import com.simplechat.app.notes.NoteConfirmResult
import com.simplechat.app.notes.NoteDeleteUndoBatch
import com.simplechat.app.notes.PendingNoteProposal
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteDiscussion
import com.simplechat.app.notes.StickyNoteRules
import com.simplechat.app.notes.StickyNoteState
import com.simplechat.app.notes.StickyNoteStatus
import com.simplechat.app.notes.stickyNoteDiscussion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** 便签板的展示事件、提案确认与分会话删除撤销窗口。 */
internal class ChatNoteController(private val chat: ChatSession) {
    private val currentConversationId get() = chat.currentConversationId
    private val stickyNoteStore = chat.stickyNoteStore

    private var stickyNoteState by mutableStateOf(stickyNoteStore?.flow?.value ?: StickyNoteState())

    val stickyNotes: List<StickyNote>
        get() = stickyNoteState.notes

    val pendingNoteProposals: List<PendingNoteProposal>
        get() = currentConversationId?.let { stickyNoteState.pendingProposals[it] }.orEmpty()

    private val deleteUndoBatches = mutableMapOf<String, NoteDeleteUndoBatch>()
    private val deleteUndoExpiryJobs = mutableMapOf<String, Job>()

    var noteDeleteUndoBatch by mutableStateOf<NoteDeleteUndoBatch?>(null)
        private set

    val noteBoardQuietPeriod = NoteBoardQuietPeriod()
    private var nextNoteBoardRevealId = 0L

    var noteBoardRevealEvent by mutableStateOf<NoteBoardRevealEvent?>(null)
        private set

    fun observe() {
        stickyNoteStore?.let { store ->
            chat.scope.launch {
                runCatching { store.read() }
            }
            chat.scope.launch {
                store.flow.collect { stickyNoteState = it }
            }
        }
    }

    fun forgetConversation(id: String) {
        deleteUndoBatches.remove(id)
        deleteUndoExpiryJobs.remove(id)?.cancel()
    }

    /** 同一会话可能只删了消息子树。请求前和提案入队时都核实来源仍然存在。 */
    suspend fun canProposeFor(conversationId: String, sourceIds: List<String>): Boolean {
        if (chat.memory.isMemoryPaused(conversationId)) return false
        return try {
            val conversation = chat.repository.findConversation(conversationId) ?: return false
            conversation.mode != ConversationMode.ROLEPLAY.name &&
                conversationId !in chat.memoryStore.read().pausedConversationIds &&
                chat.repository.hasAllMessages(conversationId, sourceIds)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    fun selectConversation(id: String?, changed: Boolean) {
        noteDeleteUndoBatch = activeUndoBatchFor(id)
        if (changed) noteBoardRevealEvent = null
    }

    fun revealForPlanDiscussion(conversationId: String, turnId: String, text: String) {
        val topic = stickyNoteDiscussion(text, stickyNotes) ?: return
        revealNoteBoard(conversationId, turnId, refreshOnly = topic == StickyNoteDiscussion.FOLLOW_UP)
    }

    fun revealNoteBoard(
        conversationId: String,
        turnId: String,
        filter: String? = null,
        crossed: StickyNote? = null,
        refreshOnly: Boolean = false,
    ) {
        if (currentConversationId != conversationId || chat.memory.isMemoryPaused(conversationId)) return
        if (crossed == null && chat.messages.lastOrNull()?.id != turnId) return
        val now = android.os.SystemClock.elapsedRealtime()
        val previous = noteBoardRevealEvent?.takeIf { now - it.elapsedMs < PLAN_IDLE_MS }
        val pending = previous?.crossed.orEmpty()
        noteBoardRevealEvent = NoteBoardRevealEvent(
            eventId = ++nextNoteBoardRevealId,
            turnId = turnId,
            elapsedMs = now,
            filter = if (crossed != null) "active" else filter ?: previous?.filter,
            crossed = if (crossed == null) pending else listOf(crossed) + pending.filterNot { it.id == crossed.id },
            refreshOnly = refreshOnly && previous?.refreshOnly != false,
        )
    }

    fun consumeNoteBoardReveal(eventId: Long) {
        if (noteBoardRevealEvent?.eventId == eventId) {
            noteBoardRevealEvent = null
        }
    }

    suspend fun createStickyNote(content: String, colorIndex: Int, dueAt: Long?, locked: Boolean) {
        val store = stickyNoteStore ?: throw AppTextException(R.string.err_file_read)
        store.createManual(content = content, colorIndex = colorIndex, dueAt = dueAt, locked = locked)
    }

    suspend fun updateStickyNote(id: String, content: String, colorIndex: Int, dueAt: Long?, locked: Boolean) {
        val store = stickyNoteStore ?: throw AppTextException(R.string.err_file_read)
        store.updateManual(
            id = id,
            content = content,
            colorIndex = colorIndex,
            dueAt = dueAt,
            clearDueAt = dueAt == null,
            locked = locked,
        ) ?: throw AppTextException(R.string.sticky_proposal_conflict_deleted)
    }

    fun toggleStickyNoteDone(id: String) {
        val store = stickyNoteStore ?: return
        chat.scope.launch {
            try {
                store.toggleDone(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                chat.bannerController.showTransient(error.userMessage())
            }
        }
    }

    fun toggleStickyNoteLocked(id: String) {
        val store = stickyNoteStore ?: return
        chat.scope.launch {
            try {
                store.toggleLocked(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                chat.bannerController.showTransient(error.userMessage())
            }
        }
    }

    fun softDeleteStickyNote(id: String) {
        val store = stickyNoteStore ?: return
        chat.scope.launch {
            try {
                store.softDeleteManual(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                chat.bannerController.showTransient(error.userMessage())
            }
        }
    }

    fun restoreStickyNote(id: String) {
        val store = stickyNoteStore ?: return
        chat.scope.launch {
            try {
                val restored = store.restoreFromRecycleBin(id)
                if (restored == null && stickyNoteState.notes.count(StickyNoteRules::isLive) >= StickyNoteRules.MAX_LIVE_NOTES) {
                    chat.bannerController.showTransient(Res.get(R.string.sticky_manage_full_hint, StickyNoteRules.MAX_LIVE_NOTES))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                chat.bannerController.showTransient(error.userMessage())
            }
        }
    }

    fun purgeStickyNote(id: String) {
        val store = stickyNoteStore ?: return
        chat.scope.launch {
            try {
                store.purgeFromRecycleBin(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                chat.bannerController.showTransient(error.userMessage())
            }
        }
    }

    fun emptyStickyNoteRecycleBin() {
        val store = stickyNoteStore ?: return
        chat.scope.launch {
            try {
                store.emptyRecycleBin()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                chat.bannerController.showTransient(error.userMessage())
            }
        }
    }

    fun clearDoneStickyNotes() {
        val store = stickyNoteStore ?: return
        chat.scope.launch {
            try {
                val hasLockedDone = stickyNoteState.notes.any {
                    it.status == StickyNoteStatus.DONE && it.locked
                }
                if (!hasLockedDone) {
                    store.clearDoneNotes()
                } else {
                    store.restore { state ->
                        val now = System.currentTimeMillis()
                        var cleared = 0
                        val nextNotes = state.notes.map { note ->
                            if (note.status == StickyNoteStatus.DONE && !note.locked) {
                                cleared++
                                note.copy(
                                    status = StickyNoteStatus.DELETED,
                                    wasDoneBeforeDelete = true,
                                    deletedAt = now,
                                    deletedBatchId = null,
                                    updatedAt = maxOf(now, note.updatedAt + 1L),
                                )
                            } else {
                                note
                            }
                        }
                        if (cleared == 0) state to 0 else state.copy(notes = nextNotes) to cleared
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                chat.bannerController.showTransient(error.userMessage())
            }
        }
    }

    fun confirmStickyNoteProposals(proposals: List<PendingNoteProposal>, onReminderScheduled: () -> Unit) {
        val store = stickyNoteStore ?: return
        val fallbackConvId = currentConversationId
        if (proposals.isEmpty()) return
        chat.scope.launch {
            val initial = store.flow.value
            val applied = mutableListOf<PendingNoteProposal>()
            try {
                var hadLocked = false
                var hadConflict = false
                var hadFull = false
                var hadDuplicate = false
                var hadInvalid = false
                for (proposal in proposals) {
                    val convId = proposal.conversationId.ifBlank { fallbackConvId.orEmpty() }
                    if (convId.isBlank()) continue
                    val storedProposal = store.flow.value.pendingProposals[convId]?.firstOrNull { it.id == proposal.id }
                    val overrideContent = if (storedProposal == null || proposal.proposedContent != storedProposal.proposedContent) {
                        proposal.proposedContent
                    } else {
                        null
                    }
                    when (
                        store.confirmProposal(
                            conversationId = convId,
                            proposalId = proposal.id,
                            overrideContent = overrideContent,
                            overrideDueAt = proposal.proposedDueAt,
                            overrideClearDueAt = proposal.clearDueAt,
                        )
                    ) {
                        NoteConfirmResult.APPLIED -> applied += proposal
                        NoteConfirmResult.LOCKED -> hadLocked = true
                        NoteConfirmResult.CONFLICT -> hadConflict = true
                        NoteConfirmResult.FULL -> hadFull = true
                        NoteConfirmResult.DUPLICATE -> hadDuplicate = true
                        NoteConfirmResult.INVALID -> hadInvalid = true
                    }
                }
                val notice = when {
                    hadLocked -> Res.get(R.string.sticky_proposal_conflict_locked)
                    hadConflict -> Res.get(R.string.sticky_proposal_conflict_stale)
                    hadFull -> Res.get(R.string.sticky_manage_full_hint, StickyNoteRules.MAX_LIVE_NOTES)
                    hadDuplicate -> if (runCatching { Res.bool(R.bool.ui_is_cjk) }.getOrDefault(true)) {
                        "已存在相同内容的便签"
                    } else {
                        "A sticky note with the same content already exists"
                    }
                    hadInvalid -> if (runCatching { Res.bool(R.bool.ui_is_cjk) }.getOrDefault(true)) {
                        "便签内容不符合规范，未写入"
                    } else {
                        "Sticky note content is invalid"
                    }
                    else -> null
                }
                if (notice != null) chat.bannerController.showTransient(notice)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                chat.bannerController.showTransient(error.userMessage())
            }
            if (shouldPromptForStickyReminders(initial, store.flow.value, applied)) {
                onReminderScheduled()
            }
        }
    }

    fun dismissStickyNoteProposal(proposalId: String) {
        val store = stickyNoteStore ?: return
        val convId = currentConversationId ?: return
        chat.scope.launch {
            runCatching { store.dismissProposal(convId, proposalId) }
        }
    }

    fun dismissAllStickyNoteProposals(reviewed: List<PendingNoteProposal> = pendingNoteProposals) {
        val store = stickyNoteStore ?: return
        val convId = currentConversationId ?: return
        chat.scope.launch {
            runCatching { store.dismissAllProposals(convId, reviewed.mapTo(hashSetOf()) { it.id }) }
        }
    }

    fun undoStickyNoteDeleteBatch(batchId: String) {
        val store = stickyNoteStore ?: return
        dismissStickyNoteDeleteUndo(batchId)
        chat.scope.launch {
            try {
                val restored = store.undoDeleteBatch(batchId)
                if (restored.isEmpty() && stickyNoteState.notes.count(StickyNoteRules::isLive) >= StickyNoteRules.MAX_LIVE_NOTES) {
                    chat.bannerController.showTransient(Res.get(R.string.sticky_manage_full_hint, StickyNoteRules.MAX_LIVE_NOTES))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                chat.bannerController.showTransient(error.userMessage())
            }
        }
    }

    fun dismissStickyNoteDeleteUndo(batchId: String) {
        val matchingKeys = deleteUndoBatches.entries
            .filter { it.value.batchId == batchId }
            .map { it.key }
        matchingKeys.forEach { convId ->
            deleteUndoBatches.remove(convId)
            deleteUndoExpiryJobs.remove(convId)?.cancel()
        }
        if (noteDeleteUndoBatch?.batchId == batchId) {
            noteDeleteUndoBatch = activeUndoBatchFor(currentConversationId)
        }
    }

    private fun activeUndoBatchFor(conversationId: String?): NoteDeleteUndoBatch? {
        if (conversationId == null) return null
        val batch = deleteUndoBatches[conversationId] ?: return null
        return if (batch.expiresAtMillis > System.currentTimeMillis()) {
            batch
        } else {
            deleteUndoBatches.remove(conversationId)
            deleteUndoExpiryJobs.remove(conversationId)?.cancel()
            null
        }
    }

    fun syncNoteDeleteUndoBatch() {
        noteDeleteUndoBatch = activeUndoBatchFor(currentConversationId)
    }

    fun recordStickyNoteDeleteUndo(
        conversationId: String,
        batchId: String,
        deletedNote: StickyNote,
    ) {
        val now = System.currentTimeMillis()
        val existing = deleteUndoBatches[conversationId]?.takeIf { it.batchId == batchId }
        val mergedNotes = if (existing != null) {
            existing.deletedNotes.filterNot { it.id == deletedNote.id } + deletedNote
        } else {
            listOf(deletedNote)
        }
        val nextBatch = NoteDeleteUndoBatch(
            batchId = batchId,
            conversationId = conversationId,
            deletedNotes = mergedNotes,
            createdAt = now,
            expiresAtMillis = now + NoteDeleteUndoBatch.UNDO_WINDOW_MS,
        )
        deleteUndoBatches[conversationId] = nextBatch
        deleteUndoExpiryJobs.remove(conversationId)?.cancel()
        deleteUndoExpiryJobs[conversationId] = chat.scope.launch {
            delay(NoteDeleteUndoBatch.UNDO_WINDOW_MS + 150L)
            if (deleteUndoBatches[conversationId]?.batchId == batchId &&
                deleteUndoBatches[conversationId]?.expiresAtMillis == nextBatch.expiresAtMillis
            ) {
                deleteUndoBatches.remove(conversationId)
                deleteUndoExpiryJobs.remove(conversationId)
                syncNoteDeleteUndoBatch()
            }
        }
        syncNoteDeleteUndoBatch()
    }
}
