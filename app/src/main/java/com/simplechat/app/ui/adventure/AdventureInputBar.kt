package com.simplechat.app.ui.adventure

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.R
import com.simplechat.app.adventure.YiHuiSuggestions
import com.simplechat.app.data.SettingsStore
import com.simplechat.app.ui.chat.AlieStickers
import com.simplechat.app.ui.chat.ChatViewModel
import com.simplechat.app.ui.chat.PendingSticker
import com.simplechat.app.ui.chat.StickerPicker
import com.simplechat.app.ui.chat.StickerSmileIcon
import com.simplechat.app.ui.chat.withDraftSticker
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.ChatComposerPill
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.WobblyCircleShape
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.launch

private enum class AdventureInputPanel { NONE, PLUS, STICKERS }

private val BarButtonSize = 42.dp

internal fun TextFieldValue.wrapAdventureSelection(open: Char, close: Char): TextFieldValue {
    val start = selection.min
    val end = selection.max
    val wrapped = text.replaceRange(start, end, "$open${text.substring(start, end)}$close")
    return TextFieldValue(wrapped, selection = TextRange(end + 1))
}

internal class AdventureDraft(
    input: MutableState<TextFieldValue>,
    pending: MutableState<String?>,
) {
    var field by input
    var stickerId by pending
    val hasText by derivedStateOf { field.text.isNotBlank() }

    fun submit(send: (String, () -> Unit, () -> Unit) -> Unit, rememberSticker: (String) -> Unit) {
        val submitted = field
        val id = stickerId
        val sticker = id?.let { AlieStickers.byId[it] }
        val payload = withDraftSticker(submitted.text.trim(), sticker)
        if (payload.isBlank()) return
        // 点击即切换到新草稿，旧回调不能清掉同样的文字或同一张贴纸。
        field = TextFieldValue()
        stickerId = null
        send(payload, {
            if (sticker != null) rememberSticker(sticker.id)
        }, {
            val next = field
            val restore = if (stickerId != null && sticker != null) payload else submitted.text
            if (stickerId == null) stickerId = id
            if (next.text.isEmpty() && restore == submitted.text) {
                field = submitted.copy(composition = null)
            } else if (restore.isNotBlank()) {
                val prefix = if (next.text.isEmpty()) restore else "$restore\n"
                field = TextFieldValue(prefix + next.text, TextRange(
                    prefix.length + next.selection.start, prefix.length + next.selection.end,
                ))
            }
        })
    }
}

/**
 * 独立奇遇底部极简输入栏（严格对照草图 1：无语音输入按钮、无联网搜索胶囊）：
 * - 左侧：`+` 圆形按钮，展开极简三行工具面板（上下文占用圆环 / 思考程度四档 / 主动发表情开关）；
 * - 中间：圆角文本输入框；
 * - 右侧：`😊` 表情按钮（展开轻量贴纸面板）+ 发送 / 停止圆形按钮。
 */
@Composable
internal fun AdventureInputBar(
    vm: ChatViewModel,
    settingsStore: SettingsStore,
    enabled: Boolean,
    suggestions: YiHuiSuggestions?,
    canSendSuggestion: () -> Boolean,
    onInputOpen: () -> Unit,
    onSendText: (String, onStored: () -> Unit, onFailure: () -> Unit) -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val stored by settingsStore.flow.collectAsStateWithLifecycle(
        initialValue = remember(settingsStore) { settingsStore.currentOrDefault() },
    )

    val input = rememberSaveable(vm.currentConversationId, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue())
    }
    val pending = rememberSaveable(vm.currentConversationId) { mutableStateOf<String?>(null) }
    val draft = remember(input, pending) { AdventureDraft(input, pending) }
    val custom by AlieStickers.customFlow.collectAsStateWithLifecycle()
    val sticker = remember(draft.stickerId, custom) { draft.stickerId?.let { AlieStickers.byId[it] } }
    val focusRequester = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var activePanel by remember { mutableStateOf(AdventureInputPanel.NONE) }
    val streaming = vm.isStreaming
    val motion = rememberMotionEnabled()
    BackHandler(enabled && activePanel != AdventureInputPanel.NONE) {
        activePanel = AdventureInputPanel.NONE
    }

    fun submitDraft() {
        if (!enabled || vm.isStreaming || vm.isSubmittingChatInput) return
        activePanel = AdventureInputPanel.NONE
        draft.submit(onSendText) { id -> scope.launch { settingsStore.rememberSticker(id) } }
    }

    fun tapBracket(bracket: AdventureBracket) {
        draft.field = draft.field.tapAdventureBracket(bracket)
        focusRequester.requestFocus()
        keyboard?.show()
    }

    fun togglePanel(target: AdventureInputPanel) {
        val next = if (activePanel == target) AdventureInputPanel.NONE else target
        if (next != AdventureInputPanel.NONE) {
            onInputOpen()
            keyboard?.hide()
        }
        activePanel = next
    }

    fun showSuggestions() = activePanel == AdventureInputPanel.NONE && draft.field.text.isEmpty() && sticker == null
    if (suggestions != null && showSuggestions()) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            AdventureChoiceBoard(
                title = suggestions.title,
                options = suggestions.lines,
                enabled = enabled && !streaming && !vm.isSubmittingChatInput,
                onChoose = { index ->
                    if (showSuggestions() && canSendSuggestion()) {
                        val line = suggestions.lines[index]
                        draft.field = TextFieldValue(line, TextRange(line.length))
                        submitDraft()
                    }
                },
                // 键盘展开后也留出输入框和正文的空间，较长的建议在木牌内滚动。
                modifier = Modifier.widthIn(max = 584.dp).layout { measurable, constraints ->
                    val limit = (constraints.maxHeight * .4f).toInt().coerceAtMost(240.dp.roundToPx())
                    val board = measurable.measure(constraints.copy(maxHeight = limit))
                    layout(board.width, board.height) { board.placeRelative(0, 0) }
                },
            )
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // ── `+` 极简三行扩展面板 ─────────────────────────────────
        AnimatedVisibility(
            visible = activePanel == AdventureInputPanel.PLUS,
            enter = if (motion) expandVertically(tween(200, easing = MotionEasing)) + fadeIn(tween(160)) else EnterTransition.None,
            exit = if (motion) shrinkVertically(tween(150, easing = MotionEasing)) + fadeOut(tween(120)) else ExitTransition.None,
        ) {
            AdventurePlusPanel(
                vm = vm,
                stored = stored,
                onToggleStickers = { checked ->
                    scope.launch { settingsStore.setAssistantStickersEnabled(checked) }
                },
            )
        }

        // ── `😊` 贴纸选择面板 ──────────────────────────────────
        AnimatedVisibility(
            visible = activePanel == AdventureInputPanel.STICKERS,
            enter = if (motion) expandVertically(tween(200, easing = MotionEasing)) + fadeIn(tween(160)) else EnterTransition.None,
            exit = if (motion) shrinkVertically(tween(150, easing = MotionEasing)) + fadeOut(tween(120)) else ExitTransition.None,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp)
                    .hardShadow(SketchShapes.Card, offsetX = 2.dp, offsetY = 3.dp, cacheMask = false)
                    .background(colors.card, SketchShapes.Card)
                    .crayonBorder(SketchShapes.Card, color = colors.softLine, width = SoftLineWidth, seed = 17, growing = true)
                    .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
            ) {
                StickerPicker(
                    recent = stored.recentStickerIds,
                    onCreate = { activePanel = AdventureInputPanel.NONE },
                    canPick = enabled,
                    attachToDraft = true,
                    onPick = { picked ->
                        draft.stickerId = picked.id
                        activePanel = AdventureInputPanel.NONE
                    },
                )
            }
        }

        if (sticker != null) {
            PendingSticker(sticker, onRemove = { draft.stickerId = null })
        }
        // ── 底部单行输入胶囊：[＋] [输入框] [😊] [发送 / 停止] ───────
        Column(Modifier.fillMaxWidth().graphicsLayer()) {
            if (focused && enabled && activePanel == AdventureInputPanel.NONE) {
                AdventureBracketTabs(draft, onTap = ::tapBracket)
            }
            ChatComposerPill(fill = colors.card.copy(alpha = 0.46f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val plusOpen = activePanel == AdventureInputPanel.PLUS
                    val plusSpin by animateFloatAsState(
                        targetValue = if (plusOpen) 45f else 0f,
                        animationSpec = tween(if (motion) 200 else 0, easing = MotionEasing),
                        label = "adventurePlusSpin",
                    )
                    AdventureBarCircleButton(
                        icon = AppIcons.Add,
                        contentDescription = stringResource(
                            if (plusOpen) R.string.input_more_collapse else R.string.input_more,
                        ),
                        onClick = { togglePanel(AdventureInputPanel.PLUS) },
                        background = if (plusOpen) colors.capsuleSelected else Color.Transparent,
                        tint = if (plusOpen) colors.sayText else MaterialTheme.colorScheme.onBackground,
                        iconModifier = Modifier.graphicsLayer { rotationZ = plusSpin },
                    )

                    AdventureTextField(
                        draft = draft,
                        enabled = enabled,
                        focusRequester = focusRequester,
                        onFocus = { isFocused ->
                            focused = isFocused
                            if (isFocused) activePanel = AdventureInputPanel.NONE
                        },
                        onTyping = { activePanel = AdventureInputPanel.NONE },
                        modifier = Modifier.weight(1f),
                    )

                    val stickerOpen = activePanel == AdventureInputPanel.STICKERS
                    AdventureBarCircleButton(
                        icon = StickerSmileIcon,
                        contentDescription = stringResource(R.string.sticker_picker_open),
                        onClick = { togglePanel(AdventureInputPanel.STICKERS) },
                        enabled = enabled,
                        background = if (stickerOpen) colors.capsuleSelected else Color.Transparent,
                        tint = when {
                            !enabled -> colors.placeholder
                            stickerOpen -> colors.sayText
                            else -> MaterialTheme.colorScheme.onBackground
                        },
                    )

                    val canSend = enabled && !vm.isSubmittingChatInput && (sticker != null || draft.hasText)
                    AdventureBarCircleButton(
                        icon = if (streaming) AppIcons.Stop else AppIcons.Send,
                        contentDescription = stringResource(
                            if (streaming) R.string.input_stop else R.string.input_send,
                        ),
                        onClick = if (streaming) onStop else ::submitDraft,
                        enabled = streaming || canSend,
                        shape = if (streaming) CircleShape else WobblyCircleShape,
                        background = when {
                            streaming -> MaterialTheme.colorScheme.onBackground
                            canSend -> MaterialTheme.colorScheme.primary
                            else -> colors.fieldBackground
                        },
                        tint = if (streaming || canSend) colors.card else colors.placeholder,
                        iconSize = if (streaming) 18.dp else 20.dp,
                    )
                }
            }
        }
    }
}

@Composable
private fun AdventureTextField(
    draft: AdventureDraft,
    enabled: Boolean,
    focusRequester: FocusRequester,
    onFocus: (Boolean) -> Unit,
    onTyping: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val bracketTint = rememberAdventureBracketTint()
    BasicTextField(
        value = draft.field,
        onValueChange = {
            draft.field = it
            onTyping()
        },
        enabled = enabled,
        modifier = modifier.focusRequester(focusRequester)
            .heightIn(min = BarButtonSize, max = 128.dp)
            .background(colors.fieldBackground.copy(alpha = 0.22f), RoundedCornerShape(18.dp))
            .onFocusChanged { onFocus(it.isFocused) },
        textStyle = LocalTextStyle.current.merge(
            MaterialTheme.typography.bodyLarge.copy(
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 15.5.sp,
                lineHeight = 22.sp,
            ),
        ),
        visualTransformation = bracketTint,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        maxLines = 5,
        decorationBox = { inner ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (draft.field.text.isEmpty()) {
                    Text(
                        text = stringResource(R.string.adventure_input_hint),
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = 15.5.sp,
                            lineHeight = 22.sp,
                        ),
                        color = colors.placeholder,
                        maxLines = 1,
                    )
                }
                inner()
            }
        },
    )
}

@Composable
private fun AdventureBarCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    background: Color,
    tint: Color,
    enabled: Boolean = true,
    shape: Shape = CircleShape,
    iconSize: Dp = 21.dp,
    iconModifier: Modifier = Modifier,
) {
    Box(
        modifier = Modifier
            .size(BarButtonSize)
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
