package com.simplechat.app.data

import androidx.room.withTransaction
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.CompactionEntity
import com.simplechat.app.db.MessagePathRow
import com.simplechat.app.db.MessageTree

internal suspend fun AppDatabase.isReadableCompaction(record: CompactionEntity, count: Int): Boolean =
    withTransaction {
        val path = MessageTree.activeIds(messageDao().pathRows(record.conversationId))
        val live = MessageTree.selectActiveCompaction(compactionDao().getFor(record.conversationId), record.conversationId, path)
        live == record && conversationDao().activeAnchors(listOf(record.throughMessageId)).any {
            it.conversationId == record.conversationId && it.messageCount == count
        }
    }

/** No network work in the transaction. A new turn may have been appended while the model ran. */
internal suspend fun AppDatabase.commitCompactionOnBranch(
    record: CompactionEntity,
    expected: CompactionEntity?,
    path: List<String>,
): Boolean = withTransaction {
    val rows = messageDao().pathRows(record.conversationId)
    val stored = compactionDao().getFor(record.conversationId)
    if (!canCommitCompaction(rows, stored, path, expected, record)) return@withTransaction false
    compactionDao().upsert(record)
    true
}

internal fun canCommitCompaction(
    rows: List<MessagePathRow>,
    stored: List<CompactionEntity>,
    path: List<String>,
    expected: CompactionEntity?,
    record: CompactionEntity,
): Boolean {
    if (path.isEmpty() || record.throughMessageId !in path) return false
    val active = MessageTree.activeIds(rows)
    if (active.size < path.size || active.subList(0, path.size) != path) return false
    if (record.scopeMessageId != MessageTree.compactionScopeFor(rows, path, expected?.scopeMessageId)) return false
    if (stored.any { it.id == record.id && it != expected }) return false
    if (MessageTree.selectCompactionRecord(stored, record.conversationId, path) != expected) return false
    // In-place retry can request a prefix. Do not supersede a more recent recap on this same scope.
    val full = MessageTree.selectCompactionRecord(stored, record.conversationId, active)
    if (full != expected && full != null && full.scopeMessageId == record.scopeMessageId) return false
    return true
}
