package com.simplechat.app.ui.chat

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.LayoutBoundsHolder
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.simplechat.app.R
import com.simplechat.app.ui.BottomTabInsetState
import com.simplechat.app.ui.ImeSuppressedState
import com.simplechat.app.ui.LocalBottomTabInset
import com.simplechat.app.ui.LocalImeSuppressed
import com.simplechat.app.ui.LocalTabActive
import com.simplechat.app.ui.bottomInsetPadding
import com.simplechat.app.ui.effectiveBottomInsetPx
import androidx.compose.ui.unit.sp
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentImport
import com.simplechat.app.data.Res
import com.simplechat.app.data.userMessage
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.media.ActiveImageGenBar
import com.simplechat.app.media.ActiveVoiceCallBar
import com.simplechat.app.media.ClipToZineDialog
import com.simplechat.app.media.CrayonMarkupEditorDialog
import com.simplechat.app.media.ImageComposerDraft
import com.simplechat.app.media.ImageGeneration
import com.simplechat.app.media.MediaPanel
import com.simplechat.app.media.MintStickerDialog
import com.simplechat.app.media.SaveToVaultDialog
import com.simplechat.app.media.VaultCardKind
import com.simplechat.app.media.rememberCloudSpeechOutput
import com.simplechat.app.media.VoiceChatScreen
import com.simplechat.app.system.ExternalShareParser
import com.simplechat.app.system.PreparedExternalShare
import com.simplechat.app.system.ShareOrigin
import com.simplechat.app.system.ShareQuickAction
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.ui.common.ReadAloudEnabled
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.VoiceInputEnabled
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.ComposerBottomFade
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.dismissKeyboardOnTouch
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.markdown.MarkdownStateCacheMax
import com.simplechat.app.ui.markdown.FormulaRenderer
import com.simplechat.app.ui.markdown.LocalFormulaRenderer
import com.simplechat.app.ui.markdown.warmMarkdownCache
import com.simplechat.app.ui.theme.CrayonGrapeDark
import com.simplechat.app.ui.theme.CrayonGrapeLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.saveable.rememberSaveable
import com.simplechat.app.medication.MedicationBanner
import com.simplechat.app.medication.MedicationCaptureResult
import com.simplechat.app.medication.MedicationGateDialog
import com.simplechat.app.medication.MedicationNudge
import com.simplechat.app.medication.message
import com.simplechat.app.medication.rememberMedicationCapture
import com.simplechat.app.memory.MemoryCheckInLaunch
import com.simplechat.app.memory.MemoryReminderScheduler
import com.simplechat.app.memory.MemoryReminderTime
import com.simplechat.app.memory.VoiceMemoryExtractor
import com.simplechat.app.net.MemoryMutation
import com.simplechat.app.zine.ZineArrivalBanner
import androidx.compose.material3.CircularProgressIndicator
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.fillMaxHeight

/** 输入栏上方最多同时展开一个面板。 */
private enum class InputPanelState { NONE, THINKING, STATS, SETTINGS, ATTACH, STICKERS }

/** 切换会话的淡入时长。**快** —— 慢一点就从"过渡"变成"等待"了。 */
private const val SwitchFadeInMs = 160

/** 换会话时等列表真正贴底的上限。超过就先淡入，别把白屏停太久。 */
private const val BottomSettleMs = 900L

/**
 * 判定"超长对话"的阈值（单条消息字符数）。
 *
 * 只有这种对话才给加载态 —— 因为拖慢首次布局的是**单条消息的文字排版**
 * （一条两万字的段落要排出上千行），不是对话有多少条。
 * 普通长对话（几十条短消息）直接出内容，不闪圈（对齐官方）。
 */
private const val HugeMessageChars = 20_000

/** 换会话时，慢过这么久才显示转圈 —— 短会话不该闪一下圈圈。 */
private const val SpinnerDelayMs = 120L

/** 等新会话内容就位的兜底上限。超过就当它已经好了，不能让界面停在透明态。 */
private const val SwitchLoadTimeoutMs = 2_000L

/** 打字时草稿落库的防抖间隔。与「会话标题」那条同档。 */
private const val DraftSaveDelayMs = 400L

internal data class SubmittedChatInput(val text: String, val attachments: List<Attachment>, val editingId: String?) {
    /** null 表示等待落库期间编辑器已变化，保留用户正在编辑的整份内容。 */
    fun remainingDraft(current: SubmittedChatInput, draftBeforeEdit: String): String? =
        if (current != this) null else if (editingId == null) "" else draftBeforeEdit
}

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

private enum class ExportFormat { Json, Markdown, Text }

private const val MarkdownWarmTailSize = 10
// 优先保留最近回复的块，并给渲染期间的新缓存项预留空间。
private const val MarkdownWarmBlockLimit = 128
private const val MarkdownWarmCacheReserve = 32
private const val MarkdownWarmBatchSize = 8

private fun UiMessage.warmsMarkdown() = role == MessageRole.ASSISTANT && !streaming &&
    (content.isNotBlank() || timeline.isNotEmpty())

/** 只检查首屏附近的消息，按从新到旧的顺序挑选已定稿的助手回复。 */
internal fun markdownTailCandidates(messages: List<UiMessage>): List<UiMessage> =
    messages.takeLast(MarkdownWarmTailSize).asReversed().filter { it.warmsMarkdown() }

/**
 * 选出打开会话时优先预热的候选回复：
 * - 带搜索/引用跳转目标时，围绕目标消息向外辐射挑选，避免落点正中未解析的长消息/代码块导致主线程卡顿；
 * - 无跳转目标（或未命中）时退回末尾 [MarkdownWarmTailSize] 条。
 */
internal fun markdownWarmCandidates(messages: List<UiMessage>, targetMessageId: String?): List<UiMessage> {
    if (targetMessageId.isNullOrBlank()) return markdownTailCandidates(messages)
    val anchor = messages.indexOfFirst { it.id == targetMessageId }
    if (anchor < 0) return markdownTailCandidates(messages)
    val selected = LinkedHashSet<UiMessage>(MarkdownWarmTailSize)
    fun tryAdd(index: Int) {
        val msg = messages.getOrNull(index) ?: return
        if (msg.warmsMarkdown()) selected += msg
    }
    tryAdd(anchor)
    var radius = 1
    while (selected.size < MarkdownWarmTailSize && (anchor - radius >= 0 || anchor + radius < messages.size)) {
        tryAdd(anchor + radius)
        if (selected.size < MarkdownWarmTailSize) tryAdd(anchor - radius)
        radius++
    }
    return selected.toList()
}

/** 预热候选回复的正文与代码块高亮，沿用助手正文的引用处理。 */
internal suspend fun warmChatMarkdown(
    candidates: List<UiMessage>,
    maxBlocks: Int = MarkdownWarmBlockLimit,
    visited: MutableSet<String> = HashSet(),
    renderer: FormulaRenderer? = null,
    warmCodeDark: Boolean? = null,
    emphasizedColor: Color? = null,
): Int {
    if (candidates.isEmpty() || maxBlocks <= 0) return 0
    return withContext(Dispatchers.Default) {
        var remainingBlocks = maxBlocks
        for (message in candidates) {
            ensureActive()
            val blocks = message.timeline.filterNot(::isReceiptCarrierBlock)
            val answer = if (blocks.isEmpty()) {
                message.content
            } else {
                val timeline = buildTimelineView(blocks, streaming = false)
                ensureActive()
                resolveCitationLinks(timeline.answer, timeline.sources)
            }
            val available = localReferences(message.timeline)
            val cited = referencedLocalSources(answer, available)
            val resolved = message.visibleStickerText(
                resolveLocalCitationLinks(answer, cited, streaming = false, available = available),
            )
            // 与 AssistantBlock + MessageStickerBody 保持一致的贴纸剥离键，确保带贴纸回复命中预热缓存。
            val textParts = if (AlieStickers.mayContainSticker(resolved, streaming = false)) {
                AlieStickers.parse(resolved, streaming = false, singleTrailing = true)
                    .parts
                    .filterIsInstance<StickerPart.Text>()
                    .map { it.value }
            } else {
                listOf(resolved)
            }
            for (part in textParts) {
                if (remainingBlocks == 0) break
                remainingBlocks -= warmMarkdownCache(
                    content = part,
                    maxBlocks = remainingBlocks,
                    visited = visited,
                    renderer = renderer,
                    warmCodeDark = warmCodeDark,
                    emphasizedColor = emphasizedColor,
                )
            }
            if (remainingBlocks == 0) break
        }
        maxBlocks - remainingBlocks
    }
}

private fun splitDraft(raw: String): Pair<String, AlieSticker?> {
    val sticker = attachedDraftSticker(raw)
    val text = sticker?.let { raw.removeSuffix(it.token).removeSuffix("\n") } ?: raw
    return text to sticker
}

/** 首屏可交互后继续向前预热。按批让出后台线程，切换路径时旧任务可以取消。 */
private suspend fun warmActivePath(
    messages: List<UiMessage>,
    renderer: FormulaRenderer?,
    warmCodeDark: Boolean,
    emphasizedColor: Color,
) = withContext(Dispatchers.Default) {
    val visited = HashSet<String>()
    val recentBlocks = warmChatMarkdown(
        markdownTailCandidates(messages),
        visited = visited,
        renderer = renderer,
        warmCodeDark = warmCodeDark,
        emphasizedColor = emphasizedColor,
    )
    var remaining = MarkdownStateCacheMax - MarkdownWarmCacheReserve - recentBlocks
    var end = messages.size - MarkdownWarmTailSize
    while (end > 0 && remaining > 0) {
        delay(16)
        val start = (end - MarkdownWarmBatchSize).coerceAtLeast(0)
        val candidates = messages.subList(start, end).asReversed().filter { it.warmsMarkdown() }
        remaining -= warmChatMarkdown(
            candidates, remaining, visited, renderer,
            warmCodeDark = warmCodeDark, emphasizedColor = emphasizedColor,
        )
        end = start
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
     * 生图面板是否打开。由外面持有：底部「生图」标签就是打开这块面板（见 RootTabs），
     * 面板自己关掉时通过 [onMediaPanelOpenChange] 告诉外面切回「聊天」。
     */
    mediaPanelOpen: Boolean = false,
    onMediaPanelOpenChange: (Boolean) -> Unit = {},
    /** 语音聊天盖满全屏时通知外面（收起底部标签栏）。 */
    onVoiceChatOpenChange: (Boolean) -> Unit = {},
    /** 从超级岛 / 通知栏点回正在进行的实时语音通话。 */
    openVoiceCallRequested: Boolean = false,
    onVoiceCallRequestHandled: () -> Unit = {},
    /** 从系统分享或全局划词菜单传入的内容。 */
    incomingShare: PreparedExternalShare? = null,
    onIncomingShareConsumed: () -> Unit = {},
    /** 点击周刊拆封信封横幅 → 直达对应一期阅读器。 */
    onOpenZineIssue: (String) -> Unit = {},
    /** 从主动记忆轻触达通知点进聊天页。 */
    memoryCheckIn: MemoryCheckInLaunch? = null,
    onMemoryCheckInDismissed: () -> Unit = {},
    /** 跳转到记忆库管理页。 */
    onOpenMemory: () -> Unit = {},
    /** 跳转到设置里的角色形象与画风工坊（可选）。 */
    onOpenCharacterStudio: (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    val context = LocalContext.current

    var panel by remember { mutableStateOf(InputPanelState.NONE) }
    var pendingPanel by remember { mutableStateOf<InputPanelState?>(null) }
    val composerKey = vm.currentConversationId.orEmpty()
    val composer = remember(vm, composerKey) { vm.composerFor(composerKey) }
    val stickerStore = remember(context) { (context.applicationContext as App).container.settingsStore }
    var deleteTarget by remember { mutableStateOf<UiMessage?>(null) }

    /**
     * 两条编辑路径，对应两种真实需求：
     * - 用户消息：**复用输入栏**（官方做法）。一个发送键 = 保存并重发，
     *   不必让用户在"仅改文字 / 编辑并重发"之间做选择 —— 改了提问，
     *   旧回答本来就没意义了。
     * - AI 回复：弹窗二选一。「保存」只留一个新版本；「保存并发送」
     *   还会据此继续往下生成。
     */
    val editId by remember(composer) { derivedStateOf { composer.editing.value?.id } }
    var aiEditTarget by composer.aiEditing
    var aiEditText by composer.aiEditText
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
    var recording by remember(draftScope) {
        mutableStateOf<com.simplechat.app.media.offline.OfflineSenseVoiceEngine.Recording?>(null)
    }
    var offlineTranscribing by remember(draftScope) { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(draftScope, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) recording?.stop()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            recording?.stop()
        }
    }
    var voiceChatOpen by rememberSaveable { mutableStateOf(false) }
    var voiceChatEverOpened by rememberSaveable { mutableStateOf(false) }
    var startNewCallOnEntry by remember { mutableStateOf(false) }
    var voiceCallConfirmOpen by remember { mutableStateOf(false) }
    var activeShareSheet by remember { mutableStateOf<PreparedExternalShare?>(null) }
    var submittingShareId by remember { mutableStateOf<String?>(null) }
    var shareSubmitError by remember(activeShareSheet?.id) { mutableStateOf<String?>(null) }
    val latestVoiceChatOpenChange by rememberUpdatedState(onVoiceChatOpenChange)
    LaunchedEffect(voiceChatOpen) {
        if (voiceChatOpen) voiceChatEverOpened = true
        latestVoiceChatOpenChange(voiceChatOpen)
    }
    LaunchedEffect(openVoiceCallRequested) {
        if (openVoiceCallRequested) {
            voiceCallConfirmOpen = false
            if (isVoiceCallLive()) {
                startNewCallOnEntry = false
                voiceChatOpen = true
            }
            onVoiceCallRequestHandled()
        }
    }
    // 语音页开着时整页被换走（比如点了每日事宜提醒通知）：外面别一直以为它还盖着
    DisposableEffect(Unit) { onDispose { latestVoiceChatOpenChange(false) } }

    /** 附件相关的报错。与网络错误分开 —— 后者是 vm.banner，语义不同。 */
    var attachError by remember { mutableStateOf<String?>(null) }

    /** 粘贴链接即抓取正文：状态句柄下沉到输入区读取，ChatScreen 仅在提交拦截时按需读取 `.value`。 */
    val httpClient = appContainer.httpClient
    val fetchingWebUrlState = remember(draftScope) { mutableStateOf<String?>(null) }

    /*
     * ── 语音输入 / 朗读 ──────────────────────────────────
     *
     * `voiceBase` 记住"按下麦克风之前输入框里已经有什么"：系统的中间结果是
     * **累计全文**（不是增量），所以每次都用 base + 最新结果重写，
     * 而不是往上追加 —— 否则说到第三个字时输入框里会出现三份前两个字。
     */
    var voiceBase by remember { mutableStateOf("") }
    var speechError by remember { mutableStateOf<String?>(null) }
    // VoiceInputEnabled == false 时跳过初始化，消除每次进页的 SpeechRecognizer.isRecognitionAvailable Binder IPC。
    val voice = if (VoiceInputEnabled) {
        rememberVoiceInput(onText = { text ->
            val (_, currentSticker) = splitDraft(composer.input.value)
            composer.input.value = withDraftSticker(voiceBase + text, currentSticker)
        })
    } else null
    val haptic = LocalHapticFeedback.current
    // 音色来自设置：设置里换一个，回到对话页立即生效（见 SpeechOutput 的 applyVoice）
    val speaker = rememberCloudSpeechOutput()

    fun openVoiceChat() {
        speaker.stop()
        startNewCallOnEntry = !isVoiceCallLive()
        voiceChatOpen = true
    }

    fun closeVoiceChat() {
        voiceChatOpen = false
        startNewCallOnEntry = false
    }

    fun startOfflineVoiceNow() {
        if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
            vm.currentConversationId.orEmpty() != composer.key || composer.editing.value?.id != editId ||
            recording != null || offlineTranscribing || !composer.loaded || vm.isSubmittingChatInput
        ) return
        speaker.stop()
        val offlineSenseVoice = appContainer.offlineSenseVoice
        val capture = offlineSenseVoice.startRecording()
        if (capture == null) {
            speechError = Res.get(R.string.offline_asr_mic_failed)
            return
        }
        recording = capture
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        draftScope.launch {
            try {
                val audio = capture.audio.await()
                recording = null
                offlineTranscribing = true
                val result = offlineSenseVoice.transcribe(audio)
                if (vm.currentConversationId.orEmpty() != composer.key || composer.editing.value?.id != editId) return@launch
                val spoken = result.text.trim()
                if (spoken.isNotEmpty()) {
                    val emotionNote = if (offlineAsrManager.preferences.value.includeEmotionHint && result.emotion.isExpressive) {
                        val emoLabel = when (result.emotion) {
                            com.simplechat.app.media.offline.SenseVoiceEmotion.HAPPY -> Res.get(R.string.offline_asr_emo_happy)
                            com.simplechat.app.media.offline.SenseVoiceEmotion.SAD -> Res.get(R.string.offline_asr_emo_sad)
                            com.simplechat.app.media.offline.SenseVoiceEmotion.ANGRY -> Res.get(R.string.offline_asr_emo_angry)
                            com.simplechat.app.media.offline.SenseVoiceEmotion.FEARFUL -> Res.get(R.string.offline_asr_emo_fearful)
                            com.simplechat.app.media.offline.SenseVoiceEmotion.SURPRISED -> Res.get(R.string.offline_asr_emo_surprised)
                            com.simplechat.app.media.offline.SenseVoiceEmotion.DISGUSTED -> Res.get(R.string.offline_asr_emo_disgusted)
                            else -> ""
                        }
                        if (emoLabel.isNotBlank()) " " + Res.get(R.string.offline_asr_emotion_cue, emoLabel) else ""
                    } else ""
                    composer.input.value = appendOfflineTranscript(composer.input.value, spoken + emotionNote)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                speechError = e.userMessage()
            } finally {
                capture.stop()
                recording = null
                offlineTranscribing = false
            }
        }
    }

    var permissionDraft by remember { mutableStateOf<CoroutineScope?>(null) }
    val offlineMicLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val requestedHere = permissionDraft === draftScope
        permissionDraft = null
        if (requestedHere) {
            if (granted) startOfflineVoiceNow() else speechError = Res.get(R.string.offline_asr_mic_denied)
        }
    }

    fun toggleOfflineVoice() {
        if (offlineTranscribing) return
        recording?.let {
            it.stop()
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startOfflineVoiceNow()
        } else {
            permissionDraft = draftScope
            offlineMicLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }

    fun requestVoiceChat() {
        focusManager.clearFocus()
        keyboard?.hide()
        pendingPanel = null
        panel = InputPanelState.NONE
        if (isVoiceCallLive()) {
            voiceChatOpen = true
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
        pendingPanel = null
        panel = InputPanelState.NONE
        if (vm.shouldHoldForMedication()) {
            applyShareToComposer(share.copy(text = prompt), startNewChat)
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

    /*
     * 麦克风权限的当前状态。
     *
     * 要**可观察**：用户可能在系统设置里刚授权完回来，这时"长按说话"应该立刻可用，
     * 而不是等下一次重组才悄悄生效。授权回调里也主动刷一次。
     */
    /** 松手后是否要直接发送；以及驱动发送的信号值。 */
    var sendAfterVoice by remember { mutableStateOf(false) }
    var voiceSendSignal by remember { mutableStateOf(0) }

    var hasMicrophonePermission by remember {
        mutableStateOf(
            VoiceInputEnabled &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val microphonePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasMicrophonePermission = granted
        if (granted && voice != null) {
            voiceBase = splitDraft(composer.input.value).first
            voice.start()
        } else if (!granted) {
            speechError = Res.get(R.string.voice_permission_denied)
        }
    }

    // 松手后：识别一结束就发送；没识别到字则提示，不弹键盘
    val voiceListening = voice?.state?.listening == true
    LaunchedEffect(voiceListening) {
        if (!voiceListening && sendAfterVoice) {
            sendAfterVoice = false
            if (composer.input.value.isBlank()) {
                speechError = Res.get(R.string.voice_empty)
            } else {
                voiceSendSignal++
            }
        }
    }

    /** 点麦克风：没在录 → 先确认权限再开录；正在录 → 收尾并出结果。 */
    fun toggleVoice() {
        val activeVoice = voice ?: return
        if (activeVoice.state.listening) {
            activeVoice.stop()
            return
        }
        // 用可观察的那份状态，避免"设置里刚授权过、这里还认为没权限"
        if (hasMicrophonePermission) {
            voiceBase = splitDraft(composer.input.value).first
            activeVoice.start()
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // 识别失败 / 朗读失败都以 banner 告知：与附件报错同一套呈现
    val voiceError = voice?.state?.error
    LaunchedEffect(voiceError) {
        voiceError?.let {
            speechError = it
            voice?.consumeError()
        }
    }
    LaunchedEffect(speaker.error) {
        speaker.error?.let {
            speechError = it
            speaker.consumeError()
        }
    }

    /** 全屏查看的图片：本条的全部图片 + 当前点开的那张。 */
    var viewingImage by remember { mutableStateOf<Pair<List<Attachment>, Attachment>?>(null) }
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
        pendingPanel = null
        panel = InputPanelState.NONE
    }
    val chatSuggestions = vm.pendingMemorySuggestions
    LaunchedEffect(chatSuggestions.isEmpty()) {
        if (chatSuggestions.isEmpty()) reviewingChatSuggestions = false
    }

    LaunchedEffect(composer) {
        snapshotFlow { composer.draftText }.collectLatest {
            delay(DraftSaveDelayMs)
            vm.flushComposer(composer)
        }
    }

    // 用 snapshotFlow 订阅草稿与附件变化，避免 ChatScreen 顶层组合期读 composer.input 引发逐字整页重组。
    LaunchedEffect(composer) {
        var lastEditingId: String? = null
        var first = true
        snapshotFlow {
            Triple(composer.input.value, composer.pending.value, composer.editing.value)
        }.collectLatest { (rawInput, pendingAtts, editing) ->
            val editingChanged = editing?.id != lastEditingId
            if (!first && !editingChanged && rawInput.isNotEmpty()) {
                delay(120)
            }
            first = false
            lastEditingId = editing?.id
            vm.updatePendingComposerMetrics(rawInput, pendingAtts, editing)
        }
    }

    DisposableEffect(lifecycleOwner, composer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) vm.flushComposer(composer)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            vm.flushComposer(composer)
        }
    }

    /** 收起「修改输入」并还原编辑前的草稿。 */
    fun cancelEdit() {
        composer.editing.value = null
        composer.input.value = composer.beforeEdit.value
        composer.pending.value = composer.beforeEditAttachments.value
        composer.beforeEditAttachments.value = emptyList()
    }

    val parentTabActive = LocalTabActive.current
    val overlayOpen = mediaPanelOpen || voiceChatOpen
    val chatLayerActive = parentTabActive && !overlayOpen

    /*
     * 返回键：**先收界面上的临时状态，最后才轮到退出 App**。
     *
     * 写在最后的优先级最高（`OnBackPressedDispatcher` 是后添加的先响应），
     * 所以顺序是：面板 < 消息索引 < 修改输入 < AI 回复编辑弹窗。
     * 仅在聊天层处于前台且未被抽屉 / 生图 / 语音页遮盖时启用（`chatLayerActive`）。
     */
    /** 消息索引的手势状态（§34）—— 左滑跟手，从右侧滑出。 */
    val messageIndex = rememberMessageIndexDragState()
    BackHandler(enabled = chatLayerActive && (panel != InputPanelState.NONE || pendingPanel != null)) {
        pendingPanel = null
        panel = InputPanelState.NONE
    }
    BackHandler(enabled = chatLayerActive && messageIndex.isOpen) { messageIndex.collapse() }
    BackHandler(enabled = chatLayerActive && editId != null) { cancelEdit() }
    BackHandler(enabled = chatLayerActive && aiEditTarget != null) { aiEditTarget = null }



    // ── 导出当前对话 ──────────────────────────────────────
    val scope = rememberCoroutineScope()
    var exportHint by remember { mutableStateOf<String?>(null) }

    /** 系统文件选择器返回后，按选中的格式写出当前会话。 */
    suspend fun exportTo(uri: Uri, format: ExportFormat) {
        val text = when (format) {
            ExportFormat.Markdown -> vm.exportCurrentConversationMarkdown()
            ExportFormat.Text -> vm.exportCurrentConversationText()
            ExportFormat.Json -> vm.exportCurrentConversation()
        }
        if (text == null) {
            exportHint = Res.get(R.string.chat_export_empty)
            return
        }
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use {
                    it.write(text.toByteArray())
                } ?: error(Res.get(R.string.error_write_failed))
            }.isSuccess
        }
        exportHint = if (ok) Res.get(R.string.export_done) else Res.get(R.string.export_failed_short)
    }

    /** 导出文件名：会话标题去掉文件系统不认的字符。 */
    fun exportFileName(extension: String): String {
        val base = vm.conversationTitle()
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            // 40 个字符足够放下绝大多数标题；截断后把悬空的左括号/空白收掉，
            // 免得出现「…（副本 .md」这种切一半的名字
            .take(40)
            .trim()
            .trimEnd('（', '(', '[', '<', ' ', '·', '-', '_')
            .ifBlank { "conversation" }
        return "$base.$extension"
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) scope.launch { exportTo(uri, ExportFormat.Json) }
    }

    val exportMarkdownLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown"),
    ) { uri ->
        if (uri != null) scope.launch { exportTo(uri, ExportFormat.Markdown) }
    }

    val exportTextLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) scope.launch { exportTo(uri, ExportFormat.Text) }
    }

    // ── 附件 ──────────────────────────────────────────────
    //
    // 三个入口都用系统能力，且**都不需要申请任何权限**：
    // - 拍照走 ACTION_IMAGE_CAPTURE + FileProvider（相机 App 自己持有相机权限）
    // - 图片走 PickVisualMedia（系统相册选择器）
    // - 文件走 OpenDocument
    // 刻意不申请 READ_MEDIA_IMAGES 之类的权限 —— 为了一个附件功能
    // 弹一堆系统授权，性价比太差。

    /** 附件读取失败/超限时的统一反馈。 */
    fun onImportFailed(message: String?) {
        attachError = message ?: Res.get(R.string.attach_read_failed)
    }

    /*
     * 相机要往一个 URI 里写，所以得先在启动前把它建好、记下来，
     * 回来时才知道去读哪个文件（`TakePicture` 的回调只给一个 Boolean）。
     */
    var captureUri by remember { mutableStateOf<Uri?>(null) }

    val cameraPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { ok ->
        val uri = captureUri
        captureUri = null
        if (uri == null) return@rememberLauncherForActivityResult
        if (!ok) {
            // 用户取消了拍摄 —— 中转文件已经在磁盘上，顺手清掉
            AttachmentImport.discardCapture(context, uri)
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            AttachmentImport.image(context, uri)
                .onSuccess { composer.pending.value = composer.pending.value + it }
                .onFailure { onImportFailed(it.userMessage()) }
            AttachmentImport.discardCapture(context, uri)
        }
    }

    fun pickCamera() {
        val uri = runCatching { AttachmentImport.newCaptureUri(context) }.getOrNull()
        if (uri == null) {
            onImportFailed(Res.get(R.string.attach_camera_file_failed))
            return
        }
        captureUri = uri
        cameraPicker.launch(uri)
    }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            AttachmentImport.image(context, uri)
                .onSuccess { composer.pending.value = composer.pending.value + it }
                .onFailure { onImportFailed(it.userMessage()) }
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            /*
             * 一个入口认三种东西：PDF（渲染成图）、docx（抽文本）、
             * 以及其余一律按纯文本试。格式按**文件头**判定，不看扩展名。
             */
            AttachmentImport.document(context, uri)
                .onSuccess { result ->
                    composer.pending.value = composer.pending.value + result.attachments
                    // 有损的地方要说出来（比如 PDF 只带了前 12 页）
                    result.note?.let { attachError = it }
                }
                .onFailure { onImportFailed(it.userMessage()) }
        }
    }

    /** 打开文件选择器。MIME 过滤刻意放到最宽，真正的把关在 `AttachmentImport.text`。 */
    fun pickFile() {
        /*
         * ⚠️ 这里刻意不用 MIME 过滤（传通配），而不是只挑 `text` 那一类。
         *
         * `.md` 在不同设备/提供者上被报成 `text/markdown`、`text/x-markdown`
         * 甚至 `application/octet-stream` —— 按 MIME 过滤会让用户在文件选择器里
         * **根本看不到自己的 md 文件**，那种"我的文件呢"比"选错了文件"
         * 更让人困惑。真正的把关放在 `AttachmentImport.text`：
         * 严格按 UTF-8 解码，二进制文件会直接报"看起来不是纯文本文件"。
         */
        filePicker.launch(arrayOf("*/*"))
    }

    /*
     * 滚动状态**按会话隔离**。
     *
     * 早先是一个 `rememberLazyListState()` 用到底。换会话时 LazyList 会按
     * "上一个会话的第一个可见条目**下标**"保持原位：新会话条数**更多**就停在
     * **中间**、**更少**就夹到**尾**、上一个恰好停在顶部就停在**头** ——
     * 这就是"有的从头、有的从尾、有的是随机中间"。
     *
     * ⚠️ 而且 `snapToBottomWhenReady()` 是**一次性**的：它跑完之后才发生那次重排，
     * 重排又把下标锚回去 —— 谁赢取决于时序，所以看起来是"随机"。
     * 换成按会话新建状态后起点恒为 0，"滚到底"就成了确定的事。
     *
     * 仍然用 `rememberSaveable`：`SaveableStateHolder` 靠它保住"从设置返回对话"的位置。
     */
    val listState = rememberSaveable(
        vm.currentConversationId,
        saver = LazyListState.Saver,
    ) {
        /*
         * ★ 下标给到"末尾之外"→ LazyList 布局时自动夹到最后一条 = **点进去就在底部**。
         * 官方同款（`ChatPageMessagesLoaded` 里用的是 `messages.size + 1`）。
         *
         * 这是**布局参数**，不是一次滚动：首帧就在底部，不需要测高度、不需要重试循环、
         * 不需要"贴底守卫"。之前 `ScrollToBottom.kt` 里写的"顶部为原点必须
         * scrollBy(超大) + 重试"是误诊 —— 那是"用滚动去追落点"的代价，不是方向的代价。
         */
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
        androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { buildMessageIndexEntries(vm.messages) }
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
    val compactedMessageCount by remember(vm) {
        derivedStateOf { vm.contextStats.compactedMessageCount }
    }
    val assistant = com.simplechat.app.ui.common.rememberAssistantProfile()
    var assistantCardOpen by remember { mutableStateOf(false) }
    var assistantEditOpen by remember { mutableStateOf(false) }

    /** 正在切换会话。此时列表被整份替换，禁止切换逻辑之外的打扰（见下方切换 LaunchedEffect）。 */
    var switchingConversation by remember { mutableStateOf(false) }

    /**
     * 路径重建后要保住的位置：`(目标下标, 目标的末尾在屏上的 y, 目标的旧高度)`。
     *
     * "末尾"= 操作栏（`‹ n/m › 📋 🔄 ✏️ 🗑`）所在处 —— 用户对"在底部"的定义。
     * 摆回去见下方那个 `SideEffect` 与紧随其后的修正 effect。
     */
    var pathAnchor by remember { mutableStateOf<Triple<Int, Int, Int>?>(null) }

    /** 换会话期间列表还没就位 —— 用来决定要不要显示转圈。 */
    var loadingConversation by remember { mutableStateOf(false) }

    /** 真正显示转圈。 */
    var showLoading by remember { mutableStateOf(false) }

    /*
     * 转圈的时机：**慢过一小会儿才转**。
     *
     * 先前是"读完库之后才知道是不是超长对话"，可那时慢的地方已经过去了 ——
     * 用户看到的是一段没有反馈的空白。现在改成按**耗时**判：
     * 大多数会话几十毫秒就出来了，来不及转圈；真慢的（几百条消息、带图片）才会亮 ——
     * 这也正好是用户看到"侧边栏动画卡住"的那一段。
     */
    LaunchedEffect(loadingConversation) {
        if (!loadingConversation) {
            showLoading = false
            return@LaunchedEffect
        }
        delay(SpinnerDelayMs)
        showLoading = true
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

    // 公式排版与代码块高亮预热使用当前主题和字号，与页面共享同一缓存。
    val formulaRenderer = LocalFormulaRenderer.current
    val darkTheme = LocalIsDarkTheme.current
    SideEffect { vm.isDarkTheme = darkTheme }
    LaunchedEffect(vm, formulaRenderer, darkTheme, colors.sayText) {
        snapshotFlow {
            if (vm.switching || vm.isStreaming) null
            else vm.currentConversationId to vm.messages.toList()
        }.collectLatest { settled ->
            if (settled != null) {
                warmActivePath(settled.second, formulaRenderer, warmCodeDark = darkTheme, emphasizedColor = colors.sayText)
            }
        }
    }

    /** 追加新消息后跟到底部（用户没离开时）。 */
    LaunchedEffect(messageCount) {
        if (switchingConversation) return@LaunchedEffect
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

    /*
     * 切换会话：**直接落到最新一条** + 一次快速交叉溶解。
     *
     * 直接整份换内容会硬切一下（列表瞬间变样），快速连点会话时尤其明显。
     * 顺序是"先透明 → 等新内容就位 → 滚到底 → 再淡入"：换内容的那一瞬
     * 全程不可见，所以看起来就是一次溶解，而不是旧内容闪一下又变成新内容。
     *
     * 用 alpha 而不是 `Crossfade`：Crossfade 的出场分支会被重组，
     * 而两个分支读的是同一份实时列表 —— 淡出的那一份早就变成新内容了。
     */
    val dissolve = remember { Animatable(1f) }
    val dissolving by remember { derivedStateOf { dissolve.value < 0.999f } }
    // 使用 rememberSaveable 记录已落位会话，避免重建或回切同一会话时误触发白屏溶解并覆盖滚动位置。
    var settledConversationId by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(vm.currentConversationId) {
        val id = vm.currentConversationId
        if (id == settledConversationId && !vm.switching) {
            switchingConversation = false
            dissolve.snapTo(1f)
            return@LaunchedEffect
        }
        val fromAnotherConversation = settledConversationId != null

        // 换会话 = 换了一份完全不同的内容，跟随状态一律重置
        pathAnchor = null
        pathRebuilding = false

        if (id == null) {
            settledConversationId = null
            switchingConversation = false
            dissolve.snapTo(1f)
            return@LaunchedEffect
        }

        /*
         * `switching` 兜个底：万一它没能回落（会话被删、任务被顶掉之类），
         * 消息区不能就这么停在透明状态 —— 那是"白屏"，比跳一下严重得多。
         */
        suspend fun awaitLoaded() = withTimeoutOrNull(SwitchLoadTimeoutMs) {
            snapshotFlow { vm.switching }.first { !it }
        }

        switchingConversation = true
        loadingConversation = fromAnotherConversation
        try {
            settledConversationId = null
            /*
             * 立刻透明，**不做淡出动画** —— 首次打开也一样。
             *
             * 顶部为原点之后，"落到最新一条"不再是布局参数一次到位的事：
             * `firstVisibleItemIndex = Int.MAX_VALUE` 只能夹到最后一条的**顶部**，
             * 而它的高度是逐帧才长到真实的。所以有一段"往上追"的过程，
             * 把它一起盖进透明里，用户就只看到一次干净的淡入。
             */
            dissolve.snapTo(0f)
            awaitLoaded()


            /*
             * ★ 首屏贴底必须**逐帧补**，不能只滚一次。
             *
             * 列表总高是随文字布局逐帧长到真实的：一次 `scrollBy(超大)` 只能夹到
             * **当时**已知内容的末尾，下一帧内容更高就又不到底了
             * （实测日志：滚完之后 fvi=9/off=0，停在最后一条的顶部）。
             * 所以在有界窗口内每帧补一次，直到真的贴底。
             */
            val target = vm.messageJump?.takeIf { it.conversationId == id }
            val targetIndex = target?.let { jump -> vm.messages.indexOfFirst { it.id == jump.messageId } } ?: -1
            if (targetIndex >= 0) {
                detached = true
                listState.scrollToItem(targetIndex)
            } else withTimeoutOrNull(BottomSettleMs) {
                // 等**稳定 3 帧**再收工：第一次 atBottom=true 不代表终点，
                // 长消息的文字布局还会再长几帧（实测差了一整截）。
                var stable = 0
                while (stable < 3) {
                    listState.scrollToBottom()
                    withFrameNanos { }
                    stable = if (listState.isAtBottom()) stable + 1 else 0
                }
            }
            settledConversationId = id
            dissolve.animateTo(1f, tween(SwitchFadeInMs, easing = MotionEasing))
        } finally {
            switchingConversation = false
            loadingConversation = false
        }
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
        if (recording != null || offlineTranscribing) {
            android.widget.Toast.makeText(context, R.string.draft_wait_offline_voice, android.widget.Toast.LENGTH_SHORT).show()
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
            vm.flushComposer(composer)
            scope.launch { if (composer.key == vm.currentConversationId.orEmpty()) dismissInput() }
        }
        if (target != null) {
            requestResend(target, submitted.text, submitted.attachments, ::onStored)
        } else {
            vm.send(submitted.text, submitted.attachments, onStored = ::onStored)
        }
    }

    // ── 每日事宜打卡联动 ──────────────────────────────────────
    /*
     * 过了提醒时间还没打卡：输入栏上方挂提醒条；严格模式下发消息先弹窗。
     * 弹窗里选「拍照打卡」→ 打卡成功后**刚才那条自动发出**（输入框里的内容一直没动）。
     */
    var medicationGateOpen by remember { mutableStateOf(false) }
    var sendAfterCheckIn by rememberSaveable { mutableStateOf(false) }
    var medicationNotice by remember { mutableStateOf<String?>(null) }
    val medicationCapture = rememberMedicationCapture { result ->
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
        if (vm.shouldHoldForMedication()) {
            dismissInput()
            medicationGateOpen = true
            return
        }
        submitInput()
    }

    fun pickSticker(sticker: AlieSticker) {
        if (vm.isStreaming || !composer.loaded || composer.key != vm.currentConversationId.orEmpty()) return
        val (typed, currentSticker) = splitDraft(composer.input.value)
        val sendNow = typed.isBlank() &&
            composer.pending.value.isEmpty() &&
            currentSticker == null &&
            composer.editing.value == null
        composer.input.value = withDraftSticker(typed, sticker)
        pendingPanel = null
        panel = InputPanelState.NONE
        if (sendNow) onSendPressed()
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
                        .messageIndexDrag(messageIndex),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (switchingConversation || dissolving)
                                    Modifier.graphicsLayer { alpha = dissolve.value } else Modifier
                            )
                            // 点消息区空白处收键盘；不消费事件，气泡照常可点
                            .dismissKeyboardOnTouch(),
                    ) {
                        val viewportPadding = rememberComposerPadding(
                            fixed = PaddingValues(top = topBarPadding),
                            composerInset = composerInset,
                            bottomTabInset = bottomTabInset,
                            imeSuppressed = imeSuppressed,
                            navBarInsets = navBarInsets,
                            imeInsets = imeInsets,
                        )
                        if (messageCount == 0) {
                            // 空态也要避开顶栏和输入栏，否则"一起创作吧"会压在输入框上
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(viewportPadding),
                            ) {
                                EmptyState(
                                    assistantName = assistant.name,
                                    onSuggestion = { text ->
                                        val (_, currentSticker) = splitDraft(composer.input.value)
                                        composer.input.value = withDraftSticker(text, currentSticker)
                                        onSendPressed()
                                    },
                                    modifier = Modifier.align(Alignment.TopCenter),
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
                                speakingId = if (ReadAloudEnabled) speaker.speakingId else null,
                                speechLoadingId = if (ReadAloudEnabled) speaker.loadingId else null,
                                autoCollapseThinking = vm.autoCollapseThinking,
                                onSpeak = { message ->
                                    // 朗读正文（不是时间线里的过程文字）：用户要听的是回答本身
                                    if (ReadAloudEnabled) speaker.toggle(message.id, message.withoutAssistantCitations(message.visibleStickerText()))
                                },
                                onRespeak = { message ->
                                    if (ReadAloudEnabled) speaker.regenerate(message.id, message.withoutAssistantCitations(message.visibleStickerText()))
                                },
                                onEdit = { message ->
                                    if (message.role == MessageRole.USER) {
                                        if (composer.editing.value == null) {
                                            composer.beforeEdit.value = composer.input.value
                                            composer.beforeEditAttachments.value = composer.pending.value
                                        }
                                        composer.editing.value = message
                                        composer.input.value = message.content
                                        // 附件跟着进输入栏 —— 改错别字不该顺手把图丢了
                                        composer.pending.value = message.attachments
                                        pendingPanel = null
                                        panel = InputPanelState.NONE
                                    } else {
                                        aiEditText = message.content
                                        aiEditTarget = message
                                    }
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
                                    val images = message.attachments.filter { it.isImage }
                                    viewingImage = (if (attachment in images) images else images + attachment) to attachment
                                },
                                onRetry = { message ->
                                    // 同「重新生成」：换成一条空的流式回复 → 不锚，跟到底部看它写
                                    detached = false
                                    vm.retryMessage(message)
                                },
                            )
                        }
                    }

                    ChatTopBar(
                        profile = assistant,
                        onMenu = {
                            dismissInput()
                            pendingPanel = null
                            onOpenDrawer()
                        },
                        onOpenCard = {
                            dismissInput()
                            assistantCardOpen = true
                        },
                        onVoiceChat = ::requestVoiceChat,
                        onNewChat = {
                            dismissInput()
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
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .onSizeChanged { topBarHeight = it.height },
                    )

                    /*
                     * 换会话时的白屏转圈。
                     *
                     * 只在"切换会话"且**等了一小会儿还没就位**时出现：短会话一闪而过，
                     * 没必要闪个圈；长消息排版慢，这时给个明确的"在加载"，
                     * 比让人看着列表自己往下滑要好。
                     */
                    if (showLoading) {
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
                            .fillMaxHeight(),
                    )

                    val atBottom by rememberIsAtBottom(listState)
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
                        visible = messageCount > 0 && detached && !atBottom,
                        // 生成中在按钮外圈转一圈进度环；生成完自动消失
                        generating = vm.isStreaming,
                        onClick = {
                            // 用户显式要"看最新的" —— 这是少数几个该主动滚动的地方之一
                            detached = false
                            scope.launch { listState.scrollToBottom() }
                        },
                        modifier = Modifier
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
                            ),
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
                            .bottomInsetPadding {
                                effectiveBottomInsetPx(bottomTabInset, imeSuppressed, navBarInsets, imeInsets)
                            },
                    ) {
                        ChatComposerArea(
                            vm = vm,
                            composer = composer,
                            editId = editId,
                            draftScope = draftScope,
                            scope = scope,
                            panel = panel,
                            onPanelChange = { next ->
                                pendingPanel = null
                                panel = next
                            },
                            onOpenPanel = ::openPanel,
                            onOpenVoiceChat = { voiceChatOpen = true },
                            onMediaPanelOpenChange = onMediaPanelOpenChange,
                            onOpenZineIssue = onOpenZineIssue,
                            onOpenImageGeneration = {
                                openImageGeneration(
                                    splitDraft(composer.input.value).first,
                                    composer.pending.value.filter { it.isImage },
                                )
                            },
                            imageToolNotice = imageToolNotice,
                            onDismissImageToolNotice = { imageToolNotice = null },
                            zineStore = zineStore,
                            memoryCheckIn = memoryCheckIn,
                            onMemoryCheckInDismissed = onMemoryCheckInDismissed,
                            medicationSaving = medicationCapture.saving,
                            onMedicationCheckIn = { medicationCapture.launch() },
                            medicationNotice = medicationNotice,
                            onDismissMedicationNotice = { medicationNotice = null },
                            attachError = attachError,
                            onAttachError = { attachError = it },
                            speechError = speechError,
                            onDismissSpeechError = { speechError = null },
                            stickerStore = stickerStore,
                            onPickCamera = ::pickCamera,
                            onPickImage = {
                                imagePicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                            onPickFile = ::pickFile,
                            onPickSticker = ::pickSticker,
                            onOpenCharacterStudio = onOpenCharacterStudio,
                            exportHint = exportHint,
                            onExportMarkdown = if (vm.currentConversationId != null) {
                                {
                                    exportHint = null
                                    exportMarkdownLauncher.launch(exportFileName("md"))
                                }
                            } else null,
                            onExportText = if (vm.currentConversationId != null) {
                                {
                                    exportHint = null
                                    exportTextLauncher.launch(exportFileName("txt"))
                                }
                            } else null,
                            onExportJson = if (vm.currentConversationId != null) {
                                {
                                    exportHint = null
                                    exportJsonLauncher.launch(exportFileName("json"))
                                }
                            } else null,
                            httpClient = httpClient,
                            fetchingWebUrlState = fetchingWebUrlState,
                            chatSuggestions = chatSuggestions,
                            voiceChatOpen = voiceChatOpen,
                            showActiveVoiceCallBar = voiceChatEverOpened || appContainer.isVoiceCallSessionInitialized,
                            onReviewChatSuggestions = { reviewingChatSuggestions = true },
                            onDismissReviewChatSuggestions = { reviewingChatSuggestions = false },
                            onOpenPendingAttachment = { spec ->
                                viewingImage = composer.pending.value.filter { it.isImage } to spec
                            },
                            onCancelEdit = ::cancelEdit,
                            onRequestVoiceChat = ::requestVoiceChat,
                            voice = voice,
                            hasMicrophonePermission = hasMicrophonePermission,
                            onVoiceHoldStart = {
                                val activeVoice = voice
                                if (activeVoice != null) {
                                    voiceBase = splitDraft(composer.input.value).first
                                    val wasListening = activeVoice.state.listening
                                    activeVoice.start()
                                    if (!wasListening && activeVoice.state.listening) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                }
                            },
                            onVoiceHoldEnd = {
                                sendAfterVoice = true
                                voice?.stop()
                            },
                            onVoiceHoldCancel = {
                                sendAfterVoice = false
                                voice?.cancel()
                            },
                            voiceSendSignal = voiceSendSignal,
                            offlineAsrManager = offlineAsrManager,
                            offlineVoiceRecording = recording != null,
                            offlineVoiceTranscribing = offlineTranscribing,
                            onToggleOfflineVoice = ::toggleOfflineVoice,
                            onSend = ::onSendPressed,
                            modifier = Modifier
                                .fillMaxWidth()
                                .onSizeChanged { composerInset.contentHeightPx = it.height },
                        )
                    }

                    /*
                     * 消息索引（§34）—— **盖在最上面**：索引开着的时候输入栏、回到底部、
                     * 面板统统按不动，用户就是在找路。点遮罩即收。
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
                        onSwitchBranch = { targetId ->
                            detached = true
                            vm.switchToBranch(targetId)
                        },
                        onRenameBranch = vm::renameBranch,
                        modifier = Modifier.fillMaxSize(),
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
                    draft = imageDraft,
                    conversationId = composerKey.ifEmpty { null },
                    conversationTitle = conversationTitles[composerKey] ?: vm.conversationTitle(),
                    conversationTitles = conversationTitles,
                    canGenerateRequest = vm.canGenerateImage,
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

    // ── AI 回复编辑：只有这一处需要区分「保存」与「保存并发送」────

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

    aiEditTarget?.let { target ->
        AiEditDialog(
            value = aiEditText,
            onValueChange = { aiEditText = it },
            onDismiss = { aiEditTarget = null },
            onSave = { text ->
                vm.editMessage(target, text, resend = false) {
                    if (aiEditTarget?.id == target.id && aiEditText == text) aiEditTarget = null
                }
            },
            onSaveAndSend = { text ->
                requestResend(target, text, target.attachments) {
                    if (aiEditTarget?.id == target.id && aiEditText == text) aiEditTarget = null
                }
            },
        )
    }



    // ── 图片放大查看 ──────────────────────────────────────

    viewingImage?.let { (all, one) ->
        AttachmentViewerDialog(
            images = all,
            initial = one,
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
            initialKind = VaultCardKind.STYLE,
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

/**
 * 底部输入区独立子组合：将 `composer.input` / `typedDraft` / `selectedSticker` / `draftWebUrls` /
 * `vm.contextStats` / `zineState` / `offlineAsrState` 的读取全部下沉到本作用域与内层 [ChatInputBarSection]，
 * 使击键打字与上下文估算刷新完全不触发顶层 [ChatScreen] 和 [MessageList] 重组。
 */
@Composable
private fun ChatComposerArea(
    vm: ChatViewModel,
    composer: ChatViewModel.Composer,
    editId: String?,
    draftScope: CoroutineScope,
    scope: CoroutineScope,
    panel: InputPanelState,
    onPanelChange: (InputPanelState) -> Unit,
    onOpenPanel: (InputPanelState) -> Unit,
    onOpenVoiceChat: () -> Unit,
    onMediaPanelOpenChange: (Boolean) -> Unit,
    onOpenZineIssue: (String) -> Unit,
    onOpenImageGeneration: () -> Unit,
    imageToolNotice: String?,
    onDismissImageToolNotice: () -> Unit,
    zineStore: com.simplechat.app.zine.ZineStore,
    memoryCheckIn: MemoryCheckInLaunch?,
    onMemoryCheckInDismissed: () -> Unit,
    medicationSaving: Boolean,
    onMedicationCheckIn: () -> Unit,
    medicationNotice: String?,
    onDismissMedicationNotice: () -> Unit,
    attachError: String?,
    onAttachError: (String?) -> Unit,
    speechError: String?,
    onDismissSpeechError: () -> Unit,
    stickerStore: com.simplechat.app.data.SettingsStore,
    onPickCamera: () -> Unit,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    onPickSticker: (AlieSticker) -> Unit,
    onOpenCharacterStudio: (() -> Unit)? = null,
    exportHint: String?,
    onExportMarkdown: (() -> Unit)?,
    onExportText: (() -> Unit)?,
    onExportJson: (() -> Unit)?,
    httpClient: okhttp3.OkHttpClient,
    fetchingWebUrlState: MutableState<String?>,
    chatSuggestions: List<VoiceMemoryExtractor.Candidate>,
    voiceChatOpen: Boolean,
    showActiveVoiceCallBar: Boolean,
    onReviewChatSuggestions: () -> Unit,
    onDismissReviewChatSuggestions: () -> Unit,
    onOpenPendingAttachment: (Attachment) -> Unit,
    onCancelEdit: () -> Unit,
    onRequestVoiceChat: () -> Unit,
    voice: VoiceInputController?,
    hasMicrophonePermission: Boolean,
    onVoiceHoldStart: () -> Unit,
    onVoiceHoldEnd: () -> Unit,
    onVoiceHoldCancel: () -> Unit,
    voiceSendSignal: Int,
    offlineAsrManager: com.simplechat.app.media.offline.OfflineAsrModelManager,
    offlineVoiceRecording: Boolean,
    offlineVoiceTranscribing: Boolean,
    onToggleOfflineVoice: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val zineState by zineStore.flow.collectAsStateWithLifecycle()
    val bannerMotion = rememberMotionEnabled()

    Column(modifier = modifier) {
        if (showActiveVoiceCallBar) {
            ActiveVoiceCallBar(
                onOpenCall = onOpenVoiceChat,
            )
        }
        ActiveImageGenBar(
            onOpenRecord = { record ->
                if (record.sourceConversationId.isNotBlank() &&
                    record.sourceConversationId != vm.currentConversationId
                ) {
                    vm.openConversation(record.sourceConversationId)
                }
                if (record.managedReply) {
                    onMediaPanelOpenChange(true)
                }
            },
        )
        imageToolNotice?.let { msg ->
            BannerBar(message = msg, onDismiss = onDismissImageToolNotice)
        }

        // 周日晚待拆封手账周刊信封横幅（不打断对话流，点击直接拆封）
        zineState.pendingBannerIssue?.let { pendingZine ->
            ZineArrivalBanner(
                issue = pendingZine,
                onOpen = { onOpenZineIssue(pendingZine.id) },
                onDismiss = { zineStore.dismissArrivalBanner(pendingZine.id) },
            )
        }

        // 主动记忆轻触达问候条（点「聊聊这个」一键预填话题并开始新对话）
        memoryCheckIn?.let { checkIn ->
            MemoryCheckInBanner(
                checkIn = checkIn,
                onReply = {
                    val prompt = if (checkIn.topic.isNotBlank()) {
                        context.getString(R.string.memory_checkin_reply_prefill_topic, checkIn.topic)
                    } else {
                        context.getString(R.string.memory_checkin_reply_prefill)
                    }
                    vm.insertSharedContentIntoNewChat(prompt, emptyList())
                    onMemoryCheckInDismissed()
                },
                onDismiss = onMemoryCheckInDismissed,
            )
        }

        vm.medication?.takeIf { MedicationNudge.showBanner(it) }?.let { status ->
            MedicationBanner(
                status = status,
                saving = medicationSaving,
                onCheckIn = onMedicationCheckIn,
            )
        }

        medicationNotice?.let { message ->
            BannerBar(message = message, onDismiss = onDismissMedicationNotice)
        }

        vm.banner?.let { message ->
            BannerBar(message = message, onDismiss = { vm.dismissBanner() })
        }

        attachError?.let { message ->
            BannerBar(message = message, onDismiss = { onAttachError(null) })
        }

        speechError?.let { message ->
            BannerBar(message = message, onDismiss = onDismissSpeechError)
        }

        // ── 面板零：附件与设置 ────────────────────────────────
        // 与下面三个面板**同一个容器**（浮在输入栏上方的卡片），
        // 不是 Material 的 ModalBottomSheet —— 那个满宽、自带蒙版，
        // 摆在应用里和输入栏对不齐，是另一套语言。
        InputPanel(
            visible = panel == InputPanelState.ATTACH,
            modifier = Modifier.padding(bottom = 10.dp),
        ) {
            AttachmentPanelContent(
                onCapture = {
                    // 先收面板再拉起相机，否则拍完回来它还挂着
                    onPanelChange(InputPanelState.NONE)
                    onPickCamera()
                },
                onPickImage = {
                    // 先收面板再拉起系统选择器，否则选完回来它还挂着
                    onPanelChange(InputPanelState.NONE)
                    onPickImage()
                },
                onPickFile = {
                    onPanelChange(InputPanelState.NONE)
                    onPickFile()
                },
                onOpenSettings = { onOpenPanel(InputPanelState.SETTINGS) },
                onGenerateImage = onOpenImageGeneration,
            )
            StickerPreference(vm.assistantStickersEnabled) { enabled ->
                scope.launch { stickerStore.setAssistantStickersEnabled(enabled) }
            }
        }
        InputPanel(
            visible = panel == InputPanelState.STICKERS,
            modifier = Modifier.padding(bottom = 10.dp),
        ) {
            val recentStickers by remember(stickerStore) {
                stickerStore.flow.map { it.recentStickerIds }.distinctUntilChanged()
            }.collectAsStateWithLifecycle(
                initialValue = remember(stickerStore) { stickerStore.currentOrDefault().recentStickerIds },
            )
            val (typed, selectedSticker) = splitDraft(composer.input.value)
            StickerPicker(
                recent = recentStickers,
                assistantEnabled = vm.assistantStickersEnabled,
                onAssistantChange = { enabled -> scope.launch { stickerStore.setAssistantStickersEnabled(enabled) } },
                canPick = composer.loaded && !vm.isStreaming,
                hasDraft = typed.isNotBlank() ||
                    selectedSticker != null ||
                    composer.pending.value.isNotEmpty() ||
                    composer.editing.value != null,
                onPick = onPickSticker,
                onOpenCharacterStudio = onOpenCharacterStudio?.let { open ->
                    {
                        onPanelChange(InputPanelState.NONE)
                        open()
                    }
                },
            )
        }

        // ── 面板一：思考档位 + 模型 ─────────────────────
        InputPanel(
            visible = panel == InputPanelState.THINKING,
            modifier = Modifier.padding(bottom = 10.dp),
        ) {
            ThinkingPanelContent(
                settings = vm.settings,
                onSettingsChange = { vm.updateSettings(it) },
                models = vm.models,
                modelGroups = vm.modelGroups,
                activeProfileId = vm.activeProfileId,
                onSelectModel = vm::selectModel,
                modelSelectionEnabled = vm.canSelectModel,
                onToggleModelThinking = vm::setCurrentModelThinking,
                offThinkingAsLow = vm.offThinkingAsLow,
                conversationModelLocked = vm.conversationModelLocked,
                canLockConversationModel = vm.currentConversationId != null,
                onToggleConversationModelLock = vm::toggleConversationModelLock,
                onRefreshModels = { vm.refreshModels() },
                refreshing = vm.refreshingModels,
                hint = vm.modelHint,
            )
        }

        // ── 面板二：统计 + 上下文压缩 ───────────────────
        InputPanel(
            visible = panel == InputPanelState.STATS,
            modifier = Modifier.padding(bottom = 10.dp),
        ) {
            ContextPanelContent(
                stats = vm.contextStats,
                compaction = vm.compaction,
                compacting = vm.compacting,
                compactPreview = vm.compactPreview,
                onCompact = { vm.compactContext() },
                onCancelCompact = { vm.cancelCompaction() },
                onClearCompaction = { vm.clearCompaction() },
                onUpdateSummary = { vm.updateCompactionSummary(it) },
                model = vm.settings.model,
                conversationCapOverride = vm.conversationContextCapOverride,
                effectiveCapTokens = vm.effectiveContextCapTokens,
                onConversationCapChange = vm::setConversationContextCap,
                conversationCompactionModeOverride = vm.conversationCompactionModeOverride,
                effectiveCompactionMode = vm.effectiveCompactionMode,
                onConversationCompactionModeChange = vm::setConversationCompactionMode,
                onEditModelWindow = vm::setCurrentModelWindowOverride,
            )
        }

        // ── 面板三：对话设置 ────────────────────────────
        InputPanel(
            visible = panel == InputPanelState.SETTINGS,
            modifier = Modifier.padding(bottom = 10.dp),
        ) {
            ConversationSettingsPanelContent(
                settings = vm.settings,
                contextCap = vm.effectiveContextCapTokens,
                onSettingsChange = { vm.updateSettings(it) },
                presets = vm.presets,
                conversationId = vm.currentConversationId,
                title = vm.conversationTitle(),
                /*
                 * 「新对话」也**可以**起名 —— 名字先当待用标题记下（§35），
                 * 建会话时一并落库，AI 起名那条路不再覆盖它。
                 */
                onTitleChange = { vm.renameCurrentConversation(it) },
                onExportMarkdown = onExportMarkdown,
                onExportText = onExportText,
                onExportJson = onExportJson,
                exportHint = exportHint,
                memoryPaused = vm.currentConversationMemoryPaused,
                onToggleMemoryPaused = vm::toggleCurrentConversationMemoryPaused,
            )
        }

        WebPageFetchBannerSection(
            vm = vm,
            composer = composer,
            editId = editId,
            draftScope = draftScope,
            httpClient = httpClient,
            fetchingWebUrlState = fetchingWebUrlState,
            onAttachError = onAttachError,
            bannerMotion = bannerMotion,
        )

        var lastChatSuggestions by remember(vm.currentConversationId) { mutableStateOf(chatSuggestions) }
        LaunchedEffect(chatSuggestions) {
            if (chatSuggestions.isNotEmpty()) lastChatSuggestions = chatSuggestions
        }
        AnimatedVisibility(
            visible = chatSuggestions.isNotEmpty() && !vm.isStreaming && !voiceChatOpen,
            enter = if (bannerMotion) {
                fadeIn(tween(180)) + expandVertically(tween(200, easing = MotionEasing))
            } else {
                EnterTransition.None
            },
            exit = if (bannerMotion) {
                fadeOut(tween(140)) + shrinkVertically(tween(180, easing = MotionEasing))
            } else {
                ExitTransition.None
            },
        ) {
            val visibleSuggestions = chatSuggestions.ifEmpty { lastChatSuggestions }
            if (visibleSuggestions.isEmpty()) return@AnimatedVisibility
            PendingMemorySuggestionBar(
                candidates = visibleSuggestions,
                onSaveAll = {
                    onDismissReviewChatSuggestions()
                    vm.savePendingMemorySuggestions(visibleSuggestions)
                },
                onReview = onReviewChatSuggestions,
                onDismiss = {
                    onDismissReviewChatSuggestions()
                    vm.dismissAllPendingMemorySuggestions()
                },
            )
        }

        ChatInputBarSection(
            vm = vm,
            composer = composer,
            panel = panel,
            onPanelChange = onPanelChange,
            onOpenPanel = onOpenPanel,
            onOpenPendingAttachment = onOpenPendingAttachment,
            onCancelEdit = onCancelEdit,
            onRequestVoiceChat = onRequestVoiceChat,
            voice = voice,
            hasMicrophonePermission = hasMicrophonePermission,
            onVoiceHoldStart = onVoiceHoldStart,
            onVoiceHoldEnd = onVoiceHoldEnd,
            onVoiceHoldCancel = onVoiceHoldCancel,
            voiceSendSignal = voiceSendSignal,
            offlineAsrManager = offlineAsrManager,
            offlineVoiceRecording = offlineVoiceRecording,
            offlineVoiceTranscribing = offlineVoiceTranscribing,
            onToggleOfflineVoice = onToggleOfflineVoice,
            onSend = onSend,
        )

        Spacer(Modifier.size(8.dp))
    }
}

/**
 * 网页链接抓取横幅独立作用域：通过 `snapshotFlow` + `"://"` 快速前置判断 + 120ms 防抖提取链接，
 * 普通打字全程零重组、零正则扫描。
 */
@Composable
private fun WebPageFetchBannerSection(
    vm: ChatViewModel,
    composer: ChatViewModel.Composer,
    editId: String?,
    draftScope: CoroutineScope,
    httpClient: okhttp3.OkHttpClient,
    fetchingWebUrlState: MutableState<String?>,
    onAttachError: (String?) -> Unit,
    bannerMotion: Boolean,
) {
    var dismissedFetchUrls by remember(draftScope) { mutableStateOf(emptySet<String>()) }
    var fetchingWebUrl by fetchingWebUrlState
    var draftWebUrls by remember(draftScope) { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(draftScope, composer) {
        snapshotFlow { splitDraft(composer.input.value).first }.collectLatest { text ->
            if (!text.contains("://")) {
                draftWebUrls = emptyList()
            } else {
                delay(120L)
                draftWebUrls = com.simplechat.app.data.WebPageExtractor.extractUrls(text)
            }
        }
    }

    val fetchingUrlInDraft = shouldKeepFetchingWebUrl(fetchingWebUrl, draftWebUrls)
    val activeFetchBannerUrl = remember(fetchingWebUrl, draftWebUrls, dismissedFetchUrls) {
        activeWebFetchBannerUrl(fetchingWebUrl, draftWebUrls, dismissedFetchUrls)
    }

    LaunchedEffect(draftScope, fetchingWebUrl, fetchingUrlInDraft) {
        val url = fetchingWebUrl ?: return@LaunchedEffect
        if (!fetchingUrlInDraft) {
            fetchingWebUrl = null
            return@LaunchedEffect
        }
        val result = com.simplechat.app.data.WebPageExtractor.fetchAsAttachment(httpClient, url)
        if (fetchingWebUrl != url) return@LaunchedEffect
        fetchingWebUrl = null
        if (vm.currentConversationId.orEmpty() != composer.key ||
            composer.editing.value?.id != editId ||
            url !in com.simplechat.app.data.WebPageExtractor.extractUrls(composer.input.value)
        ) return@LaunchedEffect
        result.onSuccess { attachment ->
            composer.pending.value = composer.pending.value + attachment
            dismissedFetchUrls = dismissedFetchUrls + url
        }.onFailure { onAttachError(it.userMessage()) }
    }

    var lastFetchBannerUrl by remember(draftScope) { mutableStateOf(activeFetchBannerUrl) }
    LaunchedEffect(activeFetchBannerUrl) {
        if (activeFetchBannerUrl != null) lastFetchBannerUrl = activeFetchBannerUrl
    }
    AnimatedVisibility(
        visible = activeFetchBannerUrl != null && !vm.isStreaming,
        enter = if (bannerMotion) {
            fadeIn(tween(180)) + expandVertically(tween(200, easing = MotionEasing))
        } else {
            EnterTransition.None
        },
        exit = if (bannerMotion) {
            fadeOut(tween(140)) + shrinkVertically(tween(180, easing = MotionEasing))
        } else {
            ExitTransition.None
        },
    ) {
        val bannerUrl = activeFetchBannerUrl ?: lastFetchBannerUrl ?: return@AnimatedVisibility
        WebPageFetchBanner(
            url = bannerUrl,
            fetching = fetchingWebUrl == bannerUrl,
            onFetch = {
                if (fetchingWebUrl == null && !vm.isSubmittingChatInput && composer.loaded) {
                    fetchingWebUrl = bannerUrl
                    onAttachError(null)
                }
            },
            onDismiss = {
                if (fetchingWebUrl == bannerUrl) fetchingWebUrl = null
                dismissedFetchUrls = dismissedFetchUrls + bannerUrl
            },
        )
    }
}

/**
 * 击键热路径隔离作用域：仅负责待发附件 / 贴纸与 [InputBar]。
 * 逐字输入时不会触发上方横幅与五个 [InputPanel] 重组。
 */
@Composable
private fun ChatInputBarSection(
    vm: ChatViewModel,
    composer: ChatViewModel.Composer,
    panel: InputPanelState,
    onPanelChange: (InputPanelState) -> Unit,
    onOpenPanel: (InputPanelState) -> Unit,
    onOpenPendingAttachment: (Attachment) -> Unit,
    onCancelEdit: () -> Unit,
    onRequestVoiceChat: () -> Unit,
    voice: VoiceInputController?,
    hasMicrophonePermission: Boolean,
    onVoiceHoldStart: () -> Unit,
    onVoiceHoldEnd: () -> Unit,
    onVoiceHoldCancel: () -> Unit,
    voiceSendSignal: Int,
    offlineAsrManager: com.simplechat.app.media.offline.OfflineAsrModelManager,
    offlineVoiceRecording: Boolean,
    offlineVoiceTranscribing: Boolean,
    onToggleOfflineVoice: () -> Unit,
    onSend: () -> Unit,
) {
    val offlineAsrState by offlineAsrManager.state.collectAsStateWithLifecycle()
    val offlineAsrPrefs by offlineAsrManager.preferences.collectAsStateWithLifecycle()

    val rawInput = composer.input.value
    val pending = composer.pending.value
    val editingMessage = composer.editing.value
    val (typedDraft, selectedSticker) = remember(rawInput) { splitDraft(rawInput) }

    // 待发送附件排在输入栏**上面**：先看到"我挂了什么"，再看到输入框
    PendingAttachmentsRow(
        attachments = pending,
        onRemove = { spec -> composer.pending.value = composer.pending.value - spec },
        onOpen = onOpenPendingAttachment,
    )

    selectedSticker?.let { sticker ->
        PendingSticker(
            sticker = sticker,
            onRemove = { composer.input.value = splitDraft(composer.input.value).first },
        )
    }
    InputBar(
        text = typedDraft,
        onTextChange = { nextText ->
            val (_, currentSticker) = splitDraft(composer.input.value)
            composer.input.value = withDraftSticker(nextText, currentSticker)
            if (panel != InputPanelState.NONE) onPanelChange(InputPanelState.NONE)
        },
        editingLabel = if (editingMessage != null) stringResource(R.string.msg_edit_input) else null,
        onCancelEdit = onCancelEdit,
        // 面板展开时输入栏投影淡出，两块合看成一体
        panelExpanded = panel != InputPanelState.NONE,
        contextStats = vm.contextStats,
        compacting = vm.compacting,
        statsPanelOpen = panel == InputPanelState.STATS,
        onOpenStatsPanel = { onOpenPanel(InputPanelState.STATS) },
        /*
         * 麦克风进入专用语音聊天页，原系统长按识别保持关闭。
         */
        showVoice = true,
        voiceListening = false,
        onToggleVoice = onRequestVoiceChat,
        holdToTalkEnabled = VoiceInputEnabled && voice?.state?.available == true && hasMicrophonePermission,
        onVoiceHoldStart = onVoiceHoldStart,
        onVoiceHoldEnd = onVoiceHoldEnd,
        onVoiceHoldCancel = onVoiceHoldCancel,
        sendSignal = voiceSendSignal,
        reasoningLevel = vm.settings.reasoningLevel,
        supportsThinking = vm.settings.model.supportsThinking,
        offThinkingAsLow = vm.offThinkingAsLow,
        showWebSearch = vm.supportsWebSearch,
        onToggleWebSearch = { vm.toggleWebSearch() },
        webSearchEnabled = vm.supportsWebSearch && vm.webSearch,
        showMcpTools = vm.mcpAvailableToolCount > 0,
        mcpToolsEnabled = vm.mcpToolsEnabled,
        onToggleMcpTools = { vm.toggleMcpTools() },
        showOfflineVoice = offlineAsrState is com.simplechat.app.media.offline.OfflineAsrModelState.Ready && offlineAsrPrefs.enabled,
        offlineVoiceRecording = offlineVoiceRecording,
        offlineVoiceTranscribing = offlineVoiceTranscribing,
        onToggleOfflineVoice = onToggleOfflineVoice,
        thinkingPanelOpen = panel == InputPanelState.THINKING,
        onOpenThinkingPanel = { onOpenPanel(InputPanelState.THINKING) },
        streaming = vm.isStreaming,
        onSend = onSend,
        onStop = { vm.stop() },
        // ⊕ 真的能用了：展开与其它面板同一个容器（浮在输入栏上方的卡片）
        canAttach = true,
        onAttachClick = { onOpenPanel(InputPanelState.ATTACH) },
        attachPanelOpen = panel == InputPanelState.ATTACH,
        pendingCount = pending.size + if (selectedSticker == null) 0 else 1,
        stickerPanelOpen = panel == InputPanelState.STICKERS,
        onOpenStickers = { onOpenPanel(InputPanelState.STICKERS) },
        onTextFieldFocused = { onPanelChange(InputPanelState.NONE) },
    )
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

@Composable
private fun memoryCategoryDisplayLabel(category: String): String = when (category) {
    "preference" -> stringResource(R.string.memory_category_preference)
    "profile" -> stringResource(R.string.memory_category_profile)
    "goal" -> stringResource(R.string.memory_category_goal)
    "agreement" -> stringResource(R.string.memory_category_agreement)
    else -> ""
}

private val MemoryBadgeShape = SketchShape(8.dp to 8.dp, 10.dp to 10.dp, 8.dp to 8.dp, 9.dp to 9.dp)
private val SuggestBarShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 15.dp to 15.dp)

/** 混合确认模式下，回复结束后非阻塞浮现的轻量记忆建议条。 */
@Composable
private fun PendingMemorySuggestionBar(
    candidates: List<VoiceMemoryExtractor.Candidate>,
    onSaveAll: () -> Unit,
    onReview: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    val memoryPurple = if (LocalIsDarkTheme.current) CrayonGrapeDark else CrayonGrapeLight
    val first = candidates.first()
    val badge = stringResource(
        if (first.existingId != null) R.string.memory_suggest_badge_update else R.string.memory_suggest_badge_new,
    )
    val preview = if (first.topic.isNotBlank()) {
        "[$badge] ${first.topic}: ${first.content}"
    } else {
        "[$badge] ${first.content}"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(SuggestBarShape)
            .background(colors.card, SuggestBarShape)
            .crayonBorder(SuggestBarShape, color = memoryPurple.copy(alpha = 0.45f), width = 1.4.dp, seed = 43)
            .clickable(onClick = onReview)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .background(memoryPurple.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AppIcons.Brain,
                    contentDescription = null,
                    tint = memoryPurple,
                    modifier = Modifier.size(16.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = stringResource(R.string.memory_suggest_bar_title, candidates.size),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SuggestBarChip(
                text = stringResource(R.string.memory_suggest_bar_dismiss),
                highlighted = false,
                accent = memoryPurple,
                seed = 81,
                onClick = onDismiss,
            )
            if (candidates.size == 1) {
                SuggestBarChip(
                    text = stringResource(R.string.memory_suggest_bar_review),
                    highlighted = false,
                    accent = memoryPurple,
                    seed = 83,
                    onClick = onReview,
                )
                SuggestBarChip(
                    text = stringResource(R.string.memory_suggest_bar_save),
                    highlighted = true,
                    accent = memoryPurple,
                    seed = 85,
                    onClick = onSaveAll,
                )
            } else {
                SuggestBarChip(
                    text = stringResource(R.string.memory_suggest_bar_save_all),
                    highlighted = false,
                    accent = memoryPurple,
                    seed = 83,
                    onClick = onSaveAll,
                )
                SuggestBarChip(
                    text = stringResource(R.string.memory_suggest_bar_review),
                    highlighted = true,
                    accent = memoryPurple,
                    seed = 85,
                    onClick = onReview,
                )
            }
        }
    }
}

@Composable
private fun SuggestBarChip(
    text: String,
    highlighted: Boolean,
    accent: Color,
    seed: Int,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val bg = if (highlighted) accent else colors.fieldBackground
    val border = if (highlighted) accent else colors.outline.copy(alpha = 0.6f)
    val ink = if (highlighted) Color.White else MaterialTheme.colorScheme.onSurface
    Box(
        modifier = Modifier
            .crayonPressable(
                shape = MemoryBadgeShape,
                background = bg,
                onClick = onClick,
                shadow = false,
                borderWidth = 1.1.dp,
                borderColor = border,
                seed = seed,
            )
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 12.sp,
                fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = ink,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** 记忆变动详情弹窗：展示实时可撤销状态、分类、话题变更、新旧对比、提醒时间与原话依据。 */
@Composable
private fun MemoryMutationDetailDialog(
    mutation: MemoryMutation,
    liveState: MemoryMutationLiveState,
    notificationsEnabled: Boolean,
    onUndo: () -> Unit,
    onOpenMemory: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    val memoryPurple = if (LocalIsDarkTheme.current) CrayonGrapeDark else CrayonGrapeLight
    val liveCanUndo = liveState == MemoryMutationLiveState.ACTIVE
    val title = when (mutation.action) {
        "updated" -> stringResource(R.string.memory_mutation_title_updated)
        "deleted" -> stringResource(R.string.memory_mutation_title_deleted)
        else -> stringResource(R.string.memory_mutation_title_saved)
    }
    val accent = when {
        !liveCanUndo -> colors.processText
        mutation.action == "deleted" -> colors.dangerText
        else -> memoryPurple
    }
    val statusNote = when (liveState) {
        MemoryMutationLiveState.ACTIVE -> null
        MemoryMutationLiveState.UNDONE -> stringResource(R.string.memory_mutation_status_undone)
        MemoryMutationLiveState.SUPERSEDED -> stringResource(R.string.memory_mutation_status_superseded)
    }
    val catLabel = memoryCategoryDisplayLabel(mutation.category)
    val topicChangeLine = if (
        mutation.action == "updated" &&
        mutation.previousTopic.isNotBlank() &&
        mutation.topic.isNotBlank() &&
        mutation.previousTopic != mutation.topic
    ) {
        stringResource(R.string.memory_mutation_topic_change, mutation.previousTopic, mutation.topic)
    } else null
    val reminderLine = when {
        mutation.previousRemindAt == null && mutation.remindAt != null ->
            stringResource(R.string.memory_mutation_remind_set, MemoryReminderTime.formatDateTime(mutation.remindAt))
        mutation.previousRemindAt != null && mutation.remindAt != null && mutation.previousRemindAt != mutation.remindAt ->
            stringResource(
                R.string.memory_mutation_remind_change,
                MemoryReminderTime.formatDateTime(mutation.previousRemindAt),
                MemoryReminderTime.formatDateTime(mutation.remindAt),
            )
        mutation.previousRemindAt != null && mutation.remindAt == null ->
            stringResource(R.string.memory_mutation_remind_cleared, MemoryReminderTime.formatDateTime(mutation.previousRemindAt))
        mutation.remindAt != null ->
            stringResource(R.string.memory_mutation_remind_set, MemoryReminderTime.formatDateTime(mutation.remindAt))
        else -> null
    }

    JournalDialog(onDismissRequest = onDismiss) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(accent.copy(alpha = 0.14f), SketchShapes.Small),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AppIcons.Brain,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(19.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (statusNote != null) {
                    Text(
                        text = statusNote,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = colors.processText,
                    )
                }
            }
        }

        Spacer(Modifier.size(10.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (catLabel.isNotBlank() || topicChangeLine != null || mutation.topic.isNotBlank()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (catLabel.isNotBlank()) {
                        Text(
                            text = catLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = memoryPurple,
                            modifier = Modifier
                                .background(memoryPurple.copy(alpha = 0.13f), MemoryBadgeShape)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                    if (topicChangeLine != null) {
                        Text(
                            text = topicChangeLine,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (mutation.topic.isNotBlank()) {
                        Text(
                            text = mutation.topic,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (mutation.content.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.fieldBackground, SoftShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = mutation.content,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            if (mutation.action == "updated" && mutation.previousContent.isNotBlank() && mutation.previousContent != mutation.content) {
                Text(
                    text = stringResource(R.string.memory_mutation_previous, mutation.previousContent),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.processText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.fieldBackground.copy(alpha = 0.6f), SoftShape)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                )
            }

            if (reminderLine != null) {
                Text(
                    text = "⏰ $reminderLine",
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (mutation.remindAt != null && mutation.action != "deleted" && !notificationsEnabled) {
                Text(
                    text = stringResource(R.string.memory_mutation_remind_no_perm),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.warningText,
                )
            }

            if (mutation.evidence.isNotBlank()) {
                Text(
                    text = stringResource(R.string.memory_suggest_evidence, mutation.evidence),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.processText,
                )
            }
        }

        Spacer(Modifier.size(14.dp))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            JournalDialogAction(
                text = stringResource(R.string.action_close),
                onClick = onDismiss,
            )
            JournalDialogAction(
                text = stringResource(R.string.memory_mutation_open_library),
                onClick = onOpenMemory,
            )
            if (liveCanUndo) {
                JournalDialogAction(
                    text = stringResource(R.string.memory_mutation_undo),
                    primary = mutation.action != "saved",
                    destructive = mutation.action == "saved",
                    onClick = onUndo,
                )
            }
        }
    }
}

/** 统一的待确认记忆建议弹窗（供文本混合确认与实时语音通话共用）：可滚动、带新增/更新标签、新旧对比与原话依据。 */
@Composable
private fun MemorySuggestionsDialog(
    title: String,
    hint: String,
    candidates: List<VoiceMemoryExtractor.Candidate>,
    onDismiss: () -> Unit,
    onSave: (List<VoiceMemoryExtractor.Candidate>) -> Unit,
    onDismissAll: (() -> Unit)? = null,
    onDismissOne: ((VoiceMemoryExtractor.Candidate) -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    val memoryPurple = if (LocalIsDarkTheme.current) CrayonGrapeDark else CrayonGrapeLight
    val unchecked = remember { mutableStateMapOf<VoiceMemoryExtractor.Candidate, Boolean>() }
    val selectedCandidates = candidates.filter { unchecked[it] != true }
    val selectedCount = selectedCandidates.size
    JournalDialog(onDismissRequest = onDismiss) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = colors.processText,
        )
        Spacer(Modifier.size(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            candidates.forEach { item ->
                val isChecked = unchecked[item] != true
                val isUpdate = item.existingId != null
                val badgeText = stringResource(
                    if (isUpdate) R.string.memory_suggest_badge_update else R.string.memory_suggest_badge_new,
                )
                val badgeAccent = if (isUpdate) colors.warningText else memoryPurple
                val catLabel = memoryCategoryDisplayLabel(item.category)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(SoftShape)
                        .background(colors.fieldBackground, SoftShape)
                        .clickable {
                            if (isChecked) unchecked[item] = true else unchecked.remove(item)
                        }
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = if (isChecked) AppIcons.CircleCheck else AppIcons.Circle,
                        contentDescription = null,
                        tint = if (isChecked) MaterialTheme.colorScheme.primary else colors.placeholder,
                        modifier = Modifier.padding(top = 2.dp).size(18.dp),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
                                color = badgeAccent,
                                modifier = Modifier
                                    .background(badgeAccent.copy(alpha = 0.14f), MemoryBadgeShape)
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                            if (catLabel.isNotBlank()) {
                                Text(
                                    text = catLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), MemoryBadgeShape)
                                        .padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                            if (item.topic.isNotBlank()) {
                                Text(
                                    text = item.topic,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Text(
                            text = item.content,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (item.previousContent.isNotBlank() && item.previousContent != item.content) {
                            Text(
                                text = stringResource(R.string.memory_mutation_previous, item.previousContent),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.processText,
                            )
                        }
                        val reminder = item.remindAt?.let {
                            stringResource(R.string.memory_mutation_remind_set, MemoryReminderTime.formatDateTime(it))
                        } ?: if (item.clearReminder) stringResource(R.string.memory_suggest_clear_reminder) else null
                        if (reminder != null) {
                            Text(reminder, style = MaterialTheme.typography.bodySmall, color = colors.processText)
                        }
                        if (item.evidence.isNotBlank()) {
                            Text(
                                text = stringResource(R.string.memory_suggest_evidence, item.evidence),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.placeholder,
                            )
                        }
                    }
                    if (onDismissOne != null) {
                        IconCircleButton(
                            icon = AppIcons.Close,
                            contentDescription = stringResource(R.string.memory_suggest_bar_dismiss),
                            onClick = { onDismissOne(item) },
                            size = 24.dp,
                            iconSize = 13.dp,
                            background = Color.Transparent,
                            tint = colors.placeholder,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.size(14.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (onDismissAll != null) {
                JournalDialogAction(
                    text = stringResource(R.string.memory_suggest_bar_dismiss),
                    onClick = onDismissAll,
                )
            }
            JournalDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
            )
            JournalDialogAction(
                text = stringResource(R.string.memory_voice_suggest_save, selectedCount),
                primary = true,
                enabled = selectedCount > 0,
                onClick = { onSave(selectedCandidates) },
            )
        }
    }
}

/** 复制到系统剪贴板。用平台 API 而不是 Compose 的剪贴板封装 —— 后者近年改过两轮签名。 */
private fun copyToClipboard(context: android.content.Context, text: String) {
    val manager = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
        as? android.content.ClipboardManager ?: return
    manager.setPrimaryClip(android.content.ClipData.newPlainText("message", text))
}

/** demo `.toast` 的 `border-radius: 14px 16px 13px 17px`。 */
private val ToastShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 17.dp to 17.dp)

/**
 * 输入栏上方的提示条（demo `.toast`）：墨色底、纸色字、居中、宽度随内容。
 * 与 demo 的一闪而过不同，这里是错误 / 提醒，所以留一个 ✕ 由用户手动关掉。
 */
@Composable
private fun BannerBar(message: String, onDismiss: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    val paper = LocalChatColors.current.card
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .background(ink, ToastShape)
                .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
                color = paper,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .padding(vertical = 4.dp),
            )
            Spacer(Modifier.size(4.dp))
            IconCircleButton(
                icon = AppIcons.Close,
                contentDescription = stringResource(R.string.chat_banner_close),
                onClick = onDismiss,
                size = 26.dp,
                iconSize = 14.dp,
                background = androidx.compose.ui.graphics.Color.Transparent,
                tint = paper.copy(alpha = 0.75f),
            )
        }
    }
}

/** 主动记忆轻触达通知点进聊天页后的轻量问候条。 */
@Composable
private fun MemoryCheckInBanner(
    checkIn: MemoryCheckInLaunch,
    onReply: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .background(colors.capsuleSelected, ToastShape)
            .border(1.3.dp, MaterialTheme.colorScheme.primary, ToastShape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = AppIcons.TabMemory,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            if (checkIn.topic.isNotBlank()) {
                Text(
                    text = checkIn.topic,
                    style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.primary),
                    maxLines = 1,
                )
            }
            Text(
                text = checkIn.greeting.ifBlank { checkIn.content },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
            )
        }
        Box(
            modifier = Modifier
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp))
                .clickable(onClick = onReply)
                .padding(horizontal = 9.dp, vertical = 5.dp),
        ) {
            Text(
                text = stringResource(R.string.memory_checkin_reply_btn),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
        IconCircleButton(
            icon = AppIcons.Close,
            contentDescription = stringResource(R.string.chat_banner_close),
            onClick = onDismiss,
            size = 24.dp,
            iconSize = 13.dp,
            background = Color.Transparent,
            tint = colors.processText,
        )
    }
}

internal fun appendOfflineTranscript(draft: String, spoken: String): String {
    val sticker = attachedDraftSticker(draft)
    val text = sticker?.let { draft.removeSuffix(it.token).removeSuffix("\n") } ?: draft
    return withDraftSticker(listOf(text.trimEnd(), spoken).filter { it.isNotBlank() }.joinToString(" "), sticker)
}
