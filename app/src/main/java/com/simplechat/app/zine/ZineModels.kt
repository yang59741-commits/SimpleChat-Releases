package com.simplechat.app.zine

import androidx.compose.runtime.Immutable
import com.simplechat.app.db.LinkedConversationRow
import com.simplechat.app.db.ZineMessageRow
import com.simplechat.app.media.DoubaoRealtimeProtocol
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardState
import com.simplechat.app.medication.WeatherKind
import com.simplechat.app.medication.WeatherNow
import com.simplechat.app.memory.MemoryConsolidation
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryOrigin
import com.simplechat.app.memory.MemoryState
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

    fun seasonKey(): String = when (this) {
        DOG -> "spring"
        TIGER -> "summer"
        BEAR -> "autumn"
        WOLF -> "winter"
    }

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
    /** 周日晚推送时刻：`20:30` / `21:00` / `22:00`。 */
    val deliveryTime: String = "21:00",
    val autoCover: Boolean = true,
    val privacyDefault: Boolean = false,
    val stampMode: ZineStampMode = ZineStampMode.SEASON,
    val stampTone: ZineStampTone = ZineStampTone.AUTO,
    /** null = 跟随每期所属季节；非空 = 强制统一使用该季节印章。 */
    val seasonOverride: ZineSeasonAnimal? = null,
    /** 自定义满勤主徽章文件名（保存在 `filesDir/zine/` 下）；null = 默认手账蜡笔星印占位符。 */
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

    fun parsedDeliveryTime(): LocalTime = when (deliveryTime) {
        "20:30" -> LocalTime.of(20, 30)
        "22:00" -> LocalTime.of(22, 0)
        else -> LocalTime.of(21, 0)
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
    val stickerId: String = "",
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
    val stickerId: String = "",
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
)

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
) {
    val latestIssue: ZineIssue? get() = issues.firstOrNull()
    internal fun needsScheduledIssue(weekId: String) = settings.autoBind && issues.none { it.id == weekId && it.autoBound }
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
 * 本周七天攒稿印章状态（周一 = 1 … 周日 = 7）。
 *
 * 当天存在有效对话、新增/更新长期记忆或每日事宜打卡任一记录，即视为已集到当天攒稿印章。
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
) {
    val stamped: Boolean get() = hasChat || hasMemory || hasMed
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
 * 纯逻辑编译器：把一周 4 域本地数据（对话、长期记忆、每日事宜打卡与天气奖励、实时语音通话）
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
    )

    private val WEEKDAYS_ZH = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    private val DATE_MD = DateTimeFormatter.ofPattern("MM.dd")
    private val TIME_HM = DateTimeFormatter.ofPattern("HH:mm")
    private val POSTMARK_FMT = DateTimeFormatter.ofPattern("yyyy.MM.dd")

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
    ): WeekRawData {
        val convById = conversations.associateBy { it.id }

        // 1. 7-day medication stamps & weather polaroids
        val checkedTimes = mutableListOf<Int>()
        val days = (0..6).map { offset ->
            val day = window.start.plusDays(offset.toLong())
            val record = medicationState.records[day]
            val reward = rewardState.images[day]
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
                weather = wxLabel,
                temp = tempStr,
                milestone = milestone,
                rewardFile = reward?.file,
                photoFile = record?.photo?.takeUnless { record.isPlaceholder },
                rewardTitle = reward?.milestone?.let { "连签第 $it 天纪念" }
                    ?: reward?.weather?.let { "${day.format(DATE_MD)} · ${weatherLabel(it.kind)}夜打卡" }
                    ?: if (done) "${day.format(DATE_MD)} 打卡留念" else "",
            )
        }
        val medDone = days.count { it.done }
        val avgTime = if (checkedTimes.isNotEmpty()) {
            // Handle midnight wrap-around around 22:00..02:00 gracefully
            val shifted = checkedTimes.map { if (it < 5 * 60) it + 24 * 60 else it }
            val avg = (shifted.average().roundToInt()) % (24 * 60)
            String.format(Locale.US, "%02d:%02d", avg / 60, avg % 60)
        } else {
            ""
        }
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
                val title = convById[convId]?.title?.trim()?.takeIf { it.isNotBlank() }
                    ?: uMsgs.first().content.trim().replace(Regex("\\s+"), " ").take(18)
                val lastDay = Instant.ofEpochMilli(list.last().createdAt).atZone(zone).toLocalDate()
                val wd = WEEKDAYS_ZH[(lastDay.dayOfWeek.value - 1).coerceIn(0, 6)]
                val sample = uMsgs.lastOrNull { it.content.trim().length >= 8 }?.content ?: uMsgs.last().content
                TopicDraft(
                    conversationId = convId,
                    title = title,
                    turns = uMsgs.size,
                    dateLabel = "$wd ${lastDay.format(DATE_MD)}",
                    sampleUserQuote = sample.trim().replace(Regex("\\s+"), " ").take(72),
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
            voiceSessions = voiceClusters.take(3),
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

    private fun effectiveCreatedAt(entry: MemoryEntry): Long =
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
            val convTitle = convById[convId]?.title?.trim().orEmpty()
            val formattedLines = group.take(8).map { row ->
                val prefix = if (row.role.equals("user", ignoreCase = true)) "我：" else "TA："
                prefix + row.content.trim().replace(Regex("\\s+"), " ").take(90)
            }
            val quote = group.lastOrNull { it.role.equals("user", ignoreCase = true) && it.content.trim().length >= 6 }
                ?.content?.trim()?.replace(Regex("\\s+"), " ")?.take(96)
                ?: group.last().content.trim().replace(Regex("\\s+"), " ").take(96)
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

    const val SYSTEM_PROMPT = """你是蜡笔手账周刊编辑。请根据用户本周的真实聊天主题、新增记忆、每日事宜打卡与天气、语音通话片段，编排一期温暖克制、有烟火气的《每周手账周刊》。
严格要求：
1. 只能基于提供的真实记录总结，绝不凭空编造未发生过的事件或隐私信息。
2. 语气自然、细腻、有陪伴感，不要说教、不要空洞鸡汤、不要使用 Markdown 语法。
3. 仅输出一个合法 JSON 对象，字段如下：
{
  "title": "本期周刊标题（10-22字，温柔有画面感）",
  "epigraph": "封面引言（24-56字，概括这周的小确幸或情绪底色）",
  "moods": ["3到4个简短氛围关键词，不带#号，每个2-6字"],
  "topics": [{"name": "话题名(<=16字)", "quote": "一句概括或摘录(<=45字)"}],
  "voice_clips": [{"title": "片段标题(<=16字)", "quote": "最值得留念的一句话", "note": "助手简短手写批注(<=32字)", "sticker": "可选：从 available_stickers 中挑选最契合的贴纸 ID；若列表为空请留空字符串"}],
  "letter_action": "周尾寄语开头的小动作描写（8-24字，如：把这周的纸页抚平，在灯下写完最后几行）",
  "letter_paragraphs": ["2到3段写给用户的真诚周尾寄语，每段35-70字"],
  "letter_sticker": "可选：从 available_stickers 中挑选最契合的贴纸 ID；若列表为空请留空字符串",
  "cover_caption": "封面插画的一句简短中文图注（10-22字）",
  "cover_prompt": "A concise English scene prompt (1-2 sentences, warm hand-drawn crayon picture-book atmosphere matching this week's mood and season, NO text or numbers inside the image)"
}"""

    fun buildUserPrompt(
        raw: WeekRawData,
        assistantName: String,
        personaHint: String,
    ): String = buildJsonObject {
        put("assistant_name", assistantName)
        if (personaHint.isNotBlank()) {
            put("persona_hint", personaHint.trim().take(260))
        }
        put("week", "${raw.window.dateRange} (${raw.window.id})")
        put("season", raw.window.seasonAnimal.seasonKey())
        put("place", raw.postmarkPlace)
        put("stats", buildJsonObject {
            put("turns", raw.totalTurns)
            put("new_memories", raw.memories.size)
            put("checkin_done", raw.medSummary.done)
            put("checkin_total", raw.medSummary.total)
            put("avg_checkin_time", raw.medSummary.avgTime)
            put("voice_minutes", raw.totalVoiceMinutes)
        })
        put("available_stickers", buildJsonArray {
            AlieStickers.all.forEach { sticker ->
                add(buildJsonObject {
                    put("id", sticker.id)
                    put("label", sticker.label)
                })
            }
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
    }.toString()

    fun assembleIssue(
        raw: WeekRawData,
        vol: Int,
        llmJsonRaw: String?,
        assistantName: String,
        coverFile: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): ZineIssue {
        val parsed = llmJsonRaw?.let { MemoryConsolidation.extractJsonObject(it) }

        val fallbackTitle = buildFallbackTitle(raw)
        val fallbackEpigraph = buildFallbackEpigraph(raw)
        val title = parsed.str("title")?.take(28)?.ifBlank { fallbackTitle } ?: fallbackTitle
        val epigraph = parsed.str("epigraph")?.take(90)?.ifBlank { fallbackEpigraph } ?: fallbackEpigraph

        val moods = parsed.strList("moods").map { it.removePrefix("#").trim() }
            .filter { it.isNotBlank() }
            .take(4)
            .ifEmpty { buildFallbackMoods(raw) }

        val llmTopics = (parsed?.get("topics") as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val maxTopicTurns = max(1, raw.topics.maxOfOrNull { it.turns } ?: 1)
        val topics = if (raw.topics.isNotEmpty()) {
            raw.topics.mapIndexed { idx, draft ->
                val override = llmTopics.getOrNull(idx)
                val pct = ((draft.turns.toFloat() / maxTopicTurns) * 100f).roundToInt().coerceIn(24, 100)
                ZineTopic(
                    name = override.str("name")?.take(20)?.ifBlank { draft.title } ?: draft.title,
                    turns = draft.turns,
                    pct = pct,
                    date = draft.dateLabel,
                    quote = override.str("quote")?.take(64)?.ifBlank { draft.sampleUserQuote } ?: draft.sampleUserQuote,
                )
            }
        } else {
            emptyList()
        }

        val availableStickers = AlieStickers.all
        val allowedStickerIds = availableStickers.mapTo(HashSet()) { it.id }

        val llmVoices = (parsed?.get("voice_clips") as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val voiceClips = raw.voiceSessions.mapIndexed { idx, vs ->
            val ov = llmVoices.getOrNull(idx)
            val fallbackSticker = if (availableStickers.isNotEmpty()) {
                availableStickers[idx % availableStickers.size].id
            } else {
                ""
            }
            val sticker = ov.str("sticker")?.takeIf { it in allowedStickerIds } ?: fallbackSticker
            val mins = vs.durationMinutes
            val durationStr = String.format(Locale.US, "%02d:00", mins)
            val waveBars = List(20) { bi ->
                val seed = abs((vs.id.hashCode() * 31 + bi * 17)) % 72
                22 + seed
            }
            ZineVoiceClip(
                id = vs.id,
                title = ov.str("title")?.take(22)?.ifBlank { vs.conversationTitle } ?: vs.conversationTitle,
                whenLabel = vs.whenLabel,
                duration = durationStr,
                quote = ov.str("quote")?.take(110)?.ifBlank { vs.userQuote } ?: vs.userQuote,
                memorySaved = raw.memories.isNotEmpty() && vs.memorySaved,
                lines = vs.lines.map { it.replaceFirst("TA：", "$assistantName：") },
                stickerId = sticker,
                note = ov.str("note")?.take(50)?.ifBlank { "这段对话的语气我记在纸页里了。" }
                    ?: "这段对话的语气我记在纸页里了。",
                bars = waveBars,
            )
        }

        val letterSticker = parsed.str("letter_sticker")?.takeIf { it in allowedStickerIds }
            ?: availableStickers.firstOrNull()?.id.orEmpty()
        val letterAction = parsed.str("letter_action")?.take(42)?.ifBlank { null }
            ?: "把这周的纸页整理好，轻轻折上书角，在台灯下写完最后几行："
        val letterParagraphs = parsed.strList("letter_paragraphs")
            .filter { it.isNotBlank() }
            .take(3)
            .ifEmpty { buildFallbackLetter(raw, assistantName) }

        val coverCaption = parsed.str("cover_caption")?.take(32)?.ifBlank { null }
            ?: "${raw.window.dateRange} · ${raw.postmarkPlace}"
        val coverPrompt = parsed.str("cover_prompt")?.take(320)?.ifBlank { null }
            ?: seasonalCoverPrompt(raw.window.seasonAnimal)

        val resolvedCover = coverFile ?: raw.polaroids.firstOrNull()?.imageFile

        return ZineIssue(
            id = raw.window.id,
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
            seasonAnimal = raw.window.seasonAnimal.id,
            stats = ZineStats(
                turns = raw.totalTurns,
                newMemories = raw.memories.size,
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
            val hasMed = !isFuture && day in medicationState.records
            val milestone = hasMed && rewardState.images[day]?.milestone != null
            ZineDraftDay(
                date = day,
                hasChat = day in chatDays || (!isFuture && saved?.hasChat(day) == true),
                hasMemory = day in memoryDays || (!isFuture && saved?.hasMemory(day) == true),
                hasMed = hasMed,
                milestone = milestone,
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
                append("最棒的是这周 7 天每日打卡印章全部集齐了，给自己鼓鼓掌吧。")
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

    fun seasonalCoverPrompt(season: ZineSeasonAnimal): String {
        val seasonAtmosphere = when (season) {
            ZineSeasonAnimal.DOG -> "gentle spring morning breeze with soft cherry blossom petals and sunlit desk"
            ZineSeasonAnimal.TIGER -> "warm summer dusk with glowing golden sky and chilled tea on a wooden balcony"
            ZineSeasonAnimal.BEAR -> "cozy autumn afternoon with maple leaves drifting outside a warm window"
            ZineSeasonAnimal.WOLF -> "cozy winter evening beside a warm desk lamp, steaming mug and sketchbook"
        }
        return "Warm hand-drawn pastel crayon storybook illustration of a peaceful personal journal scene, $seasonAtmosphere, inviting atmospheric lighting, painterly paper texture, no text, no letters, no numbers."
    }

    private fun JsonObject?.str(key: String): String? =
        (this?.get(key) as? JsonPrimitive)?.contentOrNull?.trim()

    private fun JsonObject?.strList(key: String): List<String> =
        (this?.get(key) as? JsonArray)?.mapNotNull {
            (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() }
        }.orEmpty()
}
