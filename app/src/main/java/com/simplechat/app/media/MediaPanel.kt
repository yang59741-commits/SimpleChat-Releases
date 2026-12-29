package com.simplechat.app.media

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import com.simplechat.app.App
import com.simplechat.app.AppContainer
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.ui.LocalTabActive
import com.simplechat.app.ui.chat.requestBottomForMeasure
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.common.rememberPainterAssistantAvatar
import com.simplechat.app.ui.guide.LocalTabTourRequested
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.TourLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * 独立生图画室页（V3 蜡笔手账画室）：
 * - 沉浸全屏画布 + 画家帽小狼浮顶栏（轻点头像/画室名直接翻阅手账画册）；
 * - 空态采用手绘 2D 立体「Painting」字标（画板 a + 画笔 i + 小兽爪 i）与联动画幅的短灵感卡片；
 * - 成品图统一为拍立得作品卡（收藏后于右上角显示静默星标）+ 与主聊天同款的安静图标操作行（圈改 / 重画 ▾ / 保存 / 更多，同行整合版本切换）；
 * - 输入框下排工具条（可视化画幅与设置面板 / 素材卡 / 右端固定预估费用）+ 悬浮不抖动轻提示 + 缩略图下方显性「＋图N」秒插签。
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
    val history = remember(generationState.records, generationState.pendingRequests) {
        (generationState.records + generationState.pendingRequests).sortedBy { it.createdAt }
    }
    val latestDeleteHandler = rememberUpdatedState(onHistoryImagesDeleted)
    val list = rememberLazyListState()
    val prompt by draft.prompt
    val refs by draft.references
    val aspectPreset by draft.aspectPreset
    var watermark by draft.watermark
    var transparent by draft.transparent
    val selectedVaultCards by draft.vaultCards
    val ui = rememberStudioPanelState()
    with(ui) {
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
        LaunchedEffect(locateWatermark) {
            if (locateWatermark) {
                showHistory = false
                showVaultSheet = false
                canvasPanelOpen = true
                watermarkHighlight++
                onWatermarkLocated()
            }
        }
        val focusManager = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(canvasPanelOpen) {
            if (canvasPanelOpen) {
                focusManager.clearFocus()
                keyboard?.hide()
            } else {
                watermarkHighlight = 0
            }
        }

        val visibleHistory = remember(history, conversationId) {
            if (conversationId == null) emptyList() else history.filter { it.sourceConversationId == conversationId }
        }
        val activeRequest = visibleHistory.lastOrNull { it.status == ImageGenerationStatus.RUNNING }
        val busy = activeRequest != null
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
        // 每次打开大图单独持有保存反馈，旧的异步保存结果不会覆盖下一次查看或画室报错。
        val viewerNotice = if (viewing != null) remember { mutableStateOf<ViewerSaveNotice?>(null) } else null
        val peekedGroup = remember(conversationId) { mutableStateOf<String?>(null) }
        var peekedGroupKey by peekedGroup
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

        val defaultInspirations = listOf(
            StudioInspiration(stringResource(R.string.imagegen_suggest_1), ImageAspectPreset.PORTRAIT_3_4, PostcardScene.Cat),
            StudioInspiration(stringResource(R.string.imagegen_suggest_2), ImageAspectPreset.LANDSCAPE_4_3, PostcardScene.Lighthouse),
            StudioInspiration(stringResource(R.string.studio_inspire_extra), ImageAspectPreset.LANDSCAPE_16_9, PostcardScene.Bookshop),
            StudioInspiration(stringResource(R.string.imagegen_suggest_3), ImageAspectPreset.SQUARE_1_1, PostcardScene.Forest),
        )
        val primaryCharacterName = vaultState.characters.firstOrNull()?.name
        val personalState = remember(studioPrefs) {
            mutableStateOf(studioPrefs.getBoolean(PrefKeyPersonalInspiration, true))
        }
        val showPersonal = personalState.value && LocalTabActive.current && historyReady && groups.isEmpty() && !busy
        val inspirationState = remember(showPersonal, primaryCharacterName, defaultInspirations) {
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
            inspirationState.value = (dynamic + defaultInspirations).distinctBy { it.prompt }
        }

        fun close() { if (!submitting) onClose() }
        BackHandler(enabled = LocalTabActive.current) {
            if (canvasPanelOpen) {
                canvasPanelOpen = false
            } else {
                close()
            }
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

        val timeline = StudioTimeline(
            history, visibleHistory, groups, selection, historyReady, loading, activeRequest, activeGroupIndex,
        )
        val callbacks = StudioPanelCallbacks(
            onImageGenerated, onClose, onGenerateRequest, onNewConversation, onOpenConversation,
            onRetryRequest, onContinueVariant, isChatVersion,
        )
        val actions = StudioPanelActions(
            ui, draft, timeline, callbacks, context, scope, studioPrefs, conversationId, liveSelectedVaultCards,
            canEditDraft, canSubmit, submitting, peekedGroup, container, resources, clipboard,
        )

        val picker = rememberReferenceImagesPicker(
            enabled = canEditDraft,
            maxItems = ReferenceImages.MAX,
            onSelected = { actions.addReferences(it) },
            onError = { tell(it, error = true) },
            onLoading = { picking = it },
        )

        val saves = actions.studioSaves(viewerNotice)
        val capability by remember(container) {
            container.mediaConfigStore.flow.map { ImageOptions.pricingModel(it) to MediaApi.supportsTransparentOutput(it) }
                .catch { emit("" to false) }
        }.collectAsState(initial = "" to true)
        val (pricingModel, transparencySupported) = capability
        LaunchedEffect(transparencySupported) { if (!transparencySupported) transparent = false }
        val nextOptions = ImageOptions.fromPreset(aspectPreset, watermark = watermark, transparent = transparent && transparencySupported)

        actions.StudioCanvas(
            painterAvatar, studioLabel, list, promptFocus, inspirationState, personalState,
            picker, saves, nextOptions, pricingModel, transparencySupported,
        )
        actions.StudioDialogs(conversationTitles, viewerNotice, latestDeleteHandler, saves)

    }
}
