package com.simplechat.app.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import com.simplechat.app.R
import com.simplechat.app.data.Res
import com.simplechat.app.ui.chat.AttachmentViewerDialog
import com.simplechat.app.ui.common.AppConfirmDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun ImageGeneration.imagePaths(): List<String> =
    listOfNotNull(image?.path, anchorImage?.path) + normalized().referenceImages.mapNotNull { it.path }

@Composable
internal fun StudioPanelActions.StudioDialogs(
    conversationTitles: Map<String, String>,
    viewerNotice: MutableState<ViewerSaveNotice?>?,
    latestDeleteHandler: State<(Set<String>) -> Unit>,
    saves: StudioSaves,
): Unit = with(ui) {
    val history = timeline.history
    val selection = timeline.selection
    val notifyHistoryImagesDeleted by latestDeleteHandler
    val historyWriteText = stringResource(R.string.imagegen_history_write_failed)
    val historyCleanupText = stringResource(R.string.imagegen_history_cleanup_failed)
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
                callbacks.onOpenConversation(id)
            },
            onUseReference = { image ->
                showHistory = false
                val rec = recordForImage(image)
                addReferences(listOf(image), lockAnchor = rec?.anchorImage ?: image)
            },
            onBatchSave = { batch -> saves.requestAlbum(batch.mapNotNull { it.image }) },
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
                        record.image?.let(saves.saveImage)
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
                saves.saveImage(att)
            },
            onSaveAs = { att ->
                saves.saveImageAs(att)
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
