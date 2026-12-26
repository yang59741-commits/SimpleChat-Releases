package com.simplechat.app.ui.chat

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.notes.NoteDeleteUndoBatch
import com.simplechat.app.notes.NoteProposalAction
import com.simplechat.app.notes.PendingNoteProposal
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteStatus
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.settings.FieldBox
import com.simplechat.app.ui.theme.LocalChatColors
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.delay

internal const val STICKY_DELETE_UNDO_DURATION_MS = 8_000L

private val ProposalBadgeShape = SketchShape(8.dp to 8.dp, 10.dp to 10.dp, 8.dp to 8.dp, 9.dp to 9.dp)
private val ProposalBarShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 15.dp to 15.dp)
private val UndoToastShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 17.dp to 17.dp)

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

internal fun undoRemainingMillis(
    batch: NoteDeleteUndoBatch,
    nowMillis: Long = System.currentTimeMillis(),
): Long = (batch.expiresAtMillis - nowMillis).coerceAtLeast(0L)

internal fun undoProgressFraction(
    batch: NoteDeleteUndoBatch,
    nowMillis: Long = System.currentTimeMillis(),
    totalDurationMs: Long = STICKY_DELETE_UNDO_DURATION_MS,
): Float {
    val span = (batch.expiresAtMillis - batch.createdAt).takeIf { it > 0L } ?: totalDurationMs
    if (span <= 0L) return 0f
    val remaining = undoRemainingMillis(batch, nowMillis)
    return (remaining.toFloat() / span.toFloat()).coerceIn(0f, 1f)
}

internal data class StickyUndoDisplayInfo(
    val count: Int,
    val isBatch: Boolean,
    val singleTitlePreview: String,
)

internal fun buildStickyUndoDisplayInfo(
    batch: NoteDeleteUndoBatch,
    maxTitleChars: Int = 12,
): StickyUndoDisplayInfo {
    val count = batch.deletedNotes.size
    val normalized = batch.deletedNotes.firstOrNull()?.content
        ?.trim()
        ?.replace(Regex("\\s+"), " ")
        .orEmpty()
    val preview = if (normalized.length > maxTitleChars) {
        normalized.take(maxTitleChars) + "…"
    } else {
        normalized
    }
    return StickyUndoDisplayInfo(
        count = count,
        isBatch = count > 1,
        singleTitlePreview = preview,
    )
}

private val PendingNoteProposal.changesStatus: Boolean
    get() = action == NoteProposalAction.EDIT && previousStatus != null && previousStatus != proposedStatus

private val PendingNoteProposal.changesDueDate: Boolean
    get() = clearDueAt || (proposedDueAt != null && proposedDueAt != previousDueAt)

@Composable
private fun StickyProposalChanges(item: PendingNoteProposal) {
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

/**
 * 便签建议逐条审核弹窗：
 * - 实时对照 `notes` 检测目标便签是否已被锁定 / 删除 / 更新过；
 * - 目标已锁定或已删除时自动禁用勾选并展示明确拦截提示；
 * - 确认前支持行内微调便签内容、调整/设置/清除截止时间与单条忽略。
 */
@Composable
fun StickyNoteProposalsDialog(
    proposals: List<PendingNoteProposal>,
    notes: List<StickyNote>,
    onDismiss: () -> Unit,
    onConfirm: (List<PendingNoteProposal>) -> Unit,
    onDismissOne: (String) -> Unit,
    onDismissAll: () -> Unit,
) {
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(proposals.isEmpty()) {
        if (proposals.isEmpty()) currentOnDismiss()
    }
    if (proposals.isEmpty()) return

    val context = LocalContext.current
    val colors = LocalChatColors.current
    val amber = colors.warning
    val amberText = colors.warningText

    val uncheckedIds = remember { mutableStateMapOf<String, Boolean>() }
    val editedContents = remember { mutableStateMapOf<String, String>() }
    val editedDueDates = remember { mutableStateMapOf<String, ProposalDueOverride>() }
    var editingProposalId by remember { mutableStateOf<String?>(null) }
    var dueEditingProposalId by remember { mutableStateOf<String?>(null) }

    fun openCustomProposalDuePicker(proposalId: String, currentDueAt: Long?) {
        val zone = ZoneId.systemDefault()
        val base = currentDueAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime() }
            ?: LocalDateTime.now(zone).plusDays(1).withHour(18).withMinute(0)
        DatePickerDialog(
            context,
            { _, year, month, dayOfMonth ->
                TimePickerDialog(
                    context,
                    { _, hour, minute ->
                        val picked = LocalDateTime.of(year, month + 1, dayOfMonth, hour, minute)
                            .atZone(zone)
                            .toInstant()
                            .toEpochMilli()
                        editedDueDates[proposalId] = ProposalDueOverride(dueAt = picked, clearDueAt = false)
                    },
                    base.hour,
                    base.minute,
                    true,
                ).show()
            },
            base.year,
            base.monthValue - 1,
            base.dayOfMonth,
        ).show()
    }

    val validations = remember(proposals, notes) {
        proposals.map { validateNoteProposal(it, notes) }
    }

    val selectedProposals = validations.mapNotNull { validation ->
        val proposal = validation.proposal
        if (validation.isBlocked || uncheckedIds[proposal.id] == true) return@mapNotNull null
        val updated = applyProposalEdits(
            proposal = proposal,
            editedContent = editedContents[proposal.id],
            dueOverride = editedDueDates[proposal.id],
        )
        if (updated.proposedContent.isEmpty()) return@mapNotNull null
        updated
    }

    JournalDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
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
            Text(
                text = stringResource(R.string.sticky_proposal_dialog_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
        }

        Spacer(Modifier.size(6.dp))
        Text(
            text = stringResource(R.string.sticky_proposal_dialog_hint),
            style = MaterialTheme.typography.bodySmall,
            color = colors.processText,
        )
        Spacer(Modifier.size(10.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = 380.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            validations.forEach { validation ->
                val item = validation.proposal
                val blocked = validation.isBlocked
                val isChecked = !blocked && uncheckedIds[item.id] != true
                val isEdit = item.action == NoteProposalAction.EDIT
                val badgeText = stringResource(
                    if (isEdit) R.string.sticky_proposal_badge_edit else R.string.sticky_proposal_badge_add,
                )
                val badgeColor = if (isEdit) amberText else MaterialTheme.colorScheme.primary
                val currentContent = editedContents[item.id] ?: item.proposedContent
                val dueOverride = editedDueDates[item.id]
                val effectiveItem = applyProposalEdits(item, editedContents[item.id], dueOverride)
                val effectiveDueAt = effectiveProposalDueAt(item, validation.targetNote, dueOverride)
                val isEditingRow = editingProposalId == item.id && !blocked
                val showDueControls = !blocked && (isEditingRow || dueEditingProposalId == item.id)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(SoftShape)
                        .background(colors.fieldBackground, SoftShape)
                        .then(
                            if (!blocked) {
                                Modifier.clickable {
                                    if (isChecked) uncheckedIds[item.id] = true else uncheckedIds.remove(item.id)
                                }
                            } else {
                                Modifier
                            },
                        )
                        .padding(horizontal = 10.dp, vertical = 9.dp)
                        .alpha(if (blocked) 0.72f else 1f),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = if (isChecked) AppIcons.CircleCheck else AppIcons.Circle,
                        contentDescription = null,
                        tint = when {
                            blocked -> colors.placeholder.copy(alpha = 0.55f)
                            isChecked -> MaterialTheme.colorScheme.primary
                            else -> colors.placeholder
                        },
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(18.dp),
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = badgeColor,
                                modifier = Modifier
                                    .background(badgeColor.copy(alpha = 0.14f), ProposalBadgeShape)
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                            if (validation.issue == ProposalTargetIssue.LOCKED) {
                                Row(
                                    modifier = Modifier
                                        .background(colors.danger.copy(alpha = 0.12f), ProposalBadgeShape)
                                        .padding(horizontal = 6.dp, vertical = 1.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Lock,
                                        contentDescription = null,
                                        tint = colors.dangerText,
                                        modifier = Modifier.size(10.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.sticky_board_locked_badge),
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                        color = colors.dangerText,
                                    )
                                }
                            }
                        }

                        if (isEditingRow) {
                            FieldBox {
                                BasicTextField(
                                    value = currentContent,
                                    onValueChange = { next ->
                                        editedContents[item.id] = next.take(STICKY_NOTE_MAX_CONTENT_LENGTH)
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 56.dp, max = 140.dp),
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        color = MaterialTheme.colorScheme.onSurface,
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                )
                            }
                            Text(
                                text = stringResource(
                                    R.string.sticky_editor_char_count,
                                    currentContent.length,
                                    STICKY_NOTE_MAX_CONTENT_LENGTH,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.processText,
                                textAlign = TextAlign.End,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            Text(
                                text = currentContent,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }

                        if (isEdit && item.previousContent.isNotBlank() && item.previousContent != currentContent) {
                            Text(
                                text = stringResource(R.string.sticky_proposal_previous, item.previousContent),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    textDecoration = TextDecoration.LineThrough,
                                ),
                                color = colors.processText,
                            )
                        }

                        if (blocked) {
                            StickyProposalChanges(item)
                        } else {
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

                            val dueSummaryText = when {
                                effectiveDueAt != null -> stringResource(
                                    R.string.sticky_proposal_due_set,
                                    formatStickyNoteDue(effectiveDueAt),
                                )
                                effectiveItem.clearDueAt -> stringResource(R.string.sticky_proposal_due_clear)
                                else -> "${stringResource(R.string.sticky_editor_due_label)} · ${stringResource(R.string.sticky_editor_due_none)}"
                            }
                            val dueSummaryColor = when {
                                effectiveDueAt != null -> amberText
                                effectiveItem.clearDueAt -> colors.dangerText
                                else -> colors.processText
                            }
                            Row(
                                modifier = Modifier
                                    .clip(ProposalBadgeShape)
                                    .background(
                                        color = if (effectiveDueAt != null) amber.copy(alpha = 0.12f) else colors.card.copy(alpha = 0.65f),
                                        shape = ProposalBadgeShape,
                                    )
                                    .clickable(role = Role.Button) {
                                        dueEditingProposalId = if (dueEditingProposalId == item.id) null else item.id
                                    }
                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = if (effectiveDueAt != null) AppIcons.Bell else AppIcons.BellOff,
                                    contentDescription = null,
                                    tint = dueSummaryColor,
                                    modifier = Modifier.size(12.dp),
                                )
                                Text(
                                    text = dueSummaryText,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = if (effectiveDueAt != null) FontWeight.SemiBold else FontWeight.Normal,
                                    ),
                                    color = dueSummaryColor,
                                )
                                Icon(
                                    imageVector = if (showDueControls) AppIcons.ChevronUp else AppIcons.ChevronDown,
                                    contentDescription = null,
                                    tint = dueSummaryColor.copy(alpha = 0.8f),
                                    modifier = Modifier.size(12.dp),
                                )
                            }

                            if (showDueControls) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.padding(top = 2.dp),
                                ) {
                                    ProposalDuePresetChip(
                                        label = stringResource(R.string.sticky_editor_due_today),
                                        seed = 81,
                                        onClick = {
                                            editedDueDates[item.id] = ProposalDueOverride(
                                                dueAt = dueDatePresetMillis(0L),
                                                clearDueAt = false,
                                            )
                                        },
                                    )
                                    ProposalDuePresetChip(
                                        label = stringResource(R.string.sticky_editor_due_tomorrow),
                                        seed = 82,
                                        onClick = {
                                            editedDueDates[item.id] = ProposalDueOverride(
                                                dueAt = dueDatePresetMillis(1L),
                                                clearDueAt = false,
                                            )
                                        },
                                    )
                                    ProposalDuePresetChip(
                                        label = stringResource(R.string.sticky_editor_due_3days),
                                        seed = 83,
                                        onClick = {
                                            editedDueDates[item.id] = ProposalDueOverride(
                                                dueAt = dueDatePresetMillis(3L),
                                                clearDueAt = false,
                                            )
                                        },
                                    )
                                    ProposalDuePresetChip(
                                        label = stringResource(R.string.sticky_editor_due_custom),
                                        seed = 84,
                                        onClick = { openCustomProposalDuePicker(item.id, effectiveDueAt) },
                                    )
                                    if (effectiveDueAt != null) {
                                        ProposalDuePresetChip(
                                            label = stringResource(R.string.sticky_editor_due_clear),
                                            seed = 85,
                                            destructive = true,
                                            onClick = {
                                                editedDueDates[item.id] = ProposalDueOverride(
                                                    dueAt = null,
                                                    clearDueAt = true,
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        if (item.reason.isNotBlank()) {
                            Text(
                                text = stringResource(R.string.sticky_proposal_reason, item.reason),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.placeholder,
                            )
                        }

                        when (validation.issue) {
                            ProposalTargetIssue.LOCKED -> {
                                Text(
                                    text = stringResource(R.string.sticky_proposal_conflict_locked),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                    color = colors.dangerText,
                                )
                            }
                            ProposalTargetIssue.DELETED_OR_MISSING -> {
                                Text(
                                    text = stringResource(R.string.sticky_proposal_conflict_deleted),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                    color = colors.dangerText,
                                )
                            }
                            ProposalTargetIssue.STALE_MODIFIED -> {
                                Text(
                                    text = stringResource(R.string.sticky_proposal_conflict_stale),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                    color = amberText,
                                )
                            }
                            ProposalTargetIssue.NONE -> Unit
                        }
                    }

                    if (!blocked) {
                        IconCircleButton(
                            icon = AppIcons.Edit,
                            contentDescription = stringResource(R.string.sticky_proposal_edit_btn),
                            onClick = {
                                editingProposalId = if (editingProposalId == item.id) null else item.id
                            },
                            size = 28.dp,
                            iconSize = 14.dp,
                        )
                    }
                    IconCircleButton(
                        icon = AppIcons.Close,
                        contentDescription = stringResource(R.string.sticky_proposal_bar_ignore),
                        onClick = {
                            editedContents.remove(item.id)
                            editedDueDates.remove(item.id)
                            uncheckedIds.remove(item.id)
                            if (editingProposalId == item.id) editingProposalId = null
                            if (dueEditingProposalId == item.id) dueEditingProposalId = null
                            onDismissOne(item.id)
                        },
                        size = 26.dp,
                        iconSize = 13.dp,
                        background = Color.Transparent,
                        tint = colors.placeholder,
                    )
                }
            }
        }

        Spacer(Modifier.size(14.dp))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            JournalDialogAction(
                text = stringResource(R.string.sticky_proposal_bar_ignore_all),
                onClick = onDismissAll,
            )
            JournalDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
            )
            JournalDialogAction(
                text = stringResource(R.string.sticky_proposal_dialog_confirm_count, selectedProposals.size),
                primary = true,
                enabled = selectedProposals.isNotEmpty(),
                onClick = { onConfirm(selectedProposals) },
            )
        }
    }
}

@Composable
private fun ProposalDuePresetChip(
    label: String,
    seed: Int,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    Box(
        modifier = Modifier
            .crayonPressable(
                shape = ProposalBadgeShape,
                background = if (destructive) colors.danger.copy(alpha = 0.1f) else colors.card,
                onClick = onClick,
                shadow = false,
                borderWidth = 1.dp,
                borderColor = if (destructive) colors.danger.copy(alpha = 0.6f) else colors.outline,
                seed = seed,
            )
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = if (destructive) colors.dangerText else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * 模型直接删除便签后的 8 秒限时撤回条：
 * - 锚定墙钟 `batch.expiresAtMillis`，重组不会重置倒计时；
 * - 支持单条删除（`撤回`）与同轮多条合并删除（`撤回全部`）；
 * - 底部带平滑 2dp 倒计时进度条，到期自动触发 `onExpire(batch.batchId)`（便签仍保留在回收站 14 天）。
 */
@Composable
fun StickyNoteDeleteUndoBar(
    batch: NoteDeleteUndoBatch,
    onUndo: (String) -> Unit,
    onExpire: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnExpire by rememberUpdatedState(onExpire)
    if (batch.deletedNotes.isEmpty()) {
        LaunchedEffect(batch.batchId) { currentOnExpire(batch.batchId) }
        return
    }

    val ink = MaterialTheme.colorScheme.onSurface
    val paper = LocalChatColors.current.card
    val accent = MaterialTheme.colorScheme.inversePrimary
    val motion = rememberMotionEnabled()

    val info = remember(batch.batchId, batch.deletedNotes) {
        buildStickyUndoDisplayInfo(batch)
    }
    val progress = remember(batch.batchId, batch.expiresAtMillis) {
        Animatable(undoProgressFraction(batch))
    }

    LaunchedEffect(batch.batchId, batch.expiresAtMillis, motion) {
        val remaining = undoRemainingMillis(batch)
        if (remaining <= 0L) {
            progress.snapTo(0f)
            currentOnExpire(batch.batchId)
            return@LaunchedEffect
        }
        val initial = undoProgressFraction(batch)
        progress.snapTo(initial)
        if (motion) {
            progress.animateTo(
                targetValue = 0f,
                animationSpec = tween(
                    durationMillis = remaining.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    easing = LinearEasing,
                ),
            )
        } else {
            delay(remaining)
            progress.snapTo(0f)
        }
        currentOnExpire(batch.batchId)
    }

    val messageText = if (info.isBatch) {
        stringResource(R.string.sticky_undo_deleted_batch, info.count)
    } else {
        stringResource(R.string.sticky_undo_deleted_single, info.singleTitlePreview)
    }
    val undoLabel = stringResource(
        if (info.isBatch) R.string.sticky_undo_action_batch else R.string.sticky_undo_action_single,
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(UndoToastShape)
                .background(ink, UndoToastShape),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = messageText,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.5.sp, lineHeight = 19.sp),
                    color = paper,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 8.dp),
                )
                Row(
                    modifier = Modifier
                        .heightIn(min = 44.dp)
                        .clip(ProposalBadgeShape)
                        .clickable(role = Role.Button) { onUndo(batch.batchId) }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = AppIcons.Undo,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = undoLabel,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = accent,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                IconCircleButton(
                    icon = AppIcons.Close,
                    contentDescription = stringResource(R.string.sticky_undo_dismiss),
                    onClick = { currentOnExpire(batch.batchId) },
                    size = 28.dp,
                    iconSize = 14.dp,
                    background = Color.Transparent,
                    tint = paper.copy(alpha = 0.72f),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(paper.copy(alpha = 0.14f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                        .height(2.dp)
                        .background(accent.copy(alpha = 0.65f)),
                )
            }
        }
    }
}
