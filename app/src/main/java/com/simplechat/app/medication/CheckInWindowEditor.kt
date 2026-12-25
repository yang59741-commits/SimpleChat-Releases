package com.simplechat.app.medication

import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppSlider
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlin.math.roundToInt

@Composable
internal fun Dose.windowLabel(): String {
    val start = opensAt.format(TimeFormat)
    val end = closesAt.format(TimeFormat)
    val resource = when {
        opensAt.toLocalDate() != day -> R.string.daily_window_after_midnight
        closesAt.toLocalDate() != day -> R.string.daily_window_overnight
        else -> R.string.daily_window_same_day
    }
    return stringResource(resource, start, end)
}

@Composable
internal fun CheckInWindowEditor(
    time: LocalTime,
    anytime: Boolean,
    graceHours: Int,
    showReminderTime: Boolean,
    onTimeChange: (LocalTime) -> Unit,
    onAnytimeChange: (Boolean) -> Unit,
    onGraceChange: (Int) -> Unit,
) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val free = stringResource(R.string.daily_window_anytime)
    val timed = stringResource(R.string.daily_window_scheduled)
    val now = ZonedDateTime.now()
    val day = MedicationSchedule.doseDay(now)
    val dose = MedicationSchedule.doseForDay(day, now, time, graceHours, anytime)
    val reminder = MedicationSchedule.reminderAt(day, now, time).toLocalTime()
    val cutoff = MedicationSchedule.DAY_BOUNDARY.format(TimeFormat)
    Column(
        Modifier.fillMaxWidth()
            .crayonBorder(SketchShapes.CardNeat, colors.softLine, width = SoftLineWidth, seed = 31)
            .clip(SketchShapes.CardNeat)
            .paper(colors.fieldBackground)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SegmentedSwitch(
            options = listOf(true, false),
            selected = anytime,
            onSelect = onAnytimeChange,
            label = { if (it) free else timed },
            height = 48.dp,
        )
        if (anytime) {
            Text(
                stringResource(R.string.daily_window_anytime_hint, cutoff),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )
            if (showReminderTime) {
                TimeButton(stringResource(R.string.daily_window_remind_at), time.format(TimeFormat), time, onTimeChange)
            }
        } else {
            TimeButton(stringResource(R.string.daily_window_start), dose.windowLabel(), time, onTimeChange)
            val duration = Duration.between(dose.opensAt, dose.closesAt).toMinutes().toInt().coerceAtLeast(0)
            val hours = duration / 60
            val minutes = duration % 60
            val delayLabel = when {
                hours == 0 -> stringResource(R.string.daily_window_minutes, minutes)
                minutes != 0 -> stringResource(R.string.daily_window_duration, hours, minutes)
                else -> pluralStringResource(R.plurals.med_grace_value, hours, hours)
            }
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(stringResource(R.string.med_grace_label), style = MaterialTheme.typography.labelLarge, color = scheme.onSurface)
                Text(delayLabel, style = MaterialTheme.typography.labelLarge, color = scheme.primary)
            }
            val maxHours = MedicationSchedule.lastGraceOption(day, now, time)
            if (maxHours > MedicationSchedule.MIN_GRACE_HOURS) {
                AppSlider(
                    value = graceHours.coerceAtMost(maxHours).toFloat(),
                    onValueChange = { onGraceChange(it.roundToInt()) },
                    valueRange = MedicationSchedule.MIN_GRACE_HOURS.toFloat()..maxHours.toFloat(),
                    intervals = maxHours - MedicationSchedule.MIN_GRACE_HOURS,
                    valueLabel = delayLabel,
                )
            }
            Row(
                modifier = Modifier.padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(AppIcons.Moon, null, Modifier.size(16.dp), tint = colors.actionText)
                Text(
                    stringResource(R.string.daily_goal_window, MedicationSchedule.MAX_GRACE_HOURS, cutoff),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
        }
        if ((!anytime || showReminderTime) && reminder != time) {
            Text(
                stringResource(R.string.daily_window_clock_shift, time.format(TimeFormat), reminder.format(TimeFormat)),
                style = MaterialTheme.typography.bodySmall,
                color = colors.actionText,
                modifier = Modifier.padding(4.dp),
            )
        }
    }
}

@Composable
private fun TimeButton(label: String, value: String, time: LocalTime, onChange: (LocalTime) -> Unit) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clip(SketchShapes.Small)
            .clickable(role = Role.Button) {
                TimePickerDialog(
                    context, { _, h, m -> onChange(LocalTime.of(h, m)) },
                    time.hour, time.minute, DateFormat.is24HourFormat(context),
                ).show()
            }
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleMedium, color = scheme.primary)
        }
        Icon(AppIcons.Edit, null, Modifier.size(18.dp), tint = scheme.primary)
    }
}
