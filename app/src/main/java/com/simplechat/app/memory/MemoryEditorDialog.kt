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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.settings.FieldBox
import com.simplechat.app.ui.theme.LocalChatColors
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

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
    initialCategory: String = "",
) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    val initialContent = original?.content ?: draft.take(MemoryRules.MAX_LENGTH)
    var field by remember { mutableStateOf(TextFieldValue(initialContent, TextRange(initialContent.length))) }
    var topic by remember { mutableStateOf(original?.topic.orEmpty()) }
    var category by remember { mutableStateOf(original?.category ?: initialCategory) }
    var remindAt by remember { mutableStateOf(original?.remindAt) }
    var confirmExit by remember { mutableStateOf(false) }
    var invalidReminder by remember(remindAt) { mutableStateOf(false) }
    val focus = remember { FocusRequester() }

    val text = field.text
    val trimmed = text.trim()
    val trimmedTopic = topic.trim()
    val duplicate = trimmed.isNotEmpty() && MemoryRules.duplicateForEdit(entries, original, trimmed)
    val changed = if (original == null) {
        trimmed.isNotEmpty() || trimmedTopic.isNotEmpty() || category != initialCategory || remindAt != null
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
                val categories = listOf("preference", "profile", "goal", "agreement")
                val choices = if (warehouseEntry) categories + "daily" else categories
                choices.forEachIndexed { idx, cat ->
                    val selected = category == cat
                    Box(
                        modifier = Modifier
                            .crayonPressable(
                                shape = ChipShape,
                                background = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else colors.fieldBackground,
                                onClick = { category = if (selected) "" else cat },
                                enabled = !busy && original?.isAdventureMemory != true,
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
