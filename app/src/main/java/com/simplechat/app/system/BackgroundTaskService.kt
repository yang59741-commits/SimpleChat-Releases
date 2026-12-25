package com.simplechat.app.system

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.simplechat.app.App

/**
 * 轻量 `dataSync` 前台保活服务：
 * - 在流式回复或生图进行期间维持进程优先级，并展示 Android 16 实时更新（超级岛）进度；
 * - 任务全部结束后立即 `stopSelf()`，不常驻后台；
 * - 响应 Android 15+ `onTimeout` 回调，避免触发系统超时异常。
 */
class BackgroundTaskService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val coordinator = (application as? App)?.container?.backgroundTasks
        when (intent?.action) {
            ACTION_STOP_TASK -> {
                coordinator?.stopTask(intent.getStringExtra("task").orEmpty(), intent.getLongExtra("started", -1L), intent.getBooleanExtra("image", false))
                if (coordinator?.currentSummary() == null) stopCleanly()
                return START_NOT_STICKY
            }
            ACTION_STOP_ALL -> {
                coordinator?.stopAllActiveTasks()
                stopCleanly()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopCleanly()
                return START_NOT_STICKY
            }
        }

        val summary = coordinator?.currentSummary()
        if (summary == null) {
            // 若由 startForegroundService 唤起但任务在到达前已结束，先短暂绑定前台再撤下，避免系统报超时异常。
            if (intent?.action == ACTION_START_OR_UPDATE) {
                val fallback = LiveTaskSummary(
                    kind = LiveTaskKind.CHAT,
                    conversationId = "",
                    taskCount = 1,
                    progress = 100,
                    startedAtMs = System.currentTimeMillis(),
                    chatPhase = ChatStreamPhase.RESPONDING,
                )
                promoteForeground(LiveUpdates.buildBackgroundTaskNotification(this, fallback))
            }
            stopCleanly()
            return START_NOT_STICKY
        }

        val notification = LiveUpdates.buildBackgroundTaskNotification(this, summary)
        val started = promoteForeground(notification)

        if (started) {
            running = true
        } else {
            stopCleanly()
        }
        return START_NOT_STICKY
    }

    private fun promoteForeground(notification: android.app.Notification): Boolean = runCatching {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, LiveUpdates.NOTIFY_ID_BACKGROUND_TASK, notification, type)
        true
    }.getOrDefault(false)

    override fun onTimeout(startId: Int, fgsType: Int) {
        timedOut = true
        stopCleanly()
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    private fun stopCleanly() {
        running = false
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        runCatching { NotificationManagerCompat.from(this).cancel(LiveUpdates.NOTIFY_ID_BACKGROUND_TASK) }
        stopSelf()
    }

    companion object {
        const val ACTION_START_OR_UPDATE = "com.simplechat.app.system.BG_TASK_SYNC"
        const val ACTION_STOP = "com.simplechat.app.system.BG_TASK_STOP"
        const val ACTION_STOP_ALL = "com.simplechat.app.system.BG_TASK_STOP_ALL"
        const val ACTION_STOP_TASK = "com.simplechat.app.system.BG_TASK_STOP_ONE"

        @Volatile
        var running: Boolean = false
            private set
        @Volatile private var timedOut = false
        internal fun resetTimeout() { timedOut = false }

        fun startOrUpdate(context: Context, summary: LiveTaskSummary) {
            if (timedOut) return
            val appContext = context.applicationContext
            if (running) {
                // 服务已在前台运行时直接刷新通知，避免反复走 startForegroundService 的系统调度开销。
                val notification = LiveUpdates.buildBackgroundTaskNotification(appContext, summary)
                try {
                    NotificationManagerCompat.from(appContext)
                        .notify(LiveUpdates.NOTIFY_ID_BACKGROUND_TASK, notification)
                } catch (_: SecurityException) {
                    // 用户可以在任务运行时撤销通知权限，后台任务本身仍应继续。
                    return
                }
                return
            }
            val intent = Intent(appContext, BackgroundTaskService::class.java)
                .setAction(ACTION_START_OR_UPDATE)
            runCatching {
                ContextCompat.startForegroundService(appContext, intent)
            }
        }

        fun stop(context: Context) {
            val appContext = context.applicationContext
            if (!running) {
                runCatching {
                    NotificationManagerCompat.from(appContext).cancel(LiveUpdates.NOTIFY_ID_BACKGROUND_TASK)
                }
                return
            }
            running = false
            runCatching {
                appContext.stopService(Intent(appContext, BackgroundTaskService::class.java))
            }
            runCatching {
                NotificationManagerCompat.from(appContext).cancel(LiveUpdates.NOTIFY_ID_BACKGROUND_TASK)
            }
        }
    }
}
