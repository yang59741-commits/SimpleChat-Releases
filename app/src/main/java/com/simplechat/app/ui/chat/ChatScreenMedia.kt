package com.simplechat.app.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.simplechat.app.AppContainer
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.Res
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.media.CloudSpeechOutputController
import com.simplechat.app.media.ImageComposerDraft
import com.simplechat.app.media.MediaPanel
import com.simplechat.app.media.VoiceChatScreen
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons

internal class ChatCallState {
    var startNewCallOnEntry by mutableStateOf(false)
    var voiceCallConfirmOpen by mutableStateOf(false)
}

internal class ChatVoiceCall(
    val state: ChatCallState,
    private val appContainer: AppContainer,
    private val controls: ChatInteractions,
    private val speaker: CloudSpeechOutputController,
    val onVoiceChatOpenChange: (Boolean) -> Unit,
) {
    fun isVoiceCallLive(): Boolean =
        appContainer.isVoiceCallSessionInitialized && appContainer.voiceCallSession.isLiveCall

    fun openVoiceChat() {
        speaker.stop()
        state.startNewCallOnEntry = !isVoiceCallLive()
        onVoiceChatOpenChange(true)
    }

    fun closeVoiceChat() {
        onVoiceChatOpenChange(false)
        state.startNewCallOnEntry = false
    }

    fun requestVoiceChat() {
        controls.dismissInput()
        controls.dismissBookmark()
        controls.sidebar.dismiss()
        controls.panels.close()
        if (isVoiceCallLive()) {
            onVoiceChatOpenChange(true)
        } else {
            state.voiceCallConfirmOpen = true
        }
    }
}

@Composable
internal fun VoiceCallRequestEffect(
    voiceCall: ChatVoiceCall,
    openVoiceCallRequested: Boolean,
    onVoiceCallRequestHandled: () -> Unit,
) {
    LaunchedEffect(openVoiceCallRequested) {
        if (openVoiceCallRequested) {
            voiceCall.state.voiceCallConfirmOpen = false
            if (voiceCall.isVoiceCallLive()) {
                voiceCall.state.startNewCallOnEntry = false
                voiceCall.onVoiceChatOpenChange(true)
            }
            onVoiceCallRequestHandled()
        }
    }
}

@Composable
internal fun ChatVoiceConfirmation(voiceCall: ChatVoiceCall) {
    if (voiceCall.state.voiceCallConfirmOpen) {
        AppConfirmDialog(
            title = stringResource(R.string.voice_call_confirm_title),
            message = stringResource(R.string.voice_call_confirm_body),
            confirmText = stringResource(R.string.voice_call_confirm_action),
            icon = AppIcons.Phone,
            onDismiss = { voiceCall.state.voiceCallConfirmOpen = false },
            onConfirm = {
                voiceCall.state.voiceCallConfirmOpen = false
                voiceCall.openVoiceChat()
            },
        )
    }
}

internal class ChatImageDrafts {
    val imageDrafts = mutableStateMapOf<String, ImageComposerDraft>()
    val deletedHistoryImagePaths = mutableSetOf<String>()

    // 读图可能跨过一次切换。两个尚未落库的画室也都使用空字符串作为键。
    fun isCurrent(key: String, draft: ImageComposerDraft, conversationId: String?): Boolean =
        key == conversationId.orEmpty() && imageDrafts[key] === draft
}

internal class ChatStudio(
    val drafts: ChatImageDrafts,
    private val vm: ChatViewModel,
    private val controls: ChatInteractions,
    val onMediaPanelOpenChange: (Boolean) -> Unit,
) {
    fun openImageGeneration(prompt: String, references: List<Attachment>, fromMessage: Boolean = false) {
        controls.dismissInput()
        controls.dismissBookmark(immediate = true)
        controls.sidebar.dismiss()
        controls.panels.close()
        val id = vm.currentConversationId.orEmpty()
        val previous = drafts.imageDrafts[id]
        if (previous == null || fromMessage) {
            val kept = previous?.takeIf { it.keep.value }?.references?.value.orEmpty()
            drafts.imageDrafts[id] = ImageComposerDraft(
                prompt = prompt,
                references = (references + kept).filterNot { it.path in drafts.deletedHistoryImagePaths }.distinct(),
                keepReferences = previous?.keep?.value == true,
            )
        }
        onMediaPanelOpenChange(true)
    }
}

@Composable
internal fun ChatMediaOverlay(
    vm: ChatViewModel,
    draft: ChatScreenDraft,
    conversations: List<ConversationEntity>,
    controls: ChatInteractions,
    scroll: ChatScrollState,
    studio: ChatStudio,
    voiceCall: ChatVoiceCall,
    mediaPanelOpen: Boolean,
    voiceChatOpen: Boolean,
    locateStudioWatermark: Boolean,
    onStudioWatermarkLocated: () -> Unit,
    onNewConversation: () -> Unit,
) {
    val composerKey = draft.composerKey
    val imageDrafts = studio.drafts.imageDrafts
    val deletedHistoryImagePaths = studio.drafts.deletedHistoryImagePaths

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
                    if (!studio.drafts.isCurrent(composerKey, imageDraft, vm.currentConversationId)) {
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
                    if (!studio.drafts.isCurrent(composerKey, imageDraft, vm.currentConversationId)) {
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
                    for (entry in imageDrafts.values) {
                        entry.references.value = entry.references.value.filterNot { it.path in paths }
                        if (entry.anchorImage.value?.path in paths) entry.anchorImage.value = null
                    }
                },
                onNewConversation = {
                    controls.dismissInput()
                    imageDrafts[""] = ImageComposerDraft()
                    onNewConversation()
                    scroll.detached = false
                },
                onOpenConversation = { id ->
                    controls.dismissInput()
                    imageDrafts.getOrPut(id) { ImageComposerDraft() }
                    vm.openStudioConversation(id)
                    scroll.detached = false
                },
                onImageGenerated = { image ->
                    if (vm.hasPendingConversationNavigation ||
                        !studio.drafts.isCurrent(composerKey, imageDraft, vm.currentConversationId)
                    ) {
                        throw AppTextException(R.string.image_chat_source_changed)
                    }
                    val isImageChat = resolveStudioConversationIsImageChat(
                        trackedImageChat = vm.currentConversationIsImageChat,
                        currentConversationId = vm.currentConversationId,
                        conversations = conversations,
                    )
                    when (studioAttachImageAction(isImageChat)) {
                        StudioAttachImageAction.ATTACH_TO_NEW_CHAT -> {
                            controls.dismissInput()
                            vm.insertSharedContentIntoNewChat("", listOf(image))
                            scroll.detached = false
                        }
                        StudioAttachImageAction.ATTACH_TO_CURRENT_CHAT -> {
                            vm.insertSharedContent(draft.composer, "", listOf(image))
                        }
                    }
                    studio.onMediaPanelOpenChange(false)
                },
                onClose = {
                    val isImageChat = resolveStudioConversationIsImageChat(
                        trackedImageChat = vm.currentConversationIsImageChat,
                        currentConversationId = vm.currentConversationId,
                        conversations = conversations,
                    )
                    if (studioCloseAction(isImageChat) == StudioCloseAction.START_NEW_CHAT) {
                        controls.dismissInput()
                        scroll.detached = false
                    }
                    studio.onMediaPanelOpenChange(false)
                },
            )
        }
    } else if (voiceChatOpen) {
        VoiceChatScreen(
            vm = vm,
            startNewCallOnEntry = voiceCall.state.startNewCallOnEntry,
            onEntryDialHandled = { voiceCall.state.startNewCallOnEntry = false },
            onClose = voiceCall::closeVoiceChat,
            onMinimize = voiceCall::closeVoiceChat,
            // 与顶栏「新建对话」同一个动作；这页盖住了顶栏，所以页内也给一个入口
            onNewConversation = {
                controls.dismissInput()
                onNewConversation()
                controls.panels.close()
                scroll.detached = false
            },
        )
    }
}

internal enum class StudioCloseAction {
    /** 保留当前普通文字对话或已是空白的新对话，直接关闭生图画室。 */
    KEEP_CURRENT_CHAT,

    /** 退出画室生图会话时切到全新空白聊天，避免把绘画会话当普通聊天打开。 */
    START_NEW_CHAT,
}

internal enum class StudioAttachImageAction {
    /** 当前为普通聊天或空白新对话：把成品图附进当前输入框草稿并关闭画室。 */
    ATTACH_TO_CURRENT_CHAT,

    /** 当前为画室生图会话：新建空白聊天并把成品图预填到新对话输入框，再关闭画室。 */
    ATTACH_TO_NEW_CHAT,
}

internal fun resolveStudioConversationIsImageChat(
    trackedImageChat: Boolean,
    currentConversationId: String?,
    conversations: List<ConversationEntity>,
): Boolean {
    if (currentConversationId.isNullOrEmpty()) return false
    return trackedImageChat || conversations.any { it.id == currentConversationId && it.imageChat == true }
}

internal fun studioCloseAction(isImageChat: Boolean): StudioCloseAction =
    if (isImageChat) StudioCloseAction.START_NEW_CHAT else StudioCloseAction.KEEP_CURRENT_CHAT

internal fun studioAttachImageAction(isImageChat: Boolean): StudioAttachImageAction =
    if (isImageChat) StudioAttachImageAction.ATTACH_TO_NEW_CHAT else StudioAttachImageAction.ATTACH_TO_CURRENT_CHAT

internal fun shouldResetImageChatOnStudioExit(
    leavingImageStudio: Boolean,
    isImageChat: Boolean,
    hasPendingNavigation: Boolean,
    willOpenExplicitConversation: Boolean = false,
    startingStudioConversation: Boolean = false,
): Boolean = leavingImageStudio && (isImageChat || startingStudioConversation) &&
    !hasPendingNavigation && !willOpenExplicitConversation
