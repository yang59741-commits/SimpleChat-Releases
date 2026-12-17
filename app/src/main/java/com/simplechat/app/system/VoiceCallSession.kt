package com.simplechat.app.system

import android.content.Context
import android.os.PowerManager
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.data.SettingsStore
import com.simplechat.app.data.userMessage
import com.simplechat.app.media.DoubaoVoiceCallController
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.media.RealtimeCallStatus
import com.simplechat.app.ui.chat.RealtimeChatSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 应用级实时语音通话宿主（由 [com.simplechat.app.AppContainer] 持有）。
 *
 * 把通话控制器从单页 `remember` 提升到应用级后：
 * 1. 熄屏、锁屏、切到微信等其他 App 时，依靠 [VoiceCallService]（`microphone` 前台服务）
 *    与限时 `PARTIAL_WAKE_LOCK` 保持全双工通话不中断；
 * 2. 在通话页按返回可「收起」到聊天页顶部浮条，随时点回通话页，红键或通知栏挂断才真正结束；
 * 3. 点开超级岛 / 通知栏卡片可直接回到当前通话，不重复建连。
 */
class VoiceCallSession(
    context: Context,
    private val settingsStore: SettingsStore,
    private val mediaConfigStore: MediaConfigStore,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val powerManager = appContext.getSystemService(PowerManager::class.java)
    private var wakeLock: PowerManager.WakeLock? = null

    @Volatile private var backgroundKeepAlive: Boolean = true
    @Volatile private var assistantName: String = ""
    @Volatile private var lastSnapshot: VoiceCallLiveSnapshot? = null
    @Volatile private var serviceRequested: Boolean = false

    private var activeChat: RealtimeChatSession? = null
    private var captionRefresh: kotlinx.coroutines.Job? = null
    private var lastNotificationAt = 0L
    internal val photoCallId: String?
        get() = activeChat?.callId?.takeIf { controller.isConnected }

    internal val controller: DoubaoVoiceCallController = DoubaoVoiceCallController(
        context = appContext,
        loadConfig = { mediaConfigStore.flow.first() },
        buildInstructions = { checkNotNull(activeChat).currentInstructions() },
        buildHistory = { checkNotNull(activeChat).currentHistory() },
        onTurnCommitted = { role, providerId, text, interrupted, parentProviderId, sessionTurnIds ->
            checkNotNull(activeChat).recordTurn(role, providerId, text, interrupted, parentProviderId, sessionTurnIds)
        },
        onStateChanged = ::syncSystemState,
    )

    val isLiveCall: Boolean
        get() = controller.status == RealtimeCallStatus.CONNECTING ||
            controller.status == RealtimeCallStatus.ACTIVE ||
            controller.status == RealtimeCallStatus.MUTED

    init {
        scope.launch {
            settingsStore.flow.collect { stored ->
                backgroundKeepAlive = stored.backgroundVoiceCallEnabled
                controller.keepAliveInBackground = backgroundKeepAlive
                assistantName = stored.resolvedAssistantName(appContext)
                if (isLiveCall) syncSystemState()
            }
        }
    }

    fun onAppForegrounded() {
        controller.onForegrounded()
    }

    fun onAppBackgrounded() {
        val keepAlive = backgroundKeepAlive && (VoiceCallService.running || serviceRequested)
        controller.keepAliveInBackground = keepAlive
        controller.onBackgrounded()
    }

    internal fun start(assistantName: String, prepareChat: suspend () -> RealtimeChatSession) {
        if (isLiveCall) return
        this.assistantName = assistantName
        controller.keepAliveInBackground = backgroundKeepAlive
        if (backgroundKeepAlive) {
            val initial = VoiceCallLiveSnapshot(
                assistantName = assistantName,
                phase = CallLivePhase.CONNECTING,
                connectedAtEpochMs = 0L,
                speakerphoneOn = controller.speakerphoneOn,
            )
            serviceRequested = VoiceCallService.startOrUpdate(appContext, initial)
            controller.keepAliveInBackground = serviceRequested
        } else {
            serviceRequested = false
        }
        controller.start {
            val chat = prepareChat()
            if (currentCoroutineContext().isActive) activeChat = chat else chat.finish()
        }
    }

    fun hangUp() {
        controller.hangUp()
    }

    /** 语音通话中「拍给 TA 看」：调用视觉模型转译画面 → 写入当前会话历史 → 注入实时通话上下文。 */
    internal fun sharePhotoDuringCall(
        callId: String,
        importImage: suspend () -> Attachment,
        assistantDisplayName: String,
        describe: suspend (Attachment) -> String,
    ): kotlinx.coroutines.Job? {
        val chat = activeChat ?: return null
        if (callId != photoCallId || controller.visionBusy) return null
        val textCtx = LocaleHelper.localizedContext(appContext)
        val reading = textCtx.getString(R.string.voicechat_vision_reading)
        controller.setVisionPending(null, reading)
        return chat.launchPhoto {
            try {
                val attachment = importImage()
                if (activeChat !== chat) return@launchPhoto
                controller.setVisionPending(attachment, reading)
                val description = describe(attachment).trim()
                if (activeChat !== chat) return@launchPhoto
                if (description.isEmpty()) {
                    controller.setVisionResult(textCtx.getString(R.string.voicechat_vision_failed), isError = true)
                    return@launchPhoto
                }
                val caption = textCtx.getString(R.string.voicechat_vision_user_caption, assistantDisplayName)
                val message = chat.recordImageTurn(attachment, caption, description)
                if (activeChat !== chat) return@launchPhoto
                if (message == null) {
                    controller.setVisionResult(textCtx.getString(R.string.voicechat_vision_failed), isError = true)
                } else {
                    controller.setVisionResult(textCtx.getString(R.string.voicechat_vision_saved_only), isError = false)
                    controller.injectVisualObservation(
                        description, message.id, textCtx.getString(R.string.voicechat_vision_sent, assistantDisplayName),
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (activeChat === chat) controller.setVisionResult(e.userMessage(), isError = true)
            }
        }
    }

    fun toggleMuteFromNotification() {
        scope.launch {
            controller.toggleMute()
            syncSystemState()
        }
    }

    fun hangUpFromNotification() {
        scope.launch {
            hangUp()
        }
    }

    fun currentLiveSnapshot(): VoiceCallLiveSnapshot? {
        val status = controller.status
        val phase = when (status) {
            RealtimeCallStatus.CONNECTING -> CallLivePhase.CONNECTING
            RealtimeCallStatus.MUTED -> CallLivePhase.MUTED
            RealtimeCallStatus.ACTIVE -> when {
                controller.userSpeaking -> CallLivePhase.LISTENING
                controller.assistantSpeaking -> CallLivePhase.SPEAKING
                else -> CallLivePhase.CONNECTED
            }
            RealtimeCallStatus.IDLE, RealtimeCallStatus.ERROR -> return null
        }
        val caption = controller.assistantLiveText.ifBlank {
            controller.userLiveText.ifBlank { controller.lastAssistantText }
        }
        return VoiceCallLiveSnapshot(
            assistantName = assistantName,
            phase = phase,
            connectedAtEpochMs = controller.connectedAtEpochMs,
            caption = caption,
            speakerphoneOn = controller.speakerphoneOn,
        )
    }

    private fun syncSystemState() {
        val snapshot = currentLiveSnapshot()
        if (snapshot == null) {
            val closedChat = activeChat
            activeChat = null
            controller.clearVisionPreview()
            releaseSystemResources()
            closedChat?.finish()
            return
        }

        if (backgroundKeepAlive) acquireWakeLock() else releaseWakeLock()

        if (!backgroundKeepAlive) {
            if (VoiceCallService.running || serviceRequested) {
                serviceRequested = false
                VoiceCallService.stop(appContext)
            }
            lastSnapshot = null
            return
        }

        val prev = lastSnapshot
        val phaseChanged = prev == null ||
            prev.assistantName != snapshot.assistantName ||
            prev.phase != snapshot.phase ||
            prev.connectedAtEpochMs != snapshot.connectedAtEpochMs ||
            prev.speakerphoneOn != snapshot.speakerphoneOn
        val now = android.os.SystemClock.elapsedRealtime()
        if (!phaseChanged && (VoiceCallService.running || serviceRequested)) {
            if (prev?.caption?.takeLast(120) == snapshot.caption.takeLast(120)) return
            val wait = 650L - (now - lastNotificationAt)
            if (wait > 0) {
                if (captionRefresh == null) captionRefresh = scope.launch {
                    kotlinx.coroutines.delay(wait)
                    captionRefresh = null
                    syncSystemState()
                }
                return
            }
        }

        captionRefresh?.cancel()
        captionRefresh = null
        lastNotificationAt = now
        lastSnapshot = snapshot
        serviceRequested = VoiceCallService.startOrUpdate(appContext, snapshot)
        controller.keepAliveInBackground = serviceRequested
    }

    private fun releaseSystemResources() {
        captionRefresh?.cancel()
        captionRefresh = null
        serviceRequested = false
        lastSnapshot = null
        releaseWakeLock()
        VoiceCallService.stop(appContext)
    }

    private fun acquireWakeLock() {
        val existing = wakeLock
        if (existing?.isHeld == true) return
        val lock = existing ?: powerManager?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "SimpleChat:VoiceCall",
        )?.apply {
            setReferenceCounted(false)
            wakeLock = this
        } ?: return
        runCatching { lock.acquire(WAKE_LOCK_TIMEOUT_MS) }
    }

    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        runCatching { if (lock.isHeld) lock.release() }
    }

    private companion object {
        const val WAKE_LOCK_TIMEOUT_MS = 2 * 60 * 60 * 1000L
    }
}
