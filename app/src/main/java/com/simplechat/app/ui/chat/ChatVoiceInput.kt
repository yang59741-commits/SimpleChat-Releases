package com.simplechat.app.ui.chat

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.AppContainer
import com.simplechat.app.R
import com.simplechat.app.data.Res
import com.simplechat.app.media.CloudSpeechOutputController
import com.simplechat.app.media.offline.OfflineSenseVoiceEngine
import com.simplechat.app.media.offline.OfflineSpeechButton
import com.simplechat.app.media.offline.labelRes
import com.simplechat.app.ui.common.VoiceInputEnabled
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class ChatVoiceInput(
    val voice: VoiceInputController?,
    val hasMicrophonePermission: Boolean,
    val onHoldStart: () -> Unit,
    val onHoldEnd: () -> Unit,
    val onHoldCancel: () -> Unit,
    val sendSignal: Int,
    val isRecording: () -> Boolean,
    val offlineControl: @Composable () -> Unit,
    val error: String?,
    val dismissError: () -> Unit,
)

/** 录音跟随当前草稿及编辑目标，切换时取消旧任务，权限结果也只交给原草稿。 */
@Composable
internal fun rememberChatVoiceInput(
    vm: ChatViewModel,
    composer: ChatComposer,
    editId: String?,
    draftScope: CoroutineScope,
    appContainer: AppContainer,
    speaker: CloudSpeechOutputController,
): ChatVoiceInput {
    val context = LocalContext.current
    val offlineAsrManager = appContainer.offlineAsrModelManager
    var recording by remember(draftScope) {
        mutableStateOf<OfflineSenseVoiceEngine.Recording?>(null)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(draftScope, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) recording?.stop()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            recording?.cancel()
        }
    }

    /*
     * ── 语音输入 / 朗读 ──────────────────────────────────
     *
     * `voiceBase` 记住"按下麦克风之前输入框里已经有什么"：系统的中间结果是
     * **累计全文**（不是增量），所以每次都用 base + 最新结果重写，
     * 而不是往上追加 —— 否则说到第三个字时输入框里会出现三份前两个字。
     */
    var voiceBase by remember { mutableStateOf("") }
    var speechError by remember { mutableStateOf<String?>(null) }
    // VoiceInputEnabled == false 时跳过初始化，消除每次进页的 SpeechRecognizer.isRecognitionAvailable Binder IPC。
    val voice = if (VoiceInputEnabled) {
        rememberVoiceInput(onText = { text ->
            val (_, currentSticker) = splitDraft(composer.input.value)
            composer.input.value = withDraftSticker(voiceBase + text, currentSticker)
        })
    } else null
    val haptic = LocalHapticFeedback.current

    fun startOfflineVoiceNow() {
        if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
            vm.currentConversationId.orEmpty() != composer.key || composer.editing.value?.id != editId ||
            recording != null || !composer.loaded || vm.isSubmittingChatInput
        ) return
        speaker.stop()
        val offlineSenseVoice = appContainer.offlineSenseVoice
        val capture = offlineSenseVoice.startRecording()
        if (capture == null) {
            speechError = Res.get(R.string.offline_asr_mic_failed)
            return
        }
        recording = capture
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        draftScope.launch {
            try {
                val result = offlineSenseVoice.transcribeRecording(capture)
                if (capture.cancelled) return@launch
                if (vm.currentConversationId.orEmpty() != composer.key || composer.editing.value?.id != editId) return@launch
                val spoken = result.text.trim()
                if (spoken.isNotEmpty()) {
                    val emotionNote = if (offlineAsrManager.preferences.value.includeEmotionHint && result.emotion.isExpressive) {
                        val emoLabel = Res.get(result.emotion.labelRes)
                        if (emoLabel.isNotBlank()) " " + Res.get(R.string.offline_asr_emotion_cue, emoLabel) else ""
                    } else ""
                    composer.input.value = appendOfflineTranscript(composer.input.value, spoken + emotionNote)
                } else speechError = Res.get(R.string.asr_no_speech)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                speechError = Res.get(R.string.asr_trial_failed)
            } finally {
                capture.stop()
                recording = null
            }
        }
    }

    var permissionDraft by remember { mutableStateOf<CoroutineScope?>(null) }
    val offlineMicLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val requestedHere = permissionDraft === draftScope
        permissionDraft = null
        if (requestedHere) {
            if (!granted) speechError = Res.get(R.string.offline_asr_mic_denied)
            else if (!offlineAsrManager.preferences.value.holdToSpeak) startOfflineVoiceNow()
        }
    }

    fun toggleOfflineVoice() {
        recording?.let {
            it.stop()
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startOfflineVoiceNow()
        } else {
            permissionDraft = draftScope
            offlineMicLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    /*
     * 麦克风权限的当前状态。
     *
     * 要**可观察**：用户可能在系统设置里刚授权完回来，这时"长按说话"应该立刻可用，
     * 而不是等下一次重组才悄悄生效。授权回调里也主动刷一次。
     */
    /** 松手后是否要直接发送；以及驱动发送的信号值。 */
    var sendAfterVoice by remember { mutableStateOf(false) }
    var voiceSendSignal by remember { mutableIntStateOf(0) }

    var hasMicrophonePermission by remember {
        mutableStateOf(
            VoiceInputEnabled &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val microphonePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasMicrophonePermission = granted
        if (granted && voice != null) {
            voiceBase = splitDraft(composer.input.value).first
            voice.start()
        } else if (!granted) {
            speechError = Res.get(R.string.voice_permission_denied)
        }
    }

    // 松手后：识别一结束就发送；没识别到字则提示，不弹键盘
    val voiceListening = voice?.state?.listening == true
    LaunchedEffect(voiceListening) {
        if (!voiceListening && sendAfterVoice) {
            sendAfterVoice = false
            if (composer.input.value.isBlank()) {
                speechError = Res.get(R.string.voice_empty)
            } else {
                voiceSendSignal++
            }
        }
    }

    /** 点麦克风：没在录 → 先确认权限再开录；正在录 → 收尾并出结果。 */
    fun toggleVoice() {
        val activeVoice = voice ?: return
        if (activeVoice.state.listening) {
            activeVoice.stop()
            return
        }
        // 用可观察的那份状态，避免"设置里刚授权过、这里还认为没权限"
        if (hasMicrophonePermission) {
            voiceBase = splitDraft(composer.input.value).first
            activeVoice.start()
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // 识别失败 / 朗读失败都以 banner 告知：与附件报错同一套呈现
    val voiceError = voice?.state?.error
    LaunchedEffect(voiceError) {
        voiceError?.let {
            speechError = it
            voice.consumeError()
        }
    }
    // 重新朗读时播放器会清掉上次错误，避免在输入栏再留一份旧提示。
    val playbackError = speaker.error?.takeUnless { speaker.needsConfiguration }

    return ChatVoiceInput(
        voice = voice,
        hasMicrophonePermission = hasMicrophonePermission,
        onHoldStart = {
            val activeVoice = voice
            if (activeVoice != null) {
                voiceBase = splitDraft(composer.input.value).first
                val wasListening = activeVoice.state.listening
                activeVoice.start()
                if (!wasListening && activeVoice.state.listening) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                }
            }
        },
        onHoldEnd = {
            sendAfterVoice = true
            voice?.stop()
        },
        onHoldCancel = {
            sendAfterVoice = false
            voice?.cancel()
        },
        sendSignal = voiceSendSignal,
        isRecording = { recording != null },
        offlineControl = {
            val prefs by offlineAsrManager.preferences.collectAsStateWithLifecycle()
            OfflineSpeechButton(
                recording, appContainer.offlineSenseVoice, prefs.holdToSpeak, ::toggleOfflineVoice,
                onRelease = { recording?.stop() },
            )
        },
        error = playbackError ?: speechError,
        dismissError = { if (playbackError != null) speaker.consumeError() else speechError = null },
    )
}

internal fun appendOfflineTranscript(draft: String, spoken: String): String {
    val sticker = attachedDraftSticker(draft)
    val text = sticker?.let { draft.removeSuffix(it.token).removeSuffix("\n") } ?: draft
    return withDraftSticker(listOf(text.trimEnd(), spoken).filter { it.isNotBlank() }.joinToString(" "), sticker)
}
