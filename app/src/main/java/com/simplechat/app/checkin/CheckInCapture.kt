package com.simplechat.app.checkin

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
import kotlinx.coroutines.launch

/** 一次拍照打卡的结果。 */
sealed interface CheckInCaptureResult {
    data class Success(val day: LocalDate, val streak: Int) : CheckInCaptureResult
    data object Cancelled : CheckInCaptureResult
    data object Failed : CheckInCaptureResult
    data object NoCamera : CheckInCaptureResult

    /** 还没到打卡时间，打卡被锁住；[opensAt] 是这一次开放的时刻。 */
    data class NotYet(val opensAt: LocalTime) : CheckInCaptureResult

    /** 拍照回来时已经过了 [graceHours] 小时的补打卡时限：这一次作废，照片不记。 */
    data class TooLate(val graceHours: Int) : CheckInCaptureResult
}

/** 打卡页和聊天页共用的拍照打卡入口。 */
@Stable
class CheckInCapture internal constructor() {
    /** 照片正在转存。 */
    var saving by mutableStateOf(false)
        internal set
    internal var start: () -> Unit = {}

    fun launch() = start()
}

/**
 * **必须拍照才算打卡**：系统相机 → 照片转存成功才记一笔。取消拍摄、照片读不出来，都不算。
 *
 * **还必须在窗口内**（见 [CheckInSchedule.currentWindow]）：打卡时间没到，相机都不拉起（[CheckInCaptureResult.NotYet]）；
 * 拍照期间超过了补打卡时限，这张照片也不记（[CheckInCaptureResult.TooLate]）。
 *
 * 打卡页、聊天页的提醒条和发消息前的弹窗都走这里，规则只有一份。
 */
@Composable
fun rememberCheckInCapture(onResult: (CheckInCaptureResult) -> Unit): CheckInCapture {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { (context.applicationContext as App).container.checkInStore }
    val callback by rememberUpdatedState(onResult)
    val capture = remember { CheckInCapture() }

    /* 相机往一个预先建好的 URI 里写；`TakePicture` 回调只给 Boolean，所以要先记下 URI。
     * 用 rememberSaveable：拍照期间 Activity 可能被系统回收重建。 */
    var captureUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = captureUri ?: return@rememberLauncherForActivityResult
        captureUri = null
        if (!ok) {
            AttachmentImport.discardCapture(context, uri)
            callback(CheckInCaptureResult.Cancelled)
            return@rememberLauncherForActivityResult
        }
        // 拍照那一刻算哪一天、还算不算数：相机里磨蹭过了补打卡时限，以回来时为准
        val state = store.read()
        val window = CheckInSchedule.currentWindow(ZonedDateTime.now(), state.reminderTime, state.graceHours)
        if (!window.open) {
            AttachmentImport.discardCapture(context, uri)
            callback(CheckInCaptureResult.TooLate(state.graceHours))
            return@rememberLauncherForActivityResult
        }
        val day = window.day
        capture.saving = true
        scope.launch {
            val result = store.importPhoto(context, uri, day).fold(
                onSuccess = { photo ->
                    store.checkIn(day, photo)
                    CheckInReminder.onCheckedIn(context)
                    CheckInCaptureResult.Success(day, CheckInSchedule.streak(store.read().records.keys, day))
                },
                onFailure = { CheckInCaptureResult.Failed },
            )
            AttachmentImport.discardCapture(context, uri)
            capture.saving = false
            callback(result)
        }
    }

    capture.start = start@{
        if (capture.saving) return@start
        // 到点才能打卡：按钮上锁只是界面提示，这里才是真正的关卡（通知、聊天提醒条走的也是这条路）
        val state = store.read()
        val window = CheckInSchedule.currentWindow(ZonedDateTime.now(), state.reminderTime, state.graceHours)
        if (!window.open) {
            callback(CheckInCaptureResult.NotYet(window.opensAt.toLocalTime()))
            return@start
        }
        val uri = runCatching { AttachmentImport.newCaptureUri(context) }.getOrNull()
        if (uri == null) {
            callback(CheckInCaptureResult.Failed)
            return@start
        }
        captureUri = uri
        try {
            camera.launch(uri)
        } catch (_: ActivityNotFoundException) {
            captureUri = null
            AttachmentImport.discardCapture(context, uri)
            callback(CheckInCaptureResult.NoCamera)
        }
    }
    return capture
}

/** 打卡结果的一句话：成功时带上连续天数和下一个里程碑，失败时说清楚为什么不算。 */
fun CheckInCaptureResult.message(context: Context): String = when (this) {
    is CheckInCaptureResult.Success -> {
        val milestone = CheckInSchedule.milestoneReached(streak)
        val next = CheckInSchedule.nextMilestone(streak)
        when {
            milestone != null -> context.getString(R.string.med_celebrate_milestone, streak)
            streak <= 1 -> context.getString(R.string.med_celebrate_first)
            next != null -> context.getString(R.string.med_celebrate_next, streak, next - streak, next)
            else -> context.getString(R.string.med_celebrate_streak, streak)
        }
    }
    CheckInCaptureResult.Cancelled -> context.getString(R.string.med_capture_cancelled)
    CheckInCaptureResult.Failed -> context.getString(R.string.med_capture_failed)
    CheckInCaptureResult.NoCamera -> context.getString(R.string.med_no_camera)
    is CheckInCaptureResult.NotYet -> context.getString(R.string.med_not_yet, opensAt.format(TimeFormat))
    is CheckInCaptureResult.TooLate -> context.getString(R.string.med_too_late, graceHours)
}
