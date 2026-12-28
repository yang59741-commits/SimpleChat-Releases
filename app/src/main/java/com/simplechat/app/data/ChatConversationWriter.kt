package com.simplechat.app.data

import androidx.room.withTransaction
import com.simplechat.app.R
import com.simplechat.app.chat.ConversationMode
import com.simplechat.app.chat.MessageRole
import com.simplechat.app.data.ChatRepository.AdventureCreatedChat
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.db.MessageEntity
import java.util.UUID

internal class ChatConversationWriter(
    private val db: AppDatabase,
    private val presetStore: ChatPresetStore,
) {
    private val conversations = db.conversationDao()
    private val messages = db.messageDao()

    suspend fun createConversation(
        mode: ConversationMode,
        provider: String,
        model: String,
        systemPrompt: String?,
        enabledPresetIds: List<String>,
        title: String,
        pauseMemory: (suspend (String) -> Unit)?,
    ): String = db.withTransaction {
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        conversations.upsert(
            ConversationEntity(
                id = id,
                title = title.trim().ifBlank { Res.get(R.string.conversation_default_title) },
                mode = mode.toStorage(),
                provider = provider,
                model = model,
                systemPrompt = systemPrompt?.trim()?.takeIf { it.isNotBlank() },
                createdAt = now,
                updatedAt = now,
            ),
        )
        presetStore.writePresetLinks(id, enabledPresetIds)
        pauseMemory?.invoke(id)
        id
    }

    suspend fun setConversationSettings(
        conversationId: String,
        systemPrompt: String,
        enabledPresetIds: List<String>,
    ) = db.withTransaction {
        conversations.setSystemPrompt(
            conversationId,
            systemPrompt.trim().takeIf { it.isNotBlank() },
        )
        presetStore.writePresetLinks(conversationId, enabledPresetIds)
    }

    suspend fun createAdventureChatWithOpening(
        provider: String,
        model: String,
        title: String,
        opening: String,
        returningFrom: String?,
        systemPrompt: String?,
        enabledPresetIds: List<String>,
        prepareConversation: suspend (String, String) -> Unit,
    ): AdventureCreatedChat = db.withTransaction {
        require(opening.isNotBlank())
        val story = returningFrom == null
        if (returningFrom != null) check(db.adventureDao().markReturned(returningFrom) == 1)
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val openingId = UUID.randomUUID().toString()
        conversations.upsert(
            ConversationEntity(
                id, title, (if (story) ConversationMode.ROLEPLAY else ConversationMode.CREATIVE).toStorage(),
                provider, model, createdAt = now, updatedAt = now, imageChat = false,
                systemPrompt = systemPrompt?.takeIf(String::isNotBlank),
                fictionalChat = story, adventureState = if (story) "active" else "home",
            ),
        )
        presetStore.writePresetLinks(id, enabledPresetIds)
        messages.upsert(newMessageEntity(
            id = openingId, conversationId = id,
            parentId = MessageEntity.ROOT_PARENT, variantIndex = 0, role = MessageRole.ASSISTANT,
            content = opening, model = model, now = now,
        ))
        // 偏好写入失败时，连同回程标记一起回滚，保留重试机会。
        prepareConversation(id, openingId)
        AdventureCreatedChat(id, openingId)
    }

    suspend fun renameConversation(id: String, title: String) =
        conversations.rename(
            id,
            title.trim().ifBlank { Res.get(R.string.conversation_default_title) },
            System.currentTimeMillis(),
        )

    suspend fun setPinned(id: String, pinned: Boolean) =
        conversations.setPinned(id, pinned, if (pinned) System.currentTimeMillis() else null)

    suspend fun setPinned(ids: List<String>, pinned: Boolean) {
        if (ids.isEmpty()) return
        val pinnedAt = if (pinned) System.currentTimeMillis() else null
        db.withTransaction {
            ids.chunked(900).forEach { batch ->
                conversations.setPinnedAll(batch, pinned, pinnedAt)
            }
        }
    }

}
