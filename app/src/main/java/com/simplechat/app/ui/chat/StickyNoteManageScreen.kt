package com.simplechat.app.ui.chat

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.simplechat.app.R
import com.simplechat.app.data.userMessage
import com.simplechat.app.medication.MedicationReminder
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteReminderScheduler
import com.simplechat.app.notes.StickyNoteStatus
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppSwitch
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonFill
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.dashedBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.performToggle
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.settings.FieldBox
import com.simplechat.app.ui.settings.SettingsTopBar
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class StickyManageTab { ACTIVE, DONE, BIN }

private const val MILLIS_PER_DAY = 86_400_000L

private val ManageChipShape = SketchShape(
    topLeft = 9.dp to 10.dp,
    topRight = 10.dp to 9.dp,
    bottomRight = 9.dp to 10.dp,
    bottomLeft = 10.dp to 9.dp,
)

internal fun countLiveStickyNotes(notes: List<StickyNote>): Int =
    notes.count { it.status != StickyNoteStatus.DELETED }

internal fun countUnlockedDoneStickyNotes(notes: List<StickyNote>): Int =
    notes.count { it.status == StickyNoteStatus.DONE && !it.locked }

internal fun filterNotesForManageTab(
    notes: List<StickyNote>,
    tab: StickyManageTab,
    nowMillis: Long = System.currentTimeMillis(),
): List<StickyNote> = when (tab) {
    StickyManageTab.ACTIVE -> sortActiveStickyNotes(
        notes.filter { it.status == StickyNoteStatus.ACTIVE },
        nowMillis = nowMillis,
    )
    StickyManageTab.DONE -> notes
        .filter { it.status == StickyNoteStatus.DONE }
        .sortedWith(
            compareByDescending<StickyNote> { it.updatedAt }
                .thenByDescending { it.createdAt }
                .thenBy { it.id },
        )
    StickyManageTab.BIN -> notes
        .filter { it.status == StickyNoteStatus.DELETED }
        .sortedWith(
            compareByDescending<StickyNote> { it.deletedAt ?: 0L }
                .thenByDescending { it.updatedAt }
                .thenBy { it.id },
        )
}

/**
 * 计算回收站便签距离自动清理的剩余天数（向上取整，范围 `[0, retentionDays]`）。
 */
internal fun recycleBinRemainingDays(
    deletedAt: Long?,
    nowMillis: Long = System.currentTimeMillis(),
    retentionDays: Int = STICKY_NOTE_RECYCLE_RETENTION_DAYS,
): Int {
    if (retentionDays <= 0) return 0
    if (deletedAt == null) return retentionDays
    val expiresAt = deletedAt + retentionDays * MILLIS_PER_DAY
    val remainingMs = (expiresAt - nowMillis).coerceAtLeast(0L)
    if (remainingMs == 0L) return 0
    return ceil(remainingMs.toDouble() / MILLIS_PER_DAY.toDouble())
        .toInt()
        .coerceIn(1, retentionDays)
}

/**
 * 截止时间快捷预设：
 * - 今天（`daysFromToday == 0`）：若当前早于 18:00 则取今天 18:00，否则取今天 23:59；
 * - 未来几天（`daysFromToday > 0`）：取目标日期 18:00。
 */
internal fun dueDatePresetMillis(
    daysFromToday: Long,
    nowMillis: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): Long {
    val nowZoned = Instant.ofEpochMilli(nowMillis).atZone(zone)
    val baseDate = nowZoned.toLocalDate().plusDays(daysFromToday.coerceAtLeast(0L))
    val targetTime = if (daysFromToday <= 0L && !nowZoned.toLocalTime().isBefore(LocalTime.of(18, 0))) {
        LocalTime.of(23, 59)
    } else {
        LocalTime.of(18, 0)
    }
    return baseDate.atTime(targetTime).atZone(zone).toInstant().toEpochMilli()
}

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
    onToggleRemindersEnabled: ((Boolean) -> Unit)? = null,
) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current

    BackHandler(onBack = onBack)

    var notificationsAllowed by remember { mutableStateOf(StickyNoteReminderScheduler.canNotify(context)) }
    LifecycleResumeEffect(context) {
        notificationsAllowed = StickyNoteReminderScheduler.canNotify(context)
        onPauseOrDispose {}
    }
    val requestNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationsAllowed = granted || StickyNoteReminderScheduler.canNotify(context)
        if (!notificationsAllowed) {
            Toast.makeText(
                context,
                context.getString(R.string.sticky_reminder_notifications_blocked),
                Toast.LENGTH_LONG,
            ).show()
        }
        StickyNoteReminderScheduler.syncAsync(context)
    }
    fun promptNotificationsIfNeeded() {
        if (StickyNoteReminderScheduler.canNotify(context)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !MedicationReminder.canPostNotifications(context)) {
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            Toast.makeText(
                context,
                context.getString(R.string.sticky_reminder_notifications_blocked),
                Toast.LENGTH_LONG,
            ).show()
        }
    }
    fun openNotificationSettings() {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    var selectedTab by rememberSaveable { mutableStateOf(StickyManageTab.ACTIVE) }
    var editorOpen by remember { mutableStateOf(false) }
    var editingNote by remember { mutableStateOf<StickyNote?>(null) }
    var confirmLockedDeleteTarget by remember { mutableStateOf<StickyNote?>(null) }
    var confirmPurgeTarget by remember { mutableStateOf<StickyNote?>(null) }
    var confirmEmptyBin by remember { mutableStateOf(false) }
    var confirmClearDone by remember { mutableStateOf(false) }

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
                            onClick = {
                                val next = !remindersEnabled
                                onToggleRemindersEnabled(next)
                                Toast.makeText(
                                    context,
                                    context.getString(
                                        if (next) R.string.sticky_reminder_toggle_on_toast
                                        else R.string.sticky_reminder_toggle_off_toast,
                                    ),
                                    Toast.LENGTH_SHORT,
                                ).show()
                                if (next) promptNotificationsIfNeeded()
                            },
                        )
                    }
                    TopBarCircleButton(
                        icon = AppIcons.Add,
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
                modifier = Modifier.padding(horizontal = Space.Screen, vertical = 8.dp),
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
                            .clickable(role = Role.Button) {
                                onToggleRemindersEnabled(true)
                                promptNotificationsIfNeeded()
                            }
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                }
            } else if (selectedTab == StickyManageTab.ACTIVE && hasActiveDueNotes && remindersEnabled && !notificationsAllowed) {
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
                            .clickable(role = Role.Button) {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !MedicationReminder.canPostNotifications(context)) {
                                    requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    openNotificationSettings()
                                }
                            }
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
            initial = target,
            defaultColorIndex = Math.floorMod(liveCount, STICKY_NOTE_COLOR_COUNT),
            onDismiss = {
                editorOpen = false
                editingNote = null
            },
            onSave = { content, colorIndex, dueAt, locked ->
                val previousDueAt = target?.dueAt
                if (target == null) {
                    onCreateNote(content, colorIndex, dueAt, locked)
                } else {
                    onUpdateNote(target.id, content, colorIndex, dueAt, locked)
                }
                editorOpen = false
                editingNote = null
                if (dueAt != null && (target == null || dueAt != previousDueAt) && remindersEnabled) {
                    promptNotificationsIfNeeded()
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

@Composable
private fun StickyManageLiveCard(
    note: StickyNote,
    dark: Boolean,
    nowMillis: Long,
    onToggleDone: () -> Unit,
    onEdit: () -> Unit,
    onToggleLocked: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    val colors = LocalChatColors.current
    val style = stickyNotePaperStyle(note.colorIndex, dark)
    val isDone = note.status == StickyNoteStatus.DONE
    val overdue = !isDone && isStickyNoteOverdue(note.dueAt, nowMillis)
    val cardSeed = remember(note.id) { Math.floorMod(note.id.hashCode(), 97) + 13 }

    val toggleDoneDesc = stringResource(
        if (isDone) R.string.sticky_board_a11y_mark_active else R.string.sticky_board_a11y_mark_done,
    )
    val lockActionDesc = stringResource(
        if (note.locked) R.string.sticky_manage_lock_toggle_unlock else R.string.sticky_manage_lock_toggle_lock,
    )
    val lockStateDesc = stringResource(
        if (note.locked) R.string.sticky_manage_lock_on_desc else R.string.sticky_manage_lock_off_desc,
    )
    val deleteDesc = stringResource(R.string.action_delete)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .hardShadow(SketchShapes.CardNeat, offsetX = 2.dp, offsetY = 3.dp, cacheMask = false)
            .crayonFill(style.background, SketchShapes.CardNeat)
            .crayonBorder(
                shape = SketchShapes.CardNeat,
                color = if (isDone) colors.crayonLine.copy(alpha = 0.45f) else colors.softLine,
                width = SoftLineWidth,
                seed = cardSeed,
            )
            .clip(SketchShapes.CardNeat)
            .padding(start = 4.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
    ) {
        StickyNotePushpinDot(
            pinColor = style.pinColor,
            shadowColor = colors.hardShadow,
            modifier = Modifier.align(Alignment.TopCenter),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            verticalAlignment = Alignment.Top,
        ) {
            // 完成勾选按钮（44×44dp 热区）
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .semantics { contentDescription = toggleDoneDesc }
                    .clickable(role = Role.Checkbox, onClick = onToggleDone),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isDone) AppIcons.CircleCheck else AppIcons.Circle,
                    contentDescription = null,
                    tint = if (isDone) MaterialTheme.colorScheme.primary else colors.crayonLine.copy(alpha = 0.78f),
                    modifier = Modifier.size(21.dp),
                )
            }

            // 正文与元信息（点击编辑）
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(SketchShapes.Small)
                    .clickable(onClick = onEdit)
                    .padding(horizontal = 4.dp, vertical = 9.dp)
                    .alpha(if (isDone) 0.64f else 1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = note.content,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        textDecoration = if (isDone) TextDecoration.LineThrough else TextDecoration.None,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                )

                if (note.dueAt != null || note.locked) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        note.dueAt?.let { dueAt ->
                            val formatted = remember(dueAt, nowMillis) {
                                formatStickyNoteDue(dueAt, nowMillis)
                            }
                            val dueTint = if (overdue) colors.dangerText else colors.warningText
                            val dueBg = if (overdue) colors.danger.copy(alpha = 0.14f) else colors.warning.copy(alpha = 0.14f)
                            Text(
                                text = stringResource(
                                    if (overdue) R.string.sticky_board_due_overdue else R.string.sticky_board_due_label,
                                    formatted,
                                ),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = dueTint,
                                modifier = Modifier
                                    .background(dueBg, ManageChipShape)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        if (note.locked) {
                            Text(
                                text = stringResource(R.string.sticky_board_locked_badge),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = colors.sayText,
                                modifier = Modifier
                                    .background(colors.card.copy(alpha = 0.7f), ManageChipShape)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }

            // 一键锁定开关（44×44dp 热区）
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .semantics {
                        contentDescription = lockActionDesc
                        stateDescription = lockStateDesc
                    }
                    .clickable(role = Role.Switch, onClick = onToggleLocked),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .background(
                            color = if (note.locked) colors.warning.copy(alpha = 0.22f) else Color.Transparent,
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (note.locked) AppIcons.Lock else AppIcons.Unlock,
                        contentDescription = null,
                        tint = if (note.locked) colors.warningText else colors.processText.copy(alpha = 0.72f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // 移入回收站按钮（44×44dp 热区）
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .semantics { contentDescription = deleteDesc }
                    .clickable(role = Role.Button, onClick = onRequestDelete),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AppIcons.Trash,
                    contentDescription = null,
                    tint = colors.processText.copy(alpha = 0.8f),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun StickyRecycleBinCard(
    note: StickyNote,
    dark: Boolean,
    nowMillis: Long,
    canRestore: Boolean,
    onRestore: () -> Unit,
    onPurge: () -> Unit,
) {
    val colors = LocalChatColors.current
    val style = stickyNotePaperStyle(note.colorIndex, dark)
    val daysLeft = remember(note.deletedAt, nowMillis) {
        recycleBinRemainingDays(note.deletedAt, nowMillis)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .crayonFill(style.background.copy(alpha = 0.55f), SketchShapes.CardNeat)
            .dashedBorder(
                shape = SketchShapes.CardNeat,
                color = colors.crayonLine.copy(alpha = 0.45f),
                width = 1.3.dp,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = note.content,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f),
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = if (daysLeft > 0) {
                    stringResource(R.string.sticky_manage_days_left, daysLeft)
                } else {
                    stringResource(R.string.sticky_manage_days_left_today)
                },
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = if (daysLeft <= 2) colors.dangerText else colors.processText,
                modifier = Modifier
                    .background(colors.card.copy(alpha = 0.72f), ManageChipShape)
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            )
            if (note.deletedBatchId != null) {
                Text(
                    text = stringResource(R.string.sticky_manage_deleted_by_model),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.warningText,
                    modifier = Modifier
                        .background(colors.warning.copy(alpha = 0.14f), ManageChipShape)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .crayonPressable(
                        shape = ManageChipShape,
                        background = if (canRestore) colors.card else colors.divider,
                        onClick = onRestore,
                        enabled = canRestore,
                        shadow = false,
                        borderWidth = 1.2.dp,
                        borderColor = if (canRestore) MaterialTheme.colorScheme.primary else colors.outline,
                        seed = 61,
                    )
                    .heightIn(min = 38.dp)
                    .padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Undo,
                    contentDescription = null,
                    tint = if (canRestore) colors.sayText else colors.placeholder,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = stringResource(R.string.sticky_manage_restore),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = if (canRestore) colors.sayText else colors.placeholder,
                )
            }

            Row(
                modifier = Modifier
                    .crayonPressable(
                        shape = ManageChipShape,
                        background = colors.danger.copy(alpha = 0.12f),
                        onClick = onPurge,
                        shadow = false,
                        borderWidth = 1.2.dp,
                        borderColor = colors.danger.copy(alpha = 0.75f),
                        seed = 67,
                    )
                    .heightIn(min = 38.dp)
                    .padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Trash,
                    contentDescription = null,
                    tint = colors.dangerText,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = stringResource(R.string.sticky_manage_purge),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = colors.dangerText,
                )
            }
        }
    }
}

@Composable
private fun StickyManageEmptyCard(tab: StickyManageTab) {
    val colors = LocalChatColors.current
    val text = when (tab) {
        StickyManageTab.ACTIVE -> stringResource(R.string.sticky_manage_empty_active)
        StickyManageTab.DONE -> stringResource(R.string.sticky_manage_empty_done)
        StickyManageTab.BIN -> stringResource(R.string.sticky_manage_bin_empty)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 24.dp)
            .background(colors.card.copy(alpha = 0.8f), SketchShapes.Card)
            .crayonBorder(SketchShapes.Card, color = colors.outline, width = 1.2.dp, seed = 41)
            .padding(horizontal = 20.dp, vertical = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.processText,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * 新建 / 编辑便签弹窗：
 * - 正文输入框（300 字上限与实时计数）；
 * - 4 款手账粉彩纸色挑选；
 * - 截止时间快捷预设（今天 / 明天 / 3天后 / 自定义日期时间 / 清除）；
 * - 锁定开关（锁定后模型只读）。
 */
@Composable
fun StickyNoteEditorDialog(
    initial: StickyNote?,
    onDismiss: () -> Unit,
    onSave: suspend (content: String, colorIndex: Int, dueAt: Long?, locked: Boolean) -> Unit,
    defaultColorIndex: Int = 0,
) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val haptic = LocalHapticFeedback.current

    val initialText = initial?.content.orEmpty().take(STICKY_NOTE_MAX_CONTENT_LENGTH)
    var field by remember(initial?.id) {
        mutableStateOf(TextFieldValue(initialText, TextRange(initialText.length)))
    }
    var colorIndex by remember(initial?.id) {
        mutableIntStateOf(
            Math.floorMod(initial?.colorIndex ?: defaultColorIndex, STICKY_NOTE_COLOR_COUNT),
        )
    }
    var dueAt by remember(initial?.id) { mutableStateOf(initial?.dueAt) }
    var locked by remember(initial?.id) { mutableStateOf(initial?.locked ?: false) }

    val scope = rememberCoroutineScope()
    var saving by remember(initial?.id) { mutableStateOf(false) }
    var saveError by remember(initial?.id) { mutableStateOf<String?>(null) }
    val dismiss = { if (!saving) onDismiss() }

    val focusRequester = remember { FocusRequester() }
    val trimmed = field.text.trim()

    val colorNames = listOf(
        stringResource(R.string.sticky_color_butter),
        stringResource(R.string.sticky_color_apricot),
        stringResource(R.string.sticky_color_sage),
        stringResource(R.string.sticky_color_cloud),
    )

    fun openCustomDuePicker() {
        val zone = ZoneId.systemDefault()
        val base = dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime() }
            ?: LocalDateTime.now(zone).plusDays(1).withHour(18).withMinute(0)
        DatePickerDialog(
            context,
            { _, year, month, dayOfMonth ->
                TimePickerDialog(
                    context,
                    { _, hour, minute ->
                        dueAt = LocalDateTime.of(year, month + 1, dayOfMonth, hour, minute)
                            .atZone(zone)
                            .toInstant()
                            .toEpochMilli()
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

    JournalDialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        LaunchedEffect(initial == null) {
            if (initial == null) {
                withFrameNanos { }
                runCatching { focusRequester.requestFocus() }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = stringResource(
                    if (initial == null) R.string.sticky_editor_title_new else R.string.sticky_editor_title_edit,
                ),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.size(12.dp))

            // 正文输入框
            FieldBox {
                BasicTextField(
                    enabled = !saving,
                    value = field,
                    onValueChange = { next ->
                        field = if (next.text.length <= STICKY_NOTE_MAX_CONTENT_LENGTH) {
                            next
                        } else {
                            val cut = next.text.take(STICKY_NOTE_MAX_CONTENT_LENGTH)
                            TextFieldValue(cut, TextRange(cut.length))
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp, max = 180.dp)
                        .focusRequester(focusRequester),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { inner ->
                        Box {
                            if (field.text.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.sticky_editor_content_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            inner()
                        }
                    },
                )
            }
            Spacer(Modifier.size(4.dp))
            Text(
                text = stringResource(
                    R.string.sticky_editor_char_count,
                    field.text.length,
                    STICKY_NOTE_MAX_CONTENT_LENGTH,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = colors.processText,
                textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth(),
            )

            // 4 色粉彩便签纸色
            Spacer(Modifier.size(10.dp))
            Text(
                text = stringResource(R.string.sticky_editor_color_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(6.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (idx in 0 until STICKY_NOTE_COLOR_COUNT) {
                    val swatch = stickyNotePaperStyle(idx, dark)
                    val selected = colorIndex == idx
                    val swatchName = colorNames[idx]
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .semantics { contentDescription = swatchName }
                            .clickable(enabled = !saving, role = Role.RadioButton) { colorIndex = idx },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .hardShadow(CircleShape, offsetX = 1.dp, offsetY = 2.dp)
                                .background(swatch.background, CircleShape)
                                .crayonBorder(
                                    shape = CircleShape,
                                    color = if (selected) MaterialTheme.colorScheme.primary else colors.crayonLine.copy(alpha = 0.55f),
                                    width = if (selected) 2.2.dp else 1.2.dp,
                                    seed = 21 + idx,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Icon(
                                    imageVector = AppIcons.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }

            // 截止时间预设
            Spacer(Modifier.size(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.sticky_editor_due_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = dueAt?.let { formatStickyNoteDue(it) } ?: stringResource(R.string.sticky_editor_due_none),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = if (dueAt != null) FontWeight.Bold else FontWeight.Normal,
                    ),
                    color = if (dueAt != null) MaterialTheme.colorScheme.primary else colors.processText,
                )
            }
            Spacer(Modifier.size(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DuePresetChip(
                    enabled = !saving,
                    label = stringResource(R.string.sticky_editor_due_today),
                    seed = 81,
                    onClick = { dueAt = dueDatePresetMillis(0L) },
                )
                DuePresetChip(
                    enabled = !saving,
                    label = stringResource(R.string.sticky_editor_due_tomorrow),
                    seed = 82,
                    onClick = { dueAt = dueDatePresetMillis(1L) },
                )
                DuePresetChip(
                    enabled = !saving,
                    label = stringResource(R.string.sticky_editor_due_3days),
                    seed = 83,
                    onClick = { dueAt = dueDatePresetMillis(3L) },
                )
                DuePresetChip(
                    enabled = !saving,
                    label = stringResource(R.string.sticky_editor_due_custom),
                    seed = 84,
                    onClick = ::openCustomDuePicker,
                )
                if (dueAt != null) {
                    DuePresetChip(
                        enabled = !saving,
                        label = stringResource(R.string.sticky_editor_due_clear),
                        seed = 85,
                        destructive = true,
                        onClick = { dueAt = null },
                    )
                }
            }
            if (dueAt != null && !MedicationReminder.canPostNotifications(context)) {
                Spacer(Modifier.size(6.dp))
                Text(
                    text = stringResource(R.string.sticky_reminder_notify_permission_hint),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                    color = colors.warningText,
                )
            }

            // 锁定开关（整行可点）
            Spacer(Modifier.size(14.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(SketchShapes.Small)
                    .background(colors.fieldBackground, SketchShapes.Small)
                    .toggleable(
                        enabled = !saving,
                        value = locked,
                        role = Role.Switch,
                        onValueChange = { next ->
                            haptic.performToggle(next)
                            locked = next
                        },
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = if (locked) AppIcons.Lock else AppIcons.Unlock,
                    contentDescription = null,
                    tint = if (locked) colors.warningText else colors.processText,
                    modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.sticky_editor_lock_label),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.sticky_editor_lock_hint),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                        color = colors.processText,
                    )
                }
                AppSwitch(checked = locked, onCheckedChange = null)
            }
        }

        saveError?.let { message ->
            Spacer(Modifier.size(8.dp))
            Text(
                text = message,
                color = colors.dangerText,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.size(16.dp))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            JournalDialogAction(
                text = stringResource(R.string.action_cancel),
                enabled = !saving,
                onClick = dismiss,
            )
            JournalDialogAction(
                text = stringResource(R.string.action_save),
                primary = true,
                enabled = !saving && trimmed.isNotEmpty(),
                onClick = {
                    if (saving) return@JournalDialogAction
                    saving = true
                    saveError = null
                    scope.launch {
                        try {
                            onSave(trimmed, colorIndex, dueAt, locked)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            saveError = failure.userMessage()
                        } finally {
                            saving = false
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun DuePresetChip(
    enabled: Boolean,
    label: String,
    seed: Int,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    Box(
        modifier = Modifier
            .crayonPressable(
                shape = ManageChipShape,
                background = if (destructive) colors.danger.copy(alpha = 0.1f) else colors.fieldBackground,
                enabled = enabled,
                onClick = onClick,
                shadow = false,
                borderWidth = 1.dp,
                borderColor = if (destructive) colors.danger.copy(alpha = 0.6f) else colors.outline,
                seed = seed,
            )
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (destructive) colors.dangerText else MaterialTheme.colorScheme.onSurface,
        )
    }
}
