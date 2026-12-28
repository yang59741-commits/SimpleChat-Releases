package com.simplechat.app.memory

import android.content.res.Resources
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.SoftwareKeyboardController
import com.simplechat.app.AppContainer
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.AppTextIOException
import com.simplechat.app.data.auxiliaryConnection
import com.simplechat.app.data.auxiliaryModel
import com.simplechat.app.data.userMessage
import com.simplechat.app.net.requestPlainText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal class MemoryScreenActions(
    val ui: MemoryScreenState,
    val container: AppContainer,
    private val scope: CoroutineScope,
    val resources: Resources,
    private val focusManager: FocusManager,
    private val keyboardController: SoftwareKeyboardController?,
    currentState: State<MemoryState>,
    val warehouseState: MemoryWarehouseState,
    val hasCompressionBatch: Boolean,
    val undoHistory: List<MemoryUndoSnapshot>,
) {
    val state by currentState
    val store = container.memoryStore
    val warehouseStore: MemoryWarehouseStore? = container.memoryWarehouseStore
    private val engine = container.memoryEngine
    private val failedText = resources.getString(R.string.memory_op_failed)
    private val needKeyText = resources.getString(R.string.memory_consolidate_need_key)
    private val consolidateFailedText = resources.getString(R.string.memory_consolidate_failed)
    private val consolidateEmptyText = resources.getString(R.string.memory_consolidate_empty)
    val consolidateDoneText = resources.getString(R.string.memory_consolidate_done)
    val consolidateConflictText = resources.getString(R.string.memory_consolidate_conflict)
    val changedGoalText = resources.getString(R.string.memory_stale_changed)
    val staleKeptText = resources.getString(R.string.memory_stale_kept_notice)
    val movedToWarehouseText = resources.getString(R.string.memory_moved_to_warehouse)

    fun showZone(zone: MemoryZone?, targetId: String? = null): Unit = with(ui) {
        if (zone != null) focusManager.clearFocus()
        selectedZone = zone
        sheetExpanded = false
        sheetScrollTargetId = targetId
        if (targetId != null) sheetScrollToken++
    }
    fun dismissSearchInput(): Unit = with(ui) {
        searchOpen = false
        focusManager.clearFocus()
        keyboardController?.hide()
    }
    fun closeSearch(): Unit = with(ui) {
        dismissSearchInput()
        searchQuery = ""
    }
    fun openSearch(): Unit = with(ui) {
        showZone(null)
        filterKey = "all"
        searchOpen = true
    }
    fun selectSegment(next: MemorySegment): Unit = with(ui) {
        if (segment == next) return
        if (next == MemorySegment.ZINE) dismissSearchInput()
        segment = next
    }
    fun execute(reindex: Boolean = true, action: suspend () -> Unit): Unit = with(ui) {
        if (busy || consolidating || compressingWarehouse) return
        busy = true
        notice = null
        noticePositive = false
        scope.launch {
            try {
                action()
                if (reindex) container.semanticIndexer.request()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                notice = if (error is AppTextException || error is AppTextIOException) error.userMessage() else failedText
            } finally {
                busy = false
            }
        }
    }

    fun runConsolidation(): Unit = with(ui) {
        val currentEntries = state.entries
        if (busy || consolidating || compressingWarehouse || !state.enabled || currentEntries.count { !it.isAdventureMemory } < 2) return
        consolidating = true
        notice = null
        noticePositive = false
        scope.launch {
            try {
                val stored = container.settingsStore.flow.first().auxiliaryConnection()
                if (stored == null) {
                    notice = needKeyText
                    return@launch
                }
                val response = container.chatApi.requestPlainText(
                    stored = stored,
                    model = stored.auxiliaryModel(),
                    openCodeSessionId = container.openCodeSessionId,
                    systemPrompt = MemoryConsolidation.SYSTEM_PROMPT,
                    userPrompt = MemoryConsolidation.buildPrompt(currentEntries),
                    maxTokens = 2000,
                    temperature = 0.1,
                )
                val plan = response?.let { MemoryConsolidation.parseAndPlan(it, currentEntries) }
                if (plan == null) {
                    notice = consolidateFailedText
                } else if (plan.isEmpty) {
                    notice = consolidateEmptyText
                    noticePositive = true
                } else {
                    consolidationPlan = plan
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                notice = consolidateFailedText
            } finally {
                consolidating = false
            }
        }
    }

    fun runWarehouseCompression(): Unit = with(ui) {
        if (busy || consolidating || compressingWarehouse || !state.enabled || warehouseStore == null) return
        if (!hasCompressionBatch) {
            notice = resources.getString(R.string.memory_warehouse_compress_insufficient)
            noticePositive = false
            return
        }
        compressingWarehouse = true
        notice = null
        noticePositive = false
        scope.launch {
            try {
                val stored = container.settingsStore.flow.first()
                val result = engine.compressWarehouseNow(
                    stored = stored,
                    manual = true,
                    chatApi = container.chatApi,
                    openCodeSessionId = container.openCodeSessionId,
                )
                when (result.status) {
                    "compressed" -> {
                        notice = resources.getString(
                            R.string.memory_warehouse_compress_done,
                            result.entriesCompressed,
                            result.clustersCreated,
                        )
                        noticePositive = true
                    }
                    "empty" -> {
                        notice = resources.getString(R.string.memory_warehouse_compress_empty)
                        noticePositive = true
                    }
                    "insufficient" -> notice = resources.getString(R.string.memory_warehouse_compress_insufficient)
                    "no_credentials" -> notice = resources.getString(R.string.memory_warehouse_compress_need_key)
                    "disabled" -> notice = resources.getString(R.string.memory_warehouse_compress_disabled)
                    "busy" -> notice = resources.getString(R.string.memory_warehouse_compress_busy)
                    else -> notice = resources.getString(R.string.memory_warehouse_compress_failed)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                notice = resources.getString(R.string.memory_warehouse_compress_failed)
            } finally {
                compressingWarehouse = false
            }
        }
    }

    fun promoteFromWarehouse(entryId: String): Unit = with(ui) {
        execute(reindex = true) {
            val result = store.promoteFromWarehouse(entryId)
            when (result.status) {
                "promoted" -> {
                    notice = if (result.evictedEntry != null) {
                        resources.getString(R.string.memory_warehouse_promoted_evicted)
                    } else {
                        resources.getString(R.string.memory_warehouse_promoted)
                    }
                    noticePositive = true
                }
                "already_active" -> {
                    notice = resources.getString(R.string.memory_warehouse_already_active)
                    noticePositive = true
                }
                "full" -> {
                    val adventure = (warehouseState.entries + warehouseState.pending)
                        .any { it.entry.id == entryId && it.entry.isAdventureMemory }
                    notice = resources.getString(
                        if (adventure) R.string.memory_warehouse_promote_adventure_full else R.string.memory_warehouse_promote_full,
                        MemoryRules.capacity(adventure),
                    )
                    noticePositive = false
                }
                "expired" -> {
                    notice = resources.getString(R.string.memory_warehouse_expired)
                    noticePositive = false
                }
                "duplicate" -> {
                    notice = resources.getString(R.string.memory_warehouse_promote_duplicate)
                    noticePositive = false
                }
                else -> {
                    notice = resources.getString(R.string.memory_warehouse_not_found)
                    noticePositive = false
                }
            }
        }
    }

    fun undoThrough(snapshot: MemoryUndoSnapshot): Unit = with(ui) {
        val index = undoHistory.indexOfFirst { it.id == snapshot.id }
        if (index < 0) return
        val steps = undoHistory.take(index + 1).map { it.id }
        execute {
            undoHistoryOpen = false
            val restored = store.undoHistorySnapshot(snapshot.id, expectedStepIds = steps)
            notice = resources.getString(
                if (restored) R.string.memory_undo_history_done else R.string.memory_undo_history_unavailable,
            )
            noticePositive = restored
        }
    }

}
