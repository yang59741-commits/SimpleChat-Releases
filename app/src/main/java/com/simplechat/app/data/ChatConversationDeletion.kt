package com.simplechat.app.data

import android.content.Context
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.embedding.SemanticIndexer
import com.simplechat.app.notes.StickyNoteStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal class ChatConversationDeletion(
    db: AppDatabase,
    private val context: Context,
    private val assets: ChatMessageAssets,
    private val personal: PersonalBackup?,
    private val semanticIndexer: SemanticIndexer?,
    private val stickyNoteStore: StickyNoteStore?,
    private val branchLabelStore: BranchLabelStore?,
) {
    private val conversations = db.conversationDao()
    private val messages = db.messageDao()
    private val messageDigests = db.messageDigestDao()
    private val drafts = db.draftDao()
    private val attachmentRefs = db.attachmentRefDao()

    suspend fun deleteConversations(ids: List<String>) {
        /*
         * 落盘图片的路径从**引用表**查，不读 `messages.attachments` ——
         * 那一列是几兆的大 JSON，读它必然撞 `CursorWindow` 的 2MB 上限
         * （实测「删除所有历史对话」就是这么失败的：
         * `Row too big to fit into CursorWindow requiredPos=954`）。
         */
        assets.withAttachmentCleanup { files ->
            ids.chunked(900).forEach { batch ->
                batch.forEach { files.released += attachmentRefs.pathsOf(it) }
                files.deletedMessages += messages.idsInConversations(batch)
                conversations.deleteAll(batch)
                drafts.clearAll(batch)
                attachmentRefs.clearAll(batch)
            }
        }
        semanticIndexer?.deleteConversations(ids)
        val container = (context.applicationContext as? com.simplechat.app.App)?.container
        if (ids.isNotEmpty()) {
            withContext(NonCancellable) {
                container?.imageGenerationController?.deleteByConversationIds(ids.toSet())
                removeConversationReferences(ids, container)
            }
        }
    }

    /** 删除全部会话。消息 / 预设挂载 / 摘要靠外键级联一并清除。 */
    suspend fun deleteAllConversations() {
        // 全清也要把落盘图片与朗读音频缓存一起删干净：路径同样只查引用表，不碰 messages 的大列
        val deletedIds = assets.withAttachmentCleanup { files ->
            val ids = conversations.allIds().toSet()
            files.released += attachmentRefs.allPaths()
            conversations.deleteEverything()
            messageDigests.deleteAll()
            drafts.clearEverything()
            attachmentRefs.clearEverything()
            ids
        }
        val container = (context.applicationContext as? com.simplechat.app.App)?.container
        val cache = container?.speechCache ?: com.simplechat.app.media.CloudSpeechCache.default(context)
        withContext(NonCancellable) {
            branchLabelStore?.removeDeletedConversations(deletedIds)
            container?.adventureStore?.removeConversations(deletedIds)
            assets.clearSpeechHistory(container, cache)
            semanticIndexer?.clearConversations()
            container?.imageGenerationController?.deleteByConversationIds(deletedIds)
            clearPausedMemoryConversations(container)
            clearStickyNoteProposals(container)
        }
    }

    suspend fun removeConversationReferences(ids: Collection<String>, container: com.simplechat.app.AppContainer?) {
        branchLabelStore?.removeDeletedConversations(ids)
        container?.adventureStore?.removeConversations(ids)
        removePausedMemoryConversations(ids, container)
        removeStickyNoteProposals(ids, container)
    }

    private suspend fun removeStickyNoteProposals(
        ids: Collection<String>,
        container: com.simplechat.app.AppContainer?,
    ) {
        if (ids.isEmpty()) return
        val store = stickyNoteStore ?: container?.stickyNoteStore ?: return
        try {
            store.removeProposalsForConversations(ids)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private suspend fun clearStickyNoteProposals(container: com.simplechat.app.AppContainer?) {
        val store = stickyNoteStore ?: container?.stickyNoteStore ?: return
        try {
            store.clearAllProposals()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private suspend fun removePausedMemoryConversations(
        ids: Collection<String>,
        container: com.simplechat.app.AppContainer?,
    ) {
        if (ids.isEmpty()) return
        if (personal != null) {
            personal.removePausedConversations(ids)
        } else {
            try {
                container?.memoryStore?.removePausedConversations(ids)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun clearPausedMemoryConversations(container: com.simplechat.app.AppContainer?) {
        if (personal != null) {
            personal.clearPausedConversations()
        } else {
            try {
                container?.memoryStore?.clearPausedConversations()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }
}
