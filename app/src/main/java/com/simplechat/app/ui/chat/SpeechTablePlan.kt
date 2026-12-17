package com.simplechat.app.ui.chat

import com.simplechat.app.R
import com.simplechat.app.data.Res
import com.simplechat.app.media.findSentenceBreak
import com.simplechat.app.media.hasSpeakableContent
import com.simplechat.app.ui.markdown.ContentSegment
import com.simplechat.app.ui.markdown.nextFence
import com.simplechat.app.ui.markdown.splitMathForSpeech

/**
 * 解析后的 GFM 表格。保留原始 Markdown（给 Flash 摘要模型）与结构化行列（给本地规则直读/兜底）。
 */
internal data class MarkdownTable(
    val rawMarkdown: String,
    val headers: List<String>,
    val rows: List<List<String>>,
)

/**
 * 朗读流水线的有序块：正文块可直接切段合成，表格块则在后台口语化概括或本地展开。
 */
internal sealed interface SpeechBlock {
    data class Prose(val text: String) : SpeechBlock

    data class Table(
        val table: MarkdownTable,
        val contextBefore: String,
        val contextAfter: String,
        val messageId: String? = null,
    ) : SpeechBlock
}

/**
 * 把一段 Markdown 拆成「正文块 / 表格块」交替序列。
 *
 * - 不含有效 GFM 表格时走快路径，返回结果与 [prepareForSpeech] 完全一致，不破坏既有音频缓存；
 * - 围栏代码块内部的 `|` 不会被误识别为表格；
 * - 表格块附带前后各一小段已清洗正文，供口语摘要模型自然承接上下文，且表格内圆括号不会被阶段描写过滤器剥掉。
 */
internal fun planSpeechBlocks(
    markdown: String,
    filterStageDirections: Boolean = true,
    normalizeProsody: Boolean = false,
    messageId: String? = null,
    words: SpeechWords? = null,
): List<SpeechBlock> {
    if (markdown.isBlank()) return emptyList()

    if ('|' !in markdown) {
        val text = prepareForSpeech(markdown, filterStageDirections, normalizeProsody, words)
        return if (hasSpeakableContent(text)) listOf(SpeechBlock.Prose(text)) else emptyList()
    }

    val lines = AlieStickers.speechText(markdown).lines()
    val rawItems = mutableListOf<RawSpeechItem>()
    val proseLines = mutableListOf<String>()
    var fence: String? = null
    var foundTable = false
    var i = 0

    fun flushProse() {
        if (proseLines.isEmpty()) return
        val cleaned = prepareForSpeech(
            proseLines.joinToString("\n"),
            filterStageDirections = filterStageDirections,
            normalizeProsody = normalizeProsody,
            words = words,
        )
        proseLines.clear()
        if (hasSpeakableContent(cleaned)) {
            val prev = rawItems.lastOrNull() as? RawSpeechItem.Prose
            if (prev != null) {
                rawItems[rawItems.lastIndex] = RawSpeechItem.Prose("${prev.text}\n\n$cleaned")
            } else {
                rawItems += RawSpeechItem.Prose(cleaned)
            }
        }
    }

    while (i < lines.size) {
        val line = lines[i]
        val nextFenceState = nextFence(fence, line)
        if (fence != null || nextFenceState != null) {
            proseLines += line
            fence = nextFenceState
            i++
            continue
        }

        val parsed = tryParseTableAt(lines, i)
        if (parsed != null) {
            foundTable = true
            flushProse()
            if (parsed.table.rows.isNotEmpty()) {
                rawItems += RawSpeechItem.Table(parsed.table)
            }
            i = parsed.nextIndex
            continue
        }

        proseLines += line
        i++
    }
    if (!foundTable) {
        val text = prepareForSpeech(markdown, filterStageDirections, normalizeProsody, words)
        return if (hasSpeakableContent(text)) listOf(SpeechBlock.Prose(text)) else emptyList()
    }
    flushProse()

    return rawItems.mapIndexed { index, item ->
        when (item) {
            is RawSpeechItem.Prose -> SpeechBlock.Prose(item.text)
            is RawSpeechItem.Table -> {
                val before = (rawItems.getOrNull(index - 1) as? RawSpeechItem.Prose)
                    ?.text?.let(::extractContextTail).orEmpty()
                val after = (rawItems.getOrNull(index + 1) as? RawSpeechItem.Prose)
                    ?.text?.let(::extractContextHead).orEmpty()
                SpeechBlock.Table(
                    table = item.table,
                    contextBefore = before,
                    contextAfter = after,
                    messageId = messageId,
                )
            }
        }
    }
}

private sealed interface RawSpeechItem {
    data class Prose(val text: String) : RawSpeechItem
    data class Table(val table: MarkdownTable) : RawSpeechItem
}

private data class ParsedTableSpan(
    val table: MarkdownTable,
    val nextIndex: Int,
)

private val DelimiterCellPattern = Regex("^:?-{1,}:?$")

private fun tryParseTableAt(lines: List<String>, start: Int): ParsedTableSpan? {
    if (start + 1 >= lines.size) return null
    val headerLine = lines[start]
    val delimiterLine = lines[start + 1]
    if (!looksLikeTableLine(headerLine) || !looksLikeTableLine(delimiterLine)) return null

    val headerCells = splitTableCells(headerLine) ?: return null
    val delimiterCells = splitTableCells(delimiterLine) ?: return null
    if (headerCells.isEmpty() || delimiterCells.size != headerCells.size) return null
    if (!delimiterCells.all { DelimiterCellPattern.matches(it.trim()) }) return null

    val rawLines = mutableListOf(headerLine, delimiterLine)
    val rows = mutableListOf<List<String>>()
    var cursor = start + 2
    while (cursor < lines.size) {
        val candidate = lines[cursor]
        val trimmed = candidate.trimStart()
        if (trimmed.isEmpty()) break
        if (nextFence(null, candidate) != null) break
        if (trimmed.startsWith("#") || trimmed.startsWith(">")) break
        if (!looksLikeTableLine(candidate)) break
        val cells = splitTableCells(candidate) ?: break
        rawLines += candidate
        val normalizedRow = List(headerCells.size) { col -> cells.getOrElse(col) { "" }.trim() }
        if (normalizedRow.any { hasSpeakableContent(cleanTableCellForSpeech(it)) }) {
            rows += normalizedRow
        }
        cursor++
    }

    val cleanedMarkdown = rawLines.joinToString("\n") { line ->
        stripSpeechCitations(stripSpeechMetadata(line))
    }
    return ParsedTableSpan(
        table = MarkdownTable(
            rawMarkdown = cleanedMarkdown,
            headers = headerCells.map(String::trim),
            rows = rows,
        ),
        nextIndex = cursor,
    )
}

private fun looksLikeTableLine(line: String): Boolean {
    val trimmed = line.trim()
    if (trimmed.isEmpty() || '|' !in trimmed) return false
    return containsUnescapedPipe(trimmed)
}

private fun containsUnescapedPipe(text: String): Boolean {
    var i = 0
    var codeTicks = 0
    while (i < text.length) {
        val ch = text[i]
        if (ch == '\\' && codeTicks == 0) {
            i += 2
            continue
        }
        if (ch == '`') {
            var run = 0
            while (i + run < text.length && text[i + run] == '`') run++
            codeTicks = when (codeTicks) {
                0 -> run
                run -> 0
                else -> codeTicks
            }
            i += run
            continue
        }
        if (ch == '|' && codeTicks == 0) return true
        i++
    }
    return false
}

/**
 * 按 GFM 规则把一行表格拆成单元格：保留转义 `\|` 与行内代码中的 `|`，剥掉首尾可选边框竖线。
 */
internal fun splitTableCells(line: String): List<String>? {
    val trimmed = line.trim()
    if (trimmed.isEmpty() || !containsUnescapedPipe(trimmed)) return null

    val cells = mutableListOf<String>()
    val current = StringBuilder()
    var i = 0
    var codeTicks = 0
    val hasLeadingPipe = trimmed.startsWith('|')
    if (hasLeadingPipe) i = 1

    var endedWithPipe = false
    while (i < trimmed.length) {
        val ch = trimmed[i]
        if (ch == '\\' && codeTicks == 0 && i + 1 < trimmed.length) {
            val next = trimmed[i + 1]
            if (next == '|') {
                current.append('|')
                i += 2
                continue
            }
            current.append(ch).append(next)
            i += 2
            continue
        }
        if (ch == '`') {
            var run = 0
            while (i + run < trimmed.length && trimmed[i + run] == '`') run++
            current.append(trimmed, i, i + run)
            codeTicks = when (codeTicks) {
                0 -> run
                run -> 0
                else -> codeTicks
            }
            i += run
            continue
        }
        if (ch == '|' && codeTicks == 0) {
            cells += current.toString()
            current.clear()
            endedWithPipe = (i == trimmed.lastIndex)
            i++
            continue
        }
        current.append(ch)
        i++
    }
    if (!endedWithPipe) {
        cells += current.toString()
    }
    if (!hasLeadingPipe && cells.size < 2) return null
    return cells.takeIf { it.isNotEmpty() }
}

private val CjkHanRegex = Regex("\\p{IsHan}")
private val HtmlBreakRegex = Regex("(?i)<br\\s*/?>")
private val LatexCommandSignal = Regex("""\\(?:times|div|frac|approx|cdot|sum|sqrt|text|mathrm|mathbf|le|ge|pm)\b""")
private val ArithmeticSignal = Regex("""\d[\d.,万亿元%]*\s*[×xX*+÷/=≈]\s*[\d]""")
private val GenericKeyHeaders = setOf(
    "项", "项目", "参数", "名称", "指标", "字段", "类别", "分类", "键", "属性", "配置", "选项",
    "item", "name", "key", "field", "parameter", "option", "metric", "property",
)
private val GenericValueHeaders = setOf(
    "值", "数值", "内容", "说明", "描述", "结果", "含义", "详情", "默认", "默认值",
    "value", "description", "details", "result", "default", "meaning",
)

private fun containsFormula(cell: String): Boolean =
    splitMathForSpeech(cell).any { it is ContentSegment.Formula } ||
        LatexCommandSignal.containsMatchIn(cell) ||
        ArithmeticSignal.containsMatchIn(cell)

/**
 * 极简小表（如 2 列 × ≤3 行、无公式与长算式）可直接本地拼成自然短句，零延迟零额外 token。
 */
internal fun isSimpleSpokenTable(table: MarkdownTable): Boolean {
    if (table.headers.size !in 1..2 || table.rows.size !in 1..3) return false
    var totalChars = 0
    for (cell in table.headers + table.rows.flatten()) {
        if (containsFormula(cell)) return false
        val cleaned = cleanTableCellForSpeech(cell)
        if (cleaned.length > 24) return false
        totalChars += cleaned.length
    }
    return totalChars in 1..90
}

/**
 * 把简单小表直接转成自然口语短句（保留单元格内关键括注，不走阶段描写括号剥离）。
 */
internal fun renderSimpleTableForSpeech(table: MarkdownTable): String {
    val cjk = isCjkTable(table)
    val cleanHeaders = table.headers.map { cleanTableCellForSpeech(it, cjk) }
    val comma = if (cjk) "，" else ", "
    val sep = if (cjk) "；" else "; "
    val period = if (cjk) "。" else "."

    val sentences = table.rows.mapNotNull { row ->
        val cells = row.map { cleanTableCellForSpeech(it, cjk) }
        if (cells.all { !hasSpeakableContent(it) }) return@mapNotNull null
        when (cleanHeaders.size) {
            1 -> cells[0].takeIf { hasSpeakableContent(it) }
            else -> {
                val k = cells.getOrElse(0) { "" }
                val v = cells.getOrElse(1) { "" }
                when {
                    !hasSpeakableContent(k) && !hasSpeakableContent(v) -> null
                    !hasSpeakableContent(k) -> v
                    !hasSpeakableContent(v) -> k
                    else -> {
                        val h1 = cleanHeaders.getOrElse(1) { "" }
                        val h1Lower = h1.lowercase()
                        val useExplicitHeader = h1.isNotBlank() && h1.length <= 8 && h1Lower !in GenericValueHeaders
                        if (cjk) {
                            if (useExplicitHeader) "${k}的${h1}是${v}" else "${k}是${v}"
                        } else {
                            if (useExplicitHeader) "$k has $h1 of $v" else "$k is $v"
                        }
                    }
                }
            }
        }
    }
    if (sentences.isEmpty()) return ""
    val joined = sentences.joinToString(sep)
    val headerPrefix = if (cleanHeaders.size == 1 && cleanHeaders[0].isNotBlank() &&
        cleanHeaders[0].lowercase() !in GenericKeyHeaders
    ) {
        "${cleanHeaders[0]}$comma"
    } else ""
    val body = normalizeSpeechProsody(headerPrefix + joined).trimEnd('。', '；', '，', '.', ';', ',')
    return if (body.isEmpty()) "" else body + period
}

/**
 * 离线、未配聊天模型、超时或摘要接口失败时的本地降级朗读文本：
 * - 小中型表（≤4 行且 ≤4 列、总长可控）：按行简明口语展开，尽量让听众听到真实内容；
 * - 大型/复杂表：给出一句自然的过渡提示，避免前后正文直接断层。
 */
internal fun fallbackTableForSpeech(table: MarkdownTable): String {
    if (isSimpleSpokenTable(table)) {
        val simple = renderSimpleTableForSpeech(table)
        if (simple.isNotEmpty()) return simple
    }

    val cjk = isCjkTable(table)
    val cleanHeaders = table.headers.map { cleanTableCellForSpeech(it, cjk) }
    if (table.rows.isEmpty()) return ""

    if (table.rows.size <= 4 && cleanHeaders.size <= 4 && cleanHeaders.all { it.length <= 24 }) {
        val cleanRows = table.rows.map { row -> row.map { cleanTableCellForSpeech(it, cjk) } }
        val denseChars = cleanRows.sumOf { row -> row.sumOf(String::length) }
        if (denseChars <= 220) {
            val sep = if (cjk) "；" else "; "
            val period = if (cjk) "。" else "."
            val renderedRows = cleanRows.map { row ->
                val parts = row.mapIndexedNotNull { idx, value ->
                    if (!hasSpeakableContent(value)) return@mapIndexedNotNull null
                    val header = cleanHeaders.getOrElse(idx) { "" }
                    when {
                        idx == 0 -> value
                        header.isNotBlank() && header.lowercase() !in GenericValueHeaders ->
                            if (cjk) "${header}是${value}" else "$header is $value"
                        else -> value
                    }
                }
                parts.joinToString(if (cjk) "，" else ", ")
            }.filter { hasSpeakableContent(it) }
            if (renderedRows.isNotEmpty()) {
                val text = normalizeSpeechProsody(renderedRows.joinToString(sep))
                    .trimEnd('。', '；', '，', '.', ';', ',')
                if (text.isNotEmpty() && text.length < MAX_TABLE_SUMMARY_CHARS) return text + period
            }
        }
    }

    val headerList = cleanHeaders.filter { it.length <= 24 && hasSpeakableContent(it) }.take(3)
    return if (cjk) {
        val rowSamples = table.rows.asSequence().mapNotNull { row ->
            row.firstOrNull()?.let { cleanTableCellForSpeech(it, cjk) }?.takeIf(::hasSpeakableContent)?.take(18)
        }.take(3).toList()
        val about = if (headerList.isNotEmpty()) "关于${headerList.joinToString("和")}的" else ""
        val examples = if (rowSamples.isNotEmpty()) "，包括${rowSamples.joinToString("、")}等" else ""
        "这里有一张${about}对比表格，共有${table.rows.size}项${examples}，具体内容可以直接查看屏幕。"
    } else {
        val about = if (headerList.isNotEmpty()) " covering ${headerList.joinToString(" and ")}" else ""
        "Here is a table$about with ${table.rows.size} entries. You can check the full details on screen."
    }
}

/**
 * 清洗单元格文本用于口语化朗读：去掉 Markdown/引用/LaTeX 语法，但保留圆括号里的有效限定信息。
 */
internal fun cleanTableCellForSpeech(raw: String, cjk: Boolean = CjkHanRegex.containsMatchIn(raw)): String {
    if (raw.isBlank()) return ""
    var text = stripSpeechCitations(stripSpeechMetadata(raw))
    text = HtmlBreakRegex.replace(text, if (cjk) "，" else ", ")
    text = text.replace(Regex("!\\[[^\\]]*\\]\\([^)]*\\)"), "")
    text = text.replace(Regex("\\[([^\\]]*)\\]\\([^)]*\\)"), "$1")
    text = verbalizeBasicMath(text, cjk)
    text = text
        .replace(Regex("\\*{1,3}([^*]+)\\*{1,3}"), "$1")
        .replace(Regex("_{1,3}([^_]+)_{1,3}"), "$1")
        .replace(Regex("~~([^~]+)~~"), "$1")
        .replace(Regex("`+([^`]*)`+"), "$1")
        .replace(Regex("[（(]\\s*([^（）()]+?)\\s*[）)]")) { match ->
            val inner = match.groupValues[1].trim()
            if (inner.isEmpty()) "" else if (cjk) "，$inner，" else ", $inner, "
        }
        .replace(Regex("([，,]){2,}"), if (cjk) "，" else ", ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .trim('，', ',', '、')
    return text
}

private val LatexTextWrapper = Regex("""\\(?:text|mathrm|mathbf|mathit|operatorname)\s*\{([^{}]*)\}""")
private val LatexFrac = Regex("""\\(?:d?frac)\s*\{([^{}]+)\}\s*\{([^{}]+)\}""")
private val LatexSquareRoot = Regex("""\\sqrt\s*\{([A-Za-z0-9.]+)\}""")
private val LatexCommand = Regex("""\\[A-Za-z]+""")
private val DigitMultiplication = Regex("""(?<=\d)(?:\*|[ \t]+\*[ \t]+)(?=\d)""")

internal class SpeechWords(
    val codeNotice: String,
    val power: String,
    val subscript: String,
    val squared: String,
    val cubed: String,
    val formula: String,
    val greek: List<String>,
) {
    companion object {
        fun localized() = SpeechWords(
            Res.get(R.string.speech_code_notice), Res.get(R.string.speech_power), Res.get(R.string.speech_subscript),
            Res.get(R.string.speech_squared), Res.get(R.string.speech_cubed), Res.get(R.string.speech_formula),
            Res.get(R.string.speech_greek).split('|'),
        )
    }
}

private val GreekCommands = "alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu nu xi omicron pi rho sigma tau upsilon phi chi psi omega".split(' ')
private const val GreekGlyphs = "αβγδεζηθικλμνξοπρστυφχψω"
private val LatexIndex = Regex("""([_^])(?:\{([A-Za-z0-9+-]+)\}|([A-Za-z0-9]))""")
private val GreekOrPowerGlyph = Regex("[α-ωΑ-Ω²³₀-₉]")

private fun speakMathGlyphs(text: String, words: SpeechWords): String = GreekOrPowerGlyph.replace(text) {
    val ch = it.value.single()
    when {
        ch == '²' -> words.squared
        ch == '³' -> words.cubed
        ch in '₀'..'₉' -> words.subscript + (ch - '₀')
        else -> words.greek.getOrNull(GreekGlyphs.indexOf(ch.lowercaseChar())) ?: it.value
    }
}

internal fun verbalizeBasicMath(input: String, cjk: Boolean, words: SpeechWords? = null): String {
    val segments = splitMathForSpeech(input)
    val assembled = buildString(input.length) {
        for (segment in segments) {
            when (segment) {
                is ContentSegment.Text -> append(verbalizePlainMathSymbols(words?.let { speakMathGlyphs(segment.text, it) } ?: segment.text, cjk))
                is ContentSegment.Formula -> append(verbalizeLatex(segment.tex, cjk, words))
            }
        }
    }
    return assembled
}

private fun verbalizeLatex(tex: String, cjk: Boolean, words: SpeechWords?): String {
    var s = LatexTextWrapper.replace(tex) { it.groupValues[1] }
    s = LatexFrac.replace(s) { match ->
        val num = match.groupValues[1].trim()
        val den = match.groupValues[2].trim()
        if (cjk) "${den}分之${num}" else "$num over $den"
    }
    s = LatexSquareRoot.replace(s) {
        val value = it.groupValues[1]
        if (cjk) "${value}的平方根" else "the square root of $value"
    }
    if (words != null) {
        s = LatexIndex.replace(s) {
            val arg = it.groupValues[2].ifEmpty { it.groupValues[3] }
            when {
                it.groupValues[1] == "_" -> words.subscript + arg
                arg == "2" -> words.squared
                arg == "3" -> words.cubed
                else -> words.power + arg
            }
        }
        s = speakMathGlyphs(s, words)
    }
    s = LatexCommand.replace(s) { match ->
        when (match.value) {
            "\\times", "\\cdot" -> "×"
            "\\div" -> "÷"
            "\\approx" -> "≈"
            "\\le", "\\leq" -> "≤"
            "\\ge", "\\geq" -> "≥"
            "\\pm" -> "±"
            else -> words?.greek?.getOrNull(GreekCommands.indexOf(match.value.drop(1).lowercase())) ?: match.value
        }
    }.replace(Regex("""\\[,;:! ]"""), " ")
    if (s.any { it in "\\{}^_&#" }) {
        return words?.formula ?: if (cjk) "公式见表格" else "see the formula in the table"
    }
    return verbalizePlainMathSymbols(s, cjk)
}

private fun verbalizePlainMathSymbols(text: String, cjk: Boolean): String = text
    .replace(DigitMultiplication, "×")
    .replace("×", if (cjk) "乘以" else " times ")
    .replace("÷", if (cjk) "除以" else " divided by ")
    .replace("≈", if (cjk) "约等于" else " about ")
    .replace("≤", if (cjk) "小于等于" else " less than or equal to ")
    .replace("≥", if (cjk) "大于等于" else " greater than or equal to ")
    .replace("±", if (cjk) "正负" else " plus or minus ")

/**
 * 清洗 LLM 返回的表格口语摘要，确保无 Markdown / 括号 / 元前缀且长度受控。
 */
internal fun sanitizeTableSummaryForSpeech(raw: String, maxChars: Int = MAX_TABLE_SUMMARY_CHARS): String {
    if (raw.isBlank()) return ""
    val unwrapped = raw.trim()
        .removePrefix("```text").removePrefix("```markdown").removePrefix("```")
        .removeSuffix("```")
        .trim()
    val lines = unwrapped.lineSequence()
        .map { line ->
            line.trim()
                .replace(Regex("^#{1,6}\\s*"), "")
                .replace(Regex("^>\\s?"), "")
                .replace(Regex("^([-*+]|\\d+[.)])\\s+"), "")
                .replace(Regex("^(?:表格(?:口语)?(?:摘要|总结|概括)|口语(?:摘要|总结|版)|Summary)[：:]\\s*", RegexOption.IGNORE_CASE), "")
        }
        .filter { it.isNotEmpty() && !it.startsWith("|") }
        .toList()
    if (lines.isEmpty()) return ""

    val cjk = CjkHanRegex.containsMatchIn(unwrapped)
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
    var text = stripSpeechCitations(stripSpeechMetadata(joined))
    text = text.replace(Regex("!\\[[^\\]]*\\]\\([^)]*\\)"), "")
    text = text.replace(Regex("\\[([^\\]]*)\\]\\([^)]*\\)"), "$1")
    text = verbalizeBasicMath(text, cjk)
    text = text
        .replace(Regex("\\*{1,3}([^*]+)\\*{1,3}"), "$1")
        .replace(Regex("_{1,3}([^_]+)_{1,3}"), "$1")
        .replace(Regex("~~([^~]+)~~"), "$1")
        .replace(Regex("`+([^`]*)`+"), "$1")
        .replace(Regex("[（(]\\s*([^（）()]+?)\\s*[）)]")) { match ->
            val inner = match.groupValues[1].trim()
            if (inner.isEmpty()) "" else if (cjk) "，$inner，" else ", $inner, "
        }
        .replace("(", "").replace(")", "").replace("（", "").replace("）", "")
    text = normalizeSpeechProsody(text)
        .replace(Regex("([，,]){2,}"), if (cjk) "，" else ", ")
        .replace(Regex("([，,])[。.]"), if (cjk) "。" else ".")
        .replace(Regex("\\s+"), " ")
        .trim()
        .trimStart('，', ',', '、', '；', ';')

    if (text.length > maxChars) {
        val end = findSentenceBreak(text, 0, maxChars) ?: return ""
        text = text.substring(0, end)
    }
    return if (hasSpeakableContent(text)) text else ""
}

internal fun isCjkTable(table: MarkdownTable): Boolean =
    CjkHanRegex.containsMatchIn(table.rawMarkdown)

private fun extractContextTail(text: String, maxChars: Int = TABLE_CONTEXT_BEFORE_CHARS): String {
    val trimmed = text.trim()
    if (trimmed.length <= maxChars) return trimmed
    val tail = trimmed.takeLast(maxChars)
    val sentenceStart = tail.indexOfAny(charArrayOf('\n', '。', '！', '？', '.', '!', '?'))
    return if (sentenceStart in 0 until tail.length - 12) {
        tail.substring(sentenceStart + 1).trim()
    } else {
        tail.trim()
    }
}

private fun extractContextHead(text: String, maxChars: Int = TABLE_CONTEXT_AFTER_CHARS): String {
    val trimmed = text.trim()
    if (trimmed.length <= maxChars) return trimmed
    val cut = trimmed.indexOfAny(charArrayOf('\n', '。', '！', '？', '.', '!', '?'), startIndex = 0)
    return if (cut in 12 until maxChars) {
        trimmed.substring(0, cut + 1).trim()
    } else {
        trimmed.take(maxChars).trim()
    }
}

private const val TABLE_CONTEXT_BEFORE_CHARS = 160
private const val TABLE_CONTEXT_AFTER_CHARS = 120
internal const val MAX_TABLE_SUMMARY_CHARS = 420
