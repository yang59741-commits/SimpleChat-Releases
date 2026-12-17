package com.simplechat.app.ui.chat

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.memory.MemoryReminderTime
import com.simplechat.app.memory.VoiceMemoryExtractor
import com.simplechat.app.net.MemoryMutation
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.theme.CrayonGrapeDark
import com.simplechat.app.ui.theme.CrayonGrapeLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme

@Composable
private fun memoryCategoryDisplayLabel(category: String): String = when (category) {
    "preference" -> stringResource(R.string.memory_category_preference)
    "profile" -> stringResource(R.string.memory_category_profile)
    "goal" -> stringResource(R.string.memory_category_goal)
    "agreement" -> stringResource(R.string.memory_category_agreement)
    else -> ""
}

private val MemoryBadgeShape = SketchShape(8.dp to 8.dp, 10.dp to 10.dp, 8.dp to 8.dp, 9.dp to 9.dp)
private val SuggestBarShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 15.dp to 15.dp)

/** 混合确认模式下，回复结束后非阻塞浮现的轻量记忆建议条。 */
@Composable
internal fun PendingMemorySuggestionBar(
    candidates: List<VoiceMemoryExtractor.Candidate>,
    onSaveAll: () -> Unit,
    onReview: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    val memoryPurple = if (LocalIsDarkTheme.current) CrayonGrapeDark else CrayonGrapeLight
    val first = candidates.first()
    val badge = stringResource(
        if (first.existingId != null) R.string.memory_suggest_badge_update else R.string.memory_suggest_badge_new,
    )
    val preview = if (first.topic.isNotBlank()) {
        "[$badge] ${first.topic}: ${first.content}"
    } else {
        "[$badge] ${first.content}"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(SuggestBarShape)
            .background(colors.card, SuggestBarShape)
            .crayonBorder(SuggestBarShape, color = memoryPurple.copy(alpha = 0.45f), width = 1.4.dp, seed = 43)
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
                    .background(memoryPurple.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AppIcons.Brain,
                    contentDescription = null,
                    tint = memoryPurple,
                    modifier = Modifier.size(16.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = stringResource(R.string.memory_suggest_bar_title, candidates.size),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SuggestBarChip(
                text = stringResource(R.string.memory_suggest_bar_dismiss),
                highlighted = false,
                seed = 81,
                onClick = onDismiss,
            )
            if (candidates.size == 1) {
                SuggestBarChip(
                    text = stringResource(R.string.memory_suggest_bar_review),
                    highlighted = false,
                    seed = 83,
                    onClick = onReview,
                )
                SuggestBarChip(
                    text = stringResource(R.string.memory_suggest_bar_save),
                    highlighted = true,
                    seed = 85,
                    onClick = onSaveAll,
                )
            } else {
                SuggestBarChip(
                    text = stringResource(R.string.memory_suggest_bar_save_all),
                    highlighted = false,
                    seed = 83,
                    onClick = onSaveAll,
                )
                SuggestBarChip(
                    text = stringResource(R.string.memory_suggest_bar_review),
                    highlighted = true,
                    seed = 85,
                    onClick = onReview,
                )
            }
        }
    }
}

@Composable
private fun SuggestBarChip(
    text: String,
    highlighted: Boolean,
    seed: Int,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val bg = if (highlighted) scheme.primary else colors.fieldBackground
    val border = if (highlighted) scheme.primary else colors.outline.copy(alpha = 0.6f)
    val ink = if (highlighted) scheme.onPrimary else scheme.onSurface
    Box(
        modifier = Modifier
            .crayonPressable(
                shape = MemoryBadgeShape,
                background = bg,
                onClick = onClick,
                shadow = false,
                borderWidth = 1.1.dp,
                borderColor = border,
                seed = seed,
            )
            .padding(horizontal = 10.dp, vertical = 4.dp),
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

/** 记忆变动详情弹窗：展示实时可撤销状态、分类、话题变更、新旧对比、提醒时间与原话依据。 */
@Composable
internal fun MemoryMutationDetailDialog(
    mutation: MemoryMutation,
    liveState: MemoryMutationLiveState,
    notificationsEnabled: Boolean,
    onUndo: () -> Unit,
    onOpenMemory: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    val memoryPurple = if (LocalIsDarkTheme.current) CrayonGrapeDark else CrayonGrapeLight
    val liveCanUndo = liveState == MemoryMutationLiveState.ACTIVE
    val title = when (mutation.action) {
        "updated" -> stringResource(R.string.memory_mutation_title_updated)
        "deleted" -> stringResource(R.string.memory_mutation_title_deleted)
        "restored" -> stringResource(R.string.memory_mutation_title_restored)
        else -> stringResource(R.string.memory_mutation_title_saved)
    }
    val accent = when {
        !liveCanUndo -> colors.processText
        mutation.action == "deleted" -> colors.dangerText
        else -> memoryPurple
    }
    val statusNote = when (liveState) {
        MemoryMutationLiveState.ACTIVE ->
            if (mutation.action == "restored") stringResource(R.string.memory_mutation_restored_source) else null
        MemoryMutationLiveState.UNDONE -> stringResource(R.string.memory_mutation_status_undone)
        MemoryMutationLiveState.SUPERSEDED -> stringResource(R.string.memory_mutation_status_superseded)
    }
    val catLabel = memoryCategoryDisplayLabel(mutation.category)
    val topicChangeLine = if (
        mutation.action == "updated" &&
        mutation.previousTopic.isNotBlank() &&
        mutation.topic.isNotBlank() &&
        mutation.previousTopic != mutation.topic
    ) {
        stringResource(R.string.memory_mutation_topic_change, mutation.previousTopic, mutation.topic)
    } else null
    val reminderLine = when {
        mutation.previousRemindAt == null && mutation.remindAt != null ->
            stringResource(R.string.memory_mutation_remind_set, MemoryReminderTime.formatDateTime(mutation.remindAt))
        mutation.previousRemindAt != null && mutation.remindAt != null && mutation.previousRemindAt != mutation.remindAt ->
            stringResource(
                R.string.memory_mutation_remind_change,
                MemoryReminderTime.formatDateTime(mutation.previousRemindAt),
                MemoryReminderTime.formatDateTime(mutation.remindAt),
            )
        mutation.previousRemindAt != null && mutation.remindAt == null ->
            stringResource(R.string.memory_mutation_remind_cleared, MemoryReminderTime.formatDateTime(mutation.previousRemindAt))
        mutation.remindAt != null ->
            stringResource(R.string.memory_mutation_remind_set, MemoryReminderTime.formatDateTime(mutation.remindAt))
        else -> null
    }

    JournalDialog(onDismissRequest = onDismiss) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(accent.copy(alpha = 0.14f), SketchShapes.Small),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AppIcons.Brain,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(19.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (statusNote != null) {
                    Text(
                        text = statusNote,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = colors.processText,
                    )
                }
            }
        }

        Spacer(Modifier.size(10.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (catLabel.isNotBlank() || topicChangeLine != null || mutation.topic.isNotBlank()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (catLabel.isNotBlank()) {
                        Text(
                            text = catLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = memoryPurple,
                            modifier = Modifier
                                .background(memoryPurple.copy(alpha = 0.13f), MemoryBadgeShape)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                    if (topicChangeLine != null) {
                        Text(
                            text = topicChangeLine,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (mutation.topic.isNotBlank()) {
                        Text(
                            text = mutation.topic,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (mutation.content.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.fieldBackground, SoftShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = mutation.content,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            if (mutation.action == "updated" && mutation.previousContent.isNotBlank() && mutation.previousContent != mutation.content) {
                Text(
                    text = stringResource(R.string.memory_mutation_previous, mutation.previousContent),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.processText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.fieldBackground.copy(alpha = 0.6f), SoftShape)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                )
            }

            if (reminderLine != null) {
                Text(
                    text = "⏰ $reminderLine",
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (mutation.remindAt != null && mutation.action != "deleted" && !notificationsEnabled) {
                Text(
                    text = stringResource(R.string.memory_mutation_remind_no_perm),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.warningText,
                )
            }

            if (mutation.evidence.isNotBlank()) {
                Text(
                    text = stringResource(R.string.memory_suggest_evidence, mutation.evidence),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.processText,
                )
            }
        }

        Spacer(Modifier.size(14.dp))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            JournalDialogAction(
                text = stringResource(R.string.action_close),
                onClick = onDismiss,
            )
            JournalDialogAction(
                text = stringResource(R.string.memory_mutation_open_library),
                onClick = onOpenMemory,
            )
            if (liveCanUndo) {
                JournalDialogAction(
                    text = stringResource(R.string.memory_mutation_undo),
                    primary = mutation.action != "saved",
                    destructive = mutation.action == "saved",
                    onClick = onUndo,
                )
            }
        }
    }
}

/** 统一的待确认记忆建议弹窗（供文本混合确认与实时语音通话共用）：可滚动、带新增/更新标签、新旧对比与原话依据。 */
@Composable
internal fun MemorySuggestionsDialog(
    title: String,
    hint: String,
    candidates: List<VoiceMemoryExtractor.Candidate>,
    onDismiss: () -> Unit,
    onSave: (List<VoiceMemoryExtractor.Candidate>) -> Unit,
    onDismissAll: (() -> Unit)? = null,
    onDismissOne: ((VoiceMemoryExtractor.Candidate) -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    val memoryPurple = if (LocalIsDarkTheme.current) CrayonGrapeDark else CrayonGrapeLight
    val unchecked = remember { mutableStateMapOf<VoiceMemoryExtractor.Candidate, Boolean>() }
    val edits = remember { mutableStateMapOf<VoiceMemoryExtractor.Candidate, VoiceMemoryExtractor.Candidate>() }
    var editingSuggestion by remember { mutableStateOf<VoiceMemoryExtractor.Candidate?>(null) }
    val selectedCandidates = candidates.filter { unchecked[it] != true }.map { edits[it] ?: it }.filter { it.content.isNotBlank() }
    val selectedCount = selectedCandidates.size
    JournalDialog(onDismissRequest = onDismiss) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = colors.processText,
        )
        Spacer(Modifier.size(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            candidates.forEach { item ->
                val isChecked = unchecked[item] != true
                val isUpdate = item.existingId != null
                val badgeText = stringResource(
                    if (isUpdate) R.string.memory_suggest_badge_update else R.string.memory_suggest_badge_new,
                )
                val badgeAccent = if (isUpdate) colors.warningText else memoryPurple
                val edited = edits[item] ?: item
                val catLabel = memoryCategoryDisplayLabel(edited.category)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(SoftShape)
                        .background(colors.fieldBackground, SoftShape)
                        .clickable {
                            if (isChecked) unchecked[item] = true else unchecked.remove(item)
                        }
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = if (isChecked) AppIcons.CircleCheck else AppIcons.Circle,
                        contentDescription = null,
                        tint = if (isChecked) MaterialTheme.colorScheme.primary else colors.placeholder,
                        modifier = Modifier.padding(top = 2.dp).size(18.dp),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
                                color = badgeAccent,
                                modifier = Modifier
                                    .background(badgeAccent.copy(alpha = 0.14f), MemoryBadgeShape)
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                            if (catLabel.isNotBlank()) {
                                Text(
                                    text = catLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), MemoryBadgeShape)
                                        .padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                            if (item.topic.isNotBlank()) {
                                Text(
                                    text = item.topic,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (editingSuggestion == item) {
                            androidx.compose.material3.OutlinedTextField(edited.content, { value ->
                                if (value.length <= com.simplechat.app.memory.MemoryRules.MAX_LENGTH)
                                    edits[item] = edited.copy(content = value)
                            }, modifier = Modifier.fillMaxWidth())
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                com.simplechat.app.memory.MemoryRules.CATEGORIES.forEach { category ->
                                    Text(memoryCategoryDisplayLabel(category), Modifier.clickable {
                                        edits[item] = edited.copy(category = category)
                                    }.padding(4.dp), color = if (edited.category == category) MaterialTheme.colorScheme.primary else colors.processText)
                                }
                            }
                        } else Text(
                            text = edited.content,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (item.previousContent.isNotBlank() && item.previousContent != item.content) {
                            Text(
                                text = stringResource(R.string.memory_mutation_previous, item.previousContent),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.processText,
                            )
                        }
                        val reminder = item.remindAt?.let {
                            stringResource(R.string.memory_mutation_remind_set, MemoryReminderTime.formatDateTime(it))
                        } ?: if (item.clearReminder) stringResource(R.string.memory_suggest_clear_reminder) else null
                        if (reminder != null) {
                            Text(reminder, style = MaterialTheme.typography.bodySmall, color = colors.processText)
                        }
                        if (item.evidence.isNotBlank()) {
                            Text(
                                text = stringResource(R.string.memory_suggest_evidence, item.evidence),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.placeholder,
                            )
                        }
                    }
                    IconCircleButton(icon = AppIcons.Edit, contentDescription = stringResource(R.string.memory_edit_suggestion),
                        onClick = { editingSuggestion = if (editingSuggestion == item) null else item }, size = 28.dp, iconSize = 14.dp)
                    if (onDismissOne != null) {
                        IconCircleButton(
                            icon = AppIcons.Close,
                            contentDescription = stringResource(R.string.memory_suggest_bar_dismiss),
                            onClick = { onDismissOne(item) },
                            size = 24.dp,
                            iconSize = 13.dp,
                            background = Color.Transparent,
                            tint = colors.placeholder,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.size(14.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (onDismissAll != null) {
                JournalDialogAction(
                    text = stringResource(R.string.memory_suggest_bar_dismiss),
                    onClick = onDismissAll,
                )
            }
            JournalDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
            )
            JournalDialogAction(
                text = stringResource(R.string.memory_voice_suggest_save, selectedCount),
                primary = true,
                enabled = selectedCount > 0,
                onClick = { onSave(selectedCandidates) },
            )
        }
    }
}
