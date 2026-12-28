package com.simplechat.app.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.simplechat.app.ui.rememberKeyboardVisible

/**
 * 隔离监听输入态 / 面板 / 浮层 / 弹窗与消息索引展开度，仅在布尔结果翻转时写入
 * [ChatEdgeSwipeState]，确保逐字打字、键盘动画和索引跟手拖动全程零顶层重组。
 */
@Composable
internal fun ChatEdgeSwipeSync(
    edgeSwipeState: ChatEdgeSwipeState,
    composer: ChatComposer,
    editId: String?,
    fetchingWebUrlState: State<String?>,
    composerFocused: State<Boolean>,
    voiceInput: ChatVoiceInput,
    panels: ChatPanels,
    sidebar: StickyNoteSidebar,
    targets: ChatMessageTargets,
    previews: ChatPreviewTargets,
    shareState: ChatShareState,
    reviewState: ChatReviewState,
    vm: ChatViewModel,
    checkIn: ChatCheckInState,
    callState: ChatCallState,
    insets: ChatScreenInsets,
    messageIndex: MessageIndexDragState,
    chatLayerActive: Boolean,
) {
    val keyboardVisible = rememberKeyboardVisible()
    val currentKeyboardVisible = rememberUpdatedState(keyboardVisible)
    val currentVoiceInput = rememberUpdatedState(voiceInput)
    val currentEditId = rememberUpdatedState(editId)
    val currentChatLayerActive = rememberUpdatedState(chatLayerActive)

    val chatIdle = remember(
        composer,
        fetchingWebUrlState,
        composerFocused,
        panels,
        sidebar,
        targets,
        previews,
        shareState,
        reviewState,
        vm,
        checkIn,
        callState,
        insets,
    ) {
        derivedStateOf {
            if (!currentChatLayerActive.value) return@derivedStateOf false
            val imePx = if (insets.imeSuppressed.suppressed) 0 else insets.imeInsets.getBottom(insets.density)
            val imeVisible = !insets.imeSuppressed.suppressed && (imePx > 0 || currentKeyboardVisible.value)
            val voice = currentVoiceInput.value
            val voiceRecording = voice.isRecording() || voice.voice?.state?.listening == true
            val hasDraftContent = composer.input.value.isNotBlank() ||
                composer.pending.value.isNotEmpty() ||
                currentEditId.value != null ||
                composer.editing.value != null ||
                composer.aiEditing.value != null ||
                composer.importingImages ||
                composer.importingOriginal ||
                fetchingWebUrlState.value != null
            val inChatDialogOrOverlayOpen = targets.deleteTarget != null ||
                targets.referenceTarget != null ||
                targets.mutationTarget != null ||
                targets.rewriteModelTarget != null ||
                previews.viewingImage != null ||
                previews.viewingFile != null ||
                previews.chatMarkupTarget != null ||
                previews.chatStickerTarget != null ||
                previews.chatZineTarget != null ||
                previews.chatVaultTarget != null ||
                shareState.activeShareSheet != null ||
                reviewState.reviewingChatSuggestions ||
                reviewState.noteProposalsDialogOpen ||
                vm.voiceMemorySuggestions.isNotEmpty() ||
                checkIn.medicationGateOpen ||
                callState.voiceCallConfirmOpen
            ChatEdgeSwipePolicy.isChatIdleForEdgeSwipe(
                ChatEdgeSwipeContext(
                    draftLoaded = composer.loaded,
                    switching = vm.switching,
                    imeVisible = imeVisible,
                    inputFocused = composerFocused.value,
                    hasDraftContent = hasDraftContent,
                    voiceRecording = voiceRecording,
                    composerPanelOpen = panels.panel != InputPanelState.NONE || panels.pendingPanel != null,
                    assistantSheetOpen = panels.assistantCardOpen || panels.assistantEditOpen,
                    avatarMenuOpen = panels.avatarMenuOpen,
                    topBarMoreMenuOpen = panels.topBarMoreMenuOpen,
                    stickySidebarOpen = sidebar.visible,
                    bookmarkOpen = targets.activeBookmark != null,
                    inChatDialogOrOverlayOpen = inChatDialogOrOverlayOpen,
                ),
            )
        }
    }.value

    val indexActive = remember(messageIndex) {
        derivedStateOf { messageIndex.isOpen || messageIndex.revealed > 0f }
    }.value

    // 组合期间读取派生值才能订阅变化，SideEffect 只发布本次组合的快照。
    SideEffect {
        edgeSwipeState.updateChat(
            chatIdleForEdgeSwipe = chatIdle,
            messageIndexActive = indexActive,
        )
    }
    DisposableEffect(edgeSwipeState) {
        onDispose { edgeSwipeState.resetChat() }
    }
}
