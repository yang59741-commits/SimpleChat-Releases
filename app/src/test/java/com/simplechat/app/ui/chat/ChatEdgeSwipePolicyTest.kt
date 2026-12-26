package com.simplechat.app.ui.chat

import com.simplechat.app.ui.RootTab
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatEdgeSwipePolicyTest {

    private val idleRoot = RootEdgeSwipeContext()
    private val idleChat = ChatEdgeSwipeContext()

    // ── Baseline idle Chat state ───────────────────────────────

    @Test
    fun `idle chat allows both left history drawer and right message index edge swipes`() {
        assertTrue(ChatEdgeSwipePolicy.canOpenEdgeSwipeFromRoot(idleRoot))
        assertTrue(ChatEdgeSwipePolicy.isChatIdleForEdgeSwipe(idleChat))
        assertTrue(ChatEdgeSwipePolicy.canOpenEdgeSwipeFromChat(idleRoot, idleChat))
        assertTrue(
            ChatEdgeSwipePolicy.canOpenHistoryDrawerBySwipe(
                root = idleRoot,
                chat = idleChat,
                messageIndexActive = false,
            ),
        )
        assertTrue(
            ChatEdgeSwipePolicy.isHistoryDrawerGestureEnabled(
                root = idleRoot,
                chat = idleChat,
                messageIndexActive = false,
                drawerShown = false,
                drawerDialogOpen = false,
            ),
        )
        assertTrue(
            ChatEdgeSwipePolicy.canOpenMessageIndexBySwipe(
                root = idleRoot,
                chat = idleChat,
                historyDrawerClosed = true,
                messageCount = 1,
            ),
        )
    }

    // ── Non-chat tabs & root-level overlays ────────────────────

    @Test
    fun `every non-chat root tab blocks edge swipe`() {
        for (tab in RootTab.entries) {
            val root = idleRoot.copy(
                onChatTab = tab == RootTab.CHAT,
                mediaPanelOpen = tab == RootTab.IMAGE,
            )
            val allowed = ChatEdgeSwipePolicy.canOpenEdgeSwipeFromChat(root, idleChat)
            val drawerAllowed = ChatEdgeSwipePolicy.isHistoryDrawerGestureEnabled(
                root = root,
                chat = idleChat,
                messageIndexActive = false,
                drawerShown = false,
                drawerDialogOpen = false,
            )
            val indexAllowed = ChatEdgeSwipePolicy.canOpenMessageIndexBySwipe(
                root = root,
                chat = idleChat,
                historyDrawerClosed = true,
                messageCount = 3,
            )
            if (tab == RootTab.CHAT) {
                assertTrue("Expected CHAT tab to allow edge swipe", allowed)
                assertTrue("Expected CHAT tab to allow history drawer swipe", drawerAllowed)
                assertTrue("Expected CHAT tab to allow message index swipe", indexAllowed)
            } else {
                assertFalse("Expected $tab tab to block edge swipe", allowed)
                assertFalse("Expected $tab tab to block history drawer swipe", drawerAllowed)
                assertFalse("Expected $tab tab to block message index swipe", indexAllowed)
            }
        }
    }

    @Test
    fun `each root blocking condition individually disables both edge swipes`() {
        val blockedRoots = listOf(
            "onChatTab=false" to idleRoot.copy(onChatTab = false),
            "mediaPanelOpen" to idleRoot.copy(mediaPanelOpen = true),
            "voiceChatOpen" to idleRoot.copy(voiceChatOpen = true),
            "showSplash" to idleRoot.copy(showSplash = true),
            "showGuide" to idleRoot.copy(showGuide = true),
            "tourActive" to idleRoot.copy(tourActive = true),
            "searchMode" to idleRoot.copy(searchMode = true),
            "zineOpen" to idleRoot.copy(zineOpen = true),
            "stickyNotesManageOpen" to idleRoot.copy(stickyNotesManageOpen = true),
            "settingsAssistantOpen" to idleRoot.copy(settingsAssistantOpen = true),
            "rootDialogOpen" to idleRoot.copy(rootDialogOpen = true),
        )

        for ((label, root) in blockedRoots) {
            assertFalse("canOpenEdgeSwipeFromRoot should be false for $label", ChatEdgeSwipePolicy.canOpenEdgeSwipeFromRoot(root))
            assertFalse("canOpenEdgeSwipeFromChat should be false for $label", ChatEdgeSwipePolicy.canOpenEdgeSwipeFromChat(root, idleChat))
            assertFalse(
                "canOpenHistoryDrawerBySwipe should be false for $label",
                ChatEdgeSwipePolicy.canOpenHistoryDrawerBySwipe(root, idleChat, messageIndexActive = false),
            )
            assertFalse(
                "isHistoryDrawerGestureEnabled(closed) should be false for $label",
                ChatEdgeSwipePolicy.isHistoryDrawerGestureEnabled(
                    root = root,
                    chat = idleChat,
                    messageIndexActive = false,
                    drawerShown = false,
                    drawerDialogOpen = false,
                ),
            )
            assertFalse(
                "canOpenMessageIndexBySwipe should be false for $label",
                ChatEdgeSwipePolicy.canOpenMessageIndexBySwipe(
                    root = root,
                    chat = idleChat,
                    historyDrawerClosed = true,
                    messageCount = 5,
                ),
            )
        }
    }

    // ── Chat inputting conditions (未输入) ─────────────────────

    @Test
    fun `each chat inputting condition individually disables both edge swipes`() {
        val inputtingStates = listOf(
            "draftLoading" to idleChat.copy(draftLoaded = false),
            "switching" to idleChat.copy(switching = true),
            "imeVisible" to idleChat.copy(imeVisible = true),
            "inputFocused" to idleChat.copy(inputFocused = true),
            "hasDraftContent" to idleChat.copy(hasDraftContent = true),
            "voiceRecording" to idleChat.copy(voiceRecording = true),
        )

        for ((label, chat) in inputtingStates) {
            assertFalse("isChatIdleForEdgeSwipe should be false for $label", ChatEdgeSwipePolicy.isChatIdleForEdgeSwipe(chat))
            assertFalse("canOpenEdgeSwipeFromChat should be false for $label", ChatEdgeSwipePolicy.canOpenEdgeSwipeFromChat(idleRoot, chat))
            assertFalse(
                "isHistoryDrawerGestureEnabled(closed) should be false for $label",
                ChatEdgeSwipePolicy.isHistoryDrawerGestureEnabled(
                    root = idleRoot,
                    chat = chat,
                    messageIndexActive = false,
                    drawerShown = false,
                    drawerDialogOpen = false,
                ),
            )
            assertFalse(
                "canOpenMessageIndexBySwipe should be false for $label",
                ChatEdgeSwipePolicy.canOpenMessageIndexBySwipe(
                    root = idleRoot,
                    chat = chat,
                    historyDrawerClosed = true,
                    messageCount = 5,
                ),
            )
        }
    }

    // ── Chat expanded UI / panel / menu / dialog conditions ────

    @Test
    fun `every non-NONE input panel blocks both edge swipes`() {
        for (panel in InputPanelState.entries) {
            val chat = idleChat.copy(composerPanelOpen = panel != InputPanelState.NONE)
            val allowed = ChatEdgeSwipePolicy.canOpenEdgeSwipeFromChat(idleRoot, chat)
            if (panel == InputPanelState.NONE) {
                assertTrue("InputPanelState.NONE should allow edge swipe", allowed)
            } else {
                assertFalse("InputPanelState.$panel should block edge swipe", allowed)
            }
        }
    }

    @Test
    fun `each chat expanded UI, menu, sidebar, bookmark, or dialog blocks both edge swipes`() {
        val expandedUiStates = listOf(
            "composerPanelOpen" to idleChat.copy(composerPanelOpen = true),
            "assistantSheetOpen" to idleChat.copy(assistantSheetOpen = true),
            "avatarMenuOpen" to idleChat.copy(avatarMenuOpen = true),
            "topBarMoreMenuOpen" to idleChat.copy(topBarMoreMenuOpen = true),
            "stickySidebarOpen" to idleChat.copy(stickySidebarOpen = true),
            "bookmarkOpen" to idleChat.copy(bookmarkOpen = true),
            "inChatDialogOrOverlayOpen" to idleChat.copy(inChatDialogOrOverlayOpen = true),
        )

        for ((label, chat) in expandedUiStates) {
            assertFalse("isChatIdleForEdgeSwipe should be false for $label", ChatEdgeSwipePolicy.isChatIdleForEdgeSwipe(chat))
            assertFalse("canOpenEdgeSwipeFromChat should be false for $label", ChatEdgeSwipePolicy.canOpenEdgeSwipeFromChat(idleRoot, chat))
            assertFalse(
                "isHistoryDrawerGestureEnabled(closed) should be false for $label",
                ChatEdgeSwipePolicy.isHistoryDrawerGestureEnabled(
                    root = idleRoot,
                    chat = chat,
                    messageIndexActive = false,
                    drawerShown = false,
                    drawerDialogOpen = false,
                ),
            )
            assertFalse(
                "canOpenMessageIndexBySwipe should be false for $label",
                ChatEdgeSwipePolicy.canOpenMessageIndexBySwipe(
                    root = idleRoot,
                    chat = chat,
                    historyDrawerClosed = true,
                    messageCount = 5,
                ),
            )
        }
    }

    // ── Mutual exclusion & empty conversation guard ────────────

    @Test
    fun `active message index blocks opening left history drawer`() {
        assertFalse(
            ChatEdgeSwipePolicy.canOpenHistoryDrawerBySwipe(
                root = idleRoot,
                chat = idleChat,
                messageIndexActive = true,
            ),
        )
        assertFalse(
            ChatEdgeSwipePolicy.isHistoryDrawerGestureEnabled(
                root = idleRoot,
                chat = idleChat,
                messageIndexActive = true,
                drawerShown = false,
                drawerDialogOpen = false,
            ),
        )
    }

    @Test
    fun `open or animating history drawer blocks opening right message index`() {
        assertFalse(
            ChatEdgeSwipePolicy.canOpenMessageIndexBySwipe(
                root = idleRoot,
                chat = idleChat,
                historyDrawerClosed = false,
                messageCount = 5,
            ),
        )
    }

    @Test
    fun `empty conversation with zero messages blocks opening message index by swipe`() {
        assertFalse(
            ChatEdgeSwipePolicy.canOpenMessageIndexBySwipe(
                root = idleRoot,
                chat = idleChat,
                historyDrawerClosed = true,
                messageCount = 0,
            ),
        )
        assertFalse(
            ChatEdgeSwipePolicy.canOpenMessageIndexBySwipe(
                root = idleRoot,
                chat = idleChat,
                historyDrawerClosed = true,
                messageCount = -1,
            ),
        )
    }

    // ── Swipe-to-close preserved when drawer / index already open ─

    @Test
    fun `already open history drawer remains swipeable to close even when chat is not idle`() {
        val busyChat = idleChat.copy(hasDraftContent = true, composerPanelOpen = true)
        assertTrue(
            ChatEdgeSwipePolicy.isHistoryDrawerGestureEnabled(
                root = idleRoot,
                chat = busyChat,
                messageIndexActive = false,
                drawerShown = true,
                drawerDialogOpen = false,
            ),
        )
    }

    @Test
    fun `already open history drawer disables swipe-to-close during search or modal dialogs`() {
        assertFalse(
            ChatEdgeSwipePolicy.isHistoryDrawerGestureEnabled(
                root = idleRoot.copy(searchMode = true),
                chat = idleChat,
                messageIndexActive = false,
                drawerShown = true,
                drawerDialogOpen = false,
            ),
        )
        assertFalse(
            ChatEdgeSwipePolicy.isHistoryDrawerGestureEnabled(
                root = idleRoot,
                chat = idleChat,
                messageIndexActive = false,
                drawerShown = true,
                drawerDialogOpen = true,
            ),
        )
        assertFalse(
            ChatEdgeSwipePolicy.isHistoryDrawerGestureEnabled(
                root = idleRoot.copy(rootDialogOpen = true),
                chat = idleChat,
                messageIndexActive = false,
                drawerShown = true,
                drawerDialogOpen = false,
            ),
        )
        assertFalse(
            ChatEdgeSwipePolicy.isHistoryDrawerGestureEnabled(
                root = idleRoot.copy(settingsAssistantOpen = true),
                chat = idleChat,
                messageIndexActive = false,
                drawerShown = true,
                drawerDialogOpen = false,
            ),
        )
        assertFalse(
            ChatEdgeSwipePolicy.isHistoryDrawerGestureEnabled(
                root = idleRoot.copy(showSplash = true),
                chat = idleChat,
                messageIndexActive = false,
                drawerShown = true,
                drawerDialogOpen = false,
            ),
        )
        assertFalse(
            ChatEdgeSwipePolicy.isHistoryDrawerGestureEnabled(
                root = idleRoot.copy(tourActive = true),
                chat = idleChat,
                messageIndexActive = false,
                drawerShown = true,
                drawerDialogOpen = false,
            ),
        )
    }

    @Test
    fun `already revealed message index remains draggable to close even when canOpen is false`() {
        assertFalse(ChatEdgeSwipePolicy.shouldAllowMessageIndexDrag(revealedPx = 0f, canOpen = false))
        assertTrue(ChatEdgeSwipePolicy.shouldAllowMessageIndexDrag(revealedPx = 0f, canOpen = true))
        assertTrue(ChatEdgeSwipePolicy.shouldAllowMessageIndexDrag(revealedPx = 1f, canOpen = false))
        assertTrue(ChatEdgeSwipePolicy.shouldAllowMessageIndexDrag(revealedPx = 280f, canOpen = false))
    }

    @Test
    fun externalCollapseRevokesAnActiveSwipeBeforeTheNextAnimationFrame() = runBlocking {
        val index = MessageIndexDragState(this).apply { panelWidthPx = 400f }
        try {
            assertTrue(index.beginDrag(canOpen = true))
            index.onDragDelta(-200f)
            assertTrue(index.openingOrOpen)
            index.collapse()
            assertFalse(index.openingOrOpen)
            assertFalse(index.beginDrag(canOpen = false))
            index.onDragDelta(-150f)
            index.onDragStopped(-2000f)
            assertEquals(200f, index.revealed, 0f)
            assertFalse(index.isOpen)

            // 显式点击仍可打开，已打开时即使有草稿也能右滑关闭。
            index.open()
            assertTrue(index.isOpen)
            assertTrue(index.beginDrag(canOpen = false))
            index.onDragDelta(200f)
            index.onDragStopped(2000f)
            assertFalse(index.isOpen)
            assertEquals(0f, index.revealed, 0f)
        } finally {
            coroutineContext.cancelChildren()
        }
    }

    // ── Shared bridge state defaults & transitions ─────────────

    @Test
    fun `edge swipe state defaults fail-closed for chat and syncs cleanly`() {
        val state = ChatEdgeSwipeState()
        assertFalse(state.chatIdleForEdgeSwipe)
        assertFalse(state.messageIndexActive)
        assertTrue(state.rootAllowsEdgeSwipe)
        assertTrue(state.historyDrawerClosed)

        // Before ChatScreen syncs idle=true, left drawer swipe-to-open stays disabled.
        assertFalse(
            ChatEdgeSwipePolicy.canOpenHistoryDrawerBySwipe(
                root = idleRoot,
                chatIdleForEdgeSwipe = state.chatIdleForEdgeSwipe,
                messageIndexActive = state.messageIndexActive,
            ),
        )

        state.updateChat(chatIdleForEdgeSwipe = true, messageIndexActive = false)
        assertTrue(
            ChatEdgeSwipePolicy.canOpenHistoryDrawerBySwipe(
                root = idleRoot,
                chatIdleForEdgeSwipe = state.chatIdleForEdgeSwipe,
                messageIndexActive = state.messageIndexActive,
            ),
        )
        assertTrue(
            ChatEdgeSwipePolicy.canOpenMessageIndexBySwipe(
                rootAllowsEdgeSwipe = state.rootAllowsEdgeSwipe,
                chatIdleForEdgeSwipe = state.chatIdleForEdgeSwipe,
                historyDrawerClosed = state.historyDrawerClosed,
                messageCount = 2,
            ),
        )

        // Opening message index blocks left drawer; opening left drawer blocks message index.
        state.updateChat(chatIdleForEdgeSwipe = true, messageIndexActive = true)
        assertFalse(
            ChatEdgeSwipePolicy.canOpenHistoryDrawerBySwipe(
                root = idleRoot,
                chatIdleForEdgeSwipe = state.chatIdleForEdgeSwipe,
                messageIndexActive = state.messageIndexActive,
            ),
        )

        state.updateRoot(rootAllowsEdgeSwipe = true, historyDrawerClosed = false)
        assertFalse(
            ChatEdgeSwipePolicy.canOpenMessageIndexBySwipe(
                rootAllowsEdgeSwipe = state.rootAllowsEdgeSwipe,
                chatIdleForEdgeSwipe = state.chatIdleForEdgeSwipe,
                historyDrawerClosed = state.historyDrawerClosed,
                messageCount = 2,
            ),
        )

        state.resetChat()
        assertFalse(state.chatIdleForEdgeSwipe)
        assertFalse(state.messageIndexActive)
    }

    @Test
    fun `clears stale composer focus only on observed IME close in active unsuppressed chat`() {
        // System Back / IME collapse button hides soft keyboard while BasicTextField keeps focus.
        assertTrue(
            ChatEdgeSwipePolicy.shouldClearComposerFocusOnImeTransition(
                wasImeOpen = true,
                imeOpen = false,
                imeSuppressed = false,
                chatLayerActive = true,
                composerFocused = true,
            ),
        )
        // Hardware keyboard (soft IME never opened): do not disturb focus.
        assertFalse(
            ChatEdgeSwipePolicy.shouldClearComposerFocusOnImeTransition(
                wasImeOpen = false,
                imeOpen = false,
                imeSuppressed = false,
                chatLayerActive = true,
                composerFocused = true,
            ),
        )
        // IME still open, suppressed by overlay, chat inactive, or already unfocused: no-op.
        assertFalse(
            ChatEdgeSwipePolicy.shouldClearComposerFocusOnImeTransition(
                wasImeOpen = true,
                imeOpen = true,
                imeSuppressed = false,
                chatLayerActive = true,
                composerFocused = true,
            ),
        )
        assertFalse(
            ChatEdgeSwipePolicy.shouldClearComposerFocusOnImeTransition(
                wasImeOpen = true,
                imeOpen = false,
                imeSuppressed = true,
                chatLayerActive = true,
                composerFocused = true,
            ),
        )
        assertFalse(
            ChatEdgeSwipePolicy.shouldClearComposerFocusOnImeTransition(
                wasImeOpen = true,
                imeOpen = false,
                imeSuppressed = false,
                chatLayerActive = false,
                composerFocused = true,
            ),
        )
        assertFalse(
            ChatEdgeSwipePolicy.shouldClearComposerFocusOnImeTransition(
                wasImeOpen = true,
                imeOpen = false,
                imeSuppressed = false,
                chatLayerActive = true,
                composerFocused = false,
            ),
        )
    }
}
