package com.simplechat.app.media

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.runtime.saveable.rememberSaveable
import com.simplechat.app.data.AttachmentImport
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.medication.LocalMedicationPrivacy
import com.simplechat.app.medication.MedicationBanner
import com.simplechat.app.medication.MedicationNudge
import com.simplechat.app.medication.message
import com.simplechat.app.medication.rememberMedicationCapture
import com.simplechat.app.ui.chat.ChatViewModel
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AssistantAvatar
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.performToggle
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.theme.LocalChatColors

/**
 * 豆包端到端实时语音通话页（Seeduplex `1.2.6.1`）。
 *
 * - 直接复用普通聊天朗读的火山密钥与音色（`MediaConfig.speechApiKey` + `MediaConfig.speakerId`）；
 * - 支持发起全双工通话或回到已有通话，实时字幕写入拨号时的会话历史；
 * - 延续手账通话页（demo `.call`）造型：纸纹底、双圈蜡笔波纹头像、计时与状态行、居中字幕、
 *   以及底部三颗圆钮（左：静音/开麦或重连；中：红色挂断；右：扬声器/听筒切换）。
 */
@Composable
fun VoiceChatScreen(
    vm: ChatViewModel,
    startNewCallOnEntry: Boolean,
    onEntryDialHandled: () -> Unit,
    onClose: () -> Unit,
    onMinimize: () -> Unit = onClose,
    onNewConversation: () -> Unit = vm::newConversation,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val owner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current
    val colors = LocalChatColors.current
    val profile = rememberAssistantProfile()
    val latestProfileName by rememberUpdatedState(profile.name)
    val latestOnClose by rememberUpdatedState(onClose)
    val session = remember { (context.applicationContext as App).container.voiceCallSession }
    val controller = session.controller

    var permissionDenied by remember { mutableStateOf(false) }
    var medicationNotice by remember(LocalMedicationPrivacy.current) { mutableStateOf<String?>(null) }
    val medicationCapture = rememberMedicationCapture { result -> medicationNotice = result.message(context) }
    var pendingCaptureUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var pendingCallId by rememberSaveable { mutableStateOf<String?>(null) }
    var resumeAfterPicker by rememberSaveable { mutableStateOf(false) }
    var pickerError by remember { mutableStateOf<String?>(null) }
    val transcriptVisible = rememberSaveable { mutableStateOf(false) }
    var showTranscript by transcriptVisible
    val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE

    fun handlePickedImage(uri: Uri?, capture: Uri? = null) {
        val callId = pendingCallId
        pendingCallId = null
        val app = context.applicationContext
        if (callId != null && callId == session.photoCallId) controller.resumeAfterPicker(keepMicMuted = !resumeAfterPicker)
        resumeAfterPicker = false
        val job = if (uri == null || callId == null) null else session.sharePhotoDuringCall(
            callId = callId,
            importImage = { AttachmentImport.image(app, uri).getOrThrow() },
            assistantDisplayName = latestProfileName,
            describe = vm::describeImageForVoiceCall,
        )
        if (capture != null) {
            if (job == null) AttachmentImport.discardCapture(app, capture)
            else job.invokeOnCompletion { AttachmentImport.discardCapture(app, capture) }
        }
    }

    val takePhotoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = pendingCaptureUri
        pendingCaptureUri = null
        handlePickedImage(uri.takeIf { ok }, capture = uri)
    }

    val galleryPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        handlePickedImage(uri)
    }

    fun launchVoiceCamera() {
        val callId = session.photoCallId ?: return
        if (controller.visionBusy || pendingCallId != null) return
        val uri = runCatching { AttachmentImport.newCaptureUri(context) }.getOrElse {
            pickerError = resources.getString(R.string.attach_camera_file_failed)
            return
        }
        pendingCaptureUri = uri
        pendingCallId = callId
        pickerError = null
        resumeAfterPicker = controller.status == RealtimeCallStatus.ACTIVE
        controller.pause()
        runCatching { takePhotoLauncher.launch(uri) }.onFailure {
            pendingCaptureUri = null
            handlePickedImage(null, capture = uri)
            pickerError = resources.getString(R.string.call_camera_unavailable)
        }
    }

    fun launchVoiceGallery() {
        val callId = session.photoCallId ?: return
        if (controller.visionBusy || pendingCallId != null) return
        pendingCallId = callId
        pickerError = null
        resumeAfterPicker = controller.status == RealtimeCallStatus.ACTIVE
        controller.pause()
        runCatching {
            galleryPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }.onFailure {
            handlePickedImage(null)
            pickerError = resources.getString(R.string.call_gallery_unavailable)
        }
    }

    fun startCall() {
        if (session.isLiveCall) return
        permissionDenied = false
        medicationNotice = null
        if (vm.isStreaming) vm.stop()
        val name = latestProfileName
        session.start(name) { vm.prepareRealtimeSession(name) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            startCall()
        } else {
            permissionDenied = true
        }
    }

    fun ensurePermissionAndStart() {
        if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startCall()
        } else {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun hangUpAndClose() {
        session.hangUp()
        latestOnClose()
    }

    fun backOrMinimize() {
        if (session.isLiveCall) {
            onMinimize()
        } else {
            latestOnClose()
        }
    }

    var confirmNewConversation by remember { mutableStateOf(false) }
    fun startNewConversation() {
        session.hangUp()
        onNewConversation()
        ensurePermissionAndStart()
    }

    if (confirmNewConversation) {
        AppConfirmDialog(
            title = stringResource(R.string.topbar_new_chat),
            message = stringResource(R.string.voice_call_confirm_new_body),
            confirmText = stringResource(R.string.topbar_new_chat),
            onDismiss = { confirmNewConversation = false },
            onConfirm = {
                confirmNewConversation = false
                startNewConversation()
            },
        )
    }

    LaunchedEffect(Unit) {
        if (startNewCallOnEntry) {
            onEntryDialHandled()
            if (!session.isLiveCall) ensurePermissionAndStart()
        } else if (!session.isLiveCall) {
            latestOnClose()
        }
    }

    BackHandler { backOrMinimize() }

    if (showTranscript) CallTranscriptSheet(controller, profile.name) { showTranscript = false }

    val status = controller.status
    val timerText = remember(controller.elapsedSeconds) { formatCallDuration(controller.elapsedSeconds) }
    val ringActive = controller.assistantSpeaking || controller.userSpeaking || status == RealtimeCallStatus.CONNECTING
    val ringColor = when {
        controller.userSpeaking -> colors.danger
        controller.assistantSpeaking || status == RealtimeCallStatus.CONNECTING -> MaterialTheme.colorScheme.primary
        status == RealtimeCallStatus.ACTIVE -> MaterialTheme.colorScheme.primary
        else -> colors.outline
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .paper(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // ── 顶栏：返回 · 「语音聊天 · 豆包实时」· 新对话 ───────────
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ConversationHeaderAction(
                    icon = AppIcons.ChevronLeft,
                    contentDescription = stringResource(
                        if (session.isLiveCall) R.string.voicechat_minimize else R.string.action_back,
                    ),
                    onClick = ::backOrMinimize,
                )
                Text(
                    text = stringResource(R.string.voice_chat) + " · " + stringResource(R.string.voicechat_doubao_model),
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp),
                    color = colors.processText,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp),
                )
                ConversationHeaderAction(
                    icon = AppIcons.MessageSquarePlus,
                    contentDescription = stringResource(R.string.topbar_new_chat),
                    onClick = {
                        if (session.isLiveCall) confirmNewConversation = true else startNewConversation()
                    },
                )
            }

            // ── 头像 + 两圈往外扩的蜡笔环（demo `.call .ring`）──────────
            Spacer(Modifier.size(if (landscape) 2.dp else 36.dp))
            CallRing(
                active = ringActive,
                ringColor = ringColor,
                size = if (landscape) 50.dp else 170.dp,
            ) {
                AssistantAvatar(
                    avatar = profile.avatar,
                    size = if (landscape) 44.dp else 150.dp,
                    contentDescription = profile.name,
                    modifier = Modifier.hardShadow(CircleShape),
                )
            }
            Spacer(Modifier.size(if (landscape) 2.dp else 20.dp))
            Text(
                text = profile.name,
                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 24.sp, fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.size(2.dp))

            // ── 状态与通话计时行（demo `.tm`）────────────────────────────
            when {
                status == RealtimeCallStatus.CONNECTING -> ConversationStatus(
                    text = stringResource(R.string.voicechat_connecting),
                )
                controller.errorMessage != null -> ConversationStatus(
                    text = controller.errorMessage.orEmpty(),
                    error = true,
                )
                permissionDenied -> {
                    ConversationStatus(text = stringResource(R.string.voicechat_permission), error = true)
                    CapsuleButton(text = stringResource(R.string.call_permission_settings), selected = false, onClick = {
                        context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)))
                    })
                }
                status == RealtimeCallStatus.MUTED -> ConversationStatus(
                    text = controller.statusNotice ?: stringResource(R.string.voicechat_muted_status, timerText),
                )
                controller.userSpeaking -> ConversationStatus(
                    text = stringResource(R.string.voicechat_listening_status, timerText),
                    live = true,
                )
                controller.assistantSpeaking -> ConversationStatus(
                    text = stringResource(R.string.voicechat_speaking_status, timerText),
                    speaking = true,
                )
                status == RealtimeCallStatus.ACTIVE -> ConversationStatus(
                    text = stringResource(R.string.voicechat_connected_status, timerText),
                )
                medicationNotice != null -> ConversationStatus(text = medicationNotice.orEmpty())
                else -> ConversationStatus(
                    text = controller.statusNotice ?: stringResource(R.string.voicechat_idle),
                )
            }
            pickerError?.let { ConversationStatus(text = it, error = true) }
            if (controller.isConnected) {
                val route = controller.externalRouteName ?: stringResource(
                    if (controller.speakerphoneOn) R.string.call_speakerphone else R.string.call_earpiece,
                )
                Text(route, Modifier.background(colors.fieldBackground, CircleShape).padding(horizontal = 10.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall, color = colors.processText)
            }

            VoiceCallCaptions(controller, transcriptVisible)

            vm.medication?.takeIf { MedicationNudge.showBanner(it) }?.let { medStatus ->
                MedicationBanner(
                    status = medStatus,
                    saving = medicationCapture.saving,
                    onCheckIn = { medicationCapture.launch() },
                )
            }

            VoiceCallPhotoPreview(controller)

            // ── 快捷操作胶囊：说话时「我说完了」、AI 说话时「打断」、接通时「拍给 TA 看 / 相册」、断开时「继续通话」──
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when {
                    status == RealtimeCallStatus.ACTIVE && controller.assistantSpeaking -> CapsuleButton(
                        text = stringResource(R.string.voicechat_interrupt),
                        selected = false,
                        onClick = {
                            haptic.performToggle(on = false)
                            controller.interrupt()
                        },
                    )
                    status == RealtimeCallStatus.ACTIVE &&
                        (controller.userSpeaking || controller.userLiveText.isNotBlank()) -> CapsuleButton(
                        text = stringResource(R.string.voicechat_commit_turn),
                        selected = false,
                        onClick = {
                            haptic.performToggle(on = true)
                            controller.commitTurn()
                        },
                    )
                    status == RealtimeCallStatus.ERROR || status == RealtimeCallStatus.IDLE -> CapsuleButton(
                        text = stringResource(
                            if (controller.elapsedSeconds > 0 || controller.lastUserText.isNotEmpty()) {
                                R.string.voicechat_resume_call
                            } else {
                                R.string.voicechat_start_call
                            },
                        ),
                        selected = true,
                        onClick = {
                            haptic.performToggle(on = true)
                            ensurePermissionAndStart()
                        },
                    )
                }
                if (controller.isConnected) {
                    CapsuleButton(
                        text = stringResource(R.string.voicechat_show_camera),
                        selected = false,
                        enabled = !controller.visionBusy,
                        leadingIcon = AppIcons.Camera,
                        onClick = {
                            haptic.performToggle(on = true)
                            launchVoiceCamera()
                        },
                    )
                    CapsuleButton(
                        text = stringResource(R.string.voicechat_show_gallery),
                        selected = false,
                        enabled = !controller.visionBusy,
                        leadingIcon = AppIcons.Image,
                        onClick = {
                            haptic.performToggle(on = true)
                            launchVoiceGallery()
                        },
                    )
                }
            }

            // ── 底部三颗圆钮（demo `.call .ctl`）：静音/重连 · 挂断 · 扬声器 ────
            Row(
                horizontalArrangement = Arrangement.spacedBy(34.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = if (landscape) 2.dp else 10.dp, bottom = if (landscape) 4.dp else 24.dp),
            ) {
                val disconnected = status == RealtimeCallStatus.IDLE || status == RealtimeCallStatus.ERROR
                val muted = status == RealtimeCallStatus.MUTED
                CallButton(
                    icon = if (muted) AppIcons.MicOff else AppIcons.Mic,
                    label = stringResource(
                        when {
                            muted -> R.string.voicechat_unmute
                            disconnected -> R.string.voicechat_resume_call
                            else -> R.string.voicechat_mute
                        },
                    ),
                    enabled = status != RealtimeCallStatus.CONNECTING,
                    background = when {
                        disconnected -> MaterialTheme.colorScheme.primary
                        muted -> colors.fieldBackground
                        else -> colors.card
                    },
                    tint = when {
                        status == RealtimeCallStatus.CONNECTING -> colors.placeholder
                        disconnected -> Color.White
                        muted -> colors.danger
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                    onClick = {
                        haptic.performToggle(on = muted || disconnected)
                        if (disconnected) ensurePermissionAndStart()
                        else controller.toggleMute()
                    },
                )
                CallButton(
                    icon = AppIcons.Phone,
                    label = stringResource(R.string.voicechat_hang_up),
                    onClick = ::hangUpAndClose,
                    size = 70.dp,
                    iconSize = 28.dp,
                    background = HangUpRed,
                    tint = Color.White,
                    iconRotation = 135f,
                )
                CallButton(
                    icon = if (controller.speakerphoneOn) AppIcons.Volume else AppIcons.Phone,
                    label = stringResource(
                        if (controller.speakerphoneOn) R.string.voicechat_speaker_on
                        else R.string.voicechat_speaker_off,
                    ),
                    enabled = controller.isConnected,
                    background = if (controller.speakerphoneOn && controller.isConnected) {
                        colors.fieldBackground
                    } else {
                        colors.card
                    },
                    tint = when {
                        !controller.isConnected -> colors.placeholder
                        controller.speakerphoneOn -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                    onClick = {
                        haptic.performToggle(on = !controller.speakerphoneOn)
                        controller.toggleSpeaker()
                    },
                )
            }
        }
    }
}
