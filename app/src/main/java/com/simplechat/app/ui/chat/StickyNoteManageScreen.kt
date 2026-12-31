package com.simplechat.app.ui.chat

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.userMessage
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteStatus
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.settings.SettingsTopBar
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 便签板全屏管理页（`… → 便签板` 入口进入）：
 * - 手账纸面 `.paper()` 全屏容器 + `SettingsTopBar`（返回 / 数量 / `+` 新建）；
 * - 3 段切换：`进行中 / 已完成 / 回收站`；
 * - 卡片支持完成切换、点正文编辑、1 键锁定/解锁、移入回收站（已锁定二次确认）、回收站倒计时恢复与彻底删除。
 */
@Composable
fun StickyNoteManageScreen(
    notes: List<StickyNote>,
    onBack: () -> Unit,
    onCreateNote: suspend (content: String, colorIndex: Int, dueAt: Long?, locked: Boolean) -> Unit,
    onUpdateNote: suspend (id: String, content: String, colorIndex: Int, dueAt: Long?, locked: Boolean) -> Unit,
    onToggleDone: (String) -> Unit,
    onToggleLocked: (String) -> Unit,
    onSoftDelete: (String) -> Unit,
    onRestoreNote: (String) -> Unit,
    onPurgeNote: (String) -> Unit,
    onEmptyRecycleBin: () -> Unit,
    onClearDoneNotes: () -> Unit,
    modifier: Modifier = Modifier,
    initialFocusNoteId: String? = null,
    initialOpenNewEditor: Boolean = false,
    maxLiveNotes: Int = STICKY_NOTE_MAX_LIVE_COUNT,
    nowMillis: Long = System.currentTimeMillis(),
    remindersEnabled: Boolean = true,
    onToggleRemindersEnabled: (suspend (Boolean) -> Unit)? = null,
    guidesReady: Boolean = false,
) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current

    BackHandler(onBack = onBack)

    val notifications = rememberStickyNoteNotificationPermission()
    val scope = rememberCoroutineScope()
    val enabledMessage = stringResource(R.string.sticky_reminder_toggle_on_toast)
    val disabledMessage = stringResource(R.string.sticky_reminder_toggle_off_toast)
    var savingReminderSetting by remember { mutableStateOf(false) }
    fun toggleReminders(enabled: Boolean) {
        val save = onToggleRemindersEnabled ?: return
        if (savingReminderSetting) return
        savingReminderSetting = true
        scope.launch {
            try {
                save(enabled)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Toast.makeText(context, error.userMessage(), Toast.LENGTH_LONG).show()
                return@launch
            } finally {
                savingReminderSetting = false
            }
            Toast.makeText(context, if (enabled) enabledMessage else disabledMessage, Toast.LENGTH_SHORT).show()
            if (enabled) notifications.promptIfNeeded()
        }
    }

    var selectedTab by rememberSaveable { mutableStateOf(StickyManageTab.ACTIVE) }
    var editorOpen by remember { mutableStateOf(false) }
    var editingNote by remember { mutableStateOf<StickyNote?>(null) }
    var confirmLockedDeleteTarget by remember { mutableStateOf<StickyNote?>(null) }
    var confirmPurgeTarget by remember { mutableStateOf<StickyNote?>(null) }
    var confirmEmptyBin by remember { mutableStateOf(false) }
    var confirmClearDone by remember { mutableStateOf(false) }

    val manualEntry = guidesReady && initialFocusNoteId == null && !initialOpenNewEditor
    ChatPageGuide(TourChapter.NOTES, ready = manualEntry && !editorOpen && confirmLockedDeleteTarget == null &&
        confirmPurgeTarget == null && !confirmEmptyBin && !confirmClearDone)
    var initialFocusHandled by remember(initialFocusNoteId, initialOpenNewEditor) { mutableStateOf(false) }
    LaunchedEffect(initialFocusNoteId, initialOpenNewEditor, notes) {
        if (initialFocusHandled) return@LaunchedEffect
        if (initialFocusNoteId != null) {
            val found = notes.firstOrNull { it.id == initialFocusNoteId } ?: return@LaunchedEffect
            initialFocusHandled = true
            selectedTab = when (found.status) {
                StickyNoteStatus.ACTIVE -> StickyManageTab.ACTIVE
                StickyNoteStatus.DONE -> StickyManageTab.DONE
                StickyNoteStatus.DELETED -> StickyManageTab.BIN
            }
            if (found.status != StickyNoteStatus.DELETED) {
                editingNote = found
                editorOpen = true
            }
        } else if (initialOpenNewEditor) {
            initialFocusHandled = true
            editingNote = null
            editorOpen = true
        }
    }

    val activeNotes = remember(notes, nowMillis) {
        filterNotesForManageTab(notes, StickyManageTab.ACTIVE, nowMillis)
    }
    val doneNotes = remember(notes, nowMillis) {
        filterNotesForManageTab(notes, StickyManageTab.DONE, nowMillis)
    }
    val binNotes = remember(notes, nowMillis) {
        filterNotesForManageTab(notes, StickyManageTab.BIN, nowMillis)
    }

    val liveCount = activeNotes.size + doneNotes.size
    val hasActiveDueNotes = remember(activeNotes) { activeNotes.any { it.dueAt != null } }
    val unlockedDoneCount = remember(doneNotes) { countUnlockedDoneStickyNotes(doneNotes) }
    val currentList = when (selectedTab) {
        StickyManageTab.ACTIVE -> activeNotes
        StickyManageTab.DONE -> doneNotes
        StickyManageTab.BIN -> binNotes
    }

    val tabActiveLabel = stringResource(R.string.sticky_manage_tab_active, activeNotes.size)
    val tabDoneLabel = stringResource(R.string.sticky_manage_tab_done, doneNotes.size)
    val tabBinLabel = stringResource(R.string.sticky_manage_tab_bin, binNotes.size)

    Column(
        modifier = modifier
            .fillMaxSize()
            .paper()
            .pointerInput(Unit) { detectTapGestures { } }
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SettingsTopBar(
            title = stringResource(R.string.sticky_board_title),
            onBack = onBack,
            action = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.sticky_manage_count, liveCount, maxLiveNotes),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (liveCount >= maxLiveNotes) colors.warningText else colors.processText,
                        modifier = Modifier
                            .background(colors.fieldBackground, SketchShapes.Small)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    if (onToggleRemindersEnabled != null) {
                        TopBarCircleButton(
                            icon = if (remindersEnabled) AppIcons.Bell else AppIcons.BellOff,
                            contentDescription = stringResource(
                                if (remindersEnabled) R.string.sticky_reminder_toggle_on_desc
                                else R.string.sticky_reminder_toggle_off_desc,
                            ),
                            seed = 17,
                            enabled = !savingReminderSetting,
                            onClick = { toggleReminders(!remindersEnabled) },
                        )
                    }
                    TopBarCircleButton(
                        icon = AppIcons.Add,
                        modifier = Modifier.guideAnchor(GuideTarget.NoteAdd),
                        contentDescription = stringResource(R.string.sticky_board_new),
                        enabled = liveCount < maxLiveNotes,
                        seed = 19,
                        onClick = {
                            editingNote = null
                            editorOpen = true
                        },
                    )
                }
            },
        )

        Column(
            modifier = Modifier
                .widthIn(max = Space.ContentMaxWidth)
                .fillMaxWidth()
                .weight(1f),
        ) {
            SegmentedSwitch(
                options = listOf(StickyManageTab.ACTIVE, StickyManageTab.DONE, StickyManageTab.BIN),
                selected = selectedTab,
                onSelect = { selectedTab = it },
                label = { tab ->
                    when (tab) {
                        StickyManageTab.ACTIVE -> tabActiveLabel
                        StickyManageTab.DONE -> tabDoneLabel
                        StickyManageTab.BIN -> tabBinLabel
                    }
                },
                modifier = Modifier.padding(horizontal = Space.Screen, vertical = 8.dp).guideAnchor(GuideTarget.NoteTabs),
            )

            // ── 分组辅助操作条 ────────────────────────────────
            if (selectedTab == StickyManageTab.ACTIVE && hasActiveDueNotes && !remindersEnabled && onToggleRemindersEnabled != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Space.Screen, vertical = 4.dp)
                        .background(colors.fieldBackground, SketchShapes.Small)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = AppIcons.BellOff,
                        contentDescription = null,
                        tint = colors.processText,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = stringResource(R.string.sticky_reminder_off_banner),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.processText,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(R.string.sticky_reminder_off_banner_action),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(SketchShapes.Small)
                            .clickable(enabled = !savingReminderSetting, role = Role.Button) { toggleReminders(true) }
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                }
            } else if (selectedTab == StickyManageTab.ACTIVE && hasActiveDueNotes && remindersEnabled && !notifications.allowed) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Space.Screen, vertical = 4.dp)
                        .background(colors.warning.copy(alpha = 0.12f), SketchShapes.Small)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = AppIcons.Bell,
                        contentDescription = null,
                        tint = colors.warningText,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = stringResource(R.string.sticky_reminder_notifications_banner),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.warningText,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(R.string.sticky_reminder_notifications_banner_action),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.warningText,
                        modifier = Modifier
                            .clip(SketchShapes.Small)
                            .clickable(role = Role.Button, onClick = notifications.openSettings)
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                }
            }

            if (liveCount >= maxLiveNotes && (selectedTab == StickyManageTab.ACTIVE || selectedTab == StickyManageTab.BIN)) {
                Text(
                    text = stringResource(R.string.sticky_manage_full_hint, maxLiveNotes),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.warningText,
                    modifier = Modifier.padding(horizontal = Space.Screen + 2.dp, vertical = 2.dp),
                )
            }

            if (selectedTab == StickyManageTab.DONE && unlockedDoneCount > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Space.Screen, vertical = 4.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.sticky_manage_clear_done),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = colors.sayText,
                        modifier = Modifier
                            .clip(SketchShapes.Small)
                            .clickable(role = Role.Button) { confirmClearDone = true }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            if (selectedTab == StickyManageTab.BIN) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Space.Screen, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.sticky_manage_bin_retention, STICKY_NOTE_RECYCLE_RETENTION_DAYS),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.processText,
                        modifier = Modifier.weight(1f),
                    )
                    if (binNotes.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.sticky_manage_empty_bin),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.dangerText,
                            modifier = Modifier
                                .clip(SketchShapes.Small)
                                .clickable(role = Role.Button) { confirmEmptyBin = true }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            // ── 便签列表 ──────────────────────────────────────
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(
                    start = Space.Screen,
                    end = Space.Screen,
                    top = 8.dp,
                    bottom = 28.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (currentList.isEmpty()) {
                    item(key = "manage_empty_${selectedTab.name}") {
                        StickyManageEmptyCard(tab = selectedTab)
                    }
                } else if (selectedTab == StickyManageTab.BIN) {
                    items(currentList, key = { it.id }) { note ->
                        StickyRecycleBinCard(
                            note = note,
                            dark = dark,
                            nowMillis = nowMillis,
                            canRestore = liveCount < maxLiveNotes,
                            onRestore = { onRestoreNote(note.id) },
                            onPurge = { confirmPurgeTarget = note },
                        )
                    }
                } else {
                    items(currentList, key = { it.id }) { note ->
                        StickyManageLiveCard(
                            note = note,
                            dark = dark,
                            nowMillis = nowMillis,
                            onToggleDone = { onToggleDone(note.id) },
                            onEdit = {
                                editingNote = note
                                editorOpen = true
                            },
                            onToggleLocked = { onToggleLocked(note.id) },
                            onRequestDelete = {
                                if (note.locked) {
                                    confirmLockedDeleteTarget = note
                                } else {
                                    onSoftDelete(note.id)
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    // ── 新建 / 编辑弹窗 ────────────────────────────────────────
    if (editorOpen) {
        val target = editingNote
        StickyNoteEditorDialog(
            guideReady = manualEntry,
            initial = target,
            defaultColorIndex = Math.floorMod(liveCount, STICKY_NOTE_COLOR_COUNT),
            onDismiss = {
                editorOpen = false
                editingNote = null
            },
            onSave = { content, colorIndex, dueAt, locked ->
                if (target == null) {
                    onCreateNote(content, colorIndex, dueAt, locked)
                } else {
                    onUpdateNote(target.id, content, colorIndex, dueAt, locked)
                }
                editorOpen = false
                editingNote = null
                if (remindersEnabled && startsStickyReminder(target, target?.status ?: StickyNoteStatus.ACTIVE, dueAt)) {
                    notifications.promptIfNeeded()
                }
            },
        )
    }

    // ── 已锁定便签移入回收站二次确认 ──────────────────────────
    confirmLockedDeleteTarget?.let { target ->
        AppConfirmDialog(
            title = stringResource(R.string.sticky_manage_locked_delete_title),
            message = stringResource(R.string.sticky_manage_locked_delete_body),
            confirmText = stringResource(R.string.sticky_manage_move_to_bin),
            destructive = true,
            icon = AppIcons.Lock,
            onDismiss = { confirmLockedDeleteTarget = null },
            onConfirm = {
                val id = target.id
                confirmLockedDeleteTarget = null
                onSoftDelete(id)
            },
        )
    }

    // ── 回收站单条彻底删除确认 ────────────────────────────────
    confirmPurgeTarget?.let { target ->
        AppConfirmDialog(
            title = stringResource(R.string.sticky_manage_purge_title),
            message = stringResource(R.string.sticky_manage_purge_body),
            confirmText = stringResource(R.string.sticky_manage_purge),
            destructive = true,
            icon = AppIcons.Trash,
            onDismiss = { confirmPurgeTarget = null },
            onConfirm = {
                val id = target.id
                confirmPurgeTarget = null
                onPurgeNote(id)
            },
        )
    }

    // ── 清空回收站确认 ────────────────────────────────────────
    if (confirmEmptyBin) {
        AppConfirmDialog(
            title = stringResource(R.string.sticky_manage_empty_bin_title),
            message = stringResource(R.string.sticky_manage_empty_bin_body, binNotes.size),
            confirmText = stringResource(R.string.sticky_manage_empty_bin),
            destructive = true,
            icon = AppIcons.Trash,
            onDismiss = { confirmEmptyBin = false },
            onConfirm = {
                confirmEmptyBin = false
                onEmptyRecycleBin()
            },
        )
    }

    // ── 清理已完成确认 ────────────────────────────────────────
    if (confirmClearDone) {
        AppConfirmDialog(
            title = stringResource(R.string.sticky_manage_clear_done_title),
            message = stringResource(R.string.sticky_manage_clear_done_body, unlockedDoneCount),
            confirmText = stringResource(R.string.sticky_manage_clear_done),
            destructive = false,
            icon = AppIcons.Trash,
            onDismiss = { confirmClearDone = false },
            onConfirm = {
                confirmClearDone = false
                onClearDoneNotes()
            },
        )
    }
}
