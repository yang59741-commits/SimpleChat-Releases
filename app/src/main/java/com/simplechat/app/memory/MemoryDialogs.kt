package com.simplechat.app.memory

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.settings.FieldBox
import com.simplechat.app.ui.theme.CrayonGrapeDark
import com.simplechat.app.ui.theme.CrayonGrapeLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.text.DateFormat
import java.util.Date

@Composable
internal fun MemoryBatchDialog(
    entries: List<MemoryEntry>,
    initialId: String? = null,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onDelete: (Set<String>) -> Unit,
    onCategory: (Set<String>, String) -> Unit,
) {
    var selected by remember(initialId) { mutableStateOf(listOfNotNull(initialId).toSet()) }
    val ids = selected.intersect(entries.map { it.id }.toSet())
    val canCategorize = entries.any { it.id in ids && !it.isAdventureMemory }
    var confirmDelete by remember { mutableStateOf(false) }
    var chooseCategory by remember { mutableStateOf(false) }
    JournalDialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Text(stringResource(R.string.memory_manage_selected), style = MaterialTheme.typography.titleMedium)
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 380.dp)) {
            itemsIndexed(entries, key = { _, entry -> entry.id }) { _, entry ->
                val checked = entry.id in ids
                Row(
                    modifier = Modifier.fillMaxWidth().toggleable(
                        value = checked,
                        role = Role.Checkbox,
                        enabled = !busy,
                        onValueChange = { selected = if (it) selected + entry.id else selected - entry.id },
                    ).padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(checked = checked, onCheckedChange = null, enabled = !busy)
                    Text(entry.content, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (error != null) Text(error, color = LocalChatColors.current.dangerText)
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
        ) {
            JournalDialogAction(stringResource(R.string.action_cancel), enabled = !busy, onClick = onDismiss)
            Box {
                JournalDialogAction(
                    stringResource(R.string.memory_category_label),
                    enabled = canCategorize && !busy,
                    onClick = { chooseCategory = true },
                )
                AppMenu(expanded = chooseCategory, onDismissRequest = { chooseCategory = false }) {
                    MemoryRules.CATEGORIES.forEach { category ->
                        AppMenuItem(label = categoryLabel(category)) {
                            chooseCategory = false
                            onCategory(ids, category)
                        }
                    }
                }
            }
            JournalDialogAction(
                stringResource(R.string.action_delete),
                destructive = true,
                enabled = ids.isNotEmpty() && !busy,
                onClick = { confirmDelete = true },
            )
        }
    }
    if (confirmDelete) {
        AppConfirmDialog(
            title = stringResource(R.string.memory_delete_title),
            message = stringResource(R.string.memory_delete_selected_body, ids.size),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                onDelete(ids)
            },
        )
    }
}

@Composable
internal fun MemoryConsolidationDialog(
    plan: MemoryConsolidation.Plan,
    originalCount: Int,
    busy: Boolean,
    onDismiss: () -> Unit,
    onApply: (MemoryConsolidation.Plan) -> Unit,
) {
    val colors = LocalChatColors.current
    var selected by remember(plan) { mutableStateOf(plan.changes.toSet()) }
    val subset = remember(plan, selected) { plan.select(selected) }
    JournalDialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Text(
            text = stringResource(R.string.memory_consolidate_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = stringResource(R.string.memory_consolidate_summary, subset.resultingEntries.size, originalCount),
            style = MaterialTheme.typography.bodySmall,
            color = colors.processText,
        )
        Spacer(Modifier.size(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 340.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            plan.changes.forEach { change ->
                val badge = when (change.kind) {
                    MemoryConsolidation.Kind.MERGE -> stringResource(R.string.memory_consolidate_merge)
                    MemoryConsolidation.Kind.REFINE -> stringResource(R.string.memory_consolidate_refine)
                    MemoryConsolidation.Kind.DROP -> stringResource(R.string.memory_consolidate_drop)
                }
                val accent = if (change.kind == MemoryConsolidation.Kind.DROP) colors.dangerText else MaterialTheme.colorScheme.primary
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.fieldBackground, ChipShape)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Checkbox(checked = change in selected, onCheckedChange = { checked ->
                            selected = if (checked) selected + change else selected - change
                        }, enabled = !busy)
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = accent,
                            modifier = Modifier
                                .background(accent.copy(alpha = 0.14f), ChipShape)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                        Text(
                            text = change.topic,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    change.beforeSummaries.forEach { prev ->
                        Text(
                            text = "- $prev",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.processText,
                        )
                    }
                    if (change.afterContent.isNotBlank()) {
                        Text(
                            text = "→ ${change.afterContent}",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    if (change.reason.isNotBlank()) {
                        Text(
                            text = change.reason,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
            JournalDialogAction(stringResource(R.string.action_cancel), onDismiss, enabled = !busy)
            JournalDialogAction(
                stringResource(R.string.memory_consolidate_apply),
                { onApply(subset) },
                primary = true,
                enabled = !busy && !subset.isEmpty,
            )
        }
    }
}

@Composable
internal fun EditClusterSummaryDialog(
    cluster: CompressedCluster,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (topic: String, summary: String) -> Unit,
) {
    val colors = LocalChatColors.current
    var topic by remember(cluster.id) { mutableStateOf(cluster.topic) }
    var summaryField by remember(cluster.id) {
        mutableStateOf(TextFieldValue(cluster.summary, TextRange(cluster.summary.length)))
    }
    val trimmedTopic = topic.trim()
    val trimmedSummary = summaryField.text.trim()
    val changed = trimmedTopic != cluster.topic || trimmedSummary != cluster.summary
    val canSave = !busy && trimmedTopic.isNotEmpty() && trimmedSummary.isNotEmpty() && changed

    JournalDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = 480.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = stringResource(R.string.memory_cluster_edit_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.size(12.dp))

            Text(
                text = stringResource(R.string.memory_topic_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(4.dp))
            FieldBox {
                BasicTextField(
                    value = topic,
                    onValueChange = { next -> topic = next.take(MemoryRules.MAX_TOPIC_LENGTH) },
                    enabled = !busy,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { inner ->
                        Box {
                            if (topic.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.memory_topic_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            inner()
                        }
                    },
                )
            }

            Spacer(Modifier.size(10.dp))

            Text(
                text = stringResource(R.string.memory_cluster_summary_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(4.dp))
            FieldBox {
                BasicTextField(
                    value = summaryField,
                    onValueChange = { next ->
                        summaryField = if (next.text.length <= MemoryWarehouseCompression.MAX_SUMMARY_LENGTH) {
                            next
                        } else {
                            val cut = next.text.take(MemoryWarehouseCompression.MAX_SUMMARY_LENGTH)
                            TextFieldValue(cut, TextRange(cut.length))
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp, max = 200.dp),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { inner ->
                        Box {
                            if (summaryField.text.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.memory_cluster_summary_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            inner()
                        }
                    },
                )
            }
            Spacer(Modifier.size(6.dp))
            Text(
                text = stringResource(
                    R.string.memory_char_count,
                    summaryField.text.length,
                    MemoryWarehouseCompression.MAX_SUMMARY_LENGTH,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth(),
            )
            if (error != null) {
                Spacer(Modifier.size(6.dp))
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.dangerText,
                )
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            JournalDialogAction(stringResource(R.string.action_cancel), enabled = !busy, onClick = onDismiss)
            JournalDialogAction(
                text = stringResource(R.string.action_save),
                primary = true,
                enabled = canSave,
                onClick = { onSave(trimmedTopic, trimmedSummary) },
            )
        }
    }
}

@Composable
internal fun MemoryUndoHistoryDialog(
    history: List<MemoryUndoSnapshot>,
    busy: Boolean,
    onDismiss: () -> Unit,
    onUndo: (MemoryUndoSnapshot) -> Unit,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val grape = if (dark) CrayonGrapeDark else CrayonGrapeLight
    val primary = MaterialTheme.colorScheme.primary

    JournalDialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Text(
            text = stringResource(R.string.memory_undo_history_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.size(4.dp))
        Text(
            text = stringResource(R.string.memory_undo_history_subtitle, MemoryRules.MAX_UNDO_HISTORY),
            style = MaterialTheme.typography.bodySmall,
            color = colors.processText,
        )
        Spacer(Modifier.size(12.dp))

        if (history.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.fieldBackground, ChipShape)
                    .padding(horizontal = 14.dp, vertical = 16.dp),
            ) {
                Text(
                    text = stringResource(R.string.memory_undo_history_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.processText,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                history.forEachIndexed { idx, snapshot ->
                    val (kindLabelRes, kindAccent) = when (snapshot.kind) {
                        MemoryUndoSnapshot.KIND_DELETE -> R.string.memory_undo_kind_delete to colors.dangerText
                        MemoryUndoSnapshot.KIND_ARCHIVE -> R.string.memory_undo_kind_archive to grape
                        else -> R.string.memory_undo_kind_consolidation to primary
                    }
                    val timeLabel = remember(snapshot.createdAt) {
                        if (snapshot.createdAt > 0L) {
                            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(snapshot.createdAt))
                        } else ""
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.fieldBackground, ChipShape)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    text = stringResource(kindLabelRes),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = kindAccent,
                                    modifier = Modifier
                                        .background(kindAccent.copy(alpha = 0.14f), ChipShape)
                                        .padding(horizontal = 6.dp, vertical = 1.dp),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                if (timeLabel.isNotBlank()) {
                                    Text(
                                        text = timeLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.processText,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                            Text(
                                text = stringResource(
                                    R.string.memory_undo_count_change,
                                    snapshot.activeCountBefore,
                                    snapshot.activeCountAfter,
                                ),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                            )
                            if (snapshot.kind != MemoryUndoSnapshot.KIND_ARCHIVE && snapshot.summary.isNotBlank()) {
                                Text(
                                    text = snapshot.summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.processText,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier
                                .crayonPressable(
                                    shape = ChipShape,
                                    background = primary.copy(alpha = 0.12f),
                                    onClick = { onUndo(snapshot) },
                                    enabled = !busy,
                                    shadow = false,
                                    borderWidth = 1.dp,
                                    borderColor = primary.copy(alpha = 0.45f),
                                    seed = 91 + idx,
                                )
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = AppIcons.Undo,
                                contentDescription = null,
                                tint = if (!busy) primary else colors.placeholder,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = stringResource(R.string.memory_undo_action),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                color = if (!busy) primary else colors.placeholder,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            JournalDialogAction(
                text = stringResource(R.string.action_close),
                enabled = !busy,
                onClick = onDismiss,
            )
        }
    }
}
