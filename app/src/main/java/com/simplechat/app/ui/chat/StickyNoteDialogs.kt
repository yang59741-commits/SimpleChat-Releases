package com.simplechat.app.ui.chat

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.notes.NoteProposalAction
import com.simplechat.app.notes.PendingNoteProposal
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteStatus
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.settings.FieldBox
import com.simplechat.app.ui.theme.LocalChatColors
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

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
