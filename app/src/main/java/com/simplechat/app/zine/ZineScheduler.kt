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
import com.simplechat.app.medication.MedicationSchedule
import com.simplechat.app.medication.MedicationState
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
 * 周刊自动装订调度与新刊到达通知：
 * - 开启「周日打卡后再出刊」且开启打卡提醒时，周日打卡后由 [onMedicationCheckedIn] 立即触发装订，
 *   AlarmManager 仅作为周日补卡窗口关闭后的兜底闹钟（避免 21:00 提前出刊漏掉周日满勤印章）；
 * - 未开启打卡联动时，按设定的周日晚/周一早时刻触发 [ZineReceiver] → [ZineBuildJob]。
 */
object ZineScheduler {

    internal const val ACTION_WEEKLY_BIND = "com.simplechat.app.zine.WEEKLY_BIND"
    private const val EXTRA_OPEN_ZINE_ID = "com.simplechat.app.extra.OPEN_ZINE_ID"

    private const val REQUEST_CODE = 2401
    internal const val EXTRA_SUNDAY = "scheduled_sunday"
    private const val NEXT_TRIGGER_MS = "next_trigger_ms"
    private const val NOTIFICATION_ID = 2403
    private const val CHANNEL_ID = "weekly_zine"

    internal data class ScheduledBindPlan(
        val sunday: LocalDate,
        val triggerAt: ZonedDateTime,
        val waitingForMedication: Boolean,
    )

    fun init(context: Context) {
        ensureChannel(context)
        val app = context.applicationContext as? App
        if (app != null) {
            runCatching {
                app.container.zineStore.syncMedication(
                    medicationState = app.container.medicationStore.read(),
                    rewardState = app.container.rewardStore.read(),
                )
            }
        }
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

    /** 周日打卡补卡窗口结束后的兜底出刊时刻：落在凌晨 00:00..07:59 时顺延到次日 08:00，不半夜打扰。 */
    internal fun medicationFallbackTrigger(
        sunday: LocalDate,
        now: ZonedDateTime,
        medicationState: MedicationState,
    ): ZonedDateTime {
        val opens = MedicationSchedule.reminderAt(sunday, now, medicationState.reminderTime)
        val grace = medicationState.graceHours
            .coerceIn(MedicationSchedule.MIN_GRACE_HOURS, MedicationSchedule.MAX_GRACE_HOURS)
            .toLong()
        val closes = opens.plusHours(grace)
        return if (closes.toLocalDate().isAfter(sunday) && closes.toLocalTime().isBefore(LocalTime.of(8, 0))) {
            closes.toLocalDate().atTime(8, 0).atZone(now.zone)
        } else {
            closes
        }
    }

    /**
     * 计算下一次自动装订计划（纯函数，单测覆盖）：
     * - 开启「周日打卡后再出刊」且打卡提醒开启时，在周日打卡窗口结束前不提前出刊，
     *   仅预约窗口关闭后的兜底闹钟（正常打卡会由 [onMedicationCheckedIn] 提前触发）；
     * - 若关闭联动或未开启打卡提醒，按固定时间（周日 HH:mm 或周一 08:00）调度。
     */
    internal fun nextBindPlan(
        now: ZonedDateTime,
        settings: ZineSettings,
        medicationState: MedicationState,
        alreadyAutoBoundWeekIds: Set<String> = emptySet(),
    ): ScheduledBindPlan {
        val zone = now.zone
        if (settings.waitForMedication && medicationState.enabled) {
            val recentSunday = now.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
            val recentWeekId = ZineCompiler.weekWindow(recentSunday, zone).id
            if (recentWeekId !in alreadyAutoBoundWeekIds) {
                val recentFallback = medicationFallbackTrigger(recentSunday, now, medicationState)
                if (recentFallback.isAfter(now)) {
                    return ScheduledBindPlan(
                        sunday = recentSunday,
                        triggerAt = recentFallback,
                        waitingForMedication = true,
                    )
                }
            }
            var nextSunday = now.toLocalDate().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
            if (!nextSunday.isAfter(recentSunday)) {
                nextSunday = recentSunday.plusWeeks(1)
            }
            while (ZineCompiler.weekWindow(nextSunday, zone).id in alreadyAutoBoundWeekIds) {
                nextSunday = nextSunday.plusWeeks(1)
            }
            return ScheduledBindPlan(
                sunday = nextSunday,
                triggerAt = medicationFallbackTrigger(nextSunday, now, medicationState),
                waitingForMedication = true,
            )
        }

        if (settings.isMondayMorningDelivery) {
            var sunday = now.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
            var trigger = sunday.plusDays(1).atTime(8, 0).atZone(zone)
            while (!trigger.isAfter(now) || ZineCompiler.weekWindow(sunday, zone).id in alreadyAutoBoundWeekIds) {
                sunday = sunday.plusWeeks(1)
                trigger = sunday.plusDays(1).atTime(8, 0).atZone(zone)
            }
            return ScheduledBindPlan(sunday = sunday, triggerAt = trigger, waitingForMedication = false)
        }

        var trigger = nextSundayTrigger(now, settings.parsedDeliveryTime())
        var sunday = trigger.toLocalDate()
        while (ZineCompiler.weekWindow(sunday, zone).id in alreadyAutoBoundWeekIds) {
            sunday = sunday.plusWeeks(1)
            trigger = sunday.atTime(settings.parsedDeliveryTime()).atZone(zone)
        }
        return ScheduledBindPlan(sunday = sunday, triggerAt = trigger, waitingForMedication = false)
    }

    private fun syncMedicationAndNotifyCovers(app: App, day: LocalDate? = null) {
        val before = app.container.zineStore.read().issues.associate { it.id to it.coverFile }
        val changed = app.container.zineStore.syncMedication(
            medicationState = app.container.medicationStore.read(),
            rewardState = app.container.rewardStore.read(),
            day = day,
        )
        if (!changed) return
        val after = app.container.zineStore.read().issues
        for (issue in after) {
            val nextCover = issue.coverFile
            if (nextCover != null && nextCover != before[issue.id] &&
                issue.magazineCoverFile == null && issue.magazineSource() != null
            ) {
                app.container.zineGenerator.magazineCovers.onCoverChanged(issue.id, scheduled = true)
            }
        }
    }

    /**
     * 完成一次打卡后调用：
     * 1. 若当周周刊已生成，立即将本次打卡印章与满勤徽章同步回填；
     * 2. 若打卡的是周日的记录且开启了「周日打卡后再出刊」，立即触发本周周刊自动装订。
     */
    fun onMedicationCheckedIn(context: Context, day: LocalDate) {
        val app = context.applicationContext as? App ?: return
        syncMedicationAndNotifyCovers(app, day = day)

        val zineState = app.container.zineStore.read()
        val settings = zineState.settings
        if (day.dayOfWeek == DayOfWeek.SUNDAY && settings.autoBind && settings.waitForMedication) {
            val weekId = ZineCompiler.weekWindow(day).id
            if (zineState.needsScheduledIssue(weekId)) {
                enqueueBuildJob(app, day, settings, latencyMs = 2_000L)
            }
        }
        sync(app)
    }

    /** 撤销打卡、奖励图落盘或修改打卡提醒时间/开关/补卡时限后同步周刊印章与闹钟。 */
    fun onMedicationStateChanged(context: Context, day: LocalDate? = null) {
        val app = context.applicationContext as? App ?: return
        syncMedicationAndNotifyCovers(app, day = day)
        sync(app)
    }

    fun sync(context: Context) {
        val app = context.applicationContext
        val alarm = app.getSystemService(AlarmManager::class.java) ?: return
        val container = (app as App).container
        val zineState = container.zineStore.read()
        val settings = zineState.settings
        val medState = container.medicationStore.read()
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
        if (previousSunday != null) {
            val prevWeekId = ZineCompiler.weekWindow(previousSunday, now.zone).id
            val deferForMed = settings.waitForMedication &&
                medState.enabled &&
                previousSunday !in medState.records &&
                medicationFallbackTrigger(previousSunday, now, medState).isAfter(now)
            if (!deferForMed && zineState.needsScheduledIssue(prevWeekId) && !enqueueBuildJob(app, previousSunday, settings)) {
                alarm.set(AlarmManager.RTC_WAKEUP, now.plusMinutes(15).toInstant().toEpochMilli(), alarmIntent(app))
                return
            }
        }
        val boundWeekIds = zineState.issues.filter { it.autoBound }.mapTo(HashSet()) { it.id }
        val plan = nextBindPlan(now, settings, medState, boundWeekIds)
        val triggerMs = plan.triggerAt.toInstant().toEpochMilli()
        schedule.edit().putString(EXTRA_SUNDAY, plan.sunday.toString()).putLong(NEXT_TRIGGER_MS, triggerMs).apply()
        if (MedicationReminder.canScheduleExact(app)) {
            alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, alarmIntent(app))
        } else {
            alarm.setWindow(AlarmManager.RTC_WAKEUP, triggerMs, 20 * 60_000L, alarmIntent(app))
        }
    }

    internal fun dueSunday(storedSunday: String?, triggerMs: Long, now: ZonedDateTime): LocalDate? =
        if (storedSunday != null && triggerMs <= now.toInstant().toEpochMilli()) LocalDate.parse(storedSunday) else null

    private fun enqueueBuildJob(
        context: Context,
        sunday: LocalDate,
        settings: ZineSettings,
        latencyMs: Long = 0L,
    ): Boolean {
        val app = context.applicationContext
        val scheduler = app.getSystemService(JobScheduler::class.java) ?: return false
        val id = 100_000 + sunday.toEpochDay().toInt()
        if (scheduler.getPendingJob(id) != null) return true
        val job = JobInfo.Builder(id, ComponentName(app, ZineBuildJob::class.java))
            .setExtras(PersistableBundle().apply { putString(EXTRA_SUNDAY, sunday.toString()) })
            .setPersisted(true)
            .setMinimumLatency(latencyMs)
            .apply {
                if (settings.allowBackgroundCloud) {
                    setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    setOverrideDeadline(4 * 60 * 60_000L)
                }
            }
            .build()
        return scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS
    }

    fun dismissArrivalNotification(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val current = manager.activeNotifications.firstOrNull { it.id == NOTIFICATION_ID && it.tag == null } ?: return
        val body = current.notification.extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString() ?: return
        if (body.checkInText() != body) manager.cancel(NOTIFICATION_ID)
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
        val privateCheckIns = MedicationReminder.store(context).read().privacyEnabled
        val displayTitle = if (privateCheckIns) issue.title.checkInText() else issue.title
        val body = text.getString(R.string.zine_notify_body, ZineCompiler.sanitizeDisplayText(displayTitle))
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_zine)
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
            var synced = false
            val completed = container.zineGenerator.generateScheduled(sunday) {
                synced = true
                ZineScheduler.sync(applicationContext)
            }
            if (completed && !synced) ZineScheduler.sync(applicationContext)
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
