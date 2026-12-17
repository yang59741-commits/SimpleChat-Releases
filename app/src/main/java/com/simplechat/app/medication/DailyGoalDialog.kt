package com.simplechat.app.medication

import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.settings.SettingsNavRow
import com.simplechat.app.ui.settings.SettingsSwitchRow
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
    var name by rememberSaveable { mutableStateOf(state.projectName) }
    var minutes by rememberSaveable {
        mutableIntStateOf(if (firstVisit) -1 else state.reminderTime.toSecondOfDay() / 60)
    }
    var enabled by rememberSaveable { mutableStateOf(state.enabled) }
    var gate by rememberSaveable { mutableStateOf(if (firstVisit) MedicationGate.OFF else state.gate) }
    val time = if (minutes < 0) null else LocalTime.of(minutes / 60, minutes % 60)
    val timeText = time?.format(TimeFormat)
    JournalDialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(if (firstVisit) R.string.daily_goal_intro_title else R.string.daily_goal_title),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                stringResource(if (firstVisit) R.string.daily_goal_intro else R.string.daily_goal_edit_hint),
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= 32) name = it.replace('\n', ' ').replace('\r', ' ') },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.daily_goal_name)) },
                placeholder = { Text(stringResource(R.string.checkin_project_placeholder)) },
                singleLine = true,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (example in quickProjectPresets()) {
                    CapsuleButton(text = example, selected = name.trim() == example, onClick = { name = example })
                }
            }
            SettingsNavRow(
                icon = null,
                label = stringResource(R.string.v3_med_reminder_time),
                value = timeText ?: stringResource(R.string.daily_goal_pick_time),
                onClick = {
                    val start = time ?: LocalTime.now()
                    TimePickerDialog(
                        context, { _, h, m -> minutes = h * 60 + m },
                        start.hour, start.minute, DateFormat.is24HourFormat(context),
                    ).show()
                },
            )
            Text(stringResource(R.string.daily_goal_window, state.graceHours), style = MaterialTheme.typography.bodySmall)
            SettingsSwitchRow(
                label = if (timeText == null) stringResource(R.string.daily_goal_reminder)
                    else stringResource(R.string.med_reminder_switch, timeText),
                icon = AppIcons.Bell,
                checked = enabled, onCheckedChange = { enabled = it },
            )
            if (enabled) {
                val labels = MedicationGate.entries.associateWith { stringResource(it.labelRes) }
                Text(stringResource(R.string.med_link_chat), style = MaterialTheme.typography.titleSmall)
                SegmentedSwitch(
                    options = MedicationGate.entries, selected = gate, onSelect = { gate = it },
                    label = labels::getValue, height = 48.dp,
                )
                Text(stringResource(gate.hintRes), style = MaterialTheme.typography.bodySmall)
                if (gate != MedicationGate.OFF) {
                    Text(stringResource(R.string.daily_goal_chat), style = MaterialTheme.typography.bodySmall)
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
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
                    stringResource(R.string.action_save), primary = true,
                    enabled = time != null && (!firstVisit || name.isNotBlank()),
                    onClick = { time?.let { onSave(DailyGoal(name, it, enabled, gate)) } },
                )
            }
        }
    }
}
