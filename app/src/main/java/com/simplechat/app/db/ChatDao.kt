package com.simplechat.app.db

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {

    @Query("SELECT id, title, updatedAt FROM conversations WHERE id = :id")
    suspend fun linkedHeader(id: String): LinkedConversationRow?

    @Query("SELECT id, title, updatedAt FROM conversations WHERE id != :currentId AND instr(lower(title), lower(:term)) > 0 ORDER BY updatedAt DESC LIMIT 15")
    suspend fun linkedTitleCandidates(currentId: String, term: String): List<LinkedConversationRow>

    @Query("SELECT id, title, updatedAt FROM conversations WHERE id IN (:ids)")
    suspend fun linkedHeaders(ids: List<String>): List<LinkedConversationRow>

    @Query("SELECT id, title, updatedAt FROM conversations ORDER BY updatedAt DESC")
    suspend fun allLinkedHeaders(): List<LinkedConversationRow>

    /**
     * 无关键词时的近期会话概览：只取至少有一条可用消息的其他会话，按最近更新排序。
     * [since] / [until]（毫秒，含端点）限定「这段时间里有过消息」的会话。
     */
    @Query("""
        SELECT c.id, c.title, c.updatedAt FROM conversations c
        WHERE c.id != :currentId AND EXISTS (
            SELECT 1 FROM messages m WHERE m.conversationId = c.id AND m.active = 1
            AND m.excluded = 0 AND m.status IN ('DONE', 'STOPPED')
            AND m.createdAt BETWEEN :since AND :until
        ) ORDER BY c.updatedAt DESC LIMIT :limit
    """)
    suspend fun linkedRecentConversations(
        currentId: String,
        limit: Int,
        since: Long = Long.MIN_VALUE,
        until: Long = Long.MAX_VALUE,
    ): List<LinkedConversationRow>

    @Query("""
        SELECT c.id, c.title, c.updatedAt FROM conversations c
        WHERE c.id != :currentId AND EXISTS (
            SELECT 1 FROM messages m WHERE m.conversationId = c.id AND m.active = 1
            AND m.excluded = 0 AND m.status IN ('DONE', 'STOPPED')
            AND instr(lower(m.content), lower(:term)) > 0
        ) ORDER BY c.updatedAt DESC LIMIT 15
    """)
    suspend fun linkedBodyCandidates(currentId: String, term: String): List<LinkedConversationRow>

    /** 列表页主查询：置顶优先，其次按最近更新。 */
    @Query(
        """
        SELECT * FROM conversations
        ORDER BY pinned DESC,
                 CASE WHEN pinned THEN pinnedAt ELSE updatedAt END DESC
        """,
    )
    fun observeAll(): Flow<List<ConversationEntity>>

    /**
     * 搜索：**标题 或 消息正文**命中。
     *
     * 命中正文时顺带带回**最早那条**命中的消息，供结果行显示片段。
     * `snippet` 是整条正文、不在 SQL 里截断 —— 中文按字节截会切出乱码，
     * 取窗口的事交给 UI 层（[snippetAround]）。
     *
     * 片段和定位 ID 取自同一行。按字面匹配，包括用户搜索的 % 和 _。
     */
    @Query(
        """
        SELECT c.*, hit.id AS messageId, hit.content AS snippet
        FROM conversations c
        LEFT JOIN messages hit ON hit.id = (
            SELECT m.id FROM messages m
            WHERE m.conversationId = c.id AND instr(lower(m.content), lower(:query)) > 0
            ORDER BY m.createdAt, m.rowid LIMIT 1
        )
        WHERE hit.id IS NOT NULL OR instr(lower(c.title), lower(:query)) > 0
        ORDER BY c.pinned DESC,
                 CASE WHEN c.pinned THEN c.pinnedAt ELSE c.updatedAt END DESC
        """,
    )
    fun search(query: String): Flow<List<ConversationSearchHit>>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun findById(id: String): ConversationEntity?

    @Query("SELECT * FROM conversations WHERE id IN (:ids)")
    suspend fun findByIds(ids: List<String>): List<ConversationEntity>

    @Query("SELECT * FROM conversations WHERE id = :id")
    fun observeById(id: String): Flow<ConversationEntity?>

    @Query("SELECT id FROM conversations WHERE unseenReply = 1")
    fun observeUnseenReplyIds(): Flow<List<String>>

    @Query("UPDATE conversations SET unseenReply = :unseen WHERE id = :id AND unseenReply != :unseen")
    suspend fun setReplyUnseen(id: String, unseen: Boolean)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(conversation: ConversationEntity)

    @Query("UPDATE conversations SET title = :title, updatedAt = :now WHERE id = :id")
    suspend fun rename(id: String, title: String, now: Long)

    @Query("UPDATE conversations SET pinned = :pinned, pinnedAt = :pinnedAt WHERE id = :id")
    suspend fun setPinned(id: String, pinned: Boolean, pinnedAt: Long?)

    @Query("""
        UPDATE conversations SET imageChat = :imageChat
        WHERE id = :id AND imageChat IS NULL AND EXISTS (
            SELECT 1 FROM messages WHERE conversationId = :id AND id = :sourceMessageId
            AND parentId = '' AND variantIndex = 0 AND role = 'user'
        )
    """)
    suspend fun classifyFirstMessage(id: String, sourceMessageId: String, imageChat: Boolean)

    /** 会话补充提示词。挂载的预设另存于 `conversation_presets`。 */
    @Query("UPDATE conversations SET systemPrompt = :systemPrompt WHERE id = :id")
    suspend fun setSystemPrompt(id: String, systemPrompt: String?)

    @Query("UPDATE conversations SET updatedAt = :now WHERE id = :id")
    suspend fun touch(id: String, now: Long)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM conversations WHERE id IN (:ids)")
    suspend fun deleteAll(ids: List<String>)

    @Query("SELECT COUNT(*) FROM conversations")
    suspend fun count(): Int

    /** 导出用：全量（含未激活的历史版本）。 */
    @Query("SELECT * FROM conversations ORDER BY createdAt ASC")
    suspend fun getAllRaw(): List<ConversationEntity>

    /** 全部标题。「从这里新建对话」生成副本名时用来去重。 */
    @Query("SELECT title FROM conversations")
    suspend fun allTitles(): List<String>

    @Query("SELECT id FROM conversations WHERE id = :id")
    suspend fun findExistingId(id: String): String?

    /**
     * 按**标题**找 id —— 导入时判定"同名"用。
     *
     * 为什么同名要靠标题而不是 id：同一条会话换个设备、或者隔一次导出，id 就变了，
     * 而标题是用户认得出的那个"同一个对话"。
     */
    @Query("SELECT id FROM conversations WHERE title = :title AND id != :exceptId ORDER BY createdAt ASC, id LIMIT 1")
    suspend fun findIdByTitle(title: String, exceptId: String = ""): String?

    /** 导入（覆盖模式）用。会话删除会级联清掉消息 / 预设挂载 / 摘要。 */
    @Query("DELETE FROM conversations")
    suspend fun deleteEverything()
}

/**
 * 搜索命中：会话 + 命中的那条消息正文。
 *
 * [snippet] 为 null 表示只有**标题**命中，没有正文片段可显示。
 */
data class ConversationSearchHit(
    @Embedded val conversation: ConversationEntity,
    val snippet: String?,
    val messageId: String?,
)

data class LinkedConversationRow(val id: String, val title: String, val updatedAt: Long)

data class MessagePathRow(val id: String, val parentId: String, val active: Boolean)

/** No attachments, reasoning, draft, model configuration or timeline data enter retrieval. */
data class LinkedMessageRow(
    val id: String,
    val parentId: String,
    val active: Boolean,
    val excluded: Boolean,
    val status: String,
    val role: String,
    val content: String,
    val createdAt: Long,
)

@Dao
interface MessageDao {

    @Query("""
        SELECT id, parentId, active, excluded, status, role,
            substr(content, max(1, instr(lower(content), lower(:focus)) - 1200), 16000) AS content,
            createdAt FROM messages WHERE conversationId = :conversationId
        ORDER BY createdAt ASC
    """)
    suspend fun linkedMessageRows(conversationId: String, focus: String): List<LinkedMessageRow>

    /**
     * 一个会话的**全部**消息（含所有分支、所有版本）。
     *
     * 树结构在内存里走：会话规模就几百条，一次读回来比递归 CTE 好得多 ——
     * 可测、可读、不受 SQLite 方言差异影响。
     */
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId")
    suspend fun getAllFor(conversationId: String): List<MessageEntity>

    /**
     * 同 [getAllFor]，但把 `attachments` 截断到 [cap] 字符。
     *
     * **兜底用**：图片 base64 能到几兆，而 Android 的 `CursorWindow` 只有 2MB ——
     * 整行塞不进去就抛 `SQLiteBlobTooBigException`，那个会话从此打不开（实测闪退）。
     * 截断之后那一行的附件解析会失败，按约定当"没有附件"，至少正文还能看。
     */
    @Query(
        """
        SELECT id, conversationId, parentId, variantIndex, active, role, content,
               substr(attachments, 1, :cap) AS attachments,
               reasoning, status, errorMessage, model, excluded,
               thinkingMs, ttftMs, tps, tokens_in, tokens_out,
               timeline, stopReason, createdAt
        FROM messages WHERE conversationId = :conversationId
        """,
    )
    suspend fun getAllForCapped(conversationId: String, cap: Int): List<MessageEntity>

    /** 保留 `getAllFor` 沿会话、父节点索引扫描时的同父顺序。 */
    @Query("""
        SELECT id, parentId, active FROM messages
        WHERE conversationId = :conversationId
        ORDER BY parentId, rowid
    """)
    suspend fun pathRows(conversationId: String): List<MessagePathRow>

    @Query("""
        SELECT id FROM messages
        WHERE conversationId = :conversationId AND parentId = :parentId AND variantIndex = :variantIndex
    """)
    suspend fun findVariantId(conversationId: String, parentId: String, variantIndex: Int): String?

    @Query("SELECT COUNT(*) FROM messages WHERE conversationId = :conversationId AND parentId = :parentId")
    suspend fun countSiblings(conversationId: String, parentId: String): Int

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun findById(id: String): MessageEntity?

    /** 同父兄弟里的下一个版本号。 */
    @Query(
        """
        SELECT COALESCE(MAX(variantIndex), -1) + 1 FROM messages
        WHERE conversationId = :conversationId AND parentId = :parentId
        """,
    )
    suspend fun nextVariantIndex(conversationId: String, parentId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(message: MessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(messages: List<MessageEntity>)

    @Query("UPDATE messages SET attachments = :attachments WHERE id = :id")
    suspend fun updateAttachments(id: String, attachments: String?)

    /** 流式期间的 checkpoint 写入（§4.4）。 */
    @Query(
        """
        UPDATE messages
        SET content = :content, reasoning = :reasoning, status = :status, timeline = :timeline
        WHERE id = :id
        """,
    )
    suspend fun checkpoint(
        id: String,
        content: String,
        reasoning: String?,
        status: String,
        timeline: String?,
    )

    @Query(
        """
        UPDATE messages
        SET content = :content, reasoning = :reasoning,
            status = :status, errorMessage = :error,
            ttftMs = :ttftMs, tps = :tps, thinkingMs = :thinkingMs,
            timeline = :timeline, stopReason = :stopReason
        WHERE id = :id
        """,
    )
    suspend fun finish(
        id: String,
        content: String,
        reasoning: String?,
        status: String,
        error: String?,
        ttftMs: Long?,
        tps: Float?,
        thinkingMs: Long?,
        timeline: String?,
        stopReason: String?,
    )

    /**
     * 把卡在 `STREAMING` 的消息判为中断。
     *
     * 进程被杀 / 崩溃时，最后那条 assistant 会永远停在 STREAMING ——
     * 界面上它既没有操作栏也没有长按菜单（`actionable = !streaming`），
     * 用户**删不掉也切不走**，会永久卡在会话里。
     */
    @Query(
        """
        UPDATE messages SET status = :status
        WHERE conversationId = :conversationId AND status = 'STREAMING' AND id NOT IN (:activeReplyIds)
        """,
    )
    suspend fun resolveDanglingStreams(conversationId: String, status: String, activeReplyIds: List<String> = emptyList())

    /** 切换版本：先清掉同父兄弟，再点亮目标。 */
    @Transaction
    suspend fun activate(id: String, conversationId: String, parentId: String) {
        clearActiveSiblings(conversationId, parentId)
        markActive(id)
    }

    @Query("UPDATE messages SET active = 0 WHERE conversationId = :conversationId AND parentId = :parentId")
    suspend fun clearActiveSiblings(conversationId: String, parentId: String)

    @Query("UPDATE messages SET active = 1 WHERE id = :id")
    suspend fun markActive(id: String)

    /**
     * 重试：把这条消息**原地**清空并转回流式。
     *
     * 原地而不是"再生成一个新版本" —— 重试的是同一次请求，用户看到的
     * 还应该是那一格。冒出一个 `‹ 1/2 ›` 只会让人以为换了答案。
     */
    @Query(
        """
        UPDATE messages
        SET content = '', reasoning = NULL, model = :model,
            status = :status, errorMessage = NULL,
            timeline = NULL, stopReason = NULL
        WHERE id = :id
        """,
    )
    suspend fun resetForRetry(id: String, model: String?, status: String)

    /**
     * 续写：把这条回复重新标成流式，**内容一个字都不动**。
     *
     * 与 [resetForRetry] 的区别就是"清不清空"。续写是接着写，
     * 清空等于把用户想续的那半篇文章删了。
     */
    @Query(
        """
        UPDATE messages
        SET status = :status, errorMessage = NULL, stopReason = NULL
        WHERE id = :id
        """,
    )
    suspend fun resumeStreaming(id: String, status: String)

    @Query("DELETE FROM messages WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("SELECT id FROM messages WHERE conversationId IN (:conversationIds)")
    suspend fun idsInConversations(conversationIds: List<String>): List<String>

    @Query("SELECT COUNT(*) FROM messages WHERE conversationId = :conversationId")
    suspend fun countFor(conversationId: String): Int

    /** 导出用：全量（含所有分支与版本）。 */
    @Query("SELECT * FROM messages")
    suspend fun getAllRaw(): List<MessageEntity>

    @Query("SELECT id FROM messages WHERE id = :id")
    suspend fun findExistingId(id: String): String?
}

@Dao
interface PresetDao {

    @Query("SELECT * FROM presets ORDER BY sortOrder ASC, createdAt ASC")
    fun observeAll(): Flow<List<PresetEntity>>

    @Query("SELECT * FROM presets ORDER BY sortOrder ASC, createdAt ASC")
    suspend fun getAll(): List<PresetEntity>

    @Query("SELECT * FROM presets WHERE id = :id")
    suspend fun findById(id: String): PresetEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(preset: PresetEntity)

    @Query("DELETE FROM presets WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT COUNT(*) FROM presets")
    suspend fun count(): Int
}

@Dao
interface ConversationPresetDao {

    @Query("SELECT * FROM conversation_presets WHERE conversationId = :conversationId ORDER BY sortOrder ASC")
    suspend fun getFor(conversationId: String): List<ConversationPresetEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<ConversationPresetEntity>)

    @Query("DELETE FROM conversation_presets WHERE conversationId = :conversationId")
    suspend fun clear(conversationId: String)

    /** 导出用：全量。 */
    @Query("SELECT * FROM conversation_presets")
    suspend fun getAllRaw(): List<ConversationPresetEntity>
}

@Dao
interface CompactionDao {

    @Query("SELECT * FROM compactions WHERE conversationId = :conversationId")
    suspend fun getFor(conversationId: String): List<CompactionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(compaction: CompactionEntity)

    @Update
    suspend fun update(compaction: CompactionEntity)

    @Query("DELETE FROM compactions WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface DraftDao {

    @Query("SELECT conversationId FROM drafts WHERE conversationId != '' AND text != ''")
    fun observeConversationIds(): Flow<List<String>>

    @Query("SELECT * FROM drafts WHERE conversationId = :key")
    suspend fun find(key: String): DraftEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(draft: DraftEntity)

    /** 空草稿不占行 —— 删掉，别留一堆空壳（§4.2）。 */
    @Query("DELETE FROM drafts WHERE conversationId = :key")
    suspend fun clear(key: String)

    /** 会话被删时同步清掉它的草稿。 */
    @Query("DELETE FROM drafts WHERE conversationId IN (:keys)")
    suspend fun clearAll(keys: List<String>)

    /** 「删除所有对话」连草稿一起清 —— 留着就是没人读的死数据。 */
    @Query("DELETE FROM drafts")
    suspend fun clearEverything()

    /** 验收 / 诊断用。 */
    @Query("SELECT COUNT(*) FROM drafts")
    suspend fun count(): Int
}
/**
 * 落盘图片的引用表（见 [AttachmentRefEntity]）。
 *
 * 只有三件事：登记、按会话查、按会话删。**刻意不做"全表 JOIN 消息"** ——
 * 那是为了避开 messages.attachments 那列大 JSON。
 */
@Dao
interface AttachmentRefDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(refs: List<AttachmentRefEntity>)

    @Query("SELECT path FROM attachment_refs WHERE conversationId = :conversationId")
    suspend fun pathsOf(conversationId: String): List<String>

    @Query("SELECT DISTINCT path FROM attachment_refs")
    suspend fun allPaths(): List<String>

    @Query("SELECT DISTINCT path FROM attachment_refs WHERE path IN (:paths)")
    suspend fun sharedPaths(paths: List<String>): List<String>

    @Query("DELETE FROM attachment_refs WHERE conversationId = :conversationId")
    suspend fun clear(conversationId: String)

    @Query("DELETE FROM attachment_refs WHERE conversationId IN (:ids)")
    suspend fun clearAll(ids: List<String>)

    @Query("DELETE FROM attachment_refs")
    suspend fun clearEverything()
}
