package com.simplechat.app.memory

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.CrayonSheet

@Composable
internal fun MemoryScreenActions.MemoryDialogs(
    rows: MemoryLibraryRows,
    requestNotifications: () -> Unit,
): Unit = with(ui) {
    val context = LocalContext.current
    val entries = rows.entries
    val warehouseEntries = rows.warehouseEntries
    val writable = rows.writable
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
                            requestNotifications()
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
            onUndo = this@MemoryDialogs::undoThrough,
        )
    }
}
