package com.simplechat.app.ui.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.media.rememberCloudSpeechOutput
import com.simplechat.app.medication.LocalMedicationPrivacy
import com.simplechat.app.memory.MemoryCheckInLaunch
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.system.PreparedExternalShare
import com.simplechat.app.ui.LocalTabActive
import com.simplechat.app.ui.PageTurn
import com.simplechat.app.ui.rememberKeyboardVisible
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.paper
import java.time.LocalDate

/**
 * 对话主界面。
 *
 * 消息与流式全部由 [ChatViewModel] 驱动；本文件只负责布局与交互。
 */
@Composable
fun ChatScreen(
    vm: ChatViewModel,
    conversations: List<ConversationEntity>,
    onOpenDrawer: () -> Unit,
    onNewConversation: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * 生图面板是否打开。由外面持有，可从头像菜单或消息操作进入，
     * 面板自己关掉时通过 [onMediaPanelOpenChange] 告诉外面切回「聊天」。
     */
    mediaPanelOpen: Boolean = false,
    onMediaPanelOpenChange: (Boolean) -> Unit = {},
    voiceChatOpen: Boolean = false,
    onVoiceChatOpenChange: (Boolean) -> Unit = {},
    scrollToLatestRequested: Boolean = false,
    onScrolledToLatest: () -> Unit = {},
    /** 从超级岛 / 通知栏点回正在进行的实时语音通话。 */
    openVoiceCallRequested: Boolean = false,
    onVoiceCallRequestHandled: () -> Unit = {},
    /** 从系统分享或全局划词菜单传入的内容。 */
    incomingShare: PreparedExternalShare? = null,
    onIncomingShareConsumed: () -> Unit = {},
    /** 点击周刊拆封信封横幅 → 直达对应一期阅读器。 */
    onOpenZineIssue: (String) -> Unit = {},
    onOpenJournal: (java.time.LocalDate, Boolean) -> Unit = { _, _ -> },
    onRememberText: ((String) -> Unit)? = null,
    focusReading: Boolean = false,
    onOpenMedicationReward: (java.time.LocalDate) -> Unit = {},
    /** 从主动记忆轻触达通知点进聊天页。 */
    memoryCheckIn: MemoryCheckInLaunch? = null,
    onMemoryCheckInDismissed: () -> Unit = {},
    /** 跳转到记忆库管理页。 */
    onOpenMemory: () -> Unit = {},
    /** 跳转到设置里的「模型管理」页。 */
    onManageModels: (() -> Unit)? = null,
    onOpenSpeechSettings: () -> Unit = {},
    onOpenGatewayKeys: () -> Unit = {},
    onOpenNetworkRouting: () -> Unit = {},
    /** 打开独立隔离的「设置助手 Sheet」（支持附带初始提问）。 */
    onOpenSettingsAssistant: (initialPrompt: String?) -> Unit = {},
    /** 点击错误提示条上的「帮我排查」→ 携带脱敏报错文本打开设置助手。 */
    onTroubleshootError: ((String) -> Unit)? = null,
    /** 最近是否通过设置助手修改过模型/通道/网络路由（决定错误条是否显示一键回退）。 */
    hasConnectivityRollback: Boolean = false,
    /** 点击错误条上的「回退上次设置」执行本地原子回滚。 */
    onRollbackConnectivity: (() -> Unit)? = null,
    /** 来自设置助手的深链：请求展开聊天页内对应面板或助手名片。 */
    requestedPanelRoute: AppSettingRoute? = null,
    locateStudioWatermark: Boolean = false,
    onStudioWatermarkLocated: () -> Unit = {},
    onRequestedPanelRouteConsumed: () -> Unit = {},
    /** 打开设置助手或正在输入 /setting 时，顶栏助手头像戴上工程帽。 */
    settingsAssistantOpen: Boolean = false,
    /** 打开全屏便签板管理页（支持聚焦到指定便签或直接拉起新建编辑器）。 */
    onOpenStickyNotes: ((focusNoteId: String?, openNew: Boolean) -> Unit)? = null,
    /** 与顶层 `RootScreen` 双向同步左右边缘侧滑手势开关状态。 */
    edgeSwipeState: ChatEdgeSwipeState? = null,
) {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    val context = LocalContext.current

    val composerKey = vm.currentConversationId.orEmpty()
    val composer = remember(vm, composerKey) { vm.composerFor(composerKey) }
    /** 仅保留内部草稿编辑状态以兼容既有测试，UI 编辑入口已移除。 */
    val editId by remember(composer) { derivedStateOf { composer.editing.value?.id } }
    val panels = remember { ChatPanels() }
    val targets = remember { ChatMessageTargets() }
    val previews = remember(composer) { ChatPreviewTargets() }
    val reviewState = remember { ChatReviewState() }
    val scroll = remember { ChatScrollState() }
    val insets = rememberChatScreenInsets()
    val effectiveEdgeSwipeState = edgeSwipeState ?: remember { ChatEdgeSwipeState() }
    val composerFocused = remember { mutableStateOf(false) }
    val sidebar = rememberStickyNoteSidebar(composerKey, vm.noteBoardQuietPeriod)
    /** 消息索引的手势状态（§34）—— 左滑跟手，从右侧滑出。 */
    val messageIndex = rememberMessageIndexDragState()
    val controls = remember(panels, targets, sidebar, messageIndex, onOpenStickyNotes, focusManager, keyboard, insets) {
        ChatInteractions(panels, targets, sidebar, messageIndex, onOpenStickyNotes, focusManager, keyboard, insets)
    }
    val appContainer = remember(context) { (context.applicationContext as App).container }
    val zineStore = appContainer.zineStore
    val offlineAsrManager = appContainer.offlineAsrModelManager
    val stickerStore = appContainer.settingsStore
    val draftScope = key(composer, editId) { rememberCoroutineScope() }
    val lifecycleOwner = LocalLifecycleOwner.current
    // 消息使用设置中的云端合成音色，系统音色试听不影响这里。
    val speaker = rememberCloudSpeechOutput()
    val speechNotes = appContainer.speechNotes
    val speechActions = remember(vm, speaker, speechNotes) { ChatSpeechActions(vm, speaker, speechNotes) }
    val speechNoteIds = rememberSpeechNoteIds(vm, speaker, speechNotes)
    val voiceInput = rememberChatVoiceInput(vm, composer, editId, draftScope, appContainer, speaker)

    val callState = remember { ChatCallState() }
    val voiceCall = remember(callState, appContainer, controls, speaker, onVoiceChatOpenChange) {
        ChatVoiceCall(callState, appContainer, controls, speaker, onVoiceChatOpenChange)
    }
    val imageDrafts = remember { ChatImageDrafts() }
    val studio = remember(imageDrafts, vm, controls, onMediaPanelOpenChange) {
        ChatStudio(imageDrafts, vm, controls, onMediaPanelOpenChange)
    }
    val shareState = remember { ChatShareState() }
    val shareError = remember(shareState.activeShareSheet?.id) { mutableStateOf<String?>(null) }
    VoiceCallRequestEffect(voiceCall, openVoiceCallRequested, onVoiceCallRequestHandled)

    /** 附件相关的报错。与网络错误分开 —— 后者是 vm.banner，语义不同。 */
    val attachError = remember { mutableStateOf<String?>(null) }
    /** 粘贴链接即抓取正文：状态句柄下沉到输入区读取，ChatScreen 仅在提交拦截时按需读取 `.value`。 */
    val httpClient = appContainer.httpClient
    val fetchingWebUrlState = remember(draftScope) { mutableStateOf<String?>(null) }
    val draft = ChatScreenDraft(composerKey, composer, editId, draftScope, voiceInput, fetchingWebUrlState, attachError)
    val medicationGateOpen = remember { mutableStateOf(false) }
    ChatIncomingShareEffect(
        vm, draft, controls, shareState, incomingShare, onIncomingShareConsumed, mediaPanelOpen, onMediaPanelOpenChange,
    )
    val imageGeneration = appContainer.imageGenerationController.state.collectAsStateWithLifecycle()

    LaunchedEffect(composer) {
        targets.deleteTarget = null
        previews.viewingImage = null
        draft.attachError = null
        reviewState.reviewingChatSuggestions = false
        reviewState.noteProposalsDialogOpen = false
        sidebar.dismiss()
        controls.dismissBookmark(immediate = true)
        panels.close()
    }
    val reviews = rememberChatReviews(vm, reviewState)
    ChatDraftEffects(vm, composer, lifecycleOwner)

    val parentTabActive = LocalTabActive.current
    val overlayOpen = mediaPanelOpen || voiceChatOpen
    val chatLayerActive = parentTabActive && !overlayOpen

    /*
     * 返回键：**先收界面上的临时状态，最后才轮到退出 App**。
     *
     * 写在最后的优先级最高（`OnBackPressedDispatcher` 是后添加的先响应），
     * 所以顺序是：面板 < 修改输入 < 消息索引 < 便签板 < 纸片书签。
     * 仅在聊天层处于前台且未被抽屉 / 生图 / 语音 / 全屏便签页遮盖时启用（`chatLayerActive`）。
     */
    BackHandler(enabled = chatLayerActive && (panels.panel != InputPanelState.NONE || panels.pendingPanel != null)) {
        panels.close()
    }
    BackHandler(enabled = chatLayerActive && editId != null) { draft.cancelEdit(vm) }
    BackHandler(enabled = chatLayerActive && messageIndex.isOpen) { messageIndex.collapse() }
    BackHandler(enabled = chatLayerActive && sidebar.visible) { sidebar.dismiss() }
    BackHandler(enabled = chatLayerActive && targets.activeBookmark != null) { controls.dismissBookmark() }

    val scope = rememberCoroutineScope()
    val exports = rememberChatExportActions(vm, scope)
    val pickers = rememberChatAttachmentPickers(
        composer = composer,
        scope = scope,
        onNotice = { draft.attachError = it },
        onStickerImage = { previews.chatStickerTarget = it to "" },
        onAttachmentsAdded = { vm.flushComposer(it) },
        originalFilePolicy = vm::originalFilePolicy,
    )

    // 保留已落位会话的阅读位置。切换时 ID 先变，消息稍后才替换，不能只靠初始下标贴底。
    val conversationId = vm.currentConversationId
    val settledConversationId = rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberSaveable(conversationId, saver = LazyListState.Saver) {
        LazyListState(firstVisibleItemIndex = Int.MAX_VALUE)
    }

    val messageCount by remember(vm) { derivedStateOf { vm.messages.size } }
    val lastMessageId by remember(vm) { derivedStateOf { vm.messages.lastOrNull()?.id } }
    // 只在索引露出时取当前路径快照，拖动每帧和流式尾部更新都不重建。
    val indexVisible by remember(messageIndex) { derivedStateOf { messageIndex.revealed > 0f } }
    val messageIndexEntries = remember(indexVisible, vm.currentConversationId, vm.switching, vm.pathRevision, messageCount) {
        if (!indexVisible || vm.switching) emptyList()
        else Snapshot.withoutReadObservation { buildMessageIndexEntries(vm.messages) }
    }
    val speech = rememberChatSpeech(vm, speaker, speechNotes, speechActions, speechNoteIds, messageCount, lastMessageId)
    val assistant = com.simplechat.app.ui.common.rememberAssistantProfile()
    val viewport = rememberChatViewport(
        vm, scroll, listState, settledConversationId, messageCount, lastMessageId,
        overlayOpen, scrollToLatestRequested, onScrolledToLatest,
    )
    ChatInteractionEffects(vm, listState, controls, insets, chatLayerActive, composerFocused)

    val checkIn = ChatCheckInState(
        gate = medicationGateOpen,
        resume = rememberSaveable { mutableStateOf(false) },
        notice = remember(LocalMedicationPrivacy.current) { mutableStateOf<String?>(null) },
        success = remember { mutableStateOf(false) },
        rewardDay = remember { mutableStateOf<LocalDate?>(null) },
    )
    val send = rememberChatSubmission(vm, appContainer, draft, controls, scroll, scope, checkIn, onOpenSettingsAssistant)
    ChatPanelRouteEffects(controls, requestedPanelRoute, onRequestedPanelRouteConsumed, mediaPanelOpen)
    ChatMedicationGate(vm, checkIn, send)
    ChatEdgeSwipeSync(
        edgeSwipeState = effectiveEdgeSwipeState,
        composer = composer,
        editId = editId,
        fetchingWebUrlState = fetchingWebUrlState,
        composerFocused = composerFocused,
        voiceInput = voiceInput,
        panels = panels,
        sidebar = sidebar,
        targets = targets,
        previews = previews,
        shareState = shareState,
        reviewState = reviewState,
        vm = vm,
        checkIn = checkIn,
        callState = callState,
        insets = insets,
        messageIndex = messageIndex,
        chatLayerActive = chatLayerActive,
    )
    val latestMessageCount = rememberUpdatedState(messageCount)

    // 覆盖渲染生图面板 / 实时语音页：保持底层聊天树存活（跳过 measure/place 且挂 LocalTabActive=false），关闭时 0ms 瞬切回原位。
    Box(modifier = modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalTabActive provides chatLayerActive) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .layout { measurable, constraints ->
                        if (overlayOpen) {
                            layout(0, 0) {}
                        } else {
                            val placeable = measurable.measure(constraints)
                            layout(placeable.width, placeable.height) {
                                placeable.place(0, 0)
                            }
                        }
                    }
                    .paper(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                /*
                 * 消息区 + **浮在它上面的**输入区。
                 *
                 * 输入栏不占列表的位，而是盖在列表上方 —— 长文滚动时正文会从输入栏
                 * 底下穿过去，而不是被一道硬边界截断。列表底部用等高的 contentPadding
                 * 让出空间，最后一条仍然滚得出来。
                 */
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .widthIn(max = Space.ContentMaxWidth)
                        .fillMaxWidth()
                        .onGloballyPositioned { coords ->
                            insets.bounds.hostOriginHolder.origin = coords.boundsInRoot().topLeft
                            insets.bounds.hostHeightPxHolder[0] = coords.size.height
                            insets.bounds.hostWidthPx = coords.size.width
                        }
                        .messageIndexDrag(
                            state = messageIndex,
                            canOpen = {
                                ChatEdgeSwipePolicy.canOpenMessageIndexBySwipe(
                                    rootAllowsEdgeSwipe = effectiveEdgeSwipeState.rootAllowsEdgeSwipe,
                                    chatIdleForEdgeSwipe = effectiveEdgeSwipeState.chatIdleForEdgeSwipe,
                                    historyDrawerClosed = effectiveEdgeSwipeState.historyDrawerClosed,
                                    messageCount = if (vm.switching) 0 else latestMessageCount.value,
                                )
                            },
                        ),
                ) {
                    val viewportPadding = insets.padding(PaddingValues(top = insets.topBarPadding))
                    ChatScreenMessages(
                        vm, appContainer, draft, viewport, viewportPadding, insets, controls, previews,
                        studio, speech, send, assistantName = assistant.name,
                        focusReading = focusReading, onRememberText = onRememberText,
                    )
                    if (chatLayerActive) PageTurn(vm.newPages, Modifier.matchParentSize())

                    val atBottom by rememberIsAtBottom(listState)
                    ChatScreenHeader(
                        vm, appContainer, composer, viewport, controls, insets, checkIn, imageGeneration,
                        assistant, voiceCall, studio, settingsAssistantOpen,
                        navigation = ChatHeaderNavigation(
                            onOpenDrawer = onOpenDrawer,
                            onNewConversation = onNewConversation,
                            onOpenJournal = onOpenJournal,
                            onOpenZineIssue = onOpenZineIssue,
                            onOpenSettingsAssistant = onOpenSettingsAssistant,
                        ),
                    )
                    val onStatsChipPositioned = remember(insets) {
                        { rect: Rect -> insets.bounds.statsChipRectInRoot = rect }
                    }
                    val readingBookmark = if (conversationId != null && !viewport.replacingMessages && messageCount > 0) {
                        key(listState) {
                            rememberReadingBookmark(
                                conversationId = conversationId,
                                listState = listState,
                                vm = vm,
                                messageCount = messageCount,
                                detached = scroll.detached,
                                explicitNavigation = vm.messageJump != null || scrollToLatestRequested || scroll.pathRebuilding,
                                focusReading = focusReading,
                                speechNoteIds = speech.noteIds,
                                speakingId = speech.speaker.speakingId,
                                obstructed = insets.compactComposer.value || panels.panel != InputPanelState.NONE || draft.editId != null,
                                insets = insets,
                                onDetachChange = { scroll.detached = it },
                            )
                        }
                    } else null
                    // 握爪还原与松手收回期间暂缓「回到底部」，避免两者在右下角重叠
                    val backToBottomVisible = messageCount > 0 && scroll.detached && !atBottom &&
                        readingBookmark?.animating != true
                    ChatReadingControls(vm, viewport, insets, scope, backToBottomVisible)

                    ChatComposerDock(
                        controls = controls,
                        insets = insets,
                        behindComposer = {
                            if (readingBookmark != null) ReadingPositionBookmarkHost(readingBookmark, insets.bounds)
                        },
                    ) { composerModifier ->
                        ChatComposerArea(
                            compact = insets.compactComposer.value,
                            vm = vm,
                            speechConfiguration = {
                                if (speaker.needsConfiguration) {
                                    SpeechConfigurationBar(
                                        onConfigure = { speaker.consumeError(); onOpenSpeechSettings() },
                                        onClose = speaker::consumeError,
                                    )
                                }
                            },
                            composer = composer,
                            editId = draft.editId,
                            draftScope = draft.draftScope,
                            scope = scope,
                            panel = panels.panel,
                            onPanelChange = { next ->
                                if (next != InputPanelState.NONE) {
                                    controls.dismissBookmark()
                                    sidebar.dismiss()
                                }
                                panels.pendingPanel = null
                                panels.panel = next
                            },
                            onOpenPanel = controls::openPanel,
                            onOpenVoiceChat = { onVoiceChatOpenChange(true) },
                            onMediaPanelOpenChange = onMediaPanelOpenChange,
                            onOpenZineIssue = onOpenZineIssue,
                            imageToolNotice = previews.imageToolNotice,
                            onDismissImageToolNotice = { previews.imageToolNotice = null },
                            zineStore = zineStore,
                            memoryCheckIn = memoryCheckIn,
                            onMemoryCheckInDismissed = onMemoryCheckInDismissed,
                            medicationSaving = send.medicationCapture.saving,
                            onMedicationCheckIn = { send.medicationCapture.launch() },
                            medicationNotice = checkIn.medicationNotice,
                            onOpenMedicationReward = checkIn.capturedRewardDay?.let { day -> { onOpenMedicationReward(day) } },
                            onDismissMedicationNotice = { checkIn.medicationNotice = null },
                            attachError = draft.attachError,
                            onAttachError = { draft.attachError = it },
                            speechError = voiceInput.error,
                            onDismissSpeechError = voiceInput.dismissError,
                            stickerStore = stickerStore,
                            onPickCamera = pickers.camera,
                            onPickImage = pickers.image,
                            onPickFile = pickers.file,
                            onPickOriginal = pickers.original,
                            onPickSticker = send.pickSticker,
                            onCreateSticker = {
                                panels.panel = InputPanelState.NONE
                                pickers.sticker()
                            },
                            exportHint = exports.hint,
                            onExportMarkdown = exports.markdown,
                            onExportText = exports.text,
                            onExportJson = exports.json,
                            httpClient = httpClient,
                            fetchingWebUrlState = fetchingWebUrlState,
                            chatSuggestions = reviews.chatSuggestions,
                            stickyNotes = vm.stickyNotes,
                            pendingNoteProposals = reviews.noteProposals,
                            noteDeleteUndoBatch = vm.noteDeleteUndoBatch,
                            onConfirmStickyNoteProposals = reviews.confirmNotes,
                            onReviewStickyNoteProposals = { reviews.state.noteProposalsDialogOpen = true },
                            onDismissAllStickyNoteProposals = {
                                reviews.state.noteProposalsDialogOpen = false
                                vm.dismissAllStickyNoteProposals(reviews.noteProposals)
                            },
                            onUndoNoteDeleteBatch = vm::undoStickyNoteDeleteBatch,
                            onDismissNoteDeleteUndo = vm::dismissStickyNoteDeleteUndo,
                            voiceChatOpen = voiceChatOpen,
                            showActiveVoiceCallBar = voiceCall.isVoiceCallLive(),
                            onReviewChatSuggestions = { reviews.state.reviewingChatSuggestions = true },
                            onDismissReviewChatSuggestions = { reviews.state.reviewingChatSuggestions = false },
                            onOpenPendingAttachment = { spec, position ->
                                if (position == null) previews.viewingFile = spec to true
                                else previews.viewingImage = ChatImagePreview(
                                    composer.pending.value.filter { it.isImage }, position, fromDraft = true,
                                )
                            },
                            onCancelEdit = { draft.cancelEdit(vm) },
                            onRequestVoiceChat = voiceCall::requestVoiceChat,
                            voice = voiceInput.voice,
                            hasMicrophonePermission = voiceInput.hasMicrophonePermission,
                            onVoiceHoldStart = voiceInput.onHoldStart,
                            onVoiceHoldEnd = voiceInput.onHoldEnd,
                            onVoiceHoldCancel = voiceInput.onHoldCancel,
                            voiceSendSignal = voiceInput.sendSignal,
                            offlineAsrManager = offlineAsrManager,
                            offlineControl = voiceInput.offlineControl,
                            onManageModels = onManageModels,
                            onOpenSettingsAssistant = { initialPrompt ->
                                controls.dismissInput()
                                controls.dismissBookmark()
                                sidebar.dismiss()
                                panels.close()
                                onOpenSettingsAssistant(initialPrompt)
                            },
                            onTroubleshootError = onTroubleshootError,
                            onOpenGatewayKeys = onOpenGatewayKeys, onOpenNetworkRouting = onOpenNetworkRouting,
                            hasConnectivityRollback = hasConnectivityRollback,
                            onRollbackConnectivity = onRollbackConnectivity,
                            onSlashSettingActiveChange = { active ->
                                if (panels.slashSettingActive != active) panels.slashSettingActive = active
                            },
                            onStatsChipPositioned = onStatsChipPositioned,
                            onResumeReading = readingBookmark?.inlineAction,
                            onSend = send.onSendPressed,
                            modifier = composerModifier.onFocusChanged { focusState ->
                                if (composerFocused.value != focusState.hasFocus) {
                                    composerFocused.value = focusState.hasFocus
                                }
                            },
                        )
                    }
                    ChatNavigationOverlays(
                        vm, viewport, viewportPadding, controls, insets, scope, messageIndexEntries,
                        backToBottomVisible,
                    )
                }
            }
        }

        ChatMediaOverlay(
            vm, draft, conversations, controls, scroll, studio, voiceCall,
            mediaPanelOpen = mediaPanelOpen,
            voiceChatOpen = voiceChatOpen,
            locateStudioWatermark = locateStudioWatermark,
            onStudioWatermarkLocated = onStudioWatermarkLocated,
            onNewConversation = onNewConversation,
        )
    }

    if (!overlayOpen) {
        ChatAssistantDialogs(vm, assistant, panels, messageCount)
        ChatMessageDialogs(vm, appContainer, targets, scroll, reviews, onOpenMemory)
        ChatAttachmentDialogs(vm, appContainer, draft, previews, studio, scope, imageGeneration)
        ChatShareDialog(vm, draft, controls, shareState, shareError, checkIn, scroll, messageCount)
        ChatVoiceConfirmation(voiceCall)
        ChatDeleteConfirmation(vm, targets, scroll, listState)
    }
}

/**
 * 隔离监听输入态 / 面板 / 浮层 / 弹窗与消息索引展开度，仅在布尔结果翻转时写入
 * [ChatEdgeSwipeState]，确保逐字打字、键盘动画和索引跟手拖动全程零顶层重组。
 */
@Composable
private fun ChatEdgeSwipeSync(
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

/** 复制到系统剪贴板。用平台 API 而不是 Compose 的剪贴板封装 —— 后者近年改过两轮签名。 */
internal fun copyToClipboard(context: android.content.Context, text: String) {
    val manager = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
        as? android.content.ClipboardManager ?: return
    manager.setPrimaryClip(android.content.ClipData.newPlainText("message", text))
}
