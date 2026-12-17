package com.simplechat.app.ui.chat

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.data.Res
import com.simplechat.app.net.ChatUploads
import com.simplechat.app.media.ChatImageRoute
import com.simplechat.app.media.MediaApi
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.media.VisionDescriptions
import com.simplechat.app.media.directVisionAttachments
import com.simplechat.app.media.missingImageDescriptions
import com.simplechat.app.media.originalImageAttachments
import kotlinx.coroutines.flow.first

/** 上下文估算和实际请求都只带最近两条助手图片，续写不附加图片。 */
internal fun recentGeneratedImageIds(outgoing: List<UiMessage>, enabled: Boolean): Set<String> =
    if (enabled) {
        outgoing.filter { it.role == MessageRole.ASSISTANT && it.attachments.any(Attachment::isImage) }
            .takeLast(2)
            .mapTo(HashSet()) { it.id }
    } else emptySet()

internal class ChatVisionPreparer(
    private val repository: ChatRepository,
    private val mediaConfigStore: MediaConfigStore,
    private val mediaApi: MediaApi,
    private val onBanner: (String?) -> Unit,
    private val onAttachmentsSaved: (String, List<Attachment>) -> Unit,
) {
    val uploads = ChatUploads()

    /** Load original image bytes; model metadata must not discard direct image inputs. */
    private suspend fun outgoingAttachments(
        attachments: List<Attachment>,
        originals: List<Attachment>?,
    ): List<Attachment> {
        val (prepared, missing) = repository.prepareRequestAttachments(attachments)
        if (missing.isEmpty()) return prepared
        onBanner(Res.get(R.string.images_skipped_unreadable, missing.size))
        return if (originals == null) prepared else prepared + missingImageDescriptions(originals, missing)
    }

    suspend fun prepareMessages(
        outgoing: List<UiMessage>,
        imageRoute: ChatImageRoute,
        currentUserId: String?,
        previousImageAnswer: UiMessage?,
        includeGeneratedAssistantImages: Boolean,
    ): List<UiMessage> {
        val generated = recentGeneratedImageIds(outgoing, includeGeneratedAssistantImages)
        return outgoing.map { message ->
            val previousAnswer = previousImageAnswer?.takeIf { it.parentId == message.id }
            val isCurrentUser = message.id == currentUserId && imageRoute.readCurrentTurn(previousAnswer != null)
            prepareVisionMessage(
                message, imageRoute,
                readOriginal = isCurrentUser || message.id in generated,
                previousAnswer = previousAnswer?.content,
            ).prepareOriginalFiles(currentUserId, read = { repository.prepareOriginalUploads(it, uploads) })
        }
    }

    private suspend fun prepareVisionMessage(
        message: UiMessage, route: ChatImageRoute, readOriginal: Boolean, previousAnswer: String?,
    ): UiMessage {
        val saved = message.attachments
        if (saved.none(Attachment::isImage)) return message
        val originalTurn = route.acceptsImages && readOriginal && message.role == MessageRole.USER
        val outgoing = if (originalTurn) originalImageAttachments(saved) else directVisionAttachments(saved)
        val unreadImages = outgoing.filter(Attachment::isImage)
        if (unreadImages.isEmpty()) return message.copy(attachments = outgoing)

        fun asHistory(attachments: List<Attachment> = outgoing): UiMessage {
            // Older native-vision turns have no separate caption. Their answer is already in history,
            // except when regenerating the same turn with another model on a new branch.
            val text = buildString {
                if (message.content.isNotBlank()) appendLine(message.content)
                append(Res.get(R.string.prompt_previous_images, attachments.filter(Attachment::isImage).joinToString { it.name }))
                if (previousAnswer != null) append("\n").append(Res.get(R.string.prompt_previous_image_answer, previousAnswer))
            }
            return message.copy(content = text, attachments = attachments.filterNot(Attachment::isImage))
        }
        if (!readOriginal) return asHistory()
        if (route.acceptsImages) return message.copy(
            attachments = outgoingAttachments(outgoing, saved.takeIf { originalTurn }),
        )

        val config = mediaConfigStore.flow.first()
        val historicalImage = message.role == MessageRole.ASSISTANT
        if (config.visionApiKey.isBlank() || config.visionBaseUrl.isBlank()) {
            if (historicalImage) return asHistory()
            throw AppTextException(R.string.vision_err_not_configured)
        }
        onBanner(Res.get(R.string.vision_recognizing))
        try {
            val (prepared, unreadable) = repository.prepareRequestAttachments(unreadImages)
            if (unreadable.isNotEmpty() || prepared.size != unreadImages.size) {
                if (historicalImage) return asHistory()
                throw AppTextException(R.string.vision_err_unreadable)
            }
            val indices = saved.filter(Attachment::isImage).indices.filterNot { VisionDescriptions.hasDescription(saved, it) }
            val descriptions = saved.filter(VisionDescriptions::isDescription).toMutableList()
            var combined = saved
            for ((position, image) in prepared.withIndex()) {
                val text = try {
                    mediaApi.describeImage(config, VisionDescriptions.prompt(message.content), image)
                } catch (error: Exception) {
                    if (historicalImage && (error is AppTextException || error is java.io.IOException)) {
                        return asHistory(directVisionAttachments(combined))
                    }
                    throw error
                }
                descriptions += VisionDescriptions.attachment(indices[position], text)
                combined = repository.saveImageDescriptions(message.id, descriptions)
                onAttachmentsSaved(message.id, combined)
            }
            return message.copy(attachments = combined.filterNot { it.isImage })
        } finally {
            onBanner(null)
        }
    }
}
