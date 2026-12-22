package com.simplechat.app.medication

import android.app.TimePickerDialog
import android.text.format.DateFormat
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.HelpInfoButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.settings.FieldBox
import com.simplechat.app.ui.settings.SettingsSwitchRow
import com.simplechat.app.ui.theme.LocalChatColors
import java.time.LocalTime

internal val LocalMedicationPrivacy = compositionLocalOf { false }

internal fun MedicationState.needsGoalGuide(previouslyConfigured: Boolean): Boolean =
    !previouslyConfigured && this == MedicationState()

/** 只保存编辑中的目标字段，提交时从最新的打卡状态保留记录、隐私和补打卡时限。 */
internal data class DailyGoal(val name: String, val time: LocalTime, val enabled: Boolean, val gate: MedicationGate) {
    fun applyTo(current: MedicationState): MedicationState = current.copy(
        projectName = name.trim(), reminderTime = time, enabled = enabled, gate = gate,
    )
}

internal val MedicationGate.labelRes: Int
    get() = when (this) {
        MedicationGate.OFF -> R.string.med_gate_off
        MedicationGate.REMIND -> R.string.med_gate_remind
        MedicationGate.STRICT -> R.string.med_gate_strict
    }

internal val MedicationGate.hintRes: Int
    get() = when (this) {
        MedicationGate.OFF -> R.string.v3_med_gate_hint_off
        MedicationGate.REMIND -> R.string.med_gate_hint_remind
        MedicationGate.STRICT -> R.string.med_gate_hint_strict
    }

@Composable
private fun quickProjectPresets(): List<String> = listOf(
    stringResource(R.string.checkin_preset_water),
    stringResource(R.string.checkin_preset_workout),
    stringResource(R.string.checkin_preset_read),
)

@Composable
internal fun DailyGoalDialog(
    state: MedicationState,
    firstVisit: Boolean,
    onDismiss: () -> Unit,
    onSave: (DailyGoal) -> Unit,
) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    var name by rememberSaveable { mutableStateOf(state.projectName) }
    var minutes by rememberSaveable {
        mutableIntStateOf(if (firstVisit) -1 else state.reminderTime.toSecondOfDay() / 60)
    }
    var enabled by rememberSaveable { mutableStateOf(state.enabled) }
    var gate by rememberSaveable { mutableStateOf(if (firstVisit) MedicationGate.OFF else state.gate) }
    val time = if (minutes < 0) null else LocalTime.of(minutes / 60, minutes % 60)
    val timeText = time?.format(TimeFormat)
    JournalDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(if (firstVisit) R.string.daily_goal_intro_title else R.string.daily_goal_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(if (firstVisit) R.string.daily_goal_intro else R.string.daily_goal_edit_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.daily_goal_name),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FieldBox {
                    BasicTextField(
                        value = name,
                        onValueChange = { if (it.length <= 32) name = it.replace('\n', ' ').replace('\r', ' ') },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        decorationBox = { inner ->
                            Box {
                                if (name.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.checkin_project_placeholder),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.placeholder,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (example in quickProjectPresets()) {
                    CapsuleButton(text = example, selected = name.trim() == example, onClick = { name = example })
                }
            }
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(SketchShapes.Small)
                    .clickable(role = Role.Button) {
                        val start = time ?: LocalTime.now()
                        TimePickerDialog(
                            context, { _, h, m -> minutes = h * 60 + m },
                            start.hour, start.minute, DateFormat.is24HourFormat(context),
                        ).show()
                    }
                    .padding(horizontal = 4.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.align(Alignment.CenterVertically),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.v3_med_reminder_time),
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    HelpInfoButton(
                        title = stringResource(R.string.v3_med_reminder_time),
                        message = stringResource(R.string.daily_goal_window, state.graceHours),
                    )
                }
                Row(
                    modifier = Modifier.align(Alignment.CenterVertically),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = timeText ?: stringResource(R.string.daily_goal_pick_time),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Icon(
                        imageVector = AppIcons.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            SettingsSwitchRow(
                label = if (timeText == null) stringResource(R.string.daily_goal_reminder)
                    else stringResource(R.string.med_reminder_switch, timeText),
                icon = AppIcons.Bell,
                checked = enabled,
                onCheckedChange = { enabled = it },
            )
            if (enabled) {
                val labels = MedicationGate.entries.associateWith { stringResource(it.labelRes) }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.med_link_chat),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (gate == MedicationGate.OFF) {
                        HelpInfoButton(
                            title = stringResource(R.string.med_link_chat),
                            message = stringResource(R.string.daily_goal_chat),
                        )
                    }
                }
                SegmentedSwitch(
                    options = MedicationGate.entries,
                    selected = gate,
                    onSelect = { gate = it },
                    label = labels::getValue,
                    height = 48.dp,
                )
                Text(
                    text = if (gate == MedicationGate.OFF) stringResource(gate.hintRes)
                        else stringResource(gate.hintRes) + "\n" + stringResource(R.string.daily_goal_chat),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (!firstVisit && state.projectName.isNotBlank()) {
                JournalDialogAction(stringResource(R.string.checkin_project_clear), onClick = { name = "" })
            }
            JournalDialogAction(
                stringResource(if (firstVisit) R.string.daily_goal_later else R.string.action_cancel),
                onClick = onDismiss,
            )
            JournalDialogAction(
                stringResource(R.string.action_save),
                primary = true,
                enabled = time != null && (!firstVisit || name.isNotBlank()),
                onClick = { time?.let { onSave(DailyGoal(name, it, enabled, gate)) } },
            )
        }
    }
}
