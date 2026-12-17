package com.simplechat.app.ui.chat

import android.content.Context
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.data.OriginalDraftFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ChatImagePreview(
    val images: List<Attachment>,
    val index: Int,
    val fromDraft: Boolean = false,
)

/** 引用历史附件时让草稿持有独立数据，删除原消息或画室记录后仍能正常发送。 */
internal suspend fun Attachment.copyForChatDraft(context: Context): Attachment? = withContext(Dispatchers.IO) {
    val item = this@copyForChatDraft
    if (item.isOriginal && item.isStored) OriginalDraftFiles.copy(context, item, toDraft = true)
    else AttachmentFiles.materialize(context, item).takeIf { it.data.isNotBlank() }
}
