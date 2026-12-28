package com.simplechat.app.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface PresetDao {
    @Query("UPDATE presets SET sortOrder = :position WHERE id = :id")
    suspend fun setPosition(id: String, position: Int)

    @Query("SELECT * FROM presets ORDER BY sortOrder ASC, createdAt ASC")
    fun observeAll(): Flow<List<PresetEntity>>

    @Query("SELECT * FROM presets ORDER BY sortOrder ASC, createdAt ASC")
    suspend fun getAll(): List<PresetEntity>

    @Query("SELECT * FROM presets WHERE id = :id")
    suspend fun findById(id: String): PresetEntity?

    // SQLite REPLACE 会先删除旧行，级联清掉所有已挂载该预设的会话关联。
    @Upsert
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

    @Query("SELECT * FROM compactions WHERE conversationId = :conversationId ORDER BY updatedAt ASC, createdAt ASC")
    suspend fun getFor(conversationId: String): List<CompactionEntity>

    @Query("SELECT * FROM compactions ORDER BY updatedAt ASC, createdAt ASC")
    suspend fun getAllRaw(): List<CompactionEntity>

    @Query("SELECT conversationId FROM compactions WHERE id = :id LIMIT 1")
    suspend fun findConversationId(id: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(compaction: CompactionEntity)

    @Update
    suspend fun update(compaction: CompactionEntity)

    @Query("DELETE FROM compactions WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM compactions WHERE conversationId = :conversationId")
    suspend fun deleteForConversation(conversationId: String)
}

@Dao
interface DraftDao {

    @Query("""
        SELECT conversationId FROM drafts WHERE conversationId != '' AND
        (text != '' OR EXISTS (SELECT 1 FROM draft_attachments WHERE conversationId = drafts.conversationId))
    """)
    fun observeConversationIds(): Flow<List<String>>

    @Query("SELECT coalesce(substr(CAST(text AS BLOB), :offset, :size), X'') FROM drafts WHERE conversationId = :key")
    suspend fun readTextChunk(key: String, offset: Int, size: Int): ByteArray?

    @Query("SELECT title FROM drafts WHERE conversationId = :key")
    suspend fun findTitle(key: String): String?

    @Query("UPDATE drafts SET title = :title, updatedAt = :now WHERE conversationId = :key")
    suspend fun updateTitle(key: String, title: String?, now: Long): Int

    @Query("""
        DELETE FROM drafts WHERE conversationId = :key AND text = '' AND title IS NULL
        AND NOT EXISTS (SELECT 1 FROM draft_attachments WHERE conversationId = :key)
    """)
    suspend fun clearIfEmpty(key: String)

    // REPLACE 会先删除旧行，连带清空不需要改写的附件。
    @Upsert
    suspend fun upsert(draft: DraftEntity)

    @Query("SELECT EXISTS(SELECT 1 FROM draft_attachments WHERE instr(payload, CAST(:path AS BLOB)) > 0)")
    suspend fun hasAttachmentPath(path: String): Boolean

    @Query("SELECT substr(payload, :offset, :size) FROM draft_attachments WHERE conversationId = :key")
    suspend fun readAttachmentChunk(key: String, offset: Int, size: Int): ByteArray?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAttachments(attachments: DraftAttachmentEntity)

    @Query("DELETE FROM draft_attachments WHERE conversationId = :key")
    suspend fun clearAttachments(key: String)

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
