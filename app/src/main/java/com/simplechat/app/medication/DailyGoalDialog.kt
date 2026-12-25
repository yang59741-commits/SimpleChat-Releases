package com.simplechat.app.medication

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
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
import com.simplechat.app.ui.settings.FieldBox
import com.simplechat.app.ui.settings.SettingsSwitchRow
import com.simplechat.app.ui.theme.LocalChatColors
import java.time.LocalTime

internal val LocalMedicationPrivacy = compositionLocalOf { false }

internal fun MedicationState.needsGoalGuide(previouslyConfigured: Boolean): Boolean =
    !previouslyConfigured && this == MedicationState()

/** 提交时从最新的打卡状态保留记录和隐私。 */
internal data class DailyGoal(
    val name: String,
    val time: LocalTime,
    val enabled: Boolean,
    val gate: MedicationGate,
    val graceHours: Int,
    val anytime: Boolean,
) {
    fun applyTo(current: MedicationState): MedicationState = current.copy(
        projectName = name.trim(), reminderTime = time, enabled = enabled, gate = gate,
        graceHours = graceHours.coerceIn(MedicationSchedule.MIN_GRACE_HOURS, MedicationSchedule.MAX_GRACE_HOURS),
        anytime = anytime,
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
private fun GoalNameField(name: String, showReset: Boolean, onChange: (String) -> Unit) {
    val colors = LocalChatColors.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.daily_goal_name),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FieldBox {
            BasicTextField(
                value = name,
                onValueChange = { if (it.length <= 32) onChange(it.replace('\n', ' ').replace('\r', ' ')) },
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
            CapsuleButton(text = example, selected = name.trim() == example, onClick = { onChange(example) })
        }
        if (showReset) {
            CapsuleButton(text = stringResource(R.string.checkin_project_clear), onClick = { onChange("") }, outlined = false)
        }
    }
}

@Composable
internal fun DailyGoalDialog(
    state: MedicationState,
    firstVisit: Boolean,
    windowOnly: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (DailyGoal) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(if (windowOnly) "" else state.projectName) }
    var minutes by rememberSaveable { mutableIntStateOf(state.reminderTime.toSecondOfDay() / 60) }
    var anytime by rememberSaveable { mutableStateOf(firstVisit || state.anytime) }
    var graceHours by rememberSaveable { mutableIntStateOf(state.graceHours) }
    var enabled by rememberSaveable { mutableStateOf(state.enabled) }
    var gate by rememberSaveable { mutableStateOf(if (firstVisit) MedicationGate.OFF else state.gate) }
    val time = LocalTime.of(minutes / 60, minutes % 60)
    JournalDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(when {
                    windowOnly -> R.string.daily_window_title
                    firstVisit -> R.string.daily_goal_intro_title
                    else -> R.string.daily_goal_title
                }),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            if (!windowOnly) {
                Text(
                    text = stringResource(if (firstVisit) R.string.daily_goal_intro else R.string.daily_goal_edit_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                GoalNameField(name, showReset = !firstVisit && state.projectName.isNotBlank()) { name = it }
            }
            CheckInWindowEditor(
                time = time,
                anytime = anytime,
                graceHours = graceHours,
                showReminderTime = enabled || windowOnly,
                onTimeChange = { minutes = it.toSecondOfDay() / 60 },
                onAnytimeChange = { anytime = it },
                onGraceChange = { graceHours = it },
            )
            if (!windowOnly) {
                SettingsSwitchRow(
                    label = if (anytime) stringResource(R.string.daily_goal_reminder)
                        else stringResource(R.string.med_reminder_switch, time.format(TimeFormat)),
                    icon = AppIcons.Bell,
                    checked = enabled,
                    onCheckedChange = { enabled = it },
                )
            }
            if (!windowOnly && enabled) {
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
            JournalDialogAction(
                stringResource(if (firstVisit) R.string.daily_goal_later else R.string.action_cancel),
                onClick = onDismiss,
            )
            JournalDialogAction(
                stringResource(R.string.action_save),
                primary = true,
                enabled = !firstVisit || name.isNotBlank(),
                onClick = { onSave(DailyGoal(name, time, enabled, gate, graceHours, anytime)) },
            )
        }
    }
}
