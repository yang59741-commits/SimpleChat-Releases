package com.simplechat.app.media

import android.content.Context
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.Res
import com.simplechat.app.ui.chat.MessageRole
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class RealtimeCallStatus {
    IDLE,
    CONNECTING,
    ACTIVE,
    MUTED,
    ERROR,
}

/**
 * 豆包端到端实时语音通话会话控制器。
 *
 * 负责串起配置读取、WebSocket 协议状态机、全双工音频引擎以及通话轮次落库。
 * 所有 UI 状态都在主线程更新；中断或报错时保留已完成轮次，不自动付费重连，由用户手动继续。
 */
internal class DoubaoVoiceCallController(
    context: Context,
    private val loadConfig: suspend () -> MediaConfig,
    private val buildInstructions: suspend () -> String,
    private val buildHistory: () -> List<RealtimeDialogTurn>,
    private val onTurnCommitted: (
        role: MessageRole,
        providerId: String,
        text: String,
        interrupted: Boolean,
        parentProviderId: String?,
        sessionTurnIds: MutableMap<Pair<MessageRole, String>, String>,
    ) -> Unit,
    private val transport: DoubaoRealtimeTransport = DoubaoRealtimeTransport(),
    private val onStateChanged: () -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val protocolLock = Any()
    private val generation = AtomicInteger(0)

    private var reducer = DoubaoRealtimeReducer()
    private val pendingTurns = mutableListOf<RealtimeAction.CompletedTurn>()
    private var sessionTurnIds = LinkedHashMap<Pair<MessageRole, String>, String>()
    private var readyTimeoutJob: Job? = null
    private var timerJob: Job? = null
    private var callStartedAtElapsed = 0L
    private var connectJob: Job? = null
    private var resumeJob: Job? = null
    private var audioEngine: RealtimeAudioEngine? = null
    private var foreground = true
    @Volatile var keepAliveInBackground: Boolean = false
    private var visualItemId: String? = null
    private var visualEventIds: Set<String> = emptySet()
    private var visualSentAt = 0L
    private var visualDeliveryNotice: String? = null
    private var pickerMuteOnForeground: Boolean? = null
    private var transcriptEpoch = 0

    private var streamAudioActive = false
    private var playerAudioActive = false

    var status by mutableStateOf(RealtimeCallStatus.IDLE)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set
    var statusNotice by mutableStateOf<String?>(null)
        private set
    var visionBusy by mutableStateOf(false)
        private set
    var visionNotice by mutableStateOf<String?>(null)
        private set
    var visionError by mutableStateOf(false)
        private set
    var lastSharedImage by mutableStateOf<Attachment?>(null)
        private set
    var elapsedSeconds by mutableIntStateOf(0)
        private set
    /** 供系统通知 / 超级岛原生 Chronometer 使用的通话起算时间戳。 */
    var connectedAtEpochMs by mutableLongStateOf(0L)
        private set
    var userSpeaking by mutableStateOf(false)
        private set
    var assistantSpeaking by mutableStateOf(false)
        private set
    var speakerphoneOn by mutableStateOf(true)
        private set
    var externalRouteName by mutableStateOf<String?>(null)
        private set
    val transcript = androidx.compose.runtime.mutableStateListOf<CallTranscriptLine>()
    var userLiveText by mutableStateOf("")
        private set
    var assistantLiveText by mutableStateOf("")
        private set
    var lastUserText by mutableStateOf("")
        private set
    var lastAssistantText by mutableStateOf("")
        private set

    private fun createAudioEngine(myGen: Int, preferSpeaker: Boolean) = RealtimeAudioEngine(
        context = appContext,
        initialSpeakerPreference = preferSpeaker,
        onPlaybackActiveChanged = { playing ->
            scope.launch {
                if (myGen != generation.get()) return@launch
                playerAudioActive = playing
                assistantSpeaking = streamAudioActive || playerAudioActive
                onStateChanged()
            }
        },
        onCaptureError = {
            scope.launch {
                if (myGen == generation.get()) failCall(R.string.voicechat_err_audio_device)
            }
        },
        onAudioFocusLost = {
            scope.launch {
                if (myGen == generation.get() && isConnected) {
                    pause(R.string.voicechat_focus_paused)
                }
            }
        },
        onSpeakerphoneChanged = { speaker, name ->
            scope.launch {
                if (myGen == generation.get()) {
                    speakerphoneOn = speaker
                    externalRouteName = name
                    onStateChanged()
                }
            }
        },
    )

    val isConnected: Boolean
        get() = status == RealtimeCallStatus.ACTIVE || status == RealtimeCallStatus.MUTED

    fun start(prepareSession: suspend () -> Unit = {}) {
        if (!foreground && !keepAliveInBackground) return
        if (status == RealtimeCallStatus.CONNECTING || isConnected) return
        val myGen = generation.incrementAndGet()
        teardownRuntime(graceful = false)
        // 服务端的轮次 ID 只属于当前连接；已排队的写库任务仍持有旧映射。
        sessionTurnIds = LinkedHashMap()
        transcript.clear()
        pickerMuteOnForeground = null
        externalRouteName = null
        lastUserText = ""
        lastAssistantText = ""
        elapsedSeconds = 0
        connectedAtEpochMs = 0L
        userLiveText = ""
        assistantLiveText = ""
        userSpeaking = false
        streamAudioActive = false
        playerAudioActive = false
        assistantSpeaking = false
        errorMessage = null
        statusNotice = null
        clearVisionPreview()
        visualItemId = null
        visualEventIds = emptySet()
        status = RealtimeCallStatus.CONNECTING
        onStateChanged()

        connect(myGen, startMuted = false, prepareSession = prepareSession)
    }

    private fun connect(
        myGen: Int,
        startMuted: Boolean,
        restoreSpeaker: Boolean? = null,
        prepareSession: suspend () -> Unit = {},
    ) {
        connectJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                prepareSession()
                val config = withContext(Dispatchers.IO) { loadConfig() }
                if (myGen != generation.get()) return@launch
                DoubaoRealtimeProtocol.validateCredentials(config.speechApiKey, config.speakerId)
                val instructions = buildInstructions()
                val history = buildHistory()
                val createJson = DoubaoRealtimeProtocol.buildSessionCreateJson(
                    speakerId = config.speakerId,
                    instructions = instructions,
                    history = history,
                )
                if (myGen != generation.get()) return@launch

                transcriptEpoch++
                synchronized(protocolLock) {
                    reducer = DoubaoRealtimeReducer().also { fresh ->
                        if (startMuted) fresh.onLocalMute()
                        visualItemId?.let { fresh.onLocalImage(it, "") }
                    }
                }
                val audio = createAudioEngine(myGen, restoreSpeaker ?: true)
                audioEngine = audio
                val audioStarted = withContext(audioDispatcher) {
                    audio.start(startMuted = startMuted, canStartCapture = { isActive }) { packet -> onMicPacket(myGen, packet) }
                }
                if (myGen != generation.get()) return@launch
                if (!audioStarted) {
                    failCall(R.string.voicechat_err_audio_device)
                    return@launch
                }
                speakerphoneOn = audio.speakerphoneOn

                readyTimeoutJob = scope.launch {
                    delay(READY_TIMEOUT_MS)
                    if (myGen == generation.get() && status == RealtimeCallStatus.CONNECTING) {
                        failCall(R.string.voicechat_err_timeout)
                    }
                }

                transport.connect(
                    apiKey = config.speechApiKey,
                    sessionCreateJson = createJson,
                    listener = object : DoubaoRealtimeTransport.Listener {
                        override fun onMessage(text: String) {
                            handleServerMessage(myGen, audio, text)
                        }

                        override fun onClosed(clean: Boolean) {
                            scope.launch {
                                if (myGen != generation.get()) return@launch
                                val closedCleanly = synchronized(protocolLock) { reducer.isClosedCleanly || reducer.isEnding }
                                if (closedCleanly) {
                                    sessionClosed()
                                } else {
                                    failCall(R.string.voicechat_err_disconnected)
                                }
                            }
                        }

                        override fun onFailure(@StringRes messageRes: Int) {
                            scope.launch {
                                if (myGen != generation.get()) return@launch
                                val closedCleanly = synchronized(protocolLock) { reducer.isClosedCleanly || reducer.isEnding }
                                if (closedCleanly) {
                                    sessionClosed()
                                } else {
                                    failCall(messageRes)
                                }
                            }
                        }
                    },
                )
            } catch (cancelled: CancellationException) {
                if (myGen == generation.get()) sessionClosed()
                throw cancelled
            } catch (error: AppTextException) {
                if (myGen == generation.get()) {
                    failCall(error.text.resolve())
                }
            } catch (_: Exception) {
                if (myGen == generation.get()) {
                    failCall(R.string.voicechat_err_connect)
                }
            }
        }
    }

    fun toggleMute() {
        when (status) {
            RealtimeCallStatus.ACTIVE -> {
                synchronized(protocolLock) { reducer.onLocalMute() }
                pauseCapture()
                transport.sendControl(RealtimeControl.PAUSE)
                userSpeaking = false
                status = RealtimeCallStatus.MUTED
                statusNotice = null
                onStateChanged()
            }
            RealtimeCallStatus.MUTED -> resume()
            RealtimeCallStatus.IDLE, RealtimeCallStatus.ERROR, RealtimeCallStatus.CONNECTING -> Unit
        }
    }

    fun pause(@StringRes noticeRes: Int? = null) {
        if (!isConnected || synchronized(protocolLock) { reducer.isPaused }) return
        val actions = synchronized(protocolLock) { collectTurns(reducer.onLocalPause()) }
        pauseCapture()
        transport.sendControl(RealtimeControl.PAUSE)
        transport.sendControl(RealtimeControl.INTERRUPT)
        status = RealtimeCallStatus.MUTED
        statusNotice = noticeRes?.let(Res::get)
        dispatchActions(generation.get(), audioEngine, actions)
        onStateChanged()
    }

    fun resume() {
        if ((!foreground && !keepAliveInBackground) || status != RealtimeCallStatus.MUTED || resumeJob?.isActive == true) return
        val audio = audioEngine ?: return
        val myGen = generation.get()
        statusNotice = null
        resumeJob = scope.launch {
            val resumed = withContext(audioDispatcher) {
                audio.resumeMicrophone(canStartCapture = { isActive }) { packet -> onMicPacket(myGen, packet) }
            }
            if (myGen != generation.get() || status != RealtimeCallStatus.MUTED) return@launch
            if (!resumed) {
                failCall(R.string.voicechat_err_audio_device)
                return@launch
            }
            if (!transport.sendControl(RealtimeControl.RESUME)) {
                failCall(R.string.voicechat_err_send)
                return@launch
            }
            synchronized(protocolLock) { reducer.onLocalResume() }
            status = RealtimeCallStatus.ACTIVE
            onStateChanged()
        }
    }

    fun interrupt() {
        if (status != RealtimeCallStatus.ACTIVE) return
        val actions = synchronized(protocolLock) { collectTurns(reducer.onLocalInterrupt()) }
        transport.sendControl(RealtimeControl.INTERRUPT)
        dispatchActions(generation.get(), audioEngine, actions)
    }

    fun commitTurn() {
        if (status != RealtimeCallStatus.ACTIVE) return
        if (!transport.sendControl(RealtimeControl.COMMIT)) {
            failCall(R.string.voicechat_err_send)
        }
    }

    fun toggleSpeaker() {
        if (isConnected) {
            audioEngine?.let { speakerphoneOn = it.setSpeakerphone(!speakerphoneOn) }
            onStateChanged()
        }
    }

    fun setVisionPending(image: Attachment?, notice: String) {
        visualDeliveryNotice = null
        lastSharedImage = image
        visionBusy = true
        visionError = false
        visionNotice = notice
    }

    fun setVisionResult(notice: String, isError: Boolean) {
        visionBusy = false
        visionError = isError
        visionNotice = notice
    }

    fun clearVisionPreview() {
        visualDeliveryNotice = null
        visionBusy = false
        lastSharedImage = null
        visionNotice = null
        visionError = false
    }

    /** The provider item id also identifies the persisted photo when a reply arrives. */
    fun injectVisualObservation(description: String, messageId: String, deliveryNotice: String): Boolean {
        if (!isConnected) return false
        val itemId = messageId.replace("-", "")
        val prompt = DoubaoRealtimeProtocol.formatVoiceVisionPrompt(description)
        val actions = synchronized(protocolLock) { collectTurns(reducer.onLocalImage(itemId, prompt)) }
        dispatchActions(generation.get(), audioEngine, actions)
        sessionTurnIds[MessageRole.USER to itemId] = messageId
        visualItemId = itemId
        visualDeliveryNotice = deliveryNotice
        val itemEvent = java.util.UUID.randomUUID().toString()
        val responseEvent = java.util.UUID.randomUUID().toString()
        visualEventIds = setOf(itemEvent, responseEvent)
        visualSentAt = SystemClock.elapsedRealtime()
        if (transport.sendRawJson(DoubaoRealtimeProtocol.buildUserTextItemJson(prompt, itemId, itemEvent)) &&
            transport.sendRawJson(DoubaoRealtimeProtocol.buildResponseCreateJson(responseEvent))
        ) return true

        reconnectPreservingCall()
        return false
    }

    private fun reconnectPreservingCall() {
        val startMuted = status == RealtimeCallStatus.MUTED || (!foreground && !keepAliveInBackground)
        val itemId = visualItemId ?: return
        val messageId = sessionTurnIds[MessageRole.USER to itemId] ?: return
        val restoreSpeaker = audioEngine?.preferredSpeakerphone
        val myGen = generation.incrementAndGet()
        visualEventIds = emptySet()
        teardownRuntime(graceful = false)
        sessionTurnIds = linkedMapOf((MessageRole.USER to itemId) to messageId)
        statusNotice = Res.get(R.string.voicechat_vision_syncing)
        status = RealtimeCallStatus.CONNECTING
        onStateChanged()
        visualDeliveryNotice = Res.get(R.string.call_vision_synced)
        connect(myGen, startMuted, restoreSpeaker = restoreSpeaker)
    }

    private fun confirmPhotoDelivery(itemId: String?) {
        if (itemId != null && itemId == visualItemId) {
            visualDeliveryNotice?.let { setVisionResult(it, isError = false) }
            visualDeliveryNotice = null
        }
    }

    fun onForegrounded() {
        foreground = true
        pickerMuteOnForeground?.let { muted ->
            pickerMuteOnForeground = null
            resumeAfterPicker(muted)
        }
    }

    fun resumeAfterPicker(keepMicMuted: Boolean) {
        if (status != RealtimeCallStatus.MUTED) return
        if (!foreground) {
            pickerMuteOnForeground = keepMicMuted
        } else if (keepMicMuted) {
            synchronized(protocolLock) {
                reducer.onLocalResume()
                reducer.onLocalMute()
            }
            statusNotice = null
            onStateChanged()
        } else resume()
    }

    fun onBackgrounded() {
        foreground = false
        if (keepAliveInBackground) return
        when (status) {
            RealtimeCallStatus.ACTIVE -> pause(R.string.voicechat_background_paused)
            RealtimeCallStatus.MUTED -> {
                pause(R.string.voicechat_background_paused)
                if (resumeJob?.isActive == true) pauseCapture()
            }
            RealtimeCallStatus.CONNECTING -> {
                generation.incrementAndGet()
                teardownRuntime(graceful = false)
                status = RealtimeCallStatus.IDLE
                statusNotice = Res.get(R.string.voicechat_background_paused)
                onStateChanged()
            }
            else -> Unit
        }
    }

    fun hangUp() {
        generation.incrementAndGet()
        teardownRuntime(graceful = true)
        connectedAtEpochMs = 0L
        status = RealtimeCallStatus.IDLE
        onStateChanged()
    }

    fun release() {
        foreground = false
        hangUp()
        scope.cancel()
    }

    private fun onMicPacket(myGen: Int, pcm: ByteArray) {
        val sent = synchronized(protocolLock) {
            if (myGen != generation.get() || !reducer.isReady || reducer.isMicMuted || reducer.isEnding) return
            transport.sendAudio(pcm)
        }
        if (!sent) {
            scope.launch {
                if (myGen == generation.get()) failCall(R.string.voicechat_err_send)
            }
        }
    }

    private fun handleServerMessage(myGen: Int, audio: RealtimeAudioEngine, raw: String) {
        val actions = synchronized(protocolLock) {
            if (myGen != generation.get()) return
            collectTurns(reducer.onServerMessage(raw))
        }
        dispatchActions(myGen, audio, actions)
    }

    private fun dispatchActions(myGen: Int, audio: RealtimeAudioEngine?, actions: List<RealtimeAction>) {
        // 音频操作在事件抵达时执行一次；主线程只更新界面和落库。
        for (action in actions) {
            when (action) {
                is RealtimeAction.ClearAudio -> audio?.clearPlayback(action.epoch)
                is RealtimeAction.PlayAudio -> audio?.enqueuePlayback(action.pcm24k, action.epoch)
                else -> Unit
            }
        }
        if (actions.any { it !is RealtimeAction.PlayAudio }) {
            scope.launch { applyActions(myGen, actions) }
        }
    }

    private fun applyActions(myGen: Int, actions: List<RealtimeAction>) {
        if (myGen != generation.get()) return
        persistPendingTurns()
        for (action in actions) {
            when (action) {
                RealtimeAction.SessionReady -> {
                    readyTimeoutJob?.cancel()
                    readyTimeoutJob = null
                    if (status == RealtimeCallStatus.CONNECTING) {
                        confirmPhotoDelivery(visualItemId)
                        statusNotice = null
                        if (connectedAtEpochMs == 0L) {
                            connectedAtEpochMs = System.currentTimeMillis()
                            callStartedAtElapsed = SystemClock.elapsedRealtime()
                        }
                        val muted = synchronized(protocolLock) { reducer.isMicMuted }
                        status = if (muted) RealtimeCallStatus.MUTED else RealtimeCallStatus.ACTIVE
                        if (muted) transport.sendControl(RealtimeControl.PAUSE)
                        startTimer(myGen)
                    }
                }
                RealtimeAction.SessionClosed -> {
                    sessionClosed()
                    return
                }
                is RealtimeAction.UserSpeakingChanged -> {
                    userSpeaking = action.speaking
                    if (action.speaking) statusNotice = null
                }
                is RealtimeAction.UserPartial -> {
                    userLiveText = action.text
                }
                is RealtimeAction.UserTurnDone -> {
                    lastUserText = action.text
                    lastAssistantText = ""
                    userLiveText = ""
                }
                is RealtimeAction.ImageAccepted -> confirmPhotoDelivery(action.itemId)
                is RealtimeAction.AssistantPartial -> {
                    assistantLiveText = action.text
                }
                is RealtimeAction.AssistantTurnDone -> {
                    confirmPhotoDelivery(action.questionId)
                    if (action.questionId != null && action.questionId == visualItemId) visualEventIds = emptySet()
                    lastAssistantText = action.text
                    assistantLiveText = ""
                }
                is RealtimeAction.ClearAudio -> {
                    streamAudioActive = false
                    playerAudioActive = false
                    assistantSpeaking = false
                }
                is RealtimeAction.AssistantSpeakingChanged -> {
                    streamAudioActive = action.speaking
                    assistantSpeaking = streamAudioActive || playerAudioActive
                }
                is RealtimeAction.ProtocolError -> {
                    // Some gateways return a bare server error for an unsupported event.
                    val anonymousRejection = action.sourceEventId == null && action.messageRes == R.string.voicechat_err_server &&
                        (action.namesVisualEvent || SystemClock.elapsedRealtime() - visualSentAt <= 4_000L)
                    if (visualEventIds.isNotEmpty() &&
                        (action.sourceEventId in visualEventIds || anonymousRejection)
                    ) {
                        reconnectPreservingCall()
                        return
                    }
                    failCall(action.messageRes)
                    return
                }
                is RealtimeAction.PlayAudio, is RealtimeAction.UsageUpdated -> Unit
            }
        }
        onStateChanged()
    }

    // 在协议锁内登记已完成轮次，挂断也会交付已解析但尚未轮到主线程处理的消息。
    private fun collectTurns(actions: List<RealtimeAction>): List<RealtimeAction> {
        actions.filterIsInstanceTo(pendingTurns)
        return actions
    }

    private fun persistPendingTurns() {
        val turns = synchronized(protocolLock) {
            if (pendingTurns.isEmpty()) return
            pendingTurns.toList().also { pendingTurns.clear() }
        }
        for (turn in turns) {
            val role = if (turn is RealtimeAction.UserTurnDone) MessageRole.USER else MessageRole.ASSISTANT
            val line = when (turn) {
                is RealtimeAction.UserTurnDone -> CallTranscriptLine(role, "$transcriptEpoch/${turn.providerId}", turn.text)
                is RealtimeAction.AssistantTurnDone -> CallTranscriptLine(role, "$transcriptEpoch/${turn.providerId}", turn.text)
            }
            val index = transcript.indexOfFirst { it.role == role && it.providerId == line.providerId }
            if (index < 0) transcript.add(line) else transcript[index] = line
            when (turn) {
                is RealtimeAction.UserTurnDone ->
                    onTurnCommitted(MessageRole.USER, turn.providerId, turn.text, false, null, sessionTurnIds)
                is RealtimeAction.AssistantTurnDone ->
                    onTurnCommitted(MessageRole.ASSISTANT, turn.providerId, turn.text, turn.interrupted, turn.questionId, sessionTurnIds)
            }
        }
    }

    private fun startTimer(myGen: Int) {
        timerJob?.cancel()
        timerJob = scope.launch {
            while (myGen == generation.get() && isConnected) {
                delay(1_000)
                if (myGen == generation.get() && isConnected) {
                    elapsedSeconds = ((SystemClock.elapsedRealtime() - callStartedAtElapsed) / 1000L).toInt()
                }
            }
        }
    }

    private fun failCall(@StringRes messageRes: Int) = failCall(Res.get(messageRes))

    private fun failCall(message: String) {
        generation.incrementAndGet()
        teardownRuntime(graceful = false)
        connectedAtEpochMs = 0L
        errorMessage = message
        statusNotice = null
        status = RealtimeCallStatus.ERROR
        onStateChanged()
    }

    private fun sessionClosed() {
        generation.incrementAndGet()
        teardownRuntime(graceful = false)
        connectedAtEpochMs = 0L
        status = RealtimeCallStatus.IDLE
        onStateChanged()
    }

    private fun pauseCapture() {
        resumeJob?.cancel()
        resumeJob = null
        audioEngine?.let { audio ->
            audio.stopCapture()
            audioCleanup.launch { audio.pauseMicrophone() }
        }
    }

    private fun teardownRuntime(graceful: Boolean) {
        connectJob?.cancel(); connectJob = null
        resumeJob?.cancel(); resumeJob = null
        readyTimeoutJob?.cancel(); readyTimeoutJob = null
        timerJob?.cancel(); timerJob = null
        val audio = audioEngine
        audioEngine = null
        audio?.stopCapture()
        val finalEpoch = synchronized(protocolLock) {
            if (graceful) collectTurns(reducer.onLocalInterrupt())
            reducer.onLocalEnd()
            reducer.audioEpoch
        }
        persistPendingTurns()
        audio?.let {
            it.clearPlayback(finalEpoch)
            audioCleanup.launch { it.release() }
        }
        if (graceful) {
            transport.requestGracefulEnd()
        } else {
            transport.close(immediate = true)
        }
        userSpeaking = false
        streamAudioActive = false
        playerAudioActive = false
        assistantSpeaking = false
        userLiveText = ""
        assistantLiveText = ""
    }

    companion object {
        private const val READY_TIMEOUT_MS = 15_000L
        // 麦克风立即停录。其余硬件启停（包括旧页面的最后一次释放）按顺序在 IO 线程完成。
        private val audioDispatcher = Dispatchers.IO.limitedParallelism(1)
        private val audioCleanup = CoroutineScope(SupervisorJob() + audioDispatcher)
    }
}

internal data class CallTranscriptLine(val role: MessageRole, val providerId: String, val text: String)
