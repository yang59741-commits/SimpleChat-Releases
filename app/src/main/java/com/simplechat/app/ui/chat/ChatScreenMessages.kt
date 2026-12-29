package com.simplechat.app.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutBoundsHolder
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.simplechat.app.AppContainer
import com.simplechat.app.R
import com.simplechat.app.media.CloudSpeechOutputController
import com.simplechat.app.media.SpeechNoteStore
import com.simplechat.app.media.isSpeechEligible
import com.simplechat.app.ui.common.ReadAloudEnabled
import com.simplechat.app.ui.common.dismissKeyboardOnTouch
import com.simplechat.app.ui.effectiveBottomInsetPx
import kotlinx.coroutines.delay

internal class ChatSpeech(
    val speaker: CloudSpeechOutputController,
    val actions: ChatSpeechActions,
    val noteIds: Set<String>,
    val canSpeakMessage: (UiMessage) -> Boolean,
)

@Composable
internal fun rememberChatSpeech(
    vm: ChatViewModel,
    speaker: CloudSpeechOutputController,
    speechNotes: SpeechNoteStore,
    speechActions: ChatSpeechActions,
    speechNoteIds: Set<String>,
    messageCount: Int,
    lastMessageId: String?,
): ChatSpeech {
    val lifecycleOwner = LocalLifecycleOwner.current
    val speechClockNowState = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            speechNotes.prune()
            speechClockNowState.longValue = System.currentTimeMillis()
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                speechNotes.prune()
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

    return ChatSpeech(speaker, speechActions, speechNoteIds, canSpeakMessage)
}

@Composable
internal fun ChatScreenMessages(
    vm: ChatViewModel,
    appContainer: AppContainer,
    draft: ChatScreenDraft,
    viewport: ChatViewport,
    viewportPadding: PaddingValues,
    insets: ChatScreenInsets,
    controls: ChatInteractions,
    previews: ChatPreviewTargets,
    studio: ChatStudio,
    speech: ChatSpeech,
    send: ChatSendActions,
    assistantName: String,
    focusReading: Boolean,
    onRememberText: ((String) -> Unit)?,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val composer = draft.composer
    val composerKey = draft.composerKey
    val scroll = viewport.scroll
    val listState = viewport.listState
    val messageCount = viewport.messageCount
    val zineStore = appContainer.zineStore
    val compactedMessageCount by remember(vm) {
        derivedStateOf { vm.contextStats.compactedMessageCount }
    }

    // 加载时旧消息仍在 VM 里，不能拿它们测量新列表或响应点击。
    if (!viewport.loadingConversation) Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (viewport.dissolving.value)
                    Modifier.graphicsLayer { alpha = viewport.alpha() } else Modifier
            )
            // 点消息区空白处收键盘；不消费事件，气泡照常可点
            .dismissKeyboardOnTouch()
            .dismissSidebarOnBlankTap(controls.sidebar),
    ) {
        if (messageCount == 0) {
            // 空态也要避开顶栏和输入栏，否则"一起创作吧"会压在输入框上
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(viewportPadding),
            ) {
                EmptyState(
                    assistantName = assistantName,
                    showSuggestions = !vm.adventure.readOnly && composer.loaded &&
                        composer.input.value.isBlank() && composer.pending.value.isEmpty(),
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
                readOnly = vm.adventure.readOnly,
                adventure = vm.adventure.isAdventure,
                assistantOpening = vm.adventure.isAdventure || vm.adventure.home,
                focusReading = focusReading,
                onRememberText = onRememberText?.takeUnless { vm.adventure.fictional }?.let { open ->
                    { text ->
                        controls.dismissInput()
                        open(text)
                    }
                },
                onClipText = { message, text, note, color ->
                    zineStore.clipChatExcerpt(
                        composerKey, vm.currentConversationTitle.orEmpty(), message, text, note, color,
                    )
                    previews.imageToolNotice = resources.getString(R.string.journal_clipped)
                },
                messages = vm.messages,
                onStreamBatch = viewport.anchorStreamBatch,
                diagramViewport = diagramViewport,
                freshIds = viewport.freshIds,
                canContinue = vm::canContinue,
                listState = listState,
                compactionThroughId = vm.compaction?.throughMessageId,
                compactedMessageCount = compactedMessageCount,
                onOpenCompaction = {
                    controls.dismissInput()
                    controls.dismissBookmark()
                    controls.sidebar.dismiss()
                    controls.panels.pendingPanel = null
                    controls.panels.panel = InputPanelState.STATS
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
                 * 而且停下来是**持续的**：`scroll.detached` 只在用户重新滚回底部时
                 * 才被清掉（见跟底循环里那条恢复条件），所以展开后可以
                 * 慢慢往下读，不会被反复拽走。
                 *
                 * 反过来说，这也是"点开来看"与"等新内容"两种意图的分界：
                 * 点折叠 = 我在读已经有的东西；跟底只在流式那种
                 * "我在等新字"的场合才对。
                 */
                onFoldToggle = { scroll.detached = true },
                modifier = Modifier
                    .fillMaxSize()
                    // IME 与输入区增高在同一次测量帧内同步锚底（零滞后、零重复异步 scrollToBottom 竞态）。
                    .layout { measurable, constraints ->
                        val totalBottomPx = insets.bounds.composerInset.contentHeightPx + effectiveBottomInsetPx(
                            insets.bottomTabInset,
                            insets.imeSuppressed,
                            insets.navBarInsets,
                            insets.imeInsets,
                        )
                        val prev = lastAnchoredBottomPx[0]
                        if (totalBottomPx != prev) {
                            lastAnchoredBottomPx[0] = totalBottomPx
                            if (prev >= 0 && totalBottomPx > prev) {
                                Snapshot.withoutReadObservation {
                                    if (viewport.followingTail() && vm.messages.isNotEmpty()) {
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
                contentPadding = insets.padding(
                    PaddingValues(
                        start = MessageSidePadding, end = MessageSidePadding,
                        top = (insets.topBarPadding - 10.dp).coerceAtLeast(12.dp),
                        bottom = 12.dp,
                    ),
                ),
                onCopy = { message ->
                    copyToClipboard(context, message.copyableText())
                },
                onSendSticker = if (composer.loaded && !vm.isStreaming) send.pickSticker else null,
                onUseForImage = { message ->
                    studio.openImageGeneration(message.content, message.attachments.filter { it.isImage }, fromMessage = true)
                },
                onEditImage = { _, attachment -> studio.openImageGeneration("", listOf(attachment), fromMessage = true) },
                onStopImage = { vm.stopImageGeneration(it.id) },
                onRetryImage = vm::retryImageGeneration,
                onCircleEditImage = { rec, img -> previews.chatMarkupTarget = rec to img },
                onClipImageToZine = { img, hint -> previews.chatZineTarget = img to hint },
                onMintImageSticker = { img, hint -> previews.chatStickerTarget = img to hint },
                onSaveImageToVault = { img, hint -> previews.chatVaultTarget = img to hint },
                onConfirmImageProposal = vm::confirmPendingImageProposal,
                onDismissImageProposal = vm::dismissPendingImageProposal,
                onSelectImageDirection = vm::selectImageDirection,
                onOpenReference = { source ->
                    scroll.detached = true
                    controls.targets.referenceTarget = source
                },
                onOpenMutation = { mutation ->
                    scroll.detached = true
                    controls.targets.mutationTarget = mutation
                },
                liveMemoryUndoOperations = vm.liveMemoryUndoOperations,
                liveMemoryIds = vm.liveMemoryIds,
                undoneOperationIds = vm.memoryMutationUndoneIds,
                highlightId = scroll.highlightId,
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
                    scroll.detached = false
                    vm.regenerate(message)
                },
                onRewriteWithModel = if (vm.modelGroups.isNotEmpty()) {
                    { message -> controls.targets.rewriteModelTarget = message }
                } else null,
                onContinue = { message ->
                    /*
                     * 续写**跟底**：新内容接在这条末尾，用户按它就是想看接下来写什么。
                     * 与「重新生成」同一个判断（那条把内容清空，锚不住）。
                     */
                    scroll.detached = false
                    vm.continueMessage(message)
                },
                // 回复正文使用英语阅读项目相同的云端音色。
                canSpeak = speech.canSpeakMessage,
                speakingId = speech.speaker.speakingId.takeIf { ReadAloudEnabled && !speech.speaker.paused },
                speechNoteIds = speech.noteIds,
                onResumeSpeech = speech.actions::resume,
                onForgetSpeech = speech.actions::forget,
                autoCollapseThinking = vm.autoCollapseThinking,
                immersiveRoleplaySince = vm.immersiveRoleplaySince,
                onSpeak = speech.actions::toggle,
                onRespeak = speech.actions::regenerate,
                onOpenBookmark = { request ->
                    controls.dismissInput()
                    controls.panels.close()
                    controls.sidebar.dismiss()
                    if (controls.messageIndex.isOpen) controls.messageIndex.collapse()
                    controls.panels.immediateBookmarkDismiss = false
                    controls.targets.activeBookmark = request
                },
                onDelete = { message -> controls.targets.deleteTarget = message },
                onFork = { message -> vm.forkFrom(message) },
                onVariantChange = { message, index ->
                    // 切版本也重建路径（旧分支下游让位）—— 锚住操作栏那一行，
                    // 换完视口不动，连点 `‹ ›` 才点得准。详见 anchorOnPathChange。
                    scroll.anchorOnPathChange(vm, listState, message)
                    vm.switchVariant(message, index)
                },
                onOpenImage = { message, attachment ->
                    if (attachment.isImage) {
                        val images = message.attachments.filter { it.isImage }
                        val index = images.indexOf(attachment)
                        previews.viewingImage = if (index < 0) ChatImagePreview(images + attachment, images.size)
                            else ChatImagePreview(images, index)
                    } else previews.viewingFile = attachment to false
                },
                onOpenImageAt = { message, position ->
                    previews.viewingImage = ChatImagePreview(message.attachments.filter { it.isImage }, position)
                },
                onRetry = { message ->
                    // 同「重新生成」：换成一条空的流式回复 → 不锚，跟到底部看它写
                    scroll.detached = false
                    vm.retryMessage(message)
                },
            )
        }
    }
}
