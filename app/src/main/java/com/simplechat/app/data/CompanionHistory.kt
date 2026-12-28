package com.simplechat.app.data

import android.database.sqlite.SQLiteException
import androidx.room.withTransaction
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.CompanionEvidence
import com.simplechat.app.db.SearchSnippetRow
import com.simplechat.app.memory.CompanionRecall
import com.simplechat.app.memory.CompanionSignals
import com.simplechat.app.memory.CompanionUsage
import com.simplechat.app.memory.RecallQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class CompanionHistory(private val db: AppDatabase) {
    internal val usage = CompanionUsage()

    suspend fun readableCompactionSources(conversationId: String, ids: List<String>): List<SearchSnippetRow> {
        if (ids.isEmpty()) return emptyList()
        return db.withTransaction {
            val visible = db.conversationDao().activeAnchors(ids).filter { it.conversationId == conversationId }
            if (visible.isEmpty()) return@withTransaction emptyList()
            db.messageDao().findSearchSnippetsByIds(visible.map { it.id })
        }
    }

    suspend fun context(
        scope: String,
        before: Long,
        conversationId: String,
        paused: Set<String>,
        user: String,
        query: String,
        previousAnswer: String,
        immersive: Boolean,
        maxTokens: Int,
    ): String = withContext(Dispatchers.Default) {
        if (conversationId in paused || maxTokens < 60 || before <= 0L || !CompanionRecall.mayRecall(user, before)) return@withContext ""
        val evidence = candidates(scope, before, conversationId, paused, user, query, emptySet())
        CompanionRecall.select(evidence, before, conversationId, user, query, previousAnswer, immersive, maxTokens)
    }

    suspend fun candidates(
        scope: String,
        before: Long,
        conversationId: String,
        paused: Set<String>,
        user: String,
        query: String,
        includeIds: Set<String>,
        reminisce: Boolean = false,
    ): List<CompanionEvidence> = withContext(Dispatchers.Default) {
        if (scope.isBlank() || before <= 1 || conversationId in paused || user.isBlank() ||
            user.length > 512 || !RecallQuery.eligible(user) || !RecallQuery.eligible(query)
        ) return@withContext emptyList()
        val range = RecallQuery.historyRange(user, before)
        val remembered = includeIds.take(8).toSet()
        // Allow for SQLite's legacy bind parameter limit. Never relax the permission check.
        val excluded = paused.take(950).ifEmpty { listOf("") }
        val topic = CompanionCandidates.topicMatch(query)
        val sources = db.withTransaction {
            val dao = db.messageDao()
            val recent = dao.companionEvidence(scope, before, excluded, limit = 97)
            if (recent.isEmpty()) return@withTransaction emptyList<List<CompanionEvidence>>()
            val routes = mutableListOf(recent.take(96))
            if (recent.size > 96) {
                val cutoff = recent.last().createdAt
                if (remembered.isNotEmpty()) {
                    routes += dao.companionByIds(scope, before, excluded, remembered.toList())
                }
                fun day(days: Int) = (before - days * 86_400_000L).coerceAtLeast(1L)
                suspend fun window(start: Long, end: Long, count: Int) {
                    if (start <= end) routes += dao.companionEvidence(scope, before, excluded, start, end, count)
                }
                if (range != null) window(range.first, range.last, 48)
                if (reminisce) {
                    window(day(30), day(7), 12)
                    window(day(120), day(30) - 1, 12)
                    window(day(365), day(120) - 1, 12)
                } else {
                    window(1, minOf(cutoff, day(30)), 12)
                }
                suspend fun matches(match: String, start: Long, end: Long, count: Int) {
                    if (match.isBlank() || end < start) return
                    routes += dao.companionMatches(scope, before, excluded, match, start, end, count)
                }
                try {
                    // The latest 96 are already present. Search the entire remaining history,
                    // including revisions newer than a requested historical interval.
                    matches(topic, range?.first ?: 1L, minOf(cutoff, range?.last ?: cutoff), 56)
                    matches(CompanionCandidates.revisionMatch, range?.first ?: 1L, cutoff, 28)
                    matches(CompanionCandidates.eventMatch, range?.first ?: 1L, minOf(cutoff, range?.last ?: cutoff), 24)
                    if (!reminisce && range == null) matches(CompanionCandidates.preferenceMatch, 1L, cutoff, 16)
                } catch (_: SQLiteException) {
                    // Keep the indexed time windows during an FTS rebuild. Do not sync on send.
                }
            }
            val ids = routes.flatten().filterNot { it.conversationId in paused }.map { it.replyId }.distinct()
            if (ids.isEmpty()) return@withTransaction emptyList<List<CompanionEvidence>>()
            val active = db.conversationDao().activeCompanionReplies(ids).toHashSet()
            routes.map { rows -> rows.filter { it.replyId in active } }
        }
        if (sources.isEmpty()) return@withContext emptyList()
        if (sources.size == 1) return@withContext CompanionCandidates.fuse(sources, remembered, range)
        val terms = CompanionSignals.topical(query)
        val relevant = sources.flatten().distinctBy { it.replyId }.mapNotNull { row ->
            val score = CompanionSignals.topical(row.user).count { it in terms }
            if (score > 0) row to score else null
        }.sortedByDescending { it.second }.map { it.first }
        CompanionCandidates.fuse(sources + listOf(relevant), remembered, range)
    }
}
