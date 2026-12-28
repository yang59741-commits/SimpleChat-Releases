package com.simplechat.app.ui.chat

import com.simplechat.app.notes.NoteProposalAction
import com.simplechat.app.notes.PendingNoteProposal
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteStatus

internal enum class ProposalTargetIssue {
    NONE,
    LOCKED,
    DELETED_OR_MISSING,
    STALE_MODIFIED,
}

internal data class StickyProposalValidation(
    val proposal: PendingNoteProposal,
    val targetNote: StickyNote?,
    val issue: ProposalTargetIssue,
) {
    val isBlocked: Boolean
        get() = issue == ProposalTargetIssue.LOCKED || issue == ProposalTargetIssue.DELETED_OR_MISSING

    val isStale: Boolean
        get() = issue == ProposalTargetIssue.STALE_MODIFIED

    val hasConflict: Boolean
        get() = issue != ProposalTargetIssue.NONE
}

/**
 * 针对当前实时便签列表校验一条待确认提案：
 * - `ADD` 提案始终无目标冲突；
 * - `EDIT` 提案若目标不存在或已移入回收站（`DELETED`）→ `DELETED_OR_MISSING`（禁用勾选）；
 * - 若目标已被用户锁定（`locked == true`）→ `LOCKED`（禁用勾选，拦截模型改动）；
 * - 若 `expectedTargetUpdatedAt != null && target.updatedAt != expectedTargetUpdatedAt` → `STALE_MODIFIED`（提示原便签已变更）。
 */
internal fun validateNoteProposal(
    proposal: PendingNoteProposal,
    notes: List<StickyNote>,
): StickyProposalValidation {
    if (proposal.action == NoteProposalAction.ADD) {
        return StickyProposalValidation(proposal, targetNote = null, issue = ProposalTargetIssue.NONE)
    }
    val target = proposal.targetNoteId?.let { id -> notes.firstOrNull { it.id == id } }
    if (target == null || target.status == StickyNoteStatus.DELETED) {
        return StickyProposalValidation(proposal, targetNote = target, issue = ProposalTargetIssue.DELETED_OR_MISSING)
    }
    if (target.locked) {
        return StickyProposalValidation(proposal, targetNote = target, issue = ProposalTargetIssue.LOCKED)
    }
    if (proposal.expectedTargetUpdatedAt != null && target.updatedAt != proposal.expectedTargetUpdatedAt) {
        return StickyProposalValidation(proposal, targetNote = target, issue = ProposalTargetIssue.STALE_MODIFIED)
    }
    return StickyProposalValidation(proposal, targetNote = target, issue = ProposalTargetIssue.NONE)
}

internal fun filterConfirmableProposals(
    proposals: List<PendingNoteProposal>,
    notes: List<StickyNote>,
): List<PendingNoteProposal> = proposals.filter { !validateNoteProposal(it, notes).isBlocked }

internal data class ProposalDueOverride(
    val dueAt: Long? = null,
    val clearDueAt: Boolean = false,
)

/** 将用户在审核弹窗中编辑的正文与截止时间合并到提案，供确认写入直接透传给 `overrideDueAt` / `overrideClearDueAt`。 */
internal fun applyProposalEdits(
    proposal: PendingNoteProposal,
    editedContent: String?,
    dueOverride: ProposalDueOverride?,
): PendingNoteProposal {
    val content = (editedContent ?: proposal.proposedContent).trim()
    val nextDueAt = if (dueOverride != null) dueOverride.dueAt else proposal.proposedDueAt
    val nextClearDueAt = if (dueOverride != null) dueOverride.clearDueAt else proposal.clearDueAt
    return if (
        content == proposal.proposedContent &&
        nextDueAt == proposal.proposedDueAt &&
        nextClearDueAt == proposal.clearDueAt
    ) {
        proposal
    } else {
        proposal.copy(
            proposedContent = content,
            proposedDueAt = nextDueAt,
            clearDueAt = nextClearDueAt,
        )
    }
}

/** 计算提案在当前编辑状态下的生效截止时间（用于弹窗展示与自定义日期时间选择器初值）。 */
internal fun effectiveProposalDueAt(
    proposal: PendingNoteProposal,
    targetNote: StickyNote?,
    dueOverride: ProposalDueOverride?,
): Long? = when {
    dueOverride != null -> if (dueOverride.clearDueAt) null else dueOverride.dueAt
    proposal.clearDueAt -> null
    proposal.proposedDueAt != null -> proposal.proposedDueAt
    proposal.action == NoteProposalAction.EDIT -> targetNote?.dueAt
    else -> null
}
