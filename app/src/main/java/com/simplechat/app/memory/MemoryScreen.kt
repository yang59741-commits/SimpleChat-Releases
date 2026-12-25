package com.simplechat.app.memory


import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.db.ZineMessageRow
import com.simplechat.app.media.DoubaoRealtimeProtocol
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.zine.ZineCompiler
import com.simplechat.app.zine.ZineDraftSnapshot
import com.simplechat.app.zine.ZineShelfContent
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.LocalTabActive
import com.simplechat.app.ui.rememberKeyboardVisible
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.LocalTabTourRequested
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.TourLink
import com.simplechat.app.ui.guide.TourReplayButton
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.AppTextIOException
import com.simplechat.app.data.userMessage
import com.simplechat.app.data.auxiliaryConnection
import com.simplechat.app.data.auxiliaryModel
import com.simplechat.app.net.requestPlainText
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuDivider
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.CrayonSheet
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.settings.SettingsFootnote
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.settings.SettingsTopBar
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.SimpleChatTheme
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class MemorySegment { LIBRARY, ZINE }

@Composable
fun MemoryScreen(
    modifier: Modifier = Modifier,
    onOpenSource: (conversationId: String, messageId: String?) -> Unit = { _, _ -> },
    onOpenZineIssue: (issueId: String) -> Unit = {},
    onOpenZineGenerate: () -> Unit = {},
    onOpenZineSettings: () -> Unit = {},
    focusMemoryId: String? = null,
    focusMemoryToken: Int = 0,
    scrollToTopRequested: Boolean = false,
    onScrolledToTop: () -> Unit = {},
    onFocusMemoryConsumed: () -> Unit = {},
    draftText: String? = null,
    onDraftConsumed: () -> Unit = {},
    openShelf: Boolean = false,
    onShelfShown: () -> Unit = {},
    onOpenSample: () -> Unit = {},
    onPreviewDraft: () -> Unit = {},
    onOpenIssueAt: ((String, Rect) -> Unit)? = null,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val colors = LocalChatColors.current
    val container = remember { (context.applicationContext as App).container }
    val store = container.memoryStore
    val engine = container.memoryEngine
    val warehouseStore: MemoryWarehouseStore? = container.memoryWarehouseStore
    val zineStore = container.zineStore
    val scope = rememberCoroutineScope()

    var segment by rememberSaveable { mutableStateOf(MemorySegment.LIBRARY) }
    LaunchedEffect(scrollToTopRequested) {
        if (scrollToTopRequested) segment = MemorySegment.LIBRARY
    }
    val zineState by zineStore.flow.collectAsStateWithLifecycle()

    var readError by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var readAttempt by remember { mutableIntStateOf(0) }
    val flow = remember(store, readAttempt) {
        store.flow.onEach { ready = true }.catch { readError = true }
    }
    val cachedMemoryState = remember(store) { store.cachedStateOrNull() }
    val state by flow.collectAsState(initial = cachedMemoryState ?: MemoryState())

    var warehouseReadError by remember { mutableStateOf(false) }
    var warehouseReady by remember(warehouseStore) { mutableStateOf(warehouseStore == null) }
    var warehouseReadAttempt by remember { mutableIntStateOf(0) }
    val warehouseFlow = remember(warehouseStore, warehouseReadAttempt) {
        warehouseStore?.flow
            ?.onEach { warehouseReady = true }
            ?.catch { warehouseReadError = true }
            ?: flowOf(MemoryWarehouseState())
    }
    val cachedWarehouseState = remember(warehouseStore) { warehouseStore?.cachedStateOrNull() }
    val rawWarehouseState by warehouseFlow.collectAsState(initial = cachedWarehouseState ?: MemoryWarehouseState())
    val warehouseState = remember(rawWarehouseState, state.entries) {
        val activeIds = state.entries.mapTo(HashSet(state.entries.size)) { it.id }
        MemoryWarehouseStore.deduplicateAgainstActive(rawWarehouseState, activeIds)
    }
    val hasCompressionBatch = warehouseState.entries.size + warehouseState.clusters.size >= MemoryTiering.MIN_CLUSTER_SIZE

    var busy by remember { mutableStateOf(false) }
    var consolidating by remember { mutableStateOf(false) }
    var compressingWarehouse by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticePositive by remember { mutableStateOf(false) }
    val requestNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (!MemoryReminderScheduler.canNotify(context)) {
            notice = resources.getString(R.string.memory_reminder_notifications_blocked)
        }
        MemoryReminderScheduler.syncAsync(context)
    }
    var editing by remember { mutableStateOf(false) }
    var original by remember { mutableStateOf<MemoryEntry?>(null) }
    var deleting by remember { mutableStateOf<MemoryEntry?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var managing by remember { mutableStateOf(false) }
    var batchStartId by remember { mutableStateOf<String?>(null) }
    var goalsToDelete by remember { mutableStateOf<List<MemoryEntry>>(emptyList()) }
    var consolidationPlan by remember { mutableStateOf<MemoryConsolidation.Plan?>(null) }

    var editingWarehouseEntry by remember { mutableStateOf<WarehouseEntry?>(null) }
    var deletingWarehouseEntry by remember { mutableStateOf<WarehouseEntry?>(null) }
    var editingCluster by remember { mutableStateOf<CompressedCluster?>(null) }
    var deletingCluster by remember { mutableStateOf<CompressedCluster?>(null) }
    var confirmWarehouseCompression by remember { mutableStateOf(false) }
    var undoHistoryOpen by remember { mutableStateOf(false) }

    var searchQuery by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var filterKey by remember { mutableStateOf("all") }
    var warehouseSubFilter by remember { mutableStateOf("all") }
    var preferenceOpen by rememberSaveable { mutableStateOf(false) }
    var listViewMode by rememberSaveable { mutableStateOf(false) }
    var selectedZone by rememberSaveable { mutableStateOf<MemoryZone?>(null) }
    var sheetExpanded by rememberSaveable { mutableStateOf(false) }
    var sheetScrollTargetId by remember { mutableStateOf<String?>(null) }
    var sheetScrollToken by remember { mutableIntStateOf(0) }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    fun showZone(zone: MemoryZone?, targetId: String? = null) {
        if (zone != null) focusManager.clearFocus()
        selectedZone = zone
        sheetExpanded = false
        sheetScrollTargetId = targetId
        if (targetId != null) sheetScrollToken++
    }
    fun dismissSearchInput() {
        searchOpen = false
        focusManager.clearFocus()
        keyboardController?.hide()
    }
    fun closeSearch() {
        dismissSearchInput()
        searchQuery = ""
    }
    fun openSearch() {
        showZone(null)
        filterKey = "all"
        searchOpen = true
    }
    fun selectSegment(next: MemorySegment) {
        if (segment == next) return
        if (next == MemorySegment.ZINE) dismissSearchInput()
        segment = next
    }
    val searchVisible = segment == MemorySegment.LIBRARY && !listViewMode &&
        (searchOpen || searchQuery.isNotBlank())
    BackHandler(enabled = searchVisible) {
        closeSearch()
    }

    var semanticScores by remember { mutableStateOf(emptyMap<String, Float>()) }
    LaunchedEffect(searchQuery, state.entries, state.enabled) {
        semanticScores = emptyMap()
        if (searchQuery.trim().length >= 2 && state.enabled && state.entries.isNotEmpty()) {
            delay(350)
            semanticScores = container.semanticIndexer.scoreMemoriesForOverflow(state.entries, searchQuery.trim(), useExistingIndexOnly = true)
        }
    }
    val inlineErrorDialogOpen = editing || managing || editingWarehouseEntry != null || editingCluster != null
    LaunchedEffect(notice, inlineErrorDialogOpen) {
        if (!inlineErrorDialogOpen && notice != null) {
            android.widget.Toast.makeText(context, notice, android.widget.Toast.LENGTH_LONG).show()
            notice = null
        }
    }
    var highlightedMemoryId by remember { mutableStateOf<String?>(null) }

    val memoryNotFoundText = stringResource(R.string.zine_memory_not_found)
    LaunchedEffect(focusMemoryId, focusMemoryToken) {
        if (focusMemoryId != null) {
            segment = MemorySegment.LIBRARY
            closeSearch()
            filterKey = "all"
            warehouseSubFilter = "all"
        }
    }
    LaunchedEffect(highlightedMemoryId, focusMemoryToken) {
        if (highlightedMemoryId != null) {
            delay(3500)
            highlightedMemoryId = null
        }
    }

    val failedText = stringResource(R.string.memory_op_failed)
    val needKeyText = stringResource(R.string.memory_consolidate_need_key)
    val consolidateFailedText = stringResource(R.string.memory_consolidate_failed)
    val consolidateEmptyText = stringResource(R.string.memory_consolidate_empty)
    val consolidateDoneText = stringResource(R.string.memory_consolidate_done)
    val consolidateConflictText = stringResource(R.string.memory_consolidate_conflict)
    val changedGoalText = stringResource(R.string.memory_stale_changed)
    val staleKeptText = stringResource(R.string.memory_stale_kept_notice)
    val movedToWarehouseText = stringResource(R.string.memory_moved_to_warehouse)

    fun execute(reindex: Boolean = true, action: suspend () -> Unit) {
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

    fun runConsolidation() {
        val currentEntries = state.entries
        if (busy || consolidating || compressingWarehouse || !state.enabled || currentEntries.size < 2) return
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

    fun runWarehouseCompression() {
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

    fun promoteFromWarehouse(entryId: String) {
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
                    notice = resources.getString(R.string.memory_warehouse_promote_full, MemoryRules.MAX_ENTRIES)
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

    var reviewedAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val undoHistory = remember(state, warehouseState, reviewedAt) {
        state.availableUndoHistory(warehouseState, reviewedAt)
    }
    fun undoThrough(snapshot: MemoryUndoSnapshot) {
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

    var canNotify by remember { mutableStateOf(MemoryReminderScheduler.canNotify(context)) }
    var canExact by remember { mutableStateOf(com.simplechat.app.medication.MedicationReminder.canScheduleExact(context)) }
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
    fun lexical(entry: MemoryEntry, q: String) = listOf(entry.topic, entry.content, entry.evidence).any { it.contains(q, ignoreCase = true) }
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
            val matchQuery = q.isEmpty() || lexical(entry, q) || entry.id in semanticScores
            matchFilter && matchQuery
        }.sortedByDescending { if (lexical(it, q)) Float.MAX_VALUE else semanticScores[it.id] ?: 0f }
    }
    val baseFilteredWarehouseEntries = remember(warehouseEntries, searchQuery, filterKey) {
        val q = searchQuery.trim()
        warehouseEntries.filter { item ->
            val matchFilter = matchesTopFilter(item.entry, filterKey, emptySet(), item.reason)
            val matchQuery = q.isEmpty() || lexical(item.entry, q) || item.keywords.any { it.contains(q, ignoreCase = true) }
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
    val atCapacity = state.entries.size >= MemoryRules.MAX_ENTRIES
    val hardFull = remember(state.entries, state.globalTurnCounter) {
        atCapacity && MemoryTiering.selectEvictionVictim(state.entries, state.globalTurnCounter) == null
    }
    val writable = ready && !readError && !busy && !consolidating && !compressingWarehouse
    val warehouseWritable = writable && warehouseStore != null && warehouseReady && !warehouseReadError

    var draft by remember { mutableStateOf("") }
    var draftCategory by remember { mutableStateOf("") }
    fun edit(entry: MemoryEntry?, initialCategory: String = "") {
        draft = ""
        draftCategory = initialCategory
        original = entry
        notice = null
        noticePositive = false
        editing = true
    }

    LaunchedEffect(openShelf) {
        if (openShelf) {
            selectSegment(MemorySegment.ZINE)
            onShelfShown()
        }
    }
    LaunchedEffect(draftText, writable, readError) {
        if (draftText == null) return@LaunchedEffect
        segment = MemorySegment.LIBRARY
        if (writable) {
            edit(null)
            draft = draftText
            onDraftConsumed()
        } else if (readError) onDraftConsumed()
    }

    var replayTour by rememberSaveable { mutableStateOf(false) }
    PageGuide(
        TourChapter.LIBRARY,
        ready = (LocalTabTourRequested.current || replayTour) && segment == MemorySegment.LIBRARY &&
            ready && !readError && !busy && !editing && !managing && !openShelf &&
            draftText == null && focusMemoryId == null && !scrollToTopRequested &&
            !preferenceOpen && !sheetExpanded && !searchVisible,
        replay = replayTour,
    ) { link ->
        replayTour = false
        if (link == TourLink.ZINE) {
            selectSegment(MemorySegment.ZINE)
            onOpenZineSettings()
        }
    }
    MemoryJournalFrame(
        modifier = modifier,
        onReplayTour = {
            if (searchVisible) closeSearch()
            replayTour = true
        },
        segment = segment,
        onSegmentChange = ::selectSegment,
        memoryCount = entries.size + warehouseTotalCount,
        canManage = writable && entries.isNotEmpty(),
        listViewMode = listViewMode,
        onOpenPreference = { preferenceOpen = true },
        onToggleView = {
            // 列表和脑图共用查询词，切换时只收起键盘。
            dismissSearchInput()
            showZone(null)
            filterKey = "all"
            listViewMode = !listViewMode
        },
        statusBanner = {
            MemoryStatusBanner(
                visible = LocalTabActive.current && ready && !readError && !openShelf &&
                    !editing && !managing && !preferenceOpen && draftText == null,
                text = stringResource(
                    if (!state.enabled) R.string.memory_injection_off
                    else if (MemorySelection.wouldOverflow(entries)) R.string.memory_injection_over
                    else R.string.memory_injection_all,
                ),
                onOpenSettings = { preferenceOpen = true },
            )
        },
        zineCount = zineState.issues.size,
        canAdd = writable && !hardFull,
        onAdd = { edit(null) },
        canClear = writable && (entries.isNotEmpty() || undoHistory.isNotEmpty() || state.undoOperations.isNotEmpty() ||
            warehouseTotalCount > 0 || state.archivedGoals.isNotEmpty()),
        onManage = {
            notice = null
            batchStartId = null
            managing = true
        },
        onClear = {
            notice = null
            confirmClear = true
        },
        onOpenZineSettings = onOpenZineSettings,
        zineContent = {
            val initialMedState = remember(container) { container.medicationStore.read() }
            val initialRewardState = remember(container) { container.rewardStore.read() }
            val medState by container.medicationStore.flow.collectAsStateWithLifecycle(initialValue = initialMedState)
            val rewardState by container.rewardStore.flow.collectAsStateWithLifecycle(initialValue = initialRewardState)
            var draftToday by remember { mutableStateOf(LocalDate.now()) }
            val weekId = remember(draftToday) { ZineCompiler.weekWindow(draftToday).id }
            val cachedWeekMessages = remember(zineStore, weekId) { zineStore.cachedWeekMessages(weekId) }
            var queriedWeek by remember(zineStore) {
                mutableStateOf<Pair<String, List<ZineMessageRow>>?>(null)
            }
            LaunchedEffect(lifecycleOwner, container) {
                lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    while (true) {
                        val zone = ZoneId.systemDefault()
                        val today = LocalDate.now(zone)
                        draftToday = today
                        val window = ZineCompiler.weekWindow(today, zone)
                        val nextMidnight = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                        withTimeoutOrNull((nextMidnight - System.currentTimeMillis()).coerceAtLeast(1L)) {
                            container.database.invalidationTracker.createFlow("messages").conflate().collect {
                                try {
                                    val fresh = container.database.messageDao().zineDraftMessagesBetween(
                                        window.startEpochMs, window.endEpochMs, DoubaoRealtimeProtocol.MODEL_LABEL,
                                    )
                                    zineStore.cacheWeekMessages(window.id, fresh)
                                    queriedWeek = window.id to fresh
                                } catch (error: android.database.sqlite.SQLiteException) {
                                    android.util.Log.w("ZineDraft", "Could not refresh weekly chat activity", error)
                                }
                            }
                        }
                    }
                }
            }
            val queriedWeekMessages = queriedWeek?.takeIf { it.first == weekId }?.second
            val weekMessages = queriedWeekMessages ?: cachedWeekMessages
            val memoryAvailable = ready || cachedMemoryState != null
            val fallbackSnapshot = zineState.draftSnapshot.takeUnless { weekMessages != null && memoryAvailable }
            val draftProgress = remember(draftToday, weekMessages, state, medState, rewardState, fallbackSnapshot) {
                ZineCompiler.draftProgress(
                    today = draftToday,
                    messages = weekMessages.orEmpty(),
                    memoryState = state,
                    medicationState = medState,
                    rewardState = rewardState,
                    snapshot = fallbackSnapshot,
                )
            }
            val confirmed = queriedWeekMessages != null && ready && !readError
            val snapshotToSave = remember(confirmed, draftProgress) {
                if (confirmed) ZineDraftSnapshot.from(draftProgress) else null
            }
            val latestSnapshotToSave by rememberUpdatedState(snapshotToSave)
            LaunchedEffect(zineStore) {
                snapshotFlow { latestSnapshotToSave }.filterNotNull().collect { snapshot ->
                    if (snapshot == zineStore.read().draftSnapshot) return@collect
                    withContext(Dispatchers.IO) {
                        try {
                            zineStore.updateDraftSnapshot(snapshot)
                        } catch (error: IOException) {
                            android.util.Log.w("ZineDraft", "Could not save weekly draft snapshot", error)
                        }
                    }
                }
            }
            LaunchedEffect(medState, rewardState) {
                withContext(Dispatchers.IO) {
                    runCatching { zineStore.syncMedication(medState, rewardState) }
                }
            }
            ZineShelfContent(
                zineState = zineState,
                draftProgress = draftProgress,
                memoryCount = entries.size,
                medReminderEnabled = medState.enabled,
                onOpenIssue = onOpenZineIssue,
                onOpenIssueAt = onOpenIssueAt,
                onOpenGenerate = onOpenZineGenerate,
                onOpenSample = onOpenSample,
                onPreviewDraft = onPreviewDraft,
            )
        },
        libraryContent = { artwork ->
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
            val canConsolidate = writable && state.enabled && entries.size >= 2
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
                                onClose = ::closeSearch,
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
                                    totalCount = entries.size,
                                    entries = filteredEntries,
                                    highlightedMemoryId = highlightedMemoryId,
                                    staleDays = staleDaysById,
                                    filtering = true,
                                    showHeaderActions = false,
                                    enabled = writable,
                                    onLongPress = { batchStartId = it.id; managing = true },
                                    semanticIds = filteredEntries.filterNot { lexical(it, searchQuery.trim()) }.mapTo(mutableSetOf()) { it.id },
                                    canConsolidate = canConsolidate,
                                    onConsolidate = { runConsolidation() },
                                    onEdit = ::edit,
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
                                    onPromote = ::promoteFromWarehouse,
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
                                onUndo = ::undoThrough,
                                canConsolidate = canConsolidate,
                                consolidating = consolidating,
                                onConsolidate = { runConsolidation() },
                                showSearchLeaf = entries.isNotEmpty() || hasWarehouseItems,
                                searchOpen = searchVisible,
                                onOpenSearch = ::openSearch,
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
                                            onClick = ::closeSearch,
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
                                    onEdit = ::edit,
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
                                    onPromoteWarehouse = ::promoteFromWarehouse,
                                    onEditWarehouseEntry = { item -> notice = null; editingWarehouseEntry = item },
                                    onDeleteWarehouseEntry = { item -> notice = null; deletingWarehouseEntry = item },
                                    onEditCluster = { cluster -> notice = null; editingCluster = cluster },
                                    onDeleteCluster = { cluster -> notice = null; deletingCluster = cluster },
                                ),
                            )
                        }
                    }
                }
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
                        totalCount = entries.size,
                        entries = filteredEntries,
                        highlightedMemoryId = highlightedMemoryId,
                        staleDays = staleDaysById,
                        filtering = filtering,
                        enabled = writable,
                        consolidating = consolidating,
                        onLongPress = { batchStartId = it.id; managing = true },
                        semanticIds = if (searchQuery.isBlank()) emptySet() else filteredEntries.filterNot { lexical(it, searchQuery.trim()) }.mapTo(mutableSetOf()) { it.id },
                        canConsolidate = canConsolidate,
                        onConsolidate = { runConsolidation() },
                        onEdit = ::edit,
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
                        onPromote = ::promoteFromWarehouse,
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
        },
    )

    // ── 弹窗 ──

    if (preferenceOpen) {
        CrayonSheet(onDismiss = { preferenceOpen = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                MemoryPreference(
                    state = state,
                    enabled = writable,
                    onEnabledChange = { enabled -> execute(reindex = false) { store.setEnabled(enabled) } },
                    onWriteModeChange = { mode -> execute(reindex = false) { store.setWriteMode(mode) } },
                    onRemindersEnabledChange = { enabled -> execute(reindex = false) { store.setRemindersEnabled(enabled) } },
                    onBackgroundReminderCloudChange = { enabled -> execute(reindex = false) { store.setBackgroundReminderCloud(enabled) } },
                    onAutoExtractChange = { enabled -> execute(reindex = false) { store.setAutoExtractSuggestions(enabled) } },
                )
            }
        }
    }

    if (editing) {
        MemoryEditorDialog(
            original = original,
            draft = draft,
            initialCategory = draftCategory,
            entries = entries,
            busy = busy,
            error = notice ?: if (draft.length > MemoryRules.MAX_LENGTH) {
                stringResource(R.string.journal_memory_limit, MemoryRules.MAX_LENGTH)
            } else null,
            onDismiss = {
                editing = false
                notice = null
            },
            onSave = { content, topic, category, remindAt ->
                val previous = original
                execute {
                    store.upsert(
                        previous?.copy(
                            content = content,
                            topic = topic,
                            category = category,
                            remindAt = remindAt,
                            remindedAt = if (remindAt != previous.remindAt) null else previous.remindedAt,
                            updatedAt = System.currentTimeMillis(),
                        ) ?: MemoryEntry(
                            content = content,
                            topic = topic,
                            category = category,
                            remindAt = remindAt,
                        ),
                        original = previous,
                    )
                    editing = false
                    if (remindAt != null && remindAt != previous?.remindAt && !MemoryReminderScheduler.canNotify(context)) {
                        if (Build.VERSION.SDK_INT >= 33 && !com.simplechat.app.medication.MedicationReminder.canPostNotifications(context)) {
                            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            notice = resources.getString(R.string.memory_reminder_notifications_blocked)
                        }
                    }
                }
            },
        )
    }

    consolidationPlan?.let { plan ->
        MemoryConsolidationDialog(
            plan = plan,
            originalCount = plan.originalEntries.size,
            busy = busy,
            onDismiss = { consolidationPlan = null },
            onApply = { selectedPlan ->
                consolidationPlan = null
                execute {
                    val applied = store.applyConsolidation(selectedPlan)
                    notice = if (applied) consolidateDoneText else consolidateConflictText
                    noticePositive = applied
                }
            },
        )
    }

    deleting?.let { entry ->
        AppConfirmDialog(
            title = stringResource(R.string.memory_delete_title),
            message = stringResource(R.string.memory_delete_body),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { deleting = null },
            onConfirm = {
                deleting = null
                execute { store.delete(entry.id) }
            },
        )
    }

    if (managing) {
        MemoryBatchDialog(
            entries = entries,
            initialId = batchStartId,
            busy = busy,
            error = notice,
            onDismiss = { managing = false },
            onDelete = { ids ->
                execute {
                    store.deleteSelected(ids)
                    managing = false
                }
            },
            onCategory = { ids, category ->
                execute {
                    store.setCategory(ids, category)
                    managing = false
                }
            },
        )
    }

    if (confirmClear) {
        AppConfirmDialog(
            title = stringResource(R.string.memory_clear_title),
            message = stringResource(R.string.memory_clear_body),
            confirmText = stringResource(R.string.memory_clear_confirm),
            destructive = true,
            onDismiss = { confirmClear = false },
            onConfirm = {
                confirmClear = false
                execute { store.clear(includeWarehouse = true) }
            },
        )
    }

    if (goalsToDelete.isNotEmpty()) {
        val reviewed = goalsToDelete
        AppConfirmDialog(
            title = stringResource(R.string.memory_stale_archive_all_title, reviewed.size),
            message = if (reviewed.size == 1) {
                val text = reviewed.single().content
                val preview = if (text.length <= 64) text else text.take(64).trimEnd() + "…"
                stringResource(R.string.memory_stale_delete_one_body, preview)
            } else stringResource(R.string.memory_stale_archive_all_body),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { goalsToDelete = emptyList() },
            onConfirm = {
                goalsToDelete = emptyList()
                execute {
                    val removed = store.deleteStaleGoals(reviewed)
                    notice = if (removed == 0) changedGoalText
                        else resources.getString(R.string.memory_stale_archived_all_notice, removed)
                    noticePositive = removed > 0
                }
            },
        )
    }

    editingWarehouseEntry?.let { target ->
        MemoryEditorDialog(
            original = target.entry,
            draft = "",
            entries = warehouseEntries.map { it.entry },
            busy = busy,
            error = notice,
            titleOverride = stringResource(R.string.memory_warehouse_edit),
            warehouseEntry = true,
            onDismiss = {
                editingWarehouseEntry = null
                notice = null
            },
            onSave = { content, topic, category, remindAt ->
                val ws = warehouseStore ?: return@MemoryEditorDialog
                execute(reindex = false) {
                    ws.updateEntry(
                        target.entry.copy(
                            content = content,
                            topic = topic,
                            category = category,
                            remindAt = remindAt,
                            updatedAt = System.currentTimeMillis(),
                        ),
                    )
                    editingWarehouseEntry = null
                }
            },
        )
    }

    deletingWarehouseEntry?.let { target ->
        AppConfirmDialog(
            title = stringResource(R.string.memory_warehouse_delete_title),
            message = stringResource(R.string.memory_warehouse_delete_body),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { deletingWarehouseEntry = null },
            onConfirm = {
                val ws = warehouseStore ?: return@AppConfirmDialog
                deletingWarehouseEntry = null
                execute(reindex = false) {
                    val deleted = ws.deleteEntry(target.entry.id)
                    if (deleted) {
                        notice = resources.getString(R.string.memory_warehouse_deleted)
                        noticePositive = true
                    }
                }
            },
        )
    }

    editingCluster?.let { cluster ->
        EditClusterSummaryDialog(
            cluster = cluster,
            busy = busy,
            error = notice,
            onDismiss = {
                editingCluster = null
                notice = null
            },
            onSave = { topic, summary ->
                val ws = warehouseStore ?: return@EditClusterSummaryDialog
                execute(reindex = false) {
                    val updated = ws.editClusterSummary(cluster.id, topic, summary)
                    editingCluster = null
                    if (updated) {
                        notice = resources.getString(R.string.memory_cluster_summary_saved)
                        noticePositive = true
                    }
                }
            },
        )
    }

    if (confirmWarehouseCompression) {
        AppConfirmDialog(
            title = stringResource(R.string.memory_warehouse_compress_title),
            message = stringResource(R.string.memory_warehouse_compress_body),
            confirmText = stringResource(R.string.memory_warehouse_compress),
            destructive = true,
            onDismiss = { confirmWarehouseCompression = false },
            onConfirm = {
                confirmWarehouseCompression = false
                runWarehouseCompression()
            },
        )
    }

    deletingCluster?.let { cluster ->
        AppConfirmDialog(
            title = stringResource(R.string.memory_cluster_delete_title),
            message = stringResource(R.string.memory_cluster_delete_body, cluster.topic),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { deletingCluster = null },
            onConfirm = {
                val ws = warehouseStore ?: return@AppConfirmDialog
                deletingCluster = null
                execute(reindex = false) {
                    if (ws.deleteCluster(cluster.id)) {
                        notice = resources.getString(R.string.memory_cluster_deleted)
                        noticePositive = true
                    }
                }
            },
        )
    }

    if (undoHistoryOpen) {
        MemoryUndoHistoryDialog(
            history = undoHistory,
            busy = busy,
            onDismiss = { undoHistoryOpen = false },
            onUndo = ::undoThrough,
        )
    }
}

@Composable
internal fun MemoryJournalFrame(
    modifier: Modifier,
    segment: MemorySegment,
    onSegmentChange: (MemorySegment) -> Unit,
    memoryCount: Int,
    canManage: Boolean,
    zineCount: Int,
    canAdd: Boolean,
    onAdd: () -> Unit,
    canClear: Boolean,
    onManage: () -> Unit,
    onClear: () -> Unit,
    onOpenZineSettings: () -> Unit,
    listViewMode: Boolean,
    onOpenPreference: () -> Unit,
    onToggleView: () -> Unit,
    statusBanner: @Composable BoxScope.() -> Unit = {},
    onReplayTour: (() -> Unit)? = null,
    zineContent: @Composable () -> Unit,
    libraryContent: @Composable (MemoryArtwork) -> Unit,
) {
    val resources = LocalResources.current
    val artwork = rememberMemoryArtwork(active = segment == MemorySegment.LIBRARY && !listViewMode)
    var menuOpen by remember { mutableStateOf(false) }
    Box(modifier = modifier.fillMaxSize().paper().navigationBarsPadding()) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            SettingsTopBar(
                title = stringResource(if (segment == MemorySegment.ZINE) R.string.zine_tab_title else R.string.settings_memory),
                action = {
                    if (segment == MemorySegment.ZINE) {
                        TopBarCircleButton(
                            icon = AppIcons.Settings,
                            contentDescription = stringResource(R.string.zine_settings_title),
                            onClick = onOpenZineSettings,
                        )
                    } else {
                        if (onReplayTour != null) TourReplayButton(onReplayTour)
                        TopBarCircleButton(
                            icon = AppIcons.Add,
                            modifier = Modifier.guideAnchor(GuideTarget.MemoryAdd),
                            contentDescription = stringResource(R.string.memory_add),
                            onClick = onAdd,
                            enabled = canAdd,
                        )
                        Box {
                            TopBarCircleButton(
                                icon = AppIcons.More,
                                contentDescription = stringResource(R.string.memory_actions),
                                onClick = { menuOpen = true },
                                modifier = Modifier.guideAnchor(GuideTarget.MemoryPreference),
                            )
                            AppMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                AppMenuItem(
                                    label = stringResource(R.string.memory_settings_title),
                                    icon = AppIcons.Sliders,
                                ) {
                                    menuOpen = false
                                    onOpenPreference()
                                }
                                AppMenuItem(
                                    label = stringResource(if (listViewMode) R.string.memory_view_brain else R.string.memory_view_list),
                                    icon = if (listViewMode) AppIcons.Brain else AppIcons.ListChecks,
                                ) {
                                    menuOpen = false
                                    onToggleView()
                                }
                                if (canManage) {
                                    AppMenuItem(
                                        label = stringResource(R.string.memory_manage_selected),
                                        icon = AppIcons.Edit,
                                    ) {
                                        menuOpen = false
                                        onManage()
                                    }
                                }
                                if (canClear) {
                                    AppMenuDivider()
                                    AppMenuItem(
                                        label = stringResource(R.string.memory_clear_all),
                                        icon = AppIcons.Trash,
                                        destructive = true,
                                    ) {
                                        menuOpen = false
                                        onClear()
                                    }
                                }
                            }
                        }
                    }
                },
            )
            Box(
                modifier = Modifier
                    .widthIn(max = Space.ContentMaxWidth)
                    .fillMaxWidth()
                    .padding(horizontal = 19.dp, vertical = 4.dp)
                    .guideAnchor(GuideTarget.MemorySegments),
            ) {
                SegmentedSwitch(
                    options = listOf(MemorySegment.LIBRARY, MemorySegment.ZINE),
                    selected = segment,
                    onSelect = onSegmentChange,
                    label = { seg ->
                        when (seg) {
                            MemorySegment.LIBRARY -> resources.getString(R.string.memory_seg_library, memoryCount)
                            MemorySegment.ZINE -> resources.getString(R.string.memory_seg_zine, zineCount)
                        }
                    },
                )
            }
            val segmentStates = rememberSaveableStateHolder()
            Box(
                modifier = Modifier
                    .weight(1f)
                    .widthIn(max = Space.ContentMaxWidth)
                    .fillMaxWidth(),
            ) {
                segmentStates.SaveableStateProvider(segment.name) {
                    if (segment == MemorySegment.ZINE) {
                        zineContent()
                    } else {
                        libraryContent(artwork)
                    }
                }
            }
        }
        if (segment == MemorySegment.LIBRARY) statusBanner()
    }
}

@Preview(name = "Memory · day", locale = "zh", widthDp = 386, heightDp = 720)
@Preview(name = "Memory · night", locale = "zh", widthDp = 386, heightDp = 720, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun MemoryJournalPreview() {
    SimpleChatTheme {
        val entries = remember {
            listOf(MemoryEntry(topic = "写作习惯", category = "preference", pinned = true, content = "整理读书笔记时，按摘录、想法和下一步分三段。"))
        }
        MemoryJournalFrame(
            modifier = Modifier,
            segment = MemorySegment.LIBRARY,
            onSegmentChange = {},
            memoryCount = 1,
            canManage = true,
            listViewMode = true,
            onOpenPreference = {},
            onToggleView = {},
            zineCount = 0,
            canAdd = true,
            onAdd = {},
            canClear = true,
            onManage = {},
            onClear = {},
            onOpenZineSettings = {},
            zineContent = {},
            libraryContent = {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 19.dp, end = 19.dp, bottom = 20.dp),
                ) {
                    memoryListItems(
                        totalCount = 1,
                        entries = entries,
                        filtering = false,
                        enabled = true,
                        canConsolidate = false,
                        onConsolidate = {},
                        onEdit = {},
                        onTogglePin = {},
                        onOpenSource = { _, _ -> },
                        onDelete = {},
                    )
                }
            },
        )
    }
}
