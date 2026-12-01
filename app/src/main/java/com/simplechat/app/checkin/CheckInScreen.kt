package com.simplechat.app.checkin

import android.Manifest
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.userMessage
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuDivider
import com.simplechat.app.ui.common.AppTextInputDialog
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.JournalImageViewer
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.dashedBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.settings.ChoiceDialog
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsFootnote
import com.simplechat.app.ui.settings.SettingsNavRow
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.settings.SettingsSwitchRow
import com.simplechat.app.ui.settings.SettingsTopBar
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal val TimeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/**
 * 每日打卡页，自上而下：今晚的打卡 → 打卡进度（连续 + 里程碑）→ 月历 → 提醒 → 联动（聊天 / 语音对话）。
 * 每个数字只在一处出现；少用的动作（重拍、撤销、测试提醒）收在右上角「更多」里。
 * 抽屉底部和通知都能进来。
 *
 * **必须拍照才算打卡**（见 [rememberCheckInCapture]）。
 *
 * @param autoCapture 从通知上的「拍照打卡」进来：页面一出来就拉起相机。
 */
@Composable
fun CheckInScreen(
    modifier: Modifier = Modifier,
    autoCapture: Boolean = false,
    onAutoCaptureStarted: () -> Unit = {},
) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    val container = remember { (context.applicationContext as App).container }
    val store = container.checkInStore
    val state by store.flow.collectAsState(initial = store.read())

    /*
     * 当前这一次打卡：哪一天的、到没到点、还能不能补。时间推着走，没有存储变化来通知，
     * 所以在到点 / 过时限的那一刻自己醒来重算（最长睡一分钟，休眠或改了系统时间也能自己纠正）。
     * CheckInWindow 是值类型，重算出同样的结果不会触发重组。
     */
    var window by remember {
        mutableStateOf(CheckInSchedule.currentWindow(ZonedDateTime.now(), state.reminderTime, state.graceHours))
    }
    LaunchedEffect(state.reminderTime, state.graceHours) {
        while (true) {
            val now = ZonedDateTime.now()
            window = CheckInSchedule.currentWindow(now, state.reminderTime, state.graceHours)
            val next = if (window.open) window.closesAt else window.opensAt
            delay((Duration.between(now, next).toMillis() + 500).coerceIn(500L, 60_000L))
        }
    }
    val today = window.day
    val days = state.records.keys
    val record = state.records[today]
    val streak = CheckInSchedule.streak(days, today)
    val reminderTime = state.reminderTime.format(TimeFormat)

    // ── 每日奖励图 ────────────────────────────────────────
    val rewardStore = container.rewardStore
    val rewardEngine = container.rewardEngine
    val reward by rewardStore.flow.collectAsState(initial = rewardStore.read())
    val rewardStatus by rewardEngine.status.collectAsState()
    /** null = 配置还没读出来，这时不下「未配置」的结论，免得闪一下警告。 */
    val mediaConfig by container.mediaConfigStore.flow.collectAsState(initial = null)
    val readiness = mediaConfig?.let { RewardReadiness.of(reward.settings, it.imageApiKey) }
    val todayReward = reward.images[today]
    var rewardSettingsOpen by rememberSaveable { mutableStateOf(false) }
    /** 打开了哪一天的「奖励图 + 打卡照」大图。 */
    var viewingDay by remember { mutableStateOf<LocalDate?>(null) }

    // 进页面时今晚的图还没有就先冲洗：打卡前看到的是它的模糊版。
    // 引擎自己去重、限次（自动每天最多 3 次），这里放心多调。
    LaunchedEffect(today, readiness, todayReward == null, rewardSettingsOpen) {
        if (!rewardSettingsOpen && readiness == RewardReadiness.READY && todayReward == null) {
            rewardEngine.prepare(today)
        }
    }

    var canNotify by remember { mutableStateOf(CheckInReminder.canPostNotifications(context)) }
    var canExact by remember { mutableStateOf(CheckInReminder.canScheduleExact(context)) }
    /** 这次进页面后弹过系统的通知权限框没有。弹过还没开，再点就只能去系统设置了。 */
    var askedNotify by rememberSaveable { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> canNotify = granted }

    // 权限行要能"去开 → 回来就消失"：每次回到页面重查一遍
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event != Lifecycle.Event.ON_RESUME) return@LifecycleEventObserver
            // 从后台回来：锁和解锁以此刻为准，不等下一次定时醒来
            val settings = store.read()
            window = CheckInSchedule.currentWindow(ZonedDateTime.now(), settings.reminderTime, settings.graceHours)
            canNotify = CheckInReminder.canPostNotifications(context)
            val exact = CheckInReminder.canScheduleExact(context)
            // 刚拿到精确闹钟权限：按精确方式重排今晚的提醒
            if (exact && !canExact && store.read().enabled) CheckInReminder.schedule(context)
            canExact = exact
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    fun requestNotifyIfNeeded() {
        if (!canNotify && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            askedNotify = true
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** 权限行的点击：系统框还能弹就先弹，弹过了就去系统设置。 */
    fun fixNotify() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !askedNotify) {
            requestNotifyIfNeeded()
        } else {
            openSystemSettings(
                context,
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            )
        }
    }

    fun fixExact() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            openSystemSettings(
                context,
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")),
            )
        }
    }

    // ── 拍照打卡 ──────────────────────────────────────────
    /** 打卡结果那句话；成功是庆祝，失败是原因。 */
    var notice by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    /** 正在看哪一天的打卡照片大图。 */
    var previewDay by remember { mutableStateOf<LocalDate?>(null) }
    var editingProjectName by rememberSaveable { mutableStateOf(false) }
    val projectTitle = state.projectName.ifBlank { stringResource(R.string.med_title) }
    var graceDialog by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    // Remember whether this camera launch can unlock a seal, including across camera recreation.
    var sealedCaptureDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var revealDay by remember { mutableStateOf<LocalDate?>(null) }
    val capture = rememberCheckInCapture { result ->
        val sealedDay = sealedCaptureDay
        sealedCaptureDay = null
        notice = result.message(context) to (result is CheckInCaptureResult.Success)
        // 打卡时图还没好（没提前冲洗、或之前失败了）：现在补上，好了就直接是揭晓状态
        if (result is CheckInCaptureResult.Success) {
            if (sealedDay == result.day.toEpochDay() && !rewardSettingsOpen) revealDay = result.day
            rewardEngine.prepare(result.day)
        }
    }
    fun takePhoto() {
        val snapshot = store.read()
        val captureDay = CheckInSchedule.currentWindow(ZonedDateTime.now(), snapshot.reminderTime, snapshot.graceHours).day
        val rewards = rewardStore.read()
        sealedCaptureDay = captureDay.toEpochDay().takeIf {
            captureDay !in snapshot.records && rewards.settings.enabled && captureDay in rewards.images
        }
        notice = null
        capture.launch()
    }

    LaunchedEffect(autoCapture) {
        if (autoCapture) {
            onAutoCaptureStarted()
            takePhoto()
        }
    }

    if (rewardSettingsOpen) {
        RewardSettingsScreen(
            state = reward,
            config = mediaConfig,
            onBack = { rewardSettingsOpen = false },
            modifier = modifier,
        )
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .paper(),
    ) {
        SettingsTopBar(
            title = projectTitle,
            // 少用的动作收进「更多」：测试提醒、重拍、撤销 —— 以前各占一行，挤掉了真正常看的内容
            action = {
                Box {
                    TopBarCircleButton(
                        icon = AppIcons.More,
                        contentDescription = stringResource(R.string.med_more),
                        onClick = { menuOpen = true },
                    )
                    AppMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        AppMenuItem(stringResource(R.string.checkin_rename_project), AppIcons.Edit) {
                            menuOpen = false
                            editingProjectName = true
                        }
                        if (record != null) {
                            AppMenuItem(stringResource(R.string.med_retake), AppIcons.Camera) {
                                menuOpen = false
                                if (!capture.saving) takePhoto()
                            }
                        }
                        if (reward.settings.enabled && readiness == RewardReadiness.READY &&
                            rewardStatus[today] != RewardStatus.Generating
                        ) {
                            AppMenuItem(stringResource(R.string.med_reward_regenerate), AppIcons.Refresh) {
                                menuOpen = false
                                rewardEngine.prepare(today, manual = true, replace = true)
                            }
                        }
                        AppMenuItem(stringResource(R.string.med_test), AppIcons.CircleCheck) {
                            menuOpen = false
                            if (canNotify) CheckInReminder.showNotification(context) else fixNotify()
                        }
                        if (record != null) {
                            AppMenuDivider()
                            AppMenuItem(stringResource(R.string.med_undo), AppIcons.Trash, destructive = true) {
                                menuOpen = false
                                if (!capture.saving) {
                                    notice = null
                                    revealDay = null
                                    store.undo(today)
                                }
                            }
                        }
                    }
                }
            },
        )
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = Space.ContentMaxWidth)
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.size(8.dp))
            // 开了奖励图且能生成（或今晚的已经有了）：今日卡换成奖励卡；没配置好就还是原来的拍照圈 + 一句提示
            if (reward.settings.enabled && (readiness == RewardReadiness.READY || todayReward != null)) {
                RewardCard(
                    image = todayReward?.let { rewardStore.file(it.file) },
                    milestone = todayReward?.milestone,
                    status = rewardStatus[today],
                    record = record,
                    photo = record?.let { store.photoFile(it) },
                    saving = capture.saving,
                    window = window,
                    reveal = revealDay == today,
                    onRevealFinished = { if (revealDay == today) revealDay = null },
                    onTakePhoto = ::takePhoto,
                    onOpenReward = { viewingDay = today },
                    onOpenPhoto = { previewDay = today },
                    onPrepare = { rewardEngine.prepare(today, manual = true) },
                )
                // 已经有图时「重新生成」失败：旧图还在，原因写在下面
                val failed = rewardStatus[today] as? RewardStatus.Failed
                if (todayReward != null && failed != null) {
                    SettingsFootnote(
                        stringResource(R.string.med_reward_failed, failed.error.userMessage()),
                        colors.danger,
                    )
                }
            } else {
                TodayCard(
                    record = record,
                    photo = record?.let { store.photoFile(it) },
                    saving = capture.saving,
                    window = window,
                    onTakePhoto = ::takePhoto,
                    onOpenPhoto = { previewDay = today },
                )
                if (reward.settings.enabled) {
                    when (readiness) {
                        RewardReadiness.NO_KEY -> SettingsFootnote(stringResource(R.string.med_reward_unset_key), colors.warningText)
                        RewardReadiness.NO_SUBJECT -> SettingsFootnote(stringResource(R.string.med_reward_unset_subject), colors.warningText)
                        else -> Unit
                    }
                }
            }
            notice?.let { (text, success) ->
                if (success) CelebrateBar(text) else SettingsFootnote(text, colors.danger)
            }

            SettingsSectionLabel(stringResource(R.string.med_section_progress))
            ProgressCard(days = days, streak = streak)

            SettingsSectionLabel(
                stringResource(if (reward.settings.enabled) R.string.med_section_album else R.string.med_section_calendar),
            )
            CalendarCard(
                days = days,
                today = today,
                // 只给打过卡的日子：没打卡的那天图不揭晓（今晚的也一样）
                rewards = reward.images.filterKeys { it in days }.mapValues { rewardStore.file(it.value.file) },
                onDayClick = { day ->
                    if (day in reward.images) viewingDay = day else previewDay = day
                },
            )

            SettingsSectionLabel(stringResource(R.string.med_section_reminder))
            SettingsCard {
                SettingsSwitchRow(
                    label = stringResource(R.string.med_reminder_switch, reminderTime),
                    hint = stringResource(R.string.med_reminder_hint),
                    icon = AppIcons.CircleCheck,
                    checked = state.enabled,
                    onCheckedChange = { on ->
                        CheckInReminder.setEnabled(context, on)
                        if (on) requestNotifyIfNeeded()
                    },
                )
                RowDivider(inset = 16.dp)
                SettingsNavRow(
                    icon = null,
                    label = stringResource(R.string.med_reminder_time),
                    value = reminderTime,
                    onClick = {
                        TimePickerDialog(
                            context,
                            { _, hour, minute -> CheckInReminder.setReminderTime(context, LocalTime.of(hour, minute)) },
                            state.reminderTime.hour,
                            state.reminderTime.minute,
                            DateFormat.is24HourFormat(context),
                        ).show()
                    },
                )
                RowDivider(inset = 16.dp)
                SettingsNavRow(
                    icon = null,
                    label = stringResource(R.string.med_grace_label),
                    value = pluralStringResource(R.plurals.med_grace_value, state.graceHours, state.graceHours),
                    onClick = { graceDialog = true },
                )
            }
            if (!canNotify || !canExact) {
                SettingsSectionLabel(stringResource(R.string.v3_med_permission_section))
                SettingsCard {
                    if (!canNotify) {
                        PermissionRow(
                            label = stringResource(R.string.med_permission_notify),
                            hint = stringResource(R.string.med_permission_notify_hint),
                            onClick = ::fixNotify,
                        )
                    }
                    if (!canNotify && !canExact) RowDivider(inset = 16.dp)
                    if (!canExact) {
                        PermissionRow(
                            label = stringResource(R.string.med_permission_exact),
                            hint = stringResource(R.string.med_permission_exact_hint),
                            onClick = ::fixExact,
                        )
                    }
                }
            }

            SettingsSectionLabel(stringResource(R.string.med_section_link))
            SettingsCard {
                val gateLabels = CheckInGate.entries.associateWith { stringResource(it.labelRes) }
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.med_link_chat), style = MaterialTheme.typography.titleSmall)
                    SegmentedSwitch(
                        options = CheckInGate.entries,
                        selected = state.gate,
                        onSelect = store::setGate,
                        label = gateLabels::getValue,
                        height = 48.dp,
                    )
                }
                RowDivider()
                // 语音对话始终只提醒，避免弹窗打断本轮。
                InfoRow(
                    icon = AppIcons.Mic,
                    label = stringResource(R.string.med_link_voice),
                    value = stringResource(if (state.gate == CheckInGate.OFF) R.string.med_gate_off else R.string.med_gate_remind),
                )
            }
            SettingsFootnote(stringResource(state.gate.hintRes))
            if (!state.enabled && state.gate != CheckInGate.OFF) {
                SettingsFootnote(stringResource(R.string.med_gate_needs_reminder), colors.warningText)
            }

            SettingsSectionLabel(stringResource(R.string.reward_settings_title))
            SettingsCard {
                SettingsNavRow(
                    icon = AppIcons.Image,
                    label = stringResource(R.string.med_link_reward),
                    value = stringResource(
                        when (readiness) {
                            RewardReadiness.OFF -> R.string.med_gate_off
                            RewardReadiness.NO_KEY, RewardReadiness.NO_SUBJECT -> R.string.med_reward_unset
                            RewardReadiness.READY -> R.string.med_reward_on
                            null -> if (reward.settings.enabled) R.string.med_reward_on else R.string.med_gate_off
                        },
                    ),
                    onClick = { revealDay = null; rewardSettingsOpen = true },
                )
            }
            SettingsFootnote(stringResource(R.string.med_window_note))

            Spacer(Modifier.size(32.dp))
            Spacer(Modifier.navigationBarsPadding())
        }
    }

    previewDay?.let { day ->
        val dayRecord = state.records[day]
        if (dayRecord != null) {
            PhotoDialog(dayRecord, store.photoFile(dayRecord), onDismiss = { previewDay = null })
        } else {
            SideEffect { previewDay = null }
        }
    }

    viewingDay?.takeIf { previewDay == null }?.let { day ->
        val dayRecord = state.records[day]
        val image = reward.images[day]
        // 没打卡的那天不揭晓；撤销了打卡也立刻收起
        if (dayRecord != null && image != null) {
            RewardDialog(
                day = day,
                reward = rewardStore.file(image.file),
                info = image,
                record = dayRecord,
                photo = store.photoFile(dayRecord),
                onOpenPhoto = { previewDay = day },
                onDismiss = { viewingDay = null },
            )
        } else {
            SideEffect { viewingDay = null }
        }
    }

    if (editingProjectName) {
        AppTextInputDialog(
            title = stringResource(R.string.checkin_rename_project),
            initial = state.projectName,
            placeholder = stringResource(R.string.med_title),
            onDismiss = { editingProjectName = false },
            onConfirm = { name ->
                store.setProjectName(name)
                editingProjectName = false
            },
        )
    }
    if (graceDialog) {
        ChoiceDialog(
            title = stringResource(R.string.med_grace_label),
            options = CheckInSchedule.GRACE_OPTIONS.map { hours ->
                hours to pluralStringResource(R.plurals.med_grace_value, hours, hours)
            },
            selected = state.graceHours,
            onDismiss = { graceDialog = false },
            onSelect = { picked ->
                graceDialog = false
                store.setGraceHours(picked)
            },
        )
    }
}

private val CheckInGate.labelRes: Int
    get() = when (this) {
        CheckInGate.OFF -> R.string.med_gate_off
        CheckInGate.REMIND -> R.string.med_gate_remind
        CheckInGate.STRICT -> R.string.med_gate_strict
    }

private val CheckInGate.hintRes: Int
    get() = when (this) {
        CheckInGate.OFF -> R.string.med_gate_hint_off
        CheckInGate.REMIND -> R.string.med_gate_hint_remind
        CheckInGate.STRICT -> R.string.med_gate_hint_strict
    }

/** 打卡成功的那句庆祝：带图标的浅色条，比普通脚注醒目。 */
@Composable
private fun CelebrateBar(text: String) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .hardShadow(SketchShapes.CardNeat, offsetX = 2.dp, offsetY = 3.dp)
            .crayonBorder(SketchShapes.CardNeat, colors.crayonLine, width = 1.3.dp, seed = 47)
            .clip(SketchShapes.CardNeat)
            .paper(colors.capsuleSelected)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = AppIcons.Sparkles,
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

@Composable
private fun PermissionRow(label: String, hint: String, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
            .background(colors.warning.copy(alpha = 0.10f)).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.Info, null, tint = colors.warningText, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.titleSmall, color = colors.warningText)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = colors.actionText)
        }
        Icon(AppIcons.ChevronRight, null, tint = colors.warningText, modifier = Modifier.size(20.dp))
    }
}

/** 今日卡的标题：打卡中 / 已打卡 / 还没到点 / 等你打卡。 */
@Composable
internal fun checkInTitle(saving: Boolean, record: CheckInRecord?, window: CheckInWindow): String = stringResource(
    when {
        saving -> R.string.med_saving
        record != null -> R.string.med_today_done
        !window.open -> R.string.med_today_waiting
        else -> R.string.med_today_pending
    },
)

/**
 * 今日卡标题下的小字：已打卡 → 打卡时间；还没到点 → 几点开放；能打 → [hint] 加上最晚时刻。
 *
 * 最晚时刻只写钟点不写"明天"：页面开着跨过零点时，相对说法会过期，钟点不会。
 */
@Composable
internal fun checkInDetail(record: CheckInRecord?, window: CheckInWindow, hint: String): String = when {
    record != null -> {
        val time = Instant.ofEpochMilli(record.at).atZone(ZoneId.systemDefault()).format(TimeFormat)
        stringResource(R.string.med_checked_at, time)
    }
    !window.open -> stringResource(R.string.med_opens_at, window.opensAt.format(TimeFormat))
    else -> hint + "\n" + stringResource(R.string.med_deadline, window.closesAt.format(TimeFormat))
}

/**
 * 大圆圈：没打卡时是空心相机圈，点一下拍照；打卡后圆圈里就是那张照片，右下角一个对勾。
 * 还没到打卡时间：圈变灰、点不动，下面写几点开放 —— 到点之前不能打卡。
 *
 * 连续天数不在这里重复 —— 下面的进度卡就是讲它的。
 */
@Composable
private fun TodayCard(
    record: CheckInRecord?,
    photo: File?,
    saving: Boolean,
    window: CheckInWindow,
    onTakePhoto: () -> Unit,
    onOpenPhoto: () -> Unit,
) {
    val colors = LocalChatColors.current
    val accent = MaterialTheme.colorScheme.primary
    val cameraLabel = stringResource(R.string.med_check_in)
    val photoLabel = stringResource(R.string.med_photo_cd)
    val locked = record == null && !window.open
    val thumb = rememberPhoto(photo, maxSide = 400)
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
                            .crayonBorder(CircleShape, colors.crayonLine, width = 1.3.dp, seed = 28)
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
                text = checkInTitle(saving, record, window),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = checkInDetail(record, window, hint = stringResource(R.string.med_tap_to_check_in)),
                style = MaterialTheme.typography.bodySmall,
                color = colors.actionText,
                textAlign = TextAlign.Center,
            )
        }
    }
}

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
private fun ProgressCard(days: Set<LocalDate>, streak: Int) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val dark = LocalIsDarkTheme.current
    val accent = scheme.primary
    val accentInk = Color(
        ColorUtils.blendARGB(accent.toArgb(), if (dark) scheme.onSurface.toArgb() else 0xFF261D18.toInt(), if (dark) 0.26f else 0.45f),
    )
    val tint = Color(ColorUtils.blendARGB(colors.pageBackground.toArgb(), accent.toArgb(), if (dark) 0.24f else 0.18f))
    val best = CheckInSchedule.bestStreak(days)
    val next = CheckInSchedule.nextMilestone(streak)
    val progress = CheckInSchedule.milestoneProgress(streak)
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
                val milestones = CheckInSchedule.MILESTONES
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

/** 只读的一行：图标 + 标题 + 右侧取值，不可点（没有箭头，但给箭头留了位，值和上面的可点行右对齐）。 */
@Composable
private fun InfoRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, value: String) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(21.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.actionText,
            maxLines = 1,
        )
        Spacer(Modifier.width(16.dp))
    }
}

/** 打开系统设置页；个别 ROM 没有对应页面时退到本 App 的详情页。 */
private fun openSystemSettings(context: Context, intent: Intent) {
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
            )
        }
    }
}

/**
 * 月历：实心 = 当天拍照打过卡；今天描边。左右翻月，最早翻到第一次打卡的那个月。
 * 开了奖励图后它就是相册：打过卡、有奖励图的日子显示成那张图的小圆片，点开看大图。
 *
 * @param rewards 只含**已揭晓**的（打过卡的日子）。
 */
@Composable
private fun CalendarCard(
    days: Set<LocalDate>,
    today: LocalDate,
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
    val progress = CheckInSchedule.monthProgress(days, month, today)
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
                if (done || isToday) Modifier.crayonBorder(shape, accent, width = 1.25.dp, seed = day.dayOfMonth)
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

/** 点打卡照片看大图。 */
@Composable
private fun PhotoDialog(record: CheckInRecord, file: File, onDismiss: () -> Unit) {
    val image = rememberPhoto(file, maxSide = 1600)
    val locale = LocalConfiguration.current.locales[0]
    val checkedAt = Instant.ofEpochMilli(record.at).atZone(ZoneId.systemDefault())
    val date = checkedAt.format(DateTimeFormatter.ofPattern(stringResource(R.string.med_day_title), locale))
    val time = checkedAt.format(TimeFormat)
    JournalImageViewer(
        title = stringResource(R.string.v3_med_photo_view),
        subtitle = "$date · $time",
        onDismiss = onDismiss,
        footer = { Text(stringResource(R.string.v3_med_photo_local), style = MaterialTheme.typography.bodySmall) },
    ) { zoom ->
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = stringResource(R.string.med_photo_cd),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                }.clickable(onClick = onDismiss),
            )
        } else {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        }
    }
}

/** 后台按需降采样解码照片。文件不在了就返回 null（圆圈里留空，但打卡记录仍在）。 */
@Composable
internal fun rememberPhoto(file: File?, maxSide: Int): ImageBitmap? = key(file, maxSide) {
    produceState<ImageBitmap?>(initialValue = null) {
        if (file != null) value = withContext(Dispatchers.IO) { decodeSampled(file, maxSide) }
    }.value
}

private fun decodeSampled(file: File, maxSide: Int): ImageBitmap? {
    if (!file.exists()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    var longest = max(bounds.outWidth, bounds.outHeight)
    while (longest / 2 >= maxSide) {
        sample *= 2
        longest /= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeFile(file.path, options)?.asImageBitmap()
}

@Preview(name = "CheckIn journal", widthDp = 360)
@Preview(name = "CheckIn journal at night", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun CheckInCardsPreview() {
    val today = LocalDate.of(2026, 11, 29)
    val opens = today.atTime(22, 0).atZone(ZoneId.systemDefault())
    val window = CheckInWindow(today, opens, opens.plusHours(12), open = true)
    val days = (1L..6L).map { today.minusDays(it) }.toSet()
    SimpleChatTheme {
        Column(
            Modifier.fillMaxWidth().paper().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TodayCard(null, null, false, window, onTakePhoto = {}, onOpenPhoto = {})
            ProgressCard(days, streak = 6)
            CalendarCard(days, today)
        }
    }
}
