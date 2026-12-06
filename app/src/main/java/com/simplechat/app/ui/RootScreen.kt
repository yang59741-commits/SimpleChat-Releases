package com.simplechat.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.medication.MedicationLaunch
import com.simplechat.app.medication.MedicationScreen
import com.simplechat.app.memory.MemoryCheckInLaunch
import com.simplechat.app.memory.MemoryScreen
import com.simplechat.app.system.LiveNavigationTarget
import com.simplechat.app.system.PreparedExternalShare
import com.simplechat.app.ui.chat.ChatScreen
import com.simplechat.app.ui.chat.ChatViewModel
import com.simplechat.app.ui.chat.ConversationActivity
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppTextInputDialog
import com.simplechat.app.ui.common.LocalOpenCharacterStudio
import com.simplechat.app.ui.common.MotionDurationMs
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.history.ConversationSearchPage
import com.simplechat.app.ui.history.HistoryDrawerContent
import com.simplechat.app.ui.history.HistoryViewModel
import com.simplechat.app.ui.settings.SettingsScreen
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.zine.ZineGenerateScreen
import com.simplechat.app.zine.ZinePosterScreen
import com.simplechat.app.zine.ZineReaderScreen
import com.simplechat.app.zine.ZineSettingsScreen
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 抽屉平时的宽度。 */
private const val DrawerWidthFraction = 0.82f

/** 抽屉圆角。撑满时必须收成 0，否则全屏面板会在四角露出底下的内容。 */
private val DrawerCorner = 26.dp

/** 抽屉静置态圆角形状，避免绘制阶段重复分配。 */
private val DrawerRestingShape = RoundedCornerShape(topEnd = DrawerCorner, bottomEnd = DrawerCorner)

/**
 * 顶层：底部四个标签（[RootTab]，生图是对话页的状态）+ 侧拉的历史对话抽屉。
 *
 * 刻意**不引 Navigation 组件** —— 几个平级页面，一个状态枚举足够。
 * 设置、余额额度、角色工坊、关于都收在「更多」里；抽屉底部的设置入口直接切到对应标签。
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
private sealed interface ZineRoute : java.io.Serializable {
    data class Reader(val issueId: String) : ZineRoute
    data class Poster(val issueId: String) : ZineRoute
    data object Generate : ZineRoute
    data object Settings : ZineRoute
}

/**
 * Keep-Alive 标签页的子生命周期：随宿主 Activity 生命周期与当前标签活跃态同步。
 *
 * 隐藏态退到 [Lifecycle.State.CREATED]（不销毁），自动暂停隐藏页的 `BackHandler`、
 * `repeatOnLifecycle(STARTED)` 轮询与 `collectAsStateWithLifecycle` 订阅；
 * 切回时立即回到宿主状态（通常为 `RESUMED`），实现 0ms 瞬切与零状态丢失。
 */
private class TabLifecycleOwner : LifecycleOwner {
    private val registry = LifecycleRegistry(this).apply {
        currentState = Lifecycle.State.CREATED
    }

    override val lifecycle: Lifecycle get() = registry

    fun sync(parentState: Lifecycle.State, active: Boolean) {
        if (registry.currentState == Lifecycle.State.DESTROYED) return
        val target = when {
            parentState == Lifecycle.State.DESTROYED -> Lifecycle.State.DESTROYED
            parentState == Lifecycle.State.INITIALIZED -> Lifecycle.State.CREATED
            active -> parentState
            else -> Lifecycle.State.CREATED
        }
        if (registry.currentState != target) {
            registry.currentState = target
        }
    }

    fun markDestroyed() {
        if (registry.currentState != Lifecycle.State.DESTROYED) {
            registry.currentState = Lifecycle.State.DESTROYED
        }
    }
}

@Composable
fun RootScreen(
    /** 从每日事宜提醒通知进来：直接跳到打卡页，跳完回调 [onMedicationLaunchHandled] 清掉请求。 */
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
    showSplash: Boolean,
    onSplashFinished: () -> Unit,
) {
    var previewSplash by remember { mutableStateOf(false) }
    val splashActive = showSplash || previewSplash
    Box(Modifier.fillMaxSize()) {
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
            showSplash = splashActive,
            onPreviewSplash = { previewSplash = true },
        )
        if (splashActive) {
            SplashIntroOverlay(
                forcePlay = previewSplash,
                onFinished = {
                    if (previewSplash) previewSplash = false
                    if (showSplash) onSplashFinished()
                },
            )
        }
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
    showSplash: Boolean,
    onPreviewSplash: () -> Unit,
) {
    val container = (LocalContext.current.applicationContext as App).container
    val scope = rememberCoroutineScope()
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
            weatherNoteProvider = {
                val place = container.rewardStore.read().settings.place ?: return@factory null
                runCatching {
                    container.weatherApi.forecast(place, java.time.ZonedDateTime.now())?.let { wx ->
                        "${com.simplechat.app.zine.ZineCompiler.weatherLabel(wx.kind)} ${wx.temperature}°C"
                    }
                }.getOrNull()
            },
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
    val drawerState = key(LocalConfiguration.current.screenWidthDp) {
        rememberDrawerState(settledDrawer)
    }
    LaunchedEffect(drawerState) {
        snapshotFlow { drawerState.currentValue }.collect { settledDrawer = it }
    }

    /*
     * `rememberSaveable` 而不是 `remember`：换语言是 `recreate()` 整页重建，
     * 普通 `remember` 会把导航状态丢掉 —— 表现就是"切个语言，人被送回对话页"。
     * 存档过一次实例状态，重建后就还停在原来那一页（设置）。
     */
    var tab by rememberSaveable { mutableStateOf(RootTab.CHAT) }
    var openCharacterStudioSignal by rememberSaveable { mutableIntStateOf(0) }

    /** 语音聊天盖满全屏：这时收起标签栏。 */
    var voiceChatOpen by remember { mutableStateOf(false) }
    /** 每周手账周刊沉浸全屏页（阅读器 / 导出长图 / 装订进度 / 设置）。 */
    var zineRoute by rememberSaveable { mutableStateOf<ZineRoute?>(null) }
    var confirmZineGeneration by rememberSaveable(zineRoute, tab) { mutableStateOf(false) }
    val requestZineGeneration: () -> Unit = {
        if (container.zineGenerator.progress.value.isRunning) {
            zineRoute = ZineRoute.Generate
        } else {
            confirmZineGeneration = true
        }
    }
    val chatVisible = tab == RootTab.CHAT && !voiceChatOpen && zineRoute == null && drawerState.isClosed && !showSplash
    LifecycleResumeEffect(chatViewModel, chatVisible) {
        chatViewModel.setChatVisible(chatVisible)
        onPauseOrDispose { chatViewModel.setChatVisible(false) }
    }

    /** 抽屉是否处于搜索态。见类注释：它是抽屉的状态，不是一条路由。 */
    var searchMode by remember { mutableStateOf(false) }

    var renameTarget by remember { mutableStateOf<ConversationEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<ConversationEntity?>(null) }
    var confirmBatchDelete by remember { mutableStateOf(false) }

    // 首次进入播种内置预设
    LaunchedEffect(historyViewModel) { historyViewModel.seedPresets() }

    /** 通知上点了「拍照打卡」：打卡页一出来就拉起相机，拉起后清掉。 */
    var medicationAutoCapture by remember { mutableStateOf(false) }

    var openVoiceCallRequested by remember { mutableStateOf(false) }

    /** 待交由对话页处理的外部共享 / 划词载荷。 */
    var pendingChatShare by remember { mutableStateOf<PreparedExternalShare?>(null) }
    /** 待交由对话页处理的主动记忆轻触达卡片。 */
    var activeMemoryCheckIn by remember { mutableStateOf<MemoryCheckInLaunch?>(null) }

    LaunchedEffect(openZineIssueId) {
        val issueId = openZineIssueId ?: return@LaunchedEffect
        searchMode = false
        historyViewModel.exitSelection()
        drawerState.close()
        zineRoute = ZineRoute.Reader(issueId)
        onOpenZineIssueHandled()
    }

    LaunchedEffect(memoryCheckIn) {
        val payload = memoryCheckIn ?: return@LaunchedEffect
        searchMode = false
        historyViewModel.exitSelection()
        drawerState.close()
        zineRoute = null
        tab = RootTab.CHAT
        activeMemoryCheckIn = payload
        onMemoryCheckInHandled()
    }

    LaunchedEffect(medicationLaunch) {
        if (medicationLaunch == null) return@LaunchedEffect
        searchMode = false
        historyViewModel.exitSelection()
        drawerState.close()
        tab = RootTab.MEDICATION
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
        searchMode = false
        historyViewModel.exitSelection()
        drawerState.close()
        tab = RootTab.CHAT
        when (target) {
            is LiveNavigationTarget.OpenConversation -> {
                if (target.conversationId.isNotBlank()) {
                    chatViewModel.openConversation(target.conversationId)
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
        searchMode = false
        historyViewModel.exitSelection()
        drawerState.close()
        tab = RootTab.CHAT
        pendingChatShare = payload
        onIncomingShareHandled()
    }

    /** 关抽屉时顺带退出多选，避免下次打开还停在选择态。 */
    fun closeDrawer() {
        historyViewModel.exitSelection()
        scope.launch { drawerState.close() }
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
        tab = RootTab.CHAT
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

    // 搜索态按返回 → 回抽屉列表。抽屉**保持打开** —— 用户本来就是从那儿进来的。
    BackHandler(enabled = searchMode) {
        historyViewModel.updateQuery("")
        searchMode = false
    }

    val drawerShown by remember(drawerState) {
        derivedStateOf { drawerState.targetValue != DrawerValue.Closed }
    }
    val bottomTabInset = remember { BottomTabInsetState() }
    val imeSuppressed = remember { ImeSuppressedState() }
    val shouldSuppressIme = searchMode || zineRoute != null || drawerShown
    SideEffect {
        if (imeSuppressed.suppressed != shouldSuppressIme) {
            imeSuppressed.suppressed = shouldSuppressIme
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        modifier = Modifier.splashBackgroundInput(showSplash),
        // 撑满或全屏浮层期间禁止拖动：避免把搜索页拖成奇怪宽度，也避免在开机/语音/周刊上误触拉出抽屉
        gesturesEnabled = tab == RootTab.CHAT && !searchMode && !showSplash && !voiceChatOpen && zineRoute == null,
        // 遮罩由下面 content 里的显式 scrim 画，内置 scrim 关掉，避免双层遮罩。
        scrimColor = Color.Transparent,
        drawerContent = {
            DrawerSheetHost(
                drawerState = drawerState,
                searchMode = searchMode,
                historyViewModel = historyViewModel,
                chatViewModel = chatViewModel,
                onSearchModeChange = { searchMode = it },
                onOpenConversation = { conversationId, messageId ->
                    historyViewModel.updateQuery("")
                    searchMode = false
                    closeDrawer()
                    tab = RootTab.CHAT
                    chatViewModel.openConversation(conversationId, messageId)
                },
                onOpenSettings = {
                    closeDrawer()
                    tab = RootTab.MORE
                },
                onNewConversation = {
                    closeDrawer()
                    chatViewModel.newConversation()
                },
                onCloseDrawer = { closeDrawer() },
                onRename = { renameTarget = it },
                onDelete = { deleteTarget = it },
                onBatchDelete = { confirmBatchDelete = true },
            )
        },
    ) {
        val openCharacterStudio: () -> Unit = {
            searchMode = false
            zineRoute = null
            openCharacterStudioSignal++
            tab = RootTab.MORE
        }
        CompositionLocalProvider(
            LocalBottomTabInset provides bottomTabInset,
            LocalImeSuppressed provides imeSuppressed,
            LocalOpenCharacterStudio provides openCharacterStudio,
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                val pageStates = rememberSaveableStateHolder()
                val tabsOverlayBlocked = zineRoute != null || drawerShown || searchMode

                KeepAliveTabHost(
                    activePage = tab.page,
                    overlayBlocked = tabsOverlayBlocked,
                    zineOpen = zineRoute != null,
                    pageStates = pageStates,
                    bottomTabInset = bottomTabInset,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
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
                                onOpenMemory = { tab = RootTab.MEMORY },
                                mediaPanelOpen = mediaOpen,
                                onMediaPanelOpenChange = { open ->
                                    tab = if (open) RootTab.IMAGE else RootTab.CHAT
                                },
                                onVoiceChatOpenChange = { voiceChatOpen = it },
                                openVoiceCallRequested = openVoiceCallRequested,
                                onVoiceCallRequestHandled = { openVoiceCallRequested = false },
                                incomingShare = pendingChatShare,
                                onIncomingShareConsumed = { pendingChatShare = null },
                                onOpenZineIssue = { issueId -> zineRoute = ZineRoute.Reader(issueId) },
                                memoryCheckIn = activeMemoryCheckIn,
                                onMemoryCheckInDismissed = { activeMemoryCheckIn = null },
                                onOpenCharacterStudio = openCharacterStudio,
                            )
                        }

                        RootTab.MORE -> SettingsScreen(
                            onBack = { tab = RootTab.CHAT },
                            onPreviewSplash = onPreviewSplash,
                            openCharacterStudioSignal = openCharacterStudioSignal,
                        )

                        RootTab.MEMORY -> MemoryScreen(
                            onOpenSource = { conversationId, messageId ->
                                tab = RootTab.CHAT
                                chatViewModel.openConversation(conversationId, messageId)
                            },
                            onOpenZineIssue = { issueId -> zineRoute = ZineRoute.Reader(issueId) },
                            onOpenZineGenerate = requestZineGeneration,
                            onOpenZineSettings = { zineRoute = ZineRoute.Settings },
                        )

                        RootTab.MEDICATION -> MedicationScreen(
                            autoCapture = medicationAutoCapture,
                            onAutoCaptureStarted = { medicationAutoCapture = false },
                        )
                    }
                }

                /*
                 * 标签栏改为浮底 + GPU 平移淡出：
                 * 键盘弹起/收起不再改变上层容器高度，彻底消除 300ms 逐帧缩放整棵 ChatScreen 与子组合风暴。
                 */
                RootBottomTabHost(
                    selected = tab.page,
                    onSelect = { target -> tab = target },
                    voiceChatOpen = voiceChatOpen,
                    zineOpen = zineRoute != null,
                    bottomTabInset = bottomTabInset,
                    imeSuppressed = imeSuppressed,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )

                // 每周手账周刊沉浸全屏页（阅读器 / 导出长图 / 装订进度 / 设置）
                when (val route = zineRoute) {
                    is ZineRoute.Reader -> ZineReaderScreen(
                        issueId = route.issueId,
                        onBack = { zineRoute = null },
                        onExportPoster = { id -> zineRoute = ZineRoute.Poster(id) },
                    )
                    is ZineRoute.Poster -> ZinePosterScreen(
                        issueId = route.issueId,
                        onBack = { zineRoute = ZineRoute.Reader(route.issueId) },
                    )
                    ZineRoute.Generate -> ZineGenerateScreen(
                        onBack = { zineRoute = null },
                        onOpenIssue = { id -> zineRoute = ZineRoute.Reader(id) },
                        onRequestGenerate = requestZineGeneration,
                    )
                    ZineRoute.Settings -> ZineSettingsScreen(
                        onBack = { zineRoute = null },
                        onOpenGenerate = requestZineGeneration,
                    )
                    null -> Unit
                }

                /*
                 * 抽屉遮罩 —— 显式画，不依赖 Material 内置 scrim。
                 *
                 * 内置 scrim 在本项目的组合下（自定义抽屉宽度 + 搜索态撑满）表现不稳定，
                 * 用户反馈"遮罩只在点按钮时闪一下"。这里自己铺一层：抽屉一旦开始
                 * 打开/拖动就淡入，点遮罩即关抽屉，行为与官方一致。
                 */
                val scrim = LocalChatColors.current.scrim
                AnimatedVisibility(
                    visible = drawerShown,
                    enter = fadeIn(tween(MotionDurationMs, easing = MotionEasing)),
                    exit = fadeOut(tween(MotionDurationMs, easing = MotionEasing)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(scrim)
                            .pointerInput(Unit) {
                                detectTapGestures { closeDrawer() }
                            },
                    )
                }
            }
        }
    }

    // ── 弹窗 ─────────────────────────────────────────────

    renameTarget?.let { target ->
        AppTextInputDialog(
            title = stringResource(R.string.hist_rename_title),
            initial = target.title,
            onDismiss = { renameTarget = null },
            onConfirm = { value ->
                historyViewModel.rename(target.id, value)
                renameTarget = null
            },
        )
    }

    if (confirmZineGeneration) {
        AppConfirmDialog(
            title = stringResource(R.string.zine_generate_confirm_title),
            message = stringResource(R.string.zine_generate_confirm_message),
            confirmText = stringResource(R.string.zine_generate_confirm_start),
            icon = AppIcons.Info,
            onDismiss = { confirmZineGeneration = false },
            onConfirm = {
                if (confirmZineGeneration) {
                    confirmZineGeneration = false
                    if (!container.zineGenerator.progress.value.isRunning) container.zineGenerator.generate()
                    zineRoute = ZineRoute.Generate
                }
            },
        )
    }

    deleteTarget?.let { target ->
        AppConfirmDialog(
            title = stringResource(R.string.hist_delete_title),
            message = stringResource(R.string.hist_delete_body),
            confirmText = stringResource(R.string.hist_delete_confirm),
            destructive = true,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                // 删的正是当前正在看的会话 → 立刻回到空态，
                // 否则对话页还挂着一个已经不存在的会话
                chatViewModel.stopConversation(target.id)
                if (chatViewModel.currentConversationId == target.id) {
                    chatViewModel.newConversation()
                }
                historyViewModel.delete(target.id)
                deleteTarget = null
            },
        )
    }

    if (confirmBatchDelete) {
        val count = historyViewModel.selectedIds.size
        AppConfirmDialog(
            title = stringResource(R.string.hist_delete_selected_title, count),
            message = stringResource(R.string.hist_delete_selected_body),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { confirmBatchDelete = false },
            onConfirm = {
                // 当前会话也在被删之列 → 同样立刻回空态
                historyViewModel.selectedIds.forEach(chatViewModel::stopConversation)
                if (chatViewModel.currentConversationId in historyViewModel.selectedIds) {
                    chatViewModel.newConversation()
                }
                historyViewModel.deleteSelected()
                confirmBatchDelete = false
            },
        )
    }
}

/**
 * 懒加载 Keep-Alive 标签容器：
 * - 首次访问某个标签页时挂载并保留在组合树内，切回 `CHAT` 实现 0ms 瞬切与零状态丢失；
 * - 切换动画保持与原 `AnimatedContent` 完全一致的 300ms 交叉淡入淡出（纯 GPU `graphicsLayer`）；
 * - 隐藏稳态通过自定义 `layout` 跳过测量与 `place`，零绘制与触摸开销；
 * - 通过子 [TabLifecycleOwner] 与 [LocalTabActive] 自动暂停隐藏页的 `BackHandler` 与轮询。
 */
@Composable
private fun KeepAliveTabHost(
    activePage: RootTab,
    overlayBlocked: Boolean,
    zineOpen: Boolean,
    pageStates: SaveableStateHolder,
    bottomTabInset: BottomTabInsetState,
    modifier: Modifier = Modifier,
    content: @Composable (RootTab) -> Unit,
) {
    val initialPage = remember { activePage }
    val mountedPages = remember { mutableStateListOf(activePage) }
    if (activePage !in mountedPages) {
        mountedPages.add(activePage)
    }

    Box(modifier = modifier) {
        mountedPages.forEach { page ->
            key(page) {
                KeepAliveTabSlot(
                    page = page,
                    initialPage = initialPage,
                    selected = page == activePage,
                    lifecycleActive = page == activePage && !zineOpen,
                    tabActive = page == activePage && !overlayBlocked,
                    pageStates = pageStates,
                    bottomTabInset = bottomTabInset,
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun KeepAliveTabSlot(
    page: RootTab,
    initialPage: RootTab,
    selected: Boolean,
    lifecycleActive: Boolean,
    tabActive: Boolean,
    pageStates: SaveableStateHolder,
    bottomTabInset: BottomTabInsetState,
    content: @Composable (RootTab) -> Unit,
) {
    val alphaAnim = remember { Animatable(if (page == initialPage) 1f else 0f) }
    LaunchedEffect(selected) {
        alphaAnim.animateTo(
            targetValue = if (selected) 1f else 0f,
            animationSpec = tween(MotionDurationMs, easing = MotionEasing),
        )
    }
    val fadingVisible by remember { derivedStateOf { alphaAnim.value > 0.001f } }
    val animating by remember { derivedStateOf { alphaAnim.value < 0.999f } }
    val placed = selected || fadingVisible

    val parentLifecycle = LocalLifecycleOwner.current.lifecycle
    val tabLifecycleOwner = remember { TabLifecycleOwner() }
    DisposableEffect(tabLifecycleOwner) {
        onDispose { tabLifecycleOwner.markDestroyed() }
    }
    DisposableEffect(parentLifecycle, tabLifecycleOwner, lifecycleActive) {
        tabLifecycleOwner.sync(parentLifecycle.currentState, lifecycleActive)
        val observer = LifecycleEventObserver { source, _ ->
            tabLifecycleOwner.sync(source.lifecycle.currentState, lifecycleActive)
        }
        parentLifecycle.addObserver(observer)
        onDispose { parentLifecycle.removeObserver(observer) }
    }

    val slotModifier = Modifier
        .fillMaxSize()
        .zIndex(if (selected) 1f else 0f)
        .layout { measurable, constraints ->
            if (!placed) {
                layout(0, 0) {}
            } else {
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) {
                    placeable.place(0, 0)
                }
            }
        }
        .then(
            if (animating) Modifier.graphicsLayer { alpha = alphaAnim.value } else Modifier,
        )

    Box(modifier = slotModifier) {
        CompositionLocalProvider(
            LocalLifecycleOwner provides tabLifecycleOwner,
            LocalTabActive provides tabActive,
        ) {
            pageStates.SaveableStateProvider(page.name) {
                if (page == RootTab.CHAT) {
                    content(page)
                } else {
                    StandardTabInsetBox(bottomTabInset = bottomTabInset) {
                        content(page)
                    }
                }
            }
        }
    }
}

/**
 * 非聊天标签页（设置 / 记忆 / 每日事宜）的底部避让壳：
 * 底栏显示时让出等高留白并消费系统导航栏 inset，保持与原 `Column(weight(1f))` 完全一致的几何对齐。
 */
@Composable
private fun StandardTabInsetBox(
    bottomTabInset: BottomTabInsetState,
    content: @Composable () -> Unit,
) {
    val tabsShown = bottomTabInset.tabsShown
    Box(
        modifier = Modifier
            .fillMaxSize()
            .bottomInsetPadding { if (bottomTabInset.tabsShown) bottomTabInset.insetPx else 0 }
            .then(
                if (tabsShown) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier,
            ),
    ) {
        content()
    }
}

/**
 * 独立隔离底栏可见性与键盘高度协调，避免键盘动画期间触发 [RootNavigation] 重组。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RootBottomTabHost(
    selected: RootTab,
    onSelect: (RootTab) -> Unit,
    voiceChatOpen: Boolean,
    zineOpen: Boolean,
    bottomTabInset: BottomTabInsetState,
    imeSuppressed: ImeSuppressedState,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val navBars = WindowInsets.navigationBars
    val ime = WindowInsets.ime
    val imeTarget = WindowInsets.imeAnimationTarget
    val keyboardVisible = rememberKeyboardVisible()
    val suppressed = imeSuppressed.suppressed
    val effectiveKeyboardVisible = keyboardVisible && !suppressed
    val tabsShown = !voiceChatOpen && !zineOpen && !effectiveKeyboardVisible

    val navBottomPx by remember(density, navBars) {
        derivedStateOf { navBars.getBottom(density) }
    }
    var measuredBarPx by remember(density, navBottomPx) { mutableIntStateOf(-1) }
    val resolvedBarPx = if (measuredBarPx > 0) {
        measuredBarPx
    } else {
        with(density) { TabBarHeight.roundToPx() } + navBottomPx
    }
    val dockedImePresent by remember(density, ime, imeTarget) {
        derivedStateOf {
            imeTarget.getBottom(density) > 0 || ime.getBottom(density) > 0
        }
    }
    val targetInsetPx = when {
        voiceChatOpen || zineOpen -> 0
        tabsShown -> resolvedBarPx
        // 停靠键盘弹出/收起期间保留底栏高度作为下限，使 max(tabBar, navBar, ime) 零下沉、零回弹。
        dockedImePresent -> resolvedBarPx
        // 悬浮键盘或系统消费 IME 的兼容模式：底栏已收起，不再保留 56dp 空白。
        else -> 0
    }
    SideEffect {
        if (bottomTabInset.tabsShown != tabsShown) bottomTabInset.tabsShown = tabsShown
        if (bottomTabInset.insetPx != targetInsetPx) bottomTabInset.insetPx = targetInsetPx
    }

    RootTabBarOverlay(
        visible = tabsShown,
        selected = selected,
        onSelect = onSelect,
        onMeasuredHeightPx = { height -> if (height > 0 && measuredBarPx != height) measuredBarPx = height },
        modifier = modifier,
    )
}

@Composable
private fun RootTabBarOverlay(
    visible: Boolean,
    selected: RootTab,
    onSelect: (RootTab) -> Unit,
    onMeasuredHeightPx: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress = animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(MotionDurationMs, easing = MotionEasing),
        label = "tabBarSlide",
    )
    val settledHidden by remember { derivedStateOf { progress.value <= 0.001f } }
    val placed = visible || !settledHidden
    val animating by remember { derivedStateOf { progress.value < 0.999f } }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                if (!placed) {
                    layout(0, 0) {}
                } else {
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, placeable.height) {
                        placeable.place(0, 0)
                    }
                }
            }
            .then(
                if (animating) {
                    Modifier.graphicsLayer {
                        val p = progress.value
                        translationY = size.height * (1f - p)
                        alpha = p
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        RootTabBar(
            selected = selected,
            onSelect = onSelect,
            modifier = Modifier.onSizeChanged { onMeasuredHeightPx(it.height) },
        )
    }
}

/**
 * 侧拉抽屉与全屏搜索页的宿主：
 * - 将 `searchMode` 展开/收起宽度与圆角动画隔离在本节点，零重组传播至 [RootNavigation]；
 * - 外层按进度平滑揭开宽度，内部抽屉列表与搜索页始终保持固定目标宽度，消除 300ms 展开期的双页重排与位图风暴；
 * - 抽屉不可见时冻结 `conversations`/`imageChatCovers` 订阅，聊天期间后台零重组。
 */
@Composable
private fun DrawerSheetHost(
    drawerState: DrawerState,
    searchMode: Boolean,
    historyViewModel: HistoryViewModel,
    chatViewModel: ChatViewModel,
    onSearchModeChange: (Boolean) -> Unit,
    onOpenConversation: (conversationId: String, messageId: String?) -> Unit,
    onOpenSettings: () -> Unit,
    onNewConversation: () -> Unit,
    onCloseDrawer: () -> Unit,
    onRename: (ConversationEntity) -> Unit,
    onDelete: (ConversationEntity) -> Unit,
    onBatchDelete: () -> Unit,
) {
    val colors = LocalChatColors.current
    val shadowColor = colors.hardShadow
    val shadowPath = remember { Path() }
    val fullWidthRef = remember { intArrayOf(0) }
    var sheetWidthPx by remember { mutableIntStateOf(0) }

    // ModalNavigationDrawer keeps the closed sheet composed. Freeze offscreen data & animations while closed.
    val sheetVisible by remember(drawerState) {
        derivedStateOf {
            drawerState.isOpen ||
                drawerState.targetValue != DrawerValue.Closed ||
                (sheetWidthPx > 0 && drawerState.currentOffset > -sheetWidthPx)
        }
    }

    val lastKnownConversations = remember { arrayOf(historyViewModel.conversations.value) }
    val lastKnownCovers = remember { arrayOf(historyViewModel.imageChatCovers.value) }
    val conversations = if (sheetVisible) {
        historyViewModel.conversations.collectAsStateWithLifecycle().value.also {
            lastKnownConversations[0] = it
        }
    } else {
        lastKnownConversations[0]
    }
    val imageChatCovers = if (sheetVisible) {
        historyViewModel.imageChatCovers.collectAsStateWithLifecycle().value.also {
            lastKnownCovers[0] = it
        }
    } else {
        lastKnownCovers[0]
    }

    val currentId = chatViewModel.currentConversationId
    val currentImageChat = remember(currentId, conversations) {
        conversations.firstOrNull { it.id == currentId }?.imageChat == true
    }
    var imageChats by rememberSaveable(currentId, currentImageChat) { mutableStateOf(currentImageChat) }
    val drawerConversations = remember(conversations, imageChats) {
        conversations.filter { (it.imageChat == true) == imageChats }
    }
    val searchHint = stringResource(if (imageChats) R.string.search_image_chats else R.string.search_general_chats)
    val selectedIds by remember(historyViewModel) {
        derivedStateOf {
            if (historyViewModel.selectionMode) historyViewModel.selectedIds.toList() else emptyList()
        }
    }

    val progress = animateFloatAsState(
        targetValue = if (searchMode) 1f else 0f,
        animationSpec = tween(MotionDurationMs, easing = MotionEasing),
        label = "drawerSearchProgress",
    )
    val searchVisible by remember { derivedStateOf { progress.value > 0.001f } }
    val listVisible by remember { derivedStateOf { progress.value < 0.999f } }
    val composeSearch = searchMode || searchVisible
    val composeList = !searchMode || listVisible

    ModalDrawerSheet(
        modifier = Modifier
            .layout { measurable, constraints ->
                val fullW = constraints.maxWidth
                if (fullW > 0) fullWidthRef[0] = fullW
                val frac = DrawerWidthFraction + (1f - DrawerWidthFraction) * progress.value
                val targetW = (fullW * frac).roundToInt().coerceIn(0, fullW)
                val placeable = measurable.measure(
                    constraints.copy(minWidth = targetW, maxWidth = targetW),
                )
                layout(placeable.width, placeable.height) {
                    placeable.placeRelative(0, 0)
                }
            }
            .fillMaxHeight()
            .onSizeChanged { if (sheetWidthPx != it.width) sheetWidthPx = it.width }
            // 抽屉自己也要"浮起来"，否则右边缘是一道生硬的白灰交界
            // demo `.drawer` 的 `box-shadow: 6px 0 0`：往右错开一截的硬投影，不模糊；在绘制期判断显隐避免切换修饰符链
            .drawBehind {
                if (!sheetVisible) return@drawBehind
                val p = progress.value
                if (p >= 0.999f) return@drawBehind
                val r = DrawerCorner.toPx() * (1f - p)
                val dx = 6.dp.toPx()
                shadowPath.rewind()
                shadowPath.addRoundRect(
                    RoundRect(
                        left = dx,
                        top = 0f,
                        right = size.width + dx,
                        bottom = size.height,
                        topRightCornerRadius = CornerRadius(r, r),
                        bottomRightCornerRadius = CornerRadius(r, r),
                    ),
                )
                drawPath(shadowPath, shadowColor)
            },
        drawerShape = RectangleShape,
        drawerContainerColor = Color.Transparent,
        /*
         * 系统栏内边距**由抽屉内容自己处理**（`HistoryDrawerContent` 里
         * 有 `statusBarsPadding` / `navigationBarsPadding`）。
         * 两边都加会得到双倍高度，顶部那一截还会是容器的底色 —— 实测就是
         * 抽屉顶上多出一条淡紫色带。
         */
        windowInsets = WindowInsets(0, 0, 0, 0),
    ) {
        /*
         * 外层宽度裁切揭开 + 内部双页各自保持固定目标宽度交叉淡入：
         * 抽屉列表固定按 `DrawerWidthFraction` 排版，搜索页固定按满宽排版，
         * 300ms 展开期间零宽度抖动、零重复光栅化蜡笔边框。
         */
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = progress.value
                    if (p >= 0.999f) {
                        clip = false
                        shape = RectangleShape
                    } else {
                        clip = true
                        shape = if (p <= 0.001f) {
                            DrawerRestingShape
                        } else {
                            val corner = DrawerCorner * (1f - p)
                            RoundedCornerShape(topEnd = corner, bottomEnd = corner)
                        }
                    }
                }
                .background(colors.pageBackground),
        ) {
            if (composeList) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .layout { measurable, constraints ->
                            val fixedW = (fullWidthRef[0] * DrawerWidthFraction)
                                .roundToInt()
                                .takeIf { it > 0 } ?: constraints.maxWidth
                            val placeable = measurable.measure(
                                constraints.copy(minWidth = fixedW, maxWidth = fixedW),
                            )
                            layout(constraints.maxWidth, placeable.height) {
                                placeable.placeRelative(0, 0)
                            }
                        }
                        .graphicsLayer { alpha = 1f - progress.value },
                ) {
                    HistoryDrawerContent(
                        conversations = drawerConversations,
                        imageChatCovers = imageChatCovers,
                        statusFor = { id ->
                            if (sheetVisible) chatViewModel.conversationActivity(id) else ConversationActivity.IDLE
                        },
                        imageChats = imageChats,
                        onImageChatsChange = {
                            historyViewModel.exitSelection()
                            imageChats = it
                        },
                        searchHint = searchHint,
                        currentConversationId = currentId,
                        selectionMode = historyViewModel.selectionMode,
                        selectedIds = selectedIds,
                        onSearchClick = { onSearchModeChange(true) },
                        onClick = { conversation ->
                            onCloseDrawer()
                            chatViewModel.openConversation(conversation.id)
                        },
                        onEnterSelection = { historyViewModel.enterSelection(it.id) },
                        onToggleSelection = { historyViewModel.toggleSelection(it) },
                        onRename = onRename,
                        onTogglePin = { historyViewModel.togglePin(it) },
                        onDelete = onDelete,
                        onExitSelection = { historyViewModel.exitSelection() },
                        onPinSelected = { pinned -> historyViewModel.pinSelected(pinned) },
                        onDeleteSelected = onBatchDelete,
                        onOpenSettings = onOpenSettings,
                        onNewConversation = onNewConversation,
                        onClose = onCloseDrawer,
                    )
                }
            }
            if (composeSearch) {
                val searchHits by historyViewModel.searchHits.collectAsStateWithLifecycle()
                val drawerSearchHits = remember(searchHits, imageChats) {
                    searchHits.filter { (it.conversation.imageChat == true) == imageChats }
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .layout { measurable, constraints ->
                            val fixedW = fullWidthRef[0].takeIf { it > 0 } ?: constraints.maxWidth
                            val placeable = measurable.measure(
                                constraints.copy(minWidth = fixedW, maxWidth = fixedW),
                            )
                            layout(constraints.maxWidth, placeable.height) {
                                placeable.placeRelative(0, 0)
                            }
                        }
                        .graphicsLayer { alpha = progress.value },
                ) {
                    ConversationSearchPage(
                        hits = drawerSearchHits,
                        searchHint = searchHint,
                        currentConversationId = currentId,
                        query = historyViewModel.query,
                        onQueryChange = { historyViewModel.updateQuery(it) },
                        onBack = {
                            historyViewModel.updateQuery("")
                            onSearchModeChange(false)
                        },
                        onClick = { hit ->
                            onOpenConversation(hit.conversation.id, hit.messageId)
                        },
                        onRename = onRename,
                        onTogglePin = { historyViewModel.togglePin(it) },
                        onDelete = onDelete,
                    )
                }
            }
        }
    }
}
