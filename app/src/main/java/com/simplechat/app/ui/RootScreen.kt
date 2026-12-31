package com.simplechat.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.simplechat.app.App
import com.simplechat.app.data.SplashBirthday
import com.simplechat.app.medication.MedicationLaunch
import com.simplechat.app.memory.MemoryCheckInLaunch
import com.simplechat.app.notes.StickyNoteReminderEvents
import com.simplechat.app.notes.StickyNoteReminderLaunch
import com.simplechat.app.notes.StickyNoteReminderScheduler
import com.simplechat.app.settings.catalog.SettingHealthSeverity
import com.simplechat.app.system.LiveNavigationTarget
import com.simplechat.app.system.PreparedExternalShare
import com.simplechat.app.ui.chat.ChatEdgeSwipePolicy
import com.simplechat.app.ui.chat.ChatEdgeSwipeState
import com.simplechat.app.ui.chat.ChatViewModel
import com.simplechat.app.ui.chat.RootEdgeSwipeContext
import com.simplechat.app.ui.chat.StickyNoteManageScreen
import com.simplechat.app.ui.chat.StickyNoteReminderHost
import com.simplechat.app.ui.guide.GuideScope
import com.simplechat.app.ui.guide.LocalGuideHost
import com.simplechat.app.ui.guide.LocalGuideReady
import com.simplechat.app.ui.guide.LocalTabTourRequested
import com.simplechat.app.ui.guide.TourCenter
import com.simplechat.app.ui.history.HistoryViewModel
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.launch

/**
 * 顶层：底部四个标签（[RootTab]，生图是对话页的状态）+ 侧拉的历史对话抽屉。
 *
 * 刻意**不引 Navigation 组件** —— 几个平级页面，一个状态枚举足够。
 * 设置、余额额度、关于都收在「更多」里；抽屉底部的设置 / 记忆 / 打卡入口直接切到对应标签。
 * **搜索不是标签** —— 它是抽屉自己的一种状态（`searchMode`），见下。
 *
 * ### 搜索为什么不是一条路由
 *
 * 点搜索框时**抽屉不关**：同一个面板从 78% 撑到满屏，内容换成搜索页。
 * 全程只有**一个**运动。
 *
 * 先前是"关掉抽屉（往左跑）+ 切到搜索路由（从右边推入）" ——
 * 两个方向相反的运动同时发生，看着就是各走各的。
 * 而搜索本来就该是"把抽屉拉开看清楚"，不是"跳到另一个页面"：
 * 它的搜索框、它的列表，都在同一块面板上。
 */
@Composable
fun RootScreen(
    /** 从打卡提醒通知进来：直接跳到打卡页，跳完回调 [onMedicationLaunchHandled] 清掉请求。 */
    medicationLaunch: MedicationLaunch? = null,
    onMedicationLaunchHandled: () -> Unit = {},
    liveNavigation: LiveNavigationTarget? = null,
    onLiveNavigationHandled: () -> Unit = {},
    incomingShare: PreparedExternalShare? = null,
    onIncomingShareHandled: () -> Unit = {},
    openZineIssueId: String? = null,
    onOpenZineIssueHandled: () -> Unit = {},
    memoryCheckIn: MemoryCheckInLaunch? = null,
    onMemoryCheckInHandled: () -> Unit = {},
    stickyNoteReminder: StickyNoteReminderLaunch? = null,
    onStickyNoteReminderHandled: () -> Unit = {},
    showSplash: Boolean,
    onSplashFinished: () -> Unit,
    splashBirthday: SplashBirthday? = null,
) {
    Box(Modifier.fillMaxSize()) {
        GuideScope(ready = !showSplash) {
            RootNavigation(
                medicationLaunch = medicationLaunch,
                onMedicationLaunchHandled = onMedicationLaunchHandled,
                liveNavigation = liveNavigation,
                onLiveNavigationHandled = onLiveNavigationHandled,
                incomingShare = incomingShare,
                onIncomingShareHandled = onIncomingShareHandled,
                openZineIssueId = openZineIssueId,
                onOpenZineIssueHandled = onOpenZineIssueHandled,
                memoryCheckIn = memoryCheckIn,
                onMemoryCheckInHandled = onMemoryCheckInHandled,
                stickyNoteReminder = stickyNoteReminder,
                onStickyNoteReminderHandled = onStickyNoteReminderHandled,
                showSplash = showSplash,
            )
        }
        if (showSplash) SplashIntroOverlay(onFinished = onSplashFinished, birthday = splashBirthday)
    }
}

@Composable
private fun RootNavigation(
    medicationLaunch: MedicationLaunch?,
    onMedicationLaunchHandled: () -> Unit,
    liveNavigation: LiveNavigationTarget?,
    onLiveNavigationHandled: () -> Unit,
    incomingShare: PreparedExternalShare?,
    onIncomingShareHandled: () -> Unit,
    openZineIssueId: String?,
    onOpenZineIssueHandled: () -> Unit,
    memoryCheckIn: MemoryCheckInLaunch?,
    onMemoryCheckInHandled: () -> Unit,
    stickyNoteReminder: StickyNoteReminderLaunch?,
    onStickyNoteReminderHandled: () -> Unit,
    showSplash: Boolean,
) {
    val rootContext = LocalContext.current
    val application = rootContext.applicationContext as App
    val container = application.container
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(container, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch { container.balanceController.runWhileStarted() }
            launch { container.deepSeekBalance.runWhileStarted() }
        }
    }

    val chatViewModel: ChatViewModel = viewModel(
        factory = ChatViewModel.factory(
            chatApi = container.chatApi,
            settingsStore = container.settingsStore,
            repository = container.chatRepository,
            openCodeSessionId = container.openCodeSessionId,
            mediaConfigStore = container.mediaConfigStore,
            memoryEngine = container.memoryEngine,
            memoryStore = container.memoryStore,
            imageGenerationController = container.imageGenerationController,
            medicationStore = container.medicationStore,
            mediaApi = container.mediaApi,
            backgroundTasks = container.backgroundTasks,
            branchLabelStore = container.branchLabelStore,
            mcpStore = container.mcpStore,
            mcpClient = container.mcpClient,
            tokenLedgerStore = container.tokenLedgerStore,
            visualVaultStore = container.visualVaultStore,
            characterLoader = {
                val kit = com.simplechat.app.ui.common.CharacterKitStore.get(application)
                kit.loadOverrideAttachment() ?: kit.loadReferenceAttachment()
            },
            stickerLoader = { id, asPng -> com.simplechat.app.media.loadChatStickerReference(application.assets, id, asPng) },
            weatherNoteProvider = {
                val place = container.rewardStore.read().settings.place ?: return@factory null
                runCatching {
                    container.weatherApi.forecast(place, java.time.ZonedDateTime.now())?.let { wx ->
                        "${com.simplechat.app.zine.ZineCompiler.weatherLabel(wx.kind)} ${wx.temperature}°C"
                    }
                }.getOrNull()
            },
            speechCondenser = container.speechCondenser,
            stickyNoteStore = container.stickyNoteStore,
            adventureStore = container.adventureStore,
        ),
    )
    val historyViewModel: HistoryViewModel = viewModel(
        factory = HistoryViewModel.factory(
            repository = container.chatRepository,
            imageHistoryState = container.imageGenerationController.state,
        ),
    )

    // Drawer anchors use pixels. Recreate them from the settled state when the window width changes.
    var settledDrawer by rememberSaveable { mutableStateOf(DrawerValue.Closed) }
    val drawerState = key(LocalWindowInfo.current.containerSize.width) {
        rememberDrawerState(settledDrawer)
    }
    LaunchedEffect(drawerState) {
        snapshotFlow { drawerState.currentValue }.collect { value ->
            settledDrawer = value
            if (value == DrawerValue.Closed) historyViewModel.exitSelection()
        }
    }

    val navigation = rememberRootNavigationState(container, chatViewModel, historyViewModel, drawerState)
    with(navigation) {
        LaunchedEffect(tab) { if (tourTab != tab) tourTab = null }
        val pageTurn = remember(previewIssueId) { Animatable(0f) }
        val coverPreviewReady = remember(previewIssueId) { mutableStateOf(false) }
        val adventureDrafts = rememberSaveableStateHolder()
        val assistantState by assistantController.state.collectAsStateWithLifecycle()
        val settingsIssueCount = remember(assistantState.healthItems) {
            assistantState.healthItems.count {
                it.severity == SettingHealthSeverity.ERROR || it.severity == SettingHealthSeverity.WARNING
            }
        }
        LaunchedEffect(tab, chatViewModel.currentConversationId, chatViewModel.immersiveRoleplay) {
            if (tab == RootTab.MORE || settingsAssistantOpen) {
                assistantController.refreshLocalState(currentAssistantContext)
            }
        }
        LaunchedEffect(assistantState.proposalStatuses, assistantState.lastConnectivityUndo) {
            if (assistantState.proposalStatuses.values.any {
                    it == com.simplechat.app.settings.assistant.ProposalCardStatus.APPLIED ||
                        it == com.simplechat.app.settings.assistant.ProposalCardStatus.UNDONE
                } || assistantState.lastConnectivityUndo != null
            ) {
                chatViewModel.refreshAfterExternalSettingsMutation()
            }
        }
        val requestedWeek = rememberSaveable(zineRoute, tab) { mutableStateOf<String?>(null) }
        val chatVisible = tab == RootTab.CHAT && !showGuide && !voiceChatOpen && zineRoute == null &&
            adventureRoute == null && !stickyNotesManageOpen && drawerState.isClosed && !showSplash
        LifecycleResumeEffect(chatViewModel, chatVisible) {
            chatViewModel.setChatVisible(chatVisible)
            onPauseOrDispose { chatViewModel.setChatVisible(false) }
        }

        // 首次进入播种内置预设
        LaunchedEffect(historyViewModel) { historyViewModel.seedPresets() }

        val stickyNoteState by container.stickyNoteStore.flow.collectAsStateWithLifecycle()

        LaunchedEffect(stickyNoteReminder) {
            val launch = stickyNoteReminder ?: return@LaunchedEffect
            val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { container.stickyNoteStore.read() }.getOrNull()
            }
            if (loaded == null || launch.currentNote(loaded) == null) {
                StickyNoteReminderScheduler.dismissNotification(rootContext, launch.noteId, launch.triggerAt)
            } else {
                dismissFullscreenOverlays()
                StickyNoteReminderEvents.emit(launch, bringToFront = true)
            }
            onStickyNoteReminderHandled()
        }

        LaunchedEffect(openZineIssueId) {
            val issueId = openZineIssueId ?: return@LaunchedEffect
            // 通知冷启动时，等本地周刊载入后再决定预览或直接阅读。
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { container.zineStore.read() }
            dismissFullscreenOverlays()
            openIssue(issueId)
            onOpenZineIssueHandled()
        }

        LaunchedEffect(memoryCheckIn) {
            val payload = memoryCheckIn ?: return@LaunchedEffect
            dismissFullscreenOverlays()
            switchTab(RootTab.CHAT)
            activeMemoryCheckIn = payload
            onMemoryCheckInHandled()
        }

        LaunchedEffect(medicationLaunch) {
            if (medicationLaunch == null) return@LaunchedEffect
            dismissFullscreenOverlays()
            switchTab(RootTab.MEDICATION)
            pendingRewardDay = null
            requestedRewardPage = false
            medicationAutoCapture = medicationLaunch == MedicationLaunch.CAPTURE
            onMedicationLaunchHandled()
        }

        LaunchedEffect(liveNavigation) {
            val target = liveNavigation ?: return@LaunchedEffect
            val liveCall = container.isVoiceCallSessionInitialized && container.voiceCallSession.isLiveCall
            if (target == LiveNavigationTarget.OpenVoiceCall && !liveCall) {
                onLiveNavigationHandled()
                return@LaunchedEffect
            }
            val openingSpecificConversation = target is LiveNavigationTarget.OpenConversation && target.conversationId.isNotBlank()
            dismissFullscreenOverlays(openingConversation = openingSpecificConversation)
            switchTab(RootTab.CHAT, willOpenExplicitConversation = openingSpecificConversation)
            when (target) {
                is LiveNavigationTarget.OpenConversation -> {
                    if (target.conversationId.isNotBlank()) {
                        openChatSource(target.conversationId, target.messageId)
                    }
                }
                LiveNavigationTarget.OpenVoiceCall -> {
                    openVoiceCallRequested = true
                }
            }
            onLiveNavigationHandled()
        }

        LaunchedEffect(incomingShare) {
            val payload = incomingShare ?: return@LaunchedEffect
            dismissFullscreenOverlays()
            switchTab(RootTab.CHAT)
            pendingChatShare = payload
            onIncomingShareHandled()
        }

        /*
         * 返回键。优先级**从低到高**书写 ——
         * `OnBackPressedDispatcher` 是后添加的先响应，所以写在最后的优先级最高。
         *
         *   ① 不在「聊天」标签 → 回「聊天」（二级页与生图面板自己的返回键在各页内注册，且由 Keep-Alive 生命周期自动启停）
         *   ② 抽屉打开 → 关抽屉
         *   ③ 搜索态 → 退出搜索（抽屉保持打开）
         */

        BackHandler(enabled = tab != RootTab.CHAT) {
            switchTab(RootTab.CHAT)
        }

        /*
         * ⚠️ 这条不能省，而且**不是** Material3 帮我们做的。
         *
         * 实测：抽屉打开时按返回键，`ModalNavigationDrawer` 不消费、上面那条也
         * 是 disabled，事件一路落空到 Activity → 直接 `finish()`，用户被丢出 App。
         * （旧版本同样如此，只是没人从抽屉里按过返回键。）
         */
        BackHandler(enabled = drawerState.isOpen) {
            closeDrawer()
        }
        BackHandler(enabled = drawerState.isOpen && historyViewModel.selectionMode) {
            historyViewModel.exitSelection()
        }

        // 搜索态按返回 → 回抽屉列表。抽屉**保持打开** —— 用户本来就是从那儿进来的。
        BackHandler(enabled = searchMode) {
            searchMode = false
        }

        val drawerShown by remember(drawerState) {
            derivedStateOf { drawerState.targetValue != DrawerValue.Closed }
        }
        val bottomTabInset = remember { BottomTabInsetState() }
        val imeSuppressed = remember { ImeSuppressedState() }
        val shouldSuppressIme = searchMode || showGuide || zineRoute != null ||
            adventureRoute != null || stickyNotesManageOpen || drawerShown
        SideEffect {
            if (imeSuppressed.suppressed != shouldSuppressIme) {
                imeSuppressed.suppressed = shouldSuppressIme
            }
        }

        // 手势和弹窗使用同一个有效队首，过期事件不会挡住后续提醒或把侧滑一直锁住。
        val pendingReminders by StickyNoteReminderEvents.pending.collectAsStateWithLifecycle()
        val displayedReminder = StickyNoteReminderEvents.firstCurrent(pendingReminders, stickyNoteState)
        val drawerDialogOpen = renameTarget != null || deleteTarget != null || confirmBatchDelete
        val rootEdgeSwipeContext = RootEdgeSwipeContext(
            onChatTab = tab == RootTab.CHAT,
            mediaPanelOpen = tab == RootTab.IMAGE,
            voiceChatOpen = voiceChatOpen,
            showSplash = showSplash,
            showGuide = showGuide,
            tourActive = LocalGuideHost.current?.owner != null,
            searchMode = searchMode,
            zineOpen = zineRoute != null || previewIssueId != null,
            stickyNotesManageOpen = stickyNotesManageOpen,
            adventureOpen = adventureRoute != null,
            settingsAssistantOpen = settingsAssistantOpen,
            rootDialogOpen = displayedReminder != null || requestedWeek.value != null || drawerDialogOpen,
        )
        val edgeSwipeState = remember { ChatEdgeSwipeState() }
        val rootAllowsEdgeSwipe = ChatEdgeSwipePolicy.canOpenEdgeSwipeFromRoot(rootEdgeSwipeContext)
        val historyDrawerClosed = drawerState.isClosed && !drawerShown && !drawerState.isAnimationRunning
        SideEffect {
            edgeSwipeState.updateRoot(rootAllowsEdgeSwipe, historyDrawerClosed)
        }
        val drawerGesturesEnabled = ChatEdgeSwipePolicy.isHistoryDrawerGestureEnabled(
            root = rootEdgeSwipeContext,
            chatIdleForEdgeSwipe = edgeSwipeState.chatIdleForEdgeSwipe,
            messageIndexActive = edgeSwipeState.messageIndexActive,
            drawerShown = drawerState.isOpen || drawerShown,
            drawerDialogOpen = drawerDialogOpen,
        )

        ModalNavigationDrawer(
            drawerState = drawerState,
            modifier = Modifier.splashBackgroundInput(showSplash),
            gesturesEnabled = drawerGesturesEnabled,
            // 遮罩由下面 content 里的显式 scrim 画，内置 scrim 关掉，避免双层遮罩。
            scrimColor = Color.Transparent,
            drawerContent = {
                DrawerSheetHost(
                    drawerState = drawerState,
                    searchMode = searchMode,
                    historyViewModel = historyViewModel,
                    chatViewModel = chatViewModel,
                    onSearchModeChange = { searchMode = it },
                    onOpenConversation = navigation::openHistory,
                    onOpenSettings = {
                        closeDrawer()
                        switchTab(RootTab.MORE)
                    },
                    onCloseDrawer = { closeDrawer() },
                    onRename = { renameTarget = it },
                    onDelete = { deleteTarget = it },
                    onBatchDelete = { confirmBatchDelete = true },
                )
            },
        ) {
            val memoryTarget = remember { MemoryTarget() }
            val canGuide = LocalGuideReady.current && !voiceChatOpen && !settingsAssistantOpen &&
                !tourCenterOpen && drawerState.isClosed && !drawerState.isAnimationRunning
            CompositionLocalProvider(
                com.simplechat.app.ui.common.LocalOpenCharacterStudio provides {
                    dismissFullscreenOverlays()
                    pendingHighlightKey = null
                    pendingSettingsPage = "CHARACTER_STUDIO"
                    switchTab(RootTab.MORE)
                },
                LocalMemoryTarget provides memoryTarget,
                LocalBottomTabInset provides bottomTabInset,
                LocalImeSuppressed provides imeSuppressed,
                LocalGuideReady provides (canGuide && adventureRoute == null),
                LocalTabTourRequested provides (tourTab == tab),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    val pageStates = rememberSaveableStateHolder()
                    val tabsOverlayBlocked = zineRoute != null || adventureRoute != null || stickyNotesManageOpen || drawerShown || searchMode

                    KeepAliveTabHost(
                        activePage = tab.page,
                        overlayBlocked = tabsOverlayBlocked,
                        zineOpen = zineRoute != null || adventureRoute != null || stickyNotesManageOpen,
                        pageStates = pageStates,
                        bottomTabInset = bottomTabInset,
                        modifier = Modifier.fillMaxSize(),
                    ) { page ->
                        RootTabContent(page, edgeSwipeState, settingsIssueCount, assistantState.lastConnectivityUndo != null)
                    }

                    /*
                     * 标签栏改为浮底 + GPU 平移淡出：
                     * 键盘弹起/收起不再改变上层容器高度，彻底消除 300ms 逐帧缩放整棵 ChatScreen 与子组合风暴。
                     */
                    RootBottomTabHost(
                        selected = tab.page,
                        moreHasNotice = settingsIssueCount > 0 || container.appUpdates.state.collectAsStateWithLifecycle().value.hasNotice,
                        onSelect = { target ->
                            if (target == tab) {
                                when (target) {
                                    RootTab.MORE -> pendingSettingsPage = "ROOT"
                                    RootTab.CHAT -> scrollChatToLatest = true
                                    RootTab.MEMORY -> scrollMemoryToTop = true
                                    else -> Unit
                                }
                            }
                            visitTab(target)
                        },
                        voiceChatOpen = voiceChatOpen,
                        zineOpen = zineRoute != null || adventureRoute != null || stickyNotesManageOpen,
                        mediaOpen = tab == RootTab.IMAGE,
                        bottomTabInset = bottomTabInset,
                        imeSuppressed = imeSuppressed,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )

                    if (!tabsOverlayBlocked && !voiceChatOpen && (tab == RootTab.CHAT || tab == RootTab.MEMORY)) {
                        MemorySlip(chatViewModel.memoryInsertions, memoryTarget, bottomTabInset, Modifier.matchParentSize())
                    }

                    ZineOverlays(pageTurn, coverPreviewReady) { requestedWeek.value = it }

                    if (tourCenterOpen) {
                        TourCenter(onClose = { tourCenterOpen = false }) { chapter ->
                            tourCenterOpen = false
                            switchTab(RootTab.CHAT)
                            replayGuide = chapter
                            showGuide = true
                        }
                    }
                    if (stickyNotesManageOpen) {
                        StickyNoteManageScreen(
                            guidesReady = canGuide && !showGuide && !chatViewModel.isStreaming &&
                                !chatViewModel.isSubmittingChatInput && !chatViewModel.isSubmittingImage,
                            notes = chatViewModel.stickyNotes,
                            onBack = navigation::closeStickyNotesManage,
                            onCreateNote = chatViewModel::createStickyNote,
                            onUpdateNote = chatViewModel::updateStickyNote,
                            onToggleDone = chatViewModel::toggleStickyNoteDone,
                            onToggleLocked = chatViewModel::toggleStickyNoteLocked,
                            onSoftDelete = chatViewModel::softDeleteStickyNote,
                            onRestoreNote = chatViewModel::restoreStickyNote,
                            onPurgeNote = chatViewModel::purgeStickyNote,
                            onEmptyRecycleBin = chatViewModel::emptyStickyNoteRecycleBin,
                            onClearDoneNotes = chatViewModel::clearDoneStickyNotes,
                            initialFocusNoteId = stickyNoteFocusId,
                            initialOpenNewEditor = stickyNoteOpenNew,
                            remindersEnabled = stickyNoteState.remindersEnabled,
                            onToggleRemindersEnabled = container.stickyNoteStore::setRemindersEnabled,
                        )
                    }

                    CompositionLocalProvider(LocalGuideReady provides canGuide) {
                        AdventureOverlay(adventureDrafts)
                    }

                    /*
                     * 抽屉遮罩 —— 显式画，不依赖 Material 内置 scrim。
                     *
                     * 内置 scrim 在本项目的组合下（自定义抽屉宽度 + 搜索态撑满）表现不稳定，
                     * 用户反馈"遮罩只在点按钮时闪一下"。这里自己铺一层：抽屉一旦开始
                     * 打开/拖动就淡入，点遮罩即关抽屉，行为与官方一致。
                     */
                    val scrim = LocalChatColors.current.scrim
                    Box(
                        Modifier.fillMaxSize().drawBehind {
                            val width = size.width * DrawerWidthFraction
                            val offset = drawerState.currentOffset
                            if (width > 0f && offset.isFinite()) {
                                val fraction = (1f + offset / width).coerceIn(0f, 1f)
                                if (fraction > 0f) drawRect(scrim, alpha = fraction)
                            }
                        }.then(
                            if (drawerShown || drawerState.isOpen) Modifier.pointerInput(drawerState) {
                                detectTapGestures { closeDrawer() }
                            } else Modifier,
                        ),
                    )
                }
            }
        }

        // ── 弹窗 ─────────────────────────────────────────────

        if (!showSplash) {
            StickyNoteReminderHost(container.stickyNoteStore, displayedReminder) { noteId ->
                openStickyNotesManage(focusNoteId = noteId)
            }
        }

        RootDialogs(assistantState, requestedWeek)
    }
}
