package com.simplechat.app.memory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

internal class MemoryScreenState(
    context: android.content.Context,
    warehouseReadyState: MutableState<Boolean>,
    segmentState: MutableState<MemorySegment>,
    preferenceOpenState: MutableState<Boolean>,
    listViewModeState: MutableState<Boolean>,
    selectedZoneState: MutableState<MemoryZone?>,
    sheetExpandedState: MutableState<Boolean>,
) {
    var warehouseReady by warehouseReadyState
    var segment by segmentState
    var preferenceOpen by preferenceOpenState
    var listViewMode by listViewModeState
    var selectedZone by selectedZoneState
    var sheetExpanded by sheetExpandedState
    var readError by mutableStateOf(false)
    var ready by mutableStateOf(false)
    var readAttempt by mutableIntStateOf(0)
    var warehouseReadError by mutableStateOf(false)
    var warehouseReadAttempt by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
    var consolidating by mutableStateOf(false)
    var compressingWarehouse by mutableStateOf(false)
    var notice by mutableStateOf<String?>(null)
    var noticePositive by mutableStateOf(false)
    var editing by mutableStateOf(false)
    var original by mutableStateOf<MemoryEntry?>(null)
    var deleting by mutableStateOf<MemoryEntry?>(null)
    var confirmClear by mutableStateOf(false)
    var managing by mutableStateOf(false)
    var batchStartId by mutableStateOf<String?>(null)
    var goalsToDelete by mutableStateOf<List<MemoryEntry>>(emptyList())
    var consolidationPlan by mutableStateOf<MemoryConsolidation.Plan?>(null)

    var editingWarehouseEntry by mutableStateOf<WarehouseEntry?>(null)
    var deletingWarehouseEntry by mutableStateOf<WarehouseEntry?>(null)
    var editingCluster by mutableStateOf<CompressedCluster?>(null)
    var deletingCluster by mutableStateOf<CompressedCluster?>(null)
    var confirmWarehouseCompression by mutableStateOf(false)
    var undoHistoryOpen by mutableStateOf(false)

    var searchQuery by mutableStateOf("")
    var searchOpen by mutableStateOf(false)
    var filterKey by mutableStateOf("all")
    var warehouseSubFilter by mutableStateOf("all")
    var sheetScrollTargetId by mutableStateOf<String?>(null)
    var sheetScrollToken by mutableIntStateOf(0)
    var semanticScores by mutableStateOf(emptyMap<String, Float>())
    var highlightedMemoryId by mutableStateOf<String?>(null)
    var reviewedAt by mutableLongStateOf(System.currentTimeMillis())
    var canNotify by mutableStateOf(MemoryReminderScheduler.canNotify(context))
    var canExact by mutableStateOf(com.simplechat.app.medication.MedicationReminder.canScheduleExact(context))
    var draft by mutableStateOf("")
    var draftCategory by mutableStateOf("")

    fun edit(entry: MemoryEntry?, initialCategory: String = "") {
        draft = ""
        draftCategory = initialCategory
        original = entry
        notice = null
        noticePositive = false
        editing = true
    }
}

@Composable
internal fun rememberMemoryScreenState(warehouseStore: MemoryWarehouseStore?): MemoryScreenState {
    val context = LocalContext.current
    val warehouseReady = remember(warehouseStore) { mutableStateOf(warehouseStore == null) }
    val segment = rememberSaveable { mutableStateOf<MemorySegment>(MemorySegment.LIBRARY) }
    val preferenceOpen = rememberSaveable { mutableStateOf<Boolean>(false) }
    val listViewMode = rememberSaveable { mutableStateOf<Boolean>(false) }
    val selectedZone = rememberSaveable { mutableStateOf<MemoryZone?>(null) }
    val sheetExpanded = rememberSaveable { mutableStateOf<Boolean>(false) }
    return remember(warehouseReady) {
        MemoryScreenState(context, warehouseReady, segment, preferenceOpen, listViewMode, selectedZone, sheetExpanded)
    }
}
