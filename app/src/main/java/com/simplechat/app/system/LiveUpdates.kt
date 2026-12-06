package com.simplechat.app.system

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.medication.MedicationReminder

sealed interface LiveNavigationTarget {
    data class OpenConversation(val conversationId: String) : LiveNavigationTarget
    data object OpenVoiceCall : LiveNavigationTarget
}

/**
 * Android 16 实时更新（Live Updates / 澎湃 OS 3 超级岛）与后台任务通知构建器。
 *
 * 严格遵循 Android 16 实时活动晋升条件：
 * - 非低优先级渠道（`IMPORTANCE_DEFAULT`，静默无提示音无震动）；
 * - `setOngoing(true)` + `setRequestPromotedOngoing(true)` + `setShortCriticalText(...)`；
 * - 使用受支持的标准模板（`ProgressStyle` / `BigTextStyle`），不使用 `setColorized(true)` 或自定义 RemoteViews；
 * - Android 15 及以下自动降级为标准常驻进度/通话通知，无崩溃或兼容风险。
 */
object LiveUpdates {

    const val CHANNEL_LIVE_ACTIVITY = "live_activity_progress"
    const val CHANNEL_VOICE_CALL = "voice_call_live"
    const val CHANNEL_TASK_DONE = "background_task_done"

    const val NOTIFY_ID_BACKGROUND_TASK = 3101
    const val NOTIFY_ID_VOICE_CALL = 3102
    const val NOTIFY_ID_TASK_DONE = 3103

    private const val EXTRA_OPEN_CONVERSATION_ID = "com.simplechat.app.extra.OPEN_CONVERSATION_ID"
    private const val EXTRA_OPEN_VOICE_CALL = "com.simplechat.app.extra.OPEN_VOICE_CALL"

    private const val REQ_OPEN_CHAT = 4101
    private const val REQ_STOP_TASKS = 4102
    private const val REQ_OPEN_VOICE = 4103
    private const val REQ_VOICE_MUTE = 4104
    private const val REQ_VOICE_HANGUP = 4105
    private const val REQ_OPEN_DONE = 4106

    // V3 蜡笔手账三段进度色：柿子橙 / 团扇蓝 / 苔藓绿
    private const val COLOR_SEGMENT_PREPARE = 0xFFE07A4F.toInt()
    private const val COLOR_SEGMENT_WORK = 0xFF5B8DBE.toInt()
    private const val COLOR_SEGMENT_FINISH = 0xFF6A9A78.toInt()

    fun supportsPromotedLiveUpdates(): Boolean = Build.VERSION.SDK_INT >= 36

    fun canPostPromoted(context: Context): Boolean {
        if (!supportsPromotedLiveUpdates()) return false
        return runCatching {
            NotificationManagerCompat.from(context).canPostPromotedNotifications()
        }.getOrDefault(false)
    }

    fun openPromotionSettingsIntent(context: Context): Intent {
        val action = if (Build.VERSION.SDK_INT >= 36) {
            Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS
        } else {
            Settings.ACTION_APP_NOTIFICATION_SETTINGS
        }
        return Intent(action)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val text = LocaleHelper.localizedContext(context)

        val liveChannel = NotificationChannel(
            CHANNEL_LIVE_ACTIVITY,
            text.getString(R.string.live_channel_activity_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = text.getString(R.string.live_channel_activity_desc)
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }

        val voiceChannel = NotificationChannel(
            CHANNEL_VOICE_CALL,
            text.getString(R.string.live_channel_voice_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = text.getString(R.string.live_channel_voice_desc)
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }

        val doneChannel = NotificationChannel(
            CHANNEL_TASK_DONE,
            text.getString(R.string.live_channel_done_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = text.getString(R.string.live_channel_done_desc)
            setShowBadge(true)
        }

        manager.createNotificationChannel(liveChannel)
        manager.createNotificationChannel(voiceChannel)
        manager.createNotificationChannel(doneChannel)
    }

    fun buildBackgroundTaskNotification(context: Context, summary: LiveTaskSummary): Notification {
        ensureChannels(context)
        val text = LocaleHelper.localizedContext(context)

        val chip = LiveUpdatePlanner.sanitizeChipText(
            when (summary.kind) {
                LiveTaskKind.CHAT -> when (summary.chatPhase) {
                    ChatStreamPhase.THINKING -> text.getString(R.string.live_chip_thinking)
                    ChatStreamPhase.SEARCHING -> text.getString(R.string.live_chip_searching)
                    ChatStreamPhase.HISTORY_LOOKUP -> text.getString(R.string.live_chip_history)
                    ChatStreamPhase.IMAGE_TOOL -> text.getString(R.string.live_chip_drawing)
                    ChatStreamPhase.RESPONDING -> text.getString(R.string.live_chip_replying)
                    ChatStreamPhase.PREPARING, null -> text.getString(R.string.live_chip_preparing)
                }
                LiveTaskKind.IMAGE -> when (summary.imageStage) {
                    ImageGenStage.COMPOSING -> text.getString(R.string.live_chip_img_compose)
                    ImageGenStage.COLORING -> text.getString(R.string.live_chip_img_color)
                    ImageGenStage.REFINING, null -> text.getString(R.string.live_chip_img_refine)
                }
            },
        )

        val title = when (summary.kind) {
            LiveTaskKind.CHAT -> {
                val base = when (summary.chatPhase) {
                    ChatStreamPhase.THINKING -> text.getString(R.string.live_title_thinking)
                    ChatStreamPhase.SEARCHING -> text.getString(R.string.live_title_searching)
                    ChatStreamPhase.HISTORY_LOOKUP -> text.getString(R.string.live_title_history)
                    ChatStreamPhase.IMAGE_TOOL -> text.getString(R.string.live_title_drawing)
                    ChatStreamPhase.RESPONDING -> text.getString(R.string.live_title_replying)
                    ChatStreamPhase.PREPARING, null -> text.getString(R.string.live_title_preparing)
                }
                if (summary.title.isNotEmpty()) "$base · ${summary.title}" else base
            }
            LiveTaskKind.IMAGE -> {
                val stage = when (summary.imageStage) {
                    ImageGenStage.COMPOSING -> text.getString(R.string.imagegen_stage_compose)
                    ImageGenStage.COLORING -> text.getString(R.string.imagegen_stage_color)
                    ImageGenStage.REFINING, null -> text.getString(R.string.imagegen_stage_refine)
                }
                text.getString(R.string.live_title_image_stage, stage)
            }
        }

        val body = buildString {
            when (summary.kind) {
                LiveTaskKind.CHAT -> {
                    if (summary.chatPhase == ChatStreamPhase.SEARCHING && summary.searchSourceCount > 0) {
                        append(text.getString(R.string.search_found_count, summary.searchSourceCount))
                    } else if (summary.detail.isNotEmpty()) {
                        append(summary.detail)
                    } else {
                        append(text.getString(R.string.live_body_keepalive_chat))
                    }
                }
                LiveTaskKind.IMAGE -> {
                    if (summary.title.isNotEmpty()) {
                        append(summary.title)
                    } else {
                        append(text.getString(R.string.live_body_keepalive_image))
                    }
                }
            }
            if (summary.taskCount > 1) {
                append(" · ")
                append(text.getString(R.string.live_body_multi_tasks, summary.taskCount))
            }
        }

        val style = NotificationCompat.ProgressStyle()
            .setStyledByProgress(true)
            .setProgress(summary.progress.coerceIn(0, 100))
            .addProgressSegment(
                NotificationCompat.ProgressStyle.Segment(LiveUpdatePlanner.SEGMENT_LENGTHS[0])
                    .setColor(COLOR_SEGMENT_PREPARE),
            )
            .addProgressSegment(
                NotificationCompat.ProgressStyle.Segment(LiveUpdatePlanner.SEGMENT_LENGTHS[1])
                    .setColor(COLOR_SEGMENT_WORK),
            )
            .addProgressSegment(
                NotificationCompat.ProgressStyle.Segment(LiveUpdatePlanner.SEGMENT_LENGTHS[2])
                    .setColor(COLOR_SEGMENT_FINISH),
            )

        val stopLabel = if (summary.taskCount > 1) R.string.live_action_stop_all else R.string.live_action_stop
        val stopIntent = PendingIntent.getService(
            context,
            REQ_STOP_TASKS,
            Intent(context, BackgroundTaskService::class.java).setAction(BackgroundTaskService.ACTION_STOP_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(context, CHANNEL_LIVE_ACTIVITY)
            .setSmallIcon(R.drawable.ic_stat_chat)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setRequestPromotedOngoing(true)
            .setShortCriticalText(chip)
            .setStyle(style)
            .setContentIntent(openConversationIntent(context, summary.conversationId, REQ_OPEN_CHAT))
            .addAction(0, text.getString(stopLabel), stopIntent)
            .build()
    }

    fun buildVoiceCallNotification(context: Context, snapshot: VoiceCallLiveSnapshot): Notification {
        ensureChannels(context)
        val text = LocaleHelper.localizedContext(context)

        val name = snapshot.assistantName.ifBlank { text.getString(R.string.assistant_default_name) }
        val phaseLabel = when (snapshot.phase) {
            CallLivePhase.CONNECTING -> text.getString(R.string.voicechat_connecting)
            CallLivePhase.LISTENING -> text.getString(R.string.live_voice_listening)
            CallLivePhase.SPEAKING -> text.getString(R.string.live_voice_speaking)
            CallLivePhase.CONNECTED -> text.getString(R.string.live_voice_connected)
            CallLivePhase.MUTED -> text.getString(R.string.live_voice_muted)
        }
        val chip = LiveUpdatePlanner.sanitizeChipText(
            when (snapshot.phase) {
                CallLivePhase.CONNECTING -> text.getString(R.string.live_chip_call_connecting)
                CallLivePhase.LISTENING -> text.getString(R.string.live_chip_call_listening)
                CallLivePhase.SPEAKING -> text.getString(R.string.live_chip_call_speaking)
                CallLivePhase.CONNECTED -> text.getString(R.string.live_chip_call_active)
                CallLivePhase.MUTED -> text.getString(R.string.live_chip_call_muted)
            },
        )
        val expanded = buildString {
            append(phaseLabel)
            val caption = snapshot.caption.trim()
            if (caption.isNotEmpty()) {
                append("\n")
                append(caption.take(120))
            }
        }

        val muteIntent = PendingIntent.getService(
            context,
            REQ_VOICE_MUTE,
            Intent(context, VoiceCallService::class.java).setAction(VoiceCallService.ACTION_TOGGLE_MUTE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val hangUpIntent = PendingIntent.getService(
            context,
            REQ_VOICE_HANGUP,
            Intent(context, VoiceCallService::class.java).setAction(VoiceCallService.ACTION_HANG_UP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val muteLabel = text.getString(
            if (snapshot.phase == CallLivePhase.MUTED) R.string.voicechat_unmute else R.string.voicechat_mute,
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_VOICE_CALL)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle(text.getString(R.string.live_voice_title, name))
            .setContentText(phaseLabel)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setRequestPromotedOngoing(true)
            .setShortCriticalText(chip)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expanded))
            .setContentIntent(openVoiceCallIntent(context))
            .addAction(0, muteLabel, muteIntent)
            .addAction(0, text.getString(R.string.voicechat_hang_up), hangUpIntent)

        if (snapshot.showChronometer) {
            builder.setUsesChronometer(true)
                .setWhen(snapshot.connectedAtEpochMs)
                .setShowWhen(true)
        } else {
            builder.setUsesChronometer(false)
                .setShowWhen(false)
        }

        return builder.build()
    }

    fun notifyBackgroundCompleted(
        context: Context,
        kind: LiveTaskKind,
        conversationId: String,
        title: String,
    ) {
        if (!MedicationReminder.canPostNotifications(context)) return
        ensureChannels(context)
        val text = LocaleHelper.localizedContext(context)
        val contentTitle = when (kind) {
            LiveTaskKind.CHAT -> text.getString(R.string.live_done_chat_title)
            LiveTaskKind.IMAGE -> text.getString(R.string.live_done_image_title)
        }
        val contentBody = title.trim().ifBlank {
            when (kind) {
                LiveTaskKind.CHAT -> text.getString(R.string.live_done_chat_body)
                LiveTaskKind.IMAGE -> text.getString(R.string.live_done_image_body)
            }
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_TASK_DONE)
            .setSmallIcon(R.drawable.ic_stat_chat)
            .setContentTitle(contentTitle)
            .setContentText(contentBody)
            .setAutoCancel(true)
            .setContentIntent(openConversationIntent(context, conversationId, REQ_OPEN_DONE))
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFY_ID_TASK_DONE, notification)
        } catch (_: SecurityException) {
            // Permission revoked concurrently; ignore cleanly.
        }
    }

    fun dismissCompletedNotification(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFY_ID_TASK_DONE) }
    }

    fun consumeNavigation(intent: Intent?): LiveNavigationTarget? {
        if (intent == null) return null
        if (intent.getBooleanExtra(EXTRA_OPEN_VOICE_CALL, false)) {
            intent.removeExtra(EXTRA_OPEN_VOICE_CALL)
            return LiveNavigationTarget.OpenVoiceCall
        }
        val conversationId = intent.getStringExtra(EXTRA_OPEN_CONVERSATION_ID)
        if (!conversationId.isNullOrBlank()) {
            intent.removeExtra(EXTRA_OPEN_CONVERSATION_ID)
            return LiveNavigationTarget.OpenConversation(conversationId)
        }
        return null
    }

    private fun openConversationIntent(context: Context, conversationId: String, requestCode: Int): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            Intent(context, MainActivity::class.java)
                .apply {
                    if (conversationId.isNotBlank()) putExtra(EXTRA_OPEN_CONVERSATION_ID, conversationId)
                }
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun openVoiceCallIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            REQ_OPEN_VOICE,
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_OPEN_VOICE_CALL, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
