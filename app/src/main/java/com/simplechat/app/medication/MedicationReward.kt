package com.simplechat.app.medication

import com.simplechat.app.data.Attachment
import com.simplechat.app.media.ImageOptions
import com.simplechat.app.media.MediaConfig
import java.time.LocalDate
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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

    /** 文件名只含 `ref-character-<编号>.jpg` 这类字符，不会撞上分隔符。 */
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
