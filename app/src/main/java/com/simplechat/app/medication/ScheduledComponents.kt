package com.simplechat.app.medication

import android.app.job.JobParameters
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.simplechat.app.App
import com.simplechat.app.checkin.CheckInReminder
import com.simplechat.app.checkin.CheckInSchedule
import com.simplechat.app.checkin.RewardEngine
import com.simplechat.app.checkin.RewardPrefetch
import java.time.LocalDate
import java.time.ZonedDateTime

// Android persists these manifest component names for pending alarms and scheduled jobs.
/**
 * 两类事件：
 * - 闹钟响（[CheckInReminder.ACTION_REMIND]）：今晚还没打卡就弹通知，并排下一天；
 * - 开机 / 改时间 / 改时区 / App 更新：闹钟会丢或者时刻变了，重排一次。
 *
 * 打卡本身不经过这里 —— 必须拍照，只能在 App 里完成。
 */
class MedicationReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val store = CheckInReminder.store(app)
        when (intent.action) {
            CheckInReminder.ACTION_REMIND -> {
                val state = store.read()
                if (!state.enabled) return
                CheckInReminder.schedule(app)
                val day = CheckInSchedule.currentWindow(ZonedDateTime.now(), state.reminderTime, state.graceHours).day
                if (day !in state.records) {
                    CheckInReminder.showNotification(app)
                    CheckInReminder.scheduleFollowUp(app, 1)
                }
            }

            CheckInReminder.ACTION_FOLLOW_UP -> {
                val state = store.read()
                if (!state.enabled) return
                // 打过卡了、或者已经过了补打卡时限（这一次作废）：不再催
                val now = ZonedDateTime.now()
                if (!CheckInSchedule.isOverdue(now, state.records.keys, state.reminderTime, state.graceHours)) return
                val attempt = intent.getIntExtra(CheckInReminder.EXTRA_ATTEMPT, 1)
                CheckInReminder.showNotification(app, followUp = attempt)
                if (attempt < CheckInReminder.MAX_FOLLOW_UPS) CheckInReminder.scheduleFollowUp(app, attempt + 1)
            }

            RewardPrefetch.ACTION_PREPARE -> RewardPrefetch.onAlarm(app, intent)

            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> if (store.read().enabled) CheckInReminder.schedule(app)
        }
    }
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
