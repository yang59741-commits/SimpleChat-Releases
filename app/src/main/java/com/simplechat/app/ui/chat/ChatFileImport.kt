package com.simplechat.app.ui.chat

import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentImport.DocumentImport
import com.simplechat.app.data.AttachmentImport.PdfRangeRequired
import com.simplechat.app.data.userMessage
import com.simplechat.app.system.ExternalShareParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class ChatFileImportResult(
    val added: Int,
    val notes: Map<Int, String>,
    val truncated: Boolean,
)

/** 串行读取，等待当前 PDF 选页后再处理下一份。只在整批完成后更新一次草稿。 */
internal suspend fun <T> ChatComposer.importChatFiles(
    items: List<T>,
    choosePages: suspend (T, Int) -> IntRange?,
    load: suspend (T, List<Attachment>, IntRange?) -> Result<DocumentImport>,
): ChatFileImportResult? {
    if (items.isEmpty() || importingOriginal || importingImages) return null
    val editingId = editing.value?.id
    val batch = items.take(ExternalShareParser.MAX_SHARED_STREAMS)
    val added = mutableListOf<Attachment>()
    val notes = mutableMapOf<Int, String>()
    fun target() = if (editingId == null && editing.value != null) beforeEditAttachments else pending
    fun cancelledEdit() = editingId != null && editing.value?.id != editingId

    try {
        for ((index, item) in batch.withIndex()) {
            fileImportProgress = index + 1 to batch.size
            // 已选原件和本批先前成功的原件共同占用单条消息的容量。
            val selected = target().value + added
            var result = load(item, selected, null)
            currentCoroutineContext().ensureActive()
            if (cancelledEdit()) return null
            val request = result.exceptionOrNull() as? PdfRangeRequired
            if (request != null) {
                val range = choosePages(item, request.total)
                currentCoroutineContext().ensureActive()
                if (cancelledEdit()) return null
                if (range == null) continue
                result = load(item, selected, range)
                currentCoroutineContext().ensureActive()
                if (cancelledEdit()) return null
            }
            result.onSuccess { file ->
                added += file.attachments
                file.note?.let { notes[index + 1] = it }
            }.onFailure { error ->
                if (error is CancellationException || error is Error) throw error
                notes[index + 1] = error.userMessage()
            }
        }
        if (added.isNotEmpty()) target().let { it.value = it.value + added }
        return ChatFileImportResult(added.size, notes, batch.size < items.size)
    } finally {
        fileImportProgress = null
    }
}
