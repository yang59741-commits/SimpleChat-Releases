package com.simplechat.app.data

import android.database.sqlite.SQLiteException
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.LinkedConversationRow
import com.simplechat.app.db.SearchMatchRow
import com.simplechat.app.memory.RecallQuery

internal fun SearchMatchRow.historyHit(query: SearchTokens.Query): HistoryRanking.Hit? {
    val parsed = MatchInfo.parse(info) ?: return null
    if (parsed.phrases != query.phrases.size) return null
    return HistoryRanking.Hit(conversationId, refId, kind, createdAt, parsed.bm25(ConversationSearch.TOKENS_COLUMN))
}

internal class ConversationDirectoryLookup(db: AppDatabase) {
    private val conversations = db.conversationDao()
    private val summaries = ActiveConversationSummaries(db)

    suspend fun block(currentId: String, query: String, now: Long = System.currentTimeMillis()): String =
        snapshot(currentId, query, now).text

    suspend fun snapshot(
        currentId: String,
        query: String,
        now: Long = System.currentTimeMillis(),
        include: (String) -> Boolean = { true },
    ): ConversationDirectory.Snapshot {
        val recent = conversations.linkedRecentConversations(currentId, ConversationDirectory.LIMIT)
        if (recent.isEmpty()) return ConversationDirectory.Snapshot()
        val related = if (recent.size < ConversationDirectory.LIMIT || query.trim().length < 2) emptyList() else {
            val skip = recent.filter { include(it.id) }.take(ConversationDirectory.LIMIT - 2).map { it.id } + currentId
            val range = RecallQuery.historyRange(query.substringBefore('\n'), now)
            try {
                val matches = related(SearchTokens.directoryQuery(query), skip, range, now, include)
                if (range != null && matches.size < 2) {
                    matches + inPeriod(skip + matches.map { it.id }, range)
                } else matches
            } catch (_: SQLiteException) {
                // 旧版本升级或索引暂不可读时仍提供最近会话，不同步、不扫描正文。
                emptyList()
            }
        }
        val rows = ConversationDirectory.select(currentId, recent, related, include)
        val byId = summaries.findAll(rows.map { it.id }).associateBy { it.conversationId }
        return ConversationDirectory.snapshot(rows, byId)
    }

    private suspend fun inPeriod(skip: List<String>, range: LongRange): List<LinkedConversationRow> {
        val anchors = conversations.directoryPeriodAnchors(skip, range.first, range.last)
        if (anchors.isEmpty()) return emptyList()
        val active = conversations.activeAnchors(anchors).associate { it.id to it.conversationId }
        if (active.isEmpty()) return emptyList()
        val headers = conversations.linkedHeaders(active.values.toList()).associateBy { it.id }
        return anchors.mapNotNull { active[it]?.let(headers::get) }
    }

    private suspend fun related(
        tokens: SearchTokens.Query, skip: List<String>, range: LongRange?, now: Long,
        include: (String) -> Boolean,
    ): List<LinkedConversationRow> {
        if (tokens.isEmpty) return emptyList()
        val hits = conversations.directoryMatches(tokens.match, skip, range?.first, range?.last)
            .filter { include(it.conversationId) }
            .mapNotNull { it.historyHit(tokens) }
        if (hits.isEmpty()) return emptyList()
        val headers = conversations.linkedHeaders(hits.map { it.conversationId }.distinct()).associateBy { it.id }
        fun rank(items: List<HistoryRanking.Hit>) =
            HistoryRanking.rank(items, tokens, { headers[it]?.updatedAt ?: 0L }, now)

        // 只核验少量高分会话的消息锚点。FTS 也收录了已放弃的分支。
        val best = rank(hits.filter { it.conversationId in headers }).take(8)
        val ids = best.mapTo(hashSetOf()) { it.conversationId }
        val refs = best.flatMap { it.messageIds.take(2) }
        val active = if (refs.isEmpty()) emptySet() else conversations.activeAnchors(refs).mapTo(hashSetOf()) { it.id }
        val summaryIds = hits.filter { it.kind == HistoryRanking.KIND_SUMMARY && it.conversationId in ids }
            .map { it.conversationId }
        val valid = summaries.findAll(summaryIds).mapTo(hashSetOf()) { it.conversationId }
        return rank(hits.filter { hit ->
            hit.conversationId in ids && when (hit.kind) {
                HistoryRanking.KIND_TITLE -> true
                HistoryRanking.KIND_SUMMARY -> hit.conversationId in valid
                else -> hit.refId in active
            }
        }).mapNotNull { headers[it.conversationId] }
    }
}
