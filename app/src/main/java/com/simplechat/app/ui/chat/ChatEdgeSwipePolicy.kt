package com.simplechat.app.ui.chat

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Root-level eligibility inputs for Chat horizontal edge-swipe gestures
 * (left History Drawer and right Message Index / Branch Tree).
 */
data class RootEdgeSwipeContext(
    val onChatTab: Boolean = true,
    val mediaPanelOpen: Boolean = false,
    val voiceChatOpen: Boolean = false,
    val showSplash: Boolean = false,
    val showGuide: Boolean = false,
    val tourActive: Boolean = false,
    val searchMode: Boolean = false,
    val zineOpen: Boolean = false,
    val stickyNotesManageOpen: Boolean = false,
    val adventureOpen: Boolean = false,
    val settingsAssistantOpen: Boolean = false,
    val rootDialogOpen: Boolean = false,
)

/**
 * Chat-local eligibility inputs for horizontal edge-swipe gestures:
 * enforces that the user is neither inputting nor interacting with any expanded
 * panel, menu, sidebar, bookmark, sheet, or dialog.
 */
data class ChatEdgeSwipeContext(
    val imeVisible: Boolean = false,
    val inputFocused: Boolean = false,
    val hasDraftContent: Boolean = false,
    val voiceRecording: Boolean = false,
    val composerPanelOpen: Boolean = false,
    val assistantSheetOpen: Boolean = false,
    val avatarMenuOpen: Boolean = false,
    val topBarMoreMenuOpen: Boolean = false,
    val stickySidebarOpen: Boolean = false,
    val bookmarkOpen: Boolean = false,
    val inChatDialogOrOverlayOpen: Boolean = false,
    val draftLoaded: Boolean = true,
    val switching: Boolean = false,
)

/**
 * Pure-JVM policy controlling when horizontal edge-swipes on the Chat screen may open
 * the left History Drawer or right Message Index / Branch Tree, while preserving
 * swipe-to-close on already-open drawers.
 */
object ChatEdgeSwipePolicy {

    /**
     * Returns `true` only when the app is cleanly on the Chat tab with no root-level
     * overlay, splash, guide, tour, search page, zine/sticky-notes screen, settings
     * assistant, or modal dialog active.
     */
    fun canOpenEdgeSwipeFromRoot(root: RootEdgeSwipeContext): Boolean =
        root.onChatTab &&
            !root.mediaPanelOpen &&
            !root.voiceChatOpen &&
            !root.showSplash &&
            !root.showGuide &&
            !root.tourActive &&
            !root.searchMode &&
            !root.zineOpen &&
            !root.stickyNotesManageOpen &&
            !root.adventureOpen &&
            !root.settingsAssistantOpen &&
            !root.rootDialogOpen

    /**
     * Returns `true` only when Chat itself is idle: not inputting (IME closed,
     * composer unfocused, no draft/attachment/edit, not recording voice) and no
     * button-expanded panel, menu, sidebar, bookmark, sheet, or dialog is open.
     */
    fun isChatIdleForEdgeSwipe(chat: ChatEdgeSwipeContext): Boolean =
        chat.draftLoaded &&
            !chat.switching &&
            !chat.imeVisible &&
            !chat.inputFocused &&
            !chat.hasDraftContent &&
            !chat.voiceRecording &&
            !chat.composerPanelOpen &&
            !chat.assistantSheetOpen &&
            !chat.avatarMenuOpen &&
            !chat.topBarMoreMenuOpen &&
            !chat.stickySidebarOpen &&
            !chat.bookmarkOpen &&
            !chat.inChatDialogOrOverlayOpen

    /**
     * Master gate: returns `true` only when both root-level and chat-local
     * conditions are cleanly idle on the Chat screen.
     */
    fun canOpenEdgeSwipeFromChat(
        root: RootEdgeSwipeContext,
        chat: ChatEdgeSwipeContext,
    ): Boolean = canOpenEdgeSwipeFromRoot(root) && isChatIdleForEdgeSwipe(chat)

    /**
     * Left History Drawer swipe-to-open gate: enforces mutual exclusion with the
     * right Message Index / Branch Tree so swiping right closes the index instead
     * of pulling out the History Drawer.
     */
    fun canOpenHistoryDrawerBySwipe(
        root: RootEdgeSwipeContext,
        chat: ChatEdgeSwipeContext,
        messageIndexActive: Boolean,
    ): Boolean = canOpenEdgeSwipeFromChat(root, chat) && !messageIndexActive

    /**
     * Overload consuming the bridged [chatIdleForEdgeSwipe] flag reported by `ChatScreen`.
     */
    fun canOpenHistoryDrawerBySwipe(
        root: RootEdgeSwipeContext,
        chatIdleForEdgeSwipe: Boolean,
        messageIndexActive: Boolean,
    ): Boolean = canOpenEdgeSwipeFromRoot(root) && chatIdleForEdgeSwipe && !messageIndexActive

    /**
     * Final `gesturesEnabled` value for `ModalNavigationDrawer`:
     * - If the History Drawer is already shown (and not in full-screen search or blocked
     *   by a drawer/modal dialog), gestures stay enabled so it can be swiped closed.
     * - When closed, gestures are enabled only when [canOpenHistoryDrawerBySwipe] holds.
     */
    fun isHistoryDrawerGestureEnabled(
        root: RootEdgeSwipeContext,
        chatIdleForEdgeSwipe: Boolean,
        messageIndexActive: Boolean,
        drawerShown: Boolean,
        drawerDialogOpen: Boolean,
    ): Boolean = if (drawerShown) {
        !root.searchMode &&
            !drawerDialogOpen &&
            !root.showSplash &&
            !root.tourActive &&
            !root.settingsAssistantOpen &&
            !root.rootDialogOpen
    } else {
        !drawerDialogOpen && canOpenHistoryDrawerBySwipe(
            root = root,
            chatIdleForEdgeSwipe = chatIdleForEdgeSwipe,
            messageIndexActive = messageIndexActive,
        )
    }

    /**
     * Convenience overload taking full [ChatEdgeSwipeContext] directly.
     */
    fun isHistoryDrawerGestureEnabled(
        root: RootEdgeSwipeContext,
        chat: ChatEdgeSwipeContext,
        messageIndexActive: Boolean,
        drawerShown: Boolean,
        drawerDialogOpen: Boolean,
    ): Boolean = isHistoryDrawerGestureEnabled(
        root = root,
        chatIdleForEdgeSwipe = isChatIdleForEdgeSwipe(chat),
        messageIndexActive = messageIndexActive,
        drawerShown = drawerShown,
        drawerDialogOpen = drawerDialogOpen,
    )

    /**
     * Right Message Index & Branch Tree swipe-to-open gate:
     * requires idle Chat, closed left History Drawer (mutual exclusion), and at least 1 message.
     */
    fun canOpenMessageIndexBySwipe(
        rootAllowsEdgeSwipe: Boolean,
        chatIdleForEdgeSwipe: Boolean,
        historyDrawerClosed: Boolean,
        messageCount: Int,
    ): Boolean = rootAllowsEdgeSwipe && chatIdleForEdgeSwipe && historyDrawerClosed && messageCount > 0

    /**
     * Convenience overload taking full [RootEdgeSwipeContext] and [ChatEdgeSwipeContext].
     */
    fun canOpenMessageIndexBySwipe(
        root: RootEdgeSwipeContext,
        chat: ChatEdgeSwipeContext,
        historyDrawerClosed: Boolean,
        messageCount: Int,
    ): Boolean = canOpenMessageIndexBySwipe(
        rootAllowsEdgeSwipe = canOpenEdgeSwipeFromRoot(root),
        chatIdleForEdgeSwipe = isChatIdleForEdgeSwipe(chat),
        historyDrawerClosed = historyDrawerClosed,
        messageCount = messageCount,
    )

    /**
     * Gate used by `MessageIndexDragNode`:
     * - When already revealed (`revealedPx > 0f`), swiping right to close remains allowed.
     * - When closed (`revealedPx <= 0f`), opening requires [canOpen].
     */
    fun shouldAllowMessageIndexDrag(
        revealedPx: Float,
        canOpen: Boolean,
    ): Boolean = revealedPx > 0f || canOpen

    /**
     * On Android Compose, dismissing the soft keyboard via system Back or the IME collapse
     * button hides the IME without clearing `BasicTextField` focus. Leaving `inputFocused`
     * stuck `true` would keep [isChatIdleForEdgeSwipe] `false` and block both left/right
     * edge swipes even on an empty, idle Chat screen. Clear stale composer focus strictly
     * on an observed `IME open -> closed` transition while Chat is active and unsuppressed
     * (preserving hardware-keyboard focus when the soft IME never opened).
     */
    fun shouldClearComposerFocusOnImeTransition(
        wasImeOpen: Boolean,
        imeOpen: Boolean,
        imeSuppressed: Boolean,
        chatLayerActive: Boolean,
        composerFocused: Boolean,
    ): Boolean = wasImeOpen && !imeOpen && !imeSuppressed && chatLayerActive && composerFocused
}

/**
 * Bidirectional `@Stable` state bridge between `RootScreen` and `ChatScreen`.
 * Keeps both swipe gates synchronized without triggering top-level recomposition
 * on every keystroke, IME animation frame, or drag pixel.
 */
@Stable
class ChatEdgeSwipeState {
    /** Written by `RootScreen`: whether root-level state permits Chat edge-swipes. */
    var rootAllowsEdgeSwipe by mutableStateOf(true)
        private set

    /** Written by `RootScreen`: whether the left History Drawer is fully closed and idle. */
    var historyDrawerClosed by mutableStateOf(true)
        private set

    /** Written by `ChatScreen`: whether Chat-local state is idle. Defaults false (fail-closed). */
    var chatIdleForEdgeSwipe by mutableStateOf(false)
        private set

    /** Written by `ChatScreen`: whether the right Message Index / Branch Tree is open or revealed. */
    var messageIndexActive by mutableStateOf(false)
        private set

    fun updateRoot(rootAllowsEdgeSwipe: Boolean, historyDrawerClosed: Boolean) {
        if (this.rootAllowsEdgeSwipe != rootAllowsEdgeSwipe) {
            this.rootAllowsEdgeSwipe = rootAllowsEdgeSwipe
        }
        if (this.historyDrawerClosed != historyDrawerClosed) {
            this.historyDrawerClosed = historyDrawerClosed
        }
    }

    fun updateChat(chatIdleForEdgeSwipe: Boolean, messageIndexActive: Boolean) {
        if (this.chatIdleForEdgeSwipe != chatIdleForEdgeSwipe) {
            this.chatIdleForEdgeSwipe = chatIdleForEdgeSwipe
        }
        if (this.messageIndexActive != messageIndexActive) {
            this.messageIndexActive = messageIndexActive
        }
    }

    fun resetChat() {
        updateChat(chatIdleForEdgeSwipe = false, messageIndexActive = false)
    }
}
