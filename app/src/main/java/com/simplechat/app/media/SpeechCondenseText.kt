package com.simplechat.app.media

import com.simplechat.app.ui.chat.SpeechBlock
import com.simplechat.app.ui.chat.cleanTableCellForSpeech
import com.simplechat.app.ui.chat.isCjkTable
import com.simplechat.app.ui.chat.normalizeSpeechProsody
import com.simplechat.app.ui.chat.planSpeechBlocks
import com.simplechat.app.ui.chat.stripSpeechCitations
import com.simplechat.app.ui.chat.stripSpeechMetadata
import com.simplechat.app.ui.chat.stripSpeechParentheses
import com.simplechat.app.ui.chat.verbalizeBasicMath

/**
 * 统计一条 Markdown 回复去掉格式标记、引用、代码块以及**所有中英文圆括号内文字**后的可读字符数。
 * GFM 表格单元格同样剥离括号后计入，确保大表格会被识别为需要口语精简的长回复。
 */
internal fun countSpeakableCharsExcludingParentheses(markdown: String): Int {
    if (markdown.isBlank()) return 0
    val blocks = planSpeechBlocks(
        markdown = markdown,
        filterStageDirections = false,
        normalizeProsody = false,
    )
    if (blocks.isEmpty()) return 0

    val pieces = mutableListOf<String>()
    for (block in blocks) {
        when (block) {
            is SpeechBlock.Prose -> {
                block.text.lineSequence().forEach { line ->
                    val stripped = stripAllParenthesesFromLine(line)
                        .replace(MultiSpaceRegex, " ")
                        .trim()
                    if (stripped.isNotEmpty()) pieces += stripped
                }
            }
            is SpeechBlock.Table -> {
                val cjk = isCjkTable(block.table)
                val allCells = block.table.headers + block.table.rows.flatten()
                for (cell in allCells) {
                    val cleaned = cleanTableCellExcludingParentheses(cell, cjk)
                    if (hasSpeakableContent(cleaned)) pieces += cleaned
                }
            }
        }
    }
    if (pieces.isEmpty()) return 0

    val combined = buildString {
        for (piece in pieces) {
            if (isNotEmpty() && last().isAsciiWordChar() && piece.first().isAsciiWordChar()) {
                append(' ')
            }
            append(piece)
        }
    }
    return if (hasSpeakableContent(combined)) combined.length else 0
}

/** 300 字及以上（不含括号内文字）才触发口语精简；300 字以下直接跳过精简。 */
internal fun shouldCondenseForSpeech(markdown: String): Boolean =
    countSpeakableCharsExcludingParentheses(markdown) >= SPEECH_CONDENSE_MAX_CHARS

/**
 * 清洗单段流式产出的口语文本：去代码围栏、Markdown、元前缀、括号与易诱发气声的标点；
 * 若模型偶发超长超过 [maxChars]，安全切分为若干 ≤ [maxChars] 字的子段。
 */
internal fun sanitizeCondensedParagraph(
    raw: String,
    maxChars: Int = SPEECH_CONDENSE_MAX_CHARS,
): List<String> {
    if (raw.isBlank()) return emptyList()
    val rawLines = raw.trim().lines()
        .dropWhile { FenceLineRegex.matches(it.trim()) }
        .dropLastWhile { FenceLineRegex.matches(it.trim()) }
    val lines = rawLines
        .mapIndexedNotNull { idx, line ->
            var cleaned = line.trim()
                .replace(HeadingPrefixRegex, "")
                .replace(BlockquotePrefixRegex, "")
                .replace(ListPrefixRegex, "")
            if (idx == 0) {
                cleaned = cleaned.replace(MetaLeadInRegex, "")
            }
            cleaned.takeIf { it.isNotEmpty() && !TableDividerLineRegex.matches(it) && !it.startsWith("|") }
        }
    if (lines.isEmpty()) return emptyList()

    val cjk = CjkHanRegex.containsMatchIn(raw)
    val joined = buildString {
        lines.forEachIndexed { idx, line ->
            if (idx > 0) {
                val prevEnd = lastOrNull()
                if (cjk) {
                    if (prevEnd != null && prevEnd !in "，。！？；：、,.!?;:") append('，')
                } else {
                    append(' ')
                }
            }
            append(line)
        }
    }

    var text = emptyMarkdownLinkTargets(stripSpeechCitations(stripSpeechMetadata(joined)))
    text = text.replace(MarkdownImageRegex, "")
    text = text.replace(MarkdownLinkRegex, "$1")
    text = verbalizeBasicMath(text, cjk)
    text = text
        .replace(BoldItalicRegex, "$1")
        .replace(UnderlineItalicRegex, "$1")
        .replace(StrikethroughRegex, "$1")
        .replace(InlineCodeBackticksRegex, "$1")
    text = stripSpeechParentheses(text)
    text = text
        .replace(RemainingParenRegex) { match ->
            val inner = match.groupValues[1].trim()
            if (inner.isEmpty()) "" else if (cjk) "，$inner，" else ", $inner, "
        }
        .replace("(", "").replace(")", "").replace("（", "").replace("）", "")
    text = normalizeSpeechProsody(text)
        .replace(RepeatedCommaRegex, if (cjk) "，" else ", ")
        .replace(CommaBeforePeriodRegex, if (cjk) "。" else ".")
        .replace(MultiSpaceRegex, " ")
        .trim()
        .trimStart('，', ',', '、', '；', ';')

    if (!hasSpeakableContent(text)) return emptyList()
    if (text.length <= maxChars) return listOf(text)
    return speechParts(text, maxChars = maxChars, firstMaxChars = maxChars)
}

/** 剥除单行内全部成对（含嵌套）的中英文圆括号及其内容；未闭合左括号不吞噬后续正文。 */
private fun stripAllParenthesesFromLine(line: String): String {
    if ('(' !in line && '（' !in line) return line
    val out = StringBuilder(line.length)
    val openOffsets = ArrayDeque<Int>()
    for (i in line.indices) {
        val ch = line[i]
        when (ch) {
            '(', '（' -> {
                openOffsets.addLast(out.length)
                out.append(ch)
            }
            ')', '）' -> {
                if (openOffsets.isNotEmpty()) {
                    val start = openOffsets.removeLast()
                    val prev = if (start > 0) out[start - 1] else null
                    val next = line.getOrNull(i + 1)
                    out.setLength(start)
                    if (prev?.isAsciiWordChar() == true && next?.isAsciiWordChar() == true) {
                        out.append(' ')
                    }
                } else {
                    out.append(ch)
                }
            }
            else -> out.append(ch)
        }
    }
    return out.toString()
}

private fun cleanTableCellExcludingParentheses(cell: String, cjk: Boolean): String {
    if (cell.isBlank()) return ""
    var text = emptyMarkdownLinkTargets(stripSpeechCitations(stripSpeechMetadata(cell)))
    text = text.replace(MarkdownImageRegex, "")
    text = text.replace(MarkdownLinkRegex, "$1")
    text = text.lineSequence().joinToString("\n", transform = ::stripAllParenthesesFromLine)
    return cleanTableCellForSpeech(text, cjk)
}

/** 先清空 Markdown 链接目标（支持链接内含平衡圆括号），避免把 URL 里的括号误当正文括号。 */
private fun emptyMarkdownLinkTargets(text: String): String {
    if ("](" !in text) return text
    return buildString(text.length) {
        var i = 0
        var openBrackets = 0
        while (i < text.length) {
            val ch = text[i++]
            append(ch)
            if (ch == '[') openBrackets++
            if (ch == ']' && openBrackets > 0) {
                openBrackets--
                if (text.getOrNull(i) == '(') {
                    val end = afterLinkTarget(text, i + 1)
                    if (end == null) {
                        append(text, i, text.length)
                        break
                    }
                    append("()")
                    i = end
                }
            }
        }
    }
}

private fun afterLinkTarget(text: String, start: Int): Int? {
    var i = start
    while (i < text.length && text[i].isWhitespace()) i++
    var delimiter: Char? = null
    if (text.getOrNull(i) == '<') {
        delimiter = '>'
        i++
    }
    var depth = 1
    while (i < text.length) {
        val ch = text[i++]
        when {
            ch == '\\' -> if (i < text.length) i++
            delimiter != null -> if (ch == delimiter) delimiter = null
            ch == '(' -> depth++
            ch == ')' -> if (--depth == 0) return i
            depth == 1 && (ch == '"' || ch == '\'') && text[i - 2].isWhitespace() -> delimiter = ch
        }
    }
    return null
}

private fun Char.isAsciiWordChar(): Boolean = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

internal val CjkHanRegex = Regex("\\p{IsHan}")
private val FenceLineRegex = Regex("""^```[a-zA-Z0-9_-]*$""")
private val HeadingPrefixRegex = Regex("^#{1,6}\\s*")
private val BlockquotePrefixRegex = Regex("^>\\s?")
private val ListPrefixRegex = Regex("^([-*+]|\\d+[.)])\\s+")
private val TableDividerLineRegex = Regex("""^\|?[\s:|-]+\|?$""")
private val MetaLeadInRegex = Regex(
    "^(?:(?:语音)?(?:口语(?:精简|改写|摘要|总结)?|精简|摘要|总结|概括)版|总结如下|概括如下|口语改写|这段回复(?:主要)?(?:说的是|讲的是)|Here is (?:the |a )?spoken (?:version|summary)|Spoken (?:version|summary)|Summary)[：:，,]\\s*",
    RegexOption.IGNORE_CASE,
)
private val MarkdownImageRegex = Regex("!\\[[^\\]]*\\]\\([^)]*\\)")
private val MarkdownLinkRegex = Regex("\\[([^\\]]*)\\]\\([^)]*\\)")
private val BoldItalicRegex = Regex("\\*{1,3}([^*]+)\\*{1,3}")
private val UnderlineItalicRegex = Regex("_{1,3}([^_]+)_{1,3}")
private val StrikethroughRegex = Regex("~~([^~]+)~~")
private val InlineCodeBackticksRegex = Regex("`+([^`]*)`+")
private val RemainingParenRegex = Regex("[（(]\\s*([^（）()]+?)\\s*[）)]")
private val RepeatedCommaRegex = Regex("([，,]){2,}")
private val CommaBeforePeriodRegex = Regex("([，,])[。.]")
private val MultiSpaceRegex = Regex("\\s+")
