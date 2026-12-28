package com.simplechat.app.memory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

internal class MemoryLibraryRows(
    val entries: List<MemoryEntry>,
    val staleGoals: List<MemoryEntry>,
    val filteredEntries: List<MemoryEntry>,
    val visibleStaleGoals: List<MemoryEntry>,
    val warehouseEntries: List<WarehouseEntry>,
    val filteredWarehouseEntries: List<WarehouseEntry>,
    val warehouseClusters: List<CompressedCluster>,
    val filteredWarehouseClusters: List<CompressedCluster>,
    val warehouseTotalCount: Int,
    val warehouseTextLength: Int,
    val adventureCount: Int,
    val ordinaryCount: Int,
    val staleDaysById: Map<String, Int>,
    val staleGoalIds: Set<String>,
    val hasWarehouseItems: Boolean,
    val showWarehouseSubFilters: Boolean,
    val hasPinned: Boolean,
    val atCapacity: Boolean,
    val hardFull: Boolean,
    val writable: Boolean,
    val warehouseWritable: Boolean,
)

@Composable
internal fun MemoryScreenActions.libraryRows(): MemoryLibraryRows = with(ui) {
    val context = LocalContext.current
    val entries = remember(state.entries) {
        state.entries.sortedWith(compareByDescending<MemoryEntry> { it.pinned }.thenByDescending { it.updatedAt })
    }
    val warehouseEntries = remember(warehouseState.entries) {
        warehouseState.entries.sortedWith(
            compareByDescending<WarehouseEntry> { it.archivedAt }.thenByDescending { it.entry.updatedAt },
        )
    }
    val warehouseClusters = remember(warehouseState.clusters) {
        warehouseState.clusters.sortedWith(
            compareByDescending<CompressedCluster> { it.compressedAt }.thenBy { it.id },
        )
    }
    val warehouseTotalCount = warehouseState.totalEntryCount
    val warehouseTextLength = remember(warehouseState) { warehouseState.textLength }
    val hasWarehouseItems = warehouseEntries.isNotEmpty() || warehouseClusters.isNotEmpty()

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(entries, warehouseEntries, warehouseState.pending, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                canNotify = MemoryReminderScheduler.canNotify(context)
                canExact = com.simplechat.app.medication.MedicationReminder.canScheduleExact(context)
                reviewedAt = System.currentTimeMillis()
                val nextExpiry = (warehouseEntries.asSequence() + warehouseState.pending.asSequence())
                    .filter { it.canRestoreAt(reviewedAt) }
                    .minOfOrNull { it.restoreUntilMs }
                val staleDelay = MemoryStaleness.nextRefreshDelay(entries, reviewedAt)
                delay(if (nextExpiry == null) staleDelay else minOf(staleDelay, nextExpiry - reviewedAt))
            }
        }
    }
    val staleGoals = remember(entries, reviewedAt) { MemoryStaleness.staleGoals(entries, reviewedAt) }
    val staleGoalIds = remember(staleGoals) { staleGoals.mapTo(hashSetOf()) { it.id } }
    LaunchedEffect(entries, staleGoalIds) {
        if (filterKey == "pinned" && entries.none { it.pinned }) {
            filterKey = "all"
        } else if (filterKey == "stale" && staleGoalIds.isEmpty()) {
            filterKey = "all"
        }
    }
    fun lexicalCluster(cluster: CompressedCluster, q: String) =
        cluster.topic.contains(q, ignoreCase = true) ||
            cluster.summary.contains(q, ignoreCase = true) ||
            cluster.keywords.any { it.contains(q, ignoreCase = true) }
    fun matchesTopFilter(
        entry: MemoryEntry,
        filter: String,
        staleIds: Set<String>,
        warehouseReason: String? = null,
    ): Boolean = when (filter) {
        "all" -> true
        "pinned" -> entry.pinned
        "stale" -> if (warehouseReason != null) warehouseReason == WarehouseReason.STALE_GOAL_ARCHIVED else entry.id in staleIds
        "pending" -> MemoryReminderTime.isPendingReminder(entry)
        "voice" -> entry.origin == MemoryOrigin.VOICE
        "manual" -> entry.origin == MemoryOrigin.MANUAL || (entry.origin.isBlank() && entry.sourceConversationId.isBlank())
        "chat" -> entry.origin in setOf(MemoryOrigin.MODEL_CHAT, MemoryOrigin.MODEL_SUGGEST) ||
            (entry.origin.isBlank() && entry.sourceConversationId.isNotBlank())
        else -> entry.category == filter
    }

    val filteredEntries = remember(entries, searchQuery, filterKey, staleGoalIds, semanticScores) {
        val q = searchQuery.trim()
        entries.filter { entry ->
            val matchFilter = matchesTopFilter(entry, filterKey, staleGoalIds)
            val matchQuery = q.isEmpty() || matchesMemoryText(entry, q) || entry.id in semanticScores
            matchFilter && matchQuery
        }.sortedByDescending { if (matchesMemoryText(it, q)) Float.MAX_VALUE else semanticScores[it.id] ?: 0f }
    }
    val baseFilteredWarehouseEntries = remember(warehouseEntries, searchQuery, filterKey) {
        val q = searchQuery.trim()
        warehouseEntries.filter { item ->
            val matchFilter = matchesTopFilter(item.entry, filterKey, emptySet(), item.reason)
            val matchQuery = q.isEmpty() || matchesMemoryText(item.entry, q) || item.keywords.any { it.contains(q, ignoreCase = true) }
            matchFilter && matchQuery
        }
    }
    val baseFilteredWarehouseClusters = remember(warehouseClusters, searchQuery, filterKey) {
        val q = searchQuery.trim()
        warehouseClusters.filter { cluster ->
            val matchFilter = filterKey == "all" || cluster.category == filterKey
            val matchQuery = q.isEmpty() || lexicalCluster(cluster, q)
            matchFilter && matchQuery
        }
    }
    val showWarehouseSubFilters = baseFilteredWarehouseEntries.isNotEmpty() && baseFilteredWarehouseClusters.isNotEmpty()
    LaunchedEffect(showWarehouseSubFilters) {
        if (!showWarehouseSubFilters && warehouseSubFilter != "all") {
            warehouseSubFilter = "all"
        }
    }
    val filteredWarehouseEntries = remember(baseFilteredWarehouseEntries, showWarehouseSubFilters, warehouseSubFilter) {
        if (showWarehouseSubFilters && warehouseSubFilter == "clusters") emptyList() else baseFilteredWarehouseEntries
    }
    val filteredWarehouseClusters = remember(baseFilteredWarehouseClusters, showWarehouseSubFilters, warehouseSubFilter) {
        if (showWarehouseSubFilters && warehouseSubFilter == "uncompressed") emptyList() else baseFilteredWarehouseClusters
    }
    val visibleStaleGoals = remember(filteredEntries, staleGoalIds) { filteredEntries.filter { it.id in staleGoalIds } }
    val staleDaysById = remember(staleGoals, reviewedAt) {
        staleGoals.associate { it.id to MemoryStaleness.staleDays(it, reviewedAt) }
    }
    val hasPinned = remember(entries) { entries.any { it.pinned } }
    val adventureCount = remember(entries) { entries.count { it.isAdventureMemory } }
    val ordinaryCount = entries.size - adventureCount
    val atCapacity = remember(entries) { MemoryRules.atCapacity(entries, adventure = false) }
    val hardFull = remember(state.entries, state.globalTurnCounter) {
        atCapacity && MemoryTiering.selectEvictionVictim(state.entries, state.globalTurnCounter, adventure = false) == null
    }
    val writable = ready && !readError && !busy && !consolidating && !compressingWarehouse
    val warehouseWritable = writable && warehouseStore != null && warehouseReady && !warehouseReadError

    MemoryLibraryRows(
        entries = entries,
        staleGoals = staleGoals,
        filteredEntries = filteredEntries,
        visibleStaleGoals = visibleStaleGoals,
        warehouseEntries = warehouseEntries,
        filteredWarehouseEntries = filteredWarehouseEntries,
        warehouseClusters = warehouseClusters,
        filteredWarehouseClusters = filteredWarehouseClusters,
        warehouseTotalCount = warehouseTotalCount,
        warehouseTextLength = warehouseTextLength,
        adventureCount = adventureCount,
        ordinaryCount = ordinaryCount,
        staleDaysById = staleDaysById,
        staleGoalIds = staleGoalIds,
        hasWarehouseItems = hasWarehouseItems,
        showWarehouseSubFilters = showWarehouseSubFilters,
        hasPinned = hasPinned,
        atCapacity = atCapacity,
        hardFull = hardFull,
        writable = writable,
        warehouseWritable = warehouseWritable,
    )
}

internal fun matchesMemoryText(entry: MemoryEntry, q: String) = entry.matchesRecallQuery(q) || entry.evidence.contains(q, ignoreCase = true)
