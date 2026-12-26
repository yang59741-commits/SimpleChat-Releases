package com.simplechat.app.ui.chat

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.simplechat.app.R
import com.simplechat.app.medication.MedicationReminder
import com.simplechat.app.notes.NoteProposalAction
import com.simplechat.app.notes.PendingNoteProposal
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteReminderScheduler
import com.simplechat.app.notes.StickyNoteRules
import com.simplechat.app.notes.StickyNoteState
import com.simplechat.app.notes.StickyNoteStatus

internal fun startsStickyReminder(previous: StickyNote?, status: StickyNoteStatus, dueAt: Long?): Boolean =
    status == StickyNoteStatus.ACTIVE && dueAt != null &&
        (previous == null || previous.status != StickyNoteStatus.ACTIVE || previous.dueAt != dueAt)

internal fun shouldPromptForStickyReminders(
    before: StickyNoteState,
    after: StickyNoteState,
    applied: List<PendingNoteProposal>,
): Boolean = after.remindersEnabled && applied.any { proposal ->
    val saved = when (proposal.action) {
        NoteProposalAction.EDIT -> after.notes.firstOrNull { it.id == proposal.targetNoteId }
        NoteProposalAction.ADD -> {
            // 新增确认只返回结果码。存储层保证活便签正文唯一，回收站中可有同名项。
            val content = StickyNoteRules.normalizeContent(proposal.proposedContent)
            after.notes.firstOrNull { StickyNoteRules.isLive(it) && it.content == content }
        }
    } ?: return@any false
    startsStickyReminder(before.notes.firstOrNull { it.id == saved.id }, saved.status, saved.dueAt)
}

internal class StickyNoteNotificationPermission(
    val allowed: Boolean,
    val promptIfNeeded: () -> Unit,
    val openSettings: () -> Unit,
)

@Composable
internal fun rememberStickyNoteNotificationPermission(): StickyNoteNotificationPermission {
    val context = LocalContext.current
    val blocked = stringResource(R.string.sticky_reminder_notifications_blocked)
    var allowed by remember(context) { mutableStateOf(StickyNoteReminderScheduler.canNotify(context)) }
    LifecycleResumeEffect(context) {
        allowed = StickyNoteReminderScheduler.canNotify(context)
        onPauseOrDispose {}
    }
    fun showGuidance() = Toast.makeText(context, blocked, Toast.LENGTH_LONG).show()
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = StickyNoteReminderScheduler.canNotify(context)
        if (!allowed) showGuidance()
        StickyNoteReminderScheduler.syncAsync(context)
    }
    return StickyNoteNotificationPermission(
        allowed = allowed,
        promptIfNeeded = {
            allowed = StickyNoteReminderScheduler.canNotify(context)
            if (!allowed) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !MedicationReminder.canPostNotifications(context)) {
                    request.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    showGuidance()
                }
            }
        },
        openSettings = {
            try {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (_: ActivityNotFoundException) {
                showGuidance()
            }
        },
    )
}
