package com.simplechat.app.medication

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.LruCache
import android.widget.Toast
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
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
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
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.JournalImageViewer
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.common.asLoadedImage
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.selectedEdge
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.dashedBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.TourReplayButton
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.guide.LocalGuideReady
import com.simplechat.app.ui.guide.LocalTabTourRequested
import com.simplechat.app.ui.guide.hasCompletedPageGuide
import com.simplechat.app.ui.guide.TourLink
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
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val TimeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/**
 * 每日事宜打卡页，自上而下：事项快捷条 → 今日打卡 → 打卡进度（连续 + 里程碑）→ 月历 → 每日事宜与提醒 → 联动（聊天 / 语音对话）。
 * 每个数字只在一处出现；少用的动作（设置事项名称、重拍、撤销、测试提醒）收在右上角「更多」里。
 * 抽屉底部和通知都能进来。
 *
 * **必须拍照才算打卡**（见 [rememberMedicationCapture]）。
 *
 * @param autoCapture 从通知上的「拍照打卡」进来：页面一出来就拉起相机。
 */
@Composable
fun MedicationScreen(
    modifier: Modifier = Modifier,
    autoCapture: Boolean = false,
    onAutoCaptureStarted: () -> Unit = {},
    pendingRevealDay: LocalDate? = null,
    onRevealDayHandled: () -> Unit = {},
    rewardPageRequest: Boolean? = null,
    onRewardPageConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val colors = LocalChatColors.current
    val container = remember { (context.applicationContext as App).container }
    val store = container.medicationStore
    val state by store.flow.collectAsState(initial = remember(store) { store.read() })

    /*
     * 当前这一次打卡窗口：哪一天的、到没到点、还能不能补。时间推着走，没有存储变化来通知，
     * 所以在到点 / 过时限的那一刻自己醒来重算（最长睡一分钟，休眠或改了系统时间也能自己纠正）。
     * Dose 是值类型，重算出同样的结果不会触发重组。
     */
    var dose by remember(state.reminderTime, state.graceHours, state.anytime) {
        mutableStateOf(state.todayDose(ZonedDateTime.now()))
    }
    LaunchedEffect(state.reminderTime, state.graceHours, state.anytime) {
        while (true) {
            val now = ZonedDateTime.now()
            dose = state.todayDose(now)
            val next = when {
                dose.expired -> MedicationSchedule.preparationAt(dose.day.plusDays(1), now.zone)
                dose.open -> dose.closesAt
                else -> dose.opensAt
            }
            delay((Duration.between(now, next).toMillis() + 500).coerceIn(500L, 60_000L))
        }
    }
    val today = dose.day
    val progressDay = if (dose.expired) today.plusDays(1) else today
    val days = state.records.keys
    val record = state.records[today]
    val streak = MedicationSchedule.streak(state.streakDays, progressDay)
    val reminderTime = state.reminderTime.format(TimeFormat)
    val modeLabel = stringResource(if (state.anytime) R.string.daily_window_anytime else R.string.daily_window_scheduled)
    val windowLabel = dose.windowLabel()

    // ── 每日奖励图 ────────────────────────────────────────
    val rewardStore = container.rewardStore
    val rewardEngine = container.rewardEngine
    val zineStore = container.zineStore
    val scope = rememberCoroutineScope()
    val galleryPermission = rememberGalleryPermission()
    val reward by rewardStore.flow.collectAsState(initial = remember(rewardStore) { rewardStore.read() })
    val rewardStatus by rewardEngine.status.collectAsState()
    /** null = 配置还没读出来，这时不下「未配置」的结论，免得闪一下警告。 */
    val mediaConfig by container.mediaConfigStore.flow.collectAsState(initial = null)
    val readiness = mediaConfig?.let { RewardReadiness.of(reward.settings, it.effectiveImageApiKey) }
    val todayReward = reward.images[today]
    val missed = dose.expired && record == null
    var rewardPageVisible by rememberSaveable { mutableStateOf(false) }
    val rewardSettingsOpen = rewardPageRequest ?: rewardPageVisible
    LaunchedEffect(rewardPageRequest) {
        rewardPageRequest?.let {
            rewardPageVisible = it
            onRewardPageConsumed()
        }
    }
    /** 打开了哪一天的「奖励图 + 打卡照」大图。 */
    var viewingDay by remember { mutableStateOf<LocalDate?>(null) }
    val redraw = remember(today, viewingDay, rewardSettingsOpen, missed && viewingDay == null) {
        RewardRedrawConfirmation { day ->
            if (store.read().canRequestReward(day, ZonedDateTime.now())) {
                viewingDay = null
                rewardEngine.prepare(day, manual = true, replace = true)
            }
        }
    }
    fun canRedraw(day: LocalDate) =
        readiness == RewardReadiness.READY && rewardStatus[day] != RewardStatus.Generating

    /** 存在未保存的年度待清理奖励图时弹出的警告计划。 */
    var pendingCleanupPlan by remember { mutableStateOf<MedicationRetention.AnnualRewardCleanupPlan?>(null) }
    var cleanupDismissed by rememberSaveable { mutableStateOf(false) }
    var cleanupBusy by remember { mutableStateOf(false) }
    var cleanupProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    // 进页面时今晚的图还没有就先冲洗：打卡前看到的是它的模糊版。
    // 引擎自己去重、限次（自动每天最多 3 次），这里放心多调。
    LaunchedEffect(today, missed, readiness, todayReward == null, rewardSettingsOpen) {
        if (!rewardSettingsOpen && !missed && readiness == RewardReadiness.READY && todayReward == null) {
            rewardEngine.prepare(today)
        }
    }

    var canNotify by remember { mutableStateOf(MedicationReminder.canPostNotifications(context)) }
    var canExact by remember { mutableStateOf(MedicationReminder.canScheduleExact(context)) }
    /** 这次进页面后弹过系统的通知权限框没有。弹过还没开，再点就只能去系统设置了。 */
    var askedNotify by rememberSaveable { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> canNotify = granted }

    // 权限行要能"去开 → 回来就消失"：每次回到页面重查一遍
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, state.reminderTime, state.graceHours, state.anytime) {
        val observer = LifecycleEventObserver { _, event ->
            if (event != Lifecycle.Event.ON_RESUME) return@LifecycleEventObserver
            // 从后台回来：锁和解锁以此刻为准，不等下一次定时醒来
            val settings = store.read()
            dose = settings.todayDose(ZonedDateTime.now())
            canNotify = MedicationReminder.canPostNotifications(context)
            val exact = MedicationReminder.canScheduleExact(context)
            // 刚拿到精确闹钟权限：按精确方式重排今晚的提醒
            if (exact && !canExact && store.read().enabled) MedicationReminder.schedule(context)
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
    var notice by remember(today) { mutableStateOf<Pair<String, Boolean>?>(null) }
    /** 正在看哪一天的打卡照片大图。 */
    var previewDay by remember { mutableStateOf<LocalDate?>(null) }
    var dailyTourDone by remember(context) { mutableStateOf(context.hasCompletedPageGuide(TourChapter.DAILY)) }
    var intro by rememberSaveable { mutableStateOf(false) }
    var projectDialog by rememberSaveable { mutableStateOf(false) }
    var windowDialog by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val projectName = state.visibleGoal
    val pageTitle = projectName.ifEmpty { stringResource(R.string.checkin_default_title) }
    // Remember whether this camera launch can unlock a seal, including across camera recreation.
    var sealedCaptureDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var revealDay by remember { mutableStateOf<LocalDate?>(null) }
    LaunchedEffect(pendingRevealDay) {
        pendingRevealDay?.let { day ->
            if (day in store.read().records) {
                if (day == today && reward.settings.enabled) revealDay = day else viewingDay = day
            }
            onRevealDayHandled()
        }
    }
    val capture = rememberMedicationCapture { result ->
        val sealedDay = sealedCaptureDay
        sealedCaptureDay = null
        notice = result.message(context) to (result is MedicationCaptureResult.Success)
        if (result is MedicationCaptureResult.Success) {
            if (sealedDay == result.day.toEpochDay() && !rewardSettingsOpen) revealDay = result.day
        }
    }
    fun takePhoto() {
        val snapshot = store.read()
        val captureDay = snapshot.todayDose(ZonedDateTime.now()).day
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

    // 进打卡页自动维护本地存储：
    // 1) 超过 30 天的打卡证明图自动删原图、替换为默认打卡徽章（先保护周刊引用）；
    // 2) 静默清理已过期且永远不会揭晓的漏打卡预生成奖励图；
    // 3) 每年检查往年 1–9 月普通奖励图（里程碑永久豁免）：全部已下载则静默清理，否则弹窗提醒。
    LaunchedEffect(today, rewardSettingsOpen) {
        if (rewardSettingsOpen) return@LaunchedEffect
        val cleanupOutcome = withContext(Dispatchers.IO) {
            val protectZine: (String, File) -> Unit = { name, file ->
                zineStore.preserveExternalImage(name, file)
            }
            store.archiveExpiredPhotos(today, protectZine)
            val freshState = store.read()
            val freshReward = rewardStore.read()
            val expiredUnrevealed = MedicationRetention.expiredUnrevealedRewardDays(
                images = freshReward.images,
                checkedInDays = freshState.records.keys,
                currentDoseDay = today,
            )
            if (expiredUnrevealed.isNotEmpty()) {
                rewardStore.deleteImages(expiredUnrevealed, protectZine)
            }
            val afterReward = rewardStore.read()
            val plan = MedicationRetention.planAnnualRewardCleanup(
                images = afterReward.images,
                downloadedDays = afterReward.downloadedDays,
                checkedInDays = freshState.records.keys,
                today = today,
            )
            when {
                plan.canAutoCleanSilently -> {
                    val removed = rewardStore.deleteImages(plan.candidates, protectZine)
                    removed to null
                }
                plan.needsWarning -> 0 to plan
                else -> 0 to null
            }
        }
        val (autoRemoved, warningPlan) = cleanupOutcome
        if (autoRemoved > 0 && notice == null) {
            notice = resources.getString(R.string.med_reward_auto_cleaned, autoRemoved) to true
        }
        if (warningPlan != null && !cleanupDismissed) {
            pendingCleanupPlan = warningPlan
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        // 奖励设置以覆盖层渲染，保留打卡页状态与滚动位置；覆盖期间跳过底层测量与放置
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layout { measurable, constraints ->
                    if (rewardSettingsOpen) {
                        layout(constraints.constrainWidth(0), constraints.constrainHeight(0)) {}
                    } else {
                        val placeable = measurable.measure(constraints)
                        layout(placeable.width, placeable.height) {
                            placeable.placeRelative(0, 0)
                        }
                    }
                },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .paper(),
            ) {
        var replayTour by rememberSaveable { mutableStateOf(false) }
        val pageReady = LocalGuideReady.current && !intro && !projectDialog &&
            !autoCapture && !rewardSettingsOpen && !menuOpen && !capture.saving && !windowDialog &&
            pendingCleanupPlan == null && pendingRevealDay == null && revealDay == null &&
            previewDay == null && viewingDay == null && redraw.pendingDay == null
        val visiting = LocalTabTourRequested.current
        // 教学弹窗已淡出，且打卡页转场已完成。跟随奖励链接时，等回到打卡页再询问。
        val offerGoal = pageReady && visiting && dailyTourDone && !replayTour && !state.privacyEnabled
        LaunchedEffect(offerGoal) {
            if (offerGoal && store.needsGoalGuide()) intro = true
        }
        PageGuide(
            TourChapter.DAILY,
            ready = pageReady && (replayTour || (visiting && !dailyTourDone)),
            replay = replayTour,
        ) { link ->
            dailyTourDone = true
            replayTour = false
            if (link == TourLink.REWARD) rewardPageVisible = true
        }
        SettingsTopBar(
            title = pageTitle,
            // 少用的动作收进「更多」：设置事项名称、测试提醒、重拍、撤销
            action = {
                TourReplayButton { replayTour = true }
                Box {
                    TopBarCircleButton(
                        icon = AppIcons.More,
                        contentDescription = stringResource(R.string.med_more),
                        onClick = { menuOpen = true },
                    )
                    AppMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (!state.privacyEnabled) AppMenuItem(stringResource(R.string.daily_goal_title), AppIcons.Edit) {
                            menuOpen = false
                            projectDialog = true
                        }
                        if (record != null && dose.open) {
                            AppMenuItem(stringResource(R.string.med_retake), AppIcons.Camera) {
                                menuOpen = false
                                if (!capture.saving) takePhoto()
                            }
                        }
                        if (!missed && canRedraw(today)) {
                            AppMenuItem(stringResource(R.string.med_reward_regenerate), AppIcons.Refresh) {
                                menuOpen = false
                                redraw.request(today)
                            }
                        }
                        AppMenuItem(stringResource(R.string.med_test), AppIcons.Bell) {
                            menuOpen = false
                            if (canNotify) MedicationReminder.showNotification(context) else fixNotify()
                        }
                        if (record != null && !dose.expired) {
                            AppMenuDivider()
                            AppMenuItem(stringResource(R.string.med_undo), AppIcons.Trash, destructive = true) {
                                menuOpen = false
                                if (!capture.saving) {
                                    capture.saving = true
                                    val day = today
                                    scope.launch {
                                        val undone = try {
                                            withContext(Dispatchers.IO) { store.undo(day) }
                                        } finally { capture.saving = false }
                                        if (undone) {
                                            notice = null
                                            revealDay = null
                                            com.simplechat.app.zine.ZineScheduler.onMedicationStateChanged(context, day)
                                        } else notice = resources.getString(R.string.error_write_failed) to false
                                    }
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
            if (!state.privacyEnabled) {
                DailyTaskStrip(projectName, "$modeLabel · $windowLabel") { projectDialog = true }
            }
            Spacer(Modifier.size(10.dp))
            // 开了奖励图且能生成（或今天的已经有了）：今日卡换成奖励卡；没配置好就还是原来的拍照圈 + 一句提示
            if (!missed && reward.settings.enabled && (readiness == RewardReadiness.READY || todayReward != null)) {
                RewardCard(
                    image = todayReward?.let { rewardStore.file(it.file) },
                    milestone = todayReward?.milestone,
                    status = rewardStatus[today],
                    record = record,
                    photo = record?.let(store::realPhotoFile),
                    saving = capture.saving,
                    dose = dose,
                    reveal = revealDay == today,
                    onRevealFinished = { if (revealDay == today) revealDay = null },
                    onTakePhoto = ::takePhoto,
                    onOpenReward = { viewingDay = today },
                    onOpenPhoto = { previewDay = today },
                    onPrepare = {
                        if (store.read().canRequestReward(today, ZonedDateTime.now())) {
                            rewardEngine.prepare(today, manual = true)
                        }
                    },
                    projectName = projectName,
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
                    photo = record?.let(store::realPhotoFile),
                    saving = capture.saving,
                    dose = dose,
                    onTakePhoto = ::takePhoto,
                    onOpenPhoto = { previewDay = today },
                    projectName = projectName,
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

            SettingsSectionLabel(stringResource(R.string.med_section_progress), modifier = Modifier.guideAnchor(GuideTarget.DailyProgress))
            ProgressCard(days = state.streakDays, streak = streak)

            SettingsSectionLabel(
                stringResource(if (reward.settings.enabled) R.string.med_section_album else R.string.med_section_calendar),
            )
            val calendarRewards = remember(reward.images, days, rewardStore) {
                reward.images.filterKeys { it in days }.mapValues { rewardStore.file(it.value.file) }
            }
            CalendarCard(
                days = days,
                today = today,
                progressDay = progressDay,
                // 只给打过卡的日子：没打卡的那天图不揭晓（今晚的也一样）
                rewards = calendarRewards,
                onDayClick = { day ->
                    if (day in reward.images) viewingDay = day else previewDay = day
                },
            )

            SettingsSectionLabel(stringResource(R.string.daily_goal_title))
            SettingsCard {
                if (!state.privacyEnabled) {
                    SettingsNavRow(
                        icon = AppIcons.Edit,
                        label = stringResource(R.string.daily_goal_title),
                        value = projectName.ifEmpty { stringResource(R.string.checkin_default_title) },
                        onClick = { projectDialog = true },
                    )
                    RowDivider(inset = 16.dp)
                }
                SettingsSwitchRow(
                    label = stringResource(R.string.daily_goal_private),
                    hint = stringResource(R.string.daily_goal_private_hint),
                    checked = state.privacyEnabled,
                    onCheckedChange = { hidden ->
                        store.setPrivacyEnabled(hidden)
                        clearMedicationPhotoCache()
                        MedicationReminder.refreshPrivacy(context)
                    },
                )
            }

            SettingsSectionLabel(
                text = stringResource(R.string.med_section_reminder),
                modifier = Modifier.guideAnchor(GuideTarget.DailyReminder),
                help = stringResource(R.string.v3_med_window_note, MedicationSchedule.DAY_BOUNDARY.format(TimeFormat)),
            )
            SettingsCard {
                SettingsNavRow(
                    icon = AppIcons.Sliders,
                    label = stringResource(R.string.daily_window_title),
                    value = modeLabel,
                    hint = windowLabel,
                    onClick = { windowDialog = true },
                )
                RowDivider(inset = 16.dp)
                SettingsSwitchRow(
                    label = stringResource(R.string.med_reminder_switch, reminderTime),
                    hint = stringResource(R.string.med_reminder_hint),
                    icon = AppIcons.Bell,
                    checked = state.enabled,
                    onCheckedChange = { on ->
                        MedicationReminder.setEnabled(context, on)
                        if (on) requestNotifyIfNeeded()
                    },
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

            SettingsSectionLabel(
                text = stringResource(R.string.med_section_link),
                help = stringResource(state.gate.hintRes),
            )
            SettingsCard {
                val gateLabels = MedicationGate.entries.associateWith { stringResource(it.labelRes) }
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.med_link_chat), style = MaterialTheme.typography.titleSmall)
                    SegmentedSwitch(
                        options = MedicationGate.entries,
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
                    value = stringResource(if (state.gate == MedicationGate.OFF) R.string.med_gate_off else R.string.med_gate_remind),
                )
            }
            if (!state.enabled && state.gate != MedicationGate.OFF) {
                SettingsFootnote(stringResource(R.string.med_gate_needs_reminder), colors.warningText)
            }

            SettingsSectionLabel(stringResource(R.string.reward_settings_title), modifier = Modifier.guideAnchor(GuideTarget.DailyReward))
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
                    onClick = { revealDay = null; rewardPageVisible = true },
                )
            }

            Spacer(Modifier.size(32.dp))
            Spacer(Modifier.navigationBarsPadding())
        }
            }
        }

        if (rewardSettingsOpen) {
            RewardSettingsScreen(
                state = reward,
                config = mediaConfig,
                onBack = { rewardPageVisible = false },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    if (!rewardSettingsOpen) {
    previewDay?.let { day ->
        val dayRecord = state.records[day]
        if (dayRecord != null) {
            PhotoDialog(
                day = day,
                record = dayRecord,
                file = store.realPhotoFile(dayRecord),
                onDismiss = { previewDay = null },
            )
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
                photo = store.realPhotoFile(dayRecord),
                onOpenPhoto = { previewDay = day },
                onDismiss = { viewingDay = null },
                downloaded = day in reward.downloadedDays,
                onDownloaded = { rewardStore.markDownloaded(day) },
                canRegenerate = canRedraw(day),
                onRegenerate = { redraw.request(day) },
            )
        } else {
            SideEffect { viewingDay = null }
        }
    }

    redraw.pendingDay?.let { day ->
        RewardRedrawDialog(
            day = day,
            replacing = day in reward.images,
            onDismiss = redraw::dismiss,
            onConfirm = redraw::confirm,
        )
    }

    pendingCleanupPlan?.let { plan ->
        val protectZine: (String, File) -> Unit = { name, file ->
            zineStore.preserveExternalImage(name, file)
        }
        AlertDialog(
            onDismissRequest = {
                if (!cleanupBusy) {
                    cleanupDismissed = true
                    pendingCleanupPlan = null
                }
            },
            title = { Text(stringResource(R.string.med_reward_cleanup_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = stringResource(
                            R.string.med_reward_cleanup_body,
                            plan.candidates.size,
                            plan.undownloaded.size,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    cleanupProgress?.let { (done, total) ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            LinearProgressIndicator(
                                progress = { if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                text = stringResource(R.string.med_reward_cleanup_progress, done, total),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.actionText,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !cleanupBusy,
                    onClick = {
                        cleanupBusy = true
                        cleanupProgress = 0 to plan.undownloaded.size
                        scope.launch {
                            if (!galleryPermission()) {
                                cleanupBusy = false
                                cleanupProgress = null
                                return@launch
                            }
                            var saved = 0
                            var failed = 0
                            val snapshot = rewardStore.read()
                            for ((index, day) in plan.undownloaded.withIndex()) {
                                val file = snapshot.images[day]?.let { rewardStore.file(it.file) }
                                val result = if (file != null) {
                                    MedicationMediaSaver.saveJpegToGallery(
                                        context = context,
                                        sourceFile = file,
                                        displayStem = MedicationMediaSaver.rewardDisplayStem(day),
                                    )
                                } else {
                                    MediaSaveResult.MISSING_SOURCE
                                }
                                if (result == MediaSaveResult.SAVED) {
                                    rewardStore.markDownloaded(day)
                                    saved++
                                } else {
                                    failed++
                                }
                                cleanupProgress = (index + 1) to plan.undownloaded.size
                            }
                            if (failed == 0) {
                                val removed = withContext(Dispatchers.IO) {
                                    rewardStore.deleteImages(plan.candidates, protectZine)
                                }
                                cleanupBusy = false
                                cleanupProgress = null
                                pendingCleanupPlan = null
                                val msg = if (removed == 0) resources.getString(R.string.error_write_failed)
                                    else resources.getString(R.string.med_reward_cleanup_done, removed)
                                notice = msg to (removed > 0)
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            } else {
                                val refreshed = withContext(Dispatchers.IO) {
                                    val freshReward = rewardStore.read()
                                    val freshState = store.read()
                                    MedicationRetention.planAnnualRewardCleanup(
                                        images = freshReward.images,
                                        downloadedDays = freshReward.downloadedDays,
                                        checkedInDays = freshState.records.keys,
                                        today = today,
                                    )
                                }
                                cleanupBusy = false
                                cleanupProgress = null
                                pendingCleanupPlan = refreshed.takeIf { it.needsWarning }
                                val msg = resources.getString(R.string.med_reward_cleanup_partial_fail, saved, failed)
                                notice = msg to false
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.med_reward_cleanup_download_and_clean))
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        enabled = !cleanupBusy,
                        onClick = {
                            cleanupDismissed = true
                            pendingCleanupPlan = null
                        },
                    ) {
                        Text(stringResource(R.string.med_reward_cleanup_later))
                    }
                    TextButton(
                        enabled = !cleanupBusy,
                        onClick = {
                            cleanupBusy = true
                            scope.launch {
                                val removed = withContext(Dispatchers.IO) {
                                    rewardStore.deleteImages(plan.candidates, protectZine)
                                }
                                cleanupBusy = false
                                pendingCleanupPlan = null
                                val msg = if (removed == 0) resources.getString(R.string.error_write_failed)
                                    else resources.getString(R.string.med_reward_cleanup_done, removed)
                                notice = msg to (removed > 0)
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        },
                    ) {
                        Text(stringResource(R.string.med_reward_cleanup_skip), color = colors.danger)
                    }
                }
            },
        )
    }

    if ((intro || projectDialog) && LocalGuideReady.current && !rewardSettingsOpen &&
        !state.privacyEnabled && !autoCapture && pendingCleanupPlan == null
    ) {
        DailyGoalDialog(
            state = state,
            firstVisit = intro,
            onDismiss = {
                if (intro) store.skipGoalGuide()
                intro = false
                projectDialog = false
            },
            onSave = { goal ->
                val askForNotifications = !state.enabled && goal.enabled
                MedicationReminder.saveGoal(context, goal)
                intro = false
                projectDialog = false
                if (askForNotifications) requestNotifyIfNeeded()
            },
        )
    }

    if (windowDialog) {
        DailyGoalDialog(
            state = state,
            firstVisit = false,
            windowOnly = true,
            onDismiss = { windowDialog = false },
            onSave = { goal ->
                MedicationReminder.saveWindow(context, goal.time, goal.graceHours, goal.anytime)
                windowDialog = false
            },
        )
    }
    }
}

/** 顶部紧凑的每日事宜名称入口条：一眼可见当前打卡事项，轻点即可自由命名或选用快捷标签。 */
@Composable
private fun DailyTaskStrip(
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
private fun CelebrateBar(text: String) {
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
private fun TodayCard(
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

/** 点打卡照片看大图；超过 30 天归档的记录展示默认打卡徽章占位卡，实拍图支持一键保存到相册。 */
@Composable
private fun PhotoDialog(
    day: LocalDate,
    record: MedicationRecord,
    file: File?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val locale = LocalConfiguration.current.locales[0]
    val checkedAt = Instant.ofEpochMilli(record.at).atZone(ZoneId.systemDefault())
    val date = checkedAt.format(DateTimeFormatter.ofPattern(stringResource(R.string.med_day_title), locale))
    val time = checkedAt.format(TimeFormat)
    if (record.selfReported || (file == null && !record.isPlaceholder) || LocalMedicationPrivacy.current) {
        JournalDialog(onDismissRequest = onDismiss) {
            Text(day.toString(), style = MaterialTheme.typography.titleLarge)
            Text(if (record.selfReported) stringResource(R.string.daily_checkin_recorded) else stringResource(R.string.med_checked_at, time))
            JournalDialogAction(stringResource(R.string.action_got_it), onClick = onDismiss, primary = true)
        }
        return
    }
    val galleryPermission = rememberGalleryPermission()
    val image = rememberPhotoState(file?.takeUnless { record.isPlaceholder }, maxSide = 1600)
    var savingGallery by remember { mutableStateOf(false) }
    JournalImageViewer(
        title = stringResource(R.string.v3_med_photo_view),
        subtitle = "$date · $time",
        onDismiss = onDismiss,
        footer = {
            if (record.isPlaceholder) {
                Text(
                    stringResource(R.string.v3_med_photo_archived_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        stringResource(R.string.v3_med_photo_local),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    if (file != null) {
                        if (savingGallery) {
                            CircularProgressIndicator(color = LocalContentColor.current, modifier = Modifier.size(24.dp))
                        } else {
                            CapsuleButton(
                                text = stringResource(R.string.med_save_photo),
                                leadingIcon = AppIcons.Download,
                                onClick = {
                                    savingGallery = true
                                    scope.launch {
                                        if (!galleryPermission()) {
                                            savingGallery = false
                                            return@launch
                                        }
                                        val result = MedicationMediaSaver.saveJpegToGallery(
                                            context = context,
                                            sourceFile = file,
                                            displayStem = MedicationMediaSaver.proofDisplayStem(day),
                                        )
                                        savingGallery = false
                                        val message = when (result) {
                                            MediaSaveResult.SAVED -> R.string.med_save_done
                                            MediaSaveResult.MISSING_SOURCE -> R.string.med_save_missing
                                            MediaSaveResult.FAILED -> R.string.med_save_failed
                                        }
                                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier.sizeIn(minHeight = 48.dp),
                            )
                        }
                    }
                }
            }
        },
    ) {
        if (record.isPlaceholder) ArchivedCheckInCard(onClick = onDismiss)
        else Picture(image, stringResource(R.string.v3_med_photo_cd))
    }
}

private const val MedicationPhotoCacheBytes = 10 * 1024 * 1024 // 10 MB

private val MedicationPhotoCache = object : LruCache<String, ImageBitmap>(MedicationPhotoCacheBytes) {
    override fun sizeOf(key: String, value: ImageBitmap): Int =
        value.asAndroidBitmap().allocationByteCount.coerceAtLeast(1)
}

/** 释放每日事宜打卡页照片与奖励图内存缓存（供 `App.onTrimMemory` 调用）。 */
fun clearMedicationPhotoCache() {
    MedicationPhotoCache.evictAll()
}

/** 后台按需降采样解码照片并复用进程级内存缓存。文件不在了就返回 null（圆圈里留空，但打卡记录仍在）。 */
@Composable
internal fun rememberPhoto(file: File?, maxSide: Int): ImageBitmap? =
    rememberPhotoState(file, maxSide).bitmapOrNull

@Composable
internal fun rememberPhotoState(file: File?, maxSide: Int): LoadedImage {
    val path = file?.path
    val cacheKey = if (path != null) "$path@$maxSide" else null
    val cached = remember(cacheKey) { cacheKey?.let { MedicationPhotoCache.get(it) } }
    var image by remember(cacheKey) {
        mutableStateOf<LoadedImage>(when {
            file == null -> LoadedImage.Missing
            cached != null -> LoadedImage.Ready(cached)
            else -> LoadedImage.Loading
        })
    }
    LaunchedEffect(cacheKey) {
        if (file == null || cacheKey == null) {
            image = LoadedImage.Missing
            return@LaunchedEffect
        }
        val hit = MedicationPhotoCache.get(cacheKey)
        if (hit != null) {
            image = LoadedImage.Ready(hit)
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) { decodeSampled(file, maxSide) }
        if (decoded != null) {
            val bytes = decoded.asAndroidBitmap().allocationByteCount
            if (bytes <= MedicationPhotoCacheBytes / 2) {
                MedicationPhotoCache.put(cacheKey, decoded)
            }
        }
        image = decoded.asLoadedImage()
    }
    return image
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
