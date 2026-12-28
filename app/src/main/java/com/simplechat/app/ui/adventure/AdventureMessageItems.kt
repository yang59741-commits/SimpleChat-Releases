package com.simplechat.app.ui.adventure

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBubbleParser
import com.simplechat.app.adventure.AdventureNpc
import com.simplechat.app.stickers.StickerPart
import com.simplechat.app.ui.chat.AlieSticker
import com.simplechat.app.ui.chat.AlieStickers
import com.simplechat.app.ui.chat.MessageStatus
import com.simplechat.app.ui.chat.StickerArt
import com.simplechat.app.ui.chat.StickerMessage
import com.simplechat.app.ui.chat.UiMessage
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AssistantProfile
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.DarkAvatarFilterSoft
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.assistantAvatarBackgroundColor
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonFill
import com.simplechat.app.ui.common.dangerEdge
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.rememberLoopPhase
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.riseIn
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlin.math.PI
import kotlin.math.sin

private val AvatarSize = 36.dp
private val AvatarGap = 8.dp
private val AvatarGutter = AvatarSize + AvatarGap
private val OppositeSideInset = 32.dp

@Composable
internal fun AdventureUserMessageItem(
    message: UiMessage,
    avatarLabel: String,
    onCopy: (String) -> Unit,
    onPreviewSticker: (AlieSticker) -> Unit,
) {
    val colors = LocalChatColors.current
    val haptic = LocalHapticFeedback.current
    val customStickers by AlieStickers.customFlow.collectAsState()
    val parsed = remember(message.content, customStickers) {
        AlieStickers.parse(message.content, streaming = false)
    }
    val copyText = remember(message.content, customStickers) {
        AlieStickers.copyText(message.content).ifBlank { message.content }
    }
    val copyAction = {
        if (copyText.isNotBlank()) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            onCopy(copyText)
        }
    }
    val seed = remember(message.id) { stableSeed(message.id) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = OppositeSideInset),
        horizontalArrangement = Arrangement.spacedBy(AvatarGap, Alignment.End),
        verticalAlignment = Alignment.Top,
    ) {
        AdventureChatBubbleWithStickers(
            parsed = parsed,
            alignEnd = true,
            shape = SketchShapes.Card,
            fill = colors.userBubble,
            border = colors.userBubbleLine,
            textColor = colors.onUserBubble,
            seed = seed,
            onLongClick = copyAction,
            onPreviewSticker = onPreviewSticker,
            modifier = Modifier.weight(1f, fill = false),
        )
        AdventureUserAvatar(size = AvatarSize, label = avatarLabel)
    }
}

@Composable
internal fun AdventureAssistantMessageItem(
    message: UiMessage,
    passages: List<AdventurePassage>,
    thought: String?,
    delivery: AdventureReplyDelivery?,
    assistant: AssistantProfile,
    npcs: List<AdventureNpc>,
    retryEnabled: Boolean,
    onRetry: () -> Unit,
    onCopy: (String) -> Unit,
    onPreviewSticker: (AlieSticker) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val visibleCount = delivery?.visibleCount ?: passages.size
    val latestContent by rememberUpdatedState(if (thought == null) message.content else "${message.content}\n$thought")
    val copyAction = remember(haptic, onCopy) {
        {
            val text = AdventureBubbleParser.stripMetaTags(latestContent)
            if (text.isNotBlank()) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onCopy(text)
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (visibleCount == 0 && message.streaming) {
            AdventureStreamingPlaceholderRow(assistant = assistant)
        }
        repeat(visibleCount) { index ->
            val passage = passages[index]
            if (passage.narration) {
                AdventureNarrationSegment(text = passage.text, onLongClick = copyAction)
            } else {
                AdventureDialogueSegment(
                    text = passage.text,
                    assistant = assistant,
                    npcName = passage.npc?.name,
                    npcIndex = passage.npc?.let { npcs.indexOf(it) } ?: -1,
                    arriving = delivery != null && index >= delivery.initialCount,
                    seed = remember(message.id, index) { stableSeed("${message.id}:$index") },
                    onLongClick = copyAction,
                    onPreviewSticker = onPreviewSticker,
                )
            }
        }

        if (message.status == MessageStatus.ERROR ||
            (!message.streaming && passages.isEmpty() && message.parentId.isNotEmpty())
        ) {
            AdventureErrorRow(
                errorText = message.errorMessage?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.error_request_failed),
                assistant = assistant,
                showAvatar = passages.isEmpty(),
                retryEnabled = retryEnabled,
                onRetry = onRetry,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AdventureNarrationSegment(
    text: String,
    onLongClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall.copy(
            fontSize = 13.5.sp,
            lineHeight = 21.sp,
        ),
        color = colors.actionText,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
                onLongClick = onLongClick,
                onLongClickLabel = stringResource(R.string.action_copy),
            )
            .padding(horizontal = 24.dp, vertical = 4.dp),
    )
}

@Composable
private fun AdventureDialogueSegment(
    text: String,
    assistant: AssistantProfile,
    npcName: String?,
    npcIndex: Int,
    arriving: Boolean,
    seed: Int,
    onLongClick: () -> Unit,
    onPreviewSticker: (AlieSticker) -> Unit,
) {
    val colors = LocalChatColors.current
    val customStickers by AlieStickers.customFlow.collectAsState()
    val parsed = remember(text, customStickers) {
        AlieStickers.parse(text, streaming = false)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .riseIn(arriving)
            .padding(end = OppositeSideInset),
        horizontalArrangement = Arrangement.spacedBy(AvatarGap),
        verticalAlignment = Alignment.Top,
    ) {
        if (npcName == null) AdventureCompanionAvatar(assistant = assistant, size = AvatarSize)
        else AdventureNpcAvatar(npcName, npcIndex, AvatarSize)
        Column(
            modifier = Modifier.weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (npcName != null) AdventureNpcLabel(npcName, npcIndex)
            AdventureChatBubbleWithStickers(
                parsed = parsed,
                alignEnd = false,
                shape = SketchShapes.AiBubble,
                fill = colors.aiBubble,
                border = colors.softLine,
                textColor = MaterialTheme.colorScheme.onSurface,
                seed = seed,
                onLongClick = onLongClick,
                onPreviewSticker = onPreviewSticker,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun AdventureChatBubbleWithStickers(
    parsed: StickerMessage,
    alignEnd: Boolean,
    shape: Shape,
    fill: Color,
    border: Color,
    textColor: Color,
    seed: Int,
    onLongClick: () -> Unit,
    onPreviewSticker: (AlieSticker) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasBody = !parsed.pure && parsed.parts.any {
        it is StickerPart.Art || (it is StickerPart.Text && it.value.isNotBlank())
    }
    Column(
        modifier = modifier,
        horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (hasBody) {
            Box(
                modifier = Modifier
                    .hardShadow(shape, offsetX = 2.dp, offsetY = 3.dp)
                    .crayonFill(fill, shape)
                    .crayonBorder(shape, color = border, width = 1.4.dp, seed = seed)
                    .combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                        onLongClick = onLongClick,
                        onLongClickLabel = stringResource(R.string.action_copy),
                    )
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val dark = LocalIsDarkTheme.current
                    parsed.parts.forEach { part ->
                        when (part) {
                            is StickerPart.Text -> if (part.value.isNotBlank()) {
                                val trimmed = part.value.trim()
                                val tinted = remember(trimmed, dark) { adventureTintedText(trimmed, dark) }
                                Text(
                                    text = tinted,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = 15.5.sp,
                                        lineHeight = 24.sp,
                                    ),
                                    color = textColor,
                                )
                            }
                            is StickerPart.Art -> AdventureInlineSticker(
                                sticker = part.sticker,
                                size = 86.dp,
                                onClick = { onPreviewSticker(part.sticker) },
                                onLongClick = onLongClick,
                            )
                        }
                    }
                }
            }
        }

        if (parsed.trailing.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp, if (alignEnd) Alignment.End else Alignment.Start),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val stickerSize = if (parsed.pure) 104.dp else 88.dp
                parsed.trailing.forEach { sticker ->
                    AdventureInlineSticker(
                        sticker = sticker,
                        size = stickerSize,
                        onClick = { onPreviewSticker(sticker) },
                        onLongClick = onLongClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun AdventureStreamingPlaceholderRow(assistant: AssistantProfile) {
    val colors = LocalChatColors.current
    val motion = rememberMotionEnabled()
    val phase = if (motion) rememberLoopPhase(1200) else null
    val dotColor = colors.processText

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = OppositeSideInset),
        horizontalArrangement = Arrangement.spacedBy(AvatarGap),
        verticalAlignment = Alignment.Top,
    ) {
        AdventureCompanionAvatar(assistant = assistant, size = AvatarSize)
        Box(
            modifier = Modifier
                .hardShadow(SketchShapes.AiBubble, offsetX = 2.dp, offsetY = 3.dp)
                .crayonFill(colors.aiBubble, SketchShapes.AiBubble)
                .crayonBorder(SketchShapes.AiBubble, color = colors.softLine, width = 1.4.dp, seed = 23)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(width = 34.dp, height = 10.dp)) {
                val p = phase?.value ?: 0.25f
                val r = 2.8.dp.toPx()
                val cy = size.height / 2f
                val centers = floatArrayOf(r + 1.dp.toPx(), size.width / 2f, size.width - r - 1.dp.toPx())
                for (i in 0..2) {
                    val wave = sin(2.0 * PI * (p - i * 0.18)).toFloat()
                    val alpha = 0.35f + 0.55f * ((wave + 1f) * 0.5f)
                    val lift = -1.6.dp.toPx() * ((wave + 1f) * 0.5f)
                    drawCircle(
                        color = dotColor.copy(alpha = alpha),
                        radius = r,
                        center = Offset(centers[i], cy + lift),
                    )
                }
            }
        }
    }
}

@Composable
private fun AdventureErrorRow(
    errorText: String,
    assistant: AssistantProfile,
    showAvatar: Boolean,
    retryEnabled: Boolean,
    onRetry: () -> Unit,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (showAvatar) 0.dp else AvatarGutter, end = OppositeSideInset),
        horizontalArrangement = Arrangement.spacedBy(AvatarGap),
        verticalAlignment = Alignment.Top,
    ) {
        if (showAvatar) {
            AdventureCompanionAvatar(assistant = assistant, size = AvatarSize)
        }
        Column(
            modifier = Modifier
                .widthIn(max = 300.dp)
                .crayonFill(colors.danger.copy(alpha = 0.10f), SketchShapes.Card)
                .crayonBorder(SketchShapes.Card, color = colors.dangerEdge, width = 1.2.dp, seed = 41)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = errorText,
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                color = colors.dangerText,
            )
            CapsuleButton(
                text = stringResource(R.string.action_retry),
                onClick = onRetry,
                leadingIcon = AppIcons.Refresh,
                enabled = retryEnabled,
            )
        }
    }
}

@Composable
private fun AdventureCompanionAvatar(
    assistant: AssistantProfile,
    size: Dp,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val bg = assistantAvatarBackgroundColor(dark)
    val fallbackInitial = remember(assistant.name) {
        assistant.name.trim().firstOrNull()?.toString() ?: "伴"
    }

    Box(
        modifier = Modifier
            .size(size)
            .background(bg, CircleShape)
            .crayonBorder(CircleShape, color = colors.softLine, width = 1.4.dp, seed = 11),
        contentAlignment = Alignment.Center,
    ) {
        val avatar = assistant.avatar
        if (avatar != null) {
            Image(
                bitmap = avatar,
                contentDescription = assistant.name,
                contentScale = ContentScale.Crop,
                colorFilter = if (dark) DarkAvatarFilterSoft else null,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape),
            )
        } else {
            Text(
                text = fallbackInitial,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun AdventureUserAvatar(size: Dp, label: String) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val bg = if (dark) Color(0xFF4B3B2D) else Color(0xFFF4E4CC)
    val ink = if (dark) Color(0xFFF5DFC2) else Color(0xFF6B4A2B)

    Box(
        modifier = Modifier
            .size(size)
            .background(bg, CircleShape)
            .crayonBorder(CircleShape, color = colors.userBubbleLine, width = 1.4.dp, seed = 19),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = ink,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AdventureInlineSticker(
    sticker: AlieSticker,
    size: Dp,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    StickerArt(
        sticker = sticker,
        modifier = Modifier
            .size(size)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = stringResource(R.string.sticker_art_preview),
                onLongClickLabel = stringResource(R.string.action_copy),
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        sizeHint = size,
    )
}

private fun stableSeed(key: String): Int =
    (key.hashCode() and 0x7FFFFFFF) % 97 + 3
