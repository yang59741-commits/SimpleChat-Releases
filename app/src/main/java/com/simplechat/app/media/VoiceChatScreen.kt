package com.simplechat.app.media

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.foundation.lazy.LazyColumn
import com.simplechat.app.ui.chat.MessageRole
import com.simplechat.app.ui.chat.copyToClipboard
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.simplechat.app.data.AttachmentImport
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.performToggle
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors
import java.util.Locale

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
    var showTranscript by rememberSaveable { mutableStateOf(false) }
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

    val userCaption = controller.userLiveText.ifBlank {
        if (controller.assistantLiveText.isBlank() && controller.lastAssistantText.isBlank()) {
            controller.lastUserText
        } else {
            ""
        }
    }
    val assistantCaption = controller.assistantLiveText.ifBlank { controller.lastAssistantText }
    val emptyCaption = stringResource(R.string.voicechat_empty)
    val userPrefix = stringResource(R.string.voicechat_user_prefix)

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

            // ── 实时字幕区（demo `.sub`）：居中大字，长回复可在框内滚动 ──
            val captionScroll = rememberScrollState()
            val swipeThreshold = with(LocalDensity.current) { 48.dp.toPx() }
            val transcriptGesture = remember(swipeThreshold) {
                object : NestedScrollConnection {
                    var pulled = 0f
                    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                        if (source == NestedScrollSource.UserInput) {
                            pulled = if (available.y < 0) pulled - available.y else 0f
                            if (pulled >= swipeThreshold) {
                                pulled = 0f
                                showTranscript = true
                            }
                        }
                        return Offset.Zero
                    }
                    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                        pulled = 0f
                        return Velocity.Zero
                    }
                }
            }
            LaunchedEffect(captionScroll) {
                var wasAtBottom = true
                var previousMax = Int.MAX_VALUE
                androidx.compose.runtime.snapshotFlow {
                    Triple(captionScroll.value, captionScroll.maxValue, captionScroll.isScrollInProgress)
                }.collect { (position, max, scrolling) ->
                    if (max == Int.MAX_VALUE) return@collect
                    if (max != previousMax && wasAtBottom && !scrolling && max < Int.MAX_VALUE) captionScroll.scrollTo(max)
                    previousMax = max
                    wasAtBottom = captionScroll.value >= max - 2
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clickable(onClickLabel = stringResource(R.string.call_transcript)) { showTranscript = true }
                    .nestedScroll(transcriptGesture)
                    .padding(horizontal = 30.dp, vertical = 14.dp),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 310.dp)
                        .verticalScroll(captionScroll),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (userCaption.isNotEmpty()) {
                        Text(
                            text = userPrefix + userCaption,
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.5.sp, lineHeight = 23.sp),
                            color = colors.processText,
                            textAlign = TextAlign.Center,
                        )
                    }
                    when {
                        assistantCaption.isNotEmpty() -> Text(
                            text = assistantCaption,
                            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 27.sp),
                            color = MaterialTheme.colorScheme.onBackground,
                            textAlign = TextAlign.Center,
                        )
                        userCaption.isEmpty() -> {
                            val pulse = if (status == RealtimeCallStatus.CONNECTING) rememberPulse() else null
                            Text(
                                text = emptyCaption,
                                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 27.sp),
                                color = colors.processText,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.graphicsLayer { alpha = pulse?.value ?: 1f },
                            )
                        }
                    }
                }
            }

            vm.medication?.takeIf { MedicationNudge.showBanner(it) }?.let { medStatus ->
                MedicationBanner(
                    status = medStatus,
                    saving = medicationCapture.saving,
                    onCheckIn = { medicationCapture.launch() },
                )
            }

            // ── 「拍给 TA 看」缩略图与识别状态芯片 ────────────────────
            val sharedImg = controller.lastSharedImage
            val visionNotice = controller.visionNotice
            if (sharedImg != null || visionNotice != null) {
                val thumbBmp = remember(sharedImg?.data) {
                    sharedImg?.data?.takeIf { it.isNotBlank() }?.let { b64 ->
                        runCatching {
                            val bytes = Base64.decode(b64, Base64.DEFAULT)
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        }.getOrNull()
                    }
                }
                Row(
                    modifier = Modifier
                        .padding(horizontal = 24.dp, vertical = 6.dp)
                        .widthIn(max = 316.dp)
                        .hardShadow(SketchShapes.Card, offsetX = 2.dp, offsetY = 3.dp)
                        .background(colors.card, SketchShapes.Card)
                        .crayonBorder(SketchShapes.Card, color = colors.softLine, width = SoftLineWidth, seed = 67)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (thumbBmp != null) {
                        Image(
                            bitmap = thumbBmp.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .border(1.dp, colors.outline, RoundedCornerShape(9.dp)),
                        )
                    }
                    Text(
                        text = visionNotice.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (controller.visionError) colors.dangerText else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (controller.visionBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable { if (!controller.visionBusy) controller.clearVisionPreview() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = AppIcons.Close,
                                contentDescription = stringResource(R.string.action_close),
                                tint = colors.processText,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
            }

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

internal fun formatCallDuration(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    val mins = safe / 60
    val secs = safe % 60
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}

@Composable
private fun CallTranscriptSheet(controller: DoubaoVoiceCallController, assistant: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val user = stringResource(R.string.voicechat_user_prefix)
    val lines = controller.transcript
    com.simplechat.app.ui.common.CrayonSheet(onDismiss = onDismiss) {
        Text(stringResource(R.string.call_transcript), style = MaterialTheme.typography.titleMedium)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 450.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(lines.size, key = { i -> lines[i].role.name + "/" + lines[i].providerId }) { i ->
                val line = lines[i]
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (line.role == MessageRole.USER) user else assistant,
                            style = MaterialTheme.typography.labelMedium, color = LocalChatColors.current.processText)
                        Text(line.text, style = MaterialTheme.typography.bodyMedium)
                    }
                    androidx.compose.material3.TextButton(onClick = { copyToClipboard(context, line.text) }) {
                        Text(stringResource(R.string.action_copy))
                    }
                }
            }
            if (controller.userLiveText.isNotBlank()) item { Text(user + controller.userLiveText) }
            if (controller.assistantLiveText.isNotBlank()) item { Text(assistant + " · " + controller.assistantLiveText) }
            if (lines.isEmpty() && controller.userLiveText.isBlank() && controller.assistantLiveText.isBlank()) {
                item { Text(stringResource(R.string.call_transcript_empty), color = LocalChatColors.current.processText) }
            }
        }
    }
}

/** demo `.call .ctl .hang` 的 `#d9534f`。 */
private val HangUpRed = Color(0xFFD9534F)

/**
 * 通话页的圆钮（demo `.call .ctl button`）：60dp 卡片底 + 硬投影，按下往投影方向压。
 */
@Composable
private fun CallButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 60.dp,
    iconSize: Dp = 24.dp,
    enabled: Boolean = true,
    background: Color = LocalChatColors.current.card,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    iconRotation: Float = 0f,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    Box(
        modifier = Modifier
            .size(size)
            .crayonPressable(
                shape = CircleShape,
                background = background,
                onClick = onClick,
                borderWidth = 0.dp,
                enabled = enabled,
                onClickLabel = label,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .size(iconSize)
                .rotate(iconRotation),
        )
    }
    Text(label, style = MaterialTheme.typography.labelSmall, color = LocalChatColors.current.processText, maxLines = 2)
    }
}

/**
 * 头像外两圈往外扩、渐隐的蜡笔环（demo `@keyframes ring`：0.9 → 1.35 倍、2.2s、第二圈晚半程）。
 * 不在说话/连接中时只留一圈静止的淡环，免得空闲时也一直闪。
 */
@Composable
private fun CallRing(
    active: Boolean,
    ringColor: Color,
    size: Dp,
    content: @Composable () -> Unit,
) {
    val progress = if (active) {
        rememberInfiniteTransition(label = "ring").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(RingMs, easing = LinearOutSlowInEasing)),
            label = "ringProgress",
        )
    } else {
        null
    }
    Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
        if (progress != null) {
            listOf(0f, 0.5f).forEachIndexed { i, phaseShift ->
                Box(
                    modifier = Modifier
                        .size(size)
                        .graphicsLayer {
                            val t = (progress.value + phaseShift) % 1f
                            val scale = 0.9f + 0.45f * t
                            scaleX = scale
                            scaleY = scale
                            alpha = 0.9f * (1f - t)
                        }
                        .crayonBorder(CircleShape, ringColor, width = 2.4.dp, seed = 41 + i),
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .size(size)
                    .crayonBorder(CircleShape, ringColor.copy(alpha = 0.35f), width = 2.4.dp, seed = 41),
            )
        }
        content()
    }
}

private const val RingMs = 2200

/**
 * 通话最小化后悬在聊天页上方的蜡笔手账迷你通话条：随时点回全屏通话页，或直接静音 / 挂断。
 */
@Composable
fun ActiveVoiceCallBar(
    onOpenCall: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val session = remember { (context.applicationContext as App).container.voiceCallSession }
    if (!session.isLiveCall) return
    val controller = session.controller
    val colors = LocalChatColors.current
    val haptic = LocalHapticFeedback.current
    val timer = remember(controller.elapsedSeconds) { formatCallDuration(controller.elapsedSeconds) }
    val muted = controller.status == RealtimeCallStatus.MUTED
    val label = when {
        controller.status == RealtimeCallStatus.CONNECTING -> stringResource(R.string.voicechat_connecting)
        muted -> stringResource(R.string.voicechat_muted_status, timer)
        controller.userSpeaking -> stringResource(R.string.voicechat_listening_status, timer)
        controller.assistantSpeaking -> stringResource(R.string.voicechat_speaking_status, timer)
        else -> stringResource(R.string.voicechat_connected_status, timer)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .crayonPressable(
                shape = SketchShapes.Pill,
                background = colors.card,
                borderColor = MaterialTheme.colorScheme.primary,
                borderWidth = 1.8.dp,
                onClick = onOpenCall,
            )
            .padding(start = 14.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = AppIcons.Phone,
            contentDescription = null,
            tint = if (muted) colors.danger else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        CallButton(
            icon = if (muted) AppIcons.MicOff else AppIcons.Mic,
            label = stringResource(if (muted) R.string.voicechat_unmute else R.string.voicechat_mute),
            size = 34.dp,
            iconSize = 16.dp,
            background = colors.fieldBackground,
            tint = if (muted) colors.danger else MaterialTheme.colorScheme.onSurface,
            onClick = {
                haptic.performToggle(on = muted)
                controller.toggleMute()
            },
        )
        CallButton(
            icon = AppIcons.Phone,
            label = stringResource(R.string.voicechat_hang_up),
            size = 34.dp,
            iconSize = 16.dp,
            background = HangUpRed,
            tint = Color.White,
            iconRotation = 135f,
            onClick = {
                haptic.performToggle(on = false)
                session.hangUp()
            },
        )
    }
}
