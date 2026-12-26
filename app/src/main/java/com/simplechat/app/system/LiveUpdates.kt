package com.simplechat.app.system

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.medication.MedicationReminder
import java.util.concurrent.ConcurrentHashMap

sealed interface LiveNavigationTarget {
    data class OpenConversation(val conversationId: String, val messageId: String? = null) : LiveNavigationTarget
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
    private const val EXTRA_OPEN_MESSAGE_ID = "com.simplechat.app.extra.OPEN_MESSAGE_ID"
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

    private val trackerBadgeCache = ConcurrentHashMap<Long, Bitmap>()

    @DrawableRes
    internal fun drawableForBadge(badge: LiveStageBadge): Int = when (badge) {
        LiveStageBadge.COFFEE -> R.drawable.ic_stat_coffee
        LiveStageBadge.SCRIBBLE -> R.drawable.ic_stat_scribble
        LiveStageBadge.SEARCH -> R.drawable.ic_stat_search
        LiveStageBadge.HISTORY -> R.drawable.ic_stat_history
        LiveStageBadge.QUILL -> R.drawable.ic_stat_quill
        LiveStageBadge.PALETTE -> R.drawable.ic_stat_palette
        LiveStageBadge.VOICE_BARS -> R.drawable.ic_stat_voice_bars
        LiveStageBadge.MIC_OFF -> R.drawable.ic_stat_mic_off
        LiveStageBadge.CALL -> R.drawable.ic_stat_call
        LiveStageBadge.CHAT_DONE -> R.drawable.ic_stat_chat
        LiveStageBadge.STICKY_NOTE -> R.drawable.ic_stat_sticky_note
    }

    private fun accentColorForTask(summary: LiveTaskSummary): Int = when (summary.kind) {
        LiveTaskKind.CHAT -> when (summary.chatPhase) {
            ChatStreamPhase.PREPARING, ChatStreamPhase.THINKING, null -> COLOR_SEGMENT_PREPARE
            ChatStreamPhase.SEARCHING, ChatStreamPhase.HISTORY_LOOKUP, ChatStreamPhase.MCP_TOOL, ChatStreamPhase.IMAGE_TOOL -> COLOR_SEGMENT_WORK
            ChatStreamPhase.RESPONDING -> COLOR_SEGMENT_FINISH
        }
        LiveTaskKind.IMAGE -> when (summary.imageStage) {
            ImageGenStage.COMPOSING -> COLOR_SEGMENT_PREPARE
            ImageGenStage.COLORING -> COLOR_SEGMENT_WORK
            ImageGenStage.REFINING, null -> COLOR_SEGMENT_FINISH
        }
    }

    /**
     * 为 Android 16 `ProgressStyle` 进度条游标绘制与当前阶段动画同源的圆形色底徽章：
     * 浅色/深色通知栏下都保持清晰对比度，不依赖系统对 trackerIcon 的二次着色。
     */
    private fun progressTrackerIcon(context: Context, @DrawableRes iconRes: Int, bgColor: Int): IconCompat? {
        val key = (iconRes.toLong() shl 32) or (bgColor.toLong() and 0xFFFF_FFFFL)
        val cached = trackerBadgeCache[key]
        if (cached != null && !cached.isRecycled) return IconCompat.createWithBitmap(cached)
        val drawable = ContextCompat.getDrawable(context, iconRes)?.mutate() ?: return null
        val sizePx = 64
        val pad = 14
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor }
        canvas.drawCircle(sizePx / 2f, sizePx / 2f, sizePx / 2f - 2f, circlePaint)
        drawable.setTint(Color.WHITE)
        drawable.setBounds(pad, pad, sizePx - pad, sizePx - pad)
        drawable.draw(canvas)
        trackerBadgeCache[key] = bitmap
        return IconCompat.createWithBitmap(bitmap)
    }

    fun supportsPromotedLiveUpdates(): Boolean = Build.VERSION.SDK_INT >= 36

    fun canPostPromoted(context: Context): Boolean {
        if (!supportsPromotedLiveUpdates()) return false
        return runCatching {
            NotificationManagerCompat.from(context).canPostPromotedNotifications()
        }.getOrDefault(false)
    }

    fun shouldPromoteStickyNoteReminder(context: Context, liveUpdatesEnabled: Boolean): Boolean =
        liveUpdatesEnabled && supportsPromotedLiveUpdates() && canPostPromoted(context)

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

    private var channelLocale: String? = null

    @Synchronized
    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val text = LocaleHelper.localizedContext(context)
        val locale = text.resources.configuration.locales.toLanguageTags()
        if (channelLocale == locale) return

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
        channelLocale = locale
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
                    ChatStreamPhase.MCP_TOOL -> "MCP"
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
                    ChatStreamPhase.MCP_TOOL -> text.getString(R.string.chat_mcp_running, summary.detail)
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

        val badge = LiveUpdatePlanner.badgeForTask(summary)
        val smallIconRes = drawableForBadge(badge)
        val accentColor = accentColorForTask(summary)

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
        progressTrackerIcon(context, smallIconRes, accentColor)?.let { style.setProgressTrackerIcon(it) }

        val stopLabel = if (summary.taskCount > 1) R.string.live_action_stop_all else R.string.live_action_stop
        val stopIntent = PendingIntent.getService(
            context,
            REQ_STOP_TASKS,
            Intent(context, BackgroundTaskService::class.java).setAction(BackgroundTaskService.ACTION_STOP_TASK)
                .setData(android.net.Uri.Builder().scheme("simplechat").authority("task-stop")
                    .appendPath(summary.taskId).appendPath(summary.startedAtMs.toString()).build())
                .putExtra("task", summary.taskId).putExtra("started", summary.startedAtMs)
                .putExtra("image", summary.kind == LiveTaskKind.IMAGE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(context, CHANNEL_LIVE_ACTIVITY)
            .setSmallIcon(smallIconRes)
            .setColor(accentColor)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setRequestPromotedOngoing(summary.promoted)
            .setShortCriticalText(chip)
            .setStyle(style)
            .setContentIntent(openConversationIntent(context, summary.conversationId, REQ_OPEN_CHAT))
            .apply {
                if (summary.taskCount == 1) addAction(0, text.getString(stopLabel), stopIntent)
                else addAction(0, text.getString(R.string.bg_open_tasks), openConversationIntent(context, summary.conversationId, REQ_OPEN_CHAT))
            }
            .build()
    }

    fun buildVoiceCallNotification(context: Context, snapshot: VoiceCallLiveSnapshot): Notification {
        ensureChannels(context)
        val text = LocaleHelper.localizedContext(context)

        val name = snapshot.assistantName.trim().ifBlank { text.getString(R.string.assistant_default_name) }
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
                append(caption.takeLast(120))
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

        val callIconRes = drawableForBadge(LiveUpdatePlanner.badgeForVoiceCall(snapshot.phase))
        val callAccent = when (snapshot.phase) {
            CallLivePhase.MUTED -> COLOR_SEGMENT_PREPARE
            CallLivePhase.CONNECTING -> COLOR_SEGMENT_WORK
            CallLivePhase.LISTENING, CallLivePhase.SPEAKING, CallLivePhase.CONNECTED -> COLOR_SEGMENT_FINISH
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_VOICE_CALL)
            .setSmallIcon(callIconRes)
            .setColor(callAccent)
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
        succeeded: Boolean = true,
        taskId: String = conversationId,
        messageId: String? = null,
    ) {
        if (!MedicationReminder.canPostNotifications(context)) return
        ensureChannels(context)
        val text = LocaleHelper.localizedContext(context)
        val contentTitle = if (!succeeded) text.getString(R.string.bg_failed_title) else when (kind) {
            LiveTaskKind.CHAT -> text.getString(R.string.live_done_chat_title)
            LiveTaskKind.IMAGE -> text.getString(R.string.live_done_image_title)
        }
        val contentBody = title.trim().ifBlank {
            when (kind) {
                LiveTaskKind.CHAT -> text.getString(R.string.live_done_chat_body)
                LiveTaskKind.IMAGE -> text.getString(R.string.live_done_image_body)
            }
        }
        val completedIcon = drawableForBadge(LiveUpdatePlanner.badgeForCompleted(kind))
        val notification = NotificationCompat.Builder(context, CHANNEL_TASK_DONE)
            .setSmallIcon(completedIcon)
            .setContentTitle(contentTitle)
            .setContentText(if (succeeded) contentBody else text.getString(R.string.bg_failed_hint, contentBody))
            .setAutoCancel(true)
            .setContentIntent(openConversationIntent(context, conversationId, REQ_OPEN_DONE, messageId))
            .build()
        try {
            NotificationManagerCompat.from(context).notify("task/$kind/$taskId", NOTIFY_ID_TASK_DONE, notification)
        } catch (_: SecurityException) {
            // Permission revoked concurrently; ignore cleanly.
        }
    }

    fun dismissCompletedNotification(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.activeNotifications.filter { it.id == NOTIFY_ID_TASK_DONE }.forEach { manager.cancel(it.tag, it.id) }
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
            val message = intent.getStringExtra(EXTRA_OPEN_MESSAGE_ID)
            intent.removeExtra(EXTRA_OPEN_MESSAGE_ID)
            return LiveNavigationTarget.OpenConversation(conversationId, message)
        }
        return null
    }

    private fun openConversationIntent(context: Context, conversationId: String, requestCode: Int, messageId: String? = null): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            Intent(context, MainActivity::class.java)
                .apply {
                    data = android.net.Uri.Builder().scheme("simplechat").authority("task").appendPath(conversationId)
                        .apply { messageId?.let { appendPath(it) } }.build()
                    if (conversationId.isNotBlank()) putExtra(EXTRA_OPEN_CONVERSATION_ID, conversationId)
                    if (messageId != null) putExtra(EXTRA_OPEN_MESSAGE_ID, messageId)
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
