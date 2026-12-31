package com.simplechat.app.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.Res
import com.simplechat.app.data.userMessage
import com.simplechat.app.db.MessageEntity
import com.simplechat.app.media.ImageGeneration
import com.simplechat.app.media.ImageGenerationStatus
import com.simplechat.app.media.MediaApi
import com.simplechat.app.media.PendingImageProposal
import com.simplechat.app.media.StickerDrawing
import com.simplechat.app.media.adjustSticker
import com.simplechat.app.media.confirmStickerDrawing
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/** 聊天中的图片提案、画室版本和消息回填。生图任务仍由 ImageGenerationController 管理。 */
internal class ChatImageController(private val chat: ChatSession) {
    private val currentConversationId get() = chat.currentConversationId
    private val messages = chat.messages
    private val repository = chat.repository
    private val imageGenerationController = chat.imageGenerationController
    private val switchGeneration get() = chat.conversations.switchGeneration

    private val pendingImageProposals = mutableStateMapOf<String, PendingImageProposal>()
    private val imageDirectionProposals = mutableStateMapOf<String, com.simplechat.app.media.ImageDirectionProposal>()

    val imageGenerations get() = imageGenerationController.state
    private var submittingImage by mutableStateOf(false)
    // 只覆盖首轮建会话和提交。实际绘制由 ImageGenerationController 在后台继续。
    var firstStudioSubmission: Job? = null
        private set

    val isSubmittingImage: Boolean get() = submittingImage

    val canGenerateImage: Boolean
        get() = !chat.isStreaming && !chat.configuration.selectingModel && !submittingImage

    fun observe() {
        chat.scope.launch {
            imageGenerations.collect { state ->
                state.error?.let { chat.banner = it }
                val existingRecords = state.records.mapTo(HashSet(state.records.size)) { it.id }
                messages.indices.forEach { index ->
                    if (messages[index].imageGeneration?.id?.let { it !in existingRecords } == true) {
                        messages[index] = messages[index].copy(imageGeneration = null)
                    }
                }
                val activeConvId = currentConversationId ?: return@collect
                val msgIndexById = HashMap<String, Int>(messages.size)
                for (i in messages.indices) msgIndexById[messages[i].id] = i
                for (record in state.records) {
                    if (activeConvId != record.sourceConversationId || record.resultMessageId.isBlank()) continue
                    val index = msgIndexById[record.resultMessageId] ?: continue
                    val current = messages.getOrNull(index) ?: continue
                    val expectedStatus = if (!record.managedReply) current.status else when (record.status) {
                        ImageGenerationStatus.RUNNING -> MessageStatus.STREAMING
                        ImageGenerationStatus.SUCCEEDED -> MessageStatus.DONE
                        ImageGenerationStatus.FAILED -> MessageStatus.ERROR
                        else -> MessageStatus.STOPPED
                    }
                    val expectedAttachmentName = "generated-${record.id}"
                    val hasExpectedImage = record.image == null ||
                        current.attachments.any { it.name == expectedAttachmentName }
                    if (current.imageGeneration == record && current.status == expectedStatus && hasExpectedImage) {
                        continue
                    }
                    val attachments = if (record.image != null && !hasExpectedImage) {
                        repository.messageAttachments(record.resultMessageId)
                    } else {
                        current.attachments
                    }
                    chat.patch(record.resultMessageId) { message ->
                        message.copy(
                            imageGeneration = record,
                            attachments = attachments,
                            status = if (!record.managedReply) message.status else when (record.status) {
                                ImageGenerationStatus.RUNNING -> MessageStatus.STREAMING
                                ImageGenerationStatus.SUCCEEDED -> MessageStatus.DONE
                                ImageGenerationStatus.FAILED -> MessageStatus.ERROR
                                else -> MessageStatus.STOPPED
                            },
                        )
                    }
                }
            }
        }
    }

    fun clearPendingSticker(conversationId: String) {
        pendingImageProposals.values.firstOrNull { it.isChatSticker && it.sourceConversationId == conversationId }
            ?.let { pendingImageProposals.remove(it.replyMessageId) }
    }

    fun offerImage(replyId: String, proposal: PendingImageProposal) {
        pendingImageProposals[replyId] = proposal
    }

    fun offerDirection(replyId: String, proposal: com.simplechat.app.media.ImageDirectionProposal) {
        imageDirectionProposals[replyId] = proposal
    }

    fun decorateImageMessages(path: List<UiMessage>): List<UiMessage> {
        val records = imageGenerations.value.records.asSequence()
            .filter { it.resultMessageId.isNotBlank() }
            .associateBy { it.resultMessageId }
        return path.map { message ->
            val nextGeneration = records[message.id]
            val nextProposal = pendingImageProposals[message.id]
            val nextDirection = imageDirectionProposals[message.id]
            if (message.imageGeneration == nextGeneration &&
                message.pendingImageProposal == nextProposal &&
                message.imageDirectionProposal == nextDirection
            ) {
                message
            } else {
                message.copy(
                    imageGeneration = nextGeneration,
                    pendingImageProposal = nextProposal,
                    imageDirectionProposal = nextDirection,
                )
            }
        }
    }

    val pendingSticker: PendingImageProposal?
        get() {
            if (chat.conversations.switching || pendingImageProposals.isEmpty() || chat.generation.submitting || chat.isStreaming) return null
            val latest = messages.lastOrNull() ?: return null
            return pendingImageProposals[latest.id]?.takeIf { it.isChatSticker && it.sourceConversationId == currentConversationId }
        }

    fun adjustPendingSticker(proposal: PendingImageProposal, drawing: StickerDrawing) {
        if (pendingSticker !== proposal || submittingImage) return
        pendingImageProposals[proposal.replyMessageId] = proposal.adjustSticker(drawing)
    }

    fun confirmPendingImageProposal(
        replyId: String,
        adjusted: PendingImageProposal? = null,
    ) {
        val original = pendingImageProposals[replyId] ?: return
        if (adjusted != null && (pendingSticker !== original || adjusted.id != original.id)) return
        val proposal = adjusted ?: original
        if (submittingImage || proposal.sourceConversationId != currentConversationId) return
        submittingImage = true
        chat.scope.launch {
            try {
                imageGenerationController.awaitReady()
                val exists = repository.hasImageReply(proposal.sourceConversationId, proposal.sourceMessageId, replyId)
                val confirmedSticker = proposal.stickerTarget?.let { target ->
                    chat.mediaConfigStore.flow.first().confirmStickerDrawing(target)
                }
                if (pendingImageProposals[replyId] !== original) return@launch
                if (proposal.isChatSticker && pendingSticker !== original) return@launch
                if (!exists || proposal.sourceConversationId != currentConversationId || messages.none { it.id == replyId }) {
                    dismissPendingImageProposal(replyId)
                    return@launch
                }
                imageGenerationController.submit(
                    prompt = proposal.userPrompt,
                    effectivePrompt = proposal.prompt,
                    stickerLabel = proposal.stickerLabel,
                    removeStickerBackground = proposal.removeStickerBackground,
                    confirmedSticker = confirmedSticker,
                    references = proposal.references,
                    sourceConversationId = proposal.sourceConversationId,
                    sourceMessageId = proposal.sourceMessageId,
                    resultMessageId = replyId,
                    managedReply = false,
                    options = proposal.options,
                    anchorImage = proposal.anchorImage,
                    sketchNote = proposal.sketchNote,
                    vaultLabels = proposal.vaultLabels,
                )
                dismissPendingImageProposal(replyId)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                chat.banner = error.userMessage()
            } finally {
                submittingImage = false
            }
        }
    }

    fun dismissPendingImageProposal(replyId: String) {
        pendingImageProposals.remove(replyId)
        chat.patch(replyId) { it.copy(pendingImageProposal = null) }
    }

    fun selectImageDirection(replyId: String, option: com.simplechat.app.media.ImageDirectionOption) {
        val proposal = imageDirectionProposals[replyId] ?: return
        if (proposal.sourceConversationId != currentConversationId || option !in proposal.options) return
        val preset = com.simplechat.app.media.ImageAspectPreset.fromLabel(option.aspectRatio)
        generateImage(
            prompt = option.prompt,
            references = proposal.references,
            options = com.simplechat.app.media.ImageOptions.fromPreset(preset, transparent = option.transparent),
            sketchNote = option.summary,
            vaultLabels = proposal.vaultLabels,
            onSubmitted = {
                imageDirectionProposals.remove(replyId)
                chat.patch(replyId) { it.copy(imageDirectionProposal = null) }
            },
        )
    }

    /** The markup image, when present, follows the base image in the editor's numbered prompt. */
    fun submitInlineImageEdit(
        sourceRecord: ImageGeneration?,
        baseImage: Attachment,
        editPrompt: String,
        userPrompt: String = editPrompt,
        extraReferences: List<Attachment> = emptyList(),
        options: com.simplechat.app.media.ImageOptions? = null,
    ): Boolean {
        if (editPrompt.isBlank() || !canGenerateImage) return false
        val anchor = sourceRecord?.anchorImage
        val references = buildList {
            if (anchor != null && anchor != baseImage && (anchor.path == null || anchor.path != baseImage.path) && extraReferences.isEmpty()) add(anchor)
            add(baseImage)
            addAll(extraReferences)
        }.take(MediaApi.MAX_REFERENCES)
        val prompt = editPrompt.trim()
        val effectiveOptions = options ?: sourceRecord?.options ?: com.simplechat.app.media.ImageOptions()
        val anchorToKeep = anchor ?: baseImage
        if (sourceRecord == null || sourceRecord.sourceMessageId.isBlank()) {
            return generateImage(userPrompt, references, effectiveOptions, anchorToKeep, sketchNote = userPrompt.take(36), effectivePrompt = prompt)
        }
        return submitImageVariant(sourceRecord.normalized().copy(
            prompt = userPrompt, effectivePrompt = prompt, referenceImages = references, options = effectiveOptions, anchorImage = anchorToKeep,
            referenceSource = com.simplechat.app.media.ImageReferenceSource.PREVIOUS, sketchNote = prompt.take(36),
        ))
    }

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
        fromStudio: Boolean = false,
    ): Boolean {
        if (prompt.isBlank() || !canGenerateImage) return false
        if (chat.adventure.fictional) {
            if (fromStudio) chat.conversations.startNewConversation() else {
                chat.banner = Res.get(R.string.adventure_text_only)
                return false
            }
        }
        val sourceConversationId = currentConversationId
        val state = imageGenerations.value
        if (sourceConversationId != null && (state.records + state.pendingRequests).any {
                it.sourceConversationId == sourceConversationId && it.status == ImageGenerationStatus.RUNNING
            }) return false
        val sourceGeneration = switchGeneration

        fun checkSource(expectedId: String?) {
            if (sourceGeneration != switchGeneration || currentConversationId != expectedId) {
                throw AppTextException(R.string.image_chat_source_changed)
            }
        }

        submittingImage = true
        chat.scope.launch {
            if (fromStudio && sourceConversationId == null) firstStudioSubmission = coroutineContext.job
            try {
                chat.conversations.switchJob?.join()
                imageGenerationController.awaitReady()
                checkSource(sourceConversationId)
                val conversationId = chat.conversations.ensureConversation(fromStudio = fromStudio) { created ->
                    checkSource(sourceConversationId)
                    onConversationCreated(created)
                }
                checkSource(conversationId)
                val chatReferences = repository.materialize(references.take(MediaApi.MAX_REFERENCES))
                val user = repository.appendUserMessage(conversationId, prompt.trim(), chatReferences, fromImagePanel = true)
                if (shouldMarkGeneratedConversationAsImageChat(
                        userParentId = user.parentId,
                        sourceConversationId = sourceConversationId,
                        conversationImageChat = { repository.findConversation(conversationId)?.imageChat },
                    )
                ) {
                    chat.conversations.markCurrentConversationImageChat(conversationId)
                }
                if (sourceGeneration == switchGeneration) messages += user
                val replyId = repository.beginAssistantMessage(conversationId, user.id)
                if (sourceGeneration == switchGeneration) {
                    messages += UiMessage(
                        replyId,
                        MessageRole.ASSISTANT,
                        "",
                        parentId = user.id,
                        status = MessageStatus.STREAMING,
                        createdAt = System.currentTimeMillis(),
                    )
                }
                imageGenerationController.submit(
                    prompt = prompt.trim(),
                    effectivePrompt = effectivePrompt.trim(),
                    references = user.attachments.filter { it.isImage },
                    sourceConversationId = conversationId,
                    sourceMessageId = user.id,
                    resultMessageId = replyId,
                    options = options,
                    anchorImage = anchorImage,
                    sketchNote = sketchNote,
                    vaultLabels = vaultLabels,
                )
                onSubmitted()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = error.userMessage()
                onSubmissionError(message)
                if (sourceGeneration == switchGeneration) chat.banner = message
            } finally {
                firstStudioSubmission = null
                submittingImage = false
            }
        }
        return true
    }

    fun stopImageGeneration(id: String) { imageGenerationController.stop(id) }

    fun toggleImageFavorite(id: String) {
        chat.scope.launch {
            runCatching { imageGenerationController.toggleFavorite(id) }
        }
    }

    fun retryImageGeneration(record: ImageGeneration) {
        submitImageVariant(record.normalized())
    }

    fun retryImageGenerationInPlace(
        record: ImageGeneration,
        onSubmitted: () -> Unit = {},
        onSubmissionError: (String) -> Unit = {},
    ): Boolean = submitImageVariant(
        record.normalized(), studioPreview = true, onSubmitted = onSubmitted, onSubmissionError = onSubmissionError,
    )

    fun continueFromStudioImage(record: ImageGeneration, onResult: (String?) -> Unit) {
        val id = currentConversationId
        if (id == null || chat.conversations.switching || !canGenerateImage || record.sourceConversationId != id ||
            record.status != ImageGenerationStatus.SUCCEEDED || record.image == null ||
            record.sourceMessageId.isBlank() || record.resultMessageId.isBlank()
        ) {
            onResult(Res.get(R.string.image_chat_source_changed))
            return
        }
        val generation = switchGeneration
        submittingImage = true
        chat.scope.launch {
            try {
                if (!repository.activateStudioImage(record)) throw AppTextException(R.string.image_chat_source_changed)
                if (generation == switchGeneration && currentConversationId == id) {
                    chat.conversations.reloadPath(id)
                    onResult(null)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onResult(error.userMessage())
            } finally {
                submittingImage = false
            }
        }
    }

    private fun submitImageVariant(
        record: ImageGeneration,
        studioPreview: Boolean = false,
        onSubmitted: () -> Unit = {},
        onSubmissionError: (String) -> Unit = {},
    ): Boolean {
        if (!canGenerateImage || record.sourceConversationId != currentConversationId) return false
        val state = imageGenerations.value
        if ((state.records + state.pendingRequests).any {
                it.sourceConversationId == record.sourceConversationId && it.status == ImageGenerationStatus.RUNNING
            }) return false
        val sourceGeneration = switchGeneration
        submittingImage = true
        chat.scope.launch {
            try {
                chat.conversations.switchJob?.join()
                imageGenerationController.awaitReady()
                if (sourceGeneration != switchGeneration || currentConversationId != record.sourceConversationId) {
                    throw AppTextException(R.string.image_chat_source_changed)
                }
                val replyId = repository.beginImageVariant(record, activate = !studioPreview)
                    ?: throw AppTextException(R.string.image_chat_source_changed)
                imageGenerationController.submit(
                    prompt = record.prompt,
                    effectivePrompt = record.effectivePrompt,
                    references = record.referenceImages,
                    sourceConversationId = record.sourceConversationId,
                    sourceMessageId = record.sourceMessageId,
                    resultMessageId = replyId,
                    managedReply = true,
                    usageSource = record.usageSource,
                    referenceSource = record.referenceSource,
                    options = record.options,
                    anchorImage = record.anchorImage,
                    sketchNote = record.sketchNote,
                    vaultLabels = record.vaultLabels,
                )
                onSubmitted()
                if (sourceGeneration == switchGeneration && currentConversationId == record.sourceConversationId) {
                    chat.conversations.reloadPath(record.sourceConversationId)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) {
                val message = error.userMessage()
                onSubmissionError(message)
                if (sourceGeneration == switchGeneration) chat.banner = message
            }
            finally { submittingImage = false }
        }
        return true
    }
}

internal suspend fun shouldMarkGeneratedConversationAsImageChat(
    userParentId: String,
    sourceConversationId: String?,
    conversationImageChat: suspend () -> Boolean?,
): Boolean {
    if (userParentId != MessageEntity.ROOT_PARENT) return false
    if (sourceConversationId == null) return true
    return conversationImageChat() == true
}
