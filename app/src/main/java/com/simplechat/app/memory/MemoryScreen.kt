package com.simplechat.app.memory

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.zine.ZineCompiler
import com.simplechat.app.zine.ZineDraftSnapshot
import com.simplechat.app.zine.ZineShelfContent
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.simplechat.app.App
import com.simplechat.app.R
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
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.requestPlainText
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuDivider
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.paper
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
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private enum class MemorySegment { LIBRARY, ZINE }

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
) {
    val context = LocalContext.current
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
    val warehouseState = remember(rawWarehouseState, state.entries, state.archivedGoals, warehouseStore) {
        if (warehouseStore == null) {
            MemoryWarehouseState(
                entries = state.archivedGoals.map { goal ->
                    WarehouseEntry(
                        entry = goal,
                        archivedAt = goal.updatedAt,
                        reason = WarehouseReason.STALE_GOAL_ARCHIVED,
                    )
                },
            )
        } else {
            val activeIds = state.entries.mapTo(HashSet(state.entries.size)) { it.id }
            MemoryWarehouseStore.deduplicateAgainstActive(rawWarehouseState, activeIds)
        }
    }

    var busy by remember { mutableStateOf(false) }
    var consolidating by remember { mutableStateOf(false) }
    var compressingWarehouse by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticePositive by remember { mutableStateOf(false) }
    val requestNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (!MemoryReminderScheduler.canNotify(context)) {
            notice = context.getString(R.string.memory_reminder_notifications_blocked)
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
    var deletingSnapshot by remember { mutableStateOf<Pair<CompressedCluster, MemoryEntry>?>(null) }
    var undoHistoryOpen by remember { mutableStateOf(false) }

    var searchQuery by remember { mutableStateOf("") }
    var filterKey by remember { mutableStateOf("all") }
    var warehouseSubFilter by remember { mutableStateOf("all") }
    var preferenceOpen by rememberSaveable { mutableStateOf(false) }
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
    var expandedFocusClusterId by remember { mutableStateOf<String?>(null) }

    val memoryNotFoundText = stringResource(R.string.zine_memory_not_found)
    LaunchedEffect(focusMemoryId, focusMemoryToken) {
        if (focusMemoryId != null) {
            segment = MemorySegment.LIBRARY
            searchQuery = ""
            filterKey = "all"
            warehouseSubFilter = "all"
            expandedFocusClusterId = null
        }
    }
    LaunchedEffect(highlightedMemoryId) {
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
    val warehouseCompressUndoneText = stringResource(R.string.memory_warehouse_compress_undone)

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

    fun runConsolidation(currentEntries: List<MemoryEntry>) {
        if (busy || consolidating || compressingWarehouse || !state.enabled || currentEntries.size < 2) return
        consolidating = true
        notice = null
        noticePositive = false
        scope.launch {
            try {
                val stored = container.settingsStore.flow.first()
                val providerKind = runCatching { ProviderKind.valueOf(stored.providerId) }.getOrDefault(ProviderKind.DEEPSEEK)
                if (!stored.hasKey && providerKind != ProviderKind.OPENCODE_GO) {
                    notice = needKeyText
                    return@launch
                }
                val baseModel = ModelCatalog.find(providerKind, stored.modelId)
                val model = stored.activeProfile?.applyOverrides(baseModel) ?: baseModel
                val response = container.chatApi.requestPlainText(
                    stored = stored,
                    model = model,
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
        if (warehouseState.entries.size < MemoryTiering.MIN_CLUSTER_SIZE) {
            notice = context.getString(R.string.memory_warehouse_compress_insufficient)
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
                        notice = context.getString(
                            R.string.memory_warehouse_compress_done,
                            result.entriesCompressed,
                            result.clustersCreated,
                        )
                        noticePositive = true
                    }
                    "empty" -> {
                        notice = context.getString(R.string.memory_warehouse_compress_empty)
                        noticePositive = true
                    }
                    "insufficient" -> notice = context.getString(R.string.memory_warehouse_compress_insufficient)
                    "no_credentials" -> notice = context.getString(R.string.memory_warehouse_compress_need_key)
                    "disabled" -> notice = context.getString(R.string.memory_warehouse_compress_disabled)
                    "busy" -> notice = context.getString(R.string.memory_warehouse_compress_busy)
                    "full" -> notice = context.getString(R.string.memory_warehouse_full)
                    else -> notice = context.getString(R.string.memory_warehouse_compress_failed)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                notice = context.getString(R.string.memory_warehouse_compress_failed)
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
                        context.getString(R.string.memory_warehouse_promoted_evicted)
                    } else {
                        context.getString(R.string.memory_warehouse_promoted)
                    }
                    noticePositive = true
                }
                "already_active" -> {
                    notice = context.getString(R.string.memory_warehouse_already_active)
                    noticePositive = true
                }
                "full" -> {
                    notice = context.getString(R.string.memory_warehouse_promote_full, MemoryRules.MAX_ENTRIES)
                    noticePositive = false
                }
                "duplicate" -> {
                    notice = context.getString(R.string.memory_warehouse_promote_duplicate)
                    noticePositive = false
                }
                else -> {
                    notice = context.getString(R.string.memory_warehouse_not_found)
                    noticePositive = false
                }
            }
        }
    }

    val entries = remember(state.entries) {
        state.entries.sortedWith(compareByDescending<MemoryEntry> { it.pinned }.thenByDescending { it.updatedAt })
    }
    val undoHistory = remember(state) { state.effectiveUndoHistory }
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
    val hasWarehouseItems = warehouseEntries.isNotEmpty() || warehouseClusters.isNotEmpty()

    var reviewedAt by remember { mutableStateOf(System.currentTimeMillis()) }
    var canNotify by remember { mutableStateOf(MemoryReminderScheduler.canNotify(context)) }
    var canExact by remember { mutableStateOf(com.simplechat.app.medication.MedicationReminder.canScheduleExact(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(entries, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                canNotify = MemoryReminderScheduler.canNotify(context)
                canExact = com.simplechat.app.medication.MedicationReminder.canScheduleExact(context)
                reviewedAt = System.currentTimeMillis()
                delay(MemoryStaleness.nextRefreshDelay(entries, reviewedAt))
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
            cluster.keywords.any { it.contains(q, ignoreCase = true) } ||
            cluster.rawSnapshots.any { lexical(it, q) }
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
            val matchQuery = q.isEmpty() || lexical(item.entry, q)
            matchFilter && matchQuery
        }
    }
    val baseFilteredWarehouseClusters = remember(warehouseClusters, searchQuery, filterKey) {
        val q = searchQuery.trim()
        warehouseClusters.filter { cluster ->
            val matchFilter = when (filterKey) {
                "all" -> true
                "preference", "profile", "goal", "agreement" ->
                    cluster.category == filterKey || cluster.rawSnapshots.any { it.category == filterKey }
                else -> cluster.rawSnapshots.any { raw ->
                    matchesTopFilter(
                        entry = raw,
                        filter = filterKey,
                        staleIds = emptySet(),
                        warehouseReason = cluster.snapshotReasons[raw.id] ?: WarehouseReason.STALE_UNREFERENCED,
                    )
                }
            }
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
    val atCapacity = entries.size >= MemoryRules.MAX_ENTRIES
    val hardFull = remember(entries, state.globalTurnCounter) {
        atCapacity && MemoryTiering.selectEvictionVictim(entries, state.globalTurnCounter) == null
    }
    val writable = ready && !readError && !busy && !consolidating && !compressingWarehouse
    val warehouseWritable = writable && warehouseStore != null && warehouseReady && !warehouseReadError

    var draft by remember { mutableStateOf("") }
    fun edit(entry: MemoryEntry?) {
        draft = ""
        original = entry
        notice = null
        noticePositive = false
        editing = true
    }

    LaunchedEffect(openShelf) {
        if (openShelf) {
            segment = MemorySegment.ZINE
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
            draftText == null && focusMemoryId == null && !scrollToTopRequested,
        replay = replayTour,
    ) { link ->
        replayTour = false
        if (link == TourLink.ZINE) {
            segment = MemorySegment.ZINE
            onOpenZineSettings()
        }
    }
    MemoryJournalFrame(
        modifier = modifier,
        onReplayTour = { replayTour = true },
        segment = segment,
        onSegmentChange = { segment = it },
        memoryCount = entries.size + warehouseTotalCount,
        canManage = entries.isNotEmpty(),
        zineCount = zineState.issues.size,
        canAdd = writable && !hardFull,
        onAdd = { edit(null) },
        canClear = writable && (entries.isNotEmpty() || undoHistory.isNotEmpty() || state.undoOperations.isNotEmpty() ||
            warehouseTotalCount > 0 || warehouseState.compressionUndo != null || state.archivedGoals.isNotEmpty()),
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
                            container.database.invalidationTracker.createFlow("messages").collect {
                                try {
                                    val fresh = container.database.messageDao()
                                        .zineMessagesBetween(window.startEpochMs, window.endEpochMs)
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
                onOpenGenerate = onOpenZineGenerate,
                onOpenSample = onOpenSample,
                onPreviewDraft = onPreviewDraft,
            )
        },
        libraryContent = {
            val listState = rememberLazyListState()
            val activeInnerListState = rememberLazyListState()
            LaunchedEffect(scrollToTopRequested) {
                if (scrollToTopRequested) {
                    listState.scrollToItem(0)
                    // 内层列表可能仍在屏幕外，等它布局时再回到首项。
                    activeInnerListState.requestScrollToItem(0)
                    onScrolledToTop()
                }
            }
            val filtering = searchQuery.isNotBlank() || filterKey != "all"
            val showFilterBar = entries.isNotEmpty() || hasWarehouseItems
            val canConsolidate = writable && state.enabled && entries.size >= 2
            val showCompressWarehouse = warehouseStore != null &&
                warehouseEntries.size >= MemoryTiering.MIN_CLUSTER_SIZE
            val canCompressWarehouse = warehouseWritable && state.enabled && showCompressWarehouse
            val showWarehouseUndo = warehouseStore != null && warehouseState.compressionUndo != null

            val showLastError = !readError && state.lastError.isNotBlank()
            val showStaleBanner = visibleStaleGoals.isNotEmpty()
            val showActiveSection = ready || entries.isNotEmpty()
            val showActiveFootnote = hardFull || atCapacity
            val showWarehouseSection = warehouseReady || warehouseReadError || hasWarehouseItems

            val prefixCount = 1 + // preference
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
            val warehouseHeaderIndex = prefixCount + activeSectionCount + (if (showActiveFootnote) 1 else 0)

            LaunchedEffect(
                focusMemoryId,
                focusMemoryToken,
                ready,
                warehouseReady,
                warehouseReadError,
                filtering,
                warehouseSubFilter,
                filteredEntries,
                filteredWarehouseEntries,
                filteredWarehouseClusters,
            ) {
                val targetId = focusMemoryId ?: return@LaunchedEffect
                if (filtering || warehouseSubFilter != "all") return@LaunchedEffect
                if (!ready && entries.isEmpty()) return@LaunchedEffect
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
                val idxWarehouseEntry = filteredWarehouseEntries.indexOfFirst { it.entry.id == targetId }
                if (idxWarehouseEntry >= 0 && showWarehouseSection && !warehouseReadError) {
                    withFrameNanos { }
                    val beforeEntries = 1 +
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
                val idxCluster = filteredWarehouseClusters.indexOfFirst { cluster ->
                    cluster.rawSnapshots.any { it.id == targetId }
                }
                if (idxCluster >= 0 && showWarehouseSection && !warehouseReadError) {
                    expandedFocusClusterId = filteredWarehouseClusters[idxCluster].id
                    withFrameNanos { }
                    val entriesBlock = if (filteredWarehouseEntries.isNotEmpty()) {
                        1 + filteredWarehouseEntries.size
                    } else 0
                    val beforeClusters = 1 +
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
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 19.dp, end = 19.dp, bottom = 24.dp),
            ) {
                item(key = "preference", contentType = "preference") {
                    Column(Modifier.fillMaxWidth()) {
                        Text(stringResource(if (!state.enabled) R.string.memory_injection_off else if (MemorySelection.wouldOverflow(entries))
                            R.string.memory_injection_over else R.string.memory_injection_all),
                            modifier = Modifier.fillMaxWidth().guideAnchor(GuideTarget.MemoryPreference)
                                .clickable { preferenceOpen = !preferenceOpen }.padding(vertical = 12.dp),
                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        if (preferenceOpen) MemoryPreference(
                            state = state,
                            enabled = writable,
                            onEnabledChange = { enabled -> execute(reindex = false) { store.setEnabled(enabled) } },
                            onWriteModeChange = { mode -> execute(reindex = false) { store.setWriteMode(mode) } },
                            onRemindersEnabledChange = { enabled -> execute(reindex = false) { store.setRemindersEnabled(enabled) } },
                            onBackgroundReminderCloudChange = { enabled -> execute(reindex = false) { store.setBackgroundReminderCloud(enabled) } },
                            onAutoExtractChange = { enabled -> execute(reindex = false) { store.setAutoExtractSuggestions(enabled) } },
                        )
                        if (state.enabled && state.remindersEnabled && !canNotify) {
                            Text(stringResource(R.string.memory_reminder_access), Modifier.clickable {
                                val action = android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                                context.startActivity(action)
                            }.padding(vertical = 6.dp), color = colors.warningText)
                        }
                        if (state.enabled && state.remindersEnabled && !canExact && Build.VERSION.SDK_INT >= 31) {
                            Text(stringResource(R.string.memory_exact_access), Modifier.clickable {
                                val action = android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                    android.net.Uri.parse("package:${context.packageName}"))
                                if (action.resolveActivity(context.packageManager) != null) context.startActivity(action)
                            }.padding(vertical = 6.dp), color = colors.warningText)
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
                        onConsolidate = { runConsolidation(state.entries) },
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
                if (hardFull) {
                    item(key = "memory_full", contentType = "footnote") {
                        SettingsFootnote(
                            stringResource(R.string.memory_active_hard_full, MemoryRules.MAX_ENTRIES),
                            color = colors.warningText,
                        )
                    }
                } else if (atCapacity && warehouseStore != null) {
                    item(key = "memory_capacity_hint", contentType = "footnote") {
                        SettingsFootnote(
                            stringResource(R.string.memory_active_capacity_hint, MemoryRules.MAX_ENTRIES),
                            color = colors.processText,
                        )
                    }
                } else if (atCapacity) {
                    item(key = "memory_full", contentType = "footnote") {
                        SettingsFootnote(
                            stringResource(R.string.memory_full, MemoryRules.MAX_ENTRIES),
                            color = colors.warningText,
                        )
                    }
                }
                if (showWarehouseSection) {
                    warehouseListItems(
                        totalWarehouseCount = warehouseTotalCount,
                        entries = filteredWarehouseEntries,
                        clusters = filteredWarehouseClusters,
                        hasWarehouseItems = hasWarehouseItems,
                        showSubFilters = showWarehouseSubFilters,
                        subFilter = warehouseSubFilter,
                        onSelectSubFilter = { warehouseSubFilter = it },
                        highlightedMemoryId = highlightedMemoryId,
                        expandedClusterId = expandedFocusClusterId,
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
                        showUndoCompression = showWarehouseUndo,
                        onUndoCompression = {
                            execute(reindex = false) {
                                val restored = store.undoWarehouseCompression()
                                if (restored) {
                                    notice = warehouseCompressUndoneText
                                    noticePositive = true
                                }
                            }
                        },
                        onCompress = ::runWarehouseCompression,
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
                        onUnwrapCluster = { cluster ->
                            val ws = warehouseStore ?: return@warehouseListItems
                            val count = cluster.rawSnapshots.size
                            execute(reindex = false) {
                                val unwrapped = ws.unwrapCluster(cluster.id)
                                if (unwrapped) {
                                    notice = context.getString(R.string.memory_cluster_unwrapped, count)
                                    noticePositive = true
                                }
                            }
                        },
                        onEditCluster = { cluster ->
                            notice = null
                            editingCluster = cluster
                        },
                        onDeleteCluster = { cluster ->
                            notice = null
                            deletingCluster = cluster
                        },
                        onDeleteSnapshot = { cluster, raw ->
                            notice = null
                            deletingSnapshot = cluster to raw
                        },
                    )
                }
            }
        },
    )

    // ── 弹窗 ──

    if (editing) {
        MemoryEditorDialog(
            original = original,
            draft = draft,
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
                            notice = context.getString(R.string.memory_reminder_notifications_blocked)
                        }
                    }
                }
            },
        )
    }

    consolidationPlan?.let { plan ->
        MemoryConsolidationDialog(
            plan = plan,
            originalCount = entries.size,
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
                        else context.getString(R.string.memory_stale_archived_all_notice, removed)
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
                        notice = context.getString(R.string.memory_warehouse_deleted)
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
                        notice = context.getString(R.string.memory_cluster_summary_saved)
                        noticePositive = true
                    }
                }
            },
        )
    }

    deletingCluster?.let { cluster ->
        DeleteClusterConfirmDialog(
            cluster = cluster,
            busy = busy,
            onDismiss = { deletingCluster = null },
            onUnwrapInstead = {
                val ws = warehouseStore ?: return@DeleteClusterConfirmDialog
                val count = cluster.rawSnapshots.size
                deletingCluster = null
                execute(reindex = false) {
                    val unwrapped = ws.unwrapCluster(cluster.id)
                    if (unwrapped) {
                        notice = context.getString(R.string.memory_cluster_unwrapped, count)
                        noticePositive = true
                    }
                }
            },
            onConfirmDelete = {
                val ws = warehouseStore ?: return@DeleteClusterConfirmDialog
                val count = cluster.rawSnapshots.size
                deletingCluster = null
                execute(reindex = false) {
                    val deleted = ws.deleteCluster(cluster.id)
                    if (deleted) {
                        notice = context.getString(R.string.memory_cluster_deleted, count)
                        noticePositive = true
                    }
                }
            },
        )
    }

    deletingSnapshot?.let { (cluster, raw) ->
        AppConfirmDialog(
            title = stringResource(R.string.memory_cluster_delete_one_title),
            message = stringResource(
                if (cluster.rawSnapshots.size == 2 && warehouseEntries.size < MemoryTiering.MAX_WAREHOUSE_ENTRIES) {
                    R.string.memory_cluster_delete_one_unwrap_body
                } else {
                    R.string.memory_cluster_delete_one_body
                },
            ),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { deletingSnapshot = null },
            onConfirm = {
                val ws = warehouseStore ?: return@AppConfirmDialog
                deletingSnapshot = null
                execute(reindex = false) {
                    val deleted = ws.deleteRawSnapshot(cluster.id, raw.id)
                    if (deleted) {
                        notice = context.getString(R.string.memory_cluster_snapshot_deleted)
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
            onUndo = { snapshot ->
                execute(reindex = true) {
                    undoHistoryOpen = false
                    val restored = store.undoHistorySnapshot(snapshot.id)
                    if (restored) {
                        notice = context.getString(R.string.memory_undo_history_done)
                        noticePositive = true
                    } else {
                        notice = context.getString(R.string.memory_undo_history_unavailable)
                        noticePositive = false
                    }
                }
            },
        )
    }
}

@Composable
private fun MemoryJournalFrame(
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
    onReplayTour: (() -> Unit)? = null,
    zineContent: @Composable () -> Unit,
    libraryContent: @Composable () -> Unit,
) {
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    Column(
        modifier = modifier.fillMaxSize().paper().navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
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
                            enabled = canClear,
                        )
                        AppMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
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
                                if (canManage) AppMenuDivider()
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
                        MemorySegment.LIBRARY -> context.getString(R.string.memory_seg_library, memoryCount)
                        MemorySegment.ZINE -> context.getString(R.string.memory_seg_zine, zineCount)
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
                    libraryContent()
                }
            }
        }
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
                    item(key = "preference") {
                        Column(Modifier.fillMaxWidth()) {
                            MemoryPreference(
                                state = MemoryState(enabled = true),
                                enabled = true,
                                onEnabledChange = {},
                                onWriteModeChange = {},
                                onRemindersEnabledChange = {},
                                onBackgroundReminderCloudChange = {},
                            )
                        }
                    }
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
