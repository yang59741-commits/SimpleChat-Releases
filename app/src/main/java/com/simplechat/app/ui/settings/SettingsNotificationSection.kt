package com.simplechat.app.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.simplechat.app.R
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.medication.MedicationReminder
import com.simplechat.app.system.LiveUpdates
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor

@Composable
internal fun SettingsNotificationSection(
    stored: StoredSettings,
    onToggleLiveUpdates: (Boolean) -> Unit,
    onToggleBackgroundVoiceCall: (Boolean) -> Unit,
) {
    // ── 系统与后台：超级岛实时活动与熄屏语音通话 ──
    val context = LocalContext.current
    val supportsPromoted = remember { LiveUpdates.supportsPromotedLiveUpdates() }
    var notificationsAllowed by remember { mutableStateOf(MedicationReminder.canPostNotifications(context)) }
    var promotedAllowed by remember { mutableStateOf(LiveUpdates.canPostPromoted(context)) }
    LifecycleResumeEffect(context) {
        notificationsAllowed = MedicationReminder.canPostNotifications(context)
        promotedAllowed = LiveUpdates.canPostPromoted(context)
        onPauseOrDispose {}
    }
    val hostActivity = androidx.activity.compose.LocalActivity.current
    val notificationPrefs = remember(context) { context.getSharedPreferences("notification-permission", android.content.Context.MODE_PRIVATE) }
    var pendingToggle by rememberSaveable { mutableStateOf("") }
    fun commitNotificationToggle() {
        when (pendingToggle) {
            "live" -> onToggleLiveUpdates(true)
            "voice" -> onToggleBackgroundVoiceCall(true)
        }
        pendingToggle = ""
    }
    val notificationSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        notificationsAllowed = MedicationReminder.canPostNotifications(context)
        if (notificationsAllowed) {
            commitNotificationToggle()
            com.simplechat.app.memory.MemoryReminderScheduler.syncAsync(context)
            com.simplechat.app.notes.StickyNoteReminderScheduler.syncAsync(context)
        } else pendingToggle = ""
    }
    fun openNotificationSettings() {
        notificationSettings.launch(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName))
    }
    val notifyPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationsAllowed = granted || MedicationReminder.canPostNotifications(context)
        if (notificationsAllowed) {
            commitNotificationToggle()
            com.simplechat.app.memory.MemoryReminderScheduler.syncAsync(context)
            com.simplechat.app.notes.StickyNoteReminderScheduler.syncAsync(context)
        } else pendingToggle = ""
        promotedAllowed = LiveUpdates.canPostPromoted(context)
    }
    fun maybeRequestNotifyPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationsAllowed) {
            if (notificationPrefs.getBoolean("asked", false) && hostActivity != null &&
                !hostActivity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                openNotificationSettings()
            } else {
                notificationPrefs.edit().putBoolean("asked", true).apply()
                notifyPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else if (!notificationsAllowed) openNotificationSettings() else commitNotificationToggle()
    }

    SettingsSectionLabel(stringResource(R.string.settings_group_system), modifier = Modifier.guideAnchor(GuideTarget.SettingsBackground))

    SettingsCard {
        SettingsSwitchRow(
            icon = AppIcons.Bell,
            settingKey = "system.live_updates",
            label = stringResource(R.string.settings_live_updates),
            hint = stringResource(R.string.settings_live_updates_hint),
            checked = stored.liveUpdatesEnabled,
            onCheckedChange = { enabled ->
                if (enabled) { pendingToggle = "live"; maybeRequestNotifyPermission() } else onToggleLiveUpdates(false)
            },
        )
        RowDivider()
        SettingsSwitchRow(
            icon = AppIcons.Phone,
            settingKey = "system.background_voice_call",
            label = stringResource(R.string.settings_bg_voice_call),
            hint = stringResource(R.string.settings_bg_voice_call_hint),
            checked = stored.backgroundVoiceCallEnabled,
            onCheckedChange = { enabled ->
                if (enabled) { pendingToggle = "voice"; maybeRequestNotifyPermission() } else onToggleBackgroundVoiceCall(false)
            },
        )
        if (supportsPromoted || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationsAllowed)) {
            RowDivider()
            SettingsActionRow(
                icon = AppIcons.ExternalLink,
                label = stringResource(R.string.settings_live_updates_permission),
                hint = stringResource(
                    if (notificationsAllowed && (!supportsPromoted || promotedAllowed)) {
                        R.string.settings_live_updates_permission_on
                    } else {
                        R.string.settings_live_updates_permission_off
                    },
                ),
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationsAllowed) {
                        maybeRequestNotifyPermission()
                    } else {
                        runCatching { context.startActivity(LiveUpdates.openPromotionSettingsIntent(context)) }
                    }
                },
            )
        }
    }
}
