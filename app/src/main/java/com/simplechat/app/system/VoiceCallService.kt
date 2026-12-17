package com.simplechat.app.system

import android.Manifest
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.LocaleHelper

/**
 * 实时语音通话 `microphone` 前台服务：
 * - 让豆包全双工语音通话在熄屏、锁屏或切换到其他应用时保持麦克风采集与播音不断流；
 * - 同步推送 Android 16 实时更新（超级岛）与通知栏静音/挂断按钮；
 * - 从多任务划掉应用（`onTaskRemoved`）或触发系统超时（`onTimeout`）时自动挂断并释放硬件。
 */
class VoiceCallService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val session = (application as? App)?.container?.voiceCallSession
        when (intent?.action) {
            ACTION_TOGGLE_MUTE -> {
                session?.toggleMuteFromNotification()
                if (session?.isLiveCall != true) stopCleanly()
                return START_NOT_STICKY
            }
            ACTION_HANG_UP -> {
                session?.hangUpFromNotification()
                stopCleanly()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopCleanly()
                return START_NOT_STICKY
            }
        }

        val snapshot = session?.currentLiveSnapshot()
        if (snapshot == null) {
            if (intent?.action == ACTION_START_OR_UPDATE) {
                val fallback = VoiceCallLiveSnapshot(
                    assistantName = (application as? App)?.container?.settingsStore?.resolvedAssistantName(this)
                        ?: LocaleHelper.localizedContext(this).getString(R.string.assistant_default_name),
                    phase = CallLivePhase.CONNECTING,
                    connectedAtEpochMs = 0L,
                )
                promoteForeground(LiveUpdates.buildVoiceCallNotification(this, fallback))
            }
            stopCleanly()
            return START_NOT_STICKY
        }

        val notification = LiveUpdates.buildVoiceCallNotification(this, snapshot)
        if (promoteForeground(notification)) {
            running = true
        } else {
            running = false
            stopCleanly()
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 用户从最近任务主动划掉应用时直接挂断，绝不留悬空麦克风会话。
        (application as? App)?.container?.voiceCallSession?.hangUpFromNotification()
        stopCleanly()
        super.onTaskRemoved(rootIntent)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        (application as? App)?.container?.voiceCallSession?.hangUpFromNotification()
        stopCleanly()
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    private fun promoteForeground(notification: Notification): Boolean {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return runCatching {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                0
            }
            ServiceCompat.startForeground(this, LiveUpdates.NOTIFY_ID_VOICE_CALL, notification, type)
            true
        }.getOrDefault(false)
    }

    private fun stopCleanly() {
        running = false
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        runCatching { NotificationManagerCompat.from(this).cancel(LiveUpdates.NOTIFY_ID_VOICE_CALL) }
        stopSelf()
    }

    companion object {
        const val ACTION_START_OR_UPDATE = "com.simplechat.app.system.VOICE_CALL_SYNC"
        const val ACTION_TOGGLE_MUTE = "com.simplechat.app.system.VOICE_CALL_TOGGLE_MUTE"
        const val ACTION_HANG_UP = "com.simplechat.app.system.VOICE_CALL_HANG_UP"
        const val ACTION_STOP = "com.simplechat.app.system.VOICE_CALL_STOP"

        @Volatile
        var running: Boolean = false
            private set

        fun startOrUpdate(context: Context, snapshot: VoiceCallLiveSnapshot): Boolean {
            val appContext = context.applicationContext
            if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return false
            }
            if (running) {
                val notification = LiveUpdates.buildVoiceCallNotification(appContext, snapshot)
                runCatching {
                    NotificationManagerCompat.from(appContext)
                        .notify(LiveUpdates.NOTIFY_ID_VOICE_CALL, notification)
                }
                return true
            }
            val intent = Intent(appContext, VoiceCallService::class.java)
                .setAction(ACTION_START_OR_UPDATE)
            return runCatching {
                ContextCompat.startForegroundService(appContext, intent)
                true
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            val appContext = context.applicationContext
            if (!running) {
                runCatching {
                    NotificationManagerCompat.from(appContext).cancel(LiveUpdates.NOTIFY_ID_VOICE_CALL)
                }
                return
            }
            running = false
            runCatching {
                appContext.stopService(Intent(appContext, VoiceCallService::class.java))
            }
            runCatching {
                NotificationManagerCompat.from(appContext).cancel(LiveUpdates.NOTIFY_ID_VOICE_CALL)
            }
        }
    }
}
