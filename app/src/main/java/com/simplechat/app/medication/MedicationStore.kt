package com.simplechat.app.medication

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Looper
import android.util.Base64
import androidx.annotation.WorkerThread
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.AttachmentImport
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * 一次打卡：什么时候打的、拍的哪张照片。
 *
 * @property photo 照片文件名（在 [MedicationStore.photoDir] 下）。**必须有照片才算打卡** ——
 *   没有照片的记录在读取时直接丢弃。
 */
data class MedicationRecord(val at: Long, val photo: String) {
    /** 超过 30 天已自动清理原图、改用默认打卡徽章占位。 */
    val selfReported: Boolean get() = photo == MedicationRetention.TEXT_ONLY || photo == MedicationRetention.TEXT_STREAK
    val isPlaceholder: Boolean get() = MedicationRetention.isDefaultPillPlaceholder(photo)
}

/**
 * 每日事宜打卡的状态。
 *
 * @property records 哪一天的打卡（见 [MedicationSchedule.currentDose]）→ 那天的打卡。
 * @property anytime 全天打卡与提醒开关独立，切回定时时保留原来的补打卡时限。
 * @property reminderTime 每日提醒时间，定时模式下也是开放打卡的时刻。
 * @property graceHours 定时模式下允许补打卡的小时数，最晚在下一打卡日开始时截止。
 * @property projectName 用户自定义的每日事宜名称（如“喝水”“运动”“阅读”）；留空时显示默认的「每日事宜」。
 */
data class MedicationState(
    val enabled: Boolean = false,
    val records: Map<LocalDate, MedicationRecord> = emptyMap(),
    val reminderTime: LocalTime = MedicationSchedule.REMINDER_TIME,
    val gate: MedicationGate = MedicationGate.STRICT,
    val graceHours: Int = MedicationSchedule.DEFAULT_GRACE_HOURS,
    val projectName: String = "",
    val privacyEnabled: Boolean = false,
    val anytime: Boolean = false,
) {
    val visibleGoal: String get() = if (privacyEnabled) "" else projectName.trim()
}

val MedicationState.streakDays: Set<LocalDate>
    get() = records.filterValues { it.photo != MedicationRetention.TEXT_ONLY }.keys

/**
 * 打卡记录存在 SharedPreferences，照片存在 `filesDir/medication/`。
 *
 * 不用 Room：数据量是"一天一条"，且提醒的 BroadcastReceiver 要**同步**读它判断
 * "今晚打过卡没"，为它引一张表、一次数据库迁移不值得。
 *
 * 存储格式：`days` 是 `yyyy-MM-dd=epochMillis=照片文件名` 的字符串集合。
 */
class MedicationStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences by lazy {
        appContext.getSharedPreferences("simplechat_medication", Context.MODE_PRIVATE)
    }

    /** 打卡照片目录。在 `filesDir` 而不是 `cacheDir` —— 缓存会被系统清掉，证据不能丢。 */
    val photoDir: File = File(appContext.filesDir, "medication")

    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    @Volatile
    private var cachedState: MedicationState? = null
    @Volatile
    private var pendingWriteJob: Job? = null
    private val _state = MutableStateFlow<MedicationState?>(null)

    init {
        persistScope.launch(Dispatchers.IO) { ensureLoaded() }
    }

    val flow: Flow<MedicationState> = flow {
        withContext(Dispatchers.IO) { ensureLoaded() }
        emitAll(_state.filterNotNull())
    }

    private fun ensureLoaded(): MedicationState {
        cachedState?.let { return it }
        return synchronized(this) {
            cachedState?.let { return@synchronized it }
            readFromPrefs().also { loaded ->
                cachedState = loaded
                _state.value = loaded
            }
        }
    }

    private fun readFromPrefs(): MedicationState = MedicationState(
        enabled = prefs.getBoolean(KEY_ENABLED, false),
        privacyEnabled = prefs.getBoolean(KEY_PRIVACY, false),
        records = MedicationRecords.decode(prefs.getStringSet(KEY_DAYS, emptySet()).orEmpty()),
        reminderTime = MedicationRecords.decodeTime(prefs.getInt(KEY_TIME, -1)),
        gate = MedicationGate.entries.firstOrNull { it.name == prefs.getString(KEY_GATE, null) } ?: MedicationGate.STRICT,
        graceHours = MedicationRecords.decodeGrace(prefs.getInt(KEY_GRACE, -1)),
        anytime = prefs.getBoolean(KEY_ANYTIME, false),
        projectName = prefs.getString(KEY_PROJECT_NAME, "").orEmpty().trim(),
    )

    fun read(): MedicationState = ensureLoaded()

    internal fun currentPrivacyOrNull(): Boolean? = cachedState?.privacyEnabled

    @Synchronized
    fun setPrivacyEnabled(enabled: Boolean) {
        val next = read().copy(privacyEnabled = enabled)
        prefs.edit().putBoolean(KEY_PRIVACY, enabled).apply()
        cachedState = next
        _state.value = next
    }

    // 老版本没有引导标识，曾经清空名称或主动关闭提醒也属于已设置。
    internal fun needsGoalGuide(): Boolean = read().needsGoalGuide(
        prefs.getBoolean(KEY_GOAL_SKIPPED, false) ||
            listOf(KEY_PROJECT_NAME, KEY_ENABLED, KEY_TIME, KEY_GATE, KEY_GRACE, KEY_ANYTIME, KEY_DAYS).any(prefs::contains),
    )

    internal fun skipGoalGuide() {
        prefs.edit().putBoolean(KEY_GOAL_SKIPPED, true).apply()
    }

    @Synchronized
    internal fun saveGoal(goal: DailyGoal) {
        val next = goal.applyTo(read())
        persistEdit {
            putString(KEY_PROJECT_NAME, next.projectName)
            putWindow(next)
            putBoolean(KEY_ENABLED, next.enabled)
            putString(KEY_GATE, next.gate.name)
        }
        cachedState = next
        _state.value = next
    }

    @Synchronized
    internal fun saveWindow(time: LocalTime, graceHours: Int, anytime: Boolean) {
        val next = read().copy(
            reminderTime = time,
            graceHours = graceHours.coerceIn(MedicationSchedule.MIN_GRACE_HOURS, MedicationSchedule.MAX_GRACE_HOURS),
            anytime = anytime,
        )
        persistEdit { putWindow(next) }
        cachedState = next
        _state.value = next
    }

    private fun SharedPreferences.Editor.putWindow(state: MedicationState) {
        putInt(KEY_TIME, state.reminderTime.hour * 60 + state.reminderTime.minute)
        putInt(KEY_GRACE, state.graceHours)
        putBoolean(KEY_ANYTIME, state.anytime)
    }

    /** 设置用户自定义的每日事宜名称；传空白即恢复默认「每日事宜」。 */
    fun setProjectName(name: String) {
        val clean = name.trim()
        synchronized(this) {
            val current = ensureLoaded()
            val next = current.copy(projectName = clean)
            cachedState = next
            _state.value = next
        }
        persistEdit { putString(KEY_PROJECT_NAME, clean) }
    }

    fun setEnabled(enabled: Boolean) {
        synchronized(this) {
            val current = ensureLoaded()
            val next = current.copy(enabled = enabled)
            cachedState = next
            _state.value = next
        }
        persistEdit { putBoolean(KEY_ENABLED, enabled) }
    }

    /** 改提醒时间。调用方负责重排闹钟（见 [MedicationReminder.setReminderTime]）。 */
    fun setReminderTime(time: LocalTime) {
        synchronized(this) {
            val current = ensureLoaded()
            val next = current.copy(reminderTime = time)
            cachedState = next
            _state.value = next
        }
        val minutes = time.hour * 60 + time.minute
        persistEdit { putInt(KEY_TIME, minutes) }
    }

    fun setGate(gate: MedicationGate) {
        synchronized(this) {
            val current = ensureLoaded()
            val next = current.copy(gate = gate)
            cachedState = next
            _state.value = next
        }
        persistEdit { putString(KEY_GATE, gate.name) }
    }

    /** 只改定时模式的补打卡时限，保留当前打卡模式和提醒时间。 */
    fun setGraceHours(hours: Int) {
        val clamped = hours.coerceIn(MedicationSchedule.MIN_GRACE_HOURS, MedicationSchedule.MAX_GRACE_HOURS)
        synchronized(this) {
            val current = ensureLoaded()
            val next = current.copy(graceHours = clamped)
            cachedState = next
            _state.value = next
        }
        persistEdit { putInt(KEY_GRACE, clamped) }
    }

    fun isCheckedIn(day: LocalDate): Boolean = day in read().records

    fun photoFile(record: MedicationRecord): File = File(photoDir, record.photo)

    /** 仅对真实实拍图返回磁盘文件；30 天归档占位记录返回 null。 */
    fun realPhotoFile(record: MedicationRecord): File? =
        if (read().privacyEnabled || record.isPlaceholder) null else photoFile(record)

    /**
     * 把相机拍好的照片转存进 [photoDir]，返回文件名。
     *
     * 复用聊天附件的解码：摆正 EXIF 方向、长边压到 1600px、转 JPEG ——
     * 原图动辄 5MB，一年 365 张不能这么存。
     */
    suspend fun importPhoto(context: Context, uri: Uri, day: LocalDate): Result<String> =
        AttachmentImport.image(context, uri).mapCatching { image ->
            withContext(Dispatchers.IO) {
                photoDir.writeCheckInImage(day.toString(), Base64.decode(image.data, Base64.NO_WRAP))
            }
        }

    /**
     * 用一张已经写进 [photoDir] 的照片打卡。同一天再拍一次 = 换照片（旧照片删掉）。
     */
    @WorkerThread
    @Synchronized
    fun checkIn(day: LocalDate, photo: String, atMillis: Long = System.currentTimeMillis()): Boolean {
        val current = read().records
        val replaced = current[day]?.takeIf { !it.isPlaceholder && it.photo != photo }?.let(::photoFile)
        return saveRecords(current + (day to MedicationRecord(atMillis, photo)), listOfNotNull(replaced))
    }

    /** 撤销打卡，连照片一起删。 */
    @WorkerThread
    @Synchronized
    fun undo(day: LocalDate): Boolean {
        val current = read().records
        val removed = current[day]?.takeUnless { it.isPlaceholder }?.let(::photoFile)
        return saveRecords(current - day, listOfNotNull(removed))
    }

    private fun saveRecords(records: Map<LocalDate, MedicationRecord>, retired: List<File>): Boolean {
        if (!prefs.commitPhotoIndex(KEY_DAYS to MedicationRecords.encode(records))) return false
        val next = read().copy(records = records)
        cachedState = next
        _state.value = next
        if (retired.isNotEmpty()) {
            val retained = records.values.mapTo(hashSetOf()) { it.photo }
            retired.filterNot { it.name in retained }.forEach { it.delete() }
        }
        return true
    }

    /**
     * 自动将超过 30 天的打卡证明实拍图替换为默认打卡徽章占位并删除原文件。
     *
     * [beforeDelete] 用于在删原文件前做外部引用保护（例如周刊拍立得归档拷贝）；
     * 若单日 [beforeDelete] 抛异常，则跳过该日以防破坏引用。
     */
    @Synchronized
    @WorkerThread
    fun archiveExpiredPhotos(
        today: LocalDate = LocalDate.now(),
        beforeDelete: (String, File) -> Unit = { _, _ -> },
    ): Int {
        val current = ensureLoaded()
        val records = current.records
        val expired = MedicationRetention.expiredProofDays(records, today)
        if (expired.isEmpty()) return 0
        val updated = records.toMutableMap()
        val retired = mutableListOf<File>()
        var archived = 0
        for (day in expired) {
            val record = records[day] ?: continue
            val file = photoFile(record)
            if (file.isFile) {
                try {
                    beforeDelete(record.photo, file)
                } catch (_: Exception) {
                    continue
                }
                retired += file
            }
            updated[day] = record.copy(photo = MedicationRetention.DEFAULT_PILL_PLACEHOLDER)
            archived++
        }
        if (archived > 0 && !saveRecords(updated.toMap(), retired)) return 0
        return archived
    }

    /**
     * 备份恢复：补进本机没有的那几天（同一天以本机为准），[settings] 非空时连提醒设置一起写。
     * 照片须已拷进 [photoDir]。调用方负责重排闹钟。
     */
    @Synchronized
    fun restore(checkIns: Map<LocalDate, MedicationRecord>, settings: MedicationState?) {
        if (checkIns.isEmpty() && settings == null) return
        val current = ensureLoaded()
        val mergedRecords = if (checkIns.isNotEmpty()) checkIns + current.records else current.records
        val restoredProjectName = current.projectName.ifBlank { settings?.projectName.orEmpty().trim() }
        val nextState = current.copy(
            enabled = settings?.enabled ?: current.enabled,
            records = mergedRecords,
            reminderTime = settings?.reminderTime ?: current.reminderTime,
            gate = settings?.gate ?: current.gate,
            graceHours = settings?.graceHours ?: current.graceHours,
            anytime = settings?.anytime ?: current.anytime,
            projectName = restoredProjectName,
        )
        awaitPendingWrite()
        val editor = prefs.edit().apply {
            if (checkIns.isNotEmpty()) {
                putStringSet(KEY_DAYS, MedicationRecords.encode(mergedRecords))
            }
            if (settings != null) {
                putWindow(nextState)
                putBoolean(KEY_ENABLED, settings.enabled)
                putString(KEY_GATE, settings.gate.name)
                if (restoredProjectName.isNotBlank()) {
                    putString(KEY_PROJECT_NAME, restoredProjectName)
                }
            }
        }
        if (!editor.commit()) throw AppTextException(R.string.error_write_failed)
        cachedState = nextState
        _state.value = nextState
    }

    private fun awaitPendingWrite() {
        val previous = pendingWriteJob
        if (previous?.isActive == true) runBlocking { previous.join() }
    }

    private fun persistEdit(block: SharedPreferences.Editor.() -> Unit) {
        if (isMainThread()) {
            pendingWriteJob = persistScope.launch { prefs.edit().apply(block).apply() }
        } else {
            awaitPendingWrite()
            prefs.edit().apply(block).apply()
        }
    }

    private fun isMainThread(): Boolean = try {
        Looper.getMainLooper()?.thread === Thread.currentThread()
    } catch (_: Throwable) {
        false
    }

    private companion object {
        const val KEY_PRIVACY = "privacy_enabled"
        const val KEY_GOAL_SKIPPED = "daily_goal_skipped"
        const val KEY_PROJECT_NAME = "project_name"
        const val KEY_ENABLED = "enabled"
        const val KEY_DAYS = "days"
        const val KEY_TIME = "reminder_minutes"
        const val KEY_GATE = "chat_gate"
        const val KEY_GRACE = "grace_hours"
        const val KEY_ANYTIME = "anytime"
    }
}

/** 记录的编解码。独立出来是为了单测（不依赖 Android）。 */
internal object MedicationRecords {

    fun encode(records: Map<LocalDate, MedicationRecord>): Set<String> =
        records.map { (day, record) -> "$day=${record.at}=${record.photo}" }.toSet()

    /** 认不出来的、**没有照片的**条目一律丢弃 —— 没拍照不算打卡。 */
    fun decode(raw: Set<String>): Map<LocalDate, MedicationRecord> = raw.mapNotNull { item ->
        val parts = item.split('=', limit = 3)
        if (parts.size != 3 || parts[2].isBlank()) return@mapNotNull null
        val day = runCatching { LocalDate.parse(parts[0]) }.getOrNull() ?: return@mapNotNull null
        val at = parts[1].toLongOrNull() ?: return@mapNotNull null
        day to MedicationRecord(at, parts[2])
    }.toMap()

    /** 一天中的第几分钟 → 时刻；没存过或越界时用公开版的默认起点。 */
    fun decodeTime(minutes: Int): LocalTime =
        if (minutes in 0 until 24 * 60) LocalTime.of(minutes / 60, minutes % 60) else MedicationSchedule.REMINDER_TIME

    /** 补打卡时限（小时）；没存过或越界时用默认的 12 小时。 */
    fun decodeGrace(hours: Int): Int =
        if (hours in MedicationSchedule.MIN_GRACE_HOURS..MedicationSchedule.MAX_GRACE_HOURS) hours else MedicationSchedule.DEFAULT_GRACE_HOURS
}
