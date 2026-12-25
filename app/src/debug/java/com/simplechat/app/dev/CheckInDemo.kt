package com.simplechat.app.dev

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.simplechat.app.medication.*
import com.simplechat.app.ui.chat.AlieStickers
import com.simplechat.app.ui.chat.StickerArt
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalChatColors
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** 只推进本页的时间，不改系统时钟，也不启动后台绘图任务。 */
@Composable
internal fun CheckInDemo() {
    val base = remember { ZonedDateTime.now().withHour(12).withMinute(0).withSecond(0).withNano(0) }
    val project = wording("阅读", "Reading")
    val initial = remember(project) { MedicationState(projectName = project, enabled = true, reminderTime = LocalTime.of(22, 30)) }
    var goal by remember { mutableStateOf(initial) }
    var editing by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(base) }
    var done by remember { mutableStateOf(false) }
    val day = base.toLocalDate()
    val dose = MedicationSchedule.doseForDay(day, now, goal.reminderTime, goal.graceHours, goal.anytime)
    val boundary = MedicationSchedule.preparationAt(day.plusDays(1), base.zone)
    val next = RewardPrefetch.plan(now, goal, prepared = done && now < boundary)
    val format = remember { DateTimeFormatter.ofPattern("MM-dd  HH:mm") }
    val status = when {
        done -> wording("打卡成功", "Completed")
        dose.expired -> wording("已过期", "Expired")
        dose.open -> wording("可以打卡", "Open")
        else -> wording("尚未开始", "Not open")
    }
    DemoCard {
        Text(goal.projectName.ifBlank { wording("每日目标", "Daily goal") } + "  ·  " + status,
            style = MaterialTheme.typography.titleMedium)
        Text(dose.windowLabel(), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        DemoHint(wording("模拟时间  ", "Simulated  ") + now.format(format))
        DemoHint(if (goal.enabled) wording("奖励准备计划  ", "Reward preparation  ") + next.at.format(format)
            else wording("提醒已关闭，不安排后台绘图。", "Reminders are off. No background drawing scheduled."))
        Actions {
            Action(wording("编辑计划", "Edit goal")) { editing = true }
            Action(wording("模拟打卡", "Check in"), true, dose.open && !done) { done = true }
            Action(wording("重置", "Reset")) { goal = initial; now = base; done = false }
        }
    }
    DemoCard {
        Text(wording("跳到指定时刻", "Jump to a time"), style = MaterialTheme.typography.titleSmall)
        Actions {
            Action(wording("开放时", "Opening")) { now = dose.opensAt }
            Action(wording("截止后", "Past deadline")) { now = dose.closesAt.plusSeconds(1) }
            Action("02:59") { now = boundary.minusMinutes(1) }
            Action("03:00") { now = boundary }
        }
        DemoHint(wording("上方始终显示原任务的结果。到 03:00 会开始新的一天。", "The original goal stays visible. A new day starts at 03:00."))
    }
    val progress by animateFloatAsState(if (done) 1f else 0f, label = "demoReward")
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.widthIn(max = 235.dp).fillMaxWidth().aspectRatio(.80f).clip(SketchShapes.CardNeat)
            .paper(LocalChatColors.current.fieldBackground), contentAlignment = Alignment.Center) {
            if (done) StickerArt(AlieStickers.byId.getValue("alie_cheer"), Modifier.size(160.dp), 160.dp)
            if (progress < 1f) RewardSeal(null, wording("打卡后揭晓样图", "Check in to reveal"), { progress }, Modifier.matchParentSize())
        }
    }
    if (editing) DailyGoalDialog(state = goal, firstVisit = false, onDismiss = { editing = false }) {
        goal = it.applyTo(goal)
        now = base
        done = false
        editing = false
    }
}
