package com.simplechat.app.ui.chat

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.unit.dp
import com.simplechat.app.net.MemoryMutation
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.ui.rememberKeyboardVisible
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal class ChatPanels {
    var panel by mutableStateOf(InputPanelState.NONE)
    var pendingPanel by mutableStateOf<InputPanelState?>(null)
    var slashSettingActive by mutableStateOf(false)
    var immediateBookmarkDismiss by mutableStateOf(false)
    var assistantCardOpen by mutableStateOf(false)
    var assistantEditOpen by mutableStateOf(false)
    var avatarMenuOpen by mutableStateOf(false)
    var topBarMoreMenuOpen by mutableStateOf(false)

    fun close() {
        pendingPanel = null
        panel = InputPanelState.NONE
    }
}

internal class ChatMessageTargets {
    var deleteTarget by mutableStateOf<UiMessage?>(null)
    var activeBookmark by mutableStateOf<MessageBookmarkRequest?>(null)
    var referenceTarget by mutableStateOf<com.simplechat.app.net.LocalReference?>(null)
    var mutationTarget by mutableStateOf<MemoryMutation?>(null)
    var rewriteModelTarget by mutableStateOf<UiMessage?>(null)
}

internal class ChatInteractions(
    val panels: ChatPanels,
    val targets: ChatMessageTargets,
    val sidebar: StickyNoteSidebar,
    val messageIndex: MessageIndexDragState,
    val onOpenStickyNotes: ((String?, Boolean) -> Unit)?,
    private val focusManager: FocusManager,
    private val keyboard: SoftwareKeyboardController?,
    private val insets: ChatScreenInsets,
) {
    fun dismissBookmark(immediate: Boolean = false) {
        if (immediate) panels.immediateBookmarkDismiss = true
        else if (targets.activeBookmark != null) panels.immediateBookmarkDismiss = false
        if (targets.activeBookmark != null) targets.activeBookmark = null
    }

    /** 仅清焦点（例如系统返回键已收起输入法但输入框仍残留光标焦点）。 */
    fun clearFocus() {
        focusManager.clearFocus()
    }

    /** 收起键盘与焦点。 */
    fun dismissInput() {
        focusManager.clearFocus()
        keyboard?.hide()
    }

    fun openStickyNotesManage(focusNoteId: String? = null, openNew: Boolean = false) {
        val open = onOpenStickyNotes ?: return
        dismissInput()
        panels.close()
        dismissBookmark()
        messageIndex.collapse()
        sidebar.interact()
        sidebar.dismiss()
        open(focusNoteId, openNew)
    }

    /** 展开面板时收起键盘 —— 键盘与面板同时占屏会让输入区几乎没有空间。 */
    fun openPanel(target: InputPanelState) {
        if (panels.panel == target) {
            panels.close()
            return
        }
        if (panels.pendingPanel == target) {
            panels.pendingPanel = null
            return
        }
        val currentImePx = if (insets.imeSuppressed.suppressed) 0 else insets.imeInsets.getBottom(insets.density)
        val thresholdPx = with(insets.density) { 24.dp.roundToPx() }
        dismissBookmark()
        sidebar.dismiss()
        if (messageIndex.isOpen || messageIndex.revealed > 0f) messageIndex.collapse()
        dismissInput()
        if (currentImePx > insets.bottomTabInset.insetPx + thresholdPx) {
            panels.panel = InputPanelState.NONE
            panels.pendingPanel = target
        } else {
            panels.pendingPanel = null
            panels.panel = target
        }
    }
}

@Composable
internal fun ChatInteractionEffects(
    vm: ChatViewModel,
    listState: LazyListState,
    controls: ChatInteractions,
    insets: ChatScreenInsets,
    chatLayerActive: Boolean,
    composerFocused: State<Boolean>,
) {
    // 切换会话后，长驻的手势监听仍应操作当前页面的书签和便签。
    val currentControls by rememberUpdatedState(controls)
    val currentChatLayerActive = rememberUpdatedState(chatLayerActive)
    val currentComposerFocused = rememberUpdatedState(composerFocused)
    val currentKeyboardVisible = rememberUpdatedState(rememberKeyboardVisible())
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) currentControls.dismissBookmark()
        }
    }
    LaunchedEffect(vm.currentConversationId, vm.switching) {
        controls.dismissBookmark(immediate = true)
        controls.sidebar.dismiss()
        if (controls.messageIndex.isOpen || controls.messageIndex.revealed > 0f) {
            controls.messageIndex.collapse()
        }
    }
    LaunchedEffect(vm) {
        snapshotFlow { vm.messages.isEmpty() }
            .distinctUntilChanged()
            .collect { empty ->
                if (empty && (currentControls.messageIndex.isOpen || currentControls.messageIndex.revealed > 0f)) {
                    currentControls.messageIndex.collapse()
                }
            }
    }
    LaunchedEffect(vm.isStreaming, vm.pathRevision) {
        controls.dismissBookmark(immediate = true)
    }
    LaunchedEffect(insets.imeInsets, insets.imeSuppressed, insets.density) {
        var wasImeOpen = false
        snapshotFlow {
            if (insets.imeSuppressed.suppressed) {
                false
            } else {
                insets.imeInsets.getBottom(insets.density) > 0 || currentKeyboardVisible.value
            }
        }.distinctUntilChanged().collect { imeOpen ->
            if (imeOpen) {
                currentControls.dismissBookmark()
            } else if (
                ChatEdgeSwipePolicy.shouldClearComposerFocusOnImeTransition(
                    wasImeOpen = wasImeOpen,
                    imeOpen = imeOpen,
                    imeSuppressed = insets.imeSuppressed.suppressed,
                    chatLayerActive = currentChatLayerActive.value,
                    composerFocused = currentComposerFocused.value.value,
                )
            ) {
                currentControls.clearFocus()
            }
            wasImeOpen = imeOpen
        }
    }
    LaunchedEffect(controls.messageIndex) {
        snapshotFlow { controls.messageIndex.openingOrOpen }
            .distinctUntilChanged()
            .collect { indexActive ->
                if (indexActive) {
                    currentControls.dismissBookmark()
                    currentControls.sidebar.dismiss()
                    currentControls.panels.close()
                    currentControls.dismissInput()
                }
            }
    }
    LaunchedEffect(chatLayerActive) {
        if (!chatLayerActive) {
            if (currentComposerFocused.value.value) {
                controls.clearFocus()
            }
            controls.dismissBookmark(immediate = true)
            controls.sidebar.dismiss()
            if (controls.messageIndex.isOpen || controls.messageIndex.revealed > 0f) {
                controls.messageIndex.collapse()
            }
        }
    }
    val noteBoardRevealEvent = vm.noteBoardRevealEvent
    val sidebarAllowed = !vm.currentConversationMemoryPaused && vm.settings.mode != ConversationMode.ROLEPLAY
    LaunchedEffect(noteBoardRevealEvent?.eventId, chatLayerActive, sidebarAllowed) {
        if (!sidebarAllowed) {
            controls.sidebar.dismiss()
            noteBoardRevealEvent?.let { vm.consumeNoteBoardReveal(it.eventId) }
            return@LaunchedEffect
        }
        val event = noteBoardRevealEvent ?: return@LaunchedEffect
        if (!chatLayerActive) return@LaunchedEffect
        val wasOpen = controls.sidebar.visible
        if (controls.sidebar.accept(event, android.os.SystemClock.elapsedRealtime()) && !wasOpen) {
            controls.panels.close()
            controls.dismissBookmark()
            controls.messageIndex.collapse()
        }
        vm.consumeNoteBoardReveal(event.eventId)
    }

    /** 键盘展开时切面板先等键盘回落过阈值再接棒展开，避免输入法和面板叠加把输入栏顶出屏幕再回弹。 */
    LaunchedEffect(controls.panels.pendingPanel) {
        val target = controls.panels.pendingPanel ?: return@LaunchedEffect
        val thresholdPx = with(insets.density) { 24.dp.roundToPx() }
        withTimeoutOrNull(180L) {
            snapshotFlow {
                if (insets.imeSuppressed.suppressed) 0 else insets.imeInsets.getBottom(insets.density)
            }.first { imePx ->
                imePx <= insets.bottomTabInset.insetPx + thresholdPx
            }
        }
        if (controls.panels.pendingPanel == target) {
            controls.panels.panel = target
            controls.panels.pendingPanel = null
        }
    }
}

@Composable
internal fun ChatPanelRouteEffects(
    controls: ChatInteractions,
    requestedPanelRoute: AppSettingRoute?,
    onRequestedPanelRouteConsumed: () -> Unit,
    mediaPanelOpen: Boolean,
) {
    LaunchedEffect(requestedPanelRoute) {
        val route = requestedPanelRoute ?: return@LaunchedEffect
        controls.dismissInput()
        controls.dismissBookmark()
        controls.sidebar.dismiss()
        when (route) {
            AppSettingRoute.CHAT_PANEL_THINKING -> controls.openPanel(InputPanelState.THINKING)
            AppSettingRoute.CHAT_PANEL_STATS -> controls.openPanel(InputPanelState.STATS)
            AppSettingRoute.CHAT_PANEL_SETTINGS -> controls.openPanel(InputPanelState.SETTINGS)
            AppSettingRoute.CHAT_PANEL_ATTACH -> {
                if (controls.panels.panel != InputPanelState.ATTACH && controls.panels.pendingPanel != InputPanelState.ATTACH) {
                    controls.openPanel(InputPanelState.ATTACH)
                }
            }
            AppSettingRoute.ASSISTANT_PROFILE -> {
                controls.panels.close()
                controls.panels.assistantCardOpen = true
            }
            else -> Unit
        }
        onRequestedPanelRouteConsumed()
    }

    // 从底部「生图」标签打开面板时，也和顶栏的生图按钮一样先收起键盘和 ＋ 面板
    LaunchedEffect(mediaPanelOpen) {
        if (mediaPanelOpen) {
            controls.dismissInput()
            controls.panels.close()
        }
    }
}
