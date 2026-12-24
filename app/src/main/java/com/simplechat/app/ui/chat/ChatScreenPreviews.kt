package com.simplechat.app.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.simplechat.app.AppContainer
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.Res
import com.simplechat.app.data.userMessage
import com.simplechat.app.media.ClipToZineDialog
import com.simplechat.app.media.CrayonMarkupEditorDialog
import com.simplechat.app.media.ImageGeneration
import com.simplechat.app.media.ImageGenerationState
import com.simplechat.app.media.MintStickerDialog
import com.simplechat.app.media.SaveToVaultDialog
import com.simplechat.app.media.VaultCardKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// 以页码记录点开的图，同一张原图重复出现时仍能定位到用户选中的那一张。
internal class ChatPreviewTargets {
    var viewingFile by mutableStateOf<Pair<Attachment, Boolean>?>(null)
    var viewingImage by mutableStateOf<ChatImagePreview?>(null)
    var chatMarkupTarget by mutableStateOf<Pair<ImageGeneration?, Attachment>?>(null)
    var chatStickerTarget by mutableStateOf<Pair<Attachment, String>?>(null)
    var chatZineTarget by mutableStateOf<Pair<Attachment, String>?>(null)
    var chatVaultTarget by mutableStateOf<Pair<Attachment, String>?>(null)
    var imageToolNotice by mutableStateOf<String?>(null)
}

@Composable
internal fun ChatAttachmentDialogs(
    vm: ChatViewModel,
    appContainer: AppContainer,
    draft: ChatScreenDraft,
    previews: ChatPreviewTargets,
    studio: ChatStudio,
    scope: CoroutineScope,
    imageGeneration: State<ImageGenerationState>,
) {
    val context = LocalContext.current
    val composer = draft.composer
    val imageGenState by imageGeneration
    fun findImageRecord(att: Attachment): ImageGeneration? =
        imageGenState.records.lastOrNull { it.image == att || (it.image?.path != null && it.image.path == att.path) }
            ?: vm.messages.lastOrNull { it.attachments.any { a -> a == att || (a.path != null && a.path == att.path) } }?.imageGeneration

    previews.viewingFile?.let { preview ->
        val (file, fromDraft) = preview
        TextAttachmentPreview(
            file, onDismiss = { previews.viewingFile = null },
            onAddToDraft = if (fromDraft || !composer.loaded || composer.importingOriginal) null else { original ->
                scope.launch {
                    val problem = vm.originalFileError(composer.pending.value + original)
                    val copy = try {
                        if (problem == null) original.copyForChatDraft(context) else null
                    } catch (error: com.simplechat.app.data.AppTextException) {
                        if (previews.viewingFile === preview) {
                            previews.viewingFile = null
                            draft.attachError = error.userMessage()
                        }
                        return@launch
                    }
                    if (previews.viewingFile !== preview) {
                        if (copy?.isOriginal == true) vm.flushComposer(composer, listOf(copy))
                        return@launch
                    }
                    previews.viewingFile = null
                    if (copy == null) draft.attachError = problem ?: Res.get(R.string.chat_original_unreadable)
                    else composer.pending.value = composer.pending.value + copy
                }
            },
        )
    }
    previews.viewingImage?.let { preview ->
        AttachmentViewerDialog(
            images = preview.images,
            initial = preview.images[preview.index],
            initialIndex = preview.index,
            onAddToDraft = if (preview.fromDraft || !composer.loaded || composer.importingImages) null else { image ->
                scope.launch {
                    val copy = image.copyForChatDraft(context)
                    if (previews.viewingImage !== preview) return@launch
                    previews.viewingImage = null
                    if (copy == null) draft.attachError = Res.get(R.string.imagegen_source_missing)
                    else composer.pending.value = composer.pending.value + copy
                }
            },
            onDismiss = { previews.viewingImage = null },
            originalFor = { att -> findImageRecord(att)?.comparisonOriginal() },
            isFavoriteFor = { att -> findImageRecord(att)?.favorite == true },
            canFavoriteFor = { att -> findImageRecord(att) != null },
            onToggleFavorite = { att ->
                findImageRecord(att)?.let { rec -> vm.toggleImageFavorite(rec.id) }
            },
            onCircleEdit = { att ->
                previews.viewingImage = null
                previews.chatMarkupTarget = findImageRecord(att) to att
            },
            onModify = { image ->
                previews.viewingImage = null
                studio.openImageGeneration("", listOf(image), fromMessage = true)
            },
            onClipToZine = { att ->
                previews.viewingImage = null
                previews.chatZineTarget = att to findImageRecord(att)?.prompt.orEmpty()
            },
            onMintSticker = { att ->
                previews.viewingImage = null
                previews.chatStickerTarget = att to findImageRecord(att)?.prompt.orEmpty()
            },
            onSaveToVault = { att ->
                previews.viewingImage = null
                previews.chatVaultTarget = att to findImageRecord(att)?.prompt.orEmpty()
            },
        )
    }

    previews.chatMarkupTarget?.let { (rec, img) ->
        CrayonMarkupEditorDialog(
            image = img,
            onDismiss = { previews.chatMarkupTarget = null },
            canSubmit = vm.canGenerateImage,
            onSubmit = { submission ->
                val submitted = vm.submitInlineImageEdit(
                    sourceRecord = rec,
                    baseImage = img,
                    editPrompt = submission.prompt,
                    userPrompt = submission.userPrompt,
                    extraReferences = listOfNotNull(submission.annotatedAttachment),
                    options = rec?.options,
                )
                if (submitted) previews.chatMarkupTarget = null
            },
        )
    }

    previews.chatStickerTarget?.let { (img, hint) ->
        MintStickerDialog(
            image = img,
            defaultLabel = hint.take(8),
            onDismiss = { previews.chatStickerTarget = null },
            onDone = { msg ->
                previews.chatStickerTarget = null
                previews.imageToolNotice = msg
            },
        )
    }

    previews.chatZineTarget?.let { (img, hint) ->
        ClipToZineDialog(
            image = img,
            defaultCaption = hint.take(20),
            onDismiss = { previews.chatZineTarget = null },
            onDone = { msg ->
                previews.chatZineTarget = null
                previews.imageToolNotice = msg
            },
        )
    }

    previews.chatVaultTarget?.let { (img, hint) ->
        SaveToVaultDialog(
            initialKind = VaultCardKind.CHARACTER,
            defaultName = hint.take(10),
            onDismiss = { previews.chatVaultTarget = null },
            onConfirm = { kind, name, note ->
                previews.chatVaultTarget = null
                scope.launch {
                    runCatching {
                        appContainer.visualVaultStore.saveCardFromAttachment(context, kind, name, note, img)
                    }.onSuccess { card ->
                        val resId = if (kind == VaultCardKind.CHARACTER) R.string.vault_saved_char else R.string.vault_saved_style
                        previews.imageToolNotice = Res.get(resId, card.name)
                    }.onFailure { err ->
                        previews.imageToolNotice = err.userMessage()
                    }
                }
            },
        )
    }
}
