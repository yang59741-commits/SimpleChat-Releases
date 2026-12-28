package com.simplechat.app.zine

import androidx.compose.runtime.Immutable
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.serialization.Serializable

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
    /** 空串 = 跟随辅助模型；非空 = 指定的模型 ID。 */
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
    /** 再次装订会更新 createdAt 以提醒读者，整期定稿仍从首次装订起算。旧刊沿用原有的 createdAt。 */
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
    val weeklyCost: ZineWeeklyCost? = null,
    val adventure: ZineAdventure? = null,
) {
    internal val finalizedAt: Long get() = (firstBoundAt ?: createdAt) + 24L * 60 * 60 * 1000

    internal fun isFinalized(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs >= finalizedAt

    internal fun isCoverLocked(nowMs: Long = System.currentTimeMillis()): Boolean = coverLockedByUser || isFinalized(nowMs)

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
    fun excerptsFor(weekId: String): List<ZineExcerpt> {
        val bound = issues.firstOrNull { it.id == weekId }?.excerpts.orEmpty()
        val extra = pendingExcerpts.filter { it.weekId == weekId }
        return if (extra.isEmpty()) bound else (bound + extra).sortedByDescending { it.createdAt }
    }

    val latestIssue: ZineIssue? get() = issues.firstOrNull()
    internal fun needsScheduledIssue(weekId: String) = settings.autoBind && issues.none {
        it.id == weekId && (it.isFinalized() || (it.autoBound && !(it.pendingCloudRetry && settings.allowBackgroundCloud)))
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
