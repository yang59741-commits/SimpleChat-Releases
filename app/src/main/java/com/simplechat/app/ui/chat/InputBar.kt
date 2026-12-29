package com.simplechat.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.LocalImeSuppressed
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.ChatComposerPill
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.VoiceBars
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.theme.LocalChatColors
import kotlin.math.roundToInt
import kotlinx.coroutines.withTimeoutOrNull

/** 按住说话时，上滑超过这个距离即视为取消。 */
private val VoiceCancelSlop = 56.dp

/** 文字独占上排，工具靠下。始终使用同一个编辑器，保留选区、焦点和输入法连接。 */
@Composable
internal fun InputBar(
    text: String,
    onTextChange: (String) -> Unit,
    reasoningLevel: ReasoningLevel,
    thinkingPanelOpen: Boolean,
    /** Remote MCP 工具按需开关，仅在配置并同步到可用工具时显示。 */
    showMcpTools: Boolean = false,
    mcpToolsEnabled: Boolean = false,
    onToggleMcpTools: () -> Unit = {},
    /** 端侧离线语音输入（SenseVoice INT8）：仅在模型已下载且在设置中开启时显示。 */
    showOfflineVoice: Boolean = false,
    offlineControl: @Composable () -> Unit = {},
    onOpenThinkingPanel: () -> Unit,
    streaming: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    /** 附件入口是否显示。关掉是为了不给"点了没反应"的控件留位置。 */
    canAttach: Boolean = true,
    /** 点 ⊕：由调用方展开附件面板（图片 / 纯文本文件）。 */
    onAttachClick: () -> Unit,
    /** 附件面板是否展开 —— 决定 ⊕ 要不要转成 ✕。 */
    attachPanelOpen: Boolean = false,
    /** 已挂上的附件数量。>0 时即使没打字也允许发送。 */
    pendingCount: Int = 0,
    stickerPanelOpen: Boolean = false,
    onOpenStickers: (() -> Unit)? = null,
    onTextFieldFocused: () -> Unit = {},
    /** 非空即处于「修改输入」态：顶部显示该标题 + 取消按钮。 */
    editingLabel: String? = null,
    onCancelEdit: () -> Unit = {},
    /** 面板展开时减轻输入栏投影。 */
    panelExpanded: Boolean = false,
    /** 上下文占用环，点开查看具体用量。 */
    contextStats: ContextStats,
    /** 是否正在自动或手动压缩上下文；为真时在圆环内给出轻量压缩中指示。 */
    compacting: Boolean = false,
    statsPanelOpen: Boolean,
    onOpenStatsPanel: () -> Unit,
    /** 设备有没有可用的语音识别服务。没有就不露麦克风。 */
    showVoice: Boolean = false,
    /** 是否正在录音 —— 按钮换成"结束"状态。 */
    voiceListening: Boolean = false,
    onToggleVoice: () -> Unit = {},
    /**
     * 是否开启「长按输入框说话」。
     *
     * 由调用方决定：**设备有识别服务 + 已授权 + 扩展通道可用** 时才为 true。
     * 关掉时输入框一个手势都不多挂。
     */
    holdToTalkEnabled: Boolean = false,
    /** 长按开始（手指按住不放）。 */
    onVoiceHoldStart: () -> Unit = {},
    /** 松手结束。 */
    onVoiceHoldEnd: () -> Unit = {},
    /** 按住后上滑取消：不发送、丢弃识别结果。 */
    onVoiceHoldCancel: () -> Unit = {},
    /** 外部请求「现在发送一次」。值一变就触发，复用同一条发送路径。 */
    sendSignal: Int = 0,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    /** 上下文环热区的根坐标，退出组合时重置为 [Rect.Zero]。 */
    onStatsChipPositioned: ((Rect) -> Unit)? = null,
    miniBookmark: ReadingBookmarkState? = null,
    hideDefaultCapsules: Boolean = false,
    focusRequester: FocusRequester = remember { FocusRequester() },
) {
    val colors = LocalChatColors.current
    val keyboard = LocalSoftwareKeyboardController.current
    val haptic = LocalHapticFeedback.current
    val window = LocalWindowInfo.current
    val imeInsets = WindowInsets.ime
    val imeSuppressed = LocalImeSuppressed.current

    /**
     * 「空框 + 有语音能力」才挂长按热区。
     *
     * 有字时长按要让位给**选词** —— 那是文本框自己的默认语义，抢掉它编辑会变得很难用。
     */
    val holdToTalkActive = holdToTalkEnabled && text.isEmpty()

    // 语音说完自动发送：外部把 sendSignal 改一下，这里复用同一条发送路径
    LaunchedEffect(sendSignal) {
        if (sendSignal > 0) onSend()
    }

    /*
     * 进入编辑态时自动聚焦并**拉起输入法**。
     *
     * 只调 requestFocus() 是不够的 —— 它只给焦点，系统输入法不会自己出来，
     * 表现为「点了消息、光标在闪、但键盘没弹」。必须显式 show()，
     * 且要等一帧让焦点真正落到输入框上，否则 show() 会被忽略。
     */
    LaunchedEffect(editingLabel) {
        if (editingLabel == null) return@LaunchedEffect
        runCatching {
            focusRequester.requestFocus()
            withFrameNanos { }
            keyboard?.show()
        }
    }

    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
        if (!compact && (showMcpTools || showOfflineVoice)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 4.dp, bottom = 8.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showMcpTools) McpToolsChip(enabled = mcpToolsEnabled, onClick = onToggleMcpTools)
                if (showOfflineVoice) offlineControl()
            }
        }

        // 迷你爪单独占用框沿上方的空间，给附件和表情联想条让位，纸条末端由输入框盖住。
        if (!compact && miniBookmark != null) {
            MiniReadingBookmark(
                onResume = miniBookmark.onResume,
                interactive = !miniBookmark.animating,
                gripProvider = miniBookmark.gripProvider,
                retractProvider = miniBookmark.retractProvider,
            )
        }
        ChatComposerPill(Modifier.readingInputRail(compact)) {
            // ── 「修改输入」标题行 ─────────────────────────
            if (editingLabel != null && !compact) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = editingLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.placeholder,
                        modifier = Modifier.weight(1f),
                    )
                    IconCircleButton(
                        icon = AppIcons.Close,
                        contentDescription = stringResource(R.string.input_cancel_edit),
                        onClick = onCancelEdit,
                        size = 26.dp,
                        iconSize = 14.dp,
                        tint = colors.processText,
                    )
                }
            }

            /*
             * 光标：**外部换文本**（恢复草稿 / 切会话）时放到末尾 —— 那是"接着往下写"；
             * 用户自己打字时光标不动。
             *
             * `BasicTextField` 的 `String` 重载不保证换文本后光标落在哪，这里自己钉住。
             */
            var fieldValue by remember { mutableStateOf(TextFieldValue(text = text)) }
            LaunchedEffect(text) {
                if (fieldValue.text != text) {
                    fieldValue = TextFieldValue(text = text, selection = TextRange(text.length))
                }
            }
            BasicTextField(
                value = fieldValue,
                onValueChange = {
                    fieldValue = it
                    if (it.text != text) onTextChange(it.text)
                },
                modifier = Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    // 在测量期根据当前键盘高度限制最大高度，横屏 / 分屏键盘动画全程零重组
                    .layout { measurable, constraints ->
                        val keyboardHeightPx = if (imeSuppressed.suppressed) 0 else imeInsets.getBottom(this)
                        val maxEditorHeightPx = ((window.containerSize.height - keyboardHeightPx) * 0.4f)
                            .roundToInt().coerceIn(44.dp.roundToPx(), 160.dp.roundToPx())
                        val minEditorHeightPx = 40.dp.roundToPx()
                        val clampedMax = maxEditorHeightPx.coerceIn(
                            constraints.minHeight,
                            constraints.maxHeight,
                        )
                        val clampedMin = minEditorHeightPx.coerceIn(
                            constraints.minHeight,
                            clampedMax,
                        )
                        val placeable = measurable.measure(
                            constraints.copy(minHeight = clampedMin, maxHeight = clampedMax),
                        )
                        layout(placeable.width, placeable.height) {
                            placeable.placeRelative(0, 0)
                        }
                    }
                    .focusRequester(focusRequester)
                    /*
                     * 按住说话：只挂在**空输入框**上，且不消费短按 ——
                     * 点一下照常聚焦、光标照常落位，打字与说话不会互相抢。
                     */
                    .pointerInput(holdToTalkActive) {
                        if (!holdToTalkActive) return@pointerInput
                        val cancelSlop = VoiceCancelSlop.toPx()
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val releasedEarly = withTimeoutOrNull(
                                viewConfiguration.longPressTimeoutMillis,
                            ) { waitForUpOrCancellation() }
                            if (releasedEarly != null) return@awaitEachGesture

                            onVoiceHoldStart()
                            /*
                             * 按住期间向上滑超过 [VoiceCancelSlop] 就算取消 ——
                             * 松手时不发送、也不保留识别结果。这是"说错了想撤回"
                             * 唯一的即时出口：不给它，用户只能等发出去再删。
                             */
                            var cancelled = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                if (!cancelled && down.position.y - change.position.y > cancelSlop) {
                                    cancelled = true
                                    // 越过取消线的那一下：手指挡着屏幕，靠这一震知道「松手就不发了」
                                    haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                }
                                change.consume()
                            }
                            if (cancelled) onVoiceHoldCancel() else onVoiceHoldEnd()
                        }
                    }
                    // 用户点回输入框时收起面板，避免键盘与面板同时占屏
                    .onFocusChanged {
                        if (it.isFocused) onTextFieldFocused()
                    },
                textStyle = LocalTextStyle.current.merge(
                    MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 16.sp,
                        lineHeight = 23.sp,
                    ),
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                maxLines = 6,
                decorationBox = { inner ->
                    Box(
                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 5.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (text.isEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                // 正在听：前面跳一组声波条，告诉用户"麦克风是开着的"
                                if (voiceListening) {
                                    VoiceBars(color = MaterialTheme.colorScheme.primary, height = 16.dp)
                                    Spacer(Modifier.size(10.dp))
                                }
                                Text(
                                    text = when {
                                        voiceListening -> stringResource(R.string.voice_listening)
                                        holdToTalkActive -> stringResource(R.string.input_hint_hold_to_talk)
                                        else -> stringResource(R.string.input_hint)
                                    },
                                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 23.sp),
                                    color = if (voiceListening) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        colors.placeholder
                                    },
                                    maxLines = 1,
                                )
                            }
                        }
                        inner()
                    }
                },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (canAttach) {
                    Box(Modifier.guideAnchor(GuideTarget.Attach)) {
                        ChatComposerAttachButton(expanded = attachPanelOpen, onClick = onAttachClick)
                    }
                }
                val showDefaults = !compact && !hideDefaultCapsules
                // 右侧操作优先测量，剩余宽度容纳小图和档位。
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    DefaultComposerControl(showDefaults) {
                        ComposerThinkingButton(
                            level = reasoningLevel,
                            expanded = thinkingPanelOpen,
                            onClick = onOpenThinkingPanel,
                        )
                    }
                }
                DefaultComposerControl(showDefaults) {
                    ContextMeterRing(
                        stats = contextStats,
                        compacting = compacting,
                        expanded = statsPanelOpen,
                        onClick = onOpenStatsPanel,
                        modifier = Modifier.observeMeterBounds(showDefaults, onStatsChipPositioned),
                    )
                }
                if (compact && editingLabel != null) {
                    PillButton(
                        icon = AppIcons.Close, contentDescription = stringResource(R.string.input_cancel_edit),
                        onClick = onCancelEdit, background = Color.Transparent, tint = colors.processText,
                    )
                }
                if (onOpenStickers != null) {
                    val assistantName = rememberAssistantProfile().name
                    PillButton(
                        icon = StickerSmileIcon,
                        contentDescription = stringResource(R.string.sticker_picker_open, assistantName),
                        onClick = onOpenStickers,
                        background = if (stickerPanelOpen) colors.capsuleSelected else Color.Transparent,
                        tint = if (stickerPanelOpen) colors.sayText else MaterialTheme.colorScheme.onBackground,
                    )
                }
                val hasContent = text.isNotBlank() || pendingCount > 0
                when {
                    streaming || hasContent || !showVoice -> ChatComposerSendButton(
                        stopping = streaming,
                        enabled = streaming || hasContent,
                        onClick = if (streaming) onStop else onSend,
                    )
                    else -> PillButton(
                        icon = AppIcons.Phone,
                        contentDescription = stringResource(R.string.voice_chat),
                        onClick = onToggleVoice,
                        background = Color.Transparent,
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                }
            }
        }
    }
}

@Composable
private fun DefaultComposerControl(visible: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(150)) + expandHorizontally(tween(180, easing = MotionEasing)),
        exit = fadeOut(tween(120)) + shrinkHorizontally(tween(150, easing = MotionEasing)),
    ) {
        content()
    }
}

@Composable
private fun Modifier.observeMeterBounds(visible: Boolean, onPositioned: ((Rect) -> Unit)?): Modifier {
    if (onPositioned == null || !visible) return this
    val latest by rememberUpdatedState(onPositioned)
    DisposableEffect(Unit) { onDispose { latest(Rect.Zero) } }
    return onGloballyPositioned { latest(it.boundsInRoot()) }
}
