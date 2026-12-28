package com.simplechat.app.notes

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.simplechat.app.App
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.medication.MedicationReminder
import com.simplechat.app.system.LiveUpdatePlanner
import com.simplechat.app.system.LiveUpdates
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 从便签提醒通知或前台事件唤醒 App 内截止弹窗的数据载荷。 */
data class StickyNoteReminderLaunch(
    val noteId: String,
    val content: String,
    val dueAt: Long,
    val triggerAt: Long,
    val noteUpdatedAt: Long,
) {
    fun currentNote(state: StickyNoteState): StickyNote? {
        if (!state.remindersEnabled) return null
        return state.notes.firstOrNull {
            it.id == noteId && it.dueAt == dueAt &&
                StickyNoteReminderRules.matchesDeliveredTrigger(it, triggerAt, noteUpdatedAt)
        }
    }
}

/** 进程内前台弹窗事件总线：App 在前台时到点的便签提醒直接弹出手账风弹窗。 */
object StickyNoteReminderEvents {
    private val _pending = MutableStateFlow<List<StickyNoteReminderLaunch>>(emptyList())
    val pending: StateFlow<List<StickyNoteReminderLaunch>> = _pending.asStateFlow()

    internal fun firstCurrent(
        events: List<StickyNoteReminderLaunch>,
        state: StickyNoteState,
    ): Pair<StickyNoteReminderLaunch, StickyNote>? = events.firstNotNullOfOrNull { event ->
        event.currentNote(state)?.let { event to it }
    }

    fun emit(launch: StickyNoteReminderLaunch, bringToFront: Boolean = false) {
        _pending.update { list ->
            val others = list.filterNot { it.noteId == launch.noteId }
            if (bringToFront) listOf(launch) + others else others + launch
        }
    }

    fun discardStale(state: StickyNoteState) {
        _pending.update { list -> list.filter { it.currentNote(state) != null } }
    }

    fun dismiss(noteId: String, triggerAt: Long? = null) {
        _pending.update { list ->
            list.filterNot { item ->
                item.noteId == noteId && (triggerAt == null || item.triggerAt == triggerAt)
            }
        }
    }

    fun dismissForNote(noteId: String) = dismiss(noteId, triggerAt = null)

    fun clearAll() {
        _pending.value = emptyList()
    }
}

/**
 * 便签截止提醒调度器、弹窗通知构建器与 Android 16+ 灵动岛（超级岛）实时活动集成。
 */
object StickyNoteReminderScheduler {

    internal const val ACTION_DUE = "com.simplechat.app.notes.REMINDER_DUE"
    internal const val ACTION_MARK_DONE = "com.simplechat.app.notes.REMINDER_MARK_DONE"
    internal const val ACTION_SNOOZE = "com.simplechat.app.notes.REMINDER_SNOOZE"
    internal const val ACTION_DISMISS = "com.simplechat.app.notes.REMINDER_DISMISS"

    internal const val EXTRA_NOTE_ID = "sticky_note_id"
    internal const val EXTRA_TRIGGER_AT = "sticky_note_trigger_at"
    internal const val EXTRA_NOTE_UPDATED_AT = "com.simplechat.app.extra.STICKY_NOTE_UPDATED_AT"

    private const val EXTRA_LAUNCH_NOTE_ID = "com.simplechat.app.extra.STICKY_NOTE_REMINDER_ID"
    private const val EXTRA_LAUNCH_CONTENT = "com.simplechat.app.extra.STICKY_NOTE_REMINDER_CONTENT"
    private const val EXTRA_LAUNCH_DUE_AT = "com.simplechat.app.extra.STICKY_NOTE_REMINDER_DUE_AT"
    private const val EXTRA_LAUNCH_TRIGGER_AT = "com.simplechat.app.extra.STICKY_NOTE_REMINDER_TRIGGER_AT"

    const val CHANNEL_ID = "sticky_note_deadline"
    private const val ALARM_REQUEST_CODE = 2601
    private const val NOTIFICATION_ID = 2610
    private const val ACCENT_COLOR = 0xFFE07A4F.toInt()
    private const val PROMOTED_TIMEOUT_MS = 6L * 60 * 60 * 1000L

    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scheduling = Mutex()

    @Volatile
    private var appInForeground: Boolean = false

    @Volatile
    private var channelLocale: String? = null

    fun setAppForeground(foreground: Boolean) {
        appInForeground = foreground
    }

    fun init(context: Context) {
        ensureChannel(context)
        syncAsync(context)
    }

    fun syncAsync(context: Context) {
        val app = context.applicationContext
        syncScope.launch {
            runCatching { sync(app) }
        }
    }

    suspend fun sync(context: Context) = scheduling.withLock { syncLocked(context) }

    private suspend fun syncLocked(context: Context) {
        val app = context.applicationContext
        val alarm = app.getSystemService(AlarmManager::class.java) ?: return
        val container = (app as? App)?.container ?: return
        val store = container.stickyNoteStore
        var state = runCatching { store.read() }.getOrNull() ?: return

        if (!state.remindersEnabled) {
            alarm.cancel(alarmIntent(app))
            StickyNoteReminderEvents.clearAll()
            return
        }

        val zone = ZoneId.systemDefault()
        StickyNoteReminderEvents.discardStale(state)
        val canPostSystem = canNotify(app)
        val foreground = appInForeground

        if (!canPostSystem && !foreground) {
            alarm.cancel(alarmIntent(app))
            return
        }

        val now = System.currentTimeMillis()
        val dueList = StickyNoteReminderRules.dueNotes(state.notes, now, zone)
        if (dueList.isNotEmpty()) {
            val liveUpdatesEnabled = runCatching {
                container.settingsStore.currentOrNull()?.liveUpdatesEnabled
                    ?: container.settingsStore.flow.first().liveUpdatesEnabled
            }.getOrDefault(true)
            for (item in dueList) {
                val previousRemindedAt = item.note.remindedAt
                val deliveryNow = System.currentTimeMillis()
                val claimed = store.claimReminderDelivery(
                    noteId = item.note.id,
                    expectedTriggerAt = item.triggerAt,
                    nowMs = deliveryNow,
                    zone = zone,
                ) ?: continue
                val dueAt = claimed.dueAt ?: item.triggerAt
                val launch = StickyNoteReminderLaunch(
                    noteId = claimed.id,
                    content = claimed.content,
                    dueAt = dueAt,
                    triggerAt = item.triggerAt,
                    noteUpdatedAt = claimed.updatedAt,
                )
                var delivered = false
                if (canNotify(app)) {
                    if (showNotification(app, claimed, item.triggerAt, deliveryNow, liveUpdatesEnabled, zone)) {
                        delivered = true
                    }
                }
                if (appInForeground) {
                    StickyNoteReminderEvents.emit(launch)
                    delivered = true
                }
                // 认领与实际投递之间用户可能已经编辑了便签，写入时还撤不掉尚未发出的提醒。
                if (delivered && launch.currentNote(store.flow.value) == null) {
                    StickyNoteReminderEvents.dismiss(claimed.id, item.triggerAt)
                    dismissNotification(app, claimed.id, item.triggerAt)
                } else if (!delivered) {
                    runCatching {
                        store.rollbackReminderDelivery(
                            noteId = claimed.id,
                            expectedRemindedAt = deliveryNow,
                            previousRemindedAt = previousRemindedAt,
                        )
                    }
                }
            }
            state = runCatching { store.read() }.getOrNull() ?: return
        }

        val next = StickyNoteReminderRules.nextUpcoming(state.notes, System.currentTimeMillis(), zone)
        if (!state.remindersEnabled || next == null) {
            alarm.cancel(alarmIntent(app))
            return
        }

        val intent = alarmIntent(app)
        if (MedicationReminder.canScheduleExact(app)) {
            try {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.triggerAt, intent)
            } catch (_: SecurityException) {
                alarm.setWindow(AlarmManager.RTC_WAKEUP, next.triggerAt, 10 * 60_000L, intent)
            }
        } else {
            alarm.setWindow(AlarmManager.RTC_WAKEUP, next.triggerAt, 10 * 60_000L, intent)
        }
    }

    internal fun canNotify(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return manager.areNotificationsEnabled() && MedicationReminder.canPostNotifications(context) &&
            manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    internal fun showNotification(
        context: Context,
        note: StickyNote,
        triggerAt: Long,
        nowMs: Long = System.currentTimeMillis(),
        liveUpdatesEnabled: Boolean = true,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        ensureChannel(context)
        if (!canNotify(context)) return false
        val dueAt = note.dueAt ?: return false
        val text = LocaleHelper.localizedContext(context)
        val copy = StickyNoteReminderCopy.resolve(context, note.id, dueAt, nowMs, zone)
        val formattedDue = StickyNoteReminderCopy.formatDueDateTime(dueAt, nowMs, zone)
        val dueLine = text.getString(
            if (dueAt < nowMs) R.string.sticky_board_due_overdue else R.string.sticky_board_due_label,
            formattedDue,
        )
        val expandedBody = "${note.content}\n\n${copy.message}\n$dueLine"

        val identity = Uri.Builder()
            .scheme("simplechat")
            .authority("sticky-note-reminder")
            .appendPath(note.id)
            .appendPath(triggerAt.toString())
            .appendPath(note.updatedAt.toString())
            .build()

        val openIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent(context, MainActivity::class.java)
                .setData(identity)
                .putExtra(EXTRA_LAUNCH_NOTE_ID, note.id)
                .putExtra(EXTRA_LAUNCH_CONTENT, note.content)
                .putExtra(EXTRA_LAUNCH_DUE_AT, dueAt)
                .putExtra(EXTRA_LAUNCH_TRIGGER_AT, triggerAt)
                .putExtra(EXTRA_NOTE_UPDATED_AT, note.updatedAt)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        fun actionIntent(action: String) = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID,
            Intent(context, StickyNoteReminderReceiver::class.java)
                .setData(identity)
                .setAction(action)
                .putExtra(EXTRA_NOTE_ID, note.id)
                .putExtra(EXTRA_TRIGGER_AT, triggerAt)
                .putExtra(EXTRA_NOTE_UPDATED_AT, note.updatedAt),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val smallIconRes = LiveUpdates.drawableForBadge(LiveUpdatePlanner.badgeForStickyNoteReminder())
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(smallIconRes)
            .setColor(ACCENT_COLOR)
            .setContentTitle(copy.headline)
            .setContentText(note.content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expandedBody))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .addAction(0, text.getString(R.string.sticky_reminder_action_done), actionIntent(ACTION_MARK_DONE))
            .addAction(0, text.getString(R.string.sticky_reminder_action_snooze), actionIntent(ACTION_SNOOZE))

        // Android 16+ 灵动岛 / 超级岛实时活动晋升（严禁 setColorized / BigPictureStyle / RemoteViews）。
        if (LiveUpdates.shouldPromoteStickyNoteReminder(context, liveUpdatesEnabled)) {
            builder
                .setOngoing(true)
                .setRequestPromotedOngoing(true)
                .setShortCriticalText(copy.chipText)
                .setTimeoutAfter(PROMOTED_TIMEOUT_MS)
                .addAction(0, text.getString(R.string.sticky_reminder_action_dismiss), actionIntent(ACTION_DISMISS))
        }

        return try {
            NotificationManagerCompat.from(context)
                .notify(StickyNoteReminderRules.notificationTag(note.id, triggerAt), NOTIFICATION_ID, builder.build())
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun dismissNotification(context: Context, noteId: String, triggerAt: Long) {
        NotificationManagerCompat.from(context)
            .cancel(StickyNoteReminderRules.notificationTag(noteId, triggerAt), NOTIFICATION_ID)
    }

    fun dismissAllForNote(context: Context, noteId: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val prefix = "sticky_note:$noteId:"
        runCatching {
            manager.activeNotifications
                .filter { it.id == NOTIFICATION_ID && it.tag?.startsWith(prefix) == true }
                .forEach { manager.cancel(it.tag, it.id) }
        }
    }

    fun consumeLaunch(intent: Intent?): StickyNoteReminderLaunch? {
        val id = intent?.getStringExtra(EXTRA_LAUNCH_NOTE_ID)?.takeIf { it.isNotBlank() } ?: return null
        val content = intent.getStringExtra(EXTRA_LAUNCH_CONTENT).orEmpty()
        val dueAt = intent.getLongExtra(EXTRA_LAUNCH_DUE_AT, 0L)
        val triggerAt = intent.getLongExtra(EXTRA_LAUNCH_TRIGGER_AT, dueAt)
        val updatedAt = intent.getLongExtra(EXTRA_NOTE_UPDATED_AT, Long.MIN_VALUE)
        intent.removeExtra(EXTRA_LAUNCH_NOTE_ID)
        intent.removeExtra(EXTRA_LAUNCH_CONTENT)
        intent.removeExtra(EXTRA_LAUNCH_DUE_AT)
        intent.removeExtra(EXTRA_LAUNCH_TRIGGER_AT)
        intent.removeExtra(EXTRA_NOTE_UPDATED_AT)
        if (dueAt <= 0L || updatedAt == Long.MIN_VALUE) return null
        return StickyNoteReminderLaunch(
            noteId = id,
            content = content,
            dueAt = dueAt,
            triggerAt = triggerAt,
            noteUpdatedAt = updatedAt,
        )
    }

    @Synchronized
    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val text = LocaleHelper.localizedContext(context)
        val locale = text.resources.configuration.locales.toLanguageTags()
        if (channelLocale == locale && manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            text.getString(R.string.sticky_reminder_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = text.getString(R.string.sticky_reminder_channel_desc)
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
        channelLocale = locale
    }

    private fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        ALARM_REQUEST_CODE,
        Intent(context, StickyNoteReminderReceiver::class.java)
            .setAction(ACTION_DUE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

/**
 * 便签截止提醒广播接收器：
 * - 零网络请求，直接在 `goAsync()` + IO 协程内完成认领、弹窗通知与下一次排程；
 * - 处理到点触发、通知内「已完成 / 30分钟后 / 收起」操作及开机/改时/改时区/升级/通知权限变更事件。
 */
class StickyNoteReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    StickyNoteReminderScheduler.ACTION_MARK_DONE,
                    StickyNoteReminderScheduler.ACTION_SNOOZE -> {
                        val id = intent.getStringExtra(StickyNoteReminderScheduler.EXTRA_NOTE_ID) ?: return@launch
                        if (!intent.hasExtra(StickyNoteReminderScheduler.EXTRA_TRIGGER_AT)) return@launch
                        if (!intent.hasExtra(StickyNoteReminderScheduler.EXTRA_NOTE_UPDATED_AT)) return@launch
                        val triggerAt = intent.getLongExtra(StickyNoteReminderScheduler.EXTRA_TRIGGER_AT, 0L)
                        val updatedAt = intent.getLongExtra(StickyNoteReminderScheduler.EXTRA_NOTE_UPDATED_AT, 0L)
                        val store = (app as? App)?.container?.stickyNoteStore ?: return@launch
                        val applied = try {
                            if (intent.action == StickyNoteReminderScheduler.ACTION_MARK_DONE) {
                                store.applyReminderMarkDone(id, triggerAt, expectedUpdatedAt = updatedAt)
                            } else {
                                val now = System.currentTimeMillis()
                                store.applyReminderSnooze(
                                    id, triggerAt, now + StickyNoteReminderRules.SNOOZE_DURATION_MS, now,
                                    expectedUpdatedAt = updatedAt,
                                )
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            android.util.Log.w("StickyNoteReminder", "Could not save reminder action", error)
                            showActionFeedback(app, R.string.sticky_reminder_save_failed)
                            return@launch
                        }
                        StickyNoteReminderScheduler.dismissNotification(app, id, triggerAt)
                        StickyNoteReminderEvents.dismiss(id, triggerAt)
                        if (!applied) showActionFeedback(app, R.string.sticky_reminder_outdated)
                        StickyNoteReminderScheduler.sync(app)
                    }

                    StickyNoteReminderScheduler.ACTION_DISMISS -> {
                        val id = intent.getStringExtra(StickyNoteReminderScheduler.EXTRA_NOTE_ID) ?: return@launch
                        if (!intent.hasExtra(StickyNoteReminderScheduler.EXTRA_TRIGGER_AT)) return@launch
                        val triggerAt = intent.getLongExtra(StickyNoteReminderScheduler.EXTRA_TRIGGER_AT, 0L)
                        StickyNoteReminderScheduler.dismissNotification(app, id, triggerAt)
                        StickyNoteReminderEvents.dismiss(id, triggerAt)
                    }

                    StickyNoteReminderScheduler.ACTION_DUE,
                    Intent.ACTION_BOOT_COMPLETED,
                    Intent.ACTION_TIME_CHANGED,
                    Intent.ACTION_TIMEZONE_CHANGED,
                    Intent.ACTION_MY_PACKAGE_REPLACED,
                    NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED,
                    NotificationManager.ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED,
                    -> {
                        StickyNoteReminderScheduler.sync(app)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("StickyNoteReminder", "Could not process sticky note reminder event", error)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun showActionFeedback(context: Context, message: Int) = withContext(Dispatchers.Main) {
        val text = LocaleHelper.localizedContext(context).getString(message)
        android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
    }
}
