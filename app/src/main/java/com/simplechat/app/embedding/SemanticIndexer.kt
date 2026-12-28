package com.simplechat.app.embedding

import com.simplechat.app.data.SearchIndexer
import com.simplechat.app.data.userMessage
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.SemanticWatermarkRow
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.recallBody
import com.simplechat.app.memory.recallTopic
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class SemanticSyncReport(
    val totalCached: Int,
    val updated: Int,
)

data class SemanticSyncStatus(val desired: Int = 0, val syncing: Boolean = false, val lastError: String? = null)

internal data class SemanticConversationHit(
    val conversationId: String,
    val score: Double,
    val focusMessageIds: List<String>,
)

/**
 * 语义向量增量索引与混合召回调度器（A2 策略：长期记忆 + 会话摘要/标题 + 用户消息）。
 *
 * - 按 SHA-256 内容哈希比对，未变更文本零 API 调用；
 * - 每 10 条落盘一次，中途退出不丢进度；
 * - 后台同步遇到网络/限流错误进入 30s 冷却，绝不循环烧 Token；
 * - 查询带严格超时（默认 1.8s），断网或未配置时静默返回空集，上层无缝退回本地 FTS4 BM25。
 */
class SemanticIndexer internal constructor(
    private val db: AppDatabase,
    private val memoryStates: Flow<MemoryState>,
    private val vectorStore: VectorStorage,
    private val api: EmbeddingApi,
    private val configFlow: Flow<MediaConfig>,
) {
    private data class SourceWatermark(
        val signature: String,
        val memoryEnabled: Boolean,
        val memoryFingerprint: Int,
        val db: SemanticWatermarkRow,
    )

    private val memoryEnabled = memoryStates.map { it.enabled }
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var scheduledJob: Job? = null
    private val dirty = AtomicBoolean(true)
    @Volatile private var lastCleanWatermark: SourceWatermark? = null
    @Volatile private var backoffUntilMs: Long = 0L

    private val _cachedCount = MutableStateFlow(0)
    val cachedCount: StateFlow<Int> = _cachedCount.asStateFlow()
    private val _status = MutableStateFlow(SemanticSyncStatus())
    val status = _status.asStateFlow()
    @Volatile private var activeSync: Job? = null

    @Synchronized
    fun cancelSync() {
        scheduledJob?.cancel()
        activeSync?.cancel()
        dirty.set(true)
    }

    fun markDirty() {
        dirty.set(true)
    }

    suspend fun refreshCachedCount(): Int = withContext(Dispatchers.IO) {
        val cfg = runCatching { configFlow.first() }.getOrNull()
        val count = if (cfg == null || cfg.embeddingBaseUrl.isBlank() || cfg.embeddingModel.isBlank()) {
            0
        } else {
            runCatching { vectorStore.count(cfg.embeddingSignature) }.getOrDefault(0)
        }
        _cachedCount.value = count
        count
    }

    /** 触发后台防抖增量同步（450ms 合并突发写入）。 */
    fun request() {
        dirty.set(true)
        synchronized(this) {
            scheduledJob?.cancel()
            scheduledJob = scope.launch {
                delay(450)
                if (System.currentTimeMillis() < backoffUntilMs) return@launch
                try {
                    syncInternal(maxBatches = AUTO_SYNC_MAX_BATCHES, throwOnError = false)
                } catch (c: CancellationException) {
                    throw c
                } catch (e: Exception) {
                    backoffUntilMs = System.currentTimeMillis() + ERROR_BACKOFF_MS
                    android.util.Log.w("SimpleChat", "Background semantic sync deferred", e)
                }
            }
        }
    }

    /** 设置页手动触发：清除冷却并同步全量待更新项，异常原样抛给界面提示。 */
    suspend fun syncNow(): SemanticSyncReport = withContext(Dispatchers.IO) {
        backoffUntilMs = 0L
        dirty.set(true)
        lastCleanWatermark = null
        syncInternal(maxBatches = Int.MAX_VALUE, throwOnError = true)
    }

    suspend fun deleteConversations(ids: Collection<String>) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        mutex.withLock {
            dirty.set(true)
            lastCleanWatermark = null
            ids.forEach { runCatching { vectorStore.deleteConversation(it) } }
            refreshCachedCount()
        }
    }

    suspend fun clearConversations() = withContext(Dispatchers.IO) {
        mutex.withLock {
            dirty.set(true)
            lastCleanWatermark = null
            runCatching { vectorStore.clearConversations() }
            refreshCachedCount()
        }
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        mutex.withLock {
            dirty.set(true)
            lastCleanWatermark = null
            vectorStore.clearAll()
            _cachedCount.value = 0
            _status.value = SemanticSyncStatus()
        }
    }

    internal suspend fun syncInternal(maxBatches: Int, throwOnError: Boolean): SemanticSyncReport = mutex.withLock {
        val config = configFlow.first()
        if (!config.hasEmbedding) {
            refreshCachedCount()
            if (throwOnError) error("Embedding not configured")
            return@withLock SemanticSyncReport(0, 0)
        }
        val report = kotlinx.coroutines.coroutineScope {
                activeSync = coroutineContext[Job]
                _status.value = _status.value.copy(syncing = true, lastError = null)
                try {
                    whileConfigured(config) { syncConfigured(config, maxBatches, throwOnError) }
                } catch (c: CancellationException) {
                    dirty.set(true)
                    throw c
                } catch (e: Exception) {
                    _status.value = _status.value.copy(lastError = e.userMessage())
                    throw e
                } finally {
                    activeSync = null
                    _status.value = _status.value.copy(syncing = false)
                }
        }
        if (report != null) return@withLock report
        if (throwOnError) error("Embedding configuration changed")
        SemanticSyncReport(refreshCachedCount(), 0)
    }

    private suspend fun syncConfigured(config: MediaConfig, maxBatches: Int, throwOnError: Boolean): SemanticSyncReport? {
        val signature = config.embeddingSignature
        val watermark = currentWatermark(signature)
        if (!throwOnError && !dirty.get() && watermark == lastCleanWatermark) {
            val total = _cachedCount.value.takeIf { it > 0 } ?: vectorStore.count(signature).also { _cachedCount.value = it }
            return SemanticSyncReport(totalCached = total, updated = 0)
        }
        // Clear dirty before scanning so concurrent writes arriving during sync re-mark dirty safely.
        dirty.set(false)
        val desired = collectDesiredItems()
        val existing = vectorStore.storedHashes(signature)

        val preserved = if (watermark.memoryEnabled && memoryStates.first().enabled) emptySet() else
            existing.keys.filterTo(mutableSetOf()) { it.startsWith("mem:") }
        val staleKeys = existing.keys - desired.keys - preserved
        _status.value = _status.value.copy(desired = (desired.keys + preserved).size)
        if (staleKeys.isNotEmpty()) {
            vectorStore.deleteKeys(signature, staleKeys)
        }

        val changed = desired.values.filter { existing[it.itemKey] != it.contentHash }
        var updatedCount = 0
        // Revoking automatic memory must cancel its HTTP request without interrupting chat indexing.
        val (memories, conversations) = changed.partition { it.kind == SqliteVectorStore.KIND_MEMORY }
        val allBatches = memories.chunked(EmbeddingApi.BATCH_SIZE) + conversations.chunked(EmbeddingApi.BATCH_SIZE)
        var incomplete = allBatches.size > maxBatches
        val batches = allBatches.take(maxBatches)
        for (batch in batches) {
            val vectors = try {
                if (!sameEmbeddingConnection(config, configFlow.first())) {
                    dirty.set(true)
                    lastCleanWatermark = null
                    return null
                }
                if (batch.first().kind == SqliteVectorStore.KIND_MEMORY) {
                    val embedded = memoryEnabled.whileAllowed { api.embedDocuments(config, batch.map { it.text }) }
                    if (embedded == null) {
                        incomplete = true
                        continue
                    }
                    embedded
                } else {
                    api.embedDocuments(config, batch.map { it.text })
                }
            } catch (c: CancellationException) {
                dirty.set(true)
                lastCleanWatermark = null
                throw c
            } catch (e: Exception) {
                incomplete = true
                _status.value = _status.value.copy(lastError = e.userMessage())
                backoffUntilMs = System.currentTimeMillis() + ERROR_BACKOFF_MS
                if (throwOnError) {
                    dirty.set(true)
                    lastCleanWatermark = null
                    throw e
                } else {
                    break
                }
            }
            val entries = batch.mapIndexed { idx, candidate ->
                VectorEntry(
                    itemKey = candidate.itemKey,
                    kind = candidate.kind,
                    conversationId = candidate.conversationId,
                    refId = candidate.refId,
                    createdAt = candidate.createdAt,
                    contentHash = candidate.contentHash,
                    vector = vectors[idx],
                )
            }
            vectorStore.upsertBatch(signature, entries)
            updatedCount += entries.size
            _cachedCount.value = vectorStore.count(signature)
        }

        if (updatedCount > 0 || existing.isNotEmpty()) {
            runCatching { vectorStore.deleteOtherSignatures(signature) }
        }
        val total = vectorStore.count(signature)
        _cachedCount.value = total
        if (incomplete) {
            dirty.set(true)
            lastCleanWatermark = null
        } else {
            lastCleanWatermark = watermark
        }
        return SemanticSyncReport(totalCached = total, updated = updatedCount)
    }

    private suspend fun currentWatermark(signature: String): SourceWatermark {
        val memState = memoryStates.first()
        var memHash = memState.entries.size
        if (memState.enabled) {
            for (entry in memState.entries) {
                memHash = 31 * memHash + entry.id.hashCode()
                memHash = 31 * memHash + entry.topic.hashCode()
                memHash = 31 * memHash + entry.content.hashCode()
                memHash = 31 * memHash + entry.updatedAt.hashCode()
            }
        }
        return SourceWatermark(
            signature = signature,
            memoryEnabled = memState.enabled,
            memoryFingerprint = memHash,
            db = db.conversationDao().semanticWatermark(),
        )
    }

    /**
     * 跨会话语义召回：按会话聚合摘要分与前三条用户提问分，供外层与 FTS4 BM25 做 RRF 融合。
     */
    internal suspend fun searchConversations(
        currentId: String,
        query: String,
        since: Long? = null,
        until: Long? = null,
        timeoutMs: Long = QUERY_TIMEOUT_MS,
    ): List<SemanticConversationHit> = withContext(Dispatchers.IO) {
        val config = runCatching { configFlow.first() }.getOrNull() ?: return@withContext emptyList()
        if (!config.hasEmbedding || query.isBlank()) return@withContext emptyList()
        val signature = config.embeddingSignature

        // Query-time quick catch-up: skip full scan when source watermark & dirty flag are clean.
        val needsCatchUp = dirty.get() || runCatching { currentWatermark(signature) != lastCleanWatermark }.getOrDefault(true)
        if (needsCatchUp && System.currentTimeMillis() >= backoffUntilMs && !mutex.isLocked) {
            withTimeoutOrNull(600L) {
                try { syncInternal(maxBatches = 1, throwOnError = false) }
                catch (c: CancellationException) { throw c }
                catch (_: Exception) { /* Search the existing index when catch-up fails. */ }
            }
        }
        if (vectorStore.count(signature) == 0) return@withContext emptyList()

        val queryVec = withTimeoutOrNull(timeoutMs) {
            try {
                whileConfigured(config) { api.embedQuery(config, query) }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                null
            }
        } ?: return@withContext emptyList()

        val rawHits = vectorStore.search(
            signature = signature,
            queryVector = queryVec,
            kinds = CONVERSATION_KINDS,
            excludeConversationId = currentId,
            minScore = MIN_CONVERSATION_SCORE,
            since = since,
            until = until,
            limit = 80,
        )
        if (rawHits.isEmpty()) return@withContext emptyList()

        // 备份替换或同步未追平时，向量库中仍可能有同 ID 的旧记录。
        val visibleIds = db.conversationDao().linkedHeaders(rawHits.map { it.conversationId }.distinct())
            .mapTo(HashSet()) { it.id }
        rawHits.groupBy { it.conversationId }
            .filterKeys { it in visibleIds }
            .map { (convId, group) ->
                val sumScore = group.filter { it.kind == SqliteVectorStore.KIND_SUMMARY }
                    .maxOfOrNull { it.score.toDouble() } ?: 0.0
                val userHits = group.filter { it.kind == SqliteVectorStore.KIND_USER }
                    .sortedByDescending { it.score }
                val userScore = userHits.take(3)
                    .mapIndexed { idx, hit -> hit.score.toDouble() / (1 shl idx) }
                    .sum()
                // Combine the strongest signal with a bounded bonus from corroborating hits.
                val combined = maxOf(sumScore * 1.05, userScore) + minOf(sumScore, userScore) * 0.25
                SemanticConversationHit(
                    conversationId = convId,
                    score = combined,
                    focusMessageIds = userHits.map { it.refId }.distinct().take(3),
                )
            }
            .sortedByDescending { it.score }
            .take(25)
    }

    /**
     * `read_conversation` 零成本辅助定位：仅当同一查询已在内存缓存中有向量时，
     * 返回该会话中语义最接近的最多 3 条用户消息 ID，不发起任何网络请求。
     */
    internal suspend fun cachedMatchedMessageIds(conversationId: String, query: String): List<String> =
        withContext(Dispatchers.IO) {
            if (db.conversationDao().isFictionalChat(conversationId) != false) return@withContext emptyList()
            val config = runCatching { configFlow.first() }.getOrNull() ?: return@withContext emptyList()
            if (!config.hasEmbedding) return@withContext emptyList()
            val queryVec = api.cachedQueryVector(config, query) ?: return@withContext emptyList()
            vectorStore.scoreConversationMessages(
                signature = config.embeddingSignature,
                conversationId = conversationId,
                queryVector = queryVec,
                minScore = MIN_CONVERSATION_SCORE,
                limit = 3,
            ).map { it.refId }
        }

    /**
     * 当记忆库条目数多到单轮上下文放不下（溢出预算）时，按语义余弦为记忆条目补充打分。
     */
    internal suspend fun scoreMemoriesForOverflow(
        entries: List<MemoryEntry>,
        query: String,
        timeoutMs: Long = 1200L,
        conversationId: String = "",
        useExistingIndexOnly: Boolean = false,
    ): Map<String, Float> = withContext(Dispatchers.IO) {
        if (entries.isEmpty() || query.isBlank()) return@withContext emptyMap()
        val config = runCatching { configFlow.first() }.getOrNull() ?: return@withContext emptyMap()
        if (!config.hasEmbedding) return@withContext emptyMap()
        val signature = config.embeddingSignature

        val allowed = memoryStates.map { state -> state.enabled && conversationId !in state.pausedConversationIds }
        // Bounded catch-up sync for missing/updated mem:* entries before scoring so recent writes are recallable.
        if (!useExistingIndexOnly && System.currentTimeMillis() >= backoffUntilMs) {
            withTimeoutOrNull(MEMORY_CATCH_UP_TIMEOUT_MS) {
                catchUpMemoryVectors(config, entries, allowed)
            }
        }
        if (vectorStore.count(signature) == 0) return@withContext emptyMap()

        val queryVec = withTimeoutOrNull(timeoutMs) {
            try {
                allowed.whileAllowed { whileConfigured(config) { api.embedQuery(config, query) } }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                null
            }
        } ?: return@withContext emptyMap()

        val entryIds = entries.mapTo(HashSet(entries.size)) { it.id }
        vectorStore.search(
            signature = signature,
            queryVector = queryVec,
            kinds = MEMORY_KINDS,
            minScore = MIN_MEMORY_SCORE,
            limit = entryIds.size,
            eligibleRefIds = entryIds,
        ).associate { it.refId to it.score }
    }

    private suspend fun catchUpMemoryVectors(config: MediaConfig, entries: List<MemoryEntry>, allowed: Flow<Boolean>) {
        if (!mutex.tryLock()) return
        try {
            allowed.whileAllowed {
                whileConfigured(config) {
                    val signature = config.embeddingSignature
                    val desired = LinkedHashMap<String, DesiredItem>(entries.size)
                    for (entry in entries) {
                        val text = EmbeddingText.forMemory(entry.recallTopic, entry.recallBody)
                        if (text.isEmpty()) continue
                        val key = "mem:${entry.id}"
                        desired[key] = DesiredItem(
                            itemKey = key,
                            kind = SqliteVectorStore.KIND_MEMORY,
                            conversationId = entry.sourceConversationId,
                            refId = entry.id,
                            createdAt = entry.updatedAt,
                            text = text,
                            contentHash = VectorQuantizer.contentHash(text),
                        )
                    }
                    if (desired.isEmpty()) return@whileConfigured
                    val existing = vectorStore.storedHashes(signature)
                    val changed = desired.values.filter { existing[it.itemKey] != it.contentHash }
                    if (changed.isEmpty()) return@whileConfigured
                    var updated = 0
                    for (batch in changed.chunked(EmbeddingApi.BATCH_SIZE)) {
                        val vectors = try {
                            if (!sameEmbeddingConnection(config, configFlow.first())) return@whileConfigured
                            api.embedDocuments(config, batch.map { it.text })
                        } catch (c: CancellationException) {
                            throw c
                        } catch (_: Exception) {
                            backoffUntilMs = System.currentTimeMillis() + ERROR_BACKOFF_MS
                            break
                        }
                        val vectorEntries = batch.mapIndexed { idx, candidate ->
                            VectorEntry(
                                itemKey = candidate.itemKey,
                                kind = candidate.kind,
                                conversationId = candidate.conversationId,
                                refId = candidate.refId,
                                createdAt = candidate.createdAt,
                                contentHash = candidate.contentHash,
                                vector = vectors[idx],
                            )
                        }
                        vectorStore.upsertBatch(signature, vectorEntries)
                        updated += vectorEntries.size
                    }
                    if (updated > 0) {
                        _cachedCount.value = vectorStore.count(signature)
                    }
                }
            }
        } finally {
            mutex.unlock()
        }
    }

    private data class DesiredItem(
        val itemKey: String,
        val kind: String,
        val conversationId: String,
        val refId: String,
        val createdAt: Long,
        val text: String,
        val contentHash: String,
    )

    private suspend fun collectDesiredItems(): LinkedHashMap<String, DesiredItem> {
        val map = LinkedHashMap<String, DesiredItem>()

        // 1. Both active memory pools already enforce their own limits.
        val memState = memoryStates.first()
        if (memState.enabled) {
            for (entry in memState.entries) {
                val text = EmbeddingText.forMemory(entry.recallTopic, entry.recallBody)
                if (text.isEmpty()) continue
                val key = "mem:${entry.id}"
                map[key] = DesiredItem(
                    itemKey = key,
                    kind = SqliteVectorStore.KIND_MEMORY,
                    conversationId = entry.sourceConversationId,
                    refId = entry.id,
                    createdAt = entry.updatedAt,
                    text = text,
                    contentHash = VectorQuantizer.contentHash(text),
                )
            }
        }

        // 2. Conversation summaries + meaningful titles
        val headers = db.conversationDao().allLinkedHeaders()
        val summariesById = com.simplechat.app.data.ActiveConversationSummaries(db).getAll().associateBy { it.conversationId }
        for (header in headers) {
            val sum = summariesById[header.id]
            val text = EmbeddingText.forSummary(
                title = header.title,
                summary = sum?.summary.orEmpty(),
                keywords = sum?.keywords.orEmpty(),
            )
            if (text.isEmpty()) continue
            val key = "sum:${header.id}"
            map[key] = DesiredItem(
                itemKey = key,
                kind = SqliteVectorStore.KIND_SUMMARY,
                conversationId = header.id,
                refId = header.id,
                createdAt = header.updatedAt,
                text = text,
                contentHash = VectorQuantizer.contentHash(text),
            )
        }

        // 3. Active user messages (capped at MAX_USER_MESSAGES & 400 chars/msg)
        val searchDao = db.searchDao()
        val userRows = searchDao.activeUserMessagesForEmbedding(MAX_USER_MESSAGES)
        for (row in userRows) {
            val attText = if (row.hasTextAttachments) {
                SearchIndexer.extractAttachmentIndexText(
                    runCatching { searchDao.sourceTextAttachmentChunk(row.id) }.getOrNull(),
                )
            } else ""
            val text = EmbeddingText.forUserMessage(row.content, attText)
            if (text.isEmpty()) continue
            val key = "usr:${row.id}"
            map[key] = DesiredItem(
                itemKey = key,
                kind = SqliteVectorStore.KIND_USER,
                conversationId = row.conversationId,
                refId = row.id,
                createdAt = row.createdAt,
                text = text,
                contentHash = VectorQuantizer.contentHash(text),
            )
        }

        return map
    }

    private suspend fun <T> whileConfigured(config: MediaConfig, block: suspend () -> T): T? =
        configFlow.map { sameEmbeddingConnection(config, it) }.whileAllowed(block)

    companion object {
        const val MAX_USER_MESSAGES = 3000
        const val AUTO_SYNC_MAX_BATCHES = 30
        const val QUERY_TIMEOUT_MS = 1800L
        const val MIN_CONVERSATION_SCORE = 0.34f
        const val MIN_MEMORY_SCORE = 0.30f
        private const val MEMORY_CATCH_UP_TIMEOUT_MS = 400L
        private const val ERROR_BACKOFF_MS = 30_000L
        private val CONVERSATION_KINDS = setOf(SqliteVectorStore.KIND_SUMMARY, SqliteVectorStore.KIND_USER)
        private val MEMORY_KINDS = setOf(SqliteVectorStore.KIND_MEMORY)
    }
}

private fun sameEmbeddingConnection(expected: MediaConfig, current: MediaConfig): Boolean =
    current.hasEmbedding && current.embeddingSignature == expected.embeddingSignature &&
        current.embeddingApiKey == expected.embeddingApiKey

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private suspend fun <T> Flow<Boolean>.whileAllowed(block: suspend () -> T): T? =
    distinctUntilChanged().mapLatest { allowed -> if (allowed) block() else null }.first()
