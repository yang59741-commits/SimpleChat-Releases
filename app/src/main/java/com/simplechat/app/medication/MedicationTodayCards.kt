package com.simplechat.app.medication

import android.content.res.Configuration
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.selectedEdge
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 顶部紧凑的每日事宜名称入口条：一眼可见当前打卡事项，轻点即可自由命名或选用快捷标签。 */
@Composable
internal fun DailyTaskStrip(
    projectName: String,
    window: String,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val shape = SketchShapes.CardNeat
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .hardShadow(shape, offsetX = 2.dp, offsetY = 2.dp)
            .crayonBorder(shape, colors.outline, width = 1.2.dp, seed = 31)
            .clip(shape)
            .paper(colors.card)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = AppIcons.Edit,
            contentDescription = null,
            tint = scheme.primary,
            modifier = Modifier.size(16.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = if (projectName.isNotEmpty()) {
                    stringResource(R.string.daily_goal_current, projectName)
                } else {
                    stringResource(R.string.daily_goal_empty)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (projectName.isNotEmpty()) scheme.onSurface else colors.actionText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(window, style = MaterialTheme.typography.labelMedium, color = colors.actionText)
        }
        Text(
            text = stringResource(R.string.daily_goal_edit),
            style = MaterialTheme.typography.labelMedium,
            color = scheme.primary,
        )
        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = scheme.primary,
            modifier = Modifier.size(15.dp),
        )
    }
}

/** 打卡成功的那句庆祝：带图标的浅色条，比普通脚注醒目。 */
@Composable
internal fun CelebrateBar(text: String) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .hardShadow(SketchShapes.CardNeat, offsetX = 2.dp, offsetY = 3.dp)
            .crayonBorder(SketchShapes.CardNeat, colors.selectedEdge(MaterialTheme.colorScheme.primary), width = SoftLineWidth, seed = 47)
            .clip(SketchShapes.CardNeat)
            .paper(colors.capsuleSelected)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = AppIcons.Award,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
/** 今日卡的标题：打卡中 / 已打卡 / 还没到点 / 等你打卡。 */
@Composable
internal fun checkInTitle(
    saving: Boolean,
    record: MedicationRecord?,
    dose: Dose,
    projectName: String = "",
): String {
    val task = projectName.trim()
    return when {
        saving -> stringResource(R.string.med_saving)
        record != null && task.isNotEmpty() -> stringResource(R.string.v3_med_today_done_named, task)
        record != null -> stringResource(R.string.v3_med_today_done)
        dose.expired -> stringResource(R.string.daily_window_missed)
        !dose.open && task.isNotEmpty() -> stringResource(R.string.v3_med_today_waiting_named, task)
        !dose.open -> stringResource(R.string.v3_med_today_waiting)
        task.isNotEmpty() -> stringResource(R.string.v3_med_today_pending_named, task)
        else -> stringResource(R.string.v3_med_today_pending)
    }
}

/**
 * 今日卡标题下的小字：已打卡 → 打卡时间；还没到点 → 几点开放；能打 → [hint] 加上最晚时刻。
 *
 * 最晚时刻只写钟点不写"明天"：页面开着跨过零点时，相对说法会过期，钟点不会。
 */
@Composable
internal fun checkInDetail(record: MedicationRecord?, dose: Dose, hint: String): String = when {
    record != null -> {
        val time = Instant.ofEpochMilli(record.at).atZone(ZoneId.systemDefault()).format(TimeFormat)
        stringResource(R.string.med_checked_at, time)
    }
    dose.expired -> stringResource(R.string.daily_window_next, dose.opensAt.format(TimeFormat))
    !dose.open -> stringResource(R.string.med_opens_at, dose.opensAt.format(TimeFormat))
    else -> hint + "\n" + stringResource(R.string.med_deadline, dose.closesAt.format(TimeFormat))
}

/**
 * 大圆圈：没打卡时是空心相机圈，点一下拍照；打卡后圆圈里就是那张照片，右下角一个对勾。
 * 还没到提醒时间：圈变灰、点不动，下面写几点开放 —— 到点之前不能打卡。
 *
 * 连续天数不在这里重复 —— 下面的进度卡就是讲它的。
 */
@Composable
internal fun TodayCard(
    record: MedicationRecord?,
    photo: File?,
    saving: Boolean,
    dose: Dose,
    onTakePhoto: () -> Unit,
    onOpenPhoto: () -> Unit,
    projectName: String = "",
) {
    val colors = LocalChatColors.current
    val accent = MaterialTheme.colorScheme.primary
    val cameraLabel = stringResource(R.string.med_check_in)
    val photoLabel = stringResource(if (photo == null) R.string.daily_checkin_details else R.string.v3_med_photo_cd)
    val locked = record == null && !dose.open
    val thumb = rememberPhoto(photo, maxSide = 400)
    val task = projectName.trim()
    val tapHint = if (task.isNotEmpty()) {
        stringResource(R.string.v3_med_tap_to_check_in_named, task)
    } else {
        stringResource(R.string.v3_med_tap_to_check_in)
    }
    SettingsCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 28.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(contentAlignment = Alignment.BottomEnd) {
                val line = if (locked) colors.outline else accent
                Box(
                    modifier = Modifier
                        .size(124.dp)
                        .then(if (locked) Modifier else Modifier.hardShadow(CircleShape))
                        .crayonBorder(CircleShape, line, width = 2.dp, seed = 25)
                        .clip(CircleShape)
                        .paper(if (record != null || locked) colors.fieldBackground else colors.capsuleSelected)
                        .clickable(
                            enabled = !locked && !saving,
                            role = if (record != null) Role.Image else Role.Button,
                            onClick = if (record != null) onOpenPhoto else onTakePhoto,
                        )
                        .semantics { contentDescription = if (record != null) photoLabel else cameraLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        saving -> CircularProgressIndicator(color = accent, modifier = Modifier.size(40.dp))
                        record != null && (record.isPlaceholder || photo == null) -> Icon(
                            imageVector = AppIcons.CircleCheck,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(44.dp),
                        )
                        record != null && thumb != null -> Image(
                            bitmap = thumb,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        record == null -> Icon(
                            imageVector = AppIcons.Camera,
                            contentDescription = null,
                            tint = if (locked) colors.actionText else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(36.dp),
                        )
                    }
                }
                if (record != null && !saving) {
                    Box(
                        modifier = Modifier
                            .offset(x = (-2).dp, y = (-2).dp)
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(colors.card)
                            .crayonBorder(CircleShape, colors.softLine, width = SoftLineWidth, seed = 28)
                            .padding(3.dp)
                            .clip(CircleShape)
                            .background(accent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = AppIcons.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.size(4.dp))
            Text(
                text = checkInTitle(saving, record, dose, projectName),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = checkInDetail(record, dose, hint = tapHint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.actionText,
                textAlign = TextAlign.Center,
            )
        }
    }
}
@Preview(name = "Daily check-in journal", widthDp = 360)
@Preview(name = "Daily check-in journal at night", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun MedicationCardsPreview() {
    val today = LocalDate.of(2026, 11, 29)
    val opens = today.atTime(MedicationSchedule.REMINDER_TIME).atZone(ZoneId.systemDefault())
    val dose = Dose(today, opens, opens.plusHours(12), open = true)
    val days = (1L..6L).map { today.minusDays(it) }.toSet()
    SimpleChatTheme {
        Column(
            Modifier.fillMaxWidth().paper().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TodayCard(null, null, false, dose, onTakePhoto = {}, onOpenPhoto = {})
            ProgressCard(days, streak = 6)
            CalendarCard(days, today)
        }
    }
}
