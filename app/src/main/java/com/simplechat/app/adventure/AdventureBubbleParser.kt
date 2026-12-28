package com.simplechat.app.adventure

import com.simplechat.app.ui.chat.AdventureStory

/**
 * 奇遇独立对话页的四类排版分段：
 * - [NARRATION]：无气泡、居中文字描述（场景/环境旁白）
 * - [DIALOGUE]、[ACTION]、[THOUGHT] 分别保留语义和说话人，交由显示层排版。
 */
enum class AdventureSegmentKind {
    NARRATION,
    DIALOGUE,
    ACTION,
    THOUGHT,
}

data class AdventureSegment(
    val kind: AdventureSegmentKind,
    val text: String,
    val npc: AdventureNpc? = null,
)

internal fun AdventureSegment.sceneText(): String = when (kind) {
    AdventureSegmentKind.NARRATION -> text
    AdventureSegmentKind.DIALOGUE -> "“$text”"
    AdventureSegmentKind.ACTION -> "[$text]"
    AdventureSegmentKind.THOUGHT -> "($text)"
}

data class AdventureParsedReply(
    val segments: List<AdventureSegment>,
    val triggeredNodeIds: List<String> = emptyList(),
    val ended: Boolean = false,
)

/**
 * 解析模型在奇遇模式下输出的格式化回复：
 * - 隐藏并提取 `[NODE:xxx]` 剧情节点触发信号与 `【奇遇结束】` 结束标记；
 * - 严格把 `“说话”`、`[动作]`、`(心理)`、纯旁白拆分成各自独立的分段，
 *   保留动作、心理和台词的段落边界及旁白原本的位置。
 */
internal object AdventureBubbleParser {
    // 两个标记合并匹配时，Android ICU 会将跨分支的 [: … :] 当成字符属性。
    private const val COLON = "(?:：|:)"
    private val nodeTagRegex = Regex("""\[\s*NODE\s*$COLON\s*([a-zA-Z0-9_\-]+)\s*]""", RegexOption.IGNORE_CASE)
    private val suggestion = Regex("""【伊选$COLON([^【】\r\n]*)】""")
    private val meta = Regex(
        listOf(nodeTagRegex.pattern, suggestion.pattern, AdventureStory.END).joinToString("|"), RegexOption.IGNORE_CASE,
    )
    private val partialTrailingMetaRegex = Regex(
        """(?i)(?:\[\[\s*s(?:t(?:i(?:c(?:k(?:e(?:r(?::[^\]\n]*)?)?)?)?)?)?)?|\[\s*N(?:O(?:D(?:E(?:\s*$COLON[^\]\n]*)?)?)?)?|【(?:奇(?:遇(?:结(?:束)?)?)?|伊(?:选(?:$COLON[^】\n]*)?)?)?)$""",
    )
    private val segmentTokenRegex = Regex(
        """\[[^\]\n]*]\(https?://[^\s)]+\)|\[\[sticker:[^\]\n]+]]|\[[^\]\n]+]|［[^］\n]+］|\([^\n)]+\)|（[^）\n]+）|“[^”\n]+”|"[^"\n]+"""",
    )
    private val stickerOnlyRegex = Regex("""^\[\[sticker:[^\]\n]+]]$""")
    private const val ROLE_OPENERS = "“\"[(［（"

    // 只结算正文后连续的独立控制行。展示清理还需兼容旧记录里没有换行的标记。
    data class Controls(
        val nodes: List<String> = emptyList(),
        val ended: Boolean = false,
        val directions: List<String> = emptyList(),
    )

    fun controls(raw: String): Controls {
        val nodes = linkedSetOf<String>()
        val directions = linkedSetOf<String>()
        var ended = false
        for (line in raw.lineSequence()) {
            val token = line.trim()
            if (token.isEmpty()) continue
            val node = if (token.startsWith('[')) nodeTagRegex.matchEntire(token) else null
            val idea = if (token.startsWith("【伊选")) suggestion.matchEntire(token) else null
            when {
                token == AdventureStory.END -> ended = true
                node != null -> nodes += node.groupValues[1].lowercase()
                idea != null -> {
                    val text = idea.groupValues[1].trim()
                    if (text.length in 1..80 && "[[" !in text && !nodeTagRegex.containsMatchIn(text)) directions += text
                }
                else -> {
                    nodes.clear()
                    directions.clear()
                    ended = false
                }
            }
        }
        return Controls(nodes.toList(), ended, directions.take(2))
    }

    fun hasVisibleContent(raw: String): Boolean {
        val body = meta.replace(raw, "")
        return body.any { !it.isWhitespace() && it !in "\"“”()（）[]［］【】\u200B\uFEFF" }
    }

    fun parse(
        raw: String,
        streaming: Boolean = false,
        npcs: List<AdventureNpc> = emptyList(),
        wholeRoles: Boolean = false,
        yiHui: Boolean = false,
    ): AdventureParsedReply {
        if (raw.isBlank()) return AdventureParsedReply(emptyList())

        val signals = if (streaming) Controls() else controls(raw)
        val waitForClose = streaming && wholeRoles
        // 无引号的 NPC 台词按行交付，末尾换行在剔除控制行后仍然有效。
        val cleaned = if (waitForClose) displayBody(raw) else stripMetaTags(raw)
        val body = if (streaming) partialTrailingMetaRegex.replace(cleaned, "") else cleaned

        val segments = mutableListOf<AdventureSegment>()
        var speaker: AdventureNpc? = null
        // 只认剧本中明确署名的发言。台词里提到某个名字，不代表话是那个人说的。
        fun speakerLabel(label: String): AdventureNpc? {
            if (npcs.isEmpty()) return null
            val name = label.trim()
            return npcs.firstOrNull { it.name.trim() == name }
                ?: npcs.firstOrNull { it.name.trim() == name.removeSuffix("说道").removeSuffix("说").trimEnd() }
        }
        fun emit(kind: AdventureSegmentKind, content: String) {
            val clean = content.trim()
            if (clean.isEmpty()) return
            // 只有相邻旁白合段，动作、心理和台词分别渲染。
            val prev = segments.lastOrNull()
            if (kind == AdventureSegmentKind.NARRATION && prev?.kind == AdventureSegmentKind.NARRATION) {
                segments[segments.lastIndex] = prev.copy(text = "${prev.text}\n$clean")
            } else {
                segments += AdventureSegment(kind, clean, speaker.takeUnless { kind == AdventureSegmentKind.NARRATION })
            }
        }

        fun plainText(text: String, namedHui: Boolean) {
            when {
                yiHui && text.startsWith('「') && text.endsWith('」') ->
                    emit(AdventureSegmentKind.DIALOGUE, text.drop(1).dropLast(1))
                namedHui || yiHui && !legacyNarration.containsMatchIn(text) -> emit(AdventureSegmentKind.DIALOGUE, text)
                else -> emit(AdventureSegmentKind.NARRATION, text)
            }
        }

        val lines = body.lines()
        val streamingLine = if (waitForClose) lines.lastIndex else lines.indexOfLast { it.isNotBlank() }
        for ((lineIndex, rawLine) in lines.withIndex()) {
            var line = rawLine.trim()
            if (line.isEmpty()) continue
            speaker = null
            // 伊的第一人称旁白有时会引用一整句对白，不能算作荟实际说过的话。
            if (yiHui && (line.startsWith("旁白：") || line.startsWith("旁白:"))) {
                emit(AdventureSegmentKind.NARRATION, line.drop(3))
                continue
            }
            val namedHui = yiHui && (line.startsWith("荟：") || line.startsWith("荟:"))
            if (namedHui) line = line.drop(2).trimStart()
            if (npcs.isNotEmpty()) {
                val colon = line.indexOfAny(charArrayOf('：', ':'))
                if (colon > 0) {
                    speaker = speakerLabel(line.substring(0, colon))
                    if (speaker != null) line = line.substring(colon + 1).trimStart()
                } else if (streaming && lineIndex == streamingLine && npcs.any { it.name.startsWith(line) }) {
                    continue
                }
            }
            var cursor = 0
            for (match in segmentTokenRegex.findAll(line)) {
                val token = match.value
                // 贴纸只收到第一个 ] 时也会匹配到动作，不能提前展示。
                if (waitForClose && token.startsWith("[[sticker:") && !token.endsWith("]]")) break
                if (match.range.first > cursor) {
                    val gap = line.substring(cursor, match.range.first).trim()
                    // 台词尚未闭合时，里面的动作和贴纸应随整句一起出现。
                    if (waitForClose && gap.any { it in ROLE_OPENERS }) break
                    if (gap.isNotEmpty()) {
                        val next = if (gap.last() in "：:") speakerLabel(gap.dropLast(1)) else null
                        speaker = next
                        if (next == null) plainText(gap, namedHui)
                    }
                }
                when {
                    stickerOnlyRegex.matches(token) -> emit(AdventureSegmentKind.DIALOGUE, token)
                    token.startsWith("[") && token.contains("](http") ->
                        emit(AdventureSegmentKind.NARRATION, token)
                    token.startsWith("“") && token.endsWith("”") ->
                        emit(AdventureSegmentKind.DIALOGUE, token.substring(1, token.lastIndex))
                    token.startsWith("\"") && token.endsWith("\"") ->
                        emit(AdventureSegmentKind.DIALOGUE, token.substring(1, token.lastIndex))
                    (token.startsWith("[") && token.endsWith("]")) ||
                        (token.startsWith("［") && token.endsWith("］")) ->
                        emit(AdventureSegmentKind.ACTION, token.substring(1, token.lastIndex))
                    (token.startsWith("(") && token.endsWith(")")) ||
                        (token.startsWith("（") && token.endsWith("）")) ->
                        emit(AdventureSegmentKind.THOUGHT, token.substring(1, token.lastIndex))
                    else -> emit(AdventureSegmentKind.NARRATION, token)
                }
                cursor = match.range.last + 1
            }
            if (cursor < line.length) {
                var tail = line.substring(cursor).trim()
                if (waitForClose) {
                    tail = tail.takeWhile { it !in ROLE_OPENERS }.trimEnd()
                    if (tail.isEmpty()) continue
                    if (lineIndex == streamingLine) {
                        val label = tail.substringBefore('：').substringBefore(':')
                        if (yiHui || cursor == 0 && speaker != null || speakerLabel(label) != null ||
                            npcs.any { it.name.trim().startsWith(tail) }
                        ) continue
                    }
                }
                // 同行第二位 NPC 的右引号尚未到达，完整 token 的匹配器还认不出这段台词。
                if (streaming && !wholeRoles && cursor > 0 && lineIndex == streamingLine) {
                    val colon = tail.indexOfAny(charArrayOf('：', ':'))
                    if (colon > 0) {
                        speakerLabel(tail.substring(0, colon))?.let {
                            speaker = it
                            tail = tail.substring(colon + 1).trimStart()
                        }
                    } else if (tail.isNotBlank() && npcs.any { it.name.startsWith(tail) }) {
                        continue
                    }
                }
                if (speaker != null && cursor == 0 && tail.isNotBlank() && tail.first() !in ROLE_OPENERS) {
                    emit(AdventureSegmentKind.DIALOGUE, tail)
                } else if (streaming && !wholeRoles && lineIndex == streamingLine && tail.isNotEmpty()) {
                    emitStreamingTail(tail, ::emit)
                } else {
                    plainText(tail, namedHui)
                }
            }
        }

        return AdventureParsedReply(
            segments = segments,
            triggeredNodeIds = signals.nodes,
            ended = signals.ended,
        )
    }

    // 旧书页没有「旁白」署名，用场景和动作主语识别这些行。
    private val legacyNarration = Regex(
        """^[伊荟](?![，,。！!？?、…\s]|先生|同学)|^(?:你们|两人|两个人|书页|纸页|字迹|山顶|山风|夜风|夜色|风铃|""" +
            """寺庙|咖啡[厅馆店]|窗边|小溪|溪水|书架|流星划|第一天|第二天|第三天|再睁眼|一阵失重)|""" +
            """(?:坐下|落座|抵达|站在).{0,8}(?:窗边|山顶|寺庙)""",
    )

    private val displayTokens = Regex(
        """“[^”\n]*”|"[^"\n]*"|${meta.pattern}""", RegexOption.IGNORE_CASE,
    )

    private fun displayBody(raw: String): String = displayTokens.replace(raw) { match ->
        if (match.value.first() in "“\"") match.value else ""
    }

    /** 隐去旧版本的内嵌控制串，台词里明确引用的字样保留原样。 */
    fun stripMetaTags(raw: String): String = displayBody(raw).trim()

    /** 流式阶段识别最后一行尚未闭合的引导符号，避免气泡在闭合前短暂闪成居中旁白。 */
    private fun emitStreamingTail(
        tail: String,
        emit: (AdventureSegmentKind, String) -> Unit,
    ) {
        val openIdx = tail.indexOfFirst { it in ROLE_OPENERS }
        if (openIdx < 0) {
            emit(AdventureSegmentKind.NARRATION, tail)
            return
        }
        if (openIdx > 0) {
            emit(AdventureSegmentKind.NARRATION, tail.substring(0, openIdx))
        }
        val opener = tail[openIdx]
        val content = tail.substring(openIdx + 1)
        val kind = when (opener) {
            '“', '"' -> AdventureSegmentKind.DIALOGUE
            '[', '［' -> AdventureSegmentKind.ACTION
            '(', '（' -> AdventureSegmentKind.THOUGHT
            else -> AdventureSegmentKind.NARRATION
        }
        if (content.isNotBlank()) {
            emit(kind, content)
        }
    }
}
