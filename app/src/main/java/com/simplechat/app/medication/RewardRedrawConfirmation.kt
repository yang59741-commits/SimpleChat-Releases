package com.simplechat.app.medication

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** 确认框可能跨过截止时间。只补画仍可打卡的当日奖励或已经完成的历史奖励。 */
internal fun MedicationState.canRequestReward(day: LocalDate, now: ZonedDateTime): Boolean =
    day in records || todayDose(now).let { it.day == day && !it.expired }

/** 更多菜单与相册共用。只在确认时提交一次，取消时保留原来打开的图片。 */
internal class RewardRedrawConfirmation(private val onConfirmed: (LocalDate) -> Unit) {
    var pendingDay by mutableStateOf<LocalDate?>(null)
        private set

    fun request(day: LocalDate) {
        pendingDay = day
    }

    fun dismiss() {
        pendingDay = null
    }

    fun confirm() {
        val day = pendingDay ?: return
        pendingDay = null
        onConfirmed(day)
    }
}

@Composable
internal fun RewardRedrawDialog(
    day: LocalDate,
    replacing: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        .withLocale(LocalConfiguration.current.locales[0])
        .format(day)
    AppConfirmDialog(
        title = stringResource(R.string.med_reward_redraw_title),
        message = stringResource(
            if (replacing) R.string.med_reward_redraw_replace else R.string.med_reward_redraw_cost,
            date,
        ),
        confirmText = stringResource(R.string.med_reward_redraw_confirm),
        icon = AppIcons.Refresh,
        onDismiss = onDismiss,
        onConfirm = onConfirm,
    )
}
