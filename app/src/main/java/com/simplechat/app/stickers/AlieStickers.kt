package com.simplechat.app.stickers

import com.simplechat.app.markdown.MarkdownScanCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AlieSticker(
    val id: String,
    val label: String,
    val englishLabel: String,
    /** 非空表示用户自制的透明贴纸（位于 `filesDir/custom-stickers/$customFile`）。 */
    val customFile: String? = null,
    val sceneHint: String = "",
    /** 仅用于本机贴纸面板分组与输入框联想召回，绝不写入聊天标记或助手目录。 */
    val group: String = "",
) {
    val isCustom: Boolean get() = !customFile.isNullOrBlank()
    val token: String get() = "[[sticker:${id}]]"
}

sealed interface StickerPart {
    data class Text(val value: String) : StickerPart
    data class Art(val sticker: AlieSticker) : StickerPart
}

data class StickerMessage(val parts: List<StickerPart>, val trailing: List<AlieSticker>, val pure: Boolean)

object AlieStickers {
    val builtIn = listOf(
        AlieSticker("alie_hug", "抱抱", "Hug"),
        AlieSticker("alie_happy", "开心", "Happy"),
        AlieSticker("alie_pat", "摸摸头", "Head pat"),
        AlieSticker("alie_cheer", "加油", "Cheering"),
        AlieSticker("alie_confused", "疑惑", "Puzzled"),
        AlieSticker("alie_smug", "得意", "Smug"),
        AlieSticker("alie_shy", "害羞", "Shy"),
        AlieSticker("alie_sweat", "流汗", "Awkward"),
        AlieSticker("alie_sad", "委屈", "Hurt"),
        AlieSticker("alie_shock", "震惊", "Shocked"),
        AlieSticker("alie_angry", "超凶", "Fierce"),
        AlieSticker("alie_love", "喜欢", "Love"),
        AlieSticker("alie_sleepy", "晚安", "Good night"),
        AlieSticker("alie_thinking", "思考", "Thinking"),
        AlieSticker("alie_ok", "收到", "Got it"),
        AlieSticker("alie_eat", "干饭", "Mealtime"),
        AlieSticker("alie_mischief", "使坏", "Mischief"),
        AlieSticker("alie_silly", "笨笨", "Silly"),
        AlieSticker("alie_proud", "神气", "Cool shades"),
        AlieSticker("alie_bashful", "难为情", "Bashful"),
        AlieSticker("alie_bonk", "敲头", "Bonk"),
        AlieSticker("alie_defeat", "惨败", "Defeated"),
        AlieSticker("alie_xmas_hug", "圣诞抱抱", "Christmas hug"),
        AlieSticker("alie_xmas_heart", "圣诞比心", "Christmas heart"),
        AlieSticker("alie_delighted", "美滋滋", "Delighted"),
        AlieSticker("alie_salute", "眨眼敬礼", "Winking salute"),
        AlieSticker("alie_flower", "送你一朵花", "A flower"),
        AlieSticker("alie_yawn", "抱枕打哈欠", "Pillow yawn"),
        AlieSticker("alie_peek", "探头偷看", "Peeking"),
        AlieSticker("alie_tears", "委屈咬手帕", "Tearful"),
        AlieSticker("alie_cake", "接住蛋糕", "Catch the cake"),
        AlieSticker("alie_boba", "吨吨喝奶茶", "Bubble tea"),
        AlieSticker("alie_facepalm", "捂脸笑哭", "Facepalm"),
        AlieSticker("alie_eyeroll", "无语摊爪", "Eye roll"),
        AlieSticker("alie_sigh", "叹气", "Sigh"),
        AlieSticker("alie_nope", "打咩", "Nope"),
        AlieSticker("alie_please", "合爪拜托", "Pretty please"),
        AlieSticker("alie_kiss", "送飞吻", "Blowing a kiss"),
        AlieSticker("alie_clap", "鼓掌", "Applause"),
        AlieSticker("alie_party", "撒花庆祝", "Confetti"),
        AlieSticker("alie_melon", "前排吃瓜", "Eating melon"),
        AlieSticker("alie_waiting", "敲碗等更", "Eagerly waiting"),
        AlieSticker("alie_morning", "早安咖啡", "Good morning"),
        AlieSticker("alie_typing", "疯狂打字", "Typing away"),
    )

    private val _customFlow = MutableStateFlow<List<AlieSticker>>(emptyList())
    val customFlow: StateFlow<List<AlieSticker>> = _customFlow.asStateFlow()

    @Volatile
    private var snapshotAll: List<AlieSticker> = builtIn
    @Volatile
    private var snapshotById: Map<String, AlieSticker> = builtIn.associateBy { it.id }
    @Volatile
    private var snapshotByAlias: Map<String, AlieSticker> = buildAliasMap(builtIn)
    @Volatile
    private var snapshotIndex: StickerCatalogIndex = StickerCatalogIndex.build(builtIn)

    val all: List<AlieSticker> get() = snapshotAll
    val byId: Map<String, AlieSticker> get() = snapshotById
    val catalogIndex: StickerCatalogIndex get() = snapshotIndex
    private val byAlias: Map<String, AlieSticker> get() = snapshotByAlias

    fun setCustomStickers(custom: List<AlieSticker>) {
        val validCustom = custom.filter { it.isCustom }
        val merged = builtIn + validCustom
        val nextIndex = StickerCatalogIndex.build(merged)
        snapshotAll = merged
        snapshotById = merged.associateBy { it.id }
        snapshotByAlias = buildAliasMap(merged)
        snapshotIndex = nextIndex
        _customFlow.value = validCustom
    }

    private fun buildAliasMap(stickers: List<AlieSticker>): Map<String, AlieSticker> = buildMap {
        for (sticker in stickers) {
            put(sticker.id, sticker)
            put(sticker.id.replace('_', '-'), sticker)
            if (sticker.id.startsWith("alie_")) {
                val shortId = sticker.id.removePrefix("alie_")
                put(shortId, sticker)
                put(shortId.replace('_', '-'), sticker)
                put(shortId.replace('_', ' '), sticker)
            }
            putIfAbsent(sticker.label.lowercase(), sticker)
            putIfAbsent(sticker.englishLabel.lowercase(), sticker)
        }
    }
    private const val keyword = """(?:(?i:sticker)|表情|贴纸)"""
    private const val keyChars = """[^\[\]【】\n]"""
    private const val doubleHeader = """$keyword[ \t]*[：:=\- \t]+[ \t]*"""
    private const val singleHeader = """(?:$keyword[ \t]*[：:=][ \t]*|(?i:sticker)[ \t]+)"""
    private fun stickerPattern(singleEnd: String) = Regex(
        """(?:\\?\[\\?\[|【【)[ \t]*($doubleHeader)?($keyChars{1,48}?)[ \t]*(?:\\?]\\?]|】】)|""" +
            """(?<!\[)(?<!\[\\)\\?\[[ \t]*($singleHeader)($keyChars{1,48}?)[ \t]*(?:\\?]){1,2}$singleEnd|""" +
            """(?<!【)【[ \t]*($singleHeader)($keyChars{1,48}?)[ \t]*】】?""",
    )
    private val complete = stickerPattern("""(?![\[(:])""")
    // 旧摘录里的 [表情：抱抱][表情：开心] 是两张相邻的贴纸，普通 [标签][引用] 仍按原文显示。
    private val inlineComplete = stickerPattern("""(?![(:]|\[(?![ \t]*$singleHeader))""")
    private val keywords = listOf("sticker", "表情", "贴纸")
    private val doublePunctuated = Regex("""$keyword[ \t]*[：:=\-]$keyChars{0,48}""")
    private val singlePunctuated = Regex("""$keyword[ \t]*[：:=]$keyChars{0,48}""")
    private val spacedBody = Regex("""($keyword)[ \t]+($keyChars{0,48})""")
    private val bareId = Regex("""(?i)(?:alie|custom)[_-][a-z0-9_-]+""")
    private val leadingBlankLines = Regex("""^[ \t]*(?:\r?\n)+""")
    private val unescapeKey = Regex("""\\([_\-\s])""")
    private val keyWrapperTrim = charArrayOf(' ', '\t', '\u3000', '\u200B', '\uFEFF', '"', '\'', '「', '」', '`')

    private fun normalizedKey(key: String): String =
        unescapeKey.replace(key, "$1").trim { it in keyWrapperTrim }.lowercase()

    private fun lookupExact(key: String): AlieSticker? =
        byAlias[key] ?: byAlias[key.replace('-', '_').replace(' ', '_')]

    private fun resolveAnnotated(key: String): AlieSticker? {
        lookupExact(key)?.let { return it }
        // Models sometimes copy an ID together with its display label from the catalog.
        val sep = key.indexOfAny(charArrayOf('=', '（', '(', ' ', '\t', '/', '｜', '|'))
        if (sep <= 0) return null
        return lookupExact(key.substring(0, sep).trimEnd())
            ?: lookupExact(key.substring(sep + 1).trim().trimEnd(')', '）'))
    }

    private fun knownKeyPrefix(key: String): Boolean {
        val normalized = normalizedKey(key)
        return byAlias.keys.any { it.startsWith(normalized) }
    }

    fun mayContainSticker(raw: String, streaming: Boolean = false): Boolean {
        if ('[' !in raw && '【' !in raw) return false
        if ("[[" in raw || "\\[" in raw || "【【" in raw || "表情" in raw || "贴纸" in raw ||
            raw.contains("sticker", ignoreCase = true) ||
            raw.contains("alie_", ignoreCase = true) ||
            raw.contains("custom_", ignoreCase = true)
        ) return true
        return streaming && partialStart(raw) < raw.length
    }

    private fun partialStart(raw: String): Int = unfinishedStart(raw, streaming = true)

    private fun unfinishedStart(raw: String, streaming: Boolean): Int {
        val open = maxOf(raw.lastIndexOf('['), raw.lastIndexOf('【'))
        if (open < 0 || open < raw.lastIndexOf('\n')) return raw.length
        val bracket = raw[open]
        fun openingStart(at: Int) =
            if (bracket == '[' && raw.getOrNull(at - 1) == '\\') at - 1 else at
        val lastStart = openingStart(open)
        val double = raw.getOrNull(lastStart - 1) == bracket
        val start = if (double) openingStart(lastStart - 1) else lastStart
        var body = raw.substring(open + 1).trimStart(' ', '\t')
        if (double) {
            // One closing bracket (possibly escaped) still leaves a double tag unfinished.
            body = body.replace("\\]", "]").removeSuffix("\\")
            if (body.endsWith(']') || body.endsWith('】')) body = body.dropLast(1)
        }
        if (body.any { it in "[]【】" }) return raw.length
        if (body.isEmpty()) return if (streaming) start else raw.length
        if (keywords.any { it.startsWith(body, ignoreCase = true) }) {
            val recognisable = double || body.startsWith("stick", ignoreCase = true) || body in keywords
            return if (streaming || recognisable) start else raw.length
        }
        if ((if (double) doublePunctuated else singlePunctuated).matches(body)) return start
        val spaced = spacedBody.matchEntire(body)
        if (spaced != null && (double || spaced.groupValues[1].equals("sticker", ignoreCase = true))) {
            return if (knownKeyPrefix(spaced.groupValues[2])) start else raw.length
        }
        if (double && (bareId.matches(normalizedKey(body)) || knownKeyPrefix(body))) return start
        return raw.length
    }

    internal fun codeRanges(raw: String): List<IntRange> {
        if ('`' !in raw && "~~~" !in raw && "    " !in raw && '\t' !in raw) return emptyList()
        return MarkdownScanCache.get(raw).codeRanges()
    }

    private data class Mark(val from: Int, val until: Int, val sticker: AlieSticker?)

    private fun marks(raw: String, streaming: Boolean, preservePrefixLength: Int = 0, pattern: Regex = complete): List<Mark> {
        if (!mayContainSticker(raw, streaming)) return emptyList()
        val partial = if (streaming) partialStart(raw) else raw.length
        val matches = pattern.findAll(raw).iterator()
        if (!matches.hasNext() && partial == raw.length) return emptyList()
        var protected: List<IntRange>? = null
        fun isProtected(offset: Int): Boolean {
            val ranges = protected ?: codeRanges(raw).also { protected = it }
            return ranges.any { offset in it }
        }
        return buildList {
            for (match in matches) {
                val from = match.range.first
                if (from >= partial) break
                if (from < preservePrefixLength) continue
                val header = match.groups[1]?.value ?: match.groups[3]?.value ?: match.groups[5]?.value
                val rawKey = match.groups[2]?.value ?: match.groups[4]?.value ?: match.groupValues[6]
                val key = normalizedKey(rawKey)
                // Unmarked links and space-delimited labels can also be ordinary prose.
                val explicit = header != null && keywords.none { it.equals(header.trim(), ignoreCase = true) }
                val sticker = if (explicit) resolveAnnotated(key) else lookupExact(key)
                if ((sticker != null || explicit || (header == null && bareId.matches(key))) && !isProtected(from)) {
                    add(Mark(from, match.range.last + 1, sticker))
                }
            }
            if (partial in preservePrefixLength until raw.length && !isProtected(partial)) {
                add(Mark(partial, raw.length, null))
            }
        }
    }

    /** Null means that all characters can be passed through, including Markdown whitespace. */
    private fun tokens(
        raw: String,
        streaming: Boolean,
        preservePrefixLength: Int = 0,
        unavailable: String = "",
        pattern: Regex = complete,
    ): List<StickerPart>? {
        val marks = marks(raw, streaming, preservePrefixLength, pattern)
        if (marks.isEmpty()) return null
        var last = 0
        val out = mutableListOf<StickerPart>()
        // Join text around unknown IDs so removing one never introduces a Markdown block boundary.
        val text = StringBuilder()
        fun flushText() {
            if (text.isNotEmpty()) {
                out.add(StickerPart.Text(text.toString()))
                text.setLength(0)
            }
        }
        for (mark in marks) {
            text.append(raw, last, mark.from)
            if (mark.sticker == null) {
                text.append(unavailable)
            } else {
                flushText()
                out.add(StickerPart.Art(mark.sticker))
            }
            last = mark.until
        }
        text.append(raw, last, raw.length)
        flushText()
        return out
    }

    /** 行内展示保留每张贴纸的位置和周围的空白，已删除的贴纸就地替换。 */
    internal fun inlineParts(raw: String, unavailable: String): List<StickerPart> =
        tokens(raw, streaming = false, unavailable = unavailable, pattern = inlineComplete)
            ?: listOf(StickerPart.Text(raw))

    private fun cleanCollapsedBody(raw: String, marks: List<Mark>): String {
        val segments = ArrayList<String>(marks.size + 1)
        var last = 0
        for (mark in marks) {
            segments += raw.substring(last, mark.from)
            last = mark.until
        }
        segments += raw.substring(last, raw.length)

        val out = StringBuilder(raw.length)
        var seenContent = false
        for ((index, original) in segments.withIndex()) {
            if (!seenContent) {
                if (original.isBlank()) continue
                val cleaned = if (index > 0) {
                    if (leadingBlankLines.containsMatchIn(original)) original.replaceFirst(leadingBlankLines, "")
                    else original.trimStart(' ', '\t')
                } else original
                if (cleaned.isBlank()) continue
                seenContent = true
                out.append(cleaned)
                continue
            }
            if (original.isBlank()) continue
            var lineTail = out.length
            while (lineTail > 0 && (out[lineTail - 1] == ' ' || out[lineTail - 1] == '\t')) lineTail--
            val prevEndedLine = lineTail > 0 && out[lineTail - 1] == '\n'
            val nextStartsBlankLine = leadingBlankLines.containsMatchIn(original)
            if (prevEndedLine && nextStartsBlankLine) {
                out.setLength(lineTail)
                var trailingNewlines = 0
                var k = out.length - 1
                while (k >= 0 && out[k] == '\n') {
                    trailingNewlines++
                    if (k > 0 && out[k - 1] == '\r') k--
                    k--
                }
                while (trailingNewlines > 2 && out.isNotEmpty() && (out.last() == '\n' || out.last() == '\r')) {
                    if (out.last() == '\n') trailingNewlines--
                    out.setLength(out.length - 1)
                }
                out.append(original.replaceFirst(leadingBlankLines, ""))
            } else {
                out.append(original)
            }
        }
        if (segments.last().isBlank()) {
            while (out.isNotEmpty() && out.last().isWhitespace()) out.setLength(out.length - 1)
        }
        return out.toString()
    }

    fun parse(raw: String, streaming: Boolean = false, singleTrailing: Boolean = false): StickerMessage {
        if (singleTrailing) {
            val marks = marks(raw, streaming)
            if (marks.isEmpty()) {
                return StickerMessage(
                    if (raw.isEmpty()) emptyList() else listOf(StickerPart.Text(raw)),
                    emptyList(),
                    false,
                )
            }
            val body = cleanCollapsedBody(raw, marks)
            val lastStickerMark = marks.lastOrNull { it.sticker != null }
            val hasTrailingTextAfterSticker = lastStickerMark != null &&
                raw.substring(lastStickerMark.until).isNotBlank()
            // While streaming, do not surface a misplaced leading/inline sticker below a growing bubble.
            val trailing = if (lastStickerMark?.sticker != null && !(streaming && hasTrailingTextAfterSticker)) {
                listOf(lastStickerMark.sticker)
            } else {
                emptyList()
            }
            val parts = if (body.isEmpty()) emptyList() else listOf(StickerPart.Text(body))
            return StickerMessage(parts, trailing, parts.isEmpty() && trailing.isNotEmpty())
        }
        val tokens = tokens(raw, streaming) ?: return StickerMessage(
            if (raw.isEmpty()) emptyList() else listOf(StickerPart.Text(raw)), emptyList(), false,
        )
        val lastBody = tokens.indexOfLast { it is StickerPart.Text && it.value.isNotBlank() }
        val trailing = tokens.drop(lastBody + 1).filterIsInstance<StickerPart.Art>().map { it.sticker }
        if (trailing.isEmpty()) return StickerMessage(tokens, emptyList(), false)
        val body = tokens.take(lastBody + 1).toMutableList()
        if (lastBody >= 0) {
            val text = (body[lastBody] as StickerPart.Text).value
            body[lastBody] = StickerPart.Text(text.trimEnd())
        }
        return StickerMessage(body, trailing, body.isEmpty())
    }

    private fun plain(parts: List<StickerPart>, labels: Boolean): String = buildString {
        for (part in parts) when (part) {
            is StickerPart.Text -> append(part.value)
            is StickerPart.Art -> if (labels) append("[表情：${part.sticker.label}]")
        }
    }

    fun modelText(raw: String): String = tokens(raw, false)?.let { plain(it, true) } ?: raw

    fun previewText(raw: String, singleTrailing: Boolean = false): String {
        if (!singleTrailing) return modelText(raw)
        val marks = marks(raw, false)
        if (marks.isEmpty()) return raw
        val body = cleanCollapsedBody(raw, marks)
        val tail = marks.lastOrNull { it.sticker != null }?.sticker?.let { "[表情：${it.label}]" }
        return when {
            tail == null -> body
            body.isEmpty() -> tail
            else -> "$body\n$tail"
        }
    }

    /** Canonical wire representation sent to chat models so history never teaches `[表情：名称]` tags. */
    fun outgoingText(raw: String, isUser: Boolean, assistantStickersEnabled: Boolean): String {
        val marks = marks(raw, false)
        if (marks.isEmpty()) return raw
        if (isUser) {
            return buildString(raw.length) {
                var last = 0
                for (mark in marks) {
                    append(raw, last, mark.from)
                    mark.sticker?.let { sticker ->
                        append(if (assistantStickersEnabled) sticker.token else "（发送了「${sticker.label}」表情）")
                    }
                    last = mark.until
                }
                append(raw, last, raw.length)
            }
        }
        val body = cleanCollapsedBody(raw, marks)
        val lastSticker = marks.lastOrNull { it.sticker != null }?.sticker
        return if (assistantStickersEnabled) {
            when {
                lastSticker == null -> body
                body.isEmpty() -> lastSticker.token
                else -> "$body\n${lastSticker.token}"
            }
        } else {
            body.ifBlank { lastSticker?.let { "（发送了「${it.label}」表情）" }.orEmpty() }
        }
    }

    fun compactionText(raw: String): String {
        val marks = marks(raw, false)
        if (marks.isEmpty()) return raw.trim()
        val body = cleanCollapsedBody(raw, marks).trim()
        if (body.isNotEmpty()) return body
        return marks.lastOrNull { it.sticker != null }?.sticker?.let { "（发送了「${it.label}」表情）" }.orEmpty()
    }

    fun preambleText(raw: String, streaming: Boolean): String {
        val marks = marks(raw, streaming)
        return if (marks.isEmpty()) raw else cleanCollapsedBody(raw, marks)
    }

    fun withoutStickers(raw: String, streaming: Boolean = false, preservePrefixLength: Int = 0): String =
        tokens(raw, streaming, preservePrefixLength)?.let { plain(it, false) } ?: raw

    /** An interrupted reply still owns its raw prefix for continuation. Hide only a recognisable unfinished tag. */
    fun interruptedText(raw: String): String {
        val at = unfinishedStart(raw, streaming = false)
        if (at >= raw.length || codeRanges(raw).any { at in it }) return raw
        return raw.substring(0, at)
    }

    /** Text blocks have separate citation metadata. Never move surviving text to a neighbouring block. */
    fun withoutStickersInBlocks(
        blocks: List<String>,
        streaming: Boolean = false,
        preservePrefixLength: Int = 0,
    ): List<String> {
        if (blocks.none { '[' in it || '【' in it }) return blocks
        val marks = marks(blocks.joinToString(""), streaming, preservePrefixLength)
        if (marks.isEmpty()) return blocks
        var start = 0
        var markIndex = 0
        return blocks.map { block ->
            val end = start + block.length
            val cleaned = buildString {
                var cursor = start
                while (markIndex < marks.size && marks[markIndex].from < end) {
                    val mark = marks[markIndex]
                    if (mark.from > cursor) append(block, cursor - start, mark.from - start)
                    cursor = minOf(mark.until, end)
                    if (mark.until > end) break
                    markIndex++
                }
                append(block, cursor - start, block.length)
            }
            start = end
            cleaned
        }
    }

    fun speechText(raw: String): String {
        val marks = marks(raw, false)
        return if (marks.isEmpty()) raw else cleanCollapsedBody(raw, marks)
    }

    fun copyText(raw: String, singleTrailing: Boolean = false): String {
        val marks = marks(raw, false)
        if (marks.isEmpty()) return raw
        val body = cleanCollapsedBody(raw, marks)
        if (body.isNotBlank()) return body
        if (singleTrailing) {
            return marks.lastOrNull { it.sticker != null }?.sticker?.let { "[表情：${it.label}]" }.orEmpty()
        }
        val parts = tokens(raw, false) ?: return raw
        return plain(parts, true).trim()
    }

    private fun catalogText(privacyEnabled: Boolean): String = all.asSequence()
        .joinToString("、") { "${it.id}=${it.label}" }

    fun systemInstruction(enabled: Boolean, privacyEnabled: Boolean = false): String {
        val care = "表情仅传达关怀，不据此推断已打卡。"
        return if (enabled) {
            "消息中的 [[sticker:id]] 代表对应表情贴纸；$care" +
                "日常聊天可以主动选一张贴合心情的内置或自制表情，比如答应时敬礼、道谢时送花、庆祝时撒花。不要用嘲笑或翻白眼回应烦恼。点名要现有表情时按名称选，指定自制时选 custom_ 开头的 id。只用目录中已有的 id。放在回复末尾另起一行，最多一张，使用 [[sticker:id]] 格式" +
                "（如 [[sticker:alie_hug]]，只填英文 id，不要带=中文、反引号、星号或反斜杠转义）；" +
                "禁止在回复开头或正文中间插入表情，严禁输出 [表情：名称] 之类的文字标记。" +
                "严肃技术问答、健康建议和紧急话题只用文字。用户想要新表情时优先用本轮的表情提议工具，等待用户在输入框上方点「画一张」确认，不要用已有表情替代或自行声称已画好。可用 id：${catalogText(privacyEnabled)}。"
        } else {
            "用户消息中的（发送了「名称」表情）代表用户发来对应表情；$care" +
                "请只用纯文字回复，不要发送任何表情，严禁输出 [[sticker:id]] 或 [表情：名称] 等标记。"
        }
    }
}
