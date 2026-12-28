package com.simplechat.app.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.AppContainer
import com.simplechat.app.media.ImageGenerationState
import com.simplechat.app.ui.bottomInsetPadding
import com.simplechat.app.ui.common.AssistantProfile
import com.simplechat.app.ui.common.ComposerBottomFade
import com.simplechat.app.ui.effectiveBottomInsetPx
import com.simplechat.app.ui.guide.GuidePortraitOverride
import com.simplechat.app.ui.guide.GuidePose
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.zine.rememberJournalEntry
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class ChatHeaderNavigation(
    val onOpenDrawer: () -> Unit,
    val onNewConversation: () -> Unit,
    val onOpenJournal: (LocalDate, Boolean) -> Unit,
    val onOpenZineIssue: (String) -> Unit,
    val onOpenSettingsAssistant: (String?) -> Unit,
    val onOpenAdventureBookshelf: (() -> Unit)? = null,
)

@Composable
internal fun BoxScope.ChatScreenHeader(
    vm: ChatViewModel,
    appContainer: AppContainer,
    composer: ChatComposer,
    viewport: ChatViewport,
    controls: ChatInteractions,
    insets: ChatScreenInsets,
    checkIn: ChatCheckInState,
    imageGeneration: State<ImageGenerationState>,
    assistant: AssistantProfile,
    voiceCall: ChatVoiceCall,
    studio: ChatStudio,
    settingsAssistantOpen: Boolean,
    navigation: ChatHeaderNavigation,
) {
    val imageGenState by imageGeneration
    val messageCount = viewport.messageCount
    val listState = viewport.listState

    val painting = remember(imageGenState.records, vm.currentConversationId) {
        imageGenState.records.any { record ->
            record.sourceConversationId.isNotBlank() && record.sourceConversationId == vm.currentConversationId &&
                record.status == com.simplechat.app.media.ImageGenerationStatus.RUNNING
        }
    }
    val portrait by remember(vm, painting, checkIn.checkInSucceeded, checkIn.medicationNotice) {
        derivedStateOf {
            portraitActivity(vm.messages.lastOrNull(), painting, checkIn.checkInSucceeded && checkIn.medicationNotice != null)
        }
    }
    val entry = rememberJournalEntry(appContainer)
    val adventure = vm.adventure
    fun clearPanels() {
        controls.dismissInput()
        controls.dismissBookmark()
        controls.sidebar.dismiss()
        if (controls.messageIndex.isOpen || controls.messageIndex.revealed > 0f) {
            controls.messageIndex.collapse()
        }
        controls.panels.close()
    }
    val showAdventure = !vm.switching && !settingsAssistantOpen &&
        (adventure.isAdventure || (vm.immersiveRoleplay && !adventure.fictional))
    val binding by appContainer.zineGenerator.progress.collectAsStateWithLifecycle()
    val overridePose = when {
        vm.compacting -> GuidePose.Compression
        binding.isRunning -> GuidePose.Binding
        else -> null
    }
    GuidePortraitOverride(overridePose) {
        ChatTopBar(
            journalUnread = entry.unread,
            onAvatarExpand = ::clearPanels,
            onOpenAdventure = if (showAdventure && navigation.onOpenAdventureBookshelf != null) ({
                clearPanels()
                controls.panels.assistantCardOpen = false
                controls.panels.assistantEditOpen = false
                navigation.onOpenAdventureBookshelf()
            }) else null,
            adventurePlaying = adventure.playing,
            adventureTurns = if (adventure.isAdventure) adventure.turnCount else null,
            onOpenJournal = {
                val issue = entry.issue
                if (issue != null) navigation.onOpenZineIssue(issue.id)
                else navigation.onOpenJournal(entry.date, entry.weekly)
            },
            hasMessages = messageCount > 0,
            readingHistory = rememberReadingHistory(listState, viewport.scroll.detached),
            activity = portrait,
            onOpenMessageIndex = if (messageCount > 0) ({
                controls.dismissInput()
                controls.dismissBookmark()
                controls.sidebar.dismiss()
                controls.messageIndex.open()
            }) else null,
            profile = assistant,
            onMenu = {
                controls.dismissInput()
                controls.dismissBookmark()
                controls.sidebar.dismiss()
                controls.messageIndex.collapse()
                controls.panels.pendingPanel = null
                navigation.onOpenDrawer()
            },
            onOpenCard = {
                controls.dismissInput()
                controls.dismissBookmark()
                controls.sidebar.dismiss()
                controls.panels.assistantCardOpen = true
            },
            onVoiceChat = voiceCall::requestVoiceChat,
            onNewChat = {
                controls.dismissInput()
                controls.dismissBookmark(immediate = true)
                controls.sidebar.dismiss()
                if (controls.messageIndex.isOpen || controls.messageIndex.revealed > 0f) {
                    controls.messageIndex.collapse()
                }
                navigation.onNewConversation()
                controls.panels.close()
                // 新对话 = "我要看新的"，恢复跟随
                viewport.scroll.detached = false
            },
            onGenerateImage = {
                studio.openImageGeneration(
                    composer.input.value,
                    composer.pending.value.filter { it.isImage },
                )
            },
            onOpenSettingsAssistant = {
                controls.dismissInput()
                controls.dismissBookmark()
                controls.sidebar.dismiss()
                controls.panels.close()
                navigation.onOpenSettingsAssistant(null)
            },
            onOpenStickyNotes = controls.onOpenStickyNotes?.let { { controls.openStickyNotesManage(null, false) } },
            onAvatarMenuOpenChange = { open ->
                if (controls.panels.avatarMenuOpen != open) controls.panels.avatarMenuOpen = open
            },
            onMoreMenuOpenChange = { open ->
                if (controls.panels.topBarMoreMenuOpen != open) controls.panels.topBarMoreMenuOpen = open
            },
            engineerMode = settingsAssistantOpen || controls.panels.slashSettingActive,
            modifier = Modifier
                .align(if (insets.compactComposer.value) Alignment.TopStart else Alignment.TopCenter)
                .then(if (insets.compactComposer.value) Modifier.width(insets.compactHeaderWidth) else Modifier)
                .onSizeChanged { insets.bounds.topBarHeight = it.height },
        )
    }
}

@Composable
internal fun BoxScope.ChatReadingControls(
    vm: ChatViewModel,
    viewport: ChatViewport,
    insets: ChatScreenInsets,
    scope: CoroutineScope,
    backToBottomVisible: Boolean,
) {
    val listState = viewport.listState

    /*
     * 换会话时的白屏转圈。
     *
     * 只在"切换会话"且**等了一小会儿还没就位**时出现：短会话一闪而过，
     * 没必要闪个圈；长消息排版慢，这时给个明确的"在加载"，
     * 比让人看着列表自己往下滑要好。
     */
    if (viewport.loadingConversation && viewport.showLoading.value) {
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
            .padding(insets.padding(PaddingValues(top = (insets.topBarPadding - 10.dp).coerceAtLeast(12.dp), bottom = 12.dp)))
            .fillMaxHeight(),
    )

    val readingButtonModifier = Modifier
        .align(Alignment.BottomEnd)
        .padding(
            insets.padding(PaddingValues(end = 16.dp, bottom = 12.dp)),
        )

    BackToBottomButton(
        /*
         * ★ 显隐判据里必须有 `viewport.scroll.detached`（用户主动离开底部），**不能只有 `!atBottom`**。
         *
         * `!atBottom` 在**跟随过程中**会以内容到达的节奏来回翻：每来一批字
         * `canScrollForward` 变真 → 按钮冒出来；跟底把它吃掉 → 又变假 → 按钮消失。
         * 表现就是"一触发跟底，按钮就不停闪烁"。
         *
         * `viewport.scroll.detached` 是**意图**而不是**位置**：跟随期间它一直是假，
         * 所以跟底时这个按钮压根不存在 —— 正是要的。
         * 留 `!atBottom` 只是为了避免"明明已经在底部还挂着一个回到底部"。
         */
        visible = backToBottomVisible,
        // 生成中在按钮外圈转一圈进度环；生成完自动消失
        generating = vm.isStreaming,
        onClick = {
            // 用户显式要"看最新的" —— 这是少数几个该主动滚动的地方之一
            viewport.scroll.detached = false
            scope.launch { listState.scrollToBottom() }
        },
        modifier = readingButtonModifier.onGloballyPositioned { coords ->
            insets.bounds.backToBottomCoords[0] = coords
            insets.bounds.fabBoundsHolder.rectInRoot = coords.boundsInRoot()
        },
    )
}

@Composable
internal fun BoxScope.ChatComposerDock(
    controls: ChatInteractions,
    insets: ChatScreenInsets,
    behindComposer: @Composable BoxScope.() -> Unit = {},
    content: @Composable (Modifier) -> Unit,
) {
    val composerColumn = if (insets.compactComposer.value) Modifier.padding(start = insets.compactHeaderWidth) else Modifier
    /*
     * 面板展开时，点消息区任意处即可关闭。
     *
     * 这层是**透明**的、只在面板展开时存在，并且会吃掉这一击 ——
     * 否则用户点空白处关面板，顺手还点开了底下那条消息。
     */
    if (controls.panels.panel != InputPanelState.NONE) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    controls.dismissInput()
                    controls.panels.close()
                },
        )
    }

    if (insets.showComposerFade.value) {
        val fadeBg = LocalChatColors.current.pageBackground
        ComposerBottomFade(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .then(composerColumn)
                .drawBehind {
                    val insetPx = effectiveBottomInsetPx(
                        insets.bottomTabInset,
                        insets.imeSuppressed,
                        insets.navBarInsets,
                        insets.imeInsets,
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
                    effectiveBottomInsetPx(insets.bottomTabInset, insets.imeSuppressed, insets.navBarInsets, insets.imeInsets)
                },
        )
    }

    // 位于底部渐隐遮罩之上、输入栏与 24% 小签之下（供暖银灰狼爪阅读书签自然穿出且保持全屏命中测试）。
    behindComposer()

    // 先让出统一的底部留白（底栏 / 导航栏 / 键盘最大值），再在内层只量输入区自身高度。
    Box(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .then(composerColumn)
            .bottomInsetPadding {
                effectiveBottomInsetPx(insets.bottomTabInset, insets.imeSuppressed, insets.navBarInsets, insets.imeInsets)
            },
    ) {
        content(
            Modifier
                .fillMaxWidth()
                .layout { measurable, constraints ->
                    val belowHeader = (constraints.maxHeight - insets.bounds.topBarHeight).coerceAtLeast(0)
                    // Landscape IMEs can leave less than one button below the header.
                    val maxHeight = if (insets.compactComposer.value) constraints.maxHeight else belowHeader
                    val child = measurable.measure(constraints.copy(minHeight = 0, maxHeight = maxHeight))
                    layout(child.width, child.height) { child.placeRelative(0, 0) }
                }
                .onGloballyPositioned { coords ->
                    insets.bounds.composerTopInRoot = coords.boundsInRoot().top.roundToInt().toFloat()
                }
                .onSizeChanged { insets.bounds.composerInset.contentHeightPx = it.height },
        )
    }
}

@Composable
internal fun ChatNavigationOverlays(
    vm: ChatViewModel,
    viewport: ChatViewport,
    viewportPadding: PaddingValues,
    controls: ChatInteractions,
    insets: ChatScreenInsets,
    scope: CoroutineScope,
    messageIndexEntries: List<MessageIndexEntry>,
    backToBottomVisible: Boolean,
) {
    val conversationId = vm.currentConversationId
    val messageCount = viewport.messageCount
    val listState = viewport.listState

    val bookmarkSafeMarginPx = with(insets.density) { 8.dp.roundToPx() }
    MessagePaperBookmarkOverlay(
        request = controls.targets.activeBookmark,
        onDismiss = { controls.dismissBookmark() },
        topSafeY = { insets.bounds.topBarHeight + bookmarkSafeMarginPx },
        bottomSafeY = {
            val hostHeight = insets.bounds.hostHeightPxHolder[0].takeIf { it > 0 } ?: insets.screenHeightPx
            val bottomInset = with(insets.density) {
                effectiveBottomInsetPx(insets.bottomTabInset, insets.imeSuppressed, insets.navBarInsets, insets.imeInsets)
            }
            (hostHeight - insets.bounds.composerInset.contentHeightPx - bottomInset - bookmarkSafeMarginPx)
                .coerceAtLeast(insets.bounds.topBarHeight + bookmarkSafeMarginPx + 1)
        },
        hostOrigin = { insets.bounds.hostOriginHolder.origin },
        fabBoundsInRoot = {
            when {
                backToBottomVisible && insets.bounds.backToBottomCoords[0]?.isAttached == true ->
                    insets.bounds.fabBoundsHolder.rectInRoot.takeUnless { it.isEmpty }
                !viewport.scroll.detached && !viewport.replacingMessages && conversationId != null && messageCount > 0 &&
                    insets.bounds.readingResumeCoords[0]?.isAttached == true ->
                    insets.bounds.readingResumeBoundsHolder.rectInRoot.takeUnless { it.isEmpty }
                else -> null
            }
        },
        immediateDismiss = controls.panels.immediateBookmarkDismiss,
        modifier = Modifier.fillMaxSize(),
    )

    /*
     * 消息索引（§34）—— 盖在输入栏与纸片书签之上：索引开着的时候输入栏、
     * 回到底部、面板统统按不动，用户就是在找路。点遮罩即收。
     */
    MessageIndexOverlay(
        state = controls.messageIndex,
        entries = messageIndexEntries,
        listState = listState,
        onJump = { entry ->
            controls.messageIndex.collapse()
            scope.launch {
                listState.scrollToItem(entry.index, 0)
                if (!listState.isAtBottom()) viewport.scroll.detached = true
            }
        },
        branchTree = vm.branchTree,
        onRequestBranchTree = vm::refreshBranchTree,
        canSwitchBranch = !vm.isStreaming && !vm.switching && !vm.adventure.readOnly,
        onSwitchBranch = { targetId ->
            viewport.scroll.detached = true
            vm.switchToBranch(targetId)
        },
        onRenameBranch = vm::renameBranch,
        modifier = Modifier.fillMaxSize(),
    )

    StickyNoteBoardOverlay(
        visible = controls.sidebar.visible,
        notes = vm.stickyNotes,
        filter = controls.sidebar.filter,
        crossedNotes = controls.sidebar.crossed,
        onRestoreDeleted = vm::restoreStickyNote,
        onDismiss = controls.sidebar::dismiss,
        onSwipeDismiss = { controls.sidebar.swipeAway(android.os.SystemClock.elapsedRealtime()) },
        onInteract = controls.sidebar::interact,
        onToggleDone = vm::toggleStickyNoteDone,
        onOpenManage = { focusNoteId -> controls.openStickyNotesManage(focusNoteId = focusNoteId, openNew = false) },
        onAddNote = { controls.openStickyNotesManage(focusNoteId = null, openNew = true) },
        modifier = Modifier.fillMaxSize().padding(viewportPadding),
        handleBack = false,
    )
}
