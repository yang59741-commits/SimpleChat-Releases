package com.simplechat.app.medication

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Looper
import android.util.Base64
import com.simplechat.app.data.Attachment
import com.simplechat.app.media.ImageOptions
import com.simplechat.app.media.MediaConfig
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * 每日奖励图的设置。
 *
 * 参考图文件名都在 [RewardStore.dir] 下，带时间戳：换图后文件名变，界面按文件名缓存的缩略图自然失效。
 *
 * @property characterRefs 同一个角色的几张图（正脸 / 侧面 / 全身……），**一起**发给模型，
 *   最多 [MAX_CHARACTER_REFS] 张。多给几个角度，长相更稳。
 * @property styles 几套画风，每天**随机挑一套**用（见 [RewardStyles.pick]），最多 [MAX_STYLES] 套。
 */
data class RewardSettings(
    val enabled: Boolean = false,
    val characterRefs: List<String> = emptyList(),
    val characterNote: String = "",
    val styles: List<RewardStyle> = emptyList(),
    val watermark: Boolean = true,
    /** 天气城市；null = 不加天气。 */
    val place: WeatherPlace? = null,
) {
    companion object {
        /**
         * 角色图上限。接口一次最多收 10 张（[com.simplechat.app.media.MediaApi.MAX_REFERENCES]），
         * 但同一角色给到三个角度就够了，再多每张的分量被摊薄，反而容易画走样。
         */
        const val MAX_CHARACTER_REFS = 3

        /** 画风上限。每天只用一套，不占接口的张数，限制只是为了设置页不至于长成一面墙。 */
        const val MAX_STYLES = 6
    }
}

/**
 * 一套画风：一张画风图和 / 或一段补充描述，至少有一样才算数（见 [isEmpty]）。
 *
 * @property id 稳定标识，界面编辑、删除时按它找；与文件名无关。
 */
@Serializable
data class RewardStyle(
    val id: String,
    val ref: String? = null,
    val note: String = "",
) {
    val isEmpty: Boolean get() = ref == null && note.isBlank()
}

internal object RewardStyles {
    /** 今天用哪套画风：在有内容的几套里随机挑一套；一套都没有时为 null。 */
    fun pick(styles: List<RewardStyle>, random: Random): RewardStyle? =
        styles.filterNot { it.isEmpty }.takeIf { it.isNotEmpty() }?.random(random)
}

/**
 * 某一天生成好的奖励图。
 *
 * @property weather 生成时查到的那晚天气；没设城市或没查到为 null。
 */
data class RewardImage(val file: String, val scene: String, val weather: WeatherNow? = null) {
    /** 里程碑纪念版是连续第几天；普通的一晚为 null。 */
    val milestone: Int? get() = RewardScenes.milestoneOf(scene)
}

data class RewardState(
    val settings: RewardSettings = RewardSettings(),
    val images: Map<LocalDate, RewardImage> = emptyMap(),
    val downloadedDays: Set<LocalDate> = emptySet(),
)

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
        persistEdit(syncCommitOffMain = true) {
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

    private fun saveRef(kind: String, image: Attachment, index: Int = 0): String {
        dir.mkdirs()
        val name = "ref-$kind-${System.currentTimeMillis()}-$index.jpg"
        File(dir, name).writeBytes(Base64.decode(image.data, Base64.DEFAULT))
        return name
    }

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
            val added = images.take(room).mapIndexed { index, image -> saveRef("character", image, index) }
            if (added.isNotEmpty()) {
                val nextRefs = current + added
                val updated = state.copy(settings = state.settings.copy(characterRefs = nextRefs))
                cachedState = updated
                _state.value = updated
                persistEdit(syncCommitOffMain = true) { putCharacters(nextRefs) }
            }
            added.size
        }
    }

    fun removeCharacterRef(name: String) {
        val nextRefs = synchronized(this) {
            val state = ensureLoaded()
            val current = state.settings.characterRefs
            if (name !in current) return
            val next = current - name
            val updated = state.copy(settings = state.settings.copy(characterRefs = next))
            cachedState = updated
            _state.value = updated
            next
        }
        persistEdit(
            syncCommitOffMain = true,
            filesToDelete = listOf(File(dir, name)),
        ) { putCharacters(nextRefs) }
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
        persistEdit(syncCommitOffMain = true) { putStyles(nextStyles) }
        return id
    }

    /** 给某套画风换图；这套已被删了就什么也不做。 */
    suspend fun setStyleRef(id: String, image: Attachment): Unit = withContext(Dispatchers.IO) {
        synchronized<Unit>(this@RewardStore) {
            val state = ensureLoaded()
            val current = state.settings.styles
            val old = current.firstOrNull { it.id == id } ?: return@synchronized
            val name = saveRef("style", image)
            val nextStyles = current.map { if (it.id == id) it.copy(ref = name) else it }
            val updated = state.copy(settings = state.settings.copy(styles = nextStyles))
            cachedState = updated
            _state.value = updated
            val oldFile = old.ref?.takeIf { it != name }?.let { File(dir, it) }
            persistEdit(
                syncCommitOffMain = true,
                filesToDelete = listOfNotNull(oldFile),
            ) { putStyles(nextStyles) }
        }
    }

    fun removeStyleRef(id: String) = updateStyle(id) { it.copy(ref = null) }

    fun setStyleNote(id: String, note: String) = updateStyle(id) { it.copy(note = note.trim()) }

    fun removeStyle(id: String) {
        val (nextStyles, oldRef) = synchronized(this) {
            val state = ensureLoaded()
            val current = state.settings.styles
            val old = current.firstOrNull { it.id == id } ?: return
            val next = current - old
            val updated = state.copy(settings = state.settings.copy(styles = next))
            cachedState = updated
            _state.value = updated
            next to old.ref
        }
        persistEdit(
            syncCommitOffMain = true,
            filesToDelete = listOfNotNull(oldRef?.let { File(dir, it) }),
        ) { putStyles(nextStyles) }
    }

    private fun updateStyle(id: String, change: (RewardStyle) -> RewardStyle) {
        val (nextStyles, deletedFile) = synchronized(this) {
            val state = ensureLoaded()
            val current = state.settings.styles
            val old = current.firstOrNull { it.id == id } ?: return
            val next = change(old)
            val updatedList = current.map { if (it.id == id) next else it }
            val updatedState = state.copy(settings = state.settings.copy(styles = updatedList))
            cachedState = updatedState
            _state.value = updatedState
            val removed = old.ref?.takeIf { it != next.ref }?.let { File(dir, it) }
            updatedList to removed
        }
        persistEdit(
            syncCommitOffMain = true,
            filesToDelete = listOfNotNull(deletedFile),
        ) { putStyles(nextStyles) }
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
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        bitmap.recycle()
        dir.mkdirs()
        val name = "$day-${System.currentTimeMillis()}.jpg"
        File(dir, name).writeBytes(out.toByteArray())
        synchronized(this@RewardStore) {
            val current = ensureLoaded()
            val images = current.images
            val oldFile = images[day]?.let { File(dir, it.file) }
            val nextImages = images + (day to RewardImage(name, scene, weather))
            // 重新生成的图尚未保存到相册，清除该日旧图的已下载标记
            val nextDownloaded = current.downloadedDays - day
            val updated = current.copy(images = nextImages, downloadedDays = nextDownloaded)
            cachedState = updated
            _state.value = updated
            persistEdit(
                syncCommitOffMain = true,
                filesToDelete = listOfNotNull(oldFile),
            ) {
                putStringSet(KEY_DAYS, RewardRecords.encode(nextImages))
                putStringSet(KEY_DOWNLOADED_DAYS, encodeDownloadedDays(nextDownloaded))
            }
        }
        com.simplechat.app.zine.ZineScheduler.onMedicationStateChanged(appContext, day)
    }

    /**
     * 批量删除指定日期的奖励图文件与记录（同时清除下载标记）。
     *
     * [beforeDelete] 用于在删文件前保护外部引用（如周刊拍立得归档拷贝）；若单日抛异常则跳过该日。
     */
    fun deleteImages(
        days: Collection<LocalDate>,
        beforeDelete: (String, File) -> Unit = { _, _ -> },
    ): Int = synchronized(this) {
        if (days.isEmpty()) return@synchronized 0
        val current = ensureLoaded()
        val remaining = current.images.toMutableMap()
        val remainingDownloaded = current.downloadedDays.toMutableSet()
        var deleted = 0
        for (day in days) {
            val image = remaining[day] ?: continue
            val target = File(dir, image.file)
            if (target.isFile) {
                try {
                    beforeDelete(image.file, target)
                } catch (_: Exception) {
                    continue
                }
                target.delete()
            }
            remaining.remove(day)
            remainingDownloaded.remove(day)
            deleted++
        }
        if (deleted > 0) {
            val finalImages = remaining.toMap()
            val finalDownloaded = remainingDownloaded.toSet()
            val updated = current.copy(images = finalImages, downloadedDays = finalDownloaded)
            cachedState = updated
            _state.value = updated
            persistEdit(syncCommitOffMain = true) {
                putStringSet(KEY_DAYS, RewardRecords.encode(finalImages))
                putStringSet(KEY_DOWNLOADED_DAYS, encodeDownloadedDays(finalDownloaded))
            }
        }
        deleted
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
            val previous = pendingWriteJob
            if (previous?.isActive == true) {
                runBlocking { previous.join() }
            }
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
            edit.commit()
            // 恢复可能同时拷入了新参考图文件，刷新内存快照以确保 isFile 检查结果最新
            val reloaded = readFromPrefsLocked()
            cachedState = reloaded
            _state.value = reloaded
        }
    }

    private fun persistEdit(
        syncCommitOffMain: Boolean = false,
        filesToDelete: List<File> = emptyList(),
        block: SharedPreferences.Editor.() -> Unit,
    ) {
        if (isMainThread()) {
            pendingWriteJob = persistScope.launch {
                prefs.edit().apply(block).apply()
                filesToDelete.forEach { runCatching { it.delete() } }
            }
        } else {
            val previous = pendingWriteJob
            if (previous?.isActive == true) {
                runBlocking { previous.join() }
            }
            val editor = prefs.edit().apply(block)
            if (syncCommitOffMain) editor.commit() else editor.apply()
            filesToDelete.forEach { runCatching { it.delete() } }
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

/**
 * 成品记录的编解码：`yyyy-MM-dd=文件名=场景key[=天气]`。独立出来是为了单测。
 * 天气是第三阶段加的，老记录只有三段，照样读。
 */
internal object RewardRecords {

    fun encode(images: Map<LocalDate, RewardImage>): Set<String> =
        images.map { (day, image) ->
            listOfNotNull(day.toString(), image.file, image.scene, image.weather?.encode()).joinToString("=")
        }.toSet()

    fun decode(raw: Set<String>): Map<LocalDate, RewardImage> = raw.mapNotNull { item ->
        val parts = item.split('=', limit = 4)
        if (parts.size < 3 || parts[1].isBlank()) return@mapNotNull null
        val day = runCatching { LocalDate.parse(parts[0]) }.getOrNull() ?: return@mapNotNull null
        day to RewardImage(parts[1], parts[2], parts.getOrNull(3)?.let(WeatherNow::decode))
    }.toMap()
}

/** 参考图列表的编解码。独立出来是为了单测；坏数据读成空，不抛异常。 */
internal object RewardRefs {
    private val json = Json { ignoreUnknownKeys = true }
    private val styleList = ListSerializer(RewardStyle.serializer())

    /** 文件名只含 `ref-character-<毫秒>-<序号>.jpg` 这类字符，不会撞上分隔符。 */
    fun encodeNames(names: List<String>): String = names.joinToString("|")

    fun decodeNames(raw: String): List<String> = raw.split('|').filter { it.isNotBlank() }.distinct()

    fun encodeStyles(styles: List<RewardStyle>): String = json.encodeToString(styleList, styles)

    fun decodeStyles(raw: String): List<RewardStyle> =
        runCatching { json.decodeFromString(styleList, raw) }.getOrDefault(emptyList())
            .filter { it.id.isNotBlank() }.distinctBy { it.id }
}

/** 某一天奖励图的进行中状态。没在生成也没失败 = 不在表里。 */
sealed interface RewardStatus {
    data object Generating : RewardStatus
    data class Failed(val error: Throwable) : RewardStatus
}

/**
 * 生成奖励图。挂在 AppContainer 上、用应用级作用域：离开打卡页不会打断「冲洗」。
 *
 * - 同一天同时只跑一个任务。
 * - 自动触发（进页面、打卡后）每天最多 [AUTO_ATTEMPTS] 次，失败了不会每进一次页面就再花一次钱；
 *   手动点「重试 / 重新生成」不受限。
 * - 失败只影响奖励图本身，打卡照常 —— 这里只读 [MedicationStore] 的打卡日子（算里程碑）。
 * - 天气查不到不算失败：少一句天气照样画。
 *
 * @param checkedDays 已打卡的日子，用来判断今晚打卡后是不是里程碑。
 * @param weather 那一晚提醒钟点的天气；没设城市、没网都返回 null，不抛异常。
 */
class RewardEngine(
    private val store: RewardStore,
    private val config: suspend () -> MediaConfig,
    private val generate: suspend (MediaConfig, String, List<Attachment>, ImageOptions) -> Attachment,
    private val scope: CoroutineScope,
    private val checkedDays: () -> Set<LocalDate> = { emptySet() },
    private val weather: suspend (LocalDate, WeatherPlace) -> WeatherNow? = { _, _ -> null },
    private val random: Random = Random.Default,
) {
    private val _status = MutableStateFlow<Map<LocalDate, RewardStatus>>(emptyMap())
    val status: StateFlow<Map<LocalDate, RewardStatus>> = _status.asStateFlow()

    private val autoAttempts = mutableMapOf<LocalDate, Int>()
    private val running = mutableSetOf<LocalDate>()

    /**
     * @param manual 用户点的按钮：不计自动次数上限。
     * @param replace 已经有图了也重新生成（「换一张」）。
     * @return 这次真的开工了就返回任务（后台预生成要等它做完）；去重 / 已有图 / 超次数时为 null。
     */
    fun prepare(day: LocalDate, manual: Boolean = false, replace: Boolean = false): Job? {
        // 只在主线程调用；running 在挂起前就占位，连点两下不会发两次请求
        if (day in running) return null
        if (!manual && (autoAttempts[day] ?: 0) >= AUTO_ATTEMPTS) return null
        val state = store.read()
        if (!replace && day in state.images) return null
        running += day
        return scope.launch {
            try {
                // 读配置失败（Keystore 不可用之类）当作没配好，不能让异常掉进应用级作用域把进程带崩
                val cfg = try { config() } catch (e: CancellationException) { throw e } catch (_: Exception) { return@launch }
                if (RewardReadiness.of(state.settings, cfg.effectiveImageApiKey) != RewardReadiness.READY) return@launch
                if (!manual) autoAttempts[day] = (autoAttempts[day] ?: 0) + 1
                _status.update { it + (day to RewardStatus.Generating) }
                develop(day, state, cfg)
            } finally {
                running -= day
            }
        }
    }

    private suspend fun develop(day: LocalDate, state: RewardState, cfg: MediaConfig) {
        try {
            val settings = state.settings
            // 每张图各抽一次画风：「换一张」也可能换到另一套；没有角色参考图时，只从带参考图的画风里抽
            val stylePool = if (settings.characterRefs.isEmpty()) {
                settings.styles.filter { it.ref != null }
            } else {
                settings.styles
            }
            val style = RewardStyles.pick(stylePool, random)
            val refs = store.references(settings, style)
            if (refs.isEmpty()) {
                _status.update { it - day }
                return
            }
            // 今晚打了卡是连续第几天：正好是里程碑就画纪念版（预生成时还没打卡，按「打了」算）
            val milestone = MedicationSchedule.milestoneReached(RewardScenes.streakIfCheckedIn(checkedDays(), day))
            // 纪念版是一场「庆祝」，不受天气左右，也就不去查
            val tonight = if (milestone == null) settings.place?.let { weather(day, it) } else null
            val scene = milestone?.let(RewardScenes::milestone)
                ?: RewardScenes.pick(day, state.images.mapValues { it.value.scene }, tonight?.kind)
            val prompt = RewardPrompt.build(
                scene = scene,
                characterImages = settings.characterRefs.size,
                hasStyle = style?.ref != null,
                characterNote = settings.characterNote,
                styleNote = style?.note.orEmpty(),
                weather = tonight,
                special = milestone != null,
            )
            val image = generate(cfg, prompt, refs, ImageOptions(SIZE, settings.watermark))
            store.saveImage(day, image, scene.key, tonight)
            _status.update { it - day }
        } catch (e: CancellationException) {
            _status.update { it - day }
            throw e
        } catch (e: Exception) {
            _status.update { it + (day to RewardStatus.Failed(e)) }
        }
    }

    /** 关掉开关或改了参考图后，把旧的失败提示清掉。 */
    fun clearFailures() = _status.update { map -> map.filterValues { it == RewardStatus.Generating } }

    private companion object {
        const val AUTO_ATTEMPTS = 3

        /** 竖屏 9:16。也恰好是常见文生图模型推荐的竖屏分辨率。 */
        const val SIZE = "1440x2560"
    }
}
