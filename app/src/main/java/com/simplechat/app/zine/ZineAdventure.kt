package com.simplechat.app.zine

import androidx.compose.runtime.Immutable
import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBubbleParser
import com.simplechat.app.adventure.AdventureNpc
import com.simplechat.app.adventure.AdventureSegmentKind
import com.simplechat.app.adventure.sceneText
import com.simplechat.app.data.toUi
import com.simplechat.app.db.MessageEntity
import com.simplechat.app.db.MessageTree
import com.simplechat.app.ui.chat.canAdvanceAdventure
import com.simplechat.app.ui.chat.completedAdventureTurns
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId

@Immutable
@Serializable
data class ZineAdventure(
    val date: String,
    val userLine: String,
    val companionLine: String,
    val storyTitle: String = "",
    val genreLabel: String = "",
    val endingTitle: String = "",
    val endingHidden: Boolean = false,
    val footer: String = "",
    val coverArtId: String = "",
    val turns: Int = 0,
    val storyFragment: Boolean = false,
)

internal enum class ZineReaderPage(val label: Int) {
    COVER(R.string.zine_tab_cover),
    STAMPS(R.string.zine_tab_stamps),
    MEMORIES(R.string.zine_tab_memories),
    VOICE(R.string.zine_tab_voice),
    NOTES(R.string.zine_tab_notes),
    ADVENTURE(R.string.zine_tab_adventure),
    LETTER(R.string.zine_tab_letter),
}

internal fun ZineIssue.readerPages() = buildList {
    add(ZineReaderPage.COVER)
    add(ZineReaderPage.STAMPS)
    add(ZineReaderPage.MEMORIES)
    if (voiceClips.isNotEmpty()) add(ZineReaderPage.VOICE)
    else if (stickyBoard.notes.any { it.done && it.content.isNotBlank() }) add(ZineReaderPage.NOTES)
    if (adventure != null) add(ZineReaderPage.ADVENTURE)
    add(ZineReaderPage.LETTER)
}

private val internalText = Regex(
    """(?is)<(think|reasoning|tool_call|tool_result)\b[^>]*>.*?(?:</\1>|$)|<[^>]+>|\[\[.*?]]|\[\s*NODE\s*[:：]\s*[a-zA-Z0-9_\-]+\s*]|【奇遇结束】""",
)
private val identifiers = Regex(
    """(?i)(?:https?://|content://|file://)\S+|[\w.+-]+@[\w.-]+|@\w+|[a-f\d]{8}-(?:[a-f\d]{4}-){3}[a-f\d]{12}|\+?\d(?:[ -]?\d){5,}X?""",
)

private fun excerpt(raw: String, limit: Int): String {
    val text = ZineCompiler.sanitizeText(raw.replace(internalText, " "))
        .replace(identifiers, "…").trim()
    if (text.length <= limit) return text
    return text.take(limit).dropLastWhile { it.isHighSurrogate() }.trimEnd() + "…"
}

internal fun zineAdventure(
    endedAt: Long,
    zone: ZoneId,
    messages: List<MessageEntity>,
    storyTitle: String = "",
    genreLabel: String = "",
    endingTitle: String = "",
    endingHidden: Boolean = false,
    footer: String = "",
    coverArtId: String = "",
    npcs: List<AdventureNpc> = emptyList(),
    yiHui: Boolean = false,
): ZineAdventure? {
    val date = Instant.ofEpochMilli(endedAt).atZone(zone).toLocalDate().toString().replace('-', '.')
    val path = MessageTree.activePath(messages)
    val visible = path.map { if (it.excluded) null else it.toUi() }
    val turns = completedAdventureTurns(visible.filterNotNull())
    // 优先保留有同行者发言的相邻问答，其次保留玩家与剧中人物或场景的互动。
    var fragment: ZineAdventure? = null
    var solo: ZineAdventure? = null
    for (index in path.indices.reversed()) {
        val reply = path[index]
        if (visible[index]?.canAdvanceAdventure() != true) continue
        val body = reply.content.replace(internalText, " ")
        if (!AdventureBubbleParser.hasVisibleContent(body)) continue
        val segments = AdventureBubbleParser.parse(body, npcs = npcs, yiHui = yiHui).segments
        val companion = segments.filter { it.npc == null && it.kind != AdventureSegmentKind.NARRATION }
        val text = companion.ifEmpty { segments }.joinToString(" ") { part ->
            val prefix = part.npc?.let { "${it.name}：" }.orEmpty()
            prefix + part.sceneText()
        }
        val line = excerpt(text, 160)
        if (line.isBlank()) continue
        val user = path.getOrNull(index - 1)
        val choice = if (user != null && !user.excluded && user.status == "DONE" && user.role.equals("user", true)) {
            excerpt(user.content, 80)
        } else ""
        val candidate = ZineAdventure(
            date = date,
            userLine = choice,
            companionLine = line,
            storyTitle = storyTitle,
            genreLabel = genreLabel,
            endingTitle = endingTitle,
            endingHidden = endingHidden,
            footer = footer,
            coverArtId = coverArtId,
            turns = turns,
            storyFragment = companion.isEmpty(),
        )
        when {
            choice.isBlank() -> if (solo == null || (solo.storyFragment && companion.isNotEmpty())) solo = candidate
            companion.isNotEmpty() -> return candidate
            fragment == null -> fragment = candidate
        }
    }
    return fragment ?: solo
}
