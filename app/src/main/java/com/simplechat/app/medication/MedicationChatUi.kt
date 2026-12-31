package com.simplechat.app.medication

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.CardActionButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.dashedBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.selectedEdge
import com.simplechat.app.ui.theme.LocalChatColors

/** 提醒与操作在窄屏时分行，不让「稍后」和「拍照」挤掉目标名称。 */
@Composable
fun MedicationBanner(status: MedicationStatus, saving: Boolean, onCheckIn: () -> Unit, onSnooze: (() -> Unit)? = null) {
    val colors = LocalChatColors.current
    val shape = SketchShapes.CardNeat
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .hardShadow(shape, offsetX = 2.dp, offsetY = 2.dp)
            .crayonBorder(shape, colors.warningText, width = 1.3.dp, seed = 72)
            .clip(shape)
            .paper(colors.fieldBackground)
            .padding(start = 12.dp, end = 8.dp, top = 5.dp, bottom = 7.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.weight(1f).widthIn(min = 148.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(AppIcons.Bell, null, tint = colors.warningText, modifier = Modifier.size(19.dp))
            Text(bannerText(status), style = MaterialTheme.typography.labelMedium, color = colors.warningText)
        }
        if (saving) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = colors.warningText, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
            }
        } else FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (onSnooze != null) {
                androidx.compose.material3.TextButton(onClick = onSnooze) { Text(stringResource(R.string.med_snooze)) }
            }
            CardActionButton(
                text = stringResource(R.string.daily_window_check_in),
                onClick = onCheckIn,
                leadingIcon = AppIcons.Camera,
            )
        }
    }
}

@Composable
private fun bannerText(status: MedicationStatus): String {
    val time = status.reminderTime.format(TimeFormat)
    val task = if (LocalMedicationPrivacy.current || status.privacyEnabled) "" else status.projectName.trim()
    return when {
        task.isNotEmpty() && status.streak > 0 ->
            stringResource(R.string.v3_med_chat_banner_streak_named, time, task, status.streak)
        task.isNotEmpty() ->
            stringResource(R.string.v3_med_chat_banner_named, time, task)
        status.streak > 0 ->
            stringResource(R.string.med_chat_banner_streak, time, status.streak)
        else ->
            stringResource(R.string.v3_med_chat_banner, time)
    }
}

/**
 * 发消息前的拦截弹窗（[MedicationGate.STRICT]）。
 *
 * - 「拍照打卡」：拉起相机，打卡成功后刚才那条消息自动发出；
 * - 「这次先回答」：直接发，之后一段时间不再弹（模型仍会先提醒一句）；
 * - 点外面：什么都不发，消息留在输入框里。
 */
@Composable
fun MedicationGateDialog(
    status: MedicationStatus,
    onCheckIn: () -> Unit,
    onBypass: () -> Unit,
    onDismiss: () -> Unit,
) {
    // 弹窗打开时也可能换日、超时，或已从其他入口完成打卡。关闭时草稿留在输入框。
    if (!MedicationNudge.showBanner(status) || status.gate != MedicationGate.STRICT) {
        SideEffect { onDismiss() }
        return
    }
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    JournalDialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(50.dp)
                    .crayonBorder(SketchShapes.Small, colors.selectedEdge(scheme.primary), width = SoftLineWidth, seed = 55)
                    .clip(SketchShapes.Small)
                    .paper(colors.capsuleSelected),
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Bell, null, tint = scheme.onSurface, modifier = Modifier.size(25.dp))
            }
            val task = if (LocalMedicationPrivacy.current || status.privacyEnabled) "" else status.projectName.trim()
            Text(
                text = if (task.isNotEmpty()) {
                    stringResource(R.string.v3_med_gate_title_named, task)
                } else {
                    stringResource(R.string.v3_med_gate_title)
                },
                style = MaterialTheme.typography.titleMedium,
                color = scheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = gateMessage(status),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.actionText,
                textAlign = TextAlign.Center,
            )
            Row(
                modifier = Modifier.fillMaxWidth()
                    .dashedBorder(SketchShapes.CardNeat, colors.actionText, width = 1.dp)
                    .clip(SketchShapes.CardNeat)
                    .paper(colors.fieldBackground)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(AppIcons.Info, null, tint = colors.actionText, modifier = Modifier.size(18.dp))
                Text(
                    stringResource(R.string.v3_med_photo_local),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.actionText,
                )
            }
            MedicationAction(
                text = stringResource(R.string.med_gate_check_in),
                onClick = onCheckIn,
                modifier = Modifier.fillMaxWidth(),
                icon = AppIcons.Camera,
            )
            CapsuleButton(
                text = stringResource(R.string.med_gate_bypass),
                onClick = onBypass,
                modifier = Modifier.sizeIn(minHeight = 48.dp),
            )
        }
    }
}

@Composable
private fun gateMessage(status: MedicationStatus): String {
    val time = status.reminderTime.format(TimeFormat)
    val task = if (LocalMedicationPrivacy.current || status.privacyEnabled) "" else status.projectName.trim()
    val next = MedicationSchedule.nextMilestone(status.streak)
    val reachingMilestone = status.streak > 0 && next != null && next - status.streak == 1
    return when {
        task.isNotEmpty() && reachingMilestone ->
            stringResource(R.string.v3_med_gate_message_milestone_named, time, task, status.streak, next)
        task.isNotEmpty() && status.streak > 0 ->
            stringResource(R.string.v3_med_gate_message_streak_named, time, task, status.streak)
        task.isNotEmpty() ->
            stringResource(R.string.v3_med_gate_message_named, time, task)
        reachingMilestone ->
            stringResource(R.string.v3_med_gate_message_milestone, time, status.streak, next)
        status.streak > 0 ->
            stringResource(R.string.v3_med_gate_message_streak, time, status.streak)
        else ->
            stringResource(R.string.v3_med_gate_message, time)
    }
}
