package com.simplechat.app.media

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Res
import com.simplechat.app.ui.chat.MessageRole
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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
    private var connectJob: Job? = null
    private var resumeJob: Job? = null
    private var audioEngine: RealtimeAudioEngine? = null
    private var foreground = true

    private var streamAudioActive = false
    private var playerAudioActive = false

    var status by mutableStateOf(RealtimeCallStatus.IDLE)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set
    var statusNotice by mutableStateOf<String?>(null)
        private set
    var elapsedSeconds by mutableIntStateOf(0)
        private set
    var userSpeaking by mutableStateOf(false)
        private set
    var assistantSpeaking by mutableStateOf(false)
        private set
    var speakerphoneOn by mutableStateOf(true)
        private set
    var userLiveText by mutableStateOf("")
        private set
    var assistantLiveText by mutableStateOf("")
        private set
    var lastUserText by mutableStateOf("")
        private set
    var lastAssistantText by mutableStateOf("")
        private set

    private fun createAudioEngine(myGen: Int) = RealtimeAudioEngine(
        context = appContext,
        onPlaybackActiveChanged = { playing ->
            scope.launch {
                if (myGen != generation.get()) return@launch
                playerAudioActive = playing
                assistantSpeaking = streamAudioActive || playerAudioActive
            }
        },
        onCaptureError = {
            scope.launch {
                if (myGen == generation.get()) failCall(R.string.voicechat_err_audio_device)
            }
        },
    )

    val isConnected: Boolean
        get() = status == RealtimeCallStatus.ACTIVE || status == RealtimeCallStatus.MUTED

    fun start(resetConversationState: Boolean = false) {
        if (!foreground) return
        if (status == RealtimeCallStatus.CONNECTING || status == RealtimeCallStatus.ACTIVE) return
        if (status == RealtimeCallStatus.MUTED) {
            resume()
            return
        }
        val myGen = generation.incrementAndGet()
        teardownRuntime(graceful = false)
        // 服务端的轮次 ID 只属于当前连接；已排队的写库任务仍持有旧映射。
        sessionTurnIds = LinkedHashMap()
        if (resetConversationState) {
            lastUserText = ""
            lastAssistantText = ""
            elapsedSeconds = 0
        }
        userLiveText = ""
        assistantLiveText = ""
        userSpeaking = false
        streamAudioActive = false
        playerAudioActive = false
        assistantSpeaking = false
        errorMessage = null
        statusNotice = null
        status = RealtimeCallStatus.CONNECTING

        connectJob = scope.launch {
            try {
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

                synchronized(protocolLock) {
                    reducer = DoubaoRealtimeReducer()
                }
                val audio = createAudioEngine(myGen)
                audioEngine = audio
                val audioStarted = withContext(audioDispatcher) {
                    audio.start(canStartCapture = { isActive }) { packet -> onMicPacket(myGen, packet) }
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
            RealtimeCallStatus.ACTIVE -> pause(noticeRes = null)
            RealtimeCallStatus.MUTED -> resume()
            RealtimeCallStatus.IDLE, RealtimeCallStatus.ERROR -> start()
            RealtimeCallStatus.CONNECTING -> Unit
        }
    }

    fun pause(@StringRes noticeRes: Int? = null) {
        if (status != RealtimeCallStatus.ACTIVE) return
        val actions = synchronized(protocolLock) { collectTurns(reducer.onLocalPause()) }
        pauseCapture()
        transport.sendControl(RealtimeControl.PAUSE)
        transport.sendControl(RealtimeControl.INTERRUPT)
        status = RealtimeCallStatus.MUTED
        statusNotice = noticeRes?.let(Res::get)
        dispatchActions(generation.get(), audioEngine, actions)
    }

    fun resume() {
        if (!foreground || status != RealtimeCallStatus.MUTED || resumeJob?.isActive == true) return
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
        if (isConnected) audioEngine?.let { speakerphoneOn = it.setSpeakerphone(!speakerphoneOn) }
    }

    fun onForegrounded() {
        foreground = true
    }

    fun onBackgrounded() {
        foreground = false
        when (status) {
            RealtimeCallStatus.ACTIVE -> pause(R.string.voicechat_background_paused)
            RealtimeCallStatus.MUTED -> {
                if (resumeJob?.isActive == true) {
                    pauseCapture()
                    statusNotice = Res.get(R.string.voicechat_background_paused)
                }
            }
            RealtimeCallStatus.CONNECTING -> {
                generation.incrementAndGet()
                teardownRuntime(graceful = false)
                status = RealtimeCallStatus.IDLE
                statusNotice = Res.get(R.string.voicechat_background_paused)
            }
            else -> Unit
        }
    }

    fun resetForNewConversation() {
        generation.incrementAndGet()
        teardownRuntime(graceful = true)
        sessionTurnIds = LinkedHashMap()
        lastUserText = ""
        lastAssistantText = ""
        userLiveText = ""
        assistantLiveText = ""
        elapsedSeconds = 0
        errorMessage = null
        statusNotice = null
        status = RealtimeCallStatus.IDLE
    }

    fun hangUp() {
        generation.incrementAndGet()
        teardownRuntime(graceful = true)
        status = RealtimeCallStatus.IDLE
    }

    fun release() {
        foreground = false
        hangUp()
        scope.cancel()
    }

    private fun onMicPacket(myGen: Int, pcm: ByteArray) {
        val sent = synchronized(protocolLock) {
            if (myGen != generation.get() || !reducer.isReady || reducer.isPaused || reducer.isEnding) return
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
                        status = RealtimeCallStatus.ACTIVE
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
                is RealtimeAction.AssistantPartial -> {
                    assistantLiveText = action.text
                }
                is RealtimeAction.AssistantTurnDone -> {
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
                    failCall(action.messageRes)
                    return
                }
                is RealtimeAction.PlayAudio, is RealtimeAction.UsageUpdated -> Unit
            }
        }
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
                    elapsedSeconds++
                }
            }
        }
    }

    private fun failCall(@StringRes messageRes: Int) = failCall(Res.get(messageRes))

    private fun failCall(message: String) {
        generation.incrementAndGet()
        teardownRuntime(graceful = false)
        errorMessage = message
        statusNotice = null
        status = RealtimeCallStatus.ERROR
    }

    private fun sessionClosed() {
        generation.incrementAndGet()
        teardownRuntime(graceful = false)
        status = RealtimeCallStatus.IDLE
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
