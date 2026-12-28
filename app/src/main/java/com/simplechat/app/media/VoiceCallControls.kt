package com.simplechat.app.media

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.performToggle
import com.simplechat.app.ui.theme.LocalChatColors
import java.util.Locale

internal fun formatCallDuration(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    val mins = safe / 60
    val secs = safe % 60
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}

/** demo `.call .ctl .hang` 的 `#d9534f`。 */
internal val HangUpRed = Color(0xFFD9534F)

/**
 * 通话页的圆钮（demo `.call .ctl button`）：60dp 卡片底 + 硬投影，按下往投影方向压。
 */
@Composable
internal fun CallButton(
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
internal fun CallRing(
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
