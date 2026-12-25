package com.simplechat.app.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.simplechat.app.App
import com.simplechat.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class AppUpdateDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val updates get() = (application as App).container.appUpdates
    private var observer: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL) {
            updates.cancel()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val notifications = getSystemService(NotificationManager::class.java)
        val title = getString(R.string.update_download_title)
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_LOW))
        val cancel = PendingIntent.getService(
            this, ID, Intent(this, AppUpdateDownloadService::class.java).setAction(CANCEL),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title).setOnlyAlertOnce(true).setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(android.R.string.cancel), cancel)
        try {
            // Even a transfer that finished before service startup must acknowledge the foreground request.
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
            ServiceCompat.startForeground(this, ID, builder.setProgress(100, 0, true).build(), type)
        } catch (_: RuntimeException) {
            updates.interrupted()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        observer?.cancel()
        observer = scope.launch {
            updates.state.map { it.progress }.distinctUntilChanged().collect { percent ->
                if (percent == null) {
                    stopSelf(startId)
                } else if (notifications.areNotificationsEnabled()) {
                    val text = if (percent == 100) getString(R.string.update_verifying)
                        else getString(R.string.update_downloading, percent)
                    try {
                        notifications.notify(ID, builder.setContentText(text).setProgress(100, percent, false).build())
                    } catch (_: SecurityException) {
                        // A permission revocation must not prevent observing the end of the download.
                        return@collect
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTimeout(startId: Int, fgsType: Int) {
        updates.interrupted()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private companion object {
        const val ID = 48193
        const val CHANNEL = "app_update_download"
        const val CANCEL = "com.simplechat.app.update.CANCEL"
    }
}
