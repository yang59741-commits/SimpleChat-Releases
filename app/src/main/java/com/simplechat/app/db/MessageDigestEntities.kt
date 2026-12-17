package com.simplechat.app.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * 持久化消息级口语/语义压缩摘要（v15）。
 *
 * 与 `conversation_summaries` 一致，刻意不设外键（`conversations`/`messages` 的 REPLACE upsert 会误触发级联删除），
 * 改由 `digest_messages_ad` / `digest_messages_au` / `digest_conversations_ad` 三条幂等触发器自动维护一致性。
 */
@Entity(
    tableName = "message_digests",
    indices = [Index(value = ["conversationId"])],
)
data class MessageDigestEntity(
    @PrimaryKey val messageId: String,
    val conversationId: String,
    /** Canonical SHA-256 hash of persisted MessageEntity.content (detects any stale digest). */
    val contentHash: String,
    /** Condensed spoken summary text (sanitized paragraphs joined by "\n", <= 2000 chars). */
    val spokenSummary: String,
    val updatedAt: Long,
)

@Dao
interface MessageDigestDao {

    @Query("SELECT * FROM message_digests WHERE conversationId = :conversationId")
    suspend fun getForConversation(conversationId: String): List<MessageDigestEntity>

    @Query("SELECT * FROM message_digests WHERE conversationId IN (:conversationIds)")
    suspend fun getForConversations(conversationIds: List<String>): List<MessageDigestEntity>

    @Query("SELECT * FROM message_digests WHERE messageId = :messageId")
    suspend fun find(messageId: String): MessageDigestEntity?

    @Query("SELECT * FROM message_digests WHERE messageId IN (:ids)")
    suspend fun findByIds(ids: List<String>): List<MessageDigestEntity>

    @Query("SELECT * FROM message_digests")
    suspend fun getAllRaw(): List<MessageDigestEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(digest: MessageDigestEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(digests: List<MessageDigestEntity>)

    @Query("DELETE FROM message_digests WHERE messageId = :messageId")
    suspend fun delete(messageId: String)

    @Query("DELETE FROM message_digests WHERE messageId IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM message_digests WHERE conversationId = :conversationId")
    suspend fun deleteForConversation(conversationId: String)

    @Query("DELETE FROM message_digests")
    suspend fun deleteAll()
}
