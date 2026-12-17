package com.simplechat.app.zine

import androidx.compose.runtime.Immutable
import com.simplechat.app.db.LinkedConversationRow
import com.simplechat.app.db.ZineMessageRow
import com.simplechat.app.media.DoubaoRealtimeProtocol
import com.simplechat.app.medication.MedicationRecord
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardState
import com.simplechat.app.medication.WeatherKind
import com.simplechat.app.medication.WeatherNow
import com.simplechat.app.memory.MemoryConsolidation
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryOrigin
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteRules
import com.simplechat.app.notes.StickyNoteStatus
import com.simplechat.app.ui.chat.AlieStickers
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

@Serializable
enum class ZineStampMode { SEASON, MIX }

@Serializable
enum class ZineStampTone { AUTO, VINTAGE, BRIGHT }

@Serializable
enum class ZineSeasonAnimal(val id: String) {
    DOG("dog"),
    TIGER("tiger"),
    BEAR("bear"),
    WOLF("wolf");

    companion object {
        fun ofMonth(month: Int): ZineSeasonAnimal = when (month) {
            3, 4, 5 -> DOG
            6, 7, 8 -> TIGER
            9, 10, 11 -> BEAR
            else -> WOLF
        }

        fun fromId(raw: String?): ZineSeasonAnimal =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: WOLF
    }
}

@Immutable
@Serializable
data class ZineSettings(
    val autoBind: Boolean = true,
    /** 开启打卡提醒时，周日晚等打卡后再自动装订，避免漏掉周日满勤印章。 */
    val waitForMedication: Boolean = true,
    /** 固定/兜底推送时刻：`21:00` / `23:00` / `mon_08:00`（兼容旧值 `20:30` / `22:00`）。 */
    val deliveryTime: String = "21:00",
    val autoCover: Boolean = true,
    val privacyDefault: Boolean = false,
    val stampMode: ZineStampMode = ZineStampMode.SEASON,
    val stampTone: ZineStampTone = ZineStampTone.AUTO,
    /** null = 跟随每期所属季节；非空 = 强制统一使用该季节印章。 */
    val seasonOverride: ZineSeasonAnimal? = null,
    /** 自定义满勤爪印文件名（保存在 `filesDir/zine/` 下）；null = 默认手账星印。 */
    val customPawFile: String? = null,
    /** 空串 = 自动选择低成本 Flash 模型；非空 = 指定的模型 ID。 */
    val modelId: String = "",
    val allowBackgroundCloud: Boolean = false,
    /** 自定义四季手账徽章文件名（key = [ZineSeasonAnimal.id]，文件保存在 `filesDir/zine/` 下）。 */
    val customSeasonStamps: Map<String, String> = emptyMap(),
    /** 用户自定义的周报徽章制作提示词；空串 = 使用内置默认单色暖棕炭色蜡笔手账印章画风提示词。 */
    val customBadgePrompt: String = "",
) {
    fun customStampFile(animal: ZineSeasonAnimal): String? = customSeasonStamps[animal.id]

    internal fun allowsCloud(scheduled: Boolean) = !scheduled || allowBackgroundCloud

    val isMondayMorningDelivery: Boolean
        get() = deliveryTime == DELIVERY_MONDAY_MORNING

    fun parsedDeliveryTime(): LocalTime = when (deliveryTime) {
        "20:30" -> LocalTime.of(20, 30)
        "22:00" -> LocalTime.of(22, 0)
        "23:00" -> LocalTime.of(23, 0)
        DELIVERY_MONDAY_MORNING -> LocalTime.of(8, 0)
        else -> LocalTime.of(21, 0)
    }

    companion object {
        const val DELIVERY_MONDAY_MORNING = "mon_08:00"
    }
}

@Immutable
@Serializable
data class ZineStats(
    val turns: Int = 0,
    val newMemories: Int = 0,
    val medDone: Int = 0,
    val medTotal: Int = 7,
    val voiceMinutes: Int = 0,
)

@Immutable
@Serializable
data class ZineDayStamp(
    val wd: String,
    val date: String,
    val isoDate: String = "",
    val done: Boolean = false,
    val time: String = "",
    val weather: String = "",
    val temp: String = "",
    val milestone: Boolean = false,
    val rewardFile: String? = null,
    val photoFile: String? = null,
    val rewardTitle: String = "",
)

@Immutable
@Serializable
data class ZinePolaroid(
    val day: String,
    val date: String,
    val title: String,
    val weather: String = "",
    val milestone: Boolean = false,
    val imageFile: String? = null,
    val isReward: Boolean = true,
)

@Immutable
@Serializable
data class ZineTopic(
    val name: String,
    val turns: Int,
    val pct: Int,
    val date: String = "",
    val quote: String = "",
)

@Immutable
@Serializable
data class ZineMemoryItem(
    val id: String,
    val category: String,
    val topic: String,
    val content: String,
    val source: String = "",
    val pinned: Boolean = false,
)

@Immutable
@Serializable
data class ZineVoiceClip(
    val id: String,
    val title: String,
    val whenLabel: String,
    val duration: String,
    val quote: String,
    val memorySaved: Boolean = false,
    val lines: List<String> = emptyList(),
    val stickerId: String = "alie_hug",
    val note: String = "",
    val bars: List<Int> = DEFAULT_WAVE_BARS,
) {
    companion object {
        val DEFAULT_WAVE_BARS = listOf(28, 54, 78, 62, 88, 46, 94, 70, 52, 84, 64, 90, 42, 76, 58, 82, 48, 66, 36, 50)
    }
}

@Immutable
@Serializable
data class ZineLetter(
    val stickerId: String = "alie_happy",
    val action: String = "",
    val paragraphs: List<String> = emptyList(),
)

@Immutable
@Serializable
data class ZineMedSummary(
    val done: Int = 0,
    val total: Int = 7,
    val avgTime: String = "",
    val headline: String = "",
) {
    val full: Boolean get() = done >= total && total > 0
}

@Immutable
@Serializable
data class ZineStickyNoteItem(
    val id: String,
    val content: String,
    val done: Boolean = false,
    val locked: Boolean = false,
    val colorIndex: Int = 0,
    val dueLabel: String = "",
    val tiltSeed: Int = 0,
)

@Immutable
@Serializable
data class ZineStickyBoard(
    val notes: List<ZineStickyNoteItem> = emptyList(),
    val assistantComment: String = "",
    val activeCount: Int = 0,
    val doneCount: Int = 0,
)

@Immutable
@Serializable
data class ZineIssue(
    val id: String,
    val vol: Int,
    val monthGroup: String,
    val weekStartIso: String,
    val weekEndIso: String,
    val dateRange: String,
    val postmarkPlace: String,
    val postmarkDate: String,
    val title: String,
    val epigraph: String,
    val moods: List<String> = emptyList(),
    val coverFile: String? = null,
    val coverCaption: String = "",
    val coverPrompt: String = "",
    val seasonAnimal: String = "wolf",
    val stats: ZineStats = ZineStats(),
    val days: List<ZineDayStamp> = emptyList(),
    val medSummary: ZineMedSummary = ZineMedSummary(),
    val polaroids: List<ZinePolaroid> = emptyList(),
    val topics: List<ZineTopic> = emptyList(),
    val memories: List<ZineMemoryItem> = emptyList(),
    val voiceClips: List<ZineVoiceClip> = emptyList(),
    val letter: ZineLetter = ZineLetter(),
    /** true = 硫酸纸封腰尚未拆封。 */
    val sealed: Boolean = true,
    /** true = 封底时间胶囊已盖章。 */
    val capsuleSealed: Boolean = false,
    val createdAt: Long = 0L,
    val autoBound: Boolean = false,
    val editorialSource: ZineEditorialSource? = null,
    val pendingCloudRetry: Boolean = false,
    val excerpts: List<ZineExcerpt> = emptyList(),
    /** 再次装订会更新 createdAt 以提醒读者，封面期限仍从首次装订起算。旧刊沿用原有的 createdAt。 */
    val firstBoundAt: Long? = null,
    val editedFields: Set<ZineEditorialField> = emptySet(),
    val lockedFields: Set<ZineEditorialField> = emptySet(),
    val coverLockedByUser: Boolean = false,
    /** 月份栏杂志封面文件（`magazineCoverIsFull == true` 为完整成品杂志封面；`false` 为旧版无字装饰底图，展示时本机合成）。 */
    val magazineCoverFile: String? = null,
    val magazineCoverIsFull: Boolean = false,
    val magazineDesign: String? = null,
    /** 新绘的封面或画室夹图。旧刊的 cover-* 也可能是归档的打卡实拍，不能仅凭文件名认定。 */
    val coverIsArtwork: Boolean = false,
    val stickyBoard: ZineStickyBoard = ZineStickyBoard(),
) {
    internal val coverLockAt: Long get() = (firstBoundAt ?: createdAt) + 48L * 60 * 60 * 1000

    internal fun isCoverLocked(nowMs: Long = System.currentTimeMillis()): Boolean = coverLockedByUser || nowMs >= coverLockAt

    internal fun magazineForCover(source: String?): String? = magazineCoverFile?.takeIf { source != null && source == coverFile }

    // 撤销或重拍后，即使封面已定稿也不能引用已失效的奖励或实拍图。
    internal fun coverAfterCheckIns(updatedDays: List<ZineDayStamp>): String? = coverFile?.takeUnless { file ->
        days.any { it.rewardFile == file || it.photoFile == file } &&
            updatedDays.none { it.done && (it.rewardFile == file || it.photoFile == file) }
    }
}

/** 手动摘录仅参与本地排版，不作为长期记忆、模型输入或海报内容。 */
@Serializable
@Immutable
data class ZineExcerpt(
    val id: String,
    val weekId: String,
    val text: String,
    val note: String,
    val color: Int,
    val createdAt: Long,
    val source: ZineExcerptSource? = null,
)

/** 消息 ID 定位具体分支，版本号只记录摘录当时的显示顺序。 */
@Serializable
@Immutable
data class ZineExcerptSource(
    val conversationId: String,
    val messageId: String,
    val variantIndex: Int,
    val role: String,
    val createdAt: Long,
    val canLocate: Boolean = true,
    val conversationTitle: String = "",
)

@Serializable
enum class ZineEditorialSource { AI, LOCAL_FALLBACK }

/** 用户手动从生图画作夹进某一周手账周刊的拍立得候选条目。 */
@Immutable
@Serializable
data class ClippedZinePolaroid(
    val id: String = java.util.UUID.randomUUID().toString(),
    val weekId: String,
    val day: String,
    val date: String,
    val title: String,
    val weather: String = "",
    val imageFile: String,
    val createdAt: Long = System.currentTimeMillis(),
) {
    fun toPolaroid(): ZinePolaroid = ZinePolaroid(
        day = day,
        date = date,
        title = title,
        weather = weather,
        milestone = false,
        imageFile = imageFile,
        isReward = false,
    )
}

@Immutable
data class ZineState(
    val settings: ZineSettings = ZineSettings(),
    val issues: List<ZineIssue> = emptyList(),
    val dismissedBannerIssueId: String? = null,
    val clippedPolaroids: List<ClippedZinePolaroid> = emptyList(),
    val pendingCovers: Map<String, String> = emptyMap(),
    val draftSnapshot: ZineDraftSnapshot? = null,
    val pendingExcerpts: List<ZineExcerpt> = emptyList(),
) {
    fun excerptsFor(weekId: String): List<ZineExcerpt> =
        issues.firstOrNull { it.id == weekId }?.excerpts ?: pendingExcerpts.filter { it.weekId == weekId }

    val latestIssue: ZineIssue? get() = issues.firstOrNull()
    internal fun needsScheduledIssue(weekId: String) = settings.autoBind && issues.none {
        it.id == weekId && it.autoBound && !(it.pendingCloudRetry && settings.allowBackgroundCloud)
    }
    val pendingBannerIssue: ZineIssue?
        get() = latestIssue?.takeIf { it.sealed && it.id != dismissedBannerIssueId }
}

@Immutable
data class ZineChronicleSummary(
    val totalWeeks: Int,
    val totalMemories: Int,
    val totalMedDays: Int,
    val totalVoiceMinutes: Int,
    val startedSince: String,
)

/**
 * 本周七天集章状态（周一 = 1 … 周日 = 7）。
 *
 * 当天完成每日打卡即盖上当天爪印印章（与周刊内「七日打卡印章」一一对应）；
 * 同时保留聊过天与新增记忆标记供点击某天展开明细查看。
 */
@Immutable
data class ZineDraftDay(
    val date: LocalDate,
    val hasChat: Boolean = false,
    val hasMemory: Boolean = false,
    val hasMed: Boolean = false,
    val milestone: Boolean = false,
    val isToday: Boolean = false,
    val isFuture: Boolean = false,
    val rewardFile: String? = null,
) {
    val stamped: Boolean get() = hasMed
}

@Immutable
data class ZineDraftProgress(
    val window: ZineCompiler.WeekWindow,
    val days: List<ZineDraftDay>,
    val weekChatTurns: Int = 0,
    val weekNewMemories: Int = 0,
    val weekMedDone: Int = 0,
) {
    val stampedCount: Int get() = days.count { it.stamped }
}

/** Each mask uses one bit per weekday, starting with Monday at the lowest bit. */
@Immutable
@Serializable
data class ZineDraftSnapshot(
    val weekId: String,
    val chatDayMask: Int,
    val memoryDayMask: Int,
) {
    internal fun hasChat(day: LocalDate): Boolean = (chatDayMask and day.stampBit()) != 0

    internal fun hasMemory(day: LocalDate): Boolean = (memoryDayMask and day.stampBit()) != 0

    companion object {
        internal fun from(progress: ZineDraftProgress): ZineDraftSnapshot {
            var chatDayMask = 0
            var memoryDayMask = 0
            for (day in progress.days) {
                if (day.hasChat) chatDayMask = chatDayMask or day.date.stampBit()
                if (day.hasMemory) memoryDayMask = memoryDayMask or day.date.stampBit()
            }
            return ZineDraftSnapshot(progress.window.id, chatDayMask, memoryDayMask)
        }

        private fun LocalDate.stampBit(): Int = 1 shl (dayOfWeek.value - 1)
    }
}

/**
 * 纯逻辑编译器：把一周 4 域本地数据（对话、长期记忆、每日打卡与天气奖励、实时语音通话）
 * 聚合为结构化草稿、拼装单次低成本排版提示词，并把模型 JSON 解析（或离线兜底）成一期 [ZineIssue]。
 */
object ZineCompiler {

    @Immutable
    data class WeekWindow(
        val id: String,
        val start: LocalDate,
        val end: LocalDate,
        val startEpochMs: Long,
        val endEpochMs: Long,
        val monthGroup: String,
        val dateRange: String,
        val postmarkDate: String,
        val seasonAnimal: ZineSeasonAnimal,
    )

    data class TopicDraft(
        val conversationId: String,
        val title: String,
        val turns: Int,
        val dateLabel: String,
        val sampleUserQuote: String,
    )

    data class VoiceSessionDraft(
        val id: String,
        val conversationTitle: String,
        val whenLabel: String,
        val durationMinutes: Int,
        val lines: List<String>,
        val userQuote: String,
        val conversationId: String = "",
        val messageIds: Set<String> = emptySet(),
        val memorySaved: Boolean = false,
    )

    data class WeekRawData(
        val window: WeekWindow,
        val postmarkPlace: String,
        val totalTurns: Int,
        val totalVoiceMinutes: Int,
        val days: List<ZineDayStamp>,
        val medSummary: ZineMedSummary,
        val polaroids: List<ZinePolaroid>,
        val topics: List<TopicDraft>,
        val memories: List<ZineMemoryItem>,
        val voiceSessions: List<VoiceSessionDraft>,
        val newMemoryCount: Int = memories.size,
        val stickyNotes: List<ZineStickyNoteItem> = emptyList(),
        val stickyBoardSnapshot: ZineStickyBoard = ZineStickyBoard(),
    )

    private val WEEKDAYS_ZH = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    private val DATE_MD = DateTimeFormatter.ofPattern("MM.dd")
    private val STICKY_DUE_MD = DateTimeFormatter.ofPattern("MM/dd")
    private val TIME_HM = DateTimeFormatter.ofPattern("HH:mm")
    private val POSTMARK_FMT = DateTimeFormatter.ofPattern("yyyy.MM.dd")
    private const val MAX_STICKY_PROMPT_ITEMS = 6
    private const val MAX_STICKY_BOARD_COMMENT_LEN = 28
    private val ALLOWED_STICKERS = setOf(
        "alie_hug", "alie_happy", "alie_pat", "alie_cheer",
        "alie_shy", "alie_love", "alie_sleepy", "alie_thinking",
        "alie_ok",
    )
    private val FALLBACK_EPIGRAPH_MED_REGEX = Regex("""^这周一共聊了 (\d+) 轮，盖下 \d+ 枚印章，把零碎日常装订成册。$""")
    private val FALLBACK_LETTER_MED_REGEX = Regex("""^(?:最棒的是这周 7 天打卡印章全部集齐了，给自己鼓鼓掌吧。|这周也稳稳盖下了 \d+ 枚印章，照顾好自己比什么都重要。|不管这周节奏快还是慢，先好好休息一下，把心放轻松。)(.*)$""")

    /** 清理消息或模型输出中的 `[[sticker:...]]` / `[表情：...]` 等表情代码，避免裸代码泄露进周刊。 */
    fun sanitizeText(raw: String, allowStickerFallback: Boolean = false): String {
        val stripped = AlieStickers.withoutStickers(raw).trim().replace(Regex("\\s+"), " ")
        if (stripped.isNotEmpty()) return stripped
        if (!allowStickerFallback) return ""
        return AlieStickers.compactionText(raw)
            .trim()
            .removePrefix("（")
            .removeSuffix("）")
            .replace(Regex("\\s+"), " ")
    }

    /** 展示侧兜底清洗：优先留正文，纯表情兜底为人类可读描述，绝不展示 `[[sticker:...]]`。 */
    fun sanitizeDisplayText(raw: String): String =
        if (AlieStickers.mayContainSticker(raw)) sanitizeText(raw, allowStickerFallback = true) else raw

    /** 清洗已存档周刊中可能残留的旧版表情代码。 */
    fun sanitizeIssueStickers(issue: ZineIssue): ZineIssue {
        val nextTitle = sanitizeDisplayText(issue.title)
        val nextEpigraph = sanitizeDisplayText(issue.epigraph)
        val nextTopics = issue.topics.map { t ->
            val name = sanitizeDisplayText(t.name)
            val quote = sanitizeDisplayText(t.quote)
            if (name == t.name && quote == t.quote) t else t.copy(name = name, quote = quote)
        }
        val nextVoice = issue.voiceClips.map { v ->
            val title = sanitizeDisplayText(v.title)
            val quote = sanitizeDisplayText(v.quote)
            val note = sanitizeDisplayText(v.note)
            val lines = v.lines.map { line ->
                val idx = line.indexOf('：')
                if (idx in 1..16) {
                    val prefix = line.substring(0, idx + 1)
                    val body = sanitizeDisplayText(line.substring(idx + 1))
                    prefix + body
                } else {
                    sanitizeDisplayText(line)
                }
            }
            if (title == v.title && quote == v.quote && note == v.note && lines == v.lines) v
            else v.copy(title = title, quote = quote, note = note, lines = lines)
        }
        val nextAction = sanitizeDisplayText(issue.letter.action)
        val nextParas = issue.letter.paragraphs.map(::sanitizeDisplayText)
        val nextLetter = if (nextAction == issue.letter.action && nextParas == issue.letter.paragraphs) {
            issue.letter
        } else {
            issue.letter.copy(action = nextAction, paragraphs = nextParas)
        }
        val nextBoardComment = sanitizeDisplayText(issue.stickyBoard.assistantComment)
        val nextBoardNotes = issue.stickyBoard.notes.map { item ->
            val content = sanitizeDisplayText(item.content)
            if (content == item.content) item else item.copy(content = content)
        }
        val nextStickyBoard = if (
            nextBoardComment == issue.stickyBoard.assistantComment &&
            nextBoardNotes == issue.stickyBoard.notes
        ) {
            issue.stickyBoard
        } else {
            issue.stickyBoard.copy(notes = nextBoardNotes, assistantComment = nextBoardComment)
        }
        return if (
            nextTitle == issue.title &&
            nextEpigraph == issue.epigraph &&
            nextTopics == issue.topics &&
            nextVoice == issue.voiceClips &&
            nextLetter == issue.letter &&
            nextStickyBoard == issue.stickyBoard
        ) {
            issue
        } else {
            issue.copy(
                title = nextTitle,
                epigraph = nextEpigraph,
                topics = nextTopics,
                voiceClips = nextVoice,
                letter = nextLetter,
                stickyBoard = nextStickyBoard,
            )
        }
    }

    internal data class MedicationWeekSlice(
        val days: List<ZineDayStamp>,
        val medSummary: ZineMedSummary,
        val rewardPolaroids: List<ZinePolaroid>,
    )

    // 奖励会预先生成。按打卡所属日揭晓，文字补记不解锁，实拍凭证归档后仍算有效。
    private fun RewardState.revealed(day: LocalDate, record: MedicationRecord?) =
        if (record?.selfReported == false) images[day] else null

    internal fun buildMedicationSlice(
        window: WeekWindow,
        medicationState: MedicationState,
        rewardState: RewardState,
        zone: ZoneId = ZoneId.systemDefault(),
        previousDays: List<ZineDayStamp> = emptyList(),
    ): MedicationWeekSlice {
        val checkedTimes = mutableListOf<Int>()
        val days = (0..6).map { offset ->
            val day = window.start.plusDays(offset.toLong())
            val record = medicationState.records[day]
            val reward = rewardState.revealed(day, record)
            // 清理原图前周刊已把引用换成自己的归档副本。补记同周其他日期时仍须保留它。
            val previous = if (record?.selfReported == false) previousDays.find { it.isoDate == day.toString() } else null
            val archivedPhoto = previous?.photoFile?.takeIf { record?.isPlaceholder == true && ZineStore.isClipName(it) }
            val archivedReward = previous?.takeIf { reward == null && it.rewardFile?.let(ZineStore::isClipName) == true }
            val done = record != null
            val timeStr = if (record != null) {
                val local = Instant.ofEpochMilli(record.at).atZone(zone).toLocalTime()
                checkedTimes += local.hour * 60 + local.minute
                local.format(TIME_HM)
            } else {
                ""
            }
            val wxLabel = reward?.weather?.let { weatherLabel(it.kind) }.orEmpty()
            val tempStr = reward?.weather?.let { "${it.temperature}°" }.orEmpty()
            val milestone = reward?.milestone != null
            ZineDayStamp(
                wd = WEEKDAYS_ZH[offset],
                date = day.format(DATE_MD),
                isoDate = day.toString(),
                done = done,
                time = timeStr,
                weather = archivedReward?.weather ?: wxLabel,
                temp = archivedReward?.temp ?: tempStr,
                milestone = archivedReward?.milestone ?: milestone,
                rewardFile = reward?.file ?: archivedReward?.rewardFile,
                photoFile = record?.photo?.takeUnless { record.isPlaceholder } ?: archivedPhoto,
                rewardTitle = archivedReward?.rewardTitle ?: reward?.milestone?.let { "连签第 $it 天纪念" }
                    ?: reward?.weather?.let { "${day.format(DATE_MD)} · ${weatherLabel(it.kind)}夜打卡" }
                    ?: if (record?.isPlaceholder == false) "${day.format(DATE_MD)} 打卡留念" else "",
            )
        }
        val medDone = days.count { it.done }
        val avgTime = circularMeanMinute(checkedTimes)?.let { avg ->
            String.format(Locale.US, "%02d:%02d", avg / 60, avg % 60)
        }.orEmpty()
        val medHeadline = when {
            medDone >= 7 -> "本周 7/7 满勤 · 每一天都认真按时打卡"
            medDone >= 5 -> "本周 $medDone/7 打卡 · 稳稳守住自己的节奏"
            medDone > 0 -> "本周 $medDone/7 打卡 · 慢慢来，每一笔都算数"
            else -> "本周尚未开启每日打卡记录"
        }
        val medSummary = ZineMedSummary(
            done = medDone,
            total = 7,
            avgTime = avgTime,
            headline = medHeadline,
        )
        val rewardPolaroids = days.filter { it.done && (it.rewardFile != null || it.photoFile != null) }
            .sortedByDescending { if (it.milestone) 2 else if (it.rewardFile != null) 1 else 0 }
            .take(4)
            .map { d ->
                ZinePolaroid(
                    day = d.wd,
                    date = d.date,
                    title = d.rewardTitle.ifBlank { "${d.wd} 打卡留念" },
                    weather = listOf(d.weather, d.temp).filter { it.isNotBlank() }.joinToString(" "),
                    milestone = d.milestone,
                    imageFile = d.rewardFile ?: d.photoFile,
                    isReward = d.rewardFile != null,
                )
            }
        return MedicationWeekSlice(days = days, medSummary = medSummary, rewardPolaroids = rewardPolaroids)
    }

    /**
     * 周日打卡（或奖励图到达、撤销打卡）后，将当周已出刊周刊的 7 日印章、满勤圆章与拍立得同步刷新，
     * 保留已拆封/已盖章状态、自定义封面与模型撰写的正文；若是离线兜底文案则同步升级为满勤措辞。
     */
    fun syncIssueWithMedication(
        issue: ZineIssue,
        medicationState: MedicationState,
        rewardState: RewardState,
        clippedPolaroids: List<ClippedZinePolaroid> = emptyList(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): ZineIssue {
        val start = runCatching { LocalDate.parse(issue.weekStartIso) }.getOrNull() ?: return issue
        val window = weekWindow(start, zone)
        val slice = buildMedicationSlice(window, medicationState, rewardState, zone, previousDays = issue.days)
        val manualFromClips = clippedPolaroids
            .filter { it.weekId == issue.id }
            .sortedByDescending { it.createdAt }
            .map { it.toPolaroid() }
        // 实拍图与手动夹图都可能标记为非奖励；实拍图由最新打卡记录重建。
        val oldProofs = issue.days.mapNotNull { it.photoFile }
        val retained = issue.polaroids.filter { !it.isReward && it.imageFile !in oldProofs }
        val mergedPolaroids = (manualFromClips + retained + slice.rewardPolaroids)
            .distinctBy { it.imageFile }
            .take(6)

        val nextStats = issue.stats.copy(
            medDone = slice.medSummary.done,
            medTotal = slice.medSummary.total,
        )
        val nextCover = issue.coverAfterCheckIns(slice.days)
            ?: mergedPolaroids.firstOrNull()?.imageFile?.takeUnless { issue.isCoverLocked() }
        val nextEpigraph = FALLBACK_EPIGRAPH_MED_REGEX.matchEntire(issue.epigraph)?.let { m ->
            val turns = m.groupValues[1].toIntOrNull() ?: nextStats.turns
            if (slice.medSummary.done > 0) {
                "这周一共聊了 ${turns} 轮，盖下 ${slice.medSummary.done} 枚印章，把零碎日常装订成册。"
            } else {
                "这周一起留下了 ${turns} 轮对话，每一句认真聊过的事都在纸页里发着光。"
            }
        } ?: issue.epigraph
        val nextMoods = issue.moods.map { mood ->
            when {
                slice.medSummary.full && mood == "认真打卡" -> "七日满勤"
                !slice.medSummary.full && mood == "七日满勤" -> "认真打卡"
                else -> mood
            }
        }.distinct()
        val nextParagraphs = issue.letter.paragraphs.map { para ->
            FALLBACK_LETTER_MED_REGEX.matchEntire(para)?.let { m ->
                val tail = m.groupValues[1]
                val lead = when {
                    slice.medSummary.full -> "最棒的是这周 7 天打卡印章全部集齐了，给自己鼓鼓掌吧。"
                    slice.medSummary.done > 0 -> "这周也稳稳盖下了 ${slice.medSummary.done} 枚印章，照顾好自己比什么都重要。"
                    else -> "不管这周节奏快还是慢，先好好休息一下，把心放轻松。"
                }
                lead + tail
            } ?: para
        }
        val nextLetter = if (nextParagraphs == issue.letter.paragraphs) {
            issue.letter
        } else {
            issue.letter.copy(paragraphs = nextParagraphs)
        }
        val nextMagazine = issue.magazineForCover(nextCover)
        val nextIssue = issue.copy(
            coverFile = nextCover,
            coverIsArtwork = if (nextCover == issue.coverFile) issue.coverIsArtwork
                else nextCover != null && manualFromClips.any { it.imageFile == nextCover },
            magazineCoverFile = nextMagazine,
            magazineCoverIsFull = nextMagazine != null && issue.magazineCoverIsFull,
            epigraph = nextEpigraph,
            moods = nextMoods,
            stats = nextStats,
            days = slice.days,
            medSummary = slice.medSummary,
            polaroids = mergedPolaroids,
            letter = nextLetter,
        )
        return sanitizeIssueStickers(nextIssue.keepEditorialFrom(issue, scheduled = true))
    }

    fun weekWindow(anchor: LocalDate, zone: ZoneId = ZoneId.systemDefault()): WeekWindow {
        val monday = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val sunday = monday.plusDays(6)
        val weekFields = WeekFields.ISO
        val weekYear = sunday.get(weekFields.weekBasedYear())
        val weekNum = sunday.get(weekFields.weekOfWeekBasedYear())
        val id = String.format(Locale.US, "%04d-W%02d", weekYear, weekNum)
        val startMs = monday.atStartOfDay(zone).toInstant().toEpochMilli()
        val endMs = sunday.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
        val monthGroup = "${sunday.year} 年 ${sunday.monthValue} 月"
        val dateRange = "${monday.format(DATE_MD)} — ${sunday.format(DATE_MD)}"
        val postmarkDate = sunday.format(POSTMARK_FMT)
        return WeekWindow(
            id = id,
            start = monday,
            end = sunday,
            startEpochMs = startMs,
            endEpochMs = endMs,
            monthGroup = monthGroup,
            dateRange = dateRange,
            postmarkDate = postmarkDate,
            seasonAnimal = ZineSeasonAnimal.ofMonth(sunday.monthValue),
        )
    }

    fun weatherLabel(kind: WeatherKind): String = when (kind) {
        WeatherKind.CLEAR -> "晴"
        WeatherKind.PARTLY_CLOUDY -> "多云"
        WeatherKind.CLOUDY -> "阴"
        WeatherKind.FOG -> "雾"
        WeatherKind.DRIZZLE -> "小雨"
        WeatherKind.RAIN -> "雨"
        WeatherKind.SNOW -> "雪"
        WeatherKind.THUNDER -> "雷雨"
    }

    fun weatherShort(weather: WeatherNow?): String =
        if (weather == null) "" else "${weatherLabel(weather.kind)} ${weather.temperature}°"

    fun collectStickyBoardSnapshot(
        notes: List<StickyNote>,
        startEpochMs: Long,
        endEpochMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ZineStickyBoard {
        val selected = notes.filter { note ->
            if (note.status != StickyNoteStatus.DONE) return@filter false
            // 周一补装上周的刊物时，没有历史版本的便签不能套用本周新建或修改的内容。
            if (note.createdAt > endEpochMs || note.updatedAt > endEpochMs) return@filter false
            if (StickyNoteRules.normalizeContent(note.content).isEmpty()) return@filter false
            note.createdAt in startEpochMs..endEpochMs ||
                note.updatedAt in startEpochMs..endEpochMs ||
                (note.dueAt != null && note.dueAt in startEpochMs..endEpochMs)
        }
        val ranked = selected.sortedWith(
            compareByDescending<StickyNote> { maxOf(it.updatedAt, it.createdAt) }
                .thenByDescending { it.createdAt }
                .thenBy { it.id },
        )
        val displayNotes = ranked.map { note ->
            ZineStickyNoteItem(
                id = note.id,
                content = StickyNoteRules.normalizeContent(sanitizeDisplayText(note.content)),
                done = true,
                locked = note.locked,
                colorIndex = StickyNoteRules.normalizeColorIndex(note.colorIndex),
                dueLabel = note.dueAt?.let { formatStickyDueLabel(it, zone) }.orEmpty(),
                tiltSeed = if (note.tiltSeed != 0) note.tiltSeed else StickyNoteRules.defaultTiltSeed(note.id),
            )
        }
        return completedBoard(displayNotes)
    }

    private fun completedBoard(notes: List<ZineStickyNoteItem>) = ZineStickyBoard(
        notes = notes,
        assistantComment = when (notes.size) {
            0 -> "留点空也好。"
            1 -> "这一步很棒！"
            else -> "攒了不少成果！"
        },
        doneCount = notes.size,
    )

    // 兼容只提供原始列表的装订输入。已绑定的空快照也要保留，避免重新引入其他便签。
    private fun WeekRawData.completedNotes(): List<ZineStickyNoteItem> =
        (if (stickyBoardSnapshot == ZineStickyBoard()) stickyNotes else stickyBoardSnapshot.notes)
            .filter { it.done }

    internal fun formatStickyDueLabel(dueAt: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(dueAt).atZone(zone).toLocalDate().format(STICKY_DUE_MD)

    internal fun parseStickyBoardComment(rawComment: String?, fallback: String): String {
        val base = rawComment?.let { sanitizeText(it, allowStickerFallback = false) }
            ?.replace(Regex("[\\r\\n]+"), " ")
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            .orEmpty()
        if (base.isEmpty()) return fallback
        var unwrapped = base
        var changed = true
        while (changed && unwrapped.isNotEmpty()) {
            changed = false
            val next = when {
                unwrapped.length >= 2 && unwrapped.first() == '"' && unwrapped.last() == '"' ->
                    unwrapped.substring(1, unwrapped.length - 1)
                unwrapped.length >= 2 && unwrapped.first() == '\'' && unwrapped.last() == '\'' ->
                    unwrapped.substring(1, unwrapped.length - 1)
                unwrapped.length >= 2 && unwrapped.first() == '“' && unwrapped.last() == '”' ->
                    unwrapped.substring(1, unwrapped.length - 1)
                unwrapped.length >= 2 && unwrapped.first() == '‘' && unwrapped.last() == '’' ->
                    unwrapped.substring(1, unwrapped.length - 1)
                unwrapped.length >= 2 && unwrapped.first() == '「' && unwrapped.last() == '」' ->
                    unwrapped.substring(1, unwrapped.length - 1)
                unwrapped.length >= 2 && unwrapped.first() == '『' && unwrapped.last() == '』' ->
                    unwrapped.substring(1, unwrapped.length - 1)
                else -> unwrapped
            }.trim()
            if (next != unwrapped) {
                unwrapped = next
                changed = true
            }
        }
        val cleaned = unwrapped.replace("\"", "").replace("“", "").replace("”", "").trim()
        if (cleaned.isEmpty()) return fallback
        return cleaned.take(MAX_STICKY_BOARD_COMMENT_LEN)
    }

    fun collectWeekData(
        window: WeekWindow,
        conversations: List<LinkedConversationRow>,
        messages: List<ZineMessageRow>,
        memoryState: MemoryState,
        medicationState: MedicationState,
        rewardState: RewardState,
        placeName: String,
        zone: ZoneId = ZoneId.systemDefault(),
        clippedPolaroids: List<ClippedZinePolaroid> = emptyList(),
        stickyNotes: List<StickyNote> = emptyList(),
    ): WeekRawData {
        val convById = conversations.associateBy { it.id }

        // 1. 7-day check-in stamps & weather polaroids
        val medSlice = buildMedicationSlice(window, medicationState, rewardState, zone)
        val days = medSlice.days
        val medSummary = medSlice.medSummary
        val rewardPolaroids = medSlice.rewardPolaroids
        val manualPolaroids = clippedPolaroids
            .filter { it.weekId == window.id }
            .sortedByDescending { it.createdAt }
            .map { it.toPolaroid() }
        val polaroids = (manualPolaroids + rewardPolaroids)
            .distinctBy { it.imageFile }
            .take(6)

        // 2. Conversations, turns, and top topics
        val userMessages = messages.filter { it.role.equals("user", ignoreCase = true) }
        val totalTurns = userMessages.size
        val byConv = messages.groupBy { it.conversationId }
        val topicDrafts = byConv.entries
            .mapNotNull { (convId, list) ->
                val uMsgs = list.filter { it.role.equals("user", ignoreCase = true) && it.content.isNotBlank() }
                if (uMsgs.isEmpty()) return@mapNotNull null
                val cleanedTexts = uMsgs.map { sanitizeText(it.content, allowStickerFallback = false) }
                val firstReadable = cleanedTexts.firstOrNull { it.isNotEmpty() }
                    ?: sanitizeText(uMsgs.first().content, allowStickerFallback = true)
                val title = convById[convId]?.title?.let { sanitizeText(it, allowStickerFallback = true) }
                    ?.takeIf { it.isNotBlank() }
                    ?: firstReadable.take(18)
                val lastDay = Instant.ofEpochMilli(list.last().createdAt).atZone(zone).toLocalDate()
                val wd = WEEKDAYS_ZH[(lastDay.dayOfWeek.value - 1).coerceIn(0, 6)]
                val sample = cleanedTexts.lastOrNull { it.length >= 8 }
                    ?: cleanedTexts.lastOrNull { it.isNotEmpty() }
                    ?: sanitizeText(uMsgs.last().content, allowStickerFallback = true)
                TopicDraft(
                    conversationId = convId,
                    title = title,
                    turns = uMsgs.size,
                    dateLabel = "$wd ${lastDay.format(DATE_MD)}",
                    sampleUserQuote = sample.take(72),
                )
            }
            .sortedByDescending { it.turns }
            .take(4)

        // 3. New memories created within week window (fallback to updatedAt for legacy entries with createdAt == 0L)
        val weekMemoryEntries = (if (memoryState.enabled) memoryState.entries else emptyList())
            .filter { effectiveCreatedAt(it) in window.startEpochMs..window.endEpochMs }
        val weekMemories = weekMemoryEntries
            .sortedWith(compareByDescending<MemoryEntry> { it.pinned }.thenByDescending { effectiveCreatedAt(it) })
            .take(8)
            .map { entry ->
                val dateLabel = Instant.ofEpochMilli(effectiveCreatedAt(entry)).atZone(zone).toLocalDate().format(DATE_MD)
                val convTitle = entry.sourceConversationId.takeIf { it.isNotBlank() }?.let { convById[it]?.title }
                ZineMemoryItem(
                    id = entry.id,
                    category = entry.category.trim(),
                    topic = entry.topic.ifBlank { entry.content.take(14) },
                    content = entry.content,
                    source = listOfNotNull(dateLabel, convTitle?.take(14)).joinToString(" · "),
                    pinned = entry.pinned,
                )
            }

        // 4. Realtime voice call clusters (identified by assistant model == DoubaoRealtimeProtocol.MODEL_LABEL)
        val voiceMsgs = byConv.values.flatMap(::extractVoiceCallMessages)
        val voiceClusters = clusterVoiceSessions(voiceMsgs, convById, weekMemoryEntries, zone)
        val totalVoiceMinutes = voiceClusters.sumOf { it.durationMinutes }

        // 5. Sticky-note board snapshot for this week
        val stickyBoardSnapshot = collectStickyBoardSnapshot(
            notes = stickyNotes,
            startEpochMs = window.startEpochMs,
            endEpochMs = window.endEpochMs,
            zone = zone,
        )

        return WeekRawData(
            window = window,
            postmarkPlace = placeName.trim().ifBlank { "手账邮局" },
            totalTurns = totalTurns,
            totalVoiceMinutes = totalVoiceMinutes,
            days = days,
            medSummary = medSummary,
            polaroids = polaroids,
            topics = topicDrafts,
            memories = weekMemories,
            newMemoryCount = weekMemoryEntries.size,
            voiceSessions = voiceClusters.take(3),
            stickyNotes = stickyBoardSnapshot.notes,
            stickyBoardSnapshot = stickyBoardSnapshot,
        )
    }

    private fun extractVoiceCallMessages(messages: List<ZineMessageRow>): List<ZineMessageRow> {
        if (messages.isEmpty()) return emptyList()
        val voiceIndices = mutableSetOf<Int>()
        for (i in messages.indices) {
            val m = messages[i]
            if (m.model == DoubaoRealtimeProtocol.MODEL_LABEL) {
                voiceIndices += i
                if (i > 0 && messages[i - 1].conversationId == m.conversationId &&
                    messages[i - 1].role.equals("user", ignoreCase = true) &&
                    abs(m.createdAt - messages[i - 1].createdAt) <= 3 * 60_000L
                ) {
                    voiceIndices += (i - 1)
                }
            }
        }
        return voiceIndices.sorted().map { messages[it] }
    }

    internal fun effectiveCreatedAt(entry: MemoryEntry): Long =
        if (entry.createdAt > 0L) entry.createdAt else entry.updatedAt

    private fun clusterVoiceSessions(
        voiceMsgs: List<ZineMessageRow>,
        convById: Map<String, LinkedConversationRow>,
        weekMemories: List<MemoryEntry>,
        zone: ZoneId,
    ): List<VoiceSessionDraft> {
        if (voiceMsgs.isEmpty()) return emptyList()
        val clusters = mutableListOf<MutableList<ZineMessageRow>>()
        for (msg in voiceMsgs) {
            val last = clusters.lastOrNull()
            if (last == null ||
                last.last().conversationId != msg.conversationId ||
                msg.createdAt - last.last().createdAt > 15 * 60_000L
            ) {
                clusters += mutableListOf(msg)
            } else {
                last += msg
            }
        }
        return clusters.sortedBy { it.first().createdAt }.mapIndexed { idx, group ->
            val firstTime = Instant.ofEpochMilli(group.first().createdAt).atZone(zone)
            val spanMs = (group.last().createdAt - group.first().createdAt).coerceAtLeast(0L)
            val estimatedMin = max(1, ((spanMs / 60_000L).toInt()).coerceAtLeast(group.size / 2))
            val wd = WEEKDAYS_ZH[(firstTime.dayOfWeek.value - 1).coerceIn(0, 6)]
            val convId = group.first().conversationId
            val msgIds = group.mapTo(HashSet()) { it.id }
            val voiceStart = group.first().createdAt
            val voiceEnd = group.last().createdAt
            val matchedMemory = weekMemories.any { entry ->
                val voiceOrigin = entry.origin.equals(MemoryOrigin.VOICE, ignoreCase = true)
                when {
                    entry.sourceConversationId.isNotBlank() && entry.sourceConversationId != convId -> false
                    entry.origin.isNotBlank() && !voiceOrigin -> false
                    entry.sourceMessageId.isNotBlank() -> entry.sourceMessageId in msgIds
                    else -> voiceOrigin && entry.sourceConversationId == convId &&
                        effectiveCreatedAt(entry) in voiceStart..(voiceEnd + 15 * 60_000L)
                }
            }
            val convTitle = convById[convId]?.title?.let { sanitizeText(it, allowStickerFallback = true) }.orEmpty()
            val formattedLines = group.take(8).mapNotNull { row ->
                val prefix = if (row.role.equals("user", ignoreCase = true)) "我：" else "TA："
                val body = sanitizeText(row.content, allowStickerFallback = true).take(90)
                if (body.isBlank()) null else prefix + body
            }
            val cleanedUserQuotes = group
                .filter { it.role.equals("user", ignoreCase = true) }
                .map { sanitizeText(it.content, allowStickerFallback = false) }
            val quote = cleanedUserQuotes.lastOrNull { it.length >= 6 }?.take(96)
                ?: cleanedUserQuotes.lastOrNull { it.isNotEmpty() }?.take(96)
                ?: sanitizeText(group.last().content, allowStickerFallback = true).take(96)
            VoiceSessionDraft(
                id = "vc-${idx + 1}",
                conversationTitle = convTitle.ifBlank { "${wd}语音通话" },
                whenLabel = "$wd ${firstTime.toLocalTime().format(TIME_HM)}",
                durationMinutes = estimatedMin,
                lines = formattedLines,
                userQuote = quote,
                conversationId = convId,
                messageIds = msgIds,
                memorySaved = matchedMemory,
            )
        }.sortedByDescending { it.durationMinutes }
    }

    const val SYSTEM_PROMPT = """你是私人蜡笔手账周刊编辑。请根据用户本周的真实聊天主题、新增记忆、每日打卡与天气、语音通话片段与便签板已完成事项，编排一期温暖克制、有烟火气的《每周手账周刊》。
严格要求：
1. 只能基于提供的真实记录总结，绝不凭空编造未发生过的事件或隐私信息。
2. 语气自然、细腻、有陪伴感，不要说教、不要空洞鸡汤、不要使用 Markdown 语法。
3. 仅输出一个合法 JSON 对象，字段如下：
{
  "title": "本期周刊标题（10-22字，温柔有画面感）",
  "epigraph": "封面引言（24-56字，概括这周的小确幸或情绪底色）",
  "moods": ["3到4个简短氛围关键词，不带#号，每个2-6字"],
  "topics": [{"name": "话题名(<=16字)", "quote": "一句概括或摘录(<=45字)"}],
  "voice_clips": [{"title": "片段标题(<=16字)", "quote": "最值得留念的一句话", "note": "助手简短手写批注(<=32字)", "sticker": "alie_hug|alie_happy|alie_pat|alie_cheer|alie_love|alie_sleepy"}],
  "sticky_board_comment": "可选，只为收录的已完成便签写一句温暖短评，4至8字，最多10字。不提待办，不推断所有计划都完成了。无便签留空。",
  "letter_action": "周尾寄语开头的小动作描写（8-24字，如：把这周的纸页抚平，在灯下写完最后几行）",
  "letter_paragraphs": ["2到3段写给用户的真诚周尾寄语，每段35-70字"],
  "letter_sticker": "alie_happy|alie_hug|alie_pat|alie_cheer|alie_love",
  "cover_caption": "封面插画的一句简短中文图注（10-22字）",
  "cover_prompt": "A concise English description of the scene, mood and season (1-2 sentences, leave the drawing style unspecified, NO text or numbers inside the image)"
}"""

    internal fun systemPrompt(privateCheckIns: Boolean, designMagazine: Boolean = false): String {
        val prompt = if (privateCheckIns) SYSTEM_PROMPT.checkInText() else SYSTEM_PROMPT
        if (!designMagazine) return prompt
        return prompt.dropLast(1).trimEnd() + """,
  "magazine_design": ${ZineMagazineDesign.SCHEMA}
}
根据本期氛围与季节，为杂志装饰纸挑选画法、配色、图案。magazine_design 每项从 | 分隔的选项中选一个英文值，禁止添加描述、姓名或原文。"""
    }

    fun buildUserPrompt(
        raw: WeekRawData,
        assistantName: String,
        personaHint: String,
        privateCheckIns: Boolean = false,
        includeStickyBoard: Boolean = true,
    ): String = buildJsonObject {
        put("assistant_name", assistantName)
        if (personaHint.isNotBlank()) {
            put("persona_hint", personaHint.trim().take(260))
        }
        put("week", "${raw.window.dateRange} (${raw.window.id})")
        put("season_animal", raw.window.seasonAnimal.id)
        put("place", raw.postmarkPlace)
        put("stats", buildJsonObject {
            put("turns", raw.totalTurns)
            put("new_memories", raw.memories.size)
            put("checkins_done", raw.medSummary.done)
            put("checkins_total", raw.medSummary.total)
            if (!privateCheckIns) {
                put("avg_checkin_time", raw.medSummary.avgTime)
            }
            put("voice_minutes", raw.totalVoiceMinutes)
        })
        put("weathers", buildJsonArray {
            raw.days.filter { it.weather.isNotBlank() }.forEach { d ->
                add(JsonPrimitive("${d.wd} ${d.weather} ${d.temp}".trim()))
            }
        })
        put("topics", buildJsonArray {
            raw.topics.forEach { t ->
                add(buildJsonObject {
                    put("title", t.title)
                    put("turns", t.turns)
                    put("date", t.dateLabel)
                    put("sample", t.sampleUserQuote)
                })
            }
        })
        put("new_memories", buildJsonArray {
            raw.memories.forEach { m ->
                add(buildJsonObject {
                    put("category", m.category.ifBlank { "general" })
                    put("topic", m.topic)
                    put("content", m.content.take(120))
                })
            }
        })
        put("voice_sessions", buildJsonArray {
            raw.voiceSessions.forEach { v ->
                add(buildJsonObject {
                    put("title", v.conversationTitle)
                    put("when", v.whenLabel)
                    put("minutes", v.durationMinutes)
                    put("quote", v.userQuote)
                    put("lines", buildJsonArray { v.lines.take(5).forEach { add(JsonPrimitive(it)) } })
                })
            }
        })
        val boardNotes = if (includeStickyBoard) raw.completedNotes() else emptyList()
        if (boardNotes.isNotEmpty()) {
            put("本周便签板", buildJsonObject {
                put("active_count", 0)
                put("done_count", boardNotes.size)
                put("notes", buildJsonArray {
                    boardNotes.take(MAX_STICKY_PROMPT_ITEMS).forEach { n ->
                        val duePart = if (n.dueLabel.isNotBlank()) " (${n.dueLabel})" else ""
                        add(JsonPrimitive("[已完成] ${n.content.take(48)}$duePart"))
                    }
                })
            })
        }
    }.toString().let { if (privateCheckIns) it.checkInText() else it }

    fun assembleIssue(
        raw: WeekRawData,
        vol: Int,
        llmJsonRaw: String?,
        assistantName: String,
        coverFile: String?,
        nowMs: Long = System.currentTimeMillis(),
        allowStickyBoardComment: Boolean = true,
    ): ZineIssue {
        val parsed = llmJsonRaw?.let { MemoryConsolidation.extractJsonObject(it) }

        val fallbackTitle = buildFallbackTitle(raw)
        val fallbackEpigraph = buildFallbackEpigraph(raw)
        val title = parsed.str("title")?.let { sanitizeText(it) }?.take(28)?.ifBlank { fallbackTitle } ?: fallbackTitle
        val epigraph = parsed.str("epigraph")?.let { sanitizeText(it) }?.take(90)?.ifBlank { fallbackEpigraph } ?: fallbackEpigraph

        val moods = parsed.strList("moods").map { sanitizeText(it).removePrefix("#").trim() }
            .filter { it.isNotBlank() }
            .take(4)
            .ifEmpty { buildFallbackMoods(raw) }

        val llmTopics = (parsed?.get("topics") as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val maxTopicTurns = max(1, raw.topics.maxOfOrNull { it.turns } ?: 1)
        val topics = if (raw.topics.isNotEmpty()) {
            raw.topics.mapIndexed { idx, draft ->
                val override = llmTopics.getOrNull(idx)
                val pct = ((draft.turns.toFloat() / maxTopicTurns) * 100f).roundToInt().coerceIn(24, 100)
                val cleanDraftTitle = sanitizeDisplayText(draft.title)
                val cleanDraftQuote = sanitizeDisplayText(draft.sampleUserQuote)
                ZineTopic(
                    name = override.str("name")?.let { sanitizeText(it) }?.take(20)?.ifBlank { cleanDraftTitle } ?: cleanDraftTitle,
                    turns = draft.turns,
                    pct = pct,
                    date = draft.dateLabel,
                    quote = override.str("quote")?.let { sanitizeText(it) }?.take(64)?.ifBlank { cleanDraftQuote } ?: cleanDraftQuote,
                )
            }
        } else {
            emptyList()
        }

        val llmVoices = (parsed?.get("voice_clips") as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val voiceClips = raw.voiceSessions.mapIndexed { idx, vs ->
            val ov = llmVoices.getOrNull(idx)
            val sticker = ov.str("sticker")?.takeIf { it in ALLOWED_STICKERS } ?: if (idx == 0) "alie_hug" else "alie_happy"
            val mins = vs.durationMinutes
            val durationStr = String.format(Locale.US, "%02d:00", mins)
            val waveBars = List(20) { bi ->
                val seed = abs((vs.id.hashCode() * 31 + bi * 17)) % 72
                22 + seed
            }
            val cleanTitle = sanitizeDisplayText(vs.conversationTitle)
            val cleanQuote = sanitizeDisplayText(vs.userQuote)
            ZineVoiceClip(
                id = vs.id,
                title = ov.str("title")?.let { sanitizeText(it) }?.take(22)?.ifBlank { cleanTitle } ?: cleanTitle,
                whenLabel = vs.whenLabel,
                duration = durationStr,
                quote = ov.str("quote")?.let { sanitizeText(it) }?.take(110)?.ifBlank { cleanQuote } ?: cleanQuote,
                memorySaved = raw.memories.isNotEmpty() && vs.memorySaved,
                lines = vs.lines.map { it.replaceFirst("TA：", "$assistantName：") },
                stickerId = sticker,
                note = ov.str("note")?.let { sanitizeText(it) }?.take(50)?.ifBlank { "这段对话的语气我记在纸页里了。" }
                    ?: "这段对话的语气我记在纸页里了。",
                bars = waveBars,
            )
        }

        val letterSticker = parsed.str("letter_sticker")?.takeIf { it in ALLOWED_STICKERS }
            ?: if (raw.medSummary.full) "alie_cheer" else "alie_happy"
        val letterAction = parsed.str("letter_action")?.let { sanitizeText(it) }?.take(42)?.ifBlank { null }
            ?: "把这周的纸页整理好，轻轻折上书角，在台灯下写完最后几行："
        val letterParagraphs = parsed.strList("letter_paragraphs")
            .map { sanitizeText(it) }
            .filter { it.isNotBlank() }
            .take(3)
            .ifEmpty { buildFallbackLetter(raw, assistantName) }

        val coverCaption = parsed.str("cover_caption")?.let { sanitizeText(it) }?.take(32)?.ifBlank { null }
            ?: "${raw.window.dateRange} · ${raw.postmarkPlace}"
        val coverPrompt = parsed.str("cover_prompt")?.take(320)?.ifBlank { null }
            ?: seasonalCoverPrompt(raw.window.seasonAnimal)

        val resolvedCover = coverFile ?: raw.polaroids.firstOrNull()?.imageFile

        val baseStickyBoard = completedBoard(raw.completedNotes())
        val stickyBoard = baseStickyBoard.copy(
            assistantComment = parseStickyBoardComment(
                rawComment = parsed.str("sticky_board_comment").takeIf {
                    allowStickyBoardComment && baseStickyBoard.notes.isNotEmpty()
                },
                fallback = baseStickyBoard.assistantComment,
            ),
        )

        return ZineIssue(
            id = raw.window.id,
            editorialSource = if (listOf("title", "epigraph").any { !parsed.str(it).isNullOrBlank() } ||
                parsed.strList("letter_paragraphs").any { it.isNotBlank() }
            ) ZineEditorialSource.AI else ZineEditorialSource.LOCAL_FALLBACK,
            vol = vol,
            monthGroup = raw.window.monthGroup,
            weekStartIso = raw.window.start.toString(),
            weekEndIso = raw.window.end.toString(),
            dateRange = raw.window.dateRange,
            postmarkPlace = raw.postmarkPlace,
            postmarkDate = raw.window.postmarkDate,
            title = title,
            epigraph = epigraph,
            moods = moods,
            coverFile = resolvedCover,
            coverCaption = coverCaption,
            coverPrompt = coverPrompt,
            magazineDesign = ZineMagazineDesign.parse(parsed?.get("magazine_design")),
            seasonAnimal = raw.window.seasonAnimal.id,
            stats = ZineStats(
                turns = raw.totalTurns,
                newMemories = raw.newMemoryCount,
                medDone = raw.medSummary.done,
                medTotal = raw.medSummary.total,
                voiceMinutes = raw.totalVoiceMinutes,
            ),
            days = raw.days,
            medSummary = raw.medSummary,
            polaroids = raw.polaroids,
            topics = topics,
            memories = raw.memories,
            voiceClips = voiceClips,
            letter = ZineLetter(
                stickerId = letterSticker,
                action = letterAction,
                paragraphs = letterParagraphs,
            ),
            sealed = true,
            capsuleSealed = false,
            createdAt = nowMs,
            stickyBoard = stickyBoard,
        )
    }

    fun chronicleSummary(issues: List<ZineIssue>): ZineChronicleSummary {
        val oldest = issues.minByOrNull { it.weekStartIso }
        val startedSince = oldest?.weekStartIso?.replace('-', '.') ?: "本周开始"
        return ZineChronicleSummary(
            totalWeeks = issues.size,
            totalMemories = issues.sumOf { it.stats.newMemories },
            totalMedDays = issues.sumOf { it.stats.medDone },
            totalVoiceMinutes = issues.sumOf { it.stats.voiceMinutes },
            startedSince = startedSince,
        )
    }

    fun draftProgress(
        today: LocalDate,
        messages: List<ZineMessageRow>,
        memoryState: MemoryState,
        medicationState: MedicationState,
        rewardState: RewardState = RewardState(),
        zone: ZoneId = ZoneId.systemDefault(),
        snapshot: ZineDraftSnapshot? = null,
    ): ZineDraftProgress {
        val window = weekWindow(today, zone)
        val saved = snapshot?.takeIf { it.weekId == window.id }
        val weekToDate = window.startEpochMs until today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val weekMessages = messages.filter { it.createdAt in weekToDate }
        val chatDays = weekMessages
            .filter { it.role.equals("user", ignoreCase = true) || it.model == DoubaoRealtimeProtocol.MODEL_LABEL }
            .mapTo(hashSetOf()) { Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate() }
        val weekChatTurns = weekMessages.count { it.role.equals("user", ignoreCase = true) }

        val weekMemories = (if (memoryState.enabled) memoryState.entries else emptyList())
            .filter { effectiveCreatedAt(it) in weekToDate }
        val memoryDays = weekMemories
            .mapTo(hashSetOf()) { Instant.ofEpochMilli(effectiveCreatedAt(it)).atZone(zone).toLocalDate() }

        val days = (0..6).map { offset ->
            val day = window.start.plusDays(offset.toLong())
            val isFuture = day.isAfter(today)
            val record = if (isFuture) null else medicationState.records[day]
            val reward = rewardState.revealed(day, record)
            ZineDraftDay(
                date = day,
                hasChat = day in chatDays || (!isFuture && saved?.hasChat(day) == true),
                hasMemory = day in memoryDays || (!isFuture && saved?.hasMemory(day) == true),
                hasMed = record != null,
                milestone = reward?.milestone != null,
                rewardFile = reward?.file,
                isToday = day == today,
                isFuture = isFuture,
            )
        }
        return ZineDraftProgress(
            window = window,
            days = days,
            weekChatTurns = weekChatTurns,
            weekNewMemories = weekMemories.size,
            weekMedDone = days.count { it.hasMed },
        )
    }

    private fun buildFallbackTitle(raw: WeekRawData): String = when {
        raw.medSummary.full && raw.topics.isNotEmpty() -> "满勤这一周，和「${raw.topics.first().title.take(8)}」"
        raw.topics.isNotEmpty() -> "这周聊着「${raw.topics.first().title.take(10)}」的日子"
        raw.medSummary.done > 0 -> "按时盖下 ${raw.medSummary.done} 枚印章的一周"
        else -> "安静翻过的一周手账"
    }

    private fun buildFallbackEpigraph(raw: WeekRawData): String = when {
        raw.totalTurns > 0 && raw.medSummary.done > 0 ->
            "这周一共聊了 ${raw.totalTurns} 轮，盖下 ${raw.medSummary.done} 枚印章，把零碎日常装订成册。"
        raw.totalTurns > 0 ->
            "这周一起留下了 ${raw.totalTurns} 轮对话，每一句认真聊过的事都在纸页里发着光。"
        else ->
            "哪怕只是安静歇息的一周，也值得在日历上折一页角留作纪念。"
    }

    private fun buildFallbackMoods(raw: WeekRawData): List<String> = buildList {
        if (raw.medSummary.full) add("七日满勤")
        else if (raw.medSummary.done > 0) add("认真打卡")
        if (raw.totalVoiceMinutes > 0) add("语音陪伴")
        if (raw.memories.isNotEmpty()) add("新的记忆")
        when (raw.window.seasonAnimal) {
            ZineSeasonAnimal.DOG -> add("春日晴风")
            ZineSeasonAnimal.TIGER -> add("盛夏长昼")
            ZineSeasonAnimal.BEAR -> add("秋叶微凉")
            ZineSeasonAnimal.WOLF -> add("暖灯冬夜")
        }
    }.take(4)

    private fun buildFallbackLetter(raw: WeekRawData, assistantName: String): List<String> = listOf(
        buildString {
            append("这周（${raw.window.dateRange}）过得真快。")
            if (raw.totalTurns > 0) append("我们一共聊了 ${raw.totalTurns} 轮")
            if (raw.topics.isNotEmpty()) append("，聊得最多的是「${raw.topics.first().title}」")
            append("，把不少认真想过的事慢慢理顺了。")
        },
        buildString {
            if (raw.medSummary.full) {
                append("最棒的是这周 7 天打卡印章全部集齐了，给自己鼓鼓掌吧。")
            } else if (raw.medSummary.done > 0) {
                append("这周也稳稳盖下了 ${raw.medSummary.done} 枚印章，照顾好自己比什么都重要。")
            } else {
                append("不管这周节奏快还是慢，先好好休息一下，把心放轻松。")
            }
            if (raw.memories.isNotEmpty()) {
                append("新添的 ${raw.memories.size} 条记忆我已经替你收在册子里啦。")
            }
        },
        "新的一周也要顺顺利利，随时叫我，${assistantName}一直都在。",
    )

    internal fun circularMeanMinute(minutes: List<Int>): Int? {
        val radiansPerMinute = 2.0 * Math.PI / 1440
        val x = minutes.sumOf { kotlin.math.cos(it * radiansPerMinute) }
        val y = minutes.sumOf { kotlin.math.sin(it * radiansPerMinute) }
        if (kotlin.math.hypot(x, y) < 1e-9) return null
        return Math.floorMod((kotlin.math.atan2(y, x) / radiansPerMinute).roundToInt(), 1440)
    }

    fun seasonalCoverPrompt(season: ZineSeasonAnimal): String {
        val seasonAtmosphere = when (season) {
            ZineSeasonAnimal.DOG -> "gentle spring morning breeze with soft cherry blossom petals and sunlit desk"
            ZineSeasonAnimal.TIGER -> "warm summer dusk with glowing golden sky and chilled tea on a wooden balcony"
            ZineSeasonAnimal.BEAR -> "cozy autumn afternoon with maple leaves drifting outside a warm window"
            ZineSeasonAnimal.WOLF -> "cozy winter evening beside a warm desk lamp, steaming mug and sketchbook"
        }
        return "A peaceful personal journal scene, $seasonAtmosphere, inviting atmospheric lighting, no text, no letters, no numbers."
    }

    private fun JsonObject?.str(key: String): String? =
        (this?.get(key) as? JsonPrimitive)?.contentOrNull?.trim()

    private fun JsonObject?.strList(key: String): List<String> =
        (this?.get(key) as? JsonArray)?.mapNotNull {
            (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() }
        }.orEmpty()
}
