package com.simplechat.app.checkin

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.simplechat.app.App
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.medication.MedicationReceiver
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * 每晚的打卡提醒（默认 22:00，可改）：闹钟调度 + 通知 + 没打卡时的催促。
 *
 * AlarmManager 只排**下一次**，响了之后由 [MedicationReceiver] 再排下一天 ——
 * `setRepeating` 从 Android 4.4 起一律不精确，晚上十点的提醒可能拖到十点半。
 */
object CheckInReminder {

    private const val EXTRA_OPEN_CHECK_IN = "com.simplechat.app.extra.OPEN_MEDICATION"

    internal const val ACTION_REMIND = "com.simplechat.app.medication.REMIND"
    internal const val ACTION_FOLLOW_UP = "com.simplechat.app.medication.FOLLOW_UP"
    internal const val EXTRA_ATTEMPT = "attempt"

    /** 提醒后还没打卡：每隔多久再催一次、最多催几次（22:00 → 22:30 / 23:00 / 23:30）。 */
    internal const val FOLLOW_UP_MINUTES = 30L
    internal const val MAX_FOLLOW_UPS = 3

    private const val CHANNEL_ID = "medication_reminder"
    private const val NOTIFICATION_ID = 2212

    /** 进程启动时调用：建通知渠道，并在开着提醒时补排闹钟（强制停止会清掉已排的闹钟）。 */
    fun init(context: Context) {
        ensureChannel(context)
        if (store(context).read().enabled) schedule(context)
    }

    /** 开关切换后调用。 */
    fun setEnabled(context: Context, enabled: Boolean) {
        store(context).setEnabled(enabled)
        if (enabled) schedule(context) else cancel(context)
    }

    /** 改提醒时间：存下来，开着提醒的话按新时间重排（旧的催促一并取消）。 */
    fun setReminderTime(context: Context, time: LocalTime) {
        val store = store(context)
        store.setReminderTime(time)
        if (store.read().enabled) {
            cancelFollowUp(context)
            schedule(context)
        }
    }

    fun schedule(context: Context) {
        val time = store(context).read().reminderTime
        val at = CheckInSchedule.nextTrigger(ZonedDateTime.now(), time).toInstant().toEpochMilli()
        setAlarm(context, at, remindIntent(context))
        // 奖励图的预生成跟着提醒时间走
        RewardPrefetch.sync(context)
    }

    /**
     * 提醒响过、还没打卡：[FOLLOW_UP_MINUTES] 分钟后再催一次，最多 [MAX_FOLLOW_UPS] 次。
     * 打卡、关提醒、改时间都会取消它；真响的时候也会再确认一遍"还逾期着"。
     */
    internal fun scheduleFollowUp(context: Context, attempt: Int) {
        val at = System.currentTimeMillis() + FOLLOW_UP_MINUTES * 60_000L
        setAlarm(context, at, followUpIntent(context, attempt))
    }

    private fun setAlarm(context: Context, at: Long, intent: PendingIntent) {
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        if (canScheduleExact(context)) {
            alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        } else {
            // 没有精确闹钟权限时退而求其次：10 分钟窗口内送达
            alarm.setWindow(AlarmManager.RTC_WAKEUP, at, 10 * 60 * 1000L, intent)
        }
    }

    fun cancel(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(remindIntent(context))
        cancelFollowUp(context)
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        RewardPrefetch.sync(context)
    }

    private fun cancelFollowUp(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(followUpIntent(context, 1))
    }

    /** 打卡成功后调用：收起通知，取消还没响的催促。 */
    fun onCheckedIn(context: Context) {
        dismissNotification(context)
        cancelFollowUp(context)
    }

    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
    }

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    /**
     * 弹出提醒通知。打卡页的「测试提醒」也走这里。
     *
     * 正文带上连续天数（"别让 N 天断掉"）—— 损失厌恶比"该打卡了"更能让人起身。
     *
     * @param followUp 第几次催促；0 是准点那一条。
     */
    fun showNotification(context: Context, followUp: Int = 0) {
        if (!canPostNotifications(context)) return
        ensureChannel(context)

        val open = openPageIntent(context, CheckInLaunch.OPEN)
        // 必须拍照才算打卡，所以通知上的按钮不能"一点就算"：它打开 App 并直接拉起相机
        val checkIn = openPageIntent(context, CheckInLaunch.CAPTURE)

        val state = store(context).read()
        val day = CheckInSchedule.currentWindow(ZonedDateTime.now(), state.reminderTime, state.graceHours).day
        val streak = CheckInSchedule.streak(state.records.keys, day)
        // 闹钟进来时 context 是 Application 那份，语言在进程启动时就冻结了；
        // 设置里换过语言而进程还活着，就得经 LocaleHelper 现取，否则通知还是旧语言
        val text = LocaleHelper.localizedContext(context)
        val title = text.getString(if (followUp > 0) R.string.med_notify_title_again else R.string.med_notify_title)
        val body = if (streak > 0) {
            text.getString(R.string.med_notify_body_streak, streak)
        } else {
            text.getString(R.string.med_notify_body)
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_pill)
            .setContentTitle(title)
            .setContentText(body)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(0, text.getString(R.string.med_notify_action), checkIn)
        if (day !in state.records) attachRewardPreview(context, builder, text, title, day)
        val notification = builder.build()

        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // 权限在检查之后被收回：静默放弃，页面上会显示"通知权限未开启"
        }
    }

    /**
     * 今晚的奖励图已经预生成好：通知展开后放一张**模糊**的预览（缩到 9×16 像素再放大，看不出画了什么），
     * 收起时右侧小图也是它。想看清就得去打卡 —— 和打卡页上的模糊图同一个钩子。
     */
    private fun attachRewardPreview(
        context: Context,
        builder: NotificationCompat.Builder,
        text: Context,
        title: String,
        day: java.time.LocalDate,
    ) {
        val rewards = (context.applicationContext as App).container.rewardStore
        val state = rewards.read()
        if (!state.settings.enabled) return
        val image = state.images[day] ?: return
        val preview = try { rewards.blurredPreview(image.file) } catch (_: Exception) { null } ?: return
        val summary = image.milestone?.let { text.getString(R.string.med_notify_reward_milestone, it) }
            ?: text.getString(R.string.med_notify_reward)
        builder
            .setLargeIcon(preview)
            .setStyle(
                NotificationCompat.BigPictureStyle()
                    .bigPicture(preview)
                    // 展开时大图已经在了，右侧小图收起来
                    .bigLargeIcon(null as android.graphics.Bitmap?)
                    .setBigContentTitle(title)
                    .setSummaryText(summary),
            )
    }

    /** 从 Activity 的 intent 里认出"从提醒进来"，认出后把 extra 清掉，避免重复跳转。 */
    fun consumeLaunch(intent: Intent?): CheckInLaunch? {
        val name = intent?.getStringExtra(EXTRA_OPEN_CHECK_IN) ?: return null
        intent.removeExtra(EXTRA_OPEN_CHECK_IN)
        return CheckInLaunch.entries.firstOrNull { it.name == name }
    }

    private fun openPageIntent(context: Context, launch: CheckInLaunch): PendingIntent =
        PendingIntent.getActivity(
            context,
            launch.ordinal,
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_OPEN_CHECK_IN, launch.name)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    internal fun dismissNotification(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    private fun ensureChannel(context: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            LocaleHelper.localizedContext(context).getString(R.string.med_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        )
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun remindIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, MedicationReceiver::class.java).setAction(ACTION_REMIND),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** 催促用另一个 requestCode，与每晚的主闹钟互不覆盖；次数放在 extra 里（UPDATE_CURRENT 会更新它）。 */
    private fun followUpIntent(context: Context, attempt: Int): PendingIntent = PendingIntent.getBroadcast(
        context,
        1,
        Intent(context, MedicationReceiver::class.java)
            .setAction(ACTION_FOLLOW_UP)
            .putExtra(EXTRA_ATTEMPT, attempt),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    internal fun store(context: Context): CheckInStore =
        (context.applicationContext as App).container.checkInStore
}

/** 从提醒通知进 App：只打开打卡页，还是打开后直接拉起相机。 */
enum class CheckInLaunch { OPEN, CAPTURE }
