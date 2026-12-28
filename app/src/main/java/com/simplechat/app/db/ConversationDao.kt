package com.simplechat.app.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

data class ConversationAnchor(val id: String, val conversationId: String, val messageCount: Int)

@Dao
interface ConversationDao {

    // 未选中分支的后代也可能 active。沿父链验证到根，沿用 activeEvidence 的首个活动子节点顺序。
    // UNION 让损坏的循环路径终止。排除的中间节点仍可穿过，但不计入摘要覆盖的消息数。
    @Query("""
        WITH RECURSIVE ancestors(anchor, conversationId, id, parentId, visible) AS (
            SELECT m.id, m.conversationId, m.id, m.parentId, 1
            FROM messages m JOIN conversations c ON c.id = m.conversationId
            WHERE m.id IN (:ids) AND c.tavernChat = 0 AND m.active = 1
                AND m.excluded = 0 AND m.role IN ('user','assistant') AND m.status IN ('DONE','STOPPED')
            UNION
            SELECT a.anchor, a.conversationId, m.id, m.parentId,
                CASE WHEN m.excluded = 0 AND m.role IN ('user','assistant') AND m.status IN ('DONE','STOPPED')
                     THEN 1 ELSE 0 END
            FROM ancestors a JOIN messages m ON m.id = a.parentId AND m.conversationId = a.conversationId
            WHERE a.parentId != '' AND m.active = 1
        )
        SELECT a.anchor AS id, a.conversationId, SUM(a.visible) AS messageCount
        FROM ancestors a
        GROUP BY a.anchor, a.conversationId
        HAVING MAX(a.parentId = '') = 1 AND MIN(a.id = (
            SELECT m.id FROM messages m
            WHERE m.conversationId = a.conversationId AND m.parentId = a.parentId AND m.active = 1
            ORDER BY m.createdAt, m.rowid LIMIT 1
        )) = 1
    """)
    suspend fun activeAnchors(ids: List<String>): List<ConversationAnchor>

    // Many candidate turns may share a long prefix. Visit each ancestor once, then
    // descend only through those prefixes in the same order as activeEvidence.
    @Query("""
        WITH RECURSIVE ancestors(id, conversationId, parentId) AS (
            SELECT id, conversationId, parentId FROM messages
            WHERE id IN (:ids) AND active = 1
            UNION
            SELECT p.id, p.conversationId, p.parentId FROM ancestors a
            JOIN messages p ON p.id = a.parentId AND p.conversationId = a.conversationId
            WHERE a.parentId != '' AND p.active = 1
        ), live(id, conversationId) AS (
            SELECT DISTINCT '', conversationId FROM ancestors WHERE parentId = ''
            UNION
            SELECT a.id, a.conversationId FROM live l JOIN ancestors a
              ON a.conversationId = l.conversationId AND a.parentId = l.id
            WHERE a.id = (
                SELECT m.id FROM messages m
                WHERE m.conversationId = l.conversationId AND m.parentId = l.id AND m.active = 1
                ORDER BY m.createdAt, m.rowid LIMIT 1
            )
        )
        SELECT id FROM live WHERE id IN (:ids)
    """)
    suspend fun activeCompanionReplies(ids: List<String>): List<String>

    /** 每轮目录只读现有 FTS，不等待索引构建，不加载消息正文或附件。 */
    @Query("""
        SELECT conversationId, refId, kind, createdAt, matchinfo(search_fts, 'pcnalx') AS info
        FROM search_fts WHERE search_fts MATCH :match AND conversationId NOT IN (:skip)
            AND (:since IS NULL OR (kind IN ('u','a') AND CAST(createdAt AS INTEGER) BETWEEN :since AND :until))
            AND NOT EXISTS (SELECT 1 FROM search_dirty WHERE dirtyKey =
                CASE WHEN search_fts.kind IN ('t','s') THEN search_fts.kind ELSE 'm' END || ':' || search_fts.refId)
            AND EXISTS (SELECT 1 FROM messages m WHERE m.conversationId = search_fts.conversationId
                AND m.active = 1 AND m.excluded = 0 AND m.status IN ('DONE','STOPPED'))
        ORDER BY rowid DESC LIMIT 96
    """)
    suspend fun directoryMatches(
        match: String, skip: List<String>, since: Long? = null, until: Long? = null,
    ): List<SearchMatchRow>

    // Called only on an explicit date request with too few keyword hits. Use the
    // conversation index and return only message ids to verify the active branch.
    @Query("""
        SELECT m.id FROM conversations c CROSS JOIN messages m ON m.rowid = (
            SELECT t.rowid FROM messages t WHERE t.conversationId = c.id
              AND t.createdAt BETWEEN :since AND :until
              AND t.active = 1 AND t.excluded = 0 AND t.role IN ('user','assistant') AND t.status IN ('DONE','STOPPED')
            ORDER BY t.createdAt DESC, t.rowid DESC LIMIT 1
        )
        WHERE c.id NOT IN (:skip) AND c.tavernChat = 0 AND c.updatedAt >= :since
        ORDER BY m.createdAt DESC, c.id LIMIT 12
    """)
    suspend fun directoryPeriodAnchors(skip: List<String>, since: Long, until: Long): List<String>

    @Query("SELECT title FROM conversations WHERE id = :id")
    suspend fun findTitle(id: String): String?

    @Query("SELECT tavernChat FROM conversations WHERE id = :id")
    suspend fun isFictionalChat(id: String): Boolean?

    @Query("SELECT id, title, updatedAt, tavernChat FROM conversations WHERE id = :id AND tavernChat = 0")
    suspend fun linkedHeader(id: String): LinkedConversationRow?

    @Query("SELECT id, title, updatedAt, tavernChat FROM conversations WHERE id != :currentId AND tavernChat = 0 AND instr(lower(title), lower(:term)) > 0 ORDER BY updatedAt DESC LIMIT 15")
    suspend fun linkedTitleCandidates(currentId: String, term: String): List<LinkedConversationRow>

    @Query("SELECT id, title, updatedAt, tavernChat FROM conversations WHERE id IN (:ids) AND tavernChat = 0")
    suspend fun linkedHeaders(ids: List<String>): List<LinkedConversationRow>

    @Query("SELECT id, title, updatedAt, tavernChat FROM conversations WHERE tavernChat = 0 ORDER BY updatedAt DESC")
    suspend fun allLinkedHeaders(): List<LinkedConversationRow>

    @Query("SELECT id, title, updatedAt, tavernChat FROM conversations ORDER BY createdAt ASC, id")
    suspend fun importCandidates(): List<LinkedConversationRow>

    /**
     * 无关键词时的近期会话概览：只取至少有一条可用消息的其他会话，按最近更新排序。
     * [since] / [until]（毫秒，含端点）限定「这段时间里有过消息」的会话。
     */
    @Query("""
        SELECT c.id, c.title, c.updatedAt, c.tavernChat FROM conversations c
        WHERE c.id != :currentId AND c.tavernChat = 0 AND EXISTS (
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
        SELECT c.id, c.title, c.updatedAt, c.tavernChat FROM conversations c
        WHERE c.id != :currentId AND c.tavernChat = 0 AND EXISTS (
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

    @Query("SELECT id FROM conversations")
    fun observeAllIds(): Flow<List<String>>

    @Query("SELECT id FROM conversations")
    suspend fun allIds(): List<String>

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

    @Query("UPDATE conversations SET pinned = :pinned, pinnedAt = :pinnedAt WHERE id IN (:ids)")
    suspend fun setPinnedAll(ids: List<String>, pinned: Boolean, pinnedAt: Long?)

    /** 语义向量同步用的轻量源库水位，避免无变更时全表扫 3000 条消息计算 SHA-256。 */
    @Query(
        """
        SELECT
            (SELECT COUNT(*) FROM conversations) AS conversationCount,
            (SELECT COALESCE(MAX(updatedAt), 0) FROM conversations) AS conversationMaxUpdatedAt,
            (SELECT COUNT(*) FROM conversation_summaries) AS summaryCount,
            (SELECT COALESCE(MAX(updatedAt), 0) FROM conversation_summaries) AS summaryMaxUpdatedAt,
            (SELECT COUNT(*) FROM messages) AS messageCount,
            (SELECT COALESCE(MAX(rowid), 0) FROM messages) AS messageMaxRowId
        """,
    )
    suspend fun semanticWatermark(): SemanticWatermarkRow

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
