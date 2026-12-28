package com.simplechat.app.data

import android.database.sqlite.SQLiteBlobTooBigException
import androidx.room.withTransaction
import com.simplechat.app.R
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.db.MessageEntity
import com.simplechat.app.db.MessageTree
import com.simplechat.app.net.LocalReference
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.ReplyBlocks
import com.simplechat.app.chat.MessageRole
import com.simplechat.app.chat.ChatMessage
import com.simplechat.app.chat.legacyConversationCitations
import com.simplechat.app.chat.localCitationTitleMatches
import com.simplechat.app.chat.localReferences
import com.simplechat.app.chat.thinkingSeconds
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class ChatBranches(
    private val db: AppDatabase,
    private val personal: PersonalBackup?,
    private val branchLabelStore: BranchLabelStore?,
    private val presetStore: ChatPresetStore,
) {
    private val conversations = db.conversationDao()
    private val messages = db.messageDao()
    private val compactionDao = db.compactionDao()
    private val messageDigests = db.messageDigestDao()
    private val attachmentRefs = db.attachmentRefDao()

    /**
     * 把活跃路径上到 [fromMessageId] 为止的那一段，复制成一个**独立的新会话**。
     *
     * **原会话一个字节都不动** —— 这是这个功能的全部意义。
     *
     * - 只复制**当前选中的那一版**，不搬兄弟版本；新会话里全是单版本
     * - 消息 id 全部重挂（沿用旧 id 会撞主键），`parentId` 重新串成一条新链
     * - 会话级设置（模式 / Provider / 模型 / 系统提示词 / 挂载的预设）一并复制
     * - 落入分叉路径内的压缩摘要随新消息 id 重映射一并复制（分叉点之后或其他分支的摘要自动跳过）
     * - 消息**保留原始 `createdAt`**：它记录的是"这些话什么时候写的"，
     *   重盖时间戳会让历史失真（树序本来也不依赖时间）
     *
     * @return 新会话 id；目标不在活跃路径上时返回 null
     */
    suspend fun forkConversation(
        fromMessageId: String,
        settledReplies: Map<String, ChatMessage>,
    ): String? = copyPath(fromMessageId, settledReplies)?.conversationId

    internal data class AdventureForkResult(
        val conversationId: String,
        val oldToNewMessageIds: Map<String, String>,
    )

    suspend fun forkAdventureBranch(
        sourceConversationId: String,
        fromMessageId: String,
        settledReplies: Map<String, ChatMessage>,
        title: String,
    ): AdventureForkResult? = copyPath(fromMessageId, settledReplies, sourceConversationId, title)

    private suspend fun copyPath(
        fromMessageId: String,
        settledReplies: Map<String, ChatMessage>,
        adventureSourceId: String? = null,
        title: String = "",
    ): AdventureForkResult? {
        var originId: String? = null
        val adventureBranch = adventureSourceId != null
        val result = db.withTransaction {
            val source = messages.findById(fromMessageId) ?: return@withTransaction null
            val origin = conversations.findById(source.conversationId) ?: return@withTransaction null
            if (adventureBranch && (origin.id != adventureSourceId || !origin.fictionalChat ||
                    origin.adventureState !in setOf("active", "ended", "returned"))
            ) return@withTransaction null
            originId = origin.id

            val path = MessageTree.pathTo(messages.getAllFor(source.conversationId), fromMessageId)
            if (path.isEmpty()) return@withTransaction null

            val now = System.currentTimeMillis()
            val forkedId = UUID.randomUUID().toString()

            conversations.upsert(
                ConversationEntity(
                    id = forkedId,
                    title = if (adventureBranch) title.trim().ifBlank { origin.title } else forkedTitle(origin.title),
                    mode = origin.mode,
                    imageChat = origin.imageChat,
                    fictionalChat = origin.fictionalChat,
                    adventureState = if (adventureBranch) "active" else origin.adventureState,
                    provider = origin.provider,
                    model = origin.model,
                    systemPrompt = origin.systemPrompt,
                    pinned = false,
                    pinnedAt = null,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            val forkPath = path.map { row ->
                val reply = settledReplies[row.id] ?: return@map row
                row.copy(
                    content = reply.content,
                    reasoning = reply.reasoning,
                    status = reply.status.toStorage(),
                    errorMessage = reply.errorMessage,
                    thinkingMs = reply.reasoningSeconds?.let { seconds ->
                        // Loaded messages truncate milliseconds; live replies round them for display.
                        row.thinkingMs?.takeIf { it / 1000 == seconds || thinkingSeconds(it) == seconds }
                            ?: seconds * 1000
                    },
                    ttftMs = reply.ttftMs,
                    tps = reply.tps,
                    timeline = ReplyBlocks.encode(reply.timeline),
                    stopReason = reply.stopReason,
                )
            }
            val forked = MessageTree.forkMessages(forkPath, conversationId = forkedId) {
                UUID.randomUUID().toString()
            }.map { entity ->
                val cleanedTimeline = stripMemoryMutationsForFork(entity.timeline)
                if (cleanedTimeline == entity.timeline) entity else entity.copy(timeline = cleanedTimeline)
            }
            messages.upsertAll(forked)
            attachmentRefs.registerAttachmentPaths(forkedId, forked.flatMap { it.storedPaths() }.toSet())
            presetStore.writePresetLinks(forkedId, presetStore.getEnabledPresetIds(origin.id))
            val oldToNew = forkPath.zip(forked).associate { (old, new) -> old.id to new.id }
            forkCompactions(
                compactions = compactionDao.getFor(origin.id),
                newConversationId = forkedId,
                oldToNewMessageId = oldToNew,
            ) { UUID.randomUUID().toString() }.forEach { compactionDao.upsert(it) }
            val forkedDigests = forkMessageDigests(
                digests = messageDigests.getForConversation(origin.id),
                newConversationId = forkedId,
                oldToNewMessageId = oldToNew,
            )
            if (forkedDigests.isNotEmpty()) {
                messageDigests.upsertAll(forkedDigests)
            }

            // Commit the fork only after its memory preference is safely stored.
            personal?.inheritConversationPause(origin.id, forkedId)
            AdventureForkResult(forkedId, oldToNew)
        } ?: return null

        val sourceId = originId
        if (sourceId != null && branchLabelStore != null) {
            val newId = result.conversationId
            if (adventureBranch) branchLabelStore.modelLockFor(sourceId)?.let {
                branchLabelStore.setConversationModelLock(newId, it.profileId, it.modelId)
            }
            copyConversationOverridesForFork(
                originConversationId = sourceId,
                forkedConversationId = newId,
                getContextCap = branchLabelStore::contextCapFor,
                getCompactionMode = branchLabelStore::compactionModeFor,
                setContextCap = branchLabelStore::setConversationContextCap,
                setCompactionMode = branchLabelStore::setConversationCompactionMode,
                immersiveRoleplaySince = branchLabelStore::immersiveRoleplaySince,
                enableImmersiveRoleplay = branchLabelStore::enableImmersiveRoleplay,
            )
        }
        return result
    }

    /**
     * 副本标题后缀。把已有的后缀剥掉，免得"副本的副本"一路叠下去。
     * 中英两种后缀都要认 —— 会话可能建于另一种界面语言下。
     */
    private val forkSuffix = Regex("(（副本( \\d+)?）|\\(copy( \\d+)?\\))$")

    /**
     * 副本标题：`原标题（副本）`；同名已存在则 `（副本 2）`、`（副本 3）`…
     *
     * 会话列表靠标题区分，重名会让人根本认不出哪个是刚分出来的。
     * 后缀随界面语言取（`conversation_fork_suffix*`）。
     */
    private suspend fun forkedTitle(title: String): String {
        val base = title.replace(forkSuffix, "").ifBlank { title }
        // 与导入的"同名新命名"共用一套编号规则（`uniqueCopyTitle`，纯函数有单测）
        return uniqueCopyTitle(
            title = base,
            taken = conversations.allTitles().toHashSet(),
            suffix = Res.get(R.string.conversation_fork_suffix),
            suffixN = { n -> Res.get(R.string.conversation_fork_suffix_n, n) },
        )
    }

    // ── 消息（树）─────────────────────────────────────────
    //
    // 一切以 `parentId` 为准，不再有"第几位"。当前对话 =
    // `MessageTree.activePath(all)` 走出来的那条路径。

    /** 当前对话：从根沿 active 走到底。 */
    suspend fun loadActivePath(conversationId: String): List<ChatMessage> {
        val pathRows = messages.pathRows(conversationId)
        if (pathRows.isEmpty()) return emptyList()
        val activeIds = MessageTree.activeIds(pathRows)
        if (activeIds.isEmpty()) return emptyList()
        val counts = MessageTree.siblingCountsOf(pathRows.map { it.parentId })
        val rawEntities = if (activeIds.size < pathRows.size) {
            loadMessagesByIdsSafely(activeIds)
        } else {
            loadMessagesSafely(conversationId)
        }
        /*
         * 映射与字符计数预热放到后台线程：
         * `toUi()` 要解 timeline / attachments 两段 JSON 并构造字符串；同时顺手预热
         * `ChatMessage` 的懒字符计数，让切会话首帧主线程的 `baseContextMetrics` 降至 O(1)。
         */
        val loaded = withContext(Dispatchers.Default) {
            val byId = rawEntities.associateBy { it.id }
            activeIds.mapNotNull { id ->
                val entity = byId[id] ?: return@mapNotNull null
                entity.toUi().copy(variantCount = counts[entity.parentId] ?: 1).also { ui ->
                    ui.contentTokenCounts
                    if (ui.attachments.isNotEmpty()) {
                        ui.allAttachmentTokensFor(com.simplechat.app.net.TokenizerFamily.DEEPSEEK)
                    }
                }
            }
        }
        val needsLegacyResolution = loaded.any { message ->
            message.role == MessageRole.ASSISTANT &&
                message.content.contains("会话") &&
                localReferences(message.timeline).isEmpty()
        }
        if (!needsLegacyResolution) return loaded
        // Older replies stored conversation citations as plain text without source receipts.
        // Resolve only the explicitly cited IDs off the main thread, caching lookups to avoid N+1 repeats.
        return withContext(Dispatchers.IO) {
            val messageCache = HashMap<String, MessageEntity?>()
            val conversationCache = HashMap<String, ConversationEntity?>()
            loaded.map { message ->
                if (message.role != MessageRole.ASSISTANT || !message.content.contains("会话")) return@map message
                if (localReferences(message.timeline).isNotEmpty()) return@map message
                val restored = legacyConversationCitations(message.content).mapNotNull { (title, id) ->
                    val row = messageCache.getOrPut(id) { messages.findById(id) } ?: return@mapNotNull null
                    if (row.conversationId == conversationId || row.excluded || row.status !in setOf("DONE", "STOPPED")) return@mapNotNull null
                    val conversation = conversationCache.getOrPut(row.conversationId) {
                        conversations.findById(row.conversationId)
                    } ?: return@mapNotNull null
                    if (conversation.fictionalChat) return@mapNotNull null
                    if (!localCitationTitleMatches(conversation.title, title)) return@mapNotNull null
                    LocalReference("conversation", id, conversation.title, row.content.take(1100), row.conversationId)
                }.distinctBy { it.id }
                if (restored.isEmpty()) message else message.copy(
                    timeline = message.timeline + ReplyBlock.Text("", localReferences = restored),
                )
            }
        }
    }

    private suspend fun loadMessagesByIdsSafely(ids: List<String>): List<MessageEntity> {
        val result = ArrayList<MessageEntity>(ids.size)
        for (chunk in ids.chunked(500)) {
            val loaded = runCatching { messages.findByIds(chunk) }
                .getOrElse { error ->
                    if (error !is SQLiteBlobTooBigException) throw error
                    messages.findByIdsCapped(chunk, CappedAttachmentsChars)
                }
            result.addAll(loaded)
        }
        return result
    }

    /**
     * 读一个会话的全部消息，**带超大行的兜底**。
     *
     * Android 的 `CursorWindow` 是 2MB：某一条消息的附件列（图片 base64）超过它，
     * 整条 SQL 就抛 `SQLiteBlobTooBigException`，那个会话从列表点进去直接闪退 ——
     * 一次导入几万条历史之后，这种行必然存在。
     *
     * 兜底策略：整行读不了就退到"截断附件"的查询。牺牲的只是那一条消息的图片，
     * 正文、思考、时间线都还在，而且会话能打开。
     */
    private suspend fun loadMessagesSafely(conversationId: String): List<MessageEntity> =
        runCatching { messages.getAllFor(conversationId) }
            .getOrElse { error ->
                if (error !is SQLiteBlobTooBigException) throw error
                messages.getAllForCapped(conversationId, CappedAttachmentsChars)
            }

    /** 路径末尾节点 id；空会话返回 [MessageEntity.ROOT_PARENT]。 */
    suspend fun tailId(conversationId: String): String =
        MessageTree.activeTailId(messages.pathRows(conversationId))

    /** 切到某个版本。同一个父亲下只有它会 `active = 1`。 */
    suspend fun activateVariant(messageId: String, conversationId: String, parentId: String) =
        messages.activate(messageId, conversationId, parentId)

    suspend fun revealMessage(conversationId: String, messageId: String) = db.withTransaction {
        val changes = MessageTree.branchesToActivate(messages.pathRows(conversationId), messageId)
        for (row in changes) messages.activate(row.id, conversationId, row.parentId)
    }

    /** 迷你分支树用：加载当前会话全部节点（含所有分支）的轻量预览行。 */
    suspend fun loadBranchTreeRows(conversationId: String): List<com.simplechat.app.db.BranchTreeRow> =
        messages.branchTreeRows(conversationId)

    /** 迷你分支树用：加载当前会话已持久化的助手消息口语摘要（`messageId -> spokenSummary`）。 */
    suspend fun loadBranchTreeDigests(conversationId: String): Map<String, String> = withContext(Dispatchers.IO) {
        messageDigests.getForConversation(conversationId).associate { it.messageId to it.spokenSummary }
    }

    /** 某个父亲下、指定版本号对应的消息 id（切版本时用）。 */
    suspend fun messageIdAt(
        conversationId: String,
        parentId: String,
        variantIndex: Int,
    ): String? = messages.findVariantId(conversationId, parentId, variantIndex)

    /** 串行读取某个父亲下当前激活的版本。 */
    suspend fun activeMessageAt(conversationId: String, parentId: String): ChatMessage? {
        // 精准单行索引查询 + 超大行截断兜底，避免全量加载整会话。
        val node = runCatching { messages.findActiveChild(conversationId, parentId) }
            .getOrElse { error ->
                if (error !is SQLiteBlobTooBigException) throw error
                messages.findActiveChildCapped(conversationId, parentId, CappedAttachmentsChars)
            } ?: return null
        val count = messages.countSiblings(conversationId, parentId).coerceAtLeast(1)
        return node.toUi().copy(variantCount = count)
    }
}
