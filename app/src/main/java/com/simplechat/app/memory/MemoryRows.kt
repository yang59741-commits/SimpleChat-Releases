package com.simplechat.app.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalPin
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.theme.LocalChatColors
import java.text.DateFormat
import java.util.Date

@Composable
internal fun categoryLabel(category: String): String = when (category) {
    "preference" -> stringResource(R.string.memory_category_preference)
    "profile" -> stringResource(R.string.memory_category_profile)
    "goal" -> stringResource(R.string.memory_category_goal)
    "agreement" -> stringResource(R.string.memory_category_agreement)
    "daily" -> stringResource(R.string.memory_category_daily)
    else -> ""
}

@Composable
internal fun originLabel(origin: String): String = when (origin) {
    MemoryOrigin.ADVENTURE -> stringResource(R.string.adventure_ui_label)
    MemoryOrigin.MODEL_CHAT -> stringResource(R.string.memory_origin_model_chat)
    MemoryOrigin.MODEL_SUGGEST -> stringResource(R.string.memory_origin_model_suggest)
    MemoryOrigin.VOICE -> stringResource(R.string.memory_origin_voice)
    MemoryOrigin.MANUAL -> stringResource(R.string.memory_origin_manual)
    else -> ""
}

@Composable
private fun StaleGoalBadge(staleDays: Int) {
    val colors = LocalChatColors.current
    Text(
        text = stringResource(R.string.memory_stale_badge, staleDays),
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
        color = colors.warningText,
        modifier = Modifier
            .background(colors.warning.copy(alpha = 0.16f), ChipShape)
            .padding(horizontal = 6.dp, vertical = 1.dp),
        maxLines = 1,
        softWrap = false,
    )
}

/** 一条记忆：话题/分类标签 + 正文（最多三行）+ 更新时间/来源跳转；整行点开编辑，右侧置顶与删除。 */
@Composable
internal fun MemoryRow(
    entry: MemoryEntry,
    highlighted: Boolean = false,
    staleDays: Int? = null,
    enabled: Boolean,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onOpenSource: () -> Unit,
    onDelete: () -> Unit,
    onArchiveStaleGoal: () -> Unit = {},
    onKeepStaleGoal: () -> Unit = {},
    onArchiveToWarehouse: (() -> Unit)? = null,
    onLongPress: () -> Unit = {},
    semantic: Boolean = false,
    compact: Boolean = false,
    showCategory: Boolean = true,
    showCategoryMark: Boolean = showCategory,
    showPin: Boolean = true,
) {
    val colors = LocalChatColors.current
    var expanded by rememberSaveable(if (compact) "compact_${entry.id}" else entry.id) { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val updated = remember(entry.updatedAt) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(entry.updatedAt))
    }
    val shortDate = remember(entry.updatedAt) {
        java.text.SimpleDateFormat("MM/dd", java.util.Locale.getDefault()).format(Date(entry.updatedAt))
    }
    val catLabel = categoryLabel(entry.category)
    val showDetails = !compact || expanded || highlighted
    val markCategory = when (entry.category) {
        "goal", "agreement", "profile", "preference", "daily" -> entry.category
        else -> "daily"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (highlighted) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f))
                else Modifier,
            )
            .combinedClickable(onClick = { expanded = !expanded }, onLongClick = if (enabled) onLongPress else null)
            .padding(
                start = if (compact) 12.dp else 16.dp,
                end = if (compact) 4.dp else 6.dp,
                top = if (compact) 9.dp else 12.dp,
                bottom = if (compact) 9.dp else 12.dp,
            ),
        verticalAlignment = if (compact) Alignment.Top else Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val showMark = showCategoryMark && (catLabel.isNotBlank() || compact)
            val showCatChip = showCategory && catLabel.isNotBlank()
            val showPinMark = showPin && entry.pinned
            if (entry.topic.isNotBlank() || showMark || showCatChip || showPinMark) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (showPinMark) JournalPin(Modifier.size(if (compact) 14.dp else 17.dp))
                    if (showMark) MemoryMark(markCategory, Modifier.size(if (compact) 15.dp else 19.dp))
                    if (entry.topic.isNotBlank()) {
                        Text(
                            text = entry.topic,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (compact) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (showCatChip) {
                        Text(
                            text = catLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), ChipShape)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                }
            }
            Text(
                text = entry.content,
                style = if (compact) MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp, lineHeight = 19.sp) else MaterialTheme.typography.bodyMedium,
                color = if (compact && entry.topic.isNotBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = if (expanded || highlighted) Int.MAX_VALUE else if (compact) 2 else 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (semantic) Text(stringResource(R.string.memory_semantic_match), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            if (!showDetails && staleDays != null) StaleGoalBadge(staleDays)
            if (showDetails) FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.memory_updated_at, updated),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
                val originText = originLabel(if (entry.isAdventureMemory) MemoryOrigin.ADVENTURE else entry.origin)
                if (originText.isNotBlank()) {
                    Text(
                        text = originText,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = colors.processText,
                        modifier = Modifier
                            .background(colors.fieldBackground, ChipShape)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                entry.remindAt?.let { targetMs ->
                    val pending = MemoryReminderTime.isPendingReminder(entry)
                    val label = MemoryReminderTime.formatLabel(targetMs)
                    Text(
                        text = if (pending) {
                            stringResource(R.string.memory_remind_badge, label)
                        } else {
                            stringResource(R.string.memory_reminded_badge, label)
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = if (pending) MaterialTheme.colorScheme.primary else colors.processText,
                        modifier = Modifier
                            .background(
                                if (pending) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else colors.fieldBackground,
                                ChipShape,
                            )
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (staleDays != null) StaleGoalBadge(staleDays)
                if (entry.sourceConversationId.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .clip(ChipShape)
                            .clickable(enabled = enabled, onClick = onOpenSource)
                            .padding(horizontal = 2.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.memory_open_source),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Icon(
                            imageVector = AppIcons.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
            }
            if (showDetails && staleDays != null) {
                FlowRow(
                    modifier = Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.memory_stale_action_archive),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = colors.warningText,
                        modifier = Modifier
                            .crayonPressable(
                                shape = ChipShape,
                                background = colors.warning.copy(alpha = 0.14f),
                                onClick = onArchiveStaleGoal,
                                enabled = enabled,
                                shadow = false,
                                borderWidth = 1.dp,
                                borderColor = colors.warning.copy(alpha = 0.55f),
                                seed = 73,
                            )
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        text = stringResource(R.string.memory_stale_action_keep),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .crayonPressable(
                                shape = ChipShape,
                                background = colors.fieldBackground,
                                onClick = onKeepStaleGoal,
                                enabled = enabled,
                                shadow = false,
                                borderWidth = 1.dp,
                                borderColor = colors.crayonLine.copy(alpha = 0.45f),
                                seed = 75,
                            )
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        if (compact) {
            Text(
                text = shortDate,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.5.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                ),
                color = colors.placeholder,
                modifier = Modifier.padding(top = 6.dp),
                maxLines = 1,
                softWrap = false,
            )
        }
        if (enabled) Box {
            IconCircleButton(
                AppIcons.More,
                stringResource(R.string.memory_actions),
                { menuOpen = true },
                size = if (compact) 30.dp else 36.dp,
                iconSize = if (compact) 16.dp else 18.dp,
            )
            AppMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                AppMenuItem(label = stringResource(R.string.memory_edit_suggestion), icon = AppIcons.Edit) { menuOpen = false; onEdit() }
                AppMenuItem(
                    label = stringResource(if (entry.pinned) R.string.memory_unpin_action else R.string.memory_pin_action),
                    icon = if (entry.pinned) AppIcons.PinOff else AppIcons.Pin,
                ) { menuOpen = false; onTogglePin() }
                if (onArchiveToWarehouse != null) {
                    AppMenuItem(
                        label = stringResource(R.string.memory_move_to_warehouse),
                        icon = AppIcons.Database,
                    ) { menuOpen = false; onArchiveToWarehouse() }
                }
                AppMenuItem(label = stringResource(R.string.memory_delete_action), icon = AppIcons.Trash, destructive = true) { menuOpen = false; onDelete() }
            }
        }
    }
}
