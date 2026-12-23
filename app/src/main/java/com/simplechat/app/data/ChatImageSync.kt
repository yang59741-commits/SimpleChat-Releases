package com.simplechat.app.data

import android.content.Context
import android.database.sqlite.SQLiteBlobTooBigException
import android.util.Base64
import androidx.room.withTransaction
import com.simplechat.app.R
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.AttachmentRefEntity
import com.simplechat.app.db.MessageEntity
import com.simplechat.app.embedding.SemanticIndexer
import com.simplechat.app.ui.chat.MessageStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class ChatImageSync(
    private val db: AppDatabase,
    private val context: Context,
    private val searchIndexer: SearchIndexer,
    private val semanticIndexer: SemanticIndexer?,
) {
    private val conversations = db.conversationDao()
    private val messages = db.messageDao()
    private val attachmentRefs = db.attachmentRefDao()

    /** 图片描述随原消息保存，后续提问和重新打开会话无需重复识图。 */
    suspend fun messageAttachments(messageId: String): List<Attachment> =
        Attachments.decode(messages.findById(messageId)?.attachments)

    suspend fun saveImageDescriptions(messageId: String, descriptions: List<Attachment>): List<Attachment> =
        db.withTransaction {
            val message = messages.findById(messageId) ?: error("图片所属消息已不存在")
            val combined = com.simplechat.app.media.VisionDescriptions.replace(Attachments.decode(message.attachments), descriptions)
            val encoded = Attachments.encode(combined)
            messages.updateAttachments(messageId, encoded)
            // 多份文档与图片描述可能共同挤爆 CursorWindow。仍在事务内时读回，失败会回滚。
            if (message.content.length + encoded.orEmpty().length > CappedAttachmentsChars) {
                try {
                    messages.findById(messageId)
                } catch (error: SQLiteBlobTooBigException) {
                    throw AppTextException(R.string.chat_documents_too_large).apply { initCause(error) }
                }
            }
            combined
        }.also {
            searchIndexer.markMessageDirty(messageId)
            semanticIndexer?.request()
        }

    private fun expectedImageMessageStatus(status: com.simplechat.app.media.ImageGenerationStatus): String = when (status) {
        com.simplechat.app.media.ImageGenerationStatus.RUNNING -> MessageStatus.STREAMING
        com.simplechat.app.media.ImageGenerationStatus.SUCCEEDED -> MessageStatus.DONE
        com.simplechat.app.media.ImageGenerationStatus.FAILED -> MessageStatus.ERROR
        else -> MessageStatus.STOPPED
    }.toStorage()

    /**
     * 冷启历史生图批量过滤：仅筛选 DB 中尚未同步一致的记录（例如上次崩溃恢复的 `RUNNING→INTERRUPTED`
     * 或缺失结果附件/状态未对齐的条目），避免冷启对全部已完成历史逐条开写事务与触碰 FTS/列表排序。
     */
    suspend fun filterUnsyncedImageGenerations(
        records: List<com.simplechat.app.media.ImageGeneration>,
    ): List<com.simplechat.app.media.ImageGeneration> = withContext(Dispatchers.IO) {
        val candidates = records.filter { it.resultMessageId.isNotBlank() && it.sourceConversationId.isNotBlank() }
        if (candidates.isEmpty()) return@withContext emptyList()
        val msgById = candidates.map { it.resultMessageId }.distinct().chunked(500)
            .flatMap { messages.imageSyncStatesByIds(it) }
            .associateBy { it.id }
        val convById = candidates.map { it.sourceConversationId }.distinct().chunked(500)
            .flatMap { conversations.findByIds(it) }
            .associateBy { it.id }
        candidates.filter { record ->
            val msg = msgById[record.resultMessageId] ?: return@filter false
            if (msg.conversationId != record.sourceConversationId) return@filter false
            val conv = convById[record.sourceConversationId]
            val needsClassify = record.managedReply &&
                msg.parentId == record.sourceMessageId &&
                msg.variantIndex == 0 &&
                conv != null &&
                conv.imageChat == null
            val imageName = "generated-${record.id}"
            val needsImage = record.image != null && (
                msg.attachmentsLen > 65536 ||
                    !msg.attachmentsPreview.contains("\"name\":\"$imageName\"")
                )
            val expectedStatus = expectedImageMessageStatus(record.status)
            val expectedError = record.error.ifBlank { null }
            val needsMessageUpdate = record.managedReply && (
                msg.status != expectedStatus ||
                    msg.content != record.prompt ||
                    msg.errorMessage != expectedError ||
                    msg.reasoning != null ||
                    msg.stopReason != null ||
                    msg.ttftMs != null ||
                    msg.tps != null ||
                    msg.thinkingMs != null
                )
            needsClassify || needsImage || needsMessageUpdate
        }
    }

    /** Delivers into an existing message only; history and chat own independent image files. */
    suspend fun applyImageGeneration(record: com.simplechat.app.media.ImageGeneration) = withContext(Dispatchers.IO) {
        if (record.resultMessageId.isBlank() || record.sourceConversationId.isBlank()) return@withContext
        val imageName = "generated-${record.id}"
        val expectedStatus = expectedImageMessageStatus(record.status)
        val expectedError = record.error.ifBlank { null }

        // 先做只读快检：历史记录若已与 DB 完全一致则直接 no-op，不开写事务、不触碰 FTS 与会话 updatedAt。
        val snapshot = messages.findById(record.resultMessageId) ?: return@withContext
        if (snapshot.conversationId != record.sourceConversationId) return@withContext
        val snapshotAttachments = Attachments.decode(snapshot.attachments)
        val snapshotNeedsImage = record.image != null && snapshotAttachments.none { it.name == imageName }
        val snapshotNeedsMessage = record.managedReply && (
            snapshot.status != expectedStatus ||
                snapshot.content != record.prompt ||
                snapshot.errorMessage != expectedError ||
                snapshot.reasoning != null ||
                snapshot.stopReason != null ||
                snapshot.ttftMs != null ||
                snapshot.tps != null ||
                snapshot.thinkingMs != null
            )
        val snapshotMayClassify = record.managedReply &&
            snapshot.parentId == record.sourceMessageId &&
            snapshot.variantIndex == 0
        val snapshotNeedsClassify = if (snapshotMayClassify) {
            val conv = conversations.findById(record.sourceConversationId)
            if (conv != null && conv.imageChat == null) {
                val src = messages.findById(record.sourceMessageId)
                src != null && src.conversationId == record.sourceConversationId &&
                    src.parentId == MessageEntity.ROOT_PARENT &&
                    src.variantIndex == 0 &&
                    src.role == "user"
            } else {
                false
            }
        } else {
            false
        }
        if (!snapshotNeedsClassify && !snapshotNeedsImage && !snapshotNeedsMessage) return@withContext

        db.withTransaction {
            val message = messages.findById(record.resultMessageId) ?: return@withTransaction
            if (message.conversationId != record.sourceConversationId) return@withTransaction
            var mutatedMessage = false
            // 重放旧的面板记录时，也能识别首轮失败或中断、没有结果图的会话。
            if (record.managedReply && message.parentId == record.sourceMessageId && message.variantIndex == 0) {
                conversations.classifyFirstMessage(record.sourceConversationId, record.sourceMessageId, true)
            }
            val existing = Attachments.decode(message.attachments)
            val image = record.image
            if (image != null && existing.none { it.name == imageName }) {
                val inline = AttachmentFiles.materialize(context, image)
                check(inline.data.isNotBlank()) { "Generated image source is missing" }
                val path = checkNotNull(AttachmentFiles.save(context,
                    Base64.decode(inline.data, Base64.NO_WRAP), inline.mime)) { "Unable to save generated image" }
                val owned = inline.copy(name = imageName, data = "", path = path)
                messages.updateAttachments(message.id, Attachments.encode(existing + owned))
                attachmentRefs.upsertAll(listOf(AttachmentRefEntity(path, message.conversationId)))
                mutatedMessage = true
            }
            val needsFinish = record.managedReply && (
                message.status != expectedStatus ||
                    message.content != record.prompt ||
                    message.errorMessage != expectedError ||
                    message.reasoning != null ||
                    message.stopReason != null ||
                    message.ttftMs != null ||
                    message.tps != null ||
                    message.thinkingMs != null
                )
            if (needsFinish) {
                messages.finish(
                    id = message.id,
                    content = record.prompt,
                    reasoning = null,
                    status = expectedStatus,
                    error = expectedError,
                    ttftMs = null,
                    tps = null,
                    thinkingMs = null,
                    timeline = message.timeline,
                    stopReason = null,
                )
                mutatedMessage = true
            }
            if (mutatedMessage) {
                conversations.touch(message.conversationId, System.currentTimeMillis())
            }
        }
    }

    /**
     * 兜底查找某生图会话里最早的一张助手生成图片附件（覆盖分支副本、备份恢复或图库记录已删的会话）。
     */
    suspend fun findFirstGeneratedImageAttachment(conversationId: String): Attachment? = withContext(Dispatchers.IO) {
        val ids = runCatching { messages.earliestAssistantAttachmentMessageIds(conversationId) }.getOrDefault(emptyList())
        for (id in ids) {
            val raw = runCatching { messages.findById(id)?.attachments }.getOrNull() ?: continue
            val decoded = Attachments.decode(raw)
            val generated = decoded.firstOrNull { it.isImage && it.name.startsWith("generated-") }
                ?: decoded.firstOrNull { it.isImage }
            if (generated != null) return@withContext generated
        }
        null
    }
}
