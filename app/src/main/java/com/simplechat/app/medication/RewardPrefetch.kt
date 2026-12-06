package com.simplechat.app.medication

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import com.simplechat.app.App
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * 奖励图的后台预生成：提醒前 [LEAD_HOURS] 小时左右先画好，提醒通知里就能放模糊预览，
 * 打开打卡页也不用再等「冲洗」。
 *
 * 链路：AlarmManager（[ACTION_PREPARE]，不需要精确）→ [MedicationReceiver] → JobScheduler（等有网）
 * → [RewardPrepareJob] 调 [RewardEngine.prepare]。生成要半分钟以上，广播接收器的 10 秒不够，所以转给 Job。
 *
 * 没赶上也没关系：通知照常弹（只是没有预览），进打卡页时还会自动补生成。
 */
internal object RewardPrefetch {

    const val ACTION_PREPARE = "com.simplechat.app.medication.PREPARE_REWARD"
    const val EXTRA_DAY = "day"

    /** 最早提前多久开始画。闹钟是一小时的窗口，实际在提醒前 1～2 小时之间。 */
    const val LEAD_HOURS = 2L
    private val WINDOW: Duration = Duration.ofMinutes(60)

    private const val REQUEST_CODE = 2
    private const val JOB_ID = 2213

    /** 下一次预生成：什么时候开始、画的是哪一天（提醒时刻归日，见 [MedicationSchedule.doseDay]）的图。 */
    data class Plan(val at: ZonedDateTime, val day: LocalDate, val reminder: ZonedDateTime)

    /**
     * 纯函数，单测覆盖。
     *
     * @param after 从这个时刻之后的提醒算起（刚预生成完某一天，就传那天的提醒时刻，排到下一天）。
     */
    fun plan(now: ZonedDateTime, time: LocalTime, after: ZonedDateTime = now): Plan {
        val reminder = MedicationSchedule.nextTrigger(after, time)
        val earliest = reminder.minusHours(LEAD_HOURS)
        // 离提醒已经不到两小时（刚开的开关、刚改的时间）：一分钟后就开始
        val at = if (earliest.isAfter(now)) earliest else now.plusMinutes(1)
        return Plan(at, MedicationSchedule.doseDay(reminder), reminder)
    }

    /**
     * 按当前设置重排（或取消）预生成闹钟。提醒和奖励图都开着才排。
     * 开关、改时间、开机、每晚提醒响时都会调到，重复调用无害。
     */
    fun sync(context: Context, after: ZonedDateTime? = null) {
        val app = context.applicationContext
        val alarm = app.getSystemService(AlarmManager::class.java) ?: return
        val container = (app as App).container
        val medication = container.medicationStore.read()
        if (!medication.enabled || !container.rewardStore.read().settings.enabled) {
            alarm.cancel(alarmIntent(app, null))
            return
        }
        val now = ZonedDateTime.now()
        val plan = plan(now, medication.reminderTime, after ?: now)
        // 窗口别越过提醒时刻：赶不上提醒就失去了预生成的意义
        val window = Duration.between(plan.at, plan.reminder).coerceIn(Duration.ofMinutes(1), WINDOW)
        alarm.setWindow(
            AlarmManager.RTC_WAKEUP,
            plan.at.toInstant().toEpochMilli(),
            window.toMillis(),
            alarmIntent(app, plan.day),
        )
    }

    /** 闹钟响了：交给 JobScheduler 等网络，再排下一天。 */
    fun onAlarm(context: Context, intent: Intent) {
        val app = context.applicationContext
        val day = intent.getStringExtra(EXTRA_DAY)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (day != null && !day.isBefore(currentDay(app))) {
            val job = JobInfo.Builder(JOB_ID, ComponentName(app, RewardPrepareJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setExtras(PersistableBundle().apply { putString(EXTRA_DAY, day.toString()) })
                .build()
            app.getSystemService(JobScheduler::class.java)?.schedule(job)
        }
        val time = MedicationReminder.store(app).read().reminderTime
        sync(app, after = day?.let { MedicationSchedule.reminderAt(it, ZonedDateTime.now(), time) })
    }

    /**
     * 此刻「当前打卡窗口」是哪一天的（见 [MedicationSchedule.currentDose]）。
     * 预生成的图早于它就是过期的：这一次的补打卡时限已过，图再也揭晓不了。
     */
    fun currentDay(context: Context): LocalDate {
        val state = MedicationReminder.store(context).read()
        return MedicationSchedule.currentDose(ZonedDateTime.now(), state.reminderTime, state.graceHours).day
    }

    /** 同一个 requestCode：重排时覆盖旧的，取消时不用管 extra。 */
    private fun alarmIntent(context: Context, day: LocalDate?): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_CODE,
        Intent(context, MedicationReceiver::class.java)
            .setAction(ACTION_PREPARE)
            .apply { day?.let { putExtra(EXTRA_DAY, it.toString()) } },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

/**
 * 预生成的后台任务。生成本身跑在 [RewardEngine] 的应用级作用域里，这里只负责
 * 「在有网的时候把进程叫起来，并且等它画完再放手」。
 */
class RewardPrepareJob : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        val day = params.extras.getString(RewardPrefetch.EXTRA_DAY)
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return false
        // 等网络等到了补打卡时限之后：那张已经用不上了
        if (day.isBefore(RewardPrefetch.currentDay(applicationContext))) return false
        // 已经有图 / 正在画 / 今天自动重试次数用完 / 没配置好：都不用等
        val task = (applicationContext as App).container.rewardEngine.prepare(day) ?: return false
        task.invokeOnCompletion { jobFinished(params, false) }
        return true
    }

    /** 系统要收回时不打断生成（它在应用级作用域里），也不要求重排 —— 进打卡页时会补。 */
    override fun onStopJob(params: JobParameters): Boolean = false
}
