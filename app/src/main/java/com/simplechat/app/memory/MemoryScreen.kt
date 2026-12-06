package com.simplechat.app.memory

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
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
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.App
import com.simplechat.app.R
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
import com.simplechat.app.ui.common.FieldThickness
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.jitterContours
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.toJitteredPath
import com.simplechat.app.ui.settings.FieldBox
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsActionRow
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsFootnote
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.settings.SettingsSwitchRow
import com.simplechat.app.ui.settings.SettingsTopBar
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.text.DateFormat
import java.util.Date
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private val ChipShape = SketchShape(11.dp to 11.dp, 13.dp to 13.dp, 10.dp to 10.dp, 12.dp to 12.dp)
private val SearchBoxShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 15.dp to 15.dp)
private val MemoryCardTopShape = SketchShape(18.dp to 22.dp, 22.dp to 16.dp, 0.dp to 0.dp, 0.dp to 0.dp)
private val MemoryCardBottomShape = SketchShape(0.dp to 0.dp, 0.dp to 0.dp, 16.dp to 24.dp, 24.dp to 18.dp)

private enum class MemorySegment { LIBRARY, ZINE }

@Composable
fun MemoryScreen(
    modifier: Modifier = Modifier,
    onOpenSource: (conversationId: String, messageId: String?) -> Unit = { _, _ -> },
    onOpenZineIssue: (issueId: String) -> Unit = {},
    onOpenZineGenerate: () -> Unit = {},
    onOpenZineSettings: () -> Unit = {},
) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    val container = remember { (context.applicationContext as App).container }
    val store = container.memoryStore
    val zineStore = container.zineStore
    val scope = rememberCoroutineScope()

    var segment by rememberSaveable { mutableStateOf(MemorySegment.LIBRARY) }
    val zineState by zineStore.flow.collectAsStateWithLifecycle()

    var readError by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var readAttempt by remember { mutableIntStateOf(0) }
    val flow = remember(store, readAttempt) {
        store.flow.onEach { ready = true }.catch { readError = true }
    }
    val cachedMemoryState = remember(store) { store.cachedStateOrNull() }
    val state by flow.collectAsState(initial = cachedMemoryState ?: MemoryState())

    var busy by remember { mutableStateOf(false) }
    var consolidating by remember { mutableStateOf(false) }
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
    var goalsToDelete by remember { mutableStateOf<List<MemoryEntry>>(emptyList()) }
    var consolidationPlan by remember { mutableStateOf<MemoryConsolidation.Plan?>(null) }

    var searchQuery by remember { mutableStateOf("") }
    var filterKey by remember { mutableStateOf("all") }

    val failedText = stringResource(R.string.memory_op_failed)
    val needKeyText = stringResource(R.string.memory_consolidate_need_key)
    val consolidateFailedText = stringResource(R.string.memory_consolidate_failed)
    val consolidateEmptyText = stringResource(R.string.memory_consolidate_empty)
    val consolidateDoneText = stringResource(R.string.memory_consolidate_done)
    val consolidateUndoneText = stringResource(R.string.memory_consolidate_undone)
    val consolidateConflictText = stringResource(R.string.memory_consolidate_conflict)
    val changedGoalText = stringResource(R.string.memory_stale_changed)
    val staleKeptText = stringResource(R.string.memory_stale_kept_notice)

    fun execute(reindex: Boolean = true, action: suspend () -> Unit) {
        if (busy || consolidating) return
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
        if (busy || consolidating || !state.enabled || currentEntries.size < 2) return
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

    val entries = remember(state.entries) {
        state.entries.sortedWith(compareByDescending<MemoryEntry> { it.pinned }.thenByDescending { it.updatedAt })
    }
    var reviewedAt by remember { mutableStateOf(System.currentTimeMillis()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(entries, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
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
    val filteredEntries = remember(entries, searchQuery, filterKey, staleGoalIds) {
        val q = searchQuery.trim()
        entries.filter { entry ->
            val matchFilter = when (filterKey) {
                "all" -> true
                "pinned" -> entry.pinned
                "stale" -> entry.id in staleGoalIds
                else -> entry.category == filterKey
            }
            val matchQuery = q.isEmpty() ||
                entry.topic.contains(q, ignoreCase = true) ||
                entry.content.contains(q, ignoreCase = true)
            matchFilter && matchQuery
        }
    }
    val visibleStaleGoals = remember(filteredEntries, staleGoalIds) { filteredEntries.filter { it.id in staleGoalIds } }
    val staleDaysById = remember(staleGoals, reviewedAt) {
        staleGoals.associate { it.id to MemoryStaleness.staleDays(it, reviewedAt) }
    }
    val hasPinned = remember(entries) { entries.any { it.pinned } }
    val full = entries.size >= MemoryRules.MAX_ENTRIES
    val writable = ready && !readError && !busy && !consolidating

    fun edit(entry: MemoryEntry?) {
        original = entry
        notice = null
        noticePositive = false
        editing = true
    }

    MemoryJournalFrame(
        modifier = modifier,
        segment = segment,
        onSegmentChange = { segment = it },
        memoryCount = entries.size,
        zineCount = zineState.issues.size,
        canAdd = writable && !full,
        onAdd = { edit(null) },
        canClear = writable && (entries.isNotEmpty() || state.undoOperations.isNotEmpty()),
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
            ZineShelfContent(
                zineState = zineState,
                draftProgress = draftProgress,
                memoryCount = entries.size,
                onOpenIssue = onOpenZineIssue,
                onOpenGenerate = onOpenZineGenerate,
            )
        },
        libraryContent = {
            val listState = rememberLazyListState()
            val filtering = searchQuery.isNotBlank() || filterKey != "all"
            val canConsolidate = writable && state.enabled && entries.size >= 2
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 19.dp, end = 19.dp, bottom = 20.dp),
            ) {
                item(key = "preference", contentType = "preference") {
                    Column(Modifier.fillMaxWidth()) {
                        MemoryPreference(
                            state = state,
                            enabled = writable,
                            onEnabledChange = { enabled -> execute(reindex = false) { store.setEnabled(enabled) } },
                            onWriteModeChange = { mode -> execute(reindex = false) { store.setWriteMode(mode) } },
                            onRemindersEnabledChange = { enabled -> execute(reindex = false) { store.setRemindersEnabled(enabled) } },
                            onBackgroundReminderCloudChange = { enabled -> execute(reindex = false) { store.setBackgroundReminderCloud(enabled) } },
                        )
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
                if (!editing) {
                    notice?.let { msg ->
                        item(key = "notice", contentType = "footnote") {
                            SettingsFootnote(msg, color = if (noticePositive) MaterialTheme.colorScheme.primary else colors.dangerText)
                        }
                    }
                }
                if (!readError && state.lastError.isNotBlank()) {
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
                if (state.consolidationUndoEntries != null) {
                    item(key = "undo_banner", contentType = "banner") {
                        Column(Modifier.fillMaxWidth()) {
                            ConsolidationUndoBanner(
                                enabled = writable,
                                onUndo = {
                                    execute {
                                        val restored = store.undoConsolidation()
                                        if (restored) {
                                            notice = consolidateUndoneText
                                            noticePositive = true
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
                if (visibleStaleGoals.isNotEmpty()) {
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
                if (entries.isNotEmpty()) {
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
                if (ready || entries.isNotEmpty()) {
                    memoryListItems(
                        totalCount = entries.size,
                        entries = filteredEntries,
                        staleDays = staleDaysById,
                        filtering = filtering,
                        enabled = writable,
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
                    )
                }
                if (full) {
                    item(key = "memory_full", contentType = "footnote") {
                        SettingsFootnote(stringResource(R.string.memory_full, MemoryRules.MAX_ENTRIES), color = colors.warningText)
                    }
                }
            }
        },
    )

    // ── 弹窗 ──

    if (editing) {
        MemoryEditorDialog(
            original = original,
            entries = entries,
            busy = busy,
            error = notice,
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
            onApply = {
                consolidationPlan = null
                execute {
                    val applied = store.applyConsolidation(plan)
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

    if (confirmClear) {
        AppConfirmDialog(
            title = stringResource(R.string.memory_clear_title),
            message = stringResource(R.string.memory_clear_body),
            confirmText = stringResource(R.string.memory_clear_confirm),
            destructive = true,
            onDismiss = { confirmClear = false },
            onConfirm = {
                confirmClear = false
                execute { store.clear() }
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
}

@Composable
private fun ConsolidationUndoBanner(
    enabled: Boolean,
    onUndo: () -> Unit,
) {
    val colors = LocalChatColors.current
    Spacer(Modifier.size(10.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .crayonPressable(
                shape = SearchBoxShape,
                background = colors.card,
                onClick = onUndo,
                enabled = enabled,
                shadow = false,
                borderWidth = 1.2.dp,
                borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                seed = 65,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = AppIcons.Refresh,
            contentDescription = null,
            tint = if (enabled) MaterialTheme.colorScheme.primary else colors.placeholder,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = stringResource(R.string.memory_consolidate_undo),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
            color = if (enabled) MaterialTheme.colorScheme.primary else colors.placeholder,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = if (enabled) MaterialTheme.colorScheme.primary else colors.placeholder,
            modifier = Modifier.size(15.dp),
        )
    }
}

@Composable
private fun StaleGoalsBannerCard(
    count: Int,
    reviewing: Boolean,
    showReview: Boolean,
    enabled: Boolean,
    onReview: () -> Unit,
    onArchiveAll: () -> Unit,
) {
    val colors = LocalChatColors.current
    Spacer(Modifier.size(10.dp))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.warning.copy(alpha = 0.10f), SearchBoxShape)
            .crayonBorder(SearchBoxShape, color = colors.warning.copy(alpha = 0.55f), seed = 67)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = AppIcons.Info,
                contentDescription = null,
                tint = colors.warningText,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(R.string.memory_stale_banner_title, count),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = colors.warningText,
            )
        }
        Text(
            text = stringResource(R.string.memory_stale_banner_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (showReview) Text(
                text = stringResource(if (reviewing) R.string.memory_category_all else R.string.memory_stale_action_review),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = colors.warningText,
                modifier = Modifier
                    .crayonPressable(
                        shape = ChipShape,
                        background = colors.card,
                        onClick = onReview,
                        enabled = enabled,
                        shadow = false,
                        borderWidth = 1.dp,
                        borderColor = colors.warning.copy(alpha = 0.55f),
                        seed = 69,
                    )
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                maxLines = 1,
                softWrap = false,
            )
            Text(
                text = stringResource(R.string.memory_stale_action_archive_all),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .crayonPressable(
                        shape = ChipShape,
                        background = colors.warning.copy(alpha = 0.16f),
                        onClick = onArchiveAll,
                        enabled = enabled,
                        shadow = false,
                        borderWidth = 1.dp,
                        borderColor = colors.warning.copy(alpha = 0.55f),
                        seed = 71,
                    )
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun MemoryFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    selectedFilter: String,
    onSelectFilter: (String) -> Unit,
    hasPinned: Boolean,
    hasStaleGoals: Boolean = false,
) {
    val colors = LocalChatColors.current
    var filterMenuOpen by remember { mutableStateOf(false) }
    val filters = buildList {
        add("all" to stringResource(R.string.memory_category_all))
        if (hasPinned || selectedFilter == "pinned") add("pinned" to stringResource(R.string.memory_category_pinned))
        if (hasStaleGoals || selectedFilter == "stale") add("stale" to stringResource(R.string.memory_category_stale))
        add("preference" to stringResource(R.string.memory_category_preference))
        add("profile" to stringResource(R.string.memory_category_profile))
        add("goal" to stringResource(R.string.memory_category_goal))
        add("agreement" to stringResource(R.string.memory_category_agreement))
    }
    val selectedLabel = filters.firstOrNull { it.first == selectedFilter }?.second
        ?: stringResource(R.string.memory_category_all)
    val filteringCategory = selectedFilter != "all"

    Spacer(Modifier.size(10.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .background(colors.fieldBackground, SearchBoxShape)
            .crayonBorder(SearchBoxShape, seed = 23)
            .padding(start = 12.dp, end = 6.dp, top = FieldThickness - 5.dp, bottom = FieldThickness - 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(AppIcons.Search, contentDescription = null, tint = colors.placeholder, modifier = Modifier.size(16.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text(
                    text = stringResource(R.string.memory_search_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.placeholder,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                singleLine = true,
            )
        }
        if (query.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable { onQueryChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Close, contentDescription = stringResource(R.string.action_clear), tint = colors.placeholder, modifier = Modifier.size(14.dp))
            }
        }
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(16.dp)
                .background(colors.outline.copy(alpha = 0.6f)),
        )
        Box {
            Row(
                modifier = Modifier
                    .clip(ChipShape)
                    .background(if (filteringCategory) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent)
                    .clickable(role = Role.DropdownList) { filterMenuOpen = true }
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = selectedLabel,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (filteringCategory) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    color = if (filteringCategory) MaterialTheme.colorScheme.primary else colors.processText,
                    maxLines = 1,
                    softWrap = false,
                )
                Icon(
                    imageVector = AppIcons.ChevronDown,
                    contentDescription = stringResource(R.string.memory_category_filter),
                    tint = if (filteringCategory) MaterialTheme.colorScheme.primary else colors.placeholder,
                    modifier = Modifier.size(14.dp),
                )
            }
            AppMenu(
                expanded = filterMenuOpen,
                onDismissRequest = { filterMenuOpen = false },
                alignEnd = true,
            ) {
                filters.forEach { (key, label) ->
                    AppMenuItem(
                        label = label,
                        selected = selectedFilter == key,
                    ) {
                        filterMenuOpen = false
                        onSelectFilter(key)
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryJournalFrame(
    modifier: Modifier,
    segment: MemorySegment,
    onSegmentChange: (MemorySegment) -> Unit,
    memoryCount: Int,
    zineCount: Int,
    canAdd: Boolean,
    onAdd: () -> Unit,
    canClear: Boolean,
    onClear: () -> Unit,
    onOpenZineSettings: () -> Unit,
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
                    Box {
                        TopBarCircleButton(
                            icon = AppIcons.Add,
                            contentDescription = stringResource(R.string.memory_actions),
                            onClick = {
                                if (canClear) {
                                    menuOpen = true
                                } else if (canAdd) {
                                    onAdd()
                                }
                            },
                            enabled = canAdd || canClear,
                        )
                        AppMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (canAdd) {
                                AppMenuItem(
                                    label = stringResource(R.string.memory_add),
                                    icon = AppIcons.Add,
                                ) {
                                    menuOpen = false
                                    onAdd()
                                }
                            }
                            if (canClear) {
                                if (canAdd) AppMenuDivider()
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
                .padding(horizontal = 19.dp, vertical = 4.dp),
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

@Composable
private fun MemoryPreference(
    state: MemoryState,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onWriteModeChange: (String) -> Unit,
    onRemindersEnabledChange: (Boolean) -> Unit,
    onBackgroundReminderCloudChange: (Boolean) -> Unit,
) {
    val colors = LocalChatColors.current
    val activeWriteMode = state.writeMode.takeIf { it in MemoryWriteMode.ALL } ?: MemoryWriteMode.HYBRID
    SettingsSectionLabel(
        text = stringResource(R.string.memory_group_auto),
        help = stringResource(R.string.memory_intro),
    )
    SettingsCard {
        SettingsSwitchRow(
            icon = AppIcons.TabMemory,
            label = stringResource(R.string.memory_auto),
            hint = stringResource(R.string.memory_auto_hint),
            checked = state.enabled,
            enabled = enabled,
            onCheckedChange = onEnabledChange,
        )
        if (state.enabled) {
            RowDivider(inset = 16.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.memory_mode_label),
                    style = MaterialTheme.typography.titleSmall,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else colors.placeholder,
                )
                val modes = listOf(
                    MemoryWriteMode.HYBRID to stringResource(R.string.memory_mode_hybrid),
                    MemoryWriteMode.AUTO to stringResource(R.string.memory_mode_auto),
                    MemoryWriteMode.READ_ONLY to stringResource(R.string.memory_mode_read_only),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    modes.forEachIndexed { idx, (mode, label) ->
                        val selected = activeWriteMode == mode
                        Box(
                            modifier = Modifier
                                .crayonPressable(
                                    shape = ChipShape,
                                    background = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f) else colors.fieldBackground,
                                    onClick = { if (mode != activeWriteMode) onWriteModeChange(mode) },
                                    enabled = enabled,
                                    shadow = false,
                                    borderWidth = if (selected) 1.4.dp else 1.dp,
                                    borderColor = if (selected) MaterialTheme.colorScheme.primary else colors.crayonLine.copy(alpha = 0.45f),
                                    seed = 49 + idx,
                                )
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                ),
                                color = when {
                                    !enabled -> colors.placeholder
                                    selected -> MaterialTheme.colorScheme.primary
                                    else -> colors.processText
                                },
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                Text(
                    text = stringResource(
                        when (activeWriteMode) {
                            MemoryWriteMode.AUTO -> R.string.memory_mode_auto_hint
                            MemoryWriteMode.READ_ONLY -> R.string.memory_mode_read_only_hint
                            else -> R.string.memory_mode_hybrid_hint
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            RowDivider(inset = 16.dp)
            SettingsSwitchRow(
                icon = AppIcons.Bell,
                label = stringResource(R.string.memory_reminders_toggle),
                hint = stringResource(R.string.memory_reminders_toggle_hint),
                checked = state.remindersEnabled,
                enabled = enabled,
                onCheckedChange = onRemindersEnabledChange,
            )
            if (state.remindersEnabled) {
                RowDivider()
                SettingsSwitchRow(
                    icon = AppIcons.CloudChat,
                    label = stringResource(R.string.memory_reminder_cloud_toggle),
                    hint = stringResource(R.string.memory_reminder_cloud_toggle_hint),
                    checked = state.backgroundReminderCloud,
                    enabled = enabled,
                    onCheckedChange = onBackgroundReminderCloudChange,
                )
            }
        }
    }
}

@Composable
private fun MemoryErrorCard(message: String, action: String, enabled: Boolean = true, onAction: () -> Unit) {
    val colors = LocalChatColors.current
    SettingsCard {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(AppIcons.Info, contentDescription = null, tint = colors.dangerText, modifier = Modifier.size(20.dp))
            Text(message, color = colors.dangerText, style = MaterialTheme.typography.bodyMedium)
        }
        RowDivider(inset = 16.dp)
        SettingsActionRow(action, hint = null, onClick = onAction, enabled = enabled)
    }
}

private fun LazyListScope.memoryListItems(
    totalCount: Int,
    entries: List<MemoryEntry>,
    filtering: Boolean,
    enabled: Boolean,
    canConsolidate: Boolean,
    onConsolidate: () -> Unit,
    onEdit: (MemoryEntry) -> Unit,
    onTogglePin: (MemoryEntry) -> Unit,
    onOpenSource: (conversationId: String, messageId: String?) -> Unit,
    onDelete: (MemoryEntry) -> Unit,
    staleDays: Map<String, Int> = emptyMap(),
    onArchiveStaleGoal: (MemoryEntry) -> Unit = {},
    onKeepStaleGoal: (MemoryEntry) -> Unit = {},
) {
    item(key = "memory_list_header", contentType = "memory_list_header") {
        val colors = LocalChatColors.current
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(Modifier.weight(1f)) {
                SettingsSectionLabel(stringResource(R.string.memory_saved_count, totalCount, MemoryRules.MAX_ENTRIES))
            }
            if (totalCount >= 2) {
                Row(
                    modifier = Modifier
                        .padding(top = 12.dp)
                        .crayonPressable(
                            shape = ChipShape,
                            background = colors.card,
                            onClick = onConsolidate,
                            enabled = canConsolidate,
                            shadow = false,
                            borderWidth = 1.1.dp,
                            borderColor = colors.crayonLine.copy(alpha = 0.5f),
                            seed = 59,
                        )
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = AppIcons.NotePen,
                        contentDescription = null,
                        tint = if (canConsolidate) MaterialTheme.colorScheme.primary else colors.placeholder,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = stringResource(R.string.memory_consolidate),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = if (canConsolidate) MaterialTheme.colorScheme.onSurface else colors.placeholder,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
    when {
        entries.isEmpty() -> {
            item(key = "memory_list_empty", contentType = "memory_list_empty") {
                SettingsCard {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 25.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            AppIcons.TabMemory, contentDescription = null, modifier = Modifier.size(36.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = stringResource(if (filtering) R.string.memory_search_empty else R.string.memory_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
        entries.size == 1 -> {
            val entry = entries[0]
            item(key = entry.id, contentType = "memory_row_single") {
                SettingsCard {
                    MemoryRow(
                        entry = entry,
                        staleDays = staleDays[entry.id],
                        enabled = enabled,
                        onEdit = { onEdit(entry) },
                        onTogglePin = { onTogglePin(entry) },
                        onOpenSource = {
                            if (entry.sourceConversationId.isNotBlank()) {
                                onOpenSource(entry.sourceConversationId, entry.sourceMessageId.takeIf { it.isNotBlank() })
                            }
                        },
                        onDelete = { onDelete(entry) },
                        onArchiveStaleGoal = { onArchiveStaleGoal(entry) },
                        onKeepStaleGoal = { onKeepStaleGoal(entry) },
                    )
                }
            }
        }
        else -> {
            val lastIndex = entries.lastIndex
            itemsIndexed(
                items = entries,
                key = { _, entry -> entry.id },
                contentType = { _, _ -> "memory_row" },
            ) { index, entry ->
                MemoryGroupedCardItem(
                    isFirst = index == 0,
                    isLast = index == lastIndex,
                ) {
                    if (index > 0) RowDivider(inset = 16.dp)
                    MemoryRow(
                        entry = entry,
                        staleDays = staleDays[entry.id],
                        enabled = enabled,
                        onEdit = { onEdit(entry) },
                        onTogglePin = { onTogglePin(entry) },
                        onOpenSource = {
                            if (entry.sourceConversationId.isNotBlank()) {
                                onOpenSource(entry.sourceConversationId, entry.sourceMessageId.takeIf { it.isNotBlank() })
                            }
                        },
                        onDelete = { onDelete(entry) },
                        onArchiveStaleGoal = { onArchiveStaleGoal(entry) },
                        onKeepStaleGoal = { onKeepStaleGoal(entry) },
                    )
                }
            }
        }
    }
}

/**
 * 将原本整张 `SettingsCard` 按条目切片渲染进 `LazyColumn`：
 * 顶项画上圆角与上边、中间项画左右边与右侧硬影、末项画下圆角与下影，视觉等价且支持按需虚拟化。
 */
@Composable
private fun MemoryGroupedCardItem(
    isFirst: Boolean,
    isLast: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalChatColors.current
    val sliceShape: Shape = when {
        isFirst -> MemoryCardTopShape
        isLast -> MemoryCardBottomShape
        else -> RectangleShape
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .memoryCardSliceChrome(
                isFirst = isFirst,
                isLast = isLast,
                sliceShape = sliceShape,
                shadowColor = colors.hardShadow,
                borderColor = colors.crayonLine.copy(alpha = 0.50f),
            )
            .clip(sliceShape)
            .background(colors.card),
        content = content,
    )
}

private fun Modifier.memoryCardSliceChrome(
    isFirst: Boolean,
    isLast: Boolean,
    sliceShape: Shape,
    shadowColor: Color,
    borderColor: Color,
): Modifier = drawWithCache {
    val dx = 3.dp.toPx()
    val dy = 4.dp.toPx()
    val strokeWidth = 1.35.dp.toPx()
    val inset = strokeWidth / 2f + 0.5.dp.toPx()
    val left = inset
    val right = (size.width - inset).coerceAtLeast(inset)
    val ltr = layoutDirection == LayoutDirection.Ltr
    val shadowOutline = if (isFirst || isLast) sliceShape.createOutline(size, layoutDirection, this) else null

    val borderSource = Path().apply {
        if (right > left && size.height > 0f) {
            when {
                isFirst -> {
                    val availW = (right - left) / 2f
                    val availH = (size.height - inset).coerceAtLeast(0f)
                    val tlx = min((if (ltr) 18.dp else 22.dp).toPx(), availW)
                    val tly = min((if (ltr) 22.dp else 16.dp).toPx(), availH)
                    val trx = min((if (ltr) 22.dp else 18.dp).toPx(), availW)
                    val tryR = min((if (ltr) 16.dp else 22.dp).toPx(), availH)
                    moveTo(left, size.height)
                    lineTo(left, inset + tly)
                    if (tlx > 0f && tly > 0f) {
                        arcTo(Rect(left, inset, left + 2f * tlx, inset + 2f * tly), 180f, 90f, false)
                    } else {
                        lineTo(left, inset)
                    }
                    lineTo(right - trx, inset)
                    if (trx > 0f && tryR > 0f) {
                        arcTo(Rect(right - 2f * trx, inset, right, inset + 2f * tryR), 270f, 90f, false)
                    } else {
                        lineTo(right, inset)
                    }
                    lineTo(right, size.height)
                }
                isLast -> {
                    val bottom = (size.height - inset).coerceAtLeast(0f)
                    val availW = (right - left) / 2f
                    val blx = min((if (ltr) 24.dp else 16.dp).toPx(), availW)
                    val bly = min((if (ltr) 18.dp else 24.dp).toPx(), bottom)
                    val brx = min((if (ltr) 16.dp else 24.dp).toPx(), availW)
                    val bry = min((if (ltr) 24.dp else 18.dp).toPx(), bottom)
                    moveTo(left, 0f)
                    lineTo(left, bottom - bly)
                    if (blx > 0f && bly > 0f) {
                        arcTo(Rect(left, bottom - 2f * bly, left + 2f * blx, bottom), 180f, -90f, false)
                    } else {
                        lineTo(left, bottom)
                    }
                    lineTo(right - brx, bottom)
                    if (brx > 0f && bry > 0f) {
                        arcTo(Rect(right - 2f * brx, bottom - 2f * bry, right, bottom), 90f, -90f, false)
                    } else {
                        lineTo(right, bottom)
                    }
                    lineTo(right, 0f)
                }
                else -> {
                    moveTo(left, 0f)
                    lineTo(left, size.height)
                    moveTo(right, 0f)
                    lineTo(right, size.height)
                }
            }
        }
    }
    val jitteredBorder = jitterContours(
        source = borderSource,
        step = 3.dp.toPx(),
        amplitude = 1.1.dp.toPx(),
        frequency = 1f / 22.dp.toPx(),
        seed = 7,
        pinEnds = true,
    ).toJitteredPath()
    val borderStroke = Stroke(width = strokeWidth, cap = StrokeCap.Butt, join = StrokeJoin.Round)

    onDrawWithContent {
        when {
            isFirst -> {
                if (shadowOutline != null) {
                    clipRect(left = 0f, top = 0f, right = size.width + dx, bottom = size.height) {
                        translate(dx, dy) { drawOutline(shadowOutline, shadowColor) }
                    }
                }
            }
            isLast -> {
                drawRect(shadowColor, topLeft = Offset(size.width, 0f), size = Size(dx, dy))
                if (shadowOutline != null) {
                    translate(dx, dy) { drawOutline(shadowOutline, shadowColor) }
                }
            }
            else -> {
                drawRect(shadowColor, topLeft = Offset(size.width, 0f), size = Size(dx, size.height))
            }
        }
        drawContent()
        drawPath(jitteredBorder, color = borderColor, style = borderStroke)
    }
}

@Composable
private fun categoryLabel(category: String): String = when (category) {
    "preference" -> stringResource(R.string.memory_category_preference)
    "profile" -> stringResource(R.string.memory_category_profile)
    "goal" -> stringResource(R.string.memory_category_goal)
    "agreement" -> stringResource(R.string.memory_category_agreement)
    else -> ""
}

@Composable
private fun originLabel(origin: String): String = when (origin) {
    MemoryOrigin.MODEL_CHAT -> stringResource(R.string.memory_origin_model_chat)
    MemoryOrigin.MODEL_SUGGEST -> stringResource(R.string.memory_origin_model_suggest)
    MemoryOrigin.VOICE -> stringResource(R.string.memory_origin_voice)
    MemoryOrigin.MANUAL -> stringResource(R.string.memory_origin_manual)
    else -> ""
}

/** 一条记忆：话题/分类标签 + 正文（最多三行）+ 更新时间/来源跳转；整行点开编辑，右侧置顶与删除。 */
@Composable
private fun MemoryRow(
    entry: MemoryEntry,
    staleDays: Int? = null,
    enabled: Boolean,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onOpenSource: () -> Unit,
    onDelete: () -> Unit,
    onArchiveStaleGoal: () -> Unit = {},
    onKeepStaleGoal: () -> Unit = {},
) {
    val colors = LocalChatColors.current
    val updated = remember(entry.updatedAt) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(entry.updatedAt))
    }
    val catLabel = categoryLabel(entry.category)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onEdit)
            .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (entry.topic.isNotBlank() || catLabel.isNotBlank() || entry.pinned) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (entry.pinned) {
                        Icon(
                            imageVector = AppIcons.Pin,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                    if (entry.topic.isNotBlank()) {
                        Text(
                            text = entry.topic,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (catLabel.isNotBlank()) {
                        Text(
                            text = catLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), ChipShape)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                }
            }
            Text(
                text = entry.content,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.memory_updated_at, updated),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
                val originText = originLabel(entry.origin)
                if (originText.isNotBlank()) {
                    Text(
                        text = originText,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = colors.processText,
                        modifier = Modifier
                            .background(colors.fieldBackground, ChipShape)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                entry.remindAt?.let { targetMs ->
                    val pending = MemoryReminderTime.isPendingReminder(entry)
                    val label = MemoryReminderTime.formatLabel(targetMs)
                    Text(
                        text = if (pending) {
                            stringResource(R.string.memory_remind_badge, label)
                        } else {
                            stringResource(R.string.memory_reminded_badge, label)
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = if (pending) MaterialTheme.colorScheme.primary else colors.processText,
                        modifier = Modifier
                            .background(
                                if (pending) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else colors.fieldBackground,
                                ChipShape,
                            )
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (staleDays != null) {
                    Text(
                        text = stringResource(R.string.memory_stale_badge, staleDays),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = colors.warningText,
                        modifier = Modifier
                            .background(colors.warning.copy(alpha = 0.16f), ChipShape)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (entry.sourceConversationId.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .clip(ChipShape)
                            .clickable(enabled = enabled, onClick = onOpenSource)
                            .padding(horizontal = 2.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.memory_open_source),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Icon(
                            imageVector = AppIcons.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
            }
            if (staleDays != null) {
                FlowRow(
                    modifier = Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.memory_stale_action_archive),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = colors.warningText,
                        modifier = Modifier
                            .crayonPressable(
                                shape = ChipShape,
                                background = colors.warning.copy(alpha = 0.14f),
                                onClick = onArchiveStaleGoal,
                                enabled = enabled,
                                shadow = false,
                                borderWidth = 1.dp,
                                borderColor = colors.warning.copy(alpha = 0.55f),
                                seed = 73,
                            )
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        text = stringResource(R.string.memory_stale_action_keep),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .crayonPressable(
                                shape = ChipShape,
                                background = colors.fieldBackground,
                                onClick = onKeepStaleGoal,
                                enabled = enabled,
                                shadow = false,
                                borderWidth = 1.dp,
                                borderColor = colors.crayonLine.copy(alpha = 0.45f),
                                seed = 75,
                            )
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        IconCircleButton(
            icon = if (entry.pinned) AppIcons.Pin else AppIcons.PinOff,
            contentDescription = stringResource(if (entry.pinned) R.string.memory_unpin_action else R.string.memory_pin_action),
            onClick = onTogglePin,
            modifier = Modifier.minimumInteractiveComponentSize(),
            size = 32.dp,
            iconSize = 15.dp,
            enabled = enabled,
            tint = when {
                !enabled -> colors.placeholder
                entry.pinned -> MaterialTheme.colorScheme.primary
                else -> colors.processText
            },
        )
        IconCircleButton(
            icon = AppIcons.Trash,
            contentDescription = stringResource(R.string.memory_delete_action),
            onClick = onDelete,
            modifier = Modifier.minimumInteractiveComponentSize(),
            size = 32.dp,
            iconSize = 15.dp,
            enabled = enabled,
            tint = if (enabled) colors.processText else colors.placeholder,
        )
    }
}

/**
 * 新增 / 编辑一条记忆（含话题、分类、正文）。
 *
 * 置顶由列表外侧操作；底部不放取消 / 保存按钮，点击窗外或返回时若有改动再弹小窗询问是否保存。
 */
@Composable
private fun MemoryEditorDialog(
    original: MemoryEntry?,
    entries: List<MemoryEntry>,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (content: String, topic: String, category: String, remindAt: Long?) -> Unit,
) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    val initialContent = original?.content.orEmpty()
    var field by remember { mutableStateOf(TextFieldValue(initialContent, TextRange(initialContent.length))) }
    var topic by remember { mutableStateOf(original?.topic.orEmpty()) }
    var category by remember { mutableStateOf(original?.category.orEmpty()) }
    var remindAt by remember { mutableStateOf(original?.remindAt) }
    var confirmExit by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }

    val text = field.text
    val trimmed = text.trim()
    val trimmedTopic = topic.trim()
    val duplicate = trimmed.isNotEmpty() && entries.any {
        it.id != original?.id && MemoryRules.key(it.content) == MemoryRules.key(trimmed)
    }
    val changed = if (original == null) {
        trimmed.isNotEmpty() || trimmedTopic.isNotEmpty() || category.isNotEmpty() || remindAt != null
    } else {
        trimmed != original.content || trimmedTopic != original.topic || category != original.category || remindAt != original.remindAt
    }
    val canSave = !busy && trimmed.isNotEmpty() && !duplicate && changed

    fun requestClose() {
        if (busy) return
        if (!changed) {
            onDismiss()
        } else {
            confirmExit = true
        }
    }

    JournalDialog(
        onDismissRequest = ::requestClose,
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        LaunchedEffect(original == null) {
            if (original == null) {
                withFrameNanos { }
                runCatching { focus.requestFocus() }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = stringResource(if (original == null) R.string.memory_add else R.string.memory_edit),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.size(12.dp))

            Text(
                text = stringResource(R.string.memory_topic_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(4.dp))
            FieldBox {
                BasicTextField(
                    value = topic,
                    onValueChange = { next -> topic = next.take(MemoryRules.MAX_TOPIC_LENGTH) },
                    enabled = !busy,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { inner ->
                        Box {
                            if (topic.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.memory_topic_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            inner()
                        }
                    },
                )
            }

            Spacer(Modifier.size(10.dp))

            Text(
                text = stringResource(R.string.memory_category_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("preference", "profile", "goal", "agreement").forEachIndexed { idx, cat ->
                    val selected = category == cat
                    Box(
                        modifier = Modifier
                            .crayonPressable(
                                shape = ChipShape,
                                background = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else colors.fieldBackground,
                                onClick = { category = if (selected) "" else cat },
                                shadow = false,
                                borderWidth = if (selected) 1.4.dp else 1.dp,
                                borderColor = if (selected) MaterialTheme.colorScheme.primary else colors.crayonLine.copy(alpha = 0.4f),
                                seed = 41 + idx,
                            )
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = categoryLabel(cat),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            ),
                            color = if (selected) MaterialTheme.colorScheme.primary else colors.processText,
                        )
                    }
                }
            }

            Spacer(Modifier.size(10.dp))

            FieldBox {
                BasicTextField(
                    value = field,
                    onValueChange = { next ->
                        field = if (next.text.length <= MemoryRules.MAX_LENGTH) {
                            next
                        } else {
                            val cut = next.text.take(MemoryRules.MAX_LENGTH)
                            TextFieldValue(cut, TextRange(cut.length))
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp, max = 200.dp)
                        .focusRequester(focus),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { inner ->
                        Box {
                            if (text.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.memory_field_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            inner()
                        }
                    },
                )
            }

            Spacer(Modifier.size(6.dp))

            Text(
                text = if (duplicate) {
                    stringResource(R.string.memory_duplicate)
                } else {
                    stringResource(R.string.memory_char_count, text.length, MemoryRules.MAX_LENGTH)
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (duplicate) colors.dangerText else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth(),
            )

            val savedEvidence = original?.evidence.orEmpty()
            if (savedEvidence.isNotBlank()) {
                Spacer(Modifier.size(8.dp))
                Text(
                    text = stringResource(R.string.memory_suggest_evidence, savedEvidence),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.processText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.fieldBackground, ChipShape)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                )
            }

            // ── 带时间感的主动轻触达（可选提醒时刻）──────────────
            Spacer(Modifier.size(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.memory_remind_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                remindAt?.let { ms ->
                    Text(
                        text = MemoryReminderTime.formatLabel(ms),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(Modifier.size(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                fun atNineIn(days: Long): Long {
                    val zone = ZoneId.systemDefault()
                    return LocalDate.now(zone).plusDays(days).atTime(LocalTime.of(9, 0)).atZone(zone).toInstant().toEpochMilli()
                }
                fun openCustomPicker() {
                    val zone = ZoneId.systemDefault()
                    val base = remindAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime() }
                        ?: LocalDateTime.now(zone).plusDays(1).withHour(9).withMinute(0)
                    DatePickerDialog(
                        context,
                        { _, year, month, dayOfMonth ->
                            TimePickerDialog(
                                context,
                                { _, hour, minute ->
                                    remindAt = LocalDateTime.of(year, month + 1, dayOfMonth, hour, minute)
                                        .atZone(zone).toInstant().toEpochMilli()
                                },
                                base.hour,
                                base.minute,
                                true,
                            ).show()
                        },
                        base.year,
                        base.monthValue - 1,
                        base.dayOfMonth,
                    ).show()
                }

                listOf(
                    stringResource(R.string.memory_remind_tomorrow) to { remindAt = atNineIn(1) },
                    stringResource(R.string.memory_remind_3days) to { remindAt = atNineIn(3) },
                    stringResource(R.string.memory_remind_pick) to { openCustomPicker() },
                ).forEachIndexed { idx, (label, action) ->
                    Box(
                        modifier = Modifier
                            .crayonPressable(
                                shape = ChipShape,
                                background = colors.fieldBackground,
                                onClick = action,
                                enabled = !busy,
                                shadow = false,
                                borderWidth = 1.dp,
                                borderColor = colors.crayonLine.copy(alpha = 0.4f),
                                seed = 61 + idx,
                            )
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.processText,
                        )
                    }
                }
                if (remindAt != null) {
                    Box(
                        modifier = Modifier
                            .crayonPressable(
                                shape = ChipShape,
                                background = colors.fieldBackground,
                                onClick = { remindAt = null },
                                enabled = !busy,
                                shadow = false,
                                borderWidth = 1.dp,
                                borderColor = colors.dangerText.copy(alpha = 0.4f),
                                seed = 68,
                            )
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.action_clear),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.dangerText,
                        )
                    }
                }
            }

            if (error != null) {
                Spacer(Modifier.size(6.dp))
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.dangerText,
                )
            }
        }
    }

    if (confirmExit) {
        JournalDialog(
            onDismissRequest = { if (!busy) confirmExit = false },
            properties = DialogProperties(decorFitsSystemWindows = false),
        ) {
            Text(
                text = stringResource(
                    when {
                        !canSave -> R.string.memory_cannot_save_title
                        original == null -> R.string.memory_save_new_title
                        else -> R.string.memory_save_edit_title
                    },
                ),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (!canSave) {
                Text(
                    text = stringResource(if (duplicate) R.string.memory_duplicate else R.string.memory_content_empty_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                JournalDialogAction(
                    text = stringResource(R.string.memory_discard),
                    enabled = !busy,
                    onClick = {
                        confirmExit = false
                        onDismiss()
                    },
                )
                if (canSave) {
                    JournalDialogAction(
                        text = stringResource(R.string.action_save),
                        primary = true,
                        enabled = !busy,
                        onClick = {
                            confirmExit = false
                            onSave(trimmed, trimmedTopic, category, remindAt)
                        },
                    )
                } else {
                    JournalDialogAction(
                        text = stringResource(R.string.memory_continue_edit),
                        primary = true,
                        enabled = !busy,
                        onClick = { confirmExit = false },
                    )
                }
            }
        }
    }
}

@Composable
private fun MemoryConsolidationDialog(
    plan: MemoryConsolidation.Plan,
    originalCount: Int,
    busy: Boolean,
    onDismiss: () -> Unit,
    onApply: () -> Unit,
) {
    val colors = LocalChatColors.current
    JournalDialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Text(
            text = stringResource(R.string.memory_consolidate_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = stringResource(R.string.memory_consolidate_summary, plan.resultingEntries.size, originalCount),
            style = MaterialTheme.typography.bodySmall,
            color = colors.processText,
        )
        Spacer(Modifier.size(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 340.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            plan.changes.forEach { change ->
                val badge = when (change.kind) {
                    MemoryConsolidation.Kind.MERGE -> stringResource(R.string.memory_consolidate_merge)
                    MemoryConsolidation.Kind.REFINE -> stringResource(R.string.memory_consolidate_refine)
                    MemoryConsolidation.Kind.DROP -> stringResource(R.string.memory_consolidate_drop)
                }
                val accent = if (change.kind == MemoryConsolidation.Kind.DROP) colors.dangerText else MaterialTheme.colorScheme.primary
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.fieldBackground, ChipShape)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = accent,
                            modifier = Modifier
                                .background(accent.copy(alpha = 0.14f), ChipShape)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                        Text(
                            text = change.topic,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    change.beforeSummaries.forEach { prev ->
                        Text(
                            text = "- $prev",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.processText,
                        )
                    }
                    if (change.afterContent.isNotBlank()) {
                        Text(
                            text = "→ ${change.afterContent}",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    if (change.reason.isNotBlank()) {
                        Text(
                            text = change.reason,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.size(14.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            JournalDialogAction(stringResource(R.string.action_cancel), onDismiss, enabled = !busy)
            JournalDialogAction(
                stringResource(R.string.memory_consolidate_apply),
                onApply,
                primary = true,
                enabled = !busy,
            )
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
            zineCount = 0,
            canAdd = true,
            onAdd = {},
            canClear = true,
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
