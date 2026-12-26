package com.simplechat.app.data

import android.content.Context
import androidx.room.withTransaction
import com.simplechat.app.R
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.CompactionEntity
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.db.ConversationSearchHit
import com.simplechat.app.db.MessageEntity
import com.simplechat.app.db.MessageTree
import com.simplechat.app.media.SilentSpeechCondenser
import com.simplechat.app.media.SpeechCondenseCache
import com.simplechat.app.media.SpeechTableSummaryCache
import com.simplechat.app.net.ChatUploads
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.ui.chat.ConversationMode
import com.simplechat.app.ui.chat.MessageRole
import com.simplechat.app.ui.chat.MessageStatus
import com.simplechat.app.ui.chat.Preset
import com.simplechat.app.ui.chat.UiMessage
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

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
    context: Context,
    /** 长期记忆与打卡数据进出备份；null = 只备份会话（测试里用）。 */
    personal: PersonalBackup? = null,
    tableSummaryCache: SpeechTableSummaryCache = SpeechTableSummaryCache.default(context) { id ->
        db.messageDao().findExistingId(id) != null
    },
    internal val semanticIndexer: com.simplechat.app.embedding.SemanticIndexer? = null,
    branchLabelStore: BranchLabelStore? = null,
    condenseCache: SpeechCondenseCache = SpeechCondenseCache.default(context) { id ->
        db.messageDao().findExistingId(id) != null
    },
    speechCondenser: SilentSpeechCondenser? = null,
    stickyNoteStore: com.simplechat.app.notes.StickyNoteStore? = null,
) {

    private val conversations = db.conversationDao()
    private val messages = db.messageDao()
    private val compactionDao = db.compactionDao()
    private val messageDigests = db.messageDigestDao()
    private val drafts = db.draftDao()
    internal val draftStore = ChatDraftStore(db, context)

    /** 全文索引维护；触发器记账、它在后台切词。 */
    val searchIndexer = SearchIndexer(db)
    private val conversationSearch = ConversationSearch(db, searchIndexer, semanticIndexer)

    private val presetStore = ChatPresetStore(db)
    private val assets = ChatMessageAssets(db, context, tableSummaryCache, condenseCache, speechCondenser)
    private val deletion = ChatConversationDeletion(
        db, context, assets, personal, semanticIndexer, stickyNoteStore, branchLabelStore,
    )
    private val branches = ChatBranches(db, personal, branchLabelStore, presetStore)
    private val writer = ChatMessageWriter(db, context, assets, branches, searchIndexer, semanticIndexer, stickyNoteStore)
    private val imageSync = ChatImageSync(db, context, searchIndexer, semanticIndexer)
    private val exporter = ChatBackupExporter(db, context, personal, branchLabelStore, branches)
    private val importer = ChatBackupImporter(
        db, context, personal, branchLabelStore, semanticIndexer, assets, presetStore, deletion,
    )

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
        immersive: Boolean = false,
    ): String = conversationSearch.read(
        currentId = currentConversationId,
        conversationId = conversationId,
        query = query,
        aroundMessageId = aroundMessageId,
        beforeMessageId = beforeMessageId,
        aliasOf = aliasOf,
        view = view,
        immersive = immersive,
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
        presetStore.writePresetLinks(id, enabledPresetIds)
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
        presetStore.writePresetLinks(conversationId, enabledPresetIds)
    }

    suspend fun findConversation(id: String): ConversationEntity? = conversations.findById(id)

    internal suspend fun hasAllMessages(conversationId: String, ids: List<String>): Boolean =
        ids.isNotEmpty() && ids.distinct().chunked(900).all { batch ->
            messages.countExistingMessages(conversationId, batch) == batch.size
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

    suspend fun deleteConversations(ids: List<String>) = deletion.deleteConversations(ids)

    suspend fun deleteAllConversations() = deletion.deleteAllConversations()

    suspend fun conversationCount(): Int = conversations.count()

    suspend fun touchConversation(id: String) = writer.touchConversation(id)

    // ── 会话分叉与活跃路径 ─────────────────────────────────

    suspend fun forkConversation(
        fromMessageId: String,
        settledReplies: Map<String, UiMessage> = emptyMap(),
    ): String? = branches.forkConversation(fromMessageId, settledReplies)

    suspend fun loadActivePath(conversationId: String): List<UiMessage> =
        branches.loadActivePath(conversationId)

    suspend fun tailId(conversationId: String): String = branches.tailId(conversationId)

    suspend fun activateVariant(messageId: String, conversationId: String, parentId: String) =
        branches.activateVariant(messageId, conversationId, parentId)

    suspend fun revealMessage(conversationId: String, messageId: String) =
        branches.revealMessage(conversationId, messageId)

    suspend fun loadBranchTreeRows(conversationId: String): List<com.simplechat.app.db.BranchTreeRow> =
        branches.loadBranchTreeRows(conversationId)

    suspend fun loadBranchTreeDigests(conversationId: String): Map<String, String> =
        branches.loadBranchTreeDigests(conversationId)

    suspend fun messageIdAt(
        conversationId: String,
        parentId: String,
        variantIndex: Int,
    ): String? = branches.messageIdAt(conversationId, parentId, variantIndex)

    suspend fun activeMessageAt(conversationId: String, parentId: String): UiMessage? =
        branches.activeMessageAt(conversationId, parentId)

    // ── 消息写入 ─────────────────────────────────────────

    suspend fun appendUserMessage(
        conversationId: String,
        content: String,
        attachments: List<Attachment> = emptyList(),
        fromImagePanel: Boolean = false,
    ): UiMessage = writer.appendUserMessage(conversationId, content, attachments, fromImagePanel)

    suspend fun beginAssistantMessage(
        conversationId: String,
        parentId: String,
        model: String? = null,
    ): String = writer.beginAssistantMessage(conversationId, parentId, model)

    suspend fun checkpoint(
        id: String,
        content: String,
        reasoning: String?,
        timeline: List<ReplyBlock> = emptyList(),
    ) = writer.checkpoint(id, content, reasoning, timeline)

    suspend fun resetForRetry(id: String, model: String?) = writer.resetForRetry(id, model)

    suspend fun resumeStreaming(prefix: UiMessage) = writer.resumeStreaming(prefix)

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
    ) =
        writer.finishMessage(
            id, content, reasoning, status, errorMessage, ttftMs, tps,
            thinkingMs, timeline, stopReason, tokensIn, tokensOut, conversationId, unseen,
        )

    suspend fun resolveDanglingStreams(conversationId: String, activeReplyIds: List<String> = emptyList()) =
        writer.resolveDanglingStreams(conversationId, activeReplyIds)

    suspend fun stopDanglingReply(id: String) = writer.stopDanglingReply(id)

    suspend fun deleteMessage(messageId: String) = writer.deleteMessage(messageId)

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
    ): UiMessage =
        writer.addActiveVariant(
            conversationId, parentId, role, content, attachments, reasoning, status,
            ttftMs, tps, thinkingMs, timeline,
        )

    suspend fun appendRealtimeAssistantMessage(
        conversationId: String,
        parentId: String?,
        content: String,
        status: MessageStatus,
        model: String,
    ): UiMessage = writer.appendRealtimeAssistantMessage(conversationId, parentId, content, status, model)

    suspend fun updateRealtimeMessage(
        conversationId: String,
        messageId: String,
        content: String,
        status: MessageStatus,
    ): UiMessage? = writer.updateRealtimeMessage(conversationId, messageId, content, status)

    // ── 生图与识图 ───────────────────────────────────────

    suspend fun messageAttachments(messageId: String): List<Attachment> =
        imageSync.messageAttachments(messageId)

    suspend fun saveImageDescriptions(messageId: String, descriptions: List<Attachment>): List<Attachment> =
        imageSync.saveImageDescriptions(messageId, descriptions)

    internal suspend fun filterUnsyncedImageGenerations(
        records: List<com.simplechat.app.media.ImageGeneration>,
    ): List<com.simplechat.app.media.ImageGeneration> = imageSync.filterUnsyncedImageGenerations(records)

    suspend fun applyImageGeneration(record: com.simplechat.app.media.ImageGeneration) =
        imageSync.applyImageGeneration(record)

    suspend fun findFirstGeneratedImageAttachment(conversationId: String): Attachment? =
        imageSync.findFirstGeneratedImageAttachment(conversationId)

    internal suspend fun hasImageReply(conversationId: String, sourceId: String, replyId: String): Boolean =
        writer.hasImageReply(conversationId, sourceId, replyId)

    internal suspend fun beginImageVariant(
        record: com.simplechat.app.media.ImageGeneration,
        activate: Boolean = true,
    ): String? = writer.beginImageVariant(record, activate)

    internal suspend fun activateStudioImage(record: com.simplechat.app.media.ImageGeneration): Boolean =
        writer.activateStudioImage(record)

    internal suspend fun studioPromptTimes(conversationId: String): Map<String, Long> =
        writer.studioPromptTimes(conversationId)

    // ── 附件 ─────────────────────────────────────────────

    internal suspend fun cleanOrphanAttachments() = assets.cleanOrphanAttachments()

    internal suspend fun materialize(attachments: List<Attachment>): List<Attachment> =
        assets.materialize(attachments)

    internal suspend fun prepareOriginalUploads(attachments: List<Attachment>, uploads: ChatUploads): List<Attachment> =
        assets.prepareOriginalUploads(attachments, uploads)

    internal suspend fun prepareRequestAttachments(
        attachments: List<Attachment>,
    ): Pair<List<Attachment>, List<Int>> = assets.prepareRequestAttachments(attachments)

    // ── 预设 ──────────────────────────────────────────────

    fun observePresets(): Flow<List<Preset>> = presetStore.observePresets()

    suspend fun getEnabledPresetIds(conversationId: String): List<String> =
        presetStore.getEnabledPresetIds(conversationId)

    suspend fun reconcileBuiltInPresets() = presetStore.reconcileBuiltInPresets()

    suspend fun movePreset(id: String, by: Int) = presetStore.movePreset(id, by)

    suspend fun upsertPreset(preset: Preset, order: Int) = presetStore.upsertPreset(preset, order)

    suspend fun deletePreset(id: String) = presetStore.deletePreset(id)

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

    // ── 备份导出与导入 ───────────────────────────────────

    suspend fun exportBackup(): String = exporter.exportBackup()

    suspend fun exportBackup(out: java.io.OutputStream, onProgress: (Float) -> Unit = {}) =
        exporter.exportBackup(out, onProgress)

    suspend fun exportArchive(
        out: java.io.OutputStream,
        password: CharArray? = null,
        includeUsage: Boolean = false,
        onProgress: (Float) -> Unit = {},
    ) = exporter.exportArchive(out, password, includeUsage, onProgress)

    suspend fun exportConversation(conversationId: String): String? =
        exporter.exportConversation(conversationId)

    suspend fun exportConversationMarkdown(conversationId: String): String? =
        exporter.exportConversationMarkdown(conversationId)

    suspend fun exportConversationText(conversationId: String): String? =
        exporter.exportConversationText(conversationId)

    suspend fun importBackup(text: String, mode: ImportMode): ImportReport = importer.importBackup(text, mode)

    suspend fun importExternal(
        bytes: ByteArray,
        scratchDir: File,
        mode: ImportMode,
    ): Pair<ImportReport, String> = importer.importExternal(bytes, scratchDir, mode)

    suspend fun importExternal(
        file: File,
        scratchDir: File,
        mode: ImportMode,
        password: CharArray? = null,
        onProgress: (Float) -> Unit = {},
    ): Pair<ImportReport, String> = importer.importExternal(file, scratchDir, mode, password, onProgress)

    internal suspend fun previewImport(
        file: File,
        scratchDir: File,
        mode: ImportMode,
        password: CharArray? = null,
        onProgress: (Float) -> Unit = {},
    ): ImportPreview = importer.previewImport(file, scratchDir, mode, password, onProgress)

    suspend fun importParsed(file: BackupFile, mode: ImportMode): ImportReport =
        importer.importParsed(file, mode)
}

/** 供 DAO 之外使用：把实体列表转成 UI 模型。 */
fun List<MessageEntity>.toUiMessages(): List<UiMessage> = map { it.toUi() }
