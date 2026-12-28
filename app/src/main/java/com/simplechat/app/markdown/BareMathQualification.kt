package com.simplechat.app.markdown

private val HYPHENATED_GREEK_LABEL = Regex("""^[\u0391-\u03C9]-\d+$""")
internal val LITERAL_SCIENCE_LABEL = Regex("""(?<![A-Za-z0-9])(?:m/s²|mg/m²|(?:\d+(?:[.,]\d+)?\s*)?[μµ]g|H₂O|CO₂|B₁₂)(?![A-Za-z0-9₀-₉²³])""")
private val AREA_VOLUME_UNITS = setOf("mm", "cm", "dm", "km", "m").flatMap { listOf("${it}²", "${it}³") }.toSet()
private val AREA_VOLUME_UNIT_LABEL = Regex("""^\d+(?:mm|cm|dm|km|m)[²³]$""")
private val BARE_FRACTION_DENOM_VARS = setOf('n', 'k', 'x', 't', 'p', 'q')
private val BARE_FRACTION_NUM_VARS = setOf('x', 't', 'n', 'k')

private val BARE_TEX_CMD_REGEX = Regex("""\\([A-Za-z]+)""")

internal data class StandaloneEquation(val start: Int, val endExclusive: Int, val tex: String)

internal fun tryExtractStandaloneDisplayLine(
    content: String,
    lineStart: Int,
    lineEnd: Int,
): StandaloneEquation? {
    var s = lineStart
    var e = lineEnd
    while (s < e && (content[s] == ' ' || content[s] == '\t')) s++
    while (e > s && (content[e - 1] == ' ' || content[e - 1] == '\t')) e--
    if (e - s < 2) return null

    val trimmed = content.substring(s, e)
    // Never promote Markdown headings, blockquotes, lists, tables, rules, fences, URLs, or quotes.
    if (trimmed.startsWith("#") || trimmed.startsWith(">") || trimmed.startsWith("|") ||
        trimmed.startsWith("```") || trimmed.startsWith("~~~") ||
        trimmed.startsWith("---") || trimmed.startsWith("***") || trimmed.startsWith("___") ||
        LIST_OR_HEADING_PREFIX_REGEX.containsMatchIn(trimmed) ||
        URL_REGEX.containsMatchIn(trimmed) ||
        HTML_TAG_REGEX.containsMatchIn(trimmed) ||
        "**" in trimmed || "__" in trimmed || "`" in trimmed
    ) return null

    // Strip optional trailing sentence punctuation (attached cleanly inside display TeX so
    // MarkdownWithMath's Column never renders an orphan comma line below the equation box).
    val last = trimmed.last()
    val (body, trailingTexPunct) = when (last) {
        ',', '，' -> trimmed.dropLast(1).trimEnd() to ","
        ';', '；' -> trimmed.dropLast(1).trimEnd() to ";"
        '.', '。' -> if (!trimmed.endsWith("...")) trimmed.dropLast(1).trimEnd() to "." else trimmed to ""
        else -> trimmed to ""
    }
    if (body.isEmpty() || LITERAL_SCIENCE_LABEL.matches(body)) return null
    // A separated bracket label at the end may be a web/local citation. Let the
    // inline scanner leave it in Markdown; adjacent indices such as a[1] stay math.
    if (body.endsWith(']') || body.endsWith('】')) {
        val open = if (body.last() == ']') '[' else '【'
        var depth = 0
        for (idx in body.indices.reversed()) {
            if (body[idx] == body.last()) depth++
            if (body[idx] == open && --depth == 0) {
                if (idx > 0 && body[idx - 1].isWhitespace() &&
                    !isMathBracketInterior(body.substring(idx + 1, body.lastIndex))) return null
                break
            }
        }
    }
    // Trailing incomplete script/escape token during streaming (e.g. `σₙ = Aₙbₙ + Σ_{k=1}^`)
    if (body.endsWith('^') || body.endsWith('_') || body.endsWith('\\')) return null

    // Reject CJK, prose punctuation, quotes, or unbalanced brackets/braces.
    for (ch in body) {
        if (isCjkOrProseChar(ch)) return null
        if (ch == '"' || ch == '“' || ch == '”' || ch == '‘' || ch == '’' ||
            ch == '（' || ch == '）' || ch == '、' || ch == '：' || ch == '？' || ch == '！'
        ) return null
    }
    if (!hasBalancedDelimiters(body)) return null
    if (containsSnakeCaseIdentifier(body)) return null
    if (containsProseWordInStandalone(body)) return null

    val hasStrongAnchor = hasStrongStandaloneAnchor(body)
    if (!hasStrongAnchor) return null

    val tex = convertBareMathToLatex(body) + trailingTexPunct
    return StandaloneEquation(s, e, tex)
}

private fun hasStrongStandaloneAnchor(body: String): Boolean {
    if (hasBareTexCommand(body)) return true
    var hasScriptOrSymbolCue = false
    for (i in body.indices) {
        val c = body[i]
        if (c in BIG_OP_CHARS) return true
        if (c == 'Σ' && isSummationSigma(body, i)) return true
        if (c in UNICODE_SUBSCRIPTS || c in UNICODE_SUPERSCRIPTS ||
            c in UNICODE_GREEK_TO_TEX || c == '−' || isValidMathScriptAt(body, i)
        ) {
            hasScriptOrSymbolCue = true
        }
    }
    // Plain tokens like "H₂O", "CO₂", "100m²", or "x₀" must not promote to centered display blocks
    // unless paired with an equation/relation (`=`, `≤`, `≥`, `⇒`, `→`, `<`, `>`).
    val hasRel = body.any { it == '=' || it == '<' || it == '>' || it in UNICODE_RELATIONS }
    if (hasRel && (hasScriptOrSymbolCue || hasQualifiedBareFraction(body))) {
        return true
    }
    return false
}

private fun containsProseWordInStandalone(body: String): Boolean {
    var i = 0
    while (i < body.length) {
        val c = body[i]
        if (c == '\\') {
            i++
            while (i < body.length && body[i].isAsciiLetter()) i++
            continue
        }
        if (c.isAsciiLetter()) {
            val start = i
            while (i < body.length && body[i].isAsciiLetter()) i++
            val word = body.substring(start, i)
            if (word.length >= 2) {
                val lower = word.lowercase()
                if (lower in MATH_FUNCTIONS) continue
                if (isDifferentialToken(word)) continue
                if (word.length >= 4) return true
                if (lower in PROSE_STOP_WORDS) return true
                // 2-3 letter ASCII token in standalone math is only allowed as tight variable product
                // like nx, kx, dx, dt (not uppercase acronym like USD/API or English word).
                if (word.length == 3 && !word.all { it.isLowerCase() }) return true
                if (word.length == 3 && word !in setOf("kxy", "xyz", "abc", "nxy")) return true
            }
            continue
        }
        i++
    }
    return false
}

internal fun trimInlineMathRun(line: String, start: Int, endExclusive: Int): IntRange? {
    var s = start
    var e = endExclusive
    while (s < e && line[s].isWhitespace()) s++
    while (e > s && line[e - 1].isWhitespace()) e--
    // Trim dangling trailing operators/punctuation.
    while (e > s && (line[e - 1].isWhitespace() || isInlineMathOperatorChar(line[e - 1]))) {
        e--
    }
    while (s < e && line[s].isWhitespace()) s++
    if (s >= e) return null
    return s until e
}

/**
 * Strict qualification gate to guarantee zero false positives on normal text, dates,
 * counts, snake_case identifiers, abbreviations, and `true/false`.
 */
internal fun isQualifiedInlineBareMath(
    raw: String,
    line: String,
    start: Int,
    endExclusive: Int,
): Boolean {
    if (raw.isEmpty()) return false
    if (containsSnakeCaseIdentifier(raw)) return false
    if (!hasBalancedDelimiters(raw)) return false
    if (HYPHENATED_GREEK_LABEL.matches(raw)) return false
    if (AREA_VOLUME_UNIT_LABEL.matches(raw)) return false
    if (raw in AREA_VOLUME_UNITS) {
        var prev = start - 1
        while (prev >= 0 && (line[prev] == ' ' || line[prev] == '\t')) prev--
        if (prev >= 0 && line[prev].isDigit()) return false
    }

    // 1. Bare LaTeX command (\frac, \sum, \int, \sqrt, \lim, ...)
    if (hasBareTexCommand(raw)) return true

    // 2. Big operators (∑, ∏, ∫, ∬, ∭, ∮, or summation Σ)
    for (i in raw.indices) {
        val c = raw[i]
        if (c in BIG_OP_CHARS) return true
        if (c == 'Σ' && isSummationSigma(raw, i)) return true
    }

    // 3. Valid math subscript/superscript (Unicode or TeX)
    for (i in raw.indices) {
        val c = raw[i]
        if (c in UNICODE_SUBSCRIPTS || c in UNICODE_SUPERSCRIPTS) return true
        if (isValidMathScriptAt(raw, i)) return true
    }

    // 4. Qualified bare math fraction (e.g. 1/n, ε/3, 2ε/3, sin(nx)/n, x/(1+n²x²), 1/|sin(x/2)|)
    if (hasQualifiedBareFraction(raw)) return true

    // 5. Greek letter paired with another math token (e.g. ε>0, 2kπ, [δ, 2π−δ], |x−x₀| <δ)
    if (raw.any { it in UNICODE_GREEK_TO_TEX } && raw.length >= 2) {
        // Must have a digit, operator, bracket, or letter alongside the Greek char.
        if (raw.any { it.isDigit() || it.isAsciiLetter() || isInlineMathOperatorChar(it) || it in "()[]|" }) {
            return true
        }
    }

    // 6. Unicode math relation connecting two operands (e.g. x ≤ M, x ∈ I, x → 0)
    val relIdx = raw.indexOfFirst { it in UNICODE_RELATIONS }
    if (relIdx > 0 && relIdx < raw.lastIndex) return true

    // Ignore unused params warning cleanly; keep bounds check if needed later.
    if (start < 0 || endExclusive > line.length) return false
    return false
}

private fun hasBareTexCommand(text: String): Boolean {
    if ('\\' !in text) return false
    for (m in BARE_TEX_CMD_REGEX.findAll(text)) {
        if (m.groupValues[1] in BARE_TEX_COMMANDS) return true
    }
    return false
}

private fun isValidMathScriptAt(text: String, i: Int): Boolean {
    val c = text[i]
    if (c != '_' && c != '^') return false
    if (i == 0 || i + 1 >= text.length) return false
    val prev = text[i - 1]
    val next = text[i + 1]
    val validBase = prev.isAsciiLetter() || prev == ')' || prev == ']' || prev == '}' ||
        prev in BIG_OP_CHARS || prev == 'Σ' || prev in UNICODE_GREEK_TO_TEX
    if (!validBase) return false
    if (c == '_' && prev.isAsciiLetter()) {
        // Reject multi-letter base before '_' unless it's a TeX command or math function like lim_.
        var b = i - 1
        while (b > 0 && text[b - 1].isAsciiLetter()) b--
        val baseLen = i - b
        if (baseLen >= 2 && (b == 0 || text[b - 1] != '\\') &&
            text.substring(b, i).lowercase() !in setOf("lim", "limsup", "liminf", "sup", "inf", "max", "min", "log")
        ) return false
    }
    if (next == '{') return findMatchingBrace(text, i + 1) > i + 1
    if (next.isAsciiLetter() || next.isDigit()) {
        val after = text.getOrNull(i + 2)
        if (c == '_' && after != null && (after.isAsciiLetter() || after.isDigit() || after == '_')) return false
        return true
    }
    return false
}

private fun hasQualifiedBareFraction(raw: String): Boolean {
    var paren = 0
    var brace = 0
    var bracket = 0
    var inAbs = false
    for (i in raw.indices) {
        when (raw[i]) {
            '(' -> paren++
            ')' -> if (paren > 0) paren--
            '{' -> brace++
            '}' -> if (brace > 0) brace--
            '[' -> bracket++
            ']' -> if (bracket > 0) bracket--
            '|' -> inAbs = !inAbs
            '/' -> if (paren == 0 && brace == 0 && bracket == 0 && !inAbs) {
                val left = raw.substring(0, i).trim()
                val right = raw.substring(i + 1).trim()
                if (left.isEmpty() || right.isEmpty()) continue
                if (isQualifiedFractionSides(left, right)) return true
            }
        }
    }
    return false
}

private fun isQualifiedFractionSides(left: String, right: String): Boolean {
    // Reject pure numeric ratios (dates 2026/12/02, counts 6/6, 0/3).
    val numAtom = extractRightmostFractionAtom(left)
    val denAtom = extractLeftmostFractionAtom(right)
    if (numAtom.isEmpty() || denAtom.isEmpty()) return false
    if (numAtom.all { it.isDigit() || it == '.' } && denAtom.all { it.isDigit() || it == '.' }) return false

    // Reject uppercase/uppercase abbreviations (A/B, I/O, N/A, UI/UX) and plain word/word (true/false, m/s, km/h).
    if (numAtom.all { it.isAsciiLetter() } && denAtom.all { it.isAsciiLetter() }) return false
    if (numAtom.length >= 2 && numAtom.all { it.isAsciiLetter() } && numAtom.lowercase() !in MATH_FUNCTIONS) return false
    if (denAtom.length >= 2 && denAtom.all { it.isAsciiLetter() } && denAtom.lowercase() !in MATH_FUNCTIONS) return false

    // Strong math cues on either side: Greek, function, script, parenthesized/abs math expression,
    // or narrow classic math variable ratios (e.g. 1/n, 1/k, 1/x, 2/n, x/2) excluding unit rates
    // like 60/s, 3/d, 100/h, 5/g, 2/w, 10/y and label ratios like p/1.
    val combined = "$numAtom/$denAtom"
    if (combined.any {
            it in UNICODE_GREEK_TO_TEX || it in UNICODE_SUBSCRIPTS || it in UNICODE_SUPERSCRIPTS ||
                it == '_' || it == '^' || it == '\\' || it == '(' || it == '|'
        }
    ) return true
    if (numAtom in setOf("1", "2") && denAtom.length == 1 && denAtom[0] in BARE_FRACTION_DENOM_VARS) return true
    if (numAtom.length == 1 && numAtom[0] in BARE_FRACTION_NUM_VARS && denAtom.all { it.isDigit() } && denAtom != "1") return true
    return false
}

private fun extractRightmostFractionAtom(left: String): String {
    var i = left.length - 1
    while (i >= 0 && left[i].isWhitespace()) i--
    val end = i + 1
    var paren = 0
    var brace = 0
    var inAbs = false
    while (i >= 0) {
        val c = left[i]
        when {
            c == ')' -> paren++
            c == '(' -> if (paren > 0) paren-- else break
            c == '}' -> brace++
            c == '{' -> if (brace > 0) brace-- else break
            c == '|' -> inAbs = !inAbs
            paren == 0 && brace == 0 && !inAbs && (c.isWhitespace() || isInlineMathOperatorChar(c)) -> break
        }
        i--
    }
    return left.substring(i + 1, end)
}

private fun extractLeftmostFractionAtom(right: String): String {
    var i = 0
    while (i < right.length && right[i].isWhitespace()) i++
    val start = i
    var paren = 0
    var brace = 0
    var inAbs = false
    while (i < right.length) {
        val c = right[i]
        when {
            c == '(' -> paren++
            c == ')' -> if (paren > 0) paren-- else break
            c == '{' -> brace++
            c == '}' -> if (brace > 0) brace-- else break
            c == '|' -> inAbs = !inAbs
            paren == 0 && brace == 0 && !inAbs && (c.isWhitespace() || isInlineMathOperatorChar(c)) -> break
        }
        i++
    }
    return right.substring(start, i)
}

private fun hasBalancedDelimiters(text: String): Boolean {
    var paren = 0
    var brace = 0
    var bracket = 0
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '\\') {
            i += 2
            continue
        }
        when (c) {
            '(' -> paren++
            ')' -> if (--paren < 0) return false
            '{' -> brace++
            '}' -> if (--brace < 0) return false
            '[' -> bracket++
            ']' -> if (--bracket < 0) return false
        }
        i++
    }
    return paren == 0 && brace == 0 && bracket == 0
}

private fun containsSnakeCaseIdentifier(text: String): Boolean {
    var braceDepth = 0
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '\\') {
            i++
            while (i < text.length && text[i].isAsciiLetter()) i++
            continue
        }
        if (c == '{') {
            braceDepth++
            i++
            continue
        }
        if (c == '}') {
            if (braceDepth > 0) braceDepth--
            i++
            continue
        }
        if (c == '_' && braceDepth == 0) {
            var left = i
            while (left > 0 && text[left - 1].isAsciiLetter()) left--
            val leftLen = i - left
            val isLeftCmd = left > 0 && text[left - 1] == '\\'
            val leftWord = text.substring(left, i).lowercase()
            if (leftLen >= 2 && !isLeftCmd &&
                leftWord !in setOf("lim", "limsup", "liminf", "sup", "inf", "max", "min", "log")
            ) return true

            if (i + 1 < text.length && text[i + 1] != '{') {
                var right = i + 1
                while (right < text.length && (text[right].isAsciiLetter() || text[right].isDigit())) right++
                if (right - (i + 1) >= 2) return true
            }
        }
        i++
    }
    return false
}
