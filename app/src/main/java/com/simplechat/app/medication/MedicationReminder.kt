package com.simplechat.app.medication

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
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
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * 每日目标打卡提醒：闹钟调度 + 通知 + 没打卡时的催促。
 *
 * AlarmManager 只排**下一次**，响了之后由 [MedicationReceiver] 再排下一天 ——
 * `setRepeating` 从 Android 4.4 起一律不精确，提醒可能延后送达。
 */
object MedicationReminder {

    private const val EXTRA_OPEN_MEDICATION = "com.simplechat.app.extra.OPEN_MEDICATION"

    internal const val ACTION_REMIND = "com.simplechat.app.medication.REMIND"
    internal const val ACTION_FOLLOW_UP = "com.simplechat.app.medication.FOLLOW_UP"
    internal const val ACTION_DISMISS = "com.simplechat.app.medication.DISMISS"
    internal const val EXTRA_ATTEMPT = "attempt"

    /** 提醒后还没打卡：再次提醒的间隔与次数上限。 */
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
        com.simplechat.app.zine.ZineScheduler.onMedicationStateChanged(context)
    }

    /** 改提醒时间：存下来，开着提醒的话按新时间重排（旧的催促一并取消）。 */
    fun setReminderTime(context: Context, time: LocalTime) {
        val store = store(context)
        val before = store.read()
        store.setReminderTime(time)
        refreshPlan(context, before, store.read())
    }

    internal fun setGraceHours(context: Context, hours: Int) {
        val store = store(context)
        val before = store.read()
        store.setGraceHours(hours)
        refreshPlan(context, before, store.read())
    }

    internal fun saveWindow(context: Context, time: LocalTime, graceHours: Int, anytime: Boolean) {
        val store = store(context)
        val before = store.read()
        store.saveWindow(time, graceHours, anytime)
        refreshPlan(context, before, store.read())
    }

    internal fun saveGoal(context: Context, goal: DailyGoal) {
        val store = store(context)
        val before = store.read()
        store.saveGoal(goal)
        refreshPlan(context, before, store.read())
    }

    private fun refreshPlan(context: Context, before: MedicationState, after: MedicationState) {
        if (before.enabled == after.enabled && before.reminderTime == after.reminderTime &&
            before.graceHours == after.graceHours && before.anytime == after.anytime
        ) {
            if (before.projectName != after.projectName) refreshPrivacy(context)
            return
        }
        com.simplechat.app.zine.ZineScheduler.onMedicationStateChanged(context)
        if (after.enabled) {
            cancelFollowUp(context)
            dismissNotification(context)
            schedule(context)
        } else if (before.enabled) cancel(context)
    }

    fun refreshPrivacy(context: Context) {
        // 已发出的通知可能保留旧目标，刷新时不新发提醒。
        dismissNotification(context)
    }

    fun schedule(context: Context) {
        val time = store(context).read().reminderTime
        val at = MedicationSchedule.nextTrigger(ZonedDateTime.now(), time).toInstant().toEpochMilli()
        setAlarm(context, at, remindIntent(context))
        // 奖励图按打卡日独立排到凌晨。
        RewardPrefetch.sync(context)
    }

    /**
     * 提醒响过、还没打卡：[FOLLOW_UP_MINUTES] 分钟后再催一次，最多 [MAX_FOLLOW_UPS] 次。
     * 打卡、关提醒、改时间都会取消它；真响的时候也会再确认一遍"还逾期着"。
     */
    internal fun scheduleFollowUp(context: Context, attempt: Int) {
        val now = ZonedDateTime.now()
        val dose = store(context).read().todayDose(now)
        val at = now.plusMinutes(FOLLOW_UP_MINUTES)
        if (at.isAfter(dose.closesAt) || MedicationSchedule.doseDay(at) != dose.day) return
        setAlarm(context, at.toInstant().toEpochMilli(), followUpIntent(context, attempt))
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
        RewardPrefetch.sync(context)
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
     * 正文带上连续天数（"别让 N 天断掉"）—— 损失厌恶比单纯提示更能让人起身完成打卡。
     *
     * @param followUp 第几次催促；0 是准点那一条。
     */
    fun showNotification(context: Context, followUp: Int = 0) {
        if (!canPostNotifications(context)) return
        ensureChannel(context)

        val open = openPageIntent(context, MedicationLaunch.OPEN)
        // 必须拍照才算打卡，所以通知上的按钮不能"一点就算"：它打开 App 并直接拉起相机
        val checkIn = openPageIntent(context, MedicationLaunch.CAPTURE)

        val state = store(context).read()
        val now = ZonedDateTime.now()
        val dose = state.todayDose(now)
        val day = dose.day
        val streak = MedicationSchedule.streak(state.streakDays, day)
        // 闹钟进来时 context 是 Application 那份，语言在进程启动时就冻结了；
        // 设置里换过语言而进程还活着，就得经 LocaleHelper 现取，否则通知还是旧语言
        val text = LocaleHelper.localizedContext(context)
        val taskName = state.visibleGoal
        val title = when {
            followUp > 0 && taskName.isNotEmpty() -> text.getString(R.string.v3_med_notify_title_again_named, taskName)
            followUp > 0 -> text.getString(R.string.v3_med_notify_title_again)
            taskName.isNotEmpty() -> text.getString(R.string.v3_med_notify_title_named, taskName)
            else -> text.getString(R.string.v3_med_notify_title)
        }
        val body = when {
            streak > 0 && taskName.isNotEmpty() -> text.getString(R.string.v3_med_notify_body_streak_named, taskName, streak)
            streak > 0 -> text.getString(R.string.med_notify_body_streak, streak)
            taskName.isNotEmpty() -> text.getString(R.string.v3_med_notify_body_named, taskName)
            else -> text.getString(R.string.v3_med_notify_body)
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
        if (dose.open) builder.setTimeoutAfter(Duration.between(now, dose.closesAt).toMillis().coerceAtLeast(1L))
        val hasPreview = if (!state.privacyEnabled && day !in state.records) attachRewardPreview(context, builder, text, title, day) else false
        // Android 16+：无奖励预览大图且未打卡时，晋升为实时更新胶囊（超级岛），并提供「稍后」一键收起。
        if (!hasPreview && day !in state.records && com.simplechat.app.system.LiveUpdates.canPostPromoted(context)) {
            builder
                .setOngoing(true)
                .setRequestPromotedOngoing(true)
                .setShortCriticalText(
                    com.simplechat.app.system.LiveUpdatePlanner.sanitizeChipText(
                        text.getString(R.string.live_chip_med_due),
                    ),
                )
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .addAction(0, text.getString(R.string.med_notify_dismiss), dismissIntent(context))
        }
        val notification = builder.build()

        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // 权限在检查之后被收回：静默放弃，页面上会显示"通知权限未开启"
        }
    }

    /**
     * 今天的奖励图已经预生成好：通知展开后放一张**模糊**的预览（缩到 9×16 像素再放大，看不出画了什么），
     * 收起时右侧小图也是它。想看清就得去打卡 —— 和打卡页上的模糊图同一个钩子。
     */
    private fun attachRewardPreview(
        context: Context,
        builder: NotificationCompat.Builder,
        text: Context,
        title: String,
        day: java.time.LocalDate,
    ): Boolean {
        val rewards = (context.applicationContext as App).container.rewardStore
        val state = rewards.read()
        if (!state.settings.enabled) return false
        val image = state.images[day] ?: return false
        val preview = try { rewards.blurredPreview(image.file) } catch (_: Exception) { null } ?: return false
        val summary = image.milestone?.let { text.getString(R.string.med_notify_reward_milestone, it) }
            ?: text.getString(R.string.v3_med_notify_reward)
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
        return true
    }

    /** 从 Activity 的 intent 里认出"从提醒进来"，认出后把 extra 清掉，避免重复跳转。 */
    fun consumeLaunch(intent: Intent?): MedicationLaunch? {
        val name = intent?.getStringExtra(EXTRA_OPEN_MEDICATION) ?: return null
        intent.removeExtra(EXTRA_OPEN_MEDICATION)
        return MedicationLaunch.entries.firstOrNull { it.name == name }
    }

    private fun openPageIntent(context: Context, launch: MedicationLaunch): PendingIntent =
        PendingIntent.getActivity(
            context,
            launch.ordinal,
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_OPEN_MEDICATION, launch.name)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    internal fun dismissNotification(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    private fun ensureChannel(context: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            LocaleHelper.localizedContext(context).getString(R.string.v3_med_channel_name),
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

    private fun dismissIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        2,
        Intent(context, MedicationReceiver::class.java).setAction(ACTION_DISMISS),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    internal fun store(context: Context): MedicationStore =
        (context.applicationContext as App).container.medicationStore
}

/** 从提醒通知进 App：只打开打卡页，还是打开后直接拉起相机。 */
enum class MedicationLaunch { OPEN, CAPTURE }

/**
 * 两类事件：
 * - 闹钟响（[MedicationReminder.ACTION_REMIND]）：今晚还没打卡就弹通知，并排下一天；
 * - 开机 / 改时间 / 改时区 / App 更新：闹钟会丢或者时刻变了，重排一次。
 *
 * 打卡本身不经过这里 —— 必须拍照，只能在 App 里完成。
 */
class MedicationReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val store = MedicationReminder.store(app)
        when (intent.action) {
            MedicationReminder.ACTION_REMIND -> {
                val state = store.read()
                if (!state.enabled) return
                MedicationReminder.schedule(app)
                // 系统可能延迟投递旧闹钟，过期或尚未开放的窗口不再发提醒。
                val now = ZonedDateTime.now()
                if (state.todayDose(now).isOverdue(now, state.records.keys, state.reminderTime)) {
                    MedicationReminder.showNotification(app)
                    MedicationReminder.scheduleFollowUp(app, 1)
                }
            }

            MedicationReminder.ACTION_FOLLOW_UP -> {
                val state = store.read()
                if (!state.enabled) return
                // 打过卡了、或者已经过了补打卡时限（这一次作废）：不再催
                val now = ZonedDateTime.now()
                if (!state.todayDose(now).isOverdue(now, state.records.keys, state.reminderTime)) return
                val attempt = intent.getIntExtra(MedicationReminder.EXTRA_ATTEMPT, 1)
                MedicationReminder.showNotification(app, followUp = attempt)
                if (attempt < MedicationReminder.MAX_FOLLOW_UPS) MedicationReminder.scheduleFollowUp(app, attempt + 1)
            }

            MedicationReminder.ACTION_DISMISS -> MedicationReminder.dismissNotification(app)

            RewardPrefetch.ACTION_PREPARE -> RewardPrefetch.onAlarm(app, intent)

            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> if (store.read().enabled) MedicationReminder.schedule(app)
        }
    }
}
