package com.simplechat.app.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 同步追踪当前会话 ID 与「是否为画室生图聊天」（`imageChat == true`）。
 *
 * 建会话后首图落库时立刻由 [markImageChat] 置位，消除点击返回与 Room Flow 回流之间的竞态；
 * 且首轮落库前的旧快照（`imageChat == null`）不会把已确认的生图标记冲回 `false`。
 */
internal class CurrentImageChatTracker {
    var currentConversationId by mutableStateOf<String?>(null)
        private set
    var isImageChat by mutableStateOf(false)
        private set

    fun select(conversationId: String, imageChat: Boolean?) {
        currentConversationId = conversationId
        isImageChat = imageChat == true
    }

    fun startNew() {
        currentConversationId = null
        isImageChat = false
    }

    fun materialize(conversationId: String) {
        currentConversationId = conversationId
        isImageChat = false
    }

    fun markImageChat(conversationId: String) {
        if (currentConversationId == conversationId) {
            isImageChat = true
        }
    }

    fun onObserved(conversationId: String, entity: com.simplechat.app.db.ConversationEntity?) {
        if (currentConversationId != conversationId) return
        isImageChat = when {
            entity == null -> false
            entity.imageChat != null -> entity.imageChat
            else -> isImageChat
        }
    }
}
