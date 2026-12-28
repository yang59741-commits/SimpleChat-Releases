package com.simplechat.app.memory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Rect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.simplechat.app.db.ZineMessageRow
import com.simplechat.app.media.DoubaoRealtimeProtocol
import com.simplechat.app.zine.ZineCompiler
import com.simplechat.app.zine.ZineDraftSnapshot
import com.simplechat.app.zine.ZineShelfContent
import com.simplechat.app.zine.ZineState
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun MemoryScreenActions.MemoryZineShelf(
    zineState: ZineState,
    memoryCount: Int,
    memoryAvailable: Boolean,
    onOpenZineIssue: (issueId: String) -> Unit = {},
    onOpenZineGenerate: () -> Unit = {},
    onOpenSample: () -> Unit = {},
    onPreviewDraft: () -> Unit = {},
    onOpenIssueAt: ((String, Rect) -> Unit)? = null,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val zineStore = container.zineStore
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
    val confirmed = queriedWeekMessages != null && ui.ready && !ui.readError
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
        memoryCount = memoryCount,
        medReminderEnabled = medState.enabled,
        onOpenIssue = onOpenZineIssue,
        onOpenIssueAt = onOpenIssueAt,
        onOpenGenerate = onOpenZineGenerate,
        onOpenSample = onOpenSample,
        onPreviewDraft = onPreviewDraft,
    )
}
