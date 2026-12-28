package com.simplechat.app.markdown

internal val URL_REGEX = Regex("""(?:https?://|www\.)\S+""", RegexOption.IGNORE_CASE)
internal val HTML_TAG_REGEX = Regex("""</?[A-Za-z][A-Za-z0-9-]*(?:\s[^<>]*)?>""")
private val INLINE_MARKDOWN_LINK_REGEX = Regex("""!?\[[^\]\n]*\]\([^)\n]*\)""")
internal val LIST_OR_HEADING_PREFIX_REGEX = Regex("""^[ \t]*(?:(?:>[ \t]?)+|#{1,6}[ \t]+|(?:[-*+]|\d{1,9}[.)])[ \t]+)""")
private const val INLINE_CHAIN_SPLIT_THRESHOLD = 30
private const val INLINE_CHAIN_TARGET_MAX = 26

/** Fast scan to decide whether [content] could possibly contain delimited or bare math. */
internal fun mayContainAnyMath(content: String): Boolean = mayContainAnyMath(content, 0, content.length)

internal fun mayContainAnyMath(content: String, start: Int, end: Int): Boolean {
    for (i in start until end) {
        val c = content[i]
        if (c == '$' || c == '\\' || c == '_' || c == '^' || c == '/' ||
            c == 'Σ' || c == '√' || c == '−' || c == '′' || c == '″' ||
            c in BIG_OP_CHARS ||
            c in UNICODE_SUBSCRIPTS ||
            c in UNICODE_SUPERSCRIPTS ||
            c in UNICODE_GREEK_TO_TEX ||
            c in UNICODE_SYMBOL_TO_TEX
        ) {
            return true
        }
    }
    return false
}

/**
 * Scans a non-protected plain text slice `[gapStart, gapEnd)` of [content] for standalone
 * bare display equations and inline bare math spans, emitting segments to [out] and exact
 * original source ranges to [onFormula].
 */
internal fun extractBareMath(
    content: String,
    gapStart: Int,
    gapEnd: Int,
    out: MutableList<ContentSegment>,
    onFormula: ((IntRange) -> Unit)?,
) {
    if (gapStart >= gapEnd) return
    val slice = content.substring(gapStart, gapEnd)
    if (!mayContainAnyMath(slice)) {
        appendTextSegment(out, slice)
        return
    }

    var plainStart = gapStart
    fun emitFormula(start: Int, end: Int, tex: String, display: Boolean) {
        if (start > plainStart) appendTextSegment(out, content.substring(plainStart, start))
        out += ContentSegment.Formula(tex, display)
        onFormula?.invoke(start until end)
        plainStart = end
    }

    var cursor = gapStart
    while (cursor < gapEnd) {
        var lineEnd = cursor
        while (lineEnd < gapEnd && content[lineEnd] != '\n') lineEnd++
        val fullLineStart = cursor == 0 || content[cursor - 1] == '\n'
        val fullLineEnd = lineEnd == content.length || content[lineEnd] == '\n'
        val standalone = if (fullLineStart && fullLineEnd) {
            tryExtractStandaloneDisplayLine(content, cursor, lineEnd)
        } else null
        if (standalone != null) {
            emitFormula(standalone.start, standalone.endExclusive, standalone.tex, true)
        } else {
            scanInlineBareMathLine(content, cursor, lineEnd, ::emitFormula)
        }
        cursor = lineEnd + 1
    }
    if (plainStart < gapEnd) appendTextSegment(out, content.substring(plainStart, gapEnd))
}

/**
 * Scans a prose line `[lineStart, lineEnd)` for inline bare math spans, splitting long
 * inline equation chains at depth-0 relations/operators so prose wraps cleanly.
 */
private fun scanInlineBareMathLine(
    content: String,
    lineStart: Int,
    lineEnd: Int,
    emitFormula: (Int, Int, String, Boolean) -> Unit,
) {
    if (lineStart >= lineEnd) return
    val line = content.substring(lineStart, lineEnd)
    if (!mayContainAnyMath(line)) return

    // Preserve Markdown leading list/heading/blockquote markers untouched.
    val prefixMatch = LIST_OR_HEADING_PREFIX_REGEX.find(line)
    val scanStartInLine = prefixMatch?.range?.last?.plus(1) ?: 0

    val exclusions = findLocalLineExclusions(line, scanStartInLine)
    val isTableRow = line.trimStart().startsWith('|')

    var exclusionIndex = 0
    var pos = scanStartInLine
    while (pos < line.length) {
        val excl = exclusions.getOrNull(exclusionIndex)
        if (excl != null && pos >= excl.first) {
            exclusionIndex++
            pos = excl.last + 1
            continue
        }
        val nextExclStart = excl?.first ?: line.length

        // Check if a bare math span can start at `pos`.
        val candidateEnd = tryScanInlineMathRun(line, pos, nextExclStart, isTableRow)
        if (candidateEnd > pos) {
            // Streaming guard: if the run terminated right before an unclosed script brace (`^{` / `_{`)
            // or an unclosed bare TeX command (`\frac{1}{`), hold the incomplete run back as plain text.
            val unclosedEnd = findUnclosedStreamingTail(line, candidateEnd, nextExclStart)
            if (unclosedEnd > candidateEnd) {
                pos = unclosedEnd
                continue
            }

            val trimmedRange = trimInlineMathRun(line, pos, candidateEnd)
            if (trimmedRange != null) {
                val rawRun = line.substring(trimmedRange.first, trimmedRange.last + 1)
                if (!mayContainAnyMath(rawRun)) {
                    pos = candidateEnd
                    continue
                }
                if (isQualifiedInlineBareMath(rawRun, line, trimmedRange.first, trimmedRange.last + 1)) {
                    emitInlineBareMathRun(
                        line = line,
                        lineOffsetInContent = lineStart,
                        start = trimmedRange.first,
                        endExclusive = trimmedRange.last + 1,
                        emitFormula = emitFormula,
                    )
                    pos = trimmedRange.last + 1
                    continue
                }
            }
            // Did not qualify: emit the scanned chunk as plain text so we don't re-scan sub-offsets
            // inside rejected words/dates/identifiers (except when an anchor appears later inside).
            val advanceTo = nextPossibleStartAfterRejection(line, pos, candidateEnd)
            pos = advanceTo
            continue
        }

        pos++
    }
}

private fun nextPossibleStartAfterRejection(line: String, start: Int, end: Int): Int {
    // Advance past a contiguous ASCII word or digit/slash date/count atom so e.g. "2026/12/02"
    // or "foo_bar" or "A/B" is skipped atomically without slicing the tail.
    var i = start
    val first = line[i]
    if (first.isAsciiLetter() || first.isDigit()) {
        while (i < end && (line[i].isAsciiLetter() || line[i].isDigit() || line[i] == '_' || line[i] == '/')) i++
        return i.coerceAtLeast(start + 1)
    }
    return start + 1
}

private fun findUnclosedStreamingTail(line: String, candidateEnd: Int, limit: Int): Int {
    if (candidateEnd >= limit) return candidateEnd
    val c = line[candidateEnd]
    // Unclosed `^{...` or `_{...` (or trailing `^`/`_` at EOF) directly continuing the math run.
    if (c == '_' || c == '^') {
        if (candidateEnd + 1 == limit) return limit
        if (candidateEnd + 1 < limit && line[candidateEnd + 1] == '{' &&
            findMatchingBrace(line, candidateEnd + 1, limit) < 0
        ) {
            return limit
        }
    }
    // Unclosed bare TeX command (e.g. `a + \frac{1}{`)
    if (c == '\\' && candidateEnd + 1 < limit && line[candidateEnd + 1].isAsciiLetter()) {
        var nameEnd = candidateEnd + 1
        while (nameEnd < limit && line[nameEnd].isAsciiLetter()) nameEnd++
        val name = line.substring(candidateEnd + 1, nameEnd)
        if (name in BARE_TEX_COMMANDS) {
            val openBrace = line.indexOf('{', nameEnd)
            if (openBrace in nameEnd until limit && findMatchingBrace(line, openBrace, limit) < 0) {
                return limit
            }
        }
    }
    return candidateEnd
}

private fun findLocalLineExclusions(line: String, fromIndex: Int): List<IntRange> {
    val ranges = mutableListOf<IntRange>()
    for (m in URL_REGEX.findAll(line, fromIndex)) ranges += m.range
    for (m in HTML_TAG_REGEX.findAll(line, fromIndex)) ranges += m.range
    for (m in INLINE_MARKDOWN_LINK_REGEX.findAll(line, fromIndex)) ranges += m.range
    for (m in LITERAL_SCIENCE_LABEL.findAll(line, fromIndex)) ranges += m.range
    if (ranges.size <= 1) return ranges
    ranges.sortBy { it.first }
    val merged = ArrayList<IntRange>(ranges.size)
    for (r in ranges) {
        val last = merged.lastOrNull()
        if (last != null && r.first <= last.last + 1) {
            merged[merged.lastIndex] = last.first..maxOf(last.last, r.last)
        } else {
            merged += r
        }
    }
    return merged
}

/**
 * Emits a qualified inline bare math run `[start, endExclusive)` in [line].
 * Long chains (> [INLINE_CHAIN_SPLIT_THRESHOLD] chars) are split cleanly at depth-0
 * relational/additive operators so prose wraps naturally on narrow screens.
 */
private fun emitInlineBareMathRun(
    line: String,
    lineOffsetInContent: Int,
    start: Int,
    endExclusive: Int,
    emitFormula: (Int, Int, String, Boolean) -> Unit,
) {
    val length = endExclusive - start
    if (length <= INLINE_CHAIN_SPLIT_THRESHOLD) {
        val tex = convertBareMathToLatex(line.substring(start, endExclusive))
        emitFormula(lineOffsetInContent + start, lineOffsetInContent + endExclusive, tex, false)
        return
    }

    val atoms = splitLongInlineChainPieces(line, start, endExclusive)
    if (atoms.size <= 1) {
        val tex = convertBareMathToLatex(line.substring(start, endExclusive))
        emitFormula(lineOffsetInContent + start, lineOffsetInContent + endExclusive, tex, false)
        return
    }

    // Greedily merge consecutive small pieces up to INLINE_CHAIN_TARGET_MAX while
    // preferring to keep breaks at relational operators (=, <, ≤, ⩽, >, ≥, ⩾).
    val chunks = ArrayList<IntRange>(atoms.size)
    var curStart = atoms[0].first
    var curEnd = atoms[0].last
    for (idx in 1 until atoms.size) {
        val next = atoms[idx]
        val startsWithRelation = isRelationStart(line[next.first])
        val mergedLen = next.last - curStart + 1
        if (!startsWithRelation && mergedLen <= INLINE_CHAIN_TARGET_MAX) {
            curEnd = next.last
        } else {
            chunks += curStart..curEnd
            curStart = next.first
            curEnd = next.last
        }
    }
    chunks += curStart..curEnd

    for (chunk in chunks) {
        val tex = convertBareMathToLatex(line.substring(chunk.first, chunk.last + 1))
        emitFormula(lineOffsetInContent + chunk.first, lineOffsetInContent + chunk.last + 1, tex, false)
    }
}

private fun isRelationStart(c: Char): Boolean =
    c == '=' || c == '<' || c == '>' || c in UNICODE_RELATIONS

/**
 * Splits `[start, endExclusive)` at whitespace immediately preceding a depth-0
 * relational or additive operator (`=`, `<`, `>`, `≤`, `⩽`, `≥`, `⩾`, `+`, `−`, `-`).
 */
private fun splitLongInlineChainPieces(line: String, start: Int, endExclusive: Int): List<IntRange> {
    val pieces = mutableListOf<IntRange>()
    var pieceStart = start
    var paren = 0
    var brace = 0
    var bracket = 0
    var inAbs = false
    var i = start

    while (i < endExclusive) {
        val c = line[i]
        when {
            c == '\\' -> {
                i += 2
                continue
            }
            c == '(' -> paren++
            c == ')' -> if (paren > 0) paren--
            c == '{' -> brace++
            c == '}' -> if (brace > 0) brace--
            c == '[' -> bracket++
            c == ']' -> if (bracket > 0) bracket--
            c == '|' -> inAbs = !inAbs
            paren == 0 && brace == 0 && bracket == 0 && !inAbs && c.isWhitespace() -> {
                var next = i
                while (next < endExclusive && line[next].isWhitespace()) next++
                if (next < endExclusive && i > pieceStart && isChainBreakOperator(line[next])) {
                    pieces += pieceStart until i
                    pieceStart = next
                    i = next + 1
                    continue
                }
                i = next
                continue
            }
        }
        i++
    }
    if (pieceStart < endExclusive) pieces += pieceStart until endExclusive
    return pieces
}

private fun isChainBreakOperator(c: Char): Boolean =
    c == '=' || c == '<' || c == '>' || c == '+' || c == '-' || c == '−' || c in UNICODE_RELATIONS

internal fun appendTextSegment(out: MutableList<ContentSegment>, text: String) {
    if (text.isEmpty()) return
    val last = out.lastOrNull()
    if (last is ContentSegment.Text) {
        out[out.lastIndex] = ContentSegment.Text(last.text + text)
    } else {
        out += ContentSegment.Text(text)
    }
}
