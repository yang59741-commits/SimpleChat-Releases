package com.simplechat.app.media

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.simplechat.app.AppContainer
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.data.Res
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class StudioPanelActions(
    val ui: StudioPanelState,
    val draft: ImageComposerDraft,
    val timeline: StudioTimeline,
    val callbacks: StudioPanelCallbacks,
    val context: Context,
    val scope: CoroutineScope,
    val studioPrefs: SharedPreferences,
    val conversationId: String?,
    val liveSelectedVaultCards: List<VaultCard>,
    val canEditDraft: Boolean,
    val canSubmit: Boolean,
    val submitting: Boolean,
    peekedGroup: MutableState<String?>,
    container: AppContainer,
    resources: Resources,
    private val clipboard: ClipboardManager,
) {
    var peekedGroupKey by peekedGroup
    val controller = container.imageGenerationController
    val vaultStore = container.visualVaultStore
    var prompt by draft.prompt
    var refs by draft.references
    var keep by draft.keep
    var aspectPreset by draft.aspectPreset
    var watermark by draft.watermark
    var transparent by draft.transparent
    var anchorImage by draft.anchorImage
    var selectedVaultCards by draft.vaultCards
    private val copiedPromptText = resources.getString(R.string.imagegen_copied_prompt)
    private val failedText = resources.getString(R.string.imagegen_failed)
    private val failedNetworkText = resources.getString(R.string.imagegen_failed_network)
    val sourceMissingText = resources.getString(R.string.imagegen_source_missing)
    private val attachedText = resources.getString(R.string.imagegen_attached)

    fun recordForImage(image: Attachment): ImageGeneration? =
        timeline.history.lastOrNull { it.image?.sameStudioImage(image) == true }

    fun failure(error: Exception): String = when (error) {
        is AppTextException -> error.text.resolve()
        is IllegalStateException, is IllegalArgumentException -> error.message?.takeIf { it.isNotBlank() } ?: failedText
        else -> failedNetworkText
    }

    fun cited() = ReferenceImages.mentions(prompt.text)
    fun referenceRemovalWarning(): String? =
        if (cited()) Res.get(R.string.imagegen_reference_removed_cited) else null

    private fun fitsReferenceLimit(images: List<Attachment>, anchor: Attachment?, cards: List<VaultCard>): Boolean {
        if (plannedReferenceCount(images, anchor, cards) <= ReferenceImages.MAX) return true
        ui.tell(Res.get(R.string.studio_ref_limit, ReferenceImages.MAX), error = true, transient = true)
        return false
    }

    fun addReferences(images: List<Attachment>, lockAnchor: Attachment? = null): Unit = with(ui) {
        if (images.isEmpty()) return
        if (!fitsReferenceLimit(refs + images, anchorImage ?: lockAnchor, liveSelectedVaultCards)) return
        val result = ReferenceImages.append(refs, images)
        refs = result.list
        if (result.added > 0 && lockAnchor != null && anchorImage == null) {
            anchorImage = lockAnchor
        }
        when {
            result.added == 0 -> tell(Res.get(R.string.imagegen_reference_full, ReferenceImages.MAX), error = true, transient = true)
            result.dropped > 0 ->
                tell(Res.get(R.string.imagegen_reference_trimmed, ReferenceImages.MAX, result.added), error = true, transient = true)
            else -> tell("")
        }
    }

    fun removeReference(index: Int): Unit = with(ui) {
        if (!canEditDraft || index !in refs.indices) return
        val removed = refs[index]
        refs = refs.toMutableList().also { it.removeAt(index) }
        if (refs.isEmpty() || anchorImage?.sameStudioImage(removed) == true) {
            anchorImage = null
        }
        previewIndex = null
        val warning = referenceRemovalWarning()
        tell(warning.orEmpty(), error = warning != null, transient = warning != null)
    }

    fun moveReference(index: Int, by: Int): Unit = with(ui) {
        if (!canEditDraft) return
        val moved = ReferenceImages.move(refs, index, by) ?: return
        refs = moved
        previewIndex = index + by
        if (cited()) tell(Res.get(R.string.imagegen_reference_reordered_cited), error = true, transient = true)
    }

    fun citeReference(index: Int): Unit = with(ui) {
        if (index !in refs.indices) return
        val inserted = ReferenceImages.insertTag(
            text = prompt.text,
            selectionStart = prompt.selection.start,
            selectionEnd = prompt.selection.end,
            tag = Res.get(R.string.imagegen_reference_label, index + 1),
        )
        prompt = TextFieldValue(inserted.text, TextRange(inserted.cursor))
        previewIndex = null
        canvasPanelOpen = false
        refocusPrompt++
    }

    private fun setPrompt(text: String) { prompt = TextFieldValue(text, TextRange(text.length)) }

    fun toggleVaultCard(card: VaultCard): Unit = with(ui) {
        if (selectedVaultCards.any { it.id == card.id }) {
            selectedVaultCards = selectedVaultCards.filterNot { it.id == card.id }
        } else {
            if (!fitsReferenceLimit(refs, anchorImage, liveSelectedVaultCards + card)) return
            selectedVaultCards = selectedVaultCards + card
            tell(Res.get(R.string.vault_attached_toast, card.name), transient = true)
        }
    }

    fun updateWatermark(keepWatermark: Boolean): Unit = with(ui) {
        watermark = keepWatermark
        draft.watermarkTouched = true
        context.getSharedPreferences(StudioPrefsName, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(PrefKeyWatermark, keepWatermark)
            .apply()
    }
    fun attachImage(id: String, image: Attachment): Unit = with(ui) {
        if (!canEditDraft || picking || id in attached) return
        picking = true
        attached += id
        scope.launch {
            try {
                val inline = withContext(Dispatchers.IO) {
                    AttachmentFiles.materialize(context, image).also { check(it.data.isNotBlank()) { sourceMissingText } }
                }
                callbacks.onImageGenerated(inline)
                tell(attachedText, transient = true)
            } catch (cancel: CancellationException) {
                attached.remove(id)
                throw cancel
            } catch (error: Exception) {
                attached.remove(id)
                tell(failure(error), error = true)
            } finally {
                picking = false
            }
        }
    }
    fun reuseRequest(record: ImageGeneration): Unit = with(ui) {
        val norm = record.normalized()
        setPrompt(norm.prompt)
        selectedVaultCards = emptyList()
        refs = norm.referenceImages.take(ReferenceImages.MAX)
        aspectPreset = norm.options.preset
        watermark = norm.options.watermark
        transparent = norm.options.transparent
        anchorImage = norm.anchorImage
        previewIndex = null
        canvasPanelOpen = false
        refocusPrompt++
        tell("")
    }
    fun copyPrompt(text: String): Unit = with(ui) {
        if (text.isBlank()) return
        clipboard.setText(AnnotatedString(text))
        tell(copiedPromptText, transient = true)
    }
    fun submitPayload(payload: MediaPanelGeneratePayload, onSubmitted: () -> Unit = {}): Unit = with(ui) {
        if (!canSubmit) return
        canvasPanelOpen = false
        peekedGroupKey = null
        callbacks.onGenerateRequest(payload) {
            notice = ""
            onSubmitted()
        }
    }
    fun generate(nextOptions: ImageOptions): Unit = with(ui) {
        val rawPrompt = prompt.text.trim()
        if (rawPrompt.isBlank() || !canSubmit) return
        val currentRefs = refs
        val currentCards = liveSelectedVaultCards
        val currentAnchor = anchorImage
        if (!fitsReferenceLimit(currentRefs, currentAnchor, currentCards)) return
        preparing = true
        canvasPanelOpen = false
        peekedGroupKey = null
        scope.launch {
            try {
                val anchorNumber = additionalAnchorNumber(currentRefs, currentAnchor)
                val allRefs = currentRefs.toMutableList()
                if (anchorNumber != null && currentAnchor != null) allRefs += currentAnchor
                val vaultRanges = LinkedHashMap<String, IntRange>()
                // 素材卡的编号跟在显式参考图与锚点之后。
                for (card in currentCards) {
                    val loaded = vaultStore.loadAttachments(card)
                    if (loaded.size != card.imageFiles.size) {
                        tell(sourceMissingText, error = true)
                        return@launch
                    }
                    if (loaded.isNotEmpty()) {
                        val start = allRefs.size + 1
                        allRefs += loaded
                        vaultRanges[card.id] = start..allRefs.size
                    }
                }
                var finalPrompt = VisualVaultPrompt.compose(rawPrompt, currentCards, vaultRanges)
                if (anchorNumber != null) {
                    finalPrompt = "保持图${anchorNumber}的原始人物长相、构图与核心画风，并按以下指令修改：\n$finalPrompt"
                }
                submitPayload(
                    MediaPanelGeneratePayload(
                        prompt = rawPrompt,
                        effectivePrompt = finalPrompt,
                        references = allRefs,
                        options = nextOptions,
                        anchorImage = currentAnchor ?: currentRefs.firstOrNull(),
                        sketchNote = rawPrompt.take(36),
                        vaultLabels = currentCards.map { it.name },
                    ),
                ) {
                    if (prompt.text.trim() == rawPrompt) setPrompt("")
                    if (!keep && refs == currentRefs && anchorImage == currentAnchor) {
                        refs = emptyList()
                        anchorImage = null
                    }
                    previewIndex = null
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                tell(failure(error), error = true)
            } finally {
                preparing = false
            }
        }
    }
    fun redo(sourceRecord: ImageGeneration): Unit = with(ui) {
        if (!canSubmit) return
        val source = sourceRecord.normalized()
        val onRetryRequest = callbacks.onRetryRequest
        if (canRedrawInPlace(source, conversationId) && onRetryRequest != null) {
            canvasPanelOpen = false
            onRetryRequest(
                source,
                { notice = "" },
                {},
            )
            return
        }
        submitPayload(
            MediaPanelGeneratePayload(
                prompt = source.prompt,
                effectivePrompt = source.effectivePrompt,
                references = source.referenceImages,
                options = source.options,
                anchorImage = source.anchorImage,
                sketchNote = source.sketchNote,
                vaultLabels = source.vaultLabels,
            ),
        )
    }
}
