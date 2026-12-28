package com.simplechat.app.memory

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.settings.SettingsFootnote
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.theme.LocalChatColors

internal class MemoryBrainSections(
    val capacityMessage: String?,
    val canConsolidate: Boolean,
    val showCompressWarehouse: Boolean,
    val canCompressWarehouse: Boolean,
    val showLastError: Boolean,
    val showActiveSection: Boolean,
    val showWarehouseSection: Boolean,
    val showNotificationWarning: Boolean,
    val showAlarmWarning: Boolean,
    val searchVisible: Boolean,
)

@Composable
internal fun MemoryScreenActions.MemoryLibraryContent(
    artwork: MemoryArtwork,
    rows: MemoryLibraryRows,
    searchVisible: Boolean,
    onOpenSource: (conversationId: String, messageId: String?) -> Unit = { _, _ -> },
    focusMemoryId: String? = null,
    focusMemoryToken: Int = 0,
    scrollToTopRequested: Boolean = false,
    onScrolledToTop: () -> Unit = {},
    onFocusMemoryConsumed: () -> Unit = {},
): Unit = with(ui) {
    val colors = LocalChatColors.current
    val context = LocalContext.current
    val memoryNotFoundText = stringResource(R.string.zine_memory_not_found)
    with(rows) {
        val listState = rememberLazyListState()
        val activeInnerListState = rememberLazyListState()
        val brainScrollState = rememberScrollState()
        LaunchedEffect(scrollToTopRequested) {
            if (scrollToTopRequested) {
                if (listViewMode) {
                    listState.scrollToItem(0)
                    // 内层列表可能仍在屏幕外，等它布局时再回到首项。
                    activeInnerListState.requestScrollToItem(0)
                } else {
                    closeSearch()
                    showZone(null)
                    brainScrollState.scrollTo(0)
                }
                onScrolledToTop()
            }
        }
        val filtering = searchQuery.isNotBlank() || filterKey != "all"
        val showFilterBar = entries.isNotEmpty() || hasWarehouseItems || filtering
        val canConsolidate = writable && state.enabled && ordinaryCount >= 2
        val showCompressWarehouse = warehouseStore != null && hasCompressionBatch
        val pending = if (!filtering && warehouseSubFilter == "all") warehouseState.pending else emptyList()
        val canCompressWarehouse = warehouseWritable && state.enabled && showCompressWarehouse

        val showLastError = !readError && state.lastError.isNotBlank()
        val showStaleBanner = visibleStaleGoals.isNotEmpty()
        val showActiveSection = ready || entries.isNotEmpty()
        val capacityMessage = when {
            hardFull -> stringResource(R.string.memory_active_hard_full, MemoryRules.MAX_ENTRIES)
            !atCapacity -> null
            warehouseStore != null -> stringResource(R.string.memory_active_capacity_hint, MemoryRules.MAX_ENTRIES)
            else -> stringResource(R.string.memory_full, MemoryRules.MAX_ENTRIES)
        }
        val showWarehouseSection = warehouseReady || warehouseReadError || warehouseTotalCount > 0

        val showNotificationWarning = state.enabled && state.remindersEnabled && !canNotify
        val showAlarmWarning = state.enabled && state.remindersEnabled && !canExact && Build.VERSION.SDK_INT >= 31
        val showReminderWarnings = showNotificationWarning || showAlarmWarning
        val prefixCount = (if (showReminderWarnings) 1 else 0) +
            (if (readError) 1 else 0) +
            (if (consolidating) 1 else 0) +
            (if (showLastError) 1 else 0) +
            (if (showStaleBanner) 1 else 0) +
            (if (showFilterBar) 1 else 0)

        val activeBodyItems = when {
            filteredEntries.isEmpty() -> 1
            filteredEntries.size > ACTIVE_FADE_THRESHOLD -> 1
            else -> filteredEntries.size
        }
        val activeSectionCount = if (showActiveSection) 1 + activeBodyItems else 0
        val warehouseHeaderIndex = prefixCount + activeSectionCount + (if (capacityMessage != null) 1 else 0)

        LaunchedEffect(
            focusMemoryId,
            focusMemoryToken,
            listViewMode,
            ready,
            warehouseReady,
            pending,
            warehouseReadError,
            filtering,
            warehouseSubFilter,
            entries,
            warehouseState,
            filteredEntries,
            filteredWarehouseEntries,
            filteredWarehouseClusters,
        ) {
            val targetId = focusMemoryId ?: return@LaunchedEffect
            if (filtering || warehouseSubFilter != "all") return@LaunchedEffect
            if (!ready && entries.isEmpty()) return@LaunchedEffect
            if (!listViewMode) {
                val targetZone = MemoryZone.zoneForMemoryId(targetId, entries, warehouseState)
                if (targetZone != null) {
                    showZone(targetZone, targetId = targetId)
                    highlightedMemoryId = targetId
                    onFocusMemoryConsumed()
                    return@LaunchedEffect
                }
                if (ready && (warehouseReady || warehouseReadError)) {
                    notice = memoryNotFoundText
                    noticePositive = false
                    onFocusMemoryConsumed()
                }
                return@LaunchedEffect
            }
            val idxActive = filteredEntries.indexOfFirst { it.id == targetId }
            if (idxActive >= 0) {
                withFrameNanos { }
                if (filteredEntries.size > ACTIVE_FADE_THRESHOLD) {
                    listState.animateScrollToItem(index = prefixCount + 1, scrollOffset = -24)
                    activeInnerListState.animateScrollToItem(index = idxActive, scrollOffset = -48)
                } else {
                    listState.animateScrollToItem(index = prefixCount + 1 + idxActive, scrollOffset = -48)
                }
                highlightedMemoryId = targetId
                onFocusMemoryConsumed()
                return@LaunchedEffect
            }
            val idxPending = pending.indexOfFirst { it.entry.id == targetId }
            if (idxPending >= 0 && showWarehouseSection && !warehouseReadError) {
                withFrameNanos { }
                listState.animateScrollToItem(index = warehouseHeaderIndex + 1 + idxPending, scrollOffset = -48)
                highlightedMemoryId = targetId
                onFocusMemoryConsumed()
                return@LaunchedEffect
            }
            val idxWarehouseEntry = filteredWarehouseEntries.indexOfFirst { it.entry.id == targetId }
            if (idxWarehouseEntry >= 0 && showWarehouseSection && !warehouseReadError) {
                withFrameNanos { }
                val beforeEntries = 1 + pending.size +
                    (if (compressingWarehouse) 1 else 0) +
                    (if (showWarehouseSubFilters) 1 else 0) +
                    (if (filteredWarehouseClusters.isNotEmpty()) 1 else 0)
                listState.animateScrollToItem(
                    index = warehouseHeaderIndex + beforeEntries + idxWarehouseEntry,
                    scrollOffset = -48,
                )
                highlightedMemoryId = targetId
                onFocusMemoryConsumed()
                return@LaunchedEffect
            }
            val idxCluster = filteredWarehouseClusters.indexOfFirst { it.id == targetId }
            if (idxCluster >= 0 && showWarehouseSection && !warehouseReadError) {
                withFrameNanos { }
                val entriesBlock = if (filteredWarehouseEntries.isNotEmpty()) {
                    1 + filteredWarehouseEntries.size
                } else 0
                val beforeClusters = 1 + pending.size +
                    (if (compressingWarehouse) 1 else 0) +
                    (if (showWarehouseSubFilters) 1 else 0) +
                    entriesBlock +
                    1
                listState.animateScrollToItem(
                    index = warehouseHeaderIndex + beforeClusters + idxCluster,
                    scrollOffset = -48,
                )
                highlightedMemoryId = targetId
                onFocusMemoryConsumed()
                return@LaunchedEffect
            }
            if (ready && (warehouseReady || warehouseReadError)) {
                notice = memoryNotFoundText
                noticePositive = false
                onFocusMemoryConsumed()
            }
        }
        val archiveToWarehouseAction: ((MemoryEntry) -> Unit)? = if (warehouseStore != null) { entry ->
            execute(reindex = true) {
                val moved = store.demoteToWarehouse(entry.id)
                if (moved) {
                    notice = movedToWarehouseText
                    noticePositive = true
                }
            }
        } else null

        if (!listViewMode) {
            val sections = MemoryBrainSections(
                capacityMessage = capacityMessage,
                canConsolidate = canConsolidate,
                showCompressWarehouse = showCompressWarehouse,
                canCompressWarehouse = canCompressWarehouse,
                showLastError = showLastError,
                showActiveSection = showActiveSection,
                showWarehouseSection = showWarehouseSection,
                showNotificationWarning = showNotificationWarning,
                showAlarmWarning = showAlarmWarning,
                searchVisible = searchVisible,
            )
            MemoryBrainContent(rows, sections, artwork, brainScrollState, archiveToWarehouseAction, onOpenSource)
        } else LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 19.dp, end = 19.dp, bottom = 24.dp),
        ) {
            if (showReminderWarnings) {
                item(key = "reminder_warnings", contentType = "warning") {
                    Column(Modifier.fillMaxWidth()) {
                        if (showNotificationWarning) {
                            Text(stringResource(R.string.memory_reminder_access), Modifier.clickable {
                                val action = android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                                context.startActivity(action)
                            }.padding(vertical = 6.dp), color = colors.warningText)
                        }
                        if (showAlarmWarning) {
                            Text(stringResource(R.string.memory_exact_access), Modifier.clickable {
                                val action = android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                    android.net.Uri.parse("package:${context.packageName}"))
                                if (action.resolveActivity(context.packageManager) != null) context.startActivity(action)
                            }.padding(vertical = 6.dp), color = colors.warningText)
                        }
                    }
                }
            }
            if (readError) {
                item(key = "read_error", contentType = "error") {
                    MemoryErrorCard(
                        message = stringResource(R.string.memory_read_error),
                        action = stringResource(R.string.action_retry),
                        onAction = {
                            ready = false
                            readError = false
                            readAttempt++
                        },
                    )
                }
            }
            if (consolidating) {
                item(key = "consolidating", contentType = "footnote") {
                    SettingsFootnote(stringResource(R.string.memory_consolidate_running), color = MaterialTheme.colorScheme.primary)
                }
            }
            if (showLastError) {
                item(key = "last_error", contentType = "error") {
                    Column(Modifier.fillMaxWidth()) {
                        SettingsSectionLabel(stringResource(R.string.memory_last_error))
                        MemoryErrorCard(
                            message = stringResource(MemoryErrors.resource(state.lastError)),
                            action = stringResource(R.string.memory_clear_error),
                            enabled = writable,
                            onAction = { execute { store.recordError("") } },
                        )
                    }
                }
            }
            if (showStaleBanner) {
                item(key = "stale_banner", contentType = "banner") {
                    Column(Modifier.fillMaxWidth()) {
                        StaleGoalsBannerCard(
                            count = visibleStaleGoals.size,
                            reviewing = filterKey == "stale",
                            showReview = filterKey != "pinned",
                            enabled = writable,
                            onReview = { filterKey = if (filterKey == "stale") "all" else "stale" },
                            onArchiveAll = {
                                notice = null
                                goalsToDelete = visibleStaleGoals
                            },
                        )
                    }
                }
            }
            if (showFilterBar) {
                item(key = "filter_bar", contentType = "filter") {
                    Column(Modifier.fillMaxWidth()) {
                        MemoryFilterBar(
                            query = searchQuery,
                            onQueryChange = { searchQuery = it },
                            selectedFilter = filterKey,
                            onSelectFilter = { filterKey = it },
                            hasPinned = hasPinned,
                            hasStaleGoals = staleGoals.isNotEmpty(),
                        )
                    }
                }
            }
            if (showActiveSection) {
                memoryListItems(
                    ordinaryCount = ordinaryCount,
                    adventureCount = adventureCount,
                    entries = filteredEntries,
                    highlightedMemoryId = highlightedMemoryId,
                    staleDays = staleDaysById,
                    filtering = filtering,
                    enabled = writable,
                    consolidating = consolidating,
                    onLongPress = { batchStartId = it.id; managing = true },
                    semanticIds = if (searchQuery.isBlank()) emptySet() else filteredEntries.filterNot { matchesMemoryText(it, searchQuery.trim()) }.mapTo(mutableSetOf()) { it.id },
                    canConsolidate = canConsolidate,
                    onConsolidate = { runConsolidation() },
                    onEdit = ui::edit,
                    onTogglePin = { entry -> execute { store.setPinned(entry.id, !entry.pinned) } },
                    onOpenSource = onOpenSource,
                    onDelete = { entry ->
                        notice = null
                        if (entry.id in staleGoalIds) goalsToDelete = listOf(entry) else deleting = entry
                    },
                    onArchiveStaleGoal = { entry -> goalsToDelete = listOf(entry) },
                    onKeepStaleGoal = { entry ->
                        execute {
                            val kept = store.keepStaleGoal(entry)
                            notice = if (kept) staleKeptText else changedGoalText
                            noticePositive = kept
                        }
                    },
                    onArchiveToWarehouse = if (warehouseStore != null) { entry ->
                        execute(reindex = true) {
                            val moved = store.demoteToWarehouse(entry.id)
                            if (moved) {
                                notice = movedToWarehouseText
                                noticePositive = true
                            }
                        }
                    } else null,
                    activeInnerListState = activeInnerListState,
                    undoHistoryCount = undoHistory.size,
                    onOpenUndoHistory = {
                        notice = null
                        undoHistoryOpen = true
                    },
                )
            }
            if (capacityMessage != null) {
                val full = hardFull || warehouseStore == null
                item(key = if (full) "memory_full" else "memory_capacity_hint", contentType = "footnote") {
                    SettingsFootnote(capacityMessage, color = if (full) colors.warningText else colors.processText)
                }
            }
            if (showWarehouseSection) {
                warehouseListItems(
                    totalWarehouseCount = warehouseTotalCount,
                    textLength = warehouseTextLength,
                    pending = pending,
                    reviewedAt = reviewedAt,
                    entries = filteredWarehouseEntries,
                    clusters = filteredWarehouseClusters,
                    hasWarehouseItems = hasWarehouseItems,
                    showSubFilters = showWarehouseSubFilters,
                    subFilter = warehouseSubFilter,
                    onSelectSubFilter = { warehouseSubFilter = it },
                    highlightedMemoryId = highlightedMemoryId,
                    readError = warehouseReadError,
                    onRetryRead = {
                        warehouseReady = false
                        warehouseReadError = false
                        warehouseReadAttempt++
                    },
                    enabled = writable,
                    warehouseWritable = warehouseWritable,
                    showCompressAction = showCompressWarehouse,
                    canCompress = canCompressWarehouse,
                    compressing = compressingWarehouse,
                    onCompress = { confirmWarehouseCompression = true },
                    onPromote = this@MemoryLibraryContent::promoteFromWarehouse,
                    onEditEntry = { item ->
                        notice = null
                        editingWarehouseEntry = item
                    },
                    onDeleteEntry = { item ->
                        notice = null
                        deletingWarehouseEntry = item
                    },
                    onOpenSource = onOpenSource,
                    onEditCluster = { cluster ->
                        notice = null
                        editingCluster = cluster
                    },
                    onDeleteCluster = { cluster ->
                        notice = null
                        deletingCluster = cluster
                    },
                )
            }
        }
    }
}
