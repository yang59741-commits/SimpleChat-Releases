package com.simplechat.app.ui

import android.content.SharedPreferences
import androidx.compose.material3.DrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import com.simplechat.app.AppContainer
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.memory.MemoryCheckInLaunch
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingsAssistantContext
import com.simplechat.app.settings.catalog.SettingsCatalogRegistry
import com.simplechat.app.system.PreparedExternalShare
import com.simplechat.app.ui.chat.ChatViewModel
import com.simplechat.app.ui.chat.resolveStudioConversationIsImageChat
import com.simplechat.app.ui.chat.shouldResetImageChatOnStudioExit
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.TourEditionSeen
import com.simplechat.app.ui.history.HistoryViewModel
import com.simplechat.app.ui.history.hasStudioHistoryTarget
import com.simplechat.app.ui.settings.opensRewardSettings
import com.simplechat.app.zine.journalPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal sealed interface ZineRoute : java.io.Serializable {
    data class Reader(val issueId: String, val initialPage: Int = 0) : ZineRoute
    data class Poster(val issueId: String) : ZineRoute
    data class Journal(val date: String, val weekly: Boolean) : ZineRoute
    data class Sample(val fromSettings: Boolean = false) : ZineRoute
    data object Setup : ZineRoute
    data class Generate(val lastWeek: Boolean = false) : ZineRoute
    data object Settings : ZineRoute
}

internal sealed interface AdventureRoute : java.io.Serializable {
    data object Bookshelf : AdventureRoute
    data class Play(val conversationId: String, val messageId: String? = null) : AdventureRoute
}

@Composable
internal fun rememberRootNavigationState(
    container: AppContainer,
    chatViewModel: ChatViewModel,
    historyViewModel: HistoryViewModel,
    drawerState: DrawerState,
): RootNavigationState {
    val rootContext = LocalContext.current
    val journalPrefs = remember(rootContext) { rootContext.journalPrefs() }
    val scope = rememberCoroutineScope()
    val currentDrawer = rememberUpdatedState(drawerState)
    val assistantContext = rememberUpdatedState(
        SettingsAssistantContext(
            activeConversationId = chatViewModel.currentConversationId,
            activeConversationTitle = chatViewModel.currentConversationTitle,
        ),
    )
    /*
     * `rememberSaveable` 而不是 `remember`：换语言是 `recreate()` 整页重建，
     * 普通 `remember` 会把导航状态丢掉 —— 表现就是"切个语言，人被送回对话页"。
     * 存档过一次实例状态，重建后就还停在原来那一页（设置）。
     */
    val selectedTab = rememberSaveable { mutableStateOf(RootTab.CHAT) }
    val tourTabState = rememberSaveable { mutableStateOf<RootTab?>(null) }
    val pendingSettingsPageState = rememberSaveable { mutableStateOf<String?>(null) }
    val requestedRewardPageState = rememberSaveable { mutableStateOf<Boolean?>(null) }
    val locateStudioWatermarkState = rememberSaveable { mutableStateOf(false) }
    val pendingHighlightKeyState = rememberSaveable { mutableStateOf<String?>(null) }
    val voiceChatOpenState = rememberSaveable { mutableStateOf(false) }
    val zineRouteState = rememberSaveable { mutableStateOf<ZineRoute?>(null) }
    val stickyNotesManageOpenState = rememberSaveable { mutableStateOf(false) }
    val stickyNoteFocusIdState = rememberSaveable { mutableStateOf<String?>(null) }
    val stickyNoteOpenNewState = rememberSaveable { mutableStateOf(false) }
    val adventureRouteState = rememberSaveable { mutableStateOf<AdventureRoute?>(null) }
    val preAdventureConversationIdState = rememberSaveable { mutableStateOf<String?>(null) }
    val showGuideState = rememberSaveable { mutableStateOf(!journalPrefs.getBoolean("met", false)) }
    val replayGuideState = rememberSaveable { mutableStateOf<TourChapter?>(null) }
    val tourCenterOpenState = rememberSaveable { mutableStateOf(false) }
    val openShelfState = rememberSaveable { mutableStateOf(false) }
    val settingsAssistantOpenState = rememberSaveable { mutableStateOf(false) }
    val pendingRewardDayState = rememberSaveable { mutableStateOf<String?>(null) }
    val focusMemoryIdState = rememberSaveable { mutableStateOf<String?>(null) }
    val focusMemoryTokenState = rememberSaveable { mutableIntStateOf(0) }
    val preview = rememberSaveable(selectedTab.value) { mutableStateOf<String?>(null) }
    val currentPreview = rememberUpdatedState(preview)
    return remember(container, chatViewModel, historyViewModel, journalPrefs, scope) {
        RootNavigationState(
            container = container,
            chatViewModel = chatViewModel,
            historyViewModel = historyViewModel,
            journalPrefs = journalPrefs,
            scope = scope,
            currentDrawer = currentDrawer,
            assistantContext = assistantContext,
            currentPreview = currentPreview,
            selectedTab = selectedTab,
            tourTabState = tourTabState,
            pendingSettingsPageState = pendingSettingsPageState,
            requestedRewardPageState = requestedRewardPageState,
            locateStudioWatermarkState = locateStudioWatermarkState,
            pendingHighlightKeyState = pendingHighlightKeyState,
            voiceChatOpenState = voiceChatOpenState,
            zineRouteState = zineRouteState,
            stickyNotesManageOpenState = stickyNotesManageOpenState,
            stickyNoteFocusIdState = stickyNoteFocusIdState,
            stickyNoteOpenNewState = stickyNoteOpenNewState,
            adventureRouteState = adventureRouteState,
            preAdventureConversationIdState = preAdventureConversationIdState,
            showGuideState = showGuideState,
            replayGuideState = replayGuideState,
            tourCenterOpenState = tourCenterOpenState,
            openShelfState = openShelfState,
            settingsAssistantOpenState = settingsAssistantOpenState,
            pendingRewardDayState = pendingRewardDayState,
            focusMemoryIdState = focusMemoryIdState,
            focusMemoryTokenState = focusMemoryTokenState,
        )
    }
}

internal class RootNavigationState(
    val container: AppContainer,
    val chatViewModel: ChatViewModel,
    val historyViewModel: HistoryViewModel,
    val journalPrefs: SharedPreferences,
    val scope: CoroutineScope,
    currentDrawer: State<DrawerState>,
    assistantContext: State<SettingsAssistantContext>,
    private val currentPreview: State<MutableState<String?>>,
    private val selectedTab: MutableState<RootTab>,
    tourTabState: MutableState<RootTab?>,
    pendingSettingsPageState: MutableState<String?>,
    requestedRewardPageState: MutableState<Boolean?>,
    locateStudioWatermarkState: MutableState<Boolean>,
    pendingHighlightKeyState: MutableState<String?>,
    voiceChatOpenState: MutableState<Boolean>,
    zineRouteState: MutableState<ZineRoute?>,
    stickyNotesManageOpenState: MutableState<Boolean>,
    stickyNoteFocusIdState: MutableState<String?>,
    stickyNoteOpenNewState: MutableState<Boolean>,
    adventureRouteState: MutableState<AdventureRoute?>,
    preAdventureConversationIdState: MutableState<String?>,
    showGuideState: MutableState<Boolean>,
    replayGuideState: MutableState<TourChapter?>,
    tourCenterOpenState: MutableState<Boolean>,
    openShelfState: MutableState<Boolean>,
    settingsAssistantOpenState: MutableState<Boolean>,
    pendingRewardDayState: MutableState<String?>,
    focusMemoryIdState: MutableState<String?>,
    focusMemoryTokenState: MutableState<Int>,
) {
    val drawerState by currentDrawer
    val currentAssistantContext by assistantContext
    val assistantController = container.settingsAssistantController

    // The preview slot is replaced on a tab change, even for long-lived navigation callbacks.
    var previewIssueId: String?
        get() = currentPreview.value.value
        set(value) { currentPreview.value.value = value }

    val tab by selectedTab
    // A notification, history item or shared draft must reach its destination without a tour.
    var tourTab by tourTabState
    var pendingSettingsPage by pendingSettingsPageState
    var requestedRewardPage by requestedRewardPageState
    var locateStudioWatermark by locateStudioWatermarkState
    var pendingHighlightKey by pendingHighlightKeyState
    /** 语音聊天盖满全屏：这时收起标签栏。 */
    var voiceChatOpen by voiceChatOpenState
    /** 每周手账周刊沉浸全屏页（阅读器 / 导出长图 / 装订进度 / 设置）。 */
    var zineRoute by zineRouteState
    /** 便签板全屏管理页（从顶栏 `… → 便签板` 或侧边便签板进入）。 */
    var stickyNotesManageOpen by stickyNotesManageOpenState
    var stickyNoteFocusId by stickyNoteFocusIdState
    var stickyNoteOpenNew by stickyNoteOpenNewState
    /** 独立奇遇全屏页（书架 / QQ 风格奇遇对话页），完全与日常 Chat 界面分离。 */
    var adventureRoute by adventureRouteState
    var preAdventureConversationId by preAdventureConversationIdState
    var showGuide by showGuideState
    var replayGuide by replayGuideState
    var tourCenterOpen by tourCenterOpenState
    var openShelf by openShelfState
    var settingsAssistantOpen by settingsAssistantOpenState
    var pendingRewardDay by pendingRewardDayState
    var focusMemoryId by focusMemoryIdState
    var focusMemoryToken by focusMemoryTokenState

    var openVoiceCallRequested by mutableStateOf(false)
    var searchMode by mutableStateOf(false)
    var scrollChatToLatest by mutableStateOf(false)
    var scrollMemoryToTop by mutableStateOf(false)
    var previewOrigin by mutableStateOf<Rect?>(null)
    var focusReading by mutableStateOf(journalPrefs.getBoolean("focus", false))
    var pendingMemoryText by mutableStateOf<String?>(null)
    var pendingChatPanelRoute by mutableStateOf<AppSettingRoute?>(null)
    var renameTarget by mutableStateOf<ConversationEntity?>(null)
    var deleteTarget by mutableStateOf<ConversationEntity?>(null)
    var confirmBatchDelete by mutableStateOf(false)
    /** 通知上点了「拍照打卡」：打卡页一出来就拉起相机，拉起后清掉。 */
    var medicationAutoCapture by mutableStateOf(false)

    /** 待交由对话页处理的外部共享 / 划词载荷。 */
    var pendingChatShare by mutableStateOf<PreparedExternalShare?>(null)
    /** 待交由对话页处理的主动记忆轻触达卡片。 */
    var activeMemoryCheckIn by mutableStateOf<MemoryCheckInLaunch?>(null)
    private var historyOpenSerial by mutableIntStateOf(0)

    fun switchTab(target: RootTab, willOpenExplicitConversation: Boolean = false) {
        val leavingStudio = tab == RootTab.IMAGE && target != RootTab.IMAGE
        if (leavingStudio) chatViewModel.cancelPendingStudioOpen()
        val resetChat = shouldResetImageChatOnStudioExit(
            leavingImageStudio = leavingStudio,
            isImageChat = leavingStudio && resolveStudioConversationIsImageChat(
                trackedImageChat = chatViewModel.currentConversationIsImageChat,
                currentConversationId = chatViewModel.currentConversationId,
                conversations = historyViewModel.conversations.value,
            ),
            hasPendingNavigation = chatViewModel.hasPendingConversationNavigation,
            willOpenExplicitConversation = willOpenExplicitConversation,
            startingStudioConversation = chatViewModel.startingStudioConversation,
        )
        if (resetChat) chatViewModel.newConversation()
        selectedTab.value = target
    }
    fun visitTab(target: RootTab) {
        tourTab = target
        switchTab(target)
    }

    fun openIssue(id: String, origin: Rect? = null) {
        val issue = container.zineStore.flow.value.issues.firstOrNull { it.id == id }
        if (issue?.isFinalized() == true) {
            previewOrigin = origin
            previewIssueId = id
        } else {
            zineRoute = ZineRoute.Reader(id)
        }
    }

    fun openChatSource(id: String, messageId: String?) {
        val previous = if (chatViewModel.adventure.isAdventure) preAdventureConversationId else chatViewModel.currentConversationId
        chatViewModel.openConversation(id, messageId, onOpened = {
            // 等目标会话真正落位，避免过场里闪出日常聊天，也不重复发起切换。
            if (tab == RootTab.CHAT && chatViewModel.currentConversationId == id && chatViewModel.adventure.isAdventure) {
                preAdventureConversationId = previous
                adventureRoute = AdventureRoute.Play(id, messageId)
            }
        })
    }
    fun openAdventureBookshelf() {
        val currentId = chatViewModel.currentConversationId
        if (chatViewModel.adventure.isAdventure && !currentId.isNullOrBlank()) {
            adventureRoute = AdventureRoute.Play(currentId)
        } else {
            preAdventureConversationId = currentId
            adventureRoute = AdventureRoute.Bookshelf
        }
    }
    fun exitAdventureToChat() {
        adventureRoute = null
        if (chatViewModel.adventure.isAdventure) {
            val previousId = preAdventureConversationId
            val previousStillValid = !previousId.isNullOrBlank() &&
                previousId != chatViewModel.currentConversationId &&
                historyViewModel.conversations.value.any { conv ->
                    conv.id == previousId &&
                        conv.adventureState !in setOf("active", "ended", "returned") &&
                        !conv.fictionalChat
                }
            if (previousStillValid) {
                chatViewModel.openConversation(previousId)
            } else {
                chatViewModel.newConversation()
            }
        }
    }
    fun openStickyNotesManage(focusNoteId: String? = null, openNew: Boolean = false) {
        stickyNoteFocusId = focusNoteId
        stickyNoteOpenNew = openNew
        stickyNotesManageOpen = true
    }
    fun closeStickyNotesManage() {
        stickyNotesManageOpen = false
        stickyNoteFocusId = null
        stickyNoteOpenNew = false
    }

    fun finishGuide() {
        showGuide = false
        replayGuide = null
        journalPrefs.edit().putBoolean("met", true).putBoolean(TourEditionSeen, true).apply()
    }
    fun openJournalSource(conversation: String, message: String) {
        zineRoute = null
        switchTab(RootTab.CHAT, willOpenExplicitConversation = true)
        openChatSource(conversation, message)
    }
    fun showShelf() {
        zineRoute = null
        openShelf = true
        switchTab(RootTab.MEMORY)
    }

    fun openSettingsAssistant(initialPrompt: String? = null, troubleshootError: String? = null) {
        if (!troubleshootError.isNullOrBlank()) {
            assistantController.prefillTroubleshoot(troubleshootError, currentAssistantContext)
        } else {
            assistantController.open(currentAssistantContext)
        }
        settingsAssistantOpen = true
        if (!initialPrompt.isNullOrBlank()) {
            assistantController.sendMessage(initialPrompt, currentAssistantContext)
        }
    }
    fun closeSettingsAssistant() {
        assistantController.dismissPrefilledError()
        settingsAssistantOpen = false
    }
    fun dismissFullscreenOverlays(openingConversation: Boolean = false) {
        previewIssueId = null
        tourTab = null
        requestedRewardPage = null
        showGuide = false
        replayGuide = null
        tourCenterOpen = false
        zineRoute = null
        if (adventureRoute != null) {
            if (openingConversation) adventureRoute = null else exitAdventureToChat()
        }
        closeStickyNotesManage()
        if (settingsAssistantOpen) closeSettingsAssistant()
        searchMode = false
        openVoiceCallRequested = false
        voiceChatOpen = false
        historyViewModel.exitSelection()
        scope.launch { drawerState.close() }
    }
    fun navigateToSettingRoute(route: AppSettingRoute, highlightKey: String?) {
        dismissFullscreenOverlays()
        locateStudioWatermark = route == AppSettingRoute.IMAGE_STUDIO && highlightKey == SettingsCatalogRegistry.Keys.MEDIA_IMAGE_STUDIO_WATERMARK
        pendingHighlightKey = highlightKey.takeUnless {
            route == AppSettingRoute.IMAGE_STUDIO || route == AppSettingRoute.TAB_MEMORY ||
                route == AppSettingRoute.TAB_MEDICATION || route == AppSettingRoute.STICKY_NOTES
        }
        when (route) {
            AppSettingRoute.IMAGE_STUDIO -> if (locateStudioWatermark) switchTab(RootTab.IMAGE) else visitTab(RootTab.IMAGE)
            AppSettingRoute.SETTINGS_ROOT -> {
                pendingSettingsPage = if (highlightKey == SettingsCatalogRegistry.Keys.CHARACTER_STUDIO) "CHARACTER_STUDIO" else "ROOT"
                switchTab(RootTab.MORE)
            }
            AppSettingRoute.API -> {
                pendingSettingsPage = "API"
                switchTab(RootTab.MORE)
            }
            AppSettingRoute.API_KEYS -> {
                pendingSettingsPage = "API_KEYS"
                switchTab(RootTab.MORE)
            }
            AppSettingRoute.API_MODELS -> {
                pendingSettingsPage = "API_MODELS"
                switchTab(RootTab.MORE)
            }
            AppSettingRoute.SERVICES -> {
                pendingSettingsPage = "SERVICES"
                switchTab(RootTab.MORE)
            }
            AppSettingRoute.NETWORK -> {
                pendingSettingsPage = "NETWORK"
                switchTab(RootTab.MORE)
            }
            AppSettingRoute.MCP -> {
                pendingSettingsPage = "MCP"
                switchTab(RootTab.MORE)
            }
            AppSettingRoute.BALANCE -> {
                pendingSettingsPage = "BALANCE"
                switchTab(RootTab.MORE)
            }
            AppSettingRoute.PRESETS -> {
                pendingSettingsPage = "PRESETS"
                switchTab(RootTab.MORE)
            }
            AppSettingRoute.BIRTHDAY -> {
                pendingSettingsPage = "BIRTHDAY"
                switchTab(RootTab.MORE)
            }
            AppSettingRoute.FONT -> {
                pendingSettingsPage = "FONT"
                switchTab(RootTab.MORE)
            }
            AppSettingRoute.VOICE -> {
                pendingSettingsPage = "VOICE"
                switchTab(RootTab.MORE)
            }
            AppSettingRoute.DATA -> {
                pendingSettingsPage = "DATA"
                switchTab(RootTab.MORE)
            }
            AppSettingRoute.ABOUT -> {
                pendingSettingsPage = "ABOUT"
                switchTab(RootTab.MORE)
            }
            AppSettingRoute.TAB_MEMORY -> {
                scrollMemoryToTop = true
                visitTab(RootTab.MEMORY)
            }
            AppSettingRoute.STICKY_NOTES -> openStickyNotesManage()
            AppSettingRoute.TAB_MEDICATION -> {
                requestedRewardPage = opensRewardSettings(highlightKey)
                visitTab(RootTab.MEDICATION)
            }
            AppSettingRoute.ZINE_SETTINGS -> {
                zineRoute = ZineRoute.Settings
            }
            AppSettingRoute.CHAT_PANEL_THINKING,
            AppSettingRoute.CHAT_PANEL_STATS,
            AppSettingRoute.CHAT_PANEL_SETTINGS,
            AppSettingRoute.CHAT_PANEL_ATTACH,
            AppSettingRoute.ASSISTANT_PROFILE,
            -> {
                zineRoute = null
                switchTab(RootTab.CHAT)
                pendingChatPanelRoute = route
            }
        }
    }

    fun openBinding(lastWeek: Boolean = false) {
        if (!container.zineGenerator.progress.value.isRunning) container.zineGenerator.resetProgress()
        zineRoute = ZineRoute.Generate(lastWeek)
    }
    val openZineBinding: () -> Unit = { openBinding() }

    /** 关抽屉时顺带退出多选，避免下次打开还停在选择态。 */
    fun closeDrawer() {
        historyViewModel.exitSelection()
        scope.launch { drawerState.close() }
    }

    fun openHistory(conversation: ConversationEntity, messageId: String?) {
        searchMode = false
        closeDrawer()
        val request = ++historyOpenSerial
        val id = conversation.id
        val isAdventureConversation = conversation.adventureState in setOf("active", "ended", "returned")
        if (isAdventureConversation) {
            switchTab(RootTab.CHAT, willOpenExplicitConversation = true)
            openChatSource(id, messageId)
            return
        }
        adventureRoute = null
        val history = chatViewModel.imageGenerations.value
        if (conversation.imageChat != true || (history.loaded && !history.hasStudioHistoryTarget(conversation, messageId))) {
            switchTab(RootTab.CHAT, willOpenExplicitConversation = true)
            chatViewModel.openConversation(id, messageId)
            return
        }
        // 先等目标会话与画册就绪。用聊天的消息跳转定位图片会意外切换聊天分支。
        chatViewModel.openConversation(id, onOpened = {
            if (request == historyOpenSerial && tab == RootTab.CHAT && chatViewModel.currentConversationId == id) {
                if (chatViewModel.imageGenerations.value.hasStudioHistoryTarget(conversation, messageId)) {
                    if (messageId != null) chatViewModel.requestStudioJump(id, messageId)
                    switchTab(RootTab.IMAGE)
                } else if (messageId != null) {
                    chatViewModel.openConversation(id, messageId)
                }
            }
        })
    }
}
