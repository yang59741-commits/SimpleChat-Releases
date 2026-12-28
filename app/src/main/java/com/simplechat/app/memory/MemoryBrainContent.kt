package com.simplechat.app.memory

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.rememberKeyboardVisible
import com.simplechat.app.ui.settings.SettingsFootnote
import com.simplechat.app.ui.theme.LocalChatColors

@Composable
internal fun MemoryScreenActions.MemoryBrainContent(
    rows: MemoryLibraryRows,
    sections: MemoryBrainSections,
    artwork: MemoryArtwork,
    brainScrollState: ScrollState,
    archiveToWarehouseAction: ((MemoryEntry) -> Unit)?,
    onOpenSource: (conversationId: String, messageId: String?) -> Unit = { _, _ -> },
): Unit = with(ui) {
    val colors = LocalChatColors.current
    val context = LocalContext.current
    with(rows) {
        with(sections) {
            val motion = rememberMotionEnabled()
            val waitingForSearchInput = searchVisible && searchQuery.isBlank()
            val keyboardVisible = rememberKeyboardVisible()
            val freezeBrainHeight = searchVisible || keyboardVisible
            val restingBrainSize = remember {
                object {
                    var widthPx = 0
                    var heightPx = 0
                }
            }
            Column(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                ) {
                    if (searchVisible) {
                        MemorySearchBar(
                            query = searchQuery,
                            onQueryChange = { next ->
                                searchOpen = true
                                searchQuery = next
                                if (next.isNotBlank()) {
                                    filterKey = "all"
                                    showZone(null)
                                }
                            },
                            onClose = this@MemoryBrainContent::closeSearch,
                            leafPainter = artwork[R.drawable.memory_tidy_leaf_btn],
                            autoFocus = searchOpen,
                            animateEnter = searchOpen,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    if (showNotificationWarning) {
                        Text(
                            text = stringResource(R.string.memory_reminder_access),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.warningText,
                            modifier = Modifier
                                .clickable {
                                    val action = android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                                    context.startActivity(action)
                                }
                                .padding(vertical = 3.dp),
                        )
                    }
                    if (showAlarmWarning) {
                        Text(
                            text = stringResource(R.string.memory_exact_access),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.warningText,
                            modifier = Modifier
                                .clickable {
                                    val action = android.content.Intent(
                                        android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                        android.net.Uri.parse("package:${context.packageName}"),
                                    )
                                    if (action.resolveActivity(context.packageManager) != null) context.startActivity(action)
                                }
                                .padding(vertical = 3.dp),
                        )
                    }
                    if (readError) {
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
                    if (consolidating) {
                        SettingsFootnote(
                            stringResource(R.string.memory_consolidate_running),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (showLastError) {
                        MemoryErrorCard(
                            message = stringResource(MemoryErrors.resource(state.lastError)),
                            action = stringResource(R.string.memory_clear_error),
                            enabled = writable,
                            onAction = { execute { store.recordError("") } },
                        )
                    }
                }

                if (searchQuery.isNotBlank()) {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(start = 19.dp, end = 19.dp, top = 4.dp, bottom = 24.dp),
                    ) {
                        if (showActiveSection) {
                            memoryListItems(
                                ordinaryCount = ordinaryCount,
                                adventureCount = adventureCount,
                                entries = filteredEntries,
                                highlightedMemoryId = highlightedMemoryId,
                                staleDays = staleDaysById,
                                filtering = true,
                                showHeaderActions = false,
                                enabled = writable,
                                onLongPress = { batchStartId = it.id; managing = true },
                                semanticIds = filteredEntries.filterNot { matchesMemoryText(it, searchQuery.trim()) }.mapTo(mutableSetOf()) { it.id },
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
                                onArchiveToWarehouse = archiveToWarehouseAction,
                            )
                        }
                        if (showWarehouseSection) {
                            warehouseListItems(
                                totalWarehouseCount = warehouseTotalCount,
                                textLength = warehouseTextLength,
                                pending = emptyList(),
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
                                onPromote = this@MemoryBrainContent::promoteFromWarehouse,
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
                } else {
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        val mapAlpha = animateFloatAsState(
                            targetValue = if (waitingForSearchInput) 0.45f else 1f,
                            animationSpec = if (motion) tween(200) else snap(),
                            label = "brainMapSearchDim",
                        )
                        MemoryBrainMap(
                            artwork = artwork,
                            scrollState = brainScrollState,
                            capacityMessage = capacityMessage,
                            entries = entries,
                            warehouseState = warehouseState,
                            selectedZone = selectedZone,
                            sheetExpanded = sheetExpanded,
                            staleGoalCount = staleGoals.size,
                            compressingWarehouse = compressingWarehouse,
                            history = undoHistory,
                            canUndo = writable,
                            onUndo = this@MemoryBrainContent::undoThrough,
                            canConsolidate = canConsolidate,
                            consolidating = consolidating,
                            onConsolidate = { runConsolidation() },
                            showSearchLeaf = entries.isNotEmpty() || hasWarehouseItems,
                            searchOpen = searchVisible,
                            onOpenSearch = this@MemoryBrainContent::openSearch,
                            onSelectZone = { zone -> showZone(zone.takeUnless { it == selectedZone }) },
                            onClearSelection = { showZone(null) },
                            modifier = Modifier
                                .then(
                                    if (waitingForSearchInput) {
                                        Modifier.clearAndSetSemantics {}.focusProperties { canFocus = false }
                                    } else Modifier,
                                )
                                .clipToBounds()
                                .graphicsLayer { alpha = mapAlpha.value }
                                .layout { measurable, constraints ->
                                    val maxW = constraints.maxWidth
                                    val maxH = constraints.maxHeight
                                    if (constraints.hasBoundedHeight) {
                                        if (!freezeBrainHeight || restingBrainSize.widthPx != maxW || restingBrainSize.heightPx <= 0) {
                                            restingBrainSize.widthPx = maxW
                                            restingBrainSize.heightPx = maxH
                                        }
                                        val targetH = if (freezeBrainHeight) restingBrainSize.heightPx else maxH
                                        val placeable = measurable.measure(
                                            constraints.copy(minHeight = targetH, maxHeight = targetH),
                                        )
                                        layout(maxW, maxH) {
                                            placeable.placeRelative(0, 0)
                                        }
                                    } else {
                                        val placeable = measurable.measure(constraints)
                                        layout(placeable.width, placeable.height) {
                                            placeable.placeRelative(0, 0)
                                        }
                                    }
                                },
                        )
                        if (waitingForSearchInput) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClickLabel = stringResource(R.string.memory_search_close),
                                        onClick = this@MemoryBrainContent::closeSearch,
                                    ),
                            )
                        }
                        MemoryZoneSheet(
                            containerHeight = maxHeight,
                            selectedZone = selectedZone,
                            expanded = sheetExpanded,
                            entries = entries,
                            warehouseState = warehouseState,
                            warehouseEntries = warehouseEntries,
                            warehouseClusters = warehouseClusters,
                            warehouseSubFilter = warehouseSubFilter,
                            warehouseReadError = warehouseReadError,
                            reviewedAt = reviewedAt,
                            staleGoals = staleGoals,
                            staleDaysById = staleDaysById,
                            highlightedMemoryId = highlightedMemoryId,
                            scrollTargetId = sheetScrollTargetId,
                            scrollToken = sheetScrollToken,
                            enabled = writable,
                            canAdd = writable && !hardFull,
                            warehouseWritable = warehouseWritable,
                            showCompressAction = showCompressWarehouse,
                            canCompress = canCompressWarehouse,
                            compressingWarehouse = compressingWarehouse,
                            actions = MemoryZoneSheetActions(
                                onExpandedChange = { sheetExpanded = it },
                                onClose = { showZone(null) },
                                onSelectWarehouseSubFilter = { warehouseSubFilter = it },
                                onRetryWarehouseRead = { warehouseReady = false; warehouseReadError = false; warehouseReadAttempt++ },
                                onScrollTargetConsumed = { sheetScrollTargetId = null },
                                onAddInZone = { zone -> edit(null, zone.newEntryCategory) },
                                onArchiveAllStaleGoals = { stale -> notice = null; goalsToDelete = stale },
                                onEdit = ui::edit,
                                onTogglePin = { entry -> execute { store.setPinned(entry.id, !entry.pinned) } },
                                onDelete = { entry -> notice = null; if (entry.id in staleGoalIds) goalsToDelete = listOf(entry) else deleting = entry },
                                onArchiveStaleGoal = { entry -> goalsToDelete = listOf(entry) },
                                onKeepStaleGoal = { entry ->
                                    execute {
                                        val kept = store.keepStaleGoal(entry)
                                        notice = if (kept) staleKeptText else changedGoalText
                                        noticePositive = kept
                                    }
                                },
                                onArchiveToWarehouse = archiveToWarehouseAction,
                                onLongPress = { batchStartId = it.id; managing = true },
                                onOpenSource = onOpenSource,
                                onCompressWarehouse = { confirmWarehouseCompression = true },
                                onPromoteWarehouse = this@MemoryBrainContent::promoteFromWarehouse,
                                onEditWarehouseEntry = { item -> notice = null; editingWarehouseEntry = item },
                                onDeleteWarehouseEntry = { item -> notice = null; deletingWarehouseEntry = item },
                                onEditCluster = { cluster -> notice = null; editingCluster = cluster },
                                onDeleteCluster = { cluster -> notice = null; deletingCluster = cluster },
                            ),
                        )
                    }
                }
            }
        }
    }
}
