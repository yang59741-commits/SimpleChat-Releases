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
import java.time.ZonedDateTime

/**
 * 从打卡日的分界点起准备奖励图，等上一天的打卡结果确定后再计算里程碑。
 *
 * 链路：AlarmManager（[ACTION_PREPARE]，不需要精确）→ [MedicationReceiver] → JobScheduler（等有网）
 * → [RewardPrepareJob] 调 [RewardEngine.prepare]。生成要半分钟以上，广播接收器的 10 秒不够，所以转给 Job。
 *
 * 没赶上也没关系：通知照常弹（只是没有预览），进打卡页时还会自动补生成。
 */
internal object RewardPrefetch {

    const val ACTION_PREPARE = "com.simplechat.app.medication.PREPARE_REWARD"
    const val EXTRA_DAY = "day"

    private val WINDOW: Duration = Duration.ofMinutes(10)

    private const val REQUEST_CODE = 2
    private const val JOB_ID = 2213

    data class Plan(val at: ZonedDateTime, val day: LocalDate)

    /** 刚开启或重启时，仍可揭晓的当日图尽快补画。已交给后台的任务直接排到下一打卡日。 */
    fun plan(now: ZonedDateTime, state: MedicationState, prepared: Boolean = false): Plan {
        val today = state.todayDose(now)
        val start = MedicationSchedule.preparationAt(today.day, now.zone)
        val catchUp = if (start.isBefore(now)) now.plusMinutes(1) else start
        if (!prepared && today.day !in state.records && catchUp.isBefore(today.closesAt)) {
            return Plan(catchUp, today.day)
        }
        val next = today.day.plusDays(1)
        return Plan(MedicationSchedule.preparationAt(next, now.zone), next)
    }

    /**
     * 按当前设置重排（或取消）预生成闹钟。提醒和奖励图都开着才排。
     * 开关、改时间、开机、每晚提醒响时都会调到，重复调用无害。
     */
    fun sync(context: Context, dispatched: LocalDate? = null) {
        val app = context.applicationContext
        val alarm = app.getSystemService(AlarmManager::class.java) ?: return
        val container = (app as App).container
        val medication = container.medicationStore.read()
        val rewards = container.rewardStore.read()
        if (!medication.enabled || !rewards.settings.enabled) {
            alarm.cancel(alarmIntent(app, null))
            app.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
            return
        }
        val now = ZonedDateTime.now()
        val today = MedicationSchedule.doseDay(now)
        val plan = plan(now, medication, prepared = dispatched == today || today in rewards.images)
        alarm.setWindow(
            AlarmManager.RTC_WAKEUP,
            plan.at.toInstant().toEpochMilli(),
            WINDOW.toMillis(),
            alarmIntent(app, plan.day),
        )
    }

    /** 闹钟响了：交给 JobScheduler 等网络，再排下一天。 */
    fun onAlarm(context: Context, intent: Intent) {
        val app = context.applicationContext
        val day = intent.getStringExtra(EXTRA_DAY)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (day != null && canPrepare(app, day)) {
            val job = JobInfo.Builder(JOB_ID, ComponentName(app, RewardPrepareJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setExtras(PersistableBundle().apply { putString(EXTRA_DAY, day.toString()) })
                .build()
            app.getSystemService(JobScheduler::class.java)?.schedule(job)
        }
        sync(app, dispatched = day)
    }

    /** 闹钟延迟、等待网络或更换时区后，重新核对打卡日，不能提前画明天的图。 */
    internal fun canPrepare(context: Context, day: LocalDate): Boolean {
        val state = MedicationReminder.store(context).read()
        val today = state.todayDose(ZonedDateTime.now())
        return state.enabled && day == today.day && !today.expired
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
        if (!RewardPrefetch.canPrepare(applicationContext, day)) return false
        // 已经有图 / 正在画 / 今天自动重试次数用完 / 没配置好：都不用等
        val task = (applicationContext as App).container.rewardEngine.prepare(day) ?: return false
        task.invokeOnCompletion { jobFinished(params, false) }
        return true
    }

    /** 系统要收回时不打断生成（它在应用级作用域里），也不要求重排 —— 进打卡页时会补。 */
    override fun onStopJob(params: JobParameters): Boolean = false
}
