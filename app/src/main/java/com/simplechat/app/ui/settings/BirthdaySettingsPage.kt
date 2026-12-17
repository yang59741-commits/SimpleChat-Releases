package com.simplechat.app.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.simplechat.app.R
import com.simplechat.app.data.SplashBirthday
import com.simplechat.app.data.birthdayMonthLength
import com.simplechat.app.medication.Season
import com.simplechat.app.settings.catalog.SettingsCatalogRegistry.Keys
import com.simplechat.app.ui.SplashIntroOverlay
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.ApplyDialogSystemBars
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.PrimaryPillButton
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.look
import com.simplechat.app.ui.splashDay
import java.io.IOException
import java.time.LocalDate
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import kotlinx.coroutines.launch

@Composable
internal fun birthdayLabel(value: SplashBirthday): String {
    if (value.lunar) {
        return stringResource(
            if (value.leapMonth) R.string.birthday_leap_lunar_date else R.string.birthday_lunar_date,
            stringArrayResource(R.array.birthday_lunar_months)[value.month - 1],
            stringArrayResource(R.array.birthday_lunar_days)[value.day - 1],
        )
    }
    val month = Month.of(value.month).getDisplayName(TextStyle.SHORT, LocalConfiguration.current.locales[0])
    return stringResource(R.string.birthday_date, month, value.day)
}

@Composable
internal fun BirthdaySettingsPage(
    birthday: SplashBirthday?,
    coldStartAnimation: Boolean,
    onToggleColdStartAnimation: (Boolean) -> Unit,
    onSave: suspend (SplashBirthday?) -> Unit,
    onPreview: (LocalDate) -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    var lunar by rememberSaveable(birthday) { mutableStateOf(birthday?.lunar == true) }
    var leap by rememberSaveable(birthday) { mutableStateOf(birthday?.leapMonth == true) }
    var month by rememberSaveable(birthday) { mutableIntStateOf(birthday?.month ?: 0) }
    var day by rememberSaveable(birthday) { mutableIntStateOf(birthday?.day ?: 0) }
    val selected = if (month > 0 && day > 0) SplashBirthday(month, day, lunar, lunar && leap) else null
    val today = LocalDate.now()
    val sample = selected ?: if (month > 0) SplashBirthday(month, 1, lunar, lunar && leap) else SplashBirthday(today)
    val nextDate = remember(sample, today) { sample.nextOnOrAfter(today) }
    val maxDay = birthdayMonthLength(month.takeIf { it > 0 } ?: 1, lunar)
    val solarTitle = stringResource(R.string.birthday_solar)
    val lunarTitle = stringResource(R.string.birthday_lunar)
    val lunarMonths = stringArrayResource(R.array.birthday_lunar_months)
    val lunarDays = stringArrayResource(R.array.birthday_lunar_days)
    val scope = rememberCoroutineScope()
    var clearing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun save(value: SplashBirthday?) {
        scope.launch {
            saving = true
            failed = false
            try {
                onSave(value)
            } catch (_: IOException) {
                failed = true
            } finally {
                saving = false
            }
        }
    }

    SettingsSectionLabel(stringResource(R.string.birthday_choose), settingKey = Keys.APPEARANCE_BIRTHDAY)
    SettingsCard(Modifier.guideAnchor(GuideTarget.BirthdayPick)) {
        SegmentedSwitch(
            options = listOf(false, true),
            selected = lunar,
            label = { if (it) lunarTitle else solarTitle },
            onSelect = {
                lunar = it
                if (day > birthdayMonthLength(month.coerceAtLeast(1), it)) day = 0
            },
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
        )
        Row(Modifier.fillMaxWidth()) {
            BirthdayChoice(
                label = stringResource(R.string.birthday_month),
                value = month, count = 12, modifier = Modifier.weight(1f),
                format = { if (lunar) lunarMonths[it - 1] else Month.of(it).getDisplayName(TextStyle.SHORT, locale) },
            ) {
                month = it
                // 不能用 4 月 30 日悄悄替代之前选的 31 日。
                if (day > birthdayMonthLength(it, lunar)) day = 0
            }
            BirthdayChoice(
                label = stringResource(R.string.birthday_day),
                value = day, count = maxDay,
                modifier = Modifier.weight(1f),
                format = { if (lunar) lunarDays[it - 1] else stringResource(R.string.birthday_day_value, it) },
            ) { day = it }
        }
        if (lunar) {
            SettingsSwitchRow(
                label = stringResource(R.string.birthday_leap_month),
                checked = leap,
                onCheckedChange = { leap = it },
                hint = if (leap) stringResource(R.string.birthday_leap_month_hint) else null,
                collapseLongHint = false,
            )
        }
        if (selected != null && nextDate != null) {
            val date = nextDate.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale))
            Text(
                stringResource(
                    if (nextDate == today) R.string.birthday_today else R.string.birthday_next,
                    if (lunar) "$solarTitle $date" else date,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
        }
        PrimaryPillButton(
            text = if (selected != null && selected == birthday) {
                stringResource(R.string.birthday_saved, birthdayLabel(selected))
            } else stringResource(R.string.birthday_save),
            enabled = selected != null && selected != birthday && nextDate != null && !saving,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            onClick = { selected?.let { save(it) } },
        )
    }
    if (failed) SettingsFootnote(stringResource(R.string.birthday_error), MaterialTheme.colorScheme.error)
    SettingsFootnote(stringResource(R.string.birthday_local))
    if (!lunar && month == 2 && day == 29) SettingsFootnote(stringResource(R.string.birthday_leap))
    if (lunar && day == 30) SettingsFootnote(stringResource(R.string.birthday_short_month))
    if (nextDate == null) SettingsFootnote(stringResource(R.string.birthday_range))

    SettingsSectionLabel(stringResource(R.string.birthday_seasons))
    SettingsCard {
        if (nextDate != null) {
            BirthdayPreviewRow(nextDate, onPreview)
            RowDivider(inset = 16.dp)
        }
        SettingsSwitchRow(
            label = stringResource(R.string.cold_start_animation),
            checked = coldStartAnimation,
            onCheckedChange = onToggleColdStartAnimation,
            hint = if (!coldStartAnimation) stringResource(R.string.birthday_intro_off) else null,
            collapseLongHint = false,
        )
    }
    SettingsFootnote(stringResource(R.string.birthday_priority))
    if (birthday != null) {
        SettingsActionRow(
            label = stringResource(R.string.birthday_clear),
            hint = birthdayLabel(birthday),
            enabled = !saving,
            destructive = true,
            onClick = { clearing = true },
        )
        if (clearing) AppConfirmDialog(
            title = stringResource(R.string.birthday_clear_title, birthdayLabel(birthday)),
            message = stringResource(R.string.birthday_clear_note),
            confirmText = stringResource(R.string.birthday_clear),
            destructive = true,
            onDismiss = { clearing = false },
            onConfirm = {
                clearing = false
                save(null)
            },
        )
    }
}

@Composable
private fun BirthdayChoice(
    label: String,
    value: Int,
    count: Int,
    modifier: Modifier,
    format: @Composable (Int) -> String,
    onSelect: (Int) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { open = true }.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    if (value == 0) stringResource(R.string.birthday_select) else format(value),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Icon(AppIcons.ChevronDown, contentDescription = null, modifier = Modifier.size(18.dp))
        }
        AppMenu(expanded = open, onDismissRequest = { open = false }, width = 156.dp) {
            LazyColumn(
                modifier = Modifier.heightIn(max = 280.dp),
                state = rememberLazyListState(initialFirstVisibleItemIndex = (value - 3).coerceAtLeast(0)),
            ) {
                items(count) { index ->
                    val option = index + 1
                    AppMenuItem(label = format(option), selected = value == option) {
                        open = false
                        onSelect(option)
                    }
                }
            }
        }
    }
}

@Composable
private fun BirthdayPreviewRow(sample: LocalDate, onPreview: (LocalDate) -> Unit) {
    val theme = splashDay(sample, SplashBirthday(sample))
    val look = theme.look()
    val title = when (theme.season) {
        Season.SPRING -> R.string.birthday_spring
        Season.SUMMER -> R.string.birthday_summer
        Season.AUTUMN -> R.string.birthday_autumn
        Season.WINTER -> R.string.birthday_winter
    }
    Row(
        Modifier.fillMaxWidth().guideAnchor(GuideTarget.BirthdayPreview)
            .background(look.accent.copy(alpha = .10f)).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(painterResource(look.character), contentDescription = null, modifier = Modifier.size(108.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            if (rememberMotionEnabled()) {
                CapsuleButton(
                    text = stringResource(R.string.birthday_preview),
                    leadingIcon = AppIcons.Play,
                    onClick = { onPreview(sample) },
                )
            } else {
                Text(stringResource(R.string.birthday_motion_off), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun SplashPreviewDialog(value: LocalDate?, onFinished: () -> Unit) {
    Dialog(
        onDismissRequest = onFinished,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        ApplyDialogSystemBars()
        val view = LocalView.current
        SideEffect { (view.parent as? DialogWindowProvider)?.window?.setDimAmount(0f) }
        SplashIntroOverlay(onFinished = onFinished, birthday = value?.let { SplashBirthday(it) }, date = value ?: LocalDate.now())
    }
}
