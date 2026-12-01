package com.simplechat.app.ui.chat

import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.MarkdownParser

data class AlieSticker(
    val id: String,
    val label: String,
    val englishLabel: String,
    val checkIn: Boolean = false,
    val artId: String = id,
) {
    val token: String get() = "[[sticker:${id}]]"
}

sealed interface StickerPart {
    data class Text(val value: String) : StickerPart
    data class Art(val sticker: AlieSticker) : StickerPart
}

data class StickerMessage(val parts: List<StickerPart>, val trailing: List<AlieSticker>, val pure: Boolean)

object AlieStickers {
    val all = listOf(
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
        AlieSticker("alie_checkin_remind", "记得打卡", "Check-in reminder", checkIn = true, artId = "alie_thinking"),
        AlieSticker("alie_checkin_watch", "盯——", "Watching", checkIn = true),
        AlieSticker("alie_checkin_praise", "做得好", "Well done", checkIn = true),
    )
    // Existing conversations and recent stickers may still contain the original IDs.
    val byId = buildMap {
        for (sticker in all) {
            put(sticker.id, sticker)
            if (sticker.checkIn) put(sticker.id.replace("alie_checkin_", "alie_med_"), sticker)
        }
    }
    private val byAlias: Map<String, AlieSticker> = buildMap {
        for (sticker in all) {
            put(sticker.id, sticker)
            put(sticker.label, sticker)
            put(sticker.englishLabel.lowercase(), sticker)
        }
        byId["alie_checkin_watch"]?.let {
            put("盯", it)
            put("盯—", it)
        }
    }
    private const val doublePrefix = "[[sticker:"
    private val singlePrefixes = listOf(
        "[表情：", "[表情:", "[贴纸：", "[贴纸:", "[sticker:",
        "【表情：", "【表情:", "【贴纸：", "【贴纸:", "【sticker:",
    )
    private val complete = Regex(
        """\[\[\s*(?i:sticker)\s*[：:]\s*([^\[\]\n]{1,32}?)\s*]]|""" +
            """(?<!\[)\[\s*(?:表情|贴纸|(?i:sticker))\s*[：:]\s*([^\[\]\n]{1,24}?)\s*](?![\[(])|""" +
            """【\s*(?:表情|贴纸|(?i:sticker))\s*[：:]\s*([^【】\n]{1,24}?)\s*】""",
    )
    private val partialDouble = Regex("""\[\[\s*(?i:sticker)(?:\s*[：:][^\[\]\n]{0,32}]?)?""")
    private val partialSingleBody = Regex("""(?:表情|贴纸|(?i:sticker))\s*[：:][^\[\]【】\n]{0,24}""")
    private val leadingBlankLines = Regex("""^[ \t]*(?:\r?\n)+""")

    private fun resolve(rawKey: String): AlieSticker? {
        val trimmed = rawKey.trim()
        return byId[trimmed] ?: byAlias[trimmed] ?: byAlias[trimmed.lowercase()]
    }

    fun mayContainSticker(raw: String, streaming: Boolean = false): Boolean {
        if ('[' !in raw && '【' !in raw) return false
        if ("[[" in raw || "表情" in raw || "贴纸" in raw || raw.contains("sticker", ignoreCase = true)) return true
        return streaming && partialStart(raw) < raw.length
    }

    private fun partialStart(raw: String): Int = unfinishedStart(raw, streaming = true)

    private fun unfinishedStart(raw: String, streaming: Boolean): Int {
        val lineStart = raw.lastIndexOf('\n') + 1
        val doubleAt = raw.lastIndexOf("[[")
        if (doubleAt >= lineStart) {
            val suffix = raw.substring(doubleAt)
            if ("]]" !in suffix) {
                val matchesDouble = doublePrefix.startsWith(suffix, ignoreCase = true) || partialDouble.matches(suffix)
                if (matchesDouble && (streaming || suffix.length >= 3)) return doubleAt
            }
        }
        var singleAt = -1
        for (i in raw.lastIndex downTo lineStart) {
            val ch = raw[i]
            val singleAscii = ch == '[' && raw.getOrNull(i - 1) != '[' && raw.getOrNull(i + 1) != '['
            if (singleAscii || ch == '【') {
                singleAt = i
                break
            }
        }
        if (singleAt < lineStart) return raw.length
        val suffix = raw.substring(singleAt)
        if (']' in suffix || '】' in suffix) return raw.length
        if (suffix.length == 1) return if (streaming) singleAt else raw.length
        val compact = suffix[0] + suffix.substring(1).trimStart(' ', '\t')
        if (streaming && compact.length == 1 && suffix.length <= 3) return singleAt
        if (singlePrefixes.any { it.startsWith(compact, ignoreCase = true) }) {
            val body = compact.substring(1)
            val recognisable = body.startsWith("表情") || body.startsWith("贴纸") || body.startsWith("stick", ignoreCase = true)
            if (streaming || recognisable) return singleAt
        }
        return if (partialSingleBody.matches(compact.substring(1))) singleAt else raw.length
    }

    internal fun codeRanges(raw: String): List<IntRange> {
        if ('`' !in raw && "~~~" !in raw && "    " !in raw && '\t' !in raw) return emptyList()
        val ranges = mutableListOf<IntRange>()
        fun visit(node: ASTNode) {
            when (node.type) {
                MarkdownElementTypes.CODE_SPAN, MarkdownElementTypes.CODE_BLOCK, MarkdownElementTypes.CODE_FENCE ->
                    ranges.add(node.startOffset until node.endOffset)
                else -> node.children.forEach(::visit)
            }
        }
        visit(MarkdownParser(GFMFlavourDescriptor()).buildMarkdownTreeFromString(raw))
        return ranges
    }

    private data class Mark(val from: Int, val until: Int, val sticker: AlieSticker?)

    private fun marks(raw: String, streaming: Boolean, preservePrefixLength: Int = 0): List<Mark> {
        if (!mayContainSticker(raw, streaming)) return emptyList()
        val partial = if (streaming) partialStart(raw) else raw.length
        val matches = complete.findAll(raw).iterator()
        if (!matches.hasNext() && partial == raw.length) return emptyList()
        val protected = codeRanges(raw)
        return buildList {
            for (match in matches) {
                val from = match.range.first
                if (from >= partial) break
                if (from >= preservePrefixLength && protected.none { from in it }) {
                    val key = match.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty()
                    add(Mark(from, match.range.last + 1, resolve(key)))
                }
            }
            if (partial in preservePrefixLength until raw.length && protected.none { partial in it }) {
                add(Mark(partial, raw.length, null))
            }
        }
    }

    /** Null means that all characters can be passed through, including Markdown whitespace. */
    private fun tokens(raw: String, streaming: Boolean, preservePrefixLength: Int = 0): List<StickerPart>? {
        val marks = marks(raw, streaming, preservePrefixLength)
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
            mark.sticker?.let {
                flushText()
                out.add(StickerPart.Art(it))
            }
            last = mark.until
        }
        text.append(raw, last, raw.length)
        flushText()
        return out
    }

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

    private val catalog = all.joinToString("、") { "${it.id}=${it.label}" }
    fun systemInstruction(enabled: Boolean): String {
        return if (enabled) {
            "消息中的 [[sticker:id]] 代表对应表情贴纸；打卡贴纸用来提醒或鼓励，不能据此推断用户已经打卡。" +
                "只在轻松聊天且情绪合适时，可在回复末尾另起一行最多附一张表情，严格使用 [[sticker:id]] 格式；" +
                "禁止在回复开头或正文中间插入表情，严禁输出 [表情：名称] 之类的文字标记。" +
                "严肃技术问答、健康建议和紧急话题只用文字。可用 id：$catalog。"
        } else {
            "用户消息中的（发送了「名称」表情）代表用户发来对应表情；打卡表情用来提醒或鼓励，不能据此推断用户已经打卡。" +
                "请只用纯文字回复，不要发送任何表情，严禁输出 [[sticker:id]] 或 [表情：名称] 等标记。"
        }
    }
}
