package com.simplechat.app.memory

import android.app.DatePickerDialog
import android.app.TimePickerDialog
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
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
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.settings.FieldBox
import com.simplechat.app.ui.theme.CrayonGrapeDark
import com.simplechat.app.ui.theme.CrayonGrapeLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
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
                    enabled = ids.isNotEmpty() && !busy,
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
internal fun MemoryEditorDialog(
    original: MemoryEntry?,
    draft: String,
    entries: List<MemoryEntry>,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (content: String, topic: String, category: String, remindAt: Long?) -> Unit,
    titleOverride: String? = null,
    warehouseEntry: Boolean = false,
) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    val initialContent = original?.content ?: draft.take(MemoryRules.MAX_LENGTH)
    var field by remember { mutableStateOf(TextFieldValue(initialContent, TextRange(initialContent.length))) }
    var topic by remember { mutableStateOf(original?.topic.orEmpty()) }
    var category by remember { mutableStateOf(original?.category.orEmpty()) }
    var remindAt by remember { mutableStateOf(original?.remindAt) }
    var confirmExit by remember { mutableStateOf(false) }
    var invalidReminder by remember(remindAt) { mutableStateOf(false) }
    val focus = remember { FocusRequester() }

    val text = field.text
    val trimmed = text.trim()
    val trimmedTopic = topic.trim()
    val duplicate = trimmed.isNotEmpty() && entries.any {
        it.id != original?.id && MemoryRules.key(it.content) == MemoryRules.key(trimmed)
    }
    val changed = if (original == null) {
        trimmed.isNotEmpty() || trimmedTopic.isNotEmpty() || category.isNotEmpty() || remindAt != null
    } else {
        trimmed != original.content || trimmedTopic != original.topic || category != original.category || remindAt != original.remindAt
    }
    val canSave = !busy && trimmed.isNotEmpty() && !duplicate && changed

    fun save() {
        confirmExit = false
        if (!canSave) return
        if (!warehouseEntry && remindAt?.let { it <= System.currentTimeMillis() } == true) {
            invalidReminder = true
            return
        }
        onSave(trimmed, trimmedTopic, category, remindAt)
    }

    fun requestClose() {
        if (busy) return
        if (!changed) {
            onDismiss()
        } else {
            confirmExit = true
        }
    }

    JournalDialog(
        onDismissRequest = ::requestClose,
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        LaunchedEffect(original == null) {
            if (original == null) {
                withFrameNanos { }
                runCatching { focus.requestFocus() }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = titleOverride ?: stringResource(if (original == null) R.string.memory_add else R.string.memory_edit),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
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
                text = stringResource(R.string.memory_category_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("preference", "profile", "goal", "agreement").forEachIndexed { idx, cat ->
                    val selected = category == cat
                    Box(
                        modifier = Modifier
                            .crayonPressable(
                                shape = ChipShape,
                                background = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else colors.fieldBackground,
                                onClick = { category = if (selected) "" else cat },
                                enabled = !busy,
                                shadow = false,
                                borderWidth = if (selected) 1.4.dp else 1.dp,
                                borderColor = if (selected) MaterialTheme.colorScheme.primary else colors.crayonLine.copy(alpha = 0.4f),
                                seed = 41 + idx,
                            )
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = categoryLabel(cat),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            ),
                            color = if (selected) MaterialTheme.colorScheme.primary else colors.processText,
                        )
                    }
                }
            }

            if (!warehouseEntry && MemoryTiering.isProfile(category, trimmedTopic, trimmed)) {
                Text(
                    stringResource(R.string.memory_profile_protected),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.size(10.dp))

            FieldBox {
                BasicTextField(
                    value = field,
                    onValueChange = { next ->
                        field = if (next.text.length <= MemoryRules.MAX_LENGTH) {
                            next
                        } else {
                            val cut = next.text.take(MemoryRules.MAX_LENGTH)
                            TextFieldValue(cut, TextRange(cut.length))
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp, max = 200.dp)
                        .focusRequester(focus),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { inner ->
                        Box {
                            if (text.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.memory_field_hint),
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
                text = if (duplicate) {
                    stringResource(R.string.memory_duplicate)
                } else {
                    stringResource(R.string.memory_char_count, text.length, MemoryRules.MAX_LENGTH)
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (duplicate) colors.dangerText else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth(),
            )

            val savedEvidence = original?.evidence.orEmpty()
            if (savedEvidence.isNotBlank()) {
                Spacer(Modifier.size(8.dp))
                Text(
                    text = stringResource(R.string.memory_suggest_evidence, savedEvidence),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.processText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.fieldBackground, ChipShape)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                )
            }

            // ── 带时间感的主动轻触达（可选提醒时刻）──────────────
            if (!warehouseEntry) {
            Spacer(Modifier.size(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.memory_remind_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                remindAt?.let { ms ->
                    Text(
                        text = MemoryReminderTime.formatLabel(ms),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(Modifier.size(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                fun atNineIn(days: Long): Long {
                    val zone = ZoneId.systemDefault()
                    return LocalDate.now(zone).plusDays(days).atTime(LocalTime.of(9, 0)).atZone(zone).toInstant().toEpochMilli()
                }
                fun openCustomPicker() {
                    val zone = ZoneId.systemDefault()
                    val base = remindAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime() }
                        ?: LocalDateTime.now(zone).plusDays(1).withHour(9).withMinute(0)
                    DatePickerDialog(
                        context,
                        { _, year, month, dayOfMonth ->
                            TimePickerDialog(
                                context,
                                { _, hour, minute ->
                                    remindAt = LocalDateTime.of(year, month + 1, dayOfMonth, hour, minute)
                                        .atZone(zone).toInstant().toEpochMilli()
                                },
                                base.hour,
                                base.minute,
                                true,
                            ).show()
                        },
                        base.year,
                        base.monthValue - 1,
                        base.dayOfMonth,
                    ).apply {
                        datePicker.minDate = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
                    }.show()
                }

                listOf(
                    stringResource(R.string.memory_remind_tomorrow) to { remindAt = atNineIn(1) },
                    stringResource(R.string.memory_remind_3days) to { remindAt = atNineIn(3) },
                    stringResource(R.string.memory_remind_pick) to { openCustomPicker() },
                ).forEachIndexed { idx, (label, action) ->
                    Box(
                        modifier = Modifier
                            .crayonPressable(
                                shape = ChipShape,
                                background = colors.fieldBackground,
                                onClick = action,
                                enabled = !busy,
                                shadow = false,
                                borderWidth = 1.dp,
                                borderColor = colors.crayonLine.copy(alpha = 0.4f),
                                seed = 61 + idx,
                            )
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.processText,
                        )
                    }
                }
                if (remindAt != null) {
                    Box(
                        modifier = Modifier
                            .crayonPressable(
                                shape = ChipShape,
                                background = colors.fieldBackground,
                                onClick = { remindAt = null },
                                enabled = !busy,
                                shadow = false,
                                borderWidth = 1.dp,
                                borderColor = colors.dangerText.copy(alpha = 0.4f),
                                seed = 68,
                            )
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.action_clear),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.dangerText,
                        )
                    }
                }
            }
            }

            if (error != null) {
                Spacer(Modifier.size(6.dp))
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.dangerText,
                )
            }
        }
        if (invalidReminder) {
            Text(stringResource(R.string.memory_reminder_future_required), color = colors.dangerText)
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            JournalDialogAction(stringResource(R.string.action_cancel), enabled = !busy, onClick = ::requestClose)
            JournalDialogAction(stringResource(R.string.action_save), primary = true, enabled = canSave, onClick = ::save)
        }
    }

    if (confirmExit) {
        JournalDialog(
            onDismissRequest = { if (!busy) confirmExit = false },
            properties = DialogProperties(decorFitsSystemWindows = false),
        ) {
            Text(
                text = stringResource(
                    when {
                        !canSave -> R.string.memory_cannot_save_title
                        original == null -> R.string.memory_save_new_title
                        else -> R.string.memory_save_edit_title
                    },
                ),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (!canSave) {
                Text(
                    text = stringResource(if (duplicate) R.string.memory_duplicate else R.string.memory_content_empty_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                JournalDialogAction(
                    text = stringResource(R.string.memory_discard),
                    enabled = !busy,
                    onClick = {
                        confirmExit = false
                        onDismiss()
                    },
                )
                if (canSave) {
                    JournalDialogAction(
                        text = stringResource(R.string.action_save),
                        primary = true,
                        enabled = !busy,
                        onClick = ::save,
                    )
                } else {
                    JournalDialogAction(
                        text = stringResource(R.string.memory_continue_edit),
                        primary = true,
                        enabled = !busy,
                        onClick = { confirmExit = false },
                    )
                }
            }
        }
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
            Spacer(Modifier.size(4.dp))
            Text(
                text = stringResource(R.string.memory_cluster_edit_lossless_note, cluster.rawSnapshots.size),
                style = MaterialTheme.typography.bodySmall,
                color = colors.processText,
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
internal fun DeleteClusterConfirmDialog(
    cluster: CompressedCluster,
    busy: Boolean,
    onDismiss: () -> Unit,
    onUnwrapInstead: () -> Unit,
    onConfirmDelete: () -> Unit,
) {
    val colors = LocalChatColors.current
    JournalDialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(colors.danger.copy(alpha = 0.14f), SketchShapes.Small),
            contentAlignment = Alignment.Center,
        ) {
            Icon(AppIcons.Trash, contentDescription = null, tint = colors.dangerText)
        }
        Text(
            text = stringResource(R.string.memory_cluster_delete_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = 8.dp).semantics { heading() },
        )
        Text(
            text = stringResource(R.string.memory_cluster_delete_body, cluster.rawSnapshots.size),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f, fill = false).padding(top = 6.dp).verticalScroll(rememberScrollState()),
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            JournalDialogAction(
                text = stringResource(R.string.action_cancel),
                enabled = !busy,
                onClick = onDismiss,
            )
            JournalDialogAction(
                text = stringResource(R.string.memory_cluster_delete_unwrap_alt),
                primary = true,
                enabled = !busy,
                icon = AppIcons.Undo,
                onClick = onUnwrapInstead,
            )
            JournalDialogAction(
                text = stringResource(R.string.memory_cluster_delete),
                destructive = true,
                enabled = !busy,
                onClick = onConfirmDelete,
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
                            if (snapshot.summary.isNotBlank()) {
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
