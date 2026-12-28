package com.simplechat.app.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

// 从根沿当前分支向下，旧库同父多条 active 时选最先插入的一条。
// 不在遍历途中按日期、排除标记或状态截断，避免漏掉合格的后代。
private const val ZINE_PATH = """
    WITH RECURSIVE currentPath(conversationId, id) AS (
        SELECT DISTINCT m.conversationId, '' FROM messages m
        JOIN conversations c ON c.id = m.conversationId
        WHERE c.tavernChat = 0 AND m.createdAt BETWEEN :since AND :until
        UNION
        SELECT p.conversationId, child.id FROM currentPath AS p
        JOIN messages AS child ON child.rowid = (
            SELECT m.rowid FROM messages AS m
            WHERE m.conversationId = p.conversationId AND m.parentId = p.id AND m.active = 1
            ORDER BY m.rowid LIMIT 1
        )
    )
"""

private const val ZINE_VISIBLE_MESSAGES = """
    FROM currentPath AS p JOIN messages AS m ON m.id = p.id AND m.conversationId = p.conversationId
    WHERE m.excluded = 0 AND m.status IN ('DONE', 'STOPPED') AND m.createdAt BETWEEN :since AND :until
"""

private const val PAIR_COLUMNS = """
    SELECT a.id AS replyId, a.conversationId, substr(u.content,1,361) AS user,
           substr(a.content,1,512) AS assistant, a.createdAt
"""
private const val PAIR_TABLES = """
    FROM messages a JOIN messages u ON u.id = a.parentId AND u.conversationId = a.conversationId
    JOIN conversations c ON c.id = a.conversationId
"""
private const val PAIR_ACCESS = """
    a.companionScope = :scope AND a.createdAt BETWEEN :since AND :until
    AND a.createdAt < :before AND u.createdAt < :before AND u.createdAt > 0
    AND a.role = 'assistant' AND u.role = 'user' AND a.active = 1 AND u.active = 1
    AND a.status = 'DONE' AND u.status = 'DONE' AND a.excluded = 0 AND u.excluded = 0
    AND c.tavernChat = 0 AND c.adventureState IS NULL AND c.mode = 'CREATIVE'
    AND coalesce(c.imageChat,0) = 0 AND c.id NOT IN (:paused)
"""

@Dao
interface MessageDao {

    @Query("""
        $ZINE_PATH
        SELECT m.id, m.conversationId, m.role, substr(m.content, 1, 600) AS content, m.model, m.createdAt
        $ZINE_VISIBLE_MESSAGES
        ORDER BY m.createdAt, m.rowid
    """)
    suspend fun zineMessagesBetween(since: Long, until: Long): List<ZineMessageRow>

    @Query("""
        $ZINE_PATH
        SELECT EXISTS(SELECT 1 $ZINE_VISIBLE_MESSAGES AND m.role = 'user' COLLATE NOCASE)
    """)
    suspend fun hasZineUserMessageBetween(since: Long, until: Long): Boolean

    /** 书架草稿只统计聊天日和轮次，保留行标识与顺序，不读取或缓存正文。 */
    @Query("""
        $ZINE_PATH
        SELECT m.id, m.conversationId, m.role, '' AS content, m.model, m.createdAt
        $ZINE_VISIBLE_MESSAGES
        AND (m.role = 'user' COLLATE NOCASE OR m.model = :voiceModel)
        ORDER BY m.createdAt, m.rowid
    """)
    suspend fun zineDraftMessagesBetween(since: Long, until: Long, voiceModel: String): List<ZineMessageRow>

    @Query("""
        SELECT id, parentId, active, excluded, status, role,
            substr(content, max(1, instr(lower(content), lower(:focus)) - 1200), 16000) AS content,
            createdAt,
            CASE WHEN :digestView AND role = 'assistant' THEN
                CASE WHEN length(content) > 16000 OR instr(lower(content), lower(:focus)) > 1201 THEN
                    (SELECT d.contentHash FROM message_digests d
                     WHERE d.messageId = messages.id AND d.conversationId = messages.conversationId)
                END
            END AS windowDigestHash
        FROM messages WHERE conversationId = :conversationId
            AND EXISTS (SELECT 1 FROM conversations WHERE id = :conversationId AND tavernChat = 0)
        ORDER BY createdAt ASC
    """)
    suspend fun linkedMessageRows(conversationId: String, focus: String, digestView: Boolean = false): List<LinkedMessageRow>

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
               timeline, stopReason, createdAt, companionScope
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

    @Query("SELECT id, createdAt FROM messages WHERE conversationId = :conversationId AND role = 'user'")
    suspend fun studioPromptTimes(conversationId: String): List<StudioPromptTime>

    /** 迷你分支树查询：加载本会话全部消息节点（含所有分支）的轻量预览。 */
    @Query("""
        SELECT id, parentId, variantIndex, active, role,
               substr(content, 1, 140) AS content, model, createdAt
        FROM messages
        WHERE conversationId = :conversationId
        ORDER BY createdAt ASC, variantIndex ASC
    """)
    suspend fun branchTreeRows(conversationId: String): List<BranchTreeRow>

    /** 本地 Token 消费账本统计查询：仅拉取统计列与正文字符长度。 */
    @Query("""
        SELECT id, conversationId, role, model,
               tokens_in AS tokensIn, tokens_out AS tokensOut,
               length(content) AS contentLen, createdAt
        FROM messages
        WHERE status IN ('DONE', 'STOPPED') AND createdAt >= :sinceEpochMs
        ORDER BY createdAt DESC
    """)
    suspend fun tokenUsageRowsSince(sinceEpochMs: Long): List<TokenUsageRow>

    @Query("""
        SELECT id, conversationId, role, model,
               tokens_in AS tokensIn, tokens_out AS tokensOut,
               length(content) AS contentLen, createdAt
        FROM messages
        WHERE status IN ('DONE', 'STOPPED') AND createdAt BETWEEN :sinceEpochMs AND :untilEpochMs
        ORDER BY createdAt DESC
    """)
    suspend fun tokenUsageRowsBetween(sinceEpochMs: Long, untilEpochMs: Long): List<TokenUsageRow>

    @Query("""
        SELECT id FROM messages
        WHERE conversationId = :conversationId AND parentId = :parentId AND variantIndex = :variantIndex
    """)
    suspend fun findVariantId(conversationId: String, parentId: String, variantIndex: Int): String?

    @Query("SELECT COUNT(*) FROM messages WHERE conversationId = :conversationId AND parentId = :parentId")
    suspend fun countSiblings(conversationId: String, parentId: String): Int

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun findById(id: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE id IN (:ids)")
    suspend fun findByIds(ids: List<String>): List<MessageEntity>

    @Query(
        """
        SELECT id, conversationId, parentId, variantIndex, active, role, content,
               substr(attachments, 1, :cap) AS attachments,
               reasoning, status, errorMessage, model, excluded,
               thinkingMs, ttftMs, tps, tokens_in, tokens_out,
               timeline, stopReason, createdAt, companionScope
        FROM messages WHERE id IN (:ids)
        """,
    )
    suspend fun findByIdsCapped(ids: List<String>, cap: Int): List<MessageEntity>

    @Query("SELECT id, conversationId, content, excluded, status FROM messages WHERE id IN (:ids)")
    suspend fun findSearchSnippetsByIds(ids: List<String>): List<SearchSnippetRow>

    /** Use the (companionScope, createdAt) index. Check the ancestor chain before ranking. */
    @Query("""
        $PAIR_COLUMNS $PAIR_TABLES WHERE $PAIR_ACCESS
        ORDER BY a.createdAt DESC, a.rowid DESC LIMIT :limit
    """)
    suspend fun companionEvidence(
        scope: String, before: Long, paused: List<String> = listOf(""),
        since: Long = 1, until: Long = before - 1, limit: Int = 96,
    ): List<CompanionEvidence>

    // Keep the tiny follow-up list as the outer loop. Otherwise SQLite prefers
    // scanning all turns in the role's time range over the id index.
    @Query("""
        $PAIR_COLUMNS
        FROM (SELECT rowid AS rid FROM messages WHERE id IN (:ids) LIMIT 8) wanted
        CROSS JOIN messages a ON a.rowid = wanted.rid
        JOIN messages u ON u.id = a.parentId AND u.conversationId = a.conversationId
        JOIN conversations c ON c.id = a.conversationId
        WHERE $PAIR_ACCESS
    """)
    suspend fun companionByIds(
        scope: String, before: Long, paused: List<String>, ids: List<String>,
        since: Long = 1, until: Long = before - 1,
    ): List<CompanionEvidence>

    // Match the user's words, never a title or a generated summary. Keep the FTS posting
    // list outermost and apply scope/permissions BEFORE the limit, even on a shared topic.
    @Query("""
        $PAIR_COLUMNS
        FROM search_fts
        CROSS JOIN messages u ON u.id = search_fts.refId AND u.conversationId = search_fts.conversationId
        CROSS JOIN messages a INDEXED BY index_messages_conversationId_parentId
            ON a.conversationId = u.conversationId AND a.parentId = u.id
        CROSS JOIN conversations c ON c.id = a.conversationId
        WHERE search_fts MATCH :match AND search_fts.kind = 'u' AND $PAIR_ACCESS
          AND NOT EXISTS (SELECT 1 FROM search_dirty WHERE dirtyKey = 'm:' || u.id)
        ORDER BY search_fts.rowid DESC LIMIT :limit
    """)
    suspend fun companionMatches(
        scope: String, before: Long, paused: List<String>, match: String,
        since: Long, until: Long, limit: Int,
    ): List<CompanionEvidence>

    @Query(
        """
        SELECT id, conversationId, parentId, variantIndex, content, status, errorMessage,
               reasoning, stopReason, ttftMs, tps, thinkingMs,
               CASE WHEN attachments IS NULL THEN '' ELSE substr(attachments, 1, 65536) END AS attachmentsPreview,
               length(coalesce(attachments, '')) AS attachmentsLen
        FROM messages WHERE id IN (:ids)
        """,
    )
    suspend fun imageSyncStatesByIds(ids: List<String>): List<ImageSyncStateRow>

    @Query(
        """
        SELECT timeline FROM messages
        WHERE conversationId = :conversationId AND parentId = :parentId AND active = 1 AND role = 'assistant'
        ORDER BY rowid LIMIT 1
        """,
    )
    suspend fun findActiveAssistantTimeline(conversationId: String, parentId: String): String?

    @Query(
        """
        SELECT * FROM messages
        WHERE conversationId = :conversationId AND parentId = :parentId AND active = 1
        ORDER BY rowid LIMIT 1
        """,
    )
    suspend fun findActiveChild(conversationId: String, parentId: String): MessageEntity?

    @Query(
        """
        SELECT id, conversationId, parentId, variantIndex, active, role, content,
               substr(attachments, 1, :cap) AS attachments,
               reasoning, status, errorMessage, model, excluded,
               thinkingMs, ttftMs, tps, tokens_in, tokens_out,
               timeline, stopReason, createdAt, companionScope
        FROM messages
        WHERE conversationId = :conversationId AND parentId = :parentId AND active = 1
        ORDER BY rowid LIMIT 1
        """,
    )
    suspend fun findActiveChildCapped(conversationId: String, parentId: String, cap: Int): MessageEntity?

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
            tokens_in = COALESCE(:tokensIn, tokens_in),
            tokens_out = COALESCE(:tokensOut, tokens_out),
            timeline = :timeline, stopReason = :stopReason, companionScope = :companionScope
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
        tokensIn: Int? = null,
        tokensOut: Int? = null,
        companionScope: String? = null,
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

    @Query("UPDATE messages SET status = 'STOPPED' WHERE id = :id AND status = 'STREAMING'")
    suspend fun stopDanglingReply(id: String)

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

    /** 上一轮的最后一次写入可能还没完成；用用户已看到的前缀开始续写。 */
    @Query(
        """
        UPDATE messages
        SET content = :content, reasoning = :reasoning, timeline = :timeline,
            status = 'STREAMING', errorMessage = NULL, stopReason = NULL
        WHERE id = :id
        """,
    )
    suspend fun resumeStreaming(id: String, content: String, reasoning: String?, timeline: String?)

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

    @Query("SELECT COUNT(*) FROM messages WHERE conversationId = :conversationId AND id IN (:ids)")
    suspend fun countExistingMessages(conversationId: String, ids: List<String>): Int

    /** 侧边栏生图会话首图兜底查询：只取消息 id，避免大附件 JSON 溢出 CursorWindow。 */
    @Query("""
        SELECT id FROM messages
        WHERE conversationId = :conversationId
          AND role = 'assistant'
          AND active = 1
          AND attachments IS NOT NULL
          AND attachments != ''
          AND attachments != '[]'
        ORDER BY createdAt ASC, rowid ASC
        LIMIT 8
    """)
    suspend fun earliestAssistantAttachmentMessageIds(conversationId: String): List<String>
}
