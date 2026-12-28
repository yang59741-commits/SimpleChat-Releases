package com.simplechat.app.medication

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Looper
import android.util.Base64
import androidx.annotation.WorkerThread
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt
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
 * 奖励图的设置与成品，存法照抄 [MedicationStore]：SharedPreferences + `filesDir/medication/reward/`。
 *
 * 成品按**打卡归属日**（[MedicationSchedule.doseDay]）存，与打卡记录一一对应：
 * 揭晓 = 那天有打卡记录。撤销打卡不删图（再打卡还是那张），补拍照片也不重新生成。
 */
class RewardStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences by lazy {
        appContext.getSharedPreferences("simplechat_medication_reward", Context.MODE_PRIVATE)
    }

    val dir: File = File(appContext.filesDir, "medication/reward")

    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    @Volatile
    private var cachedState: RewardState? = null
    @Volatile
    private var pendingWriteJob: Job? = null
    private val _state = MutableStateFlow<RewardState?>(null)

    init {
        persistScope.launch(Dispatchers.IO) { ensureLoaded() }
    }

    val flow: Flow<RewardState> = flow {
        withContext(Dispatchers.IO) { ensureLoaded() }
        emitAll(_state.filterNotNull())
    }

    private fun ensureLoaded(): RewardState {
        cachedState?.let { return it }
        return synchronized(this) {
            cachedState?.let { return@synchronized it }
            readFromPrefsLocked().also { loaded ->
                cachedState = loaded
                _state.value = loaded
            }
        }
    }

    private fun readFromPrefsLocked(): RewardState {
        val images = RewardRecords.decode(prefs.getStringSet(KEY_DAYS, emptySet()).orEmpty())
        val downloaded = decodeDownloadedDays(prefs.getStringSet(KEY_DOWNLOADED_DAYS, emptySet()).orEmpty())
            .filterTo(LinkedHashSet()) { it in images }
        return RewardState(
            settings = RewardSettings(
                enabled = prefs.getBoolean(KEY_ENABLED, false),
                characterRefs = rawCharacters().filter { File(dir, it).isFile },
                characterNote = prefs.getString(KEY_CHARACTER_NOTE, null).orEmpty(),
                styles = rawStyles().map { style -> style.copy(ref = style.ref?.takeIf { File(dir, it).isFile }) },
                watermark = prefs.getBoolean(KEY_WATERMARK, true),
                place = readPlace(),
            ),
            images = images,
            downloadedDays = downloaded,
        )
    }

    fun read(): RewardState = ensureLoaded()

    private fun decodeDownloadedDays(raw: Set<String>): Set<LocalDate> =
        raw.mapNotNullTo(LinkedHashSet()) { runCatching { LocalDate.parse(it) }.getOrNull() }

    private fun encodeDownloadedDays(days: Collection<LocalDate>): Set<String> =
        days.mapTo(LinkedHashSet()) { it.toString() }

    fun markDownloaded(day: LocalDate) = markDownloaded(listOf(day))

    fun markDownloaded(days: Collection<LocalDate>) {
        if (days.isEmpty()) return
        val nextDownloaded = synchronized(this) {
            val current = ensureLoaded()
            val validNew = days.filter { it in current.images }
            if (validNew.isEmpty()) return
            val next = current.downloadedDays + validNew
            if (next == current.downloadedDays) return
            val updated = current.copy(downloadedDays = next)
            cachedState = updated
            _state.value = updated
            next
        }
        persistEdit {
            putStringSet(KEY_DOWNLOADED_DAYS, encodeDownloadedDays(nextDownloaded))
        }
    }

    fun file(name: String): File = File(dir, name)

    fun setEnabled(enabled: Boolean) {
        synchronized(this) {
            val current = ensureLoaded()
            val updated = current.copy(settings = current.settings.copy(enabled = enabled))
            cachedState = updated
            _state.value = updated
        }
        persistEdit { putBoolean(KEY_ENABLED, enabled) }
    }

    fun setCharacterNote(note: String) {
        val clean = note.trim()
        synchronized(this) {
            val current = ensureLoaded()
            val updated = current.copy(settings = current.settings.copy(characterNote = clean))
            cachedState = updated
            _state.value = updated
        }
        persistEdit { putString(KEY_CHARACTER_NOTE, clean) }
    }

    fun setWatermark(on: Boolean) {
        synchronized(this) {
            val current = ensureLoaded()
            val updated = current.copy(settings = current.settings.copy(watermark = on))
            cachedState = updated
            _state.value = updated
        }
        persistEdit { putBoolean(KEY_WATERMARK, on) }
    }

    // ── 参考图与画风 ──────────────────────────────────────
    //
    // 早期版本只有一张角色图（ref_character）和一套画风（ref_style + style_note）。
    // 读的时候老键照样认，第一次改动就换成新键、删掉老键 —— 文件名不变，图不用搬。

    private fun rawCharacters(): List<String> =
        prefs.getString(KEY_REF_CHARACTERS, null)?.let(RewardRefs::decodeNames)
            ?: listOfNotNull(prefs.getString(KEY_REF_CHARACTER, null)?.takeIf { it.isNotBlank() })

    private fun rawStyles(): List<RewardStyle> =
        prefs.getString(KEY_STYLES, null)?.let(RewardRefs::decodeStyles)
            ?: RewardStyle(
                id = LEGACY_STYLE_ID,
                ref = prefs.getString(KEY_REF_STYLE, null)?.takeIf { it.isNotBlank() },
                note = prefs.getString(KEY_STYLE_NOTE, null).orEmpty(),
            ).let { if (it.isEmpty) emptyList() else listOf(it) }

    private fun SharedPreferences.Editor.putCharacters(names: List<String>) =
        putString(KEY_REF_CHARACTERS, RewardRefs.encodeNames(names)).remove(KEY_REF_CHARACTER)

    private fun SharedPreferences.Editor.putStyles(styles: List<RewardStyle>) =
        putString(KEY_STYLES, RewardRefs.encodeStyles(styles)).remove(KEY_REF_STYLE).remove(KEY_STYLE_NOTE)

    private fun saveRef(kind: String, image: Attachment) =
        dir.writeCheckInImage("ref-$kind", Base64.decode(image.data, Base64.DEFAULT))

    /**
     * 补几张角色图，排在已有的后面；超出 [RewardSettings.MAX_CHARACTER_REFS] 的丢掉。
     * 传进来的已经是聊天附件那套导入（摆正方向、长边 ≤1600、JPEG）的结果。
     * @return 实际收下了几张。
     */
    suspend fun addCharacterRefs(images: List<Attachment>): Int = withContext(Dispatchers.IO) {
        synchronized(this@RewardStore) {
            val state = ensureLoaded()
            val current = state.settings.characterRefs.filter { File(dir, it).isFile }
            val room = (RewardSettings.MAX_CHARACTER_REFS - current.size).coerceAtLeast(0)
            val added = mutableListOf<String>()
            try {
                for (image in images.take(room)) added += saveRef("character", image)
            } catch (error: java.io.IOException) {
                added.forEach { file(it).delete() }
                throw error
            }
            if (added.isNotEmpty()) {
                val nextRefs = current + added
                replaceReferences(state.settings.copy(characterRefs = nextRefs))
            }
            added.size
        }
    }

    @WorkerThread
    @Synchronized
    fun removeCharacterRef(name: String) {
        val current = read().settings
        if (name !in current.characterRefs) return
        replaceReferences(current.copy(characterRefs = current.characterRefs - name))
    }

    /** 引用表持久化后才能移除旧文件。存储不足时回到上次确认的引用。 */
    @WorkerThread
    private fun replaceReferences(next: RewardSettings) {
        val state = read()
        val current = state.settings
        fun RewardSettings.paths() = (characterRefs + styles.mapNotNull { it.ref }).toSet()
        fun edit(settings: RewardSettings) = prefs.edit().apply {
            if (current.characterRefs != next.characterRefs) putCharacters(settings.characterRefs)
            if (current.styles != next.styles) putStyles(settings.styles)
        }
        awaitPendingWrite()
        if (!edit(next).commit()) {
            edit(current).apply()
            (next.paths() - current.paths()).forEach { file(it).delete() }
            throw AppTextException(R.string.error_write_failed)
        }
        val updated = state.copy(settings = next)
        cachedState = updated
        _state.value = updated
        (current.paths() - next.paths()).forEach { file(it).delete() }
    }

    /** 加一套空画风，返回它的 id；已满 [RewardSettings.MAX_STYLES] 套时为 null。 */
    fun addStyle(): String? {
        val (id, nextStyles) = synchronized(this) {
            val state = ensureLoaded()
            val current = state.settings.styles
            if (current.size >= RewardSettings.MAX_STYLES) return null
            val newId = UUID.randomUUID().toString()
            val next = current + RewardStyle(newId)
            val updated = state.copy(settings = state.settings.copy(styles = next))
            cachedState = updated
            _state.value = updated
            newId to next
        }
        persistEdit { putStyles(nextStyles) }
        return id
    }

    /** 新画风和参考图一起提交，失败时不留下空方案。 */
    suspend fun setStyleRef(id: String?, image: Attachment): Unit = withContext(Dispatchers.IO) {
        synchronized<Unit>(this@RewardStore) {
            val state = ensureLoaded()
            val current = state.settings.styles
            if (id == null && current.size >= RewardSettings.MAX_STYLES) return@synchronized
            if (id != null && current.none { it.id == id }) return@synchronized
            val name = saveRef("style", image)
            val nextStyles = if (id == null) current + RewardStyle(UUID.randomUUID().toString(), ref = name)
                else current.map { if (it.id == id) it.copy(ref = name) else it }
            replaceReferences(state.settings.copy(styles = nextStyles))
        }
    }

    @WorkerThread
    @Synchronized
    fun removeStyleRef(id: String) {
        val current = read().settings
        replaceReferences(current.copy(styles = current.styles.map { if (it.id == id) it.copy(ref = null) else it }))
    }

    @WorkerThread
    @Synchronized
    fun removeStyle(id: String) {
        val current = read().settings
        replaceReferences(current.copy(styles = current.styles.filterNot { it.id == id }))
    }

    @Synchronized
    fun setStyleNote(id: String, note: String) {
        val state = read()
        val styles = state.settings.styles.map { if (it.id == id) it.copy(note = note.trim()) else it }
        val updated = state.copy(settings = state.settings.copy(styles = styles))
        cachedState = updated
        _state.value = updated
        persistEdit { putStyles(styles) }
    }

    /** 设天气城市；null 清掉（不再加天气）。坐标按字符串存，避免 Float 精度丢失。 */
    fun setPlace(place: WeatherPlace?) {
        synchronized(this) {
            val current = ensureLoaded()
            val updated = current.copy(settings = current.settings.copy(place = place))
            cachedState = updated
            _state.value = updated
        }
        persistEdit {
            if (place == null) {
                remove(KEY_PLACE_NAME).remove(KEY_PLACE_LABEL).remove(KEY_PLACE_LAT).remove(KEY_PLACE_LON)
            } else {
                putString(KEY_PLACE_NAME, place.name)
                    .putString(KEY_PLACE_LABEL, place.label)
                    .putString(KEY_PLACE_LAT, place.latitude.toString())
                    .putString(KEY_PLACE_LON, place.longitude.toString())
            }
        }
    }

    private fun readPlace(): WeatherPlace? {
        val name = prefs.getString(KEY_PLACE_NAME, null)?.takeIf { it.isNotBlank() } ?: return null
        val lat = prefs.getString(KEY_PLACE_LAT, null)?.toDoubleOrNull() ?: return null
        val lon = prefs.getString(KEY_PLACE_LON, null)?.toDoubleOrNull() ?: return null
        return WeatherPlace(name, lat, lon, prefs.getString(KEY_PLACE_LABEL, null) ?: name)
    }

    /**
     * 按「先全部角色图、再今天这套画风的图」的顺序读出参考图 —— 与 [RewardPrompt.build] 里的
     * 「Image 1…n 是角色、Image n+1 是画风」一一对应，顺序不能动。
     */
    suspend fun references(settings: RewardSettings, style: RewardStyle?): List<Attachment> = withContext(Dispatchers.IO) {
        (settings.characterRefs + listOfNotNull(style?.ref)).map { name ->
            Attachment(Attachment.Kind.IMAGE, name, "image/jpeg",
                Base64.encodeToString(File(dir, name).readBytes(), Base64.NO_WRAP))
        }
    }

    /**
     * 存一张生成好的奖励图。服务端给的是 PNG（竖屏 2K 动辄 5MB），一年 365 张存不下：
     * 缩到长边 [STORED_LONG_SIDE]、转 JPEG。同一天重新生成会替换旧图。
     */
    suspend fun saveImage(day: LocalDate, image: Attachment, scene: String, weather: WeatherNow?) = withContext(Dispatchers.IO) {
        val bytes = Base64.decode(image.data, Base64.DEFAULT)
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("undecodable reward image")
        val scale = STORED_LONG_SIDE.toFloat() / max(decoded.width, decoded.height)
        val bitmap = if (scale < 1f) {
            Bitmap.createScaledBitmap(decoded, (decoded.width * scale).roundToInt(), (decoded.height * scale).roundToInt(), true)
                .also { decoded.recycle() }
        } else decoded
        val out = ByteArrayOutputStream()
        val encoded = try { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out) } finally { bitmap.recycle() }
        if (!encoded) throw AppTextException(R.string.error_write_failed)
        val name = dir.writeCheckInImage(day.toString(), out.toByteArray())
        synchronized(this@RewardStore) {
            val current = ensureLoaded()
            val images = current.images
            val nextImages = images + (day to RewardImage(name, scene, weather))
            val updated = current.copy(images = nextImages, downloadedDays = current.downloadedDays - day)
            if (!saveImages(updated, listOfNotNull(images[day]))) {
                File(dir, name).delete()
                throw AppTextException(R.string.error_write_failed)
            }
        }
        com.simplechat.app.zine.ZineScheduler.onMedicationStateChanged(appContext, day)
    }

    /**
     * 批量删除指定日期的奖励图文件与记录（同时清除下载标记）。
     *
     * [beforeDelete] 用于在删文件前保护外部引用（如周刊拍立得归档拷贝）；若单日抛异常则跳过该日。
     */
    @WorkerThread
    fun deleteImages(
        days: Collection<LocalDate>,
        beforeDelete: (String, File) -> Unit = { _, _ -> },
    ): Int = synchronized(this) {
        if (days.isEmpty()) return@synchronized 0
        val current = ensureLoaded()
        val remaining = current.images.toMutableMap()
        val remainingDownloaded = current.downloadedDays.toMutableSet()
        val retired = mutableListOf<RewardImage>()
        for (day in days) {
            val image = remaining[day] ?: continue
            val target = File(dir, image.file)
            if (target.isFile) {
                try {
                    beforeDelete(image.file, target)
                } catch (_: Exception) {
                    continue
                }
            }
            retired += image
            remaining.remove(day)
            remainingDownloaded.remove(day)
        }
        if (retired.isEmpty()) return@synchronized 0
        val updated = current.copy(images = remaining.toMap(), downloadedDays = remainingDownloaded.toSet())
        if (saveImages(updated, retired)) retired.size else 0
    }

    @WorkerThread
    private fun saveImages(next: RewardState, retired: List<RewardImage>): Boolean {
        awaitPendingWrite()
        if (!prefs.commitPhotoIndex(
                KEY_DAYS to RewardRecords.encode(next.images),
                KEY_DOWNLOADED_DAYS to encodeDownloadedDays(next.downloadedDays),
            )) return false
        cachedState = next
        _state.value = next
        if (retired.isNotEmpty()) {
            val retained = next.images.values.mapTo(hashSetOf()) { it.file }
            retired.filterNot { it.file in retained }.forEach { file(it.file).delete() }
        }
        return true
    }

    /**
     * 备份恢复：补进本机没有的那几天的图（同一天以本机为准）；[settings] 非空时连设置一起写。
     * 图片与参考图须已拷进 [dir]。
     */
    fun restore(
        images: Map<LocalDate, RewardImage>,
        settings: RewardSettings?,
        downloadedDays: Set<LocalDate> = emptySet(),
    ) {
        if (images.isEmpty() && settings == null && downloadedDays.isEmpty()) return
        synchronized(this) {
            val current = ensureLoaded()
            val mergedImages = if (images.isNotEmpty()) images + current.images else current.images
            val mergedDownloaded = (current.downloadedDays + downloadedDays.filter { it in mergedImages })
            awaitPendingWrite()
            val edit = prefs.edit()
            if (images.isNotEmpty()) {
                edit.putStringSet(KEY_DAYS, RewardRecords.encode(mergedImages))
            }
            if (mergedDownloaded != current.downloadedDays) {
                edit.putStringSet(KEY_DOWNLOADED_DAYS, encodeDownloadedDays(mergedDownloaded))
            }
            if (settings != null) {
                edit.putBoolean(KEY_ENABLED, settings.enabled)
                    .putString(KEY_CHARACTER_NOTE, settings.characterNote.trim())
                    .putBoolean(KEY_WATERMARK, settings.watermark)
                    .putCharacters(settings.characterRefs.take(RewardSettings.MAX_CHARACTER_REFS))
                    .putStyles(settings.styles.take(RewardSettings.MAX_STYLES))
                settings.place?.let { place ->
                    edit.putString(KEY_PLACE_NAME, place.name)
                        .putString(KEY_PLACE_LABEL, place.label)
                        .putString(KEY_PLACE_LAT, place.latitude.toString())
                        .putString(KEY_PLACE_LON, place.longitude.toString())
                }
            }
            if (!edit.commit()) throw AppTextException(R.string.error_write_failed)
            // 恢复可能同时拷入了新参考图文件，刷新内存快照以确保 isFile 检查结果最新
            val reloaded = readFromPrefsLocked()
            cachedState = reloaded
            _state.value = reloaded
        }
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

    /**
     * 通知里用的模糊预览：缩到 9×16 个像素再分几步双线性放大。
     * 不靠 RenderScript / API 31 的模糊，任何版本都只剩柔和的色块 —— 看得出「有图」，看不出画的是什么。
     */
    fun blurredPreview(name: String): Bitmap? {
        val file = File(dir, name)
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 64) sample *= 2
        val decoded = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        val portrait = decoded.height >= decoded.width
        val (w, h) = if (portrait) 9 to 16 else 16 to 9
        var bitmap = Bitmap.createScaledBitmap(decoded, w, h, true)
        if (bitmap !== decoded) decoded.recycle()
        // 每步放大 4 倍：一步放到底会出现明显的十字格
        for (factor in intArrayOf(4, 4, 4)) {
            val next = Bitmap.createScaledBitmap(bitmap, bitmap.width * factor, bitmap.height * factor, true)
            if (next !== bitmap) bitmap.recycle()
            bitmap = next
        }
        return bitmap
    }

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_REF_CHARACTERS = "ref_characters"
        const val KEY_STYLES = "styles"
        const val KEY_CHARACTER_NOTE = "character_note"

        /** 老版本的单张角色图 / 单套画风，只读不写。 */
        const val KEY_REF_CHARACTER = "ref_character"
        const val KEY_REF_STYLE = "ref_style"
        const val KEY_STYLE_NOTE = "style_note"
        const val LEGACY_STYLE_ID = "legacy"
        const val KEY_WATERMARK = "watermark"
        const val KEY_DAYS = "days"
        const val KEY_DOWNLOADED_DAYS = "downloaded_days"
        const val KEY_PLACE_NAME = "place_name"
        const val KEY_PLACE_LABEL = "place_label"
        const val KEY_PLACE_LAT = "place_lat"
        const val KEY_PLACE_LON = "place_lon"

        /** 1080×1920：手机壁纸够用，单张 ~400KB。 */
        const val STORED_LONG_SIDE = 1920
    }
}
