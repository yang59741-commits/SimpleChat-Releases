package com.simplechat.app.medication

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.userMessage
import com.simplechat.app.media.forRewardDrawing
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuDivider
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.LocalGuideReady
import com.simplechat.app.ui.guide.LocalTabTourRequested
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.TourLink
import com.simplechat.app.ui.guide.TourReplayButton
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.guide.hasCompletedPageGuide
import com.simplechat.app.ui.settings.SettingsFootnote
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.settings.SettingsTopBar
import com.simplechat.app.ui.theme.LocalChatColors
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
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
    val modeLabel = stringResource(if (state.anytime) R.string.daily_window_anytime else R.string.daily_window_scheduled)
    val windowLabel = dose.windowLabel()

    // ── 每日奖励图 ────────────────────────────────────────
    val rewardStore = container.rewardStore
    val rewardEngine = container.rewardEngine
    val scope = rememberCoroutineScope()
    val galleryPermission = rememberGalleryPermission()
    val reward by rewardStore.flow.collectAsState(initial = remember(rewardStore) { rewardStore.read() })
    val rewardStatus by rewardEngine.status.collectAsState()
    /** null = 配置还没读出来，这时不下「未配置」的结论，免得闪一下警告。 */
    val services by container.mediaConfigStore.flow.collectAsState(initial = null)
    val mediaConfig = services?.forRewardDrawing()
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

    val cleanupDismissed = rememberSaveable { mutableStateOf(false) }
    val cleanup = remember(cleanupDismissed) { MedicationCleanupState(cleanupDismissed) }

    // 进页面时今晚的图还没有就先冲洗：打卡前看到的是它的模糊版。
    // 引擎自己去重、限次（自动每天最多 3 次），这里放心多调。
    LaunchedEffect(today, missed, readiness, todayReward == null, rewardSettingsOpen) {
        if (!rewardSettingsOpen && !missed && readiness == RewardReadiness.READY && todayReward == null) {
            rewardEngine.prepare(today)
        }
    }

    val permissions = rememberReminderPermissions(store, state) { dose = it }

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

    cleanup.CleanupEffect(container, today, rewardSettingsOpen) { count ->
        if (notice == null) notice = resources.getString(R.string.med_reward_auto_cleaned, count) to true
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
            cleanup.pendingCleanupPlan == null && pendingRevealDay == null && revealDay == null &&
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
                            if (permissions.canNotify) MedicationReminder.showNotification(context) else permissions.fixNotify()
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

            DailyReminderSettings(
                store = store,
                state = state,
                permissions = permissions,
                modeLabel = modeLabel,
                windowLabel = windowLabel,
                readiness = readiness,
                rewardEnabled = reward.settings.enabled,
                onEditGoal = { projectDialog = true },
                onEditWindow = { windowDialog = true },
                onOpenReward = { revealDay = null; rewardPageVisible = true },
            )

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

    cleanup.CleanupDialog(container, today, scope, galleryPermission) { message, success ->
        notice = message to success
    }

    if ((intro || projectDialog) && LocalGuideReady.current && !rewardSettingsOpen &&
        !state.privacyEnabled && !autoCapture && cleanup.pendingCleanupPlan == null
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
                if (askForNotifications) permissions.requestNotifyIfNeeded()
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
