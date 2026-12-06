package com.simplechat.app.zine

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.simplechat.app.App
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.medication.MedicationReminder
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 周日晚自动装订调度与新刊到达通知：
 * AlarmManager（每周日 20:30/21:00/22:00）→ [ZineReceiver] → [ZineBuildJob] → 生成周刊并发出通知。
 */
object ZineScheduler {

    internal const val ACTION_WEEKLY_BIND = "com.simplechat.app.zine.WEEKLY_BIND"
    private const val EXTRA_OPEN_ZINE_ID = "com.simplechat.app.extra.OPEN_ZINE_ID"

    private const val REQUEST_CODE = 2401
    internal const val EXTRA_SUNDAY = "scheduled_sunday"
    private const val NEXT_TRIGGER_MS = "next_trigger_ms"
    private const val NOTIFICATION_ID = 2403
    private const val CHANNEL_ID = "weekly_zine"

    fun init(context: Context) {
        ensureChannel(context)
        sync(context)
    }

    /** 计算下一次周日晚触发时刻（纯函数，单测覆盖）。 */
    fun nextSundayTrigger(now: ZonedDateTime, time: LocalTime): ZonedDateTime {
        val thisSunday = now.toLocalDate().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
        var target = thisSunday.atTime(time).atZone(now.zone)
        if (!target.isAfter(now)) {
            target = thisSunday.plusWeeks(1).atTime(time).atZone(now.zone)
        }
        return target
    }

    fun sync(context: Context) {
        val app = context.applicationContext
        val alarm = app.getSystemService(AlarmManager::class.java) ?: return
        val settings = (app as App).container.zineStore.read().settings
        val schedule = app.getSharedPreferences("zine_schedule", Context.MODE_PRIVATE)
        if (!settings.autoBind) {
            alarm.cancel(alarmIntent(app))
            schedule.edit().clear().apply()
            val scheduler = app.getSystemService(JobScheduler::class.java)
            val service = ComponentName(app, ZineBuildJob::class.java)
            scheduler?.allPendingJobs?.filter { it.service == service }?.forEach { scheduler.cancel(it.id) }
            return
        }
        val now = ZonedDateTime.now()
        // A reboot, an inexact alarm, or Application.onCreate can arrive after the intended Sunday.
        val previousSunday = dueSunday(schedule.getString(EXTRA_SUNDAY, null), schedule.getLong(NEXT_TRIGGER_MS, Long.MAX_VALUE), now)
        if (previousSunday != null && !enqueueBuildJob(app, previousSunday, settings)) {
            alarm.set(AlarmManager.RTC_WAKEUP, now.plusMinutes(15).toInstant().toEpochMilli(), alarmIntent(app))
            return
        }
        val next = nextSundayTrigger(now, settings.parsedDeliveryTime())
        val triggerMs = next.toInstant().toEpochMilli()
        schedule.edit().putString(EXTRA_SUNDAY, next.toLocalDate().toString()).putLong(NEXT_TRIGGER_MS, triggerMs).apply()
        if (MedicationReminder.canScheduleExact(app)) {
            alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, alarmIntent(app))
        } else {
            alarm.setWindow(AlarmManager.RTC_WAKEUP, triggerMs, 20 * 60_000L, alarmIntent(app))
        }
    }

    internal fun dueSunday(storedSunday: String?, triggerMs: Long, now: ZonedDateTime): LocalDate? =
        if (storedSunday != null && triggerMs <= now.toInstant().toEpochMilli()) LocalDate.parse(storedSunday) else null

    private fun enqueueBuildJob(context: Context, sunday: LocalDate, settings: ZineSettings): Boolean {
        val app = context.applicationContext
        val scheduler = app.getSystemService(JobScheduler::class.java) ?: return false
        val id = 100_000 + sunday.toEpochDay().toInt()
        if (scheduler.getPendingJob(id) != null) return true
        val job = JobInfo.Builder(id, ComponentName(app, ZineBuildJob::class.java))
            .setExtras(PersistableBundle().apply { putString(EXTRA_SUNDAY, sunday.toString()) })
            .setPersisted(true)
            .setMinimumLatency(0)
            .apply {
                if (settings.allowBackgroundCloud) {
                    setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    setOverrideDeadline(4 * 60 * 60_000L)
                }
            }
            .build()
        return scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS
    }

    fun showArrivalNotification(context: Context, issue: ZineIssue) {
        if (!MedicationReminder.canPostNotifications(context)) return
        ensureChannel(context)
        val text = LocaleHelper.localizedContext(context)
        val openIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_OPEN_ZINE_ID, issue.id)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = text.getString(R.string.zine_notify_title, issue.vol)
        val body = text.getString(R.string.zine_notify_body, issue.title)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_pill)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification) }
    }

    fun consumeOpenIssueId(intent: Intent?): String? {
        val id = intent?.getStringExtra(EXTRA_OPEN_ZINE_ID)?.takeIf { it.isNotBlank() } ?: return null
        intent.removeExtra(EXTRA_OPEN_ZINE_ID)
        return id
    }

    private fun ensureChannel(context: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            LocaleHelper.localizedContext(context).getString(R.string.zine_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_CODE,
        Intent(context, ZineReceiver::class.java).setAction(ACTION_WEEKLY_BIND),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

class ZineReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.action) {
            ZineScheduler.ACTION_WEEKLY_BIND,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> ZineScheduler.sync(app)
        }
    }
}

class ZineBuildJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val jobs = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val container = (applicationContext as App).container
        val sunday = params.extras.getString(ZineScheduler.EXTRA_SUNDAY)?.let(LocalDate::parse) ?: return false
        jobs[params.jobId] = scope.launch {
            val completed = container.zineGenerator.generateScheduled(sunday)
            jobs.remove(params.jobId)
            jobFinished(params, !completed)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        jobs.remove(params.jobId)?.cancel()
        return (applicationContext as App).container.zineStore.read().settings.autoBind
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
