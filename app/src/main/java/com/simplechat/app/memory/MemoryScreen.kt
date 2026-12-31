package com.simplechat.app.memory

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.LocalTabActive
import com.simplechat.app.ui.guide.LocalTabTourRequested
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.TourLink
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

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
    val container = remember { (context.applicationContext as App).container }
    val store = container.memoryStore
    val warehouseStore: MemoryWarehouseStore? = container.memoryWarehouseStore
    val zineStore = container.zineStore
    val scope = rememberCoroutineScope()
    val ui = rememberMemoryScreenState(warehouseStore)
    with(ui) {
        LaunchedEffect(scrollToTopRequested) {
            if (scrollToTopRequested) segment = MemorySegment.LIBRARY
        }
        val zineState by zineStore.flow.collectAsStateWithLifecycle()

        val flow = remember(store, readAttempt) {
            store.flow.onEach { ready = true }.catch { readError = true }
        }
        val cachedMemoryState = remember(store) { store.cachedStateOrNull() }
        val currentState = flow.collectAsState(initial = cachedMemoryState ?: MemoryState())
        val state by currentState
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
        val hasCompressionBatch = remember(warehouseState) {
            warehouseState.entries.count { !it.entry.isAdventureMemory } + warehouseState.clusters.size >= MemoryTiering.MIN_CLUSTER_SIZE
        }

        val requestNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (!MemoryReminderScheduler.canNotify(context)) {
                notice = resources.getString(R.string.memory_reminder_notifications_blocked)
            }
            MemoryReminderScheduler.syncAsync(context)
        }
        val undoHistory = remember(state, warehouseState, reviewedAt) {
            state.availableUndoHistory(warehouseState, reviewedAt)
        }
        val actions = MemoryScreenActions(
            ui, container, scope, resources, LocalFocusManager.current, LocalSoftwareKeyboardController.current,
            currentState, warehouseState, hasCompressionBatch, undoHistory,
        )
        with(actions) {
            val searchVisible = segment == MemorySegment.LIBRARY && !listViewMode &&
                (searchOpen || searchQuery.isNotBlank())
            BackHandler(enabled = searchVisible) {
                closeSearch()
            }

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

            val rows = libraryRows()
            val writable = rows.writable
            val entries = rows.entries
            val warehouseTotalCount = rows.warehouseTotalCount
            val hardFull = rows.hardFull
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
            var sectionGuide by rememberSaveable(openShelf, focusMemoryId, draftText) { mutableStateOf<TourChapter?>(null) }
            val canGuide = LocalTabActive.current && ready && !readError && !busy && !editing && !managing &&
                !openShelf && draftText == null && focusMemoryId == null && !scrollToTopRequested &&
                !preferenceOpen && !sheetExpanded && !searchVisible
            PageGuide(
                TourChapter.LIBRARY,
                ready = (LocalTabTourRequested.current || replayTour) && segment == MemorySegment.LIBRARY &&
                    canGuide && sectionGuide == null,
                replay = replayTour,
            ) { link ->
                replayTour = false
                if (link == TourLink.BRAIN) {
                    showZone(null)
                    listViewMode = false
                    sectionGuide = TourChapter.BRAIN
                } else if (link == TourLink.ZINE) {
                    selectSegment(MemorySegment.ZINE)
                    onOpenZineSettings()
                }
            }
            if (canGuide && !replayTour) {
                when {
                    segment == MemorySegment.ZINE && sectionGuide == TourChapter.READER ->
                        PageGuide(TourChapter.READER) { sectionGuide = null }
                    segment == MemorySegment.LIBRARY && !listViewMode && selectedZone == MemoryZone.WAREHOUSE ->
                        PageGuide(TourChapter.ARCHIVE)
                    segment == MemorySegment.LIBRARY && !listViewMode && selectedZone == null && sectionGuide == TourChapter.BRAIN ->
                        PageGuide(TourChapter.BRAIN) { sectionGuide = null }
                }
            }
            MemoryJournalFrame(
                modifier = modifier,
                onReplayTour = {
                    if (searchVisible) closeSearch()
                    sectionGuide = null
                    replayTour = true
                },
                segment = segment,
                onSegmentChange = { next ->
                    sectionGuide = if (next == MemorySegment.ZINE) TourChapter.READER else null
                    selectSegment(next)
                },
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
                    sectionGuide = if (!listViewMode) TourChapter.BRAIN else null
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
                    MemoryZineShelf(
                        zineState, entries.size, ready || cachedMemoryState != null, onOpenZineIssue,
                        onOpenZineGenerate, onOpenSample, onPreviewDraft, onOpenIssueAt,
                    )
                },
                libraryContent = { artwork ->
                    MemoryLibraryContent(
                        artwork, rows, searchVisible, onOpenSource, focusMemoryId, focusMemoryToken,
                        scrollToTopRequested, onScrolledToTop, onFocusMemoryConsumed,
                    )
                },
            )
            MemoryDialogs(rows) { requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }
}
