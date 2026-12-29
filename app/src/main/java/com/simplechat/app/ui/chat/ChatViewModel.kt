package com.simplechat.app.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.data.SettingsStore
import com.simplechat.app.media.ImageGeneration
import com.simplechat.app.media.ImageGenerationController
import com.simplechat.app.media.MediaApi
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.memory.VoiceMemoryExtractor
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.MemoryMutation
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.notes.PendingNoteProposal
import com.simplechat.app.notes.StickyNoteStore

/** 聊天界面的公开入口。每个 ViewModel 只创建一个会话环境，所有聊天任务沿用它的 viewModelScope。 */
class ChatViewModel(
    chatApi: ChatApi,
    settingsStore: SettingsStore,
    repository: ChatRepository,
    openCodeSessionId: String,
    mediaConfigStore: MediaConfigStore,
    memoryEngine: com.simplechat.app.memory.MemoryEngine,
    imageGenerationController: ImageGenerationController,
    medicationStore: MedicationStore,
    mediaApi: MediaApi = MediaApi(),
    backgroundTasks: com.simplechat.app.system.BackgroundTaskCoordinator? = null,
    branchLabelStore: com.simplechat.app.data.BranchLabelStore? = null,
    mcpStore: com.simplechat.app.mcp.McpStore? = null,
    mcpClient: com.simplechat.app.mcp.McpClient? = null,
    tokenLedgerStore: com.simplechat.app.balance.TokenLedgerStore? = null,
    visualVaultStore: com.simplechat.app.media.VisualVaultStore? = null,
    weatherNoteProvider: (suspend () -> String?)? = null,
    memoryStore: MemoryStore = memoryEngine.memoryStore,
    speechCondenser: com.simplechat.app.media.SilentSpeechCondenser? = null,
    stickyNoteStore: StickyNoteStore? = null,
    stickerLoader: (suspend (String, Boolean) -> Attachment)? = null,
    characterLoader: (suspend () -> Attachment?)? = null,
    adventureStore: com.simplechat.app.adventure.AdventureStore? = null,
) : ViewModel() {
    private val session = ChatSession(
        scope = viewModelScope,
        chatApi = chatApi,
        settingsStore = settingsStore,
        repository = repository,
        openCodeSessionId = openCodeSessionId,
        mediaConfigStore = mediaConfigStore,
        memoryEngine = memoryEngine,
        imageGenerationController = imageGenerationController,
        medicationStore = medicationStore,
        mediaApi = mediaApi,
        backgroundTasks = backgroundTasks,
        branchLabelStore = branchLabelStore,
        mcpStore = mcpStore,
        mcpClient = mcpClient,
        tokenLedgerStore = tokenLedgerStore,
        visualVaultStore = visualVaultStore,
        weatherNoteProvider = weatherNoteProvider,
        memoryStore = memoryStore,
        speechCondenser = speechCondenser,
        stickyNoteStore = stickyNoteStore,
        stickerLoader = stickerLoader,
        characterLoader = characterLoader,
        adventureStore = adventureStore,
    )

    val messages get() = session.messages
    internal val adventure get() = session.adventure
    val isStreaming get() = session.isStreaming
    val banner get() = session.banner
    val bannerIsTransient get() = session.bannerIsTransient
    internal val failedReply get() = session.failedReply
    val mcpToolsEnabled get() = session.mcpToolsEnabled
    val mcpAvailableToolCount get() = session.mcpAvailableToolCount
    internal var transientBannerDurationMs: Long
        get() = session.bannerController.autoDismissMs
        set(value) { session.bannerController.autoDismissMs = value }
    fun showTransientNotice(message: String) = session.bannerController.showTransient(message)
    fun dismissBanner() { session.banner = null }
    fun toggleMcpTools() = session.toggleMcpTools()
    fun setChatVisible(visible: Boolean) = session.setChatVisible(visible)
    fun conversationActivity(id: String) = session.conversationActivity(id)

    val currentConversationId get() = session.conversations.currentConversationId
    val currentConversationIsImageChat get() = session.conversations.currentConversationIsImageChat
    internal val hasPendingConversationNavigation get() = session.conversations.hasPendingNavigation
    val currentConversationTitle get() = session.conversations.currentConversationTitle
    val pathRevision get() = session.conversations.pathRevision
    val switching get() = session.conversations.switching
    internal val messageJump get() = session.conversations.messageJump
    internal val studioJump get() = session.conversations.studioJump
    internal val newPages get() = session.conversations.newPages
    internal class MessageJump(val conversationId: String, val messageId: String)
    internal var isDarkTheme: Boolean
        get() = session.conversations.isDarkTheme
        set(value) { session.conversations.isDarkTheme = value }
    internal fun requestStudioJump(conversationId: String, messageId: String) =
        session.conversations.requestStudioJump(conversationId, messageId)
    internal fun finishStudioJump(target: MessageJump) = session.conversations.finishStudioJump(target)
    internal fun finishMessageJump(target: MessageJump) = session.conversations.finishMessageJump(target)
    fun renameCurrentConversation(title: String) = session.conversations.renameCurrentConversation(title)
    fun openConversation(id: String, messageId: String? = null, onOpened: (() -> Unit)? = null) =
        session.conversations.openConversation(id, messageId, onOpened)
    internal fun openStudioConversation(id: String) = session.conversations.openConversation(id, fromStudio = true)
    internal fun cancelPendingStudioOpen() = session.conversations.cancelPendingStudioOpen()
    fun newConversation() = session.conversations.newConversation()
    fun conversationTitle() = session.conversations.conversationTitle()
    suspend fun exportCurrentConversation() = session.conversations.exportCurrentConversation()
    suspend fun exportCurrentConversationMarkdown() = session.conversations.exportCurrentConversationMarkdown()
    suspend fun exportCurrentConversationText() = session.conversations.exportCurrentConversationText()
    internal fun composerFor(key: String) = session.conversations.composerFor(key)
    internal fun insertSharedContentIntoNewChat(text: String, attachments: List<Attachment>) =
        session.conversations.insertSharedContentIntoNewChat(text, attachments)
    internal fun insertSharedContent(target: ChatComposer, text: String, attachments: List<Attachment>) =
        session.conversations.insertSharedContent(target, text, attachments)
    internal fun flushComposer(composer: ChatComposer, removed: List<Attachment> = emptyList()) =
        session.conversations.flushComposer(composer, removed)

    val branchTree get() = session.branches.branchTree
    fun refreshBranchTree() = session.branches.refreshBranchTree()
    fun switchToBranch(messageId: String) = session.branches.switchToBranch(messageId)
    fun renameBranch(messageId: String, label: String?) = session.branches.renameBranch(messageId, label)
    fun deleteMessage(target: UiMessage) = session.branches.deleteMessage(target)
    fun forkFrom(target: UiMessage) = session.branches.forkFrom(target)
    fun switchVariant(target: UiMessage, variantIndex: Int) = session.branches.switchVariant(target, variantIndex)

    val settings get() = session.configuration.settings
    internal val userDescription get() = session.configuration.stored.userDescription
    val presets get() = session.configuration.presets
    val models get() = session.configuration.models
    val modelGroups get() = session.configuration.modelGroups
    val activeProfileId get() = session.configuration.activeProfileId
    internal val conversationModelLock get() = session.configuration.conversationModelLock
    val conversationModelLocked get() = session.configuration.conversationModelLocked
    val ttsVoiceName get() = session.configuration.ttsVoiceName
    val apiStyle get() = session.configuration.apiStyle
    val supportsWebSearch get() = session.configuration.supportsWebSearch
    val webSearch get() = session.configuration.webSearch
    val autoCollapseThinking get() = session.configuration.autoCollapseThinking
    val refreshingModels get() = session.configuration.refreshingModels
    val modelHint get() = session.configuration.modelHint
    val immersiveRoleplay get() = session.configuration.immersiveRoleplay
    internal val immersiveRoleplaySince get() = session.configuration.stored.immersiveRoleplaySince
    internal val immersiveTargetKey get() = session.conversations.immersiveTargetKey
    internal fun enableImmersiveRoleplay(targetKey: Any) = session.conversations.enableImmersiveRoleplay(targetKey)
    internal val assistantStickersEnabled get() = session.configuration.assistantStickersEnabled
    fun refreshAfterExternalSettingsMutation() = session.configuration.refreshAfterExternalSettingsMutation()
    val canSelectModel get() = session.configuration.canSelectModel
    fun selectModel(profileId: String, model: ModelInfo) = session.configuration.selectModel(profileId, model)
    fun toggleConversationModelLock(profileId: String = activeProfileId, model: ModelInfo = settings.model) =
        session.configuration.toggleConversationModelLock(profileId, model.id)
    fun setCurrentModelWindowOverride(window: Int?) = session.configuration.setCurrentModelWindowOverride(window)
    fun setCurrentModelMaxOutputOverride(maxOutput: Int?) =
        session.configuration.setCurrentModelMaxOutputOverride(maxOutput)
    internal fun originalFilePolicy() = session.configuration.originalFilePolicy()
    internal fun originalFileError(attachments: List<Attachment>) = session.configuration.originalFileError(attachments)
    internal fun speechSettingsFor(message: UiMessage) = session.configuration.speechSettingsFor(message)
    fun updateSettings(next: ConversationSettings) = session.configuration.updateSettings(next)
    fun refreshModels() = session.configuration.refreshModels()

    internal val isSubmittingChatInput get() = session.generation.isSubmittingChatInput
    internal fun retryFailure(failure: FailedReply) = session.generation.retryFailure(failure)
    fun send(
        prompt: String,
        attachments: List<Attachment> = emptyList(),
        onStored: () -> Unit = {},
    ) = session.generation.send(prompt, attachments, onStored)
    internal fun sendAdventure(prompt: String, onStored: () -> Unit, onFailure: () -> Unit) =
        session.generation.sendAdventure(prompt, onStored, onFailure)
    internal fun sendFromShare(
        prompt: String,
        attachments: List<Attachment>,
        startNewChat: Boolean,
        onStored: () -> Unit,
        onFailure: (String) -> Unit,
    ) = session.generation.sendFromShare(prompt, attachments, startNewChat, onStored, onFailure)
    fun retryMessage(target: UiMessage) = session.generation.retryMessage(target)
    fun regenerate(target: UiMessage) = session.generation.regenerate(target)
    fun regenerateWithModel(target: UiMessage, profileId: String, model: ModelInfo) =
        session.generation.regenerateWithModel(target, profileId, model)
    fun canContinue(message: UiMessage) = session.generation.canContinue(message)
    fun continueMessage(target: UiMessage) = session.generation.continueMessage(target)
    fun editMessage(
        target: UiMessage,
        newText: String,
        resend: Boolean,
        attachments: List<Attachment>? = null,
        onStored: () -> Unit = {},
    ) = session.generation.editMessage(target, newText, resend, attachments, onStored)
    fun stop() = session.generation.stop()
    fun stopConversation(id: String) = session.generation.stopConversation(id)

    internal val lastSentContext get() = session.context.lastSentContext
    val globalCompactionMode get() = session.context.globalCompactionMode
    val conversationContextCapOverride get() = session.context.conversationContextCapOverride
    val effectiveContextCapTokens get() = session.context.effectiveContextCapTokens
    val conversationCompactionModeOverride get() = session.context.conversationCompactionModeOverride
    val effectiveCompactionMode get() = session.context.effectiveCompactionMode
    fun setConversationContextCap(cap: Int?) = session.context.setConversationContextCap(cap)
    fun setConversationCompactionMode(mode: CompactionPromptMode?) = session.context.setConversationCompactionMode(mode)

    val contextStats get() = session.metrics.contextStats
    fun updatePendingComposerMetrics(
        text: String,
        attachments: List<Attachment>,
        editingMessage: UiMessage? = null,
    ) = session.metrics.updatePendingComposerMetrics(text, attachments, editingMessage)

    val compaction get() = session.compaction.active
    val compacting get() = session.compaction.compacting
    val compactPreview get() = session.compaction.compactPreview
    fun compactContext(auto: Boolean = false) = session.compaction.compactContext(auto)
    fun clearCompaction() = session.compaction.clearCompaction()
    fun updateCompactionSummary(text: String) = session.compaction.updateCompactionSummary(text)
    fun cancelCompaction() = session.compaction.cancelCompaction()

    internal val liveMemoryUndoOperations get() = session.memory.liveMemoryUndoOperations
    internal val liveMemoryIds get() = session.memory.liveMemoryIds
    internal val currentMemoryEnabled get() = session.memory.currentMemoryEnabled
    internal val currentMemoryWriteMode get() = session.memory.currentMemoryWriteMode
    internal val memoryMutationUndoneIds get() = session.memory.memoryMutationUndoneIds
    internal val currentConversationMemoryPaused get() = session.memory.currentConversationMemoryPaused
    internal val pendingMemorySuggestions get() = session.memory.pendingMemorySuggestions
    internal val voiceMemorySuggestions get() = session.memory.voiceMemorySuggestions
    internal val memoryInsertions get() = session.memory.memoryInsertions
    internal fun toggleCurrentConversationMemoryPaused() = session.memory.toggleCurrentConversationMemoryPaused()
    fun undoMemoryMutation(mutation: MemoryMutation) = session.memory.undoMemoryMutation(mutation)
    internal fun dismissPendingMemorySuggestion(candidate: VoiceMemoryExtractor.Candidate) =
        session.memory.dismissPendingMemorySuggestion(candidate)
    internal fun dismissAllPendingMemorySuggestions(reviewed: List<VoiceMemoryExtractor.Candidate> = pendingMemorySuggestions) =
        session.memory.dismissAllPendingMemorySuggestions(reviewed)
    internal fun savePendingMemorySuggestions(selected: List<VoiceMemoryExtractor.Candidate>) =
        session.memory.savePendingMemorySuggestions(selected)
    internal fun dismissVoiceMemorySuggestions(reviewed: List<VoiceMemoryExtractor.Candidate> = voiceMemorySuggestions) =
        session.memory.dismissVoiceMemorySuggestions(reviewed)
    internal fun saveVoiceMemorySuggestions(
        selected: List<VoiceMemoryExtractor.Candidate>,
        reviewed: List<VoiceMemoryExtractor.Candidate>,
    ) = session.memory.saveVoiceMemorySuggestions(selected, reviewed)

    val stickyNotes get() = session.notes.stickyNotes
    val pendingNoteProposals get() = session.notes.pendingNoteProposals
    val noteDeleteUndoBatch get() = session.notes.noteDeleteUndoBatch
    internal val noteBoardQuietPeriod get() = session.notes.noteBoardQuietPeriod
    val noteBoardRevealEvent get() = session.notes.noteBoardRevealEvent
    fun consumeNoteBoardReveal(eventId: Long) = session.notes.consumeNoteBoardReveal(eventId)
    suspend fun createStickyNote(content: String, colorIndex: Int, dueAt: Long?, locked: Boolean) =
        session.notes.createStickyNote(content, colorIndex, dueAt, locked)
    suspend fun updateStickyNote(id: String, content: String, colorIndex: Int, dueAt: Long?, locked: Boolean) =
        session.notes.updateStickyNote(id, content, colorIndex, dueAt, locked)
    fun toggleStickyNoteDone(id: String) = session.notes.toggleStickyNoteDone(id)
    fun toggleStickyNoteLocked(id: String) = session.notes.toggleStickyNoteLocked(id)
    fun softDeleteStickyNote(id: String) = session.notes.softDeleteStickyNote(id)
    fun restoreStickyNote(id: String) = session.notes.restoreStickyNote(id)
    fun purgeStickyNote(id: String) = session.notes.purgeStickyNote(id)
    fun emptyStickyNoteRecycleBin() = session.notes.emptyStickyNoteRecycleBin()
    fun clearDoneStickyNotes() = session.notes.clearDoneStickyNotes()
    fun confirmStickyNoteProposals(proposals: List<PendingNoteProposal>, onReminderScheduled: () -> Unit = {}) =
        session.notes.confirmStickyNoteProposals(proposals, onReminderScheduled)
    fun dismissStickyNoteProposal(proposalId: String) = session.notes.dismissStickyNoteProposal(proposalId)
    fun dismissAllStickyNoteProposals(reviewed: List<PendingNoteProposal> = pendingNoteProposals) =
        session.notes.dismissAllStickyNoteProposals(reviewed)
    fun undoStickyNoteDeleteBatch(batchId: String) = session.notes.undoStickyNoteDeleteBatch(batchId)
    fun dismissStickyNoteDeleteUndo(batchId: String) = session.notes.dismissStickyNoteDeleteUndo(batchId)

    val imageGenerations get() = session.images.imageGenerations
    internal val isSubmittingImage get() = session.images.isSubmittingImage
    internal val startingStudioConversation get() = session.images.firstStudioSubmission?.isActive == true
    val canGenerateImage get() = session.images.canGenerateImage
    internal val pendingSticker get() = session.images.pendingSticker
    internal fun adjustSticker(proposal: com.simplechat.app.media.PendingImageProposal, drawing: com.simplechat.app.media.StickerDrawing) =
        session.images.adjustPendingSticker(proposal, drawing)
    fun confirmPendingImageProposal(replyId: String) = session.images.confirmPendingImageProposal(replyId)
    internal fun confirmSticker(proposal: com.simplechat.app.media.PendingImageProposal) =
        session.images.confirmPendingImageProposal(proposal.replyMessageId, proposal)
    fun dismissPendingImageProposal(replyId: String) = session.images.dismissPendingImageProposal(replyId)
    fun selectImageDirection(replyId: String, option: com.simplechat.app.media.ImageDirectionOption) =
        session.images.selectImageDirection(replyId, option)
    fun submitInlineImageEdit(
        sourceRecord: ImageGeneration?,
        baseImage: Attachment,
        editPrompt: String,
        userPrompt: String = editPrompt,
        extraReferences: List<Attachment> = emptyList(),
        options: com.simplechat.app.media.ImageOptions? = null,
    ) = session.images.submitInlineImageEdit(sourceRecord, baseImage, editPrompt, userPrompt, extraReferences, options)
    /** 画室独立提交。聊天气泡里的圈改与方向选择走各自的入口。 */
    fun generateImage(
        prompt: String,
        references: List<Attachment> = emptyList(),
        options: com.simplechat.app.media.ImageOptions = com.simplechat.app.media.ImageOptions(),
        anchorImage: Attachment? = null,
        sketchNote: String = "",
        vaultLabels: List<String> = emptyList(),
        onConversationCreated: (String) -> Unit = {},
        onSubmitted: () -> Unit = {},
        onSubmissionError: (String) -> Unit = {},
        effectivePrompt: String = prompt,
    ) = session.images.generateImage(
        prompt, references, options, anchorImage, sketchNote, vaultLabels,
        onConversationCreated, onSubmitted, onSubmissionError, effectivePrompt, fromStudio = true,
    )
    fun stopImageGeneration(id: String) = session.images.stopImageGeneration(id)
    fun toggleImageFavorite(id: String) = session.images.toggleImageFavorite(id)
    fun retryImageGeneration(record: ImageGeneration) = session.images.retryImageGeneration(record)
    internal fun retryImageGenerationInPlace(
        record: ImageGeneration,
        onSubmitted: () -> Unit = {},
        onSubmissionError: (String) -> Unit = {},
    ) = session.images.retryImageGenerationInPlace(record, onSubmitted, onSubmissionError)
    internal fun continueFromStudioImage(record: ImageGeneration, onResult: (String?) -> Unit) =
        session.images.continueFromStudioImage(record, onResult)

    val medication get() = session.medication.status
    fun shouldHoldForMedication() = session.medication.shouldHoldForMedication()
    fun bypassMedicationGate() = session.medication.bypassMedicationGate()

    internal suspend fun prepareRealtimeSession(assistantName: String) =
        session.voice.prepareRealtimeSession(assistantName)
    internal suspend fun describeImageForVoiceCall(image: Attachment) = session.voice.describeImageForVoiceCall(image)

    companion object {
        fun factory(
            chatApi: ChatApi,
            settingsStore: SettingsStore,
            repository: ChatRepository,
            openCodeSessionId: String,
            mediaConfigStore: MediaConfigStore,
            memoryEngine: com.simplechat.app.memory.MemoryEngine,
            imageGenerationController: ImageGenerationController,
            medicationStore: MedicationStore,
            mediaApi: MediaApi = MediaApi(),
            backgroundTasks: com.simplechat.app.system.BackgroundTaskCoordinator? = null,
            branchLabelStore: com.simplechat.app.data.BranchLabelStore? = null,
            mcpStore: com.simplechat.app.mcp.McpStore? = null,
            mcpClient: com.simplechat.app.mcp.McpClient? = null,
            tokenLedgerStore: com.simplechat.app.balance.TokenLedgerStore? = null,
            visualVaultStore: com.simplechat.app.media.VisualVaultStore? = null,
            weatherNoteProvider: (suspend () -> String?)? = null,
            memoryStore: MemoryStore = memoryEngine.memoryStore,
            speechCondenser: com.simplechat.app.media.SilentSpeechCondenser? = null,
            stickyNoteStore: StickyNoteStore? = null,
            stickerLoader: (suspend (String, Boolean) -> Attachment)? = null,
            characterLoader: (suspend () -> Attachment?)? = null,
            adventureStore: com.simplechat.app.adventure.AdventureStore? = null,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                ChatViewModel(
                    chatApi = chatApi,
                    settingsStore = settingsStore,
                    repository = repository,
                    openCodeSessionId = openCodeSessionId,
                    mediaConfigStore = mediaConfigStore,
                    memoryEngine = memoryEngine,
                    imageGenerationController = imageGenerationController,
                    medicationStore = medicationStore,
                    mediaApi = mediaApi,
                    backgroundTasks = backgroundTasks,
                    branchLabelStore = branchLabelStore,
                    mcpStore = mcpStore,
                    mcpClient = mcpClient,
                    tokenLedgerStore = tokenLedgerStore,
                    visualVaultStore = visualVaultStore,
                    weatherNoteProvider = weatherNoteProvider,
                    memoryStore = memoryStore,
                    speechCondenser = speechCondenser,
                    stickyNoteStore = stickyNoteStore,
                    stickerLoader = stickerLoader,
                    characterLoader = characterLoader,
                    adventureStore = adventureStore,
                )
            }
        }
    }
}
