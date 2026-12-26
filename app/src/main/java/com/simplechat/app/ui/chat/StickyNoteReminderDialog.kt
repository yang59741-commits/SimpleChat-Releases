package com.simplechat.app.ui.chat

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.notes.StickyDeadlineUrgency
import com.simplechat.app.notes.StickyNoteReminderCopy
import com.simplechat.app.notes.StickyNoteReminderEvents
import com.simplechat.app.notes.StickyNoteReminderLaunch
import com.simplechat.app.notes.StickyNoteReminderRules
import com.simplechat.app.notes.StickyNoteReminderScheduler
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteStore
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonFill
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun StickyNoteReminderHost(
    store: StickyNoteStore,
    current: Pair<StickyNoteReminderLaunch, StickyNote>?,
    onOpen: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val (target, note) = current ?: return
    val context = LocalContext.current
    var saving by remember(target) { mutableStateOf(false) }

    fun dismiss() {
        StickyNoteReminderEvents.dismiss(target.noteId, target.triggerAt)
        StickyNoteReminderScheduler.dismissNotification(context, target.noteId, target.triggerAt)
    }
    fun save(action: suspend () -> Boolean) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                // 成功落盘后由 Store 撤销对应提醒。写入失败时保留弹窗，可直接重试。
                if (!action()) {
                    dismiss()
                    Toast.makeText(context, R.string.sticky_reminder_outdated, Toast.LENGTH_SHORT).show()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(context, R.string.sticky_reminder_save_failed, Toast.LENGTH_LONG).show()
            } finally {
                saving = false
            }
        }
    }
    key(target) {
        StickyNoteDeadlineDialog(
            launch = target,
            noteContent = note.content,
            noteColorIndex = note.colorIndex,
            saving = saving,
            onMarkDone = {
                save { store.applyReminderMarkDone(target.noteId, target.triggerAt, expectedUpdatedAt = target.noteUpdatedAt) }
            },
            onSnooze = {
                save {
                    val now = System.currentTimeMillis()
                    store.applyReminderSnooze(
                        target.noteId, target.triggerAt, now + StickyNoteReminderRules.SNOOZE_DURATION_MS, now,
                        expectedUpdatedAt = target.noteUpdatedAt,
                    )
                }
            },
            onOpenNote = {
                dismiss()
                onOpen(target.noteId)
            },
            onDismiss = ::dismiss,
        )
    }
}

private val ReminderBadgeShape = SketchShape(
    topLeft = 9.dp to 10.dp,
    topRight = 10.dp to 9.dp,
    bottomRight = 9.dp to 10.dp,
    bottomLeft = 10.dp to 9.dp,
)

/**
 * App 内便签截止手账风弹窗：
 * - 依据距离截止时间的 6 档临近度展示温和、非机器化的对话式标题与正文；
 * - 附带极简折角便签图标徽章、对应纸色的手账便签卡片预览与截止/逾期标签；
 * - 一键支持「标记完成」「30分钟后再提醒」「打开便签」「知道了」。
 */
@Composable
fun StickyNoteDeadlineDialog(
    launch: StickyNoteReminderLaunch,
    onMarkDone: () -> Unit,
    onSnooze: () -> Unit,
    onOpenNote: () -> Unit,
    onDismiss: () -> Unit,
    noteContent: String = launch.content,
    noteDueAt: Long = launch.dueAt,
    noteColorIndex: Int = 0,
    nowMillis: Long = remember(launch.noteId, launch.triggerAt) { System.currentTimeMillis() },
    saving: Boolean = false,
) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current

    val copy = remember(launch.noteId, noteDueAt, nowMillis) {
        StickyNoteReminderCopy.resolve(
            context = context,
            noteId = launch.noteId,
            dueAt = noteDueAt,
            nowMs = nowMillis,
        )
    }
    val overdue = isStickyNoteOverdue(noteDueAt, nowMillis)
    val formattedDue = remember(noteDueAt, nowMillis) { formatStickyNoteDue(noteDueAt, nowMillis) }
    val paperStyle = remember(noteColorIndex, dark) { stickyNotePaperStyle(noteColorIndex, dark) }
    val cardSeed = remember(launch.noteId) { Math.floorMod(launch.noteId.hashCode(), 97) + 19 }

    val badgeBg = when (copy.urgency) {
        StickyDeadlineUrgency.RECENTLY_OVERDUE,
        StickyDeadlineUrgency.LONG_OVERDUE,
        -> colors.danger.copy(alpha = 0.14f)
        StickyDeadlineUrgency.IMMINENT,
        StickyDeadlineUrgency.DUE_NOW,
        -> colors.warning.copy(alpha = 0.18f)
        StickyDeadlineUrgency.EARLY,
        StickyDeadlineUrgency.APPROACHING,
        -> colors.capsuleSelected
    }
    val badgeTint = when (copy.urgency) {
        StickyDeadlineUrgency.RECENTLY_OVERDUE,
        StickyDeadlineUrgency.LONG_OVERDUE,
        -> colors.dangerText
        StickyDeadlineUrgency.IMMINENT,
        StickyDeadlineUrgency.DUE_NOW,
        -> colors.warningText
        StickyDeadlineUrgency.EARLY,
        StickyDeadlineUrgency.APPROACHING,
        -> MaterialTheme.colorScheme.primary
    }

    val duePillText = stringResource(
        if (overdue) R.string.sticky_board_due_overdue else R.string.sticky_board_due_label,
        formattedDue,
    )
    val duePillBg = if (overdue) colors.danger.copy(alpha = 0.14f) else colors.warning.copy(alpha = 0.16f)
    val duePillTint = if (overdue) colors.dangerText else colors.warningText

    JournalDialog(onDismissRequest = { if (!saving) onDismiss() }) {
        // 顶部图标徽章 + 温和对话式标题
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(badgeBg, SketchShapes.Small)
                    .crayonBorder(
                        shape = SketchShapes.Small,
                        color = badgeTint.copy(alpha = 0.45f),
                        width = 1.2.dp,
                        seed = 23,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AppIcons.StickyNote,
                    contentDescription = null,
                    tint = badgeTint,
                    modifier = Modifier.size(22.dp),
                )
            }
            Text(
                text = copy.headline,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() },
            )
        }

        Spacer(Modifier.height(10.dp))

        // 温和对话式引导语
        Text(
            text = copy.message,
            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(12.dp))

        // 手账风便签纸预览卡片
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .hardShadow(SketchShapes.CardNeat, offsetX = 2.dp, offsetY = 3.dp, cacheMask = false)
                .crayonFill(paperStyle.background, SketchShapes.CardNeat)
                .crayonBorder(
                    shape = SketchShapes.CardNeat,
                    color = colors.softLine,
                    width = SoftLineWidth,
                    seed = cardSeed,
                )
                .clip(SketchShapes.CardNeat)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 180.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = noteContent.ifBlank { launch.content },
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.Medium,
                        lineHeight = 22.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                text = duePillText,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = duePillTint,
                modifier = Modifier
                    .background(duePillBg, ReminderBadgeShape)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }

        Spacer(Modifier.height(16.dp))

        // 操作区：完成 / 30分钟后再提醒 / 打开便签 / 知道了
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            JournalDialogAction(
                text = stringResource(R.string.sticky_reminder_dialog_got_it),
                enabled = !saving,
                onClick = onDismiss,
            )
            JournalDialogAction(
                text = stringResource(R.string.sticky_reminder_dialog_open),
                enabled = !saving,
                onClick = onOpenNote,
            )
            JournalDialogAction(
                text = stringResource(R.string.sticky_reminder_dialog_snooze),
                enabled = !saving,
                onClick = onSnooze,
            )
            JournalDialogAction(
                text = stringResource(R.string.sticky_reminder_dialog_mark_done),
                primary = true,
                icon = AppIcons.Check,
                onClick = onMarkDone,
                enabled = !saving,
            )
        }
    }
}
