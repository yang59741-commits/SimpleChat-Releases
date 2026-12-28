package com.simplechat.app.medication

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsFootnote
import com.simplechat.app.ui.settings.SettingsNavRow
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.settings.SettingsSwitchRow
import com.simplechat.app.ui.theme.LocalChatColors
import java.time.ZonedDateTime
import kotlinx.coroutines.launch

internal class ReminderPermissions(
    val canNotify: Boolean,
    val canExact: Boolean,
    val requestNotifyIfNeeded: () -> Unit,
    val fixNotify: () -> Unit,
    val fixExact: () -> Unit,
)

@Composable
internal fun rememberReminderPermissions(
    store: MedicationStore,
    state: MedicationState,
    onResumeDose: (Dose) -> Unit,
): ReminderPermissions {
    val context = LocalContext.current
    var canNotify by remember { mutableStateOf(MedicationReminder.canPostNotifications(context)) }
    var canExact by remember { mutableStateOf(MedicationReminder.canScheduleExact(context)) }
    /** 这次进页面后弹过系统的通知权限框没有。弹过还没开，再点就只能去系统设置了。 */
    var askedNotify by rememberSaveable { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> canNotify = granted }

    // 权限行要能"去开 → 回来就消失"：每次回到页面重查一遍
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, state.reminderTime, state.graceHours, state.anytime) {
        val observer = LifecycleEventObserver { _, event ->
            if (event != Lifecycle.Event.ON_RESUME) return@LifecycleEventObserver
            // 从后台回来：锁和解锁以此刻为准，不等下一次定时醒来
            val settings = store.read()
            onResumeDose(settings.todayDose(ZonedDateTime.now()))
            canNotify = MedicationReminder.canPostNotifications(context)
            val exact = MedicationReminder.canScheduleExact(context)
            // 刚拿到精确闹钟权限：按精确方式重排今晚的提醒
            if (exact && !canExact && store.read().enabled) MedicationReminder.schedule(context)
            canExact = exact
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    fun requestNotifyIfNeeded() {
        if (!canNotify && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            askedNotify = true
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** 权限行的点击：系统框还能弹就先弹，弹过了就去系统设置。 */
    fun fixNotify() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !askedNotify) {
            requestNotifyIfNeeded()
        } else {
            openSystemSettings(
                context,
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            )
        }
    }

    fun fixExact() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            openSystemSettings(
                context,
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")),
            )
        }
    }

    return ReminderPermissions(canNotify, canExact, ::requestNotifyIfNeeded, ::fixNotify, ::fixExact)
}

/** 打开系统设置页；个别 ROM 没有对应页面时退到本 App 的详情页。 */
private fun openSystemSettings(context: Context, intent: Intent) {
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
            )
        }
    }
}

@Composable
internal fun DailyReminderSettings(
    store: MedicationStore,
    state: MedicationState,
    permissions: ReminderPermissions,
    modeLabel: String,
    windowLabel: String,
    readiness: RewardReadiness?,
    rewardEnabled: Boolean,
    onEditGoal: () -> Unit,
    onEditWindow: () -> Unit,
    onOpenReward: () -> Unit,
) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    val projectName = state.visibleGoal
    val reminderTime = state.reminderTime.format(TimeFormat)
    SettingsSectionLabel(stringResource(R.string.daily_goal_title))
    SettingsCard {
        if (!state.privacyEnabled) {
            SettingsNavRow(
                icon = AppIcons.Edit,
                label = stringResource(R.string.daily_goal_title),
                value = projectName.ifEmpty { stringResource(R.string.checkin_default_title) },
                onClick = onEditGoal,
            )
            RowDivider(inset = 16.dp)
        }
        SettingsSwitchRow(
            label = stringResource(R.string.daily_goal_private),
            hint = stringResource(R.string.daily_goal_private_hint),
            checked = state.privacyEnabled,
            onCheckedChange = { hidden ->
                store.setPrivacyEnabled(hidden)
                clearMedicationPhotoCache()
                MedicationReminder.refreshPrivacy(context)
            },
        )
    }

    SettingsSectionLabel(
        text = stringResource(R.string.med_section_reminder),
        modifier = Modifier.guideAnchor(GuideTarget.DailyReminder),
        help = stringResource(R.string.v3_med_window_note, MedicationSchedule.DAY_BOUNDARY.format(TimeFormat)),
    )
    SettingsCard {
        SettingsNavRow(
            icon = AppIcons.Sliders,
            label = stringResource(R.string.daily_window_title),
            value = modeLabel,
            hint = windowLabel,
            onClick = onEditWindow,
        )
        RowDivider(inset = 16.dp)
        SettingsSwitchRow(
            label = stringResource(R.string.med_reminder_switch, reminderTime),
            hint = stringResource(R.string.med_reminder_hint),
            icon = AppIcons.Bell,
            checked = state.enabled,
            onCheckedChange = { on ->
                MedicationReminder.setEnabled(context, on)
                if (on) permissions.requestNotifyIfNeeded()
            },
        )
    }
    if (!permissions.canNotify || !permissions.canExact) {
        SettingsSectionLabel(stringResource(R.string.v3_med_permission_section))
        SettingsCard {
            if (!permissions.canNotify) {
                PermissionRow(
                    label = stringResource(R.string.med_permission_notify),
                    hint = stringResource(R.string.med_permission_notify_hint),
                    onClick = permissions.fixNotify,
                )
            }
            if (!permissions.canNotify && !permissions.canExact) RowDivider(inset = 16.dp)
            if (!permissions.canExact) {
                PermissionRow(
                    label = stringResource(R.string.med_permission_exact),
                    hint = stringResource(R.string.med_permission_exact_hint),
                    onClick = permissions.fixExact,
                )
            }
        }
    }

    SettingsSectionLabel(
        text = stringResource(R.string.med_section_link),
        help = stringResource(state.gate.hintRes),
    )
    SettingsCard {
        val gateLabels = MedicationGate.entries.associateWith { stringResource(it.labelRes) }
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.med_link_chat), style = MaterialTheme.typography.titleSmall)
            SegmentedSwitch(
                options = MedicationGate.entries,
                selected = state.gate,
                onSelect = store::setGate,
                label = gateLabels::getValue,
                height = 48.dp,
            )
        }
        RowDivider()
        // 语音对话始终只提醒，避免弹窗打断本轮。
        InfoRow(
            icon = AppIcons.Mic,
            label = stringResource(R.string.med_link_voice),
            value = stringResource(if (state.gate == MedicationGate.OFF) R.string.med_gate_off else R.string.med_gate_remind),
        )
    }
    if (!state.enabled && state.gate != MedicationGate.OFF) {
        SettingsFootnote(stringResource(R.string.med_gate_needs_reminder), colors.warningText)
    }

    SettingsSectionLabel(stringResource(R.string.reward_settings_title), modifier = Modifier.guideAnchor(GuideTarget.DailyReward))
    SettingsCard {
        SettingsNavRow(
            icon = AppIcons.Image,
            label = stringResource(R.string.med_link_reward),
            value = stringResource(
                when (readiness) {
                    RewardReadiness.OFF -> R.string.med_gate_off
                    RewardReadiness.NO_KEY, RewardReadiness.NO_SUBJECT -> R.string.med_reward_unset
                    RewardReadiness.READY -> R.string.med_reward_on
                    null -> if (rewardEnabled) R.string.med_reward_on else R.string.med_gate_off
                },
            ),
            onClick = onOpenReward,
        )
    }
}

@Composable
private fun PermissionRow(label: String, hint: String, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
            .background(colors.warning.copy(alpha = 0.10f)).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.Info, null, tint = colors.warningText, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.titleSmall, color = colors.warningText)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = colors.actionText)
        }
        Icon(AppIcons.ChevronRight, null, tint = colors.warningText, modifier = Modifier.size(20.dp))
    }
}
/** 只读的一行：图标 + 标题 + 右侧取值，不可点（没有箭头，但给箭头留了位，值和上面的可点行右对齐）。 */
@Composable
private fun InfoRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, value: String) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(21.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.actionText,
            maxLines = 1,
        )
        Spacer(Modifier.width(16.dp))
    }
}
