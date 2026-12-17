package com.simplechat.app.ui.chat

import com.simplechat.app.ui.PageTurn
import androidx.activity.compose.BackHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutBoundsHolder
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutBounds
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.simplechat.app.BuildConfig
import com.simplechat.app.R
import com.simplechat.app.ui.BottomTabInsetState
import com.simplechat.app.ui.ImeSuppressedState
import com.simplechat.app.ui.LocalBottomTabInset
import com.simplechat.app.ui.LocalImeSuppressed
import com.simplechat.app.ui.LocalTabActive
import com.simplechat.app.ui.bottomInsetPadding
import com.simplechat.app.ui.effectiveBottomInsetPx
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.Res
import com.simplechat.app.data.userMessage
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.media.ClipToZineDialog
import com.simplechat.app.media.CrayonMarkupEditorDialog
import com.simplechat.app.media.ImageComposerDraft
import com.simplechat.app.media.ImageGeneration
import com.simplechat.app.media.MediaPanel
import com.simplechat.app.media.MintStickerDialog
import com.simplechat.app.media.SaveToVaultDialog
import com.simplechat.app.media.VaultCardKind
import com.simplechat.app.media.isSpeechEligible
import com.simplechat.app.media.rememberCloudSpeechOutput
import com.simplechat.app.media.VoiceChatScreen
import com.simplechat.app.system.ExternalShareParser
import com.simplechat.app.system.PreparedExternalShare
import com.simplechat.app.system.ShareOrigin
import com.simplechat.app.system.ShareQuickAction
import com.simplechat.app.ui.common.ReadAloudEnabled
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.ComposerBottomFade
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.dismissKeyboardOnTouch
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.saveable.rememberSaveable
import com.simplechat.app.medication.LocalMedicationPrivacy
import com.simplechat.app.medication.MedicationCaptureResult
import com.simplechat.app.medication.MedicationGateDialog
import com.simplechat.app.medication.message
import com.simplechat.app.medication.rememberMedicationCapture
import com.simplechat.app.memory.MemoryCheckInLaunch
import com.simplechat.app.memory.MemoryReminderScheduler
import com.simplechat.app.net.MemoryMutation
import com.simplechat.app.settings.assistant.SettingsTriggerParser
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.zine.rememberJournalEntry
import com.simplechat.app.ui.guide.GuidePortraitOverride
import com.simplechat.app.ui.guide.GuidePose
import androidx.compose.material3.CircularProgressIndicator
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.fillMaxHeight

/** 与侧栏收起同时淡入，慢加载才显示进度。 */
private const val SwitchFadeInMs = 100
private const val SpinnerDelayMs = 120L

/** 只给沿同一分支追加的一两条消息播入场，不在翻历史或第一次挂载时播放。 */
internal class MessageArrivals {
    private var initialized = false
    private var switching = false
    private var conversation: String? = null
    private var previousCount = 0
    private var previousTail: String? = null

    fun update(id: String?, loading: Boolean, count: Int, tail: String?, idAt: (Int) -> String): Set<String> {
        val samePath = id == conversation || (conversation == null && previousCount == 0)
        val fresh = if (initialized && !loading && !switching && samePath && count - previousCount in 1..2 &&
            (previousCount == 0 || idAt(previousCount - 1) == previousTail)
        ) {
            (previousCount until count).mapTo(mutableSetOf(), idAt)
        } else emptySet()
        initialized = true
        switching = loading
        conversation = id
        previousCount = count
        previousTail = tail
        return fresh
    }
}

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
    /** 设置助手弹层是否打开：打开或正在输入 /setting 时顶栏阿烈自动戴上工程帽。 */
    settingsAssistantOpen: Boolean = false,
    /** 打开全屏便签板管理页（支持聚焦到指定便签或直接拉起新建编辑器）。 */
    onOpenStickyNotes: ((focusNoteId: String?, openNew: Boolean) -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    val context = LocalContext.current

    var panel by remember { mutableStateOf(InputPanelState.NONE) }
    var pendingPanel by remember { mutableStateOf<InputPanelState?>(null) }
    var slashSettingActive by remember { mutableStateOf(false) }
    val composerKey = vm.currentConversationId.orEmpty()
    val composer = remember(vm, composerKey) { vm.composerFor(composerKey) }
    val stickerStore = remember(context) { (context.applicationContext as App).container.settingsStore }
    var deleteTarget by remember { mutableStateOf<UiMessage?>(null) }

    /** 仅保留内部草稿编辑状态以兼容既有测试，UI 编辑入口已移除。 */
    val editId by remember(composer) { derivedStateOf { composer.editing.value?.id } }
    var activeBookmark by remember { mutableStateOf<MessageBookmarkRequest?>(null) }
    var immediateBookmarkDismiss by remember { mutableStateOf(false) }
    fun dismissBookmark(immediate: Boolean = false) {
        if (immediate) immediateBookmarkDismiss = true
        else if (activeBookmark != null) immediateBookmarkDismiss = false
        if (activeBookmark != null) activeBookmark = null
    }
    val hostOriginHolder = remember { HostOriginHolder() }
    val hostHeightPxHolder = remember { intArrayOf(0) }
    val fabBoundsHolder = remember { AnchorBoundsHolder() }
    val readingResumeBoundsHolder = remember { AnchorBoundsHolder() }
    val backToBottomCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val readingResumeCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val sidebar = rememberStickyNoteSidebar(composerKey, vm.noteBoardQuietPeriod)
    var noteProposalsDialogOpen by remember { mutableStateOf(false) }
    var referenceTarget by remember { mutableStateOf<com.simplechat.app.net.LocalReference?>(null) }
    var mutationTarget by remember { mutableStateOf<MemoryMutation?>(null) }
    var reviewingChatSuggestions by remember { mutableStateOf(false) }
    var rewriteModelTarget by remember { mutableStateOf<UiMessage?>(null) }
    // 引用跳转：打开被引用的会话后滚到那条消息，并让它的气泡闪一圈（demo `.bub.hl`）
    val jumpTarget = vm.messageJump
    var highlightId by remember { mutableStateOf<String?>(null) }

    val imageDrafts = remember { mutableStateMapOf<String, ImageComposerDraft>() }
    val deletedHistoryImagePaths = remember { mutableSetOf<String>() }
    val appContainer = remember(context) { (context.applicationContext as App).container }
    val zineStore = appContainer.zineStore
    val offlineAsrManager = appContainer.offlineAsrModelManager
    fun isVoiceCallLive(): Boolean =
        appContainer.isVoiceCallSessionInitialized && appContainer.voiceCallSession.isLiveCall
    val draftScope = key(composer, editId) { rememberCoroutineScope() }
    val lifecycleOwner = LocalLifecycleOwner.current
    // 音色来自设置：设置里换一个，回到对话页立即生效（见 SpeechOutput 的 applyVoice）
    val speaker = rememberCloudSpeechOutput()
    val voiceInput = rememberChatVoiceInput(vm, composer, editId, draftScope, appContainer, speaker)
    var startNewCallOnEntry by remember { mutableStateOf(false) }
    var voiceCallConfirmOpen by remember { mutableStateOf(false) }
    var activeShareSheet by remember { mutableStateOf<PreparedExternalShare?>(null) }
    var submittingShareId by remember { mutableStateOf<String?>(null) }
    var shareSubmitError by remember(activeShareSheet?.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(openVoiceCallRequested) {
        if (openVoiceCallRequested) {
            voiceCallConfirmOpen = false
            if (isVoiceCallLive()) {
                startNewCallOnEntry = false
                onVoiceChatOpenChange(true)
            }
            onVoiceCallRequestHandled()
        }
    }

    /** 附件相关的报错。与网络错误分开 —— 后者是 vm.banner，语义不同。 */
    var attachError by remember { mutableStateOf<String?>(null) }

    /** 粘贴链接即抓取正文：状态句柄下沉到输入区读取，ChatScreen 仅在提交拦截时按需读取 `.value`。 */
    val httpClient = appContainer.httpClient
    val fetchingWebUrlState = remember(draftScope) { mutableStateOf<String?>(null) }

    fun openVoiceChat() {
        speaker.stop()
        startNewCallOnEntry = !isVoiceCallLive()
        onVoiceChatOpenChange(true)
    }

    fun closeVoiceChat() {
        onVoiceChatOpenChange(false)
        startNewCallOnEntry = false
    }

    fun requestVoiceChat() {
        focusManager.clearFocus()
        keyboard?.hide()
        dismissBookmark()
        sidebar.dismiss()
        pendingPanel = null
        panel = InputPanelState.NONE
        if (isVoiceCallLive()) {
            onVoiceChatOpenChange(true)
        } else {
            voiceCallConfirmOpen = true
        }
    }

    fun applyShareToComposer(share: PreparedExternalShare, startNewChat: Boolean) {
        if (startNewChat) {
            vm.insertSharedContentIntoNewChat(share.text, share.attachments)
        } else {
            vm.insertSharedContent(composer, share.text, share.attachments)
        }
        if (share.notes.isNotEmpty()) {
            attachError = share.notes.joinToString("\n")
        }
    }

    var medicationGateOpen by remember { mutableStateOf(false) }
    fun quickAskShare(share: PreparedExternalShare, action: ShareQuickAction, startNewChat: Boolean) {
        val prefix = when (action) {
            ShareQuickAction.EXPLAIN -> Res.get(R.string.share_prompt_explain)
            ShareQuickAction.TRANSLATE -> Res.get(R.string.share_prompt_translate)
            ShareQuickAction.SUMMARIZE -> Res.get(R.string.share_prompt_summarize)
        }
        val prompt = ExternalShareParser.buildQuickPrompt(action, share.text, prefix)
        if (share.notes.isNotEmpty()) {
            attachError = share.notes.joinToString("\n")
        }
        dismissBookmark()
        sidebar.dismiss()
        pendingPanel = null
        panel = InputPanelState.NONE
        if (vm.shouldHoldForMedication()) {
            applyShareToComposer(share.copy(text = prompt), startNewChat)
            medicationGateOpen = true
            activeShareSheet = null
            return
        }
        if (submittingShareId == share.id) return
        submittingShareId = share.id
        shareSubmitError = null
        vm.sendFromShare(
            prompt = prompt,
            attachments = share.attachments,
            startNewChat = startNewChat,
            onStored = {
                if (submittingShareId == share.id) submittingShareId = null
                if (activeShareSheet?.id == share.id) activeShareSheet = null
            },
            onFailure = { error ->
                if (submittingShareId == share.id) submittingShareId = null
                if (activeShareSheet?.id == share.id) shareSubmitError = error
            },
        )
    }

    LaunchedEffect(incomingShare?.id, composer) {
        val share = incomingShare ?: return@LaunchedEffect
        snapshotFlow { composer.loaded }.first { it }
        dismissBookmark(immediate = true)
        sidebar.dismiss()
        pendingPanel = null
        panel = InputPanelState.NONE
        if (mediaPanelOpen) onMediaPanelOpenChange(false)
        if (share.isEmpty) {
            attachError = share.notes.firstOrNull() ?: Res.get(R.string.attach_read_failed)
        } else if (share.origin == ShareOrigin.SHARE &&
            vm.currentConversationId == null &&
            vm.messages.isEmpty() &&
            composer.input.value.isEmpty() &&
            composer.editing.value == null &&
            composer.pending.value.isEmpty()
        ) {
            applyShareToComposer(share, startNewChat = false)
        } else {
            activeShareSheet = share
        }
        onIncomingShareConsumed()
    }

    // 以页码记录点开的图，同一张原图重复出现时仍能定位到用户选中的那一张。
    var viewingFile by remember(composer) { mutableStateOf<Pair<Attachment, Boolean>?>(null) }
    var viewingImage by remember(composer) { mutableStateOf<ChatImagePreview?>(null) }
    val imageGenState by appContainer.imageGenerationController.state.collectAsStateWithLifecycle()
    var chatMarkupTarget by remember(composer) { mutableStateOf<Pair<ImageGeneration?, Attachment>?>(null) }
    var chatStickerTarget by remember(composer) { mutableStateOf<Pair<Attachment, String>?>(null) }
    var chatZineTarget by remember(composer) { mutableStateOf<Pair<Attachment, String>?>(null) }
    var chatVaultTarget by remember(composer) { mutableStateOf<Pair<Attachment, String>?>(null) }
    var imageToolNotice by remember(composer) { mutableStateOf<String?>(null) }
    fun findImageRecord(att: Attachment): ImageGeneration? =
        imageGenState.records.lastOrNull { it.image == att || (it.image?.path != null && it.image.path == att.path) }
            ?: vm.messages.lastOrNull { it.attachments.any { a -> a == att || (a.path != null && a.path == att.path) } }?.imageGeneration

    LaunchedEffect(composer) {
        deleteTarget = null
        viewingImage = null
        attachError = null
        reviewingChatSuggestions = false
        noteProposalsDialogOpen = false
        sidebar.dismiss()
        dismissBookmark(immediate = true)
        pendingPanel = null
        panel = InputPanelState.NONE
    }
    val chatSuggestions = vm.pendingMemorySuggestions
    LaunchedEffect(chatSuggestions.isEmpty()) {
        if (chatSuggestions.isEmpty()) reviewingChatSuggestions = false
    }
    val noteProposals = vm.pendingNoteProposals
    LaunchedEffect(noteProposals.isEmpty()) {
        if (noteProposals.isEmpty()) noteProposalsDialogOpen = false
    }

    ChatDraftEffects(vm, composer, lifecycleOwner)

    /** 收起「修改输入」并还原编辑前的草稿。 */
    fun cancelEdit() {
        val edited = composer.pending.value
        composer.editing.value = null
        composer.input.value = composer.beforeEdit.value
        composer.pending.value = composer.beforeEditAttachments.value
        composer.beforeEditAttachments.value = emptyList()
        if (edited.any(Attachment::isOriginal)) vm.flushComposer(composer, edited)
    }

    val parentTabActive = LocalTabActive.current
    val overlayOpen = mediaPanelOpen || voiceChatOpen
    val chatLayerActive = parentTabActive && !overlayOpen
    if (chatLayerActive) vm.pendingSticker?.let { proposal ->
        key(proposal.id) {
            StickerConfirmationDialog(
                proposal = proposal,
                submitting = vm.isSubmittingImage,
                onConfirm = { vm.confirmPendingImageProposal(proposal.replyMessageId) },
                onDismiss = { vm.dismissPendingImageProposal(proposal.replyMessageId) },
            )
        }
    }

    /*
     * 返回键：**先收界面上的临时状态，最后才轮到退出 App**。
     *
     * 写在最后的优先级最高（`OnBackPressedDispatcher` 是后添加的先响应），
     * 所以顺序是：面板 < 修改输入 < 消息索引 < 便签板 < 纸片书签。
     * 仅在聊天层处于前台且未被抽屉 / 生图 / 语音 / 全屏便签页遮盖时启用（`chatLayerActive`）。
     */
    /** 消息索引的手势状态（§34）—— 左滑跟手，从右侧滑出。 */
    val messageIndex = rememberMessageIndexDragState()
    BackHandler(enabled = chatLayerActive && (panel != InputPanelState.NONE || pendingPanel != null)) {
        pendingPanel = null
        panel = InputPanelState.NONE
    }
    BackHandler(enabled = chatLayerActive && editId != null) { cancelEdit() }
    BackHandler(enabled = chatLayerActive && messageIndex.isOpen) { messageIndex.collapse() }
    BackHandler(enabled = chatLayerActive && sidebar.visible) { sidebar.dismiss() }
    BackHandler(enabled = chatLayerActive && activeBookmark != null) { dismissBookmark() }

    val scope = rememberCoroutineScope()
    val exports = rememberChatExportActions(vm, scope)
    val pickers = rememberChatAttachmentPickers(
        composer = composer,
        scope = scope,
        onNotice = { attachError = it },
        onStickerImage = { chatStickerTarget = it to "" },
        onAttachmentsAdded = { vm.flushComposer(it) },
        originalFilePolicy = vm::originalFilePolicy,
    )

    // 保留已落位会话的阅读位置。切换时 ID 先变，消息稍后才替换，不能只靠初始下标贴底。
    val conversationId = vm.currentConversationId
    var settledConversationId by rememberSaveable { mutableStateOf<String?>(null) }
    val switchingConversation by remember(vm) {
        derivedStateOf { vm.currentConversationId != settledConversationId }
    }
    val listState = rememberSaveable(conversationId, saver = LazyListState.Saver) {
        LazyListState(firstVisibleItemIndex = Int.MAX_VALUE)
    }

    /*
     * 消息索引的内容（§34.3）—— **快照**：只在会话或条数变化时重建，不在流式期间
     * 反复重算（§34.5）。预览文本在这里算完，别在组合里现算（每次重组跑一遍
     * `take(N)` 是白烧）。
     */
    val messageCount by remember(vm) { derivedStateOf { vm.messages.size } }
    val lastMessageId by remember(vm) { derivedStateOf { vm.messages.lastOrNull()?.id } }
    val arrivals = remember(vm) { MessageArrivals() }
    val freshIds = remember(vm.currentConversationId, vm.switching, messageCount, lastMessageId) {
        androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation {
            arrivals.update(vm.currentConversationId, vm.switching, messageCount, lastMessageId) { vm.messages[it].id }
        }
    }
    val messageIndexEntries = remember(vm.currentConversationId, vm.switching, vm.pathRevision, messageCount) {
        if (vm.switching) emptyList() else Snapshot.withoutReadObservation { buildMessageIndexEntries(vm.messages) }
    }
    val speechClockNowState = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            speechClockNowState.longValue = System.currentTimeMillis()
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                speechClockNowState.longValue = System.currentTimeMillis()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(vm.currentConversationId, vm.pathRevision, messageCount, lastMessageId) {
        speechClockNowState.longValue = System.currentTimeMillis()
    }
    val canSpeakMessage = remember(speechClockNowState) {
        { message: UiMessage -> isSpeechEligible(message.createdAt, speechClockNowState.longValue) }
    }

    val density = LocalDensity.current
    val bottomTabInset = LocalBottomTabInset.current
    val imeSuppressed = LocalImeSuppressed.current
    val navBarInsets = WindowInsets.navigationBars
    val imeInsets = WindowInsets.ime
    val composerInset = remember { ComposerInsetState() }
    val showComposerFade by remember(composerInset) { derivedStateOf { composerInset.contentHeightPx > 0 } }
    /** 顶栏实测高度（含状态栏）—— 顶栏浮在列表上面，列表顶部同样让出这一截。 */
    var topBarHeight by remember { mutableIntStateOf(0) }
    val topBarPadding = with(density) { topBarHeight.toDp() }
    val config = LocalConfiguration.current
    val landscape = config.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val screenHeightPx = with(density) { config.screenHeightDp.dp.roundToPx() }
    val compactComposer = remember(landscape, screenHeightPx, density, imeInsets, imeSuppressed) {
        derivedStateOf {
            val imeHeight = if (imeSuppressed.suppressed) 0 else imeInsets.getBottom(density)
            needsCompactChatComposer(
                landscape, screenHeightPx, imeHeight, topBarHeight, with(density) { 120.dp.roundToPx() },
            )
        }
    }
    val compactedMessageCount by remember(vm) {
        derivedStateOf { vm.contextStats.compactedMessageCount }
    }
    val assistant = com.simplechat.app.ui.common.rememberAssistantProfile()
    var assistantCardOpen by remember { mutableStateOf(false) }
    var assistantEditOpen by remember { mutableStateOf(false) }

    /** 分支重建时保留的下标、行末位置和旧高度。 */
    var pathAnchor by remember { mutableStateOf<Triple<Int, Int, Int>?>(null) }

    // 进度只覆盖实际加载，不计入淡入时间。新会话重新开始计时。
    val loadingConversation = switchingConversation && vm.switching
    var showLoading by remember(conversationId, loadingConversation) { mutableStateOf(false) }
    LaunchedEffect(conversationId, loadingConversation) {
        if (loadingConversation) {
            delay(SpinnerDelayMs)
            showLoading = true
        }
    }

    /**
     * 路径正在重建 —— 用它挡住"追加新消息就跟随到底部"。
     *
     * 这些操作会重建整条路径（旧分支的下游让位给新分支的），**条数可能变**；
     * 但那不是"来了新消息"。重建后由下面那个 `SideEffect` 把视口摆到列表末尾
     * （= 操作栏），不需要跟底逻辑再插一脚。
     */
    var pathRebuilding by remember { mutableStateOf(false) }

    var detached by remember { mutableStateOf(false) }
    LaunchedEffect(scrollToLatestRequested) {
        if (scrollToLatestRequested) {
            detached = false
            listState.scrollToBottom()
            onScrolledToLatest()
        }
    }

    /*
     * 「别跟底」的状态。
     *
     * 置位（谁要求别跟）有三个来源：
     *   ① 手指把视口拖离底部（`DragInteraction.Start`）
     *   ② 切版本 / 删除的锚点（`anchorOnPathChange`）—— 用户在看某一条，不在等新内容
     *   ③ 展开 / 收起折叠块（`onFoldToggle`）—— 同理，视口要留在被他点的那一行上
     *
     * ⚠️ **解禁不能写成"只要在底部就清掉"**（本版一度就是那样，是真 bug）。
     * ②③ 都发生在**贴底**的状态下，而布局要下一帧才落定 —— 设完标记的那一帧
     * `isAtBottom()` 仍然为真，"在底部就清"会把刚设的标记当场撤销，
     * 跟底随即把视口拽回列表末尾。实测现象就是**切中间那条的分支又跑到最底下**。
     *
     * 所以解禁只有三条**明确**的路：
     *   ① 用户的手势（含惯性）**停稳后落在底部** → 他回来了，继续跟
     *   ② 点「回到底部」（见下面那个按钮）
     *   ③ 发消息 / 重新生成 / 重试 / 编辑重发 / 新对话 ——"我要看新的"
     *
     * ⚠️ 判据也不能是下标：追加那一刻下标会整体后移，会把"本来贴着底"误判成"离开了"。
     *
     * 仅手势拖动会产生 DragInteraction，程序定位不能解除阅读锚点。
     */
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> detached = true
                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    // 等这一次手势（含惯性滑动）彻底停下，再看落点是不是底部
                    snapshotFlow { listState.isScrollInProgress }.first { !it }
                    if (listState.isAtBottom()) detached = false
                }
                else -> Unit
            }
        }
    }

    fun followingTail() = !detached && !pathRebuilding && !switchingConversation &&
        !vm.switching && !listState.isScrollInProgress

    val anchorStreamBatch = remember(listState, vm) {
        { if (followingTail()) listState.requestBottomForMeasure(vm.messages.lastIndex) }
    }

    // Independent size changes, e.g. an image resolving, also need a single bottom correction.
    LaunchedEffect(listState) {
        snapshotFlow { followingTail() && listState.canScrollForward }.collect { needsAnchor ->
            if (needsAnchor && followingTail()) listState.scrollToBottom()
        }
    }

    ChatMarkdownWarmup(vm, listState)

    /** 追加新消息后跟到底部（用户没离开时）。 */
    val replacingMessages = switchingConversation || vm.switching
    LaunchedEffect(messageCount) {
        if (replacingMessages || jumpTarget != null) return@LaunchedEffect
        if (detached) return@LaunchedEffect
        /*
         * ⚠️ **路径重建不是"来了新消息"。**
         *
         * 切版本 / 重新生成 / 编辑并重发 / 重试都会重建整条路径（旧分支的下游
         * 让位给新分支的），条数因此可能变 —— 但用户是在看/对比某一条，
         * 不是在等新内容。跟底会把他从那里甩走。
         *
         * 这个 effect 声明在下面那个"摆回锚点"的 effect **之前**，所以先跑，
         * 也就能先看到这个标记（两个 effect 在同一帧按声明顺序启动）。
         */
        if (pathRebuilding) return@LaunchedEffect
        listState.scrollToBottom()
    }

    /*
     * 路径重建后**停在原处**。
     *
     * 锚是**正序下标**（位置，不是身份）：重建后那条消息（或顶替它的那条）仍在
     * 同一个位置上 —— 切版本换的是同父的兄弟、重新生成加的是兄弟、编辑重发同理、
     * 删除则由下面那条顶上，深度都不变，它前面的那些一条没动。
     * 所以只需用**新的** size 折算成倒序下标。
     *
     * ⚠️ **必须和重建落在同一帧。** 用 `SideEffect`（组合之后、布局之前跑）
     * + `requestScrollToItem`（同一次测量里生效），而不是
     * `LaunchedEffect` + `scrollToItem`（要等下一帧）。这与键盘补偿是同一个坑，
     * 两处都用 SideEffect 在测量之前判断锚点。
     *
     * 晚一帧为什么会"乱飞"：重建后条数往往变小（切版本会把旧分支的下游整段丢掉），
     * 而 LazyList 记的是**旧的倒序下标** —— 条数一变，那个下标已经不是这条消息了
     * （被切的那条会整体前移）。于是先按错的下标画出一帧、下一帧才被拉回来，
     * 看起来就是"窜一下 / 乱飞"。同一帧摆回去，这一帧压根不会被画出来。
     */
    val pathRev = vm.pathRevision
    val appliedPathRev = remember { intArrayOf(vm.pathRevision) }
    SideEffect {
        if (pathRev == appliedPathRev[0]) return@SideEffect
        appliedPathRev[0] = pathRev
        val anchor = pathAnchor
        if (anchor == null || vm.messages.isEmpty()) return@SideEffect
        val (target, endY, oldHeight) = anchor
        /*
         * **同一帧**先摆一次：用**旧高度**算偏移，让目标的末尾回到它原来的 y。
         *
         * ⚠️ 只在**目标顶边本来就在视口之上**时才能这么算：
         * `oldHeight - endY` 正是"顶边在视口上方多少"。目标比视口**短**时
         * （顶边本来就在屏上）这个值是**负**的 —— 而 `requestScrollToItem`
         * 只能表达"顶边在视口上方"，表达不了"在视口下方"。硬夹成 0 会退化成
         * "把顶边贴到视口顶边" = 往上跳。那种情况交给下面的相对修正。
         */
        val safe = target.coerceIn(0, vm.messages.size - 1)
        /*
         * ★ 第一帧只求**不越界**：把目标的顶边贴到视口顶边。
         *
         * 不能用"旧高度"去估偏移 —— 新版本比旧的短很多时，那个偏移会让目标
         * **整个跑到视口之上**，LazyList 只能钳到后面的条目上
         * （实测：请求 (7, 23658) 之后视口落到 item 8；`n` 还从 8 变 10 ——
         * 切到的兄弟版本自带下游）。
         *
         * 精确位置交给下面的修正 —— 那时才能读到目标的**新高度**。
         */
        listState.requestScrollToItem(safe, 0)
    }

    /*
     * `pathRebuilding` 的复位单独留在这里，而**不是**放进上面的 SideEffect。
     *
     * 上面那个"条数变化就跟到底部"的 effect 声明在前、同一帧先跑，
     * 它要靠 `pathRebuilding == true` 来跳过跟底。`SideEffect` 在应用阶段、
     * `LaunchedEffect` 在下一帧 —— 若在 SideEffect 里就把标记清掉，
     * 等 size effect 醒来时它已经是 false，于是又跟了一次底。
     */
    LaunchedEffect(vm.pathRevision) {
        pathRebuilding = false
        /*
         * ★ 路径重建的**精确修正**：新高度要等重建后那一帧的布局才知道，
         * 而 `SideEffect` 在布局**之前**跑 —— 同一帧只能用旧高度估。
         * 这里拿到新高度后把目标的末尾摆回它原来的 y。跑两帧，第二帧兜底。
         */
        val anchor = pathAnchor ?: return@LaunchedEffect
        val (target, endY, _) = anchor
        repeat(3) {
            withFrameNanos { }
            val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target }
            if (info == null) {
                /*
                 * ★ 目标**完全不在视口里** —— 上一版就卡在这：第一帧的偏移越界，
                 * 视口落到了后面的条目上，修正从"可见条目"里找不到目标，
                 * 直接放弃，于是永远停在错的位置。
                 *
                 * 先把它拉进视口（顶边贴视口顶边），下一轮就能读到它的新高度。
                 */
                listState.scrollToItem(target, 0)
                return@repeat
            }
            val offset = (info.size - endY).coerceAtLeast(0)
            listState.scrollToItem(target, offset)
        }
    }

    // 在首次测量前定位到目标行。用超大 scrollBy 追到底会让 LazyColumn 测量所有中间行。
    val dissolve = remember(listState) {
        Animatable(if (switchingConversation && conversationId != null) 0f else 1f)
    }
    val dissolving by remember(dissolve) { derivedStateOf { dissolve.value < 0.999f } }
    if (switchingConversation && !vm.switching) {
        val target = jumpTarget?.takeIf { it.conversationId == conversationId }
        val targetIndex = target?.let { jump -> vm.messages.indexOfFirst { it.id == jump.messageId } } ?: -1
        SideEffect {
            pathAnchor = null
            pathRebuilding = false
            detached = targetIndex >= 0
            if (targetIndex >= 0) listState.requestScrollToItem(targetIndex)
            else listState.requestBottomForMeasure(messageCount - 1)
        }
    }
    val motionEnabled = rememberMotionEnabled()
    LaunchedEffect(dissolve, loadingConversation) {
        if (loadingConversation) return@LaunchedEffect
        if (switchingConversation) settledConversationId = conversationId
        if (dissolve.value == 1f) return@LaunchedEffect
        if (motionEnabled) dissolve.animateTo(1f, tween(SwitchFadeInMs, easing = MotionEasing))
        else dissolve.snapTo(1f)
    }

    // 搜索结果与正文引用共用同一个气泡高亮，等待会话和分支加载完成。
    LaunchedEffect(jumpTarget) {
        val target = jumpTarget ?: return@LaunchedEffect
        try {
            snapshotFlow {
                vm.currentConversationId == target.conversationId && !vm.switching && !switchingConversation
            }.first { it }
            val index = vm.messages.indexOfFirst { it.id == target.messageId }
            if (index < 0) return@LaunchedEffect
            detached = true
            listState.animateScrollToItem(index)
            highlightId = target.messageId
            delay(1900)
        } finally {
            highlightId = null
            vm.finishMessageJump(target)
        }
    }

    /** 收起键盘与焦点。 */
    fun dismissInput() {
        focusManager.clearFocus()
        keyboard?.hide()
    }

    fun openStickyNotesManage(focusNoteId: String? = null, openNew: Boolean = false) {
        val open = onOpenStickyNotes ?: return
        dismissInput()
        pendingPanel = null
        panel = InputPanelState.NONE
        dismissBookmark()
        messageIndex.collapse()
        sidebar.interact()
        sidebar.dismiss()
        open(focusNoteId, openNew)
    }

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) dismissBookmark()
        }
    }
    LaunchedEffect(vm.currentConversationId, vm.switching) {
        dismissBookmark(immediate = true)
        sidebar.dismiss()
    }
    LaunchedEffect(vm.isStreaming, vm.pathRevision) {
        dismissBookmark(immediate = true)
    }
    LaunchedEffect(imeInsets, imeSuppressed, density) {
        snapshotFlow {
            val imePx = if (imeSuppressed.suppressed) 0 else imeInsets.getBottom(density)
            imePx > 0
        }.distinctUntilChanged().collect { imeOpen ->
            if (imeOpen) dismissBookmark()
        }
    }
    LaunchedEffect(messageIndex) {
        snapshotFlow { messageIndex.isOpen || messageIndex.revealed > 0f }
            .distinctUntilChanged()
            .collect { indexActive ->
                if (indexActive) {
                    dismissBookmark()
                    sidebar.dismiss()
                    pendingPanel = null
                    panel = InputPanelState.NONE
                    dismissInput()
                }
            }
    }
    LaunchedEffect(chatLayerActive) {
        if (!chatLayerActive) {
            dismissBookmark(immediate = true)
            sidebar.dismiss()
        }
    }
    val noteBoardRevealEvent = vm.noteBoardRevealEvent
    val sidebarAllowed = !vm.currentConversationMemoryPaused && vm.settings.mode != ConversationMode.ROLEPLAY
    LaunchedEffect(noteBoardRevealEvent?.eventId, chatLayerActive, sidebarAllowed) {
        if (!sidebarAllowed) {
            sidebar.dismiss()
            noteBoardRevealEvent?.let { vm.consumeNoteBoardReveal(it.eventId) }
            return@LaunchedEffect
        }
        val event = noteBoardRevealEvent ?: return@LaunchedEffect
        if (!chatLayerActive) return@LaunchedEffect
        val wasOpen = sidebar.visible
        if (sidebar.accept(event, android.os.SystemClock.elapsedRealtime()) && !wasOpen) {
            pendingPanel = null
            panel = InputPanelState.NONE
            dismissBookmark()
            messageIndex.collapse()
        }
        vm.consumeNoteBoardReveal(event.eventId)
    }

    /**
     * 记下**路径重建后要回到的位置**。只给「切版本 / 删除」用。
     *
     * 锚的是"**目标的下一条**"，目的是让目标的**操作栏（条目末尾）留在屏上** ——
     * 见函数体里的说明。
     *
     * 其余三个动作（重新生成 / 重试 / 编辑并重发）**一律不锚**：
     * 它们把这条换成一条**空的**流式回复，高度会先塌到十几像素
     * （实测 18355px → 12px），"原来的阅读位置"在新内容里根本不存在 ——
     * 硬锚只会把视口钳到内容末尾（往上跳）。而且用户按它们就是想看新回复，
     * 跟到底部才对。见各自调用点的说明。
     */
    fun anchorOnPathChange(message: UiMessage) {
        /*
         * ★ **锚点 = 发生操作那个操作栏在屏上的位置。**
         *
         * 用户对"在底部"的定义就是**操作栏可见**，而操作栏
         * （`‹ n/m › 📋 🔄 ✏️ 🗑`）就在条目**末尾**。所以这里记下
         * "目标末尾现在在屏上的 y"，重建后摆回原处。
         *
         * ⚠️ **不能锚"列表末尾"**：树模型下切到的兄弟版本**可能自己带着下游**
         * （在那个分支里继续聊过），目标就不一定是最后一条 —— 锚列表末尾会跳到
         * **对话末尾**，又是"乱跑"。
         *
         * ⚠️ **不能锚"目标的下一条"**：下游被丢掉时那条不存在，`coerceIn` 会把
         * 锚点夹回目标自己 → 视口被摆到目标的**顶边** → 超长消息"乱跑到很上面"。
         *
         * 只有"目标的末尾在屏上的 y"这一件事，对上面两种情况都成立。
         */
        val target = vm.messages.indexOfFirst { m -> m.id == message.id }
        val entry = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target }
        pathAnchor = if (target >= 0 && entry != null) {
            Triple(target, entry.offset + entry.size, entry.size)
        } else {
            null
        }
        pathRebuilding = true
        /*
         * ★ **必须摘掉自动跟随**（`detached`）。
         *
         * 跟底循环的目标是**列表末尾**。目标不是最后一条时（树模型下切到的
         * 兄弟版本可能自带下游），两者方向不一致 —— 跟底会把刚钉好的操作栏
         * 又拽到**对话末尾**。实测现象就是"切中间那条 → 跳到很下面"。
         *
         * 最后一条永远暴露不了这个问题（它的末尾就是列表末尾），所以只拿
         * 最后一条验证会漏掉。回到「回到底部」按钮再点一下即恢复跟随。
         */
        detached = true
    }

    /**
     * 「保存并发送」。
     *
     * **不需要二次确认**：树模型下旧的那条（连同它整棵子树）原样留在旧分支里，
     * 一条都不会丢。想回到旧分支，切一下版本就行。
     */
    fun requestResend(target: UiMessage, text: String, attachments: List<Attachment>, onStored: () -> Unit) {
        // 编辑并重发 = 从这条起重建路径，下游换成一条空的流式回复 → 同「重新生成」，不锚
        detached = false
        vm.editMessage(target, text, resend = true, attachments = attachments, onStored = onStored)
    }

    /** 键盘展开时切面板先等键盘回落过阈值再接棒展开，避免 ime + panel 叠加把输入栏顶出屏幕再回弹。 */
    LaunchedEffect(pendingPanel) {
        val target = pendingPanel ?: return@LaunchedEffect
        val thresholdPx = with(density) { 24.dp.roundToPx() }
        withTimeoutOrNull(180L) {
            snapshotFlow {
                if (imeSuppressed.suppressed) 0 else imeInsets.getBottom(density)
            }.first { imePx ->
                imePx <= bottomTabInset.insetPx + thresholdPx
            }
        }
        if (pendingPanel == target) {
            panel = target
            pendingPanel = null
        }
    }

    /** 展开面板时收起键盘 —— 键盘与面板同时占屏会让输入区几乎没有空间。 */
    fun openPanel(target: InputPanelState) {
        if (panel == target) {
            pendingPanel = null
            panel = InputPanelState.NONE
            return
        }
        if (pendingPanel == target) {
            pendingPanel = null
            return
        }
        val currentImePx = if (imeSuppressed.suppressed) 0 else imeInsets.getBottom(density)
        val thresholdPx = with(density) { 24.dp.roundToPx() }
        dismissBookmark()
        sidebar.dismiss()
        dismissInput()
        if (currentImePx > bottomTabInset.insetPx + thresholdPx) {
            panel = InputPanelState.NONE
            pendingPanel = target
        } else {
            pendingPanel = null
            panel = target
        }
    }

    fun openImageGeneration(prompt: String, references: List<Attachment>, fromMessage: Boolean = false) {
        dismissInput()
        dismissBookmark(immediate = true)
        sidebar.dismiss()
        pendingPanel = null
        panel = InputPanelState.NONE
        val id = vm.currentConversationId.orEmpty()
        val previous = imageDrafts[id]
        if (previous == null || fromMessage) {
            val kept = previous?.takeIf { it.keep.value }?.references?.value.orEmpty()
            imageDrafts[id] = ImageComposerDraft(
                prompt = prompt,
                references = (references + kept).filterNot { it.path in deletedHistoryImagePaths }.distinct(),
                keepReferences = previous?.keep?.value == true,
            )
        }
        onMediaPanelOpenChange(true)
    }

    /** 发出输入栏里的内容（新消息，或编辑中的那条「保存并发送」）。 */
    fun draftInputReady(): Boolean {
        if (voiceInput.isRecording()) {
            android.widget.Toast.makeText(context, R.string.draft_wait_offline_voice, android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        if (composer.importingImages) {
            android.widget.Toast.makeText(context, R.string.chat_image_import_wait, android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        if (composer.importingOriginal) {
            android.widget.Toast.makeText(context, R.string.chat_original_import_wait, android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        vm.originalFileError(composer.pending.value)?.let {
            attachError = it
            return false
        }
        if (fetchingWebUrlState.value != null) {
            android.widget.Toast.makeText(context, R.string.draft_wait_webpage, android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        return true
    }

    fun submitInput() {
        if (!draftInputReady()) return
        if (!composer.loaded || composer.key != vm.currentConversationId.orEmpty()) return
        val target = composer.editing.value
        val submitted = SubmittedChatInput(composer.input.value, composer.pending.value, target?.id)
        /*
         * 主动发消息 = "我要看新内容"：清掉"已离开底部"标记。
         *
         * ⚠️ **这里不能直接 `scrollToBottom()`** —— 消息是异步落库的，
         * 滚动发出时它还没进列表，下标 0 还是上一条回复；等它进来时
         * 下标整体后移，Compose 又按 key 把原条目钉住，于是人停在上条
         * 回复的结尾（实测就是这个 bug）。
         * 交给上面那个"条数变化才滚"的 effect —— 等它真的进列表再滚。
         */
        detached = false
        fun onStored() {
            attachedDraftSticker(submitted.text)?.let { sticker ->
                scope.launch { stickerStore.rememberSticker(sticker.id) }
            }
            val current = SubmittedChatInput(composer.input.value, composer.pending.value, composer.editing.value?.id)
            val remaining = submitted.remainingDraft(current, composer.beforeEdit.value) ?: return
            composer.input.value = remaining
            composer.editing.value = null
            composer.pending.value = if (target == null) emptyList() else composer.beforeEditAttachments.value
            composer.beforeEditAttachments.value = emptyList()
            vm.flushComposer(composer, submitted.attachments)
            scope.launch { if (composer.key == vm.currentConversationId.orEmpty()) dismissInput() }
        }
        if (target != null) {
            requestResend(target, submitted.text, submitted.attachments, ::onStored)
        } else {
            vm.send(submitted.text, submitted.attachments, onStored = ::onStored)
        }
    }

    // ── 每日打卡联动 ──────────────────────────────────────
    /*
     * 过了提醒时间还没打卡：输入栏上方挂提醒条；严格模式下发消息先弹窗。
     * 弹窗里选「拍照打卡」→ 打卡成功后**刚才那条自动发出**（输入框里的内容一直没动）。
     */
    var sendAfterCheckIn by rememberSaveable { mutableStateOf(false) }
    var medicationNotice by remember(LocalMedicationPrivacy.current) { mutableStateOf<String?>(null) }
    var checkInSucceeded by remember { mutableStateOf(false) }
    var capturedRewardDay by remember { mutableStateOf<java.time.LocalDate?>(null) }
    val medicationCapture = rememberMedicationCapture { result ->
        checkInSucceeded = result is MedicationCaptureResult.Success
        capturedRewardDay = (result as? MedicationCaptureResult.Success)?.day?.takeIf { appContainer.rewardStore.read().settings.enabled }
        if (result is MedicationCaptureResult.Success) appContainer.rewardEngine.prepare(result.day)
        val resume = sendAfterCheckIn
        sendAfterCheckIn = false
        medicationNotice = if (result is MedicationCaptureResult.Success || !resume) {
            result.message(context)
        } else {
            Res.get(R.string.med_gate_kept, result.message(context))
        }
        if (result is MedicationCaptureResult.Success && resume &&
            (composer.input.value.isNotBlank() || composer.pending.value.isNotEmpty())
        ) {
            submitInput()
        }
    }
    LaunchedEffect(medicationNotice) {
        if (medicationNotice != null) {
            delay(6_000)
            medicationNotice = null
        }
    }

    /** 发送键：严格模式下逾期未打卡先拦一下，其余照常发。 */
    fun onSendPressed() {
        if (!draftInputReady()) return
        if (composer.editing.value == null && composer.pending.value.isEmpty()) {
            val (typed, sticker) = splitDraft(composer.input.value)
            if (sticker == null) {
                SettingsTriggerParser.matchSubmitTrigger(typed)?.let { match ->
                    composer.input.value = ""
                    vm.flushComposer(composer)
                    dismissInput()
                    pendingPanel = null
                    panel = InputPanelState.NONE
                    onOpenSettingsAssistant(match.initialPrompt)
                    return
                }
            }
        }
        if (vm.shouldHoldForMedication()) {
            dismissInput()
            medicationGateOpen = true
            return
        }
        submitInput()
    }

    fun pickSticker(sticker: AlieSticker) {
        if (!composer.loaded || composer.key != vm.currentConversationId.orEmpty()) return
        val (typed, currentSticker) = splitDraft(composer.input.value)
        val sendNow = !vm.isStreaming && typed.isBlank() &&
            composer.pending.value.isEmpty() &&
            currentSticker == null &&
            composer.editing.value == null
        composer.input.value = withDraftSticker(typed, sticker)
        pendingPanel = null
        panel = InputPanelState.NONE
        if (sendNow) onSendPressed()
    }

    LaunchedEffect(requestedPanelRoute) {
        val route = requestedPanelRoute ?: return@LaunchedEffect
        dismissInput()
        dismissBookmark()
        sidebar.dismiss()
        when (route) {
            AppSettingRoute.CHAT_PANEL_THINKING -> openPanel(InputPanelState.THINKING)
            AppSettingRoute.CHAT_PANEL_STATS -> openPanel(InputPanelState.STATS)
            AppSettingRoute.CHAT_PANEL_SETTINGS -> openPanel(InputPanelState.SETTINGS)
            AppSettingRoute.ASSISTANT_PROFILE -> {
                pendingPanel = null
                panel = InputPanelState.NONE
                assistantCardOpen = true
            }
            else -> Unit
        }
        onRequestedPanelRouteConsumed()
    }

    // 从底部「生图」标签打开面板时，也和顶栏的生图按钮一样先收起键盘和 ＋ 面板
    LaunchedEffect(mediaPanelOpen) {
        if (mediaPanelOpen) {
            dismissInput()
            pendingPanel = null
            panel = InputPanelState.NONE
        }
    }

    if (medicationGateOpen) {
        vm.medication?.let { status ->
            MedicationGateDialog(
                status = status,
                onCheckIn = {
                    medicationGateOpen = false
                    sendAfterCheckIn = true
                    medicationCapture.launch()
                },
                onBypass = {
                    medicationGateOpen = false
                    vm.bypassMedicationGate()
                    submitInput()
                },
                onDismiss = { medicationGateOpen = false },
            )
        } ?: run { medicationGateOpen = false }
    }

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
                            hostOriginHolder.origin = coords.boundsInRoot().topLeft
                            hostHeightPxHolder[0] = coords.size.height
                        }
                        .messageIndexDrag(messageIndex),
                ) {
                    val viewportPadding = rememberComposerPadding(
                        fixed = PaddingValues(top = topBarPadding),
                        composerInset = composerInset,
                        bottomTabInset = bottomTabInset,
                        imeSuppressed = imeSuppressed,
                        navBarInsets = navBarInsets,
                        imeInsets = imeInsets,
                    )
                    // 加载时旧消息仍在 VM 里，不能拿它们测量新列表或响应点击。
                    if (!loadingConversation) Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (dissolving)
                                    Modifier.graphicsLayer { alpha = dissolve.value } else Modifier
                            )
                            // 点消息区空白处收键盘；不消费事件，气泡照常可点
                            .dismissKeyboardOnTouch()
                            .dismissSidebarOnBlankTap(sidebar),
                    ) {
                        if (messageCount == 0) {
                            // 空态也要避开顶栏和输入栏，否则"一起创作吧"会压在输入框上
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(viewportPadding),
                            ) {
                                EmptyState(
                                    assistantName = assistant.name,
                                    showSuggestions = composer.loaded && composer.input.value.isBlank() && composer.pending.value.isEmpty(),
                                    onSuggestion = { text ->
                                        val (_, currentSticker) = splitDraft(composer.input.value)
                                        composer.input.value = withDraftSticker(text, currentSticker)
                                    },
                                    modifier = Modifier.align(Alignment.Center),
                                )
                            }
                        } else {
                            val diagramViewport = remember { LayoutBoundsHolder() }
                            // The list also draws behind the floating header and composer.
                            Spacer(
                                Modifier.matchParentSize()
                                    .padding(viewportPadding)
                                    .layoutBounds(diagramViewport),
                            )
                            val lastAnchoredBottomPx = remember(listState) { intArrayOf(-1) }
                            MessageList(
                                focusReading = focusReading,
                                onRememberText = onRememberText?.let { open ->
                                    { text ->
                                        dismissInput()
                                        open(text)
                                    }
                                },
                                onClipText = { message, text, note, color ->
                                    zineStore.clipChatExcerpt(
                                        composerKey, vm.currentConversationTitle.orEmpty(), message, text, note, color,
                                    )
                                    imageToolNotice = context.getString(R.string.journal_clipped)
                                },
                                messages = vm.messages,
                                onStreamBatch = anchorStreamBatch,
                                diagramViewport = diagramViewport,
                                freshIds = freshIds,
                                canContinue = vm::canContinue,
                                listState = listState,
                                compactionThroughId = vm.compaction?.throughMessageId,
                                compactedMessageCount = compactedMessageCount,
                                onOpenCompaction = {
                                    focusManager.clearFocus()
                                    keyboard?.hide()
                                    dismissBookmark()
                                    sidebar.dismiss()
                                    pendingPanel = null
                                    panel = InputPanelState.STATS
                                },
                                /*
                                 * 展开 / 收起**任何**折叠块（思考面板、超长用户气泡）时，
                                 * 立刻停止自动跟底。
                                 *
                                 * 折叠块都在视口**下方**：跟底会马上把这一屏往上推，
                                 * 于是"展开"这个动作先把**被点的那个按钮**顶走了 ——
                                 * 用户点的就是它、视线也在它上面，它必须原地不动。
                                 * 停下来之后新长出来的内容往**下**长，正是"掀开"的观感。
                                 *
                                 * 而且停下来是**持续的**：`detached` 只在用户重新滚回底部时
                                 * 才被清掉（见跟底循环里那条恢复条件），所以展开后可以
                                 * 慢慢往下读，不会被反复拽走。
                                 *
                                 * 反过来说，这也是"点开来看"与"等新内容"两种意图的分界：
                                 * 点折叠 = 我在读已经有的东西；跟底只在流式那种
                                 * "我在等新字"的场合才对。
                                 */
                                onFoldToggle = { detached = true },
                                modifier = Modifier
                                    .fillMaxSize()
                                    // IME 与输入区增高在同一次测量帧内同步锚底（零滞后、零重复异步 scrollToBottom 竞态）。
                                    .layout { measurable, constraints ->
                                        val totalBottomPx = composerInset.contentHeightPx + effectiveBottomInsetPx(
                                            bottomTabInset,
                                            imeSuppressed,
                                            navBarInsets,
                                            imeInsets,
                                        )
                                        val prev = lastAnchoredBottomPx[0]
                                        if (totalBottomPx != prev) {
                                            lastAnchoredBottomPx[0] = totalBottomPx
                                            if (prev >= 0 && totalBottomPx > prev) {
                                                Snapshot.withoutReadObservation {
                                                    if (followingTail() && vm.messages.isNotEmpty()) {
                                                        listState.requestBottomForMeasure(vm.messages.lastIndex)
                                                    }
                                                }
                                            }
                                        }
                                        val placeable = measurable.measure(constraints)
                                        layout(placeable.width, placeable.height) {
                                            placeable.placeRelative(0, 0)
                                        }
                                    },
                                contentPadding = rememberComposerPadding(
                                    fixed = PaddingValues(
                                        start = 16.dp, end = 16.dp,
                                        top = (topBarPadding - 10.dp).coerceAtLeast(12.dp),
                                        bottom = 12.dp,
                                    ),
                                    composerInset = composerInset,
                                    bottomTabInset = bottomTabInset,
                                    imeSuppressed = imeSuppressed,
                                    navBarInsets = navBarInsets,
                                    imeInsets = imeInsets,
                                ),
                                onCopy = { message ->
                                    copyToClipboard(context, message.copyableText())
                                },
                                onSendSticker = if (composer.loaded && !vm.isStreaming) ::pickSticker else null,
                                onUseForImage = { message ->
                                    openImageGeneration(message.content, message.attachments.filter { it.isImage }, fromMessage = true)
                                },
                                onEditImage = { _, attachment -> openImageGeneration("", listOf(attachment), fromMessage = true) },
                                onStopImage = { vm.stopImageGeneration(it.id) },
                                onRetryImage = vm::retryImageGeneration,
                                onCircleEditImage = { rec, img -> chatMarkupTarget = rec to img },
                                onClipImageToZine = { img, hint -> chatZineTarget = img to hint },
                                onMintImageSticker = { img, hint -> chatStickerTarget = img to hint },
                                onSaveImageToVault = { img, hint -> chatVaultTarget = img to hint },
                                onConfirmImageProposal = vm::confirmPendingImageProposal,
                                onDismissImageProposal = vm::dismissPendingImageProposal,
                                onSelectImageDirection = vm::selectImageDirection,
                                onOpenReference = { source ->
                                    detached = true
                                    referenceTarget = source
                                },
                                onOpenMutation = { mutation ->
                                    detached = true
                                    mutationTarget = mutation
                                },
                                liveMemoryUndoOperations = vm.liveMemoryUndoOperations,
                                liveMemoryIds = vm.liveMemoryIds,
                                undoneOperationIds = vm.memoryMutationUndoneIds,
                                highlightId = highlightId,
                                onRegenerate = { message ->
                                    /*
                                     * ⚠️ **重新生成不锚**，交给跟底。
                                     *
                                     * 它把这条换成一条**空的**流式回复 —— 高度会先塌到十几像素
                                     * （实测 18355px → 12px），此时"原来的阅读位置"在新内容里
                                     * 根本不存在，锚不住；硬锚只会把视口钳到内容末尾 = 往上跳。
                                     *
                                     * 而用户按「重新生成」就是想**看新回复**，跟到底部才对。
                                     * （对照：「切版本」是看已完成的兄弟版本，那里才锚。）
                                     */
                                    detached = false
                                    vm.regenerate(message)
                                },
                                onRewriteWithModel = if (vm.modelGroups.isNotEmpty()) {
                                    { message -> rewriteModelTarget = message }
                                } else null,
                                onContinue = { message ->
                                    /*
                                     * 续写**跟底**：新内容接在这条末尾，用户按它就是想看接下来写什么。
                                     * 与「重新生成」同一个判断（那条把内容清空，锚不住）。
                                     */
                                    detached = false
                                    vm.continueMessage(message)
                                },
                                // 回复正文使用英语阅读项目相同的云端音色。
                                canSpeak = canSpeakMessage,
                                speakingId = if (ReadAloudEnabled) speaker.speakingId else null,
                                hasSpeechCache = { message ->
                                    speaker.hasCachedAudio(
                                        id = message.id,
                                        raw = message.withoutAssistantCitations(message.visibleStickerText()),
                                        createdAt = message.createdAt,
                                    )
                                },
                                speechLoadingId = if (ReadAloudEnabled) speaker.loadingId else null,
                                autoCollapseThinking = vm.autoCollapseThinking,
                                onSpeak = { message ->
                                    // 朗读正文（不是时间线里的过程文字）：用户要听的是回答本身
                                    if (ReadAloudEnabled) {
                                        speaker.toggle(
                                            id = message.id,
                                            raw = message.withoutAssistantCitations(message.visibleStickerText()),
                                            createdAt = message.createdAt,
                                            stored = vm.speechSettingsFor(message),
                                        )
                                    }
                                },
                                onRespeak = { message ->
                                    if (ReadAloudEnabled) {
                                        speaker.regenerate(
                                            id = message.id,
                                            raw = message.withoutAssistantCitations(message.visibleStickerText()),
                                            createdAt = message.createdAt,
                                            stored = vm.speechSettingsFor(message),
                                        )
                                    }
                                },
                                onOpenBookmark = { request ->
                                    dismissInput()
                                    pendingPanel = null
                                    panel = InputPanelState.NONE
                                    sidebar.dismiss()
                                    if (messageIndex.isOpen) messageIndex.collapse()
                                    immediateBookmarkDismiss = false
                                    activeBookmark = request
                                },
                                onDelete = { message -> deleteTarget = message },
                                onFork = { message -> vm.forkFrom(message) },
                                onVariantChange = { message, index ->
                                    // 切版本也重建路径（旧分支下游让位）—— 锚住操作栏那一行，
                                    // 换完视口不动，连点 `‹ ›` 才点得准。详见 anchorOnPathChange。
                                    anchorOnPathChange(message)
                                    vm.switchVariant(message, index)
                                },
                                onOpenImage = { message, attachment ->
                                    if (attachment.isImage) {
                                        val images = message.attachments.filter { it.isImage }
                                        val index = images.indexOf(attachment)
                                        viewingImage = if (index < 0) ChatImagePreview(images + attachment, images.size)
                                            else ChatImagePreview(images, index)
                                    } else viewingFile = attachment to false
                                },
                                onOpenImageAt = { message, position ->
                                    viewingImage = ChatImagePreview(message.attachments.filter { it.isImage }, position)
                                },
                                onRetry = { message ->
                                    // 同「重新生成」：换成一条空的流式回复 → 不锚，跟到底部看它写
                                    detached = false
                                    vm.retryMessage(message)
                                },
                            )
                        }
                    }

                    if (chatLayerActive) PageTurn(vm.newPages, Modifier.matchParentSize())

                    val atBottom by rememberIsAtBottom(listState)
                    val painting = remember(imageGenState.records, vm.currentConversationId) {
                        imageGenState.records.any { record ->
                            record.sourceConversationId.isNotBlank() && record.sourceConversationId == vm.currentConversationId &&
                                record.status == com.simplechat.app.media.ImageGenerationStatus.RUNNING
                        }
                    }
                    val portrait by remember(vm, painting, checkInSucceeded, medicationNotice) {
                        derivedStateOf {
                            portraitActivity(vm.messages.lastOrNull(), painting, checkInSucceeded && medicationNotice != null)
                        }
                    }
                    // Keep the floating header outside the typing surface.
                    val compactHeaderWidth = if (compactComposer.value) 300.dp else 0.dp
                    val composerColumn = if (compactComposer.value) Modifier.padding(start = compactHeaderWidth) else Modifier

                    val entry = rememberJournalEntry(appContainer)
                    val binding by appContainer.zineGenerator.progress.collectAsStateWithLifecycle()
                    val overridePose = when {
                        vm.compacting -> GuidePose.Compression
                        binding.isRunning -> GuidePose.Binding
                        else -> null
                    }
                    GuidePortraitOverride(overridePose) {
                        ChatTopBar(
                            journalUnread = entry.unread,
                            onAvatarExpand = {
                                dismissInput()
                                dismissBookmark()
                                sidebar.dismiss()
                                pendingPanel = null
                                panel = InputPanelState.NONE
                            },
                            onOpenJournal = {
                                val issue = entry.issue
                                if (issue != null) onOpenZineIssue(issue.id)
                                else onOpenJournal(entry.date, entry.weekly)
                            },
                            hasMessages = messageCount > 0,
                            readingHistory = rememberReadingHistory(listState, detached),
                            activity = portrait,
                            onOpenMessageIndex = if (messageCount > 0) ({
                                dismissInput()
                                dismissBookmark()
                                sidebar.dismiss()
                                messageIndex.open()
                            }) else null,
                            profile = assistant,
                            onMenu = {
                                dismissInput()
                                dismissBookmark()
                                sidebar.dismiss()
                                messageIndex.collapse()
                                pendingPanel = null
                                onOpenDrawer()
                            },
                            onOpenCard = {
                                dismissInput()
                                dismissBookmark()
                                sidebar.dismiss()
                                assistantCardOpen = true
                            },
                            onVoiceChat = ::requestVoiceChat,
                            onNewChat = {
                                dismissInput()
                                dismissBookmark(immediate = true)
                                sidebar.dismiss()
                                onNewConversation()
                                pendingPanel = null
                                panel = InputPanelState.NONE
                                // 新对话 = "我要看新的"，恢复跟随
                                detached = false
                            },
                            onGenerateImage = {
                                openImageGeneration(
                                    composer.input.value,
                                    composer.pending.value.filter { it.isImage },
                                )
                            },
                            onOpenSettingsAssistant = {
                                dismissInput()
                                dismissBookmark()
                                sidebar.dismiss()
                                pendingPanel = null
                                panel = InputPanelState.NONE
                                onOpenSettingsAssistant(null)
                            },
                            onOpenStickyNotes = onOpenStickyNotes?.let { { openStickyNotesManage(null, false) } },
                            engineerMode = settingsAssistantOpen || slashSettingActive,
                            modifier = Modifier
                                .align(if (compactComposer.value) Alignment.TopStart else Alignment.TopCenter)
                                .then(if (compactComposer.value) Modifier.width(compactHeaderWidth) else Modifier)
                                .onSizeChanged { topBarHeight = it.height },
                        )
                    }

                    /*
                     * 换会话时的白屏转圈。
                     *
                     * 只在"切换会话"且**等了一小会儿还没就位**时出现：短会话一闪而过，
                     * 没必要闪个圈；长消息排版慢，这时给个明确的"在加载"，
                     * 比让人看着列表自己往下滑要好。
                     */
                    if (loadingConversation && showLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(28.dp),
                            strokeWidth = 3.dp,
                            color = LocalChatColors.current.processText,
                        )
                    }

                    /*
                     * 安卓原生的那种细滚动条：滚动时出现、停手淡出。
                     *
                     * 放在消息区这一层、贴右缘；输入栏浮在它上面，淡出后也不碍事。
                     */
                    VerticalScrollBar(
                        state = listState,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(rememberComposerPadding(
                                fixed = PaddingValues(top = (topBarPadding - 10.dp).coerceAtLeast(12.dp), bottom = 12.dp),
                                composerInset = composerInset,
                                bottomTabInset = bottomTabInset,
                                imeSuppressed = imeSuppressed,
                                navBarInsets = navBarInsets,
                                imeInsets = imeInsets,
                            ))
                            .fillMaxHeight(),
                    )

                    val backToBottomVisible = messageCount > 0 && detached && !atBottom
                    val readingButtonModifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(
                            rememberComposerPadding(
                                fixed = PaddingValues(end = 16.dp, bottom = 12.dp),
                                composerInset = composerInset,
                                bottomTabInset = bottomTabInset,
                                imeSuppressed = imeSuppressed,
                                navBarInsets = navBarInsets,
                                imeInsets = imeInsets,
                            ),
                        )
                    if (conversationId != null && !replacingMessages && messageCount > 0) key(listState) {
                        ReadingPositionButton(
                            conversationId = conversationId,
                            listState = listState,
                            vm = vm,
                            messageCount = messageCount,
                            detached = detached,
                            explicitNavigation = jumpTarget != null || scrollToLatestRequested || pathRebuilding,
                            onDetachChange = { detached = it },
                            modifier = readingButtonModifier.onGloballyPositioned { coords ->
                                readingResumeCoords[0] = coords
                                readingResumeBoundsHolder.rectInRoot = coords.boundsInRoot()
                            },
                        )
                    }

                    BackToBottomButton(
                        /*
                         * ★ 显隐判据里必须有 `detached`（用户主动离开底部），**不能只有 `!atBottom`**。
                         *
                         * `!atBottom` 在**跟随过程中**会以内容到达的节奏来回翻：每来一批字
                         * `canScrollForward` 变真 → 按钮冒出来；跟底把它吃掉 → 又变假 → 按钮消失。
                         * 表现就是"一触发跟底，按钮就不停闪烁"。
                         *
                         * `detached` 是**意图**而不是**位置**：跟随期间它一直是假，
                         * 所以跟底时这个按钮压根不存在 —— 正是要的。
                         * 留 `!atBottom` 只是为了避免"明明已经在底部还挂着一个回到底部"。
                         */
                        visible = backToBottomVisible,
                        // 生成中在按钮外圈转一圈进度环；生成完自动消失
                        generating = vm.isStreaming,
                        onClick = {
                            // 用户显式要"看最新的" —— 这是少数几个该主动滚动的地方之一
                            detached = false
                            scope.launch { listState.scrollToBottom() }
                        },
                        modifier = readingButtonModifier.onGloballyPositioned { coords ->
                            backToBottomCoords[0] = coords
                            fabBoundsHolder.rectInRoot = coords.boundsInRoot()
                        },
                    )

                    /*
                     * 面板展开时，点消息区任意处即可关闭。
                     *
                     * 这层是**透明**的、只在面板展开时存在，并且会吃掉这一击 ——
                     * 否则用户点空白处关面板，顺手还点开了底下那条消息。
                     */
                    if (panel != InputPanelState.NONE) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    dismissInput()
                                    pendingPanel = null
                                    panel = InputPanelState.NONE
                                },
                        )
                    }

                    if (showComposerFade) {
                        val fadeBg = colors.pageBackground
                        ComposerBottomFade(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .then(composerColumn)
                                .drawBehind {
                                    val insetPx = effectiveBottomInsetPx(
                                        bottomTabInset,
                                        imeSuppressed,
                                        navBarInsets,
                                        imeInsets,
                                    )
                                    if (insetPx > 0) {
                                        val top = (size.height - insetPx).coerceAtLeast(0f)
                                        drawRect(
                                            color = fadeBg,
                                            topLeft = Offset(0f, top),
                                            size = Size(size.width, size.height - top),
                                        )
                                    }
                                }
                                .bottomInsetPadding {
                                    effectiveBottomInsetPx(bottomTabInset, imeSuppressed, navBarInsets, imeInsets)
                                },
                        )
                    }

                    // 先让出统一的底部留白（底栏 / 导航栏 / 键盘最大值），再在内层只量输入区自身高度。
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .then(composerColumn)
                            .bottomInsetPadding {
                                effectiveBottomInsetPx(bottomTabInset, imeSuppressed, navBarInsets, imeInsets)
                            },
                    ) {
                        ChatComposerArea(
                            compact = compactComposer.value,
                            vm = vm,
                            speechControls = {
                                if (speaker.speakingId != null) {
                                    SpeechPlaybackBar(
                                        loading = speaker.loadingId != null, paused = speaker.paused,
                                        position = if (BuildConfig.DEBUG) speaker.position else null,
                                        onTogglePause = speaker::togglePause, onStop = speaker::stop,
                                    )
                                } else if (speaker.needsConfiguration) {
                                    SpeechConfigurationBar(
                                        onConfigure = { speaker.consumeError(); onOpenSpeechSettings() },
                                        onClose = speaker::consumeError,
                                    )
                                }
                            },
                            composer = composer,
                            editId = editId,
                            draftScope = draftScope,
                            scope = scope,
                            panel = panel,
                            onPanelChange = { next ->
                                if (next != InputPanelState.NONE) {
                                    dismissBookmark()
                                    sidebar.dismiss()
                                }
                                pendingPanel = null
                                panel = next
                            },
                            onOpenPanel = ::openPanel,
                            onOpenVoiceChat = { onVoiceChatOpenChange(true) },
                            onMediaPanelOpenChange = onMediaPanelOpenChange,
                            onOpenZineIssue = onOpenZineIssue,
                            imageToolNotice = imageToolNotice,
                            onDismissImageToolNotice = { imageToolNotice = null },
                            zineStore = zineStore,
                            memoryCheckIn = memoryCheckIn,
                            onMemoryCheckInDismissed = onMemoryCheckInDismissed,
                            medicationSaving = medicationCapture.saving,
                            onMedicationCheckIn = { medicationCapture.launch() },
                            medicationNotice = medicationNotice,
                            onOpenMedicationReward = capturedRewardDay?.let { day -> { onOpenMedicationReward(day) } },
                            onDismissMedicationNotice = { medicationNotice = null },
                            attachError = attachError,
                            onAttachError = { attachError = it },
                            speechError = voiceInput.error,
                            onDismissSpeechError = voiceInput.dismissError,
                            stickerStore = stickerStore,
                            onPickCamera = pickers.camera,
                            onPickImage = pickers.image,
                            onPickFile = pickers.file,
                            onPickOriginal = pickers.original,
                            onPickSticker = ::pickSticker,
                            onCreateSticker = {
                                panel = InputPanelState.NONE
                                pickers.sticker()
                            },
                            exportHint = exports.hint,
                            onExportMarkdown = exports.markdown,
                            onExportText = exports.text,
                            onExportJson = exports.json,
                            httpClient = httpClient,
                            fetchingWebUrlState = fetchingWebUrlState,
                            chatSuggestions = chatSuggestions,
                            stickyNotes = vm.stickyNotes,
                            pendingNoteProposals = noteProposals,
                            noteDeleteUndoBatch = vm.noteDeleteUndoBatch,
                            onConfirmStickyNoteProposals = { selected ->
                                noteProposalsDialogOpen = false
                                vm.confirmStickyNoteProposals(selected)
                            },
                            onReviewStickyNoteProposals = { noteProposalsDialogOpen = true },
                            onDismissAllStickyNoteProposals = {
                                noteProposalsDialogOpen = false
                                vm.dismissAllStickyNoteProposals()
                            },
                            onUndoNoteDeleteBatch = vm::undoStickyNoteDeleteBatch,
                            onDismissNoteDeleteUndo = vm::dismissStickyNoteDeleteUndo,
                            voiceChatOpen = voiceChatOpen,
                            showActiveVoiceCallBar = isVoiceCallLive(),
                            onReviewChatSuggestions = { reviewingChatSuggestions = true },
                            onDismissReviewChatSuggestions = { reviewingChatSuggestions = false },
                            onOpenPendingAttachment = { spec, position ->
                                if (position == null) viewingFile = spec to true
                                else viewingImage = ChatImagePreview(
                                    composer.pending.value.filter { it.isImage }, position, fromDraft = true,
                                )
                            },
                            onCancelEdit = ::cancelEdit,
                            onRequestVoiceChat = ::requestVoiceChat,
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
                                dismissInput()
                                dismissBookmark()
                                sidebar.dismiss()
                                pendingPanel = null
                                panel = InputPanelState.NONE
                                onOpenSettingsAssistant(initialPrompt)
                            },
                            onTroubleshootError = onTroubleshootError,
                            onOpenGatewayKeys = onOpenGatewayKeys, onOpenNetworkRouting = onOpenNetworkRouting,
                            hasConnectivityRollback = hasConnectivityRollback,
                            onRollbackConnectivity = onRollbackConnectivity,
                            onSlashSettingActiveChange = { active ->
                                if (slashSettingActive != active) slashSettingActive = active
                            },
                            onSend = ::onSendPressed,
                            modifier = Modifier
                                .fillMaxWidth()
                                .layout { measurable, constraints ->
                                    val belowHeader = (constraints.maxHeight - topBarHeight).coerceAtLeast(0)
                                    // Landscape IMEs can leave less than one button below the header.
                                    val maxHeight = if (compactComposer.value) constraints.maxHeight else belowHeader
                                    val child = measurable.measure(constraints.copy(minHeight = 0, maxHeight = maxHeight))
                                    layout(child.width, child.height) { child.placeRelative(0, 0) }
                                }
                                .onSizeChanged { composerInset.contentHeightPx = it.height },
                        )
                    }

                    val bookmarkSafeMarginPx = with(density) { 8.dp.roundToPx() }
                    MessagePaperBookmarkOverlay(
                        request = activeBookmark,
                        onDismiss = { dismissBookmark() },
                        topSafeY = { topBarHeight + bookmarkSafeMarginPx },
                        bottomSafeY = {
                            val hostHeight = hostHeightPxHolder[0].takeIf { it > 0 } ?: screenHeightPx
                            val bottomInset = with(density) {
                                effectiveBottomInsetPx(bottomTabInset, imeSuppressed, navBarInsets, imeInsets)
                            }
                            (hostHeight - composerInset.contentHeightPx - bottomInset - bookmarkSafeMarginPx)
                                .coerceAtLeast(topBarHeight + bookmarkSafeMarginPx + 1)
                        },
                        hostOrigin = { hostOriginHolder.origin },
                        fabBoundsInRoot = {
                            when {
                                backToBottomVisible && backToBottomCoords[0]?.isAttached == true ->
                                    fabBoundsHolder.rectInRoot.takeUnless { it.isEmpty }
                                !detached && !replacingMessages && conversationId != null && messageCount > 0 &&
                                    readingResumeCoords[0]?.isAttached == true ->
                                    readingResumeBoundsHolder.rectInRoot.takeUnless { it.isEmpty }
                                else -> null
                            }
                        },
                        immediateDismiss = immediateBookmarkDismiss,
                        modifier = Modifier.fillMaxSize(),
                    )

                    /*
                     * 消息索引（§34）—— 盖在输入栏与纸片书签之上：索引开着的时候输入栏、
                     * 回到底部、面板统统按不动，用户就是在找路。点遮罩即收。
                     */
                    MessageIndexOverlay(
                        state = messageIndex,
                        entries = messageIndexEntries,
                        listState = listState,
                        onJump = { entry ->
                            messageIndex.collapse()
                            scope.launch {
                                listState.scrollToItem(entry.index, 0)
                                if (!listState.isAtBottom()) detached = true
                            }
                        },
                        branchTree = vm.branchTree,
                        onRequestBranchTree = vm::refreshBranchTree,
                        canSwitchBranch = !vm.isStreaming && !vm.switching,
                        onSwitchBranch = { targetId ->
                            detached = true
                            vm.switchToBranch(targetId)
                        },
                        onRenameBranch = vm::renameBranch,
                        modifier = Modifier.fillMaxSize(),
                    )

                    StickyNoteBoardOverlay(
                        visible = sidebar.visible,
                        notes = vm.stickyNotes,
                        filter = sidebar.filter,
                        crossedNotes = sidebar.crossed,
                        onRestoreDeleted = vm::restoreStickyNote,
                        onDismiss = sidebar::dismiss,
                        onSwipeDismiss = { sidebar.swipeAway(android.os.SystemClock.elapsedRealtime()) },
                        onInteract = sidebar::interact,
                        onToggleDone = vm::toggleStickyNoteDone,
                        onOpenManage = { focusNoteId -> openStickyNotesManage(focusNoteId = focusNoteId, openNew = false) },
                        onAddNote = { openStickyNotesManage(focusNoteId = null, openNew = true) },
                        modifier = Modifier.fillMaxSize().padding(viewportPadding),
                        handleBack = false,
                    )
                }
            }
        }

        if (mediaPanelOpen) {
            val savedImageDraft = imageDrafts[composerKey]
            val imageDraft = savedImageDraft ?: remember(composerKey) { ImageComposerDraft() }
            if (savedImageDraft == null) SideEffect { imageDrafts.getOrPut(composerKey) { imageDraft } }
            val conversationTitles = remember(conversations) { conversations.associate { it.id to it.title } }
            // 首次发图创建会话时，草稿对象随新 ID 一起迁移，保持当前面板与滚动位置。
            key(imageDraft) {
                MediaPanel(
                    locateWatermark = locateStudioWatermark,
                    onWatermarkLocated = onStudioWatermarkLocated,
                    draft = imageDraft,
                    conversationId = composerKey.ifEmpty { null },
                    conversationTitle = conversationTitles[composerKey] ?: vm.conversationTitle(),
                    conversationTitles = conversationTitles,
                    canGenerateRequest = vm.canGenerateImage && !vm.switching,
                    submitting = vm.isSubmittingImage,
                    onGenerateRequest = { payload, onSubmitted ->
                        if (vm.currentConversationId.orEmpty() != composerKey) {
                            imageDraft.submissionError = Res.get(R.string.image_chat_source_changed)
                        } else if (payload.references.any { it.path in deletedHistoryImagePaths } || payload.anchorImage?.path in deletedHistoryImagePaths) {
                            imageDraft.submissionError = Res.get(R.string.imagegen_reference_missing)
                        } else {
                            imageDraft.submissionError = null
                            vm.generateImage(
                                prompt = payload.prompt,
                                effectivePrompt = payload.effectivePrompt,
                                references = payload.references,
                                options = payload.options,
                                anchorImage = payload.anchorImage,
                                sketchNote = payload.sketchNote,
                                vaultLabels = payload.vaultLabels,
                                onConversationCreated = { created ->
                                    imageDrafts.remove(composerKey)
                                    imageDrafts[created] = imageDraft
                                },
                                onSubmitted = onSubmitted,
                                onSubmissionError = { imageDraft.submissionError = it },
                            )
                        }
                    },
                    onRetryRequest = { record, onSubmitted, onError ->
                        val norm = record.normalized()
                        if (vm.currentConversationId.orEmpty() != composerKey) {
                            val msg = Res.get(R.string.image_chat_source_changed)
                            imageDraft.submissionError = msg
                            onError(msg)
                        } else if (norm.referenceImages.any { it.path in deletedHistoryImagePaths } || norm.anchorImage?.path in deletedHistoryImagePaths) {
                            val msg = Res.get(R.string.imagegen_reference_missing)
                            imageDraft.submissionError = msg
                            onError(msg)
                        } else {
                            imageDraft.submissionError = null
                            vm.retryImageGenerationInPlace(
                                record = norm,
                                onSubmitted = onSubmitted,
                                onSubmissionError = {
                                    imageDraft.submissionError = it
                                    onError(it)
                                },
                            )
                        }
                    },
                    onContinueVariant = vm::continueFromStudioImage,
                    isChatVersion = { record -> vm.messages.any { it.id == record.resultMessageId } },
                    jumpToMessageId = vm.studioJump?.takeIf { it.conversationId == composerKey }?.messageId,
                    onJumpHandled = { id ->
                        vm.studioJump?.takeIf { it.conversationId == composerKey && it.messageId == id }
                            ?.let(vm::finishStudioJump)
                    },
                    onHistoryImagesDeleted = { paths ->
                        deletedHistoryImagePaths.addAll(paths)
                        for (draft in imageDrafts.values) {
                            draft.references.value = draft.references.value.filterNot { it.path in paths }
                            if (draft.anchorImage.value?.path in paths) draft.anchorImage.value = null
                        }
                    },
                    onNewConversation = {
                        dismissInput()
                        imageDrafts[""] = ImageComposerDraft()
                        onNewConversation()
                        detached = false
                    },
                    onOpenConversation = { id ->
                        dismissInput()
                        imageDrafts.getOrPut(id) { ImageComposerDraft() }
                        vm.openConversation(id)
                        detached = false
                    },
                    onImageGenerated = { image ->
                        composer.pending.value = composer.pending.value + image
                        onMediaPanelOpenChange(false)
                    },
                    onClose = { onMediaPanelOpenChange(false) },
                )
            }
        } else if (voiceChatOpen) {
            VoiceChatScreen(
                vm = vm,
                startNewCallOnEntry = startNewCallOnEntry,
                onEntryDialHandled = { startNewCallOnEntry = false },
                onClose = ::closeVoiceChat,
                onMinimize = ::closeVoiceChat,
                // 与顶栏「新建对话」同一个动作；这页盖住了顶栏，所以页内也给一个入口
                onNewConversation = {
                    dismissInput()
                    onNewConversation()
                    pendingPanel = null
                    panel = InputPanelState.NONE
                    detached = false
                },
            )
        }
    }

    if (!overlayOpen && assistantCardOpen) {
        com.simplechat.app.ui.common.AssistantCardSheet(
            profile = assistant,
            tags = emptyList(),
            rows = buildList {
                add(stringResource(R.string.assistant_card_model) to vm.settings.model.displayName)
                add(
                    stringResource(R.string.assistant_card_messages) to
                        stringResource(R.string.assistant_card_messages_value, messageCount),
                )
                if (vm.supportsWebSearch) {
                    add(
                        stringResource(R.string.web_search) to
                            stringResource(if (vm.webSearch) R.string.web_search_on else R.string.web_search_off),
                    )
                }
            },
            onEditProfile = {
                assistantCardOpen = false
                assistantEditOpen = true
            },
            onDismiss = { assistantCardOpen = false },
        )
    }
    if (!overlayOpen && assistantEditOpen) {
        com.simplechat.app.ui.common.AssistantProfileSheet(onDismiss = { assistantEditOpen = false })
    }

    if (!overlayOpen) {
    rewriteModelTarget?.let { target ->
        ModelRewriteSheet(
            originalModelId = target.model,
            originalProfileId = remember(target.id) { appContainer.branchLabelStore.replyProfile(target.id) },
            modelGroups = vm.modelGroups,
            activeProfileId = vm.activeProfileId,
            activeModelId = vm.settings.model.id,
            onPick = { profileId, model ->
                detached = false
                vm.regenerateWithModel(target, profileId, model)
            },
            onDismiss = { rewriteModelTarget = null },
        )
    }

    referenceTarget?.let { source ->
        val title = if (source.kind == "memory") {
            val base = stringResource(R.string.reference_memory)
            if (source.title.isNotBlank()) "$base · ${source.title}" else base
        } else source.title
        AppConfirmDialog(
            title = title,
            message = source.preview,
            confirmText = stringResource(if (source.conversationId.isBlank()) R.string.action_close else R.string.reference_open_conversation),
            onDismiss = { referenceTarget = null },
            onConfirm = {
                referenceTarget = null
                if (source.conversationId.isNotBlank()) {
                    val messageId = when {
                        source.kind == "conversation" -> source.id.takeIf { it.isNotBlank() }
                        else -> source.sourceMessageId.takeIf { it.isNotBlank() }
                    }
                    vm.openConversation(source.conversationId, messageId)
                }
            },
        )
    }

    mutationTarget?.let { mutation ->
        val liveState = resolveMemoryMutationLiveState(
            mutation = mutation,
            liveMemoryUndoOperations = vm.liveMemoryUndoOperations,
            liveMemoryIds = vm.liveMemoryIds,
            undoneOperationIds = vm.memoryMutationUndoneIds,
        )
        MemoryMutationDetailDialog(
            mutation = mutation,
            liveState = liveState,
            notificationsEnabled = MemoryReminderScheduler.canNotify(context),
            onUndo = {
                mutationTarget = null
                vm.undoMemoryMutation(mutation)
            },
            onOpenMemory = {
                mutationTarget = null
                onOpenMemory()
            },
            onDismiss = { mutationTarget = null },
        )
    }

    val voiceSuggestions = vm.voiceMemorySuggestions
    if (voiceSuggestions.isNotEmpty() && !voiceChatOpen) {
        MemorySuggestionsDialog(
            title = stringResource(R.string.memory_voice_suggest_title),
            hint = stringResource(R.string.memory_voice_suggest_hint),
            candidates = voiceSuggestions,
            onDismiss = vm::dismissVoiceMemorySuggestions,
            onSave = { vm.saveVoiceMemorySuggestions(it, voiceSuggestions) },
        )
    } else if (reviewingChatSuggestions && chatSuggestions.isNotEmpty() && !voiceChatOpen) {
        MemorySuggestionsDialog(
            title = stringResource(R.string.memory_suggest_dialog_title),
            hint = stringResource(R.string.memory_suggest_dialog_hint),
            candidates = chatSuggestions,
            onDismiss = { reviewingChatSuggestions = false },
            onDismissAll = {
                reviewingChatSuggestions = false
                vm.dismissAllPendingMemorySuggestions()
            },
            onDismissOne = vm::dismissPendingMemorySuggestion,
            onSave = { selected ->
                reviewingChatSuggestions = false
                vm.savePendingMemorySuggestions(selected)
            },
        )
    }

    if (noteProposalsDialogOpen && noteProposals.isNotEmpty() && !voiceChatOpen) {
        StickyNoteProposalsDialog(
            proposals = noteProposals,
            notes = vm.stickyNotes,
            onDismiss = { noteProposalsDialogOpen = false },
            onConfirm = { selected ->
                noteProposalsDialogOpen = false
                vm.confirmStickyNoteProposals(selected)
            },
            onDismissOne = vm::dismissStickyNoteProposal,
            onDismissAll = {
                noteProposalsDialogOpen = false
                vm.dismissAllStickyNoteProposals()
            },
        )
    }

    // ── 图片放大查看 ──────────────────────────────────────

    viewingFile?.let { preview ->
        val (file, fromDraft) = preview
        TextAttachmentPreview(
            file, onDismiss = { viewingFile = null },
            onAddToDraft = if (fromDraft || !composer.loaded || composer.importingOriginal) null else { original ->
                scope.launch {
                    val problem = vm.originalFileError(composer.pending.value + original)
                    val copy = try {
                        if (problem == null) original.copyForChatDraft(context) else null
                    } catch (error: com.simplechat.app.data.AppTextException) {
                        if (viewingFile === preview) {
                            viewingFile = null
                            attachError = error.userMessage()
                        }
                        return@launch
                    }
                    if (viewingFile !== preview) {
                        if (copy?.isOriginal == true) vm.flushComposer(composer, listOf(copy))
                        return@launch
                    }
                    viewingFile = null
                    if (copy == null) attachError = problem ?: Res.get(R.string.chat_original_unreadable)
                    else composer.pending.value = composer.pending.value + copy
                }
            },
        )
    }
    viewingImage?.let { preview ->
        AttachmentViewerDialog(
            images = preview.images,
            initial = preview.images[preview.index],
            initialIndex = preview.index,
            onAddToDraft = if (preview.fromDraft || !composer.loaded || composer.importingImages) null else { image ->
                scope.launch {
                    val copy = image.copyForChatDraft(context)
                    if (viewingImage !== preview) return@launch
                    viewingImage = null
                    if (copy == null) attachError = Res.get(R.string.imagegen_source_missing)
                    else composer.pending.value = composer.pending.value + copy
                }
            },
            onDismiss = { viewingImage = null },
            originalFor = { att -> findImageRecord(att)?.comparisonOriginal() },
            isFavoriteFor = { att -> findImageRecord(att)?.favorite == true },
            onToggleFavorite = { att ->
                findImageRecord(att)?.let { rec -> vm.toggleImageFavorite(rec.id) }
            },
            onCircleEdit = { att ->
                viewingImage = null
                chatMarkupTarget = findImageRecord(att) to att
            },
            onModify = { image ->
                viewingImage = null
                openImageGeneration("", listOf(image), fromMessage = true)
            },
            onClipToZine = { att ->
                viewingImage = null
                chatZineTarget = att to findImageRecord(att)?.prompt.orEmpty()
            },
            onMintSticker = { att ->
                viewingImage = null
                chatStickerTarget = att to findImageRecord(att)?.prompt.orEmpty()
            },
            onSaveToVault = { att ->
                viewingImage = null
                chatVaultTarget = att to findImageRecord(att)?.prompt.orEmpty()
            },
        )
    }

    chatMarkupTarget?.let { (rec, img) ->
        CrayonMarkupEditorDialog(
            image = img,
            onDismiss = { chatMarkupTarget = null },
            canSubmit = vm.canGenerateImage,
            onSubmit = { submission ->
                val submitted = vm.submitInlineImageEdit(
                    sourceRecord = rec,
                    baseImage = img,
                    editPrompt = submission.prompt,
                    userPrompt = submission.userPrompt,
                    extraReferences = listOfNotNull(submission.annotatedAttachment),
                    options = rec?.options,
                )
                if (submitted) chatMarkupTarget = null
            },
        )
    }

    chatStickerTarget?.let { (img, hint) ->
        MintStickerDialog(
            image = img,
            defaultLabel = hint.take(8),
            onDismiss = { chatStickerTarget = null },
            onDone = { msg ->
                chatStickerTarget = null
                imageToolNotice = msg
            },
        )
    }

    chatZineTarget?.let { (img, hint) ->
        ClipToZineDialog(
            image = img,
            defaultCaption = hint.take(20),
            onDismiss = { chatZineTarget = null },
            onDone = { msg ->
                chatZineTarget = null
                imageToolNotice = msg
            },
        )
    }

    chatVaultTarget?.let { (img, hint) ->
        SaveToVaultDialog(
            initialKind = VaultCardKind.CHARACTER,
            defaultName = hint.take(10),
            onDismiss = { chatVaultTarget = null },
            onConfirm = { kind, name, note ->
                chatVaultTarget = null
                scope.launch {
                    runCatching {
                        appContainer.visualVaultStore.saveCardFromAttachment(context, kind, name, note, img)
                    }.onSuccess { card ->
                        val resId = if (kind == VaultCardKind.CHARACTER) R.string.vault_saved_char else R.string.vault_saved_style
                        imageToolNotice = Res.get(resId, card.name)
                    }.onFailure { err ->
                        imageToolNotice = err.userMessage()
                    }
                }
            },
        )
    }

    activeShareSheet?.let { share ->
        val canAppend = !vm.isStreaming && (
            vm.currentConversationId != null ||
                messageCount > 0 ||
                splitDraft(composer.input.value).first.isNotBlank() ||
                composer.pending.value.isNotEmpty()
            )
        val defaultNew = messageCount > 0 || vm.isStreaming || share.origin == ShareOrigin.PROCESS_TEXT
        IncomingShareSheet(
            share = share,
            canAppendToCurrent = canAppend,
            defaultToNewChat = defaultNew,
            submitting = submittingShareId == share.id,
            submitError = shareSubmitError,
            onInsert = { startNew ->
                activeShareSheet = null
                applyShareToComposer(share, startNewChat = startNew)
            },
            onQuickAsk = { action, startNew ->
                detached = false
                quickAskShare(share, action, startNewChat = startNew)
            },
            onDismiss = { activeShareSheet = null },
        )
    }

    // ── 实时语音拨通确认 ──────────────────────────────────

    if (voiceCallConfirmOpen) {
        AppConfirmDialog(
            title = stringResource(R.string.voice_call_confirm_title),
            message = stringResource(R.string.voice_call_confirm_body),
            confirmText = stringResource(R.string.voice_call_confirm_action),
            icon = AppIcons.Phone,
            onDismiss = { voiceCallConfirmOpen = false },
            onConfirm = {
                voiceCallConfirmOpen = false
                openVoiceChat()
            },
        )
    }

    // ── 删除单条确认 ──────────────────────────────────────

    deleteTarget?.let { target ->
        AppConfirmDialog(
            title = stringResource(R.string.msg_delete_title),
            message = stringResource(R.string.msg_delete_body),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                deleteTarget = null
                // 删除同样重建路径：顶替它的那条会落在同一个位置上，锚住它
                anchorOnPathChange(target)
                vm.deleteMessage(target)
            },
        )
    }
    }
}

@Stable
private class ComposerInsetState {
    /** 输入区自身内容高度（不含底栏 / 导航栏 / 输入法留白）。 */
    var contentHeightPx by mutableIntStateOf(0)
}

@Composable
private fun rememberComposerPadding(
    fixed: PaddingValues,
    composerInset: ComposerInsetState,
    bottomTabInset: BottomTabInsetState,
    imeSuppressed: ImeSuppressedState,
    navBarInsets: WindowInsets,
    imeInsets: WindowInsets,
): PaddingValues {
    val density = LocalDensity.current
    return remember(fixed, composerInset, bottomTabInset, imeSuppressed, navBarInsets, imeInsets, density) {
        object : PaddingValues by fixed {
            // Read composer content height and animated IME / tab bar inset during measurement, without recomposing.
            override fun calculateBottomPadding(): Dp {
                val totalPx = composerInset.contentHeightPx + with(density) {
                    effectiveBottomInsetPx(bottomTabInset, imeSuppressed, navBarInsets, imeInsets)
                }
                return fixed.calculateBottomPadding() + with(density) { totalPx.toDp() }
            }
        }
    }
}

/** 复制到系统剪贴板。用平台 API 而不是 Compose 的剪贴板封装 —— 后者近年改过两轮签名。 */
internal fun copyToClipboard(context: android.content.Context, text: String) {
    val manager = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
        as? android.content.ClipboardManager ?: return
    manager.setPrimaryClip(android.content.ClipData.newPlainText("message", text))
}
