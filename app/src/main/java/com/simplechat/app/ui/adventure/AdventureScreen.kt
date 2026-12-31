package com.simplechat.app.ui.adventure

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBookProgress
import com.simplechat.app.adventure.AdventureChoice
import com.simplechat.app.adventure.AdventureStore
import com.simplechat.app.adventure.YiHuiMemory
import com.simplechat.app.adventure.isYiHui
import com.simplechat.app.data.SettingsStore
import com.simplechat.app.medication.LocalMedicationPrivacy
import com.simplechat.app.ui.chat.AdventureBranchBanner
import com.simplechat.app.ui.chat.AdventureInk
import com.simplechat.app.ui.chat.ChatViewModel
import com.simplechat.app.ui.chat.YiHuiScene
import com.simplechat.app.ui.chat.choice
import com.simplechat.app.ui.chat.copyToClipboard
import com.simplechat.app.ui.chat.isAtBottom
import com.simplechat.app.ui.chat.readYiHui
import com.simplechat.app.ui.chat.requestBottomForMeasure
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AssistantProfile
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 独立全屏「奇遇」互动游玩界面（与日常 `ChatScreen` 彻底解耦）：
 * - 顶部悬挂木牌背景介绍板（开局展开，开始对话后自动向上收起仅露下沿轮次，点下沿可再拉下）；
 * - 独立气泡消息流（旁白 / 对话 / 动作 / 心理严格分离）；
 * - 消息中的剧情路标和切换分支时的底部提示；
 * - 右侧滑出菱形「剧情进度树」+ 右边缘左滑唤出；
 * - 底部奇遇专属输入栏（或结局回顾只读操作条）与结局展示页。
 */
@Composable
internal fun AdventureScreen(
    vm: ChatViewModel,
    settingsStore: SettingsStore,
    adventureStore: AdventureStore,
    assistant: AssistantProfile,
    drafts: SaveableStateHolder,
    initialMessageId: String?,
    onBackToShelf: () -> Unit,
    onReturnedToDaily: () -> Unit,
    onConversationChanged: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val adventure = vm.adventure

    val storeState by adventureStore.state.collectAsStateWithLifecycle()
    val story = adventure.activeStory
    val progress = storeState.progressByStory[story.id] ?: AdventureBookProgress(story.id)
    val currentConvId = vm.currentConversationId ?: return
    // 流式文字变化不重新扫描此前已完成的回合。
    val settledTail by remember(vm) { derivedStateOf { vm.messages.lastOrNull()?.takeUnless { it.streaming } } }
    val round = remember(currentConvId, settledTail) { adventure.turnCount }
    val reading = remember(currentConvId, story.isYiHui, settledTail) {
        if (story.isYiHui) readYiHui(vm.messages) else null
    }
    val choice = when {
        !adventure.playing || settledTail == null -> null
        reading?.scene == YiHuiScene.SUMMIT && !reading.capGiven -> key(
            currentConvId, settledTail?.id, LocalMedicationPrivacy.current, assistant.name,
            vm.currentMemoryEnabled, vm.currentConversationMemoryPaused, vm.liveMemoryIds,
        ) {
            produceState<AdventureChoice?>(null) { value = adventure.currentChoice() }.value
        }
        else -> reading?.choice(YiHuiMemory())
    }
    val currentVisits = remember(progress, currentConvId) { progress.visitsFor(currentConvId) }
    val visitsByMessageId = remember(currentVisits) {
        currentVisits.groupBy { it.anchorMessageId }
    }
    val visitedNodeCount = remember(progress) {
        progress.allVisitedNodeIds().size
    }

    var treeOpen by remember(currentConvId) { mutableStateOf(false) }
    var signExpanded by rememberSaveable(currentConvId) {
        mutableStateOf(adventure.playing && round == 0)
    }
    val motion = rememberMotionEnabled()
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val ime = rememberAdventureIme()
    val boardHidden by remember(ime, density) { derivedStateOf { ime.progress(density) == 1f } }
    val heightPx = LocalWindowInfo.current.containerSize.height
    val screenHeight = with(density) { heightPx.toDp() }
    val boardHeight = if (choice != null) (screenHeight * 0.28f).coerceAtMost(260.dp)
        else (screenHeight * 0.46f).coerceIn(220.dp, 380.dp)
    LaunchedEffect(currentConvId, choice != null) {
        if (choice != null) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }
    // 等木牌完全不可见再复位，避免键盘升起时又触发手动折叠的缩放和摆动。
    LaunchedEffect(boardHidden, currentConvId) {
        if (boardHidden) signExpanded = false
    }
    val canLeave = !adventure.busy && !vm.isSubmittingChatInput
    var confirmFinish by remember(currentConvId, adventure.playing) { mutableStateOf(false) }
    // 首幕自动展开时不打断阅读。
    var guideRequested by rememberSaveable(currentConvId) { mutableStateOf(false) }
    val guideReady = initialMessageId == null && adventure.playing && settledTail != null &&
        !adventure.actionBlocked && !vm.compacting && !treeOpen && !confirmFinish && !adventure.endingPageOpen &&
        adventure.branchBanner == null && adventure.error == null && vm.banner == null
    PageGuide(
        if (story.isYiHui) TourChapter.YIHUI else TourChapter.STORY,
        ready = guideRequested && signExpanded && guideReady && !boardHidden,
    ) { guideRequested = false }
    if (confirmFinish) {
        AppConfirmDialog(
            title = stringResource(R.string.adventure_confirm_finish_title),
            message = stringResource(R.string.adventure_confirm_finish_hint),
            confirmText = stringResource(R.string.adventure_ui_finish),
            onDismiss = { confirmFinish = false },
            onConfirm = {
                confirmFinish = false
                if (vm.currentConversationId == currentConvId && !adventure.actionBlocked) adventure.finish()
            },
        )
    }

    BackHandler {
        when {
            treeOpen -> treeOpen = false
            adventure.endingPageOpen -> adventure.dismissEndingPage()
            adventure.turningPage -> adventure.cancel()
            canLeave -> onBackToShelf()
        }
    }

    val messages = vm.messages
    val messageCount by remember(messages) { derivedStateOf { messages.size } }
    val anchor = remember(currentConvId, initialMessageId) { messages.indexOfFirst { it.id == initialMessageId } }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = if (anchor >= 0) anchor else Int.MAX_VALUE)
    var followingTail by remember(currentConvId) { mutableStateOf(anchor < 0) }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> followingTail = false
                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    snapshotFlow { listState.isScrollInProgress }.first { !it }
                    followingTail = listState.isAtBottom()
                }
            }
        }
    }
    // 使用布局后的实际下边界，单条回复超过一屏也能在用户上翻时停止跟随。
    LaunchedEffect(listState, motion) {
        var count = messageCount
        snapshotFlow {
            listState.layoutInfo.totalItemsCount to
                (followingTail && !listState.isScrollInProgress && !listState.isAtBottom())
        }.collect { (size, needsScroll) ->
            if (size == 0) return@collect
            val added = size > count
            count = size
            if (!needsScroll) return@collect
            val last = size - 1
            // 手势可以取消滚动动画，不能连同后续跟底的订阅一起取消。
            if (motion && added) coroutineScope { launch { listState.animateScrollToItem(last) } }
            if (followingTail && !listState.isScrollInProgress) listState.requestBottomForMeasure(last)
        }
    }

    // 保留最近一次提示，避免退场淡出时文字提前清空闪烁
    var displayedBanner by remember { mutableStateOf<AdventureBranchBanner?>(null) }
    LaunchedEffect(adventure.branchBanner) {
        adventure.branchBanner?.let { displayedBanner = it }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .paper(colors.pageBackground),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = Space.ContentMaxWidth)
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            AdventureNavigation(
                title = story.title,
                visitedNodeCount = visitedNodeCount,
                playing = adventure.playing,
                canLeave = canLeave,
                actionEnabled = !adventure.actionBlocked,
                onBack = onBackToShelf,
                onOpenTree = { treeOpen = true },
                onFinish = { confirmFinish = true },
            )
            if (!boardHidden) {
                AdventureHangingSignboard(
                    story = story,
                    round = round,
                    expanded = signExpanded,
                    onToggleExpanded = {
                        signExpanded = !signExpanded
                        guideRequested = signExpanded && guideReady
                    },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                        .widthIn(max = 584.dp)
                        .hideBoardWithIme(ime).guideAnchor(GuideTarget.TripBoard)
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    maxBoardHeight = boardHeight,
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    // 渐隐区延伸到上下控件下方，点击时让木牌、标题栏和输入栏优先。
                    .zIndex(-1f)
                    .adventureTreeSwipe(!treeOpen && !adventure.endingPageOpen && !adventure.actionBlocked) {
                        treeOpen = true
                    },
            ) {
                AdventureMessageList(
                    messages = messages,
                    story = story,
                    reading = reading,
                    visitsByMessageId = visitsByMessageId,
                    assistant = assistant,
                    retryEnabled = adventure.playing && !adventure.actionBlocked,
                    listState = listState,
                    onStreamBatch = {
                        if (followingTail && !listState.isScrollInProgress) {
                            listState.requestBottomForMeasure(messages.lastIndex)
                        }
                    },
                    contentPadding = PaddingValues(
                        top = AdventureEdgeOverlap + 10.dp,
                        bottom = AdventureEdgeOverlap + 14.dp,
                    ),
                    onRetry = { msg ->
                        followingTail = true
                        adventure.retryReply(msg, onConversationChanged)
                    },
                    canContinue = vm::canContinue,
                    onContinue = { message ->
                        followingTail = true
                        vm.continueMessage(message)
                    },
                    onCopy = { text ->
                        copyToClipboard(context, text)
                        Toast.makeText(context, R.string.md_copied, Toast.LENGTH_SHORT).show()
                    },
                    onOpenTree = { treeOpen = true },
                    onTapBlank = {
                        if (ime.progress(density) > 0f) {
                            focusManager.clearFocus()
                            keyboard?.hide()
                        }
                    },
                    modifier = Modifier.adventureViewport(ime, listState, messageCount - 1, followingTail),
                )

                // 分支切换后的轻提示条（贴底悬浮，不遮挡聊天内容，也不与消息路标重复）
                androidx.compose.animation.AnimatedVisibility(
                    visible = adventure.branchBanner != null,
                    enter = if (motion) fadeIn(tween(220)) + scaleIn(initialScale = 0.94f, animationSpec = tween(220))
                        else EnterTransition.None,
                    exit = if (motion) fadeOut(tween(260)) else ExitTransition.None,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                ) {
                    displayedBanner?.let { banner ->
                        AdventureBottomToast(banner = banner)
                    }
                }

            }

            // 后台操作进度轻提示（如提前收尾 / 切分叉）
            if (adventure.busy && !adventure.endingPageOpen) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .background(
                            if (dark) Color(0xFF3E3122) else Color(0xFFFFF2D6),
                            SketchShapes.Small,
                        )
                        .crayonBorder(SketchShapes.Small, color = colors.softLine, width = 1.dp, seed = 83)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(15.dp),
                        strokeWidth = 2.dp,
                        color = if (dark) Color(0xFFE0B46A) else AdventureInk,
                    )
                    Text(
                        text = stringResource(if (adventure.turningPage) R.string.adventure_turning_page else R.string.adventure_ui_finishing),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (dark) Color(0xFFFFE2A8) else AdventureInk,
                    )
                    if (adventure.turningPage) AdventureTextLink(stringResource(R.string.action_cancel), adventure::cancel)
                }
            }

            // 可关闭报错条（优先展示奇遇控制器错误，其次兜底展示发送/网络错误横幅）
            val activeError = adventure.error
            if (activeError != null) {
                AdventureErrorStrip(
                    message = activeError,
                    onDismiss = adventure::clearError,
                )
            } else {
                vm.banner?.let { chatBanner ->
                    AdventureErrorStrip(
                        message = chatBanner,
                        onDismiss = vm::dismissBanner,
                    )
                }
            }

            val page = choice
            if (page != null) {
                val anchorId = settledTail?.id
                AdventureChoiceBoard(
                    title = page.title,
                    options = page.options.map { it.text },
                    enabled = anchorId != null && !treeOpen && !adventure.actionBlocked && !vm.compacting,
                    onChoose = { index ->
                        if (anchorId != null && vm.currentConversationId == currentConvId) {
                            adventure.choose(anchorId, page.options[index]) {
                                signExpanded = false
                                followingTail = true
                            }
                        }
                    },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                        .widthIn(max = 584.dp)
                        .heightIn(max = (screenHeight * 0.36f).coerceAtMost(320.dp)),
                )
            } else if (adventure.playing) {
                drafts.SaveableStateProvider(currentConvId) {
                    AdventureInputBar(
                        vm = vm,
                        settingsStore = settingsStore,
                        enabled = !adventure.busy && !treeOpen && !vm.compacting,
                        suggestions = reading?.suggestions?.takeIf { settledTail?.id == reading.history.lastCompletedReply?.id },
                        canSendSuggestion = {
                            vm.currentConversationId == currentConvId && vm.messages.lastOrNull()?.id == reading?.history?.lastCompletedReply?.id &&
                                !adventure.actionBlocked
                        },
                        onInputOpen = { signExpanded = false },
                        onSendText = { text, onStored, onFailure ->
                            vm.sendAdventure(text, onStored = {
                                onStored()
                                signExpanded = false
                                followingTail = true
                            }, onFailure = onFailure)
                        },
                        onStop = vm::stop,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                val activeEnding = adventure.activeEnding()
                AdventureReadOnlyArchiveBar(
                    endingTitle = activeEnding?.title?.let(::adventureNodeName) ?: story.title,
                    isHiddenEnding = activeEnding?.isHidden == true,
                    onOpenEnding = adventure::openEndingPage,
                    enabled = !adventure.busy && !vm.switching,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // 右侧滑出菱形「剧情进度树」浮层
        AdventureNodeTreeOverlay(
            visible = treeOpen,
            story = story,
            coverFile = adventureStore.coverFile(story.id),
            progress = progress,
            currentConversationId = currentConvId,
            busy = adventure.actionBlocked,
            onSelectNode = { node ->
                treeOpen = false
                adventure.branchFromTreeNode(node, onSwitched = onConversationChanged)
            },
            onDismiss = { treeOpen = false },
            modifier = Modifier.fillMaxSize(),
        )

        // 结局纪念展示页
        if (adventure.endingPageOpen) {
            val defaultName = stringResource(R.string.assistant_default_name)
            AdventureEndingSheet(
                adventure = adventure,
                story = story,
                coverFile = adventureStore.coverFile(story.id),
                progress = progress,
                ending = adventure.activeEnding(),
                companionName = assistant.name.ifBlank { defaultName },
                streaming = vm.isStreaming,
                onReturnToDaily = { remember ->
                    adventure.returnToDaily(remember, onReturned = onReturnedToDaily)
                },
                onExploreTree = {
                    adventure.dismissEndingPage()
                    treeOpen = true
                },
                onBackToShelf = {
                    adventure.dismissEndingPage()
                    onBackToShelf()
                },
                onDismiss = adventure::dismissEndingPage,
            )
        }
    }
}
