package com.simplechat.app.ui.chat

import com.simplechat.app.data.ChatRepository
import com.simplechat.app.db.CompactionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

internal data class OpenConversationBundle(
    val path: List<UiMessage>,
    val conversation: com.simplechat.app.db.ConversationEntity,
    val enabledPresetIds: List<String>,
    val compactions: List<CompactionEntity>,
)

/** 并行读取同一会话的路径与附属数据，最后在一份 Compose 快照中切换。 */
internal suspend fun loadConversationBundle(
    repository: ChatRepository,
    id: String,
    messageId: String?,
    activeReplyIds: List<String>,
    existingConversation: com.simplechat.app.db.ConversationEntity,
): OpenConversationBundle = withContext(Dispatchers.IO) {
    repository.resolveDanglingStreams(id, activeReplyIds)
    if (messageId != null) repository.revealMessage(id, messageId)
    coroutineScope {
        val pathDeferred = async { repository.loadActivePath(id) }
        val convDeferred = async { repository.findConversation(id) ?: existingConversation }
        val presetsDeferred = async { repository.getEnabledPresetIds(id) }
        val compactionsDeferred = async { repository.getCompactions(id) }
        OpenConversationBundle(
            path = pathDeferred.await(),
            conversation = convDeferred.await(),
            enabledPresetIds = presetsDeferred.await(),
            compactions = compactionsDeferred.await(),
        )
    }
}
