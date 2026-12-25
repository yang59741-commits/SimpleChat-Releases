package com.simplechat.app.medication

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.AttachmentImport
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 一次拍照打卡的结果。 */
sealed interface MedicationCaptureResult {
    data class Success(val day: LocalDate, val streak: Int) : MedicationCaptureResult
    data object Cancelled : MedicationCaptureResult
    data object Failed : MedicationCaptureResult
    data object NoCamera : MedicationCaptureResult

    /** 还没到打卡时间，打卡被锁住；[opensAt] 是这一次开放的时刻。 */
    data class NotYet(val opensAt: LocalTime) : MedicationCaptureResult

    /** 拍照回来时已超过本次截止时间，不能把旧照片计入下一天。 */
    data object TooLate : MedicationCaptureResult
}

/** 打卡页和聊天页共用的拍照打卡入口。 */
@Stable
class MedicationCapture internal constructor() {
    /** 照片正在转存。 */
    var saving by mutableStateOf(false)
        internal set
    internal var start: () -> Unit = {}

    fun launch() = start()
}

/**
 * **必须拍照才算打卡**：系统相机 → 照片转存成功才记一笔。取消拍摄、照片读不出来，都不算。
 *
 * **还必须在窗口内**：定时模式开始前不拉起相机（[MedicationCaptureResult.NotYet]）；
 * 拍照期间超过了补打卡时限，这张照片也不记（[MedicationCaptureResult.TooLate]）。
 *
 * 打卡页、聊天页的提醒条和发消息前的弹窗都走这里，规则只有一份。
 */
@Composable
fun rememberMedicationCapture(onResult: (MedicationCaptureResult) -> Unit): MedicationCapture {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val container = remember { (context.applicationContext as App).container }
    val store = container.medicationStore
    val callback by rememberUpdatedState(onResult)
    val capture = remember { MedicationCapture() }

    /* 相机往一个预先建好的 URI 里写；`TakePicture` 回调只给 Boolean，所以要先记下 URI。
     * 用 rememberSaveable：拍照期间 Activity 可能被系统回收重建。 */
    var captureUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var captureDay by rememberSaveable { mutableStateOf<Long?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = captureUri ?: return@rememberLauncherForActivityResult
        val startedDay = captureDay
        captureUri = null
        captureDay = null
        if (!ok) {
            AttachmentImport.discardCapture(context, uri)
            callback(MedicationCaptureResult.Cancelled)
            return@rememberLauncherForActivityResult
        }
        // 拍照那一刻算哪一天、还算不算数：相机里磨蹭过了补打卡时限，以回来时为准
        val now = ZonedDateTime.now()
        val dose = store.read().todayDose(now)
        if (!dose.open || dose.day.toEpochDay() != startedDay) {
            AttachmentImport.discardCapture(context, uri)
            callback(MedicationCaptureResult.TooLate)
            return@rememberLauncherForActivityResult
        }
        val day = dose.day
        capture.saving = true
        scope.launch {
            val saved = try {
                withContext(Dispatchers.IO) {
                    val photo = store.importPhoto(context, uri, day).getOrNull() ?: return@withContext false
                    store.checkIn(day, photo, now.toInstant().toEpochMilli()).also { success ->
                        if (!success) store.photoDir.resolve(photo).delete()
                    }
                }
            } finally {
                AttachmentImport.discardCapture(context, uri)
                capture.saving = false
            }
            if (!saved) {
                callback(MedicationCaptureResult.Failed)
                return@launch
            }
            MedicationReminder.onCheckedIn(context)
            // 打卡页、聊天和实时通话共用此处补画，避免已完成当天的预生成被排到明天后漏掉奖励。
            if (container.rewardStore.read().settings.enabled) container.rewardEngine.prepare(day)
            com.simplechat.app.zine.ZineScheduler.onMedicationCheckedIn(context, day)
            callback(MedicationCaptureResult.Success(day, MedicationSchedule.streak(store.read().streakDays, day)))
        }
    }

    capture.start = start@{
        if (capture.saving) return@start
        // 到点才能打卡：按钮上锁只是界面提示，这里才是真正的关卡（通知、聊天提醒条走的也是这条路）
        val dose = store.read().todayDose(ZonedDateTime.now())
        if (!dose.open) {
            callback(if (dose.expired) MedicationCaptureResult.TooLate else MedicationCaptureResult.NotYet(dose.opensAt.toLocalTime()))
            return@start
        }
        val uri = runCatching { AttachmentImport.newCaptureUri(context) }.getOrNull()
        if (uri == null) {
            callback(MedicationCaptureResult.Failed)
            return@start
        }
        captureUri = uri
        captureDay = dose.day.toEpochDay()
        try {
            camera.launch(uri)
        } catch (_: ActivityNotFoundException) {
            captureUri = null
            captureDay = null
            AttachmentImport.discardCapture(context, uri)
            callback(MedicationCaptureResult.NoCamera)
        }
    }
    return capture
}

/** 打卡结果的一句话：成功时带上连续天数和下一个里程碑，失败时说清楚为什么不算。 */
fun MedicationCaptureResult.message(context: Context): String = when (this) {
    is MedicationCaptureResult.Success -> {
        val milestone = MedicationSchedule.milestoneReached(streak)
        val next = MedicationSchedule.nextMilestone(streak)
        when {
            milestone != null -> context.getString(R.string.med_celebrate_milestone, streak)
            streak <= 1 -> context.getString(R.string.med_celebrate_first)
            next != null -> context.getString(R.string.med_celebrate_next, streak, next - streak, next)
            else -> context.getString(R.string.med_celebrate_streak, streak)
        }
    }
    MedicationCaptureResult.Cancelled -> context.getString(R.string.med_capture_cancelled)
    MedicationCaptureResult.Failed -> context.getString(R.string.med_capture_failed)
    MedicationCaptureResult.NoCamera -> context.getString(R.string.med_no_camera)
    is MedicationCaptureResult.NotYet -> context.getString(R.string.v3_med_not_yet, opensAt.format(TimeFormat))
    MedicationCaptureResult.TooLate -> context.getString(R.string.v3_med_too_late)
}
