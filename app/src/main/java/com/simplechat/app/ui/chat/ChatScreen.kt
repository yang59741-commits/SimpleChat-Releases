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
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.LayoutBoundsHolder
import androidx.compose.ui.layout.layoutBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import androidx.compose.ui.unit.sp
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentImport
import com.simplechat.app.data.Res
import com.simplechat.app.data.userMessage
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.media.ImageComposerDraft
import com.simplechat.app.media.MediaPanel
import com.simplechat.app.media.rememberCloudSpeechOutput
import com.simplechat.app.media.VoiceChatScreen
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.ui.common.ReadAloudEnabled
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.VoiceInputEnabled
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.dismissKeyboardOnTouch
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.markdown.MarkdownStateCacheMax
import com.simplechat.app.ui.markdown.FormulaRenderer
import com.simplechat.app.ui.markdown.LocalFormulaRenderer
import com.simplechat.app.ui.markdown.warmMarkdownCache
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.saveable.rememberSaveable
import com.simplechat.app.checkin.CheckInBanner
import com.simplechat.app.checkin.CheckInCaptureResult
import com.simplechat.app.checkin.CheckInGateDialog
import com.simplechat.app.checkin.CheckInNudge
import com.simplechat.app.checkin.message
import com.simplechat.app.checkin.rememberCheckInCapture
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
            val cited = referencedLocalSources(answer, localReferences(message.timeline))
            remainingBlocks -= warmMarkdownCache(
                content = resolveLocalCitationLinks(answer, cited, streaming = false),
                maxBlocks = remainingBlocks,
                visited = visited,
                renderer = renderer,
                warmCodeDark = warmCodeDark,
            )
            if (remainingBlocks == 0) break
        }
        maxBlocks - remainingBlocks
    }
}

/** 首屏可交互后继续向前预热。按批让出后台线程，切换路径时旧任务可以取消。 */
private suspend fun warmActivePath(
    messages: List<UiMessage>,
    renderer: FormulaRenderer?,
    warmCodeDark: Boolean,
) = withContext(Dispatchers.Default) {
    val visited = HashSet<String>()
    val recentBlocks = warmChatMarkdown(
        markdownTailCandidates(messages),
        visited = visited,
        renderer = renderer,
        warmCodeDark = warmCodeDark,
    )
    var remaining = MarkdownStateCacheMax - MarkdownWarmCacheReserve - recentBlocks
    var end = messages.size - MarkdownWarmTailSize
    while (end > 0 && remaining > 0) {
        delay(16)
        val start = (end - MarkdownWarmBatchSize).coerceAtLeast(0)
        val candidates = messages.subList(start, end).asReversed().filter { it.warmsMarkdown() }
        remaining -= warmChatMarkdown(candidates, remaining, visited, renderer, warmCodeDark = warmCodeDark)
        end = start
    }
}

/**
 * 输入栏**下面**那条渐变的高度（从屏幕底边往上量）。
 *
 * 只盖底部一条：正文滚到底就在这里化开。输入栏以上不铺任何遮罩 ——
 * 那会把正在读的字从中间洗掉。
 *
 * 36dp 那档太窄：深色页面上几乎看不出过渡，正文像被硬边切了一刀。
 * 放到 64dp 才有"化开"的感觉，也才够盖住输入栏圆角外那圈空隙。
 */
private val BottomFadeHeight = 64.dp

/**
 * 淡出带整体下移量：正文多留一点实字，贴着输入栏才淡完（尾段落在输入栏背后）。
 *
 * 取 0：羽化从**输入栏顶边**起算，不分走正文的可见高度。
 */
private val BottomFadeDrop = 0.dp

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
) {
    val colors = LocalChatColors.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    val context = LocalContext.current

    var panel by remember { mutableStateOf(InputPanelState.NONE) }
    val composerKey = vm.currentConversationId.orEmpty()
    val composer = remember(vm, composerKey) { vm.composerFor(composerKey) }
    var input by composer.input
    val stickerStore = remember(context) { (context.applicationContext as App).container.settingsStore }
    val stickerSettings by stickerStore.flow.collectAsStateWithLifecycle(initialValue = null)
    val selectedSticker = remember(input) { attachedDraftSticker(input) }
    val typedDraft = selectedSticker?.let { input.removeSuffix(it.token).removeSuffix("\n") } ?: input
    var deleteTarget by remember { mutableStateOf<UiMessage?>(null) }

    /**
     * 两条编辑路径，对应两种真实需求：
     * - 用户消息：**复用输入栏**（官方做法）。一个发送键 = 保存并重发，
     *   不必让用户在"仅改文字 / 编辑并重发"之间做选择 —— 改了提问，
     *   旧回答本来就没意义了。
     * - AI 回复：弹窗二选一。「保存」只留一个新版本；「保存并发送」
     *   还会据此继续往下生成。
     */
    var editingMessage by composer.editing
    var aiEditTarget by composer.aiEditing
    var aiEditText by composer.aiEditText
    var referenceTarget by remember { mutableStateOf<com.simplechat.app.net.LocalReference?>(null) }
    var mutationTarget by remember { mutableStateOf<com.simplechat.app.net.MemoryMutation?>(null) }
    // 引用跳转：打开被引用的会话后滚到那条消息，并让它的气泡闪一圈（demo `.bub.hl`）
    val jumpTarget = vm.messageJump
    var highlightId by remember { mutableStateOf<String?>(null) }
    var inputBeforeEdit by composer.beforeEdit

    /** 待发送附件（图片 / 纯文本文件）。 */
    var pending by composer.pending
    val imageDrafts = remember { mutableStateMapOf<String, ImageComposerDraft>() }
    val deletedHistoryImagePaths = remember { mutableSetOf<String>() }
    var voiceChatOpen by remember { mutableStateOf(false) }
    var voiceCallConfirmOpen by remember { mutableStateOf(false) }
    val latestVoiceChatOpenChange by rememberUpdatedState(onVoiceChatOpenChange)
    LaunchedEffect(voiceChatOpen) { latestVoiceChatOpenChange(voiceChatOpen) }
    // 语音页开着时整页被换走（比如点了打卡通知）：外面别一直以为它还盖着
    DisposableEffect(Unit) { onDispose { latestVoiceChatOpenChange(false) } }

    /** 附件相关的报错。与网络错误分开 —— 后者是 vm.banner，语义不同。 */
    var attachError by remember { mutableStateOf<String?>(null) }

    /*
     * ── 语音输入 / 朗读 ──────────────────────────────────
     *
     * `voiceBase` 记住"按下麦克风之前输入框里已经有什么"：系统的中间结果是
     * **累计全文**（不是增量），所以每次都用 base + 最新结果重写，
     * 而不是往上追加 —— 否则说到第三个字时输入框里会出现三份前两个字。
     */
    var voiceBase by remember { mutableStateOf("") }
    var speechError by remember { mutableStateOf<String?>(null) }
    val voice = rememberVoiceInput(onText = { text -> input = withDraftSticker(voiceBase + text, selectedSticker) })
    val haptic = LocalHapticFeedback.current
    // 音色来自设置：设置里换一个，回到对话页立即生效（见 SpeechOutput 的 applyVoice）
    val speaker = rememberCloudSpeechOutput()

    fun openVoiceChat() {
        speaker.stop()
        vm.beginRealtimeSession()
        voiceChatOpen = true
    }

    fun requestVoiceChat() {
        focusManager.clearFocus()
        keyboard?.hide()
        panel = InputPanelState.NONE
        voiceCallConfirmOpen = true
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
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val microphonePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasMicrophonePermission = granted
        if (granted) {
            voiceBase = typedDraft
            voice.start()
        } else {
            speechError = Res.get(R.string.voice_permission_denied)
        }
    }

    // 松手后：识别一结束就发送；没识别到字则提示，不弹键盘
    LaunchedEffect(voice.state.listening) {
        if (!voice.state.listening && sendAfterVoice) {
            sendAfterVoice = false
            if (input.isBlank()) {
                speechError = Res.get(R.string.voice_empty)
            } else {
                voiceSendSignal++
            }
        }
    }

    /** 点麦克风：没在录 → 先确认权限再开录；正在录 → 收尾并出结果。 */
    fun toggleVoice() {
        if (voice.state.listening) {
            voice.stop()
            return
        }
        // 用可观察的那份状态，避免"设置里刚授权过、这里还认为没权限"
        if (hasMicrophonePermission) {
            voiceBase = typedDraft
            voice.start()
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // 识别失败 / 朗读失败都以 banner 告知：与附件报错同一套呈现
    LaunchedEffect(voice.state.error) {
        voice.state.error?.let {
            speechError = it
            voice.consumeError()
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

    LaunchedEffect(composer) {
        deleteTarget = null
        viewingImage = null
        attachError = null
        panel = InputPanelState.NONE
    }

    LaunchedEffect(composer) {
        snapshotFlow { composer.draftText }.collectLatest {
            delay(DraftSaveDelayMs)
            vm.flushComposer(composer)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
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
        editingMessage = null
        input = inputBeforeEdit
        pending = emptyList()
    }

    /*
     * 返回键：**先收界面上的临时状态，最后才轮到退出 App**。
     *
     * 写在最后的优先级最高（`OnBackPressedDispatcher` 是后添加的先响应），
     * 所以顺序是：面板 < 消息索引 < 修改输入 < AI 回复编辑弹窗。
     *
     * ⚠️ 这几条不能省。Compose 的返回事件**没人消费时会一路落空到
     * Activity 的 `finish()`** —— 用户开着「对话设置」面板随手按个返回，
     * App 就直接没了。抽屉那边是同一个坑（见 `RootScreen` 的注释）。
     */
    /** 消息索引的手势状态（§34）—— 左滑跟手，从右侧滑出。 */
    val messageIndex = rememberMessageIndexDragState()
    BackHandler(enabled = panel != InputPanelState.NONE) { panel = InputPanelState.NONE }
    BackHandler(enabled = messageIndex.isOpen) { messageIndex.collapse() }
    BackHandler(enabled = editingMessage != null) { cancelEdit() }
    BackHandler(enabled = aiEditTarget != null) { aiEditTarget = null }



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
                .onSuccess { pending = pending + it }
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
                .onSuccess { pending = pending + it }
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
                    pending = pending + result.attachments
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
    /** 输入区实测高度（含系统栏内边距）—— 消息列表据此让出底部空间。 */
    var inputAreaHeight by remember { mutableStateOf(0) }
    val inputAreaPadding = with(density) { inputAreaHeight.toDp() }
    /** 顶栏实测高度（含状态栏）—— 顶栏浮在列表上面，列表顶部同样让出这一截。 */
    var topBarHeight by remember { mutableStateOf(0) }
    val topBarPadding = with(density) { topBarHeight.toDp() }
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
    LaunchedEffect(vm, formulaRenderer, darkTheme) {
        snapshotFlow {
            if (vm.switching || vm.isStreaming) null
            else vm.currentConversationId to vm.messages.toList()
        }.collectLatest { settled ->
            if (settled != null) warmActivePath(settled.second, formulaRenderer, warmCodeDark = darkTheme)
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
     * 键盘弹起会抬高输入栏 → 列表底部留白跟着变大 → 整块正文被顶上去。
     *
     * **贴底时这是想要的**（最后一条要让出输入栏的位置）；但用户上翻读上文时
     * 不该被顶 —— 对齐官方：非贴底状态下正文不随键盘抬高。
     *
     * ⚠️ **补偿必须和留白变化落在同一帧**，否则会闪一下：
     * 留白变大那一帧内容先被顶上去、下一帧才被拉回来 —— 一帧的整屏位移，
     * 看起来就是闪。
     *
     * 所以用 `SideEffect` + `requestScrollToItem` 这一对：
     * - `SideEffect` 在**组合之后、布局之前**跑（`LaunchedEffect` 要等下一帧）
     * - `requestScrollToItem` 在**同一次测量**里生效，且不是动画
     *
     * 于是"被顶上去"的那一帧压根不会被画出来。
     */
    val padPx = inputAreaHeight
    var lastPadPx by remember { mutableStateOf(-1) }
    val padDelta = if (lastPadPx >= 0) padPx - lastPadPx else 0
    SideEffect {
        lastPadPx = padPx
        // 首次测量只记基线（0 → 实测值那一跳不是键盘引起的）
        if (padDelta == 0) return@SideEffect
        /*
         * ★ 顶部为原点：底部留白变化**不推**内容。
         *
         * 锚点是"最上面那条可见项的顶边"，它和底部留白无关 —— 非贴底时什么都不用做。
         * 只有贴底时要主动跟：留白变大 = 内容末尾离视口底更远 = 最后一条会被输入栏盖住，
         * 得重新贴到新的末尾。
         *
         * `isAtBottom()` 在这里读到的是**上一次布局**的结果 = 变化前的状态，正是要的。
         */
        if (listState.isAtBottom()) {
            scope.launch { listState.scrollToBottom() }
        }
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
     * 解法也一样（见上方那段 SideEffect 的说明）。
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
    var previousConversationId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(vm.currentConversationId) {
        val id = vm.currentConversationId
        val fromAnotherConversation = previousConversationId != null
        previousConversationId = id

        // 换会话 = 换了一份完全不同的内容，跟随状态一律重置
        pathAnchor = null
        pathRebuilding = false

        if (id == null) {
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

    /** 展开面板时收起键盘 —— 键盘与面板同时占屏会让输入区几乎没有空间。 */
    fun openPanel(target: InputPanelState) {
        dismissInput()
        panel = if (panel == target) InputPanelState.NONE else target
    }

    fun openImageGeneration(prompt: String, references: List<Attachment>, fromMessage: Boolean = false) {
        dismissInput()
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
    fun submitInput() {
        if (!composer.loaded || composer.key != vm.currentConversationId.orEmpty()) return
        val target = editingMessage
        val submitted = SubmittedChatInput(input, pending, target?.id)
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
            val current = SubmittedChatInput(input, pending, editingMessage?.id)
            val remaining = submitted.remainingDraft(current, inputBeforeEdit) ?: return
            input = remaining
            editingMessage = null
            pending = emptyList()
            vm.flushComposer(composer)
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
    var checkInGateOpen by remember { mutableStateOf(false) }
    var sendAfterCheckIn by rememberSaveable { mutableStateOf(false) }
    var checkInNotice by remember { mutableStateOf<String?>(null) }
    val checkInCapture = rememberCheckInCapture { result ->
        val resume = sendAfterCheckIn
        sendAfterCheckIn = false
        checkInNotice = if (result is CheckInCaptureResult.Success || !resume) {
            result.message(context)
        } else {
            Res.get(R.string.med_gate_kept, result.message(context))
        }
        if (result is CheckInCaptureResult.Success && resume && (input.isNotBlank() || pending.isNotEmpty())) {
            submitInput()
        }
    }
    LaunchedEffect(checkInNotice) {
        if (checkInNotice != null) {
            delay(6_000)
            checkInNotice = null
        }
    }

    /** 发送键：严格模式下逾期未打卡先拦一下，其余照常发。 */
    fun onSendPressed() {
        if (vm.shouldHoldForCheckIn()) {
            dismissInput()
            checkInGateOpen = true
            return
        }
        submitInput()
    }

    fun pickSticker(sticker: AlieSticker) {
        if (vm.isStreaming || !composer.loaded || composer.key != vm.currentConversationId.orEmpty()) return
        val sendNow = typedDraft.isBlank() && pending.isEmpty() && selectedSticker == null && editingMessage == null
        input = withDraftSticker(typedDraft, sticker)
        panel = InputPanelState.NONE
        if (sendNow) onSendPressed()
    }

    // 从底部「生图」标签打开面板时，也和顶栏的生图按钮一样先收起键盘和 ＋ 面板
    LaunchedEffect(mediaPanelOpen) {
        if (mediaPanelOpen) {
            dismissInput()
            panel = InputPanelState.NONE
        }
    }

    if (checkInGateOpen) {
        vm.checkIn?.let { status ->
            CheckInGateDialog(
                status = status,
                onCheckIn = {
                    checkInGateOpen = false
                    sendAfterCheckIn = true
                    checkInCapture.launch()
                },
                onBypass = {
                    checkInGateOpen = false
                    vm.bypassCheckInGate()
                    submitInput()
                },
                onDismiss = { checkInGateOpen = false },
            )
        } ?: run { checkInGateOpen = false }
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
                onGenerateRequest = { prompt, references, onSubmitted ->
                    if (vm.currentConversationId.orEmpty() != composerKey) {
                        imageDraft.submissionError = Res.get(R.string.image_chat_source_changed)
                    } else {
                        imageDraft.submissionError = null
                        vm.generateImage(
                            prompt = prompt,
                            references = references.filterNot { it.path in deletedHistoryImagePaths },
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
                    pending = pending + image
                    onMediaPanelOpenChange(false)
                },
                onClose = { onMediaPanelOpenChange(false) },
            )
        }
        return
    }
    if (voiceChatOpen) {
        VoiceChatScreen(
            vm = vm,
            onClose = {
                voiceChatOpen = false
                vm.finishRealtimeSession()
            },
            // 与顶栏「新建对话」同一个动作；这页盖住了顶栏，所以页内也给一个入口
            onNewConversation = {
                dismissInput()
                onNewConversation()
                panel = InputPanelState.NONE
                detached = false
            },
        )
        return
    }

    if (assistantCardOpen) {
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
    if (assistantEditOpen) {
        com.simplechat.app.ui.common.AssistantProfileSheet(onDismiss = { assistantEditOpen = false })
    }

    Column(
        modifier = modifier
            .fillMaxSize()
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
                        if (switchingConversation || dissolve.value < 0.999f)
                            Modifier.graphicsLayer { alpha = dissolve.value } else Modifier
                    )
                    // 点消息区空白处收键盘；不消费事件，气泡照常可点
                    .dismissKeyboardOnTouch()
            ) {
                if (messageCount == 0) {
                    // 空态也要避开顶栏和输入栏，否则"一起创作吧"会压在输入框上
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = topBarPadding, bottom = inputAreaPadding),
                    ) {
                        EmptyState(
                            assistantName = assistant.name,
                            onSuggestion = { text ->
                                input = withDraftSticker(text, selectedSticker)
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
                            .padding(top = topBarPadding, bottom = inputAreaPadding)
                            .layoutBounds(diagramViewport),
                    )
                    MessageList(
                        messages = vm.messages,
                        onStreamBatch = anchorStreamBatch,
                        diagramViewport = diagramViewport,
                        freshIds = freshIds,
                        canContinue = vm::canContinue,
                        listState = listState,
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
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            // 第一条从顶栏渐隐那一截开始，往上滚时从顶栏底下化开
                            top = (topBarPadding - 10.dp).coerceAtLeast(12.dp),
                            bottom = inputAreaPadding + 12.dp,
                        ),
                        onCopy = { message ->
                            copyToClipboard(
                                context,
                                AlieStickers.copyText(
                                    withoutLocalCitationMarkers(message.visibleStickerText()),
                                    singleTrailing = message.role == MessageRole.ASSISTANT,
                                ),
                            )
                        },
                        onSendSticker = if (composer.loaded && !vm.isStreaming) ::pickSticker else null,
                        onUseForImage = { message ->
                            openImageGeneration(message.content, message.attachments.filter { it.isImage }, fromMessage = true)
                        },
                        onEditImage = { _, attachment -> openImageGeneration("", listOf(attachment), fromMessage = true) },
                        onStopImage = { vm.stopImageGeneration(it.id) },
                        onRetryImage = vm::retryImageGeneration,
                        onOpenReference = { source ->
                            detached = true
                            referenceTarget = source
                        },
                        onOpenMutation = { mutation ->
                            detached = true
                            mutationTarget = mutation
                        },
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
                            if (ReadAloudEnabled) speaker.toggle(message.id, message.visibleStickerText())
                        },
                        onRespeak = { message ->
                            if (ReadAloudEnabled) speaker.regenerate(message.id, message.visibleStickerText())
                        },
                        onEdit = { message ->
                            if (message.role == MessageRole.USER) {
                                if (editingMessage == null) inputBeforeEdit = input
                                editingMessage = message
                                input = message.content
                                // 附件跟着进输入栏 —— 改错别字不该顺手把图丢了
                                pending = message.attachments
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
                    panel = InputPanelState.NONE
                    // 新对话 = "我要看新的"，恢复跟随
                    detached = false
                },
                onGenerateImage = {
                    openImageGeneration(input, pending.filter { it.isImage })
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .onSizeChanged { topBarHeight = it.height },
            )

            /*
             * 回到底部。
             *
             * 只在离开底部时出现 —— 一直挂着会平白挡住正文，而它贴底时毫无用处。
             * 点它会**恢复自动跟随**：用户的意图显然是"我要看最新的"。
             */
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
                    .padding(end = 16.dp, bottom = inputAreaPadding + 12.dp),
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
                            panel = InputPanelState.NONE
                        },
                )
            }

            /*
             * 输入栏**下面**那一层渐变：只铺屏幕最底部的一条，正文滚到这里就化开。
             *
             * 输入栏以上**一律不铺** —— 之前那层从输入栏顶边往上羽化的带子，
             * 会把正在读的那行字从中间洗掉，比硬边还难看。正文应该一直清晰到
             * 输入栏的边，然后被输入栏自己盖住。
             */
            if (inputAreaHeight > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(BottomFadeHeight)
                        .background(
                            Brush.verticalGradient(
                                /*
                                 * 起点不透明 0 而是 0.28，末段再收满：
                                 * 两段线性的渐变在中间那一段太"透"，正文走到这里
                                 * 会有半截字一直若隐若现。加中间站之后是**越往下越实**，
                                 * 而不是"忽然开始变淡"。
                                 */
                                colorStops = arrayOf(
                                    0f to colors.pageBackground.copy(alpha = 0f),
                                    0.35f to colors.pageBackground.copy(alpha = 0.28f),
                                    0.68f to colors.pageBackground.copy(alpha = 0.68f),
                                    1f to colors.pageBackground,
                                ),
                            ),
                        ),
                )
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    // 先量高度再让位：消息列表的底部留白要跟它一致
                    .onSizeChanged { inputAreaHeight = it.height }
                    .navigationBarsPadding()
                    .imePadding(),
            ) {
                vm.checkIn?.takeIf { CheckInNudge.showBanner(it) }?.let { status ->
                    CheckInBanner(
                        status = status,
                        saving = checkInCapture.saving,
                        onCheckIn = { checkInCapture.launch() },
                    )
                }

                checkInNotice?.let { message ->
                    BannerBar(message = message, onDismiss = { checkInNotice = null })
                }

                vm.banner?.let { message ->
                    BannerBar(message = message, onDismiss = { vm.dismissBanner() })
                }

                attachError?.let { message ->
                    BannerBar(message = message, onDismiss = { attachError = null })
                }

                speechError?.let { message ->
                    BannerBar(message = message, onDismiss = { speechError = null })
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
                            panel = InputPanelState.NONE
                            pickCamera()
                        },
                        onPickImage = {
                            // 先收面板再拉起系统选择器，否则选完回来它还挂着
                            panel = InputPanelState.NONE
                            imagePicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        onPickFile = {
                            panel = InputPanelState.NONE
                            pickFile()
                        },
                        onOpenSettings = { openPanel(InputPanelState.SETTINGS) },
                        onGenerateImage = { openImageGeneration(typedDraft, pending.filter { it.isImage }) },
                    )
                    stickerSettings?.let { settings ->
                        StickerPreference(settings.assistantStickersEnabled) { enabled ->
                            scope.launch { stickerStore.setAssistantStickersEnabled(enabled) }
                        }
                    }
                }
                InputPanel(
                    visible = panel == InputPanelState.STICKERS,
                    modifier = Modifier.padding(bottom = 10.dp),
                ) {
                    StickerPicker(
                        recent = stickerSettings?.recentStickerIds.orEmpty(),
                        assistantEnabled = stickerSettings?.assistantStickersEnabled ?: true,
                        onAssistantChange = { enabled -> scope.launch { stickerStore.setAssistantStickersEnabled(enabled) } },
                        canPick = composer.loaded && !vm.isStreaming,
                        hasDraft = typedDraft.isNotBlank() || selectedSticker != null || pending.isNotEmpty() || editingMessage != null,
                        onPick = ::pickSticker,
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
                    )
                }

                // ── 面板三：对话设置 ────────────────────────────
                InputPanel(
                    visible = panel == InputPanelState.SETTINGS,
                    modifier = Modifier.padding(bottom = 10.dp),
                ) {
                    ConversationSettingsPanelContent(
                        settings = vm.settings,
                        onSettingsChange = { vm.updateSettings(it) },
                        presets = vm.presets,
                        conversationId = vm.currentConversationId,
                        title = vm.conversationTitle(),
                        /*
                         * 「新对话」也**可以**起名 —— 名字先当待用标题记下（§35），
                         * 建会话时一并落库，AI 起名那条路不再覆盖它。
                         */
                        onTitleChange = { vm.renameCurrentConversation(it) },
                        onExportMarkdown = if (vm.currentConversationId != null) {
                            {
                                exportHint = null
                                exportMarkdownLauncher.launch(exportFileName("md"))
                            }
                        } else {
                            null
                        },
                        onExportText = if (vm.currentConversationId != null) {
                            {
                                exportHint = null
                                exportTextLauncher.launch(exportFileName("txt"))
                            }
                        } else {
                            null
                        },
                        onExportJson = if (vm.currentConversationId != null) {
                            {
                                exportHint = null
                                exportJsonLauncher.launch(exportFileName("json"))
                            }
                        } else {
                            null
                        },
                        exportHint = exportHint,
                    )
                }

                // 待发送附件排在输入栏**上面**：先看到"我挂了什么"，再看到输入框
                PendingAttachmentsRow(
                    attachments = pending,
                    onRemove = { spec -> pending = pending - spec },
                    onOpen = { spec -> viewingImage = pending.filter { it.isImage } to spec },
                )

                selectedSticker?.let { sticker ->
                    PendingSticker(sticker, onRemove = { input = typedDraft })
                }
                InputBar(
                    text = typedDraft,
                    onTextChange = {
                        input = withDraftSticker(it, selectedSticker)
                        if (panel != InputPanelState.NONE) panel = InputPanelState.NONE
                    },
                    editingLabel = if (editingMessage != null) stringResource(R.string.msg_edit_input) else null,
                    onCancelEdit = { cancelEdit() },
                    // 面板展开时输入栏投影淡出，两块合看成一体
                    panelExpanded = panel != InputPanelState.NONE,
                    contextStats = vm.contextStats,
                    statsPanelOpen = panel == InputPanelState.STATS,
                    onOpenStatsPanel = { openPanel(InputPanelState.STATS) },
                    /*
                     * 麦克风进入专用语音聊天页，原系统长按识别保持关闭。
                     */
                    showVoice = true,
                    voiceListening = false,
                    onToggleVoice = ::requestVoiceChat,
                    holdToTalkEnabled = VoiceInputEnabled && voice.state.available && hasMicrophonePermission,
                    onVoiceHoldStart = {
                        voiceBase = typedDraft
                        val wasListening = voice.state.listening
                        voice.start()
                        // 按满一拍、真的开始听了才震一下：手指还压在屏幕上，这一下就是「可以说了」。
                        // 判一下 wasListening —— 同一次长按可能从输入栏和输入框各报一次开始，别震两下
                        if (!wasListening && voice.state.listening) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    },
                    onVoiceHoldEnd = {
                        // 松手：结束录音，并标记「识别完就发」
                        sendAfterVoice = true
                        voice.stop()
                    },
                    onVoiceHoldCancel = {
                        sendAfterVoice = false
                        voice.cancel()
                    },
                    sendSignal = voiceSendSignal,
                    reasoningLevel = vm.settings.reasoningLevel,
                    supportsThinking = vm.settings.model.supportsThinking,
                    offThinkingAsLow = vm.offThinkingAsLow,
                    showWebSearch = vm.supportsWebSearch,
                    onToggleWebSearch = { vm.toggleWebSearch() },
                    webSearchEnabled = vm.supportsWebSearch && vm.webSearch,
                    thinkingPanelOpen = panel == InputPanelState.THINKING,
                    onOpenThinkingPanel = { openPanel(InputPanelState.THINKING) },
                    streaming = vm.isStreaming,
                    onSend = { onSendPressed() },
                    onStop = { vm.stop() },
                    // ⊕ 真的能用了：展开与其它面板同一个容器（浮在输入栏上方的卡片）
                    canAttach = true,
                    onAttachClick = { openPanel(InputPanelState.ATTACH) },
                    attachPanelOpen = panel == InputPanelState.ATTACH,
                    pendingCount = pending.size + if (selectedSticker == null) 0 else 1,
                    stickerPanelOpen = panel == InputPanelState.STICKERS,
                    onOpenStickers = { openPanel(InputPanelState.STICKERS) },
                    onTextFieldFocused = { panel = InputPanelState.NONE },
                )

                Spacer(Modifier.size(8.dp))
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
                        /*
                         * 跳转落点对齐**视口顶部**（§34.4）。
                         *
                         * 这里刻意**不走** §25.3 那套锚点：那套是给"列表被整份重建"
                         * 用的（切版本 / 删除），而跳转时列表没动，`scrollToItem` 就是
                         * 确定性的 —— 再套一层锚点反而是白绕。
                         */
                        listState.scrollToItem(entry.index, 0)
                        /*
                         * 跳走 = "我在读已经有的东西"，跟底要停（§34.4）。
                         * 但只在**真的离开底部**时停；跳到底部那条不该把跟随断掉。
                         */
                        if (!listState.isAtBottom()) detached = true
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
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
        val title = when (mutation.action) {
            "updated" -> stringResource(R.string.memory_mutation_title_updated)
            "deleted" -> stringResource(R.string.memory_mutation_title_deleted)
            else -> stringResource(R.string.memory_mutation_title_saved)
        }
        val detail = buildString {
            if (mutation.topic.isNotBlank()) appendLine("[${mutation.topic}]")
            append(mutation.content)
            if (mutation.action == "updated" && mutation.previousContent.isNotBlank()) {
                appendLine()
                appendLine()
                append(stringResource(R.string.memory_mutation_previous, mutation.previousContent))
            }
        }
        val canUndo = mutation.canUndo
        AppConfirmDialog(
            title = title,
            message = detail,
            confirmText = stringResource(if (canUndo) R.string.memory_mutation_undo else R.string.action_close),
            destructive = canUndo && mutation.action == "saved",
            onDismiss = { mutationTarget = null },
            onConfirm = {
                mutationTarget = null
                if (canUndo) vm.undoMemoryMutation(mutation)
            },
        )
    }

    val voiceSuggestions = vm.voiceMemorySuggestions
    if (voiceSuggestions.isNotEmpty() && !voiceChatOpen) {
        VoiceMemorySuggestDialog(
            candidates = voiceSuggestions,
            onDismiss = vm::dismissVoiceMemorySuggestions,
            onSave = vm::saveVoiceMemorySuggestions,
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
            onModify = { image ->
                viewingImage = null
                openImageGeneration("", listOf(image), fromMessage = true)
            },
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

/** 语音通话结束后的待确认记忆弹窗：逐条勾选，确认后才写入记忆库。 */
@Composable
private fun VoiceMemorySuggestDialog(
    candidates: List<com.simplechat.app.memory.VoiceMemoryExtractor.Candidate>,
    onDismiss: () -> Unit,
    onSave: (List<com.simplechat.app.memory.VoiceMemoryExtractor.Candidate>) -> Unit,
) {
    val colors = LocalChatColors.current
    val checked = remember(candidates) {
        mutableStateMapOf<Int, Boolean>().apply { candidates.indices.forEach { put(it, true) } }
    }
    val selectedCount = checked.values.count { it }
    com.simplechat.app.ui.common.JournalDialog(onDismissRequest = onDismiss) {
        Text(
            text = stringResource(R.string.memory_voice_suggest_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = stringResource(R.string.memory_voice_suggest_hint),
            style = MaterialTheme.typography.bodySmall,
            color = colors.processText,
        )
        Spacer(Modifier.size(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            candidates.forEachIndexed { idx, item ->
                val isChecked = checked[idx] == true
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.fieldBackground, SoftShape)
                        .clickable { checked[idx] = !isChecked }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = if (isChecked) AppIcons.CircleCheck else AppIcons.Circle,
                        contentDescription = null,
                        tint = if (isChecked) MaterialTheme.colorScheme.primary else colors.placeholder,
                        modifier = Modifier.padding(top = 2.dp).size(18.dp),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = item.topic,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = item.content,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.size(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            com.simplechat.app.ui.common.JournalDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
            )
            com.simplechat.app.ui.common.JournalDialogAction(
                text = stringResource(R.string.memory_voice_suggest_save, selectedCount),
                primary = true,
                enabled = selectedCount > 0,
                onClick = { onSave(candidates.filterIndexed { i, _ -> checked[i] == true }) },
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
