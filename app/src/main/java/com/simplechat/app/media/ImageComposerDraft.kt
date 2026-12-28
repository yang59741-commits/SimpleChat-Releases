package com.simplechat.app.media

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.simplechat.app.data.Attachment

internal fun Attachment.sameStudioImage(other: Attachment): Boolean =
    this == other || (path != null && path == other.path)

internal fun List<Attachment>.referenceIndex(image: Attachment): Int =
    indexOfFirst { it.sameStudioImage(image) }
/** Explicit reference numbers are visible in the editor and may already appear in the user's prompt. */
internal fun additionalAnchorNumber(refs: List<Attachment>, anchor: Attachment?): Int? {
    if (anchor == null || refs.isEmpty() || refs.size >= ReferenceImages.MAX) return null
    if (refs.referenceIndex(anchor) >= 0) return null
    return refs.size + 1
}

internal fun plannedReferenceCount(refs: List<Attachment>, anchor: Attachment?, cards: List<VaultCard>): Int {
    val extra = anchor != null && refs.isNotEmpty() && refs.referenceIndex(anchor) < 0
    return refs.size + (if (extra) 1 else 0) + cards.sumOf { it.imageFiles.size }
}

internal class ImageComposerDraft(
    prompt: String = "",
    references: List<Attachment> = emptyList(),
    keepReferences: Boolean = false,
    aspectPreset: ImageAspectPreset = ImageAspectPreset.AUTO,
    watermark: Boolean = true,
    transparent: Boolean = false,
    anchorImage: Attachment? = null,
) {
    val prompt = mutableStateOf(TextFieldValue(prompt, TextRange(prompt.length)))
    val references = mutableStateOf(references.filter { it.isImage }.take(ReferenceImages.MAX))
    val keep = mutableStateOf(keepReferences)
    val aspectPreset = mutableStateOf(aspectPreset)
    val watermark = mutableStateOf(watermark)
    val transparent = mutableStateOf(transparent)
    val anchorImage = mutableStateOf(anchorImage)
    val vaultCards = mutableStateOf<List<VaultCard>>(emptyList())
    fun appendInspiration(item: StudioInspiration) {
        val previous = prompt.value.text
        if (previous.isEmpty() && references.value.isEmpty() && vaultCards.value.isEmpty() &&
            anchorImage.value == null && aspectPreset.value == ImageAspectPreset.AUTO
        ) {
            aspectPreset.value = item.preset
        }
        val text = when {
            previous.isEmpty() || previous.endsWith('\n') -> previous + item.prompt
            else -> previous + "\n" + item.prompt
        }
        prompt.value = TextFieldValue(text, TextRange(text.length))
    }

    var watermarkTouched: Boolean = false
    var submissionError by mutableStateOf<String?>(null)
}

internal data class MediaPanelGeneratePayload(
    val prompt: String,
    val references: List<Attachment>,
    val options: ImageOptions = ImageOptions(),
    val anchorImage: Attachment? = null,
    val sketchNote: String = "",
    val vaultLabels: List<String> = emptyList(),
    val effectivePrompt: String = prompt,
)
