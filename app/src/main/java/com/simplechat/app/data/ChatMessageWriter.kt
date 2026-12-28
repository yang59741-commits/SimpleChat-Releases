package com.simplechat.app.data

import android.content.Context
import android.database.sqlite.SQLiteBlobTooBigException
import androidx.room.withTransaction
import com.simplechat.app.R
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.MessageEntity
import com.simplechat.app.db.MessageTree
import com.simplechat.app.embedding.SemanticIndexer
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.ReplyBlocks
import com.simplechat.app.notes.StickyNoteStore
import com.simplechat.app.chat.MessageRole
import com.simplechat.app.chat.MessageStatus
import com.simplechat.app.chat.ChatMessage
import com.simplechat.app.chat.localReferences
import com.simplechat.app.chat.memoryMutations
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal class ChatMessageWriter(
    private val db: AppDatabase,
    private val context: Context,
    private val assets: ChatMessageAssets,
    private val branches: ChatBranches,
    private val searchIndexer: SearchIndexer,
    private val semanticIndexer: SemanticIndexer?,
    private val stickyNoteStore: StickyNoteStore?,
) {
    private val conversations = db.conversationDao()
    private val messages = db.messageDao()
    private val attachmentRefs = db.attachmentRefDao()

    suspend fun touchConversation(id: String) = conversations.touch(id, System.currentTimeMillis())

    /**
     * 在 [parentId] 下挂一个新兄弟。画室重画只增加备选图，聊天内的操作仍默认激活。
     *
     * 「发送」「重新生成」「编辑」全都走这里 —— 区别只是挂在谁下面：
     * - 发送：挂在当前路径末尾
     * - 重新生成：挂在**被重新生成那条的父亲**下（于是成为它的兄弟）
     * - 编辑：同上，旧的那条连同它的子树原样留着
     */
    private suspend fun addSibling(
        conversationId: String,
        parentId: String,
        role: MessageRole,
        content: String,
        attachments: List<Attachment> = emptyList(),
        reasoning: String? = null,
        status: MessageStatus = MessageStatus.DONE,
        /** 这条由哪个模型产生；用户消息传 null。 */
        model: String? = null,
        activate: Boolean = true,
    ): MessageEntity {
        val id = UUID.randomUUID().toString()
        val entity = newMessageEntity(
                id = id,
                conversationId = conversationId,
                parentId = parentId,
                variantIndex = messages.nextVariantIndex(conversationId, parentId),
                active = activate,
                role = role,
                content = content,
                attachments = attachments,
                reasoning = reasoning,
                status = status,
                model = model,
            )
        messages.upsert(entity)
        attachmentRefs.registerAttachmentPaths(conversationId, entity.storedPaths())
        if (activate) messages.activate(id, conversationId, parentId)
        return try {
            messages.findById(id)!!
        } catch (error: SQLiteBlobTooBigException) {
            if (attachments.none { it.kind == Attachment.Kind.TEXT }) throw error
            throw AppTextException(R.string.chat_documents_too_large).apply { initCause(error) }
        }
    }

    /** 把实体包成 UI 模型，补上兄弟数。 */
    private suspend fun toUiWithCounts(conversationId: String, entity: MessageEntity): ChatMessage {
        val count = messages.countSiblings(conversationId, entity.parentId).coerceAtLeast(1)
        return entity.toUi().copy(variantCount = count)
    }

    /** 选项与对应书页同进同出，退出后不会留下只有选项、没有后文的半个回合。 */
    suspend fun appendAdventureChoice(
        conversationId: String,
        anchorId: String,
        choice: String,
        scene: String,
    ): Pair<ChatMessage, ChatMessage>? = db.withTransaction {
        if (conversations.findById(conversationId)?.adventureState != "active" ||
            branches.tailId(conversationId) != anchorId
        ) return@withTransaction null
        val user = addSibling(conversationId, anchorId, MessageRole.USER, choice)
        val reply = addSibling(conversationId, user.id, MessageRole.ASSISTANT, scene)
        touchConversation(conversationId)
        toUiWithCounts(conversationId, user) to toUiWithCounts(conversationId, reply)
    }

    /**
     * 追加一条用户消息，返回它本身。
     *
     * 返回**真实 id** —— 早先调用方自己编了个 `local-user-<时间戳>`，
     * 于是内存里的这条与库里的记录对不上，任何按 id 回查都会落空。
     */
    suspend fun appendUserMessage(
        conversationId: String,
        content: String,
        attachments: List<Attachment>,
        fromImagePanel: Boolean,
    ): ChatMessage =
        assets.withAttachmentCleanup { files ->
            val parentId = branches.tailId(conversationId)
            val entity = addSibling(
                conversationId = conversationId,
                parentId = parentId,
                role = MessageRole.USER,
                content = content,
                attachments = assets.offload(attachments, files.created),
            )

            if (parentId == MessageEntity.ROOT_PARENT) {
                conversations.classifyFirstMessage(conversationId, entity.id, fromImagePanel)
            }
            val now = System.currentTimeMillis()
            val conversation = conversations.findById(conversationId)
            // 只有正文参与标题推导 —— 一条纯图片消息不该把标题变成"image.jpg"
            val fallback = Res.get(R.string.conversation_default_title)
            val title = if (conversation != null && isAutoTitle(conversation.title)) {
                derivedTitle(content, fallback)
            } else {
                conversation?.title ?: fallback
            }
            conversations.rename(conversationId, title, now)

            toUiWithCounts(conversationId, entity)
        }

    /** 新建一条 streaming 状态的 assistant，挂在 [parentId] 下。 */
    suspend fun beginAssistantMessage(
        conversationId: String,
        parentId: String,
        model: String?,
    ): String = db.withTransaction {
        addSibling(
            conversationId = conversationId,
            parentId = parentId,
            role = MessageRole.ASSISTANT,
            content = "",
            reasoning = "",
            status = MessageStatus.STREAMING,
            model = model,
        ).id
    }

    suspend fun hasImageReply(conversationId: String, sourceId: String, replyId: String): Boolean {
        val reply = messages.findById(replyId) ?: return false
        return reply.conversationId == conversationId && reply.parentId == sourceId && reply.role == "assistant"
    }

    suspend fun beginImageVariant(
        record: com.simplechat.app.media.ImageGeneration,
        activate: Boolean,
    ): String? = db.withTransaction {
        if (!hasImageReply(record.sourceConversationId, record.sourceMessageId, record.resultMessageId)) return@withTransaction null
        addSibling(
            record.sourceConversationId, record.sourceMessageId, MessageRole.ASSISTANT,
            content = "", reasoning = "", status = MessageStatus.STREAMING, activate = activate,
        ).id
    }

    suspend fun activateStudioImage(record: com.simplechat.app.media.ImageGeneration): Boolean = db.withTransaction {
        if (!hasImageReply(record.sourceConversationId, record.sourceMessageId, record.resultMessageId)) return@withTransaction false
        // 画室包含所有分支的图片，目标图片的上游也可能尚未选中。
        branches.revealMessage(record.sourceConversationId, record.resultMessageId)
        true
    }

    suspend fun studioPromptTimes(conversationId: String): Map<String, Long> =
        messages.studioPromptTimes(conversationId).associate { it.id to it.createdAt }

    /** 流式 checkpoint。调用频率由 ViewModel 控制在 ~1.5s（§4.4）。 */
    suspend fun checkpoint(
        id: String,
        content: String,
        reasoning: String?,
        timeline: List<ReplyBlock>,
    ) = messages.checkpoint(
        id = id,
        content = content,
        reasoning = reasoning,
        status = MessageStatus.STREAMING.toStorage(),
        timeline = ReplyBlocks.encode(timeline),
    )

    /**
     * 把一条**失败**的消息原地重置，准备重新请求。
     *
     * 连同 `model` 一起写：重试用的是**当前**选的模型，不是当初失败的那个 ——
     * 用户很可能就是换了模型才来点重试的。
     */
    suspend fun resetForRetry(id: String, model: String?) =
        messages.resetForRetry(id, model, MessageStatus.STREAMING.toStorage())

    /**
     * 续写：原地转回流式，**内容保留**。
     *
     * 与 [resetForRetry] 相对：那个是"这次请求重来"，这个是"接着上一次写"。
     */
    suspend fun resumeStreaming(prefix: ChatMessage) =
        messages.resumeStreaming(prefix.id, prefix.content, prefix.reasoning, ReplyBlocks.encode(prefix.timeline))

    suspend fun finishMessage(
        id: String,
        content: String,
        reasoning: String?,
        status: MessageStatus,
        errorMessage: String?,
        ttftMs: Long?,
        tps: Float?,
        thinkingMs: Long?,
        timeline: List<ReplyBlock>,
        stopReason: String?,
        tokensIn: Int?,
        tokensOut: Int?,
        conversationId: String,
        unseen: Boolean,
        companionScope: String?,
    ) {
        db.withTransaction {
            messages.finish(id, content, reasoning, status.toStorage(), errorMessage, ttftMs, tps,
                thinkingMs, ReplyBlocks.encode(timeline), stopReason, tokensIn, tokensOut, companionScope)
            touchConversation(conversationId)
            if (unseen) conversations.setReplyUnseen(conversationId, true)
        }
        searchIndexer.request()
        semanticIndexer?.request()
    }

    /**
     * 打开会话前清扫：把上次被中断的流式消息判为 STOPPED。
     *
     * 不做这一步，那条消息会以 STREAMING 状态永久留在库里 ——
     * UI 上不给操作入口，用户既删不掉也切不走。
     */
    suspend fun resolveDanglingStreams(conversationId: String, activeReplyIds: List<String>) =
        messages.resolveDanglingStreams(conversationId, MessageStatus.STOPPED.toStorage(), activeReplyIds)

    suspend fun stopDanglingReply(id: String) = messages.stopDanglingReply(id)

    /**
     * 删除一条消息 —— **连同它的整棵子树**。
     *
     * 下游都是基于它生成的，留着一个"没有前文的下文"没有意义。
     * 删完若父节点下再没有 active 的兄弟，让最后一个兄弟接管，
     * 免得路径断在半途、后面全部不显示。
     */
    suspend fun deleteMessage(messageId: String) {
        var removedIds: Set<String> = emptySet()
        assets.withAttachmentCleanup { files ->
            val node = messages.findById(messageId) ?: return@withAttachmentCleanup
            val all = messages.getAllFor(node.conversationId)
            val subtree = MessageTree.subtreeIds(all, messageId).toHashSet()
            removedIds = subtree
            val (removed, remaining) = all.partition { it.id in subtree }
            files.deletedMessages += subtree
            subtree.chunked(900).forEach { messages.deleteByIds(it) }
            files.released += removed.flatMap { it.storedPaths() }
            if (files.released.isNotEmpty()) {
                attachmentRefs.clear(node.conversationId)
                attachmentRefs.registerAttachmentPaths(node.conversationId, remaining.flatMap { it.storedPaths() }.toSet())
            }
            val siblings = remaining.filter { it.parentId == node.parentId }
            if (siblings.isNotEmpty() && siblings.none { it.active }) {
                MessageTree.lastSibling(remaining, node.parentId)?.let {
                    messages.activate(it.id, node.conversationId, node.parentId)
                }
            }
        }
        if (removedIds.isNotEmpty()) withContext(NonCancellable) {
            val container = (context.applicationContext as? com.simplechat.app.App)?.container
            // Room 事务已提交。与提案入队共用便签锁，覆盖删除与回包同时发生的情况。
            try {
                (stickyNoteStore ?: container?.stickyNoteStore)?.removeProposalsForMessages(removedIds)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("ChatMessageWriter", "Could not remove pending note proposals", error)
            }
            container?.imageGenerationController?.deleteByMessageIds(removedIds)
        }
    }

    /**
     * 在 [parentId] 下追加一个新版本并立即激活它。
     *
     * 「重新生成」与「编辑」都走这里。旧版本**连同它的子树**原样留着 ——
     * 这就是"分支"：切回去的时候，旧分支的下游也一起回来。
     */
    suspend fun addActiveVariant(
        conversationId: String,
        parentId: String,
        role: MessageRole,
        content: String,
        attachments: List<Attachment>,
        reasoning: String?,
        status: MessageStatus,
        ttftMs: Long?,
        tps: Float?,
        thinkingMs: Long?,
        timeline: List<ReplyBlock>,
    ): ChatMessage = assets.withAttachmentCleanup { files ->
        // 仅编辑助手正文时保留该轮的本地引用与记忆变动回执（以纯回执载体块形式保存，正文仍以新 content 为准）。
        val preservedTimeline = when {
            timeline.isNotEmpty() -> timeline
            role == MessageRole.ASSISTANT -> {
                val previousTimeline = messages.findActiveAssistantTimeline(conversationId, parentId)
                val previousBlocks = ReplyBlocks.decode(previousTimeline)
                val refs = localReferences(previousBlocks)
                val mutations = memoryMutations(previousBlocks)
                if (refs.isEmpty() && mutations.isEmpty()) emptyList()
                else listOf(ReplyBlock.Text("", localReferences = refs, memoryMutations = mutations))
            }
            else -> emptyList()
        }
        val entity = addSibling(
            conversationId = conversationId,
            parentId = parentId,
            role = role,
            content = content,
            attachments = assets.offload(attachments, files.created),
            reasoning = reasoning,
            status = status,
        )
        messages.finish(
            id = entity.id,
            content = entity.content,
            reasoning = entity.reasoning,
            status = status.toStorage(),
            error = null,
            ttftMs = ttftMs,
            tps = tps,
            thinkingMs = thinkingMs,
            timeline = ReplyBlocks.encode(preservedTimeline),
            stopReason = null,
        )
        toUiWithCounts(conversationId, messages.findById(entity.id)!!)
    }

    /** 写入一条端到端实时语音通话的助手消息，挂在对应用户消息（或当前末尾）下。 */
    suspend fun appendRealtimeAssistantMessage(
        conversationId: String,
        parentId: String?,
        content: String,
        status: MessageStatus,
        model: String,
    ): ChatMessage {
        val result = db.withTransaction {
            val resolvedParent = parentId
                ?.takeIf { it.isNotEmpty() && messages.findById(it) != null }
                ?: branches.tailId(conversationId)
            val entity = addSibling(
                conversationId = conversationId,
                parentId = resolvedParent,
                role = MessageRole.ASSISTANT,
                content = content,
                status = status,
                model = model,
            )
            touchConversation(conversationId)
            conversations.setReplyUnseen(conversationId, false)
            toUiWithCounts(conversationId, entity)
        }
        searchIndexer.request()
        return result
    }

    /** 原地更新一条实时语音通话落库消息（同 providerId 的重复或补全事件不重复插入）。 */
    suspend fun updateRealtimeMessage(
        conversationId: String,
        messageId: String,
        content: String,
        status: MessageStatus,
    ): ChatMessage? {
        val updated = db.withTransaction {
            val existing = messages.findById(messageId) ?: return@withTransaction null
            if (existing.conversationId != conversationId) return@withTransaction null
            messages.finish(
                id = existing.id,
                content = content,
                reasoning = existing.reasoning,
                status = status.toStorage(),
                error = null,
                ttftMs = existing.ttftMs,
                tps = existing.tps,
                thinkingMs = existing.thinkingMs,
                timeline = existing.timeline,
                stopReason = existing.stopReason,
            )
            touchConversation(conversationId)
            toUiWithCounts(conversationId, messages.findById(existing.id)!!)
        }
        if (updated != null) searchIndexer.request()
        return updated
    }
}
