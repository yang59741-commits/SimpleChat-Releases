package com.simplechat.app.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteStatus
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.theme.LocalChatColors

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ClipboardNumberedNoteRow(
    indexNumber: Int?,
    note: StickyNote,
    nowMillis: Long,
    ruledLineColor: Color,
    onToggleDone: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val isDone = note.status == StickyNoteStatus.DONE
    val overdue = !isDone && isStickyNoteOverdue(note.dueAt, nowMillis)
    val toggleDesc = stringResource(
        if (isDone) R.string.sticky_board_a11y_mark_active else R.string.sticky_board_a11y_mark_done,
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(BoardBadgeShape)
            .semantics { contentDescription = "$toggleDesc: ${note.content}" }
            .combinedClickable(
                role = Role.Checkbox,
                onClick = onToggleDone,
                onLongClick = onLongClick,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 5.dp)
                .alpha(if (isDone) 0.56f else 1f),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (indexNumber != null) {
                Text(
                    text = "$indexNumber.",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 17.sp,
                    ),
                    color = colors.sayText,
                    maxLines = 1,
                    modifier = Modifier.widthIn(min = 16.dp),
                )
            } else {
                Icon(
                    imageVector = AppIcons.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(top = 2.5.dp)
                        .size(12.dp),
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = note.content,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        textDecoration = if (isDone) TextDecoration.LineThrough else TextDecoration.None,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                if (note.dueAt != null || note.locked) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (note.locked) {
                            Icon(
                                imageVector = AppIcons.Lock,
                                contentDescription = stringResource(R.string.sticky_board_locked_badge),
                                tint = colors.sayText.copy(alpha = 0.85f),
                                modifier = Modifier.size(10.dp),
                            )
                        }
                        note.dueAt?.let { dueAt ->
                            val formatted = remember(dueAt, nowMillis) {
                                formatStickyNoteDue(dueAt, nowMillis)
                            }
                            Text(
                                text = if (overdue) {
                                    stringResource(R.string.sticky_board_due_overdue, formatted)
                                } else {
                                    formatted
                                },
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = if (overdue) colors.dangerText else colors.warningText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // 手写便签横格底线
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(ruledLineColor),
        )
    }
}

@Composable
internal fun ClipboardEmptyPadContent(
    isUpcomingFilter: Boolean,
    ruledLineColor: Color,
    onAddNote: () -> Unit,
) {
    val colors = LocalChatColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(
                if (isUpcomingFilter) R.string.sticky_board_empty_upcoming else R.string.sticky_board_empty,
            ),
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 17.sp),
            color = colors.processText,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(ruledLineColor),
        )
        Row(
            modifier = Modifier
                .crayonPressable(
                    shape = SketchShapes.Small,
                    background = colors.capsuleSelected,
                    onClick = onAddNote,
                    shadow = false,
                    borderWidth = 1.1.dp,
                    borderColor = MaterialTheme.colorScheme.primary,
                    seed = 59,
                )
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = AppIcons.Add,
                contentDescription = null,
                tint = colors.sayText,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = stringResource(R.string.sticky_board_new),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.sayText,
            )
        }
    }
}

@Composable
internal fun StickyNotePushpinDot(
    pinColor: Color,
    shadowColor: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(10.dp)) {
        val radius = 3.dp.toPx()
        val center = Offset(size.width / 2f, radius + 0.5.dp.toPx())
        val shadowOffset = Offset(1.2.dp.toPx(), 1.5.dp.toPx())
        drawCircle(
            color = shadowColor.copy(alpha = 0.45f),
            radius = radius,
            center = center + shadowOffset,
        )
        drawCircle(
            color = pinColor,
            radius = radius,
            center = center,
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.5f),
            radius = radius * 0.34f,
            center = Offset(center.x - radius * 0.28f, center.y - radius * 0.28f),
        )
    }
}
