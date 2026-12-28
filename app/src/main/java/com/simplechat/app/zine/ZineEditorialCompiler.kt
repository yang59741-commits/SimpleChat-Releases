package com.simplechat.app.zine

import com.simplechat.app.memory.MemoryConsolidation
import com.simplechat.app.zine.ZineCompiler.WeekRawData
import com.simplechat.app.zine.ZineCompiler.completedBoard
import com.simplechat.app.zine.ZineCompiler.parseStickyBoardComment
import com.simplechat.app.zine.ZineCompiler.sanitizeDisplayText
import com.simplechat.app.zine.ZineCompiler.sanitizeText
import com.simplechat.app.zine.ZineCompiler.seasonalCoverPrompt
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

internal object ZineEditorialCompiler {
    private const val MAX_STICKY_PROMPT_ITEMS = 6
    private val ALLOWED_STICKERS = setOf(
        "alie_hug", "alie_happy", "alie_pat", "alie_cheer",
        "alie_shy", "alie_love", "alie_sleepy", "alie_thinking",
        "alie_ok",
    )

    // 兼容只提供原始列表的装订输入。已绑定的空快照也要保留，避免重新引入其他便签。
    private fun WeekRawData.completedNotes(): List<ZineStickyNoteItem> =
        (if (stickyBoardSnapshot == ZineStickyBoard()) stickyNotes else stickyBoardSnapshot.notes)
            .filter { it.done }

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

    private fun JsonObject?.str(key: String): String? =
        (this?.get(key) as? JsonPrimitive)?.contentOrNull?.trim()

    private fun JsonObject?.strList(key: String): List<String> =
        (this?.get(key) as? JsonArray)?.mapNotNull {
            (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() }
        }.orEmpty()
}
