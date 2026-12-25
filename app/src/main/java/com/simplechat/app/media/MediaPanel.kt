package com.simplechat.app.media

import android.content.Context
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplechat.app.App
import com.simplechat.app.AppContainer
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.LocalTabTourRequested
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.TourLink
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.data.Res
import com.simplechat.app.ui.LocalBottomTabInset
import com.simplechat.app.ui.LocalImeSuppressed
import com.simplechat.app.ui.LocalTabActive
import com.simplechat.app.ui.bottomInsetPadding
import com.simplechat.app.ui.effectiveBottomInsetPx
import com.simplechat.app.ui.chat.AttachmentViewerDialog
import com.simplechat.app.ui.chat.ChatComposerAttachButton
import com.simplechat.app.ui.chat.ChatComposerSendButton
import com.simplechat.app.ui.chat.requestBottomForMeasure
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.ComposerBottomFade
import com.simplechat.app.ui.common.CrumpledTile
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.common.rememberPainterAssistantAvatar
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val StudioPrefsName = "image_studio_prefs"
private const val PrefKeyWatermark = "watermark"
private const val PrefKeyPersonalInspiration = "personal_inspiration"

private class ViewerSaveNotice(val text: String, val error: Boolean)

private fun Attachment.sameStudioImage(other: Attachment): Boolean =
    this == other || (path != null && path == other.path)

private fun List<Attachment>.referenceIndex(image: Attachment): Int =
    indexOfFirst { it.sameStudioImage(image) }

private fun ImageGeneration.imagePaths(): List<String> =
    listOfNotNull(image?.path, anchorImage?.path) + normalized().referenceImages.mapNotNull { it.path }

/** Explicit reference numbers are visible in the editor and may already appear in the user's prompt. */
internal fun additionalAnchorNumber(refs: List<Attachment>, anchor: Attachment?): Int? {
    if (anchor == null || refs.isEmpty() || refs.size >= ReferenceImages.MAX) return null
    if (refs.referenceIndex(anchor) >= 0) return null
    return refs.size + 1
}

internal fun plannedReferenceCount(refs: List<Attachment>, anchor: Attachment?, cards: List<VaultCard>): Int {
    val extra = anchor != null && refs.isNotEmpty() && refs.referenceIndex(anchor) < 0
    return refs.size + (if (extra) 1 else 0) + cards.sumOf { it.imageFiles.size }
}

internal class ImageComposerDraft(
    prompt: String = "",
    references: List<Attachment> = emptyList(),
    keepReferences: Boolean = false,
    aspectPreset: ImageAspectPreset = ImageAspectPreset.AUTO,
    watermark: Boolean = true,
    transparent: Boolean = false,
    anchorImage: Attachment? = null,
) {
    val prompt = mutableStateOf(TextFieldValue(prompt, TextRange(prompt.length)))
    val references = mutableStateOf(references.filter { it.isImage }.take(ReferenceImages.MAX))
    val keep = mutableStateOf(keepReferences)
    val aspectPreset = mutableStateOf(aspectPreset)
    val watermark = mutableStateOf(watermark)
    val transparent = mutableStateOf(transparent)
    val anchorImage = mutableStateOf(anchorImage)
    val vaultCards = mutableStateOf<List<VaultCard>>(emptyList())
    fun appendInspiration(item: StudioInspiration) {
        val previous = prompt.value.text
        if (previous.isEmpty() && references.value.isEmpty() && vaultCards.value.isEmpty() &&
            anchorImage.value == null && aspectPreset.value == ImageAspectPreset.AUTO
        ) {
            aspectPreset.value = item.preset
        }
        val text = when {
            previous.isEmpty() || previous.endsWith('\n') -> previous + item.prompt
            else -> previous + "\n" + item.prompt
        }
        prompt.value = TextFieldValue(text, TextRange(text.length))
    }

    var watermarkTouched: Boolean = false
    var submissionError by mutableStateOf<String?>(null)
}

internal data class MediaPanelGeneratePayload(
    val prompt: String,
    val references: List<Attachment>,
    val options: ImageOptions = ImageOptions(),
    val anchorImage: Attachment? = null,
    val sketchNote: String = "",
    val vaultLabels: List<String> = emptyList(),
    val effectivePrompt: String = prompt,
)

/**
 * 独立生图画室页（V3 蜡笔手账画室）：
 * - 沉浸全屏画布 + 画家帽小狼浮顶栏（轻点头像/画室名直接翻阅手账画册）；
 * - 空态采用手绘 2D 立体「Painting」字标（画板 a + 画笔 i + 小兽爪 i）与联动画幅的短灵感卡片；
 * - 成品图统一为拍立得作品卡（收藏后于右上角显示静默星标）+ 与主聊天同款的安静图标操作行（圈改 / 重画 ▾ / 保存 / 更多，同行整合版本切换）；
 * - 底部单行工具条（可视化画幅与设置面板 / 素材卡 / 右端固定预估费用）+ 悬浮不抖动轻提示 + 缩略图下方显性「＋图N」秒插签。
 */
@Composable
internal fun MediaPanel(
    draft: ImageComposerDraft,
    conversationId: String?,
    conversationTitle: String,
    conversationTitles: Map<String, String>,
    onImageGenerated: (Attachment) -> Unit,
    onClose: () -> Unit,
    onGenerateRequest: (MediaPanelGeneratePayload, () -> Unit) -> Unit,
    canGenerateRequest: Boolean,
    submitting: Boolean,
    onHistoryImagesDeleted: (Set<String>) -> Unit,
    onNewConversation: () -> Unit,
    onOpenConversation: (String) -> Unit,
    onRetryRequest: ((ImageGeneration, () -> Unit, (String) -> Unit) -> Unit)? = null,
    onContinueVariant: ((ImageGeneration, (String?) -> Unit) -> Unit)? = null,
    isChatVersion: (ImageGeneration) -> Boolean = { false },
    jumpToMessageId: String? = null,
    onJumpHandled: (String) -> Unit = {},
    locateWatermark: Boolean = false,
    onWatermarkLocated: () -> Unit = {},
    container: AppContainer = (LocalContext.current.applicationContext as App).container,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val controller = container.imageGenerationController
    val vaultStore = container.visualVaultStore
    val vaultState by remember(vaultStore) { vaultStore.flow() }
        .collectAsState(initial = remember(vaultStore) { vaultStore.read() })
    val assistantName = rememberAssistantProfile().name
    val painterAvatar = rememberPainterAssistantAvatar()
    val generationState by controller.state.collectAsState()
    val colors = LocalChatColors.current
    val history = remember(generationState.records, generationState.pendingRequests) {
        (generationState.records + generationState.pendingRequests).sortedBy { it.createdAt }
    }
    val notifyHistoryImagesDeleted by rememberUpdatedState(onHistoryImagesDeleted)
    var batchDeleting by remember { mutableStateOf(emptyList<ImageGeneration>()) }
    var deleting by remember { mutableStateOf<ImageGeneration?>(null) }
    val list = rememberLazyListState()
    val topBarHeight = remember { LayoutPxState() }
    val controlsHeight = remember { LayoutPxState() }
    val bottomTabInset = LocalBottomTabInset.current
    val imeSuppressed = LocalImeSuppressed.current
    val navBarInsets = WindowInsets.navigationBars
    val imeInsets = WindowInsets.ime

    var prompt by draft.prompt
    var refs by draft.references
    var keep by draft.keep
    var aspectPreset by draft.aspectPreset
    var watermark by draft.watermark
    var transparent by draft.transparent
    var anchorImage by draft.anchorImage
    var selectedVaultCards by draft.vaultCards

    // 记住用户上次偏好的去水印开关，新建画室不再反复重置
    LaunchedEffect(draft) {
        if (!draft.watermarkTouched) {
            val prefs = context.getSharedPreferences(StudioPrefsName, Context.MODE_PRIVATE)
            if (prefs.contains(PrefKeyWatermark)) {
                watermark = prefs.getBoolean(PrefKeyWatermark, true)
            }
        }
    }

    val liveSelectedVaultCards = remember(selectedVaultCards, vaultState) {
        val liveById = (vaultState.characters + vaultState.styles).associateBy { it.id }
        selectedVaultCards.mapNotNull { liveById[it.id] }
    }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var showVaultSheet by rememberSaveable { mutableStateOf(false) }
    var canvasPanelOpen by remember { mutableStateOf(false) }
    var watermarkHighlight by remember { mutableIntStateOf(0) }
    LaunchedEffect(locateWatermark) {
        if (locateWatermark) {
            showHistory = false
            showVaultSheet = false
            canvasPanelOpen = true
            watermarkHighlight++
            onWatermarkLocated()
        }
    }
    LaunchedEffect(canvasPanelOpen) {
        if (!canvasPanelOpen) watermarkHighlight = 0
    }

    val visibleHistory = remember(history, conversationId) {
        if (conversationId == null) emptyList() else history.filter { it.sourceConversationId == conversationId }
    }
    val activeRequest = visibleHistory.lastOrNull { it.status == ImageGenerationStatus.RUNNING }
    val busy = activeRequest != null
    var revealRequestId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(activeRequest?.id) {
        val running = activeRequest?.id
        if (running != null) {
            revealRequestId = running
        } else if (revealRequestId != null) {
            delay(2600)
            revealRequestId = null
        }
    }
    val promptFocus = remember { FocusRequester() }
    var refocusPrompt by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf("") }
    var noticeError by remember { mutableStateOf(false) }
    var noticeTransient by remember { mutableStateOf(false) }
    var noticeToken by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf<Attachment?>(null) }
    var viewing by remember { mutableStateOf<Pair<List<Attachment>, Attachment>?>(null) }
    // 每次打开大图单独持有保存反馈，旧的异步保存结果不会覆盖下一次查看或画室报错。
    val viewerNotice = if (viewing != null) remember { mutableStateOf<ViewerSaveNotice?>(null) } else null
    var markupTarget by remember { mutableStateOf<Pair<ImageGeneration?, Attachment>?>(null) }
    var stickerTarget by remember { mutableStateOf<Pair<Attachment, String>?>(null) }
    var zineTarget by remember { mutableStateOf<Pair<Attachment, String>?>(null) }
    var vaultSaveTarget by remember { mutableStateOf<Pair<Attachment, String>?>(null) }
    var previewIndex by remember { mutableStateOf<Int?>(null) }
    var peekedGroupKey by remember(conversationId) { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var preparing by remember { mutableStateOf(false) }
    var referenceMenu by remember { mutableStateOf(false) }
    val attached = remember { mutableStateListOf<String>() }

    val stoppedText = stringResource(R.string.imagegen_stopped)
    val interruptedText = stringResource(R.string.imagegen_history_interrupted)
    val historyWriteText = stringResource(R.string.imagegen_history_write_failed)
    val historyCleanupText = stringResource(R.string.imagegen_history_cleanup_failed)
    val copiedPromptText = stringResource(R.string.imagegen_copied_prompt)
    val defaultConversationTitle = stringResource(R.string.conversation_default_title)
    val studioDefaultName = stringResource(R.string.imagegen_studio_name, assistantName)
    val studioLabel = if (visibleHistory.isNotEmpty() && conversationTitle.isNotBlank() && conversationTitle != defaultConversationTitle) {
        conversationTitle
    } else {
        studioDefaultName
    }

    val studioPrefs = remember(context) { context.getSharedPreferences(StudioPrefsName, Context.MODE_PRIVATE) }
    val selection = remember(studioPrefs, conversationId) { StudioSelection(studioPrefs, conversationId) }
    // 按原始提问时间排列。第一版被删或重画时，整组仍留在原位。
    val promptIds = remember(visibleHistory) { visibleHistory.map { it.sourceMessageId }.filter { it.isNotBlank() }.toSet() }
    var promptTimes by remember(conversationId) { mutableStateOf<Map<String, Long>?>(null) }
    LaunchedEffect(conversationId, promptIds) {
        if (conversationId != null && promptIds.isNotEmpty()) {
            promptTimes = container.chatRepository.studioPromptTimes(conversationId)
        }
    }
    val waitingForOrder = promptIds.isNotEmpty() && promptTimes == null
    val historyReady = generationState.loaded && !waitingForOrder
    val loading = generationState.loading || waitingForOrder
    val groups = remember(visibleHistory, promptTimes) { groupStudioTurns(visibleHistory, promptTimes.orEmpty()) }
    val activeGroupIndex = if (busy) groups.indexOfFirst { it.hasRunning() } else -1
    val runningGroup = groups.getOrNull(activeGroupIndex)
    val lastRecord = groups.asReversed().asSequence().map(selection::current).firstOrNull {
        it.status == ImageGenerationStatus.SUCCEEDED && it.image != null
    }
    val lastResult = lastRecord?.image

    // 解除等待期整页锁死：生成期间允许翻看画册、准备下一轮参考图与提示词；仅阻止重复提交
    val canEditDraft = historyReady && !picking && !submitting && !preparing
    val canSubmit = canEditDraft && !busy && canGenerateRequest
    val blankEntry = remember { prompt.text.isBlank() && refs.isEmpty() && jumpToMessageId == null && !locateWatermark }
    PageGuide(
        TourChapter.STUDIO,
        ready = LocalTabTourRequested.current && blankEntry && canEditDraft && !busy &&
            !canvasPanelOpen && !showVaultSheet && !showHistory && !referenceMenu &&
            viewing == null && previewIndex == null && !locateWatermark,
    ) { link ->
        if (link == TourLink.CANVAS) canvasPanelOpen = true
    }

    val failedText = stringResource(R.string.imagegen_failed)
    val failedNetworkText = stringResource(R.string.imagegen_failed_network)
    val sourceMissingText = stringResource(R.string.imagegen_source_missing)
    val saveTargetText = stringResource(R.string.imagegen_save_target_failed)
    val savedText = stringResource(R.string.imagegen_saved)
    val attachedText = stringResource(R.string.imagegen_attached)

    val defaultInspirations = listOf(
        StudioInspiration(stringResource(R.string.imagegen_suggest_1), ImageAspectPreset.PORTRAIT_3_4, PostcardScene.Cat),
        StudioInspiration(stringResource(R.string.imagegen_suggest_2), ImageAspectPreset.LANDSCAPE_4_3, PostcardScene.Lighthouse),
        StudioInspiration(stringResource(R.string.studio_inspire_extra), ImageAspectPreset.LANDSCAPE_16_9, PostcardScene.Bookshop),
        StudioInspiration(stringResource(R.string.imagegen_suggest_3), ImageAspectPreset.SQUARE_1_1, PostcardScene.Forest),
    )
    val primaryCharacterName = vaultState.characters.firstOrNull()?.name
    var personalInspiration by remember(studioPrefs) {
        mutableStateOf(studioPrefs.getBoolean(PrefKeyPersonalInspiration, true))
    }
    val showPersonal = personalInspiration && LocalTabActive.current && historyReady && groups.isEmpty() && !busy
    var inspirations by remember(showPersonal, primaryCharacterName, defaultInspirations) {
        mutableStateOf(defaultInspirations)
    }
    LaunchedEffect(showPersonal, primaryCharacterName, defaultInspirations) {
        if (!showPersonal) return@LaunchedEffect
        val dynamic = withContext(Dispatchers.IO) {
            buildList {
                if (!primaryCharacterName.isNullOrBlank()) {
                    add(
                        StudioInspiration(
                            prompt = resources.getString(R.string.studio_inspire_char, primaryCharacterName),
                            scene = PostcardScene.Cocoa,
                            subject = primaryCharacterName,
                            sourceLabel = R.string.inspiration_source_character,
                            preset = ImageAspectPreset.PORTRAIT_3_4,
                        ),
                    )
                }
                val mem = try {
                    container.memoryStore.read()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                val recentTopic = if (mem?.enabled == true) {
                    mem.entries.maxByOrNull { it.updatedAt }?.topic?.trim()?.takeIf { it.length in 2..14 }
                } else {
                    null
                }
                if (recentTopic != null) {
                    add(
                        StudioInspiration(
                            prompt = resources.getString(R.string.studio_inspire_topic, recentTopic),
                            scene = PostcardScene.Photo,
                            subject = recentTopic,
                            sourceLabel = R.string.inspiration_source_memory,
                            preset = ImageAspectPreset.PORTRAIT_3_4,
                        ),
                    )
                }
                val zine = container.zineStore.read().latestIssue
                if (zine != null) {
                    add(
                        StudioInspiration(
                            prompt = resources.getString(R.string.studio_inspire_zine, zine.title.take(10)),
                            scene = PostcardScene.Cover,
                            subject = zine.title.take(10),
                            sourceLabel = R.string.inspiration_source_weekly,
                            preset = ImageAspectPreset.LANDSCAPE_4_3,
                        ),
                    )
                }
            }
        }
        inspirations = (dynamic + defaultInspirations).distinctBy { it.prompt }
    }

    fun recordForImage(image: Attachment): ImageGeneration? =
        history.lastOrNull { it.image?.sameStudioImage(image) == true }

    fun stop() { activeRequest?.let { controller.stop(it.id) } }
    fun close() { if (!submitting) onClose() }
    BackHandler(enabled = LocalTabActive.current) {
        if (canvasPanelOpen) {
            canvasPanelOpen = false
        } else {
            close()
        }
    }
    fun tell(text: String, error: Boolean = false, transient: Boolean = false) {
        notice = text
        noticeError = error
        noticeTransient = transient
        noticeToken++
    }
    LaunchedEffect(generationState.damagedCount) {
        if (generationState.damagedCount > 0) tell(resources.getString(R.string.studio_history_damaged, generationState.damagedCount), error = true)
    }
    LaunchedEffect(generationState.error) {
        generationState.error?.let { tell(it, error = true) }
    }
    LaunchedEffect(noticeToken) {
        if (noticeTransient && notice.isNotBlank()) {
            delay(3_200)
            notice = ""
        }
    }
    LaunchedEffect(refocusPrompt) {
        if (refocusPrompt > 0) {
            delay(120)
            runCatching { promptFocus.requestFocus() }
        }
    }
    var previousGroupCount by remember(conversationId) { mutableIntStateOf(-1) }
    LaunchedEffect(historyReady, groups.size, jumpToMessageId, activeRequest?.id) {
        if (!historyReady) return@LaunchedEffect
        val previous = previousGroupCount
        previousGroupCount = groups.size
        val target = jumpToMessageId?.let { messageId ->
            groups.indexOfFirst { group ->
                group.sourceMessageId == messageId || group.variants.any { it.resultMessageId == messageId }
            }
        } ?: -1
        if (target >= 0) {
            val group = groups[target]
            val match = group.variants.firstOrNull { it.resultMessageId == jumpToMessageId }
            if (match != null) selection.select(group, match)
            list.scrollToItem(target * 2 + if (match == null) 0 else 1)
        } else if (groups.isNotEmpty()) {
            when {
                previous == -1 -> list.scrollToItem((if (activeGroupIndex >= 0) activeGroupIndex else groups.lastIndex) * 2 + 1)
                groups.size > previous -> list.animateScrollToItem(groups.lastIndex * 2 + 1)
                activeGroupIndex >= 0 -> {
                    val replyIndex = activeGroupIndex * 2 + 1
                    if (list.layoutInfo.visibleItemsInfo.none { it.index == replyIndex }) list.animateScrollToItem(replyIndex)
                }
            }
        }
        if (jumpToMessageId != null) onJumpHandled(jumpToMessageId)
    }
    LaunchedEffect(list, conversationId, peekedGroupKey) {
        val key = peekedGroupKey ?: return@LaunchedEffect
        // 小屏上从提示词滚到作品底部时，操作行仍须保持展开。
        val promptKey = "${key}-user"
        val replyKey = "${key}-reply"
        snapshotFlow {
            list.layoutInfo.visibleItemsInfo.none { it.key == promptKey || it.key == replyKey }
        }.first { it }
        if (peekedGroupKey == key) peekedGroupKey = null
    }
    LaunchedEffect(list) {
        var previousPadding = list.layoutInfo.afterContentPadding
        var pinned = !list.canScrollForward
        // 等列表实际用上输入栏的新留白；在输入栏测量时滚动仍会使用旧留白。
        snapshotFlow { list.layoutInfo.afterContentPadding to list.canScrollForward }.collect { (padding, canScroll) ->
            if (padding > previousPadding && pinned && canScroll && !list.isScrollInProgress) {
                list.requestBottomForMeasure(list.layoutInfo.totalItemsCount - 1)
            } else {
                pinned = !canScroll
            }
            previousPadding = padding
        }
    }
    fun failure(error: Exception): String = when (error) {
        is AppTextException -> error.text.resolve()
        is IllegalStateException, is IllegalArgumentException -> error.message?.takeIf { it.isNotBlank() } ?: failedText
        else -> failedNetworkText
    }

    fun cited() = ReferenceImages.mentions(prompt.text)
    fun referenceRemovalWarning(): String? =
        if (cited()) Res.get(R.string.imagegen_reference_removed_cited) else null

    fun fitsReferenceLimit(images: List<Attachment>, anchor: Attachment?, cards: List<VaultCard>): Boolean {
        if (plannedReferenceCount(images, anchor, cards) <= ReferenceImages.MAX) return true
        tell(Res.get(R.string.studio_ref_limit, ReferenceImages.MAX), error = true, transient = true)
        return false
    }

    fun addReferences(images: List<Attachment>, lockAnchor: Attachment? = null) {
        if (images.isEmpty()) return
        if (!fitsReferenceLimit(refs + images, anchorImage ?: lockAnchor, liveSelectedVaultCards)) return
        val result = ReferenceImages.append(refs, images)
        refs = result.list
        if (result.added > 0 && lockAnchor != null && anchorImage == null) {
            anchorImage = lockAnchor
        }
        when {
            result.added == 0 -> tell(Res.get(R.string.imagegen_reference_full, ReferenceImages.MAX), error = true, transient = true)
            result.dropped > 0 ->
                tell(Res.get(R.string.imagegen_reference_trimmed, ReferenceImages.MAX, result.added), error = true, transient = true)
            else -> tell("")
        }
    }

    fun removeReference(index: Int) {
        if (!canEditDraft || index !in refs.indices) return
        val removed = refs[index]
        refs = refs.toMutableList().also { it.removeAt(index) }
        if (refs.isEmpty() || anchorImage?.sameStudioImage(removed) == true) {
            anchorImage = null
        }
        previewIndex = null
        val warning = referenceRemovalWarning()
        tell(warning.orEmpty(), error = warning != null, transient = warning != null)
    }

    fun moveReference(index: Int, by: Int) {
        if (!canEditDraft) return
        val moved = ReferenceImages.move(refs, index, by) ?: return
        refs = moved
        previewIndex = index + by
        if (cited()) tell(Res.get(R.string.imagegen_reference_reordered_cited), error = true, transient = true)
    }

    fun citeReference(index: Int) {
        if (index !in refs.indices) return
        val inserted = ReferenceImages.insertTag(
            text = prompt.text,
            selectionStart = prompt.selection.start,
            selectionEnd = prompt.selection.end,
            tag = Res.get(R.string.imagegen_reference_label, index + 1),
        )
        prompt = TextFieldValue(inserted.text, TextRange(inserted.cursor))
        previewIndex = null
        canvasPanelOpen = false
        refocusPrompt++
    }

    fun setPrompt(text: String) { prompt = TextFieldValue(text, TextRange(text.length)) }

    fun toggleVaultCard(card: VaultCard) {
        if (selectedVaultCards.any { it.id == card.id }) {
            selectedVaultCards = selectedVaultCards.filterNot { it.id == card.id }
        } else {
            if (!fitsReferenceLimit(refs, anchorImage, liveSelectedVaultCards + card)) return
            selectedVaultCards = selectedVaultCards + card
            tell(Res.get(R.string.vault_attached_toast, card.name), transient = true)
        }
    }

    fun updateWatermark(keepWatermark: Boolean) {
        watermark = keepWatermark
        draft.watermarkTouched = true
        context.getSharedPreferences(StudioPrefsName, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(PrefKeyWatermark, keepWatermark)
            .apply()
    }

    val picker = rememberReferenceImagesPicker(
        enabled = canEditDraft,
        maxItems = ReferenceImages.MAX,
        onSelected = { addReferences(it) },
        onError = { tell(it, error = true) },
        onLoading = { picking = it },
    )

    fun reportSave(text: String, error: Boolean = false, transient: Boolean = true) {
        if (viewerNotice != null) viewerNotice.value = ViewerSaveNotice(text, error)
        else tell(text, error = error, transient = transient)
    }
    val saveContract = remember {
        object : ActivityResultContracts.CreateDocument("image/png") {
            override fun createIntent(context: Context, input: String): android.content.Intent {
                val mime = when (input.substringAfterLast('.')) {
                    "jpg" -> "image/jpeg"
                    "webp" -> "image/webp"
                    "gif" -> "image/gif"
                    else -> "image/png"
                }
                return super.createIntent(context, input).setType(mime)
            }
        }
    }
    val save = rememberLauncherForActivityResult(saveContract) { uri ->
        val image = saving
        if (uri != null && image != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val inline = AttachmentFiles.materialize(context, image)
                    check(inline.data.isNotEmpty()) { sourceMissingText }
                    context.contentResolver.openOutputStream(uri)?.use { it.write(Base64.decode(inline.data, Base64.DEFAULT)) }
                        ?: error(saveTargetText)
                }
                reportSave(savedText)
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { reportSave(failure(error), error = true, transient = false) }
        }
    }
    fun saveImageAs(image: Attachment) {
        saving = image
        val suffix = when (image.mime.lowercase()) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> "png"
        }
        save.launch("generated-${System.currentTimeMillis()}.$suffix")
    }
    var pendingAlbum by remember { mutableStateOf(emptyList<Attachment>()) }
    fun saveToAlbum(images: List<Attachment>) {
        scope.launch {
            var failed = 0
            for (image in images) {
                try { saveStudioImage(context, image) }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { failed++ }
            }
            reportSave(if (images.size == 1 && failed == 0) savedText else resources.getString(R.string.studio_batch_saved, images.size - failed, failed),
                error = failed > 0)
        }
    }
    val albumPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) saveToAlbum(pendingAlbum) else reportSave(saveTargetText, error = true, transient = false)
        pendingAlbum = emptyList()
    }
    fun requestAlbum(images: List<Attachment>) {
        val permission = android.Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (android.os.Build.VERSION.SDK_INT < 29 && context.checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pendingAlbum = images
            albumPermission.launch(permission)
        } else saveToAlbum(images)
    }
    fun saveImage(image: Attachment) = requestAlbum(listOf(image))
    fun attachImage(id: String, image: Attachment) {
        if (!canEditDraft || picking || id in attached) return
        picking = true
        attached += id
        scope.launch {
            try {
                val inline = withContext(Dispatchers.IO) {
                    AttachmentFiles.materialize(context, image).also { check(it.data.isNotBlank()) { sourceMissingText } }
                }
                onImageGenerated(inline)
                tell(attachedText, transient = true)
            } catch (cancel: CancellationException) {
                attached.remove(id)
                throw cancel
            } catch (error: Exception) {
                attached.remove(id)
                tell(failure(error), error = true)
            } finally {
                picking = false
            }
        }
    }
    fun reuseRequest(record: ImageGeneration) {
        val norm = record.normalized()
        setPrompt(norm.prompt)
        selectedVaultCards = emptyList()
        refs = norm.referenceImages.take(ReferenceImages.MAX)
        aspectPreset = norm.options.preset
        watermark = norm.options.watermark
        transparent = norm.options.transparent
        anchorImage = norm.anchorImage
        previewIndex = null
        canvasPanelOpen = false
        refocusPrompt++
        tell("")
    }
    fun copyPrompt(text: String) {
        if (text.isBlank()) return
        clipboard.setText(AnnotatedString(text))
        tell(copiedPromptText, transient = true)
    }
    fun submitPayload(payload: MediaPanelGeneratePayload, onSubmitted: () -> Unit = {}) {
        if (!canSubmit) return
        canvasPanelOpen = false
        peekedGroupKey = null
        onGenerateRequest(payload) {
            notice = ""
            onSubmitted()
        }
    }
    val capability by remember(container) {
        container.mediaConfigStore.flow.map { ImageOptions.pricingModel(it) to MediaApi.supportsTransparentOutput(it) }
            .catch { emit("" to false) }
    }.collectAsState(initial = "" to true)
    val (pricingModel, transparencySupported) = capability
    LaunchedEffect(transparencySupported) { if (!transparencySupported) transparent = false }
    val nextOptions = ImageOptions.fromPreset(aspectPreset, watermark = watermark, transparent = transparent && transparencySupported)

    fun generate() {
        val rawPrompt = prompt.text.trim()
        if (rawPrompt.isBlank() || !canSubmit) return
        val currentRefs = refs
        val currentCards = liveSelectedVaultCards
        val currentAnchor = anchorImage
        if (!fitsReferenceLimit(currentRefs, currentAnchor, currentCards)) return
        preparing = true
        canvasPanelOpen = false
        peekedGroupKey = null
        scope.launch {
            try {
                val anchorNumber = additionalAnchorNumber(currentRefs, currentAnchor)
                val allRefs = currentRefs.toMutableList()
                if (anchorNumber != null && currentAnchor != null) allRefs += currentAnchor
                val vaultRanges = LinkedHashMap<String, IntRange>()
                // 素材卡的编号跟在显式参考图与锚点之后。
                for (card in currentCards) {
                    val loaded = vaultStore.loadAttachments(card)
                    if (loaded.size != card.imageFiles.size) {
                        tell(sourceMissingText, error = true)
                        return@launch
                    }
                    if (loaded.isNotEmpty()) {
                        val start = allRefs.size + 1
                        allRefs += loaded
                        vaultRanges[card.id] = start..allRefs.size
                    }
                }
                var finalPrompt = VisualVaultPrompt.compose(rawPrompt, currentCards, vaultRanges)
                if (anchorNumber != null) {
                    finalPrompt = "保持图${anchorNumber}的原始人物长相、构图与核心画风，并按以下指令修改：\n$finalPrompt"
                }
                submitPayload(
                    MediaPanelGeneratePayload(
                        prompt = rawPrompt,
                        effectivePrompt = finalPrompt,
                        references = allRefs,
                        options = nextOptions,
                        anchorImage = currentAnchor ?: currentRefs.firstOrNull(),
                        sketchNote = rawPrompt.take(36),
                        vaultLabels = currentCards.map { it.name },
                    ),
                ) {
                    if (prompt.text.trim() == rawPrompt) setPrompt("")
                    if (!keep && refs == currentRefs && anchorImage == currentAnchor) {
                        refs = emptyList()
                        anchorImage = null
                    }
                    previewIndex = null
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                tell(failure(error), error = true)
            } finally {
                preparing = false
            }
        }
    }
    fun redo(sourceRecord: ImageGeneration) {
        if (!canSubmit) return
        val source = sourceRecord.normalized()
        if (canRedrawInPlace(source, conversationId) && onRetryRequest != null) {
            canvasPanelOpen = false
            onRetryRequest(
                source,
                { notice = "" },
                {},
            )
            return
        }
        submitPayload(
            MediaPanelGeneratePayload(
                prompt = source.prompt,
                effectivePrompt = source.effectivePrompt,
                references = source.referenceImages,
                options = source.options,
                anchorImage = source.anchorImage,
                sketchNote = source.sketchNote,
                vaultLabels = source.vaultLabels,
            ),
        )
    }

    val continuedText = stringResource(R.string.studio_continue_done)
    val totalPlannedRefs = plannedReferenceCount(refs, anchorImage, liveSelectedVaultCards)
    val estimatedFen = ImageOptions.estimatedCostFen(totalPlannedRefs, options = nextOptions, model = pricingModel)
    val toastText = when {
        submitting -> stringResource(R.string.imagegen_submitting)
        notice.isNotBlank() -> notice
        !draft.submissionError.isNullOrBlank() -> draft.submissionError.orEmpty()
        else -> ""
    }
    val toastError = when {
        submitting -> false
        notice.isNotBlank() -> noticeError
        !draft.submissionError.isNullOrBlank() -> true
        else -> false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .paper(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            modifier = Modifier
                .bottomInsetPadding {
                    effectiveBottomInsetPx(bottomTabInset, imeSuppressed, navBarInsets, imeInsets)
                }
                .widthIn(max = Space.ContentMaxWidth)
                .fillMaxSize(),
        ) {
            // ── 中央画布 / 创作记录流（铺满全屏，顶部与底部留白随浮层自动适配）──
            when {
                !historyReady -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(rememberStudioPadding(PaddingValues(horizontal = 24.dp), topBarHeight, controlsHeight)),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    ) {
                        ConversationStatus(
                            text = stringResource(if (loading) R.string.imagegen_history_loading else R.string.imagegen_history_read_failed),
                            error = !loading,
                        )
                        if (!loading) {
                            CapsuleButton(text = stringResource(R.string.action_retry), onClick = { controller.retryLoad() })
                        }
                    }
                }

                groups.isEmpty() && !busy -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(rememberStudioPadding(PaddingValues(0.dp), topBarHeight, controlsHeight)),
                    ) {
                        StudioEmptyState(
                            inspirations = inspirations.take(3),
                            onShuffle = { inspirations = inspirations.drop(1) + inspirations.take(1) },
                            personalInspiration = personalInspiration,
                            onPersonalChange = { enabled ->
                                personalInspiration = enabled
                                studioPrefs.edit().putBoolean(PrefKeyPersonalInspiration, enabled).apply()
                            },
                            canPick = canEditDraft,
                            onPickInspiration = { item ->
                                draft.appendInspiration(item)
                                canvasPanelOpen = false
                                refocusPrompt++
                            },
                            modifier = Modifier
                                .align(Alignment.Center)
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 12.dp),
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        state = list,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = rememberStudioPadding(
                            fixed = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 14.dp),
                            top = topBarHeight,
                            bottom = controlsHeight,
                        ),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        groups.forEachIndexed { groupIndex, group ->
                            val isLatest = groupIndex == groups.lastIndex
                            val peeked = peekedGroupKey == group.key
                            val showActions = isLatest || peeked
                            val active = selection.current(group).normalized()
                            val activeIndex = group.variantIndex(active)
                            val referenceNote = studioReferenceNote(active)
                            item(key = "${group.key}-user") {
                                StudioUserTurnBubble(
                                    text = active.prompt,
                                    options = active.options,
                                    vaultLabels = active.vaultLabels,
                                    referenceNote = referenceNote?.let { stringResource(it) }
                                        ?: active.referenceImages.takeIf { it.size > 1 }?.let {
                                            stringResource(R.string.imagegen_referenced_many, it.size)
                                        },
                                    referenceImages = active.referenceImages,
                                    onOpenReferences = { all, chosen -> viewing = all to chosen },
                                    isLatest = isLatest,
                                    peeked = peeked,
                                    onTogglePeek = if (!isLatest) ({
                                        peekedGroupKey = if (peekedGroupKey == group.key) null else group.key
                                    }) else null,
                                )
                            }
                            item(key = "${group.key}-reply") {
                                val image = active.image
                                val selectVariant: (Int) -> Unit = { index ->
                                    group.variants.getOrNull(index)?.let { selection.select(group, it) }
                                }
                                var stripExpanded by rememberSaveable(group.key) { mutableStateOf(false) }
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (image != null) {
                                        StudioPolaroidCard(
                                            image = image,
                                            options = active.options,
                                            seconds = active.seconds,
                                            vaultLabels = active.vaultLabels,
                                            favorite = active.favorite,
                                            hasOriginal = active.comparisonOriginal() != null,
                                            reveal = active.id == revealRequestId,
                                            isLatest = isLatest,
                                            variantGroup = group,
                                            variantIndex = activeIndex,
                                            onVariantChange = selectVariant,
                                            onOpen = {
                                                val currentImages = groups.flatMap { it.variants }.mapNotNull { it.image }
                                                viewing = (if (image in currentImages) currentImages else listOf(image)) to image
                                            },
                                        )
                                        val latest = group.latest
                                        if (latest.image == null && latest.status != ImageGenerationStatus.RUNNING) {
                                            StudioRequestStatus(
                                                record = latest, version = group.variants.size, onStop = {},
                                                onRetry = if (canSubmit) ({ redo(latest) }) else null,
                                            )
                                        }
                                        val canContinue = onContinueVariant != null &&
                                            canRedrawInPlace(active, conversationId) &&
                                            !isChatVersion(active) &&
                                            active.status == ImageGenerationStatus.SUCCEEDED
                                        val added = active.id in attached
                                        val referenced = refs.referenceIndex(image) >= 0
                                        StudioArtworkActionRow(
                                            showActions = showActions,
                                            favorite = active.favorite,
                                            referenced = referenced,
                                            attachedToChat = added,
                                            canEditDraft = canEditDraft,
                                            canSubmit = canSubmit,
                                            submitting = submitting,
                                            onCircleEdit = { markupTarget = active to image },
                                            onRedraw = { redo(active) },
                                            onReuse = { reuseRequest(active) },
                                            onContinue = if (canContinue) ({
                                                onContinueVariant(active) { error ->
                                                    tell(error ?: continuedText, error = error != null, transient = true)
                                                }
                                            }) else null,
                                            onSave = { saveImage(image) },
                                            onSaveAs = { saveImageAs(image) },
                                            onToggleFavorite = {
                                                scope.launch { controller.toggleFavorite(active.id) }
                                            },
                                            onToggleReference = {
                                                if (referenced) {
                                                    val idx = refs.referenceIndex(image)
                                                    if (idx >= 0) removeReference(idx)
                                                } else if (refs.size >= ReferenceImages.MAX) {
                                                    tell(Res.get(R.string.imagegen_reference_full, ReferenceImages.MAX), error = true, transient = true)
                                                } else {
                                                    addReferences(listOf(image), lockAnchor = active.anchorImage ?: image)
                                                }
                                            },
                                            onAttachToChat = { attachImage(active.id, image) },
                                            onClipToZine = { zineTarget = image to active.prompt },
                                            onMintSticker = { stickerTarget = image to active.prompt },
                                            onSaveToVault = { vaultSaveTarget = image to active.prompt },
                                            onCopyPrompt = { copyPrompt(active.prompt) },
                                            onDelete = { deleting = active },
                                            variantGroup = group,
                                            variantIndex = activeIndex,
                                            onVariantChange = selectVariant,
                                            stripExpanded = stripExpanded,
                                            onToggleStrip = { stripExpanded = !stripExpanded },
                                        )
                                    } else {
                                        val running = active.status == ImageGenerationStatus.RUNNING
                                        if (running) {
                                            StudioGeneratingCard(
                                                startedAt = active.createdAt,
                                                aspectRatio = active.options.placeholderAspectRatio,
                                                sketchNote = active.sketchNote.takeIf { it.isNotBlank() },
                                            )
                                        } else if (active.status == ImageGenerationStatus.FAILED) {
                                            CrumpledTile(
                                                message = active.error,
                                                onRetry = if (canSubmit) ({ redo(active) }) else null,
                                                play = active.id == revealRequestId,
                                                modifier = Modifier.fillMaxWidth(0.68f).aspectRatio(1f),
                                            )
                                        } else {
                                            ConversationNote(text = when (active.status) {
                                                ImageGenerationStatus.STOPPED -> stoppedText
                                                ImageGenerationStatus.INTERRUPTED -> interruptedText
                                                else -> active.error
                                            })
                                        }
                                        StudioNoImageActionRow(
                                            showActions = !running && showActions,
                                            canEditDraft = canEditDraft,
                                            canSubmit = canSubmit,
                                            submitting = submitting,
                                            onRedraw = { redo(active) },
                                            onReuse = { reuseRequest(active) },
                                            onCopyPrompt = { copyPrompt(active.prompt) },
                                            onDelete = { deleting = active },
                                            variantGroup = group,
                                            variantIndex = activeIndex,
                                            onVariantChange = selectVariant,
                                            stripExpanded = stripExpanded,
                                            onToggleStrip = { stripExpanded = !stripExpanded },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ── 浮顶栏（戴画家帽的小狼头像 + 画室名胶囊 + 纸面渐隐）──
            ImageStudioTopBar(
                painterAvatar = painterAvatar,
                studioLabel = studioLabel,
                costLabel = run {
                    val today = java.time.LocalDate.now()
                    val zone = java.time.ZoneId.systemDefault()
                    val costs = history.filter { it.status == ImageGenerationStatus.SUCCEEDED && it.estimatedCostFen > 0 }
                    fun costSince(day: java.time.LocalDate) = costs.filter { it.createdAt >= day.atStartOfDay(zone).toInstant().toEpochMilli() }.sumOf { it.estimatedCostFen.toLong() } / 100.0
                    stringResource(R.string.studio_spend, costSince(today), costSince(today.withDayOfMonth(1)))
                },
                artworkCount = visibleHistory.count { it.status == ImageGenerationStatus.SUCCEEDED },
                onBack = ::close,
                onOpenHistory = {
                    canvasPanelOpen = false
                    showHistory = true
                },
                onNewConversation = {
                    canvasPanelOpen = false
                    onNewConversation()
                },
                historyEnabled = historyReady && !picking,
                newChatEnabled = !picking && !submitting,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .onSizeChanged { topBarHeight.px = it.height },
            )

            // ── 悬浮轻提示（不占底部流式高度，彻底消除输入栏上下跳动）──
            val density = LocalDensity.current
            StudioFloatingToast(
                text = toastText,
                error = toastError,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = with(density) { controlsHeight.px.toDp() } + 8.dp),
            )

            ComposerBottomFade(modifier = Modifier.align(Alignment.BottomCenter))

            // ── 底部精简创作台（可选展开画布面板 + 单行工具条 + 输入胶囊）──
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .layout { measurable, constraints ->
                        val maxH = constraints.maxHeight
                        val cappedMaxH = if (maxH == Constraints.Infinity) {
                            maxH
                        } else {
                            val minus48 = maxH - 48.dp.roundToPx()
                            maxOf(minus48, maxH / 2).coerceIn(constraints.minHeight, maxH)
                        }
                        val placeable = measurable.measure(constraints.copy(maxHeight = cappedMaxH))
                        layout(placeable.width, placeable.height) {
                            placeable.placeRelative(0, 0)
                        }
                    }
                    .onSizeChanged { controlsHeight.px = it.height }
                    .verticalScroll(rememberScrollState(), reverseScrolling = true),
            ) {
                StudioCanvasSettingsPanel(
                    visible = canvasPanelOpen,
                    watermarkHighlight = watermarkHighlight,
                    onHighlightFinished = { watermarkHighlight = 0 },
                    aspectPreset = aspectPreset,
                    watermark = watermark,
                    transparent = transparent,
                    enabled = canEditDraft,
                    onSelectAspect = { aspectPreset = it },
                    onWatermarkChange = ::updateWatermark,
                    onTransparentChange = { transparent = it },
                    transparencySupported = transparencySupported,
                )
                if (canvasPanelOpen) Spacer(Modifier.height(6.dp))

                // 写下一轮草稿时，停止操作留在状态条，避免点发送时误停或翻看旧图时找不到停止键。
                val showStopInComposer = busy && prompt.text.isBlank() && runningGroup?.variants?.size == 1
                if (activeRequest != null && runningGroup != null && !showStopInComposer) {
                    StudioRequestStatus(
                        record = activeRequest, version = runningGroup.variantIndex(activeRequest) + 1,
                        onStop = ::stop, onRetry = null,
                        onLocate = { scope.launch { list.animateScrollToItem(activeGroupIndex * 2 + 1) } },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 3.dp),
                    )
                }
                StudioComposerToolbar(
                    lastReference = lastResult,
                    aspectPreset = aspectPreset,
                    watermark = watermark,
                    transparent = transparent,
                    canvasPanelOpen = canvasPanelOpen,
                    vaultCount = liveSelectedVaultCards.size,
                    showLastReference = lastResult != null && refs.referenceIndex(lastResult) < 0 &&
                        plannedReferenceCount(refs + lastResult, anchorImage ?: lastRecord.anchorImage ?: lastResult, liveSelectedVaultCards) <= ReferenceImages.MAX,
                    estimatedFen = estimatedFen,
                    enabled = canEditDraft,
                    onToggleCanvasPanel = { canvasPanelOpen = !canvasPanelOpen },
                    onOpenVault = {
                        canvasPanelOpen = false
                        showVaultSheet = true
                    },
                    onAttachLastReference = {
                        lastResult?.let { prev ->
                            addReferences(listOf(prev), lockAnchor = lastRecord.anchorImage ?: prev)
                        }
                    },
                )

                val promptHint = stringResource(
                    when (refs.size) {
                        0 -> R.string.imagegen_prompt_hint
                        1 -> R.string.imagegen_prompt_hint_one
                        else -> R.string.imagegen_prompt_hint_many
                    },
                )
                val attachmentHeader: (@Composable ColumnScope.() -> Unit)? =
                    if (refs.isEmpty() && liveSelectedVaultCards.isEmpty()) null else {
                        {
                            ReferenceStrip(
                                images = refs,
                                keep = keep,
                                enabled = canEditDraft,
                                onKeepChange = { keep = it },
                                onOpen = { previewIndex = it },
                                onCite = ::citeReference,
                                onRemove = ::removeReference,
                                onAdd = { referenceMenu = true },
                                onClearAll = {
                                    refs = emptyList()
                                    anchorImage = null
                                    previewIndex = null
                                    referenceRemovalWarning()?.let { tell(it, error = true, transient = true) }
                                },
                                onReorder = { from, to ->
                                    refs = refs.toMutableList().apply { add(to, removeAt(from)) }
                                    if (cited()) tell(Res.get(R.string.imagegen_reference_reordered_cited), error = true, transient = true)
                                },
                                anchorLocked = anchorImage != null && refs.isNotEmpty(),
                                onUnlockAnchor = { anchorImage = null },
                                vaultCards = liveSelectedVaultCards,
                                onRemoveVaultCard = { card ->
                                    selectedVaultCards = selectedVaultCards.filterNot { it.id == card.id }
                                },
                            )
                        }
                    }

                val sendEnabled = when {
                    showStopInComposer -> true
                    busy -> false
                    else -> canSubmit && prompt.text.isNotBlank()
                }
                ConversationComposer(
                    modifier = Modifier.guideAnchor(GuideTarget.StudioComposer),
                    value = prompt,
                    onValueChange = { prompt = it },
                    placeholder = if (busy && prompt.text.isBlank()) stringResource(R.string.imagegen_busy_draft_ready) else promptHint,
                    focusRequester = promptFocus,
                    onFocused = { canvasPanelOpen = false },
                    enabled = !submitting && !preparing,
                    header = attachmentHeader,
                    leading = {
                        Box(Modifier.guideAnchor(GuideTarget.StudioAttach)) {
                            ChatComposerAttachButton(
                                expanded = referenceMenu,
                                contentDescription = stringResource(R.string.imagegen_reference_add),
                                enabled = canEditDraft && refs.size < ReferenceImages.MAX,
                                onClick = {
                                    canvasPanelOpen = false
                                    referenceMenu = !referenceMenu
                                },
                            )
                            AppMenu(expanded = referenceMenu, onDismissRequest = { referenceMenu = false }) {
                                AppMenuItem(
                                    label = stringResource(R.string.imagegen_reference_gallery_multi),
                                    icon = AppIcons.Image,
                                    onClick = { referenceMenu = false; if (canEditDraft) picker.gallery() },
                                )
                                AppMenuItem(
                                    label = stringResource(R.string.attach_camera),
                                    icon = AppIcons.Camera,
                                    onClick = { referenceMenu = false; if (canEditDraft) picker.camera() },
                                )
                                AppMenuItem(
                                    label = stringResource(R.string.attach_file),
                                    icon = AppIcons.FileText,
                                    onClick = { referenceMenu = false; if (canEditDraft) picker.file() },
                                )
                            }
                        }
                    },
                    trailing = {
                        ChatComposerSendButton(
                            stopping = showStopInComposer,
                            enabled = sendEnabled,
                        ) {
                            if (showStopInComposer) {
                                stop()
                                tell(stoppedText, transient = true)
                            } else {
                                generate()
                            }
                        }
                    },
                )

                Spacer(Modifier.size(10.dp))
            }
        }
    }

    if (showVaultSheet) {
        VisualVaultSheet(
            vaultStore = vaultStore,
            selectedCardIds = selectedVaultCards.mapTo(HashSet()) { it.id },
            onPickCard = { card -> toggleVaultCard(card) },
            onDeleteCustom = { card ->
                vaultStore.deleteCustomCard(card.id)
                selectedVaultCards = selectedVaultCards.filterNot { it.id == card.id }
            },
            onDismiss = { showVaultSheet = false },
        )
    }

    if (showHistory) {
        ImageConversationHistorySheet(
            vaultStore = vaultStore,
            records = history,
            conversationTitles = conversationTitles,
            currentConversationId = conversationId,
            canOpenConversation = !submitting && !picking,
            canUseReference = { image -> canEditDraft && refs.referenceIndex(image) < 0 && plannedReferenceCount(refs + image, anchorImage ?: recordForImage(image)?.anchorImage ?: image, liveSelectedVaultCards) <= ReferenceImages.MAX },
            canEditArchive = canEditDraft,
            canRedrawArchive = canSubmit,
            onOpenConversation = { id ->
                showHistory = false
                onOpenConversation(id)
            },
            onUseReference = { image ->
                showHistory = false
                val rec = recordForImage(image)
                addReferences(listOf(image), lockAnchor = rec?.anchorImage ?: image)
            },
            onBatchSave = { batch -> requestAlbum(batch.mapNotNull { it.image }) },
            onBatchDelete = { batch -> batchDeleting = batch },
            selectedCardIds = liveSelectedVaultCards.mapTo(HashSet()) { it.id },
            onPickVaultCard = { card ->
                showHistory = false
                toggleVaultCard(card)
            },
            onArchiveAction = { record, action ->
                when (action) {
                    ArchivedImageAction.Favorite -> scope.launch { controller.toggleFavorite(record.id) }
                    ArchivedImageAction.View -> {
                        showHistory = false
                        record.image?.let { img ->
                            val allArt = history.mapNotNull { it.image }
                            viewing = (if (img in allArt) allArt else listOf(img)) to img
                        }
                    }
                    ArchivedImageAction.CircleEdit -> {
                        showHistory = false
                        record.image?.let { img -> markupTarget = record to img }
                    }
                    ArchivedImageAction.ClipZine -> {
                        showHistory = false
                        record.image?.let { img -> zineTarget = img to record.prompt }
                    }
                    ArchivedImageAction.MintSticker -> {
                        showHistory = false
                        record.image?.let { img -> stickerTarget = img to record.prompt }
                    }
                    ArchivedImageAction.SaveVault -> {
                        showHistory = false
                        record.image?.let { img -> vaultSaveTarget = img to record.prompt }
                    }
                    ArchivedImageAction.Reuse -> {
                        showHistory = false
                        reuseRequest(record)
                    }
                    ArchivedImageAction.Redraw -> {
                        showHistory = false
                        redo(record)
                    }
                    ArchivedImageAction.Save -> {
                        showHistory = false
                        record.image?.let(::saveImage)
                    }
                    ArchivedImageAction.Attach -> {
                        showHistory = false
                        record.image?.let { attachImage(record.id, it) }
                    }
                    ArchivedImageAction.Delete -> {
                        showHistory = false
                        deleting = record
                    }
                }
            },
            onDismiss = { showHistory = false },
        )
    }

    val deleteRequests = deleting?.let(::listOf) ?: batchDeleting
    if (deleteRequests.isNotEmpty()) {
        val dismissDelete = { deleting = null; batchDeleting = emptyList<ImageGeneration>() }
        fun confirmDelete() {
            deleting = null
            batchDeleting = emptyList()
            picking = true
            scope.launch {
                try {
                    withContext(NonCancellable) {
                        for (record in deleteRequests) {
                            val siblings = groupStudioTurns(controller.state.value.records.filter {
                                it.sourceConversationId == record.sourceConversationId && it.sourceMessageId == record.sourceMessageId
                            }).firstOrNull { group -> group.variants.any { it.id == record.id } }
                            val deletion = controller.delete(record.id)
                            if (siblings != null) {
                                val owner = if (record.sourceConversationId == conversationId) selection
                                    else StudioSelection(studioPrefs, record.sourceConversationId)
                                owner.removed(siblings, record)
                            }
                            attached.remove(record.id)
                            val retainedPaths = controller.state.value.records
                                .flatMap { it.imagePaths() }.toSet()
                            val removedPaths = record.imagePaths()
                                .filter { it.startsWith("image-history/") && it !in retainedPaths }.toSet()
                            if (anchorImage?.path in removedPaths) anchorImage = null
                            val warning = if (refs.any { it.path in removedPaths }) {
                                refs = refs.filterNot { it.path in removedPaths }
                                previewIndex = null
                                referenceRemovalWarning()
                            } else {
                                null
                            }
                            if (deletion.cleanupFailed) {
                                tell(listOfNotNull(historyCleanupText, warning).joinToString("\n"), error = true)
                            } else if (warning != null) {
                                tell(warning, error = true, transient = true)
                            }
                            if (removedPaths.isNotEmpty()) notifyHistoryImagesDeleted(removedPaths)
                        }
                    }
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { tell(historyWriteText, error = true) }
                finally { picking = false }
            }
        }
        val single = deleting
        if (single != null) {
            val siblings = history.filter {
                it.sourceConversationId == single.sourceConversationId &&
                    (it.id == single.id || (single.sourceMessageId.isNotBlank() && it.sourceMessageId == single.sourceMessageId))
            }
            StudioDeleteVersionDialog(
                record = single, version = siblings.indexOfFirst { it.id == single.id } + 1, total = siblings.size,
                onDismiss = dismissDelete, onConfirm = ::confirmDelete,
            )
        } else {
            AppConfirmDialog(
                title = stringResource(R.string.imagegen_history_delete),
                message = stringResource(R.string.studio_batch_delete, deleteRequests.size),
                confirmText = stringResource(R.string.action_delete),
                destructive = true, onDismiss = dismissDelete, onConfirm = ::confirmDelete,
            )
        }
    }

    viewing?.let { (images, initial) ->
        val feedback = viewerNotice?.value
        if (feedback != null) {
            LaunchedEffect(feedback) {
                delay(3_200)
                if (viewerNotice.value === feedback) viewerNotice.value = null
            }
        }
        AttachmentViewerDialog(
            images = images,
            initial = initial,
            onDismiss = { viewing = null },
            originalFor = { att -> recordForImage(att)?.comparisonOriginal() },
            isFavoriteFor = { att -> recordForImage(att)?.favorite == true },
            canFavoriteFor = { att -> recordForImage(att) != null },
            onToggleFavorite = { att ->
                recordForImage(att)?.let { rec -> scope.launch { controller.toggleFavorite(rec.id) } }
            },
            onCircleEdit = if (canSubmit) ({ att ->
                viewing = null
                markupTarget = recordForImage(att) to att
            }) else null,
            onUseAsReference = if (canEditDraft) ({ att ->
                viewing = null
                if (refs.referenceIndex(att) < 0) {
                    addReferences(listOf(att), lockAnchor = recordForImage(att)?.anchorImage ?: att)
                }
            }) else null,
            onAttachToChat = if (canEditDraft) ({ att ->
                viewing = null
                val key = recordForImage(att)?.id ?: "ref:${att.path ?: att.hashCode()}"
                attachImage(key, att)
            }) else null,
            onClipToZine = { att ->
                viewing = null
                zineTarget = att to recordForImage(att)?.prompt.orEmpty()
            },
            onMintSticker = { att ->
                viewing = null
                stickerTarget = att to recordForImage(att)?.prompt.orEmpty()
            },
            onSaveToVault = { att ->
                viewing = null
                vaultSaveTarget = att to recordForImage(att)?.prompt.orEmpty()
            },
            onSaveImage = { att ->
                saveImage(att)
            },
            onSaveAs = { att ->
                saveImageAs(att)
            },
            toastText = feedback?.text,
            toastError = feedback?.error == true,
        )
    }

    markupTarget?.let { (rec, img) ->
        CrayonMarkupEditorDialog(
            image = img,
            onDismiss = { markupTarget = null },
            onSubmit = { submission ->
                markupTarget = null
                val refsToSend = buildList {
                    add(img)
                    submission.annotatedAttachment?.let(::add)
                }
                submitPayload(
                    MediaPanelGeneratePayload(
                        prompt = submission.userPrompt,
                        effectivePrompt = submission.prompt,
                        references = refsToSend,
                        options = rec?.options ?: ImageOptions.fromPreset(aspectPreset, watermark = watermark, transparent = transparent),
                        anchorImage = rec?.anchorImage ?: img,
                        sketchNote = submission.userPrompt.take(32),
                        vaultLabels = rec?.vaultLabels.orEmpty(),
                    ),
                )
            },
        )
    }

    stickerTarget?.let { (img, hint) ->
        MintStickerDialog(
            image = img,
            defaultLabel = hint.take(8),
            onDismiss = { stickerTarget = null },
            onDone = { msg ->
                stickerTarget = null
                tell(msg, transient = true)
            },
        )
    }

    zineTarget?.let { (img, hint) ->
        ClipToZineDialog(
            image = img,
            defaultCaption = hint.take(20),
            onDismiss = { zineTarget = null },
            onDone = { msg ->
                zineTarget = null
                tell(msg, transient = true)
            },
        )
    }

    vaultSaveTarget?.let { (img, hint) ->
        SaveToVaultDialog(
            initialKind = VaultCardKind.CHARACTER,
            defaultName = hint.take(10),
            onDismiss = { vaultSaveTarget = null },
            onConfirm = { kind, name, note ->
                vaultSaveTarget = null
                scope.launch {
                    try {
                        val savedCard = vaultStore.saveCardFromAttachment(context, kind, name, note, img)
                        val resId = if (kind == VaultCardKind.CHARACTER) R.string.vault_saved_char else R.string.vault_saved_style
                        tell(Res.get(resId, savedCard.name), transient = true)
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (error: Exception) { tell(failure(error), error = true) }
                }
            },
        )
    }

    previewIndex?.let { index ->
        ReferencePreviewDialog(
            images = refs,
            index = index,
            enabled = canEditDraft,
            onDismiss = { previewIndex = null },
            onCite = { citeReference(index) },
            onMove = { by -> moveReference(index, by) },
            onRemove = { removeReference(index) },
        )
    }
}

@Stable
private class LayoutPxState {
    var px by mutableIntStateOf(0)
}

@Composable
private fun rememberStudioPadding(
    fixed: PaddingValues,
    top: LayoutPxState,
    bottom: LayoutPxState,
): PaddingValues {
    val density = LocalDensity.current
    return remember(fixed, top, bottom, density) {
        object : PaddingValues by fixed {
            override fun calculateTopPadding(): Dp =
                fixed.calculateTopPadding() + with(density) { top.px.toDp() }

            override fun calculateBottomPadding(): Dp =
                fixed.calculateBottomPadding() + with(density) { bottom.px.toDp() }
        }
    }
}
