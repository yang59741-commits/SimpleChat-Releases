package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.notes.NoteProposalAction
import com.simplechat.app.notes.PendingNoteProposal
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteStatus
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.theme.LocalChatColors

internal val ProposalBadgeShape = SketchShape(8.dp to 8.dp, 10.dp to 10.dp, 8.dp to 8.dp, 9.dp to 9.dp)
private val ProposalBarShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 15.dp to 15.dp)

internal val PendingNoteProposal.changesStatus: Boolean
    get() = action == NoteProposalAction.EDIT && previousStatus != null && previousStatus != proposedStatus

private val PendingNoteProposal.changesDueDate: Boolean
    get() = clearDueAt || (proposedDueAt != null && proposedDueAt != previousDueAt)

@Composable
internal fun StickyProposalChanges(item: PendingNoteProposal) {
    val colors = LocalChatColors.current
    if (item.changesStatus) {
        val fromLabel = stringResource(
            if (item.previousStatus == StickyNoteStatus.DONE) R.string.sticky_proposal_status_done
            else R.string.sticky_proposal_status_active,
        )
        val toLabel = stringResource(
            if (item.proposedStatus == StickyNoteStatus.DONE) R.string.sticky_proposal_status_done
            else R.string.sticky_proposal_status_active,
        )
        Text(
            text = stringResource(R.string.sticky_proposal_status_change, fromLabel, toLabel),
            style = MaterialTheme.typography.bodySmall,
            color = colors.processText,
        )
    }

    val dueNote = when {
        item.clearDueAt -> stringResource(R.string.sticky_proposal_due_clear)
        item.proposedDueAt != null -> stringResource(
            R.string.sticky_proposal_due_set,
            formatStickyNoteDue(item.proposedDueAt),
        )
        else -> null
    }
    if (dueNote != null) {
        Text(
            text = dueNote,
            style = MaterialTheme.typography.bodySmall,
            color = colors.warningText,
        )
    }
}

/**
 * 聊天输入区上方的非阻塞「便签建议确认条」：
 * - 以暖琥珀色 + `AppIcons.Pin` 区分于紫色 `AppIcons.Brain` 长期记忆建议条；
 * - 新增和编辑的确认操作仍在输入区完成，侧栏只展示已保存的便签。
 */
@Composable
fun PendingStickyNoteBar(
    proposals: List<PendingNoteProposal>,
    notes: List<StickyNote>,
    onConfirmAll: (List<PendingNoteProposal>) -> Unit,
    onReview: () -> Unit,
    onDismissAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (proposals.isEmpty()) return

    val colors = LocalChatColors.current
    val amber = colors.warning
    val amberText = colors.warningText
    val first = proposals.first()
    val firstValidation = remember(first, notes) { validateNoteProposal(first, notes) }
    val confirmable = remember(proposals, notes) { filterConfirmableProposals(proposals, notes) }

    val isSingle = proposals.size == 1
    val title = when {
        !isSingle -> stringResource(R.string.sticky_proposal_bar_batch_title, proposals.size)
        first.action == NoteProposalAction.EDIT -> stringResource(R.string.sticky_proposal_bar_edit_title)
        else -> stringResource(R.string.sticky_proposal_bar_add_title)
    }

    val badge = stringResource(
        if (first.action == NoteProposalAction.EDIT) R.string.sticky_proposal_badge_edit
        else R.string.sticky_proposal_badge_add,
    )
    val blockedHint = stringResource(R.string.sticky_proposal_bar_blocked_hint)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(ProposalBarShape)
            .background(colors.card, ProposalBarShape)
            .crayonBorder(ProposalBarShape, color = amber.copy(alpha = 0.55f), width = 1.4.dp, seed = 47)
            .clickable(onClick = onReview)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .background(amber.copy(alpha = 0.16f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AppIcons.Pin,
                    contentDescription = null,
                    tint = amberText,
                    modifier = Modifier.size(16.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isSingle && firstValidation.isBlocked) {
                    Text(
                        text = blockedHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.dangerText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else if (
                    isSingle &&
                    first.action == NoteProposalAction.EDIT &&
                    first.previousContent.isNotBlank() &&
                    first.previousContent != first.proposedContent
                ) {
                    val diffText = buildAnnotatedString {
                        withStyle(
                            SpanStyle(
                                textDecoration = TextDecoration.LineThrough,
                                color = colors.processText,
                            ),
                        ) {
                            append(first.previousContent)
                        }
                        append(" → ")
                        append(first.proposedContent)
                    }
                    Text(
                        text = diffText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        text = "[$badge] ${first.proposedContent}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (isSingle && !firstValidation.isBlocked) StickyProposalChanges(first)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isSingle) {
                StickyProposalBarChip(
                    text = stringResource(R.string.sticky_proposal_bar_ignore),
                    highlighted = false,
                    seed = 71,
                    onClick = onDismissAll,
                )
                StickyProposalBarChip(
                    text = stringResource(R.string.sticky_proposal_bar_adjust),
                    highlighted = firstValidation.isBlocked,
                    seed = 73,
                    onClick = onReview,
                )
                if (!firstValidation.isBlocked) {
                    StickyProposalBarChip(
                        text = stringResource(R.string.sticky_proposal_bar_confirm),
                        highlighted = true,
                        seed = 75,
                        onClick = { onConfirmAll(listOf(first)) },
                    )
                }
            } else {
                StickyProposalBarChip(
                    text = stringResource(R.string.sticky_proposal_bar_ignore_all),
                    highlighted = false,
                    seed = 71,
                    onClick = onDismissAll,
                )
                // 批量条仅展示首条正文，状态和期限变更需在详情中逐条核对。
                if (confirmable.isNotEmpty() && confirmable.none { it.changesStatus || it.changesDueDate }) {
                    StickyProposalBarChip(
                        text = stringResource(R.string.sticky_proposal_bar_confirm_all),
                        highlighted = false,
                        seed = 73,
                        onClick = { onConfirmAll(confirmable) },
                    )
                }
                StickyProposalBarChip(
                    text = stringResource(R.string.sticky_proposal_bar_review_all),
                    highlighted = true,
                    seed = 75,
                    onClick = onReview,
                )
            }
        }
    }
}

@Composable
private fun StickyProposalBarChip(
    text: String,
    highlighted: Boolean,
    seed: Int,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val bg = if (highlighted) scheme.primary else colors.fieldBackground
    val border = if (highlighted) scheme.primary else colors.outline.copy(alpha = 0.65f)
    val ink = if (highlighted) scheme.onPrimary else scheme.onSurface
    Box(
        modifier = Modifier
            .crayonPressable(
                shape = ProposalBadgeShape,
                background = bg,
                onClick = onClick,
                shadow = false,
                borderWidth = 1.1.dp,
                borderColor = border,
                seed = seed,
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 12.sp,
                fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = ink,
            maxLines = 1,
            softWrap = false,
        )
    }
}
