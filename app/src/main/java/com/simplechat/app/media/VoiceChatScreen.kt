package com.simplechat.app.media

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.checkin.CheckInBanner
import com.simplechat.app.checkin.CheckInNudge
import com.simplechat.app.checkin.message
import com.simplechat.app.checkin.rememberCheckInCapture
import com.simplechat.app.ui.chat.ChatViewModel
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AssistantAvatar
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.performToggle
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.theme.LocalChatColors
import java.util.Locale
import kotlinx.coroutines.flow.first

/**
 * 豆包端到端实时语音通话页（Seeduplex `1.2.6.1`）。
 *
 * - 直接复用普通聊天朗读的火山密钥与音色（`MediaConfig.speechApiKey` + `MediaConfig.speakerId`）；
 * - 进入页面即尝试接通全双工通话，支持自然开口打断、实时字幕、同步写入当前会话历史；
 * - 延续手账通话页（demo `.call`）造型：纸纹底、双圈蜡笔波纹头像、计时与状态行、居中字幕、
 *   以及底部三颗圆钮（左：静音/开麦或重连；中：红色挂断；右：扬声器/听筒切换）。
 */
@Composable
fun VoiceChatScreen(
    vm: ChatViewModel,
    onClose: () -> Unit,
    onNewConversation: () -> Unit = vm::newConversation,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current
    val colors = LocalChatColors.current
    val profile = rememberAssistantProfile()
    val latestProfileName by rememberUpdatedState(profile.name)
    val store = remember { (context.applicationContext as App).container.mediaConfigStore }

    var permissionDenied by remember { mutableStateOf(false) }
    var checkInNotice by remember { mutableStateOf<String?>(null) }
    val checkInCapture = rememberCheckInCapture { result -> checkInNotice = result.message(context) }

    val controller = remember(vm) {
        DoubaoVoiceCallController(
            context = context.applicationContext,
            loadConfig = { store.flow.first() },
            buildInstructions = { vm.buildRealtimeInstructions(latestProfileName) },
            buildHistory = vm::buildRealtimeHistory,
            onTurnCommitted = vm::recordRealtimeTurn,
        )
    }

    fun startCall(resetConversationState: Boolean = false) {
        permissionDenied = false
        checkInNotice = null
        if (vm.isStreaming) vm.stop()
        controller.start(resetConversationState = resetConversationState)
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            startCall()
        } else {
            permissionDenied = true
        }
    }

    fun ensurePermissionAndStart(resetConversationState: Boolean = false) {
        if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startCall(resetConversationState = resetConversationState)
        } else {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun close() {
        controller.hangUp()
        onClose()
    }

    fun startNewConversation() {
        controller.resetForNewConversation()
        onNewConversation()
        vm.beginNewRealtimeSession()
        ensurePermissionAndStart(resetConversationState = true)
    }

    // 进入通话页立即发起连接（如同拨通电话）
    LaunchedEffect(controller) {
        ensurePermissionAndStart()
    }

    DisposableEffect(owner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> controller.onForegrounded()
                Lifecycle.Event.ON_STOP -> controller.onBackgrounded()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            controller.release()
        }
    }

    BackHandler { close() }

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
                    contentDescription = stringResource(R.string.action_back),
                    onClick = ::close,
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
                    onClick = ::startNewConversation,
                )
            }

            // ── 头像 + 两圈往外扩的蜡笔环（demo `.call .ring`）──────────
            Spacer(Modifier.size(36.dp))
            CallRing(
                active = ringActive,
                ringColor = ringColor,
                size = 170.dp,
            ) {
                AssistantAvatar(
                    avatar = profile.avatar,
                    size = 150.dp,
                    contentDescription = profile.name,
                    modifier = Modifier.hardShadow(CircleShape),
                )
            }
            Spacer(Modifier.size(20.dp))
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
                permissionDenied -> ConversationStatus(
                    text = stringResource(R.string.voicechat_permission),
                    error = true,
                )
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
                checkInNotice != null -> ConversationStatus(text = checkInNotice.orEmpty())
                else -> ConversationStatus(
                    text = controller.statusNotice ?: stringResource(R.string.voicechat_idle),
                )
            }

            // ── 实时字幕区（demo `.sub`）：居中大字，长回复可在框内滚动 ──
            val captionScroll = rememberScrollState()
            LaunchedEffect(userCaption, assistantCaption) {
                captionScroll.animateScrollTo(captionScroll.maxValue)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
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

            vm.checkIn?.takeIf { CheckInNudge.showBanner(it) }?.let { checkInStatus ->
                CheckInBanner(
                    status = checkInStatus,
                    saving = checkInCapture.saving,
                    onCheckIn = { checkInCapture.launch() },
                )
            }

            // ── 快捷操作胶囊：说话时「我说完了」、AI 说话时「打断」、断开时「继续通话」──
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                contentAlignment = Alignment.Center,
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
            }

            // ── 底部三颗圆钮（demo `.call .ctl`）：静音/重连 · 挂断 · 扬声器 ────
            Row(
                horizontalArrangement = Arrangement.spacedBy(34.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 10.dp, bottom = 40.dp),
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
                    onClick = ::close,
                    size = 70.dp,
                    iconSize = 28.dp,
                    background = HangUpRed,
                    tint = Color.White,
                    iconRotation = 135f,
                )
                CallButton(
                    icon = AppIcons.Volume,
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
    Box(
        modifier = modifier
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
