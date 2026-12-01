package com.simplechat.app.checkin

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.util.Base64
import com.simplechat.app.data.AttachmentImport
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * 一次打卡：什么时候打的、拍的哪张照片。
 *
 * @property photo 照片文件名（在 [CheckInStore.photoDir] 下）。**必须有照片才算打卡** ——
 *   没有照片的记录在读取时直接丢弃。
 */
data class CheckInRecord(val at: Long, val photo: String)

/**
 * 每日打卡的状态。
 *
 * @property records 哪一天的打卡（见 [CheckInSchedule.currentWindow]）→ 那天的打卡。
 * @property reminderTime 打卡时间：提醒响起、也是这一次开放打卡的时刻，到点之前不能打卡。
 * @property graceHours 最晚补打卡时限（小时）：过了打卡时间这么久还没打卡就不能再补，这一天算漏打卡。
 */
data class CheckInState(
    val enabled: Boolean = false,
    val records: Map<LocalDate, CheckInRecord> = emptyMap(),
    val reminderTime: LocalTime = CheckInSchedule.REMINDER_TIME,
    val gate: CheckInGate = CheckInGate.STRICT,
    val graceHours: Int = CheckInSchedule.DEFAULT_GRACE_HOURS,
    val projectName: String = "",
)

/**
 * 打卡记录存在 SharedPreferences，照片存在 `filesDir/medication/`。
 *
 * 不用 Room：数据量是"一天一条"，且提醒的 BroadcastReceiver 要**同步**读它判断
 * "今晚打过卡没"，为它引一张表、一次数据库迁移不值得。
 *
 * 存储格式：`days` 是 `yyyy-MM-dd=epochMillis=照片文件名` 的字符串集合。
 */
class CheckInStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("simplechat_medication", Context.MODE_PRIVATE)

    /** 打卡照片目录。在 `filesDir` 而不是 `cacheDir` —— 缓存会被系统清掉，证据不能丢。 */
    val photoDir: File = File(context.applicationContext.filesDir, "medication")

    val flow: Flow<CheckInState> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(Unit)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.map { read() }

    fun read(): CheckInState = CheckInState(
        projectName = prefs.getString(KEY_PROJECT_NAME, "").orEmpty(),
        enabled = prefs.getBoolean(KEY_ENABLED, false),
        records = CheckInRecords.decode(prefs.getStringSet(KEY_DAYS, emptySet()).orEmpty()),
        reminderTime = CheckInRecords.decodeTime(prefs.getInt(KEY_TIME, -1)),
        gate = CheckInGate.entries.firstOrNull { it.name == prefs.getString(KEY_GATE, null) } ?: CheckInGate.STRICT,
        graceHours = CheckInRecords.decodeGrace(prefs.getInt(KEY_GRACE, -1)),
    )

    fun setProjectName(name: String) {
        prefs.edit().putString(KEY_PROJECT_NAME, name.trim()).apply()
    }

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /** 改提醒时间。调用方负责重排闹钟（见 [CheckInReminder.setReminderTime]）。 */
    fun setReminderTime(time: LocalTime) {
        prefs.edit().putInt(KEY_TIME, time.hour * 60 + time.minute).apply()
    }

    fun setGate(gate: CheckInGate) {
        prefs.edit().putString(KEY_GATE, gate.name).apply()
    }

    /** 改最晚补打卡时限。不影响闹钟：提醒仍按打卡时间响。 */
    fun setGraceHours(hours: Int) {
        prefs.edit().putInt(KEY_GRACE, hours.coerceIn(CheckInSchedule.MIN_GRACE_HOURS, CheckInSchedule.MAX_GRACE_HOURS)).apply()
    }

    fun isCheckedIn(day: LocalDate): Boolean = day in read().records

    fun photoFile(record: CheckInRecord): File = File(photoDir, record.photo)

    /**
     * 把相机拍好的照片转存进 [photoDir]，返回文件名。
     *
     * 复用聊天附件的解码：摆正 EXIF 方向、长边压到 1600px、转 JPEG ——
     * 原图动辄 5MB，一年 365 张不能这么存。
     */
    suspend fun importPhoto(context: Context, uri: Uri, day: LocalDate): Result<String> =
        AttachmentImport.image(context, uri).mapCatching { image ->
            withContext(Dispatchers.IO) {
                photoDir.mkdirs()
                val name = "$day-${System.currentTimeMillis()}.jpg"
                File(photoDir, name).writeBytes(Base64.decode(image.data, Base64.NO_WRAP))
                name
            }
        }

    /**
     * 用一张已经写进 [photoDir] 的照片打卡。同一天再拍一次 = 换照片（旧照片删掉）。
     */
    fun checkIn(day: LocalDate, photo: String, atMillis: Long = System.currentTimeMillis()) {
        val records = read().records
        records[day]?.takeIf { it.photo != photo }?.let { photoFile(it).delete() }
        write(records + (day to CheckInRecord(atMillis, photo)))
    }

    /** 撤销打卡，连照片一起删。 */
    fun undo(day: LocalDate) {
        val records = read().records
        records[day]?.let { photoFile(it).delete() }
        write(records - day)
    }

    /**
     * 备份恢复：补进本机没有的那几天（同一天以本机为准），[settings] 非空时连提醒设置一起写。
     * 照片须已拷进 [photoDir]。调用方负责重排闹钟。
     */
    @Synchronized
    fun restore(checkIns: Map<LocalDate, CheckInRecord>, settings: CheckInState?) {
        if (checkIns.isEmpty() && settings == null) return
        val edit = prefs.edit()
        if (checkIns.isNotEmpty()) {
            edit.putStringSet(KEY_DAYS, CheckInRecords.encode(checkIns + read().records))
        }
        if (settings != null) {
            edit.putBoolean(KEY_ENABLED, settings.enabled)
                .putInt(KEY_TIME, settings.reminderTime.hour * 60 + settings.reminderTime.minute)
                .putString(KEY_GATE, settings.gate.name)
                .putString(KEY_PROJECT_NAME, settings.projectName)
                .putInt(KEY_GRACE, settings.graceHours)
        }
        edit.commit()
    }

    private fun write(records: Map<LocalDate, CheckInRecord>) {
        // getStringSet 返回的集合不能原地改，必须写一个新集合回去
        prefs.edit().putStringSet(KEY_DAYS, CheckInRecords.encode(records)).apply()
    }

    private companion object {
        const val KEY_PROJECT_NAME = "project_name"
        const val KEY_ENABLED = "enabled"
        const val KEY_DAYS = "days"
        const val KEY_TIME = "reminder_minutes"
        const val KEY_GATE = "chat_gate"
        const val KEY_GRACE = "grace_hours"
    }
}

/** 记录的编解码。独立出来是为了单测（不依赖 Android）。 */
internal object CheckInRecords {

    fun encode(records: Map<LocalDate, CheckInRecord>): Set<String> =
        records.map { (day, record) -> "$day=${record.at}=${record.photo}" }.toSet()

    /** 认不出来的、**没有照片的**条目一律丢弃 —— 没拍照不算打卡。 */
    fun decode(raw: Set<String>): Map<LocalDate, CheckInRecord> = raw.mapNotNull { item ->
        val parts = item.split('=', limit = 3)
        if (parts.size != 3 || parts[2].isBlank()) return@mapNotNull null
        val day = runCatching { LocalDate.parse(parts[0]) }.getOrNull() ?: return@mapNotNull null
        val at = parts[1].toLongOrNull() ?: return@mapNotNull null
        day to CheckInRecord(at, parts[2])
    }.toMap()

    /** 一天中的第几分钟 → 时刻；没存过或越界时用默认的 22:00。 */
    fun decodeTime(minutes: Int): LocalTime =
        if (minutes in 0 until 24 * 60) LocalTime.of(minutes / 60, minutes % 60) else CheckInSchedule.REMINDER_TIME

    /** 补打卡时限（小时）；没存过或越界时用默认的 12 小时。 */
    fun decodeGrace(hours: Int): Int =
        if (hours in CheckInSchedule.MIN_GRACE_HOURS..CheckInSchedule.MAX_GRACE_HOURS) hours else CheckInSchedule.DEFAULT_GRACE_HOURS
}
