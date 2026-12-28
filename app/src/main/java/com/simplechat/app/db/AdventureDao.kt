package com.simplechat.app.db

import androidx.room.Dao
import androidx.room.Query

@Dao
internal interface AdventureDao {
    @Query("""
        UPDATE conversations SET adventureState = 'ended', adventureEndedAt = :now, updatedAt = :now
        WHERE id = :id AND tavernChat = 1 AND adventureState = 'active'
    """)
    suspend fun finish(id: String, now: Long): Int

    @Query("UPDATE conversations SET adventureState = 'returned' WHERE id = :id AND tavernChat = 1 AND adventureState = 'ended'")
    suspend fun markReturned(id: String): Int

    @Query("""
        SELECT * FROM conversations WHERE tavernChat = 1 AND adventureState IN ('ended','returned')
        AND adventureEndedAt BETWEEN :since AND :until ORDER BY adventureEndedAt DESC, id
    """)
    suspend fun completedBetween(since: Long, until: Long): List<ConversationEntity>
}
