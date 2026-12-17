package com.simplechat.app.media.offline

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.simplechat.app.App
import com.simplechat.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** Keep a user-initiated model transfer alive while its progress is visible in notifications. */
class OfflineModelDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val manager get() = (application as App).container.offlineAsrModelManager

    override fun onCreate() {
        super.onCreate()
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel(
            CHANNEL, getString(R.string.offline_asr_section_title), NotificationManager.IMPORTANCE_LOW,
        ))
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_voice_bars)
            .setContentTitle(getString(R.string.asr_downloading_title))
            .setOnlyAlertOnce(true).setOngoing(true)
        startForeground(ID, builder.setProgress(100, 0, true).build())
        scope.launch {
            var lastPercent = -1
            manager.state.collect { state ->
                if (state is OfflineAsrModelState.Downloading) {
                    val percent = (state.progress * 100).toInt()
                    if (percent != lastPercent) {
                        lastPercent = percent
                        notifications.notify(ID, builder.setProgress(100, percent, false).build())
                    }
                } else stopSelf()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onTimeout(startId: Int, fgsType: Int) {
        manager.cancelDownload()
        stopSelf()
    }
    override fun onDestroy() {
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private companion object {
        const val ID = 48192
        const val CHANNEL = "offline_model_download"
    }
}
