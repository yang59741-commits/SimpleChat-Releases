package com.simplechat.app.memory

import android.util.Log
import com.simplechat.app.data.SplashBirthday
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.MemoryMutation
import com.simplechat.app.net.MemoryTools
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.data.auxiliaryConnection
import com.simplechat.app.data.auxiliaryModel
import com.simplechat.app.net.requestPlainText
import java.time.Instant
import java.time.ZoneId
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class MemoryContext(
    val text: String = "",
    val entries: List<MemoryEntry> = emptyList(),
    val aliases: Map<String, String> = emptyMap(),
    val overflowed: Boolean = false,
    val snapshotEntries: List<MemoryEntry> = emptyList(),
    val totalCount: Int = 0,
    val semanticScores: Map<String, Float> = emptyMap(),
    /** Settings-backed facts are separate from editable entries and their citation IDs. */
    val systemMemory: String = "",
)

class MemoryEngine(
    internal val memoryStore: MemoryStore,
    private val semanticIndexerProvider: (() -> com.simplechat.app.embedding.SemanticIndexer?)? = null,
    private val chatApiProvider: (() -> ChatApi?)? = null,
    private val openCodeSessionIdProvider: (() -> String)? = null,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    val warehouseStore: MemoryWarehouseStore?
        get() = memoryStore.warehouseStore

    private val compressionMutex = Mutex()
    suspend fun contextFor(query: String, conversationId: String = "", immersive: Boolean = false): String =
        contextWithSources(query, conversationId = conversationId, immersive = immersive).text

    /** 供端到端实时语音通话使用的纯口语记忆摘要：不含编号标签或工具调用指示。 */
    suspend fun voiceContext(conversationId: String = "", birthday: SplashBirthday? = null): String {
        return try {
            val state = memoryStore.read()
            if (state.enabled && (conversationId.isBlank() || conversationId !in state.pausedConversationIds)) {
                listOf(birthdayContext(birthday), MemorySelection.voiceContext(state.entries))
                    .filter(String::isNotBlank).joinToString("\n\n")
            } else ""
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ""
        }
    }

    private fun birthdayContext(birthday: SplashBirthday?): String =
        birthdayMemory(birthday, Instant.ofEpochMilli(nowMs()).atZone(ZoneId.systemDefault()).toLocalDate())

    suspend fun toolsForTurn(
        conversationId: String,
        userMessageId: String,
        userText: String,
        previousUserText: String? = null,
        aliasOf: ((MemoryEntry) -> String)? = null,
        onMutation: (MemoryMutation) -> Unit = {},
        roleplay: Boolean = false,
        preseededSnapshot: List<MemoryEntry>? = null,
        aliasResolver: ((String) -> String?)? = null,
        onStatus: ((String?) -> Unit)? = null,
        onSuggestion: ((VoiceMemoryExtractor.Candidate) -> Unit)? = null,
        previousAssistantText: String? = null,
        onActiveMemoryEngaged: ((Set<String>) -> Unit)? = null,
        immersive: Boolean = false,
        userDescription: String = "",
    ): MemoryTools? {
        val state = readStateForTools() ?: return null
        if (!state.enabled) return null
        if (conversationId.isNotBlank() && conversationId in state.pausedConversationIds) return null
        val effectiveMode = state.writeMode.takeIf { it in MemoryWriteMode.ALL } ?: MemoryWriteMode.HYBRID
        val readOnly = effectiveMode == MemoryWriteMode.READ_ONLY || roleplay
        val hasWarehouse = memoryStore.warehouseStore != null && runCatching {
            val wh = memoryStore.readWarehouse()
            wh.entries.isNotEmpty() || wh.clusters.isNotEmpty()
        }.getOrDefault(false)
        if (readOnly && !hasWarehouse && (state.entries.isEmpty() || preseededSnapshot == state.entries)) return null
        val reportedOperations = Collections.synchronizedSet(mutableSetOf<String>())
        val emitMutationOnce: (MemoryMutation) -> Unit = { mutation ->
            val key = mutation.operationId.ifEmpty { "${mutation.action}:${mutation.memoryId}" }
            if (reportedOperations.add(key)) onMutation(mutation)
        }
        return MemoryToolSession(
            conversationId = conversationId,
            messageId = userMessageId,
            userText = userText,
            read = memoryStore::read,
            save = { write, snapshot ->
                memoryStore.saveFromTool(write, snapshot, effectiveMode, onCommitted = emitMutationOnce).also { res ->
                    if (res.status in MUTATED_STATUSES) semanticIndexerProvider?.invoke()?.request()
                }
            },
            delete = { id, snapshot ->
                memoryStore.deleteFromTool(id, snapshot, conversationId, effectiveMode, onCommitted = emitMutationOnce).also { res ->
                    if (res.status in MUTATED_STATUSES) semanticIndexerProvider?.invoke()?.request()
                }
            },
            reportError = ::reportError,
            previousUserText = previousUserText,
            previousAssistantText = previousAssistantText,
            aliasOf = aliasOf,
            onMutation = emitMutationOnce,
            writeMode = effectiveMode,
            preseededSnapshot = preseededSnapshot,
            aliasResolver = aliasResolver,
            onStatus = onStatus,
            onSuggestion = onSuggestion,
            userDescription = userDescription,
            remindersEnabled = state.remindersEnabled,
            nowMs = nowMs,
            readOnly = readOnly,
            readWarehouse = memoryStore.warehouseStore?.let { { memoryStore.readWarehouse() } },
            restore = { id ->
                memoryStore.restoreFromWarehouseTool(
                    entryId = id,
                    conversationId = conversationId,
                    sessionMode = effectiveMode,
                    onCommitted = emitMutationOnce,
                ).also { res ->
                    if (res.status == "promoted") semanticIndexerProvider?.invoke()?.request()
                }
            },
            onActiveRecalled = { ids -> if (ids.isNotEmpty()) onActiveMemoryEngaged?.invoke(ids) },
            onActiveUpdated = { id -> onActiveMemoryEngaged?.invoke(setOf(id)) },
            immersive = immersive,
        )
    }

    suspend fun contextWithSources(
        query: String,
        aliasOf: ((MemoryEntry) -> String)? = null,
        conversationId: String = "",
        birthday: SplashBirthday? = null,
        immersive: Boolean = false,
    ): MemoryContext {
        return try {
            var state = memoryStore.read()
            if (!state.enabled) return MemoryContext()
            if (conversationId.isNotBlank() && conversationId in state.pausedConversationIds) return MemoryContext()
            val semanticScores = if (MemorySelection.wouldOverflow(state.entries) && query.isNotBlank()) {
                val scores = try {
                    semanticIndexerProvider?.invoke()?.scoreMemoriesForOverflow(state.entries, query, conversationId = conversationId).orEmpty()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyMap()
                }
                state = memoryStore.read()
                if (!state.enabled || conversationId in state.pausedConversationIds) return MemoryContext()
                scores
            } else emptyMap()
            MemorySelection.contextForTurn(state.entries, query, aliasOf, semanticScores, immersive = immersive)
                .copy(semanticScores = semanticScores, systemMemory = birthdayContext(birthday))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            reportError(MemoryErrors.CONTEXT_FAILED)
            MemoryContext()
        }
    }

    /** 撤销对话内自动写入/更新/删除的记忆条目。 */
    suspend fun undoMutation(mutation: MemoryMutation): Boolean {
        return try {
            memoryStore.undoMutation(mutation).also { changed ->
                if (changed) semanticIndexerProvider?.invoke()?.request()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    suspend fun saveManualEntries(entries: List<MemoryEntry>): Int {
        var added = 0
        for (entry in entries) {
            runCatching {
                memoryStore.upsert(entry)
                added++
            }
        }
        if (added > 0) semanticIndexerProvider?.invoke()?.request()
        return added
    }

    suspend fun saveSuggestedEntries(
        candidates: List<VoiceMemoryExtractor.Candidate>,
        origin: String,
    ): MemoryBatchSaveResult {
        if (candidates.isEmpty()) return MemoryBatchSaveResult(0)
        val result = memoryStore.saveSuggestions(candidates, origin)
        if (result.savedCount > 0) semanticIndexerProvider?.invoke()?.request()
        return result
    }

    suspend fun readAll(): MemoryState = memoryStore.read()

    suspend fun recordTurnUsage(
        conversationId: String,
        userText: String,
        citedMemoryIds: Set<String> = emptySet(),
        recalledOrUpdatedIds: Set<String> = emptySet(),
        semanticScores: Map<String, Float> = emptyMap(),
        nowMs: Long = this.nowMs(),
    ): TurnUsageResult = try {
        memoryStore.recordTurnUsage(
            conversationId = conversationId,
            userText = userText,
            citedMemoryIds = citedMemoryIds,
            recalledOrUpdatedIds = recalledOrUpdatedIds,
            semanticScores = semanticScores,
            nowMs = nowMs,
        ).also { result ->
            if (result.migratedEntries.isNotEmpty()) {
                semanticIndexerProvider?.invoke()?.request()
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        TurnUsageResult()
    }

    suspend fun promoteFromWarehouse(entryId: String): PromoteResult =
        memoryStore.promoteFromWarehouse(entryId).also { result ->
            if (result.status == "promoted") semanticIndexerProvider?.invoke()?.request()
        }

    suspend fun demoteToWarehouse(entryId: String): Boolean =
        memoryStore.demoteToWarehouse(entryId).also { changed ->
            if (changed) semanticIndexerProvider?.invoke()?.request()
        }

    /** 手动压缩可以提前执行。所有压缩只处理已入库简记和摘要。 */
    suspend fun compressWarehouseNow(
        stored: StoredSettings,
        model: ModelInfo? = null,
        manual: Boolean = true,
        chatApi: ChatApi? = null,
        openCodeSessionId: String? = null,
        conversationId: String = "",
    ): CompressionResult {
        val connection = stored.auxiliaryConnection()
        val now = nowMs()
        if (connection == null) {
            if (!manual) {
                runCatching { memoryStore.warehouseStore?.recordCompressionFailure(now) }
            }
            return CompressionResult("no_credentials")
        }
        val api = chatApi ?: chatApiProvider?.invoke() ?: return CompressionResult("failed", errorMessage = "ChatApi unavailable")
        val resolvedModel = model ?: connection.auxiliaryModel()
        val sessionId = openCodeSessionId ?: openCodeSessionIdProvider?.invoke().orEmpty()
        return compressWarehouseWith(manual = manual, nowMs = now, conversationId = conversationId) { systemPrompt, userPrompt ->
            api.requestPlainText(
                stored = connection,
                model = resolvedModel,
                openCodeSessionId = sessionId,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                maxTokens = MemoryWarehouseCompression.COMPRESSION_MAX_TOKENS,
                temperature = MemoryWarehouseCompression.COMPRESSION_TEMPERATURE,
                thinkingEnabled = false,
            )
        }
    }

    internal suspend fun compressWarehouseWith(
        manual: Boolean,
        nowMs: Long = this.nowMs(),
        conversationId: String = "",
        requestText: suspend (systemPrompt: String, userPrompt: String) -> String?,
    ): CompressionResult {
        val ws = memoryStore.warehouseStore ?: return CompressionResult("disabled")
        if (!manual && !compressionMutex.tryLock()) {
            return CompressionResult("busy")
        }
        return try {
            if (manual) {
                compressionMutex.withLock {
                    runCompressionLocked(ws, manual = true, nowMs, conversationId, requestText)
                }
            } else {
                runCompressionLocked(ws, manual = false, nowMs, conversationId, requestText)
            }
        } finally {
            if (!manual) compressionMutex.unlock()
        }
    }

    private suspend fun runCompressionLocked(
        ws: MemoryWarehouseStore,
        manual: Boolean,
        nowMs: Long,
        conversationId: String,
        requestText: suspend (systemPrompt: String, userPrompt: String) -> String?,
    ): CompressionResult {
        fun allowed(state: MemoryState): Boolean = state.enabled && (manual ||
            (state.writeMode != MemoryWriteMode.READ_ONLY && conversationId !in state.pausedConversationIds))

        val (activeState, warehouse) = try {
            memoryStore.withLockedState { current ->
                if (!allowed(current)) return@withLockedState null
                val activeIds = current.entries.mapTo(HashSet()) { it.id }
                ws.pruneActiveDuplicates(activeIds)
                current to ws.read()
            } ?: return CompressionResult("disabled")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return CompressionResult("failed", errorMessage = error.message)
        }
        if (warehouse.entries.size + warehouse.clusters.size < MemoryTiering.MIN_CLUSTER_SIZE) {
            return CompressionResult("insufficient")
        }
        if (!manual && !MemoryTiering.canAutoCompress(warehouse, nowMs)) {
            return CompressionResult("skipped_backoff")
        }
        val batch = MemoryWarehouseCompression.selectBatch(warehouse)
        if (batch.size < MemoryTiering.MIN_CLUSTER_SIZE) return CompressionResult("insufficient")
        val rawResponse = try {
            requestText(MemoryWarehouseCompression.SYSTEM_PROMPT, MemoryWarehouseCompression.buildPrompt(batch))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            runCatching { ws.recordCompressionFailure(nowMs) }
            return CompressionResult("failed", errorMessage = error.message)
        }
        val plan = rawResponse?.let {
            MemoryWarehouseCompression.parseAndPlan(
                raw = it,
                currentEntries = batch,
                nowMs = nowMs,
                currentTurn = activeState.globalTurnCounter,
            )
        }
        if (plan == null) {
            runCatching { ws.recordCompressionFailure(nowMs) }
            return CompressionResult("failed")
        }
        val applied = try {
            memoryStore.restore { current ->
                if (!allowed(current)) return@restore current to null
                if (!ws.applyCompressionPlan(plan, nowMs = nowMs)) return@restore current to false
                val removed = plan.replaced.mapTo(HashSet()) { it.id }
                current.dropCompressedHistory(removed) to true
            } ?: return CompressionResult("disabled")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            runCatching { ws.recordCompressionFailure(nowMs) }
            return CompressionResult("failed", errorMessage = error.message)
        }
        if (plan.isEmpty) return CompressionResult("empty")
        return if (applied) {
            CompressionResult(
                status = "compressed",
                clustersCreated = plan.clusters.size,
                entriesCompressed = plan.replaced.size,
            )
        } else {
            CompressionResult("failed")
        }
    }

    private suspend fun readStateForTools(): MemoryState? = try {
        memoryStore.read()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        reportError(MemoryErrors.CONTEXT_FAILED)
        null
    }

    private suspend fun reportError(message: String) {
        try {
            memoryStore.recordError(message)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Log.w("SimpleChatMemory", "长期记忆错误状态无法保存，普通聊天继续。")
        }
    }

    companion object {
        private val MUTATED_STATUSES = setOf("saved", "updated", "deleted", "restored")
    }
}
