package com.simplechat.app.zine

import androidx.compose.runtime.Immutable
import com.simplechat.app.db.LinkedConversationRow
import com.simplechat.app.db.ZineMessageRow
import com.simplechat.app.media.DoubaoRealtimeProtocol
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardState
import com.simplechat.app.medication.WeatherKind
import com.simplechat.app.medication.WeatherNow
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.isAdventureMemory
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteRules
import com.simplechat.app.notes.StickyNoteStatus
import com.simplechat.app.ui.chat.AlieStickers
import com.simplechat.app.zine.ZineMedicationCompiler.revealed
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.roundToInt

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

    internal val WEEKDAYS_ZH = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    internal val DATE_MD = DateTimeFormatter.ofPattern("MM.dd")
    private val STICKY_DUE_MD = DateTimeFormatter.ofPattern("MM/dd")
    internal val TIME_HM = DateTimeFormatter.ofPattern("HH:mm")
    private val POSTMARK_FMT = DateTimeFormatter.ofPattern("yyyy.MM.dd")
    private const val MAX_STICKY_BOARD_COMMENT_LEN = 28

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

    internal fun buildMedicationSlice(
        window: WeekWindow,
        medicationState: MedicationState,
        rewardState: RewardState,
        zone: ZoneId = ZoneId.systemDefault(),
        previousDays: List<ZineDayStamp> = emptyList(),
    ): MedicationWeekSlice = ZineMedicationCompiler.buildMedicationSlice(window, medicationState, rewardState, zone, previousDays)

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
    ): ZineIssue = ZineMedicationCompiler.syncIssueWithMedication(issue, medicationState, rewardState, clippedPolaroids, zone)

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

    internal fun completedBoard(notes: List<ZineStickyNoteItem>) = ZineStickyBoard(
        notes = notes,
        assistantComment = when (notes.size) {
            0 -> "留点空也好。"
            1 -> "这一步很棒！"
            else -> "攒了不少成果！"
        },
        doneCount = notes.size,
    )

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
    ): WeekRawData = ZineWeekCollector.collectWeekData(window, conversations, messages, memoryState, medicationState, rewardState, placeName, zone, clippedPolaroids, stickyNotes)

    internal fun effectiveCreatedAt(entry: MemoryEntry): Long =
        if (entry.createdAt > 0L) entry.createdAt else entry.updatedAt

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
    ): String = ZineEditorialCompiler.buildUserPrompt(raw, assistantName, personaHint, privateCheckIns, includeStickyBoard)

    fun assembleIssue(
        raw: WeekRawData,
        vol: Int,
        llmJsonRaw: String?,
        assistantName: String,
        coverFile: String?,
        nowMs: Long = System.currentTimeMillis(),
        allowStickyBoardComment: Boolean = true,
    ): ZineIssue = ZineEditorialCompiler.assembleIssue(raw, vol, llmJsonRaw, assistantName, coverFile, nowMs, allowStickyBoardComment)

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
            .filter { !it.isAdventureMemory && effectiveCreatedAt(it) in weekToDate }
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

}
