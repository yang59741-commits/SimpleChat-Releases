package com.simplechat.app.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * 跨会话检索的全文索引（v9）。
 *
 * `tokens` 是 App 侧切好的词（见 `SearchTokens`），FTS4 的 `simple` 分词器只按空格收下。
 * 其余四列不进倒排，只是随命中一起带回来，省一次回表。
 *
 * ⚠️ `tokens` 必须是**最后一列**：`matchinfo` 按列序给出统计，打分固定读第 4 列。
 */
@Fts4(notIndexed = ["conversationId", "refId", "kind", "createdAt"])
@Entity(tableName = "search_fts")
data class SearchFtsEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "rowid") val rowId: Long = 0,
    val conversationId: String,
    /** 消息 id；标题 / 摘要行是会话 id。 */
    val refId: String,
    /** t 标题 · s 摘要 · u 用户消息 · a 助手消息 */
    val kind: String,
    val createdAt: Long,
    val tokens: String,
)

/**
 * 索引行的反查表：`refKey`（`m:<消息>` / `t:<会话>` / `s:<会话>`）→ FTS 的 docid。
 *
 * FTS 表按非索引列删除是全表扫，按 docid 删才是 O(log n)；这张表就是为它存在的。
 */
@Entity(tableName = "search_refs", indices = [Index("conversationId")])
data class SearchRefEntity(
    @PrimaryKey val refKey: String,
    val docid: Long,
    val conversationId: String,
)

/**
 * 待重建索引的键。由触发器写入（消息 / 标题 / 摘要的增删改），由 `ChatRepository` 的索引器清空。
 *
 * 写路径因此只多一条小插入，切词这类慢活全部挪到后台批处理。
 * `c:<会话>` 表示整会话已删除。
 */
@Entity(tableName = "search_dirty")
data class SearchDirtyEntity(@PrimaryKey val dirtyKey: String)

/**
 * 会话摘要：一两句话 + 关键词（含同义 / 上位词），由小模型在会话告一段落时生成。
 *
 * 用途有二：进全文索引（让「上次那个减肥的事」也能找到写着「减脂」的会话），
 * 以及在候选列表里替代零碎片段，帮模型判断该读哪一个。
 *
 * 刻意**不设外键**：`conversations` 的 upsert 走 REPLACE，带级联的外键会在那一下被清掉。
 * 会话删除时由触发器顺带删除摘要。摘要可再生，不进备份。
 */
@Entity(tableName = "conversation_summaries")
data class ConversationSummaryEntity(
    @PrimaryKey val conversationId: String,
    val summary: String,
    /** 以「、」分隔。 */
    val keywords: String,
    /** 生成时活动路径上的消息数。 */
    val messageCount: Int,
    /** 生成时活动路径上的最后一条消息；它不在路径上了（改写 / 切分支）就该重写。 */
    val throughMessageId: String,
    val updatedAt: Long,
)

data class SearchMatchRow(
    val conversationId: String,
    val refId: String,
    val kind: String,
    val createdAt: Long,
    val info: ByteArray?,
)

data class SearchSourceMessage(
    val id: String,
    val conversationId: String,
    val role: String,
    val status: String,
    val excluded: Boolean,
    val content: String,
    val createdAt: Long,
    val hasTextAttachments: Boolean = false,
)

data class EmbeddingUserRow(
    val id: String,
    val conversationId: String,
    val content: String,
    val createdAt: Long,
    val hasTextAttachments: Boolean = false,
)

@Dao
interface SearchDao {

    @Query("SELECT dirtyKey FROM search_dirty LIMIT :limit")
    suspend fun dirty(limit: Int): List<String>

    @Query("SELECT COUNT(*) FROM search_dirty")
    suspend fun dirtyCount(): Int

    @Query("DELETE FROM search_dirty WHERE dirtyKey IN (:keys)")
    suspend fun clearDirty(keys: List<String>)

    @Query("INSERT OR IGNORE INTO search_dirty(dirtyKey) VALUES (:dirtyKey)")
    suspend fun markDirty(dirtyKey: String)

    @Query("SELECT docid FROM search_refs WHERE refKey = :refKey")
    suspend fun docidOf(refKey: String): Long?

    @Query("DELETE FROM search_fts WHERE rowid = :docid")
    suspend fun deleteDoc(docid: Long)

    @Query("DELETE FROM search_refs WHERE refKey = :refKey")
    suspend fun deleteRef(refKey: String)

    @Query("DELETE FROM search_fts WHERE rowid IN (SELECT docid FROM search_refs WHERE conversationId = :conversationId)")
    suspend fun deleteDocsOf(conversationId: String)

    @Query("DELETE FROM search_refs WHERE conversationId = :conversationId")
    suspend fun deleteRefsOf(conversationId: String)

    @Insert
    suspend fun insertDoc(doc: SearchFtsEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRef(ref: SearchRefEntity)

    @Query("""
        SELECT id, conversationId, role, status, excluded, substr(content, 1, 200000) AS content, createdAt,
            CASE WHEN instr(coalesce(attachments, ''), '"kind":"TEXT"') > 0 THEN 1 ELSE 0 END AS hasTextAttachments
        FROM messages WHERE id = :id
            AND EXISTS (SELECT 1 FROM conversations WHERE id = messages.conversationId AND tavernChat = 0)
    """)
    suspend fun sourceMessage(id: String): SearchSourceMessage?

    /** 安全读取带文本附件（含图片视觉描述）的受限切片，绝不触碰大 Base64 图片以免 CursorWindow 溢出。 */
    @Query("""
        SELECT CASE
            WHEN length(attachments) <= 262144 THEN attachments
            ELSE substr(attachments, max(1, instr(attachments, '"kind":"TEXT"') - 256), 131072)
        END FROM messages WHERE id = :id
            AND EXISTS (SELECT 1 FROM conversations WHERE id = messages.conversationId AND tavernChat = 0)
    """)
    suspend fun sourceTextAttachmentChunk(id: String): String?

    @Query("SELECT title FROM conversations WHERE id = :id AND tavernChat = 0")
    suspend fun title(id: String): String?

    @Query("""
        SELECT conversationId, refId, kind, createdAt, matchinfo(search_fts, 'pcnalx') AS info
        FROM search_fts WHERE search_fts MATCH :match AND conversationId != :currentId
        ORDER BY rowid DESC
        LIMIT 3000
    """)
    suspend fun match(match: String, currentId: String): List<SearchMatchRow>

    @Query("""
        SELECT conversationId, refId, kind, createdAt, matchinfo(search_fts, 'pcnalx') AS info
        FROM search_fts WHERE search_fts MATCH :match
        ORDER BY rowid DESC
        LIMIT 3000
    """)
    suspend fun matchAll(match: String): List<SearchMatchRow>

    /** 导入（覆盖模式）后整库重建用。 */
    @Query("DELETE FROM search_fts")
    suspend fun clearDocs()

    @Query("DELETE FROM search_refs")
    suspend fun clearRefs()

    @Query("""
        INSERT OR IGNORE INTO search_dirty(dirtyKey)
        SELECT 'm:' || id FROM messages WHERE role IN ('user', 'assistant') AND status IN ('DONE', 'STOPPED') AND excluded = 0
            AND EXISTS (SELECT 1 FROM conversations WHERE id = messages.conversationId AND tavernChat = 0)
    """)
    suspend fun seedMessages()

    @Query("INSERT OR IGNORE INTO search_dirty(dirtyKey) SELECT 't:' || id FROM conversations WHERE tavernChat = 0")
    suspend fun seedTitles()

    @Query("""
        INSERT OR IGNORE INTO search_dirty(dirtyKey)
        SELECT 's:' || s.conversationId FROM conversation_summaries s
        JOIN conversations c ON c.id = s.conversationId WHERE c.tavernChat = 0
    """)
    suspend fun seedSummaries()

    @Query("""
        SELECT id, conversationId, substr(content, 1, 2000) AS content, createdAt,
            CASE WHEN instr(coalesce(attachments, ''), '"kind":"TEXT"') > 0 THEN 1 ELSE 0 END AS hasTextAttachments
        FROM messages
        WHERE role = 'user' AND active = 1 AND excluded = 0 AND status IN ('DONE', 'STOPPED')
            AND EXISTS (SELECT 1 FROM conversations WHERE id = messages.conversationId AND tavernChat = 0)
        ORDER BY createdAt DESC
        LIMIT :limit
    """)
    suspend fun activeUserMessagesForEmbedding(limit: Int): List<EmbeddingUserRow>
}

/** 摘要候选：会话头 + 已有摘要（可能为空）。 */
data class SummaryCandidateRow(
    val id: String,
    val title: String,
    val updatedAt: Long,
)

@Dao
interface SummaryDao {

    @Query("""
        SELECT s.* FROM conversation_summaries s JOIN conversations c ON c.id = s.conversationId
        WHERE s.conversationId = :conversationId AND c.tavernChat = 0
    """)
    suspend fun find(conversationId: String): ConversationSummaryEntity?

    @Query("""
        SELECT s.* FROM conversation_summaries s JOIN conversations c ON c.id = s.conversationId
        WHERE s.conversationId IN (:ids) AND c.tavernChat = 0
    """)
    suspend fun findAll(ids: List<String>): List<ConversationSummaryEntity>

    @Query("SELECT s.* FROM conversation_summaries s JOIN conversations c ON c.id = s.conversationId WHERE c.tavernChat = 0")
    suspend fun getAll(): List<ConversationSummaryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(summary: ConversationSummaryEntity)

    /** 自上次摘要以来又更新过（或从未摘要）的会话，最近更新的在前。 */
    @Query("""
        SELECT c.id, c.title, c.updatedAt FROM conversations c
        LEFT JOIN conversation_summaries s ON s.conversationId = c.id
        WHERE c.id != :exceptId AND c.tavernChat = 0 AND (s.conversationId IS NULL OR s.updatedAt < c.updatedAt)
        ORDER BY c.updatedAt DESC LIMIT :limit
    """)
    suspend fun stale(exceptId: String, limit: Int): List<SummaryCandidateRow>
}
