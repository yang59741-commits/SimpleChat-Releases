package com.simplechat.app.notes

import java.time.ZoneId
import java.util.UUID

/** 仅根据锁内的最新状态复核提案，冲突或失效时同时决定是否从队列中移除。 */
internal class StickyNoteConfirmation(
    private val clock: () -> Long,
    private val zone: ZoneId?,
) {
    fun apply(
        state: StickyNoteState,
        conversationId: String,
        proposalId: String,
        overrideContent: String?,
        overrideColorIndex: Int?,
        overrideDueAt: Long?,
        overrideClearDueAt: Boolean,
    ): Pair<StickyNoteState, NoteConfirmResult> {
        val convList = state.pendingProposals[conversationId].orEmpty()
        val proposal = convList.firstOrNull { it.id == proposalId }
            ?: return state to NoteConfirmResult.CONFLICT

        fun withoutProposal(base: StickyNoteState): StickyNoteState {
            val remaining = base.pendingProposals[conversationId].orEmpty().filterNot { it.id == proposalId }
            val nextMap = if (remaining.isEmpty()) {
                base.pendingProposals - conversationId
            } else {
                base.pendingProposals + (conversationId to remaining)
            }
            return base.copy(pendingProposals = nextMap)
        }

        val cleanedContent = StickyNoteRules.normalizeContent(overrideContent ?: proposal.proposedContent)
        if (cleanedContent.isEmpty() || cleanedContent.length > StickyNoteRules.MAX_CONTENT_LENGTH ||
            StickyNoteRules.containsCredential(cleanedContent)
        ) {
            val next = if (overrideContent == null) withoutProposal(state) else state
            return next to NoteConfirmResult.INVALID
        }

        val effectiveClearDueAt = overrideClearDueAt || (overrideDueAt == null && proposal.clearDueAt)
        val now = clock()

        return when (proposal.action) {
            NoteProposalAction.ADD -> {
                val live = state.notes.filter(StickyNoteRules::isLive)
                if (live.any { StickyNoteRules.contentKey(it.content) == StickyNoteRules.contentKey(cleanedContent) }) {
                    val next = if (overrideContent == null) withoutProposal(state) else state
                    return next to NoteConfirmResult.DUPLICATE
                }
                if (live.size >= StickyNoteRules.MAX_LIVE_NOTES) {
                    return state to NoteConfirmResult.FULL
                }
                val newId = UUID.randomUUID().toString()
                val resolvedColor = overrideColorIndex?.let(StickyNoteRules::normalizeColorIndex)
                    ?: StickyNoteRules.defaultColorIndex(live.size, newId)
                val resolvedStatus = proposal.proposedStatus
                    .takeUnless { it == StickyNoteStatus.DELETED } ?: StickyNoteStatus.ACTIVE
                val resolvedDueAt = if (effectiveClearDueAt) null else overrideDueAt ?: proposal.proposedDueAt
                val created = StickyNote(
                    id = newId,
                    content = cleanedContent,
                    status = resolvedStatus,
                    locked = false,
                    dueAt = resolvedDueAt,
                    colorIndex = resolvedColor,
                    tiltSeed = StickyNoteRules.defaultTiltSeed(newId),
                    createdAt = now,
                    updatedAt = now,
                    deletedAt = null,
                    deletedBatchId = null,
                    sourceConversationId = proposal.conversationId.ifBlank { conversationId },
                    sourceMessageId = proposal.messageId,
                )
                val next = withoutProposal(state).copy(notes = state.notes + created)
                next to NoteConfirmResult.APPLIED
            }

            NoteProposalAction.EDIT -> {
                val targetId = proposal.targetNoteId
                val target = targetId?.let { id -> state.notes.firstOrNull { it.id == id } }
                if (target == null || target.status == StickyNoteStatus.DELETED) {
                    return withoutProposal(state) to NoteConfirmResult.CONFLICT
                }
                // 先于 updatedAt 冲突检查：用户入队后锁定目标会同时推进 updatedAt，必须明确返回 LOCKED。
                if (target.locked) {
                    return withoutProposal(state) to NoteConfirmResult.LOCKED
                }
                if (proposal.expectedTargetUpdatedAt != null && target.updatedAt != proposal.expectedTargetUpdatedAt) {
                    return withoutProposal(state) to NoteConfirmResult.CONFLICT
                }
                val duplicate = state.notes.any {
                    it.id != target.id && StickyNoteRules.isLive(it) &&
                        StickyNoteRules.contentKey(it.content) == StickyNoteRules.contentKey(cleanedContent)
                }
                if (duplicate) {
                    val next = if (overrideContent == null) withoutProposal(state) else state
                    return next to NoteConfirmResult.DUPLICATE
                }
                val resolvedStatus = proposal.proposedStatus
                    .takeUnless { it == StickyNoteStatus.DELETED } ?: target.status
                val resolvedDueAt = if (effectiveClearDueAt) null else overrideDueAt ?: proposal.proposedDueAt ?: target.dueAt
                val resolvedColor = overrideColorIndex?.let(StickyNoteRules::normalizeColorIndex) ?: target.colorIndex
                val dueChanged = resolvedDueAt != target.dueAt
                val updatedBase = target.copy(
                    content = cleanedContent,
                    status = resolvedStatus,
                    dueAt = resolvedDueAt,
                    colorIndex = resolvedColor,
                    updatedAt = maxOf(now, target.updatedAt + 1L),
                    remindedAt = if (dueChanged) null else target.remindedAt,
                    snoozedUntil = if (dueChanged) null else target.snoozedUntil,
                )
                val updated = if (dueChanged) {
                    updatedBase.copy(
                        remindedAt = StickyNoteReminderRules.initialRemindedAtForDueChange(updatedBase, now, zone ?: ZoneId.systemDefault()),
                    )
                } else {
                    updatedBase
                }
                val next = withoutProposal(state).copy(
                    notes = state.notes.map { if (it.id == target.id) updated else it },
                )
                next to NoteConfirmResult.APPLIED
            }
        }
    }
}
