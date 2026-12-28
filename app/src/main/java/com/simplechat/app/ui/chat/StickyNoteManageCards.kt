package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteStatus
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonFill
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.dashedBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors

internal val ManageChipShape = SketchShape(
    topLeft = 9.dp to 10.dp,
    topRight = 10.dp to 9.dp,
    bottomRight = 9.dp to 10.dp,
    bottomLeft = 10.dp to 9.dp,
)

@Composable
internal fun StickyManageLiveCard(
    note: StickyNote,
    dark: Boolean,
    nowMillis: Long,
    onToggleDone: () -> Unit,
    onEdit: () -> Unit,
    onToggleLocked: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    val colors = LocalChatColors.current
    val style = stickyNotePaperStyle(note.colorIndex, dark)
    val isDone = note.status == StickyNoteStatus.DONE
    val overdue = !isDone && isStickyNoteOverdue(note.dueAt, nowMillis)
    val cardSeed = remember(note.id) { Math.floorMod(note.id.hashCode(), 97) + 13 }

    val toggleDoneDesc = stringResource(
        if (isDone) R.string.sticky_board_a11y_mark_active else R.string.sticky_board_a11y_mark_done,
    )
    val lockActionDesc = stringResource(
        if (note.locked) R.string.sticky_manage_lock_toggle_unlock else R.string.sticky_manage_lock_toggle_lock,
    )
    val lockStateDesc = stringResource(
        if (note.locked) R.string.sticky_manage_lock_on_desc else R.string.sticky_manage_lock_off_desc,
    )
    val deleteDesc = stringResource(R.string.action_delete)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .hardShadow(SketchShapes.CardNeat, offsetX = 2.dp, offsetY = 3.dp, cacheMask = false)
            .crayonFill(style.background, SketchShapes.CardNeat)
            .crayonBorder(
                shape = SketchShapes.CardNeat,
                color = if (isDone) colors.crayonLine.copy(alpha = 0.45f) else colors.softLine,
                width = SoftLineWidth,
                seed = cardSeed,
            )
            .clip(SketchShapes.CardNeat)
            .padding(start = 4.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
    ) {
        StickyNotePushpinDot(
            pinColor = style.pinColor,
            shadowColor = colors.hardShadow,
            modifier = Modifier.align(Alignment.TopCenter),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            verticalAlignment = Alignment.Top,
        ) {
            // 完成勾选按钮（44×44dp 热区）
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .semantics { contentDescription = toggleDoneDesc }
                    .clickable(role = Role.Checkbox, onClick = onToggleDone),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isDone) AppIcons.CircleCheck else AppIcons.Circle,
                    contentDescription = null,
                    tint = if (isDone) MaterialTheme.colorScheme.primary else colors.crayonLine.copy(alpha = 0.78f),
                    modifier = Modifier.size(21.dp),
                )
            }

            // 正文与元信息（点击编辑）
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(SketchShapes.Small)
                    .clickable(onClick = onEdit)
                    .padding(horizontal = 4.dp, vertical = 9.dp)
                    .alpha(if (isDone) 0.64f else 1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = note.content,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        textDecoration = if (isDone) TextDecoration.LineThrough else TextDecoration.None,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                )

                if (note.dueAt != null || note.locked) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        note.dueAt?.let { dueAt ->
                            val formatted = remember(dueAt, nowMillis) {
                                formatStickyNoteDue(dueAt, nowMillis)
                            }
                            val dueTint = if (overdue) colors.dangerText else colors.warningText
                            val dueBg = if (overdue) colors.danger.copy(alpha = 0.14f) else colors.warning.copy(alpha = 0.14f)
                            Text(
                                text = stringResource(
                                    if (overdue) R.string.sticky_board_due_overdue else R.string.sticky_board_due_label,
                                    formatted,
                                ),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = dueTint,
                                modifier = Modifier
                                    .background(dueBg, ManageChipShape)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        if (note.locked) {
                            Text(
                                text = stringResource(R.string.sticky_board_locked_badge),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = colors.sayText,
                                modifier = Modifier
                                    .background(colors.card.copy(alpha = 0.7f), ManageChipShape)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }

            // 一键锁定开关（44×44dp 热区）
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .semantics {
                        contentDescription = lockActionDesc
                        stateDescription = lockStateDesc
                    }
                    .clickable(role = Role.Switch, onClick = onToggleLocked),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .background(
                            color = if (note.locked) colors.warning.copy(alpha = 0.22f) else Color.Transparent,
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (note.locked) AppIcons.Lock else AppIcons.Unlock,
                        contentDescription = null,
                        tint = if (note.locked) colors.warningText else colors.processText.copy(alpha = 0.72f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // 移入回收站按钮（44×44dp 热区）
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .semantics { contentDescription = deleteDesc }
                    .clickable(role = Role.Button, onClick = onRequestDelete),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AppIcons.Trash,
                    contentDescription = null,
                    tint = colors.processText.copy(alpha = 0.8f),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
internal fun StickyRecycleBinCard(
    note: StickyNote,
    dark: Boolean,
    nowMillis: Long,
    canRestore: Boolean,
    onRestore: () -> Unit,
    onPurge: () -> Unit,
) {
    val colors = LocalChatColors.current
    val style = stickyNotePaperStyle(note.colorIndex, dark)
    val daysLeft = remember(note.deletedAt, nowMillis) {
        recycleBinRemainingDays(note.deletedAt, nowMillis)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .crayonFill(style.background.copy(alpha = 0.55f), SketchShapes.CardNeat)
            .dashedBorder(
                shape = SketchShapes.CardNeat,
                color = colors.crayonLine.copy(alpha = 0.45f),
                width = 1.3.dp,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = note.content,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f),
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = if (daysLeft > 0) {
                    stringResource(R.string.sticky_manage_days_left, daysLeft)
                } else {
                    stringResource(R.string.sticky_manage_days_left_today)
                },
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = if (daysLeft <= 2) colors.dangerText else colors.processText,
                modifier = Modifier
                    .background(colors.card.copy(alpha = 0.72f), ManageChipShape)
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            )
            if (note.deletedBatchId != null) {
                Text(
                    text = stringResource(R.string.sticky_manage_deleted_by_model),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.warningText,
                    modifier = Modifier
                        .background(colors.warning.copy(alpha = 0.14f), ManageChipShape)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .crayonPressable(
                        shape = ManageChipShape,
                        background = if (canRestore) colors.card else colors.divider,
                        onClick = onRestore,
                        enabled = canRestore,
                        shadow = false,
                        borderWidth = 1.2.dp,
                        borderColor = if (canRestore) MaterialTheme.colorScheme.primary else colors.outline,
                        seed = 61,
                    )
                    .heightIn(min = 38.dp)
                    .padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Undo,
                    contentDescription = null,
                    tint = if (canRestore) colors.sayText else colors.placeholder,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = stringResource(R.string.sticky_manage_restore),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = if (canRestore) colors.sayText else colors.placeholder,
                )
            }

            Row(
                modifier = Modifier
                    .crayonPressable(
                        shape = ManageChipShape,
                        background = colors.danger.copy(alpha = 0.12f),
                        onClick = onPurge,
                        shadow = false,
                        borderWidth = 1.2.dp,
                        borderColor = colors.danger.copy(alpha = 0.75f),
                        seed = 67,
                    )
                    .heightIn(min = 38.dp)
                    .padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Trash,
                    contentDescription = null,
                    tint = colors.dangerText,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = stringResource(R.string.sticky_manage_purge),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = colors.dangerText,
                )
            }
        }
    }
}

@Composable
internal fun StickyManageEmptyCard(tab: StickyManageTab) {
    val colors = LocalChatColors.current
    val text = when (tab) {
        StickyManageTab.ACTIVE -> stringResource(R.string.sticky_manage_empty_active)
        StickyManageTab.DONE -> stringResource(R.string.sticky_manage_empty_done)
        StickyManageTab.BIN -> stringResource(R.string.sticky_manage_bin_empty)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 24.dp)
            .background(colors.card.copy(alpha = 0.8f), SketchShapes.Card)
            .crayonBorder(SketchShapes.Card, color = colors.outline, width = 1.2.dp, seed = 41)
            .padding(horizontal = 20.dp, vertical = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.processText,
            textAlign = TextAlign.Center,
        )
    }
}
