package com.simplechat.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.R
import com.simplechat.app.medication.MedicationScreen
import com.simplechat.app.memory.MemoryScreen
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.ui.chat.ChatEdgeSwipeState
import com.simplechat.app.ui.chat.ChatScreen
import com.simplechat.app.ui.guide.FirstMeetGuide
import com.simplechat.app.ui.settings.SettingsScreen
import kotlinx.coroutines.launch

@Composable
internal fun RootNavigationState.RootTabContent(
    page: RootTab,
    edgeSwipeState: ChatEdgeSwipeState,
    settingsIssueCount: Int,
    hasConnectivityRollback: Boolean,
) {
    val resources = LocalResources.current
    when (page) {
        RootTab.CHAT, RootTab.IMAGE -> {
            val mediaOpen = tab == RootTab.IMAGE
            // 仅在生图面板打开时观察会话标题列表，避免日常聊天期间每轮 updatedAt 变更触发 ChatScreen 重组。
            val chatConversations = if (mediaOpen) {
                historyViewModel.conversations.collectAsStateWithLifecycle().value
            } else {
                emptyList()
            }
            ChatScreen(
                vm = chatViewModel,
                conversations = chatConversations,
                onOpenDrawer = { scope.launch { drawerState.open() } },
                onNewConversation = {
                    chatViewModel.newConversation()
                },
                onOpenMemory = { visitTab(RootTab.MEMORY) },
                onRememberText = { text ->
                    pendingMemoryText = text
                    switchTab(RootTab.MEMORY)
                },
                focusReading = focusReading,
                onOpenJournal = { day, weekly -> zineRoute = ZineRoute.Journal(day.toString(), weekly) },
                onOpenMedicationReward = { day ->
                    requestedRewardPage = false
                    pendingRewardDay = day.toString()
                    switchTab(RootTab.MEDICATION)
                },
                onManageModels = {
                    pendingSettingsPage = "API_MODELS"
                    switchTab(RootTab.MORE)
                },
                onOpenSpeechSettings = { navigateToSettingRoute(AppSettingRoute.SERVICES, null) },
                onOpenGatewayKeys = { navigateToSettingRoute(AppSettingRoute.API_KEYS, null) },
                onOpenNetworkRouting = { navigateToSettingRoute(AppSettingRoute.NETWORK, null) },
                onOpenSettingsAssistant = { initialPrompt ->
                    openSettingsAssistant(initialPrompt = initialPrompt)
                },
                onTroubleshootError = { errorText ->
                    openSettingsAssistant(troubleshootError = errorText)
                },
                hasConnectivityRollback = hasConnectivityRollback,
                onRollbackConnectivity = {
                    assistantController.undoLastConnectivityChange()
                    chatViewModel.showTransientNotice(
                        resources.getString(R.string.settings_assistant_rollback_done),
                    )
                },
                requestedPanelRoute = pendingChatPanelRoute,
                onRequestedPanelRouteConsumed = { pendingChatPanelRoute = null },
                settingsAssistantOpen = settingsAssistantOpen,
                onOpenStickyNotes = this@RootTabContent::openStickyNotesManage,
                onOpenAdventureBookshelf = this@RootTabContent::openAdventureBookshelf,
                adventureOpen = adventureRoute != null,
                mediaPanelOpen = mediaOpen,
                locateStudioWatermark = locateStudioWatermark,
                onStudioWatermarkLocated = { locateStudioWatermark = false },
                onMediaPanelOpenChange = { open ->
                    if (open) visitTab(RootTab.IMAGE) else switchTab(RootTab.CHAT)
                },
                voiceChatOpen = voiceChatOpen,
                onVoiceChatOpenChange = { voiceChatOpen = it },
                scrollToLatestRequested = scrollChatToLatest,
                onScrolledToLatest = { scrollChatToLatest = false },
                openVoiceCallRequested = openVoiceCallRequested,
                onVoiceCallRequestHandled = { openVoiceCallRequested = false },
                incomingShare = pendingChatShare,
                onIncomingShareConsumed = { pendingChatShare = null },
                onOpenZineIssue = { openIssue(it) },
                memoryCheckIn = activeMemoryCheckIn,
                onMemoryCheckInDismissed = { activeMemoryCheckIn = null },
                edgeSwipeState = edgeSwipeState,
            )
            if (showGuide && tab == RootTab.CHAT && activeMemoryCheckIn == null && pendingChatShare == null) {
                FirstMeetGuide(
                    replay = replayGuide,
                    onDismiss = this@RootTabContent::finishGuide,
                    onOpenShelf = this@RootTabContent::showShelf,
                    onSetup = { zineRoute = ZineRoute.Setup },
                    onMore = { navigateToSettingRoute(AppSettingRoute.SETTINGS_ROOT, null) },
                )
            }
        }

        RootTab.MORE -> SettingsScreen(
            onReplayGuide = {
                switchTab(RootTab.CHAT)
                replayGuide = true
                showGuide = true
            },
            onQuickSetup = { zineRoute = ZineRoute.Setup },
            focusReading = focusReading,
            onFocusReading = {
                focusReading = it
                journalPrefs.edit().putBoolean("focus", it).apply()
            },
            onBack = { switchTab(RootTab.CHAT) },
            pendingHighlightKey = pendingHighlightKey,
            onHighlightConsumed = { pendingHighlightKey = null },
            requestedPageName = pendingSettingsPage,
            onRequestedPageConsumed = { pendingSettingsPage = null },
            onOpenSettingsAssistant = { initialPrompt ->
                openSettingsAssistant(initialPrompt = initialPrompt)
            },
            onNavigateSettingRoute = this@RootTabContent::navigateToSettingRoute,
            settingsIssueCount = settingsIssueCount,
            assistantContext = currentAssistantContext,
        )

        RootTab.MEMORY -> MemoryScreen(
            draftText = pendingMemoryText,
            onDraftConsumed = { pendingMemoryText = null },
            openShelf = openShelf,
            onShelfShown = { openShelf = false },
            onOpenSample = { zineRoute = ZineRoute.Sample() },
            onPreviewDraft = { zineRoute = ZineRoute.Journal(java.time.LocalDate.now().toString(), true) },
            onOpenSource = { conversationId, messageId ->
                switchTab(RootTab.CHAT, willOpenExplicitConversation = true)
                openChatSource(conversationId, messageId)
            },
            onOpenZineIssue = { openIssue(it) },
            onOpenIssueAt = this@RootTabContent::openIssue,
            onOpenZineGenerate = openZineBinding,
            onOpenZineSettings = { zineRoute = ZineRoute.Settings },
            focusMemoryId = focusMemoryId,
            scrollToTopRequested = scrollMemoryToTop,
            onScrolledToTop = { scrollMemoryToTop = false },
            focusMemoryToken = focusMemoryToken,
            onFocusMemoryConsumed = { focusMemoryId = null },
        )

        RootTab.MEDICATION -> MedicationScreen(
            autoCapture = medicationAutoCapture,
            onAutoCaptureStarted = { medicationAutoCapture = false },
            pendingRevealDay = pendingRewardDay?.let(java.time.LocalDate::parse),
            onRevealDayHandled = { pendingRewardDay = null },
            rewardPageRequest = requestedRewardPage,
            onRewardPageConsumed = { requestedRewardPage = null },
        )
    }
}
