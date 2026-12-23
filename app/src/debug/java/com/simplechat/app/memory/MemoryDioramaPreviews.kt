package com.simplechat.app.memory

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode

private fun sampleEntries(): List<MemoryEntry> {
    var seq = 0
    fun make(category: String, count: Int, pinned: Boolean = false): List<MemoryEntry> =
        List(count) {
            seq++
            MemoryEntry(
                id = "m-$seq",
                topic = "记忆 $seq",
                category = category,
                pinned = pinned,
                content = "示例记忆条目 $seq",
            )
        }
    return buildList {
        addAll(make("goal", 5))
        addAll(make("profile", 6))
        addAll(make("", 4))
        addAll(make("agreement", 3))
        addAll(make("preference", 8))
        addAll(make("preference", 2, pinned = true))
    }
}

private fun sampleWarehouse(): MemoryWarehouseState = MemoryWarehouseState(
    entries = List(12) { idx ->
        WarehouseEntry(
            entry = MemoryEntry(
                id = "w-$idx",
                topic = "归档 $idx",
                category = "daily",
                content = "已归档记忆 $idx",
            ),
            archivedAt = 1_735_000_000_000L - idx * 86_400_000L,
        )
    },
)

private fun sampleHistory(entries: List<MemoryEntry>): List<MemoryUndoSnapshot> = listOf(
    MemoryUndoSnapshot(
        id = "u-1",
        kind = MemoryUndoSnapshot.KIND_DELETE,
        summary = "删除一条过时提醒",
        entriesBefore = entries,
        activeCountAfter = entries.size - 1,
    ),
    MemoryUndoSnapshot(
        id = "u-2",
        kind = MemoryUndoSnapshot.KIND_ARCHIVE,
        summary = "归档 2 条旧记忆",
        entriesBefore = entries,
        activeCountAfter = entries.size - 2,
    ),
    MemoryUndoSnapshot(
        id = "u-3",
        kind = MemoryUndoSnapshot.KIND_CONSOLIDATION,
        summary = "整理合并重复项",
        entriesBefore = entries,
        activeCountAfter = entries.size - 3,
    ),
)

@Composable
private fun MemoryDioramaPreviewShell(
    entries: List<MemoryEntry>,
    warehouseState: MemoryWarehouseState,
    history: List<MemoryUndoSnapshot>,
    searchOpen: Boolean = false,
    searchQuery: String = "",
    zineCount: Int = 6,
    foldHeightOverride: Dp? = null,
) {
    SimpleChatTheme(themeMode = ThemeMode.SYSTEM) {
        val scrollState = rememberScrollState()
        val totalCount = entries.size + warehouseState.totalEntryCount
        MemoryJournalFrame(
            modifier = Modifier,
            segment = MemorySegment.LIBRARY,
            onSegmentChange = {},
            memoryCount = totalCount,
            canManage = entries.isNotEmpty(),
            zineCount = zineCount,
            canAdd = true,
            onAdd = {},
            canClear = entries.isNotEmpty(),
            onManage = {},
            onClear = {},
            onOpenZineSettings = {},
            listViewMode = false,
            onOpenPreference = {},
            onToggleView = {},
            onReplayTour = {},
            zineContent = {},
            libraryContent = { artwork ->
                Column(modifier = Modifier.fillMaxSize()) {
                    if (searchOpen) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                        ) {
                            MemorySearchBar(
                                query = searchQuery,
                                onQueryChange = {},
                                onClose = {},
                                leafPainter = artwork[R.drawable.memory_tidy_leaf_btn],
                                autoFocus = false,
                                animateEnter = false,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        MemoryBrainMap(
                            entries = entries,
                            warehouseState = warehouseState,
                            selectedZone = null,
                            sheetExpanded = false,
                            staleGoalCount = 0,
                            compressingWarehouse = false,
                            capacityMessage = null,
                            history = history,
                            canUndo = true,
                            onUndo = {},
                            canConsolidate = entries.size >= 2,
                            consolidating = false,
                            onConsolidate = {},
                            scrollState = scrollState,
                            onSelectZone = {},
                            onClearSelection = {},
                            artwork = artwork,
                            showSearchLeaf = entries.isNotEmpty() || warehouseState.totalEntryCount > 0,
                            searchOpen = searchOpen,
                            onOpenSearch = {},
                            foldHeightOverride = foldHeightOverride,
                            modifier = Modifier
                                .clipToBounds()
                                .graphicsLayer { alpha = if (searchOpen) 0.45f else 1f },
                        )
                    }
                }
            },
        )
    }
}

@Preview(name = "Memory diorama · day", locale = "zh", widthDp = 384, heightDp = 760)
@Preview(name = "Memory diorama · night", locale = "zh", widthDp = 384, heightDp = 760, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun MemoryDioramaDefaultPreview() {
    val entries = remember { sampleEntries() }
    val warehouse = remember { sampleWarehouse() }
    val history = remember { sampleHistory(entries) }
    MemoryDioramaPreviewShell(
        entries = entries,
        warehouseState = warehouse,
        history = history,
    )
}

@Preview(name = "Memory diorama empty history · day", locale = "zh", widthDp = 384, heightDp = 760)
@Composable
internal fun MemoryDioramaEmptyHistoryPreview() {
    val entries = remember { sampleEntries() }
    val warehouse = remember { sampleWarehouse() }
    MemoryDioramaPreviewShell(
        entries = entries,
        warehouseState = warehouse,
        history = emptyList(),
    )
}

@Preview(name = "Memory diorama small screen · day", locale = "zh", widthDp = 360, heightDp = 620)
@Composable
internal fun MemoryDioramaSmallScreenPreview() {
    val entries = remember { sampleEntries() }
    val warehouse = remember { sampleWarehouse() }
    val history = remember { sampleHistory(entries) }
    MemoryDioramaPreviewShell(
        entries = entries,
        warehouseState = warehouse,
        history = history,
    )
}

@Preview(name = "Memory diorama searching · day", locale = "zh", widthDp = 384, heightDp = 760)
@Preview(name = "Memory diorama searching · night", locale = "zh", widthDp = 384, heightDp = 760, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun MemoryDioramaSearchingPreview() {
    val entries = remember { sampleEntries() }
    val warehouse = remember { sampleWarehouse() }
    val history = remember { sampleHistory(entries) }
    MemoryDioramaPreviewShell(
        entries = entries,
        warehouseState = warehouse,
        history = history,
        searchOpen = true,
        searchQuery = "",
    )
}

@Preview(name = "Memory diorama single entry EN · day", locale = "en", fontScale = 1.35f, widthDp = 360, heightDp = 680)
@Composable
internal fun MemoryDioramaSingleEntryEnPreview() {
    val entries = remember {
        listOf(
            MemoryEntry(
                id = "m-single",
                topic = "Walk habit",
                category = "preference",
                content = "Evening walk along the river listening to instrumental music.",
            ),
        )
    }
    MemoryDioramaPreviewShell(
        entries = entries,
        warehouseState = MemoryWarehouseState(),
        history = emptyList(),
        zineCount = 2,
    )
}

@Preview(name = "Memory diorama full tree · day", locale = "zh", widthDp = 384, heightDp = 1160)
@Preview(name = "Memory diorama full tree · night", locale = "zh", widthDp = 384, heightDp = 1160, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun MemoryDioramaFullTreePreview() {
    val entries = remember { sampleEntries() }
    val warehouse = remember { sampleWarehouse() }
    val history = remember { sampleHistory(entries) }
    MemoryDioramaPreviewShell(
        entries = entries,
        warehouseState = warehouse,
        history = history,
        foldHeightOverride = 650.dp,
    )
}
