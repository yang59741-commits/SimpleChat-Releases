package com.simplechat.app.ui.chat

import com.simplechat.app.data.Attachment
import com.simplechat.app.system.ExternalShareParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class ChatImageImportResult(
    val added: Int,
    val failures: Map<Int, Throwable>,
    val truncated: Boolean,
)

/** 按相册返回顺序逐张读取，只对草稿提交一次。取消当前编辑后，不能把其图片写入恢复的草稿。 */
internal suspend fun <T> ChatComposer.importChatImages(
    items: List<T>,
    load: suspend (T) -> Result<Attachment>,
): ChatImageImportResult? {
    if (items.isEmpty() || importingImages) return null
    val editingId = editing.value?.id
    val batch = items.take(ExternalShareParser.MAX_SHARED_STREAMS)
    val images = mutableListOf<Attachment>()
    val failures = mutableMapOf<Int, Throwable>()
    try {
        for ((index, item) in batch.withIndex()) {
            imageImportProgress = index + 1 to batch.size
            load(item).onSuccess { images += it }.onFailure {
                if (it is CancellationException) throw it
                failures[index + 1] = it
            }
            currentCoroutineContext().ensureActive()
            if (editingId != null && editing.value?.id != editingId) return null
        }
        // 普通草稿导入期间若打开了历史消息编辑，图片仍属于进入编辑前的那份草稿。
        val target = if (editingId == null && editing.value != null) beforeEditAttachments else pending
        if (images.isNotEmpty()) target.value = target.value + images
        return ChatImageImportResult(images.size, failures, batch.size < items.size)
    } finally {
        imageImportProgress = null
    }
}
