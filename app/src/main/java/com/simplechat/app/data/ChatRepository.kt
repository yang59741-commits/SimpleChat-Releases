package com.simplechat.app.data

import android.content.Context
import android.util.Base64
import android.database.sqlite.SQLiteBlobTooBigException
import androidx.room.withTransaction
import com.simplechat.app.R
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.AttachmentRefEntity
import com.simplechat.app.db.CompactionEntity
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.db.ConversationPresetEntity
import com.simplechat.app.db.ConversationSearchHit
import com.simplechat.app.db.MessageEntity
import com.simplechat.app.db.MessageTree
import com.simplechat.app.db.PresetEntity
import com.simplechat.app.data.import.ExternalBackup
import com.simplechat.app.data.archive.ChatArchive
import com.simplechat.app.data.archive.ArchiveEncryption
import com.simplechat.app.data.archive.StreamingChatArchive
import com.simplechat.app.media.SilentSpeechCondenser
import com.simplechat.app.media.SpeechCondenseCache
import com.simplechat.app.media.SpeechTableSummaryCache
import com.simplechat.app.net.ChatUploads
import com.simplechat.app.net.LocalReference
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.ReplyBlocks
import com.simplechat.app.ui.chat.ConversationMode
import java.io.File
import com.simplechat.app.ui.chat.MessageRole
import com.simplechat.app.ui.chat.MessageStatus
import com.simplechat.app.ui.chat.Preset
import com.simplechat.app.ui.chat.UiMessage
import com.simplechat.app.ui.chat.legacyConversationCitations
import com.simplechat.app.ui.chat.localCitationTitleMatches
import com.simplechat.app.ui.chat.localReferences
import com.simplechat.app.ui.chat.memoryMutations
import com.simplechat.app.ui.chat.thinkingSeconds
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.map

/**
 * 会话与消息的持久化门面。
 *
 * 两条通道刻意分开：
 * - **列表页**走 Room 的 `Flow`，天然响应式（重命名 / 置顶 / 删除立刻反映）。
 * - **对话流**以内存中的 `SnapshotStateList` 为准，按 §4.4 的策略**节流 checkpoint 落库**。
 *   若让每个 token 都回写 Room，一次 2000 字回复就是 2000 次磁盘事务。
 */
class ChatRepository(
    private val db: AppDatabase,
    private val context: Context,
    /** 长期记忆与打卡数据进出备份；null = 只备份会话（测试里用）。 */
    private val personal: PersonalBackup? = null,
    private val tableSummaryCache: SpeechTableSummaryCache = SpeechTableSummaryCache.default(context) { id ->
        db.messageDao().findExistingId(id) != null
    },
    internal val semanticIndexer: com.simplechat.app.embedding.SemanticIndexer? = null,
    private val branchLabelStore: BranchLabelStore? = null,
    private val condenseCache: SpeechCondenseCache = SpeechCondenseCache.default(context) { id ->
        db.messageDao().findExistingId(id) != null
    },
    private val speechCondenser: SilentSpeechCondenser? = null,
    private val stickyNoteStore: com.simplechat.app.notes.StickyNoteStore? = null,
) {

    private val conversations = db.conversationDao()
    private val messages = db.messageDao()
    private val presets = db.presetDao()
    private val conversationPresets = db.conversationPresetDao()
    private val compactionDao = db.compactionDao()
    private val messageDigests = db.messageDigestDao()
    private val drafts = db.draftDao()
    internal val draftStore = ChatDraftStore(db, context)
    private val attachmentRefs = db.attachmentRefDao()
    // External import can stage image files before the corresponding Room transaction begins.
    private val stagedImportLock = Mutex()

    internal suspend fun cleanOrphanAttachments() = stagedImportLock.withLock {
        val candidates = withContext(Dispatchers.IO) { AttachmentFiles.ownedFileNames(context) }
        deleteUnreferencedFiles(candidates)
    }

    // ── 会话列表 ──────────────────────────────────────────

    fun observeDraftConversationIds(): Flow<List<String>> = drafts.observeConversationIds()

    fun observeUnseenReplyIds(): Flow<List<String>> = conversations.observeUnseenReplyIds()
    suspend fun setReplyUnseen(id: String, unseen: Boolean) = conversations.setReplyUnseen(id, unseen)

    fun observeConversations(): Flow<List<ConversationEntity>> = conversations.observeAll()

    fun observeConversationIds(): Flow<List<String>> = conversations.observeAllIds()

    /**
     * 观察**单个会话**。
     *
     * 存在的理由只有一个：让「标题」有唯一真相。
     * 顶栏、抽屉、对话设置里的名称框都从这一列读，谁改了都从库流回来。
     */
    fun observeConversation(id: String): Flow<ConversationEntity?> = conversations.observeById(id)

    /** 全文搜索：融合精确子串匹配 + FTS4 BM25 + 云端 Int8 语义向量（RRF）。 */
    fun searchConversations(query: String): Flow<List<ConversationSearchHit>> =
        searchProgress(query).map { it.hits }

    internal fun searchProgress(query: String): Flow<HistorySearchResult> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return kotlinx.coroutines.flow.flowOf(HistorySearchResult())
        val hybridFlow = kotlinx.coroutines.flow.flow {
            emit(HistorySearchResult(trimmed, HistorySearchPhase.LEXICAL))
            val fts = runCatching { conversationSearch.searchForUi(trimmed) }.getOrDefault(emptyList())
            if (semanticIndexer != null && trimmed.length >= 2) {
                emit(HistorySearchResult(trimmed, HistorySearchPhase.SEMANTIC, fts))
                kotlinx.coroutines.delay(260)
                val hybrid = runCatching { conversationSearch.searchSemanticForUi(trimmed, fts) }.getOrDefault(fts)
                val semanticIds = hybrid.mapTo(mutableSetOf()) { it.conversation.id } - fts.map { it.conversation.id }.toSet()
                emit(HistorySearchResult(trimmed, hits = hybrid, semanticIds = semanticIds))
            } else {
                emit(HistorySearchResult(trimmed, hits = fts))
            }
        }
        return kotlinx.coroutines.flow.combine(conversations.search(trimmed), hybridFlow) { exact, recalled ->
            recalled.copy(
                hits = ConversationSearch.mergeUiHits(exact, recalled.hits),
                semanticIds = recalled.semanticIds - exact.map { it.conversation.id }.toSet(),
            )
        }
    }

    /** 全文索引维护；触发器记账、它在后台切词。 */
    val searchIndexer = SearchIndexer(db)
    private val conversationSearch = ConversationSearch(db, searchIndexer, semanticIndexer)

    /**
     * 跨会话检索。调用方必须先确认本轮允许读取其他会话。
     * [since] / [until] 为毫秒时间戳（含端点），限定命中消息的时间。
     */
    suspend fun searchLinkedConversations(
        currentConversationId: String,
        query: String,
        since: Long? = null,
        until: Long? = null,
    ): String = conversationSearch.search(currentConversationId, query, since, until)

    /** 最近的其他会话（标题 + 日期 + 摘要与关键词）。调用方必须先确认本轮允许读取其他会话。 */
    suspend fun recentConversationDirectory(currentConversationId: String): String = withContext(Dispatchers.IO) {
        val rows = conversations.linkedRecentConversations(currentConversationId, ConversationDirectory.LIMIT)
        if (rows.isEmpty()) return@withContext ""
        val summaries = db.summaryDao().findAll(rows.map { it.id }).associateBy { it.conversationId }
        ConversationDirectory.block(rows, summaries)
    }

    suspend fun readLinkedConversation(
        currentConversationId: String,
        conversationId: String,
        query: String,
        aroundMessageId: String? = null,
        beforeMessageId: String? = null,
        aliasOf: ((com.simplechat.app.db.LinkedMessageRow) -> String)? = null,
        view: String = com.simplechat.app.net.HistoryReadQuery.VIEW_FULL,
    ): String = conversationSearch.read(
        currentId = currentConversationId,
        conversationId = conversationId,
        query = query,
        aroundMessageId = aroundMessageId,
        beforeMessageId = beforeMessageId,
        aliasOf = aliasOf,
        view = view,
    )

    /** 语音后台口语精简完成后同步镜像持久化到 `message_digests`（以当前落库正文 SHA-256 为锚防陈旧）。 */
    suspend fun saveMessageDigestFromSpeech(messageId: String, segments: List<String>) = withContext(Dispatchers.IO) {
        val summary = MessageDigests.joinSegments(segments)
        if (messageId.isBlank() || summary.isEmpty()) return@withContext
        db.withTransaction {
            val msg = messages.findById(messageId) ?: return@withTransaction
            if (msg.role != "assistant" || msg.status !in setOf("DONE", "STOPPED")) return@withTransaction
            messageDigests.upsert(
                com.simplechat.app.db.MessageDigestEntity(
                    messageId = msg.id,
                    conversationId = msg.conversationId,
                    contentHash = MessageDigests.contentHash(msg.content),
                    spokenSummary = summary,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    // ── 会话摘要 ──────────────────────────────────────────

    suspend fun conversationSummary(conversationId: String): com.simplechat.app.db.ConversationSummaryEntity? =
        withContext(Dispatchers.IO) { db.summaryDao().find(conversationId) }

    suspend fun saveConversationSummary(summary: com.simplechat.app.db.ConversationSummaryEntity) = withContext(Dispatchers.IO) {
        // The conversation may have been deleted while the summary was being written.
        if (conversations.findExistingId(summary.conversationId) == null) return@withContext
        db.summaryDao().upsert(summary)
        searchIndexer.request()
        semanticIndexer?.request()
    }

    /** 自上次摘要以来更新过的其他会话（最近的在前），供顺手补摘要。 */
    suspend fun staleSummaryCandidates(exceptId: String, limit: Int): List<String> =
        withContext(Dispatchers.IO) { db.summaryDao().stale(exceptId, limit).map { it.id } }

    /** 会话活动路径上的可读消息（与跨会话检索看到的一致），供生成摘要。 */
    suspend fun summaryMaterial(conversationId: String): Pair<String, List<com.simplechat.app.db.LinkedMessageRow>>? =
        withContext(Dispatchers.IO) {
            val header = conversations.linkedHeader(conversationId) ?: return@withContext null
            header.title to ConversationLookup.activeEvidence(messages.linkedMessageRows(conversationId, ""))
        }

    fun observePresets(): Flow<List<Preset>> = presets.observeAll().map { list -> list.map { it.toUi() } }

    suspend fun createConversation(
        mode: ConversationMode,
        provider: String,
        model: String,
        systemPrompt: String? = null,
        enabledPresetIds: List<String> = emptyList(),
        title: String = Res.get(R.string.conversation_default_title),
        pauseMemory: (suspend (String) -> Unit)? = null,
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
        writePresetLinks(id, enabledPresetIds)
        pauseMemory?.invoke(id)
        id
    }

    /**
     * 写入会话级设置：补充提示词 + 挂载的预设。
     *
     * ⚠️ 这两项**属于会话，不属于全局设置**。先前只在建会话那一刻写一次，
     * 之后在 ⚙ 面板里改了就不作数 —— 切走再切回来会退回旧值，
     * 预设更是从来没被写进去过（`openConversation` 也从不读它）。
     */
    suspend fun setConversationSettings(
        conversationId: String,
        systemPrompt: String,
        enabledPresetIds: List<String>,
    ) = db.withTransaction {
        conversations.setSystemPrompt(
            conversationId,
            systemPrompt.trim().takeIf { it.isNotBlank() },
        )
        writePresetLinks(conversationId, enabledPresetIds)
    }

    /** 该会话挂载的预设 id，按拼接顺序。 */
    suspend fun getEnabledPresetIds(conversationId: String): List<String> =
        conversationPresets.getFor(conversationId)
            .filter { it.enabled }
            .map { it.presetId }

    /** 预设挂载关系：**先清后写**，`sortOrder` 即拼接顺序。 */
    private suspend fun writePresetLinks(conversationId: String, presetIds: List<String>) {
        conversationPresets.clear(conversationId)
        if (presetIds.isEmpty()) return
        conversationPresets.upsertAll(
            presetIds.mapIndexed { index, presetId ->
                ConversationPresetEntity(
                    conversationId = conversationId,
                    presetId = presetId,
                    sortOrder = index,
                    enabled = true,
                )
            },
        )
    }

    suspend fun findConversation(id: String): ConversationEntity? = conversations.findById(id)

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

    suspend fun deleteConversations(ids: List<String>) {
        /*
         * 落盘图片的路径从**引用表**查，不读 `messages.attachments` ——
         * 那一列是几兆的大 JSON，读它必然撞 `CursorWindow` 的 2MB 上限
         * （实测「删除所有历史对话」就是这么失败的：
         * `Row too big to fit into CursorWindow requiredPos=954`）。
         */
        withAttachmentCleanup { files ->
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
                removePausedMemoryConversations(ids, container)
                removeStickyNoteProposals(ids, container)
            }
        }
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

    private class AttachmentChanges {
        val released = mutableSetOf<String>()
        val created = mutableSetOf<String>()
        val deletedMessages = mutableSetOf<String>()
    }

    private suspend fun <T> withAttachmentCleanup(write: suspend (AttachmentChanges) -> T): T {
        val files = AttachmentChanges()
        val result = try {
            db.withTransaction { write(files) }
        } catch (error: Throwable) {
            // 事务回滚不能撤销本批已写入文件系统的图片。
            deleteUnreferencedFiles(files.created)
            throw error
        }
        if (files.deletedMessages.isNotEmpty()) {
            withContext(NonCancellable) {
                speechCondenser?.let { files.deletedMessages.forEach(it::cancelRequests) }
                tableSummaryCache.removeMessages(files.deletedMessages)
                condenseCache.removeMessages(files.deletedMessages)
            }
        }
        deleteUnreferencedFiles(files.released)
        return result
    }

    private suspend fun deleteUnreferencedFiles(candidates: Set<String>) {
        if (candidates.isEmpty()) return
        withContext(NonCancellable + Dispatchers.IO) {
            // 业务事务已提交；复查和删文件共用一个写事务，避免并发分叉在两步之间登记。
            try {
                db.withTransaction {
                    candidates.chunked(900).forEach { paths ->
                        val referenced = attachmentRefs.sharedPaths(paths).toHashSet()
                        paths.filterNot(referenced::contains).forEach { AttachmentFiles.delete(context, it) }
                    }
                }
            } catch (error: android.database.sqlite.SQLiteException) {
                // 已提交的导入不能因为事后文件清理失败而被当成写入失败再执行一次。
                android.util.Log.w(ImportLogTag, "无法清理已无引用的附件", error)
            }
        }
    }

    private fun MessageEntity.storedPaths(): List<String> =
        Attachments.decode(attachments).mapNotNull { it.path }.distinct()

    private suspend fun registerAttachmentPaths(id: String, paths: Collection<String>) {
        if (paths.isNotEmpty()) attachmentRefs.upsertAll(paths.map { AttachmentRefEntity(it, id) })
    }

    /** 在序列化消息前落盘，避免大批图片或直传原件反复转成整条 JSON、撑满数据库单行。 */
    private suspend fun List<Attachment>.offloaded(created: MutableSet<String>): List<Attachment> {
        if (none { it.isBinary && (!it.isStored || OriginalDraftFiles.owns(it)) }) return this
        return map { attachment ->
            if (OriginalDraftFiles.owns(attachment)) {
                val stored = OriginalDraftFiles.copy(context, attachment, toDraft = false)
                created.add(checkNotNull(stored.path))
                return@map stored
            }
            if (!attachment.isBinary || attachment.isStored) return@map attachment
            if (attachment.isOriginal) {
                if (!OriginalFileImport.supportedMime(attachment.mime)) throw AppTextException(R.string.chat_original_unreadable)
                if (attachment.sizeBytes > OriginalFileImport.MAX_BYTES) throw AppTextException(R.string.chat_original_too_large)
            }
            val bytes = try {
                Base64.decode(attachment.data, Base64.NO_WRAP)
            } catch (error: IllegalArgumentException) {
                if (attachment.isOriginal) throw AppTextException(R.string.chat_original_unreadable)
                return@map attachment
            }
            if (attachment.isOriginal) {
                if (!OriginalFileImport.matchesHeader(bytes, attachment.mime)) {
                    throw AppTextException(R.string.chat_original_unreadable)
                }
                if (bytes.size > OriginalFileImport.MAX_BYTES) throw AppTextException(R.string.chat_original_too_large)
            }
            val stored = AttachmentFiles.saveStream(context, bytes.inputStream(), attachment.mime)
            created.add(stored)
            attachment.copy(data = "", path = stored, byteCount = if (attachment.isOriginal) bytes.size else 0)
        }
    }

    suspend fun touchConversation(id: String) = conversations.touch(id, System.currentTimeMillis())

    // ── 会话分叉：「从这里新建对话」（§21）──────────────────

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
        settledReplies: Map<String, UiMessage> = emptyMap(),
    ): String? {
        var originId: String? = null
        val newId = db.withTransaction {
            val source = messages.findById(fromMessageId) ?: return@withTransaction null
            val origin = conversations.findById(source.conversationId) ?: return@withTransaction null
            originId = origin.id

            val path = MessageTree.pathTo(messages.getAllFor(source.conversationId), fromMessageId)
            if (path.isEmpty()) return@withTransaction null

            val now = System.currentTimeMillis()
            val forkedId = UUID.randomUUID().toString()

            conversations.upsert(
                ConversationEntity(
                    id = forkedId,
                    title = forkedTitle(origin.title),
                    mode = origin.mode,
                    imageChat = origin.imageChat,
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
            registerAttachmentPaths(forkedId, forked.flatMap { it.storedPaths() }.toSet())
            writePresetLinks(forkedId, getEnabledPresetIds(origin.id))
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
            forkedId
        } ?: return null

        val sourceId = originId
        if (sourceId != null && branchLabelStore != null) {
            copyConversationOverridesForFork(
                originConversationId = sourceId,
                forkedConversationId = newId,
                getContextCap = branchLabelStore::contextCapFor,
                getCompactionMode = branchLabelStore::compactionModeFor,
                setContextCap = branchLabelStore::setConversationContextCap,
                setCompactionMode = branchLabelStore::setConversationCompactionMode,
            )
        }
        return newId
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
    suspend fun loadActivePath(conversationId: String): List<UiMessage> {
        val pathRows = messages.pathRows(conversationId)
        if (pathRows.isEmpty()) return emptyList()
        val activeIds = activeIdsFromPathRows(pathRows)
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
         * `UiMessage` 的懒字符计数，让切会话首帧主线程的 `baseContextMetrics` 降至 O(1)。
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
                    if (!localCitationTitleMatches(conversation.title, title)) return@mapNotNull null
                    LocalReference("conversation", id, conversation.title, row.content.take(1100), row.conversationId)
                }.distinctBy { it.id }
                if (restored.isEmpty()) message else message.copy(
                    timeline = message.timeline + ReplyBlock.Text("", localReferences = restored),
                )
            }
        }
    }

    private fun activeIdsFromPathRows(rows: List<com.simplechat.app.db.MessagePathRow>): List<String> {
        val firstActiveByParent = HashMap<String, com.simplechat.app.db.MessagePathRow>(rows.size)
        for (row in rows) {
            if (row.active) firstActiveByParent.putIfAbsent(row.parentId, row)
        }
        val out = ArrayList<String>()
        val visited = HashSet<String>()
        var parentId = MessageEntity.ROOT_PARENT
        while (true) {
            val next = firstActiveByParent[parentId] ?: return out
            if (!visited.add(next.id)) return out
            out.add(next.id)
            parentId = next.id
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
        registerAttachmentPaths(conversationId, entity.storedPaths())
        if (activate) messages.activate(id, conversationId, parentId)
        return try {
            messages.findById(id)!!
        } catch (error: SQLiteBlobTooBigException) {
            if (attachments.none { it.kind == Attachment.Kind.TEXT }) throw error
            throw AppTextException(R.string.chat_documents_too_large).apply { initCause(error) }
        }
    }

    /** 把实体包成 UI 模型，补上兄弟数。 */
    private suspend fun toUiWithCounts(conversationId: String, entity: MessageEntity): UiMessage {
        val count = messages.countSiblings(conversationId, entity.parentId).coerceAtLeast(1)
        return entity.toUi().copy(variantCount = count)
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
        attachments: List<Attachment> = emptyList(),
        fromImagePanel: Boolean = false,
    ): UiMessage =
        withAttachmentCleanup { files ->
            val parentId = tailId(conversationId)
            val entity = addSibling(
                conversationId = conversationId,
                parentId = parentId,
                role = MessageRole.USER,
                content = content,
                attachments = attachments.offloaded(files.created),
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
    internal suspend fun filterUnsyncedImageGenerations(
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

    /** 新建一条 streaming 状态的 assistant，挂在 [parentId] 下。 */
    suspend fun beginAssistantMessage(
        conversationId: String,
        parentId: String,
        model: String? = null,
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

    internal suspend fun hasImageReply(conversationId: String, sourceId: String, replyId: String): Boolean {
        val reply = messages.findById(replyId) ?: return false
        return reply.conversationId == conversationId && reply.parentId == sourceId && reply.role == "assistant"
    }

    internal suspend fun beginImageVariant(
        record: com.simplechat.app.media.ImageGeneration,
        activate: Boolean = true,
    ): String? = db.withTransaction {
        if (!hasImageReply(record.sourceConversationId, record.sourceMessageId, record.resultMessageId)) return@withTransaction null
        addSibling(
            record.sourceConversationId, record.sourceMessageId, MessageRole.ASSISTANT,
            content = "", reasoning = "", status = MessageStatus.STREAMING, activate = activate,
        ).id
    }

    internal suspend fun activateStudioImage(record: com.simplechat.app.media.ImageGeneration): Boolean = db.withTransaction {
        if (!hasImageReply(record.sourceConversationId, record.sourceMessageId, record.resultMessageId)) return@withTransaction false
        // 画室包含所有分支的图片，目标图片的上游也可能尚未选中。
        revealMessage(record.sourceConversationId, record.resultMessageId)
        true
    }

    internal suspend fun studioPromptTimes(conversationId: String): Map<String, Long> =
        messages.studioPromptTimes(conversationId).associate { it.id to it.createdAt }

    /** 流式 checkpoint。调用频率由 ViewModel 控制在 ~1.5s（§4.4）。 */
    suspend fun checkpoint(
        id: String,
        content: String,
        reasoning: String?,
        timeline: List<ReplyBlock> = emptyList(),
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
    suspend fun resumeStreaming(prefix: UiMessage) =
        messages.resumeStreaming(prefix.id, prefix.content, prefix.reasoning, ReplyBlocks.encode(prefix.timeline))

    suspend fun finishMessage(
        id: String,
        content: String,
        reasoning: String?,
        status: MessageStatus,
        errorMessage: String? = null,
        ttftMs: Long? = null,
        tps: Float? = null,
        thinkingMs: Long? = null,
        timeline: List<ReplyBlock> = emptyList(),
        stopReason: String? = null,
        tokensIn: Int? = null,
        tokensOut: Int? = null,
        conversationId: String,
        unseen: Boolean,
    ) {
        db.withTransaction {
            messages.finish(id, content, reasoning, status.toStorage(), errorMessage, ttftMs, tps,
                thinkingMs, ReplyBlocks.encode(timeline), stopReason, tokensIn, tokensOut)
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
    suspend fun resolveDanglingStreams(conversationId: String, activeReplyIds: List<String> = emptyList()) =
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
        withAttachmentCleanup { files ->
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
                registerAttachmentPaths(node.conversationId, remaining.flatMap { it.storedPaths() }.toSet())
            }
            val siblings = remaining.filter { it.parentId == node.parentId }
            if (siblings.isNotEmpty() && siblings.none { it.active }) {
                MessageTree.lastSibling(remaining, node.parentId)?.let {
                    messages.activate(it.id, node.conversationId, node.parentId)
                }
            }
        }
        val imageController = (context.applicationContext as? com.simplechat.app.App)?.container?.imageGenerationController
        if (imageController != null && removedIds.isNotEmpty()) {
            withContext(NonCancellable) { imageController.deleteByMessageIds(removedIds) }
        }
    }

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
        attachments: List<Attachment> = emptyList(),
        reasoning: String? = null,
        status: MessageStatus = MessageStatus.DONE,
        ttftMs: Long? = null,
        tps: Float? = null,
        thinkingMs: Long? = null,
        timeline: List<ReplyBlock> = emptyList(),
    ): UiMessage = withAttachmentCleanup { files ->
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
            attachments = attachments.offloaded(files.created),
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
    ): UiMessage {
        val result = db.withTransaction {
            val resolvedParent = parentId
                ?.takeIf { it.isNotEmpty() && messages.findById(it) != null }
                ?: tailId(conversationId)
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
    ): UiMessage? {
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

    /** 某个父亲下、指定版本号对应的消息 id（切版本时用）。 */
    suspend fun messageIdAt(
        conversationId: String,
        parentId: String,
        variantIndex: Int,
    ): String? = messages.findVariantId(conversationId, parentId, variantIndex)

    /** 串行读取某个父亲下当前激活的版本。 */
    suspend fun activeMessageAt(conversationId: String, parentId: String): UiMessage? {
        // 精准单行索引查询 + 超大行截断兜底，避免全量加载整会话。
        val node = runCatching { messages.findActiveChild(conversationId, parentId) }
            .getOrElse { error ->
                if (error !is SQLiteBlobTooBigException) throw error
                messages.findActiveChildCapped(conversationId, parentId, CappedAttachmentsChars)
            } ?: return null
        val count = messages.countSiblings(conversationId, parentId).coerceAtLeast(1)
        return node.toUi().copy(variantCount = count)
    }

    // ── 预设 ──────────────────────────────────────────────

    /**
     * 让库里的**内置预设**与代码保持一致（每次启动跑一次，很便宜）。
     *
     * 规则（不额外存"种子版本号"，靠时间戳区分）：
     *
     * - 内置预设**不存在** → 插入
     * - 存在且**没被改过**（`createdAt == updatedAt`）→ 用代码里的最新文案覆盖
     * - 存在但**被改过** → 原样不动（用户的手笔优先）
     * - 已下线的旧内置预设（[retiredPresetIds]）且没被改过 → 删掉
     *
     * 于是开发期"改文案"是顺手的：改代码 → 下次启动自动生效，**不用清应用数据**；
     * 而用户在界面上改过的预设不会被覆盖。
     *
     * ⚠️ `createdAt` 必须由 [upsertPreset] 保留 —— 它是这里唯一的"改过没"判据。
     */
    suspend fun reconcileBuiltInPresets() {
        val now = System.currentTimeMillis()
        val existing = presets.getAll().associateBy { it.id }

        builtInPresets().forEachIndexed { index, preset ->
            val row = existing[preset.id]
            // 用户改过就跳过（updatedAt 被界面那条路径推后了）
            if (row != null && row.updatedAt > row.createdAt) return@forEachIndexed
            presets.upsert(
                PresetEntity(
                    id = preset.id,
                    name = preset.name,
                    content = preset.content,
                    sortOrder = index,
                    createdAt = row?.createdAt ?: now,
                    updatedAt = now,
                ),
            )
        }

        // 上一代的内置预设：没被改过就清掉，免得列表里留着一批用不上的条目
        retiredPresetIds.forEach { id ->
            val row = existing[id] ?: return@forEach
            if (row.updatedAt == row.createdAt) presets.delete(id)
        }
    }

    suspend fun movePreset(id: String, by: Int) = db.withTransaction {
        val current = presets.getAll().toMutableList()
        val from = current.indexOfFirst { it.id == id }
        if (from < 0) return@withTransaction
        val to = (from + by.coerceIn(-1, 1)).coerceIn(current.indices)
        if (from == to) return@withTransaction
        current.add(to, current.removeAt(from))
        current.forEachIndexed { i, preset -> if (preset.sortOrder != i) presets.setPosition(preset.id, i) }
    }

    suspend fun upsertPreset(preset: Preset, order: Int) {
        val now = System.currentTimeMillis()
        // ⚠️ 保留 createdAt —— 它是 reconcileBuiltInPresets 判断"这条被改过没"的依据
        val createdAt = presets.findById(preset.id)?.createdAt ?: now
        presets.upsert(
            PresetEntity(
                id = preset.id,
                name = preset.name,
                content = preset.content,
                sortOrder = order,
                createdAt = createdAt,
                updatedAt = now,
            ),
        )
    }

    suspend fun deletePreset(id: String) = presets.delete(id)

    // ── 压缩摘要 ──────────────────────────────────────────

    suspend fun getCompactions(conversationId: String): List<CompactionEntity> =
        compactionDao.getFor(conversationId)

    suspend fun saveCompaction(compaction: CompactionEntity) = compactionDao.upsert(compaction)

    suspend fun deleteCompaction(id: String) = compactionDao.delete(id)

    suspend fun compactionScopeFor(
        conversationId: String,
        pathMessageIds: List<String>,
        inheritedScope: String? = null,
    ): String = MessageTree.compactionScopeFor(messages.pathRows(conversationId), pathMessageIds, inheritedScope)

    suspend fun isCompactionSharedWithOtherBranch(
        conversationId: String,
        anchorId: String,
        activePathIds: Set<String>,
    ): Boolean = MessageTree.isAnchorSharedWithOtherBranch(
        all = messages.pathRows(conversationId),
        anchorId = anchorId,
        activePathIds = activePathIds,
    )

    // ── 未发送的输入草稿 ──────────────────────────────────

    suspend fun findDraft(key: String): String? = draftStore.text(key)

    suspend fun findDraftTitle(key: String): String? = drafts.findTitle(key)

    suspend fun saveDraft(key: String, text: String) = draftStore.save(key, text)

    suspend fun saveDraftTitle(key: String, title: String?) = draftStore.saveTitle(key, title)

    suspend fun clearDraft(key: String) = drafts.clear(key)

    /** 验收用：现存草稿条数。 */
    suspend fun draftCount(): Int = drafts.count()

    // ── 备份：导出 / 导入 / 清空 ──────────────────────────

    /** 删除全部会话。消息 / 预设挂载 / 摘要靠外键级联一并清除。 */
    suspend fun deleteAllConversations() {
        // 全清也要把落盘图片与朗读音频缓存一起删干净：路径同样只查引用表，不碰 messages 的大列
        val deletedIds = withAttachmentCleanup { files ->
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
            speechCondenser?.cancelAllRequests()
            tableSummaryCache.clear()
            condenseCache.clear()
            cache.clear()
            semanticIndexer?.clearConversations()
            container?.imageGenerationController?.deleteByConversationIds(deletedIds)
            clearPausedMemoryConversations(container)
            clearStickyNoteProposals(container)
        }
    }

    suspend fun conversationCount(): Int = conversations.count()

    /**
     * 导出为可读的 JSON 文本。含**所有版本**，不只当前激活的，外加长期记忆。
     * 打卡记录不进 JSON（照片没法合理内联），只进 [exportArchive]。
     */
    suspend fun exportBackup(): String =
        backupJson.encodeToString(
            fullBackup().copy(
                memory = personal?.memorySnapshot(),
                stickyNotes = personal?.stickyNotesSnapshot(),
            ),
        )

    /**
     * 导出为 **ZIP 归档**：`manifest.json` + `backup.json` + 每个会话的 Markdown 文稿，
     * 外加长期记忆、每日打卡与奖励图（照片作为 `personal/` 下的独立条目）。
     *
     * 会话部分与 [exportBackup] 是**同一份数据**的两种形态 —— 消息、附件、预设、分支一个不少，
     * 只是多了压缩外壳与可读文稿。图省事少写一套模型的收益在于：
     * 以后加字段只改一处，不会出现"JSON 备份有、ZIP 备份没有"这种分叉。
     *
     * 直接流式写进 [out]（写完关闭）：带几百张打卡照片时整包可能上百 MB。
     */
    suspend fun exportArchive(
        out: java.io.OutputStream,
        password: CharArray? = null,
        includeUsage: Boolean = false,
        onProgress: (Float) -> Unit = {},
    ) = withContext(Dispatchers.IO) {
        val medication = personal?.medicationSnapshot()
        val zine = personal?.zineSnapshot()
        val imageHistory = personal?.imageHistorySnapshot()
        val visualVault = personal?.visualVaultSnapshot()
        val customStickers = personal?.customStickersSnapshot()
        val backup = BackupFile(
            exportedAt = System.currentTimeMillis(),
            presets = presets.getAll().map { it.toBackup() },
            memory = personal?.memorySnapshot(),
            stickyNotes = personal?.stickyNotesSnapshot(),
            medication = medication,
            zine = zine,
            imageHistory = imageHistory,
            visualVault = visualVault,
            customStickers = customStickers,
            personalAssets = personal?.assetsSnapshot(includeUsage),
        )
        val extras = personal?.avatarArchiveFiles(backup.personalAssets).orEmpty() + (medication?.let(personal::archiveFiles).orEmpty()) +
            (zine?.let(personal::zineArchiveFiles).orEmpty()) +
            (imageHistory?.let(personal::imageHistoryArchiveFiles).orEmpty()) +
            (visualVault?.let(personal::visualVaultArchiveFiles).orEmpty()) +
            (customStickers?.let(personal::customStickersArchiveFiles).orEmpty())
        val rows = conversations.getAllRaw()
        val task = currentCoroutineContext()
        val destination = if (password == null) out else ArchiveEncryption.encrypt(out, password)
        StreamingChatArchive.write(
            metadata = backup,
            count = rows.size,
            out = destination,
            load = { index ->
                val row = rows[index]
                val body = messages.getAllFor(row.id)
                row.fullConversationBackup(
                    body, conversationPresets.getFor(row.id).sortedBy { it.sortOrder }.map { it.presetId },
                    compactionDao.getFor(row.id),
                    messageDigests.getForConversation(row.id),
                )
            },
            markdown = ::exportConversationMarkdown,
            image = { a ->
                if (a.isStored) AttachmentFiles.resolveFile(context, a)?.inputStream()
                else android.util.Base64InputStream(a.data.byteInputStream(Charsets.US_ASCII), Base64.DEFAULT)
            },
            extras = extras,
            progress = { task.ensureActive(); onProgress(it) },
        )
    }

    /** 完整 JSON 与 ZIP 共用。分享单会话时不携带本机模型锁和自定义分支名。 */
    private fun ConversationEntity.fullConversationBackup(
        body: List<MessageEntity>,
        presetIds: List<String>,
        compactions: List<CompactionEntity>,
        digests: List<com.simplechat.app.db.MessageDigestEntity> = emptyList(),
    ): BackupConversation = toBackup(
        body, presetIds, compactions, branchLabelStore?.contextCapFor(id), branchLabelStore?.compactionModeFor(id), digests,
    ).copy(
        modelLock = branchLabelStore?.modelLockFor(id),
        branchLabels = body.mapNotNull { m -> branchLabelStore?.labelFor(m.id)?.let { m.id to it } }.toMap(),
    )

    /** JSON 全量导出时还需将附件内联。 */
    private suspend fun fullBackup(): BackupFile {
        val messageByConversation = messages.getAllRaw().withInlineAttachments().groupBy { it.conversationId }
        val presetByConversation = conversationPresets.getAllRaw()
            .groupBy { it.conversationId }
        val compactionByConversation = compactionDao.getAllRaw()
            .groupBy { it.conversationId }
        val digestByConversation = messageDigests.getAllRaw()
            .groupBy { it.conversationId }

        return BackupFile(
            exportedAt = System.currentTimeMillis(),
            conversations = conversations.getAllRaw().map { row ->
                row.fullConversationBackup(
                    body = messageByConversation[row.id].orEmpty(),
                    presetIds = presetByConversation[row.id]
                        .orEmpty()
                        .sortedBy { it.sortOrder }
                        .map { it.presetId },
                    compactions = compactionByConversation[row.id].orEmpty(),
                    digests = digestByConversation[row.id].orEmpty(),
                )
            },
            presets = presets.getAll().map { it.toBackup() },
        )
    }

    /**
     * 导出**单个会话**。
     *
     * 复用完整备份的格式 —— 这样导出的文件仍能被「导入所有数据」读回去，
     * 不必再维护第二套解析逻辑。
     */
    suspend fun exportConversation(conversationId: String): String? {
        val row = conversations.findById(conversationId) ?: return null
        val exported = row.toBackup(
            messages = messages.getAllFor(conversationId).withInlineAttachments(),
            presetIds = conversationPresets.getFor(conversationId)
                .sortedBy { it.sortOrder }
                .map { it.presetId },
            compactions = compactionDao.getFor(conversationId),
            contextCapOverride = branchLabelStore?.contextCapFor(row.id),
            compactionModeOverride = branchLabelStore?.compactionModeFor(row.id),
            messageDigests = messageDigests.getForConversation(conversationId),
        )
        // 单会话导出剥除本地记忆/跨会话回执与记忆变动记录，避免夹带整库隐私记忆与 previousEntry/evidence。
        val sanitized = exported.copy(
            messages = exported.messages.map { message ->
                message.copy(timeline = stripPrivateMemoryReceipts(message.timeline))
            },
        )
        val file = BackupFile(
            exportedAt = System.currentTimeMillis(),
            conversations = listOf(sanitized),
            // 单会话导出**不带全局预设** —— 导入方的预设库里未必有这些 id，
            // 带过去只会制造一堆孤儿项
            presets = emptyList(),
        )
        return backupJson.encodeToString(file)
    }

    /**
     * 把当前对话导出为 **Markdown 文稿**。
     *
     * 与 [exportConversation]（JSON 备份）是两回事，**服务的是两种人**：
     *
     * | | JSON 备份 | Markdown 文稿 |
     * |---|---|---|
     * | 给谁看 | 机器 | 人 |
     * | 内容 | 全部分支、全部版本、时间戳、性能数据 | 当前分支当前选中版本的正文 |
     * | 用途 | 导入回来一模一样 | 贴进任何编辑器继续写 |
     *
     * 因此这里**刻意不做**三件事：不带分支版本、不带思考内容、不带性能数据 ——
     * 对着一份稿子，那些都是噪音。
     */
    suspend fun exportConversationMarkdown(conversationId: String): String? {
        val conversation = conversations.findById(conversationId) ?: return null
        val path = loadActivePath(conversationId)
        if (path.isEmpty()) return null
        return formatConversationMarkdown(conversation.title, conversation.model, path)
    }

    suspend fun exportConversationText(conversationId: String): String? {
        val conversation = conversations.findById(conversationId) ?: return null
        val path = loadActivePath(conversationId)
        if (path.isEmpty()) return null
        return formatConversationText(conversation.title, path)
    }

    /**
     * 从 JSON 文本导入。
     *
     * - [ImportMode.MERGE]：按 `id` 去重，已存在的一律跳过。多设备汇总时不会覆盖本地改动。
     * - [ImportMode.OVERWRITE]：先清空本机会话再导入，等价于「换机恢复」。
     *
     * 预设**两种模式都不删本地已有项**，只按 id 覆盖 —— 预设是用户长期积累的资产，
     * 不该因为恢复一份旧备份就被清掉。
     */
    suspend fun importBackup(text: String, mode: ImportMode): ImportReport {
        val file = backupJson.decodeFromString<BackupFile>(text)
        if (file.format != BackupFile.FORMAT) throw AppTextException(R.string.err_not_our_backup, file.format)
        return importExternal(ImportSource(ExternalBackup.Parsed(ExternalBackup.Source.SIMPLE_CHAT, file)), mode).first
    }

    /**
     * 从**任意**备份文件导入：认得本应用的 JSON，也认得 Chatbox 的 ZIP / JSON。
     *
     * 识别与翻译交给 `ExternalBackup`（它只做"怎么读"），
     * 落库复用下面这段（它只管"怎么写"）—— 两条路径共用一套写入逻辑，
     * 就不会出现"从 A 导入加了新字段、从 B 导入忘了加"这种分叉。
     *
     * @param scratchDir ZIP 形态要落临时文件才能读（见 `ExternalBackup.parseZip`），传 `cacheDir`。
     */
    suspend fun importExternal(
        bytes: ByteArray,
        scratchDir: File,
        mode: ImportMode,
    ): Pair<ImportReport, String> {
        if (!ExternalBackup.isZip(bytes)) return importExternal(ImportSource(ExternalBackup.parse(bytes, scratchDir)), mode)
        return withContext(Dispatchers.IO) {
            val archive = File.createTempFile("personal-import-", ".zip", scratchDir)
            try {
                archive.writeBytes(bytes)
                importExternal(archive, scratchDir, mode)
            } finally {
                archive.delete()
            }
        }
    }

    /**
     * 从**磁盘上的文件**导入 —— 大文件（几百 MB 的 DeepSeek 导出）必须走这条。
     *
     * 整包读进 `ByteArray` 会 OOM 或长时间无响应，而 `ZipFile` 只需要文件本身。
     * 调用方负责在导入结束后删掉临时文件。
     */
    suspend fun importExternal(
        file: File,
        scratchDir: File,
        mode: ImportMode,
        password: CharArray? = null,
        onProgress: (Float) -> Unit = {},
    ): Pair<ImportReport, String> = stagedImportLock.withLock {
        val images = ImportImages(context)
        try {
            withImportSource(file, scratchDir, password, images.naming, onProgress) { source ->
                val attachments = if (source.streamingImages) ImportImages(context, source.reader) else images
                importExternal(source, mode, onProgress, attachments)
            }
        } finally {
            deleteUnreferencedFiles(images.stagedPaths)
        }
    }

    internal suspend fun previewImport(
        file: File,
        scratchDir: File,
        mode: ImportMode,
        password: CharArray? = null,
        onProgress: (Float) -> Unit = {},
    ): ImportPreview {
        var missingFiles = 0
        val naming = ExternalBackup.ImportNaming(previewOnly = true, missingAttachment = { missingFiles++; "" })
        return withImportSource(file, scratchDir, password, naming, onProgress) { source ->
            source.preview(mode, conversations.importCandidates(), onProgress) { missingFiles }
        }
    }

    /** 把落盘附件的字节读回内存，供构造请求 / 导出备份使用（都在 IO 上做）。 */
    internal suspend fun materialize(attachments: List<Attachment>): List<Attachment> =
        if (attachments.none { it.isStored }) attachments
        else withContext(Dispatchers.IO) { AttachmentFiles.materialize(context, attachments) }

    /** 本轮只登记文件，网络层在实际写请求时才打开原件。旧版内联数据仍可直接发送。 */
    internal suspend fun prepareOriginalUploads(attachments: List<Attachment>, uploads: ChatUploads): List<Attachment> =
        withContext(Dispatchers.IO) {
            var total = 0L
            attachments.map { item ->
                val file = if (item.isStored) OriginalDraftFiles.checkedFile(context, item) else null
                val size = file?.length() ?: item.sizeBytes.toLong()
                total += size
                if (total > OriginalFileImport.MAX_BYTES) throw AppTextException(R.string.chat_original_too_large)
                if (file == null) item
                else item.copy(data = uploads.register(file, size), path = null, byteCount = size.toInt())
            }
        }

    /**
     * 构造请求前整理附件：**字节读回内存 + 图片按真实内容校正**。
     *
     * 两件事合成一个入口，是因为它们在请求链路上本来就是同一步：
     * 读字节 → 判格式 → 必要时转码 → 回 base64。为什么要按内容判断、为什么要转码，
     * 见 [ApiImage]：历史里的图片可能是服务端不认的格式，而**每一轮都会重发**，
     * 一张坏图能让整个会话永远发不出去。
     *
     * @return 可内联的附件 + 无法读取的图片序号（从 0 起，不包含文本附件）。宁可少一张图，
     *   也不能让整轮请求 400 —— 丢弃数量由调用方如实告诉用户。
     */
    internal suspend fun prepareRequestAttachments(
        attachments: List<Attachment>,
    ): Pair<List<Attachment>, List<Int>> {
        if (attachments.isEmpty()) return attachments to emptyList()
        return withContext(Dispatchers.IO) {
            val missing = mutableListOf<Int>()
            var ordinal = 0
            val prepared = attachments.mapNotNull { attachment ->
                if (!attachment.isImage) return@mapNotNull attachment
                val imageIndex = ordinal++
                val bytes = if (attachment.isStored) {
                    AttachmentFiles.read(context, attachment.path)
                } else {
                    runCatching { Base64.decode(attachment.data, Base64.NO_WRAP) }.getOrNull()
                }
                val image = bytes?.let { ApiImage.prepare(it) }
                if (image == null) {
                    missing += imageIndex
                    null
                } else {
                    attachment.copy(mime = image.mediaType, data = image.base64, path = null)
                }
            }
            prepared to missing
        }
    }

    /**
     * 导出的前置处理：把落盘附件的字节读回 base64。
     *
     * 备份格式没变（图片仍是内联 base64），所以"导入 → 导出 → 再导入"这条链路
     * 与原来自洽；区别只在**运行期**的存储位置。
     */
    private suspend fun List<MessageEntity>.withInlineAttachments(): List<MessageEntity> =
        withContext(Dispatchers.IO) {
            // 旧 JSON 导出会同时持有整份备份和编码后的字符串。大原件走现有的流式 ZIP。
            var total = 0L
            for (message in this@withInlineAttachments) {
                for (item in Attachments.decode(message.attachments)) {
                    if (!item.isOriginal) continue
                    val size = AttachmentFiles.sizeOf(context, item)
                    if (size <= 0) throw AppTextException(R.string.backup_missing_attachment, item.name)
                    total += size
                    if (total > OriginalFileImport.MAX_INLINE_BYTES) throw AppTextException(R.string.chat_original_json_limit)
                }
            }
            map { message ->
                val attachments = Attachments.decode(message.attachments)
                if (attachments.none { it.isStored }) message
                else {
                    val inline = AttachmentFiles.materialize(context, attachments)
                    inline.firstOrNull { it.isStored && it.isOriginal }?.let {
                        throw AppTextException(R.string.backup_missing_attachment, it.name)
                    }
                    message.copy(attachments = Attachments.encode(inline))
                }
            }
        }

    private suspend fun importExternal(
        source: ImportSource,
        mode: ImportMode,
        onProgress: (Float) -> Unit = {},
        images: ImportImages = ImportImages(context),
    ): Pair<ImportReport, String> {
        val parsed = source.parsed
        val remappedConversations = LinkedHashMap<String, String>()
        val remappedMessages = LinkedHashMap<String, String>()
        val importedConversationIds = mutableSetOf<String>()
        val report = importStream(
            conversationsSeq = source.conversations,
            presetsToWrite = parsed.file.presets,
            mode = mode,
            expected = parsed.expected,
            failures = parsed.failures,
            droppedImages = source.droppedImages,
            images = images,
            onProgress = if (parsed.source == ExternalBackup.Source.DEEPSEEK) ({ _ -> }) else onProgress,
            onConversationWritten = { write ->
                if (parsed.source != ExternalBackup.Source.SIMPLE_CHAT || personal == null) return@importStream
                write.overrideRestore?.let { restore ->
                    restore.replacedConversationId?.let(importedConversationIds::remove)
                    importedConversationIds += restore.conversationId
                }
                write.idRemap?.let { remap ->
                    remappedConversations[remap.oldConversationId] = remap.newConversationId
                    remappedMessages.putAll(remap.messageIds)
                }
            },
        )
        // 个人数据与会话的导入模式无关：永远只补不删，本机已有的为准（见 PersonalBackup）
        val personalReport = if (parsed.source == ExternalBackup.Source.SIMPLE_CHAT && personal != null) {
            personal.restore(parsed.file, source.reader, remappedConversations, remappedMessages, importedConversationIds)
        } else null
        if (report.conversations > 0 || (personalReport?.memoriesAdded ?: 0) > 0) {
            semanticIndexer?.request()
        }
        val result = report.copy(personal = personalReport)
        return result to importSummary(
            sourceName = Res.get(parsed.source.nameRes),
            report = result,
            warnings = parsed.warnings,
        ) + personalReport?.summary().orEmpty()
    }

    /**
     * 从解析好的备份模型落库。
     *
     * - [ImportMode.MERGE]：按 `id` 去重，已存在的一律跳过。多设备汇总时不会覆盖本地改动。
     * - [ImportMode.REPLACE_SAME]：优先替换同 id 会话，找不到才替换同名会话。
     *
     * 预设**各模式都不删本地已有项**，只按 id 覆盖 —— 预设是用户长期积累的资产，
     * 不该因为恢复一份旧备份就被清掉。
     */
    suspend fun importParsed(file: BackupFile, mode: ImportMode): ImportReport =
        importStream(file.conversations.asSequence(), file.presets, mode, expected = file.conversations.size).also {
            if (it.conversations > 0) semanticIndexer?.request()
        }

    /**
     * **流式**导入：逐批取会话、逐批写库。
     *
     * 为什么不能"先建好整个 `BackupFile` 再写"：那个模型的峰值内存 = 全部会话 +
     * 全部图片 base64 之和。实测 2106 个会话 / 24535 条消息的 DeepSeek 归档解压后
     * 是几百兆，堆里放不下 —— 报错形如
     * `Failed to allocate a 893424 byte allocation with 424432 free bytes`。
     * 改成流式 + 分批事务之后，峰值只与"单条最大的会话"有关，与归档总量无关。
     *
     * ### 写库的底线：一条坏数据不许毁掉整次导入
     *
     * 一批 50 条共用**一个事务**（快）。但只要有一条写不进去，整个事务回滚 ——
     * 前面的 49 条也跟着没了，而用户看到的只是"导入失败"。所以这里在整批失败时
     * **退化成逐条重试**：坏的那条被隔离、记进 [ImportReport.failures]，其余照常入库。
     * 正常路径没有额外开销（一次事务），只有真出问题时才多花一点时间。
     */
    private suspend fun importStream(
        conversationsSeq: Sequence<BackupConversation>,
        presetsToWrite: List<BackupPreset>,
        mode: ImportMode,
        expected: Int? = null,
        failures: List<ImportFailure> = emptyList(),
        droppedImages: () -> Int = { 0 },
        images: ImportImages = ImportImages(context),
        onProgress: (Float) -> Unit = {},
        onConversationWritten: (ConversationWrite) -> Unit = {},
    ): ImportReport {
        var alreadyPresent = 0
        var importedMessages = 0
        var importedConversations = 0
        var preservedTitleConflicts = 0
        val writeFailures = mutableListOf<ImportFailure>()
        val removedConversationIds = mutableSetOf<String>()

        val targets = when (mode) {
            ImportMode.REPLACE_SAME -> ImportTargets(candidates = conversations.importCandidates())
            ImportMode.RENAME -> ImportTargets(titles = conversations.allTitles())
            ImportMode.MERGE -> ImportTargets()
        }

        suspend fun writeBatch(items: List<BackupConversation>) = targets.batch {
            withAttachmentCleanup { files -> items.map { writeConversation(it, mode, targets, files, images) } }
        }

        fun count(outcome: ConversationWrite) {
            if (outcome.skipped) alreadyPresent++ else {
                importedConversations++
                importedMessages += outcome.messages
                if (outcome.preservedTitleConflict) preservedTitleConflicts++
                onConversationWritten(outcome)
                outcome.overrideRestore?.let { restore ->
                    restore.replacedConversationId?.let { removedConversationIds += it }
                    removedConversationIds.remove(restore.conversationId)
                    branchLabelStore?.let { store ->
                        restore.labels.forEach(store::setLabel)
                        restore.modelLock?.let { store.setConversationModelLock(restore.conversationId, it.profileId, it.modelId) }
                        applyImportedConversationOverrides(
                            conversationId = restore.conversationId,
                            replacedConversationId = restore.replacedConversationId,
                            mode = restore.mode,
                            contextCapOverride = restore.contextCapOverride,
                            compactionModeOverride = restore.compactionModeOverride,
                            setContextCap = store::setConversationContextCap,
                            setCompactionMode = store::setConversationCompactionMode,
                        )
                    }
                }
            }
        }

        val batch = ArrayList<BackupConversation>(ImportBatchSize)
        suspend fun flush() {
            if (batch.isEmpty()) return
            val items = ArrayList(batch)
            batch.clear()

            // 先整批一个事务（快路径）；计数放在事务**提交之后**，回滚时不会多算
            val outcomes = try {
                writeBatch(items)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w(ImportLogTag, "一批 ${items.size} 条写入失败，改为逐条重试", error)
                null
            }
            if (outcomes != null) {
                outcomes.forEach(::count)
                return
            }

            // 逐条重试，隔离失败的会话。
            for (item in items) {
                val outcome = try {
                    writeBatch(listOf(item)).single()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    writeFailures += ImportFailure(
                        title = item.title,
                        reference = item.id,
                        reason = ImportFailure.Reason.WRITE_FAILED,
                    )
                    android.util.Log.w(ImportLogTag, "会话写入失败，已隔离：${item.title}", error)
                    continue
                }
                count(outcome)
            }
        }

        val batchSize = if (images.streamsFromArchive) 1 else ImportBatchSize
        for (conversation in conversationsSeq) {
            currentCoroutineContext().ensureActive()
            batch += conversation
            if (batch.size >= batchSize) {
                flush()
                if (expected != null && expected > 0) onProgress((alreadyPresent + importedConversations + writeFailures.size).toFloat() / expected)
            }
        }
        flush()

        if (removedConversationIds.isNotEmpty()) {
            val container = (context.applicationContext as? com.simplechat.app.App)?.container
            removePausedMemoryConversations(removedConversationIds, container)
            removeStickyNoteProposals(removedConversationIds, container)
        }
        if (presetsToWrite.isNotEmpty()) {
            db.withTransaction {
                for (preset in presetsToWrite) {
                    presets.upsert(
                        PresetEntity(
                            id = preset.id,
                            name = preset.name,
                            content = preset.content,
                            sortOrder = preset.sortOrder,
                            createdAt = preset.createdAt,
                            updatedAt = preset.updatedAt.takeIf { it > 0L } ?: preset.createdAt,
                        ),
                    )
                }
            }
        }

        return ImportReport(
            conversations = importedConversations,
            messages = importedMessages,
            presets = presetsToWrite.size,
            alreadyPresent = alreadyPresent,
            expected = expected,
            failures = failures + writeFailures,
            droppedImages = droppedImages(),
            preservedTitleConflicts = preservedTitleConflicts,
        )
    }

    /**
     * 把 [ImportReport] 拼成一句**能对账**的话。
     *
     * 结果页是用户判断"迁移成没成"的唯一依据，所以这里按"声明 → 结果 → 差额 → 原因"
     * 的顺序说完整：会话 4 个（归档共 5 个）· 1 个未能导入：会话文件损坏 ×1。
     * 宁可句子长一点，也不要一句"导入完成"然后少一条。
     */
    private fun importSummary(
        sourceName: String,
        report: ImportReport,
        warnings: List<AppText>,
    ): String = buildString {
        val heading = if (report.hasLoss) R.string.backup_import_partial else R.string.import_done
        append(Res.get(heading, sourceName, report.conversations, report.messages))
        if (report.presets > 0) append(Res.get(R.string.backup_presets_count, report.presets))
        report.expected?.let { expected ->
            if (expected != report.conversations + report.alreadyPresent) {
                append(Res.get(R.string.import_done_expected, expected))
            }
        }
        if (report.alreadyPresent > 0) {
            append(Res.get(R.string.import_done_duplicates, report.alreadyPresent))
        }
        if (report.preservedTitleConflicts > 0) {
            append(Res.get(R.string.import_done_preserved_title_conflicts, report.preservedTitleConflicts))
        }
        if (report.failures.isNotEmpty()) {
            append(
                Res.get(
                    R.string.import_done_failed,
                    report.failures.size,
                    failureReasons(report.failures),
                ),
            )
            /*
             * 能说出**是哪一条**就尽量说：DeepSeek 归档的索引里有标题，
             * 用户看到"《夏萧因重逢对话》没能导入"才知道该重建哪一个，
             * 一个光秃秃的"1 个未能导入"帮不上忙。最多列 3 个，再多就把提示撑成一段日志了。
             */
            val titles = report.failures
                .mapNotNull { failure -> failure.title?.trim()?.takeIf { it.isNotEmpty() } }
                .distinct()
                .take(MaxFailedTitlesInSummary)
            if (titles.isNotEmpty()) {
                append(
                    Res.get(
                        R.string.import_failed_titles,
                        titles.joinToString(Res.get(R.string.list_separator)),
                    ),
                )
            }
        }
        if (report.droppedImages > 0) {
            append(Res.get(R.string.import_note_separator))
            append(Res.get(R.string.warn_dropped_images, report.droppedImages))
        }
        if (warnings.isNotEmpty()) {
            append(Res.get(R.string.import_note_separator))
            append(warnings.joinToString(Res.get(R.string.list_separator)) { it.resolve() })
        }
    }

    /** 失败原因按"一句话 × 条数"归并：`会话文件损坏 ×3、会话文件过大 ×1`。 */
    private fun failureReasons(failures: List<ImportFailure>): String =
        failures.groupingBy { it.reason }.eachCount()
            .entries
            .sortedBy { it.key.ordinal }
            .joinToString(Res.get(R.string.list_separator)) { (reason, count) ->
                Res.get(R.string.import_fail_item, Res.get(reason.labelRes()), count)
            }

    private data class ConversationOverrideRestore(
        val conversationId: String,
        val replacedConversationId: String?,
        val mode: ImportMode,
        val contextCapOverride: Int?,
        val compactionModeOverride: String?,
        val labels: Map<String, String>,
        val modelLock: ConversationModelLock?,
    )

    private data class ConversationIdRemap(
        val oldConversationId: String,
        val newConversationId: String,
        val messageIds: Map<String, String>,
    )

    private data class ConversationWrite(
        val messages: Int = 0,
        val skipped: Boolean = false,
        val preservedTitleConflict: Boolean = false,
        val overrideRestore: ConversationOverrideRestore? = null,
        val idRemap: ConversationIdRemap? = null,
    )

    private suspend fun writeConversation(
        raw: BackupConversation,
        mode: ImportMode,
        targets: ImportTargets,
        files: AttachmentChanges,
        images: ImportImages,
    ): ConversationWrite {
        val decision = targets.decide(
            mode, raw.id, raw.title, exists = conversations.findExistingId(raw.id) != null,
        ) { conversations.linkedHeader(it)?.title } ?: return ConversationWrite(skipped = true)
        val replacedConversationId = decision.replaceId
        if (replacedConversationId != null) {
            targets.reserveReplacement(replacedConversationId)
            files.released += attachmentRefs.pathsOf(replacedConversationId)
            files.deletedMessages += messages.idsInConversations(listOf(replacedConversationId))
            deleteConversationRecords(replacedConversationId)
        }
        val conversation = decision.copyTitle?.let { title ->
            raw.copy(title = title).withFreshIds("${raw.id}~${System.currentTimeMillis()}")
        } ?: raw
        val idRemap = if (decision.copyTitle == null) null else ConversationIdRemap(
            oldConversationId = raw.id,
            newConversationId = conversation.id,
            messageIds = raw.messages.zip(conversation.messages)
                .mapNotNull { (old, new) -> old.id.takeIf { it.isNotBlank() }?.to(new.id) }
                .toMap(),
        )

        if (mode == ImportMode.RENAME) targets.reserveTitle(conversation.title)
        conversations.upsert(
            ConversationEntity(
                id = conversation.id,
                title = conversation.title,
                mode = conversation.mode,
                imageChat = conversation.restoredImageChat(),
                provider = conversation.provider,
                model = conversation.model,
                systemPrompt = conversation.systemPrompt,
                createdAt = conversation.createdAt,
                updatedAt = conversation.updatedAt,
                pinned = conversation.pinned,
                pinnedAt = conversation.pinnedAt,
            ),
        )

        var written = 0
        val paths = mutableSetOf<String>()
        val labels = mutableMapOf<String, String>()
        val incomingDigests = conversation.messageDigests.associateBy { it.messageId }
        val importedDigests = mutableListOf<com.simplechat.app.db.MessageDigestEntity>()
        val incomingLabels = raw.branchLabels.mapKeys { (id, _) -> idRemap?.messageIds?.get(id) ?: id }
        for (message in conversation.messages) {
            // 消息主键是全局的：已存在就跳过（增量的常规情形；换 id 后不会撞）
            if (messages.findExistingId(message.id) != null) continue
            val attachments = message.attachments.map { images.resolve(it, files.created) }
            val entity = message.copy(attachments = attachments.offloaded(files.created)).toEntity(conversation.id)
            messages.upsert(entity)
            incomingDigests[message.id]?.let { digest ->
                if (MessageDigests.validateImported(message, digest)) importedDigests += digest.toEntity(conversation.id)
            }
            incomingLabels[message.id]?.let { labels[message.id] = it }
            paths += entity.storedPaths()
            written++
        }

        // 恢复挂载的预设（顺序有意义：拼接顺序会影响模型对主次的判断）
        writePresetLinks(conversation.id, conversation.enabledPresetIds)

        if (conversation.compactions.isNotEmpty()) {
            val importedCompactions = prepareImportedCompactions(
                conversationId = conversation.id,
                compactions = conversation.compactions,
                validMessageIds = messages.idsInConversations(listOf(conversation.id)).toHashSet(),
                findOwnerConversationId = compactionDao::findConversationId,
            )
            importedCompactions.forEach { compactionDao.upsert(it) }
        }
        if (importedDigests.isNotEmpty()) messageDigests.upsertAll(importedDigests)

        /*
         * 登记落盘图片的引用。
         *
         * 只记 path（几十字节），删除会话时据此删文件 —— 避开 messages.attachments
         * 那一列的大 JSON（读它会撞 CursorWindow）。
         */
        registerAttachmentPaths(conversation.id, paths)
        return ConversationWrite(
            messages = written,
            preservedTitleConflict = decision.preservedTitleConflict,
            overrideRestore = ConversationOverrideRestore(
                conversationId = conversation.id,
                replacedConversationId = replacedConversationId,
                mode = mode,
                contextCapOverride = conversation.contextCapOverride,
                compactionModeOverride = conversation.compactionModeOverride,
                labels = labels,
                modelLock = conversation.modelLock,
            ),
            idRemap = idRemap,
        )
    }
    /**
     * 删掉一条会话及其附属记录 —— 「覆盖同名」用。
     *
     * 消息 / 预设挂载 / 压缩摘要有外键级联，会跟着走；**草稿不会**，
     * 所以要手动清：留着就是一条指向已不存在会话的死数据。
     */
    private suspend fun deleteConversationRecords(id: String) {
        compactionDao.deleteForConversation(id)
        messageDigests.deleteForConversation(id)
        conversations.delete(id)
        drafts.clearAll(listOf(id))
        attachmentRefs.clear(id)
    }

    private companion object {
        /**
         * 内置预设。刻意只做「一段提示词」，不做结构化角色卡（§9.1.1①）。
         *
         * ⚠️ 这里的文案是**会被 reconcileBuiltInPresets 同步到库里**的：改完下次启动生效，
         * 不用清数据；但用户在界面上改过的预设不会被覆盖（见那个函数的规则）。
         *
         * 是**函数**而不是 val：文案随界面语言取（`preset_*`），换语言后
         * 下次启动就会把没改过的内置预设同步成新语言 —— 这正是想要的行为。
         */
        fun builtInPresets(): List<Preset> = listOf(
            Preset(
                id = "novel",
                name = Res.get(R.string.preset_novel_name),
                content = Res.get(R.string.preset_novel_body),
            ),
            Preset(
                id = "essay",
                name = Res.get(R.string.preset_prose_name),
                content = Res.get(R.string.preset_prose_body),
            ),
            Preset(
                id = "poem",
                name = Res.get(R.string.preset_poem_name),
                content = Res.get(R.string.preset_poem_body),
            ),
        )

        /**
         * 上一代内置预设的 id。
         *
         * 没被用户改过的会顺手删掉（免得预设列表里留着一批用不上的条目）；
         * 改过的留着不动 —— 那是用户的东西。
         */
        val retiredPresetIds = listOf("third-person", "slow-pace", "role-a")
    }
}



/** 供 DAO 之外使用：把实体列表转成 UI 模型。 */
fun List<MessageEntity>.toUiMessages(): List<UiMessage> = map { it.toUi() }

/**
 * 流式导入每批写多少条会话。
 *
 * 太小则事务开销高（每条会话一次 fsync），太大又回到占内存 —— 一批里带着
 * 各会话的图片 base64，所以取 50 而不是 100。
 */
private const val ImportBatchSize = 50

/**
 * 导入链路的日志 tag。
 *
 * 用户看不到日志，但"哪条会话被跳过 / 为什么"必须留痕 —— 否则用户说
 * "少了两个对话"时，我们只能猜。
 */
private const val ImportLogTag = "SimpleChat/Import"

/** 导入结果里最多列出几个失败会话的标题（再多就把提示撑成一段日志了）。 */
private const val MaxFailedTitlesInSummary = 3

/** 附件列的截断长度：40 万字符 ≈ 300KB 图，远小于 2MB 的 CursorWindow。 */
private const val CappedAttachmentsChars = 400_000

/** 历史纯文本会话引用中的消息 ID 片段，预编译避免每次加载会话重复创建正则对象。 */
