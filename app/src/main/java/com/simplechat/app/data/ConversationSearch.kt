package com.simplechat.app.data

import android.database.sqlite.SQLiteException
import androidx.room.withTransaction
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.LinkedConversationRow
import com.simplechat.app.db.SearchFtsEntity
import com.simplechat.app.db.SearchRefEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class HistorySearchPhase { LEXICAL, SEMANTIC, COMPLETE }

internal data class HistorySearchResult(
    val query: String = "",
    val phase: HistorySearchPhase = HistorySearchPhase.COMPLETE,
    val hits: List<com.simplechat.app.db.ConversationSearchHit> = emptyList(),
    val semanticIds: Set<String> = emptySet(),
)

/**
 * 全文索引的增量维护。
 *
 * 触发器把变动记进 `search_dirty`，这里分批（每批一个事务）切词、写入 FTS。
 * 同一时刻只有一个同步在跑；检索前会带时间预算追一次，追不平就退回老路径。
 */
class SearchIndexer(private val db: AppDatabase) {
    private val dao = db.searchDao()
    private val summaries = ActiveConversationSummaries(db)
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 后台追平，不等结果。启动、回复落定、摘要写入后调用。 */
    fun request() {
        scope.launch {
            try { sync() } catch (e: SQLiteException) {
                android.util.Log.w("SimpleChat", "Search index sync failed", e)
            }
        }
    }

    internal suspend fun awaitPendingRequests() {
        scope.coroutineContext.job.children.toList().joinAll()
    }

    /** 标记某条消息（例如视觉描述/文本附件落库后）需要增量重建全文索引。 */
    suspend fun markMessageDirty(messageId: String) = withContext(Dispatchers.IO) {
        if (messageId.isBlank()) return@withContext
        try {
            dao.markDirty("m:$messageId")
            request()
        } catch (e: SQLiteException) {
            android.util.Log.w("SimpleChat", "Failed to mark dirty message $messageId", e)
        }
    }

    /** 追平索引；超过 [budgetMs] 就停在批次边界。返回是否已无积压。 */
    suspend fun sync(budgetMs: Long = Long.MAX_VALUE): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val start = System.currentTimeMillis()
            var keys = dao.dirty(BATCH)
            while (keys.isNotEmpty()) {
                db.withTransaction {
                    keys.forEach { apply(it) }
                    dao.clearDirty(keys)
                }
                if (System.currentTimeMillis() - start > budgetMs) return@withLock dao.dirtyCount() == 0
                keys = dao.dirty(BATCH)
            }
            true
        }
    }

    private suspend fun apply(key: String) {
        val id = key.substringAfter(':')
        when (key.substringBefore(':')) {
            "c" -> { dao.deleteDocsOf(id); dao.deleteRefsOf(id) }
            "m" -> {
                remove(key)
                val message = dao.sourceMessage(id) ?: return
                if (message.excluded || message.status !in INDEXED_STATUS || message.role !in INDEXED_ROLES) return
                val kind = if (message.role == "user") HistoryRanking.KIND_USER else HistoryRanking.KIND_ASSISTANT
                val attachmentText = if (message.hasTextAttachments) {
                    extractAttachmentIndexText(runCatching { dao.sourceTextAttachmentChunk(id) }.getOrNull())
                } else ""
                val combined = if (attachmentText.isBlank()) message.content else "${message.content}\n$attachmentText"
                insert(key, message.conversationId, id, kind, message.createdAt, combined)
            }
            "t" -> {
                remove(key)
                val title = dao.title(id) ?: return
                insert(key, id, id, HistoryRanking.KIND_TITLE, 0, title)
            }
            "s" -> {
                remove(key)
                val summary = summaries.find(id) ?: return
                if (dao.title(id) == null) return
                insert(key, id, id, HistoryRanking.KIND_SUMMARY, 0, summary.summary + "\n" + summary.keywords)
            }
        }
    }

    private suspend fun remove(key: String) {
        val docid = dao.docidOf(key) ?: return
        dao.deleteDoc(docid)
        dao.deleteRef(key)
    }

    private suspend fun insert(key: String, conversationId: String, refId: String, kind: String, createdAt: Long, text: String) {
        val tokens = SearchTokens.index(text)
        if (tokens.isBlank()) return
        val docid = dao.insertDoc(SearchFtsEntity(conversationId = conversationId, refId = refId, kind = kind, createdAt = createdAt, tokens = tokens))
        dao.insertRef(SearchRefEntity(key, docid, conversationId))
    }

    internal companion object {
        const val BATCH = 200
        private const val MAX_ATTACHMENT_INDEX_CHARS = 20_000
        val INDEXED_STATUS = setOf("DONE", "STOPPED")
        val INDEXED_ROLES = setOf("user", "assistant")
        private val TextChunkDataRegex = Regex(""""kind"\s*:\s*"TEXT"[^}]*?"data"\s*:\s*"((?:\\.|[^"\\])*)"""")

        /** 提取文本附件与图片视觉描述（kind == TEXT）用于 FTS4 索引，受字符上限约束。 */
        fun extractAttachmentIndexText(raw: String?): String {
            if (raw.isNullOrBlank()) return ""
            val decoded = Attachments.decode(raw).filter { it.kind == Attachment.Kind.TEXT }
            val parts = if (decoded.isNotEmpty()) {
                decoded.mapNotNull { att ->
                    val body = att.data.trim()
                    if (body.isEmpty()) null else buildString {
                        if (att.name.isNotBlank() && !com.simplechat.app.media.VisionDescriptions.isDescription(att)) {
                            append(att.name).append(' ')
                        }
                        append(body)
                    }
                }
            } else {
                // Fallback when a row with large inline base64 images was chunk-sliced around kind=TEXT.
                TextChunkDataRegex.findAll(raw).mapNotNull { match ->
                    val unescaped = match.groupValues[1]
                        .replace("\\n", "\n")
                        .replace("\\r", "")
                        .replace("\\t", " ")
                        .replace("\\\"", "\"")
                        .replace("\\\\", "\\")
                        .trim()
                    unescaped.takeIf { it.isNotEmpty() }
                }.toList()
            }
            if (parts.isEmpty()) return ""
            return buildString {
                for (part in parts) {
                    if (length >= MAX_ATTACHMENT_INDEX_CHARS) break
                    if (isNotEmpty()) append('\n')
                    val room = MAX_ATTACHMENT_INDEX_CHARS - length
                    append(part.take(room))
                }
            }
        }
    }
}

/**
 * 跨会话检索：全文索引召回 + 统一排序 + 活动路径核验。
 *
 * 只读路径。调用方必须先确认本轮允许读取其他会话。
 */
internal class ConversationSearch(
    private val db: AppDatabase,
    private val indexer: SearchIndexer,
    private val semanticIndexer: com.simplechat.app.embedding.SemanticIndexer? = null,
) {
    private val conversations = db.conversationDao()
    private val messages = db.messageDao()
    private val searchDao = db.searchDao()
    private val summaries = ActiveConversationSummaries(db)
    private val messageDigests = db.messageDigestDao()

    suspend fun search(currentId: String, query: String, since: Long?, until: Long?, immersive: Boolean = false): String = withContext(Dispatchers.IO) {
        val terms = ConversationLookup.terms(query)
        val tokens = SearchTokens.query(query)
        val ranged = since != null || until != null
        val rangeNote = if (ranged) "已按时间范围筛选。" else ""
        if (tokens.isEmpty) {
            val all = recent(currentId, 60, since, until, digestView = true)
            val convIds = all.map { it.conversation.id }
            val digestsByConversation = if (convIds.isEmpty()) emptyMap() else {
                convIds.chunked(500)
                    .flatMap { chunk -> runCatching { messageDigests.getForConversations(chunk) }.getOrDefault(emptyList()) }
                    .groupBy { it.conversationId }
                    .mapValues { (_, list) -> list.associateBy { it.messageId } }
            }
            return@withContext ConversationLookup.fullOverviewJson(
                candidates = all,
                note = "未提供关键词，已按顺序全量浏览。$rangeNote",
                digestsByConversation = digestsByConversation,
                immersive = immersive,
            )
        }
        val lexical = try {
            if (indexer.sync(budgetMs = SYNC_BUDGET_MS)) indexed(currentId, tokens, terms, since, until, limit = FUSION_POOL) else null
        } catch (e: SQLiteException) {
            android.util.Log.w("SimpleChat", "Full-text search failed; falling back", e)
            null
        } ?: legacy(currentId, terms, since, until)
        val semanticHits = runCatching {
            semanticIndexer?.searchConversations(currentId, query, since, until).orEmpty()
        }.getOrDefault(emptyList())
        val ranked = fuseCandidates(lexical, summaries.filterSemantic(semanticHits), terms, since, until).take(RESULTS)
        if (ranked.isNotEmpty()) return@withContext ConversationLookup.candidatesJson(ranked, terms, rangeNote)
        // Keywords without a match: show the newest conversations instead of a dead end.
        ConversationLookup.recentCandidatesJson(recent(currentId, 8, since, until).take(5),
            "关键词未命中任何会话，改按近期会话返回。$rangeNote 可换同义词或更短的关键词再搜一次。")
    }

    private suspend fun fuseCandidates(
        lexical: List<ConversationLookup.Candidate>,
        semanticHits: List<com.simplechat.app.embedding.SemanticConversationHit>,
        terms: List<String>,
        since: Long?,
        until: Long?,
    ): List<ConversationLookup.Candidate> {
        if (semanticHits.isEmpty()) return lexical
        val lexicalById = lexical.associateBy { it.conversation.id }
        val extraIds = semanticHits.map { it.conversationId }.filterNot { it in lexicalById }.take(10)
        val extraHeaders = if (extraIds.isEmpty()) emptyMap() else {
            conversations.linkedHeaders(extraIds)
                .filter { since == null || it.updatedAt >= since }
                .associateBy { it.id }
        }
        val extraSummaries = if (extraHeaders.isEmpty()) emptyMap() else {
            summaries.findAll(extraHeaders.keys.toList()).associateBy { it.conversationId }
        }
        val semanticById = LinkedHashMap<String, ConversationLookup.Candidate>()
        for (hit in semanticHits) {
            val existing = lexicalById[hit.conversationId]
            if (existing != null) {
                semanticById[hit.conversationId] = existing.copy(
                    focusIds = (existing.focusIds + hit.focusMessageIds).distinct(),
                )
            } else {
                val header = extraHeaders[hit.conversationId] ?: continue
                val focusHint = hit.focusMessageIds.firstOrNull().orEmpty()
                val rawRows = if (focusHint.isEmpty()) loadBestRows(header.id, terms) else messages.linkedMessageRows(header.id, "")
                val activePath = ConversationLookup.activeEvidence(rawRows)
                val evidence = ConversationLookup.within(activePath, since, until)
                if (evidence.isEmpty()) continue
                val activeIds = evidence.map { it.id }.toHashSet()
                val validFocus = hit.focusMessageIds.filter { it in activeIds }
                // If hit came from an abandoned branch's user message and summary wasn't matched, verify active relevance.
                if (hit.focusMessageIds.isNotEmpty() && validFocus.isEmpty() && extraSummaries[header.id] == null) continue
                semanticById[header.id] = ConversationLookup.Candidate(
                    conversation = header,
                    messages = evidence,
                    score = (hit.score * 100).toInt(),
                    summary = extraSummaries[header.id]?.let(::summaryText).orEmpty(),
                    focusIds = validFocus,
                )
            }
        }
        if (semanticById.isEmpty()) return lexical
        val fused = com.simplechat.app.embedding.RrfFusion.fuse(
            lexicalIds = lexical.map { it.conversation.id },
            semanticIds = semanticById.keys.toList(),
        )
        return fused.mapNotNull { item ->
            val lex = lexicalById[item.id]
            val sem = semanticById[item.id]
            val base = lex ?: sem ?: return@mapNotNull null
            val mergedFocus = (lex?.focusIds.orEmpty() + sem?.focusIds.orEmpty()).distinct()
            base.copy(
                score = (item.score * 10_000).toInt(),
                focusIds = mergedFocus,
            )
        }
    }

    private suspend fun indexed(
        currentId: String,
        query: SearchTokens.Query,
        terms: List<String>,
        since: Long?,
        until: Long?,
        limit: Int = RESULTS,
    ): List<ConversationLookup.Candidate> {
        val hits = searchDao.match(query.match, currentId).mapNotNull { row ->
            val message = row.kind == HistoryRanking.KIND_USER || row.kind == HistoryRanking.KIND_ASSISTANT
            if (message && ((since != null && row.createdAt < since) || (until != null && row.createdAt > until))) return@mapNotNull null
            row.historyHit(query)
        }
        if (hits.isEmpty()) return emptyList()
        val headers = hits.map { it.conversationId }.distinct().chunked(500)
            .flatMap { conversations.linkedHeaders(it) }.associateBy { it.id }
        // Exclude conversations whose last update predates `since` before shortlisting so stale titles
        // cannot crowd out conversations that actually have messages inside the requested time window.
        val eligibleHeaders = if (since == null) headers else headers.filterValues { it.updatedAt >= since }
        val now = System.currentTimeMillis()
        val updatedAt = { id: String -> eligibleHeaders[id]?.updatedAt ?: 0L }
        val shortlistSize = if (since != null || until != null) RANGED_SHORTLIST else SHORTLIST
        val first = HistoryRanking.rank(hits.filter { it.conversationId in eligibleHeaders }, query, updatedAt, now)
            .take(shortlistSize)
        // Verify against the active path: a hit on an abandoned branch or an excluded turn is not evidence.
        val verified = first.mapNotNull { ranked ->
            val header = eligibleHeaders.getValue(ranked.conversationId)
            val evidence = ConversationLookup.within(
                ConversationLookup.activeEvidence(loadBestRows(header.id, terms)),
                since, until,
            )
            if (evidence.isEmpty()) null else header to evidence
        }
        val paths = verified.associate { (header, evidence) -> header.id to evidence.map { it.id }.toSet() }
        val summaryById = summaries.findAll(paths.keys.toList()).associateBy { it.conversationId }
        val second = HistoryRanking.rank(
            hits.filter { hit ->
                val path = paths[hit.conversationId] ?: return@filter false
                if (hit.kind == HistoryRanking.KIND_SUMMARY) hit.conversationId in summaryById
                else hit.kind == HistoryRanking.KIND_TITLE || hit.refId in path
            },
            query, updatedAt, now,
        ).take(limit)
        val evidenceById = verified.associate { (header, evidence) -> header.id to (header to evidence) }
        return second.map { ranked ->
            val (header, evidence) = evidenceById.getValue(ranked.conversationId)
            ConversationLookup.Candidate(
                conversation = header,
                messages = evidence,
                score = (ranked.score * 100).toInt(),
                summary = summaryById[ranked.conversationId]?.let(::summaryText).orEmpty(),
                focusIds = ranked.messageIds,
            )
        }
    }

    /** 逐条 instr 比对的老路径：索引尚未追平或 FTS 不可用时兜底。 */
    private suspend fun legacy(currentId: String, terms: List<String>, since: Long?, until: Long?): List<ConversationLookup.Candidate> {
        val candidates = linkedMapOf<String, Pair<LinkedConversationRow, String>>()
        for (term in terms) {
            // Reserve recall for body matches as well as title matches, then verify the active path.
            val titles = conversations.linkedTitleCandidates(currentId, term).take(3)
            val bodies = conversations.linkedBodyCandidates(currentId, term).take(3)
            (titles + bodies).forEach { candidates.putIfAbsent(it.id, it to term) }
        }
        val verified = candidates.values.take(30).map { (conversation, focus) ->
            conversation to messages.linkedMessageRows(conversation.id, focus)
        }
        val ranked = ConversationLookup.rank(currentId, terms, verified)
            .map { it.copy(messages = ConversationLookup.within(it.messages, since, until)) }
            .filter { it.messages.isNotEmpty() }
        return withSummaries(ranked)
    }

    private suspend fun recent(currentId: String, limit: Int, since: Long?, until: Long?, digestView: Boolean = false): List<ConversationLookup.Candidate> {
        val rows = conversations.linkedRecentConversations(currentId, limit, since ?: Long.MIN_VALUE, until ?: Long.MAX_VALUE)
        val candidates = ConversationLookup.recent(currentId, rows.map { it to messages.linkedMessageRows(it.id, "", digestView) }, limit)
            .map { it.copy(messages = ConversationLookup.within(it.messages, since, until)) }
            .filter { it.messages.isNotEmpty() }
        return withSummaries(candidates)
    }

    private suspend fun withSummaries(candidates: List<ConversationLookup.Candidate>): List<ConversationLookup.Candidate> {
        if (candidates.isEmpty()) return candidates
        val byId = summaries.findAll(candidates.map { it.conversation.id }).associateBy { it.conversationId }
        return candidates.map { candidate -> byId[candidate.conversation.id]?.let { candidate.copy(summary = summaryText(it)) } ?: candidate }
    }

    private suspend fun loadBestRows(conversationId: String, terms: List<String>, digestView: Boolean = false): List<com.simplechat.app.db.LinkedMessageRow> {
        var rows = messages.linkedMessageRows(conversationId, terms.firstOrNull().orEmpty(), digestView)
        if (terms.size > 1) {
            val active = ConversationLookup.activeEvidence(rows)
            if (active.none { ConversationLookup.score(it.content, terms) > 0 }) {
                for (term in terms.drop(1)) {
                    val candidate = messages.linkedMessageRows(conversationId, term, digestView)
                    if (ConversationLookup.activeEvidence(candidate).any { ConversationLookup.score(it.content, terms) > 0 }) {
                        rows = candidate
                        break
                    }
                }
            }
        }
        return rows
    }

    suspend fun read(
        currentId: String,
        conversationId: String,
        query: String,
        aroundMessageId: String? = null,
        beforeMessageId: String? = null,
        aliasOf: ((com.simplechat.app.db.LinkedMessageRow) -> String)? = null,
        view: String = com.simplechat.app.net.HistoryReadQuery.VIEW_FULL,
        immersive: Boolean = false,
    ): String = withContext(Dispatchers.IO) {
        val terms = ConversationLookup.terms(query)
        val normalizedView = if (view.equals(com.simplechat.app.net.HistoryReadQuery.VIEW_DIGEST, ignoreCase = true)) {
            com.simplechat.app.net.HistoryReadQuery.VIEW_DIGEST
        } else {
            com.simplechat.app.net.HistoryReadQuery.VIEW_FULL
        }
        if (conversationId == currentId) {
            return@withContext ConversationLookup.evidenceJson(
                null,
                emptyList(),
                terms,
                view = normalizedView,
                immersive = immersive,
            )
        }
        val header = conversations.linkedHeader(conversationId)
        val digestView = normalizedView == com.simplechat.app.net.HistoryReadQuery.VIEW_DIGEST
        val rows = if (header == null) emptyList() else loadBestRows(conversationId, terms, digestView)
        val summary = if (header == null) "" else summaries.find(conversationId)?.let(::summaryText).orEmpty()
        val digestsById = if (header != null && digestView) {
            runCatching { messageDigests.getForConversation(conversationId).associateBy { it.messageId } }
                .getOrDefault(emptyMap())
        } else emptyMap()
        val semanticFocusIds = if (header != null && aroundMessageId.isNullOrBlank() && beforeMessageId.isNullOrBlank() && query.isNotBlank()) {
            runCatching { semanticIndexer?.cachedMatchedMessageIds(conversationId, query).orEmpty().toSet() }.getOrDefault(emptySet())
        } else emptySet()
        ConversationLookup.evidenceJson(
            conversation = header,
            rows = rows,
            terms = terms,
            summary = summary,
            aroundMessageId = aroundMessageId,
            beforeMessageId = beforeMessageId,
            aliasOf = aliasOf,
            semanticFocusIds = semanticFocusIds,
            view = normalizedView,
            digests = digestsById,
            immersive = immersive,
        )
    }

    private fun summaryText(summary: com.simplechat.app.db.ConversationSummaryEntity): String =
        if (summary.keywords.isBlank()) summary.summary else "${summary.summary}（关键词：${summary.keywords}）"

    /**
     * 供前端抽屉搜索页复用：走 FTS4 BM25 + 文本附件/图片描述 + 会话摘要同义词召回。
     * 在预算内追平索引，超时后仍搜索已有索引，再与精确子串结果合并。
     */
    suspend fun searchForUi(query: String): List<com.simplechat.app.db.ConversationSearchHit> = withContext(Dispatchers.IO) {
        val tokens = SearchTokens.query(query)
        if (tokens.isEmpty) return@withContext emptyList()
        try {
            indexer.sync(budgetMs = UI_SYNC_BUDGET_MS)
        } catch (_: SQLiteException) {
            // 查询仍可使用上一次成功构建的索引。
        }
        val hits = try {
            searchDao.matchAll(tokens.match).mapNotNull { it.historyHit(tokens) }
        } catch (_: SQLiteException) {
            return@withContext emptyList()
        }
        if (hits.isEmpty()) return@withContext emptyList()
        val convById = hits.map { it.conversationId }.distinct().chunked(500)
            .flatMap { conversations.findByIds(it) }.filterNot { it.fictionalChat }.associateBy { it.id }
        val now = System.currentTimeMillis()
        val updatedAt = { id: String -> convById[id]?.updatedAt ?: 0L }
        val candidates = hits.filter { it.conversationId in convById }
        val shortlist = HistoryRanking.rank(candidates, tokens, updatedAt, now).take(UI_RESULTS * 2)
        val ids = shortlist.mapTo(hashSetOf()) { it.conversationId }
        val summaryHits = hits.filter { it.kind == HistoryRanking.KIND_SUMMARY }.map { it.conversationId }.toSet()
        val summaryById = summaries.findAll(ids.intersect(summaryHits).toList()).associateBy { it.conversationId }
        val ranked = HistoryRanking.rank(candidates.filter {
            it.conversationId in ids && (it.kind != HistoryRanking.KIND_SUMMARY || it.conversationId in summaryById)
        }, tokens, updatedAt, now).take(UI_RESULTS)
        val terms = ConversationLookup.terms(query)
        val summaryPrefix = runCatching { Res.get(com.simplechat.app.R.string.search_summary_match_prefix) }.getOrDefault("摘要命中：")
        val topMsgIds = ranked.mapNotNull { it.messageIds.firstOrNull() }.distinct()
        val topMsgById = if (topMsgIds.isEmpty()) emptyMap() else {
            topMsgIds.chunked(500).flatMap { chunk ->
                runCatching { messages.findSearchSnippetsByIds(chunk) }.getOrDefault(emptyList())
            }.associateBy { it.id }
        }
        ranked.mapNotNull { item ->
            val conv = convById[item.conversationId] ?: return@mapNotNull null
            val topMsgId = item.messageIds.firstOrNull()
            val topMsg = topMsgId?.let { topMsgById[it] }
                ?.takeIf { !it.excluded && it.status in SearchIndexer.INDEXED_STATUS }
            val snippet = when {
                topMsg != null -> {
                    val body = topMsg.content
                    if (terms.isEmpty() || terms.any { body.contains(it, ignoreCase = true) }) {
                        body
                    } else {
                        val att = SearchIndexer.extractAttachmentIndexText(
                            runCatching { searchDao.sourceTextAttachmentChunk(topMsg.id) }.getOrNull(),
                        )
                        att.ifBlank { body }
                    }
                }
                item.conversationId in summaryHits -> summaryById[item.conversationId]?.summary?.let { summaryPrefix + it }
                else -> null
            }
            com.simplechat.app.db.ConversationSearchHit(
                conversation = conv,
                snippet = snippet,
                messageId = topMsg?.id,
            )
        }
    }

    /** 抽屉搜索语义补充召回：与 FTS4 结果做 RRF 融合，补齐跨表达模糊搜索。 */
    suspend fun searchSemanticForUi(
        query: String,
        ftsHits: List<com.simplechat.app.db.ConversationSearchHit>,
    ): List<com.simplechat.app.db.ConversationSearchHit> = withContext(Dispatchers.IO) {
        val indexerRef = semanticIndexer ?: return@withContext ftsHits
        if (query.trim().length < 2) return@withContext ftsHits
        val semantic = runCatching {
            summaries.filterSemantic(indexerRef.searchConversations("", query, null, null, timeoutMs = 1500L))
        }.getOrDefault(emptyList())
        if (semantic.isEmpty()) return@withContext ftsHits

        val ftsById = ftsHits.associateBy { it.conversation.id }
        val extraIds = semantic.map { it.conversationId }.filterNot { it in ftsById }.take(20)
        val extraConvs = if (extraIds.isEmpty()) emptyMap() else {
            conversations.findByIds(extraIds).filterNot { it.fictionalChat }.associateBy { it.id }
        }
        val extraSummaries = if (extraIds.isEmpty()) emptyMap() else summaries.findAll(extraIds).associateBy { it.conversationId }
        val summaryPrefix = runCatching { Res.get(com.simplechat.app.R.string.search_summary_match_prefix) }.getOrDefault("摘要命中：")
        val focusMsgIds = semantic.asSequence()
            .filter { it.conversationId in extraConvs }
            .mapNotNull { it.focusMessageIds.firstOrNull() }
            .distinct()
            .toList()
        val focusMsgById = if (focusMsgIds.isEmpty()) emptyMap() else {
            focusMsgIds.chunked(500).flatMap { chunk ->
                runCatching { messages.findSearchSnippetsByIds(chunk) }.getOrDefault(emptyList())
            }.associateBy { it.id }
        }

        val semById = LinkedHashMap<String, com.simplechat.app.db.ConversationSearchHit>()
        for (hit in semantic) {
            val fts = ftsById[hit.conversationId]
            if (fts != null) {
                semById[hit.conversationId] = fts
                continue
            }
            val conv = extraConvs[hit.conversationId] ?: continue
            val topMsg = hit.focusMessageIds.firstOrNull()
                ?.let { focusMsgById[it] }
                ?.takeIf { !it.excluded && it.status in SearchIndexer.INDEXED_STATUS }
            val snippet = topMsg?.content
                ?: extraSummaries[conv.id]?.summary?.let { summaryPrefix + it }
            semById[conv.id] = com.simplechat.app.db.ConversationSearchHit(
                conversation = conv,
                snippet = snippet,
                messageId = topMsg?.id,
            )
        }
        val fused = com.simplechat.app.embedding.RrfFusion.fuse(
            lexicalIds = ftsHits.map { it.conversation.id },
            semanticIds = semById.keys.toList(),
        )
        fused.mapNotNull { ftsById[it.id] ?: semById[it.id] }.take(UI_RESULTS)
    }

    internal companion object {
        const val SYNC_BUDGET_MS = 1500L
        const val UI_SYNC_BUDGET_MS = 350L
        const val SHORTLIST = 15
        const val RANGED_SHORTLIST = 25
        const val FUSION_POOL = 12
        const val RESULTS = 5
        const val UI_RESULTS = 40
        /** `search_fts` 里 `tokens` 的列序。 */
        const val TOKENS_COLUMN = 4

        /** 合并精确子串结果与 FTS4/摘要召回结果：置顶优先、同会话去重，优先保留精确命中定位。 */
        fun mergeUiHits(
            exact: List<com.simplechat.app.db.ConversationSearchHit>,
            fts: List<com.simplechat.app.db.ConversationSearchHit>,
        ): List<com.simplechat.app.db.ConversationSearchHit> {
            if (fts.isEmpty()) return exact
            if (exact.isEmpty()) return fts.sortedByDescending { it.conversation.pinned }
            val merged = LinkedHashMap<String, com.simplechat.app.db.ConversationSearchHit>(exact.size + fts.size)
            exact.forEach { merged[it.conversation.id] = it }
            fts.forEach { hit ->
                val prev = merged[hit.conversation.id]
                if (prev == null) {
                    merged[hit.conversation.id] = hit
                } else if (prev.snippet == null && hit.snippet != null) {
                    merged[hit.conversation.id] = prev.copy(snippet = hit.snippet, messageId = prev.messageId ?: hit.messageId)
                }
            }
            return merged.values.sortedWith(
                compareByDescending<com.simplechat.app.db.ConversationSearchHit> { it.conversation.pinned }
                    .thenByDescending { if (it.conversation.pinned) it.conversation.pinnedAt ?: 0L else 0L },
            )
        }
    }
}
