package com.simplechat.app.memory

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
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.simplechat.app.App
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.media.FlashSpeechTableSummarizer
import com.simplechat.app.medication.MedicationReminder
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.requestPlainText
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 主动记忆轻触达的时间解析与调度纯函数（不依赖 Android，供 JVM 单测覆盖）。
 */
object MemoryReminderTime {

    private val FMT_DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private val FMT_SHORT = DateTimeFormatter.ofPattern("MM-dd HH:mm")
    private val FMT_TIME = DateTimeFormatter.ofPattern("HH:mm")

    internal fun formatDateTime(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(epochMs).atZone(zone).format(FMT_DATE_TIME)

    /**
     * 解析 `YYYY-MM-DD HH:mm` / `YYYY-MM-DDTHH:mm` / `YYYY-MM-DD` 为本地时区毫秒时间戳。
     * 无法解析或格式异常时返回 null。
     */
    fun parseIsoDateTime(
        raw: String?,
        zone: ZoneId = ZoneId.systemDefault(),
        defaultHour: Int = 9,
    ): Long? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val normalized = text.replace('T', ' ').replace('/', '-')
        val dateOnly = Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})$""").matchEntire(normalized)
        if (dateOnly != null) {
            val y = dateOnly.groupValues[1].toIntOrNull() ?: return null
            val m = dateOnly.groupValues[2].toIntOrNull() ?: return null
            val d = dateOnly.groupValues[3].toIntOrNull() ?: return null
            return runCatching {
                LocalDate.of(y, m, d).atTime(defaultHour.coerceIn(0, 23), 0).atZone(zone).toInstant().toEpochMilli()
            }.getOrNull()
        }
        val dateTime = Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})\s+(\d{1,2}):(\d{1,2})(?::(\d{1,2}))?$""")
            .matchEntire(normalized) ?: return null
        val y = dateTime.groupValues[1].toIntOrNull() ?: return null
        val m = dateTime.groupValues[2].toIntOrNull() ?: return null
        val d = dateTime.groupValues[3].toIntOrNull() ?: return null
        val hh = dateTime.groupValues[4].toIntOrNull() ?: return null
        val mm = dateTime.groupValues[5].toIntOrNull() ?: return null
        val ss = dateTime.groupValues[6].ifEmpty { "0" }.toInt()
        return runCatching {
            LocalDateTime.of(y, m, d, hh, mm, ss).atZone(zone).toInstant().toEpochMilli()
        }.getOrNull()
    }

    /** 条目是否还处于「待触达」状态（设了提醒时间且自该时间以来尚未触达过）。 */
    fun isPendingReminder(entry: MemoryEntry): Boolean {
        val target = entry.remindAt ?: return false
        val last = entry.remindedAt ?: return true
        return last < target
    }

    /** 找出距离此刻最近的下一条未来待触达记忆。 */
    fun nextUpcoming(entries: List<MemoryEntry>, nowMs: Long): MemoryEntry? =
        entries
            .filter { isPendingReminder(it) && (it.remindAt ?: 0L) > nowMs }
            .minByOrNull { it.remindAt ?: Long.MAX_VALUE }

    /** 长时间关机或未授权时，未投递的提醒保留到下次可以通知。 */
    fun dueEntries(entries: List<MemoryEntry>, nowMs: Long): List<MemoryEntry> =
        entries
            .filter { entry ->
                val target = entry.remindAt ?: return@filter false
                isPendingReminder(entry) && target <= nowMs
            }
            .sortedBy { it.remindAt }

    internal fun applyAction(entry: MemoryEntry, expectedAt: Long, snooze: Boolean, now: Long): MemoryEntry {
        if (entry.remindAt != expectedAt || isPendingReminder(entry)) return entry
        return if (snooze) entry.copy(remindAt = snoozeOneDay(expectedAt, now), remindedAt = null)
        else entry.copy(remindAt = null, remindedAt = now)
    }

    /** 文案准备完成后，在记忆存储锁内重新核对条目并发通知。 */
    internal fun deliver(
        state: MemoryState, expected: MemoryEntry, now: Long, post: () -> Boolean,
    ): Pair<MemoryState, Boolean> {
        if (!state.enabled || !state.remindersEnabled || (expected.remindAt ?: Long.MAX_VALUE) > now ||
            !isPendingReminder(expected) || state.entries.none { it == expected }) return state to true
        if (!post()) return state to false
        return state.copy(entries = state.entries.map { if (it.id == expected.id) it.copy(remindedAt = now) else it }) to true
    }

    /** 在记忆存储锁内先原子提交 `remindedAt = now`，由调用方在提交成功后再弹通知，避免写盘失败或崩溃导致重复提醒。 */
    internal fun claimDelivery(
        state: MemoryState,
        expected: MemoryEntry,
        now: Long,
    ): Pair<MemoryState, Boolean> {
        if (!state.enabled || !state.remindersEnabled || (expected.remindAt ?: Long.MAX_VALUE) > now ||
            !isPendingReminder(expected) || state.entries.none { it == expected }) return state to false
        return state.copy(entries = state.entries.map { if (it.id == expected.id) it.copy(remindedAt = now) else it }) to true
    }

    /** 延至本地明天的原提醒时刻；未指定原时刻时使用 09:00。 */
    fun snoozeOneDay(baseEpochMs: Long?, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val nowZoned = Instant.ofEpochMilli(nowMs).atZone(zone)
        val time = baseEpochMs?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalTime() } ?: LocalTime.of(9, 0)
        return nowZoned.toLocalDate().plusDays(1).atTime(time).atZone(zone).toInstant().toEpochMilli()
    }

    /** 界面展示用的简短提醒标签。 */
    fun formatLabel(epochMs: Long, nowMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String {
        val target = Instant.ofEpochMilli(epochMs).atZone(zone)
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return when (target.toLocalDate()) {
            today -> "今天 ${target.format(FMT_TIME)}"
            today.plusDays(1) -> "明天 ${target.format(FMT_TIME)}"
            else -> if (target.year == today.year) target.format(FMT_SHORT) else target.format(FMT_DATE_TIME)
        }
    }

    /** 构造轻量 LLM 轻触达问候提示词（1～2 句自然关心，不发 Markdown、不带引号）。 */
    fun buildCheckInPrompt(entry: MemoryEntry, assistantName: String, personaHint: String): String = buildString {
        appendLine("你是$assistantName，正在给用户发一条手机通知栏里的「轻触达关心」消息。")
        if (personaHint.isNotBlank()) {
            appendLine("角色语气参考：${personaHint.trim().take(200)}")
        }
        appendLine("用户此前留下的长期记忆：")
        if (entry.topic.isNotBlank()) appendLine("- 话题：${entry.topic}")
        appendLine("- 内容：${entry.content}")
        append("请只写 1 到 2 句简短、温柔、自然的问候（不超过 45 个字），像朋友顺手发来的一条消息，不要带引号、不要 Markdown、不要编号。")
    }

    fun sanitizeGreeting(raw: String?): String? {
        val cleaned = raw?.trim()
            ?.removePrefix("“")?.removeSuffix("”")
            ?.removePrefix("\"")?.removeSuffix("\"")
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            .orEmpty()
        return cleaned.take(90).takeIf { it.length >= 4 }
    }
}

data class MemoryCheckInLaunch(
    val memoryId: String,
    val topic: String,
    val content: String,
    val greeting: String,
)

/**
 * 以本地闹钟唤起提醒任务，通知文案可由已配置的模型生成。
 */
object MemoryReminderScheduler {

    internal const val ACTION_CHECK_IN = "com.simplechat.app.memory.CHECK_IN"
    internal const val ACTION_SNOOZE_TOMORROW = "com.simplechat.app.memory.SNOOZE_TOMORROW"
    internal const val ACTION_MARK_DONE = "com.simplechat.app.memory.MARK_DONE"

    internal const val EXTRA_MEMORY_ID = "memory_id"
    internal const val EXTRA_REMIND_AT = "memory_remind_at"
    private const val EXTRA_LAUNCH_ID = "com.simplechat.app.extra.MEMORY_CHECKIN_ID"
    private const val EXTRA_LAUNCH_TOPIC = "com.simplechat.app.extra.MEMORY_CHECKIN_TOPIC"
    private const val EXTRA_LAUNCH_CONTENT = "com.simplechat.app.extra.MEMORY_CHECKIN_CONTENT"
    private const val EXTRA_LAUNCH_GREETING = "com.simplechat.app.extra.MEMORY_CHECKIN_GREETING"

    private const val CHANNEL_ID = "memory_checkin"
    private const val ALARM_REQUEST_CODE = 2501
    private const val JOB_ID = 2502
    private const val NOTIFICATION_ID = 2510

    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scheduling = Mutex()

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
        val store = (app as? App)?.container?.memoryStore ?: return
        val state = runCatching { store.read() }.getOrNull() ?: return
        if (!state.enabled || !state.remindersEnabled || !canNotify(app)) {
            alarm.cancel(alarmIntent(app))
            app.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
            return
        }
        val now = System.currentTimeMillis()
        // 如果已有刚到点的待触达记忆（比如刚开机错过了 10 分钟），直接调度一次 Job
        val due = MemoryReminderTime.dueEntries(state.entries, now)
        if (due.isNotEmpty()) {
            enqueueCheckInJob(app)
        }
        val next = MemoryReminderTime.nextUpcoming(state.entries, now)
        if (next?.remindAt == null) {
            alarm.cancel(alarmIntent(app))
            return
        }
        val intent = alarmIntent(app)
        if (MedicationReminder.canScheduleExact(app)) {
            alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.remindAt, intent)
        } else {
            alarm.setWindow(AlarmManager.RTC_WAKEUP, next.remindAt, 10 * 60_000L, intent)
        }
    }

    private fun enqueueCheckInJob(app: Context) {
        val scheduler = app.getSystemService(JobScheduler::class.java) ?: return
        if (scheduler.getPendingJob(JOB_ID) != null) return
        val job = JobInfo.Builder(JOB_ID, ComponentName(app, MemoryReminderJob::class.java))
            .setOverrideDeadline(10_000L) // 离线也可运行（走本地温暖兜底模板）
            .build()
        scheduler.schedule(job)
    }

    internal fun canNotify(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return manager.areNotificationsEnabled() && MedicationReminder.canPostNotifications(context) &&
            manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    internal fun showNotification(
        context: Context,
        entry: MemoryEntry,
        assistantName: String,
        body: String,
    ): Boolean {
        ensureChannel(context)
        if (!canNotify(context)) return false
        val text = LocaleHelper.localizedContext(context)
        val time = entry.remindAt ?: return false
        val identity = Uri.Builder().scheme("simplechat").authority("memory-reminder")
            .appendPath(entry.id).appendPath(time.toString()).build()

        val openIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent(context, MainActivity::class.java)
                .setData(identity)
                .putExtra(EXTRA_LAUNCH_ID, entry.id)
                .putExtra(EXTRA_LAUNCH_TOPIC, entry.topic)
                .putExtra(EXTRA_LAUNCH_CONTENT, entry.content)
                .putExtra(EXTRA_LAUNCH_GREETING, body)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val snoozeIntent = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID,
            Intent(context, MemoryReminderReceiver::class.java)
                .setData(identity)
                .setAction(ACTION_SNOOZE_TOMORROW)
                .putExtra(EXTRA_REMIND_AT, time)
                .putExtra(EXTRA_MEMORY_ID, entry.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val doneIntent = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID,
            Intent(context, MemoryReminderReceiver::class.java)
                .setData(identity)
                .setAction(ACTION_MARK_DONE)
                .putExtra(EXTRA_REMIND_AT, time)
                .putExtra(EXTRA_MEMORY_ID, entry.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val safeName = assistantName.trim().ifBlank { text.getString(R.string.assistant_default_name) }
        val title = if (entry.topic.isNotBlank()) {
            text.getString(R.string.memory_checkin_notify_title_topic, safeName, entry.topic)
        } else {
            text.getString(R.string.memory_checkin_notify_title, safeName)
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_memory)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .addAction(0, text.getString(R.string.memory_checkin_action_snooze), snoozeIntent)
            .addAction(0, text.getString(R.string.memory_checkin_action_done), doneIntent)
            .build()

        return try {
            NotificationManagerCompat.from(context).notify(notificationTag(entry.id, time), NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    internal fun dismissNotification(context: Context, memoryId: String, time: Long) {
        NotificationManagerCompat.from(context).cancel(notificationTag(memoryId, time), NOTIFICATION_ID)
    }

    fun consumeLaunch(intent: Intent?): MemoryCheckInLaunch? {
        val id = intent?.getStringExtra(EXTRA_LAUNCH_ID)?.takeIf { it.isNotBlank() } ?: return null
        val topic = intent.getStringExtra(EXTRA_LAUNCH_TOPIC).orEmpty()
        val content = intent.getStringExtra(EXTRA_LAUNCH_CONTENT).orEmpty()
        val greeting = intent.getStringExtra(EXTRA_LAUNCH_GREETING).orEmpty()
        intent.removeExtra(EXTRA_LAUNCH_ID)
        intent.removeExtra(EXTRA_LAUNCH_TOPIC)
        intent.removeExtra(EXTRA_LAUNCH_CONTENT)
        intent.removeExtra(EXTRA_LAUNCH_GREETING)
        return MemoryCheckInLaunch(id, topic, content, greeting)
    }

    internal fun notificationTag(memoryId: String, time: Long) = "memory:$memoryId:$time"

    private fun ensureChannel(context: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            LocaleHelper.localizedContext(context).getString(R.string.memory_checkin_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        ALARM_REQUEST_CODE,
        Intent(context, MemoryReminderReceiver::class.java)
            .setAction(ACTION_CHECK_IN),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

class MemoryReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    MemoryReminderScheduler.ACTION_SNOOZE_TOMORROW, MemoryReminderScheduler.ACTION_MARK_DONE -> {
                        val id = intent.getStringExtra(MemoryReminderScheduler.EXTRA_MEMORY_ID) ?: return@launch
                        if (!intent.hasExtra(MemoryReminderScheduler.EXTRA_REMIND_AT)) return@launch
                        val time = intent.getLongExtra(MemoryReminderScheduler.EXTRA_REMIND_AT, 0)
                        (app as App).container.memoryStore.applyReminderAction(
                            id, time, intent.action == MemoryReminderScheduler.ACTION_SNOOZE_TOMORROW,
                        )
                        MemoryReminderScheduler.dismissNotification(app, id, time)
                    }
                    MemoryReminderScheduler.ACTION_CHECK_IN, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED,
                    Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED,
                    NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED,
                    NotificationManager.ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED -> Unit
                    else -> return@launch
                }
                MemoryReminderScheduler.sync(app)
            } catch (error: Exception) {
                android.util.Log.w("MemoryReminder", "Could not apply the reminder event", error)
            } finally {
                pending.finish()
            }
        }
    }
}

/**
 * 轻量后台任务：到点后为长期记忆生成 1 句自然关心并弹出通知，随后重排下一条提醒。
 */
class MemoryReminderJob : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext as App
        running = scope.launch {
            val retry = try {
                withContext(Dispatchers.IO) { processDue(app) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                android.util.Log.w("MemoryReminder", "Reminder delivery failed; scheduling a retry", error)
                true
            }
            running = null
            jobFinished(params, retry)
            if (!retry) MemoryReminderScheduler.syncAsync(app)
        }
        return true
    }

    private suspend fun processDue(app: App): Boolean {
        val store = app.container.memoryStore
        while (MemoryReminderScheduler.canNotify(app)) {
            currentCoroutineContext().ensureActive()
            val state = store.read()
            if (!state.enabled || !state.remindersEnabled) return false
            val target = MemoryReminderTime.dueEntries(state.entries, System.currentTimeMillis()).firstOrNull() ?: return false
            val (name, body) = greeting(app, target, allowBackgroundCloud = state.backgroundReminderCloud)
            if (!MemoryReminderScheduler.canNotify(app)) return false
            val jobContext = currentCoroutineContext()
            val deliveryNow = System.currentTimeMillis()
            // 先在锁内持久化 remindedAt = deliveryNow，提交成功后再弹通知，避免写盘失败或崩溃造成重复通知。
            val claimed = store.restore { latest ->
                jobContext.ensureActive()
                if (!MemoryReminderScheduler.canNotify(app)) latest to false
                else MemoryReminderTime.claimDelivery(latest, target, deliveryNow)
            }
            if (claimed) {
                val posted = MemoryReminderScheduler.showNotification(app, target, name, body)
                if (!posted) {
                    runCatching {
                        store.restore { latest ->
                            val current = latest.entries.firstOrNull { it.id == target.id }
                            if (current != null && current.remindAt == target.remindAt && current.remindedAt == deliveryNow) {
                                latest.copy(entries = latest.entries.map {
                                    if (it.id == target.id) it.copy(remindedAt = target.remindedAt) else it
                                }) to Unit
                            } else latest to Unit
                        }
                    }
                    return MemoryReminderScheduler.canNotify(app)
                }
            }
        }
        return false
    }

    private suspend fun greeting(
        app: App,
        target: MemoryEntry,
        allowBackgroundCloud: Boolean = false,
    ): Pair<String, String> {
        val textCtx = LocaleHelper.localizedContext(app)
        val stored = runCatching { app.container.settingsStore.flow.first() }.getOrNull()
        val assistantName = stored?.resolvedAssistantName(app)
            ?: textCtx.getString(R.string.assistant_default_name)

        val fallback = textCtx.getString(
            R.string.memory_checkin_fallback_body,
            target.topic.ifBlank { target.content.take(24) },
        )
        if (!allowBackgroundCloud) return assistantName to fallback
        val current = app.container.memoryStore.read()
        if (!current.enabled || !current.remindersEnabled || !current.backgroundReminderCloud || target !in current.entries) {
            return assistantName to fallback
        }

        val llmBody = if (stored != null && (stored.hasKey || stored.providerId == ProviderKind.OPENCODE_GO.name)) {
            val kind = runCatching { ProviderKind.valueOf(stored.providerId) }.getOrDefault(ProviderKind.DEEPSEEK)
            val model = FlashSpeechTableSummarizer.selectFlashModel(stored, kind)
            if (model != null) {
                runCatching {
                    withTimeoutOrNull(12_000L) {
                        app.container.chatApi.requestPlainText(
                            stored = stored,
                            model = model,
                            openCodeSessionId = app.container.openCodeSessionId,
                            systemPrompt = "你是温暖自然的贴身陪伴助手，只输出简短通知文案。",
                            userPrompt = MemoryReminderTime.buildCheckInPrompt(target, assistantName, stored.globalSystemPrompt),
                            maxTokens = 120,
                            temperature = 0.7,
                        )
                    }
                }.getOrNull()?.let(MemoryReminderTime::sanitizeGreeting)
            } else null
        } else null

        return assistantName to (llmBody ?: fallback)
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        running = null
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
