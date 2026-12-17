package com.simplechat.app.ui.chat

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.withTimeoutOrNull
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.LocalImeSuppressed
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppShadow
import com.simplechat.app.data.Res
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.VoiceBars
import com.simplechat.app.ui.common.ChatComposerPill
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.PillShape
import com.simplechat.app.ui.common.ProgressRing
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.WobblyCircleShape
import com.simplechat.app.ui.common.crayonPressable
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 输入区。
 *
 * 思考胶囊常驻在上方；输入时展开为文本区和工具栏。
 *
 * ```
 * [ 思考 · high ⌄ ]
 * [ ＋ ][ 搜索 ]  文本 / 展开后的工具栏  [占用][语音][↑/■]
 * ```
 *
 * 编辑器保持同一个实例，布局变形不重建输入连接。设置在加号菜单中。
 */
@Composable
fun InputBar(
    text: String,
    onTextChange: (String) -> Unit,
    reasoningLevel: ReasoningLevel,
    supportsThinking: Boolean,
    offThinkingAsLow: Boolean = false,
    thinkingPanelOpen: Boolean,
    /** 搜索独立开关，通道不支持时不显示。 */
    webSearchEnabled: Boolean = false,
    showWebSearch: Boolean = false,
    onToggleWebSearch: () -> Unit = {},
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
    /** 上下文占用。圆环 + 长度，点开是统计面板。 */
    contextStats: ContextStats,
    /** 是否正在自动或手动压缩上下文；为真时在占用签上给出轻量压缩中指示。 */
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
) {
    val colors = LocalChatColors.current
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val haptic = LocalHapticFeedback.current
    val configuration = LocalConfiguration.current
    val imeInsets = WindowInsets.ime
    val imeSuppressed = LocalImeSuppressed.current
    val screenHeightDp = configuration.screenHeightDp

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

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
    ) {
        // ── 胶囊上方一排小签（demo `.chips`）：思考档位 · 联网 · 上下文占用 ──
        if (!compact) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val chipScroll = rememberScrollState()
                Row(
                    Modifier.weight(1f).drawWithContent {
                        drawContent()
                        if (chipScroll.canScrollForward) {
                            val fade = 12.dp.toPx().coerceAtMost(size.width)
                            drawRect(Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, colors.pageBackground),
                                startX = size.width - fade,
                                endX = size.width,
                            ))
                        }
                    }.horizontalScroll(chipScroll),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThinkingChip(
                        level = reasoningLevel,
                        supportsThinking = supportsThinking,
                        offThinkingAsLow = offThinkingAsLow,
                        expanded = thinkingPanelOpen,
                        onClick = onOpenThinkingPanel,
                    )
                    if (showWebSearch) WebSearchChip(enabled = webSearchEnabled, onClick = onToggleWebSearch)
                    if (showMcpTools) McpToolsChip(enabled = mcpToolsEnabled, onClick = onToggleMcpTools)
                    if (showOfflineVoice) {
                        offlineControl()
                    }
                }
                ContextMeterChip(
                    stats = contextStats,
                    compacting = compacting,
                    expanded = statsPanelOpen,
                    onClick = onOpenStatsPanel,
                )
            }
        }

        // ── 输入胶囊（demo `.pill.sk`）：[＋] [文本] [停止 / 发送 / 麦克风] ──
        ChatComposerPill {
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
            // 按钮贴底（demo `align-items:flex-end`）：多行时文本往上长，两颗钮留在拇指边
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (canAttach) {
                    Box(Modifier.guideAnchor(GuideTarget.Attach)) {
                        ChatComposerAttachButton(expanded = attachPanelOpen, onClick = onAttachClick)
                    }
                } else {
                    Spacer(Modifier.width(6.dp))
                }
                BasicTextField(
                    value = fieldValue,
                    onValueChange = {
                        fieldValue = it
                        if (it.text != text) onTextChange(it.text)
                    },
                    modifier = Modifier
                        .weight(1f)
                        // 在测量期根据当前键盘高度限制最大高度，横屏 / 分屏键盘动画全程零重组
                        .layout { measurable, constraints ->
                            val keyboardHeightDp = if (imeSuppressed.suppressed) {
                                0f
                            } else {
                                imeInsets.getBottom(this).toDp().value
                            }
                            val maxEditorHeightPx = ((screenHeightDp - keyboardHeightDp) * 0.4f)
                                .coerceIn(44f, 160f).dp.roundToPx()
                            val minEditorHeightPx = PillButtonSize.roundToPx()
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
                            modifier = Modifier.padding(horizontal = 2.dp, vertical = 10.dp),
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
internal fun ChatComposerSendButton(stopping: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    PillButton(
        icon = if (stopping) AppIcons.Stop else AppIcons.ArrowUp,
        contentDescription = stringResource(if (stopping) R.string.input_stop else R.string.input_send),
        onClick = onClick,
        enabled = enabled,
        shape = if (stopping) CircleShape else WobblyCircleShape,
        background = when {
            !enabled -> colors.fieldBackground
            stopping -> MaterialTheme.colorScheme.onBackground
            else -> MaterialTheme.colorScheme.primary
        },
        tint = if (enabled) colors.card else colors.placeholder,
        iconSize = if (stopping) 18.dp else 22.dp,
    )
}

@Composable
internal fun ChatComposerAttachButton(
    expanded: Boolean,
    enabled: Boolean = true,
    contentDescription: String = stringResource(if (expanded) R.string.input_more_collapse else R.string.input_more),
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val spin = animateFloatAsState(
        targetValue = if (expanded) 45f else 0f,
        animationSpec = tween(200, easing = MotionEasing),
        label = "attachSpin",
    )
    PillButton(
        icon = AppIcons.Add,
        contentDescription = contentDescription,
        onClick = onClick,
        enabled = enabled,
        background = if (expanded) colors.capsuleSelected else Color.Transparent,
        tint = when {
            !enabled -> colors.placeholder
            expanded -> colors.sayText
            else -> MaterialTheme.colorScheme.onBackground
        },
        iconModifier = Modifier.graphicsLayer { rotationZ = spin.value },
    )
}

/** 胶囊里两颗圆钮的直径（demo `.pill .b`）。 */
private val PillButtonSize = 44.dp

/** 按住说话时，上滑超过这个距离即视为取消。 */
private val VoiceCancelSlop = 56.dp

/** 胶囊里的圆钮：按下往右下压一下（[crayonPressable]），不描边、不投影。 */
@Composable
private fun PillButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    background: Color,
    tint: Color,
    enabled: Boolean = true,
    shape: Shape = CircleShape,
    iconSize: Dp = 22.dp,
    iconModifier: Modifier = Modifier,
) {
    Box(
        modifier = Modifier
            .size(PillButtonSize)
            .crayonPressable(
                shape = shape,
                background = background,
                onClick = onClick,
                shadow = false,
                borderWidth = 0.dp,
                enabled = enabled,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = iconModifier.size(iconSize),
        )
    }
}

/** demo `.chip` 的 `border-radius: 14px 12px 15px 12px`。 */
private val ChipShape = SketchShape(14.dp to 14.dp, 12.dp to 12.dp, 15.dp to 15.dp, 12.dp to 12.dp)

/**
 * 胶囊上方的小签（demo `.chip.sk`）：纸底 + 细蜡笔边；打开时换成浅柿色底、说话色字。
 * `content` 拿到当前该用的前景色。
 */
@Composable
internal fun ComposerChip(
    on: Boolean,
    onClick: () -> Unit,
    seed: Int,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    borderColor: Color = LocalChatColors.current.crayonLine,
    content: @Composable RowScope.(Color) -> Unit,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = modifier
            .heightIn(min = 30.dp)
            .crayonPressable(
                shape = ChipShape,
                enabled = enabled,
                background = if (on) colors.capsuleSelected else colors.card,
                onClick = onClick,
                shadow = false,
                borderWidth = 1.6.dp,
                borderColor = borderColor,
                seed = seed,
            )
            .padding(horizontal = 11.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        content(when {
            !enabled -> colors.placeholder
            on -> colors.sayText
            else -> MaterialTheme.colorScheme.onBackground
        })
    }
}

internal val ChipTextStyle: TextStyle
    @Composable get() = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp)

/** 思考等级常驻摘要；不支持思考时仍可打开面板切换模型。 */
@Composable
private fun ThinkingChip(
    level: ReasoningLevel,
    supportsThinking: Boolean,
    offThinkingAsLow: Boolean,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    val on = (supportsThinking && level.enabled) || expanded
    val levelText = when {
        supportsThinking && level.enabled -> level.label
        offThinkingAsLow -> stringResource(R.string.reasoning_low)
        supportsThinking -> level.label
        else -> stringResource(R.string.thinking_unavailable_short)
    }
    val summary = stringResource(R.string.input_thinking_level, levelText)
    val a11yLabel = "${stringResource(R.string.input_thinking)}: $levelText"
    ComposerChip(
        on = on,
        onClick = onClick,
        seed = 21,
        modifier = Modifier.guideAnchor(GuideTarget.ThinkingEntry).semantics { contentDescription = a11yLabel },
    ) { content ->
        Icon(AppIcons.Brain, contentDescription = null, tint = content, modifier = Modifier.size(15.dp))
        Text(text = summary, style = ChipTextStyle, color = content, maxLines = 1)
        Icon(
            imageVector = AppIcons.ChevronDown,
            contentDescription = null,
            tint = content,
            // 展开时箭头翻转，给出明确的方向反馈
            modifier = Modifier
                .size(13.dp)
                .rotate(if (expanded) 180f else 0f),
        )
    }
}

/** 联网搜索开关；开着时整枚签子变成浅柿色。 */
@Composable
private fun WebSearchChip(enabled: Boolean, onClick: () -> Unit) {
    val label = stringResource(R.string.web_search)
    ComposerChip(
        on = enabled,
        onClick = onClick,
        seed = 22,
        modifier = Modifier.semantics {
            stateDescription = if (enabled) Res.get(R.string.web_search_on) else Res.get(R.string.web_search_off)
        },
    ) { content ->
        Icon(AppIcons.Globe, contentDescription = null, tint = content, modifier = Modifier.size(15.dp))
        Text(text = label, style = ChipTextStyle, color = content, maxLines = 1)
    }
}

/** Remote MCP 工具按需开关。 */
@Composable
private fun McpToolsChip(enabled: Boolean, onClick: () -> Unit) {
    val label = stringResource(R.string.mcp_chip_label)
    ComposerChip(
        on = enabled,
        onClick = onClick,
        seed = 23,
    ) { content ->
        Icon(AppIcons.Sliders, contentDescription = null, tint = content, modifier = Modifier.size(15.dp))
        Text(text = label, style = ChipTextStyle, color = content, maxLines = 1)
    }
}

@Composable
internal fun rememberCompactingPulse(active: Boolean): State<Float>? =
    if (active && rememberMotionEnabled()) {
        rememberInfiniteTransition(label = "compactPulse").animateFloat(
            initialValue = 1f,
            targetValue = 0.35f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "compactPulseAlpha",
        )
    } else {
        null
    }

/**
 * 上下文占用入口：圆环 + 百分比。
 *
 * 颜色按占用分三档，让"该压缩了"在**不点开面板**的情况下也看得见：
 * 常规（<75%）/ 接近阈值（≥75%）/ 逼近上限（≥90%）。
 *
 * 压缩生效时百分比后面多一个品牌色的小点，提示"发出去的和本地看到的不一样"；
 * 后台正在压缩时即使尚无旧摘要也显示该状态点（并配合主题色描边与轻量呼吸），
 * 让用户静置时能一眼看出上下文正在后台整理。
 */
@Composable
private fun ContextMeterChip(
    stats: ContextStats,
    compacting: Boolean,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val primaryColor = MaterialTheme.colorScheme.primary
    val accent = when {
        stats.ratio >= 0.9f -> colors.danger
        stats.ratio >= 0.75f -> colors.warning
        else -> primaryColor
    }
    val chipDescription = stringResource(
        if (compacting) R.string.compact_running else R.string.stats_context_usage,
    )
    val compactPulse = rememberCompactingPulse(compacting)
    ComposerChip(
        on = expanded,
        onClick = onClick,
        seed = 23,
        borderColor = if (compacting) primaryColor else colors.crayonLine,
        modifier = Modifier.guideAnchor(GuideTarget.StatsEntry).semantics { contentDescription = chipDescription },
    ) { content ->
        ProgressRing(
            progress = stats.ratio,
            color = accent,
            trackColor = colors.outline,
            size = 14.dp,
            strokeWidth = 2.dp,
            modifier = if (compactPulse != null) {
                Modifier.graphicsLayer { alpha = 0.55f + 0.45f * compactPulse.value }
            } else {
                Modifier
            },
        )
        Text(
            text = "${stats.percent}%",
            style = ChipTextStyle,
            // 接近阈值 / 逼近上限：数字跟着变色。这个信号只留在环上太容易被忽略
            color = if (!expanded && stats.ratio >= 0.75f) accent else content,
            maxLines = 1,
        )
        if (stats.hasCompaction || compacting) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .then(
                        if (compactPulse != null) {
                            Modifier.graphicsLayer {
                                val pulse = compactPulse.value
                                alpha = pulse
                                val scale = 0.85f + 0.25f * pulse
                                scaleX = scale
                                scaleY = scale
                            }
                        } else {
                            Modifier
                        },
                    )
                    .background(primaryColor, CircleShape),
            )
        }
    }
}

/** 无背景的圆形图标按钮，48dp 触控目标。等价于 [IconCircleButton] 的大尺寸预设。 */
@Composable
fun IconAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onBackground,
    modifier: Modifier = Modifier,
) {
    IconCircleButton(
        icon = icon,
        contentDescription = contentDescription,
        onClick = onClick,
        modifier = modifier,
        size = 48.dp,
        iconSize = 24.dp,
        tint = tint,
    )
}
