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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.data.userMessage
import com.simplechat.app.medication.MedicationReminder
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppSwitch
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.performToggle
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.settings.FieldBox
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 新建 / 编辑便签弹窗：
 * - 正文输入框（300 字上限与实时计数）；
 * - 4 款手账粉彩纸色挑选；
 * - 截止时间快捷预设（今天 / 明天 / 3天后 / 自定义日期时间 / 清除）；
 * - 锁定开关（锁定后模型只读）。
 */
@Composable
fun StickyNoteEditorDialog(
    initial: StickyNote?,
    onDismiss: () -> Unit,
    onSave: suspend (content: String, colorIndex: Int, dueAt: Long?, locked: Boolean) -> Unit,
    defaultColorIndex: Int = 0,
    guideReady: Boolean = false,
) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val haptic = LocalHapticFeedback.current

    val initialText = initial?.content.orEmpty().take(STICKY_NOTE_MAX_CONTENT_LENGTH)
    var field by remember(initial?.id) {
        mutableStateOf(TextFieldValue(initialText, TextRange(initialText.length)))
    }
    var colorIndex by remember(initial?.id) {
        mutableIntStateOf(
            Math.floorMod(initial?.colorIndex ?: defaultColorIndex, STICKY_NOTE_COLOR_COUNT),
        )
    }
    var dueAt by remember(initial?.id) { mutableStateOf(initial?.dueAt) }
    var locked by remember(initial?.id) { mutableStateOf(initial?.locked ?: false) }

    val scope = rememberCoroutineScope()
    var saving by remember(initial?.id) { mutableStateOf(false) }
    var saveError by remember(initial?.id) { mutableStateOf<String?>(null) }
    val dismiss = { if (!saving) onDismiss() }

    val focusRequester = remember { FocusRequester() }
    val trimmed = field.text.trim()

    val colorNames = listOf(
        stringResource(R.string.sticky_color_butter),
        stringResource(R.string.sticky_color_apricot),
        stringResource(R.string.sticky_color_sage),
        stringResource(R.string.sticky_color_cloud),
    )

    fun openCustomDuePicker() {
        val zone = ZoneId.systemDefault()
        val base = dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime() }
            ?: LocalDateTime.now(zone).plusDays(1).withHour(18).withMinute(0)
        DatePickerDialog(
            context,
            { _, year, month, dayOfMonth ->
                TimePickerDialog(
                    context,
                    { _, hour, minute ->
                        dueAt = LocalDateTime.of(year, month + 1, dayOfMonth, hour, minute)
                            .atZone(zone)
                            .toInstant()
                            .toEpochMilli()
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

    JournalDialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        ChatPageGuide(TourChapter.REMINDERS, ready = guideReady && !saving)
        LaunchedEffect(initial == null) {
            if (initial == null) {
                withFrameNanos { }
                runCatching { focusRequester.requestFocus() }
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
                text = stringResource(
                    if (initial == null) R.string.sticky_editor_title_new else R.string.sticky_editor_title_edit,
                ),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.size(12.dp))

            // 正文输入框
            FieldBox {
                BasicTextField(
                    enabled = !saving,
                    value = field,
                    onValueChange = { next ->
                        field = if (next.text.length <= STICKY_NOTE_MAX_CONTENT_LENGTH) {
                            next
                        } else {
                            val cut = next.text.take(STICKY_NOTE_MAX_CONTENT_LENGTH)
                            TextFieldValue(cut, TextRange(cut.length))
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp, max = 180.dp)
                        .focusRequester(focusRequester),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { inner ->
                        Box {
                            if (field.text.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.sticky_editor_content_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            inner()
                        }
                    },
                )
            }
            Spacer(Modifier.size(4.dp))
            Text(
                text = stringResource(
                    R.string.sticky_editor_char_count,
                    field.text.length,
                    STICKY_NOTE_MAX_CONTENT_LENGTH,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = colors.processText,
                textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth(),
            )

            // 4 色粉彩便签纸色
            Spacer(Modifier.size(10.dp))
            Text(
                text = stringResource(R.string.sticky_editor_color_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(6.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (idx in 0 until STICKY_NOTE_COLOR_COUNT) {
                    val swatch = stickyNotePaperStyle(idx, dark)
                    val selected = colorIndex == idx
                    val swatchName = colorNames[idx]
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .semantics { contentDescription = swatchName }
                            .clickable(enabled = !saving, role = Role.RadioButton) { colorIndex = idx },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .hardShadow(CircleShape, offsetX = 1.dp, offsetY = 2.dp)
                                .background(swatch.background, CircleShape)
                                .crayonBorder(
                                    shape = CircleShape,
                                    color = if (selected) MaterialTheme.colorScheme.primary else colors.crayonLine.copy(alpha = 0.55f),
                                    width = if (selected) 2.2.dp else 1.2.dp,
                                    seed = 21 + idx,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Icon(
                                    imageVector = AppIcons.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }

            // 截止时间预设
            Spacer(Modifier.size(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth().guideAnchor(GuideTarget.NoteDue),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.sticky_editor_due_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = dueAt?.let { formatStickyNoteDue(it) } ?: stringResource(R.string.sticky_editor_due_none),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = if (dueAt != null) FontWeight.Bold else FontWeight.Normal,
                    ),
                    color = if (dueAt != null) MaterialTheme.colorScheme.primary else colors.processText,
                )
            }
            Spacer(Modifier.size(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DuePresetChip(
                    enabled = !saving,
                    label = stringResource(R.string.sticky_editor_due_today),
                    seed = 81,
                    onClick = { dueAt = dueDatePresetMillis(0L) },
                )
                DuePresetChip(
                    enabled = !saving,
                    label = stringResource(R.string.sticky_editor_due_tomorrow),
                    seed = 82,
                    onClick = { dueAt = dueDatePresetMillis(1L) },
                )
                DuePresetChip(
                    enabled = !saving,
                    label = stringResource(R.string.sticky_editor_due_3days),
                    seed = 83,
                    onClick = { dueAt = dueDatePresetMillis(3L) },
                )
                DuePresetChip(
                    enabled = !saving,
                    label = stringResource(R.string.sticky_editor_due_custom),
                    seed = 84,
                    onClick = ::openCustomDuePicker,
                )
                if (dueAt != null) {
                    DuePresetChip(
                        enabled = !saving,
                        label = stringResource(R.string.sticky_editor_due_clear),
                        seed = 85,
                        destructive = true,
                        onClick = { dueAt = null },
                    )
                }
            }
            if (dueAt != null && !MedicationReminder.canPostNotifications(context)) {
                Spacer(Modifier.size(6.dp))
                Text(
                    text = stringResource(R.string.sticky_reminder_notify_permission_hint),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                    color = colors.warningText,
                )
            }

            // 锁定开关（整行可点）
            Spacer(Modifier.size(14.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(SketchShapes.Small)
                    .background(colors.fieldBackground, SketchShapes.Small)
                    .toggleable(
                        enabled = !saving,
                        value = locked,
                        role = Role.Switch,
                        onValueChange = { next ->
                            haptic.performToggle(next)
                            locked = next
                        },
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = if (locked) AppIcons.Lock else AppIcons.Unlock,
                    contentDescription = null,
                    tint = if (locked) colors.warningText else colors.processText,
                    modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.sticky_editor_lock_label),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.sticky_editor_lock_hint),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                        color = colors.processText,
                    )
                }
                AppSwitch(checked = locked, onCheckedChange = null)
            }
        }

        saveError?.let { message ->
            Spacer(Modifier.size(8.dp))
            Text(
                text = message,
                color = colors.dangerText,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.size(16.dp))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            JournalDialogAction(
                text = stringResource(R.string.action_cancel),
                enabled = !saving,
                onClick = dismiss,
            )
            JournalDialogAction(
                text = stringResource(R.string.action_save),
                primary = true,
                enabled = !saving && trimmed.isNotEmpty(),
                onClick = {
                    if (saving) return@JournalDialogAction
                    saving = true
                    saveError = null
                    scope.launch {
                        try {
                            onSave(trimmed, colorIndex, dueAt, locked)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            saveError = failure.userMessage()
                        } finally {
                            saving = false
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun DuePresetChip(
    enabled: Boolean,
    label: String,
    seed: Int,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    Box(
        modifier = Modifier
            .crayonPressable(
                shape = ManageChipShape,
                background = if (destructive) colors.danger.copy(alpha = 0.1f) else colors.fieldBackground,
                enabled = enabled,
                onClick = onClick,
                shadow = false,
                borderWidth = 1.dp,
                borderColor = if (destructive) colors.danger.copy(alpha = 0.6f) else colors.outline,
                seed = seed,
            )
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (destructive) colors.dangerText else MaterialTheme.colorScheme.onSurface,
        )
    }
}
