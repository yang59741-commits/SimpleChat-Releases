package com.simplechat.app.medication

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.dashedBorder
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.time.LocalDate

/**
 * 打卡进度：原来的「四格统计」和「里程碑」两张卡合成一张。
 *
 * 以前同一个"当前连续"在今日卡、统计格、里程碑说明里各出现一次，本月完成率在统计格和月历里各一次。
 * 现在：大数字只给当前连续（今晚要守住的就是它），最长 / 累计降成一行小字，
 * 本月完成只留在月历底下；进度条直接画出离下一个里程碑还有多远。
 *
 * 徽章点亮看的是**最长**连续 —— 断过一次不该把已经拿到的徽章收回去；
 * 进度条和「再坚持 N 天」看的是**当前**连续，那才是今晚要努力的目标。
 */
private val StreakTrackShape = RoundedCornerShape(topStart = 5.dp, topEnd = 8.dp, bottomEnd = 4.dp, bottomStart = 7.dp)
private val MilestoneShape = RoundedCornerShape(topStart = 5.dp, topEnd = 7.dp, bottomEnd = 4.dp, bottomStart = 6.dp)

@Composable
internal fun ProgressCard(days: Set<LocalDate>, streak: Int) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val dark = LocalIsDarkTheme.current
    val accent = scheme.primary
    val accentInk = Color(
        ColorUtils.blendARGB(accent.toArgb(), if (dark) scheme.onSurface.toArgb() else 0xFF261D18.toInt(), if (dark) 0.26f else 0.45f),
    )
    val tint = Color(ColorUtils.blendARGB(colors.pageBackground.toArgb(), accent.toArgb(), if (dark) 0.24f else 0.18f))
    val best = MedicationSchedule.bestStreak(days)
    val next = MedicationSchedule.nextMilestone(streak)
    val progress = MedicationSchedule.milestoneProgress(streak)
    SettingsCard {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Row {
                    Text(
                        text = streak.toString(),
                        modifier = Modifier.alignByBaseline(),
                        style = MaterialTheme.typography.headlineMedium,
                        fontSize = 31.sp,
                        lineHeight = 30.38.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = accentInk,
                    )
                    // The inline unit follows one monospace space in the mockup.
                    Spacer(Modifier.width(with(LocalDensity.current) { 17.7.sp.toDp() }))
                    Text(
                        text = pluralStringResource(R.plurals.med_progress_streak_label, streak),
                        modifier = Modifier.alignByBaseline(),
                        style = MaterialTheme.typography.bodyMedium,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = accentInk,
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.v3_med_progress_title),
                        style = MaterialTheme.typography.bodyLarge,
                        fontSize = 15.5.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.med_progress_totals, best, days.size),
                        style = MaterialTheme.typography.bodySmall,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = scheme.onSurfaceVariant,
                    )
                }
                Icon(AppIcons.Flame, contentDescription = null, tint = scheme.onSurface, modifier = Modifier.size(22.dp))
            }

            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(StreakTrackShape)
                    .background(colors.fieldBackground)
                    .border(1.dp, colors.outline, StreakTrackShape)
                    .padding(1.dp)
                    .semantics { progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f) },
            ) {
                Box(
                    Modifier.fillMaxWidth(progress).fillMaxHeight().background(accent, StreakTrackShape),
                )
            }

            Spacer(Modifier.height(10.dp))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val gap = 4.dp
                val milestones = MedicationSchedule.MILESTONES
                val minCell = (23f * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp
                val fits = maxWidth >= minCell * milestones.size + gap * (milestones.size - 1)
                Row(
                    modifier = if (fits) Modifier.fillMaxWidth() else Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    for (milestone in milestones) {
                        val unlocked = best >= milestone
                        val description = stringResource(
                            if (unlocked) R.string.v3_med_badge_unlocked else R.string.v3_med_badge_locked,
                            milestone,
                        )
                        Box(
                            modifier = (if (fits) Modifier.weight(1f) else Modifier.width(minCell))
                                .then(
                                    if (unlocked) Modifier.background(tint, MilestoneShape).border(1.dp, accentInk, MilestoneShape)
                                    else Modifier.dashedBorder(MilestoneShape, colors.inactiveTab, width = 1.dp, dash = 3.dp, gap = 2.dp),
                                )
                                .semantics { contentDescription = description }
                                .padding(vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = milestone.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = if (unlocked) FontWeight.Bold else FontWeight.Normal,
                                color = if (unlocked) accentInk else scheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            Text(
                text = if (next == null) stringResource(R.string.med_badge_all) else
                    pluralStringResource(R.plurals.med_badge_next, next - streak, next - streak),
                modifier = Modifier.padding(start = 3.dp, top = 7.dp, end = 3.dp),
                style = MaterialTheme.typography.bodySmall,
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}
