package com.simplechat.app.medication

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields

/**
 * 月历：实心 = 当天拍照打过卡；今天描边。左右翻月，最早翻到第一次打卡的那个月。
 * 开了奖励图后它就是相册：打过卡、有奖励图的日子显示成那张图的小圆片，点开看大图。
 *
 * @param rewards 只含**已揭晓**的（打过卡的日子）。
 */
@Composable
internal fun CalendarCard(
    days: Set<LocalDate>,
    today: LocalDate,
    progressDay: LocalDate = today,
    rewards: Map<LocalDate, File> = emptyMap(),
    onDayClick: (LocalDate) -> Unit = {},
) {
    val colors = LocalChatColors.current
    val accent = MaterialTheme.colorScheme.primary
    val locale = LocalConfiguration.current.locales[0]
    val current = YearMonth.from(today)
    val earliest = days.minOrNull()?.let { YearMonth.from(it) } ?: current

    /** 往前翻了几个月；存 Int 而不是 YearMonth，转屏/重建能直接存档。 */
    var monthsBack by rememberSaveable { mutableIntStateOf(0) }
    val month = current.minusMonths(monthsBack.toLong())
    val canPrev = month.isAfter(earliest)
    val canNext = monthsBack > 0

    val firstDayOfWeek = WeekFields.of(locale).firstDayOfWeek
    val leading = (month.atDay(1).dayOfWeek.value - firstDayOfWeek.value + 7) % 7
    val cells: List<LocalDate?> = List(leading) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
    val progress = MedicationSchedule.monthProgress(days, month, progressDay)
    val monthFormat = DateTimeFormatter.ofPattern(stringResource(R.string.med_month_format), locale)

    SettingsCard {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MonthArrow(
                    icon = AppIcons.ChevronLeft,
                    description = stringResource(R.string.med_month_prev),
                    enabled = canPrev,
                    onClick = { monthsBack++ },
                )
                Text(
                    text = month.format(monthFormat),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                MonthArrow(
                    icon = AppIcons.ChevronRight,
                    description = stringResource(R.string.med_month_next),
                    enabled = canNext,
                    onClick = { monthsBack-- },
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                for (i in 0 until 7) {
                    Text(
                        text = firstDayOfWeek.plus(i.toLong()).getDisplayName(TextStyle.NARROW, locale),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.actionText,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            for (week in cells.chunked(7)) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    for (i in 0 until 7) {
                        val day = week.getOrNull(i)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .padding(3.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (day != null) {
                                CalendarDay(
                                    day = day,
                                    done = day in days,
                                    today = today,
                                    accent = accent,
                                    reward = rewards[day],
                                    onClick = { onDayClick(day) },
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (progress.expected > 0) {
                    stringResource(R.string.med_month_summary, progress.done, progress.expected)
                } else {
                    stringResource(R.string.med_month_empty)
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.actionText,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun CalendarDay(
    day: LocalDate,
    done: Boolean,
    today: LocalDate,
    accent: Color,
    reward: File? = null,
    onClick: () -> Unit = {},
) {
    val colors = LocalChatColors.current
    val isToday = day == today
    val future = day.isAfter(today)
    val thumb = rememberPhoto(reward, maxSide = 96)
    val shape = SketchShapes.Small
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (done || isToday) Modifier.crayonBorder(shape, accent, width = 1.25.dp, seed = day.dayOfMonth % 4)
                else Modifier,
            )
            .clip(shape)
            .background(if (done) colors.capsuleSelected else Color.Transparent)
            .clickable(enabled = done, role = Role.Image, onClick = onClick)
            .alpha(if (future) 0.4f else 1f),
        contentAlignment = Alignment.Center,
    ) {
        if (done && thumb != null) {
            Image(
                bitmap = thumb,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            // 压一层暗色，日期数字在任何图上都读得清
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f)),
            )
        }
        val onPhoto = done && thumb != null
        Text(
            text = day.dayOfMonth.toString(),
            style = if (onPhoto) {
                MaterialTheme.typography.labelMedium.copy(
                    shadow = Shadow(
                        color = Color.Black.copy(alpha = 0.65f),
                        offset = Offset(0f, 1.5f),
                        blurRadius = 4f,
                    ),
                )
            } else {
                MaterialTheme.typography.labelMedium
            },
            fontWeight = if (isToday || done) FontWeight.SemiBold else FontWeight.Normal,
            color = if (onPhoto) Color.White else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun MonthArrow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val dark = LocalIsDarkTheme.current
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (dark) 0.52f else 0.42f)
            },
            modifier = Modifier.size(18.dp),
        )
    }
}
