package com.simplechat.app.data

import androidx.room.withTransaction
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.ConversationSummaryEntity
import com.simplechat.app.embedding.SemanticConversationHit

/** 摘要属于生成时的分支前缀。切回旧分支仍可复用，因此读取时验证而非切换时删除。 */
internal class ActiveConversationSummaries(private val db: AppDatabase) {
    private val summaries = db.summaryDao()
    private val conversations = db.conversationDao()

    suspend fun find(id: String): ConversationSummaryEntity? = findAll(listOf(id)).singleOrNull()

    suspend fun findAll(ids: List<String>): List<ConversationSummaryEntity> =
        ids.distinct().chunked(300).flatMap { active(summaries.findAll(it)) }

    suspend fun getAll(): List<ConversationSummaryEntity> =
        summaries.getAll().chunked(300).flatMap { active(it) }

    private suspend fun active(rows: List<ConversationSummaryEntity>): List<ConversationSummaryEntity> {
        if (rows.isEmpty()) return emptyList()
        val anchors = conversations.activeAnchors(rows.map { it.throughMessageId }).associateBy { it.id }
        return rows.filter { summary ->
            val anchor = anchors[summary.throughMessageId]
            anchor?.conversationId == summary.conversationId && anchor.messageCount == summary.messageCount
        }
    }

    /** 模型调用期间可能改写、切分支、删除会话，或已有更新的同分支请求完成。 */
    suspend fun save(summary: ConversationSummaryEntity): Boolean = db.withTransaction {
        val old = summaries.find(summary.conversationId)
        val valid = active(listOfNotNull(summary, old))
        if (summary !in valid || valid.any { it.messageCount > summary.messageCount }) return@withTransaction false
        summaries.upsert(summary)
        true
    }

    // 向量把标题和摘要合成一条。旧摘要尚未被后台索引移除时，不能让它单独召回会话。
    suspend fun filterSemantic(hits: List<SemanticConversationHit>): List<SemanticConversationHit> {
        if (hits.isEmpty()) return hits
        val stored = summaries.findAll(hits.map { it.conversationId })
        val valid = active(stored)
        val stale = (stored - valid.toSet()).mapTo(hashSetOf()) { it.conversationId }
        return hits.filterNot { it.conversationId in stale && it.focusMessageIds.isEmpty() }
    }
}
